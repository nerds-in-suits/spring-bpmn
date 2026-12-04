package de.nemeses.spring.bpmn.exec;

import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ContextConsumer;

import de.nemeses.spring.bpmn.BpmnParseException;
import de.nemeses.spring.bpmn.InMemoryProcessInstanceRepository;
import de.nemeses.spring.bpmn.InMemoryProcessStepRepository;
import de.nemeses.spring.bpmn.ProcessDefinitionAutoConfiguration;
import de.nemeses.spring.bpmn.RecordingTaskPersistence;
import de.nemeses.spring.bpmn.repository.NoSuchProcessDefinitionException;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.ProcessDefinition;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import de.nemeses.spring.tasks.TaskConfiguration;
import de.nemeses.spring.tasks.TaskPersistence;

class ProcessEngineServiceTest {

    private final Map<String, ProcessDefinition> definitions = new HashMap<>();
    private final InMemoryProcessInstanceRepository instances = new InMemoryProcessInstanceRepository();
    private final InMemoryProcessStepRepository steps = new InMemoryProcessStepRepository(this.instances);
    private final RecordingTaskPersistence tasks = new RecordingTaskPersistence();

    private static String bpmn(final String... processes) {
        return "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" id=\"d\" targetNamespace=\"urn:t\">"
                + String.join("", processes) + "</definitions>";
    }

    private void define(final String name, final String bpmnXml) {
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
                .withBean(ProcessDefinitionService.class, () -> new MapDefinitionService(this.definitions))
                .withBean(ProcessInstanceRepository.class, () -> this.instances)
                .withBean(ProcessStepRepository.class, () -> this.steps)
                .withBean(TaskPersistence.class, () -> this.tasks)
                .run(test);
    }

