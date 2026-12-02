package de.nemeses.spring.bpmn.camunda7;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration properties of the Camunda 7 REST API ({@code spring.bpmn.camunda7.*}).
 * <p>
 * Security and deployment are configured by the {@code spring.bpmn.rest.*} properties of {@code spring-bpmn-rest}
 * ({@link de.nemeses.spring.bpmn.rest.BpmnRestProperties}), which also apply to the Camunda endpoints.
 *
 * @param basePath path prefix of all endpoints ({@code spring.bpmn.camunda7.base-path}); must start with {@code /};
 *            Camunda's default is {@code /engine-rest}.
 * @param engineName the name of the process engine answered by {@code GET /engine}
 *            ({@code spring.bpmn.camunda7.engine-name}); not empty.
 */
@ConfigurationProperties(prefix = "spring.bpmn.camunda7")
public record Camunda7Properties(
        @DefaultValue("/engine-rest") String basePath,
        @DefaultValue("default") String engineName) {

    /**
     * Validates the properties.
     */
    public Camunda7Properties {
        if (basePath == null || !basePath.startsWith("/")) {
            throw new IllegalArgumentException("spring.bpmn.camunda7.base-path must start with '/': " + basePath);
        }
        if (engineName == null || engineName.isBlank()) {
            throw new IllegalArgumentException("spring.bpmn.camunda7.engine-name must not be empty");
        }
    }
}
