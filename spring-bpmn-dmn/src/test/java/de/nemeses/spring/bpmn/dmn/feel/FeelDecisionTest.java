package de.nemeses.spring.bpmn.dmn.feel;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.HashMap;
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
import de.nemeses.spring.bpmn.dmn.DmnParseException;
import de.nemeses.spring.bpmn.dmn.DmnParser;
import de.nemeses.spring.bpmn.dmn.InMemoryDecisionDefinitionService;
import de.nemeses.spring.bpmn.dmn.exec.DecisionService;
import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinition;
import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinitionService;
import de.nemeses.spring.bpmn.exec.ConditionEvaluator;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * FEEL expressions and unary tests of decisions.
 */
@SpringBootTest(classes = FeelDecisionTest.TestConfig.class)
class FeelDecisionTest {

    private static final String DMN_16 = "https://www.omg.org/spec/DMN/20240513/MODEL/";

    @Autowired
    private DecisionDefinitionService definitions;

    @Autowired
    private DecisionService service;

    @Autowired
    private DmnParser parser;

    private Object evaluate(final String namespace, final String content, final Map<String, Object> variables)
            throws ProcessEngineException {
        this.definitions.register(new Definition("D", null, "<definitions xmlns=\"" + namespace
                + "\" id=\"d\" name=\"n\" namespace=\"urn:own\">" + content + "</definitions>"));
        return this.service.evaluate("D", variables);
    }

    private static String decision(final String expression) {
        return "<decision id=\"D\" name=\"D\"><literalExpression><text><![CDATA[" + expression
                + "]]></text></literalExpression></decision>";
    }

    private Object feel(final String expression, final Map<String, Object> variables) throws ProcessEngineException {
        return this.evaluate(DMN_16, FeelDecisionTest.decision(expression), variables);
    }

    private Object feel(final String expression) throws ProcessEngineException {
        return this.feel(expression, Map.of());
    }

    /**
     * @return the result of a table that outputs {@code "yes"} if the input entry matches the input {@code x}
     */
    private Object matches(final String entry, final Map<String, Object> variables) throws ProcessEngineException {
        return this.evaluate(DMN_16, "<decision id=\"D\" name=\"D\"><decisionTable><input><inputExpression>"
                + "<text>x</text></inputExpression></input><output/><rule><inputEntry><text><![CDATA[" + entry
                + "]]></text></inputEntry><outputEntry><text>\"yes\"</text></outputEntry></rule></decisionTable>"
                + "</decision>", variables);
    }

    private ProcessEngineException fails(final String expression, final Map<String, Object> variables) {
        final ProcessEngineException e = Assertions.assertThrows(ProcessEngineException.class,
                () -> this.feel(expression, variables));
        Assertions.assertTrue(e.getMessage().contains(expression), e.getMessage());
        return e;
    }

