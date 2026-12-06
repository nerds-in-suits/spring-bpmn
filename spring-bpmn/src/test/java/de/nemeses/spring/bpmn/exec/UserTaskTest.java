package de.nemeses.spring.bpmn.exec;

import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ContextConsumer;

import de.nemeses.spring.bpmn.InMemoryProcessInstanceRepository;
import de.nemeses.spring.bpmn.InMemoryProcessStepRepository;
import de.nemeses.spring.bpmn.ProcessDefinitionAutoConfiguration;
import de.nemeses.spring.bpmn.RecordingTaskPersistence;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.NoSuchProcessStepException;
import de.nemeses.spring.bpmn.repository.ProcessDefinition;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepPage;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import de.nemeses.spring.bpmn.repository.ProcessStepSort;
import de.nemeses.spring.tasks.TaskConfiguration;
import de.nemeses.spring.tasks.TaskException;
import de.nemeses.spring.tasks.TaskPersistence;

/**
 * Executes and completes {@code userTask} nodes with in-memory repositories, running the recorded tasks one by one.
 */
class UserTaskTest {

    /** Start, user task "approve", then "yes" if {@code approved}, else (default) "no". */
    private static final String APPROVAL = "<startEvent id=\"s\"/><userTask id=\"approve\" default=\"f3\"/>"
            + "<endEvent id=\"yes\"/><endEvent id=\"no\"/>"
            + "<sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"approve\"/>"
            + "<sequenceFlow id=\"f2\" sourceRef=\"approve\" targetRef=\"yes\">"
            + "<conditionExpression>approved</conditionExpression></sequenceFlow>"
            + "<sequenceFlow id=\"f3\" sourceRef=\"approve\" targetRef=\"no\"/>";

    private final Map<String, ProcessDefinition> definitions = new HashMap<>();
    private final InMemoryProcessInstanceRepository instances = new InMemoryProcessInstanceRepository();
    private final InMemoryProcessStepRepository steps = new InMemoryProcessStepRepository(this.instances);
    private final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
    private int executed;

    private void define(final String flowElements) {
        this.define("p", flowElements);
    }

