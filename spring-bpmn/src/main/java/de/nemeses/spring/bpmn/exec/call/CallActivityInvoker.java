package de.nemeses.spring.bpmn.exec.call;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.xml.namespace.QName;

import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;

import de.nemeses.spring.bpmn.exec.BpmnNodeExecutor;
import de.nemeses.spring.bpmn.exec.FlowSelector;
import de.nemeses.spring.bpmn.exec.Invoker;
import de.nemeses.spring.bpmn.exec.NodeExecution;
import de.nemeses.spring.bpmn.exec.NodeTrigger;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.model.bpmn20.CallActivity;
import de.nemeses.spring.bpmn.model.bpmn20.SequenceFlow;
import de.nemeses.spring.bpmn.repository.NoSuchProcessDefinitionException;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.ProcessDefinition;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStep;

/**
 * Triggers and executes a {@code callActivity}. A call activity is a wait state: reaching it creates its step and
 * starts a child instance of the called process, in the transaction of the triggering step, without scheduling a task
 * for the call step, which stays pending; the end of the child triggers a task for the call step, whose execution
 * passes the variables back, completes the step and takes the outgoing flows.
 * <p>
 * Variables: without mapping, the child starts with a copy of all parent variables and all final child variables are
 * merged into the parent variables when it ends. As soon as the call activity has any {@link #IN} or {@link #OUT}
 * extension element ({@code <spring:in source="a" target="b"/>}), only the mapped variables are passed, in both
 * directions: {@code in} copies the parent variable {@code source} to the child variable {@code target}, {@code out}
 * copies the child variable {@code source} to the parent variable {@code target}. A mapping whose source variable does
 * not exist is ignored.
 * <p>
 * {@code calledElement} is resolved by its local part (namespace and prefix are ignored) to the latest
 * {@link ProcessDefinition} of that name, i.e. the process {@code name}, else its {@code id}, as registered. When the
 * child ends, its end event triggers the call step in the child's transaction, without locking the parent; the
 * step then runs under the parent's lock and finds the child through
 * {@link ProcessInstanceRepository#retrieveChild}. The step is skipped while the child is still running.
 * <p>
 * A technical failure stays in the child: the parent does not fail and keeps waiting until the child has recovered and
 * ended, without timeout. Nothing is stored on the parent; whoever shows the call step looks up the state of the child
 * through {@link ProcessInstanceRepository#retrieveChild}. Ending a parent does not end its children (#118).
 */
@Component
class CallActivityInvoker implements Invoker<CallActivity> {

    /** Extension element mapping a parent variable to a variable of the called instance. */
    static final QName IN = new QName(BpmnNodeExecutor.NAMESPACE, "in");

    /** Extension element mapping a variable of the ended called instance back to a parent variable. */
    static final QName OUT = new QName(BpmnNodeExecutor.NAMESPACE, "out");

    private final ProcessDefinitionService definitions;
    private final ProcessInstanceRepository instances;
    private final ProcessEngineService engine;
    private final FlowSelector flows;

    CallActivityInvoker(final ProcessDefinitionService definitions, final ProcessInstanceRepository instances,
            final ProcessEngineService engine, final FlowSelector flows) {
        this.definitions = definitions;
        this.instances = instances;
        this.engine = engine;
        this.flows = flows;
    }

    @Override
    public Class<CallActivity> nodeType() {
        return CallActivity.class;
    }

    /**
     * Creates the call step and starts the called process with the call step as its parent step; schedules no task.
     *
     * @param call the call activity
     * @param trigger how the call activity is reached
     * @return the pending call step
     * @throws ProcessEngineException if the call activity has loop characteristics, {@code calledElement} is missing
     *             or unknown, a mapping is invalid or the child cannot be started
     */
    @Override
    public ProcessStep trigger(final CallActivity call, final NodeTrigger trigger) throws ProcessEngineException {
        if (call.getLoopCharacteristics() != null) {
            throw new ProcessEngineException("Activity '" + call.getId()
                    + "' has loop characteristics, which are not supported yet.");
        }
        final List<Mapping> mappings = CallActivityInvoker.mappings(call);
        final ProcessDefinition called = this.calledDefinition(call);
        final ProcessInstance instance = trigger.instance();
        final ProcessStep step = trigger.createStep();
        final ProcessInstance started = this.engine.startProcess(called,
                CallActivityInvoker.input(mappings, instance.variables()), step);
        LoggerFactory.getLogger(this.getClass()).debug(
                "Call activity {} of process instance {} waits for process instance {}",
                call.getId(), instance.id(), started.id());
        return step;
    }

