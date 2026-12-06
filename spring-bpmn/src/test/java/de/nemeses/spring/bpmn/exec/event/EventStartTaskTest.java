package de.nemeses.spring.bpmn.exec.event;

import java.util.Date;
import java.util.List;
import java.util.Map;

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
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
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
 * Deploys processes with message and signal start and end events, delivers events through the
 * {@link ProcessEngineService} and executes the recorded {@link EventStartTask}s.
 */
class EventStartTaskTest {

    private static final String ROOTS = "<message id=\"m\" name=\"Order\"/><signal id=\"s\" name=\"Alarm\"/>";
    private static final String MESSAGE_START = "<startEvent id=\"ms\"><messageEventDefinition messageRef=\"m\"/>"
            + "</startEvent>";
    private static final String SIGNAL_START = "<startEvent id=\"ss\"><signalEventDefinition signalRef=\"s\"/>"
            + "</startEvent>";

    private boolean failing;
    private final InMemoryProcessInstanceRepository instances = new InMemoryProcessInstanceRepository() {
        @Override
        public ProcessInstance create(final ProcessDefinition definition, final Map<String, Object> variables,
                final ProcessStep parentStep) {
            if (EventStartTaskTest.this.failing) {
                throw new IllegalStateException("failed");
            }
            return super.create(definition, variables, parentStep);
        }
    };
    private final InMemoryProcessStepRepository steps = new InMemoryProcessStepRepository(this.instances);

