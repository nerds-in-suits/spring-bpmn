package de.nemeses.spring.bpmn.dmn.exec;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import de.nemeses.spring.bpmn.dmn.model.dmn16.Decision;
import de.nemeses.spring.bpmn.dmn.model.dmn16.DecisionTable;
import de.nemeses.spring.bpmn.dmn.model.dmn16.Definitions;
import de.nemeses.spring.bpmn.dmn.model.dmn16.InformationRequirement;
import de.nemeses.spring.bpmn.dmn.model.dmn16.InputData;
import de.nemeses.spring.bpmn.dmn.model.dmn16.LiteralExpression;
import de.nemeses.spring.bpmn.exec.ConditionEvaluator;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import jakarta.xml.bind.JAXBElement;

/**
 * One evaluation of a decision with the decisions it requires, each of which is evaluated once.
 */
class DecisionEvaluation {

    /** The FEEL URIs of DMN 1.1 to 1.6; {@code dmn-1.6.xsl} does not convert {@code expressionLanguage}. */
    private static final Collection<String> FEEL_LANGUAGES = Set.of("http://www.omg.org/spec/FEEL/20140401",
            "http://www.omg.org/spec/DMN/20180521/FEEL/", "https://www.omg.org/spec/DMN/20191111/FEEL/",
            "https://www.omg.org/spec/DMN/20211108/FEEL/", "https://www.omg.org/spec/DMN/20230324/FEEL/",
            "https://www.omg.org/spec/DMN/20240513/FEEL/");

    private final Definitions document;
    private final ConditionEvaluator evaluator;
    private final Map<String, Object> variables;
    private final Map<Decision, Object> results = new HashMap<>();
    private final Collection<Decision> started = new HashSet<>();

    DecisionEvaluation(final Definitions document, final ConditionEvaluator evaluator,
            final Map<String, Object> variables) {
        this.document = document;
        this.evaluator = evaluator;
        this.variables = variables;
    }

    Object evaluate(final String name) throws ProcessEngineException {
        return this.evaluate(this.decision("'" + name + "'", decision -> name.equals(decision.getName())));
    }

    private Object evaluate(final Decision decision) throws ProcessEngineException {
        if (this.results.containsKey(decision)) {
            return this.results.get(decision);
        }
        if (!this.started.add(decision)) {
            throw new ProcessEngineException("The decision '" + decision.getName() + "' requires itself.");
        }
        final Map<String, Object> scope = new HashMap<>(this.variables);
        this.document.getDrgElement().stream()
            .map(JAXBElement::getValue)
            .filter(InputData.class::isInstance)
            .map(InputData.class::cast)
            .forEach(data -> scope.putIfAbsent(
                    data.getVariable() == null ? data.getName() : data.getVariable().getName(), null));
        for (final InformationRequirement requirement : decision.getInformationRequirement()) {
            if (requirement.getRequiredDecision() != null) {
                final String href = requirement.getRequiredDecision().getHref();
                final Decision required = this.decision("'" + href + "', required by '" + decision.getName() + "'",
                        candidate -> ("#" + candidate.getId()).equals(href));
                scope.put(required.getVariable() == null ? required.getName() : required.getVariable().getName(),
                        this.evaluate(required));
            }
        }
        final Object result = this.result(decision, scope);
        this.results.put(decision, result);
        return result;
    }

    private Decision decision(final String description, final Predicate<Decision> filter)
            throws ProcessEngineException {
        return this.document.getDrgElement().stream()
            .map(JAXBElement::getValue)
            .filter(Decision.class::isInstance)
            .map(Decision.class::cast)
            .filter(filter)
            .findFirst()
            .orElseThrow(() -> new ProcessEngineException("The DMN document has no decision " + description + "."));
    }

    private Object result(final Decision decision, final Map<String, Object> scope) throws ProcessEngineException {
        final String description = "decision '" + decision.getName() + "'";
        if (!decision.getKnowledgeRequirement().isEmpty()) {
            throw new ProcessEngineException("The " + description
                    + " has a knowledgeRequirement, which is not supported.");
        }
        if (decision.getExpression() == null) {
            throw new ProcessEngineException("The " + description + " has no expression.");
        }
        return switch (decision.getExpression().getValue()) {
        case final LiteralExpression literal -> this.value("expression of " + description, literal, scope);
        case final DecisionTable table -> new DecisionTableEvaluation(this, table, description, scope).evaluate();
        default -> throw new ProcessEngineException("The " + description + " has the expression "
                    + decision.getExpression().getName().getLocalPart() + ", which is not supported.");
        };
    }

    Object value(final String description, final LiteralExpression expression, final Map<String, Object> scope)
            throws ProcessEngineException {
        if (expression.getImportedValues() != null) {
            throw new ProcessEngineException("The " + description + " has importedValues, which are not supported.");
        }
        return this.value(description, expression.getExpressionLanguage(), expression.getText(), scope);
    }