    /**
     * Continues if the child instance has ended: passes the variables back, completes the step and selects the
     * outgoing flows.
     *
     * @param call the call activity
     * @param execution the pending call activity step and its (locked) parent instance
     * @return the sequence flows to take; none while the child instance is running
     * @throws ProcessEngineException if the step has no child instance, a mapping is invalid or a flow condition fails
     */
    @Override
    public Collection<SequenceFlow> execute(final CallActivity call, final NodeExecution execution)
            throws ProcessEngineException {
        try {
            final ProcessInstance instance = execution.instance();
            final ProcessStep step = execution.step();
            final List<Mapping> mappings = CallActivityInvoker.mappings(call);
            final Optional<ProcessInstance> child = this.instances.retrieveChild(step.id());
            if (child.isEmpty()) {
                throw new ProcessEngineException("Step " + step.id() + " of call activity '" + call.getId()
                        + "' has no called process instance.");
            }
            if (child.get().endDate() == null) {
                LoggerFactory.getLogger(this.getClass()).info(
                        "Skipping step {} (call activity {}) of process instance {}, process instance {} is still running.",
                        step.id(), call.getId(), instance.id(), child.get().id());
                return List.of();
            }
            final Map<String, Object> variables = CallActivityInvoker.output(mappings, instance.variables(),
                    child.get().variables());
            if (!variables.equals(instance.variables())) {
                this.instances.updateVariables(instance.id(), variables);
            }
            execution.complete();
            return this.flows.activity(call, execution.outgoing(), execution.language(), variables);
        } catch (final NoSuchProcessInstanceException e) {
            throw new ProcessEngineException("Cannot complete call activity '" + call.getId()
                    + "' of process instance " + execution.instance().id() + ".", e);
        }
    }

    /**
     * Resolves {@code calledElement} by its local part to the latest version of the process definition of that name.
     */
    private ProcessDefinition calledDefinition(final CallActivity call) throws ProcessEngineException {
        try {
            final QName calledElement = call.getCalledElement();
            if (calledElement == null || calledElement.getLocalPart().isEmpty()) {
                throw new ProcessEngineException("Call activity '" + call.getId() + "' has no calledElement.");
            }
            return this.definitions.retrieveLatest(calledElement.getLocalPart());
        } catch (final NoSuchProcessDefinitionException e) {
            throw new ProcessEngineException("Call activity '" + call.getId() + "' calls process '"
                    + call.getCalledElement().getLocalPart() + "', which is not defined.", e);
        }
    }

    private static List<Mapping> mappings(final CallActivity call) throws ProcessEngineException {
        final List<Mapping> mappings = new ArrayList<>();
        if (call.getExtensionElements() == null) {
            return mappings;
        }
        for (final Object any : call.getExtensionElements().getAny()) {
            if (any instanceof final Element element && BpmnNodeExecutor.NAMESPACE.equals(element.getNamespaceURI())
                    && (IN.getLocalPart().equals(element.getLocalName())
                            || OUT.getLocalPart().equals(element.getLocalName()))) {
                final String source = element.getAttribute("source");
                final String target = element.getAttribute("target");
                if (source.isEmpty() || target.isEmpty()) {
                    throw new ProcessEngineException("Mapping " + element.getLocalName() + " of call activity '"
                            + call.getId() + "' needs the attributes source and target.");
                }
                mappings.add(new Mapping(IN.getLocalPart().equals(element.getLocalName()), source, target));
            }
        }
        return mappings;
    }

    private static Map<String, Object> input(final List<Mapping> mappings, final Map<String, Object> parent) {
        if (mappings.isEmpty()) {
            return new LinkedHashMap<>(parent);
        }
        final Map<String, Object> child = new LinkedHashMap<>();
        CallActivityInvoker.copy(mappings, true, parent, child);
        return child;
    }

    private static Map<String, Object> output(final List<Mapping> mappings, final Map<String, Object> parent,
            final Map<String, Object> child) {
        final Map<String, Object> result = new LinkedHashMap<>(parent);
        if (mappings.isEmpty()) {
            result.putAll(child);
        } else {
            CallActivityInvoker.copy(mappings, false, child, result);
        }
        return result;
    }

    private static void copy(final List<Mapping> mappings, final boolean input, final Map<String, Object> from,
            final Map<String, Object> to) {
        for (final Mapping mapping : mappings) {
            if (mapping.input() == input && from.containsKey(mapping.source())) {
                to.put(mapping.target(), from.get(mapping.source()));
            }
        }
    }

    /**
     * A {@link #IN} or {@link #OUT} variable mapping.
     *
     * @param input whether it is an {@code in} mapping
     * @param source the name of the variable to read
     * @param target the name of the variable to write
     */
    private record Mapping(boolean input, String source, String target) {
    }
}
