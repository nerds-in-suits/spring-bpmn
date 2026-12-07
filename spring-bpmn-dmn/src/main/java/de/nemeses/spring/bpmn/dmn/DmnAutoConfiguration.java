package de.nemeses.spring.bpmn.dmn;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Import;

import de.nemeses.spring.bpmn.ProcessDefinitionAutoConfiguration;
import de.nemeses.spring.bpmn.dmn.exec.BusinessRuleTaskInvoker;
import de.nemeses.spring.bpmn.dmn.exec.DecisionService;
import de.nemeses.spring.bpmn.dmn.feel.FeelDmnPreProcessor;
import de.nemeses.spring.bpmn.exec.ConditionEvaluator;

/**
 * Registers the decisions of DMN documents on startup, the {@link DecisionService} to evaluate them and the
 * {@link BusinessRuleTaskInvoker} to execute {@code businessRuleTask}s with them, if there is a BPMN engine, whose
 * {@link ConditionEvaluator} evaluates the expressions, after {@link FeelDmnPreProcessor} has converted FEEL to SpEL.
 * Needs a {@link de.nemeses.spring.bpmn.dmn.repository.DecisionDefinitionService} bean.
 */
@AutoConfiguration(after = ProcessDefinitionAutoConfiguration.class)
@ConditionalOnBean(ConditionEvaluator.class)
@EnableConfigurationProperties(DmnProperties.class)
@Import({ BusinessRuleTaskInvoker.class, ConfiguredLocationsDecisionDefinitionSource.class,
    DecisionDefinitionRegistrar.class, DecisionService.class, DmnParser.class, DmnVersionPreProcessor.class,
    FeelDmnPreProcessor.class })
public class DmnAutoConfiguration {
}
