package de.nemeses.spring.bpmn.camunda7;

import java.util.Map;
import java.util.UUID;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessStep;

/**
 * {@link TaskAdapter} on the real engine and repositories, with Camunda request and response shapes.
 */
@SpringBootTest(classes = TestEngineConfiguration.class)
class TaskAdapterTest {

    private static final String BASE = "/engine-rest/task";

    private static final String INSTANCE = "processInstanceId";

    private static final String COMPLETE = "/complete";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ProcessEngineService engine;

    @Autowired
    private TestProcesses processes;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        this.mvc = MockMvcBuilders.webAppContextSetup(this.context).build();
    }

    /**
     * @return an instance waiting in user task {@code approve} ("Approve order")
     */
    private ProcessInstance waiting() throws Exception {
        return this.processes.waiting(this.processes.register("order", TestProcesses::order), Map.of("amount", 3));
    }

    @Test
    void testListOfInstance() throws Exception {
        final ProcessInstance instance = this.waiting();
        final ProcessStep task = this.processes.userTasks(instance.id(), 1).getFirst();
        final String name = instance.processDefinition().name();

        this.mvc.perform(MockMvcRequestBuilders.get(BASE).param(INSTANCE, instance.id().toString()))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.length()").value(1))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].id").value(task.id().toString()))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].name").value("Approve order"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].taskDefinitionKey").value("approve"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].processInstanceId").value(instance.id().toString()))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].processDefinitionId").value(name + ":1"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].created").value(
                        Camunda7Requests.date(task.startDate())));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE).param(INSTANCE, instance.id().toString())
                .param("taskDefinitionKey", "other"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.length()").value(0));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE).param(INSTANCE, UUID.randomUUID().toString()))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.length()").value(0));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/count").param(INSTANCE, instance.id().toString()))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.count").value(1));
    }

    @Test
    void testListWithoutInstanceIsNotImplemented() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.get(BASE).param("assignee", "ann"))
                .andExpect(MockMvcResultMatchers.status().isNotImplemented())
                .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(MockMvcResultMatchers.jsonPath("$.detail").value(Matchers.containsString(
                        "issues/209")));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/count"))
                .andExpect(MockMvcResultMatchers.status().isNotImplemented());
    }

    @Test
    void testGet() throws Exception {
        final ProcessInstance instance = this.waiting();
        final ProcessStep task = this.processes.userTasks(instance.id(), 1).getFirst();

        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/" + task.id()))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.id").value(task.id().toString()))
                .andExpect(MockMvcResultMatchers.jsonPath("$.name").value("Approve order"));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/" + UUID.randomUUID()))
                .andExpect(MockMvcResultMatchers.status().isNotFound());
    }

    @Test
    void testComplete() throws Exception {
        final ProcessInstance instance = this.waiting();
        final ProcessStep task = this.processes.userTasks(instance.id(), 1).getFirst();

        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/" + task.id() + COMPLETE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"variables\": {\"approved\": {\"value\": true, \"type\": \"Boolean\"}}}"))
                .andExpect(MockMvcResultMatchers.status().isNoContent());

        Assertions.assertEquals(Map.of("amount", 3, "approved", true),
                this.processes.ended(instance.id()).variables());
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/" + task.id()))
                .andExpect(MockMvcResultMatchers.status().isNotFound());
    }

    @Test
    void testCompleteWithVariablesInReturn() throws Exception {
        final ProcessInstance instance = this.waiting();
        final ProcessStep task = this.processes.userTasks(instance.id(), 1).getFirst();

        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/" + task.id() + COMPLETE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"variables\": {\"note\": {\"value\": \"ok\"}}, \"withVariablesInReturn\": true}"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.amount.value").value(3))
                .andExpect(MockMvcResultMatchers.jsonPath("$.note.type").value("String"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.note.value").value("ok"));

        Assertions.assertTrue(this.engine.openUserTasks(instance.id()).isEmpty());
    }

    @Test
    void testCompleteUnknownIsNotFound() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/" + UUID.randomUUID() + COMPLETE)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(MockMvcResultMatchers.status().isNotFound());
    }
}
