package de.nemeses.spring.bpmn.dmn.exec;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ContextConsumer;

import de.nemeses.spring.bpmn.InMemoryProcessDefinitionService;
import de.nemeses.spring.bpmn.InMemoryProcessInstanceRepository;
import de.nemeses.spring.bpmn.InMemoryProcessStepRepository;
import de.nemeses.spring.bpmn.ProcessDefinitionAutoConfiguration;
import de.nemeses.spring.bpmn.RecordingTaskPersistence;
import de.nemeses.spring.bpmn.dmn.DmnAutoConfiguration;
import de.nemeses.spring.bpmn.dmn.InMemoryDecisionDefinitionService;
import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinition;
import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinitionService;
import de.nemeses.spring.bpmn.exec.BpmnNodeExecutor;
import de.nemeses.spring.bpmn.exec.ConditionEvaluator;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.NoSuchProcessStepException;
import de.nemeses.spring.bpmn.repository.ProcessDefinition;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import de.nemeses.spring.tasks.TaskConfiguration;
import de.nemeses.spring.tasks.TaskException;
import de.nemeses.spring.tasks.TaskPersistence;

/**
 * Executes {@code businessRuleTask}s step by step through the {@link BpmnNodeExecutor} with in-memory repositories,
 * recorded tasks and registered decisions.
 */
class BusinessRuleTaskInvokerTest {

    private static final String DEFINITIONS = "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
            + "xmlns:spring=\"" + BpmnNodeExecutor.NAMESPACE + "\" "
            + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" id=\"definitions\" targetNamespace=\"urn:t\">"
            + "<process id=\"p\">";

    /** Variables {@code amount}, {@code total} and {@code risk}. */
    private static final String DATA = "<dataObject id=\"amountData\" name=\"amount\"/>"
            + "<dataObject id=\"total\"/><dataObject id=\"riskData\" name=\"risk\"/>";

    /** Maps variable {@code total} to input {@code amount} and the result to variable {@code risk}. */
    private static final String MAPPING = BusinessRuleTaskInvokerTest.specification(
            "<dataInput id=\"in\" name=\"amount\"/>", "<dataInputRefs>in</dataInputRefs>")
            + "<dataInputAssociation><sourceRef>total</sourceRef><targetRef>in</targetRef></dataInputAssociation>"
            + "<dataOutputAssociation><sourceRef>out</sourceRef><targetRef>riskData</targetRef>"
            + "</dataOutputAssociation>";

    private final InMemoryProcessInstanceRepository instances = new InMemoryProcessInstanceRepository();
    private final InMemoryProcessStepRepository steps = new InMemoryProcessStepRepository(this.instances);
    private final RecordingTaskPersistence tasks = new RecordingTaskPersistence();

    /**
     * @return an {@code ioSpecification} with the inputs, one {@code dataOutput} {@code out} and the input set
     */
    private static String specification(final String inputs, final String inputSet) {
        return "<ioSpecification>" + inputs + "<dataOutput id=\"out\" name=\"result\"/><inputSet>" + inputSet
                + "</inputSet><outputSet><dataOutputRefs>out</dataOutputRefs></outputSet></ioSpecification>";
    }

    private static String rule(final String input, final String output) {
        return "<rule><inputEntry><text>" + input + "</text></inputEntry><outputEntry><text>" + output
                + "</text></outputEntry></rule>";
    }

    private static String literal(final String name, final String text) {
        return "<decision name=\"" + name + "\"><literalExpression><text>" + text + "</text></literalExpression>"
                + "</decision>";
    }

    private static void register(final DecisionDefinitionService definitions, final String name,
            final String decision) {
        definitions.register(new Decision(name, new Date(),
                "<definitions xmlns=\"https://www.omg.org/spec/DMN/20240513/MODEL/\" name=\"n\" namespace=\"urn:t\" "
                        + "expressionLanguage=\"" + ConditionEvaluator.SPEL_LANGUAGE + "\">" + decision
                        + "</definitions>"));
    }

    /**
     * @return an instance whose business rule task {@code brt} has the attributes and content and takes flow
     *         {@code f1} to end event {@code high} if {@code risk == 'HIGH'}, else default flow {@code f2} to end event
     *         {@code other}
     */
    private ProcessInstance instance(final Map<String, Object> variables, final String attributes,
            final String content) {
        final String bpmnXml = DEFINITIONS + DATA + "<startEvent id=\"s\"/><sequenceFlow id=\"f0\" sourceRef=\"s\" "
                + "targetRef=\"brt\"/><businessRuleTask id=\"brt\" default=\"f2\" " + attributes + ">"
                + content + "</businessRuleTask><endEvent id=\"high\"/><endEvent id=\"other\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"brt\" targetRef=\"high\"><conditionExpression "
                + "xsi:type=\"tFormalExpression\">${#risk == 'HIGH'}</conditionExpression></sequenceFlow>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"brt\" targetRef=\"other\"/></process></definitions>";
        return this.instances.create(new Process(bpmnXml), variables);
    }

