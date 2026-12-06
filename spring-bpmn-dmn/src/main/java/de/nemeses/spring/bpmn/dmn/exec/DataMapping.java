package de.nemeses.spring.bpmn.dmn.exec;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.model.bpmn20.BusinessRuleTask;
import de.nemeses.spring.bpmn.model.bpmn20.DataAssociation;
import de.nemeses.spring.bpmn.model.bpmn20.DataInput;
import de.nemeses.spring.bpmn.model.bpmn20.DataInputAssociation;
import de.nemeses.spring.bpmn.model.bpmn20.DataObject;
import de.nemeses.spring.bpmn.model.bpmn20.DataObjectReference;
import de.nemeses.spring.bpmn.model.bpmn20.DataOutput;
import de.nemeses.spring.bpmn.model.bpmn20.DataOutputAssociation;
import de.nemeses.spring.bpmn.model.bpmn20.InputOutputSpecification;
import de.nemeses.spring.bpmn.model.bpmn20.InputSet;
import de.nemeses.spring.bpmn.model.bpmn20.OutputSet;
import de.nemeses.spring.bpmn.model.bpmn20.Property;
import jakarta.xml.bind.JAXBElement;

/**
 * The validated data mapping of a {@code businessRuleTask}, read from its {@code ioSpecification} and data
 * associations as {@link BusinessRuleTaskInvoker} describes it.
 *
 * @param task the task
 * @param inputs the inputs of the decision
 * @param outputName the {@code name} of the {@code dataOutput}, else its {@code id}, under which output
 *            transformations see the result
 * @param outputs the copies of the result to process variables
 */
record DataMapping(BusinessRuleTask task, Collection<Input> inputs, String outputName, Collection<Output> outputs) {

    /**
     * @param task the task
     * @return the validated mapping of the task
     * @throws ProcessEngineException if the task has no {@code ioSpecification}, not exactly one {@code dataOutput},
     *             an unsupported element or an association that refers to an element it cannot map
     */
    static DataMapping read(final BusinessRuleTask task) throws ProcessEngineException {
        final InputOutputSpecification specification = DataMapping.specification(task);
        final DataOutput result = specification.getDataOutput().getFirst();
        return new DataMapping(task, DataMapping.inputs(task, specification),
                DataMapping.name(result.getName(), result.getId()), DataMapping.outputs(task, result));
    }

    /**
     * @return a {@link ProcessEngineException} with a message about the task
     */
    static ProcessEngineException invalid(final BusinessRuleTask task, final String message) {
        return new ProcessEngineException("Business rule task '" + task.getId() + "' " + message);
    }

    private static InputOutputSpecification specification(final BusinessRuleTask task)
            throws ProcessEngineException {
        final InputOutputSpecification specification = task.getIoSpecification();
        if (specification == null) {
            throw DataMapping.invalid(task, "has no ioSpecification.");
        }
        if (specification.getDataOutput().size() != 1) {
            throw DataMapping.invalid(task, "has " + specification.getDataOutput().size()
                    + " dataOutputs instead of exactly one for the result of the decision.");
        }
        if (specification.getInputSet().size() > 1 || specification.getOutputSet().size() > 1) {
            throw DataMapping.invalid(task, "has several inputSets or outputSets, which is not supported.");
        }
        for (final InputSet set : specification.getInputSet()) {
            if (!set.getWhileExecutingInputRefs().isEmpty()) {
                throw DataMapping.invalid(task, "has whileExecutingInputRefs, which are not supported.");
            }
        }
        for (final OutputSet set : specification.getOutputSet()) {
            if (!set.getWhileExecutingOutputRefs().isEmpty()) {
                throw DataMapping.invalid(task, "has whileExecutingOutputRefs, which are not supported.");
            }
        }
        return specification;
    }

