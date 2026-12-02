package de.nemeses.spring.bpmn.camunda7;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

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
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every operation of the Camunda 7.24 REST API specification has a handler below the base path, and those without
 * adapter answer {@code 501 Not Implemented}; plus the static engine endpoints.
 */
@SpringBootTest(classes = TestEngineConfiguration.class)
class Camunda7SpecificationTest {

    private static final String BASE = "/engine-rest";

    private static final Set<String> METHODS = Set.of("get", "post", "put", "delete", "patch", "options", "head");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private RequestMappingHandlerMapping mappings;

    @Autowired
    private JsonMapper json;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        this.mvc = MockMvcBuilders.webAppContextSetup(this.context).build();
    }

    @Test
    void testEveryOperationHasAHandler() throws IOException {
        final Set<String> specified = new TreeSet<>();
        try (InputStream spec = this.getClass().getResourceAsStream("/openapi.json")) {
            final JsonNode paths = this.json.readTree(spec).get("paths");
            for (final Map.Entry<String, JsonNode> path : paths.properties()) {
                for (final String method : path.getValue().propertyNames()) {
                    if (METHODS.contains(method)) {
                        specified.add(method.toUpperCase() + " " + BASE + path.getKey());
                    }
                }
            }
        }
        final Set<String> handled = new TreeSet<>();
        for (final Map.Entry<RequestMappingInfo, HandlerMethod> entry : this.mappings.getHandlerMethods().entrySet()) {
            if (entry.getValue().getBeanType().getPackageName().equals(Camunda7SpecificationTest.class
                    .getPackageName())) {
                for (final String pattern : entry.getKey().getPatternValues()) {
                    entry.getKey().getMethodsCondition().getMethods()
                            .forEach(method -> handled.add(method.name() + " " + pattern));
                }
            }
        }

        Assertions.assertEquals(399, specified.size());
        Assertions.assertEquals(specified, handled);
    }

    @Test
    void testOperationWithoutAdapterIsNotImplemented() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/job"))
                .andExpect(MockMvcResultMatchers.status().isNotImplemented())
                .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(MockMvcResultMatchers.jsonPath("$.status").value(501))
                .andExpect(MockMvcResultMatchers.jsonPath("$.detail")
                        .value("GET /job is not implemented by spring-bpmn-camunda7."))
                .andExpect(MockMvcResultMatchers.jsonPath("$.instance").value(BASE + "/job"));
        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/message").contentType(MediaType.APPLICATION_JSON)
                .content("{\"messageName\":\"order\"}"))
                .andExpect(MockMvcResultMatchers.status().isNotImplemented())
                .andExpect(MockMvcResultMatchers.jsonPath("$.detail")
                        .value("POST /message is not implemented by spring-bpmn-camunda7."));
    }

    @Test
    void testUnsupportedOperationOfAnAdapterIsNotImplemented() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/process-instance/x/activity-instances"))
                .andExpect(MockMvcResultMatchers.status().isNotImplemented())
                .andExpect(MockMvcResultMatchers.jsonPath("$.detail").value(
                        "GET /process-instance/{id}/activity-instances is not implemented by spring-bpmn-camunda7."));
    }

    @Test
    void testEngine() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/engine"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.length()").value(1))
                .andExpect(MockMvcResultMatchers.jsonPath("$[0].name").value("default"));
    }

    @Test
    void testVersion() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/version"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.version").value("7.24.0"));
    }
}
