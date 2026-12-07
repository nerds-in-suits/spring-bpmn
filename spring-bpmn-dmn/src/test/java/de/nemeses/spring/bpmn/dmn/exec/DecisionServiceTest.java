package de.nemeses.spring.bpmn.dmn.exec;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import de.nemeses.spring.bpmn.dmn.DmnAutoConfiguration;
import de.nemeses.spring.bpmn.dmn.InMemoryDecisionDefinitionService;
import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinition;
import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinitionService;
import de.nemeses.spring.bpmn.exec.ConditionEvaluator;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;

@SpringBootTest(classes = DecisionServiceTest.TestConfig.class)
class DecisionServiceTest {

    private static final String SPEL = " expressionLanguage=\"" + ConditionEvaluator.SPEL_LANGUAGE + "\"";

    @Autowired
    private DecisionDefinitionService definitions;

    @Autowired
    private DecisionService service;

    private Object evaluate(final String language, final String content, final Map<String, Object> variables)
            throws ProcessEngineException {
        this.definitions.register(new Definition("D", null,
                "<definitions xmlns=\"https://www.omg.org/spec/DMN/20240513/MODEL/\" name=\"n\" namespace=\"urn:own\""
                        + language + ">" + content + "</definitions>"));
        return this.service.evaluate("D", variables);
    }

    private static String literal(final String text) {
        return "<literalExpression><text>" + text + "</text></literalExpression>";
    }

    private static String rule(final String input, final String... outputs) {
        final StringBuilder xml = new StringBuilder("<rule><inputEntry><text>" + input + "</text></inputEntry>");
        for (final String output : outputs) {
            xml.append("<outputEntry><text>").append(output).append("</text></outputEntry>");
        }
        return xml.append("</rule>").toString();
    }

    private Object table(final String attributes, final String outputs, final int amount, final String... rules)
            throws ProcessEngineException {
        return this.evaluate(SPEL, "<decision name=\"D\"><decisionTable " + attributes
                + "><input><inputExpression><text>amount</text></inputExpression></input>" + outputs
                + String.join("", rules) + "</decisionTable></decision>", Map.of("amount", amount));
    }

    /**
     * Evaluates a table of three rules, the last of which matches only amounts above 10.
     */
    private Object threeRules(final String attributes, final int amount) throws ProcessEngineException {
        return this.table(attributes, "<output><outputValues><text>30, 20, 10</text></outputValues></output>", amount,
                DecisionServiceTest.rule("cellInput > 0", "10"), DecisionServiceTest.rule("cellInput > 0", "20"),
                DecisionServiceTest.rule("cellInput > 10", "30"));
    }

    @Test
    void evaluatesLiteralExpression() throws ProcessEngineException {
        Assertions.assertEquals(6, this.evaluate(SPEL,
                "<decision name=\"D\">" + DecisionServiceTest.literal("amount * 2") + "</decision>",
                Map.of("amount", 3)));
    }

