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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link ProcessDefinitionAdapter} on the real engine and repositories, with Camunda request and response shapes.
 */
@SpringBootTest(classes = TestEngineConfiguration.class)
class ProcessDefinitionAdapterTest {

    private static final String BASE = "/engine-rest/process-definition";

    private static final String KEY = "/key/";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ProcessDefinitionService definitions;

    @Autowired
    private ProcessInstanceRepository instances;

    @Autowired
    private TestProcesses processes;

    @Autowired
    private JsonMapper json;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        this.mvc = MockMvcBuilders.webAppContextSetup(this.context).build();
    }

    /**
     * @return the name of a definition with two versions: {@code order} (version 1) and {@code straight} (version 2)
     */
    private String twoVersions() throws Exception {
        final String name = this.processes.register("order", TestProcesses::order);
        TestProcesses.after(this.definitions.retrieveLatest(name).createdDate());
        return this.processes.register(name, TestProcesses.straight(name));
    }

    @Test
    void testList() throws Exception {
        final String name = this.twoVersions();

        this.mvc.perform(MockMvcRequestBuilders.get(BASE).param("key", name))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.length()").value(2))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].id").value(name + ":1"))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].key").value(name))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].version").value(1))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].suspended").value(false))
                .andExpect(MockMvcResultMatchers.jsonPath("$[1].id").value(name + ":2"));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE).param("key", name).param("sortBy", "version")
                .param("sortOrder", "desc").param("maxResults", "1"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.length()").value(1))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].version").value(2));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE).param("key", name).param("latestVersion", "true"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.length()").value(1))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].id").value(name + ":2"));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/count").param("key", name))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.count").value(2));
    }

    @Test
    void testListWithUnsupportedParameterIsNotImplemented() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.get(BASE).param("tenantIdIn", "a").param("nameLike", "b"))
                .andExpect(MockMvcResultMatchers.status().isNotImplemented())
                .andExpect(MockMvcResultMatchers.jsonPath("$.detail").value(
                        "GET /process-definition is not implemented by spring-bpmn-camunda7 with nameLike, tenantIdIn."));
    }

    @Test
    void testGetByIdAndKey() throws Exception {
        final String name = this.twoVersions();

        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/" + name + ":1"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.id").value(name + ":1"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.version").value(1));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + KEY + name))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.id").value(name + ":2"));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/" + name + ":3"))
                .andExpect(MockMvcResultMatchers.status().isNotFound())
                .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + KEY + "unknown-" + UUID.randomUUID()))
                .andExpect(MockMvcResultMatchers.status().isNotFound());
    }

    @Test
    void testXml() throws Exception {
        final String name = this.twoVersions();

        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/" + name + ":1/xml"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.id").value(name + ":1"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.bpmn20Xml").value(TestProcesses.order(name)));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + KEY + name + "/xml"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.id").value(name + ":2"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.bpmn20Xml").value(TestProcesses.straight(name)));
    }

    @Test
    void testStartByKey() throws Exception {
        final String name = this.processes.register("order", TestProcesses::order);

        final MvcResult result = this.mvc.perform(MockMvcRequestBuilders.post(BASE + KEY + name + "/start")
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"variables": {
                          "amount": {"value": 3, "type": "Integer"},
                          "customer": {"value": "Ann", "type": "String"},
                          "order": {"value": "{\\"items\\":[1,2]}", "type": "Json"}
                        }, "withVariablesInReturn": true}"""))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.definitionId").value(name + ":1"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.ended").value(false))
                .andExpect(MockMvcResultMatchers.jsonPath("$.variables.amount.type").value("Integer"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.variables.amount.value").value(3))
                .andExpect(MockMvcResultMatchers.jsonPath("$.variables.order.type").value("Json"))
                .andReturn();

        final UUID id = UUID.fromString(this.json.readTree(result.getResponse().getContentAsString()).get("id")
                .asString());
        Assertions.assertEquals(Map.of("amount", 3, "customer", "Ann", "order", Map.of("items", List.of(1, 2))),
                this.instances.retrieve(id).variables());
    }

    @Test
    void testStartById() throws Exception {
        final String name = this.twoVersions();

        final MvcResult result = this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/" + name + ":1/start")
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.definitionId").value(name + ":1"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.variables").doesNotExist())
                .andReturn();

        final UUID id = UUID.fromString(this.json.readTree(result.getResponse().getContentAsString()).get("id")
                .asString());
        this.processes.userTasks(id, 1);
        Assertions.assertEquals(TestProcesses.order(name), this.instances.retrieve(id).processDefinition().bpmnXml());
    }

    @Test
    void testStartWithBusinessKeyIsNotImplemented() throws Exception {
        final String name = this.processes.register("order", TestProcesses::order);

        this.mvc.perform(MockMvcRequestBuilders.post(BASE + KEY + name + "/start")
                .contentType(MediaType.APPLICATION_JSON).content("{\"businessKey\": \"4711\"}"))
                .andExpect(MockMvcResultMatchers.status().isNotImplemented())
                .andExpect(MockMvcResultMatchers.jsonPath("$.detail").value("POST /process-definition/key/{key}/start"
                        + " is not implemented by spring-bpmn-camunda7 with businessKey."));
    }

    @Test
    void testStartWithUnsupportedVariableTypeIsNotImplemented() throws Exception {
        final String name = this.processes.register("order", TestProcesses::order);

        this.mvc.perform(MockMvcRequestBuilders.post(BASE + KEY + name + "/start")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"variables\": {\"due\": {\"value\": \"2026-01-01T00:00:00.000+0000\", \"type\": \"Date\"}}}"))
                .andExpect(MockMvcResultMatchers.status().isNotImplemented());
    }
}
