package de.nemeses.spring.bpmn.repository;

import java.util.Collection;
import java.util.Set;

/**
 * A filter of {@link ProcessStepRepository#queryPending}: the flow nodes of one process definition version whose
 * steps are wanted. The node ids are given per version, because a node id may stand for different elements in
 * different versions.
 *
 * @param definition a process definition version, as retrieved from the {@link ProcessDefinitionService}
 * @param nodeIds the ids of the flow nodes, not empty
 */
public record DefinitionNodes(ProcessDefinition definition, Collection<String> nodeIds) {

    /**
     * Copies the node ids.
     */
    public DefinitionNodes {
        nodeIds = Set.copyOf(nodeIds);
    }
}