    private ProcessInstance instance(final Map<String, Object> variables, final String content) {
        return this.instance(variables, "spring:decision=\"Risk category\"", content);
    }

    private void withEngine(final ContextConsumer<AssertableApplicationContext> test) {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ProcessDefinitionAutoConfiguration.class,
                        DmnAutoConfiguration.class))
                .withUserConfiguration(TaskConfiguration.class)
                .withBean(ProcessDefinitionService.class, InMemoryProcessDefinitionService::new)
                .withBean(ProcessInstanceRepository.class, () -> this.instances)
                .withBean(ProcessStepRepository.class, () -> this.steps)
                .withBean(TaskPersistence.class, () -> this.tasks)
                .withBean(DecisionDefinitionService.class, InMemoryDecisionDefinitionService::new)
                .run(context -> {
                    final DecisionDefinitionService definitions = context.getBean(DecisionDefinitionService.class);
                    BusinessRuleTaskInvokerTest.register(definitions, "Risk category",
                            "<decision name=\"Risk category\"><decisionTable hitPolicy=\"FIRST\"><input>"
                                    + "<inputExpression><text>amount</text></inputExpression></input><output/>"
                                    + BusinessRuleTaskInvokerTest.rule("cellInput > 100", "'HIGH'")
                                    + BusinessRuleTaskInvokerTest.rule("cellInput > 10", "'LOW'")
                                    + "</decisionTable></decision>");
                    BusinessRuleTaskInvokerTest.register(definitions, "Increment",
                            BusinessRuleTaskInvokerTest.literal("Increment", "amount + 1"));
                    BusinessRuleTaskInvokerTest.register(definitions, "Inputs",
                            BusinessRuleTaskInvokerTest.literal("Inputs", "#root"));
                    test.accept(context);
                });
    }

    private static void execute(final AssertableApplicationContext context, final ProcessStep step)
            throws TaskException {
        context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class).execute(step.id());
    }

    private ProcessStep execute(final AssertableApplicationContext context, final ProcessInstance instance)
            throws TaskException, NoSuchProcessInstanceException {
        final ProcessStep step = this.steps.create(instance.id(), "brt", null, null);
        BusinessRuleTaskInvokerTest.execute(context, step);
        return step;
    }

    /**
     * Asserts that executing the task fails with a message containing the text.
     */
    private void assertFails(final ProcessInstance instance, final String text) {
        this.withEngine(context -> {
            final ProcessStep step = this.steps.create(instance.id(), "brt", null, null);
            final TaskException e = Assertions.assertThrows(TaskException.class,
                    () -> BusinessRuleTaskInvokerTest.execute(context, step));
            final ProcessEngineException cause = Assertions.assertInstanceOf(ProcessEngineException.class,
                    e.getCause());
            Assertions.assertTrue(BusinessRuleTaskInvokerTest.messages(cause).contains(text),
                    BusinessRuleTaskInvokerTest.messages(cause));
            Assertions.assertTrue(this.triggered(context).isEmpty());
            Assertions.assertNull(this.steps.retrieve(step.id()).endDate());
        });
    }

    private static String messages(final Throwable error) {
        final StringBuilder text = new StringBuilder();
        for (Throwable current = error; current != null; current = current.getCause()) {
            text.append(current.getMessage()).append('\n');
        }
        return text.toString();
    }

    /**
     * @return the steps of all triggered tasks, in trigger order, as stored now
     */
    private List<ProcessStep> triggered(final AssertableApplicationContext context) {
        try {
            final BpmnNodeExecutor nodeTask = context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class);
            final List<ProcessStep> result = new ArrayList<>();
            for (final RecordingTaskPersistence.Recorded task : this.tasks.persisted()) {
                result.add(this.steps.retrieve(nodeTask.deserializePayload(task.payload())));
            }
            return result;
        } catch (final NoSuchProcessStepException e) {
            throw new AssertionError(e);
        }
    }

    private List<String> triggeredNodes(final AssertableApplicationContext context) {
        return this.triggered(context).stream().map(ProcessStep::nodeId).toList();
    }

    private Map<String, Object> variables(final ProcessInstance instance) throws NoSuchProcessInstanceException {
        return this.instances.retrieve(instance.id()).variables();
    }

    @ParameterizedTest
    @CsvSource({ "500, HIGH, high", "50, LOW, other" })
    void storesResultUsedByFollowingCondition(final int total, final String risk, final String next) {
        final ProcessInstance instance = this.instance(Map.of("total", total), MAPPING);
        this.withEngine(context -> {
            final ProcessStep step = this.execute(context, instance);

            Assertions.assertEquals(Map.of("total", total, "risk", risk), this.variables(instance));
            Assertions.assertEquals(List.of(next), this.triggeredNodes(context));
            Assertions.assertNotNull(this.steps.retrieve(step.id()).endDate());
        });
    }

    @Test
    void decisionSeesOnlyInputs() {
        final ProcessInstance instance = this.instance(Map.of("total", 1, "amount", 2, "other", 3),
                "spring:decision=\"Inputs\"", MAPPING);
        this.withEngine(context -> {
            this.execute(context, instance);

            Assertions.assertEquals(Map.of("amount", 1), this.variables(instance).get("risk"));
        });
    }

    @Test
    void nullResultRemovesVariable() {
        final ProcessInstance instance = this.instance(Map.of("total", 1, "risk", "HIGH"), MAPPING);
        this.withEngine(context -> {
            this.execute(context, instance);

            Assertions.assertEquals(Map.of("total", 1), this.variables(instance));
            Assertions.assertEquals(List.of("other"), this.triggeredNodes(context));
        });
    }

    @Test
    void copiesValuesOfTransformations() {
        final ProcessInstance instance = this.instance(Map.of("total", 30),
                BusinessRuleTaskInvokerTest.specification("<dataInput id=\"in\" name=\"amount\"/>",
                        "<dataInputRefs>in</dataInputRefs>")
                        + "<dataInputAssociation><targetRef>in</targetRef>"
                        + "<transformation>${total * 10}</transformation></dataInputAssociation>"
                        + "<dataOutputAssociation><sourceRef>out</sourceRef><targetRef>riskData</targetRef>"
                        + "</dataOutputAssociation>"
                        + "<dataOutputAssociation><targetRef>amountData</targetRef>"
                        + "<transformation>result + '!' + total</transformation></dataOutputAssociation>");
        this.withEngine(context -> {
            this.execute(context, instance);

            Assertions.assertEquals(Map.of("total", 30, "risk", "HIGH", "amount", "HIGH!30"),
                    this.variables(instance));
            Assertions.assertEquals(List.of("high"), this.triggeredNodes(context));
        });
    }

    @Test
    void leavesOutMissingOptionalInput() {
        final String content = BusinessRuleTaskInvokerTest.specification(
                "<dataInput id=\"in\" name=\"amount\"/><dataInput id=\"unmapped\"/>",
                "<dataInputRefs>in</dataInputRefs><dataInputRefs>unmapped</dataInputRefs>"
                        + "<optionalInputRefs>in</optionalInputRefs><optionalInputRefs>unmapped</optionalInputRefs>")
                + "<dataInputAssociation><sourceRef>total</sourceRef><targetRef>in</targetRef></dataInputAssociation>"
                + "<dataOutputAssociation><sourceRef>out</sourceRef><targetRef>riskData</targetRef>"
                + "</dataOutputAssociation>";
        final ProcessInstance missing = this.instance(Map.of(), "spring:decision=\"Inputs\"", content);
        final ProcessInstance present = this.instance(Map.of("total", 1), "spring:decision=\"Inputs\"", content);
        this.withEngine(context -> {
            this.execute(context, missing);
            this.execute(context, present);

            Assertions.assertEquals(Map.of("risk", Map.of()), this.variables(missing));
            Assertions.assertEquals(Map.of("total", 1, "risk", Map.of("amount", 1)), this.variables(present));
        });
    }

    @Test
    void standardLoopEvaluatesDecisionPerIteration() {
        final ProcessInstance instance = this.instance(Map.of("amount", 0), "spring:decision=\"Increment\"",
                BusinessRuleTaskInvokerTest.specification("<dataInput id=\"in\" name=\"amount\"/>",
                        "<dataInputRefs>in</dataInputRefs>")
                        + "<dataInputAssociation><sourceRef>amountData</sourceRef><targetRef>in</targetRef>"
                        + "</dataInputAssociation><dataOutputAssociation><sourceRef>out</sourceRef>"
                        + "<targetRef>amountData</targetRef></dataOutputAssociation>"
                        + "<standardLoopCharacteristics><loopCondition>amount &lt; 3</loopCondition>"
                        + "</standardLoopCharacteristics>");
        this.withEngine(context -> {
            this.execute(context, instance);

            Assertions.assertEquals(Map.of("amount", 3), this.variables(instance));
            Assertions.assertEquals(List.of("other"), this.triggeredNodes(context));
        });
    }

    @Test
    void multiInstanceLoopEvaluatesDecisionPerInstance() {
        final ProcessInstance instance = this.instance(Map.of("items", List.of(50, 500)),
                BusinessRuleTaskInvokerTest.specification("<dataInput id=\"in\" name=\"amount\"/>",
                        "<dataInputRefs>in</dataInputRefs>")
                        + "<dataInputAssociation><sourceRef>amountData</sourceRef><targetRef>in</targetRef>"
                        + "</dataInputAssociation><dataOutputAssociation><sourceRef>out</sourceRef>"
                        + "<targetRef>riskData</targetRef></dataOutputAssociation>"
                        + "<multiInstanceLoopCharacteristics><loopDataInputRef>items</loopDataInputRef>"
                        + "<loopDataOutputRef>risks</loopDataOutputRef><inputDataItem id=\"i\" name=\"amount\"/>"
                        + "<outputDataItem id=\"o\" name=\"risk\"/></multiInstanceLoopCharacteristics>");
        this.withEngine(context -> {
            BusinessRuleTaskInvokerTest.execute(context, this.steps.create(instance.id(), "s", null, null));
            for (final ProcessStep step : List.copyOf(this.triggered(context))) {
                BusinessRuleTaskInvokerTest.execute(context, step);
            }

            Assertions.assertEquals(Map.of("items", List.of(50, 500), "risks", List.of("LOW", "HIGH")),
                    this.variables(instance));
            Assertions.assertEquals(List.of("brt", "brt", "other"), this.triggeredNodes(context));
        });
    }

    @Test
    void failsWithoutDecisionAttribute() {
        this.assertFails(this.instance(Map.of("total", 1), "", MAPPING), BusinessRuleTaskInvoker.DECISION_ATTRIBUTE
                .toString());
    }

    @Test
    void failsWithUnknownDecision() {
        this.assertFails(this.instance(Map.of("total", 1), "spring:decision=\"Unknown\"", MAPPING), "Unknown");
    }

    @Test
    void failsWithoutIoSpecification() {
        this.assertFails(this.instance(Map.of("total", 1), ""), "ioSpecification");
    }

    @Test
    void failsWithSeveralDataOutputs() {
        this.assertFails(this.instance(Map.of("total", 1), "<ioSpecification><dataOutput id=\"out\"/>"
                + "<dataOutput id=\"out2\"/><inputSet/><outputSet/></ioSpecification>"), "2 dataOutputs");
    }

    @Test
    void failsWithMissingRequiredInput() {
        this.assertFails(this.instance(Map.of("amount", 1), MAPPING), "'total'");
    }

    @Test
    void failsWithUnsupportedMappings() {
        final Map<String, String> contents = new LinkedHashMap<>();
        contents.put("assignment", MAPPING.replace("</dataInputAssociation>",
                "<assignment><from>1</from><to>2</to></assignment></dataInputAssociation>"));
        contents.put("several", MAPPING.replace("<outputSet>", "<inputSet/><outputSet>"));
        contents.put("whileExecutingInputRefs", MAPPING.replace("</inputSet>",
                "<whileExecutingInputRefs>in</whileExecutingInputRefs></inputSet>"));
        contents.put("targetRef is no dataObject", MAPPING.replace("<targetRef>riskData</targetRef>",
                "<targetRef>in</targetRef>"));
        contents.put("sourceRef is no dataObject", MAPPING.replace("<sourceRef>total</sourceRef>",
                "<sourceRef>out</sourceRef>"));
        contents.forEach((text, content) -> this.assertFails(this.instance(Map.of("total", 1), content), text));
    }

    /**
     * A registered decision.
     *
     * @param name the name
     * @param createdDate the creation date
     * @param dmnXml the document
     */
    private record Decision(String name, Date createdDate, String dmnXml) implements DecisionDefinition {
    }

    /**
     * The definition of the process {@code p}.
     *
     * @param bpmnXml the document
     */
    private record Process(String bpmnXml) implements ProcessDefinition {

        @Override
        public String name() {
            return "p";
        }

        @Override
        public Date createdDate() {
            return new Date();
        }
    }
}
