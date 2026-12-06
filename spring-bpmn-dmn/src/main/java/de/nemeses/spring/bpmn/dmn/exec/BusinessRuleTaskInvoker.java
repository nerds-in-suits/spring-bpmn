package de.nemeses.spring.bpmn.dmn.exec;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.xml.namespace.QName;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;

import de.nemeses.spring.bpmn.exec.BpmnNodeContext;
import de.nemeses.spring.bpmn.exec.BpmnNodeExecutor;
import de.nemeses.spring.bpmn.exec.ConditionEvaluator;
import de.nemeses.spring.bpmn.exec.FlowSelector;
import de.nemeses.spring.bpmn.exec.Invoker;
import de.nemeses.spring.bpmn.exec.NodeExecution;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.task.TaskRunner;
import de.nemeses.spring.bpmn.model.bpmn20.BusinessRuleTask;
import de.nemeses.spring.bpmn.model.bpmn20.FormalExpression;
import de.nemeses.spring.bpmn.model.bpmn20.SequenceFlow;

/**
 * Executes a {@code businessRuleTask}: evaluates the latest version of the DMN decision named by the extension
 * attribute {@link #DECISION_ATTRIBUTE} with the {@link DecisionService} (once, or per iteration of its standard loop,
 * through the {@link TaskRunner}), stores its result in process variables, completes the step and takes the outgoing
 * flows like for every activity ({@link FlowSelector#activity}), evaluating their conditions against the changed
 * variables. Multi-instance loops work as for every activity.
 * <p>
 * The data is mapped with the {@code ioSpecification} of the task and its data associations (BPMN 2.0.2, section
 * 10.4), validated by {@link DataMapping}:
 * <ul>
 * <li>A process variable is declared as a {@code dataObject}, {@code dataObjectReference} or {@code property}; the
 * variable has the {@code name} of that element, else its {@code id}.</li>
 * <li>Each {@code dataInputAssociation} copies the process variable of its {@code sourceRef} to its {@code targetRef}, a
 * {@code dataInput} of the {@code ioSpecification}. The decision sees only these inputs, each under the {@code name} of
 * its {@code dataInput}, else its {@code id}.</li>
 * <li>If the variable of an input does not exist, or an input has no association, the step fails; inputs listed in
 * {@code optionalInputRefs} are left out instead.</li>
 * <li>The task has exactly one {@code dataOutput}, which receives the result of the decision; its name does not
 * matter. Each {@code dataOutputAssociation} copies the result to the process variable of its {@code targetRef}; its
 * {@code sourceRef} is that {@code dataOutput} or missing. If the copied value is {@code null}, e.g. because no rule
 * matches, the variable is removed.</li>
 * <li>An association may have a {@code transformation}, a SpEL expression evaluated with the
 * {@link ConditionEvaluator}, whose value is copied instead of the source; it then needs no {@code sourceRef}. The
 * transformation of an input sees the process variables, the one of the output also the result under the name of the
 * {@code dataOutput}.</li>
 * </ul>
 * The step fails if {@link #DECISION_ATTRIBUTE} or the {@code ioSpecification} is missing, if there is no or more than
 * one {@code dataOutput}, if an association refers to an element it cannot map or the evaluation fails. Not supported,
 * and failing the step, are {@code assignment}s in associations, several {@code inputSet}s or {@code outputSet}s and
 * inputs or outputs marked as "while executing". A missing input does not wait until it exists, unlike BPMN defines.
 * <p>
 * Registered only with the engine, whose {@link TaskRunner} runs the task.
 */
@ConditionalOnBean(TaskRunner.class)
public class BusinessRuleTaskInvoker implements Invoker<BusinessRuleTask> {

    /** Extension attribute naming the decision a {@code businessRuleTask} evaluates. */
    public static final QName DECISION_ATTRIBUTE = new QName(BpmnNodeExecutor.NAMESPACE, "decision");

    private final TaskRunner runner;
    private final FlowSelector flows;
    private final DecisionService decisions;
    private final ConditionEvaluator evaluator;

    BusinessRuleTaskInvoker(final TaskRunner runner, final FlowSelector flows, final DecisionService decisions,
            final ConditionEvaluator evaluator) {
        this.runner = runner;
        this.flows = flows;
        this.decisions = decisions;
        this.evaluator = evaluator;
    }

    @Override
    public Class<BusinessRuleTask> nodeType() {
        return BusinessRuleTask.class;
    }

    @Override
    public Collection<SequenceFlow> execute(final BusinessRuleTask node, final NodeExecution execution)
            throws ProcessEngineException {
        final String decision = node.getOtherAttributes().get(DECISION_ATTRIBUTE);
        if (decision == null) {
            throw DataMapping.invalid(node, "has no attribute " + DECISION_ATTRIBUTE + ".");
        }
        final DataMapping mapping = DataMapping.read(node);
        final Map<String, Object> variables = this.runner.run(node, execution,
                context -> this.evaluate(decision, mapping, execution.language(), context));
        final Collection<SequenceFlow> taken = this.flows.activity(node, execution.outgoing(), execution.language(),
                variables);
        execution.complete();
        return taken;
    }

    /**
     * Fills the inputs, evaluates the decision and writes the result to the variables of the context.
     */
    private void evaluate(final String decision, final DataMapping mapping, final String language,
            final BpmnNodeContext context) throws ProcessEngineException {
        final Map<String, Object> inputs = new LinkedHashMap<>();
        for (final DataMapping.Input input : mapping.inputs()) {
            this.fill(mapping.task(), input, language, context.variables(), inputs);
        }
        final Object result = this.decisions.evaluate(decision, inputs);
        for (final DataMapping.Output output : mapping.outputs()) {
            final FormalExpression transformation = output.association().getTransformation();
            final Object value;
            if (transformation == null) {
                value = result;
            } else {
                final Map<String, Object> visible = new LinkedHashMap<>(context.variables());
                visible.put(mapping.outputName(), result);
                value = this.evaluator.value("transformation of the output of business rule task '"
                        + mapping.task().getId() + "' to variable '" + output.variable() + "'", transformation,
                        language, visible);
            }
            if (value == null) {
                context.removeVariable(output.variable());
            } else {
                context.setVariable(output.variable(), value);
            }
        }
    }

    /**
     * Adds the value of an input to the inputs of the decision, unless it is optional and missing.
     */
    private void fill(final BusinessRuleTask task, final DataMapping.Input input, final String language,
            final Map<String, Object> variables, final Map<String, Object> inputs) throws ProcessEngineException {
        if (input.association() == null) {
            if (input.optional()) {
                return;
            }
            throw DataMapping.invalid(task, "has no dataInputAssociation to input '" + input.name() + "'.");
        }
        if (input.variable() != null && !variables.containsKey(input.variable())) {
            if (input.optional()) {
                return;
            }
            throw DataMapping.invalid(task, "needs variable '" + input.variable() + "' for input '" + input.name()
                    + "', which does not exist.");
        }
        final FormalExpression transformation = input.association().getTransformation();
        inputs.put(input.name(), transformation == null ? variables.get(input.variable())
                : this.evaluator.value("transformation of input '" + input.name() + "' of business rule task '"
                        + task.getId() + "'", transformation, language, variables));
    }
}
