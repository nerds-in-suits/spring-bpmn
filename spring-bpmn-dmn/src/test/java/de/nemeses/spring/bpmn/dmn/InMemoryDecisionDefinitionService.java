package de.nemeses.spring.bpmn.dmn;

import java.util.ArrayList;
import java.util.List;

import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinition;
import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinitionService;
import de.nemeses.spring.bpmn.dmn.repository.NoSuchDecisionDefinitionException;

/**
 * Keeps the registered definitions in memory.
 */
public class InMemoryDecisionDefinitionService implements DecisionDefinitionService {

    private final List<DecisionDefinition> all = new ArrayList<>();

    @Override
    public void register(final DecisionDefinition definition) {
        this.all.addFirst(definition);
    }

    @Override
    public DecisionDefinition retrieveLatest(final String name) throws NoSuchDecisionDefinitionException {
        return this.retrieveAll(name).stream().findFirst()
                .orElseThrow(() -> new NoSuchDecisionDefinitionException(name));
    }

    @Override
    public List<DecisionDefinition> retrieveAll(final String name) {
        return this.all.stream().filter(definition -> definition.name().equals(name)).toList();
    }
}
