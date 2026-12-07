package de.nemeses.spring.bpmn.exec.event;

import java.util.Collection;

import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.exec.FlowSelector;
import de.nemeses.spring.bpmn.exec.Invoker;
import de.nemeses.spring.bpmn.exec.NodeExecution;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.model.bpmn20.BoundaryEvent;
import de.nemeses.spring.bpmn.model.bpmn20.SequenceFlow;

/**
 * Executes a {@code boundaryEvent}: completes its step and takes all outgoing flows, which must not have a condition.
 * <p>
 * A boundary event gets a step only when it occurs, in the scope of its activity: its timer is scheduled when the
 * activity is reached ({@link BoundaryTimerEnhancer}), and the {@link BoundaryTimerTask} triggers the event, so a timer
 * without effect does not appear in the steps.
 */
@Component
class BoundaryEventInvoker implements Invoker<BoundaryEvent> {

    @Override
    public Class<BoundaryEvent> nodeType() {
        return BoundaryEvent.class;
    }

    @Override
    public Collection<SequenceFlow> execute(final BoundaryEvent node, final NodeExecution execution)
            throws ProcessEngineException {
        final Collection<SequenceFlow> taken = FlowSelector.unconditional(execution.outgoing());
        execution.complete();
        return taken;
    }
}
