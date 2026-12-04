package de.nemeses.spring.bpmn.dmn.repository.jpa;

import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinition;
import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinitionService;
import de.nemeses.spring.bpmn.dmn.repository.NoSuchDecisionDefinitionException;
import de.nemeses.spring.bpmn.repository.jpa.JpaBpmnRepositoryAutoConfiguration;
import jakarta.persistence.EntityManagerFactory;

/**
 *
 */
@SpringBootTest(classes = JpaDecisionDefinitionServiceTest.TestConfig.class,
        properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class JpaDecisionDefinitionServiceTest {

    @Autowired
    private DecisionDefinitionService service;

    @Test
    void testRegisterAndRetrieve() throws NoSuchDecisionDefinitionException {
        this.service.register(new DecisionDefinitionEntity("risk", new Date(1000), "<v1/>"));
        this.service.register(new DecisionDefinitionEntity("risk", new Date(3000), "<v3/>"));
        this.service.register(new DecisionDefinitionEntity("risk", new Date(2000), "<v2/>"));
        this.service.register(new DecisionDefinitionEntity("other", null, "<o/>"));

        Assertions.assertEquals("<v3/>", this.service.retrieveLatest("risk").dmnXml());
        Assertions.assertEquals(List.of("<v3/>", "<v2/>", "<v1/>"),
                this.service.retrieveAll("risk").stream().map(DecisionDefinition::dmnXml).toList());
        Assertions.assertNotNull(this.service.retrieveLatest("other").createdDate());
    }

    @Test
    void testUnknown() {
        Assertions.assertThrows(NoSuchDecisionDefinitionException.class,
                () -> this.service.retrieveLatest("missing"));
        Assertions.assertTrue(this.service.retrieveAll("missing").isEmpty());
    }

    @Test
    void testEntityNotLoadedWithoutDmnModule() {
        new ApplicationContextRunner()
            .withClassLoader(new FilteredClassLoader(DecisionDefinitionService.class))
            .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                    HibernateJpaAutoConfiguration.class, JpaBpmnRepositoryAutoConfiguration.class,
                    JpaDmnRepositoryAutoConfiguration.class))
            .run(context -> {
                Assertions.assertNull(context.getStartupFailure());
                Assertions.assertTrue(context.getBean(EntityManagerFactory.class).getMetamodel().getEntities().stream()
                        .noneMatch(entity -> "DecisionDefinitionEntity".equals(entity.getName())));
            });
    }

    /**
     * Test application.
     */
    @Configuration
    @EnableAutoConfiguration(excludeName = "de.nemeses.spring.bpmn.ProcessDefinitionAutoConfiguration")
    static class TestConfig {
    }
}
