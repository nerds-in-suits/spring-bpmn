package de.nemeses.spring.bpmn.exec.gateway;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.exec.ConditionEvaluator;
import de.nemeses.spring.bpmn.exec.FlowSelector;
import de.nemeses.spring.bpmn.exec.Invoker;
import de.nemeses.spring.bpmn.exec.JoinTokens;
import de.nemeses.spring.bpmn.exec.NodeExecution;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessInstanceEnd;
import de.nemeses.spring.bpmn.model.bpmn20.ComplexGateway;
import de.nemeses.spring.bpmn.model.bpmn20.SequenceFlow;
import de.nemeses.spring.bpmn.repository.ProcessStep;

/**
 * Executes a {@code complexGateway}. Every step reaching it gets a task, like at any node.
 * <p>
 * With at most one incoming flow (fork) its execution completes the step and takes every non-default outgoing flow
 * without condition or whose condition is true, else the {@code default} flow, and fails if there is none
 * ({@link FlowSelector#inclusive}).
 * <p>
 * With more incoming flows (join), the execution of each arriving step evaluates the {@code activationCondition}
 * (SpEL, {@link ConditionEvaluator}) against the process variables and two more variables, which hide process
 * variables of the same name: {@value #ACTIVATION_COUNT}, a map from the id of each incoming flow to the number of
 * steps waiting on it at the gateway (0 for none), and {@value #TOTAL_ACTIVATION_COUNT}, their sum. Once the condition
 * is true, the gateway joins the oldest waiting step of each incoming flow that has one and takes its outgoing flows
 * like a fork. If it is false, the steps keep waiting; a condition that never becomes true keeps the instance running
 * forever (#91).
 * <p>
 * After activation the gateway resets: the joined steps stay pending, marked by their {@link ProcessStep#joinDate()},
 * and the gateway absorbs the oldest step arriving on each incoming flow that was not joined yet (marking it, too)
 * without taking any flow, until no token can arrive on an incoming flow without step any more, by the rule described
 * at {@link JoinTokens}. The {@code BpmnNodeExecutor} checks this after every step of the scope and executes a step of
 * the gateway once it holds; that execution completes all marked steps. Only then a new activation starts, with the
 * steps that arrived meanwhile on joined flows; their condition is evaluated in the same execution. If finishing the
 * reset completes the last pending steps of the instance after its top-level end event was reached, it ends the
 * instance ({@link ProcessInstanceEnd#endIfEndEventReached}).
 * <p>
 * Without {@code activationCondition} the join behaves like that of an {@code inclusiveGateway}: it continues once no
 * token can arrive on an incoming flow without step any more, completes the joined steps at once and does not reset.
 */
@Component
class ComplexGatewayInvoker implements Invoker<ComplexGateway> {

    /** Variable of the {@code activationCondition}: the number of waiting steps by incoming flow id. */
    static final String ACTIVATION_COUNT = "activationCount";

    /** Variable of the {@code activationCondition}: the number of waiting steps on all incoming flows. */
    static final String TOTAL_ACTIVATION_COUNT = "totalActivationCount";

    private final FlowSelector flows;
    private final ConditionEvaluator conditions;
    private final ProcessInstanceEnd ending;

    ComplexGatewayInvoker(final FlowSelector flows, final ConditionEvaluator conditions,
            final ProcessInstanceEnd ending) {
        this.flows = flows;
        this.conditions = conditions;
        this.ending = ending;
    }

    @Override
    public Class<ComplexGateway> nodeType() {
        return ComplexGateway.class;
    }

