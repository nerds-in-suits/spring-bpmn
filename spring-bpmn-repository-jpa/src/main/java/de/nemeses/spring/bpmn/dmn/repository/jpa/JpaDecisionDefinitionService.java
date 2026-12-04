package de.nemeses.spring.bpmn.dmn.repository.jpa;

import java.util.List;

import org.springframework.transaction.support.TransactionTemplate;

import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinition;
import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinitionService;
import de.nemeses.spring.bpmn.dmn.repository.NoSuchDecisionDefinitionException;
import jakarta.persistence.EntityManager;

/**
 * JPA backed {@link DecisionDefinitionService}. Every registration creates a new version; nothing is overwritten.
 */
public class JpaDecisionDefinitionService implements DecisionDefinitionService {

    private final EntityManager entityManager;
    private final TransactionTemplate transactionTemplate;

    JpaDecisionDefinitionService(final EntityManager entityManager, final TransactionTemplate transactionTemplate) {
        this.entityManager = entityManager;
        this.transactionTemplate = transactionTemplate;
    }

    @Override
    public void register(final DecisionDefinition definition) {
        final DecisionDefinitionEntity entity = new DecisionDefinitionEntity(definition.name(),
                definition.createdDate(), definition.dmnXml());
        this.transactionTemplate.executeWithoutResult(_ -> this.entityManager.persist(entity));
    }

    @Override
    public DecisionDefinition retrieveLatest(final String name) throws NoSuchDecisionDefinitionException {
        return this.retrieve(name, 1).stream()
            .findFirst()
            .orElseThrow(() -> new NoSuchDecisionDefinitionException(name));
    }

    @Override
    public List<DecisionDefinition> retrieveAll(final String name) {
        return this.retrieve(name, Integer.MAX_VALUE);
    }

    private List<DecisionDefinition> retrieve(final String name, final int maxResults) {
        final List<DecisionDefinitionEntity> result = this.transactionTemplate.execute(_ -> this.entityManager
                .createQuery("""
                        select d
                        from DecisionDefinitionEntity d
                        where d.decisionDefinitionName = :name
                        order by d.created desc, d.id desc
                        """, DecisionDefinitionEntity.class)
                .setParameter("name", name)
                .setMaxResults(maxResults)
                .getResultList());
        return result == null ? List.of() : List.copyOf(result);
    }
}
