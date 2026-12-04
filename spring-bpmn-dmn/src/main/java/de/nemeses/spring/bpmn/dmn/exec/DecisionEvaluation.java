package de.nemeses.spring.bpmn.dmn.exec;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.function.Predicate;

import de.nemeses.spring.bpmn.dmn.model.dmn16.Decision;
import de.nemeses.spring.bpmn.dmn.model.dmn16.DecisionTable;
import de.nemeses.spring.bpmn.dmn.model.dmn16.Definitions;
import de.nemeses.spring.bpmn.dmn.model.dmn16.InformationRequirement;
import de.nemeses.spring.bpmn.dmn.model.dmn16.LiteralExpression;
import de.nemeses.spring.bpmn.exec.ConditionEvaluator;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import jakarta.xml.bind.JAXBElement;

/**
 * One evaluation of a decision with the decisions it requires, each of which is evaluated once.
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
     * @throws ProcessEngineException if the language is not SpEL or the expression cannot be evaluated
     */
    Object value(final String description, final String language, final String text, final Map<String, Object> scope)
            throws ProcessEngineException {
        final String effective = language == null ? this.document.getExpressionLanguage() : language;
        if (!ConditionEvaluator.SPEL_LANGUAGE.equals(effective)) {
            throw new ProcessEngineException("The " + description + " uses expression language '" + effective
                    + "', which is not supported; use SpEL and select it with expressionLanguage=\""
                    + ConditionEvaluator.SPEL_LANGUAGE + "\".");
        }
        return this.evaluator.value(description, text == null ? "" : text, scope);
    }
}