    @Override
    public Collection<SequenceFlow> execute(final ComplexGateway node, final NodeExecution execution)
            throws ProcessEngineException {
        final Collection<SequenceFlow> incoming = execution.incoming();
        if (incoming.size() <= 1) {
            final Collection<SequenceFlow> taken = this.fork(node, execution);
            execution.complete();
            return taken;
        }
        final List<ProcessStep> pending = execution.pendingInScope();
        final List<ProcessStep> joined = pending.stream().filter(JoinTokens::isJoined).toList();
        if (joined.isEmpty()) {
            return this.activate(node, execution, incoming, pending);
        }
        final Set<String> joinedFlows = JoinTokens.flows(joined);
        final List<ProcessStep> absorbed = JoinTokens.oldestPerFlow(
                pending.stream().filter(step -> !JoinTokens.isJoined(step)).toList(),
                flow -> !joinedFlows.contains(flow));
        if (!absorbed.isEmpty()) {
            execution.join(JoinTokens.ids(absorbed));
        }
        if (execution.canArrive(JoinTokens.flows(pending))) {
            LoggerFactory.getLogger(this.getClass()).debug(
                    "Complex gateway {} of process instance {} absorbed steps {} and still resets",
                    node.getId(), execution.instance().id(), JoinTokens.ids(absorbed));
            return List.of();
        }
        final List<UUID> finished = Stream.concat(joined.stream(), absorbed.stream()).map(ProcessStep::id).toList();
        execution.complete(finished);
        LoggerFactory.getLogger(this.getClass()).debug(
                "Complex gateway {} of process instance {} finished its reset, completing steps {}",
                node.getId(), execution.instance().id(), finished);
        final List<ProcessStep> waiting = pending.stream().filter(step -> !finished.contains(step.id())).toList();
        final Collection<SequenceFlow> taken = waiting.isEmpty()
                ? List.of()
                : this.activate(node, execution, incoming, waiting);
        if (taken.isEmpty()) {
            this.ending.endIfEndEventReached(execution);
        }
        return taken;
    }

    /**
     * Activates the gateway if its condition is true (or, without condition, if no token can arrive any more).
     *
     * @param waiting the steps waiting at the gateway outside of a reset, oldest first
     * @return the flows taken, none if the gateway is not activated
     */
    private Collection<SequenceFlow> activate(final ComplexGateway node, final NodeExecution execution,
            final Collection<SequenceFlow> incoming, final List<ProcessStep> waiting) throws ProcessEngineException {
        final List<ProcessStep> joined = JoinTokens.oldestPerFlow(waiting, _ -> true);
        if (node.getActivationCondition() == null) {
            if (execution.canArrive(JoinTokens.flows(waiting))) {
                LoggerFactory.getLogger(this.getClass()).debug(
                        "Complex gateway {} of process instance {} still waits for tokens that can arrive",
                        node.getId(), execution.instance().id());
                return List.of();
            }
            final Collection<SequenceFlow> taken = this.fork(node, execution);
            execution.complete(JoinTokens.ids(joined));
            return taken;
        }
        final Map<String, Integer> counts = new LinkedHashMap<>();
        incoming.forEach(flow -> counts.put(flow.getId(), 0));
        waiting.forEach(step -> counts.merge(step.incomingFlowId(), 1, Integer::sum));
        final Map<String, Object> variables = new HashMap<>(execution.instance().variables());
        variables.put(ComplexGatewayInvoker.ACTIVATION_COUNT, Map.copyOf(counts));
        variables.put(ComplexGatewayInvoker.TOTAL_ACTIVATION_COUNT, waiting.size());
        if (!this.conditions.evaluate("activation condition of complex gateway '" + node.getId() + "'",
                node.getActivationCondition(), execution.language(), variables)) {
            LoggerFactory.getLogger(this.getClass()).debug(
                    "Complex gateway {} of process instance {} is not activated by {}",
                    node.getId(), execution.instance().id(), counts);
            return List.of();
        }
        final Collection<SequenceFlow> taken = this.fork(node, execution);
        execution.join(JoinTokens.ids(joined));
        return taken;
    }

    private Collection<SequenceFlow> fork(final ComplexGateway node, final NodeExecution execution)
            throws ProcessEngineException {
        return this.flows.inclusive(node.getId(), node.getDefault(), execution.outgoing(), execution.language(),
                execution.instance().variables());
    }
}
