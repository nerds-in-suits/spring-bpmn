package de.nemeses.spring.bpmn;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;

import de.nemeses.spring.bpmn.repository.NoSuchProcessDefinitionException;
import de.nemeses.spring.bpmn.repository.ProcessDefinition;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;

/**
 * Keeps registered process definitions in memory, newest first, each with a later creation date than the one before.
 */
public class InMemoryProcessDefinitionService implements ProcessDefinitionService {

    private final List<ProcessDefinition> definitions = new ArrayList<>();

    /**
     * @return all registered versions, newest first
     */
    public List<ProcessDefinition> all() {
        return this.definitions;
    }

    @Override
    public void register(final ProcessDefinition definition) {
        final long now = System.currentTimeMillis();
        final long created = this.definitions.isEmpty() ? now
                : Math.max(now, this.definitions.getFirst().createdDate().getTime() + 1);
        this.definitions.addFirst(new Registered(definition.name(), new Date(created), definition.bpmnXml()));
    }

    @Override
    public ProcessDefinition retrieveLatest(final String name) throws NoSuchProcessDefinitionException {
        return this.definitions.stream().filter(d -> d.name().equals(name)).findFirst()
                .orElseThrow(() -> new NoSuchProcessDefinitionException(name));
    }

    @Override
    public Collection<ProcessDefinition> retrieveAll(final String name) {
        return this.definitions.stream().filter(d -> d.name().equals(name)).toList();
    }

    @Override
    public List<ProcessDefinition> retrieveLatestAll() {
        return this.definitions.stream().map(ProcessDefinition::name).distinct().sorted()
                .map(name -> this.definitions.stream().filter(d -> d.name().equals(name)).findFirst().orElseThrow())
                .toList();
    }

    /**
     * A registered version.
     *
     * @param name the process definition name
     * @param createdDate the creation date
     * @param bpmnXml the BPMN document
     */
    private record Registered(String name, Date createdDate, String bpmnXml) implements ProcessDefinition {
    }
}
