package de.nemeses.spring.bpmn.exec.task;

import java.util.Map;

import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.exec.BpmnNodeContext;
import de.nemeses.spring.bpmn.exec.NodeExecution;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.model.bpmn20.Activity;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;

/**
 * Runs the work of a task for the task invokers: once, or per iteration of its standard loop (through the
 * {@link ActivityLoop}), each iteration seeing the variables as changed by the previous ones, and stores the variables
 * changed through its {@link BpmnNodeContext} ({@link ProcessInstanceRepository#updateVariables}, once after the last
 * iteration and only if something changed).
 * <p>
 * Public for the task invokers of other modules, e.g. the one of the {@code businessRuleTask} in
 * {@code spring-bpmn-dmn}.
 */
@Component
public class TaskRunner {

    private final ProcessInstanceRepository instances;
    private final ActivityLoop loops;

    TaskRunner(final ProcessInstanceRepository instances, final ActivityLoop loops) {
        this.instances = instances;
        this.loops = loops;
    }

    /**
     * @param activity the task
     * @param execution the step being executed (for its instance and the expression language of a loop condition)
     * @param body one execution of the work of the task
     * @return the variables including the changes of the task
     * @throws ProcessEngineException if the loop is not supported, the work failed or the variables cannot be stored
     */
    public Map<String, Object> run(final Activity activity, final NodeExecution execution, final Body body)
            throws ProcessEngineException {
        try {
            final ProcessInstance instance = execution.instance();
            final NodeExecution.LoopInstance loopInstance = execution.loopInstance();
            final boolean[] changed = new boolean[1];
            final Map<String, Object> variables = this.loops.run(activity, execution.language(), instance.variables(),
                    (loopCounter, current) -> {
                        // an instance of a multi-instance loop runs once, with the index of the instance
                        final NodeContext context = loopInstance == null
                                ? new NodeContext(instance.id(), activity.getId(), current, loopCounter)
                                : new NodeContext(instance.id(), activity.getId(), current, loopInstance.counter(),
                                        loopInstance.item());
                        body.execute(context);
                        changed[0] |= context.isChanged();
                        return context.changedVariables();
                    });
            if (changed[0]) {
                this.instances.updateVariables(instance.id(), variables);
            }
            return variables;
        } catch (final NoSuchProcessInstanceException e) {
            throw new ProcessEngineException("Cannot store the variables of process instance "
                    + execution.instance().id() + ".", e);
        }
    }

    /**
     * Runs the standard loop of a task without work (if any); its iterations only evaluate the loop condition.
     *
     * @param activity the task
     * @param execution the step being executed
     * @return the (unchanged) variables
     * @throws ProcessEngineException if the loop is not supported or its condition cannot be evaluated
     */
    Map<String, Object> loop(final Activity activity, final NodeExecution execution) throws ProcessEngineException {
        return this.loops.run(activity, execution.language(), execution.instance().variables(),
                (_, current) -> current);
    }

    /**
     * One execution of the work of a task.
     */
    @FunctionalInterface
    public interface Body {

        /**
         * @param context the context of the node, receives the changed variables
         * @throws ProcessEngineException if the work failed
         */
        void execute(BpmnNodeContext context) throws ProcessEngineException;
    }
}
