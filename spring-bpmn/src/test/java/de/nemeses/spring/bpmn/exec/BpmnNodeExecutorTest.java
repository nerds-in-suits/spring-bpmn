package de.nemeses.spring.bpmn.exec;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ContextConsumer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import de.nemeses.spring.bpmn.InMemoryProcessInstanceRepository;
import de.nemeses.spring.bpmn.InMemoryProcessStepRepository;
import de.nemeses.spring.bpmn.ProcessDefinitionAutoConfiguration;
import de.nemeses.spring.bpmn.RecordingTaskPersistence;
import de.nemeses.spring.bpmn.model.bpmn20.FlowNode;
import de.nemeses.spring.bpmn.model.bpmn20.SequenceFlow;
import de.nemeses.spring.bpmn.model.bpmn20.Task;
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
import de.nemeses.spring.tasks.TaskImplementation;
import de.nemeses.spring.tasks.TaskPersistence;

/**
 * Executes single steps through the {@link BpmnNodeExecutor} with in-memory repositories and recorded tasks and checks
 * how the {@link InvokerRegistry} collects its {@link Invoker}s.
 */
class BpmnNodeExecutorTest {

    private static final String SPRING_NS = "xmlns:spring=\"" + BpmnNodeExecutor.NAMESPACE + "\" ";
    private static final String XSI_NS = "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" ";

    private final InMemoryProcessInstanceRepository instances = new InMemoryProcessInstanceRepository();
    private final InMemoryProcessStepRepository steps = new InMemoryProcessStepRepository(this.instances);
    private final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
    private final List<BpmnNodeContext> calls = new ArrayList<>();
    private final List<String> mdc = new ArrayList<>();

    private ProcessInstance instance(final String processContent) {
        return this.instance("", processContent);
    }

    private ProcessInstance instance(final String definitionsAttributes, final String processContent) {
        final String bpmnXml = "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" " + SPRING_NS
                + XSI_NS + definitionsAttributes + " id=\"definitions\" targetNamespace=\"urn:t\"><process id=\"p\">"
                + processContent + "</process></definitions>";
        return this.instances.create(new ProcessDefinition() {
            @Override
            public String name() {
                return "p";
            }

            @Override
            public Date createdDate() {
                return new Date();
            }

            @Override
            public String bpmnXml() {
                return bpmnXml;
            }
        }, Map.of("amount", 3));
    }

    private void withEngine(final ContextConsumer<AssertableApplicationContext> test) {
        this.engine().run(test);
    }

