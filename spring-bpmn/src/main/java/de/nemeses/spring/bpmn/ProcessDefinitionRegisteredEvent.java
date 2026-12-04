package de.nemeses.spring.bpmn;

import de.nemeses.spring.bpmn.repository.ProcessDefinition;

/**
 * Application event published by the {@link ProcessDefinitionDeployer} for every new version of a process definition,
 * in the transaction that registers it; an exception of a listener rolls the registration back.
 *
 * @param definition the registered version, with its creation date
 */
public record ProcessDefinitionRegisteredEvent(ProcessDefinition definition) {
}
