package de.nemeses.spring.bpmn.camunda7;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * The security filter chain of the Camunda 7 REST API, configured by the {@code spring.bpmn.rest.security.*}
 * properties: {@code 401} and {@code 403} problem details, the authority of each operation, authentication only for
 * the other endpoints, and deployment disabled by {@code spring.bpmn.rest.deployment-enabled}.
 */
@SpringBootTest(classes = { TestEngineConfiguration.class, Camunda7SecurityTest.Users.class }, properties = {
    "spring.bpmn.rest.security.authority.read-definitions=BPMN_READ",
    "spring.bpmn.rest.security.authority.read-instances=BPMN_READ",
    "spring.bpmn.rest.security.authority.deploy=BPMN_DEPLOY",
    "spring.bpmn.rest.security.authority.start-instance=BPMN_START",
    "spring.bpmn.rest.security.authority.update-variables=BPMN_VARIABLES",
    "spring.bpmn.rest.security.authority.complete-user-task=BPMN_COMPLETE" })
class Camunda7SecurityTest {

    private static final String BASE = "/engine-rest";

    private static final String DEFINITIONS = BASE + "/process-definition";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private TestProcesses processes;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        this.mvc = MockMvcBuilders.webAppContextSetup(this.context).apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    private static RequestPostProcessor user(final String name) {
        return SecurityMockMvcRequestPostProcessors.httpBasic(name, name);
    }

    @Test
    void testUnauthenticatedIsUnauthorized() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.get(DEFINITIONS))
                .andExpect(MockMvcResultMatchers.status().isUnauthorized())
                .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(MockMvcResultMatchers.jsonPath("$.status").value(401))
                .andExpect(MockMvcResultMatchers.header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/job"))
                .andExpect(MockMvcResultMatchers.status().isUnauthorized());
    }

    @Test
    void testMissingAuthorityIsForbidden() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.get(DEFINITIONS).with(Camunda7SecurityTest.user("nobody")))
                .andExpect(MockMvcResultMatchers.status().isForbidden())
                .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(MockMvcResultMatchers.jsonPath("$.status").value(403));
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/task").param("processInstanceId",
                UUID.randomUUID().toString()).with(Camunda7SecurityTest.user("nobody")))
                .andExpect(MockMvcResultMatchers.status().isForbidden());
        this.mvc.perform(MockMvcRequestBuilders.post(DEFINITIONS + "/key/order/start")
                .contentType(MediaType.APPLICATION_JSON).content("{}").with(Camunda7SecurityTest.user("viewer")))
                .andExpect(MockMvcResultMatchers.status().isForbidden());
        this.mvc.perform(MockMvcRequestBuilders.put(BASE + "/process-instance/" + UUID.randomUUID()
                + "/variables/amount").contentType(MediaType.APPLICATION_JSON).content("{\"value\": 1}")
                .with(Camunda7SecurityTest.user("viewer")))
                .andExpect(MockMvcResultMatchers.status().isForbidden());
        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/task/" + UUID.randomUUID() + "/complete")
                .contentType(MediaType.APPLICATION_JSON).content("{}").with(Camunda7SecurityTest.user("viewer")))
                .andExpect(MockMvcResultMatchers.status().isForbidden());
        this.mvc.perform(MockMvcRequestBuilders.multipart(BASE + "/deployment/create")
                .file(DeploymentAdapterTest.file("order.bpmn", TestProcesses.order("order")))
                .with(Camunda7SecurityTest.user("viewer")))
                .andExpect(MockMvcResultMatchers.status().isForbidden());
    }

    @Test
    void testAuthorities() throws Exception {
        final String name = this.processes.register("order", TestProcesses::order);
        final UUID instance = this.processes.waiting(name, Map.of()).id();
        final UUID task = this.processes.userTasks(instance, 1).getFirst().id();

        this.mvc.perform(MockMvcRequestBuilders.get(DEFINITIONS).with(Camunda7SecurityTest.user("viewer")))
                .andExpect(MockMvcResultMatchers.status().isOk());
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/task").param("processInstanceId", instance.toString())
                .with(Camunda7SecurityTest.user("viewer")))
                .andExpect(MockMvcResultMatchers.status().isOk());
        this.mvc.perform(MockMvcRequestBuilders.post(DEFINITIONS + "/key/" + name + "/start")
                .contentType(MediaType.APPLICATION_JSON).content("{}").with(Camunda7SecurityTest.user("admin")))
                .andExpect(MockMvcResultMatchers.status().isOk());
        this.mvc.perform(MockMvcRequestBuilders.put(BASE + "/process-instance/" + instance + "/variables/amount")
                .contentType(MediaType.APPLICATION_JSON).content("{\"value\": 1}")
                .with(Camunda7SecurityTest.user("admin")))
                .andExpect(MockMvcResultMatchers.status().isNoContent());
        this.mvc.perform(MockMvcRequestBuilders.post(BASE + "/task/" + task + "/complete")
                .contentType(MediaType.APPLICATION_JSON).content("{}").with(Camunda7SecurityTest.user("admin")))
                .andExpect(MockMvcResultMatchers.status().isNoContent());
    }

    @Test
    void testOtherEndpointsNeedAuthenticationOnly() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/job").with(Camunda7SecurityTest.user("nobody")))
                .andExpect(MockMvcResultMatchers.status().isNotImplemented());
        this.mvc.perform(MockMvcRequestBuilders.get(BASE + "/version").with(Camunda7SecurityTest.user("nobody")))
                .andExpect(MockMvcResultMatchers.status().isOk());
    }

    @Test
    void testDeploymentDisabledIsForbidden() throws Exception {
        this.mvc.perform(MockMvcRequestBuilders.multipart(BASE + "/deployment/create")
                .file(DeploymentAdapterTest.file("order.bpmn", TestProcesses.order(TestProcesses.uniqueName("order"))))
                .with(Camunda7SecurityTest.user("admin")))
                .andExpect(MockMvcResultMatchers.status().isForbidden())
                .andExpect(MockMvcResultMatchers.jsonPath("$.detail")
                        .value("Deployment is disabled (spring.bpmn.rest.deployment-enabled)."));
    }

    /**
     * Users with a password equal to their name: {@code admin} with all authorities, {@code viewer} with
     * {@code BPMN_READ} and {@code nobody} without authorities.
     */
    @Configuration(proxyBeanMethods = false)
    static class Users {

        @Bean
        UserDetailsService userDetailsService() {
            return new InMemoryUserDetailsManager(
                    User.withUsername("admin").password("{noop}admin").authorities("BPMN_READ", "BPMN_DEPLOY",
                            "BPMN_START", "BPMN_VARIABLES", "BPMN_COMPLETE").build(),
                    User.withUsername("viewer").password("{noop}viewer").authorities("BPMN_READ").build(),
                    User.withUsername("nobody").password("{noop}nobody").authorities(new String[0]).build());
        }
    }
}
