package de.nemeses.spring.bpmn.exec;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import de.nemeses.spring.bpmn.model.bpmn20.ComplexGateway;
import de.nemeses.spring.bpmn.model.bpmn20.FlowNode;
import de.nemeses.spring.bpmn.model.bpmn20.Process;
import de.nemeses.spring.bpmn.model.bpmn20.SequenceFlow;
import de.nemeses.spring.bpmn.repository.ProcessStep;

/**
 * The tokens at the joins of {@code inclusiveGateway}s and {@code complexGateway}s, i.e. such gateways with more than
 * one incoming flow. A token is a pending step; a token at a join is a pending step at the gateway, on the incoming
 * flow it arrived on ({@link ProcessStep#incomingFlowId()}). Only the pending steps of the scope of the join count
 * (the same {@link ProcessStep#parentStepId()}); the pending step of a sub-process or multi-instance activity stands
 * for the tokens inside it, since they leave it through its outgoing flows.
 * <p>
 * Whether a token can still arrive on an incoming flow follows the rule of BPMN 2.0 for the inclusive gateway
 * ({@link #canArrive}): a pending step blocks the join if a path of sequence flows leads from its node to an incoming
 * flow of the join without token, without passing through the join, unless such a path also leads from its node to an
 * incoming flow with token. The latter keeps a join in a loop from waiting for itself. Paths continue through the
 * boundary events of the nodes on the way. Steps joined by a complex gateway during its reset
 * ({@link ProcessStep#joinDate()}) produce no more tokens and are ignored.
 * <p>
 * Since a token disappears also when its path ends elsewhere, e.g. at an end event or because an exclusive gateway
 * took another flow, the {@link BpmnNodeExecutor} checks the joins of the scope after every step and schedules those
 * that can continue ({@link #ready}).
 */
public final class JoinTokens {

    private JoinTokens() {
        // static helpers only
    }

    /**
     * @param steps steps at a join
     * @return the ids of the incoming flows the steps arrived on
     */
    public static Set<String> flows(final Collection<ProcessStep> steps) {
        final Set<String> flows = new LinkedHashSet<>();
        steps.forEach(step -> flows.add(step.incomingFlowId()));
        return flows;
    }

    /**
     * @param step a step at a join
     * @return whether a complex gateway joined the step ({@link ProcessStep#joinDate()}), so it waits for the end of
     *         the reset
     */
    public static boolean isJoined(final ProcessStep step) {
        return step.joinDate() != null;
    }

    /**
     * @param steps the pending steps at a join, oldest first
     * @param flowFilter the incoming flows to consider
     * @return the oldest step of each considered incoming flow that has one, in the order of the steps
     */
    public static List<ProcessStep> oldestPerFlow(final List<ProcessStep> steps, final Predicate<String> flowFilter) {
        final Set<String> seen = new HashSet<>();
        final List<ProcessStep> oldest = new ArrayList<>();
        for (final ProcessStep step : steps) {
            if (flowFilter.test(step.incomingFlowId()) && seen.add(step.incomingFlowId())) {
                oldest.add(step);
            }
        }
        return oldest;
    }

    /**
     * @param steps steps
     * @return their ids
     */
    public static List<UUID> ids(final Collection<ProcessStep> steps) {
        return steps.stream().map(ProcessStep::id).toList();
    }

    /**
     * Decides by the BPMN rule of the inclusive gateway whether a token can still arrive on an incoming flow of the
     * join that has none.
     *
     * @param process the process
     * @param join the gateway
     * @param pendingInScope all pending steps in the scope of the join, also those at the join
     * @param occupied the ids of the incoming flows that have a token
     * @return whether a pending step of the scope (not at the join, not joined) can reach an incoming flow of the join
     *         without token, but no incoming flow with token
     */
    static boolean canArrive(final Process process, final FlowNode join, final Collection<ProcessStep> pendingInScope,
            final Collection<String> occupied) {
        final Set<String> empty = new HashSet<>();
        for (final SequenceFlow flow : ProcessNavigator.incoming(process, join)) {
            if (!occupied.contains(flow.getId())) {
                empty.add(flow.getId());
            }
        }
        if (empty.isEmpty()) {
            return false;
        }
        final List<ProcessStep> upstream = pendingInScope.stream()
                .filter(step -> !join.getId().equals(step.nodeId()) && !JoinTokens.isJoined(step))
                .toList();
        final Map<String, Set<String>> reached = ProcessNavigator.reachableIncoming(process, join,
                upstream.stream().map(ProcessStep::nodeId).toList());
        return upstream.stream()
                .map(step -> reached.get(step.nodeId()))
                .anyMatch(flows -> flows.stream().anyMatch(empty::contains)
                        && flows.stream().noneMatch(occupied::contains));
    }

    /**
     * Decides whether a join has to execute one of its steps: during the reset of a complex gateway once no token can
     * arrive on an incoming flow without token any more, otherwise once its steps can be joined by the rule of the
     * inclusive gateway; never for a complex gateway with {@code activationCondition} outside of its reset, which
     * evaluates its condition only when a token arrives.
     *
     * @param process the process
     * @param join the gateway
     * @param pendingInScope all pending steps in the scope of the join, oldest first
     * @return the oldest pending step at the join, if the join can continue
     */
    static Optional<ProcessStep> ready(final Process process, final FlowNode join,
            final Collection<ProcessStep> pendingInScope) {
        final List<ProcessStep> atJoin = pendingInScope.stream()
                .filter(step -> join.getId().equals(step.nodeId()))
                .toList();
        if (atJoin.isEmpty()
                || join instanceof final ComplexGateway complex && complex.getActivationCondition() != null
                        && atJoin.stream().noneMatch(JoinTokens::isJoined)
                || JoinTokens.canArrive(process, join, pendingInScope, JoinTokens.flows(atJoin))) {
            return Optional.empty();
        }
        return Optional.of(atJoin.getFirst());
    }
}