    private ApplicationContextRunner engine() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ProcessDefinitionAutoConfiguration.class))
                .withUserConfiguration(TaskConfiguration.class)
                .withBean(ProcessDefinitionService.class, () -> new ProcessEngineServiceTest.MapDefinitionService(Map.of()))
                .withBean(ProcessInstanceRepository.class, () -> this.instances)
                .withBean(ProcessStepRepository.class, () -> this.steps)
                .withBean(TaskPersistence.class, () -> this.tasks)
                .withBean("recording", BpmnNodeImplementation.class, () -> this.calls::add)
                .withBean("mdc", BpmnNodeImplementation.class, () -> context -> {
                    this.mdc.add(MDC.get(BpmnNodeExecutor.MDC_PROCESS_INSTANCE_ID));
                    this.mdc.add(MDC.get(BpmnNodeExecutor.MDC_STEP_ID));
                })
                .withBean("failing", BpmnNodeImplementation.class, () -> context -> {
                    throw new ProcessEngineException("failed");
                })
                .withBean("writing", BpmnNodeImplementation.class, () -> context -> {
                    context.setVariable("result", "ok");
                    context.removeVariable("amount");
                    context.removeVariable("missing");
                    this.calls.add(context);
                })
                .withBean("writingThenFailing", BpmnNodeImplementation.class, () -> context -> {
                    context.setVariable("result", "ok");
                    throw new ProcessEngineException("failed");
                })
                .withBean("counting", BpmnNodeImplementation.class, () -> context -> {
                    context.setVariable("count", ((Integer) context.variables().getOrDefault("count", 0)) + 1);
                    this.calls.add(context);
                })
                .withBean("countingThenFailing", BpmnNodeImplementation.class, () -> context -> {
                    context.setVariable("count", ((Integer) context.variables().getOrDefault("count", 0)) + 1);
                    if (context.loopCounter() == 1) {
                        throw new ProcessEngineException("failed");
                    }
                });
    }

    private static void execute(final AssertableApplicationContext context, final ProcessStep step)
            throws TaskException {
        context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class).execute(step.id());
    }

    /**
     * Creates a step (without incoming flow) for the node and executes it.
     */
    private ProcessStep execute(final AssertableApplicationContext context, final ProcessInstance instance,
            final String nodeId) throws TaskException, NoSuchProcessInstanceException {
        final ProcessStep step = this.steps.create(instance.id(), nodeId, null, null);
        BpmnNodeExecutorTest.execute(context, step);
        return step;
    }

    /**
     * Reaches the node at the top level without incoming flow ({@link Invoker#trigger}).
     */
    private static ProcessStep trigger(final AssertableApplicationContext context, final ProcessInstance instance,
            final String nodeId) throws ProcessEngineException {
        return context.getBean(InvokerRegistry.class).trigger(instance, nodeId, null, null);
    }

    private void assertFails(final AssertableApplicationContext context, final ProcessInstance instance,
            final String nodeId) throws NoSuchProcessInstanceException {
        final ProcessStep step = this.steps.create(instance.id(), nodeId, null, null);
        final TaskException e = Assertions.assertThrows(TaskException.class,
                () -> BpmnNodeExecutorTest.execute(context, step));
        Assertions.assertInstanceOf(ProcessEngineException.class, e.getCause());
    }

    /**
     * @return the steps of all triggered tasks, in trigger order
     */
    private List<ProcessStep> triggered(final AssertableApplicationContext context) {
        try {
            final BpmnNodeExecutor nodeTask = context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class);
            final List<ProcessStep> result = new ArrayList<>();
            for (final RecordingTaskPersistence.Recorded task : this.tasks.persisted()) {
                Assertions.assertEquals(BpmnNodeExecutor.BEAN_NAME, task.beanName());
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

    private ProcessStep triggered(final AssertableApplicationContext context, final String nodeId) {
        return this.triggered(context).stream().filter(step -> step.nodeId().equals(nodeId)).findFirst().orElseThrow();
    }

    private Date endDate(final ProcessInstance instance) {
        return this.instances.created().stream().filter(i -> i.id().equals(instance.id())).findFirst().orElseThrow()
                .endDate();
    }

    private ProcessStep stored(final ProcessStep step) throws NoSuchProcessStepException {
        return this.steps.retrieve(step.id());
    }

    @Test
    void startTaskAndEndRunThroughProcess() {
        final ProcessInstance instance = this.instance("<startEvent id=\"s\"/><task id=\"t\"/><endEvent id=\"e\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"t\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            final ProcessStep start = this.execute(context, instance, "s");
            final ProcessStep task = this.triggered(context, "t");
            Assertions.assertEquals(instance.id(), task.processInstanceId());
            Assertions.assertEquals("f1", task.incomingFlowId());
            Assertions.assertNull(task.endDate());
            Assertions.assertNotNull(this.stored(start).endDate());
            Assertions.assertNull(this.endDate(instance));

            this.execute(context, task);
            Assertions.assertEquals(List.of("t", "e"), this.triggeredNodes(context));

            this.execute(context, this.triggered(context, "e"));
            Assertions.assertEquals(List.of("t", "e"), this.triggeredNodes(context));
            Assertions.assertNotNull(this.endDate(instance));

            final List<ProcessStep> trail = this.steps.steps(instance.id());
            Assertions.assertEquals(List.of("s", "t", "e"), trail.stream().map(ProcessStep::nodeId).toList());
            Assertions.assertTrue(trail.stream().allMatch(step -> step.endDate() != null));
        });
    }

    @Test
    void manualTaskPassesThrough() {
        final ProcessInstance instance = this.instance("<startEvent id=\"s\"/><manualTask id=\"m\"/>"
                + "<endEvent id=\"e\"/><sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"m\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"m\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "s");
            final ProcessStep manual = this.triggered(context, "m");
            this.execute(context, manual);
            Assertions.assertNotNull(this.stored(manual).endDate());
            Assertions.assertEquals(List.of("m", "e"), this.triggeredNodes(context));
            Assertions.assertEquals(Map.of("amount", 3), this.instances.retrieve(instance.id()).variables());

            this.execute(context, this.triggered(context, "e"));
            Assertions.assertNotNull(this.endDate(instance));
        });
    }

    @Test
    void manualTaskTakesFlowsLikeAnActivity() {
        final ProcessInstance instance = this.instance("<manualTask id=\"m\" default=\"fd\"/>"
                + "<task id=\"a\"/><task id=\"b\"/><task id=\"c\"/><task id=\"d\"/>"
                + "<sequenceFlow id=\"fa\" sourceRef=\"m\" targetRef=\"a\"/>"
                + BpmnNodeExecutorTest.flow("fb", "m", "b", "amount == 3")
                + BpmnNodeExecutorTest.flow("fc", "m", "c", "amount == 4")
                + "<sequenceFlow id=\"fd\" sourceRef=\"m\" targetRef=\"d\"/>");
        final ProcessInstance onlyDefault = this.instance("<manualTask id=\"m\" default=\"fd\"/>"
                + "<task id=\"c\"/><task id=\"d\"/>"
                + BpmnNodeExecutorTest.flow("fc", "m", "c", "amount == 4")
                + "<sequenceFlow id=\"fd\" sourceRef=\"m\" targetRef=\"d\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "m");
            Assertions.assertEquals(List.of("a", "b"), this.triggeredNodes(context));

            this.execute(context, onlyDefault, "m");
            Assertions.assertEquals(List.of("a", "b", "d"), this.triggeredNodes(context));
        });
    }

    @Test
    void completedStepIsSkipped() {
        final ProcessInstance instance = this.instance("<task id=\"t\"/><task id=\"a\"/>"
                + "<sequenceFlow id=\"f\" sourceRef=\"t\" targetRef=\"a\"/>");
        this.withEngine(context -> {
            final ProcessStep step = this.execute(context, instance, "t");
            final Date completed = this.stored(step).endDate();

            BpmnNodeExecutorTest.execute(context, step);
            Assertions.assertEquals(List.of("a"), this.triggeredNodes(context));
            Assertions.assertSame(completed, this.stored(step).endDate());
        });
    }

    @Test
    void endEventEndsInstanceOnlyWithoutPendingSteps() {
        final ProcessInstance instance = this.instance("<startEvent id=\"s1\"/><startEvent id=\"s2\"/>"
                + "<endEvent id=\"e1\"/><endEvent id=\"e2\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"s1\" targetRef=\"e1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"s2\" targetRef=\"e2\"/>");
        this.withEngine(context -> {
            final ProcessStep start1 = this.steps.create(instance.id(), "s1", null, null);
            final ProcessStep start2 = this.steps.create(instance.id(), "s2", null, null);
            this.execute(context, start1);
            this.execute(context, this.triggered(context, "e1"));
            Assertions.assertNull(this.endDate(instance));

            this.execute(context, start2);
            Assertions.assertNull(this.endDate(instance));
            this.execute(context, this.triggered(context, "e2"));
            Assertions.assertNotNull(this.endDate(instance));
        });
    }

    @Test
    void parallelGatewayJoinsBranchesOnce() {
        final ProcessInstance instance = this.instance("<parallelGateway id=\"fork\"/><task id=\"a\"/><task id=\"b\"/>"
                + "<parallelGateway id=\"join\"/><endEvent id=\"e\"/>"
                + "<sequenceFlow id=\"fa\" sourceRef=\"fork\" targetRef=\"a\"/>"
                + "<sequenceFlow id=\"fb\" sourceRef=\"fork\" targetRef=\"b\"/>"
                + "<sequenceFlow id=\"ja\" sourceRef=\"a\" targetRef=\"join\"/>"
                + "<sequenceFlow id=\"jb\" sourceRef=\"b\" targetRef=\"join\"/>"
                + "<sequenceFlow id=\"fe\" sourceRef=\"join\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "fork");
            Assertions.assertEquals(List.of("a", "b"), this.triggeredNodes(context));

            this.execute(context, this.triggered(context, "a"));
            // parked at the join: a pending step without task
            final ProcessStep joinA = this.steps.pending(instance.id(), "join").get(0);
            Assertions.assertEquals("ja", joinA.incomingFlowId());
            Assertions.assertEquals(List.of("a", "b"), this.triggeredNodes(context));

            this.execute(context, this.triggered(context, "b"));
            // the step completing the set gets the task
            final ProcessStep joinB = this.triggered(context).get(2);
            Assertions.assertEquals("jb", joinB.incomingFlowId());
            this.execute(context, joinB);
            Assertions.assertNotNull(this.stored(joinA).endDate());
            Assertions.assertNotNull(this.stored(joinB).endDate());
            Assertions.assertEquals(List.of("a", "b", "join", "e"), this.triggeredNodes(context));

            this.execute(context, this.triggered(context, "e"));
            Assertions.assertNotNull(this.endDate(instance));
        });
    }

    @Test
    void parallelGatewayJoinContinuesOnFirstCompleteSet() {
        final ProcessInstance instance = this.instance("<parallelGateway id=\"join\"/><task id=\"t\"/>"
                + "<task id=\"a\"/><task id=\"b\"/>"
                + "<sequenceFlow id=\"ja\" sourceRef=\"a\" targetRef=\"join\"/>"
                + "<sequenceFlow id=\"jb\" sourceRef=\"b\" targetRef=\"join\"/>"
                + "<sequenceFlow id=\"ft\" sourceRef=\"join\" targetRef=\"t\"/>");
        this.withEngine(context -> {
            final ProcessStep a1 = this.steps.create(instance.id(), "join", "ja", null);
            final ProcessStep a2 = this.steps.create(instance.id(), "join", "ja", null);
            final ProcessStep b1 = this.steps.create(instance.id(), "join", "jb", null);

            // the newer step on flow ja completes the join with the oldest one of each flow
            this.execute(context, a2);
            Assertions.assertEquals(List.of("t"), this.triggeredNodes(context));
            Assertions.assertNotNull(this.stored(a1).endDate());
            Assertions.assertNotNull(this.stored(b1).endDate());
            Assertions.assertNull(this.stored(a2).endDate());

            // the steps completed by the join are skipped, a2 waits for the next step on jb
            this.execute(context, a1);
            this.execute(context, b1);
            this.execute(context, a2);
            Assertions.assertEquals(List.of("t"), this.triggeredNodes(context));
            Assertions.assertNull(this.stored(a2).endDate());
        });
    }

    @Test
    void stepOfEndedInstanceIsSkipped() {
        final ProcessInstance instance = this.instance("<task id=\"t\"/><endEvent id=\"e\"/><endEvent id=\"e2\"/>"
                + "<sequenceFlow id=\"f\" sourceRef=\"t\" targetRef=\"e2\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "e");
            final Date endDate = this.endDate(instance);

            final ProcessStep task = this.execute(context, instance, "t");
            this.execute(context, instance, "e2");
            Assertions.assertTrue(this.tasks.persisted().isEmpty());
            Assertions.assertSame(endDate, this.endDate(instance));
            Assertions.assertNull(this.stored(task).endDate());
        });
    }

    @Test
    void endEventWithUnsupportedEventDefinitionFails() {
        final ProcessInstance instance = this.instance("<endEvent id=\"error\"><errorEventDefinition/></endEvent>"
                + "<endEvent id=\"both\"><terminateEventDefinition/><signalEventDefinition/></endEvent>"
                + "<endEvent id=\"ref\"><eventDefinitionRef>missing</eventDefinitionRef></endEvent>");
        this.withEngine(context -> {
            this.assertFails(context, instance, "error");
            this.assertFails(context, instance, "both");
            this.assertFails(context, instance, "ref");
            Assertions.assertNull(this.endDate(instance));
        });
    }

    @Test
    void terminateEndEventEndsInstanceWithAllPendingSteps() {
        final ProcessInstance instance = this.instance("<task id=\"t\"/><subProcess id=\"sp\"><startEvent id=\"ss\"/>"
                + "</subProcess><endEvent id=\"e\"><terminateEventDefinition/></endEvent>"
                + "<task id=\"next\"/><sequenceFlow id=\"f\" sourceRef=\"t\" targetRef=\"next\"/>");
        this.withEngine(context -> {
            final ProcessStep task = BpmnNodeExecutorTest.trigger(context, instance, "t");
            BpmnNodeExecutorTest.trigger(context, instance, "sp");
            this.execute(context, instance, "e");

            Assertions.assertNotNull(this.endDate(instance));
            Assertions.assertEquals(4, this.steps.steps(instance.id()).size());
            Assertions.assertEquals(0, this.steps.countPending(instance.id()));

            BpmnNodeExecutorTest.execute(context, task);
            Assertions.assertEquals(List.of("t", "ss"), this.triggeredNodes(context));
        });
    }

    @Test
    void terminateEndEventInSubProcessEndsOnlyTheSubProcess() {
        final ProcessInstance instance = this.instance("<task id=\"t\"/><subProcess id=\"sp\"><startEvent id=\"ss\"/>"
                + "<subProcess id=\"inner\"><startEvent id=\"is\"/></subProcess>"
                + "<endEvent id=\"e\"><terminateEventDefinition/></endEvent></subProcess>"
                + "<task id=\"next\"/><sequenceFlow id=\"f\" sourceRef=\"sp\" targetRef=\"next\"/>");
        this.withEngine(context -> {
            final ProcessStep task = BpmnNodeExecutorTest.trigger(context, instance, "t");
            final ProcessStep subProcess = BpmnNodeExecutorTest.trigger(context, instance, "sp");
            context.getBean(InvokerRegistry.class).trigger(instance, "inner", null, subProcess.id());
            BpmnNodeExecutorTest.execute(context, this.steps.create(instance.id(), "e", null, subProcess.id()));

            Assertions.assertNull(this.endDate(instance));
            Assertions.assertNull(this.stored(task).endDate());
            Assertions.assertNull(this.stored(subProcess).endDate());
            Assertions.assertEquals(2, this.steps.countPending(instance.id()));

            BpmnNodeExecutorTest.execute(context, this.triggered(context, "sp"));
            Assertions.assertEquals(List.of("t", "ss", "is", "sp", "next"), this.triggeredNodes(context));
        });
    }

    @Test
    void subProcessStartEventWithEventDefinitionFails() {
        final ProcessInstance instance = this.instance("<task id=\"t\"/><subProcess id=\"sp\"><startEvent id=\"ss\"/>"
                + "<startEvent id=\"timer\"><timerEventDefinition/></startEvent></subProcess>"
                + "<sequenceFlow id=\"f\" sourceRef=\"t\" targetRef=\"sp\"/>");
        this.withEngine(context -> this.assertFails(context, instance, "t"));
    }

    @Test
    void serviceTaskCallsImplementationWithVariables() {
        final ProcessInstance instance = this.instance("<serviceTask id=\"st\" spring:bean=\"recording\"/>"
                + "<endEvent id=\"e\"/><sequenceFlow id=\"f\" sourceRef=\"st\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "st");

            Assertions.assertEquals(1, this.calls.size());
            final BpmnNodeContext call = this.calls.get(0);
            Assertions.assertEquals(instance.id(), call.processInstanceId());
            Assertions.assertEquals("st", call.nodeId());
            Assertions.assertEquals(Map.of("amount", 3), call.variables());
            Assertions.assertThrows(UnsupportedOperationException.class, () -> call.variables().put("x", 1));
            Assertions.assertEquals(List.of("e"), this.triggeredNodes(context));
        });
    }

    @Test
    void stepRunsWithProcessInstanceAndStepIdInMdc() {
        final ProcessInstance instance = this.instance("<serviceTask id=\"st\" spring:bean=\"mdc\"/>");
        this.withEngine(context -> {
            final ProcessStep step = this.execute(context, instance, "st");

            Assertions.assertEquals(List.of(instance.id().toString(), step.id().toString()), this.mdc);
            Assertions.assertNull(MDC.get(BpmnNodeExecutor.MDC_PROCESS_INSTANCE_ID));
            Assertions.assertNull(MDC.get(BpmnNodeExecutor.MDC_STEP_ID));
        });
    }

    @Test
    void failedStepRemovesMdcKeys() {
        final ProcessInstance instance = this.instance("<serviceTask id=\"st\" spring:bean=\"failing\"/>");
        this.withEngine(context -> {
            this.assertFails(context, instance, "st");

            Assertions.assertNull(MDC.get(BpmnNodeExecutor.MDC_PROCESS_INSTANCE_ID));
            Assertions.assertNull(MDC.get(BpmnNodeExecutor.MDC_STEP_ID));
        });
    }

    @Test
    void serviceTaskStoresChangedVariables() {
        final ProcessInstance instance = this.instance("<serviceTask id=\"st\" spring:bean=\"writing\"/>"
                + "<endEvent id=\"e\"/><sequenceFlow id=\"f\" sourceRef=\"st\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "st");

            Assertions.assertEquals(Map.of("result", "ok"), this.calls.get(0).variables());
            Assertions.assertEquals(Map.of("result", "ok"), this.instances.retrieve(instance.id()).variables());
            Assertions.assertEquals(List.of("e"), this.triggeredNodes(context));
        });
    }

    @Test
    void conditionsOutOfServiceTaskSeeChangedVariables() {
        final ProcessInstance instance = this.instance("<serviceTask id=\"st\" spring:bean=\"writing\" default=\"f3\"/>"
                + "<task id=\"a\"/><task id=\"b\"/><task id=\"c\"/>"
                + BpmnNodeExecutorTest.flow("f1", "st", "a", "result == 'ok'")
                + BpmnNodeExecutorTest.flow("f2", "st", "b", "#amount == null")
                + "<sequenceFlow id=\"f3\" sourceRef=\"st\" targetRef=\"c\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "st");
            Assertions.assertEquals(List.of("a", "b"), this.triggeredNodes(context));
        });
    }

    @Test
    void serviceTaskRejectsNullVariable() {
        final ProcessInstance instance = this.instance("<serviceTask id=\"st\" spring:bean=\"recording\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "st");

            final BpmnNodeContext call = this.calls.get(0);
            Assertions.assertThrows(NullPointerException.class, () -> call.setVariable("x", null));
            Assertions.assertThrows(NullPointerException.class, () -> call.setVariable(null, 1));
        });
    }

    @Test
    void failingServiceTaskDiscardsChangedVariables() {
        final ProcessInstance instance = this.instance("<serviceTask id=\"st\" spring:bean=\"writingThenFailing\"/>"
                + "<endEvent id=\"e\"/><sequenceFlow id=\"f\" sourceRef=\"st\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            this.assertFails(context, instance, "st");

            Assertions.assertEquals(Map.of("amount", 3), this.instances.retrieve(instance.id()).variables());
            Assertions.assertTrue(this.tasks.persisted().isEmpty());
        });
    }

    @Test
    void failingServiceTaskTakesNoFlow() {
        final ProcessInstance instance = this.instance("<serviceTask id=\"st\" spring:bean=\"failing\"/>"
                + "<endEvent id=\"e\"/><sequenceFlow id=\"f\" sourceRef=\"st\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            final ProcessStep step = this.steps.create(instance.id(), "st", null, null);
            final TaskException e = Assertions.assertThrows(TaskException.class,
                    () -> BpmnNodeExecutorTest.execute(context, step));
            Assertions.assertEquals("failed", e.getCause().getMessage());
            Assertions.assertTrue(this.tasks.persisted().isEmpty());
        });
    }

    @Test
    void serviceTaskWithoutOrWithUnknownBeanFails() {
        final ProcessInstance instance = this.instance("<serviceTask id=\"none\"/>"
                + "<serviceTask id=\"unknown\" spring:bean=\"missing\"/>"
                + "<serviceTask id=\"wrongType\" spring:bean=\"" + BpmnNodeExecutor.BEAN_NAME + "\"/>");
        this.withEngine(context -> {
            this.assertFails(context, instance, "none");
            this.assertFails(context, instance, "unknown");
            this.assertFails(context, instance, "wrongType");
        });
    }

    @Test
    void scriptTaskStoresAssignedVariablesForConditions() {
        final ProcessInstance instance = this.instance("<scriptTask id=\"st\" scriptFormat=\""
                + ConditionEvaluator.SPEL_LANGUAGE + "\" default=\"f2\"><script>amount = amount * 2;"
                + " result = (amount &gt; 5 ? 'big' : 'small')</script></scriptTask>"
                + "<task id=\"a\"/><task id=\"b\"/>"
                + BpmnNodeExecutorTest.flow("f1", "st", "a", "result == 'big'")
                + "<sequenceFlow id=\"f2\" sourceRef=\"st\" targetRef=\"b\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "st");

            Assertions.assertEquals(Map.of("amount", 6, "result", "big"),
                    this.instances.retrieve(instance.id()).variables());
            Assertions.assertEquals(List.of("a"), this.triggeredNodes(context));
        });
    }

    @Test
    void failingScriptTaskDiscardsVariablesAndTakesNoFlow() {
        final ProcessInstance instance = this.instance("<scriptTask id=\"st\"><script>result = 'ok'; x = missing"
                + "</script></scriptTask><scriptTask id=\"groovy\" scriptFormat=\"groovy\"><script>x = 1</script>"
                + "</scriptTask><endEvent id=\"e\"/><sequenceFlow id=\"f\" sourceRef=\"st\" targetRef=\"e\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"groovy\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            this.assertFails(context, instance, "st");
            this.assertFails(context, instance, "groovy");

            Assertions.assertEquals(Map.of("amount", 3), this.instances.retrieve(instance.id()).variables());
            Assertions.assertTrue(this.tasks.persisted().isEmpty());
        });
    }

    @Test
    void exclusiveGatewayTakesDefaultFlow() {
        final ProcessInstance instance = this.instance("<exclusiveGateway id=\"g\" default=\"f2\"/>"
                + "<task id=\"a\"/><task id=\"b\"/>"
                + BpmnNodeExecutorTest.flow("f1", "g", "a", "${amount > 5}")
                + "<sequenceFlow id=\"f2\" sourceRef=\"g\" targetRef=\"b\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "g");
            Assertions.assertEquals(List.of("b"), this.triggeredNodes(context));
            Assertions.assertEquals("f2", this.triggered(context, "b").incomingFlowId());
        });
    }

    @Test
    void exclusiveGatewayTakesFirstTrueFlowInDocumentOrder() {
        final ProcessInstance instance = this.instance("<exclusiveGateway id=\"g\" default=\"f1\"/>"
                + "<task id=\"a\"/><task id=\"b\"/><task id=\"c\"/><task id=\"d\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"g\" targetRef=\"a\"/>"
                + BpmnNodeExecutorTest.flow("f2", "g", "b", "amount > 5")
                + BpmnNodeExecutorTest.flow("f3", "g", "c", "${amount &gt;= 3}")
                + BpmnNodeExecutorTest.flow("f4", "g", "d", "#amount == 3"));
        this.withEngine(context -> {
            this.execute(context, instance, "g");
            Assertions.assertEquals(List.of("c"), this.triggeredNodes(context));
        });
    }

    @Test
    void exclusiveGatewayTakesSingleFlow() {
        final ProcessInstance instance = this.instance("<exclusiveGateway id=\"g\"/><task id=\"a\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"g\" targetRef=\"a\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "g");
            Assertions.assertEquals(List.of("a"), this.triggeredNodes(context));
        });
    }

    @Test
    void exclusiveGatewayWithoutTrueConditionOrDefaultFails() {
        final ProcessInstance instance = this.instance("<exclusiveGateway id=\"g\"/><task id=\"a\"/><task id=\"b\"/>"
                + BpmnNodeExecutorTest.flow("f1", "g", "a", "amount > 5")
                + BpmnNodeExecutorTest.flow("f2", "g", "b", "amount &lt; 0"));
        this.withEngine(context -> {
            this.assertFails(context, instance, "g");
            Assertions.assertTrue(this.tasks.persisted().isEmpty());
        });
    }

    @Test
    void parallelGatewayForksToAllFlows() {
        final ProcessInstance instance = this.instance("<parallelGateway id=\"g\"/><task id=\"a\"/><task id=\"b\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"g\" targetRef=\"a\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"g\" targetRef=\"b\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "g");
            Assertions.assertEquals(List.of("a", "b"), this.triggeredNodes(context));
        });
    }

    @Test
    void activityTakesTrueAndUnconditionalFlows() {
        final ProcessInstance instance = this.instance("<task id=\"t\" default=\"f4\"/>"
                + "<task id=\"a\"/><task id=\"b\"/><task id=\"c\"/><task id=\"d\"/><task id=\"e\"/>"
                + BpmnNodeExecutorTest.flow("f1", "t", "a", "amount == 3")
                + BpmnNodeExecutorTest.flow("f2", "t", "b", "amount != 3")
                + "<sequenceFlow id=\"f3\" sourceRef=\"t\" targetRef=\"c\"/>"
                + "<sequenceFlow id=\"f4\" sourceRef=\"t\" targetRef=\"d\"/>"
                + BpmnNodeExecutorTest.flow("f5", "t", "e", "true"));
        this.withEngine(context -> {
            this.execute(context, instance, "t");
            Assertions.assertEquals(List.of("a", "c", "e"), this.triggeredNodes(context));
        });
    }

    @Test
    void activityTakesDefaultFlowIfNoConditionIsTrue() {
        final ProcessInstance instance = this.instance("<serviceTask id=\"st\" spring:bean=\"recording\" default=\"f3\"/>"
                + "<task id=\"a\"/><task id=\"b\"/><task id=\"c\"/>"
                + BpmnNodeExecutorTest.flow("f1", "st", "a", "amount > 5")
                + "<sequenceFlow id=\"f2\" sourceRef=\"st\" targetRef=\"b\"/>"
                + "<sequenceFlow id=\"f3\" sourceRef=\"st\" targetRef=\"c\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "st");
            Assertions.assertEquals(List.of("b", "c"), this.triggeredNodes(context));
        });
    }

    @Test
    void formalExpressionWithSpelLanguageIsEvaluated() {
        final ProcessInstance instance = this.instance("expressionLanguage=\"urn:other\"",
                "<task id=\"t\"/><task id=\"a\"/><sequenceFlow id=\"f\" sourceRef=\"t\" targetRef=\"a\">"
                        + "<conditionExpression xsi:type=\"tFormalExpression\" language=\""
                        + ConditionEvaluator.SPEL_LANGUAGE + "\">${amount == 3}</conditionExpression></sequenceFlow>");
        this.withEngine(context -> {
            this.execute(context, instance, "t");
            Assertions.assertEquals(List.of("a"), this.triggeredNodes(context));
        });
    }

    @Test
    void definitionsWithSpelLanguageAreEvaluated() {
        final ProcessInstance instance = this.instance("expressionLanguage=\"" + ConditionEvaluator.SPEL_LANGUAGE + "\"",
                "<task id=\"t\"/><task id=\"a\"/>" + BpmnNodeExecutorTest.flow("f", "t", "a", "amount == 3"));
        this.withEngine(context -> {
            this.execute(context, instance, "t");
            Assertions.assertEquals(List.of("a"), this.triggeredNodes(context));
        });
    }

    @Test
    void unsupportedExpressionLanguageFails() {
        final String process = "<task id=\"t\"/><task id=\"a\"/>"
                + "<sequenceFlow id=\"f\" sourceRef=\"t\" targetRef=\"a\">"
                + "<conditionExpression xsi:type=\"tFormalExpression\" language=\"urn:other\">true</conditionExpression>"
                + "</sequenceFlow>";
        final ProcessInstance formal = this.instance(process);
        final ProcessInstance definitions = this.instance("expressionLanguage=\"urn:other\"",
                "<task id=\"t\"/><task id=\"a\"/>" + BpmnNodeExecutorTest.flow("f", "t", "a", "true"));
        this.withEngine(context -> {
            this.assertFails(context, formal, "t");
            this.assertFails(context, definitions, "t");
            Assertions.assertTrue(this.tasks.persisted().isEmpty());
        });
    }

    @Test
    void invalidConditionFails() {
        final ProcessInstance instance = this.instance("<task id=\"unknownVariable\"/><task id=\"notBoolean\"/>"
                + "<task id=\"syntax\"/><task id=\"empty\"/><task id=\"typeReference\"/><task id=\"a\"/>"
                + BpmnNodeExecutorTest.flow("f1", "unknownVariable", "a", "ok")
                + BpmnNodeExecutorTest.flow("f2", "notBoolean", "a", "amount")
                + BpmnNodeExecutorTest.flow("f3", "syntax", "a", "amount &gt;")
                + BpmnNodeExecutorTest.flow("f4", "empty", "a", " ")
                + BpmnNodeExecutorTest.flow("f5", "typeReference", "a", "T(java.lang.Boolean).TRUE"));
        this.withEngine(context -> {
            this.assertFails(context, instance, "unknownVariable");
            this.assertFails(context, instance, "notBoolean");
            this.assertFails(context, instance, "syntax");
            this.assertFails(context, instance, "empty");
            this.assertFails(context, instance, "typeReference");
            Assertions.assertTrue(this.tasks.persisted().isEmpty());
        });
    }

    @Test
    void conditionalFlowOutOfStartEventFails() {
        final ProcessInstance instance = this.instance("<startEvent id=\"s\"/><task id=\"a\"/>"
                + BpmnNodeExecutorTest.flow("f", "s", "a", "true"));
        this.withEngine(context -> {
            this.assertFails(context, instance, "s");
            Assertions.assertTrue(this.tasks.persisted().isEmpty());
        });
    }

    private static String flow(final String id, final String source, final String target, final String condition) {
        return "<sequenceFlow id=\"" + id + "\" sourceRef=\"" + source + "\" targetRef=\"" + target + "\">"
                + "<conditionExpression>" + condition + "</conditionExpression></sequenceFlow>";
    }

    /**
     * Executes the first triggered step at the node.
     */
    private ProcessStep executeTriggered(final AssertableApplicationContext context, final String nodeId)
            throws TaskException {
        final ProcessStep step = this.triggered(context, nodeId);
        BpmnNodeExecutorTest.execute(context, step);
        return step;
    }

    @Test
    void subProcessRunsEmbeddedFlowAndContinues() {
        final ProcessInstance instance = this.instance("<startEvent id=\"s\"/>"
                + "<subProcess id=\"sp\"><startEvent id=\"ss\"/><task id=\"t\"/><endEvent id=\"se\"/>"
                + "<sequenceFlow id=\"i1\" sourceRef=\"ss\" targetRef=\"t\"/>"
                + "<sequenceFlow id=\"i2\" sourceRef=\"t\" targetRef=\"se\"/></subProcess>"
                + "<endEvent id=\"e\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"sp\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"sp\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "s");
            // reaching the sub-process enters it at once, its step gets no task
            final ProcessStep subProcess = this.steps.pending(instance.id(), "sp").get(0);
            Assertions.assertNull(subProcess.parentStepId());
            Assertions.assertEquals("f1", subProcess.incomingFlowId());
            final ProcessStep start = this.triggered(context, "ss");
            Assertions.assertEquals(subProcess.id(), start.parentStepId());
            Assertions.assertNull(start.incomingFlowId());
            Assertions.assertEquals(List.of("ss"), this.triggeredNodes(context));

            this.executeTriggered(context, "ss");
            Assertions.assertEquals(subProcess.id(), this.triggered(context, "t").parentStepId());
            this.executeTriggered(context, "t");
            this.executeTriggered(context, "se");
            // the end inside the sub-process schedules leaving the sub-process, not the end of the instance
            Assertions.assertNull(this.endDate(instance));
            Assertions.assertNull(this.stored(subProcess).endDate());
            Assertions.assertEquals(List.of("ss", "t", "se", "sp"), this.triggeredNodes(context));

            this.executeTriggered(context, "sp");
            Assertions.assertNotNull(this.stored(subProcess).endDate());
            final ProcessStep end = this.triggered(context, "e");
            Assertions.assertEquals("f2", end.incomingFlowId());
            Assertions.assertNull(end.parentStepId());
            Assertions.assertEquals(List.of("ss", "t", "se", "sp", "e"), this.triggeredNodes(context));

            this.executeTriggered(context, "e");
            Assertions.assertNotNull(this.endDate(instance));
            Assertions.assertTrue(this.steps.steps(instance.id()).stream().allMatch(step -> step.endDate() != null));
        });
    }

    @Test
    void runningSubProcessIsNotLeft() {
        final ProcessInstance instance = this.instance("<subProcess id=\"sp\"><startEvent id=\"ss\"/></subProcess>");
        this.withEngine(context -> {
            final ProcessStep subProcess = BpmnNodeExecutorTest.trigger(context, instance, "sp");
            BpmnNodeExecutorTest.execute(context, subProcess);
            Assertions.assertEquals(List.of("ss"), this.triggeredNodes(context));
            Assertions.assertNull(this.stored(subProcess).endDate());
            Assertions.assertEquals(1, this.steps.children(subProcess.id()).size());
        });
    }

    @Test
    void nestedSubProcessesCompleteFromInside() {
        final ProcessInstance instance = this.instance("<subProcess id=\"outer\"><startEvent id=\"os\"/>"
                + "<subProcess id=\"inner\"><startEvent id=\"is\"/><endEvent id=\"ie\"/>"
                + "<sequenceFlow id=\"i1\" sourceRef=\"is\" targetRef=\"ie\"/></subProcess>"
                + "<sequenceFlow id=\"o1\" sourceRef=\"os\" targetRef=\"inner\"/></subProcess>"
                + "<endEvent id=\"e\"/><sequenceFlow id=\"f\" sourceRef=\"outer\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            final ProcessStep outer = BpmnNodeExecutorTest.trigger(context, instance, "outer");
            this.executeTriggered(context, "os");
            final ProcessStep inner = this.steps.pending(instance.id(), "inner").get(0);
            Assertions.assertEquals(outer.id(), inner.parentStepId());
            Assertions.assertEquals(inner.id(), this.triggered(context, "is").parentStepId());
            this.executeTriggered(context, "is");
            Assertions.assertNull(this.stored(inner).endDate());
            Assertions.assertNull(this.stored(outer).endDate());

            // the sub-processes are left one task after the other
            this.executeTriggered(context, "ie");
            Assertions.assertNull(this.stored(inner).endDate());
            Assertions.assertEquals(List.of("os", "is", "ie", "inner"), this.triggeredNodes(context));
            // the inner sub-process has no outgoing flow, so completing it schedules leaving the outer one
            this.executeTriggered(context, "inner");
            Assertions.assertNotNull(this.stored(inner).endDate());
            Assertions.assertNull(this.stored(outer).endDate());
            this.executeTriggered(context, "outer");
            Assertions.assertNotNull(this.stored(outer).endDate());
            Assertions.assertNull(this.endDate(instance));
            Assertions.assertEquals(List.of("os", "is", "ie", "inner", "outer", "e"), this.triggeredNodes(context));

            this.executeTriggered(context, "e");
            Assertions.assertNotNull(this.endDate(instance));
        });
    }

    @Test
    void subProcessWithParallelPathsCompletesAfterLastPath() {
        final ProcessInstance instance = this.instance("<subProcess id=\"sp\"><startEvent id=\"ss\"/>"
                + "<parallelGateway id=\"fork\"/><task id=\"a\"/><task id=\"b\"/>"
                + "<endEvent id=\"ea\"/><endEvent id=\"eb\"/>"
                + "<sequenceFlow id=\"i1\" sourceRef=\"ss\" targetRef=\"fork\"/>"
                + "<sequenceFlow id=\"i2\" sourceRef=\"fork\" targetRef=\"a\"/>"
                + "<sequenceFlow id=\"i3\" sourceRef=\"fork\" targetRef=\"b\"/>"
                + "<sequenceFlow id=\"i4\" sourceRef=\"a\" targetRef=\"ea\"/>"
                + "<sequenceFlow id=\"i5\" sourceRef=\"b\" targetRef=\"eb\"/></subProcess>"
                + "<task id=\"t\"/><sequenceFlow id=\"f\" sourceRef=\"sp\" targetRef=\"t\"/>");
        this.withEngine(context -> {
            final ProcessStep subProcess = BpmnNodeExecutorTest.trigger(context, instance, "sp");
            this.executeTriggered(context, "ss");
            this.executeTriggered(context, "fork");
            this.executeTriggered(context, "a");
            this.executeTriggered(context, "ea");
            // path b is still pending inside the sub-process
            Assertions.assertNull(this.stored(subProcess).endDate());
            Assertions.assertNull(this.endDate(instance));
            Assertions.assertFalse(this.triggeredNodes(context).contains("sp"));
            Assertions.assertFalse(this.triggeredNodes(context).contains("t"));

            this.executeTriggered(context, "b");
            this.executeTriggered(context, "eb");
            this.executeTriggered(context, "sp");
            Assertions.assertNotNull(this.stored(subProcess).endDate());
            Assertions.assertNull(this.endDate(instance));
            Assertions.assertEquals(1, this.triggeredNodes(context).stream().filter("t"::equals).count());
        });
    }

    @Test
    void joinInsideSubProcessOnlyJoinsStepsOfTheSameSubProcessStep() {
        final ProcessInstance instance = this.instance("<subProcess id=\"sp\"><parallelGateway id=\"join\"/>"
                + "<task id=\"a\"/><task id=\"b\"/><task id=\"t\"/>"
                + "<sequenceFlow id=\"ja\" sourceRef=\"a\" targetRef=\"join\"/>"
                + "<sequenceFlow id=\"jb\" sourceRef=\"b\" targetRef=\"join\"/>"
                + "<sequenceFlow id=\"ft\" sourceRef=\"join\" targetRef=\"t\"/></subProcess>");
        this.withEngine(context -> {
            final ProcessStep sp1 = this.steps.create(instance.id(), "sp", null, null);
            final ProcessStep sp2 = this.steps.create(instance.id(), "sp", null, null);
            final ProcessStep a1 = this.steps.create(instance.id(), "join", "ja", sp1.id());
            this.steps.create(instance.id(), "join", "jb", sp2.id());
            BpmnNodeExecutorTest.execute(context, a1);
            Assertions.assertNull(this.stored(a1).endDate());
            Assertions.assertTrue(this.tasks.persisted().isEmpty());

            final ProcessStep b1 = this.steps.create(instance.id(), "join", "jb", sp1.id());
            BpmnNodeExecutorTest.execute(context, b1);
            Assertions.assertNotNull(this.stored(a1).endDate());
            Assertions.assertEquals(sp1.id(), this.triggered(context, "t").parentStepId());
        });
    }

    @Test
    void variablesChangedInsideSubProcessDecideItsOutgoingFlows() {
        final ProcessInstance instance = this.instance("<subProcess id=\"sp\" default=\"f2\"><startEvent id=\"ss\"/>"
                + "<serviceTask id=\"st\" spring:bean=\"writing\"/>"
                + "<sequenceFlow id=\"i1\" sourceRef=\"ss\" targetRef=\"st\"/></subProcess>"
                + "<task id=\"a\"/><task id=\"b\"/>"
                + BpmnNodeExecutorTest.flow("f1", "sp", "a", "result == 'ok'")
                + "<sequenceFlow id=\"f2\" sourceRef=\"sp\" targetRef=\"b\"/>");
        this.withEngine(context -> {
            final ProcessStep subProcess = BpmnNodeExecutorTest.trigger(context, instance, "sp");
            this.executeTriggered(context, "ss");
            // the service task has no outgoing flow, so it schedules leaving the sub-process
            this.executeTriggered(context, "st");
            this.executeTriggered(context, "sp");
            Assertions.assertNotNull(this.stored(subProcess).endDate());
            Assertions.assertEquals(List.of("ss", "st", "sp", "a"), this.triggeredNodes(context));
        });
    }

    @Test
    void unsupportedSubProcessesFail() {
        final ProcessInstance instance = this.instance("<subProcess id=\"noStart\"><task id=\"t\"/></subProcess>"
                + "<subProcess id=\"event\" triggeredByEvent=\"true\"><startEvent id=\"es\"/></subProcess>"
                + "<transaction id=\"tx\"><startEvent id=\"ts\"/></transaction>"
                + "<adHocSubProcess id=\"adHoc\"><task id=\"at\"/></adHocSubProcess>"
                + "<subProcess id=\"loop\"><standardLoopCharacteristics/><startEvent id=\"ls\"/></subProcess>");
        this.withEngine(context -> {
            // reaching them fails, which fails the step that took the flow to them
            for (final String nodeId : List.of("noStart", "event", "tx", "adHoc", "loop")) {
                Assertions.assertThrows(ProcessEngineException.class,
                        () -> BpmnNodeExecutorTest.trigger(context, instance, nodeId), nodeId);
            }
            Assertions.assertTrue(this.tasks.persisted().isEmpty());
            Assertions.assertTrue(this.steps.steps(instance.id()).isEmpty());
        });
    }

    @Test
    void flowToUnsupportedNodeFailsTheStepTakingIt() {
        final ProcessInstance instance = this.instance("<task id=\"t\"/><subProcess id=\"noStart\"/>"
                + "<sequenceFlow id=\"f\" sourceRef=\"t\" targetRef=\"noStart\"/>");
        this.withEngine(context -> {
            this.assertFails(context, instance, "t");
            Assertions.assertTrue(this.tasks.persisted().isEmpty());
        });
    }

    @Test
    void unsupportedNodeTypeFails() {
        final ProcessInstance instance = this.instance("<receiveTask id=\"u\"/>");
        this.withEngine(context -> {
            this.assertFails(context, instance, "u");
            Assertions.assertThrows(ProcessEngineException.class,
                    () -> BpmnNodeExecutorTest.trigger(context, instance, "u"));
        });
    }

    private ProcessInstance loopingServiceTask(final String bean, final String loop) {
        return this.instance("<serviceTask id=\"st\" spring:bean=\"" + bean + "\">" + loop + "</serviceTask>"
                + "<endEvent id=\"e\"/><sequenceFlow id=\"f\" sourceRef=\"st\" targetRef=\"e\"/>");
    }

    private List<Integer> loopCounters() {
        return this.calls.stream().map(BpmnNodeContext::loopCounter).toList();
    }

    @Test
    void standardLoopRepeatsWhileConditionIsTrue() {
        final ProcessInstance instance = this.loopingServiceTask("counting",
                "<standardLoopCharacteristics><loopCondition>count &lt; 3</loopCondition>"
                        + "</standardLoopCharacteristics>");
        this.withEngine(context -> {
            final ProcessStep step = this.execute(context, instance, "st");

            Assertions.assertEquals(List.of(0, 1, 2), this.loopCounters());
            // each iteration sees the changes of the previous ones
            Assertions.assertEquals(Map.of("amount", 3, "count", 2), this.calls.get(1).variables());
            Assertions.assertEquals(Map.of("amount", 3, "count", 3), this.instances.retrieve(instance.id()).variables());
            Assertions.assertEquals(List.of("e"), this.triggeredNodes(context));
            Assertions.assertNotNull(this.stored(step).endDate());
        });
    }

    @Test
    void standardLoopWithoutTestBeforeRunsOnceEvenIfConditionIsFalse() {
        final ProcessInstance instance = this.loopingServiceTask("counting",
                "<standardLoopCharacteristics><loopCondition>false</loopCondition></standardLoopCharacteristics>");
        this.withEngine(context -> {
            this.execute(context, instance, "st");

            Assertions.assertEquals(List.of(0), this.loopCounters());
            Assertions.assertEquals(Map.of("amount", 3, "count", 1), this.instances.retrieve(instance.id()).variables());
        });
    }

    @Test
    void standardLoopWithTestBeforeMayRunNever() {
        final ProcessInstance instance = this.loopingServiceTask("counting",
                "<standardLoopCharacteristics testBefore=\"true\"><loopCondition>amount &gt; 5</loopCondition>"
                        + "</standardLoopCharacteristics>");
        this.withEngine(context -> {
            this.execute(context, instance, "st");

            Assertions.assertTrue(this.calls.isEmpty());
            Assertions.assertEquals(Map.of("amount", 3), this.instances.retrieve(instance.id()).variables());
            Assertions.assertEquals(List.of("e"), this.triggeredNodes(context));
        });
    }

    @Test
    void standardLoopConditionSeesLoopCounter() {
        final ProcessInstance instance = this.loopingServiceTask("counting",
                "<standardLoopCharacteristics testBefore=\"true\"><loopCondition>${loopCounter &lt; 2}</loopCondition>"
                        + "</standardLoopCharacteristics>");
        this.withEngine(context -> {
            this.execute(context, instance, "st");

            Assertions.assertEquals(List.of(0, 1), this.loopCounters());
            Assertions.assertFalse(this.instances.retrieve(instance.id()).variables().containsKey("loopCounter"));
        });
    }

    @Test
    void standardLoopStopsAtLoopMaximum() {
        final ProcessInstance instance = this.loopingServiceTask("counting",
                "<standardLoopCharacteristics loopMaximum=\"2\"><loopCondition>true</loopCondition>"
                        + "</standardLoopCharacteristics>");
        this.withEngine(context -> {
            this.execute(context, instance, "st");
            Assertions.assertEquals(List.of(0, 1), this.loopCounters());
        });
    }

    @Test
    void standardLoopWithoutConditionRunsLoopMaximumTimes() {
        final ProcessInstance instance = this.loopingServiceTask("counting",
                "<standardLoopCharacteristics loopMaximum=\"3\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "st");
            Assertions.assertEquals(List.of(0, 1, 2), this.loopCounters());
        });
    }

    @Test
    void standardLoopWithLoopMaximumZeroRunsNever() {
        final ProcessInstance instance = this.loopingServiceTask("counting",
                "<standardLoopCharacteristics loopMaximum=\"0\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "st");
            Assertions.assertTrue(this.calls.isEmpty());
            Assertions.assertEquals(List.of("e"), this.triggeredNodes(context));
        });
    }

    @Test
    void plainTaskLoopTakesOutgoingFlowsOnce() {
        final ProcessInstance instance = this.instance("<task id=\"t\"><standardLoopCharacteristics loopMaximum=\"5\">"
                + "<loopCondition>loopCounter &lt; 3</loopCondition></standardLoopCharacteristics></task>"
                + "<endEvent id=\"e\"/><sequenceFlow id=\"f\" sourceRef=\"t\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "t");
            Assertions.assertEquals(List.of("e"), this.triggeredNodes(context));
        });
    }

    @Test
    void manualTaskLoopTakesOutgoingFlowsOnce() {
        final ProcessInstance instance = this.instance("<manualTask id=\"m\"><standardLoopCharacteristics "
                + "loopMaximum=\"5\"><loopCondition>loopCounter &lt; 3</loopCondition></standardLoopCharacteristics>"
                + "</manualTask><endEvent id=\"e\"/><sequenceFlow id=\"f\" sourceRef=\"m\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            final ProcessStep step = this.execute(context, instance, "m");
            Assertions.assertNotNull(this.stored(step).endDate());
            Assertions.assertEquals(List.of("e"), this.triggeredNodes(context));
        });
    }

    @Test
    void invalidManualTaskLoopFails() {
        final ProcessInstance instance = this.instance("<manualTask id=\"m\"><standardLoopCharacteristics/>"
                + "</manualTask>");
        this.withEngine(context -> {
            this.assertFails(context, instance, "m");
            Assertions.assertTrue(this.tasks.persisted().isEmpty());
        });
    }

    @Test
    void scriptTaskLoopSeesChangesOfPreviousIterations() {
        final ProcessInstance instance = this.instance("<scriptTask id=\"st\"><standardLoopCharacteristics>"
                + "<loopCondition>amount &lt; 20</loopCondition></standardLoopCharacteristics>"
                + "<script>amount = amount * 2</script></scriptTask>"
                + "<endEvent id=\"e\"/><sequenceFlow id=\"f\" sourceRef=\"st\" targetRef=\"e\"/>");
        this.withEngine(context -> {
            this.execute(context, instance, "st");

            Assertions.assertEquals(Map.of("amount", 24), this.instances.retrieve(instance.id()).variables());
            Assertions.assertEquals(List.of("e"), this.triggeredNodes(context));
        });
    }

    @Test
    void failingLoopIterationDiscardsAllIterations() {
        final ProcessInstance instance = this.loopingServiceTask("countingThenFailing",
                "<standardLoopCharacteristics loopMaximum=\"3\"/>");
        this.withEngine(context -> {
            this.assertFails(context, instance, "st");

            Assertions.assertEquals(Map.of("amount", 3), this.instances.retrieve(instance.id()).variables());
            Assertions.assertTrue(this.tasks.persisted().isEmpty());
        });
    }

    @Test
    void invalidStandardLoopFails() {
        final ProcessInstance instance = this.instance("<task id=\"endless\"><standardLoopCharacteristics/></task>"
                + "<task id=\"negative\"><standardLoopCharacteristics loopMaximum=\"-1\"/></task>"
                + "<task id=\"nonBoolean\"><standardLoopCharacteristics><loopCondition>amount</loopCondition>"
                + "</standardLoopCharacteristics></task>");
        this.withEngine(context -> {
            this.assertFails(context, instance, "endless");
            this.assertFails(context, instance, "negative");
            this.assertFails(context, instance, "nonBoolean");
        });
    }

    @Test
    void unknownNodeOrStepFails() {
        final ProcessInstance instance = this.instance("<task id=\"t\"/><sequenceFlow id=\"f\" sourceRef=\"t\" targetRef=\"t\"/>");
        this.withEngine(context -> {
            this.assertFails(context, instance, "missing");
            this.assertFails(context, instance, "f");
            Assertions.assertThrows(TaskException.class, () -> context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class)
                    .execute(UUID.randomUUID()));
        });
    }

    @Test
    void taskEntryPointRunsStepInTransaction() {
        final ProcessInstance instance = this.instance("<serviceTask id=\"ok\" spring:bean=\"recording\"/>"
                + "<serviceTask id=\"st\" spring:bean=\"failing\"/>");
        this.engine().withUserConfiguration(TransactionConfiguration.class).run(context -> {
            final TaskImplementation<?> task = context.getBean(BpmnNodeExecutor.BEAN_NAME, TaskImplementation.class);
            final RecordingTransactionManager transactions = context.getBean(RecordingTransactionManager.class);
            Assertions.assertTrue(AopUtils.isAopProxy(task), "transactional proxy");
            final ProcessStep ok = this.steps.create(instance.id(), "ok", null, null);
            task.executeSerialized(task.serializePayloadObj(ok.id()));
            Assertions.assertEquals(List.of("commit"), transactions.outcomes());
            Assertions.assertNotNull(this.stored(ok).endDate(), "step completed");

            final ProcessStep failing = this.steps.create(instance.id(), "st", null, null);
            final TaskException e = Assertions.assertThrows(TaskException.class,
                    () -> task.executeSerialized(task.serializePayloadObj(failing.id())));
            Assertions.assertInstanceOf(ProcessEngineException.class, e.getCause());
            Assertions.assertEquals(List.of("commit", "rollback"), transactions.outcomes());
            task.failedSerialized(task.serializePayloadObj(failing.id()), e);
            Assertions.assertNull(this.stored(ok).errorDate(), "no failure recorded");
            final ProcessStep failed = this.stored(failing);
            Assertions.assertNotNull(failed.errorDate(), "failure recorded");
            Assertions.assertEquals(e.getCause().getMessage(), failed.errorMessage());
            Assertions.assertTrue(failed.errorStackTrace().startsWith(ProcessEngineException.class.getName()),
                    failed.errorStackTrace());
        });
    }

    @Test
    void failingCommitIsRecordedOnStep() {
        final ProcessInstance instance = this.instance("<serviceTask id=\"ok\" spring:bean=\"recording\"/>");
        this.engine().withUserConfiguration(TransactionConfiguration.class).run(context -> {
            final TaskImplementation<?> task = context.getBean(BpmnNodeExecutor.BEAN_NAME, TaskImplementation.class);
            context.getBean(RecordingTransactionManager.class).failCommit();
            final ProcessStep step = this.steps.create(instance.id(), "ok", null, null);
            final TaskException e = Assertions.assertThrows(TaskException.class,
                    () -> task.executeSerialized(task.serializePayloadObj(step.id())));
            Assertions.assertInstanceOf(TransactionSystemException.class, e.getCause().getCause());
            task.failedSerialized(task.serializePayloadObj(step.id()), e);
            final ProcessStep failed = this.stored(step);
            Assertions.assertNotNull(failed.errorDate(), "failure recorded");
            Assertions.assertEquals("commit failed", failed.errorMessage());
            Assertions.assertTrue(failed.errorStackTrace().contains("Caused by: "
                    + TransactionSystemException.class.getName()), failed.errorStackTrace());
        });
    }

    @Test
    void failureOfRuntimeExceptionIsRecordedOnStep() {
        final ProcessInstance instance = this.instance("<serviceTask id=\"st\" spring:bean=\"throwing\"/>");
        this.engine().withBean("throwing", BpmnNodeImplementation.class, () -> _ -> {
            throw new IllegalStateException("broken", new IllegalArgumentException("root cause"));
        }).run(context -> {
            final ProcessStep step = this.steps.create(instance.id(), "st", null, null);
            final TaskException e = Assertions.assertThrows(TaskException.class,
                    () -> BpmnNodeExecutorTest.execute(context, step));
            Assertions.assertInstanceOf(IllegalStateException.class, e.getCause().getCause());
            context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class).failed(step.id(), e);
            final ProcessStep failed = this.stored(step);
            Assertions.assertNotNull(failed.errorDate(), "failure recorded");
            Assertions.assertEquals("broken", failed.errorMessage());
            Assertions.assertTrue(failed.errorStackTrace().contains("Caused by: java.lang.IllegalArgumentException:"
                    + " root cause"), failed.errorStackTrace());
            Assertions.assertNull(failed.endDate(), "still pending");
        });
    }

    @Test
    void testFailureOfUnknownStepIsOnlyLogged() {
        this.withEngine(context -> Assertions.assertDoesNotThrow(
                () -> context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class)
                        .failed(UUID.randomUUID(), new TaskException("failed"))));
    }

    @Test
    void testTwoInvokersForOneNodeTypeFail() {
        final List<Invoker<?>> invokers = List.of(new TaskStub(), new TaskStub());
        final IllegalStateException e = Assertions.assertThrows(IllegalStateException.class,
                () -> new InvokerRegistry(null, null, null, null, invokers, List.of()));
        Assertions.assertTrue(e.getMessage().contains("Task"), e.getMessage());
    }

    @Test
    void testOneInvokerPerNodeType() {
        Assertions.assertDoesNotThrow(() -> new InvokerRegistry(null, null, null, null, List.of(new TaskStub()),
                List.of()));
    }

    @Test
    void testEnhancersEnhanceEveryInvokerInTurn() {
        final TaskStub invoker = new TaskStub();
        final List<String> enhanced = new ArrayList<>();
        new InvokerRegistry(null, null, null, null, List.of(invoker), List.of(
                new RecordingEnhancer("first", enhanced), new RecordingEnhancer("second", enhanced)));
        Assertions.assertEquals(List.of("first:" + TaskStub.class.getSimpleName(),
                "second:" + Wrapper.class.getSimpleName()), enhanced);
    }

    /**
     * Wraps every invoker in a {@link Wrapper} and records which invoker it got.
     *
     * @param name the name of the enhancer
     * @param calls receives {@code <name>:<class of the invoker>} per call
     */
    private record RecordingEnhancer(String name, List<String> calls) implements InvokerEnhancer {

        @Override
        public <T extends FlowNode> Invoker<T> enhance(final Invoker<T> invoker) {
            this.calls.add(this.name + ":" + invoker.getClass().getSimpleName());
            return new Wrapper<>(invoker);
        }
    }

    /**
     * Passes every node on to the wrapped invoker.
     *
     * @param <T> the type of flow node
     * @param delegate the wrapped invoker
     */
    private record Wrapper<T extends FlowNode>(Invoker<T> delegate) implements Invoker<T> {

        @Override
        public Class<T> nodeType() {
            return this.delegate.nodeType();
        }

        @Override
        public Collection<SequenceFlow> execute(final T node, final NodeExecution execution)
                throws ProcessEngineException {
            return this.delegate.execute(node, execution);
        }
    }

    /**
     * An invoker of plain tasks that takes no flow.
     */
    private static final class TaskStub implements Invoker<Task> {

        @Override
        public Class<Task> nodeType() {
            return Task.class;
        }

        @Override
        public Collection<SequenceFlow> execute(final Task node, final NodeExecution execution) {
            return List.of();
        }
    }

    /**
     * Enables transactions with a {@link RecordingTransactionManager}.
     */
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true)
    static class TransactionConfiguration {

        @Bean
        RecordingTransactionManager transactionManager() {
            return new RecordingTransactionManager();
        }
    }

    /**
     * Records the outcome ({@code commit} or {@code rollback}) of every transaction.
     */
    static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {

        private static final long serialVersionUID = 1L;

        private final List<String> outcomes = new ArrayList<>();
        private boolean commitFails;

        List<String> outcomes() {
            return List.copyOf(this.outcomes);
        }

        /**
         * Lets every following commit fail with a {@link TransactionSystemException}.
         */
        void failCommit() {
            this.commitFails = true;
        }

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(final Object transaction, final TransactionDefinition definition) {
            // nothing to begin
        }

        @Override
        protected void doCommit(final DefaultTransactionStatus status) {
            if (this.commitFails) {
                throw new TransactionSystemException("commit failed");
            }
            this.outcomes.add("commit");
        }

        @Override
        protected void doRollback(final DefaultTransactionStatus status) {
            this.outcomes.add("rollback");
        }
    }
}
