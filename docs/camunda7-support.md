# Camunda 7 REST API support

Which endpoint groups of the Camunda 7 REST API (`engine-rest`, version 7.24) the module `spring-bpmn-camunda7` serves, and their limits.
One bullet per endpoint group (the tags of the OpenAPI specification), sorted alphabetically; one sentence per line.
The details are in the Javadoc of the adapter named in each bullet.
Every operation of the specification has a handler: operations without adapter, and unsupported parameters, body members and variable types (`TypedVariables`), answer `501 Not Implemented` as RFC 9457 problem detail naming the endpoint.
Errors are RFC 9457 problem details, not Camunda's own error format.
The endpoints are served below `spring.bpmn.camunda7.base-path`, not below the named-engine paths `/engine/{name}`.
The module only translates between the API and the engine; gaps of the engine are not filled here (see [`bpmn-support.md`](bpmn-support.md)).

## Endpoint groups

- Authorization: not supported.
- Batch: not supported.
- Condition: not supported, the engine has no conditional start events (#201).
- Decision Definition: not supported, the engine has no DMN.
- Decision Requirements Definition: not supported, the engine has no DMN.
- Deployment: `POST /deployment/create` deploys BPMN files if `spring.bpmn.rest.deployment-enabled` is `true` (`DeploymentAdapter`).
  Duplicate filtering is always on, the response has no deployment id, and other resources, tenants and activation times are not supported.
  The other endpoints are not supported, because the engine has no deployments.
- Engine: `GET /engine` answers one engine named `spring.bpmn.camunda7.engine-name` (`EngineAdapter`).
- Event Subscription: not supported.
- Execution: not supported.
- External Task: not supported.
- Filter: not supported.
- Group: not supported.
- Historic Activity Instance: not supported (#213).
- Historic Batch: not supported.
- Historic Decision Definition: not supported.
- Historic Decision Instance: not supported.
- Historic Decision Requirements Definition: not supported.
- Historic Detail: not supported.
- Historic External Task Log: not supported.
- Historic Identity Link Log: not supported.
- Historic Incident: not supported.
- Historic Job Log: not supported.
- Historic Process Definition: not supported.
- Historic Process Instance: not supported (#213).
- Historic Task Instance: not supported.
- Historic User Operation Log: not supported.
- Historic Variable Instance: not supported.
- History Cleanup: not supported.
- Identity: not supported.
- Incident: not supported.
- Job: not supported.
- Job Definition: not supported.
- Message: not supported (#202).
- Metrics: not supported.
- Migration: not supported.
- Modification: not supported.
- Process Definition: partially supported (`ProcessDefinitionAdapter`): list and count, read by id and key, BPMN XML by id and key, and start by id and key with typed variables.
  The key is the definition name, the version counts the versions by creation date, and the id is `<key>:<version>`.
  Deletion, suspension, forms, statistics, diagrams, tenants and restarts are not supported.
- Process Instance: partially supported (`ProcessInstanceAdapter`): list, count and read running instances, and read, set, modify and delete their variables.
  Ended instances are not found, as in Camunda's runtime API.
  Deletion (#118), suspension, modification, activity instances, business keys, binary variables and the `POST` queries are not supported.
- Process Instance Comment: not supported.
- Schema Log: not supported.
- Signal: not supported (#202).
- Task: partially supported (`TaskAdapter`): list, count and read the open user tasks of one process instance, and complete them with typed variables.
  Listing tasks without `processInstanceId` is not supported (#209).
  Assignees, candidates, claiming, delegation, forms, BPMN errors, escalations and the `POST` queries are not supported.
- Task Attachment: not supported.
- Task Comment: not supported.
- Task Identity Link: not supported.
- Task Local Variable: not supported.
- Task Variable: not supported.
- Telemetry: not supported.
- Tenant: not supported.
- User: not supported.
- Variable Instance: not supported.
- Version: `GET /version` answers `7.24.0` (`EngineAdapter`).

## Process definitions

How process definitions written for Camunda 7 run on the engine (`Camunda7BpmnPreProcessor`), one bullet per topic, sorted alphabetically.
Which BPMN elements are executed is in [`bpmn-support.md`](bpmn-support.md).
Extensions (`camunda:*`) not listed here are ignored.

- Async continuations, job priorities and retries: ignored; every step runs in a transaction of its own and is not retried.
- Call activities: `camunda:in` and `camunda:out` with `source` and `target` are supported, and `variables="all"` as the single mapping of both directions.
  Any other `variables="all"` and `sourceExpression` fail the step that takes the flow to the call activity.
  An expression as `calledElement` makes the document invalid.
  Business keys, `camunda:calledElementBinding` (the latest version is called), tenants, local variables and variable mapping delegates are ignored.
- Execution listeners and task listeners: ignored.
- Expressions: `${...}` and `#{...}` are evaluated as SpEL, not as JUEL.
  `empty`, method calls, beans and `execution` are not supported, and dividing integers yields an integer.
- Input and output parameters (`camunda:inputOutput`): ignored.
- Multi-instance loops: `camunda:collection` with a variable name, `camunda:elementVariable` and the `nrOf...` variables in the completion condition are supported.
  Any other expression as `camunda:collection` fails the step that takes the flow to the activity.
- Processes: registered under their `id`, not their `name`, so the id is the key as in Camunda.
  `isExecutable`, version tags, history time to live and candidate starters are ignored.
- Script tasks: SpEL only; other script languages, `camunda:resource` and `camunda:resultVariable` are not supported.
- Service tasks: `camunda:delegateExpression` with a bean name is supported; the bean must implement `BpmnNodeImplementation`, not `JavaDelegate`.
  `camunda:class`, `camunda:expression`, `camunda:type` (external tasks), connectors and other delegate expressions fail when the task is executed; field injection is ignored.
- User tasks: assignees, candidates, forms, due dates and priorities are ignored.
