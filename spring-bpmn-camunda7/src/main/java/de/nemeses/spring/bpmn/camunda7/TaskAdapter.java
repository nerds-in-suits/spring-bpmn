package de.nemeses.spring.bpmn.camunda7;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import de.nemeses.spring.bpmn.BpmnParseException;
import de.nemeses.spring.bpmn.BpmnParser;
import de.nemeses.spring.bpmn.ProcessDefinitionRegistrar;
import de.nemeses.spring.bpmn.camunda7.api.TaskApi;
import de.nemeses.spring.bpmn.camunda7.model.CompleteTaskDto;
import de.nemeses.spring.bpmn.camunda7.model.CountResultDto;
import de.nemeses.spring.bpmn.camunda7.model.TaskWithAttachmentAndCommentDto;
import de.nemeses.spring.bpmn.camunda7.model.VariableValueDto;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.model.bpmn20.FlowElement;
import de.nemeses.spring.bpmn.model.bpmn20.FlowNode;
import de.nemeses.spring.bpmn.model.bpmn20.Process;
import de.nemeses.spring.bpmn.model.bpmn20.RootElement;
import de.nemeses.spring.bpmn.model.bpmn20.SubProcess;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.NoSuchProcessStepException;
import de.nemeses.spring.bpmn.repository.ProcessDefinition;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.xml.bind.JAXBElement;

/**
 * Open user tasks ({@link ProcessEngineService#openUserTasks}, {@link ProcessEngineService#completeUserTask}): a task
 * is a pending step at a {@code userTask}, its id the id of the step, its {@code taskDefinitionKey} the id and its
 * {@code name} the name of the {@code userTask}.
 * <ul>
 * <li>{@code GET /task} and {@code GET /task/count}: the open user tasks of the process instance of the required
 * parameter {@code processInstanceId}, optionally of one {@code taskDefinitionKey}, oldest first, paged by
 * {@code firstResult} and {@code maxResults}; none for an unknown or ended instance. Without
 * {@code processInstanceId} they answer {@code 501}, because the engine cannot list user tasks across instances
 * (#209);</li>
 * <li>{@code GET /task/{id}}: one open user task; {@code 404} if there is no such open task;</li>
 * <li>{@code POST /task/{id}/complete}: completes it with the typed {@code variables} ({@link TypedVariables}), which
 * are added to or replace process variables; answers {@code 204 No Content}, or {@code 200 OK} with all variables of
 * the instance if {@code withVariablesInReturn} is {@code true}.</li>
 * </ul>
 * The engine has no assignees, candidates, priorities, due dates, forms or task variables, so those members are empty
 * and other parameters answer {@code 501}, as do all other operations of the interface (default methods).
 */
@RestController
@SuppressWarnings({ "PMD.CouplingBetweenObjects", "PMD.ExcessiveImports" })
class TaskAdapter implements TaskApi {

    private static final String LIST = "GET /task";
    private static final String COUNT = "GET /task/count";
    private static final String COMPLETE_TASK = "POST /task/{id}/complete";
    private static final String INSTANCE = "processInstanceId";
    private static final String DEFINITION_KEY = "taskDefinitionKey";
    private static final String ACROSS_INSTANCES = "listing tasks without processInstanceId (open user tasks across"
            + " process instances) is not supported yet, see"
            + " https://github.com/nerds-in-suits/spring-bpmn/issues/209";

    private final ProcessEngineService engine;
    private final ProcessInstanceRepository instances;
    private final ProcessStepRepository steps;
    private final DefinitionVersions versions;
    private final TypedVariables variables;
    private final BpmnParser parser;

    TaskAdapter(
            final ProcessEngineService engine,
            final ProcessInstanceRepository instances,
            final ProcessStepRepository steps,
            final DefinitionVersions versions,
            final TypedVariables variables,
            final BpmnParser parser) {
        this.engine = engine;
        this.instances = instances;
        this.steps = steps;
        this.versions = versions;
        this.variables = variables;
        this.parser = parser;
    }

