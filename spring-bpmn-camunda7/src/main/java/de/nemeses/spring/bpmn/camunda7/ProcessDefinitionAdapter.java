package de.nemeses.spring.bpmn.camunda7;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import de.nemeses.spring.bpmn.camunda7.api.ProcessDefinitionApi;
import de.nemeses.spring.bpmn.camunda7.model.CountResultDto;
import de.nemeses.spring.bpmn.camunda7.model.ProcessDefinitionDiagramDto;
import de.nemeses.spring.bpmn.camunda7.model.ProcessDefinitionDto;
import de.nemeses.spring.bpmn.camunda7.model.ProcessInstanceWithVariablesDto;
import de.nemeses.spring.bpmn.camunda7.model.StartProcessInstanceDto;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.repository.NoSuchProcessDefinitionException;
import de.nemeses.spring.bpmn.repository.ProcessDefinition;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Process definitions ({@link ProcessDefinitionService}) and starting their instances
 * ({@link ProcessEngineService#startProcess}); ids, keys and versions as described in {@link DefinitionVersions}:
 * <ul>
 * <li>{@code GET /process-definition} and {@code GET /process-definition/count}: all versions, or the latest ones
 * with {@code latestVersion=true}, filtered by {@code key} and {@code processDefinitionId}; the list sorted by
 * {@code sortBy} {@code id}, {@code key}, {@code name} or {@code version} (default: key, then version) and paged by
 * {@code firstResult} and {@code maxResults};</li>
 * <li>{@code GET /process-definition/{id}} and {@code GET /process-definition/key/{key}}: one version, the latest for
 * a key;</li>
 * <li>{@code GET /process-definition/{id}/xml} and {@code GET /process-definition/key/{key}/xml}: its BPMN XML, the
 * whole document it was registered with;</li>
 * <li>{@code POST /process-definition/{id}/start} and {@code POST /process-definition/key/{key}/start}: starts an
 * instance with the typed {@code variables} ({@link TypedVariables}); returns them if
 * {@code withVariablesInReturn} is {@code true}.</li>
 * </ul>
 * Other parameters and body members ({@code businessKey}, {@code startInstructions}, ...) answer {@code 501}, as do
 * all other operations of the interface (default methods).
 */
@RestController
@SuppressWarnings("PMD.CouplingBetweenObjects")
class ProcessDefinitionAdapter implements ProcessDefinitionApi {

    private static final String LIST = "GET /process-definition";
    private static final String COUNT = "GET /process-definition/count";
    private static final String START_BY_ID = "POST /process-definition/{id}/start";
    private static final String START_BY_KEY = "POST /process-definition/key/{key}/start";
    private static final String KEY = "key";
    private static final String DEFINITION_ID = "processDefinitionId";
    private static final String LATEST_VERSION = "latestVersion";
    private static final Set<String> FILTERS = Set.of(KEY, DEFINITION_ID, LATEST_VERSION);

    private final ProcessDefinitionService definitions;
    private final DefinitionVersions versions;
    private final ProcessEngineService engine;
    private final TypedVariables variables;

    ProcessDefinitionAdapter(
            final ProcessDefinitionService definitions,
            final DefinitionVersions versions,
            final ProcessEngineService engine,
            final TypedVariables variables) {
        this.definitions = definitions;
        this.versions = versions;
        this.engine = engine;
        this.variables = variables;
    }

    @Override
    @SuppressWarnings({ "checkstyle:ParameterNumber", "PMD.ExcessiveParameterList", "PMD.LongVariable" })
    public ResponseEntity<List<ProcessDefinitionDto>> getProcessDefinitions(final String processDefinitionId,
            final String processDefinitionIdIn, final String name, final String nameLike, final String deploymentId,
            final String deployedAfter, final String deployedAt, final String key, final String keysIn,
            final String keyLike, final String category, final String categoryLike, final Integer version,
            final Boolean latestVersion, final String resourceName, final String resourceNameLike,
            final String startableBy, final Boolean active, final Boolean suspended, final String incidentId,
            final String incidentType, final String incidentMessage, final String incidentMessageLike,
            final String tenantIdIn, final Boolean withoutTenantId,
            final Boolean includeProcessDefinitionsWithoutTenantId, final String versionTag,
            final String versionTagLike, final Boolean withoutVersionTag, final Boolean startableInTasklist,
            final Boolean notStartableInTasklist, final Boolean startablePermissionCheck, final String sortBy,
            final String sortOrder, final Integer firstResult, final Integer maxResults,
            final HttpServletRequest servletRequest) {
        Camunda7Requests.supported(servletRequest, LIST, Set.of(KEY, DEFINITION_ID, LATEST_VERSION, "sortBy",
                "sortOrder", "firstResult", "maxResults"));
        final Comparator<ProcessDefinitionDto> order = ProcessDefinitionAdapter.order(sortBy, sortOrder);
        return ResponseEntity.ok(this.filter(key, processDefinitionId, latestVersion)
                .sorted(order)
                .skip(Camunda7Requests.first(firstResult))
                .limit(Camunda7Requests.max(maxResults))
                .toList());
    }

    @Override
    @SuppressWarnings({ "checkstyle:ParameterNumber", "PMD.ExcessiveParameterList", "PMD.LongVariable" })
    public ResponseEntity<CountResultDto> getProcessDefinitionsCount(final String processDefinitionId,
            final String processDefinitionIdIn, final String name, final String nameLike, final String deploymentId,
            final String deployedAfter, final String deployedAt, final String key, final String keysIn,
            final String keyLike, final String category, final String categoryLike, final Integer version,
            final Boolean latestVersion, final String resourceName, final String resourceNameLike,
            final String startableBy, final Boolean active, final Boolean suspended, final String incidentId,
            final String incidentType, final String incidentMessage, final String incidentMessageLike,
            final String tenantIdIn, final Boolean withoutTenantId,
            final Boolean includeProcessDefinitionsWithoutTenantId, final String versionTag,
            final String versionTagLike, final Boolean withoutVersionTag, final Boolean startableInTasklist,
            final Boolean notStartableInTasklist, final Boolean startablePermissionCheck,
            final HttpServletRequest servletRequest) {
        Camunda7Requests.supported(servletRequest, COUNT, FILTERS);
        return ResponseEntity.ok(new CountResultDto().count(
                this.filter(key, processDefinitionId, latestVersion).count()));
    }

    @Override
    public ResponseEntity<ProcessDefinitionDto> getProcessDefinition(final String id,
            final HttpServletRequest servletRequest)
            throws NoSuchProcessDefinitionException {
        return ResponseEntity.ok(this.versions.ids().dto(this.versions.retrieve(id)));
    }

    @Override
    public ResponseEntity<ProcessDefinitionDto> getProcessDefinitionByKey(final String key,
            final HttpServletRequest servletRequest)
            throws NoSuchProcessDefinitionException {
        return ResponseEntity.ok(this.versions.ids().dto(this.definitions.retrieveLatest(key)));
    }

    @Override
    public ResponseEntity<ProcessDefinitionDiagramDto> getProcessDefinitionBpmn20Xml(final String id,
            final HttpServletRequest servletRequest)
            throws NoSuchProcessDefinitionException {
        return ResponseEntity.ok(this.diagram(this.versions.retrieve(id)));
    }

    @Override
    public ResponseEntity<ProcessDefinitionDiagramDto> getProcessDefinitionBpmn20XmlByKey(final String key,
            final HttpServletRequest servletRequest)
            throws NoSuchProcessDefinitionException {
        return ResponseEntity.ok(this.diagram(this.definitions.retrieveLatest(key)));
    }

    @Override
    public ResponseEntity<ProcessInstanceWithVariablesDto> startProcessInstance(final String id,
            final StartProcessInstanceDto body, final HttpServletRequest servletRequest)
            throws NoSuchProcessDefinitionException, ProcessEngineException {
        return ResponseEntity.ok(this.start(START_BY_ID, this.versions.retrieve(id), body));
    }

    @Override
    public ResponseEntity<ProcessInstanceWithVariablesDto> startProcessInstanceByKey(final String key,
            final StartProcessInstanceDto body, final HttpServletRequest servletRequest)
            throws NoSuchProcessDefinitionException, ProcessEngineException {
        return ResponseEntity.ok(this.start(START_BY_KEY, this.definitions.retrieveLatest(key), body));
    }

    /**
     * @return the matching definitions, unsorted
     */
    private Stream<ProcessDefinitionDto> filter(final String key, final String id, final Boolean latestVersion) {
        final DefinitionVersions.DefinitionIds ids = this.versions.ids();
        final List<ProcessDefinition> latest = this.definitions.retrieveLatestAll();
        final List<ProcessDefinition> all = new ArrayList<>();
        for (final ProcessDefinition definition : latest) {
            if (key == null || key.equals(definition.name())) {
                all.addAll(Boolean.TRUE.equals(latestVersion) ? List.of(definition)
                        : this.versions.versions(definition.name()));
            }
        }
        return all.stream().map(ids::dto).filter(definition -> id == null || id.equals(definition.getId()));
    }

    private static Comparator<ProcessDefinitionDto> order(final String sortBy, final String sortOrder) {
        final Comparator<ProcessDefinitionDto> byKey = Comparator.comparing(ProcessDefinitionDto::getKey);
        final Comparator<ProcessDefinitionDto> byVersion = Comparator.comparing(ProcessDefinitionDto::getVersion);
        final Comparator<ProcessDefinitionDto> order = switch (sortBy == null ? KEY : sortBy) {
        case "id" -> Comparator.comparing(ProcessDefinitionDto::getId);
        case KEY -> byKey.thenComparing(byVersion);
        case "name" -> Comparator.comparing(ProcessDefinitionDto::getName).thenComparing(byVersion);
        case "version" -> byVersion.thenComparing(byKey);
        default -> throw Camunda7NotImplementedException.unsupported(LIST, "sortBy '" + sortBy + "'");
        };
        return "desc".equals(sortOrder) ? order.reversed() : order;
    }

    private ProcessDefinitionDiagramDto diagram(final ProcessDefinition definition) {
        return new ProcessDefinitionDiagramDto().id(this.versions.ids().idOf(definition))
                .bpmn20Xml(definition.bpmnXml());
    }

    private ProcessInstanceWithVariablesDto start(final String endpoint, final ProcessDefinition definition,
            final StartProcessInstanceDto request) throws ProcessEngineException {
        final StartProcessInstanceDto body = request == null ? new StartProcessInstanceDto() : request;
        final List<?> instructions = body.getStartInstructions();
        final Map<String, Boolean> unsupported = new LinkedHashMap<>();
        unsupported.put("businessKey", body.getBusinessKey() != null);
        unsupported.put("caseInstanceId", body.getCaseInstanceId() != null);
        unsupported.put("startInstructions", instructions != null && !instructions.isEmpty());
        unsupported.put("skipCustomListeners", Boolean.TRUE.equals(body.getSkipCustomListeners()));
        unsupported.put("skipIoMappings", Boolean.TRUE.equals(body.getSkipIoMappings()));
        Camunda7Requests.unsupportedMembers(endpoint, unsupported);
        final ProcessInstance instance = this.engine.startProcess(definition,
                this.variables.plain(endpoint, body.getVariables()));
        final ProcessInstanceWithVariablesDto started = new ProcessInstanceWithVariablesDto()
                .id(instance.id().toString())
                .definitionId(this.versions.ids().idOf(definition))
                .definitionKey(definition.name())
                .ended(instance.endDate() != null)
                .suspended(false)
                .links(List.of());
        if (Boolean.TRUE.equals(body.getWithVariablesInReturn())) {
            started.variables(this.variables.typed(instance.variables()));
        }
        return started;
    }
}
