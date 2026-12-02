package de.nemeses.spring.bpmn.camunda7;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;

/**
 * {@link DeploymentAdapter} on the real engine and repositories, with deployment enabled and multipart requests as
 * Camunda Modeler sends them.
 */
@SpringBootTest(classes = TestEngineConfiguration.class, properties = "spring.bpmn.rest.deployment-enabled=true")
class DeploymentAdapterTest {

    private static final String CREATE = "/engine-rest/deployment/create";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ProcessDefinitionService definitions;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        this.mvc = MockMvcBuilders.webAppContextSetup(this.context).build();
    }

    /**
     * @param fileName the file name of the part
     * @param xml the content
     * @return a file part named like the file, as Camunda Modeler sends it
     */
    static MockMultipartFile file(final String fileName, final String xml) {
        return new MockMultipartFile(fileName, fileName, MediaType.APPLICATION_OCTET_STREAM_VALUE,
                xml.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void testDeploy() throws Exception {
        final String name = TestProcesses.uniqueName("order");
        final String xml = TestProcesses.order(name);

        this.mvc.perform(MockMvcRequestBuilders.multipart(CREATE).file(DeploymentAdapterTest.file("order.bpmn", xml))
                .param("deployment-name", "orders").param("deployment-source", "Camunda Modeler")
                .param("deploy-changed-only", "true"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.name").value("orders"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.source").value("Camunda Modeler"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.deploymentTime").isString())
                .andExpect(MockMvcResultMatchers.jsonPath("$.deployedProcessDefinitions['" + name + ":1'].key")
                        .value(name))
                .andExpect(MockMvcResultMatchers.jsonPath("$.deployedProcessDefinitions['" + name + ":1'].resource")
                        .value("order.bpmn"));
        Assertions.assertEquals(xml, this.definitions.retrieveLatest(name).bpmnXml());

        // unchanged: no new version
        this.mvc.perform(MockMvcRequestBuilders.multipart(CREATE).file(DeploymentAdapterTest.file("order.bpmn", xml)))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.deployedProcessDefinitions").isEmpty());
        Assertions.assertEquals(1, this.definitions.retrieveAll(name).size());
    }

    @Test
    void testDeployInvalidIsBadRequest() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.multipart(CREATE)
                .file(DeploymentAdapterTest.file("broken.bpmn", "<definitions")))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        this.mvc.perform(MockMvcRequestBuilders.multipart(CREATE).param("deployment-name", "empty"))
                .andExpect(MockMvcResultMatchers.status().isBadRequest());
    }

    @Test
    void testDeployOtherResourcesIsNotImplemented() throws Exception {
        final String name = TestProcesses.uniqueName("order");

        this.mvc.perform(MockMvcRequestBuilders.multipart(CREATE)
                .file(DeploymentAdapterTest.file("order.bpmn", TestProcesses.order(name)))
                .file(DeploymentAdapterTest.file("rules.dmn", "<definitions/>")))
                .andExpect(MockMvcResultMatchers.status().isNotImplemented());
        this.mvc.perform(MockMvcRequestBuilders.multipart(CREATE)
                .file(DeploymentAdapterTest.file("order.bpmn", TestProcesses.order(name))).param("tenant-id", "a"))
                .andExpect(MockMvcResultMatchers.status().isNotImplemented());
        Assertions.assertTrue(this.definitions.retrieveAll(name).isEmpty());
    }
}
