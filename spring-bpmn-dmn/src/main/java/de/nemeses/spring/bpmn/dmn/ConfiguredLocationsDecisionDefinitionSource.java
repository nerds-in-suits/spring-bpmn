package de.nemeses.spring.bpmn.dmn;

import java.io.IOException;
import java.util.Arrays;
import java.util.stream.Stream;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;

/**
 * Resolves the resource patterns configured by {@code spring.bpmn.dmn.decision-definition-locations}.
 */
class ConfiguredLocationsDecisionDefinitionSource implements DecisionDefinitionSource {

    private final ResourcePatternResolver resolver;
    private final DmnProperties properties;

    ConfiguredLocationsDecisionDefinitionSource(final ResourcePatternResolver resolver,
            final DmnProperties properties) {
        this.resolver = resolver;
        this.properties = properties;
    }

    @Override
    public Stream<Resource> resources() {
        return this.properties.decisionDefinitionLocations().stream().flatMap(this::retrieveResourcesOf);
    }

    private Stream<Resource> retrieveResourcesOf(final String location) {
        try {
            return Arrays.stream(this.resolver.getResources(location));
        } catch (final IOException e) {
            throw new IllegalStateException("Failed to retrieve resources from '" + location + "'.", e);
        }
    }
}
