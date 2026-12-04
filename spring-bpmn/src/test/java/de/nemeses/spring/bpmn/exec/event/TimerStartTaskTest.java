package de.nemeses.spring.bpmn.exec.event;

import java.time.Instant;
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
 * Deploys processes with timer start events and executes the recorded {@link TimerStartTask}s.
 */
class TimerStartTaskTest {

    private static final String DATE = "<timeDate>2999-01-01T00:00:00Z</timeDate>";

    private boolean failing;
    private final InMemoryProcessInstanceRepository instances = new InMemoryProcessInstanceRepository() {
        @Override
        public ProcessInstance create(final ProcessDefinition definition, final Map<String, Object> variables,
                final ProcessStep parentStep) {
            if (TimerStartTaskTest.this.failing) {
                throw new IllegalStateException("failed");
            }
            return super.create(definition, variables, parentStep);
        }
    };
    private final InMemoryProcessStepRepository steps = new InMemoryProcessStepRepository(this.instances);

    private static String timer(final String id, final String time) {
        return "<startEvent id=\"" + id + "\"><timerEventDefinition>" + time + "</timerEventDefinition></startEvent>";
    }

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

    private static void deploy(final AssertableApplicationContext context, final String rootElements,
            final String... flowElements) {
        Assertions.assertTrue(context.getBean(ProcessDefinitionDeployer.class).deploy("p",
                "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" id=\"d\" targetNamespace=\"urn:t\">"
                        + rootElements + "<process id=\"p\">" + String.join("", flowElements)
                        + "</process></definitions>").isPresent());
    }

    private static void execute(final AssertableApplicationContext context,
            final RecordingTaskPersistence.Recorded task) throws TaskException {
        context.getBean(TimerStartTask.class).executeSerialized(task.payload());
    }

    private static List<String> startEvents(final AssertableApplicationContext context,
            final RecordingTaskPersistence tasks) {
        return tasks.persisted().stream()
                .map(task -> context.getBean(TimerStartTask.class).deserializePayload(task.payload()).startEvent())
                .toList();
    }

    @Test
    void schedulesOneTaskPerValidTimerStartEvent() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
        this.withEngine(tasks, context -> {
            TimerStartTaskTest.deploy(context,
                    "<timerEventDefinition id=\"root\">" + DATE + "</timerEventDefinition>",
                    "<startEvent id=\"none\"/>",
                    TimerStartTaskTest.timer("date", DATE),
                    "<startEvent id=\"ref\"><eventDefinitionRef>root</eventDefinitionRef></startEvent>",
                    "<startEvent id=\"badRef\"><eventDefinitionRef>missing</eventDefinitionRef></startEvent>",
                    "<startEvent id=\"signal\"><signalEventDefinition/></startEvent>",
                    "<startEvent id=\"several\"><timerEventDefinition>" + DATE
                            + "</timerEventDefinition><signalEventDefinition/></startEvent>",
                    TimerStartTaskTest.timer("past", "<timeDate>2000-01-01T00:00:00Z</timeDate>"),
                    TimerStartTaskTest.timer("invalid", "<timeCycle>0 0 12 * * ?</timeCycle>"),
                    TimerStartTaskTest.timer("cycle", "<timeCycle>R/2000-01-01T00:00:00Z/P1D</timeCycle>"));

            Assertions.assertEquals(List.of("date", "ref", "cycle"), TimerStartTaskTest.startEvents(context, tasks));
            final RecordingTaskPersistence.Recorded date = tasks.persisted().getFirst();
            Assertions.assertEquals(TimerStartTask.BEAN_NAME, date.beanName());
            Assertions.assertEquals("p", date.key());
            Assertions.assertEquals(Date.from(Instant.parse("2999-01-01T00:00:00Z")), date.earliestExecution());
            final Date cycle = tasks.persisted().getLast().earliestExecution();
            Assertions.assertTrue(cycle.after(new Date())
                    && cycle.toInstant().isBefore(Instant.now().plusSeconds(90_000)), cycle.toString());
        });
    }

    @Test
    void newVersionRemovesTimers() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
        this.withEngine(tasks, context -> {
            TimerStartTaskTest.deploy(context, "", TimerStartTaskTest.timer("a", DATE),
                    TimerStartTaskTest.timer("b", DATE));
            TimerStartTaskTest.deploy(context, "", TimerStartTaskTest.timer("c", DATE));
            Assertions.assertEquals(List.of("c"), TimerStartTaskTest.startEvents(context, tasks));
            TimerStartTaskTest.deploy(context, "", "<startEvent id=\"none\"/>");
            Assertions.assertTrue(tasks.persisted().isEmpty());
        });
    }

    @Test
    void timerOfReplacedVersionDoesNothing() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence() {
            @Override
            public int remove(final String beanName, final String key) {
                throw new UnsupportedOperationException();
            }
        };
        this.withEngine(tasks, context -> {
            TimerStartTaskTest.deploy(context, "", TimerStartTaskTest.timer("t", "<timeCycle>R/PT1H</timeCycle>"));
            TimerStartTaskTest.deploy(context, "", TimerStartTaskTest.timer("t", "<timeCycle>R/PT2H</timeCycle>"));
            Assertions.assertEquals(2, tasks.persisted().size());

            TimerStartTaskTest.execute(context, tasks.persisted().getFirst());
            Assertions.assertTrue(this.instances.created().isEmpty());
            Assertions.assertEquals(2, tasks.persisted().size());
        });
    }

    @Test
    void taskSchedulesNextOccurrenceAndStartsInstanceAtItsStartEvent() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
        this.withEngine(tasks, context -> {
            TimerStartTaskTest.deploy(context, "", "<startEvent id=\"none\"/>",
                    TimerStartTaskTest.timer("t", "<timeCycle>R2/PT1H</timeCycle>"));
            final RecordingTaskPersistence.Recorded first = tasks.persisted().getFirst();
            TimerStartTaskTest.execute(context, first);

            Assertions.assertEquals(List.of("t"), this.steps.steps(this.instances.created().getFirst().id()).stream()
                    .map(ProcessStep::nodeId).toList());
            final RecordingTaskPersistence.Recorded second = tasks.persisted().get(1);
            Assertions.assertEquals(TimerStartTask.BEAN_NAME, second.beanName());
            Assertions.assertEquals(3_600_000L,
                    second.earliestExecution().getTime() - first.earliestExecution().getTime());

            TimerStartTaskTest.execute(context, second);
            Assertions.assertEquals(2, this.instances.created().size());
            Assertions.assertEquals(2, tasks.persisted().stream()
                    .filter(task -> task.beanName().equals(TimerStartTask.BEAN_NAME)).count());
        });
    }

    @Test
    void failingStartDoesNotEndCycle() {
        final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
        this.withEngine(tasks, context -> {
            TimerStartTaskTest.deploy(context, "", TimerStartTaskTest.timer("t", "<timeCycle>R/PT1H</timeCycle>"));
            this.failing = true;
            Assertions.assertThrows(IllegalStateException.class,
                    () -> TimerStartTaskTest.execute(context, tasks.persisted().getFirst()));
            Assertions.assertEquals(2, tasks.persisted().size());
        });
    }
}
