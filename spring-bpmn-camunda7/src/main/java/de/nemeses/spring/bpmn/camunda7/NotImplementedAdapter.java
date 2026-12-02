package de.nemeses.spring.bpmn.camunda7;

import java.util.Optional;

import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.NativeWebRequest;

import de.nemeses.spring.bpmn.camunda7.api.AuthorizationApi;
import de.nemeses.spring.bpmn.camunda7.api.BatchApi;
import de.nemeses.spring.bpmn.camunda7.api.ConditionApi;
import de.nemeses.spring.bpmn.camunda7.api.DecisionDefinitionApi;
import de.nemeses.spring.bpmn.camunda7.api.DecisionRequirementsDefinitionApi;
import de.nemeses.spring.bpmn.camunda7.api.EventSubscriptionApi;
import de.nemeses.spring.bpmn.camunda7.api.ExecutionApi;
import de.nemeses.spring.bpmn.camunda7.api.ExternalTaskApi;
import de.nemeses.spring.bpmn.camunda7.api.FilterApi;
import de.nemeses.spring.bpmn.camunda7.api.GroupApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricActivityInstanceApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricBatchApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricDecisionDefinitionApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricDecisionInstanceApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricDecisionRequirementsDefinitionApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricDetailApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricExternalTaskLogApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricIdentityLinkLogApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricIncidentApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricJobLogApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricProcessDefinitionApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricProcessInstanceApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricTaskInstanceApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricUserOperationLogApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoricVariableInstanceApi;
import de.nemeses.spring.bpmn.camunda7.api.HistoryCleanupApi;
import de.nemeses.spring.bpmn.camunda7.api.IdentityApi;
import de.nemeses.spring.bpmn.camunda7.api.IncidentApi;
import de.nemeses.spring.bpmn.camunda7.api.JobApi;
import de.nemeses.spring.bpmn.camunda7.api.JobDefinitionApi;
import de.nemeses.spring.bpmn.camunda7.api.MessageApi;
import de.nemeses.spring.bpmn.camunda7.api.MetricsApi;
import de.nemeses.spring.bpmn.camunda7.api.MigrationApi;
import de.nemeses.spring.bpmn.camunda7.api.ModificationApi;
import de.nemeses.spring.bpmn.camunda7.api.ProcessInstanceCommentApi;
import de.nemeses.spring.bpmn.camunda7.api.SchemaLogApi;
import de.nemeses.spring.bpmn.camunda7.api.SignalApi;
import de.nemeses.spring.bpmn.camunda7.api.TaskAttachmentApi;
import de.nemeses.spring.bpmn.camunda7.api.TaskCommentApi;
import de.nemeses.spring.bpmn.camunda7.api.TaskIdentityLinkApi;
import de.nemeses.spring.bpmn.camunda7.api.TaskLocalVariableApi;
import de.nemeses.spring.bpmn.camunda7.api.TaskVariableApi;
import de.nemeses.spring.bpmn.camunda7.api.TelemetryApi;
import de.nemeses.spring.bpmn.camunda7.api.TenantApi;
import de.nemeses.spring.bpmn.camunda7.api.UserApi;
import de.nemeses.spring.bpmn.camunda7.api.VariableInstanceApi;

/**
 * Serves the endpoint groups of the Camunda 7 REST API that have no counterpart in the engine (history, jobs, external
 * tasks, incidents, messages, signals, identity, authorization, filters, batches, DMN, ...): the default methods of
 * their generated interfaces answer every operation with {@code 501 Not Implemented}
 * ({@link Camunda7NotImplementedException}), so no endpoint of the specification is left out or faked.
 * <p>
 * An endpoint group that gains an adapter is removed from this class and implemented by its own adapter.
 */
@RestController
@SuppressWarnings({ "checkstyle:ClassFanOutComplexity", "PMD.CouplingBetweenObjects", "PMD.ExcessiveImports" })
class NotImplementedAdapter implements AuthorizationApi, BatchApi, ConditionApi, DecisionDefinitionApi,
        DecisionRequirementsDefinitionApi, EventSubscriptionApi, ExecutionApi, ExternalTaskApi, FilterApi, GroupApi,
        HistoricActivityInstanceApi, HistoricBatchApi, HistoricDecisionDefinitionApi, HistoricDecisionInstanceApi,
        HistoricDecisionRequirementsDefinitionApi, HistoricDetailApi, HistoricExternalTaskLogApi,
        HistoricIdentityLinkLogApi, HistoricIncidentApi, HistoricJobLogApi, HistoricProcessDefinitionApi,
        HistoricProcessInstanceApi, HistoricTaskInstanceApi, HistoricUserOperationLogApi, HistoricVariableInstanceApi,
        HistoryCleanupApi, IdentityApi, IncidentApi, JobApi, JobDefinitionApi, MessageApi, MetricsApi, MigrationApi,
        ModificationApi, ProcessInstanceCommentApi, SchemaLogApi, SignalApi, TaskAttachmentApi, TaskCommentApi,
        TaskIdentityLinkApi, TaskLocalVariableApi, TaskVariableApi, TelemetryApi, TenantApi, UserApi,
        VariableInstanceApi {

    /**
     * Resolves the conflicting default methods of the interfaces; the generated default methods do not use it.
     */
    @Override
    public Optional<NativeWebRequest> getRequest() {
        return Optional.empty();
    }
}
