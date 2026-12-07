package de.nemeses.spring.bpmn.exec.event;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ContextConsumer;

import de.nemeses.spring.bpmn.InMemoryProcessDefinitionService;
import de.nemeses.spring.bpmn.InMemoryProcessInstanceRepository;
import de.nemeses.spring.bpmn.InMemoryProcessStepRepository;
import de.nemeses.spring.bpmn.ProcessDefinitionAutoConfiguration;
import de.nemeses.spring.bpmn.ProcessDefinitionDeployer;
import de.nemeses.spring.bpmn.RecordingTaskPersistence;
import de.nemeses.spring.bpmn.exec.BpmnNodeExecutor;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import de.nemeses.spring.tasks.TaskConfiguration;
import de.nemeses.spring.tasks.TaskException;
import de.nemeses.spring.tasks.TaskImplementation;
import de.nemeses.spring.tasks.TaskPersistence;

/**
 * Runs timer intermediate catch events and timer boundary events with in-memory repositories, executing the recorded
 * tasks that are due and firing timers on demand.
 */
class TimerEventTest {

    private final InMemoryProcessInstanceRepository instances = new InMemoryProcessInstanceRepository();
    private final InMemoryProcessStepRepository steps = new InMemoryProcessStepRepository(this.instances);
    private final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
    private final Set<Integer> done = new HashSet<>();

