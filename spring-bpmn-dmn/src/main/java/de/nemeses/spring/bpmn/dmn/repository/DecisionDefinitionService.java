package de.nemeses.spring.bpmn.dmn.repository;

import java.util.List;

/**
 * Service to manage {@link DecisionDefinition}s.
 */
public interface DecisionDefinitionService {

    /**
     * Stores the definition as a new version.
     *
     * @param definition the definition; a missing creation date is set to the current time
     */
    void register(DecisionDefinition definition);

    /**
     * @param name the name of the decision
     * @return the newest version of the definition
     * @throws NoSuchDecisionDefinitionException if no definition with that name exists
     */
    DecisionDefinition retrieveLatest(String name) throws NoSuchDecisionDefinitionException;

    /**
     * @param name the name of the decision
     * @return all versions of the definition, newest first; empty if none exists
     */
    List<DecisionDefinition> retrieveAll(String name);
}
