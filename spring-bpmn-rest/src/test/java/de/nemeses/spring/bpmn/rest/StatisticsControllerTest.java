package de.nemeses.spring.bpmn.rest;

import java.util.Date;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import de.nemeses.spring.tasks.TaskPersistence;

/**
 * {@link StatisticsController} on the real repositories, with a database of its own and without workers, so no task
 * is taken.
 */
@SpringBootTest(classes = TestEngineConfiguration.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:statistics;DB_CLOSE_DELAY=-1", "spring.tasks.pool-size=0" })
class StatisticsControllerTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private TestProcesses processes;

    @Autowired
    private ProcessDefinitionService definitions;

    @Autowired
    private ProcessInstanceRepository instances;

    @Autowired
    private ProcessStepRepository steps;

    @Autowired
    private TaskPersistence tasks;

    @Test
    void testCountsRunningInstancesDueTasksAndOpenUserTasks() throws Exception {
        final MockMvc mvc = MockMvcBuilders.webAppContextSetup(this.context).build();
        mvc.perform(MockMvcRequestBuilders.get("/api/bpmn/v1/statistics"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.runningInstances").value(0))
                .andExpect(MockMvcResultMatchers.jsonPath("$.dueTasks").value(0))
                .andExpect(MockMvcResultMatchers.jsonPath("$.openUserTasks").value(0));

        final ProcessInstance order = this.create("order");
        final ProcessInstance invoice = this.create("invoice");
        final ProcessInstance ended = this.create("order");
        this.steps.create(order.id(), "approve", "f1", null);
        this.steps.create(invoice.id(), "approve", "f1", null);
        this.steps.create(invoice.id(), "start", null, null);
        this.steps.create(ended.id(), "approve", "f1", null);
        this.instances.updateEndDate(ended.id(), new Date());
        this.tasks.persist("due", null, new Date(System.currentTimeMillis() - 1000L));
        this.tasks.persist("future", null, new Date(System.currentTimeMillis() + 3_600_000L));

        mvc.perform(MockMvcRequestBuilders.get("/api/bpmn/v1/statistics"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.runningInstances").value(2))
                .andExpect(MockMvcResultMatchers.jsonPath("$.dueTasks").value(1))
                .andExpect(MockMvcResultMatchers.jsonPath("$.openUserTasks").value(2));
    }

    /**
     * Stores an instance of a new definition without starting it, so it has no tasks.
     */
    private ProcessInstance create(final String prefix) throws Exception {
        final String name = this.processes.register(prefix, TestProcesses::order);
        return this.instances.create(this.definitions.retrieveLatest(name), Map.of());
    }
}
