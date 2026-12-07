package de.nemeses.spring.bpmn.exec;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import de.nemeses.spring.bpmn.ProcessDefinitionRegistrar;
import de.nemeses.spring.bpmn.model.bpmn20.BoundaryEvent;
import de.nemeses.spring.bpmn.model.bpmn20.FlowElement;
import de.nemeses.spring.bpmn.model.bpmn20.FlowNode;
import de.nemeses.spring.bpmn.model.bpmn20.Process;
import de.nemeses.spring.bpmn.model.bpmn20.SequenceFlow;
import de.nemeses.spring.bpmn.model.bpmn20.SubProcess;
import jakarta.xml.bind.JAXBElement;

/**
 * Finds flow nodes and sequence flows in a parsed BPMN {@link Process}, including those inside (nested) embedded
 * sub-processes. Element ids are unique within a document and a sequence flow connects nodes of the scope (process or
 * sub-process) it is defined in, so all lookups search the whole process.
 */
final class ProcessNavigator {

    private ProcessNavigator() {
        // static helpers only
    }

    /**
     * @param process the process
     * @param nodeId the id of the flow node
     * @return the flow node, at the top level of the process or inside a (nested) sub-process
     * @throws ProcessEngineException if the process has no flow node with that id
     */
    static FlowNode flowNode(final Process process, final String nodeId) throws ProcessEngineException {
        return ProcessNavigator.elements(process.getFlowElement())
                .filter(FlowNode.class::isInstance)
                .map(FlowNode.class::cast)
                .filter(node -> nodeId.equals(node.getId()))
                .findFirst()
                .orElseThrow(() -> new ProcessEngineException("Process '"
                        + ProcessDefinitionRegistrar.processName(process) + "' has no flow node '" + nodeId + "'."));
    }

    /**
     * @param process the process
     * @param type the type of the flow nodes
     * @return the ids of the flow nodes of that type, at the top level of the process or inside a (nested)
     *         sub-process
     */
    static Set<String> flowNodeIds(final Process process, final Class<? extends FlowNode> type) {
        return ProcessNavigator.elements(process.getFlowElement())
                .filter(type::isInstance)
                .map(FlowElement::getId)
                .collect(Collectors.toSet());
    }

    /**
     * @param process the process
     * @param node the flow node
     * @return the sequence flows leaving the node, in document order
     *         (an exclusive gateway takes the first matching one)
     */
    static List<SequenceFlow> outgoing(final Process process, final FlowNode node) {
        return ProcessNavigator.flows(process, node, SequenceFlow::getSourceRef);
    }

    /**
     * @param process the process
     * @param node the flow node
     * @return the sequence flows arriving at the node
     */
    static Collection<SequenceFlow> incoming(final Process process, final FlowNode node) {
        return ProcessNavigator.flows(process, node, SequenceFlow::getTargetRef);
    }

    /**
     * @param process the process
     * @param node the flow node, an activity
     * @return the boundary events attached to the node ({@code attachedToRef}, compared by its local part), in
     *         document order
     */
    static List<BoundaryEvent> boundaryEvents(final Process process, final FlowNode node) {
        return ProcessNavigator.elements(process.getFlowElement())
                .filter(BoundaryEvent.class::isInstance)
                .map(BoundaryEvent.class::cast)
                .filter(event -> event.getAttachedToRef() != null
                        && node.getId().equals(event.getAttachedToRef().getLocalPart()))
                .toList();
    }

    private static List<SequenceFlow> flows(final Process process, final FlowNode node,
            final Function<SequenceFlow, Object> end) {
        return ProcessNavigator.elements(process.getFlowElement())
                .filter(SequenceFlow.class::isInstance)
                .map(SequenceFlow.class::cast)
                .filter(flow -> end.apply(flow) instanceof final FlowElement element
                        && node.getId().equals(element.getId()))
                .toList();
    }

    /**
     * @param elements the flow elements of a process or sub-process
     * @return the elements, each followed (depth first) by the elements of a sub-process
     */
    private static Stream<FlowElement> elements(final List<JAXBElement<? extends FlowElement>> elements) {
        return elements.stream()
                .<FlowElement>map(JAXBElement::getValue)
                .flatMap(element -> element instanceof final SubProcess subProcess
                        ? Stream.concat(Stream.of(element), ProcessNavigator.elements(subProcess.getFlowElement()))
                        : Stream.of(element));
    }
}