    @Test
    void startByNameCreatesInstanceAndSchedulesEachStartEvent() {
        this.define("order", ProcessEngineServiceTest.bpmn(
                "<process id=\"order\"><startEvent id=\"s1\"/><startEvent id=\"s2\"/><endEvent id=\"e\"/></process>"));
        this.withEngine(context -> {
            final ProcessInstance instance = context.getBean(ProcessEngineService.class)
                    .startProcess("order", Map.of("amount", 3));

            Assertions.assertEquals(List.of(instance), this.instances.created());
            Assertions.assertSame(this.definitions.get("order"), instance.processDefinition());
            Assertions.assertEquals(Map.of("amount", 3), instance.variables());

            final BpmnNodeExecutor nodeTask = context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class);
            Assertions.assertEquals(List.of(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.BEAN_NAME),
                    this.tasks.persisted().stream().map(RecordingTaskPersistence.Recorded::beanName).toList());
            final List<UUID> stepIds = this.tasks.persisted().stream()
                    .map(task -> nodeTask.deserializePayload(task.payload())).toList();
            final List<ProcessStep> started = this.steps.steps(instance.id());
            Assertions.assertEquals(started.stream().map(ProcessStep::id).toList(), stepIds);
            Assertions.assertEquals(List.of("s1", "s2"), started.stream().map(ProcessStep::nodeId).toList());
            Assertions.assertTrue(started.stream().allMatch(step -> step.incomingFlowId() == null
                    && step.endDate() == null && step.startDate() != null));
        });
    }

    @Test
    void startTriggersOnlyStartEventsWithoutEventDefinition() {
        this.define("order", ProcessEngineServiceTest.bpmn("<process id=\"order\"><startEvent id=\"none\"/>"
                + "<startEvent id=\"message\"><messageEventDefinition/></startEvent>"
                + "<startEvent id=\"ref\"><eventDefinitionRef>other</eventDefinitionRef></startEvent></process>"));
        this.define("triggered", ProcessEngineServiceTest.bpmn("<process id=\"triggered\">"
                + "<startEvent id=\"message\"><messageEventDefinition/></startEvent></process>"));
        this.withEngine(context -> {
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);
            Assertions.assertThrows(ProcessEngineException.class, () -> engine.startProcess("triggered", Map.of()));
            Assertions.assertThrows(ProcessEngineException.class,
                    () -> engine.startProcessAt(this.definitions.get("order"), "missing", Map.of()));
            this.assertNothingCreated();

            final ProcessInstance none = engine.startProcess("order", Map.of());
            Assertions.assertEquals(List.of("none"),
                    this.steps.steps(none.id()).stream().map(ProcessStep::nodeId).toList());
            final ProcessInstance message = engine.startProcessAt(this.definitions.get("order"), "message",
                    Map.of("a", 1));
            Assertions.assertEquals(List.of("message"),
                    this.steps.steps(message.id()).stream().map(ProcessStep::nodeId).toList());
            Assertions.assertEquals(Map.of("a", 1), message.variables());
        });
    }

    @Test
    void startUsesProcessMatchingDefinitionName() {
        this.define("Second", ProcessEngineServiceTest.bpmn("<process id=\"a\"><startEvent id=\"sa\"/></process>",
                "<process id=\"b\" name=\"Second\"><startEvent id=\"sb\"/></process>"));
        this.withEngine(context -> {
            context.getBean(ProcessEngineService.class).startProcess(this.definitions.get("Second"), null);

            Assertions.assertEquals(1, this.tasks.persisted().size());
            Assertions.assertEquals(List.of("sb"), this.steps.steps(this.instances.created().get(0).id()).stream()
                    .map(ProcessStep::nodeId).toList());
            Assertions.assertEquals(Map.of(), this.instances.created().get(0).variables());
        });
    }

    @Test
    void startUnknownDefinitionFails() {
        this.withEngine(context -> {
            final ProcessEngineException e = Assertions.assertThrows(ProcessEngineException.class,
                    () -> context.getBean(ProcessEngineService.class).startProcess("missing", Map.of()));
            Assertions.assertInstanceOf(NoSuchProcessDefinitionException.class, e.getCause());
            this.assertNothingCreated();
        });
    }

    @Test
    void startWithoutStartEventFails() {
        this.define("empty", ProcessEngineServiceTest.bpmn("<process id=\"empty\"><endEvent id=\"e\"/></process>"));
        this.withEngine(context -> {
            Assertions.assertThrows(ProcessEngineException.class,
                    () -> context.getBean(ProcessEngineService.class).startProcess("empty", Map.of()));
            this.assertNothingCreated();
        });
    }

    @Test
    void startWithoutMatchingProcessFails() {
        this.define("other", ProcessEngineServiceTest.bpmn("<process id=\"p\"><startEvent id=\"s\"/></process>"));
        this.withEngine(context -> {
            Assertions.assertThrows(ProcessEngineException.class,
                    () -> context.getBean(ProcessEngineService.class).startProcess("other", Map.of()));
            this.assertNothingCreated();
        });
    }

    @Test
    void startInvalidDocumentFails() {
        this.define("broken", "<nope/>");
        this.withEngine(context -> {
            final ProcessEngineException e = Assertions.assertThrows(ProcessEngineException.class,
                    () -> context.getBean(ProcessEngineService.class).startProcess("broken", Map.of()));
            Assertions.assertInstanceOf(BpmnParseException.class, e.getCause());
            this.assertNothingCreated();
        });
    }

    @Test
    void updateVariablesMergesAndRemovesNullValues() {
        this.define("order", ProcessEngineServiceTest.bpmn("<process id=\"order\"><startEvent id=\"s\"/></process>"));
        this.withEngine(context -> {
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);
            final ProcessInstance instance = engine.startProcess("order", Map.of("a", 1, "b", Map.of("x", 1), "c", 3));
            final Map<String, Object> changes = new HashMap<>();
            changes.put("b", Map.of("y", 2));
            changes.put("c", null);
            changes.put("d", "new");
            changes.put("missing", null);

            final ProcessInstance updated = engine.updateVariables(instance.id(), changes, false);
            final Map<String, Object> expected = Map.of("a", 1, "b", Map.of("y", 2), "d", "new");
            Assertions.assertEquals(expected, updated.variables());
            Assertions.assertEquals(expected, this.instances.retrieve(instance.id()).variables());

            Assertions.assertEquals(expected, engine.updateVariables(instance.id(), null, false).variables());
            Assertions.assertEquals(expected, engine.updateVariables(instance.id(), Map.of(), false).variables());
        });
    }

    @Test
    void updateVariablesReplacesAll() {
        this.define("order", ProcessEngineServiceTest.bpmn("<process id=\"order\"><startEvent id=\"s\"/></process>"));
        this.withEngine(context -> {
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);
            final ProcessInstance instance = engine.startProcess("order", Map.of("a", 1, "b", 2));

            Assertions.assertEquals(Map.of("b", 3, "c", 4),
                    engine.updateVariables(instance.id(), Map.of("b", 3, "c", 4), true).variables());
            Assertions.assertEquals(Map.of(), engine.updateVariables(instance.id(), null, true).variables());
            Assertions.assertEquals(Map.of(), this.instances.retrieve(instance.id()).variables());
        });
    }

    @Test
    void invalidVariableUpdatesFail() {
        this.define("order", ProcessEngineServiceTest.bpmn("<process id=\"order\"><startEvent id=\"s\"/></process>"));
        this.withEngine(context -> {
            final ProcessEngineService engine = context.getBean(ProcessEngineService.class);
            final ProcessInstance instance = engine.startProcess("order", Map.of("a", 1));

            final ProcessEngineException unknown = Assertions.assertThrows(ProcessEngineException.class,
                    () -> engine.updateVariables(UUID.randomUUID(), Map.of("a", 2), false));
            Assertions.assertInstanceOf(NoSuchProcessInstanceException.class, unknown.getCause());
            final Map<String, Object> nullValue = new HashMap<>();
            nullValue.put("a", null);
            Assertions.assertThrows(ProcessEngineException.class,
                    () -> engine.updateVariables(instance.id(), nullValue, true), "null value in replace mode");
            final Map<String, Object> nullKey = new HashMap<>();
            nullKey.put(null, 2);
            Assertions.assertThrows(ProcessEngineException.class,
                    () -> engine.updateVariables(instance.id(), nullKey, false), "null key");
            Assertions.assertEquals(Map.of("a", 1), this.instances.retrieve(instance.id()).variables());

            this.instances.updateEndDate(instance.id(), new Date());
            final ProcessEngineException ended = Assertions.assertThrows(ProcessEngineException.class,
                    () -> engine.updateVariables(instance.id(), Map.of("a", 2), false));
            Assertions.assertNull(ended.getCause());
            Assertions.assertThrows(ProcessEngineException.class,
                    () -> engine.updateVariables(instance.id(), Map.of(), true));
            Assertions.assertEquals(Map.of("a", 1), this.instances.retrieve(instance.id()).variables());
        });
    }

    private void assertNothingCreated() {
        Assertions.assertTrue(this.instances.created().isEmpty());
        Assertions.assertTrue(this.tasks.persisted().isEmpty());
    }

    record MapDefinitionService(Map<String, ProcessDefinition> definitions) implements ProcessDefinitionService {

        @Override
        public void register(final ProcessDefinition definition) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ProcessDefinition retrieveLatest(final String name) throws NoSuchProcessDefinitionException {
            final ProcessDefinition definition = this.definitions.get(name);
            if (definition == null) {
                throw new NoSuchProcessDefinitionException(name);
            }
            return definition;
        }

        @Override
        public Collection<ProcessDefinition> retrieveAll(final String name) {
            return this.definitions.containsKey(name) ? List.of(this.definitions.get(name)) : List.of();
        }

        @Override
        public List<ProcessDefinition> retrieveLatestAll() {
            return this.definitions.values().stream()
                    .sorted((a, b) -> a.name().compareTo(b.name()))
                    .toList();
        }
    }
}
