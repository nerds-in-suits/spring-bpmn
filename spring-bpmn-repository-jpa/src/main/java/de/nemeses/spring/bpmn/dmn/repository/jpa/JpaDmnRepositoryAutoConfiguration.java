package de.nemeses.spring.bpmn.dmn.repository.jpa;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinitionService;
import jakarta.persistence.EntityManagerFactory;

/**
 * Registers the JPA based {@link DecisionDefinitionService} and its entity if {@code spring-bpmn-dmn} is on the
 * classpath.
 */
@AutoConfiguration(after = HibernateJpaAutoConfiguration.class)
@AutoConfigurationPackage(basePackageClasses = DecisionDefinitionEntity.class)
@ConditionalOnClass(DecisionDefinitionService.class)
@ConditionalOnBean(EntityManagerFactory.class)
public class JpaDmnRepositoryAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(DecisionDefinitionService.class)
    JpaDecisionDefinitionService decisionDefinitionService(final EntityManagerFactory entityManagerFactory,
            final PlatformTransactionManager transactionManager) {
        return new JpaDecisionDefinitionService(
                SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory),
                new TransactionTemplate(transactionManager));
    }
}
