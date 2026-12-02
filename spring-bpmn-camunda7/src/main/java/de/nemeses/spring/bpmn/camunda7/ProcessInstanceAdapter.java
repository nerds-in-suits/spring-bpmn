package de.nemeses.spring.bpmn.camunda7;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import de.nemeses.spring.bpmn.camunda7.api.ProcessInstanceApi;
import de.nemeses.spring.bpmn.camunda7.model.CountResultDto;
import de.nemeses.spring.bpmn.camunda7.model.PatchVariablesDto;
import de.nemeses.spring.bpmn.camunda7.model.ProcessInstanceDto;
import de.nemeses.spring.bpmn.camunda7.model.VariableValueDto;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstancePage;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessInstanceSort;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Running process instances ({@link ProcessInstanceRepository}) and their variables
 * ({@link ProcessEngineService#updateVariables}, as typed values of {@link TypedVariables}).
 * <p>
 * Like Camunda's runtime API, it serves only running instances: an ended instance is unknown ({@code 404}), because the
 * history endpoints, where Camunda keeps ended instances, are not implemented.
 * <ul>
 * <li>{@code GET /process-instance} and {@code GET /process-instance/count}: the running instances, optionally of one
 * {@code processDefinitionKey} (all versions), ordered by start date, paged by {@code firstResult} and
 * {@code maxResults};</li>
 * <li>{@code GET /process-instance/{id}}: one instance;</li>
 * <li>{@code GET /process-instance/{id}/variables} and {@code GET /process-instance/{id}/variables/{varName}}: all or
 * one variable; {@code 404} for a variable the instance does not have;</li>
 * <li>{@code PUT /process-instance/{id}/variables/{varName}}, {@code DELETE /process-instance/{id}/variables/{varName}}
 * and {@code POST /process-instance/{id}/variables} ({@code modifications} and {@code deletions}): change the
 * variables in one call of {@link ProcessEngineService#updateVariables} (merge mode, without the lock of the
 * instance); answer {@code 204 No Content}.</li>
 * </ul>
 * Other parameters (e.g. {@code sortBy}, {@code businessKey}) answer {@code 501}, as do all other operations of the
 * interface (default methods).
 */
@RestController
class ProcessInstanceAdapter implements ProcessInstanceApi {

    private static final String LIST = "GET /process-instance";
    private static final String COUNT = "GET /process-instance/count";
    private static final String SET_VARIABLE = "PUT /process-instance/{id}/variables/{varName}";
    private static final String MODIFY_VARIABLES = "POST /process-instance/{id}/variables";
    private static final String DEFINITION_KEY = "processDefinitionKey";

    private final ProcessEngineService engine;
    private final ProcessInstanceRepository instances;
    private final DefinitionVersions versions;
    private final TypedVariables typed;

    ProcessInstanceAdapter(
            final ProcessEngineService engine,
            final ProcessInstanceRepository instances,
            final DefinitionVersions versions,
            final TypedVariables typed) {
        this.engine = engine;
        this.instances = instances;
        this.versions = versions;
        this.typed = typed;
    }

    @Override
    @SuppressWarnings({ "checkstyle:ParameterNumber", "PMD.ExcessiveParameterList", "PMD.LongVariable" })
    public ResponseEntity<List<ProcessInstanceDto>> getProcessInstances(final String sortBy, final String sortOrder,
            final Integer firstResult, final Integer maxResults, final String processInstanceIds,
            final String businessKey, final String businessKeyLike, final String caseInstanceId,
            final String processDefinitionId, final String processDefinitionKey, final String processDefinitionKeyIn,
            final String processDefinitionKeyNotIn, final String deploymentId, final String superProcessInstance,
            final String subProcessInstance, final String superCaseInstance, final String subCaseInstance,
            final Boolean active, final Boolean suspended, final Boolean withIncident, final String incidentId,
            final String incidentType, final String incidentMessage, final String incidentMessageLike,
            final String tenantIdIn, final Boolean withoutTenantId, final Boolean processDefinitionWithoutTenantId,
            final String activityIdIn, final Boolean rootProcessInstances, final String rootProcessInstanceId,
            final Boolean leafProcessInstances, final String variables, final Boolean variableNamesIgnoreCase,
            final Boolean variableValuesIgnoreCase, final HttpServletRequest servletRequest) {
        Camunda7Requests.supported(servletRequest, LIST, Set.of(DEFINITION_KEY, "firstResult", "maxResults"));
        final int limit = Camunda7Requests.max(maxResults);
        if (limit == 0) {
            return ResponseEntity.ok(List.of());
        }
        final ProcessInstancePage page = this.instances.query(processDefinitionKey, true,
                ProcessInstanceSort.START_DATE, true, Camunda7Requests.first(firstResult), limit);
        final DefinitionVersions.DefinitionIds ids = this.versions.ids();
        return ResponseEntity.ok(page.items().stream().map(instance -> ProcessInstanceAdapter.dto(instance, ids))
                .toList());
    }

    @Override
    @SuppressWarnings({ "checkstyle:ParameterNumber", "PMD.ExcessiveParameterList", "PMD.LongVariable" })
    public ResponseEntity<CountResultDto> getProcessInstancesCount(final String processInstanceIds,
            final String businessKey, final String businessKeyLike, final String caseInstanceId,
            final String processDefinitionId, final String processDefinitionKey, final String processDefinitionKeyIn,
            final String processDefinitionKeyNotIn, final String deploymentId, final String superProcessInstance,
            final String subProcessInstance, final String superCaseInstance, final String subCaseInstance,
            final Boolean active, final Boolean suspended, final Boolean withIncident, final String incidentId,
            final String incidentType, final String incidentMessage, final String incidentMessageLike,
            final String tenantIdIn, final Boolean withoutTenantId, final Boolean processDefinitionWithoutTenantId,
            final String activityIdIn, final Boolean rootProcessInstances, final String rootProcessInstanceId,
            final Boolean leafProcessInstances, final String variables, final Boolean variableNamesIgnoreCase,
            final Boolean variableValuesIgnoreCase, final HttpServletRequest servletRequest) {
        Camunda7Requests.supported(servletRequest, COUNT, Set.of(DEFINITION_KEY));
        final ProcessInstancePage page = this.instances.query(processDefinitionKey, true,
                ProcessInstanceSort.START_DATE, true, 0, 1);
        return ResponseEntity.ok(new CountResultDto().count(page.total()));
    }

    @Override
    public ResponseEntity<ProcessInstanceDto> getProcessInstance(final String id,
            final HttpServletRequest servletRequest) throws NoSuchProcessInstanceException {
        return ResponseEntity.ok(ProcessInstanceAdapter.dto(this.running(id), this.versions.ids()));
    }

    @Override
    public ResponseEntity<Map<String, VariableValueDto>> getProcessInstanceVariables(final String id,
            final Boolean deserializeValues, final HttpServletRequest servletRequest)
            throws NoSuchProcessInstanceException {
        return ResponseEntity.ok(this.typed.typed(this.running(id).variables()));
    }

    @Override
    public ResponseEntity<VariableValueDto> getProcessInstanceVariable(final String id, final String varName,
            final Boolean deserializeValue, final HttpServletRequest servletRequest)
            throws NoSuchProcessInstanceException {
        final Map<String, Object> all = this.running(id).variables();
        if (!all.containsKey(varName)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Process instance " + id + " has no variable '" + varName + "'.");
        }
        return ResponseEntity.ok(this.typed.typed(all.get(varName)));
    }

    @Override
    public ResponseEntity<Void> setProcessInstanceVariable(final String id, final String varName,
            final VariableValueDto variableValueDto, final HttpServletRequest servletRequest)
            throws NoSuchProcessInstanceException, ProcessEngineException {
        final UUID instance = this.running(id).id();
        final Object value = this.typed.plain(SET_VARIABLE, varName, variableValueDto);
        this.engine.updateVariables(instance, Map.of(varName, value), false);
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Void> deleteProcessInstanceVariable(final String id, final String varName,
            final HttpServletRequest servletRequest) throws NoSuchProcessInstanceException, ProcessEngineException {
        this.engine.updateVariables(this.running(id).id(), TypedVariables.removals(List.of(varName)), false);
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Void> modifyProcessInstanceVariables(final String id,
            final PatchVariablesDto patchVariablesDto, final HttpServletRequest servletRequest)
            throws NoSuchProcessInstanceException, ProcessEngineException {
        final UUID instance = this.running(id).id();
        final PatchVariablesDto patch = patchVariablesDto == null ? new PatchVariablesDto() : patchVariablesDto;
        final List<String> deletions = patch.getDeletions();
        final Map<String, Object> changes = new HashMap<>(
                TypedVariables.removals(deletions == null ? List.of() : deletions));
        changes.putAll(this.typed.plain(MODIFY_VARIABLES, patch.getModifications()));
        this.engine.updateVariables(instance, changes, false);
        return ResponseEntity.noContent().build();
    }

    /**
     * @param id the id of the instance, as in the path
     * @return the running instance
     * @throws NoSuchProcessInstanceException if the id is not a UUID, the instance does not exist or has ended
     */
    private ProcessInstance running(final String id) throws NoSuchProcessInstanceException {
        final UUID uuid = Camunda7Requests.uuid(id, "process instance");
        final ProcessInstance instance = this.instances.retrieve(uuid);
        if (instance.endDate() != null) {
            throw new NoSuchProcessInstanceException(uuid);
        }
        return instance;
    }

    private static ProcessInstanceDto dto(final ProcessInstance instance, final DefinitionVersions.DefinitionIds ids) {
        return new ProcessInstanceDto()
                .id(instance.id().toString())
                .definitionId(ids.idOf(instance.processDefinition()))
                .definitionKey(instance.processDefinition().name())
                .ended(instance.endDate() != null)
                .suspended(false)
                .links(List.of());
    }
}