    private void withEngine(final TaskPersistence tasks, final ContextConsumer<AssertableApplicationContext> test) {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ProcessDefinitionAutoConfiguration.class))
                .withUserConfiguration(TaskConfiguration.class)
                .withBean(ProcessDefinitionService.class, InMemoryProcessDefinitionService::new)
                .withBean(ProcessInstanceRepository.class, () -> this.instances)
                .withBean(ProcessStepRepository.class, () -> this.steps)
                .withBean(TaskPersistence.class, () -> tasks)
                .run(test);
    }

    private static void deploy(final AssertableApplicationContext context, final String name,
            final String... flowElements) {
        Assertions.assertTrue(context.getBean(ProcessDefinitionDeployer.class).deploy(name,
                "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" id=\"d\" targetNamespace=\"urn:t\">"
                        + ROOTS + "<process id=\"" + name + "\">" + String.join("", flowElements)
                        + "</process></definitions>").isPresent());
    }

    private static void execute(final AssertableApplicationContext context,
            final RecordingTaskPersistence.Recorded task) throws TaskException {
        context.getBean(EventStartTask.class).executeSerialized(task.payload());
    }

    private static List<RecordingTaskPersistence.Recorded> waiting(final RecordingTaskPersistence tasks) {
        return tasks.persisted().stream()
                .filter(task -> EventStartTask.BEAN_NAME.equals(task.beanName()) && task.earliestExecution() == null)
                .toList();
    }

    private static List<RecordingTaskPersistence.Recorded> due(final RecordingTaskPersistence tasks) {
        return tasks.persisted().stream()
                .filter(task -> EventStartTask.BEAN_NAME.equals(task.beanName()) && task.earliestExecution() != null)
                .toList();
    }

    /**
     * Executes the due start tasks and forgets them, as a worker would.
     */
    private static void executeDue(final AssertableApplicationContext context, final RecordingTaskPersistence tasks)
            throws TaskException {
        for (final RecordingTaskPersistence.Recorded task : EventStartTaskTest.due(tasks)) {
            tasks.persisted().remove(task);
            EventStartTaskTest.execute(context, task);
        }
    }

    private List<String> startedAt() {
        return this.instances.created().stream()
                .flatMap(instance -> this.steps.steps(instance.id()).stream())
                .map(ProcessStep::nodeId)
                .toList();
    }

    @Test
    void waitsForEachValidMessageAndSignalStartEvent() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
        this.withEngine(tasks, context -> {
            EventStartTaskTest.deploy(context, "p", "<startEvent id=\"none\"/>", MESSAGE_START, SIGNAL_START,
                    "<startEvent id=\"noRef\"><messageEventDefinition/></startEvent>",
                    "<startEvent id=\"several\"><messageEventDefinition messageRef=\"m\"/>"
                            + "<signalEventDefinition signalRef=\"s\"/></startEvent>",
                    "<startEvent id=\"timer\"><timerEventDefinition><timeDate>2999-01-01T00:00:00Z</timeDate>"
                            + "</timerEventDefinition></startEvent>");

            final List<RecordingTaskPersistence.Recorded> waiting = EventStartTaskTest.waiting(tasks);
            Assertions.assertEquals(List.of("bpmn:message:m", "bpmn:signal:s"),
                    waiting.stream().map(RecordingTaskPersistence.Recorded::waitingFor).toList());
            Assertions.assertEquals(List.of("ms", "ss"), waiting.stream()
                    .map(task -> context.getBean(EventStartTask.class).deserializePayload(task.payload()).startEvent())
                    .toList());
            Assertions.assertTrue(waiting.stream().allMatch(task -> "p".equals(task.key())));
        });
    }

    @Test
    void messageStartsInstanceOfEachWaitingDefinitionAndWaitsAgain() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
        this.withEngine(tasks, context -> {
            EventStartTaskTest.deploy(context, "p1", "<startEvent id=\"none\"/>", MESSAGE_START);
            EventStartTaskTest.deploy(context, "p2", MESSAGE_START, SIGNAL_START);
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);

            Assertions.assertEquals(2, engine.deliverMessage("m"));
            Assertions.assertEquals(0, engine.deliverMessage("m"), "not made due twice");
            EventStartTaskTest.executeDue(context, tasks);

            Assertions.assertEquals(List.of("p1", "p2"), this.instances.created().stream()
                    .map(instance -> instance.processDefinition().name()).sorted().toList());
            Assertions.assertEquals(List.of("ms", "ms"), this.startedAt());
            Assertions.assertTrue(this.instances.created().stream().allMatch(instance -> instance.variables().isEmpty()));
            Assertions.assertEquals(List.of("bpmn:signal:s", "bpmn:message:m", "bpmn:message:m"),
                    EventStartTaskTest.waiting(tasks).stream().map(RecordingTaskPersistence.Recorded::waitingFor)
                            .toList());
            Assertions.assertEquals(2, engine.deliverMessage("m"), "both wait again");
        });
    }

    @Test
    void signalStartsInstanceFromItsStartEventOnly() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
        this.withEngine(tasks, context -> {
            EventStartTaskTest.deploy(context, "p", "<startEvent id=\"none\"/>", MESSAGE_START, SIGNAL_START);
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);

            Assertions.assertEquals(1, engine.broadcastSignal("s"));
            EventStartTaskTest.executeDue(context, tasks);

            Assertions.assertEquals(List.of("ss"), this.startedAt());
        });
    }

    @Test
    void eventNobodyWaitsForIsDropped() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
        this.withEngine(tasks, context -> {
            EventStartTaskTest.deploy(context, "p", MESSAGE_START);
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);

            Assertions.assertEquals(0, engine.deliverMessage("other"));
            Assertions.assertEquals(0, engine.broadcastSignal("m"), "message and signal ids are separate");
            Assertions.assertThrows(ProcessEngineException.class, () -> engine.deliverMessage(" "));
            Assertions.assertTrue(EventStartTaskTest.due(tasks).isEmpty());
        });
    }

    @Test
    void newVersionReplacesWaitingTasks() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
        this.withEngine(tasks, context -> {
            EventStartTaskTest.deploy(context, "p", MESSAGE_START, SIGNAL_START);
            EventStartTaskTest.deploy(context, "p", SIGNAL_START);
            Assertions.assertEquals(List.of("bpmn:signal:s"), EventStartTaskTest.waiting(tasks).stream()
                    .map(RecordingTaskPersistence.Recorded::waitingFor).toList());
            EventStartTaskTest.deploy(context, "p", "<startEvent id=\"none\"/>");
            Assertions.assertTrue(tasks.persisted().isEmpty());
        });
    }

    @Test
    void taskOfReplacedVersionDoesNothing() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence() {
            @Override
            public int remove(final String beanName, final String key) {
                throw new UnsupportedOperationException();
            }
        };
        this.withEngine(tasks, context -> {
            EventStartTaskTest.deploy(context, "p", MESSAGE_START);
            EventStartTaskTest.deploy(context, "p", MESSAGE_START, "<startEvent id=\"none\"/>");
            Assertions.assertEquals(2, EventStartTaskTest.waiting(tasks).size());

            final RecordingTaskPersistence.Recorded old = tasks.persisted().getFirst();
            tasks.persisted().remove(old);
            EventStartTaskTest.execute(context, old);

            Assertions.assertTrue(this.instances.created().isEmpty());
            Assertions.assertEquals(1, EventStartTaskTest.waiting(tasks).size(), "does not wait again");
        });
    }

    @Test
    void failingStartWaitsAgain() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
        this.withEngine(tasks, context -> {
            EventStartTaskTest.deploy(context, "p", MESSAGE_START);
            final RecordingTaskPersistence.Recorded task = tasks.persisted().getFirst();
            tasks.persisted().remove(task);
            this.failing = true;

            Assertions.assertThrows(IllegalStateException.class, () -> EventStartTaskTest.execute(context, task));
            Assertions.assertEquals(1, EventStartTaskTest.waiting(tasks).size());
        });
    }

    @Test
    void messageAndSignalEndEventsDeliverTheirEvents() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
        this.withEngine(tasks, context -> {
            EventStartTaskTest.deploy(context, "receiver", MESSAGE_START, SIGNAL_START);
            EventStartTaskTest.deploy(context, "sender", "<startEvent id=\"none\"/>",
                    "<endEvent id=\"me\"><messageEventDefinition messageRef=\"m\"/></endEvent>",
                    "<endEvent id=\"se\"><signalEventDefinition signalRef=\"s\"/></endEvent>");
            final ProcessInstance sender = context.getBean(ProcessEngineService.class).startProcess("sender", null);

            this.executeStep(context, sender, "me");
            Assertions.assertEquals(List.of("bpmn:message:m"), EventStartTaskTest.due(tasks).stream()
                    .map(RecordingTaskPersistence.Recorded::waitingFor).toList());
            this.executeStep(context, sender, "se");
            Assertions.assertEquals(2, EventStartTaskTest.due(tasks).size());
            Assertions.assertNull(this.ended(sender), "the start event step is still pending");
        });
    }

    @Test
    void endEventEndsInstanceLikeNoneEndEvent() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
        this.withEngine(tasks, context -> {
            EventStartTaskTest.deploy(context, "sender",
                    "<endEvent id=\"me\"><messageEventDefinition messageRef=\"m\"/></endEvent>");
            final ProcessInstance sender = this.instances.create(
                    context.getBean(ProcessDefinitionService.class).retrieveLatest("sender"), Map.of(), null);

            this.executeStep(context, sender, "me");
            Assertions.assertNotNull(this.ended(sender));
        });
    }

    @Test
    void unsupportedCasesFailEndEventsAndOnlyLogStartEvents() {
        final RecordingTaskPersistence tasks = new NoEventsTaskPersistence();
        this.withEngine(tasks, context -> {
            EventStartTaskTest.deploy(context, "p", MESSAGE_START,
                    "<endEvent id=\"me\"><messageEventDefinition messageRef=\"m\"/></endEvent>",
                    "<endEvent id=\"noRef\"><signalEventDefinition/></endEvent>");
            Assertions.assertTrue(tasks.persisted().isEmpty());
            final ProcessInstance instance = this.instances.create(
                    context.getBean(ProcessDefinitionService.class).retrieveLatest("p"), Map.of(), null);

            this.assertStepFails(context, instance, "me");
            this.assertStepFails(context, instance, "noRef");
            Assertions.assertNull(this.ended(instance));
            Assertions.assertThrows(ProcessEngineException.class,
                    () -> context.getBean(ProcessEngineService.class).broadcastSignal("s"));
        });
    }

    private void executeStep(final AssertableApplicationContext context, final ProcessInstance instance,
            final String nodeId) throws TaskException, NoSuchProcessInstanceException {
        final ProcessStep step = this.steps.create(instance.id(), nodeId, null, null);
        context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class).execute(step.id());
    }

    private void assertStepFails(final AssertableApplicationContext context, final ProcessInstance instance,
            final String nodeId) throws TaskException, NoSuchProcessInstanceException {
        final ProcessStep step = this.steps.create(instance.id(), nodeId, null, null);
        final TaskException e = Assertions.assertThrows(TaskException.class,
                () -> context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class).execute(step.id()));
        Assertions.assertInstanceOf(ProcessEngineException.class, e.getCause());
    }

    private Date ended(final ProcessInstance instance) {
        return this.instances.created().stream().filter(i -> i.id().equals(instance.id())).findFirst().orElseThrow()
                .endDate();
    }

    /**
     * A task backend that can neither remove tasks nor hold them back until an event.
     */
    private static final class NoEventsTaskPersistence extends RecordingTaskPersistence {
        @Override
        public int remove(final String beanName, final String key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void persistWaiting(final String beanName, final String payload, final String event,
                final String key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int deliver(final String event) {
            throw new UnsupportedOperationException();
        }
    }
}
