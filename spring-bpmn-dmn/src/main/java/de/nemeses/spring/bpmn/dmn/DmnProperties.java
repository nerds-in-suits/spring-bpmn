package de.nemeses.spring.bpmn.dmn;

import java.util.Collection;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration properties of the DMN support.
 *
 * @param decisionDefinitionLocations resource patterns scanned on startup for DMN documents to register.
 */
@ConfigurationProperties(prefix = "spring.bpmn.dmn")
public record DmnProperties(
        @DefaultValue("classpath*:/decision-definitions/*.dmn") Collection<String> decisionDefinitionLocations) {
}
