package de.nemeses.spring.bpmn.exec;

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

import de.nemeses.spring.bpmn.InMemoryProcessInstanceRepository;
import de.nemeses.spring.bpmn.InMemoryProcessStepRepository;
import de.nemeses.spring.bpmn.ProcessDefinitionAutoConfiguration;
import de.nemeses.spring.bpmn.RecordingTaskPersistence;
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
 * Executes {@code inclusiveGateway} and {@code complexGateway} forks and joins with in-memory repositories, running the
 * recorded tasks one by one.
 */
class InclusiveComplexGatewayTest {

    private final Map<String, ProcessDefinition> definitions = new HashMap<>();
    private final InMemoryProcessInstanceRepository instances = new InMemoryProcessInstanceRepository();
    private final InMemoryProcessStepRepository steps = new InMemoryProcessStepRepository(this.instances);
    private final RecordingTaskPersistence tasks = new RecordingTaskPersistence();
    private int executed;

    private void define(final String flowElements) {
        final String bpmnXml = "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" id=\"definitions\""
                + " targetNamespace=\"urn:t\"><process id=\"p\">" + flowElements + "</process></definitions>";
        this.definitions.put("p", new ProcessDefinition() {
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

    private static String flow(final String id, final String source, final String target) {
        return "<sequenceFlow id=\"" + id + "\" sourceRef=\"" + source + "\" targetRef=\"" + target + "\"/>";
    }

    private static String flow(final String id, final String source, final String target, final String condition) {
        return "<sequenceFlow id=\"" + id + "\" sourceRef=\"" + source + "\" targetRef=\"" + target + "\">"
                + "<conditionExpression>" + condition + "</conditionExpression></sequenceFlow>";
    }

    private static ProcessInstance start(final AssertableApplicationContext context,
            final Map<String, Object> variables) throws ProcessEngineException {
        return context.getBean(ProcessEngineService.class).startProcess("p", variables);
    }

    /**
     * Executes the recorded tasks in the order they were recorded, also those recorded meanwhile.
     */
    private void runAll(final AssertableApplicationContext context) throws TaskException {
        final BpmnNodeExecutor executor = context.getBean(BpmnNodeExecutor.BEAN_NAME, BpmnNodeExecutor.class);
        while (this.executed < this.tasks.persisted().size()) {
            final UUID stepId = executor.deserializePayload(this.tasks.persisted().get(this.executed).payload());
            this.executed++;
            executor.execute(stepId);
        }
    }

    private static void complete(final AssertableApplicationContext context, final ProcessStep userTask)
            throws ProcessEngineException {
        context.getBean(ProcessEngineService.class).completeUserTask(userTask.id(), Map.of());
    }

    private ProcessStep pending(final ProcessInstance instance, final String nodeId) {
        final List<ProcessStep> pending = this.steps.pending(instance.id(), nodeId);
        Assertions.assertEquals(1, pending.size(), nodeId);
        return pending.getFirst();
    }

    private List<String> nodes(final ProcessInstance instance) {
        return this.steps.steps(instance.id()).stream().map(ProcessStep::nodeId).toList();
    }

    private long count(final ProcessInstance instance, final String nodeId) {
        return this.nodes(instance).stream().filter(nodeId::equals).count();
    }

    private Date endDate(final ProcessInstance instance) throws NoSuchProcessInstanceException {
        return this.instances.retrieve(instance.id()).endDate();
    }

    private void assertEnded(final ProcessInstance instance) throws NoSuchProcessInstanceException {
        Assertions.assertNotNull(this.endDate(instance));
        Assertions.assertEquals(0, this.steps.countPending(instance.id()));
    }

    /** Inclusive fork {@code g} to {@code a} (amount == 3), {@code b} (amount == 4), {@code c} and default {@code d}. */
    private void forkProcess(final String gatewayType) {
        this.define("<startEvent id=\"s\"/><" + gatewayType + " id=\"g\" default=\"fd\"/>"
                + "<task id=\"a\"/><task id=\"b\"/><task id=\"c\"/><task id=\"d\"/>"
                + InclusiveComplexGatewayTest.flow("fs", "s", "g")
                + InclusiveComplexGatewayTest.flow("fa", "g", "a", "amount == 3")
                + InclusiveComplexGatewayTest.flow("fb", "g", "b", "amount == 4")
                + InclusiveComplexGatewayTest.flow("fc", "g", "c", "amount &gt; 3")
                + InclusiveComplexGatewayTest.flow("fd", "g", "d"));
    }

    @Test
    void inclusiveForkTakesEveryTrueFlowAndTheDefaultOnlyIfNoOther() {
        this.forkProcess("inclusiveGateway");
        this.withEngine(context -> {
            final ProcessInstance three = InclusiveComplexGatewayTest.start(context, Map.of("amount", 3));
            final ProcessInstance four = InclusiveComplexGatewayTest.start(context, Map.of("amount", 4));
            final ProcessInstance five = InclusiveComplexGatewayTest.start(context, Map.of("amount", 5));
            final ProcessInstance one = InclusiveComplexGatewayTest.start(context, Map.of("amount", 1));
            this.runAll(context);

            Assertions.assertEquals(List.of("s", "g", "a"), this.nodes(three));
            Assertions.assertEquals(List.of("s", "g", "b", "c"), this.nodes(four));
            Assertions.assertEquals(List.of("s", "g", "c"), this.nodes(five));
            Assertions.assertEquals(List.of("s", "g", "d"), this.nodes(one));
        });
    }

    @Test
    void complexForkSelectsFlowsLikeAnInclusiveFork() {
        this.forkProcess("complexGateway");
        this.withEngine(context -> {
            final ProcessInstance four = InclusiveComplexGatewayTest.start(context, Map.of("amount", 4));
            final ProcessInstance one = InclusiveComplexGatewayTest.start(context, Map.of("amount", 1));
            this.runAll(context);

            Assertions.assertEquals(List.of("s", "g", "b", "c"), this.nodes(four));
            Assertions.assertEquals(List.of("s", "g", "d"), this.nodes(one));
        });
    }

    @Test
    void forkWithoutTrueFlowAndDefaultFails() {
        this.define("<startEvent id=\"s\"/><inclusiveGateway id=\"g\"/><task id=\"a\"/>"
                + InclusiveComplexGatewayTest.flow("fs", "s", "g")
                + InclusiveComplexGatewayTest.flow("fa", "g", "a", "amount == 3"));
        this.withEngine(context -> {
            final ProcessInstance instance = InclusiveComplexGatewayTest.start(context, Map.of("amount", 1));
            final TaskException e = Assertions.assertThrows(TaskException.class, () -> this.runAll(context));
            Assertions.assertInstanceOf(ProcessEngineException.class, e.getCause());
            Assertions.assertTrue(e.getCause().getMessage().contains("'g'"), e.getCause().getMessage());
            Assertions.assertNull(this.pending(instance, "g").endDate());
        });
    }

    /**
     * Inclusive fork to {@code a} (amount == 3), {@code b} (amount == 4) and {@code c} (amount &gt; 0), each a user
     * task, joined by {@code join}, then end event {@code e}.
     */
    private void forkJoinProcess(final String joinElement) {
        this.define("<startEvent id=\"s\"/><inclusiveGateway id=\"fork\"/>"
                + "<userTask id=\"a\"/><userTask id=\"b\"/><userTask id=\"c\"/>" + joinElement
                + "<task id=\"t\"/><endEvent id=\"e\"/>"
                + InclusiveComplexGatewayTest.flow("fs", "s", "fork")
                + InclusiveComplexGatewayTest.flow("fa", "fork", "a", "amount == 3")
                + InclusiveComplexGatewayTest.flow("fb", "fork", "b", "amount == 4")
                + InclusiveComplexGatewayTest.flow("fc", "fork", "c", "amount &gt; 0")
                + InclusiveComplexGatewayTest.flow("ja", "a", "join")
                + InclusiveComplexGatewayTest.flow("jb", "b", "join")
                + InclusiveComplexGatewayTest.flow("jc", "c", "join")
                + InclusiveComplexGatewayTest.flow("ft", "join", "t")
                + InclusiveComplexGatewayTest.flow("fe", "t", "e"));
    }

    @Test
    void inclusiveJoinWaitsForEveryTokenThatCanStillArrive() {
        this.forkJoinProcess("<inclusiveGateway id=\"join\"/>");
        this.assertJoinsTakenPaths();
    }

    @Test
    void complexJoinWithoutActivationConditionBehavesLikeInclusiveJoin() {
        this.forkJoinProcess("<complexGateway id=\"join\"/>");
        this.assertJoinsTakenPaths();
    }

    private void assertJoinsTakenPaths() {
        this.withEngine(context -> {
            final ProcessInstance instance = InclusiveComplexGatewayTest.start(context, Map.of("amount", 3));
            this.runAll(context);
            Assertions.assertEquals(List.of("s", "fork", "a", "c"), this.nodes(instance));

            InclusiveComplexGatewayTest.complete(context, this.pending(instance, "a"));
            this.runAll(context);
            final ProcessStep waiting = this.pending(instance, "join");
            Assertions.assertEquals("ja", waiting.incomingFlowId());
            Assertions.assertEquals(0, this.count(instance, "t"));

            InclusiveComplexGatewayTest.complete(context, this.pending(instance, "c"));
            this.runAll(context);
            Assertions.assertEquals(2, this.count(instance, "join"));
            Assertions.assertEquals(1, this.count(instance, "t"));
            this.assertEnded(instance);
        });
    }

    @Test
    void inclusiveJoinContinuesWhenAnUpstreamPathEndsElsewhere() {
        this.define("<startEvent id=\"s\"/><parallelGateway id=\"fork\"/><userTask id=\"a\"/><userTask id=\"b\"/>"
                + "<exclusiveGateway id=\"x\" default=\"fx\"/><inclusiveGateway id=\"join\"/><task id=\"t\"/>"
                + "<endEvent id=\"e\"/><endEvent id=\"e2\"/>"
                + InclusiveComplexGatewayTest.flow("fs", "s", "fork")
                + InclusiveComplexGatewayTest.flow("fa", "fork", "a")
                + InclusiveComplexGatewayTest.flow("fb", "fork", "b")
                + InclusiveComplexGatewayTest.flow("ja", "a", "join")
                + InclusiveComplexGatewayTest.flow("fbx", "b", "x")
                + InclusiveComplexGatewayTest.flow("fe2", "x", "e2", "amount == 3")
                + InclusiveComplexGatewayTest.flow("fx", "x", "join")
                + InclusiveComplexGatewayTest.flow("ft", "join", "t")
                + InclusiveComplexGatewayTest.flow("fe", "t", "e"));
        this.withEngine(context -> {
            final ProcessInstance instance = InclusiveComplexGatewayTest.start(context, Map.of("amount", 3));
            this.runAll(context);
            InclusiveComplexGatewayTest.complete(context, this.pending(instance, "a"));
            this.runAll(context);
            Assertions.assertEquals(0, this.count(instance, "t"));

            InclusiveComplexGatewayTest.complete(context, this.pending(instance, "b"));
            this.runAll(context);
            Assertions.assertEquals(1, this.count(instance, "e2"));
            Assertions.assertEquals(1, this.count(instance, "join"));
            Assertions.assertEquals(1, this.count(instance, "t"));
            this.assertEnded(instance);
        });
    }

    @Test
    void inclusiveJoinIsNotBlockedByATokenThatCanAlsoReachAnOccupiedFlow() {
        // u can reach the occupied flow jk (through k) and the empty flow jd (through d)
        this.define("<startEvent id=\"s\"/><parallelGateway id=\"fork\"/><task id=\"k\"/><userTask id=\"u\"/>"
                + "<task id=\"d\"/><inclusiveGateway id=\"join\"/><task id=\"t\"/><endEvent id=\"e\"/>"
                + InclusiveComplexGatewayTest.flow("fs", "s", "fork")
                + InclusiveComplexGatewayTest.flow("fk", "fork", "k")
                + InclusiveComplexGatewayTest.flow("fu", "fork", "u")
                + InclusiveComplexGatewayTest.flow("uk", "u", "k", "amount == 4")
                + InclusiveComplexGatewayTest.flow("ud", "u", "d", "amount == 3")
                + InclusiveComplexGatewayTest.flow("jk", "k", "join")
                + InclusiveComplexGatewayTest.flow("jd", "d", "join")
                + InclusiveComplexGatewayTest.flow("ft", "join", "t")
                + InclusiveComplexGatewayTest.flow("fe", "t", "e"));
        this.withEngine(context -> {
            final ProcessInstance instance = InclusiveComplexGatewayTest.start(context, Map.of("amount", 3));
            this.runAll(context);
            Assertions.assertEquals(1, this.count(instance, "t"));
            Assertions.assertNull(this.endDate(instance));

            InclusiveComplexGatewayTest.complete(context, this.pending(instance, "u"));
            this.runAll(context);
            Assertions.assertEquals(2, this.count(instance, "join"));
            Assertions.assertEquals(2, this.count(instance, "t"));
            this.assertEnded(instance);
        });
    }

    @Test
    void inclusiveJoinInALoopContinuesEveryRound() {
        this.define("<startEvent id=\"s\"/><inclusiveGateway id=\"join\"/>"
                + "<scriptTask id=\"t\"><script>count = count + 1</script></scriptTask>"
                + "<exclusiveGateway id=\"x\" default=\"fe\"/><endEvent id=\"e\"/>"
                + InclusiveComplexGatewayTest.flow("fs", "s", "join")
                + InclusiveComplexGatewayTest.flow("ft", "join", "t")
                + InclusiveComplexGatewayTest.flow("fx", "t", "x")
                + InclusiveComplexGatewayTest.flow("back", "x", "join", "count &lt; 3")
                + InclusiveComplexGatewayTest.flow("fe", "x", "e"));
        this.withEngine(context -> {
            final ProcessInstance instance = InclusiveComplexGatewayTest.start(context, Map.of("count", 0));
            this.runAll(context);
            Assertions.assertEquals(3, this.count(instance, "t"));
            Assertions.assertEquals(Map.of("count", 3), this.instances.retrieve(instance.id()).variables());
            this.assertEnded(instance);
        });
    }

    @Test
    void inclusiveJoinInSubProcessIgnoresTokensOfTheParentScope() {
        this.define("<startEvent id=\"s\"/><parallelGateway id=\"fork\"/><userTask id=\"u\"/>"
                + "<subProcess id=\"sp\"><startEvent id=\"ss\"/><inclusiveGateway id=\"ifork\"/>"
                + "<task id=\"a\"/><task id=\"b\"/><inclusiveGateway id=\"join\"/><endEvent id=\"se\"/>"
                + InclusiveComplexGatewayTest.flow("f1", "ss", "ifork")
                + InclusiveComplexGatewayTest.flow("fa", "ifork", "a", "amount == 3")
                + InclusiveComplexGatewayTest.flow("fb", "ifork", "b", "amount == 4")
                + InclusiveComplexGatewayTest.flow("ja", "a", "join")
                + InclusiveComplexGatewayTest.flow("jb", "b", "join")
                + InclusiveComplexGatewayTest.flow("f2", "join", "se")
                + "</subProcess><parallelGateway id=\"pjoin\"/><endEvent id=\"e\"/>"
                + InclusiveComplexGatewayTest.flow("fs", "s", "fork")
                + InclusiveComplexGatewayTest.flow("fsp", "fork", "sp")
                + InclusiveComplexGatewayTest.flow("fu", "fork", "u")
                + InclusiveComplexGatewayTest.flow("p1", "sp", "pjoin")
                + InclusiveComplexGatewayTest.flow("p2", "u", "pjoin")
                + InclusiveComplexGatewayTest.flow("fe", "pjoin", "e"));
        this.withEngine(context -> {
            final ProcessInstance instance = InclusiveComplexGatewayTest.start(context, Map.of("amount", 3));
            this.runAll(context);
            Assertions.assertEquals(1, this.count(instance, "se"));
            Assertions.assertTrue(this.steps.pending(instance.id(), "sp").isEmpty());
            Assertions.assertTrue(this.steps.pending(instance.id(), "join").isEmpty());

            InclusiveComplexGatewayTest.complete(context, this.pending(instance, "u"));
            this.runAll(context);
            this.assertEnded(instance);
        });
    }

    @Test
    void complexJoinActivatesOnConditionAndResetsUntilTheLastTokenArrived() {
        // a and b are tasks, c is a user task: the gateway activates on two tokens and absorbs c later
        this.define("<startEvent id=\"s\"/><parallelGateway id=\"fork\"/><task id=\"a\"/><task id=\"b\"/>"
                + "<userTask id=\"c\"/><complexGateway id=\"join\"><activationCondition>"
                + "totalActivationCount &gt;= 2</activationCondition></complexGateway>"
                + "<task id=\"t\"/><endEvent id=\"e\"/>"
                + InclusiveComplexGatewayTest.flow("fs", "s", "fork")
                + InclusiveComplexGatewayTest.flow("fa", "fork", "a")
                + InclusiveComplexGatewayTest.flow("fb", "fork", "b")
                + InclusiveComplexGatewayTest.flow("fc", "fork", "c")
                + InclusiveComplexGatewayTest.flow("ja", "a", "join")
                + InclusiveComplexGatewayTest.flow("jb", "b", "join")
                + InclusiveComplexGatewayTest.flow("jc", "c", "join")
                + InclusiveComplexGatewayTest.flow("ft", "join", "t")
                + InclusiveComplexGatewayTest.flow("fe", "t", "e"));
        this.withEngine(context -> {
            final ProcessInstance instance = InclusiveComplexGatewayTest.start(context, Map.of());
            this.runAll(context);
            Assertions.assertEquals(1, this.count(instance, "t"));
            Assertions.assertEquals(1, this.count(instance, "e"));
            final List<ProcessStep> joined = this.steps.pending(instance.id(), "join");
            Assertions.assertEquals(List.of("ja", "jb"), joined.stream().map(ProcessStep::incomingFlowId).toList());
            Assertions.assertTrue(joined.stream().allMatch(step -> step.joinDate() != null));
            Assertions.assertNull(this.endDate(instance));

            // the reset absorbs c without continuing again and, as the last step, ends the instance
            InclusiveComplexGatewayTest.complete(context, this.pending(instance, "c"));
            this.runAll(context);
            Assertions.assertEquals(3, this.count(instance, "join"));
            Assertions.assertEquals(1, this.count(instance, "t"));
            this.assertEnded(instance);
        });
    }

    @Test
    void complexJoinFinishesResetWhenNoTokenCanArriveAnyMore() {
        this.define("<startEvent id=\"s\"/><parallelGateway id=\"fork\"/><task id=\"a\"/><task id=\"b\"/>"
                + "<exclusiveGateway id=\"x\" default=\"jx\"/><endEvent id=\"e2\"/>"
                + "<complexGateway id=\"join\"><activationCondition>${activationCount['ja'] == 1"
                + " and activationCount.jb == 1 and activationCount['jx'] == 0}</activationCondition>"
                + "</complexGateway><task id=\"t\"/><endEvent id=\"e\"/>"
                + InclusiveComplexGatewayTest.flow("fs", "s", "fork")
                + InclusiveComplexGatewayTest.flow("fa", "fork", "a")
                + InclusiveComplexGatewayTest.flow("fb", "fork", "b")
                + InclusiveComplexGatewayTest.flow("fx", "fork", "x")
                + InclusiveComplexGatewayTest.flow("ja", "a", "join")
                + InclusiveComplexGatewayTest.flow("jb", "b", "join")
                + InclusiveComplexGatewayTest.flow("fe2", "x", "e2", "amount == 3")
                + InclusiveComplexGatewayTest.flow("jx", "x", "join")
                + InclusiveComplexGatewayTest.flow("ft", "join", "t")
                + InclusiveComplexGatewayTest.flow("fe", "t", "e"));
        this.withEngine(context -> {
            final ProcessInstance instance = InclusiveComplexGatewayTest.start(context, Map.of("amount", 3));
            this.runAll(context);
            Assertions.assertEquals(1, this.count(instance, "e2"));
            Assertions.assertEquals(1, this.count(instance, "t"));
            Assertions.assertTrue(this.steps.steps(instance.id()).stream()
                    .filter(step -> "join".equals(step.nodeId()))
                    .allMatch(step -> step.joinDate() != null && step.endDate() != null));
            this.assertEnded(instance);
        });
    }

    @Test
    void complexJoinStartsANewRoundWithTokensThatArrivedDuringTheReset() {
        // ua and ua2 both reach the gateway on flow ja (through m), ub on jb
        this.define("<startEvent id=\"s\"/><parallelGateway id=\"fork\"/>"
                + "<userTask id=\"ua\"/><userTask id=\"ua2\"/><userTask id=\"ub\"/><task id=\"m\"/>"
                + "<complexGateway id=\"join\"><activationCondition>activationCount['ja'] &gt;= 1"
                + "</activationCondition></complexGateway><task id=\"t\"/><endEvent id=\"e\"/>"
                + InclusiveComplexGatewayTest.flow("fs", "s", "fork")
                + InclusiveComplexGatewayTest.flow("f1", "fork", "ua")
                + InclusiveComplexGatewayTest.flow("f2", "fork", "ua2")
                + InclusiveComplexGatewayTest.flow("f3", "fork", "ub")
                + InclusiveComplexGatewayTest.flow("m1", "ua", "m")
                + InclusiveComplexGatewayTest.flow("m2", "ua2", "m")
                + InclusiveComplexGatewayTest.flow("ja", "m", "join")
                + InclusiveComplexGatewayTest.flow("jb", "ub", "join")
                + InclusiveComplexGatewayTest.flow("ft", "join", "t")
                + InclusiveComplexGatewayTest.flow("fe", "t", "e"));
        this.withEngine(context -> {
            final ProcessInstance instance = InclusiveComplexGatewayTest.start(context, Map.of());
            this.runAll(context);
            InclusiveComplexGatewayTest.complete(context, this.pending(instance, "ua"));
            this.runAll(context);
            Assertions.assertEquals(1, this.count(instance, "t"));

            // a second token on the joined flow waits for the next round
            InclusiveComplexGatewayTest.complete(context, this.pending(instance, "ua2"));
            this.runAll(context);
            Assertions.assertEquals(1, this.count(instance, "t"));
            final List<ProcessStep> atJoin = this.steps.pending(instance.id(), "join");
            Assertions.assertEquals(2, atJoin.size());
            Assertions.assertNotNull(atJoin.get(0).joinDate());
            Assertions.assertNull(atJoin.get(1).joinDate());

            // ub ends the reset; the waiting token activates the gateway again
            InclusiveComplexGatewayTest.complete(context, this.pending(instance, "ub"));
            this.runAll(context);
            Assertions.assertEquals(3, this.count(instance, "join"));
            Assertions.assertEquals(2, this.count(instance, "t"));
            this.assertEnded(instance);
        });
    }

    @Test
    void complexJoinWhoseConditionNeverBecomesTrueKeepsWaiting() {
        this.define("<startEvent id=\"s\"/><parallelGateway id=\"fork\"/><task id=\"a\"/><task id=\"b\"/>"
                + "<complexGateway id=\"join\"><activationCondition>totalActivationCount &gt; 2"
                + "</activationCondition></complexGateway><task id=\"t\"/><endEvent id=\"e\"/>"
                + InclusiveComplexGatewayTest.flow("fs", "s", "fork")
                + InclusiveComplexGatewayTest.flow("fa", "fork", "a")
                + InclusiveComplexGatewayTest.flow("fb", "fork", "b")
                + InclusiveComplexGatewayTest.flow("ja", "a", "join")
                + InclusiveComplexGatewayTest.flow("jb", "b", "join")
                + InclusiveComplexGatewayTest.flow("ft", "join", "t")
                + InclusiveComplexGatewayTest.flow("fe", "t", "e"));
        this.withEngine(context -> {
            final ProcessInstance instance = InclusiveComplexGatewayTest.start(context, Map.of());
            this.runAll(context);
            Assertions.assertEquals(0, this.count(instance, "t"));
            Assertions.assertEquals(2, this.steps.pending(instance.id(), "join").size());
            Assertions.assertNull(this.endDate(instance));
        });
    }
}