    @Override
    @SuppressWarnings({ "checkstyle:ParameterNumber", "PMD.ExcessiveParameterList", "PMD.LongVariable" })
    public ResponseEntity<List<TaskWithAttachmentAndCommentDto>> getTasks(final String taskId,
            final String taskIdIn, final String processInstanceId, final String processInstanceIdIn,
            final String processInstanceBusinessKey, final String processInstanceBusinessKeyExpression,
            final String processInstanceBusinessKeyIn, final String processInstanceBusinessKeyLike,
            final String processInstanceBusinessKeyLikeExpression, final String processDefinitionId,
            final String processDefinitionKey, final String processDefinitionKeyIn,
            final String processDefinitionName, final String processDefinitionNameLike, final String executionId,
            final String caseInstanceId, final String caseInstanceBusinessKey,
            final String caseInstanceBusinessKeyLike, final String caseDefinitionId, final String caseDefinitionKey,
            final String caseDefinitionName, final String caseDefinitionNameLike, final String caseExecutionId,
            final String activityInstanceIdIn, final String tenantIdIn, final Boolean withoutTenantId,
            final String assignee, final String assigneeExpression, final String assigneeLike,
            final String assigneeLikeExpression, final String assigneeIn, final String assigneeNotIn,
            final String owner, final String ownerExpression, final String candidateGroup,
            final String candidateGroupLike, final String candidateGroupExpression, final String candidateUser,
            final String candidateUserExpression, final Boolean includeAssignedTasks, final String involvedUser,
            final String involvedUserExpression, final Boolean assigned, final Boolean unassigned,
            final String taskDefinitionKey, final String taskDefinitionKeyIn, final String taskDefinitionKeyNotIn,
            final String taskDefinitionKeyLike, final String name, final String nameNotEqual, final String nameLike,
            final String nameNotLike, final String description, final String descriptionLike, final Integer priority,
            final Integer maxPriority, final Integer minPriority, final String dueDate, final String dueDateExpression,
            final String dueAfter, final String dueAfterExpression, final String dueBefore,
            final String dueBeforeExpression, final Boolean withoutDueDate, final String followUpDate,
            final String followUpDateExpression, final String followUpAfter, final String followUpAfterExpression,
            final String followUpBefore, final String followUpBeforeExpression,
            final String followUpBeforeOrNotExistent, final String followUpBeforeOrNotExistentExpression,
            final String createdOn, final String createdOnExpression, final String createdAfter,
            final String createdAfterExpression, final String createdBefore, final String createdBeforeExpression,
            final String updatedAfter, final String updatedAfterExpression, final String delegationState,
            final String candidateGroups, final String candidateGroupsExpression, final Boolean withCandidateGroups,
            final Boolean withoutCandidateGroups, final Boolean withCandidateUsers,
            final Boolean withoutCandidateUsers, final Boolean active, final Boolean suspended,
            final String taskVariables, final String processVariables, final String caseInstanceVariables,
            final Boolean variableNamesIgnoreCase, final Boolean variableValuesIgnoreCase, final String parentTaskId,
            final Boolean withCommentAttachmentInfo, final Boolean withTaskVariablesInReturn,
            final Boolean withTaskLocalVariablesInReturn, final String sortBy, final String sortOrder,
            final Integer firstResult, final Integer maxResults, final HttpServletRequest servletRequest)
            throws ProcessEngineException {
        TaskAdapter.check(servletRequest, LIST, processInstanceId,
                Set.of(INSTANCE, DEFINITION_KEY, "firstResult", "maxResults"));
        return ResponseEntity.ok(this.open(processInstanceId, taskDefinitionKey)
                .skip(Camunda7Requests.first(firstResult))
                .limit(Camunda7Requests.max(maxResults))
                .toList());
    }

