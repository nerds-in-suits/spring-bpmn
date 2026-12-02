package de.nemeses.spring.bpmn.camunda7;

import java.util.List;
import java.util.Map;
import java.util.UUID;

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

import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;

/**
 * {@link ProcessInstanceAdapter} on the real engine and repositories, with Camunda request and response shapes.
 */
@SpringBootTest(classes = TestEngineConfiguration.class)
class ProcessInstanceAdapterTest {

    private static final String BASE = "/engine-rest/process-instance";

    private static final String VARIABLES = "/variables";

    private static final String DEFINITION_KEY = "processDefinitionKey";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ProcessInstanceRepository instances;

    @Autowired
    private TestProcesses processes;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        this.mvc = MockMvcBuilders.webAppContextSetup(this.context).build();
    }

    /**
     * @return an instance waiting in user task {@code approve} with the variables {@code amount} (3) and
     *         {@code customer} ({@code {"name": "Ann"}})
     */
    private ProcessInstance waiting() throws Exception {
        return this.processes.waiting(this.processes.register("order", TestProcesses::order),
                Map.of("amount", 3, "customer", Map.of("name", "Ann")));
    }

    @Test
    void testListRunningInstances() throws Exception {
        final ProcessInstance first = this.waiting();
        final String name = first.processDefinition().name();
        TestProcesses.after(first.startDate());
        final ProcessInstance second = this.processes.waiting(name, Map.of());
        this.processes.finished(this.processes.register("straight", TestProcesses::straight), Map.of());

        this.mvc.perform(MockMvcRequestBuilders.get(BASE).param(DEFINITION_KEY, name))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.length()").value(2))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].id").value(first.id().toString()))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].definitionId").value(name + ":1"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].definitionKey").value(name))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].ended").value(false))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].suspended").value(false))
                .andExpect(MockMvcResultMatchers.jsonPath("$[1].id").value(second.id().toString()));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE).param(DEFINITION_KEY, name).param("firstResult", "1")
                .param("maxResults", "5"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.length()").value(1))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].id").value(second.id().toString()));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/count").param(DEFINITION_KEY, name))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.count").value(2));
    }

    @Test
    void testGet() throws Exception {
        final ProcessInstance instance = this.waiting();

        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/" + instance.id()))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.id").value(instance.id().toString()))
                .andExpect(MockMvcResultMatchers.jsonPath("$.definitionKey")
                        .value(instance.processDefinition().name()));
    }

    @Test
    void testGetEndedOrUnknownIsNotFound() throws Exception {
        final ProcessInstance ended = this.processes.finished(
                this.processes.register("straight", TestProcesses::straight), Map.of());

        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/" + ended.id()))
                .andExpect(MockMvcResultMatchers.status().isNotFound())
                .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/" + UUID.randomUUID()))
                .andExpect(MockMvcResultMatchers.status().isNotFound());
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/no-uuid" + VARIABLES))
                .andExpect(MockMvcResultMatchers.status().isNotFound());
    }

    @Test
    void testReadVariables() throws Exception {
        final ProcessInstance instance = this.waiting();

        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/" + instance.id() + VARIABLES))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.amount.type").value("Integer"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.amount.value").value(3))
                .andExpect(MockMvcResultMatchers.jsonPath("$.customer.type").value("Json"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.customer.value").value("{\"name\":\"Ann\"}"));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/" + instance.id() + VARIABLES + "/amount"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.type").value("Integer"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.value").value(3))
                .andExpect(MockMvcResultMatchers.jsonPath("$.valueInfo").isEmpty());
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/" + instance.id() + VARIABLES + "/missing"))
                .andExpect(MockMvcResultMatchers.status().isNotFound());
    }

    @Test
    void testSetAndDeleteVariable() throws Exception {
        final ProcessInstance instance = this.waiting();

        this.mvc.perform(MockMvcRequestBuilders.put(BASE + "/" + instance.id() + VARIABLES + "/approved")
                .contentType(MediaType.APPLICATION_JSON).content("{\"value\": true, \"type\": \"Boolean\"}"))
                .andExpect(MockMvcResultMatchers.status().isNoContent());
        this.mvc.perform(MockMvcRequestBuilders.delete(BASE + "/" + instance.id() + VARIABLES + "/amount"))
                .andExpect(MockMvcResultMatchers.status().isNoContent());

        Assertions.assertEquals(Map.of("customer", Map.of("name", "Ann"), "approved", true),
                this.instances.retrieve(instance.id()).variables());
    }

    @Test
    void testModifyVariables() throws Exception {
        final ProcessInstance instance = this.waiting();

        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/" + instance.id() + VARIABLES)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"modifications": {
                          "amount": {"value": "5", "type": "Long"},
                          "items": {"value": "[1,2]", "type": "Object",
                                    "valueInfo": {"serializationDataFormat": "application/json"}}
                        }, "deletions": ["customer"]}"""))
                .andExpect(MockMvcResultMatchers.status().isNoContent());

        Assertions.assertEquals(Map.of("amount", 5, "items", List.of(1, 2)),
                this.instances.retrieve(instance.id()).variables());
    }

    @Test
    void testInvalidVariableValueIsBadRequest() throws Exception {
        final ProcessInstance instance = this.waiting();

        this.mvc.perform(MockMvcRequestBuilders.put(BASE + "/" + instance.id() + VARIABLES + "/amount")
                .contentType(MediaType.APPLICATION_JSON).content("{\"value\": \"many\", \"type\": \"Integer\"}"))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }
}