    @Test
    void languageOfExpressionPrecedesDocument() throws ProcessEngineException {
        Assertions.assertEquals(1, this.evaluate("",
                "<decision name=\"D\"><literalExpression" + SPEL + "><text>1</text></literalExpression></decision>",
                Map.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", " expressionLanguage=\"https://www.omg.org/spec/DMN/20240513/FEEL/\"",
        " expressionLanguage=\"https://www.omg.org/spec/DMN/20191111/FEEL/\"", " expressionLanguage=\"feel\"" })
    void evaluatesFeelByDefault(final String language) throws ProcessEngineException {
        Assertions.assertEquals(new BigDecimal("0.5"), this.evaluate(language, "<decision name=\"D\">"
                + DecisionServiceTest.literal("1 / 2") + "</decision>", Map.of()));
    }

    @Test
    void rejectsOtherLanguages() {
        final ProcessEngineException e = Assertions.assertThrows(ProcessEngineException.class,
                () -> this.evaluate(" expressionLanguage=\"urn:other\"", "<decision name=\"D\">"
                        + DecisionServiceTest.literal("1") + "</decision>", Map.of()));
        Assertions.assertTrue(e.getMessage().contains("urn:other"), e.getMessage());
        Assertions.assertTrue(e.getMessage().contains(ConditionEvaluator.SPEL_LANGUAGE), e.getMessage());
    }

    @Test
    void passesResultsOfRequiredDecisions() throws ProcessEngineException {
        final String require = "<informationRequirement><requiredDecision href=\"#%s\"/></informationRequirement>";
        final String document = "<decision name=\"D\">" + require.formatted("a") + require.formatted("b")
                + DecisionServiceTest.literal("['Risk category'] + b") + "</decision>"
                + "<decision id=\"a\" name=\"Risk category\">" + require.formatted("b")
                + DecisionServiceTest.literal("b * 10") + "</decision>"
                + "<decision id=\"b\" name=\"B\"><variable name=\"b\"/>" + DecisionServiceTest.literal("amount + 1")
                + "</decision>";
        Assertions.assertEquals(22, this.evaluate(SPEL, document, Map.of("amount", 1)));
    }

    @Test
    void rejectsCyclesAndUnknownRequirements() {
        for (final String href : List.of("#d", "#missing")) {
            Assertions.assertThrows(ProcessEngineException.class, () -> this.evaluate(SPEL,
                    "<decision id=\"d\" name=\"D\"><informationRequirement><requiredDecision href=\"" + href
                            + "\"/></informationRequirement>" + DecisionServiceTest.literal("1") + "</decision>",
                    Map.of()));
        }
    }

    @Test
    void rejectsUnsupportedElements() {
        for (final String element : List.of("context", "list", "relation")) {
            final ProcessEngineException e = Assertions.assertThrows(ProcessEngineException.class,
                    () -> this.evaluate(SPEL, "<decision name=\"D\"><" + element + "/></decision>", Map.of()));
            Assertions.assertTrue(e.getMessage().contains(element), e.getMessage());
        }
        Assertions.assertThrows(ProcessEngineException.class, () -> this.service.evaluate("missing", Map.of()));
    }

    @ParameterizedTest
    @CsvSource({ "FIRST, 10", "PRIORITY, 30", "RULE ORDER, '[10, 20, 30]'", "OUTPUT ORDER, '[30, 20, 10]'",
        "COLLECT, '[10, 20, 30]'" })
    void appliesHitPolicy(final String hitPolicy, final String expected) throws ProcessEngineException {
        Assertions.assertEquals(expected, this.threeRules("hitPolicy=\"" + hitPolicy + "\"", 11).toString());
        Assertions.assertNull(this.threeRules("hitPolicy=\"" + hitPolicy + "\"", 0));
    }

    @Test
    void aggregates() throws ProcessEngineException {
        Assertions.assertEquals(new BigDecimal(60), this.threeRules("hitPolicy=\"COLLECT\" aggregation=\"SUM\"", 11));
        Assertions.assertEquals(3, this.threeRules("hitPolicy=\"COLLECT\" aggregation=\"COUNT\"", 11));
        Assertions.assertEquals(10, this.threeRules("hitPolicy=\"COLLECT\" aggregation=\"MIN\"", 11));
        Assertions.assertEquals(30, this.threeRules("hitPolicy=\"COLLECT\" aggregation=\"MAX\"", 11));
        Assertions.assertThrows(ProcessEngineException.class,
                () -> this.table("hitPolicy=\"COLLECT\" aggregation=\"SUM\"", "<output/>", 1,
                        DecisionServiceTest.rule("-", "'text'")));
    }

    @Test
    void uniqueRejectsSeveralMatches() throws ProcessEngineException {
        final String[] rules = {DecisionServiceTest.rule("cellInput > 5", "'high'"),
            DecisionServiceTest.rule("cellInput &lt; 7", "'low'") };
        Assertions.assertEquals("high", this.table("", "<output/>", 8, rules));
        Assertions.assertEquals("low", this.table("", "<output/>", 2, rules));
        Assertions.assertThrows(ProcessEngineException.class, () -> this.table("", "<output/>", 6, rules));
    }

    @Test
    void anyRejectsDifferentOutputs() throws ProcessEngineException {
        final String any = "hitPolicy=\"ANY\"";
        Assertions.assertEquals(1, this.table(any, "<output/>", 1, DecisionServiceTest.rule("-", "1"),
                DecisionServiceTest.rule("", "1")));
        Assertions.assertThrows(ProcessEngineException.class, () -> this.table(any, "<output/>", 1,
                DecisionServiceTest.rule("-", "1"), DecisionServiceTest.rule("-", "2")));
    }

    @Test
    void returnsDefaultOutput() throws ProcessEngineException {
        Assertions.assertEquals("none", this.table("",
                "<output><defaultOutputEntry><text>'none'</text></defaultOutputEntry></output>", 1,
                DecisionServiceTest.rule("cellInput > 1", "'some'")));
    }

    @Test
    void returnsSeveralOutputsAsMap() throws ProcessEngineException {
        final String outputs = "<output name=\"risk\"><outputValues><text>\"HIGH\", \"LOW\"</text></outputValues>"
                + "</output><output name=\"reason\"/><output name=\"level\"><outputValues><text>2, 1</text>"
                + "</outputValues></output>";
        Assertions.assertEquals(
                List.of(Map.of("risk", "HIGH", "reason", "b", "level", 2),
                        Map.of("risk", "HIGH", "reason", "c", "level", 1),
                        Map.of("risk", "LOW", "reason", "a", "level", 2)),
                this.table("hitPolicy=\"OUTPUT ORDER\"", outputs, 1,
                        DecisionServiceTest.rule("-", "'LOW'", "'a'", "2"),
                        DecisionServiceTest.rule("-", "'HIGH'", "'c'", "1"),
                        DecisionServiceTest.rule("-", "'HIGH'", "'b'", "2")));
    }

    @Test
    void rejectsInputValues() {
        final ProcessEngineException e = Assertions.assertThrows(ProcessEngineException.class,
                () -> this.evaluate(SPEL, "<decision name=\"D\"><decisionTable><input><inputExpression><text>1</text>"
                        + "</inputExpression><inputValues><text>1, 2</text></inputValues></input><output/>"
                        + DecisionServiceTest.rule("-", "1") + "</decisionTable></decision>", Map.of()));
        Assertions.assertTrue(e.getMessage().contains("inputValues"), e.getMessage());
    }

    @Test
    void rejectsInvalidTables() {
        Assertions.assertThrows(ProcessEngineException.class,
                () -> this.table("", "<output/>", 1, DecisionServiceTest.rule("cellInput", "1")));
        Assertions.assertThrows(ProcessEngineException.class,
                () -> this.table("", "<output/>", 1, DecisionServiceTest.rule("-", "1", "2")));
        Assertions.assertThrows(ProcessEngineException.class,
                () -> this.table("hitPolicy=\"PRIORITY\"", "<output/>", 1, DecisionServiceTest.rule("-", "1")));
        Assertions.assertThrows(ProcessEngineException.class,
                () -> this.table("hitPolicy=\"PRIORITY\"",
                        "<output><outputValues><text>2</text></outputValues></output>", 1,
                        DecisionServiceTest.rule("-", "1")));
    }

    /**
     * A definition to register.
     */
    private record Definition(String name, Date createdDate, String dmnXml) implements DecisionDefinition {
    }

    /**
     * Test application.
     */
    @Configuration
    @Import({ ConditionEvaluator.class, InMemoryDecisionDefinitionService.class })
    @ImportAutoConfiguration(DmnAutoConfiguration.class)
    static class TestConfig {
    }
}
