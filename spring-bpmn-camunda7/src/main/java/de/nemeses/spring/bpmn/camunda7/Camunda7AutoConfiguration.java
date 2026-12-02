package de.nemeses.spring.bpmn.camunda7;

import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ResourceLoader;
import org.springframework.util.ClassUtils;
import org.springframework.web.method.HandlerTypePredicate;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import de.nemeses.spring.bpmn.ProcessDefinitionAutoConfiguration;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.rest.BpmnRestAutoConfiguration;
import de.nemeses.spring.bpmn.rest.BpmnRestProperties;

/**
 * Serves the Camunda 7 REST API (the {@code engine-rest} API of Camunda 7.24) in a servlet web application that has a
 * {@link ProcessEngineService}, below {@link Camunda7Properties#basePath()}.
 * <p>
 * The adapters implement the interfaces generated from the OpenAPI specification of Camunda 7.24 and translate the
 * requests into calls of the engine; every operation they do not implement answers {@code 501 Not Implemented}
 * ({@link Camunda7NotImplementedException}).
 * <p>
 * Like the REST API of {@code spring-bpmn-rest}, the endpoints are secured with Spring Security
 * ({@link Camunda7SecurityConfiguration}) by the {@code spring.bpmn.rest.security.*} properties: the application must
 * either have Spring Security on the classpath or opt out explicitly with
 * {@code spring.bpmn.rest.security.enabled=false}; otherwise this configuration fails the startup.
 */
@AutoConfiguration(after = { ProcessDefinitionAutoConfiguration.class, BpmnRestAutoConfiguration.class },
        afterName = "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnBean(ProcessEngineService.class)
@EnableConfigurationProperties({ Camunda7Properties.class, BpmnRestProperties.class })
@Import({ Camunda7ExceptionHandler.class, Camunda7SecurityConfiguration.class, DefinitionVersions.class,
    TypedVariables.class, DeploymentAdapter.class, EngineAdapter.class, NotImplementedAdapter.class,
    ProcessDefinitionAdapter.class, ProcessInstanceAdapter.class, TaskAdapter.class })
public class Camunda7AutoConfiguration implements WebMvcConfigurer {

    /** A class of Spring Security's web support, whose presence enables {@link Camunda7SecurityConfiguration}. */
    static final String SECURITY_CLASS = "org.springframework.security.web.SecurityFilterChain";

    private final Camunda7Properties properties;

    /**
     * @param properties the properties of this module
     * @param rest the properties of {@code spring-bpmn-rest}, which hold the security settings
     * @param resourceLoader the class loader of the application, to look for Spring Security
     * @throws IllegalStateException if security is enabled but Spring Security is not on the classpath
     */
    Camunda7AutoConfiguration(final Camunda7Properties properties, final BpmnRestProperties rest,
            final ResourceLoader resourceLoader) {
        this.properties = properties;
        if (!rest.security().enabled()) {
            LoggerFactory.getLogger(this.getClass()).warn("spring.bpmn.rest.security.enabled=false: the Camunda 7"
                    + " REST API below {} is not secured by spring-bpmn-camunda7", properties.basePath());
        } else if (!ClassUtils.isPresent(SECURITY_CLASS, resourceLoader.getClassLoader())) {
            throw new IllegalStateException("The Camunda 7 REST API below " + properties.basePath() + " must be"
                    + " secured, but Spring Security is not on the classpath: add spring-boot-starter-security, or set"
                    + " spring.bpmn.rest.security.enabled=false explicitly to run the API without security");
        }
    }

    /**
     * Prefixes the paths of the adapters of this package with the base path.
     */
    @Override
    public void configurePathMatch(final PathMatchConfigurer configurer) {
        configurer.addPathPrefix(this.properties.basePath(),
                HandlerTypePredicate.forBasePackageClass(Camunda7AutoConfiguration.class));
    }
}