    private static Collection<Input> inputs(final BusinessRuleTask task,
            final InputOutputSpecification specification) throws ProcessEngineException {
        final Collection<Object> optional = specification.getInputSet().stream()
                .flatMap(set -> set.getOptionalInputRefs().stream())
                .map(JAXBElement::getValue)
                .toList();
        final Map<DataInput, DataInputAssociation> associations = DataMapping.inputAssociations(task, specification);
        final Collection<Input> inputs = new ArrayList<>();
        for (final DataInput input : specification.getDataInput()) {
            final DataInputAssociation association = associations.get(input);
            final String variable = association == null || association.getSourceRef().isEmpty() ? null
                    : DataMapping.variable(association.getSourceRef().getFirst().getValue());
            inputs.add(new Input(DataMapping.name(input.getName(), input.getId()), optional.contains(input),
                    association, variable));
        }
        return inputs;
    }

    /**
     * @return the association of each data input that has one
     */
    private static Map<DataInput, DataInputAssociation> inputAssociations(final BusinessRuleTask task,
            final InputOutputSpecification specification) throws ProcessEngineException {
        final Map<DataInput, DataInputAssociation> associations = new HashMap<>();
        for (final DataInputAssociation association : task.getDataInputAssociation()) {
            DataMapping.validate(task, association);
            if (!(association.getTargetRef() instanceof final DataInput input)
                    || !specification.getDataInput().contains(input)) {
                throw DataMapping.invalid(task, "has a dataInputAssociation whose targetRef is no dataInput of its "
                        + "ioSpecification.");
            }
            if (!association.getSourceRef().isEmpty()
                    && DataMapping.variable(association.getSourceRef().getFirst().getValue()) == null) {
                throw DataMapping.invalid(task, "has a dataInputAssociation whose sourceRef is no dataObject, "
                        + "dataObjectReference or property.");
            }
            if (associations.put(input, association) != null) {
                throw DataMapping.invalid(task, "has several dataInputAssociations to input '"
                        + DataMapping.name(input.getName(), input.getId()) + "'.");
            }
        }
        return associations;
    }

    private static Collection<Output> outputs(final BusinessRuleTask task, final DataOutput result)
            throws ProcessEngineException {
        final Collection<Output> outputs = new ArrayList<>();
        for (final DataOutputAssociation association : task.getDataOutputAssociation()) {
            DataMapping.validate(task, association);
            if (!association.getSourceRef().isEmpty()
                    && !result.equals(association.getSourceRef().getFirst().getValue())) {
                throw DataMapping.invalid(task, "has a dataOutputAssociation whose sourceRef is not its dataOutput.");
            }
            final String variable = DataMapping.variable(association.getTargetRef());
            if (variable == null) {
                throw DataMapping.invalid(task, "has a dataOutputAssociation whose targetRef is no dataObject, "
                        + "dataObjectReference or property.");
            }
            outputs.add(new Output(association, variable));
        }
        return outputs;
    }

    /**
     * Checks what all data associations need: no assignment, at most one source and a source or a transformation.
     */
    private static void validate(final BusinessRuleTask task, final DataAssociation association)
            throws ProcessEngineException {
        if (!association.getAssignment().isEmpty()) {
            throw DataMapping.invalid(task, "has a data association with assignments, which are not supported.");
        }
        if (association.getSourceRef().size() > 1) {
            throw DataMapping.invalid(task, "has a data association with several sourceRefs.");
        }
        if (association.getSourceRef().isEmpty() && association.getTransformation() == null) {
            throw DataMapping.invalid(task, "has a data association without sourceRef and transformation.");
        }
    }

    /**
     * @return the name of the process variable an element declares, {@code null} if it declares none
     */
    private static String variable(final Object element) {
        return switch (element) {
        case final DataObject data -> DataMapping.name(data.getName(), data.getId());
        case final DataObjectReference reference -> DataMapping.name(reference.getName(), reference.getId());
        case final Property property -> DataMapping.name(property.getName(), property.getId());
        case null, default -> null;
        };
    }

    private static String name(final String name, final String id) {
        return name == null ? id : name;
    }

    /**
     * One input of the decision.
     *
     * @param name the name the decision sees it under
     * @param optional whether it is listed in {@code optionalInputRefs}
     * @param association its association, {@code null} without
     * @param variable the process variable the association copies, {@code null} without {@code sourceRef}
     */
    record Input(String name, boolean optional, DataInputAssociation association, String variable) {
    }

    /**
     * One copy of the result to a process variable.
     *
     * @param association the association
     * @param variable the name of the process variable
     */
    record Output(DataOutputAssociation association, String variable) {
    }
}
