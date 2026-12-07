package de.nemeses.spring.bpmn.dmn.exec;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import de.nemeses.spring.bpmn.dmn.feel.FeelDmnPreProcessor;
import de.nemeses.spring.bpmn.dmn.model.dmn16.DMNElement;
import de.nemeses.spring.bpmn.dmn.model.dmn16.Decision;
import de.nemeses.spring.bpmn.dmn.model.dmn16.DecisionTable;
import de.nemeses.spring.bpmn.dmn.model.dmn16.Definitions;
import de.nemeses.spring.bpmn.dmn.model.dmn16.InformationRequirement;
import de.nemeses.spring.bpmn.dmn.model.dmn16.InputData;
import de.nemeses.spring.bpmn.dmn.model.dmn16.LiteralExpression;
import de.nemeses.spring.bpmn.dmn.model.dmn16.UnaryTests;
import de.nemeses.spring.bpmn.exec.ConditionEvaluator;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import jakarta.xml.bind.JAXBElement;

/**
 * One evaluation of a decision with the decisions it requires, each of which is evaluated once.
 * <p>
 * Expressions are SpEL, either selected by {@link ConditionEvaluator#SPEL_LANGUAGE} or converted from FEEL by
 * {@link FeelDmnPreProcessor}; the latter get the functions of {@link FeelDmnPreProcessor#functions()} and are named by
 * their FEEL text in error messages.
 */
class DecisionEvaluation {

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

    /**
     * @param description what the expression is, for error messages
     * @param expression the expression
     * @param scope the variables visible to the expression
     * @return the value of the expression, may be {@code null}
     * @throws ProcessEngineException if the language is not supported or the expression cannot be evaluated
     */
    Object value(final String description, final LiteralExpression expression, final Map<String, Object> scope)
            throws ProcessEngineException {
        if (expression.getImportedValues() != null) {
            throw new ProcessEngineException("The " + description + " has importedValues, which are not supported.");
        }
        return this.evaluate(description, expression, expression.getExpressionLanguage(), expression.getText(), scope,
                false);
    }

    /**
     * Evaluates an input entry of a decision table: a boolean expression that reads the tested value as
     * {@code cellInput}, which FEEL unary tests are converted to.
     *
     * @param description what the entry is, for error messages
     * @param entry the entry
     * @param scope the variables visible to the entry, including {@code cellInput}
     * @return whether the entry matches
     * @throws ProcessEngineException if the language is not supported, the entry cannot be evaluated or does not yield
     *             a boolean
     */
    boolean test(final String description, final UnaryTests entry, final Map<String, Object> scope)
            throws ProcessEngineException {
        final Object result = this.evaluate(description, entry, entry.getExpressionLanguage(), entry.getText(), scope,
                false);
        if (!(result instanceof final Boolean matches)) {
            throw new ProcessEngineException("The " + description + " '"
                    + DecisionEvaluation.text(entry, entry.getText()) + "' did not yield a boolean but " + result + ".");
        }
        return matches;
    }

    /**
     * Evaluates a list of comma-separated expressions, e.g. the {@code outputValues} of a decision table.
     *
     * @param description what the list is, for error messages
     * @param values the expressions
     * @param scope the variables visible to the expressions
     * @return their values
     * @throws ProcessEngineException if the language is not supported or an expression cannot be evaluated
     */
    List<?> values(final String description, final UnaryTests values, final Map<String, Object> scope)
            throws ProcessEngineException {
        return (List<?>) this.evaluate(description, values, values.getExpressionLanguage(), values.getText(), scope,
                true);
    }

    /**
     * @param list whether the text is comma-separated SpEL expressions; FEEL converted by {@link FeelDmnPreProcessor}
     *            is already one list expression
     */
    private Object evaluate(final String description, final DMNElement expression, final String language,
            final String text, final Map<String, Object> scope, final boolean list) throws ProcessEngineException {
        final String effective = language == null ? this.document.getExpressionLanguage() : language;
        final String spel = text == null ? "" : text;
        if (FeelDmnPreProcessor.LANGUAGE.equals(effective)) {
            final Map<String, Object> feelScope = new HashMap<>(scope);
            feelScope.putAll(FeelDmnPreProcessor.functions());
            try {
                return this.evaluator.value(description, spel, feelScope);
            } catch (final ProcessEngineException e) {
                throw new ProcessEngineException("Cannot evaluate the " + description + " '"
                        + DecisionEvaluation.text(expression, spel) + "'" + DecisionEvaluation.reason(e) + ".", e);
            }
        }
        if (!ConditionEvaluator.SPEL_LANGUAGE.equals(effective)) {
            throw new ProcessEngineException("The " + description + " uses expression language '" + effective
                    + "', which is not supported; use FEEL or SpEL, which expressionLanguage=\""
                    + ConditionEvaluator.SPEL_LANGUAGE + "\" selects.");
        }
        return this.evaluator.value(description, list ? "{" + spel + "}" : spel, scope);
    }

    /**
     * @return the FEEL text of an expression converted from FEEL, else the given text
     */
    private static String text(final DMNElement expression, final String text) {
        return expression.getOtherAttributes().getOrDefault(FeelDmnPreProcessor.FEEL_TEXT, text);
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
}
