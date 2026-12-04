package de.nemeses.spring.bpmn;

import java.util.Date;
import java.util.Optional;

import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import de.nemeses.spring.bpmn.repository.NoSuchProcessDefinitionException;
import de.nemeses.spring.bpmn.repository.ProcessDefinition;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;

/**
 * Registers new versions of process definitions, for all ways to deploy a BPMN document. A definition whose latest
 * version has the same MD5 hash is not registered again.
 */
@Component
public class ProcessDefinitionDeployer {

    private final ProcessDefinitionService service;
    private final ApplicationEventPublisher events;

    ProcessDefinitionDeployer(final ProcessDefinitionService service, final ApplicationEventPublisher events) {
        this.service = service;
        this.events = events;
    }

    /**
     * Registers a new version of a process definition, unless its latest version is unchanged, and publishes a
     * {@link ProcessDefinitionRegisteredEvent} for it, in one transaction.
     *
     * @param name the process definition name ({@link ProcessDefinitionRegistrar#processName})
     * @param bpmnXml the whole BPMN document
     * @return the registered version, empty if the latest version is unchanged
     */
    @Transactional
    public Optional<ProcessDefinition> deploy(final String name, final String bpmnXml) {
        final ProcessDefinition definition = new NewDefinition(name, bpmnXml);
        if (this.latest(name).filter(latest -> latest.md5Hash().equals(definition.md5Hash())).isPresent()) {
            LoggerFactory.getLogger(this.getClass()).debug("Process definition {} is unchanged", name);
            return Optional.empty();
        }
        this.service.register(definition);
        final ProcessDefinition registered = this.latest(name).orElseThrow();
        this.events.publishEvent(new ProcessDefinitionRegisteredEvent(registered));
        return Optional.of(registered);
    }

    private Optional<ProcessDefinition> latest(final String name) {
        try {
            return Optional.of(this.service.retrieveLatest(name));
        } catch (final NoSuchProcessDefinitionException e) {
            return Optional.empty();
        }
    }

    /**
     * A definition to register; the repository sets its creation date.
     *
     * @param name the process definition name
     * @param bpmnXml the whole BPMN document
     */
    private record NewDefinition(String name, String bpmnXml) implements ProcessDefinition {

        @Override
        public Date createdDate() {
            return null;
        }
    }
}
