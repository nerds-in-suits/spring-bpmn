package de.nemeses.spring.bpmn.repository.jpa;

import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import de.nemeses.spring.bpmn.repository.DefinitionNodes;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.NoSuchProcessStepException;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepPage;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import de.nemeses.spring.bpmn.repository.ProcessStepSort;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;

/**
 * JPA backed {@link ProcessStepRepository} (table {@code spring_bpmn_process_step}). Pending steps are always queried
 * from the database, so steps completed by other, committed transactions are not returned. Imported by
 * {@link JpaBpmnRepositoryAutoConfiguration}.
 */
@Component
@ConditionalOnMissingBean(ProcessStepRepository.class)
public class JpaProcessStepRepository implements ProcessStepRepository {

    /** Query parameter of the process instance id. */
    private static final String INSTANCE_ID = "instanceId";

    private final EntityManager entityManager;

    JpaProcessStepRepository(final EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /**
     * Overridden only to be transactional (the inherited default method is not proxied).
     */
    @Override
    @Transactional
    public ProcessStep create(final UUID instanceId, final String nodeId, final String incomingFlowId,
            final UUID parentStepId) throws NoSuchProcessInstanceException {
        return this.create(instanceId, nodeId, incomingFlowId, parentStepId, null, null);
    }

    @Override
    @Transactional
    public ProcessStep create(final UUID instanceId, final String nodeId, final String incomingFlowId,
            final UUID parentStepId, final Integer loopCounter, final Object loopItem)
            throws NoSuchProcessInstanceException {
        final ProcessInstanceEntity instance = this.entityManager.find(ProcessInstanceEntity.class, instanceId);
        if (instance == null) {
            throw new NoSuchProcessInstanceException(instanceId);
        }
        final ProcessStepEntity entity = new ProcessStepEntity(UUID.randomUUID(), instance, nodeId, incomingFlowId,
                parentStepId, new Date());
        entity.loop(loopCounter, loopItem);
        this.entityManager.persist(entity);
        return entity;
    }

    @Override
    @Transactional(readOnly = true)
    public ProcessStep retrieve(final UUID id) throws NoSuchProcessStepException {
        return this.entity(id);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProcessStep> pending(final UUID instanceId, final String nodeId) {
        return List.copyOf(this.entityManager.createQuery("select s from ProcessStepEntity s"
                + " where s.instanceId = :instanceId and s.node = :nodeId and s.end is null order by s.start",
                ProcessStepEntity.class)
                .setParameter(JpaProcessStepRepository.INSTANCE_ID, instanceId)
                .setParameter("nodeId", nodeId)
                .getResultList());
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProcessStep> pending(final UUID instanceId) {
        return List.copyOf(this.entityManager.createQuery("select s from ProcessStepEntity s"
                + " where s.instanceId = :instanceId and s.end is null order by s.start", ProcessStepEntity.class)
                .setParameter(JpaProcessStepRepository.INSTANCE_ID, instanceId)
                .getResultList());
    }

    @Override
    @Transactional(readOnly = true)
    public Collection<ProcessStep> children(final UUID parentStepId) {
        return List.copyOf(this.entityManager.createQuery("select s from ProcessStepEntity s"
                + " where s.parentStep = :parentStepId order by s.start", ProcessStepEntity.class)
                .setParameter("parentStepId", parentStepId)
                .getResultList());
    }

    @Override
    @Transactional(readOnly = true)
    public long countPending(final UUID instanceId) {
        return this.entityManager.createQuery("select count(s) from ProcessStepEntity s"
                + " where s.instanceId = :instanceId and s.end is null", Long.class)
                .setParameter(JpaProcessStepRepository.INSTANCE_ID, instanceId)
                .getSingleResult();
    }

    /**
     * Runs one criteria query for the page and one for the total count ({@link PendingStepCriteria}), matching the
     * definition versions by the id of their {@link ProcessDefinitionEntity}.
     *
     * @param nodes definition versions retrieved from the {@link JpaProcessDefinitionService}
     * @throws IllegalArgumentException if a definition is not stored by the {@link JpaProcessDefinitionService}
     */
    @Override
    @Transactional(readOnly = true)
    public ProcessStepPage queryPending(final Collection<DefinitionNodes> nodes, final ProcessStepSort sort,
            final boolean ascending, final int offset, final int limit) {
        final Map<UUID, Collection<String>> byDefinition = new HashMap<>();
        for (final DefinitionNodes entry : nodes) {
            if (!(entry.definition() instanceof final ProcessDefinitionEntity definition)
                    || definition.getId() == null) {
                throw new IllegalArgumentException("Process definition '" + entry.definition().name()
                        + "' is not stored in the JPA repository.");
            }
            byDefinition.merge(definition.getId(), entry.nodeIds(),
                    (a, b) -> Stream.concat(a.stream(), b.stream()).toList());
        }
        if (byDefinition.isEmpty()) {
            return new ProcessStepPage(List.of(), 0);
        }
        final CriteriaBuilder builder = this.entityManager.getCriteriaBuilder();
        final List<ProcessStepEntity> items = this.entityManager
                .createQuery(PendingStepCriteria.items(builder, byDefinition, sort, ascending))
                .setFirstResult(offset)
                .setMaxResults(limit)
                .getResultList();
        final long total = this.entityManager
                .createQuery(PendingStepCriteria.total(builder, byDefinition))
                .getSingleResult();
        return new ProcessStepPage(List.copyOf(items), total);
    }

    @Override
    @Transactional(rollbackFor = NoSuchProcessStepException.class)
    public void complete(final Collection<UUID> ids, final Date endDate) throws NoSuchProcessStepException {
        for (final UUID id : ids) {
            this.entity(id).endDate(endDate);
        }
    }

    @Override
    @Transactional(rollbackFor = NoSuchProcessStepException.class)
    public void join(final Collection<UUID> ids, final Date joinDate) throws NoSuchProcessStepException {
        for (final UUID id : ids) {
            this.entity(id).joinDate(joinDate);
        }
    }

    @Override
    @Transactional(rollbackFor = NoSuchProcessStepException.class)
    public void updateLoop(final UUID id, final Integer loopCounter, final Object loopItem)
            throws NoSuchProcessStepException {
        this.entity(id).loop(loopCounter, loopItem);
    }

    @Override
    @Transactional(rollbackFor = NoSuchProcessStepException.class)
    public void fail(final UUID id, final Date errorDate, final String errorMessage, final String errorStackTrace)
            throws NoSuchProcessStepException {
        this.entity(id).fail(errorDate, errorMessage, errorStackTrace);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProcessStep> steps(final UUID instanceId) {
        return List.copyOf(this.entityManager.createQuery("select s from ProcessStepEntity s"
                + " where s.instanceId = :instanceId order by s.start", ProcessStepEntity.class)
                .setParameter(JpaProcessStepRepository.INSTANCE_ID, instanceId)
                .getResultList());
    }

    private ProcessStepEntity entity(final UUID id) throws NoSuchProcessStepException {
        final ProcessStepEntity entity = this.entityManager.find(ProcessStepEntity.class, id);
        if (entity == null) {
            throw new NoSuchProcessStepException(id);
        }
        return entity;
    }
}
