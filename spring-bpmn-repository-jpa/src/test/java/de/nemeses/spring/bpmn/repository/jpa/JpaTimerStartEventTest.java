package de.nemeses.spring.bpmn.repository.jpa;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import de.nemeses.spring.bpmn.ProcessDefinitionDeployer;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import de.nemeses.spring.tasks.TaskConfiguration;

/**
 * Deploys processes with timer start events and lets the workers of the {@code TaskService} start their instances,
 * with the JPA repositories and the JPA task persistence on H2.
 */
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class JpaTimerStartEventTest {

    private static final String FUTURE = "<timeDate>2999-01-01T00:00:00Z</timeDate>";

    @Autowired
    private ProcessDefinitionDeployer deployer;

    @Autowired
    private ProcessInstanceRepository instances;

    @Autowired
    private ProcessStepRepository steps;

    @Autowired
    private JdbcTemplate jdbc;

    private static String timer(final String id, final String time) {
        return "<startEvent id=\"" + id + "\"><timerEventDefinition>" + time + "</timerEventDefinition></startEvent>";
    }

    private void deploy(final String name, final String... startEvents) {
        Assertions.assertTrue(this.deployer.deploy(name,
                "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" id=\"d\" targetNamespace=\"urn:t\">"
                        + "<process id=\"" + name + "\">" + String.join("", startEvents)
                        + "</process></definitions>").isPresent());
    }

    private Collection<String> timers(final String name) {
        return this.jdbc.queryForList("select payload from spring_tasks where beanname = 'timerStartTask'"
                + " and task_key = ? order by id", String.class, name);
    }

    private List<String> startedNodes(final String name) {
        return this.jdbc.queryForList("select id from spring_bpmn_process_instance where process_definition_id in"
                + " (select id from spring_bpmn_process_definition where process_definition_name = ?)", UUID.class,
                name).stream()
                .flatMap(id -> this.steps.steps(id).stream())
                .map(ProcessStep::nodeId)
                .toList();
    }

    @Test
    void testCycleStartsInstancesFromItsStartEventOnly() {
        this.deploy("cycle", "<startEvent id=\"none\"/>", JpaTimerStartEventTest.timer("c",
                "<timeCycle>R2/" + Instant.now().plusSeconds(1) + "/PT1S</timeCycle>"));
        Awaitility.await().atMost(Duration.ofSeconds(20)).until(() -> this.timers("cycle").isEmpty()
                && !this.startedNodes("cycle").isEmpty());
        final List<String> started = this.startedNodes("cycle");
        // an occurrence missed by a late worker is skipped
        Assertions.assertTrue(List.of("c", "c").equals(started) || List.of("c").equals(started), started.toString());
        Assertions.assertEquals(started.size(), this.instances.countByDefinition().get("cycle").running()
                + this.instances.countByDefinition().get("cycle").finished());
    }

    @Test
    void testNewVersionReplacesTimers() {
        this.deploy("other", JpaTimerStartEventTest.timer("o", FUTURE));
        this.deploy("replaced", JpaTimerStartEventTest.timer("a", FUTURE), JpaTimerStartEventTest.timer("b", FUTURE));
        Assertions.assertEquals(2, this.timers("replaced").size());

        this.deploy("replaced", JpaTimerStartEventTest.timer("c", FUTURE));
        final Collection<String> timers = this.timers("replaced");
        Assertions.assertEquals(1, timers.size());
        Assertions.assertTrue(timers.iterator().next().contains("\"startEvent\":\"c\""), timers.toString());

        this.deploy("replaced", "<startEvent id=\"none\"/>");
        Assertions.assertTrue(this.timers("replaced").isEmpty());
        Assertions.assertEquals(1, this.timers("other").size());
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