    private void define(final String name, final String flowElements) {
        final String bpmnXml = "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" id=\"d\""
                + " targetNamespace=\"urn:t\"><process id=\"" + name + "\">" + flowElements + "</process></definitions>";
        this.definitions.put(name, new ProcessDefinition() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Date createdDate() {
                return new Date();
            }

            @Override
            public String bpmnXml() {
                return bpmnXml;
            }
        });
    }

    private void withEngine(final ContextConsumer<AssertableApplicationContext> test) {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ProcessDefinitionAutoConfiguration.class))
                .withUserConfiguration(TaskConfiguration.class)
                .withPropertyValues("spring.tasks.pool-size=0")
                .withBean(ProcessDefinitionService.class,
                        () -> new ProcessEngineServiceTest.MapDefinitionService(this.definitions))
                .withBean(ProcessInstanceRepository.class, () -> this.instances)
                .withBean(ProcessStepRepository.class, () -> this.steps)
                .withBean(TaskPersistence.class, () -> this.tasks)
                .run(test);
    }

    private UUID payload(final AssertableApplicationContext context, final int index) throws TaskException {
        return context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class)
                .deserializePayload(this.tasks.persisted().get(index).payload());
    }

    private void runAll(final AssertableApplicationContext context) throws TaskException {
        while (this.executed < this.tasks.persisted().size()) {
            final UUID stepId = this.payload(context, this.executed);
            this.executed++;
            context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class).execute(stepId);
        }
    }

    private ProcessInstance current(final ProcessInstance instance) throws NoSuchProcessInstanceException {
        return this.instances.retrieve(instance.id());
    }

    private List<String> nodes(final ProcessInstance instance) {
        return this.steps.steps(instance.id()).stream().map(ProcessStep::nodeId).toList();
    }

    @Test
    void userTaskWaitsUntilCompletedWithVariables() {
        this.define(UserTaskTest.APPROVAL);
        this.withEngine(context -> {
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);
            final ProcessInstance instance = engine.startProcess("p", Map.of("amount", 3));
            this.runAll(context);

            final Collection<ProcessStep> open = engine.openUserTasks(instance.id());
            Assertions.assertEquals(1, open.size());
            final ProcessStep userTask = open.iterator().next();
            Assertions.assertEquals("approve", userTask.nodeId());
            Assertions.assertEquals(instance.id(), userTask.processInstanceId());
            Assertions.assertNotNull(userTask.startDate());
            Assertions.assertNull(userTask.endDate());
            Assertions.assertNull(this.current(instance).endDate(), "the open user task keeps the instance running");
            Assertions.assertEquals(List.of("s", "approve"), this.nodes(instance));

            // the user task step gets no task and cannot be executed without completion
            Assertions.assertEquals(1, this.tasks.persisted().size());
            Assertions.assertThrows(TaskException.class,
                    () -> context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class).execute(userTask.id()));
            Assertions.assertNull(this.steps.retrieve(userTask.id()).endDate());

            engine.completeUserTask(userTask.id(), Map.of("approved", true, "amount", 4));
            Assertions.assertNotNull(this.steps.retrieve(userTask.id()).endDate());
            Assertions.assertEquals(Map.of("approved", true, "amount", 4), this.current(instance).variables());
            Assertions.assertTrue(engine.openUserTasks(instance.id()).isEmpty());

            this.runAll(context);
            Assertions.assertEquals(List.of("s", "approve", "yes"), this.nodes(instance));
            Assertions.assertNotNull(this.current(instance).endDate());
            Assertions.assertTrue(engine.openUserTasks(instance.id()).isEmpty());
        });
    }

    @Test
    void completionWithoutVariablesTakesDefaultFlow() {
        this.define(UserTaskTest.APPROVAL);
        this.withEngine(context -> {
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);
            final ProcessInstance instance = engine.startProcess("p", Map.of("approved", false));
            this.runAll(context);
            engine.completeUserTask(engine.openUserTasks(instance.id()).iterator().next().id(), null);

            this.runAll(context);
            Assertions.assertEquals(List.of("s", "approve", "no"), this.nodes(instance));
            Assertions.assertEquals(Map.of("approved", false), this.current(instance).variables());
            Assertions.assertNotNull(this.current(instance).endDate());
        });
    }

    @Test
    void parallelUserTasksAreCompletedOneByOne() {
        this.define("<startEvent id=\"s\"/><parallelGateway id=\"fork\"/><userTask id=\"a\"/><userTask id=\"b\"/>"
                + "<parallelGateway id=\"join\"/><endEvent id=\"e\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"fork\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"fork\" targetRef=\"a\"/>"
                + "<sequenceFlow id=\"f3\" sourceRef=\"fork\" targetRef=\"b\"/>"
                + "<sequenceFlow id=\"f4\" sourceRef=\"a\" targetRef=\"join\"/>"
                + "<sequenceFlow id=\"f5\" sourceRef=\"b\" targetRef=\"join\"/>"
                + "<sequenceFlow id=\"f6\" sourceRef=\"join\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);
            final ProcessInstance instance = engine.startProcess("p", Map.of());
            this.runAll(context);
            final List<ProcessStep> open = List.copyOf(engine.openUserTasks(instance.id()));
            Assertions.assertEquals(List.of("a", "b"), open.stream().map(ProcessStep::nodeId).sorted().toList());

            engine.completeUserTask(open.get(0).id(), Map.of(open.get(0).nodeId(), "done"));
            this.runAll(context);
            Assertions.assertNull(this.current(instance).endDate());
            Assertions.assertEquals(List.of(open.get(1).id()),
                    engine.openUserTasks(instance.id()).stream().map(ProcessStep::id).toList());

            engine.completeUserTask(open.get(1).id(), Map.of(open.get(1).nodeId(), "done"));
            this.runAll(context);
            Assertions.assertNotNull(this.current(instance).endDate());
            Assertions.assertEquals(Map.of("a", "done", "b", "done"), this.current(instance).variables());
        });
    }

    @Test
    void invalidCompletionsFailAndKeepTheTaskOpen() {
        this.define(UserTaskTest.APPROVAL);
        this.withEngine(context -> {
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);
            final ProcessInstance instance = engine.startProcess("p", Map.of());
            this.runAll(context);
            final ProcessStep userTask = engine.openUserTasks(instance.id()).iterator().next();
            final UUID startStep = this.payload(context, 0);

            final ProcessEngineException unknown = Assertions.assertThrows(ProcessEngineException.class,
                    () -> engine.completeUserTask(UUID.randomUUID(), Map.of()));
            Assertions.assertInstanceOf(NoSuchProcessStepException.class, unknown.getCause());
            Assertions.assertThrows(ProcessEngineException.class, () -> engine.completeUserTask(startStep, Map.of()),
                    "not a user task");
            final Map<String, Object> nullValue = new HashMap<>();
            nullValue.put("approved", null);
            Assertions.assertThrows(ProcessEngineException.class,
                    () -> engine.completeUserTask(userTask.id(), nullValue));
            Assertions.assertNull(this.steps.retrieve(userTask.id()).endDate());
            Assertions.assertThrows(ProcessEngineException.class,
                    () -> engine.openUserTasks(UUID.randomUUID()));

            engine.completeUserTask(userTask.id(), Map.of("approved", true));
            Assertions.assertThrows(ProcessEngineException.class,
                    () -> engine.completeUserTask(userTask.id(), Map.of()), "already completed");
        });
    }

    @Test
    void userTaskInSubProcessLeavesItWhenCompleted() {
        this.define("<startEvent id=\"s\"/><subProcess id=\"sp\"><startEvent id=\"ss\"/><userTask id=\"u\"/>"
                + "<endEvent id=\"se\"/><sequenceFlow id=\"g1\" sourceRef=\"ss\" targetRef=\"u\"/>"
                + "<sequenceFlow id=\"g2\" sourceRef=\"u\" targetRef=\"se\"/></subProcess><endEvent id=\"e\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"sp\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"sp\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);
            final ProcessInstance instance = engine.startProcess("p", Map.of());
            this.runAll(context);
            final ProcessStep userTask = engine.openUserTasks(instance.id()).iterator().next();
            Assertions.assertEquals("u", userTask.nodeId());
            Assertions.assertNotNull(userTask.parentStepId());

            engine.completeUserTask(userTask.id(), Map.of());
            this.runAll(context);
            Assertions.assertEquals(List.of("s", "sp", "ss", "u", "se", "e"), this.nodes(instance));
            Assertions.assertNotNull(this.current(instance).endDate());
        });
    }

    /**
     * Two instances of {@code p} wait in {@code approve}, one of {@code q} in {@code review} inside a sub-process;
     * {@code q} also has a step at {@code approve}, which is no user task there.
     */
    @Test
    void openUserTasksAcrossInstancesAreFilteredSortedAndPaged() {
        this.define(UserTaskTest.APPROVAL);
        this.define("q", "<startEvent id=\"s\"/><subProcess id=\"sp\"><startEvent id=\"ss\"/>"
                + "<userTask id=\"review\"/><sequenceFlow id=\"g1\" sourceRef=\"ss\" targetRef=\"review\"/>"
                + "</subProcess><intermediateThrowEvent id=\"approve\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"sp\"/>");
        this.withEngine(context -> {
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);
            final ProcessInstance first = engine.startProcess("p", Map.of());
            final ProcessInstance second = engine.startProcess("p", Map.of());
            final ProcessInstance other = engine.startProcess("q", Map.of());
            this.runAll(context);
            this.steps.create(other.id(), "approve", null, null);

            final ProcessStepPage all = engine.openUserTasks(null, ProcessStepSort.NODE_ID, true, 0, 10);
            Assertions.assertEquals(3, all.total());
            Assertions.assertEquals(List.of("approve", "approve", "review"),
                    all.items().stream().map(ProcessStep::nodeId).toList());
            Assertions.assertEquals(Set.of(first.id(), second.id()), Set.of(all.items().get(0).processInstanceId(),
                    all.items().get(1).processInstanceId()));
            Assertions.assertEquals(other.id(), all.items().get(2).processInstanceId());
            Assertions.assertEquals(List.of("review", "approve", "approve"),
                    engine.openUserTasks(null, ProcessStepSort.NODE_ID, false, 0, 10).items().stream()
                            .map(ProcessStep::nodeId).toList());
            Assertions.assertEquals(List.of(other.id()),
                    engine.openUserTasks(null, ProcessStepSort.PROCESS_DEFINITION, false, 0, 1).items().stream()
                            .map(ProcessStep::processInstanceId).toList());

            final ProcessStepPage page = engine.openUserTasks(null, ProcessStepSort.START_DATE, true, 2, 2);
            Assertions.assertEquals(3, page.total());
            Assertions.assertEquals(1, page.items().size());
            final ProcessStepPage filtered = engine.openUserTasks("q", ProcessStepSort.START_DATE, true, 0, 10);
            Assertions.assertEquals(1, filtered.total());
            Assertions.assertEquals("review", filtered.items().getFirst().nodeId());
            Assertions.assertEquals(0, engine.openUserTasks("missing", ProcessStepSort.START_DATE, true, 0, 10)
                    .total());

            engine.completeUserTask(engine.openUserTasks(first.id()).iterator().next().id(),
                    Map.of("approved", true));
            this.runAll(context);
            Assertions.assertNotNull(this.current(first).endDate());
            Assertions.assertEquals(2, engine.openUserTasks(null, ProcessStepSort.START_DATE, true, 0, 1).total());
        });
    }

    @Test
    void loopCharacteristicsFailTheTriggeringStep() {
        this.define("<startEvent id=\"s\"/><userTask id=\"u\"><standardLoopCharacteristics loopMaximum=\"2\"/>"
                + "</userTask><sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"u\"/>");
        this.withEngine(context -> {
            final ProcessInstance instance = context.getBean(ProcessEngineService.class).startProcess("p", Map.of());
            final UUID startStep = this.payload(context, 0);
            Assertions.assertThrows(TaskException.class,
                    () -> context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class).execute(startStep));
            Assertions.assertEquals(List.of("s"), this.nodes(instance));
        });
    }
}
