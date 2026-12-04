package de.nemeses.spring.bpmn.camunda7;

import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.BpmnParseException;
import de.nemeses.spring.bpmn.XsltBpmnPreProcessor;

/**
 * Transforms Camunda 7 process definitions to the dialect of the engine, with the stylesheet
 * {@code xslt/camunda7-process-definition.xsl}. A document is one of Camunda 7 if it has any element or attribute in
 * the namespace {@code http://camunda.org/schema/1.0/bpmn} or the {@code modeler:executionPlatform}
 * {@code Camunda Platform}; other documents are not changed.
 * <ul>
 * <li>{@code process}: the {@code name} is removed, so that the process is registered under its {@code id}, which is
 * its key in Camunda and what {@code calledElement} refers to.</li>
 * <li>{@code serviceTask}: {@code camunda:delegateExpression="${name}"} becomes {@code spring:bean="name"}, unless
 * there is a {@code spring:bean}; the bean must be a {@code BpmnNodeImplementation}, not a {@code JavaDelegate}.</li>
 * <li>{@code callActivity}: {@code camunda:in} and {@code camunda:out} become {@code spring:in} and
 * {@code spring:out}. Without mapping no variables are passed, as in Camunda; {@code variables="all"} passes all of
 * them if it is the only mapping of both directions. A {@code businessKey} mapping is dropped. Any mapping without
 * {@code source} and {@code target} (a {@code sourceExpression} or any other {@code variables="all"}) fails when the
 * call activity is reached.</li>
 * <li>{@code multiInstanceLoopCharacteristics}: {@code camunda:collection} (a variable name or {@code ${name}}) and
 * {@code camunda:elementVariable} become {@code loopDataInputRef} and {@code inputDataItem}; {@code nrOfInstances},
 * {@code nrOfActiveInstances} and {@code nrOfCompletedInstances} in the {@code completionCondition} become the BPMN
 * names, as doubles, so that their quotient is no integer.</li>
 * <li>Expressions of conditions and loops: {@code #{...}} becomes {@code ${...}}; the expression itself is not
 * translated from JUEL to SpEL.</li>
 * </ul>
 * All other extensions are kept and ignored by the engine. A service task that only has such an extension as
 * implementation (e.g. {@code camunda:class}) fails when it is executed.
 * <p>
 * Runs with order 0, so before preprocessors of the application without an order.
 */
@Component
@Order(0)
final class Camunda7BpmnPreProcessor extends XsltBpmnPreProcessor {

    Camunda7BpmnPreProcessor() throws BpmnParseException {
        super(new ClassPathResource("xslt/camunda7-process-definition.xsl",
                Camunda7BpmnPreProcessor.class.getClassLoader()));
    }
}