    /**
     * Asserts that a document with the expression cannot be parsed, and therefore not be registered.
     */
    private DmnParseException parseFails(final String content, final String expression) {
        final String xml = "<definitions xmlns=\"" + DMN_16 + "\" id=\"d\" name=\"n\" namespace=\"urn:own\">" + content
                + "</definitions>";
        final DmnParseException e = Assertions.assertThrows(DmnParseException.class,
                () -> this.parser.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))));
        Assertions.assertTrue(e.getMessage().contains("'" + expression + "'"), e.getMessage());
        return e;
    }

    private static void assertNumber(final String expected, final Object actual) {
        Assertions.assertInstanceOf(BigDecimal.class, actual);
        Assertions.assertEquals(0, new BigDecimal(expected).compareTo((BigDecimal) actual), actual.toString());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "1 / 2 | 0.5", "0.1 + 0.2 | 0.3", "2 ** 3 | 8", "-(1 - 3) * 2 | 4",
        "amount * 2 | 6", "ratio + 1 | 2.5", "big / 3 | 3", "count - 1 | 9", "customer.age + 1 | 43",
        "Risk category * 2 | 4", "if amount > 2 then 1 else 0 | 1", "if null then 1 else 0 | 0" })
    void calculatesExactDecimals(final String expression, final String expected) throws ProcessEngineException {
        FeelDecisionTest.assertNumber(expected, this.evaluate(DMN_16, "<inputData id=\"r\" name=\"Risk category\"/>"
                + FeelDecisionTest.decision(expression), Map.of("amount", 3, "ratio", 1.5, "big",
                        new BigDecimal("9.0"), "count", 10L, "customer", Map.of("age", 42), "Risk category", 2)));
    }

    @Test
    void readsDeclaredNamesWithSpaces() throws ProcessEngineException {
        final String document = "<inputData id=\"i\" name=\"Annual income\"><variable name=\"Annual income\"/>"
                + "</inputData><decision id=\"b\" name=\"Base rate\"><literalExpression><text>2</text>"
                + "</literalExpression></decision><decision id=\"D\" name=\"D\"><informationRequirement>"
                + "<requiredDecision href=\"#b\"/></informationRequirement><literalExpression>"
                + "<text>Annual income * Base rate</text></literalExpression></decision>";
        FeelDecisionTest.assertNumber("200", this.evaluate(DMN_16, document, Map.of("Annual income", 100)));
    }

    @Test
    void rejectsUndeclaredNamesWithSpaces() {
        final DmnParseException e = this.parseFails(FeelDecisionTest.decision("Risk category * 2"),
                "Risk category * 2");
        Assertions.assertTrue(e.getMessage().contains("'Risk category' is not declared"), e.getMessage());
        Assertions.assertTrue(e.getMessage().contains("expression of decision 'D'"), e.getMessage());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "1.0 = 1 | true", "1 != 2 | true", "amount between 1 and 3 | true",
        "amount in [1..3) | false", "amount in (1, 2, 3) | true", "amount in < 5 | true", "amount in [3, 4] | true",
        "\"b\" > \"a\" | true", "true and false | false", "false or true | true", "not(true) | false",
        "null = null | true", "amount = null | false", "[1, 2] = [1.0, 2] | true" })
    void comparesAndCombines(final String expression, final boolean expected) throws ProcessEngineException {
        Assertions.assertEquals(expected, this.feel(expression, Map.of("amount", 3)));
    }

    @ParameterizedTest
    @ValueSource(strings = { "null < 5", "true and null", "null or false", "not(1)", "\"a\" < 1", "1 / 0", "1 + \"a\"" })
    void yieldsNullForUndefinedOperations(final String expression) throws ProcessEngineException {
        Assertions.assertNull(this.feel(expression));
    }

    @Test
    void evaluatesStringsListsAndNull() throws ProcessEngineException {
        Assertions.assertEquals("a\"b'c", this.feel("\"a\" + \"\\\"b'c\""));
        Assertions.assertEquals(List.of("x", true), this.feel("[\"x\", true]"));
        Assertions.assertEquals(List.of(), this.feel("[]"));
        Assertions.assertNull(this.feel("null"));
        Assertions.assertNull(this.feel("customer.missing", Map.of("customer", Map.of())));
    }

    @Test
    void calculatesWithDatesTimesAndDurations() throws ProcessEngineException {
        Assertions.assertEquals(LocalDate.of(2026, 2, 1), this.feel("date(\"2026-01-31\") + duration(\"P1D\")"));
        Assertions.assertEquals(LocalDate.of(2026, 2, 28), this.feel("@\"2026-01-31\" + @\"P1M\""));
        Assertions.assertEquals(LocalDate.of(2026, 1, 31), this.feel("date(2026, 1, 31)"));
        Assertions.assertEquals(Duration.ofMinutes(90), this.feel(
                "date and time(\"2026-01-01T10:00:00\") - date and time(\"2026-01-01T08:30:00\")"));
        Assertions.assertEquals(Duration.ofDays(2), this.feel("date(\"2026-01-03\") - date(\"2026-01-01\")"));
        Assertions.assertEquals(Duration.ofDays(3), this.feel("duration(\"P1D\") * 2 + duration(\"PT24H\")"));
        Assertions.assertEquals(Period.ofYears(1), this.feel("duration(\"P6M\") * 2"));
        Assertions.assertEquals(Period.of(1, 8, 0),
                this.feel("years and months duration(date(\"2011-12-22\"), date(\"2013-08-24\"))"));
        Assertions.assertEquals(LocalTime.of(11, 0), this.feel("time(\"10:00:00\") + duration(\"PT1H\")"));
        Assertions.assertEquals(LocalDateTime.of(2026, 1, 1, 10, 0), this.feel("date and time(\"2026-01-01T10:00:00\")"));
        Assertions.assertEquals(OffsetDateTime.of(2026, 1, 1, 10, 0, 0, 0, ZoneOffset.UTC),
                this.feel("date and time(date(\"2026-01-01\"), time(\"10:00:00Z\"))"));
        FeelDecisionTest.assertNumber("2", this.feel("duration(\"P1D\") / duration(\"PT12H\")"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "date(\"2026-01-01\") < date(\"2026-01-02\") | true",
        "time(\"10:00:00\") >= time(\"11:00:00\") | false", "duration(\"P1Y\") > duration(\"P11M\") | true",
        "duration(\"P1D\") = duration(\"PT24H\") | true",
        "date and time(\"2026-01-01T10:00:00+01:00\") = date and time(\"2026-01-01T09:00:00Z\") | true",
        "date and time(\"2026-01-01T10:00:00@Europe/Berlin\") = @\"2026-01-01T09:00:00Z\" | true",
        "date(\"2026-01-01\") in [date(\"2025-12-01\")..date(\"2026-02-01\")] | true",
        "date(\"2026-01-31\").year = 2026 | true", "date(\"2026-01-31\").weekday = 6 | true",
        "duration(\"P1DT2H\").hours = 2 | true", "duration(\"P1Y2M\").months = 2 | true",
        "date and time(\"2026-01-01T10:00:00+01:00\").time offset = duration(\"PT1H\") | true" })
    void comparesDatesTimesAndDurations(final String expression, final boolean expected)
            throws ProcessEngineException {
        Assertions.assertEquals(expected, this.feel(expression));
    }

    @Test
    void parsesStringsThatMeetDatesTimesAndDurations() throws ProcessEngineException {
        final Map<String, Object> variables = Map.of("birthday", "2000-01-31", "start", "2026-01-01T10:00:00",
                "wait", "PT1H", "alarm", "07:30:00");
        Assertions.assertEquals(true, this.feel("birthday < date(\"2026-01-01\")", variables));
        Assertions.assertEquals(true, this.feel("date(\"2026-01-01\") > birthday", variables));
        Assertions.assertEquals(LocalDate.of(2001, 1, 31), this.feel("birthday + duration(\"P1Y\")", variables));
        Assertions.assertEquals(LocalDateTime.of(2026, 1, 1, 11, 0),
                this.feel("date and time(start) + wait", variables));
        Assertions.assertEquals(Duration.ofHours(10), this.feel("start - date(\"2026-01-01\")", variables));
        Assertions.assertEquals("2026-01-01T10:00:00PT1H", this.feel("start + wait", variables));
        Assertions.assertEquals(Duration.ofDays(1), this.feel("date(\"2000-02-01\") - birthday", variables));
        Assertions.assertEquals(true, this.feel("alarm < time(\"08:00:00\")", variables));
        Assertions.assertEquals(true, this.feel("wait = duration(\"PT60M\")", variables));
        Assertions.assertEquals(true, this.feel("birthday.year = 2000", variables));
        Assertions.assertEquals(true, this.feel("birthday = \"2000-01-31\"", variables));
        Assertions.assertEquals("yes", this.matches("< date(\"2026-01-01\")", Map.of("x", "2000-01-31")));
        Assertions.assertEquals("yes", this.matches("[date(\"2000-01-01\")..date(\"2000-12-31\")]",
                Map.of("x", "2000-01-31")));
    }

    @Test
    void parsesStringsAfterJsonRoundTrip() throws ProcessEngineException {
        final ObjectMapper mapper = new ObjectMapper();
        final Map<String, Object> variables = mapper.readValue(mapper.writeValueAsString(Map.of("birthday",
                LocalDate.of(2000, 1, 31), "start", LocalDateTime.of(2026, 1, 1, 10, 0))),
                new TypeReference<Map<String, Object>>() {
                });
        Assertions.assertInstanceOf(String.class, variables.get("birthday"));
        Assertions.assertEquals(true, this.feel("birthday < date(\"2026-01-01\")", variables));
        Assertions.assertEquals(LocalDateTime.of(2026, 1, 1, 11, 0),
                this.feel("start + duration(\"PT1H\")", variables));
    }

    @ParameterizedTest
    @ValueSource(strings = { "birthday < date(\"2026-01-01\")", "birthday + duration(\"P1D\")", "birthday.year" })
    void rejectsUnparseableStrings(final String expression) {
        final ProcessEngineException e = this.fails(expression, Map.of("birthday", "someday"));
        Assertions.assertTrue(e.getMessage().contains("'someday'"), e.getMessage());
    }

    @Test
    void readsMissingInputDataAsNull() throws ProcessEngineException {
        final String document = "<inputData id=\"i\" name=\"Income\"><variable name=\"income\"/></inputData>"
                + "<decision id=\"D\" name=\"D\"><literalExpression><text>income = null</text></literalExpression>"
                + "</decision>";
        Assertions.assertEquals(true, this.evaluate(DMN_16, document, Map.of()));
        Assertions.assertEquals(false, this.evaluate(DMN_16, document, Map.of("income", 1)));
        final ProcessEngineException e = this.fails("salary + 1", Map.of());
        Assertions.assertTrue(e.getMessage().contains("salary"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = { "substring(\"abc\", 2)", "now()", "for x in [1, 2] return x", "some x in [1] satisfies x > 0",
        "every x in [1] satisfies x > 0", "{a: 1}", "[1, 2][item > 1]", "1 instance of number",
        "function(x) x + 1" })
    void rejectsUnsupportedFeel(final String expression) {
        final DmnParseException e = this.parseFails(FeelDecisionTest.decision(expression), expression);
        Assertions.assertTrue(e.getMessage().contains("not supported"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = { "1 +", "(1", "\"open", "date(\"2026-01-01\", 1)" })
    void rejectsInvalidFeel(final String expression) {
        this.parseFails(FeelDecisionTest.decision(expression), expression);
    }

    @Test
    void rejectsUnsupportedFeelInInputEntries() {
        final DmnParseException e = this.parseFails("<decision id=\"D\" name=\"D\"><decisionTable><input>"
                + "<inputExpression><text>x</text></inputExpression></input><output/><rule><inputEntry>"
                + "<text>&lt; now()</text></inputEntry><outputEntry><text>1</text></outputEntry></rule>"
                + "</decisionTable></decision>", "< now()");
        Assertions.assertTrue(e.getMessage().contains("input entry of decision 'D'"), e.getMessage());
        Assertions.assertTrue(e.getMessage().contains("FEEL the function 'now' is not supported"), e.getMessage());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "-|7|yes", "> 5|7|yes", "> 5|5|", "<= 5|5|yes", "!= 5|5|", "= 7|7|yes",
        "[1..10]|10|yes", "[1..10)|10|", "]1..10[|1|", "(1..10]|10|yes", "7|7.0|yes", "1, 7|7|yes", "1, 2|7|",
        "not(1, 2)|7|yes", "not(7)|7|", "\"gold\", \"silver\"|silver|yes", "not(\"gold\")|silver|yes",
        "? > 5 and ? < 10|7|yes", "? > 5|3|", "[5, 7]|7|yes", "> 5|null|", "null|null|yes", "x|7|yes",
        "> y|7|yes", "true|true|yes" })
    void matchesUnaryTests(final String entry, final String input, final String expected)
            throws ProcessEngineException {
        final Map<String, Object> variables = new HashMap<>(Map.of("y", 1));
        if (!"null".equals(input)) {
            variables.put("x", input.matches("[0-9.]+") ? new BigDecimal(input)
                    : "true".equals(input) ? Boolean.TRUE : input);
        }
        final String document = "<inputData id=\"x\" name=\"x\"/><decision id=\"D\" name=\"D\"><decisionTable>"
                + "<input><inputExpression><text>x</text></inputExpression></input><output/><rule><inputEntry><text>"
                + "<![CDATA[" + entry + "]]></text></inputEntry><outputEntry><text>\"yes\"</text></outputEntry>"
                + "</rule></decisionTable></decision>";
        Assertions.assertEquals(expected, this.evaluate(DMN_16, document, variables));
    }

    @Test
    void ordersByFeelOutputValues() throws ProcessEngineException {
        final String document = "<decision id=\"D\" name=\"D\"><decisionTable hitPolicy=\"OUTPUT ORDER\"><input>"
                + "<inputExpression><text>x</text></inputExpression></input><output><outputValues>"
                + "<text>3, 2.0, 1</text></outputValues></output>"
                + "<rule><inputEntry><text>-</text></inputEntry><outputEntry><text>1.0</text></outputEntry></rule>"
                + "<rule><inputEntry><text>-</text></inputEntry><outputEntry><text>3</text></outputEntry></rule>"
                + "<rule><inputEntry><text>&gt; 5</text></inputEntry><outputEntry><text>2</text></outputEntry></rule>"
                + "</decisionTable></decision>";
        Assertions.assertEquals("[3, 2, 1.0]", this.evaluate(DMN_16, document, Map.of("x", 7)).toString());
    }

    @Test
    void evaluatesTableOfCamundaModeler() throws ProcessEngineException {
        final String document = """
                <decision id="dish" name="D">
                  <decisionTable id="DecisionTable_1" hitPolicy="FIRST">
                    <input id="Input_1" label="Season">
                      <inputExpression id="InputExpression_1" typeRef="string"><text>season</text></inputExpression>
                    </input>
                    <input id="Input_2" label="Guest Count">
                      <inputExpression id="InputExpression_2" typeRef="integer"><text>guestCount</text>
                      </inputExpression>
                    </input>
                    <output id="Output_1" label="Dish" name="dish" typeRef="string"/>
                    <rule id="Rule_1">
                      <inputEntry id="UnaryTests_1"><text>"Fall"</text></inputEntry>
                      <inputEntry id="UnaryTests_2"><text>&lt;= 8</text></inputEntry>
                      <outputEntry id="LiteralExpression_1"><text>"Spareribs"</text></outputEntry>
                    </rule>
                    <rule id="Rule_2">
                      <inputEntry id="UnaryTests_3"><text>"Winter","Spring"</text></inputEntry>
                      <inputEntry id="UnaryTests_4"><text>[5..8]</text></inputEntry>
                      <outputEntry id="LiteralExpression_2"><text>"Steak"</text></outputEntry>
                    </rule>
                    <rule id="Rule_3">
                      <inputEntry id="UnaryTests_5"><text>not("Summer")</text></inputEntry>
                      <inputEntry id="UnaryTests_6"><text>&gt; 8</text></inputEntry>
                      <outputEntry id="LiteralExpression_3"><text>"Stew"</text></outputEntry>
                    </rule>
                    <rule id="Rule_4">
                      <inputEntry id="UnaryTests_7"><text></text></inputEntry>
                      <inputEntry id="UnaryTests_8"><text></text></inputEntry>
                      <outputEntry id="LiteralExpression_4"><text>"Salad"</text></outputEntry>
                    </rule>
                  </decisionTable>
                </decision>""";
        final String namespace = "https://www.omg.org/spec/DMN/20191111/MODEL/";
        Assertions.assertEquals("Spareribs",
                this.evaluate(namespace, document, Map.of("season", "Fall", "guestCount", 4)));
        Assertions.assertEquals("Steak",
                this.evaluate(namespace, document, Map.of("season", "Spring", "guestCount", 6)));
        Assertions.assertEquals("Stew", this.evaluate(namespace, document, Map.of("season", "Winter", "guestCount", 9)));
        Assertions.assertEquals("Salad",
                this.evaluate(namespace, document, Map.of("season", "Summer", "guestCount", 20)));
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
