package de.nemeses.spring.bpmn.rest;

import java.time.Duration;
import java.util.UUID;

import org.awaitility.Awaitility;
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

import de.nemeses.spring.bpmn.ProcessDefinitionDeployer;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessInstanceSort;

/**
 * {@link EventController} on the real engine: messages and signals start the instances of their start events.
 */
@SpringBootTest(classes = TestEngineConfiguration.class)
class EventControllerTest {

    private static final String BASE = "/api/bpmn/v1";

    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ProcessDefinitionDeployer deployer;

    @Autowired
    private ProcessInstanceRepository instances;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        this.mvc = MockMvcBuilders.webAppContextSetup(this.context).build();
    }

    /**
     * Deploys a process whose only start event waits for an event, and that ends right away.
     *
     * @param kind {@code message} or {@code signal}
     * @param eventId the id of the {@code message} or {@code signal} root element
     * @return the definition name
     */
    private String deploy(final String kind, final String eventId) {
        final String name = TestProcesses.uniqueName(kind);
        Assertions.assertTrue(this.deployer.deploy(name,
                "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" id=\"d\" targetNamespace=\"urn:t\">"
                        + "<" + kind + " id=\"" + eventId + "\"/><process id=\"" + name + "\">"
                        + "<startEvent id=\"start\"><" + kind + "EventDefinition " + kind + "Ref=\"" + eventId
                        + "\"/></startEvent><endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"end\"/></process></definitions>")
                .isPresent());
        return name;
    }

    private void awaitInstances(final String name, final long count) {
        Awaitility.await().atMost(TIMEOUT).until(() -> this.instances.query(name, null, ProcessInstanceSort.START_DATE,
                true, 0, 10).total(), total -> total == count);
    }

    @Test
    void testDeliverMessageStartsInstance() throws Exception {
        final String messageId = "m-" + UUID.randomUUID();
        final String name = this.deploy("message", messageId);

        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/messages").contentType(MediaType.APPLICATION_JSON)
                .content("{\"messageId\":\"" + messageId + "\"}"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.delivered").value(1));
        this.awaitInstances(name, 1);
    }

    @Test
    void testBroadcastSignalStartsInstance() throws Exception {
        final String signalId = "s-" + UUID.randomUUID();
        final String name = this.deploy("signal", signalId);

        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/signals").contentType(MediaType.APPLICATION_JSON)
                .content("{\"signalId\":\"" + signalId + "\"}"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.delivered").value(1));
        this.awaitInstances(name, 1);
    }

    @Test
    void testEventNobodyWaitsForIsDropped() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/messages").contentType(MediaType.APPLICATION_JSON)
                .content("{\"messageId\":\"unknown-" + UUID.randomUUID() + "\"}"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.delivered").value(0));
        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/signals").contentType(MediaType.APPLICATION_JSON)
                .content("{\"signalId\":\"unknown-" + UUID.randomUUID() + "\"}"))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.delivered").value(0));
    }

    @Test
    void testMissingIdIsBadRequest() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/messages").contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/signals").contentType(MediaType.APPLICATION_JSON)
                .content("{\"signalId\":\" \"}"))
                .andExpect(MockMvcResultMatchers.status().isBadRequest());
        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/signals").contentType(MediaType.APPLICATION_JSON))
                .andExpect(MockMvcResultMatchers.status().isBadRequest());
    }
}
