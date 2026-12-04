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

import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.tasks.TaskConfiguration;

/**
 * Runs multi-instance activities on the real engine with the JPA repositories, whose process instances are managed
 * entities that change while a step runs.
 */
@SpringBootTest(classes = JpaMultiInstanceLoopTest.TestConfig.class,
        properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class JpaMultiInstanceLoopTest {

    @Autowired
    private ProcessDefinitionService definitions;

    @Autowired
    private ProcessEngineService engine;

    @Autowired
    private ProcessInstanceRepository instances;

    /**
     * Runs a script task for each of the {@code items} that sets the output data item {@code result} and the process
     * variable {@code seen}.
     *
     * @return the process variables at the end
     */
    private Map<String, Object> run(final String name, final Map<String, Object> variables)
            throws ProcessEngineException, NoSuchProcessInstanceException {
        this.definitions.register(new ProcessDefinitionEntity(name, null,
                "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" id=\"d\" targetNamespace=\"urn:t\">"
                        + "<process id=\"" + name + "\"><startEvent id=\"s\"/><scriptTask id=\"mi\">"
                        + "<multiInstanceLoopCharacteristics isSequential=\"true\">"
                        + "<loopDataInputRef>items</loopDataInputRef><loopDataOutputRef>results</loopDataOutputRef>"
                        + "<inputDataItem id=\"item\"/><outputDataItem id=\"result\"/>"
                        + "</multiInstanceLoopCharacteristics><script>result = item + '!'; seen = item</script>"
                        + "</scriptTask><endEvent id=\"e\"/><sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"mi\"/>"
                        + "<sequenceFlow id=\"f2\" sourceRef=\"mi\" targetRef=\"e\"/></process></definitions>"));
        final ProcessInstance instance = this.engine.startProcess(name, variables);
        Awaitility.await().atMost(Duration.ofSeconds(20))
                .until(() -> this.instances.retrieve(instance.id()).endDate() != null);
        return this.instances.retrieve(instance.id()).variables();
    }

    @Test
    void testDataItemsAreRemovedAfterTheInstance() throws ProcessEngineException, NoSuchProcessInstanceException {
        Assertions.assertEquals(Map.of("items", List.of("a", "b"), "results", List.of("a!", "b!"), "seen", "b"),
                this.run("removed", Map.of("items", List.of("a", "b"))));
    }

    @Test
    void testHiddenProcessVariablesAreKept() throws ProcessEngineException, NoSuchProcessInstanceException {
        Assertions.assertEquals(Map.of("items", List.of("a", "b"), "results", List.of("a!", "b!"), "seen", "b",
                "item", "kept", "result", "kept too"),
                this.run("kept", Map.of("items", List.of("a", "b"), "item", "kept", "result", "kept too")));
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
