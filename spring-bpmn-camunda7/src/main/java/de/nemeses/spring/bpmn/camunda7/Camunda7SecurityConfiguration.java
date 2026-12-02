package de.nemeses.spring.bpmn.camunda7;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.util.StringUtils;

import de.nemeses.spring.bpmn.rest.BpmnRestHttpSecurityCustomizer;
import de.nemeses.spring.bpmn.rest.BpmnRestMdcUserFilter;
import de.nemeses.spring.bpmn.rest.BpmnRestProperties;
import de.nemeses.spring.bpmn.rest.BpmnRestSecurityProblems;

/**
 * Secures the Camunda 7 REST API with the security filter chain {@code camunda7SecurityFilterChain} for
 * {@code <spring.bpmn.camunda7.base-path>/**}, if Spring Security is on the classpath and
 * {@code spring.bpmn.rest.security.enabled} is not {@code false}; built like the chain of {@code spring-bpmn-rest}
 * from the same {@code spring.bpmn.rest.security.*} properties.
 * <ul>
 * <li>Authentication: the security context of the HTTP session, HTTP Basic unless
 * {@code spring.bpmn.rest.security.http-basic=false}, and whatever the {@link BpmnRestHttpSecurityCustomizer} beans
 * add.</li>
 * <li>Authorization by the authorities of {@link BpmnRestProperties.Authority}: {@code read-definitions} for
 * {@code GET /process-definition/**} and {@code GET /deployment/**}, {@code deploy} for
 * {@code POST /deployment/create}, {@code read-instances} for {@code GET /process-instance/**} and
 * {@code GET /task/**}, {@code start-instance} for {@code POST /process-definition/{id}/start} and its variants by
 * key, {@code update-variables} for {@code POST}, {@code PUT} and {@code DELETE} of
 * {@code /process-instance/{id}/variables/**}, and {@code complete-user-task} for {@code POST /task/{id}/complete}; an
 * empty authority means any authenticated user. All other endpoints, including those answering
 * {@code 501 Not Implemented}, require an authenticated user.</li>
 * <li>Rejected requests get {@code 401} or {@code 403} problem details ({@link BpmnRestSecurityProblems}), CSRF
 * protection uses the cookie {@code XSRF-TOKEN} except for requests with an {@code Authorization} header, and the
 * authenticated user is in the logging MDC ({@link BpmnRestMdcUserFilter}).</li>
 * </ul>
 * The chain is ordered before the application's unordered chains and Spring Boot's default chain. An application
 * replaces it with its own bean named {@code camunda7SecurityFilterChain}.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = Camunda7AutoConfiguration.SECURITY_CLASS)
@ConditionalOnBooleanProperty(name = "spring.bpmn.rest.security.enabled", matchIfMissing = true)
class Camunda7SecurityConfiguration {

    /** The name of the security filter chain bean of the Camunda 7 REST API. */
    static final String CHAIN = "camunda7SecurityFilterChain";

    /** The order of the chain: before the application's chains, which are mostly unordered. */
    static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 101;

    private static final String VARIABLES = "/process-instance/*/variables/**";

    /**
     * @param httpSecurity the builder of Spring Security's web support
     * @param camunda7 the properties of this module, for the base path
     * @param properties the properties of {@code spring-bpmn-rest}, for the security settings
     * @param customizers the customizers to apply
     * @return the security filter chain of the Camunda 7 REST API
     * @throws IllegalStateException if Spring Security's web support is not enabled or the chain cannot be built
     */
    @Bean(CHAIN)
    @ConditionalOnMissingBean(name = CHAIN)
    @Order(ORDER)
    @SuppressWarnings({"checkstyle:IllegalCatch", "PMD.AvoidCatchingGenericException"}) // build() throws Exception
    SecurityFilterChain camunda7SecurityFilterChain(final ObjectProvider<HttpSecurity> httpSecurity,
            final Camunda7Properties camunda7, final BpmnRestProperties properties,
            final ObjectProvider<BpmnRestHttpSecurityCustomizer> customizers) {
        final HttpSecurity http = httpSecurity.getIfAvailable();
        if (http == null) {
            throw new IllegalStateException("The Camunda 7 REST API must be secured, but Spring Security's web"
                    + " support is not enabled (no HttpSecurity bean): enable it, e.g. with @EnableWebSecurity, or set"
                    + " spring.bpmn.rest.security.enabled=false explicitly to run the API without security");
        }
        try {
            return Camunda7SecurityConfiguration.configure(http, camunda7.basePath(), properties, customizers).build();
        } catch (final Exception e) {
            throw new IllegalStateException("Cannot build the security filter chain of the Camunda 7 REST API", e);
        }
    }

    /**
     * Configures the chain from the properties and applies the customizers.
     */
    private static HttpSecurity configure(final HttpSecurity http, final String base,
            final BpmnRestProperties properties, final ObjectProvider<BpmnRestHttpSecurityCustomizer> customizers) {
        final BpmnRestProperties.Authority authority = properties.security().authority();
        final BpmnRestSecurityProblems problems = new BpmnRestSecurityProblems();
        http.securityMatcher(base + "/**")
                .authorizeHttpRequests(requests -> {
                    Camunda7SecurityConfiguration.require(requests.requestMatchers(HttpMethod.GET,
                            base + "/process-definition/**", base + "/deployment/**"), authority.readDefinitions());
                    Camunda7SecurityConfiguration.require(requests.requestMatchers(HttpMethod.POST,
                            base + "/deployment/create"), authority.deploy());
                    Camunda7SecurityConfiguration.require(requests.requestMatchers(HttpMethod.GET,
                            base + "/process-instance/**", base + "/task/**"), authority.readInstances());
                    Camunda7SecurityConfiguration.require(requests.requestMatchers(HttpMethod.POST,
                            base + "/process-definition/*/start", base + "/process-definition/key/*/start",
                            base + "/process-definition/key/*/tenant-id/*/start"), authority.startInstance());
                    Camunda7SecurityConfiguration.require(requests.requestMatchers(HttpMethod.POST,
                            base + VARIABLES), authority.updateVariables());
                    Camunda7SecurityConfiguration.require(requests.requestMatchers(HttpMethod.PUT,
                            base + VARIABLES), authority.updateVariables());
                    Camunda7SecurityConfiguration.require(requests.requestMatchers(HttpMethod.DELETE,
                            base + VARIABLES), authority.updateVariables());
                    Camunda7SecurityConfiguration.require(requests.requestMatchers(HttpMethod.POST,
                            base + "/task/*/complete"), authority.completeUserTask());
                    requests.anyRequest().authenticated();
                })
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems))
                .requestCache(cache -> cache.disable())
                .csrf(csrf -> csrf.spa()
                        .ignoringRequestMatchers(request -> request.getHeader(HttpHeaders.AUTHORIZATION) != null))
                .addFilterBefore(new BpmnRestMdcUserFilter(), AuthorizationFilter.class);
        if (properties.security().httpBasic()) {
            http.httpBasic(basic -> basic.authenticationEntryPoint(problems));
        }
        for (final BpmnRestHttpSecurityCustomizer customizer : customizers.orderedStream().toList()) {
            customizer.customize(http);
        }
        return http;
    }

    /**
     * Requires the authority for the requests, or only authentication if it is empty.
     */
    private static void require(final AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizedUrl requests,
            final String authority) {
        if (StringUtils.hasText(authority)) {
            requests.hasAuthority(authority);
        } else {
            requests.authenticated();
        }
    }
}
