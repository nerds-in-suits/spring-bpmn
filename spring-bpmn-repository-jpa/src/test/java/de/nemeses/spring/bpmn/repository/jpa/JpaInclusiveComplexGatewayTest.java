package de.nemeses.spring.bpmn.repository.jpa;

import java.time.Duration;
import java.util.Map;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import de.nemeses.spring.tasks.TaskConfiguration;

/**
 * Runs inclusive and complex gateways on the real engine with the JPA repositories and parallel workers, where the
 * steps of the paths run in any order.
 */
@SpringBootTest(classes = JpaInclusiveComplexGatewayTest.TestConfig.class,
        properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class JpaInclusiveComplexGatewayTest {

    @Autowired
    private ProcessDefinitionService definitions;

    @Autowired
    private ProcessEngineService engine;

    @Autowired
    private ProcessInstanceRepository instances;

    @Autowired
    private ProcessStepRepository steps;

    /**
     * Forks with an inclusive gateway to the script tasks {@code a}, {@code b} (only if {@code amount > 5}) and
     * {@code c}, joins them with the given gateway {@code join}, then counts the passes of script task {@code t} in
     * {@code n}.
     *
     * @return the process variables at the end
     */
    private Map<String, Object> run(final String name, final int amount, final String join)
            throws ProcessEngineException, NoSuchProcessInstanceException {
        this.definitions.register(new ProcessDefinitionEntity(name, null,
                "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" id=\"d\" targetNamespace=\"urn:t\">"
                        + "<process id=\"" + name + "\"><startEvent id=\"s\"/><inclusiveGateway id=\"fork\"/>" + join
                        + "<scriptTask id=\"a\"><script>x = 1</script></scriptTask>"
                        + "<scriptTask id=\"b\"><script>y = 1</script></scriptTask>"
                        + "<scriptTask id=\"c\"><script>z = 1</script></scriptTask>"
                        + "<scriptTask id=\"t\"><script>n = n + 1</script></scriptTask><endEvent id=\"e\"/>"
                        + "<sequenceFlow id=\"fs\" sourceRef=\"s\" targetRef=\"fork\"/>"
                        + "<sequenceFlow id=\"fa\" sourceRef=\"fork\" targetRef=\"a\"/>"
                        + "<sequenceFlow id=\"fb\" sourceRef=\"fork\" targetRef=\"b\">"
                        + "<conditionExpression>amount &gt; 5</conditionExpression></sequenceFlow>"
                        + "<sequenceFlow id=\"fc\" sourceRef=\"fork\" targetRef=\"c\"/>"
                        + "<sequenceFlow id=\"ja\" sourceRef=\"a\" targetRef=\"join\"/>"
                        + "<sequenceFlow id=\"jb\" sourceRef=\"b\" targetRef=\"join\"/>"
                        + "<sequenceFlow id=\"jc\" sourceRef=\"c\" targetRef=\"join\"/>"
                        + "<sequenceFlow id=\"ft\" sourceRef=\"join\" targetRef=\"t\"/>"
                        + "<sequenceFlow id=\"fe\" sourceRef=\"t\" targetRef=\"e\"/></process></definitions>"));
        final ProcessInstance instance = this.engine.startProcess(name, Map.of("amount", amount, "n", 0));
        Awaitility.await().atMost(Duration.ofSeconds(20))
                .until(() -> this.instances.retrieve(instance.id()).endDate() != null);
        Assertions.assertEquals(0, this.steps.countPending(instance.id()));
        return this.instances.retrieve(instance.id()).variables();
    }

    @Test
    void testInclusiveJoinContinuesOnceForTheTakenPaths()
            throws ProcessEngineException, NoSuchProcessInstanceException {
        Assertions.assertEquals(Map.of("amount", 3, "n", 1, "x", 1, "z", 1), this.run("inclusive", 3,
                "<inclusiveGateway id=\"join\"/>"));
    }

    @Test
    void testComplexJoinActivatesOnceAndResets() throws ProcessEngineException, NoSuchProcessInstanceException {
        Assertions.assertEquals(Map.of("amount", 9, "n", 1, "x", 1, "y", 1, "z", 1), this.run("complex", 9,
                "<complexGateway id=\"join\"><activationCondition>"
                        + "totalActivationCount &gt;= 2</activationCondition></complexGateway>"));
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
