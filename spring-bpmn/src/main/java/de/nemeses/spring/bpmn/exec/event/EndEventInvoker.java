package de.nemeses.spring.bpmn.exec.event;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.exec.BpmnNodeExecutor;
import de.nemeses.spring.bpmn.exec.EventDefinitions;
import de.nemeses.spring.bpmn.exec.EventNames;
import de.nemeses.spring.bpmn.exec.Invoker;
import de.nemeses.spring.bpmn.exec.NodeExecution;
import de.nemeses.spring.bpmn.exec.ProcessDefinitionModelCache;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.exec.ProcessInstanceEnd;
import de.nemeses.spring.bpmn.model.bpmn20.EndEvent;
import de.nemeses.spring.bpmn.model.bpmn20.EventDefinition;
import de.nemeses.spring.bpmn.model.bpmn20.MessageEventDefinition;
import de.nemeses.spring.bpmn.model.bpmn20.SequenceFlow;
import de.nemeses.spring.bpmn.model.bpmn20.SignalEventDefinition;
import de.nemeses.spring.bpmn.model.bpmn20.TerminateEventDefinition;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;

/**
 * Executes an {@code endEvent} without event definition, with a {@code terminateEventDefinition}, a
 * {@code messageEventDefinition} or a {@code signalEventDefinition}.
 * <p>
 * A message or signal end event first delivers its message ({@link ProcessEngineService#deliverMessage}) or broadcasts
 * its signal ({@link ProcessEngineService#broadcastSignal}) in the transaction of its step, so a failing step delivers
 * nothing, and then ends like an end event without event definition. Without {@code messageRef} or {@code signalRef},
 * or with a task backend that cannot deliver events, it fails its step.
 * <p>
 * Without event definition it completes the step and, at the top level of the process,
 * ends the instance (sets its end date) if no other step of it is pending ({@link ProcessInstanceEnd#endIfDone}). If
 * the ended instance was started by a {@code callActivity}, the waiting call activity step of the parent instance
 * resumes. Inside a sub-process the end event only completes its step.
 * <p>
 * A terminate end event first completes all pending steps of its scope, including those of nested sub-processes and
 * multi-instance activities, so at the top level it always ends the instance, and inside a sub-process only that
 * sub-process, which then takes its outgoing flows. The tasks of the completed steps are skipped by the
 * {@link BpmnNodeExecutor}. All other event definitions fail the step.
 */
@Component
class EndEventInvoker implements Invoker<EndEvent> {

    private final ProcessStepRepository steps;
    private final ProcessDefinitionModelCache models;
    private final ProcessEngineService engine;
    private final ProcessInstanceEnd ending;

    EndEventInvoker(final ProcessStepRepository steps, final ProcessDefinitionModelCache models,
            final ProcessEngineService engine, final ProcessInstanceEnd ending) {
        this.steps = steps;
        this.models = models;
        this.engine = engine;
        this.ending = ending;
    }

    @Override
    public Class<EndEvent> nodeType() {
        return EndEvent.class;
    }

    @Override
    public Collection<SequenceFlow> execute(final EndEvent node, final NodeExecution execution)
            throws ProcessEngineException {
        final Collection<EventDefinition> definitions = EventDefinitions.definitions(node,
                this.models.document(execution.instance().processDefinition()));
        final Collection<String> messages = new ArrayList<>();
        final Collection<String> signals = new ArrayList<>();
        boolean terminate = false;
        for (final EventDefinition definition : definitions) {
            if (definition instanceof TerminateEventDefinition) {
                terminate = true;
            } else if (definition instanceof final MessageEventDefinition message) {
                messages.add(EventNames.messageId(message));
            } else if (definition instanceof final SignalEventDefinition signal) {
                signals.add(EventNames.signalId(signal));
            } else {
                throw new ProcessEngineException("End event '" + node.getId() + "' has a "
                        + definition.getClass().getSimpleName() + ", which is not supported yet.");
            }
        }
        for (final String message : messages) {
            this.engine.deliverMessage(message);
        }
        for (final String signal : signals) {
            this.engine.broadcastSignal(signal);
        }
        if (!terminate) {
            execution.complete();
        } else {
            execution.complete(Interruption.inScope(this.steps.steps(execution.instance().id()),
                    execution.step().parentStepId())
                    .filter(step -> step.endDate() == null)
                    .map(ProcessStep::id)
                    .toList());
        }
        if (execution.step().parentStepId() == null) {
            this.ending.endIfDone(execution.instance(), node.getId());
        }
        return List.of();
    }
}
