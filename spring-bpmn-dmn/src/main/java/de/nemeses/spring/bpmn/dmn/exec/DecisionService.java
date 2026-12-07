package de.nemeses.spring.bpmn.dmn.exec;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import de.nemeses.spring.bpmn.dmn.DmnParseException;
import de.nemeses.spring.bpmn.dmn.DmnParser;
import de.nemeses.spring.bpmn.dmn.model.dmn16.Definitions;
import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinitionService;
import de.nemeses.spring.bpmn.dmn.repository.NoSuchDecisionDefinitionException;
import de.nemeses.spring.bpmn.exec.ConditionEvaluator;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;

/**
 * Evaluates registered DMN decisions.
 * <p>
 * Supported are decision tables, literal expressions and required decisions of the same document; anything else fails,
 * except types ({@code typeRef}, {@code itemDefinition}), which are ignored.
 * Expressions are FEEL, the default of DMN, if neither the expression nor the document selects another language (also
 * with the FEEL URI of DMN 1.1 to 1.6 or {@code feel}). {@link de.nemeses.spring.bpmn.dmn.feel.FeelDmnPreProcessor}
 * converts FEEL to SpEL when the document is parsed, so invalid or unsupported FEEL already fails on registration;
 * error messages of the evaluation name the FEEL text. Numbers in FEEL are exact decimals ({@link java.math.BigDecimal},
 * {@code 1 / 2} is {@code 0.5}), dates, times and durations are {@code java.time} values, and a string that meets one of
 * them, e.g. a date read from a process variable, is parsed as its type.
 * <p>
 * Alternatively, {@code expressionLanguage="https://nemeses.de/spring-bpmn/spel"} selects SpEL with the restrictions of
 * {@link ConditionEvaluator}; any other language fails.
 * <p>
 * The expressions of a decision see the given variables and the results of the decisions it requires directly, each
 * under the name of its {@code variable}, else of the decision. In SpEL, a name that is no identifier is read as
 * {@code ['Risk category']}; in FEEL, a name with spaces must be declared as an {@code inputData} or decision of the
 * document. An {@code inputData} of the document whose name (of its {@code variable}, else its own) is not among the
 * variables is {@code null}, because process variables cannot be {@code null}; any other unknown name fails.
 * <p>
 * The output of a decision table rule is its value if the table has one output, else a map of the output names to their
 * values:
 * <ul>
 * <li>An input entry is FEEL unary tests on the value of its input, e.g. {@code > 5}, {@code [1..10]},
 * {@code "gold", "silver"} or {@code not("gold")}; in SpEL, it is a boolean expression that reads the value as
 * {@code cellInput}, e.g. {@code cellInput > 5}. {@code -} and an empty entry always match.</li>
 * <li>{@code UNIQUE}, {@code ANY}, {@code PRIORITY} and {@code FIRST} return the output of one rule;
 * {@code RULE ORDER}, {@code OUTPUT ORDER} and {@code COLLECT} the list of the outputs of all matching rules.</li>
 * <li>{@code COLLECT} with an aggregation returns one value: {@code SUM} a {@link java.math.BigDecimal}, {@code COUNT}
 * an {@link Integer}, {@code MIN} and {@code MAX} one of the outputs.</li>
 * <li>{@code PRIORITY} and {@code OUTPUT ORDER} need {@code outputValues}: comma-separated expressions, highest
 * priority first, e.g. {@code "HIGH", "LOW"}; an output is found among them by equality, where numbers match
 * regardless of their type and scale.</li>
 * <li>If no rule matches, the result is the default output, else {@code null}, with every hit policy.</li>
 * </ul>
 */
public class DecisionService {

    private final DecisionDefinitionService definitions;
    private final DmnParser parser;
    private final ConditionEvaluator evaluator;

    DecisionService(final DecisionDefinitionService definitions, final DmnParser parser,
            final ConditionEvaluator evaluator) {
        this.definitions = definitions;
        this.parser = parser;
        this.evaluator = evaluator;
    }

    /**
     * Evaluates the latest version of a decision.
     *
     * @param name the name of the decision
     * @param variables the variables visible to its expressions, e.g. the input data
     * @return the result, may be {@code null}
     * @throws ProcessEngineException if no decision of that name exists or it cannot be evaluated
     */
    public Object evaluate(final String name, final Map<String, Object> variables) throws ProcessEngineException {
        try {
            final String xml = this.definitions.retrieveLatest(name).dmnXml();
            final Definitions document = this.parser
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            return new DecisionEvaluation(document, this.evaluator, variables).evaluate(name);
        } catch (final NoSuchDecisionDefinitionException | DmnParseException e) {
            throw new ProcessEngineException("Cannot evaluate decision '" + name + "'.", e);
        }
    }
}
