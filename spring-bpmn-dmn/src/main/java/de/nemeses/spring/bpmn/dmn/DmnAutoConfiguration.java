package de.nemeses.spring.bpmn.dmn;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Import;

import de.nemeses.spring.bpmn.ProcessDefinitionAutoConfiguration;
import de.nemeses.spring.bpmn.dmn.exec.DecisionService;
import de.nemeses.spring.bpmn.exec.ConditionEvaluator;

/**
 * Registers the decisions of DMN documents on startup and the {@link DecisionService} to evaluate them, if there is a
 * BPMN engine, whose {@link ConditionEvaluator} evaluates the expressions. Needs a
 * {@link de.nemeses.spring.bpmn.dmn.repository.DecisionDefinitionService} bean.
 */
@AutoConfiguration(after = ProcessDefinitionAutoConfiguration.class)
@ConditionalOnBean(ConditionEvaluator.class)
@EnableConfigurationProperties(DmnProperties.class)
@Import({ ConfiguredLocationsDecisionDefinitionSource.class, DecisionDefinitionRegistrar.class, DecisionService.class,
    DmnParser.class, DmnVersionPreProcessor.class })
public class DmnAutoConfiguration {
}