    /**
     * @param description what the expression is, for error messages
     * @param language the {@code expressionLanguage} of the expression; {@code null} means the one of the document
     * @param text the expression
     * @param scope the variables visible to the expression
     * @return the value of the expression, may be {@code null}
     * @throws ProcessEngineException if the language is not supported or the expression cannot be evaluated
     */
    Object value(final String description, final String language, final String text, final Map<String, Object> scope)
            throws ProcessEngineException {
        return this.evaluate(description, language, text == null ? "" : text, scope, Kind.EXPRESSION, null);
    }

    /**
     * Evaluates an input entry of a decision table: FEEL unary tests, or a boolean SpEL expression.
     *
     * @param description what the entry is, for error messages
     * @param language the {@code expressionLanguage} of the entry; {@code null} means the one of the document
     * @param text the entry
     * @param scope the variables visible to the entry, including the tested value
     * @param input the name of the tested value in the scope
     * @return whether the entry matches
     * @throws ProcessEngineException if the language is not supported, the entry cannot be evaluated or a SpEL entry
     *             does not yield a boolean
     */
    boolean test(final String description, final String language, final String text, final Map<String, Object> scope,
            final String input) throws ProcessEngineException {
        final Object result = this.evaluate(description, language, text, scope, Kind.TESTS, input);
        if (!(result instanceof final Boolean matches)) {
            throw new ProcessEngineException("The " + description + " '" + text + "' did not yield a boolean but "
                    + result + ".");
        }
        return matches;
    }

    /**
     * Evaluates a list of comma-separated expressions, e.g. the {@code outputValues} of a decision table.
     *
     * @param description what the list is, for error messages
     * @param language the {@code expressionLanguage} of the list; {@code null} means the one of the document
     * @param text the expressions
     * @param scope the variables visible to the expressions
     * @return their values
     * @throws ProcessEngineException if the language is not supported or an expression cannot be evaluated
     */
    List<?> values(final String description, final String language, final String text,
            final Map<String, Object> scope) throws ProcessEngineException {
        return (List<?>) this.evaluate(description, language, text, scope, Kind.LIST, null);
    }

    private Object evaluate(final String description, final String language, final String text,
            final Map<String, Object> scope, final Kind kind, final String input) throws ProcessEngineException {
        final String effective = language == null ? this.document.getExpressionLanguage() : language;
        if (DecisionEvaluation.isFeel(effective)) {
            return this.feel(description, text, scope, kind, input);
        }
        if (!ConditionEvaluator.SPEL_LANGUAGE.equals(effective)) {
            throw new ProcessEngineException("The " + description + " uses expression language '" + effective
                    + "', which is not supported; use FEEL or SpEL, which expressionLanguage=\""
                    + ConditionEvaluator.SPEL_LANGUAGE + "\" selects.");
        }
        return this.evaluator.value(description, kind == Kind.LIST ? "{" + text + "}" : text, scope);
    }

    private Object feel(final String description, final String text, final Map<String, Object> scope,
            final Kind kind, final String input) throws ProcessEngineException {
        final String spel;
        try {
            spel = switch (kind) {
            case EXPRESSION -> FeelConverter.expression(text, scope.keySet());
            case TESTS -> FeelConverter.unaryTests(text, scope.keySet(), input);
            case LIST -> FeelConverter.list(text, scope.keySet());
            };
        } catch (final ProcessEngineException e) {
            throw new ProcessEngineException("The " + description + " '" + text + "' cannot be converted from FEEL: "
                    + e.getMessage(), e);
        }
        final Map<String, Object> feelScope = new HashMap<>(scope);
        feelScope.putAll(FeelFunctions.FUNCTIONS);
        try {
            return this.evaluator.value(description, spel, feelScope);
        } catch (final ProcessEngineException e) {
            throw new ProcessEngineException("Cannot evaluate the " + description + " '" + text + "'"
                    + DecisionEvaluation.reason(e) + ".", e);
        }
    }

    /**
     * @return the message of the {@link ProcessEngineException} that a FEEL function threw, after a colon, or an empty
     *         string if none did
     */
    private static String reason(final ProcessEngineException exception) {
        for (Throwable cause = exception.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof ProcessEngineException) {
                final String message = cause.getMessage();
                return ": " + (message.endsWith(".") ? message.substring(0, message.length() - 1) : message);
            }
        }
        return "";
    }

    private static boolean isFeel(final String language) {
        return FEEL_LANGUAGES.contains(language) || "feel".equalsIgnoreCase(language);
    }

    /**
     * What an expression text is.
     */
    private enum Kind {
        /** One expression. */
        EXPRESSION,
        /** Unary tests on a value. */
        TESTS,
        /** Comma-separated expressions. */
        LIST
    }
}
