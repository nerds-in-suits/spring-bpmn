package de.nemeses.spring.bpmn.dmn;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Date;

import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.Resource;

import de.nemeses.spring.bpmn.dmn.model.dmn16.Decision;
import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinition;
import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinitionService;
import de.nemeses.spring.bpmn.dmn.repository.NoSuchDecisionDefinitionException;
import jakarta.xml.bind.JAXBElement;

/**
 * Registers the DMN documents of all {@link DecisionDefinitionSource}s on startup. Each decision of a document is
 * registered separately under its {@code name}; the whole document is stored as XML. A decision is skipped if the
 * latest registered version has the same MD5 hash. Its FEEL expressions are converted to SpEL when it is parsed
 * ({@link de.nemeses.spring.bpmn.dmn.feel.FeelDmnPreProcessor}), so invalid or unsupported FEEL fails here; other
 * expressions are not checked until it is evaluated.
 */
public class DecisionDefinitionRegistrar implements ApplicationRunner {

    private final DmnParser parser;
    private final DecisionDefinitionService service;
    private final Collection<DecisionDefinitionSource> sources;

    DecisionDefinitionRegistrar(final DmnParser parser, final DecisionDefinitionService service,
            final Collection<DecisionDefinitionSource> sources) {
        this.parser = parser;
        this.service = service;
        this.sources = sources;
    }

    /**
     * @throws IllegalStateException if a resource cannot be read or is not a valid DMN document
     */
    @Override
    public void run(final ApplicationArguments args) {
        this.sources.stream()
            .flatMap(DecisionDefinitionSource::resources)
            .distinct()
            .forEach(this::register);
    }

    private void register(final Resource resource) {
        try {
            final byte[] content = resource.getContentAsByteArray();
            final String xml = new String(content, StandardCharsets.UTF_8);
            this.parser.parse(new ByteArrayInputStream(content)).getDrgElement().stream()
                .map(JAXBElement::getValue)
                .filter(Decision.class::isInstance)
                .forEach(decision -> this.register(new NewDefinition(decision.getName(), null, xml), resource));
        } catch (IOException | DmnParseException e) {
            throw new IllegalStateException("Failed to register decision definition resource '" + resource + "'.", e);
        }
    }

    private void register(final DecisionDefinition definition, final Resource resource) {
        try {
            if (this.service.retrieveLatest(definition.name()).md5Hash().equals(definition.md5Hash())) {
                LoggerFactory.getLogger(this.getClass()).debug("Decision definition {} from {} is unchanged",
                        definition.name(), resource);
                return;
            }
        } catch (final NoSuchDecisionDefinitionException e) {
            LoggerFactory.getLogger(this.getClass()).debug("Decision definition {} is new", definition.name());
        }
        this.service.register(definition);
        LoggerFactory.getLogger(this.getClass()).info("Registered decision definition {} from {}", definition.name(),
                resource);
    }

    /**
     * A definition to register.
     *
     * @param name the name of the decision
     * @param createdDate {@code null}, set by the {@link DecisionDefinitionService}
     * @param dmnXml the document
     */
    private record NewDefinition(String name, Date createdDate, String dmnXml) implements DecisionDefinition {
    }
}
