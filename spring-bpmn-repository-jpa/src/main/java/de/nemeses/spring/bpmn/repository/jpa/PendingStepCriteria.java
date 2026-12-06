package de.nemeses.spring.bpmn.repository.jpa;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import de.nemeses.spring.bpmn.repository.ProcessStepSort;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

/**
 * Criteria queries of {@link ProcessStepRepository#queryPending}: both the page and the total count use the same
 * filter, a pending step of a running instance at one of the node ids of its definition version.
 */
final class PendingStepCriteria {

    private static final String DEFINITION = "definition";

    private PendingStepCriteria() {
        // static helpers only
    }

    /**
     * Steps with the same sort value are ordered by start date, then by id, in the same direction.
     *
     * @param builder the criteria builder of the entity manager
     * @param nodes the node ids by the id of their {@link ProcessDefinitionEntity}, not empty
     * @param sort the sort order
     * @param ascending the sort direction
     * @return the query of the matching steps in the requested order
     */
    static CriteriaQuery<ProcessStepEntity> items(final CriteriaBuilder builder,
            final Map<UUID, Collection<String>> nodes, final ProcessStepSort sort, final boolean ascending) {
        final CriteriaQuery<ProcessStepEntity> query = builder.createQuery(ProcessStepEntity.class);
        final Root<ProcessStepEntity> step = query.from(ProcessStepEntity.class);
        final Join<ProcessStepEntity, ProcessInstanceEntity> instance = step.join("instance");
        final Order byStart = PendingStepCriteria.order(builder, step.get("start"), ascending);
        final Order byId = PendingStepCriteria.order(builder, step.get("uuid"), ascending);
        query.select(step).where(PendingStepCriteria.filter(builder, step, instance, nodes));
        if (sort == ProcessStepSort.PROCESS_DEFINITION) {
            return query.orderBy(PendingStepCriteria.order(builder,
                    instance.get(DEFINITION).get("processDefinitionName"), ascending), byStart, byId);
        }
        if (sort == ProcessStepSort.NODE_ID) {
            return query.orderBy(PendingStepCriteria.order(builder, step.get("node"), ascending), byStart, byId);
        }
        return query.orderBy(byStart, byId);
    }

    /**
     * @param builder the criteria builder of the entity manager
     * @param nodes the node ids by the id of their {@link ProcessDefinitionEntity}, not empty
     * @return the query of the number of matching steps
     */
    static CriteriaQuery<Long> total(final CriteriaBuilder builder, final Map<UUID, Collection<String>> nodes) {
        final CriteriaQuery<Long> query = builder.createQuery(Long.class);
        final Root<ProcessStepEntity> step = query.from(ProcessStepEntity.class);
        final Join<ProcessStepEntity, ProcessInstanceEntity> instance = step.join("instance");
        return query.select(builder.count(step))
                .where(PendingStepCriteria.filter(builder, step, instance, nodes));
    }

    private static Predicate filter(final CriteriaBuilder builder, final Root<ProcessStepEntity> step,
            final Join<ProcessStepEntity, ProcessInstanceEntity> instance, final Map<UUID, Collection<String>> nodes) {
        final Path<UUID> definitionId = instance.get(DEFINITION).get("id");
        final Path<String> node = step.get("node");
        final Predicate[] matches = nodes.entrySet().stream()
                .map(entry -> builder.and(builder.equal(definitionId, entry.getKey()), node.in(entry.getValue())))
                .toArray(Predicate[]::new);
        return builder.and(builder.isNull(step.get("end")), builder.isNull(instance.get("end")),
                builder.or(matches));
    }

    private static Order order(final CriteriaBuilder builder, final Path<?> path, final boolean ascending) {
        return ascending ? builder.asc(path) : builder.desc(path);
    }
}
