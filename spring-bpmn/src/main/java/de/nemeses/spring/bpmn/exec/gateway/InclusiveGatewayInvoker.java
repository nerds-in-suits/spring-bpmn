package de.nemeses.spring.bpmn.exec.gateway;

import java.util.Collection;
import java.util.List;

import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.exec.FlowSelector;
import de.nemeses.spring.bpmn.exec.Invoker;
import de.nemeses.spring.bpmn.exec.JoinTokens;
import de.nemeses.spring.bpmn.exec.NodeExecution;
import de.nemeses.spring.bpmn.exec.NodeTrigger;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.model.bpmn20.InclusiveGateway;
import de.nemeses.spring.bpmn.model.bpmn20.SequenceFlow;
import de.nemeses.spring.bpmn.repository.ProcessStep;

/**
 * Triggers and executes an {@code inclusiveGateway}.
 * <p>
 * With at most one incoming flow (fork) it is reached like any node; its execution completes the step and takes every
 * non-default outgoing flow without condition or whose condition is true, else the {@code default} flow, and fails if
 * there is none ({@link FlowSelector#inclusive}).
 * <p>
 * With more incoming flows (join), reaching it only creates the step, which waits there without task. After every
 * step, the {@code BpmnNodeExecutor} schedules the oldest pending step of a join of its scope once no token can arrive
 * on an incoming flow without token any more, by the BPMN rule described at {@link JoinTokens}; so the join also
 * continues when an upstream path ends elsewhere. Its execution checks this again under the lock of the instance,
 * completes the oldest pending step of each incoming flow that has one and takes the outgoing flows once, like a fork;
 * if a token can still arrive, the step stays pending and no flow is taken. A second token on an incoming flow already
 * joined waits for the next activation.
 */
@Component
class InclusiveGatewayInvoker implements Invoker<InclusiveGateway> {

    private final FlowSelector flows;

    InclusiveGatewayInvoker(final FlowSelector flows) {
        this.flows = flows;
    }

    @Override
    public Class<InclusiveGateway> nodeType() {
        return InclusiveGateway.class;
    }

    @Override
    public ProcessStep trigger(final InclusiveGateway node, final NodeTrigger trigger) throws ProcessEngineException {
        final ProcessStep step = trigger.createStep();
        if (trigger.incoming().size() <= 1) {
            return trigger.schedule(step);
        }
        LoggerFactory.getLogger(this.getClass()).debug(
                "Inclusive gateway {} parks step {} until no token can arrive on another incoming flow",
                node.getId(), step.id());
        return step;
    }

    @Override
    public Collection<SequenceFlow> execute(final InclusiveGateway node, final NodeExecution execution)
            throws ProcessEngineException {
        if (execution.incoming().size() <= 1) {
            final Collection<SequenceFlow> taken = this.fork(node, execution);
            execution.complete();
            return taken;
        }
        final List<ProcessStep> pending = execution.pendingInScope();
        if (execution.canArrive(JoinTokens.flows(pending))) {
            LoggerFactory.getLogger(this.getClass()).debug(
                    "Inclusive gateway {} of process instance {} still waits for tokens that can arrive",
                    node.getId(), execution.instance().id());
            return List.of();
        }
        final Collection<SequenceFlow> taken = this.fork(node, execution);
        execution.complete(JoinTokens.ids(JoinTokens.oldestPerFlow(pending, _ -> true)));
        return taken;
    }

    private Collection<SequenceFlow> fork(final InclusiveGateway node, final NodeExecution execution)
            throws ProcessEngineException {
        return this.flows.inclusive(node.getId(), node.getDefault(), execution.outgoing(), execution.language(),
                execution.instance().variables());
    }
}