    private void withEngine(final ContextConsumer<AssertableApplicationContext> test) {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ProcessDefinitionAutoConfiguration.class))
                .withUserConfiguration(TaskConfiguration.class)
                .withPropertyValues("spring.tasks.pool-size=0")
                .withBean(ProcessDefinitionService.class, InMemoryProcessDefinitionService::new)
                .withBean(ProcessInstanceRepository.class, () -> this.instances)
                .withBean(ProcessStepRepository.class, () -> this.steps)
                .withBean(TaskPersistence.class, () -> this.tasks)
                .run(test);
    }

    private static void deploy(final AssertableApplicationContext context, final String name,
            final String... flowElements) {
        Assertions.assertTrue(context.getBean(ProcessDefinitionDeployer.class).deploy(name,
                "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" id=\"d\" targetNamespace=\"urn:t\">"
                        + "<process id=\"" + name + "\">" + String.join("", flowElements)
                        + "</process></definitions>").isPresent());
    }

    private static String flow(final String id, final String source, final String target) {
        return "<sequenceFlow id=\"" + id + "\" sourceRef=\"" + source + "\" targetRef=\"" + target + "\"/>";
    }

    private static String boundary(final String id, final String activity, final boolean interrupting,
            final String time) {
        return "<boundaryEvent id=\"" + id + "\" attachedToRef=\"" + activity + "\" cancelActivity=\"" + interrupting
                + "\"><timerEventDefinition>" + time + "</timerEventDefinition></boundaryEvent>";
    }

    /**
     * Executes a recorded task like the {@code TaskService}: on failure its implementation handles it.
     */
    private void run(final AssertableApplicationContext context, final int index) {
        this.done.add(index);
        final RecordingTaskPersistence.Recorded task = this.tasks.persisted().get(index);
        final TaskImplementation<?> implementation = context.getBean(task.beanName(), TaskImplementation.class);
        try {
            implementation.executeSerialized(task.payload());
        } catch (final TaskException e) {
            implementation.failedSerialized(task.payload(), e);
        }
    }

    /**
     * Executes the recorded tasks that are due, also those they schedule.
     */
    private void runDue(final AssertableApplicationContext context) {
        boolean progress = true;
        while (progress) {
            progress = false;
            for (int index = 0; index < this.tasks.persisted().size(); index++) {
                if (!this.done.contains(index)
                        && !this.tasks.persisted().get(index).earliestExecution().after(new Date())) {
                    this.run(context, index);
                    progress = true;
                }
            }
        }
    }

    /**
     * @return the indexes of the recorded tasks of a bean that were not executed yet
     */
    private List<Integer> open(final String beanName) {
        return IntStream.range(0, this.tasks.persisted().size())
                .filter(index -> !this.done.contains(index)
                        && beanName.equals(this.tasks.persisted().get(index).beanName()))
                .boxed()
                .toList();
    }

    /**
     * Executes the first open timer of a boundary event before its time, then the tasks that are due.
     */
    private void fireBoundaryTimer(final AssertableApplicationContext context) {
        final List<Integer> timers = this.open(BoundaryTimerTask.BEAN_NAME);
        Assertions.assertFalse(timers.isEmpty(), "no boundary timer scheduled");
        this.run(context, timers.getFirst());
        this.runDue(context);
    }

    private ProcessStep step(final ProcessInstance instance, final String nodeId) {
        return this.steps.steps(instance.id()).stream().filter(step -> nodeId.equals(step.nodeId())).findFirst()
                .orElseThrow(() -> new AssertionError("no step at " + nodeId));
    }

    private List<String> nodes(final ProcessInstance instance) {
        return this.steps.steps(instance.id()).stream().map(ProcessStep::nodeId).toList();
    }

    private ProcessInstance current(final ProcessInstance instance) throws NoSuchProcessInstanceException {
        return this.instances.retrieve(instance.id());
    }

    private static void assertInterrupted(final ProcessStep step, final String boundaryEvent) {
        Assertions.assertNotNull(step.endDate(), step.nodeId() + " is still pending");
        Assertions.assertNotNull(step.errorDate(), step.nodeId() + " has no error date");
        Assertions.assertEquals("Interrupted by boundary event '" + boundaryEvent + "'.", step.errorMessage());
        Assertions.assertNull(step.errorStackTrace());
    }

    @Test
    void intermediateTimerWaitsForItsDuration() {
        this.withEngine(context -> {
            TimerEventTest.deploy(context, "p", "<startEvent id=\"s\"/><intermediateCatchEvent id=\"wait\">"
                    + "<timerEventDefinition><timeDuration>PT1H</timeDuration></timerEventDefinition>"
                    + "</intermediateCatchEvent><endEvent id=\"e\"/>", TimerEventTest.flow("f1", "s", "wait"),
                    TimerEventTest.flow("f2", "wait", "e"));
            final Instant before = Instant.now().truncatedTo(ChronoUnit.MILLIS);
            final ProcessInstance instance = context.getBean(ProcessEngineService.class).startProcess("p", Map.of());
            this.runDue(context);

            Assertions.assertEquals(List.of("s", "wait"), this.nodes(instance));
            Assertions.assertNull(this.step(instance, "wait").endDate());
            Assertions.assertNull(this.current(instance).endDate());
            final List<Integer> waiting = this.open(BpmnNodeExecutor.BEAN_NAME);
            Assertions.assertEquals(1, waiting.size());
            final Instant due = this.tasks.persisted().get(waiting.getFirst()).earliestExecution().toInstant();
            Assertions.assertFalse(due.isBefore(before.plusSeconds(3600)), due.toString());
            Assertions.assertTrue(due.isBefore(Instant.now().plusSeconds(3601)), due.toString());

            this.run(context, waiting.getFirst());
            this.runDue(context);
            Assertions.assertEquals(List.of("s", "wait", "e"), this.nodes(instance));
            Assertions.assertNotNull(this.current(instance).endDate());
        });
    }

    @Test
    void intermediateTimerFromExpressionInThePastIsDueAtOnce() {
        this.withEngine(context -> {
            TimerEventTest.deploy(context, "p", "<startEvent id=\"s\"/><intermediateCatchEvent id=\"wait\">"
                    + "<timerEventDefinition><timeDate>${due}</timeDate></timerEventDefinition>"
                    + "</intermediateCatchEvent><endEvent id=\"e\"/>", TimerEventTest.flow("f1", "s", "wait"),
                    TimerEventTest.flow("f2", "wait", "e"));
            final ProcessInstance instance = context.getBean(ProcessEngineService.class).startProcess("p",
                    Map.of("due", "2000-01-01T00:00:00Z"));
            this.runDue(context);

            Assertions.assertEquals(Date.from(Instant.parse("2000-01-01T00:00:00Z")),
                    this.tasks.persisted().get(1).earliestExecution());
            Assertions.assertEquals(List.of("s", "wait", "e"), this.nodes(instance));
            Assertions.assertNotNull(this.current(instance).endDate());
        });
    }

    @Test
    void unsupportedIntermediateEventsFailTheTriggeringStep() {
        this.withEngine(context -> {
            final Map<String, String> events = Map.of(
                    "cycle", "<timerEventDefinition><timeCycle>R/PT1H</timeCycle></timerEventDefinition>",
                    "signal", "<signalEventDefinition/>",
                    "invalid", "<timerEventDefinition><timeDuration>soon</timeDuration></timerEventDefinition>",
                    "expression", "<timerEventDefinition><timeDuration>${42}</timeDuration></timerEventDefinition>",
                    "none", "");
            for (final Map.Entry<String, String> event : events.entrySet()) {
                TimerEventTest.deploy(context, event.getKey(), "<startEvent id=\"s\"/><intermediateCatchEvent"
                        + " id=\"wait\">" + event.getValue() + "</intermediateCatchEvent>",
                        TimerEventTest.flow("f1", "s", "wait"));
                final ProcessInstance instance = context.getBean(ProcessEngineService.class)
                        .startProcess(event.getKey(), Map.of());
                this.runDue(context);
                Assertions.assertEquals(List.of("s"), this.nodes(instance), event.getKey());
                Assertions.assertNotNull(this.step(instance, "s").errorMessage(), event.getKey());
            }
        });
    }

    private static String userTaskWithBoundary(final String boundaryEvent) {
        return "<startEvent id=\"s\"/><userTask id=\"approve\"/>" + boundaryEvent
                + "<endEvent id=\"done\"/><endEvent id=\"timeout\"/>" + TimerEventTest.flow("f1", "s", "approve")
                + TimerEventTest.flow("f2", "approve", "done") + TimerEventTest.flow("f3", "late", "timeout");
    }

    @Test
    void interruptingTimerEndsTheUserTaskAndTakesItsFlows() {
        this.withEngine(context -> {
            TimerEventTest.deploy(context, "p", TimerEventTest.userTaskWithBoundary(
                    TimerEventTest.boundary("late", "approve", true, "<timeDuration>${wait}</timeDuration>")));
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);
            final Instant before = Instant.now().truncatedTo(ChronoUnit.MILLIS);
            final ProcessInstance instance = engine.startProcess("p", Map.of("wait", "P2D"));
            this.runDue(context);
            Assertions.assertEquals(List.of("s", "approve"), this.nodes(instance), "a timer has no step yet");
            final List<Integer> timers = this.open(BoundaryTimerTask.BEAN_NAME);
            Assertions.assertEquals(1, timers.size());
            Assertions.assertFalse(this.tasks.persisted().get(timers.getFirst()).earliestExecution().toInstant()
                    .isBefore(before.plusSeconds(2 * 86_400)));

            this.fireBoundaryTimer(context);
            TimerEventTest.assertInterrupted(this.step(instance, "approve"), "late");
            Assertions.assertTrue(engine.openUserTasks(instance.id()).isEmpty());
            Assertions.assertEquals(List.of("s", "approve", "late", "timeout"), this.nodes(instance));
            Assertions.assertNotNull(this.current(instance).endDate());
        });
    }

    @Test
    void timerOfCompletedActivityDoesNothing() {
        this.withEngine(context -> {
            TimerEventTest.deploy(context, "p", TimerEventTest.userTaskWithBoundary(
                    TimerEventTest.boundary("late", "approve", true, "<timeDuration>PT1H</timeDuration>")));
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);
            final ProcessInstance instance = engine.startProcess("p", Map.of());
            this.runDue(context);
            engine.completeUserTask(this.step(instance, "approve").id(), Map.of());
            this.runDue(context);

            this.fireBoundaryTimer(context);
            Assertions.assertEquals(List.of("s", "approve", "done"), this.nodes(instance));
            Assertions.assertNull(this.step(instance, "approve").errorDate());
            Assertions.assertTrue(this.open(BoundaryTimerTask.BEAN_NAME).isEmpty());
        });
    }

    @Test
    void nonInterruptingCycleRepeatsWhileTheUserTaskWaits() {
        this.withEngine(context -> {
            TimerEventTest.deploy(context, "p", TimerEventTest.userTaskWithBoundary(
                    TimerEventTest.boundary("late", "approve", false, "<timeCycle>R/PT1H</timeCycle>")));
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);
            final ProcessInstance instance = engine.startProcess("p", Map.of());
            this.runDue(context);

            this.fireBoundaryTimer(context);
            this.fireBoundaryTimer(context);
            Assertions.assertEquals(List.of("s", "approve", "late", "timeout", "late", "timeout"),
                    this.nodes(instance));
            Assertions.assertNull(this.step(instance, "approve").endDate());
            Assertions.assertNull(this.step(instance, "approve").errorDate());
            Assertions.assertEquals(1, engine.openUserTasks(instance.id()).size());
            Assertions.assertNull(this.current(instance).endDate(), "the user task keeps the instance running");
            Assertions.assertEquals(1, this.open(BoundaryTimerTask.BEAN_NAME).size());

            engine.completeUserTask(this.step(instance, "approve").id(), Map.of());
            this.runDue(context);
            Assertions.assertNotNull(this.current(instance).endDate());
            this.fireBoundaryTimer(context);
            Assertions.assertTrue(this.open(BoundaryTimerTask.BEAN_NAME).isEmpty(), "the cycle stops");
            Assertions.assertEquals(7, this.nodes(instance).size());
        });
    }

    @Test
    void interruptingTimerEndsTheSubProcessWithItsSteps() {
        this.withEngine(context -> {
            TimerEventTest.deploy(context, "p", "<startEvent id=\"s\"/><subProcess id=\"sub\">"
                    + "<startEvent id=\"ss\"/><parallelGateway id=\"fork\"/><userTask id=\"a\"/>"
                    + "<intermediateCatchEvent id=\"wait\"><timerEventDefinition><timeDuration>P1D</timeDuration>"
                    + "</timerEventDefinition></intermediateCatchEvent>"
                    + TimerEventTest.flow("sf1", "ss", "fork") + TimerEventTest.flow("sf2", "fork", "a")
                    + TimerEventTest.flow("sf3", "fork", "wait") + "</subProcess>"
                    + TimerEventTest.boundary("late", "sub", true, "<timeDate>2999-01-01T00:00:00Z</timeDate>")
                    + "<endEvent id=\"e\"/><endEvent id=\"timeout\"/>", TimerEventTest.flow("f1", "s", "sub"),
                    TimerEventTest.flow("f2", "sub", "e"), TimerEventTest.flow("f3", "late", "timeout"));
            final ProcessInstance instance = context.getBean(ProcessEngineService.class).startProcess("p", Map.of());
            this.runDue(context);
            Assertions.assertEquals(Date.from(Instant.parse("2999-01-01T00:00:00Z")),
                    this.tasks.persisted().get(this.open(BoundaryTimerTask.BEAN_NAME).getFirst())
                            .earliestExecution());

            this.fireBoundaryTimer(context);
            for (final String node : List.of("sub", "a", "wait")) {
                TimerEventTest.assertInterrupted(this.step(instance, node), "late");
            }
            Assertions.assertNull(this.step(instance, "fork").errorDate(), "completed steps are kept as they are");
            Assertions.assertNull(this.step(instance, "late").parentStepId());
            Assertions.assertNotNull(this.current(instance).endDate());
            Assertions.assertFalse(this.nodes(instance).contains("e"));

            // the task of the interrupted intermediate event is skipped
            this.open(BpmnNodeExecutor.BEAN_NAME).forEach(index -> this.run(context, index));
            Assertions.assertEquals(List.of("s", "sub", "ss", "fork", "a", "wait", "late", "timeout"),
                    this.nodes(instance));
        });
    }

    @Test
    void interruptingTimerFailsOnCallActivityAndNonInterruptingOneWorks() {
        this.withEngine(context -> {
            TimerEventTest.deploy(context, "child", "<startEvent id=\"cs\"/><userTask id=\"work\"/>"
                    + "<endEvent id=\"ce\"/>", TimerEventTest.flow("cf1", "cs", "work"),
                    TimerEventTest.flow("cf2", "work", "ce"));
            TimerEventTest.deploy(context, "p", "<startEvent id=\"s\"/><callActivity id=\"call\""
                    + " calledElement=\"child\"/>"
                    + TimerEventTest.boundary("remind", "call", false, "<timeDuration>PT1H</timeDuration>")
                    + TimerEventTest.boundary("late", "call", true, "<timeDuration>PT2H</timeDuration>")
                    + "<endEvent id=\"e\"/><endEvent id=\"reminded\"/><endEvent id=\"timeout\"/>",
                    TimerEventTest.flow("f1", "s", "call"), TimerEventTest.flow("f2", "call", "e"),
                    TimerEventTest.flow("f3", "remind", "reminded"), TimerEventTest.flow("f4", "late", "timeout"));
            final ProcessInstance instance = context.getBean(ProcessEngineService.class).startProcess("p", Map.of());
            this.runDue(context);

            this.fireBoundaryTimer(context);
            Assertions.assertEquals(List.of("s", "call", "remind", "reminded"), this.nodes(instance));

            this.fireBoundaryTimer(context);
            final ProcessStep call = this.step(instance, "call");
            Assertions.assertNull(call.endDate(), "the call activity continues");
            Assertions.assertTrue(call.errorMessage().contains("boundary event 'late'"), call.errorMessage());
            Assertions.assertNotNull(call.errorStackTrace());
            Assertions.assertEquals(List.of("s", "call", "remind", "reminded"), this.nodes(instance));
            Assertions.assertNull(this.instances.retrieveChild(call.id()).orElseThrow().endDate());
        });
    }

    @Test
    void interruptingTimerEndsMultiInstanceActivityWithOneTimer() {
        this.withEngine(context -> {
            TimerEventTest.deploy(context, "p", "<startEvent id=\"s\"/><scriptTask id=\"mi\">"
                    + "<multiInstanceLoopCharacteristics>"
                    + "<loopDataInputRef>items</loopDataInputRef><loopDataOutputRef>results</loopDataOutputRef>"
                    + "<inputDataItem id=\"item\"/><outputDataItem id=\"result\"/>"
                    + "</multiInstanceLoopCharacteristics><script>result = 10 / item</script></scriptTask>"
                    + TimerEventTest.boundary("late", "mi", true, "<timeDuration>PT1H</timeDuration>")
                    + "<endEvent id=\"e\"/><endEvent id=\"timeout\"/>", TimerEventTest.flow("f1", "s", "mi"),
                    TimerEventTest.flow("f2", "mi", "e"), TimerEventTest.flow("f3", "late", "timeout"));
            final ProcessInstance instance = context.getBean(ProcessEngineService.class).startProcess("p",
                    Map.of("items", List.of(5, 0, 2)));
            this.runDue(context);
            Assertions.assertEquals(1, this.open(BoundaryTimerTask.BEAN_NAME).size(), "one timer, not one per instance");
            Assertions.assertTrue(this.current(instance).variables().containsKey("mi.loopOutputs"));

            this.fireBoundaryTimer(context);
            final List<ProcessStep> loop = this.steps.steps(instance.id()).stream()
                    .filter(step -> "mi".equals(step.nodeId()))
                    .toList();
            Assertions.assertEquals(4, loop.size());
            final List<ProcessStep> interrupted = loop.stream().filter(step -> step.errorStackTrace() == null
                    && step.errorDate() != null).toList();
            Assertions.assertEquals(2, interrupted.size(), "the activity step and the failed instance step");
            interrupted.forEach(step -> TimerEventTest.assertInterrupted(step, "late"));
            Assertions.assertEquals(Map.of("items", List.of(5, 0, 2)), this.current(instance).variables());
            Assertions.assertEquals(List.of("s", "mi", "mi", "mi", "mi", "late", "timeout"), this.nodes(instance));
            Assertions.assertNotNull(this.current(instance).endDate());
        });
    }

    @Test
    void unsupportedBoundaryEventsFailTheTriggeringStep() {
        this.withEngine(context -> {
            final Map<String, String> events = Map.of(
                    "signal", "<boundaryEvent id=\"late\" attachedToRef=\"approve\"><signalEventDefinition/>"
                            + "</boundaryEvent>",
                    "cycle", TimerEventTest.boundary("late", "approve", true, "<timeCycle>R/PT1H</timeCycle>"),
                    "invalid", TimerEventTest.boundary("late", "approve", false, "<timeCycle>daily</timeCycle>"));
            for (final Map.Entry<String, String> event : events.entrySet()) {
                TimerEventTest.deploy(context, event.getKey(), TimerEventTest.userTaskWithBoundary(event.getValue()));
                final ProcessInstance instance = context.getBean(ProcessEngineService.class)
                        .startProcess(event.getKey(), Map.of());
                this.runDue(context);
                Assertions.assertEquals(List.of("s"), this.nodes(instance), event.getKey());
                Assertions.assertTrue(this.step(instance, "s").errorMessage().contains("'late'"),
                        this.step(instance, "s").errorMessage());
            }
            Assertions.assertTrue(this.open(BoundaryTimerTask.BEAN_NAME).isEmpty());
        });
    }
}