    @Override
    @SuppressWarnings({ "checkstyle:ParameterNumber", "PMD.ExcessiveParameterList", "PMD.LongVariable" })
    public ResponseEntity<CountResultDto> getTasksCount(final String taskId, final String taskIdIn,
            final String processInstanceId, final String processInstanceIdIn,
            final String processInstanceBusinessKey, final String processInstanceBusinessKeyExpression,
            final String processInstanceBusinessKeyIn, final String processInstanceBusinessKeyLike,
            final String processInstanceBusinessKeyLikeExpression, final String processDefinitionId,
            final String processDefinitionKey, final String processDefinitionKeyIn,
            final String processDefinitionName, final String processDefinitionNameLike, final String executionId,
            final String caseInstanceId, final String caseInstanceBusinessKey,
            final String caseInstanceBusinessKeyLike, final String caseDefinitionId, final String caseDefinitionKey,
            final String caseDefinitionName, final String caseDefinitionNameLike, final String caseExecutionId,
            final String activityInstanceIdIn, final String tenantIdIn, final Boolean withoutTenantId,
            final String assignee, final String assigneeExpression, final String assigneeLike,
            final String assigneeLikeExpression, final String assigneeIn, final String assigneeNotIn,
            final String owner, final String ownerExpression, final String candidateGroup,
            final String candidateGroupLike, final String candidateGroupExpression, final String candidateUser,
            final String candidateUserExpression, final Boolean includeAssignedTasks, final String involvedUser,
            final String involvedUserExpression, final Boolean assigned, final Boolean unassigned,
            final String taskDefinitionKey, final String taskDefinitionKeyIn, final String taskDefinitionKeyNotIn,
            final String taskDefinitionKeyLike, final String name, final String nameNotEqual, final String nameLike,
            final String nameNotLike, final String description, final String descriptionLike, final Integer priority,
            final Integer maxPriority, final Integer minPriority, final String dueDate, final String dueDateExpression,
            final String dueAfter, final String dueAfterExpression, final String dueBefore,
            final String dueBeforeExpression, final Boolean withoutDueDate, final String followUpDate,
            final String followUpDateExpression, final String followUpAfter, final String followUpAfterExpression,
            final String followUpBefore, final String followUpBeforeExpression,
            final String followUpBeforeOrNotExistent, final String followUpBeforeOrNotExistentExpression,
            final String createdOn, final String createdOnExpression, final String createdAfter,
            final String createdAfterExpression, final String createdBefore, final String createdBeforeExpression,
            final String updatedAfter, final String updatedAfterExpression, final String delegationState,
            final String candidateGroups, final String candidateGroupsExpression, final Boolean withCandidateGroups,
            final Boolean withoutCandidateGroups, final Boolean withCandidateUsers,
            final Boolean withoutCandidateUsers, final Boolean active, final Boolean suspended,
            final String taskVariables, final String processVariables, final String caseInstanceVariables,
            final Boolean variableNamesIgnoreCase, final Boolean variableValuesIgnoreCase, final String parentTaskId,
            final Boolean withCommentAttachmentInfo, final Boolean withTaskVariablesInReturn,
            final Boolean withTaskLocalVariablesInReturn, final HttpServletRequest servletRequest)
            throws ProcessEngineException {
        TaskAdapter.check(servletRequest, COUNT, processInstanceId, Set.of(INSTANCE, DEFINITION_KEY));
        return ResponseEntity.ok(new CountResultDto().count(this.open(processInstanceId, taskDefinitionKey).count()));
    }

