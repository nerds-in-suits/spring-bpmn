package de.nemeses.spring.bpmn.camunda7;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Import;

/**
 * Registers the {@link Camunda7BpmnPreProcessor}, also in an application without web server, which executes the same
 * process definitions but does not serve the REST API of {@link Camunda7AutoConfiguration}.
 */
@AutoConfiguration
@Import(Camunda7BpmnPreProcessor.class)
public class Camunda7BpmnAutoConfiguration {
}
