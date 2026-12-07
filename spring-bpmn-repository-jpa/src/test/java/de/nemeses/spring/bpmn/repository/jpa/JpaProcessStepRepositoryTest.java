package de.nemeses.spring.bpmn.repository.jpa;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import de.nemeses.spring.bpmn.repository.DefinitionNodes;
import de.nemeses.spring.bpmn.repository.NoSuchProcessDefinitionException;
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

/**
 *
 */
@SpringBootTest(classes = JpaProcessStepRepositoryTest.TestConfig.class,
        properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class JpaProcessStepRepositoryTest {

    @Autowired
    private ProcessDefinitionService definitions;

    @Autowired
    private ProcessInstanceRepository instances;

    @Autowired
    private ProcessStepRepository repository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private ProcessInstance instance;

    @BeforeEach
    void createInstance() throws NoSuchProcessDefinitionException {
        this.definitions.register(new ProcessDefinitionEntity("steps", null, "<s/>"));
        this.instance = this.instances.create(this.definitions.retrieveLatest("steps"), Map.of());
    }

    @Test
    void testCreateAndRetrieve() throws NoSuchProcessInstanceException, NoSuchProcessStepException {
        final ProcessStep created = this.repository.create(this.instance.id(), "t", "f", null);

        Assertions.assertNotNull(created.id());
        final ProcessStep retrieved = this.repository.retrieve(created.id());
        Assertions.assertEquals(created.id(), retrieved.id());
        Assertions.assertEquals(this.instance.id(), retrieved.processInstanceId());
        Assertions.assertEquals("t", retrieved.nodeId());
        Assertions.assertEquals("f", retrieved.incomingFlowId());
        Assertions.assertNotNull(retrieved.startDate());
        Assertions.assertNull(retrieved.endDate());
        Assertions.assertNull(this.repository.create(this.instance.id(), "s", null, null).incomingFlowId());
    }

    @Test
    void testChildrenOfSubProcessStep() throws NoSuchProcessInstanceException, NoSuchProcessStepException {
        final ProcessStep subProcess = this.repository.create(this.instance.id(), "sp", null, null);
        final ProcessStep start = this.repository.create(this.instance.id(), "ss", null, subProcess.id());
        final ProcessStep task = this.repository.create(this.instance.id(), "t", "f", subProcess.id());
        this.repository.create(this.instance.id(), "other", null, null);

        Assertions.assertNull(this.repository.retrieve(subProcess.id()).parentStepId());
        Assertions.assertEquals(subProcess.id(), this.repository.retrieve(start.id()).parentStepId());
        Assertions.assertEquals(Set.of(start.id(), task.id()),
                Set.copyOf(JpaProcessStepRepositoryTest.ids(this.repository.children(subProcess.id()))));
        Assertions.assertTrue(this.repository.children(start.id()).isEmpty());

        this.repository.complete(List.of(start.id()), new Date());
        Assertions.assertEquals(List.of(task.id()), this.repository.children(subProcess.id()).stream()
                .filter(step -> step.endDate() == null).map(ProcessStep::id).toList());
    }

    @Test
    void testLoopDataOfMultiInstanceSteps() throws NoSuchProcessInstanceException, NoSuchProcessStepException {
        final ProcessStep activity = this.repository.create(this.instance.id(), "mi", "f", null);
        Assertions.assertNull(this.repository.retrieve(activity.id()).loopCounter());
        Assertions.assertNull(this.repository.retrieve(activity.id()).loopItem());

        this.repository.updateLoop(activity.id(), 2, List.of(Map.of("name", "a"), "b"));
        final ProcessStep first = this.repository.create(this.instance.id(), "mi", "f", activity.id(), 0,
                Map.of("name", "a"));
        final ProcessStep second = this.repository.create(this.instance.id(), "mi", "f", activity.id(), 1, null);

        Assertions.assertEquals(2, this.repository.retrieve(activity.id()).loopCounter());
        Assertions.assertEquals(List.of(Map.of("name", "a"), "b"), this.repository.retrieve(activity.id()).loopItem());
        Assertions.assertEquals(0, this.repository.retrieve(first.id()).loopCounter());
        Assertions.assertEquals(Map.of("name", "a"), this.repository.retrieve(first.id()).loopItem());
        Assertions.assertEquals(1, this.repository.retrieve(second.id()).loopCounter());
        Assertions.assertNull(this.repository.retrieve(second.id()).loopItem());
        Assertions.assertEquals(Set.of(first.id(), second.id()),
                Set.copyOf(JpaProcessStepRepositoryTest.ids(this.repository.children(activity.id()))));
        Assertions.assertThrows(NoSuchProcessStepException.class,
                () -> this.repository.updateLoop(UUID.randomUUID(), 1, null));
    }

    @Test
    void testPendingOfInstanceAndJoin() throws NoSuchProcessInstanceException, NoSuchProcessStepException {
        final ProcessStep first = this.repository.create(this.instance.id(), "a", null, null);
        final ProcessStep subProcess = this.repository.create(this.instance.id(), "sp", "f", null);
        final ProcessStep child = this.repository.create(this.instance.id(), "join", "f2", subProcess.id());
        final ProcessStep completed = this.repository.create(this.instance.id(), "b", "f3", null);
        this.repository.complete(List.of(completed.id()), new Date());

        Assertions.assertEquals(Set.of(first.id(), subProcess.id(), child.id()),
                Set.copyOf(JpaProcessStepRepositoryTest.ids(this.repository.pending(this.instance.id()))));
        Assertions.assertNull(this.repository.retrieve(child.id()).joinDate());

        this.repository.join(List.of(child.id()), new Date(3000));
        final ProcessStep joined = this.repository.retrieve(child.id());
        Assertions.assertEquals(3000, joined.joinDate().getTime());
        Assertions.assertNull(joined.endDate(), "still pending");
        Assertions.assertThrows(NoSuchProcessStepException.class,
                () -> this.repository.join(List.of(UUID.randomUUID()), new Date()));
    }

    @Test
    void testFailRecordsLastError() throws NoSuchProcessInstanceException, NoSuchProcessStepException {
        final ProcessStep step = this.repository.create(this.instance.id(), "st", "f", null);
        Assertions.assertNull(this.repository.retrieve(step.id()).errorDate());
        Assertions.assertNull(this.repository.retrieve(step.id()).errorMessage());
        Assertions.assertNull(this.repository.retrieve(step.id()).errorStackTrace());

        final String longTrace = "Exception: second\n" + "\tat Some.method(Some.java:1)\n".repeat(1000);
        this.repository.fail(step.id(), new Date(1000), "first", "Exception: first\n");
        this.repository.fail(step.id(), new Date(2000), "second", longTrace);

        final ProcessStep failed = this.repository.retrieve(step.id());
        Assertions.assertEquals(2000, failed.errorDate().getTime());
        Assertions.assertEquals("second", failed.errorMessage());
        Assertions.assertEquals(longTrace, failed.errorStackTrace());
        Assertions.assertNull(failed.endDate(), "still pending");
        Assertions.assertThrows(NoSuchProcessStepException.class,
                () -> this.repository.fail(UUID.randomUUID(), new Date(), "x", "x"));
    }

    @Test
    void testCreateForUnknownInstanceFails() {
        Assertions.assertThrows(NoSuchProcessInstanceException.class,
                () -> this.repository.create(UUID.randomUUID(), "t", null, null));
    }

    @Test
    void testRetrieveOrCompleteUnknownStepFails() {
        Assertions.assertThrows(NoSuchProcessStepException.class, () -> this.repository.retrieve(UUID.randomUUID()));
        Assertions.assertThrows(NoSuchProcessStepException.class,
                () -> this.repository.complete(List.of(UUID.randomUUID()), new Date()));
    }

    @Test
    void testPendingCountAndComplete() throws NoSuchProcessInstanceException, NoSuchProcessStepException {
        final ProcessStep a = this.repository.create(this.instance.id(), "join", "fa", null);
        final ProcessStep b = this.repository.create(this.instance.id(), "join", "fb", null);
        final ProcessStep other = this.repository.create(this.instance.id(), "t", null, null);

        // steps created in the same millisecond have no defined order
        Assertions.assertEquals(Set.of(a.id(), b.id()), Set.copyOf(JpaProcessStepRepositoryTest.ids(
                this.repository.pending(this.instance.id(), "join"))));
        Assertions.assertEquals(3, this.repository.countPending(this.instance.id()));

        final Date endDate = new Date();
        this.repository.complete(List.of(a.id(), other.id()), endDate);

        Assertions.assertEquals(List.of(b.id()), JpaProcessStepRepositoryTest.ids(
                this.repository.pending(this.instance.id(), "join")));
        Assertions.assertTrue(this.repository.pending(this.instance.id(), "t").isEmpty());
        Assertions.assertEquals(1, this.repository.countPending(this.instance.id()));
        Assertions.assertEquals(endDate.getTime(), this.repository.retrieve(a.id()).endDate().getTime());
        Assertions.assertEquals(3, this.repository.steps(this.instance.id()).size());
        Assertions.assertTrue(this.repository.steps(UUID.randomUUID()).isEmpty());
    }

    /**
     * Definition {@code a} has two versions: {@code task} is a wanted node only in the old one, {@code review} only in
     * the latest one; definition {@code b} has the wanted node {@code approve}.
     */
    @Test
    void testQueryPendingAcrossInstances() throws Exception {
        final String a = "pending-a-" + UUID.randomUUID();
        final String b = "pending-b-" + UUID.randomUUID();
        this.definitions.register(new ProcessDefinitionEntity(a, new Date(1000), "<a1/>"));
        this.definitions.register(new ProcessDefinitionEntity(a, new Date(2000), "<a2/>"));
        this.definitions.register(new ProcessDefinitionEntity(b, new Date(1000), "<b/>"));
        final ProcessDefinition old = this.definitions.retrieveAll(a).stream()
                .filter(definition -> "<a1/>".equals(definition.bpmnXml())).findFirst().orElseThrow();
        final ProcessDefinition latest = this.definitions.retrieveLatest(a);
        final ProcessDefinition other = this.definitions.retrieveLatest(b);
        final UUID oldInstance = this.instances.create(old, Map.of()).id();
        final UUID latestInstance = this.instances.create(latest, Map.of()).id();
        final UUID otherInstance = this.instances.create(other, Map.of()).id();
        final UUID ended = this.instances.create(latest, Map.of()).id();
        final ProcessStep task = this.repository.create(oldInstance, "task", null, null);
        this.repository.create(oldInstance, "unwanted", null, null);
        final ProcessStep review = this.repository.create(latestInstance, "review", null, null);
        this.repository.create(latestInstance, "task", null, null);
        final ProcessStep approve = this.repository.create(otherInstance, "approve", null, null);
        this.repository.complete(List.of(this.repository.create(otherInstance, "approve", null, null).id()),
                new Date());
        this.repository.create(ended, "review", null, null);
        this.instances.updateEndDate(ended, new Date());
        final Collection<DefinitionNodes> nodes = List.of(new DefinitionNodes(old, Set.of("task")),
                new DefinitionNodes(latest, Set.of("review")), new DefinitionNodes(other, Set.of("approve")));

        final ProcessStepPage byNode = this.repository.queryPending(nodes, ProcessStepSort.NODE_ID, true, 0, 10);
        Assertions.assertEquals(3, byNode.total());
        Assertions.assertEquals(List.of(approve.id(), review.id(), task.id()),
                JpaProcessStepRepositoryTest.ids(byNode.items()));
        Assertions.assertEquals(List.of(task.id(), review.id(), approve.id()), JpaProcessStepRepositoryTest.ids(
                this.repository.queryPending(nodes, ProcessStepSort.NODE_ID, false, 0, 10).items()));
        final ProcessStepPage page = this.repository.queryPending(nodes, ProcessStepSort.NODE_ID, true, 1, 1);
        Assertions.assertEquals(3, page.total());
        Assertions.assertEquals(List.of(review.id()), JpaProcessStepRepositoryTest.ids(page.items()));
        Assertions.assertEquals(approve.id(), this.repository
                .queryPending(nodes, ProcessStepSort.PROCESS_DEFINITION, false, 0, 10).items().getFirst().id());
        Assertions.assertEquals(approve.id(), this.repository
                .queryPending(nodes, ProcessStepSort.PROCESS_DEFINITION, true, 0, 10).items().getLast().id());
        Assertions.assertEquals(Set.of(task.id(), review.id(), approve.id()), Set.copyOf(JpaProcessStepRepositoryTest
                .ids(this.repository.queryPending(nodes, ProcessStepSort.START_DATE, true, 0, 10).items())));
        Assertions.assertEquals(List.of(approve.id()), JpaProcessStepRepositoryTest.ids(this.repository.queryPending(
                List.of(new DefinitionNodes(other, Set.of("approve"))), ProcessStepSort.START_DATE, true, 0, 10)
                .items()));
        Assertions.assertEquals(0, this.repository.queryPending(List.of(), ProcessStepSort.START_DATE, true, 0, 10)
                .total());
    }

    @Test
    void testPendingIgnoresStepsCompletedByOtherTransaction()throws NoSuchProcessInstanceException {
        final ProcessStep step = this.repository.create(this.instance.id(), "t", null, null);
        final TransactionTemplate outer = new TransactionTemplate(this.transactionManager);
        final TransactionTemplate inner = new TransactionTemplate(this.transactionManager);
        inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        final List<ProcessStep> pending = outer.execute(status -> {
            try {
                // loaded (still pending) into this transaction before another one completes it
                Assertions.assertNull(this.repository.retrieve(step.id()).endDate());
                inner.executeWithoutResult(innerStatus -> {
                    try {
                        this.repository.complete(List.of(step.id()), new Date());
                    } catch (final NoSuchProcessStepException e) {
                        throw new IllegalStateException(e);
                    }
                });
                return this.repository.pending(this.instance.id(), "t");
            } catch (final NoSuchProcessStepException e) {
                throw new IllegalStateException(e);
            }
        });
        Assertions.assertEquals(List.of(), pending);
        Assertions.assertEquals(0, this.repository.countPending(this.instance.id()));
    }

    @Test
    void testChildInstanceReferencesParentStep() throws NoSuchProcessInstanceException {
        final ProcessStep call = this.repository.create(this.instance.id(), "call", "f", null);
        final ProcessInstance child = this.instances.create(this.instance.processDefinition(), Map.of("a", 1), call);
        Assertions.assertEquals(call.id(), child.parentStep().id());

        new TransactionTemplate(this.transactionManager).executeWithoutResult(status -> {
            final ProcessInstance loaded = this.instances.retrieveChild(call.id()).orElseThrow();
            Assertions.assertEquals(child.id(), loaded.id());
            Assertions.assertEquals(call.id(), loaded.parentStep().id());
            Assertions.assertEquals(this.instance.id(), loaded.parentInstance().id());
            Assertions.assertEquals(Map.of("a", 1), loaded.variables());
        });
        Assertions.assertTrue(this.instances.retrieveChild(UUID.randomUUID()).isEmpty());
        Assertions.assertNull(this.instances.retrieve(this.instance.id()).parentStep());
        Assertions.assertNull(this.instances.retrieve(this.instance.id()).parentInstance());
    }

    private static List<UUID> ids(final Collection<ProcessStep> steps) {
        return steps.stream().map(ProcessStep::id).toList();
    }

    /**
     * Test application.
     */
    @Configuration
    @EnableAutoConfiguration(excludeName = "de.nemeses.spring.bpmn.ProcessDefinitionAutoConfiguration")
    static class TestConfig {
    }
}