    @Override
    public ResponseEntity<TaskWithAttachmentAndCommentDto> getTask(final String id,
            final HttpServletRequest servletRequest)
            throws NoSuchProcessStepException, NoSuchProcessInstanceException, ProcessEngineException {
        final UUID stepId = Camunda7Requests.uuid(id, "task");
        final ProcessStep step = this.steps.retrieve(stepId);
        final boolean open = this.engine.openUserTasks(step.processInstanceId()).stream()
                .anyMatch(task -> task.id().equals(stepId));
        if (!open) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No open user task found with id '" + id + "'");
        }
        final ProcessInstance instance = this.instances.retrieve(step.processInstanceId());
        return ResponseEntity.ok(this.dto(step, instance, this.names(instance.processDefinition()),
                this.versions.ids()));
    }

    @Override
    public ResponseEntity<Map<String, VariableValueDto>> complete(final String id,
            final CompleteTaskDto completeTaskDto, final HttpServletRequest servletRequest)
            throws NoSuchProcessStepException, NoSuchProcessInstanceException, ProcessEngineException {
        final UUID stepId = Camunda7Requests.uuid(id, "task");
        final CompleteTaskDto body = completeTaskDto == null ? new CompleteTaskDto() : completeTaskDto;
        final ProcessStep step = this.steps.retrieve(stepId);
        this.engine.completeUserTask(stepId, this.variables.plain(COMPLETE_TASK, body.getVariables()));
        if (Boolean.TRUE.equals(body.getWithVariablesInReturn())) {
            return ResponseEntity.ok(this.variables.typed(
                    this.instances.retrieve(step.processInstanceId()).variables()));
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * Requires {@code processInstanceId} (#209) and rejects unsupported parameters.
     */
    private static void check(final HttpServletRequest request, final String endpoint,
            final String processInstanceId, final Set<String> supported) {
        if (processInstanceId == null) {
            throw Camunda7NotImplementedException.unsupported(endpoint, ACROSS_INSTANCES);
        }
        Camunda7Requests.supported(request, endpoint, supported);
    }

    /**
     * @return the open user tasks of the instance, oldest first; none if the id is not a UUID or the instance does not
     *         exist
     */
    private Stream<TaskWithAttachmentAndCommentDto> open(final String processInstanceId,
            final String taskDefinitionKey) throws ProcessEngineException {
        final UUID id;
        final ProcessInstance instance;
        try {
            id = Camunda7Requests.uuid(processInstanceId, "process instance");
            instance = this.instances.retrieve(id);
        } catch (final ResponseStatusException | NoSuchProcessInstanceException e) {
            return Stream.empty();
        }
        final Collection<ProcessStep> open = this.engine.openUserTasks(id);
        if (open.isEmpty()) {
            return Stream.empty();
        }
        final Map<String, String> names = this.names(instance.processDefinition());
        final DefinitionVersions.DefinitionIds ids = this.versions.ids();
        return open.stream()
                .filter(step -> taskDefinitionKey == null || taskDefinitionKey.equals(step.nodeId()))
                .sorted(Comparator.comparing(ProcessStep::startDate))
                .map(step -> this.dto(step, instance, names, ids));
    }

    private TaskWithAttachmentAndCommentDto dto(final ProcessStep step, final ProcessInstance instance,
            final Map<String, String> names, final DefinitionVersions.DefinitionIds ids) {
        return new TaskWithAttachmentAndCommentDto()
                .id(step.id().toString())
                .name(names.get(step.nodeId()))
                .created(Camunda7Requests.date(step.startDate()))
                .processInstanceId(instance.id().toString())
                .processDefinitionId(ids.idOf(instance.processDefinition()))
                .taskDefinitionKey(step.nodeId())
                .suspended(false)
                .attachment(false)
                .comment(false);
    }

    /**
     * @return the names of the flow nodes of the process of the definition by node id, including those inside
     *         (nested) sub-processes; nodes without name are missing
     */
    private Map<String, String> names(final ProcessDefinition definition) throws ProcessEngineException {
        try {
            final Map<String, String> names = new HashMap<>();
            for (final JAXBElement<? extends RootElement> element : this.parser.parse(new ByteArrayInputStream(
                    definition.bpmnXml().getBytes(StandardCharsets.UTF_8))).getRootElement()) {
                if (element.getValue() instanceof final Process process
                        && definition.name().equals(ProcessDefinitionRegistrar.processName(process))) {
                    TaskAdapter.collect(process.getFlowElement(), names);
                }
            }
            return names;
        } catch (final BpmnParseException e) {
            throw new ProcessEngineException("Cannot parse process definition '" + definition.name() + "'.", e);
        }
    }

    private static void collect(final List<JAXBElement<? extends FlowElement>> elements,
            final Map<String, String> names) {
        for (final JAXBElement<? extends FlowElement> element : elements) {
            if (element.getValue() instanceof final FlowNode node && node.getName() != null) {
                names.put(node.getId(), node.getName());
            }
            if (element.getValue() instanceof final SubProcess subProcess) {
                TaskAdapter.collect(subProcess.getFlowElement(), names);
            }
        }
    }
}
