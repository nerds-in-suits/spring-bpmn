package de.nemeses.spring.bpmn.repository.jpa;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import de.nemeses.spring.bpmn.ProcessDefinitionDeployer;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import de.nemeses.spring.tasks.TaskConfiguration;

/**
 * Runs timer intermediate catch events and timer boundary events with the workers of the {@code TaskService}, the JPA
 * repositories and the JPA task persistence on H2.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class JpaTimerEventTest {

    @Autowired
    private ProcessDefinitionDeployer deployer;

    @Autowired
    private ProcessEngineService engine;

    @Autowired
    private ProcessInstanceRepository instances;

    @Autowired
    private ProcessStepRepository steps;

    private ProcessInstance start(final String name, final String flowElements)
            throws ProcessEngineException {
        Assertions.assertTrue(this.deployer.deploy(name,
                "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" id=\"d\" targetNamespace=\"urn:t\">"
                        + "<process id=\"" + name + "\">" + flowElements + "</process></definitions>").isPresent());
        return this.engine.startProcess(name, Map.of("wait", "PT1S"));
    }

    private void awaitEnd(final ProcessInstance instance) {
        Awaitility.await().atMost(Duration.ofSeconds(20))
                .until(() -> this.instances.retrieve(instance.id()).endDate() != null);
    }

    private ProcessStep step(final ProcessInstance instance, final String nodeId) {
        return this.steps.steps(instance.id()).stream().filter(step -> nodeId.equals(step.nodeId())).findFirst()
                .orElseThrow(() -> new AssertionError("no step at " + nodeId));
    }

    @Test
    void testIntermediateTimerContinuesAfterItsTime() throws ProcessEngineException {
        final ProcessInstance instance = this.start("intermediate", "<startEvent id=\"s\"/>"
                + "<intermediateCatchEvent id=\"wait\"><timerEventDefinition><timeDuration>${wait}</timeDuration>"
                + "</timerEventDefinition></intermediateCatchEvent><endEvent id=\"e\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"wait\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"wait\" targetRef=\"e\"/>");
        this.awaitEnd(instance);
        final ProcessStep wait = this.step(instance, "wait");
        Assertions.assertFalse(wait.endDate().toInstant().isBefore(wait.startDate().toInstant().plusSeconds(1)));
        Assertions.assertEquals(List.of("s", "wait", "e"),
                this.steps.steps(instance.id()).stream().map(ProcessStep::nodeId).toList());
    }

    @Test
    void testInterruptingTimerEndsTheUserTask() throws ProcessEngineException {
        final ProcessInstance instance = this.start("interrupting", "<startEvent id=\"s\"/><userTask id=\"approve\"/>"
                + "<boundaryEvent id=\"late\" attachedToRef=\"approve\"><timerEventDefinition>"
                + "<timeDuration>${wait}</timeDuration></timerEventDefinition></boundaryEvent>"
                + "<endEvent id=\"done\"/><endEvent id=\"timeout\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"approve\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"approve\" targetRef=\"done\"/>"
                + "<sequenceFlow id=\"f3\" sourceRef=\"late\" targetRef=\"timeout\"/>");
        this.awaitEnd(instance);
        final ProcessStep approve = this.step(instance, "approve");
        Assertions.assertNotNull(approve.endDate());
        Assertions.assertEquals("Interrupted by boundary event 'late'.", approve.errorMessage());
        Assertions.assertNull(approve.errorStackTrace());
        Assertions.assertEquals(List.of("s", "approve", "late", "timeout"),
                this.steps.steps(instance.id()).stream().map(ProcessStep::nodeId).toList());
    }

    @Test
    void testInterruptingTimerOnCallActivityRollsBack() throws ProcessEngineException, NoSuchProcessInstanceException {
        Assertions.assertTrue(this.deployer.deploy("called",
                "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" id=\"d\" targetNamespace=\"urn:t\">"
                        + "<process id=\"called\"><startEvent id=\"cs\"/><userTask id=\"work\"/>"
                        + "<sequenceFlow id=\"cf1\" sourceRef=\"cs\" targetRef=\"work\"/></process></definitions>")
                .isPresent());
        final ProcessInstance instance = this.start("caller", "<startEvent id=\"s\"/>"
                + "<callActivity id=\"call\" calledElement=\"called\"/>"
                + "<boundaryEvent id=\"late\" attachedToRef=\"call\"><timerEventDefinition>"
                + "<timeDuration>${wait}</timeDuration></timerEventDefinition></boundaryEvent>"
                + "<endEvent id=\"timeout\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"call\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"late\" targetRef=\"timeout\"/>");
        Awaitility.await().atMost(Duration.ofSeconds(20)).ignoreExceptions()
                .until(() -> this.step(instance, "call").errorDate() != null);
        final ProcessStep call = this.step(instance, "call");
        Assertions.assertNull(call.endDate());
        Assertions.assertNotNull(call.errorStackTrace());
        Assertions.assertEquals(List.of("s", "call"),
                this.steps.steps(instance.id()).stream().map(ProcessStep::nodeId).toList());
        Assertions.assertNull(this.instances.retrieve(instance.id()).endDate());
        Assertions.assertNull(this.instances.retrieveChild(call.id()).orElseThrow().endDate());
    }

    /**
     * Test application: the engine with the JPA repositories and the JPA task persistence.
     */
    @Configuration
    @EnableAutoConfiguration
    @Import(TaskConfiguration.class)
    static class TestConfig {
    }
}
