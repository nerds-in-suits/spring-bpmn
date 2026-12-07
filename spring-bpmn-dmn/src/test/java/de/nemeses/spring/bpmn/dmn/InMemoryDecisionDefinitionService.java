package de.nemeses.spring.bpmn.dmn;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinition;
import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinitionService;
import de.nemeses.spring.bpmn.dmn.repository.NoSuchDecisionDefinitionException;

/**
 * Keeps the registered definitions in memory, grouped by decision name, each group newest first.
 */
public class InMemoryDecisionDefinitionService implements DecisionDefinitionService {

    /**
     * The versions of each decision by its name; a list because the versions are kept newest first.
     */
    private final Map<String, List<DecisionDefinition>> byName = new HashMap<>();

    @Override
    public void register(final DecisionDefinition definition) {
        this.byName.computeIfAbsent(definition.name(), name -> new ArrayList<>()).addFirst(definition);
    }

    @Override
    public DecisionDefinition retrieveLatest(final String name) throws NoSuchDecisionDefinitionException {
        return this.byName.getOrDefault(name, List.of()).stream().findFirst()
                .orElseThrow(() -> new NoSuchDecisionDefinitionException(name));
    }

    @Override
    public List<DecisionDefinition> retrieveAll(final String name) {
        return Collections.unmodifiableList(this.byName.getOrDefault(name, List.of()));
    }
}
