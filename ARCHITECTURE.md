# Architecture

Software architecture of `spring-bpmn`, a BPMN 2.0 process engine for Spring Boot.
Read this before changing module structure or key types.
Build, style and documentation rules are in `AGENTS.md`.
Which BPMN elements are executed, and their limits, is in [`docs/bpmn-support.md`](docs/bpmn-support.md).
Which endpoints of the Camunda 7 REST API are served, and their limits, is in [`docs/camunda7-support.md`](docs/camunda7-support.md).
Which DMN elements are evaluated, and their limits, is in [`docs/dmn-support.md`](docs/dmn-support.md).
The behaviour of each type is described in its Javadoc; this file only says what a type is for.

## Goal

`spring-bpmn` reads and interprets BPMN 2.0 files and executes the processes.
It delegates scheduling and execution of work to `spring-tasks`.
It stores models and history through its repository API (`de.nemeses.spring.bpmn.repository`).

## Modules and dependency directions

```text
spring-bpmn ──> spring-tasks   <── spring-tasks-jpa
     ^
     ├─────── spring-bpmn-dmn  <── spring-bpmn-repository-jpa (optional)
     ├─────── spring-bpmn-repository-jpa
     └─────── spring-bpmn-rest <── spring-bpmn-ui
                               <── spring-bpmn-camunda7
```

An arrow points from the dependent module to the module it depends on.
Implementation modules depend on their API module, never the other way round.
`spring-bpmn` depends only on the API module `spring-tasks` and contains the repository API itself.
The application chooses the concrete backends by adding implementation modules to its classpath.

| Module | Responsibility |
|--------|----------------|
| `conventions` | Checkstyle/PMD/SpotBugs rulesets and Eclipse prefs. Independent POM. |
| `spring-bpmn` | Parses BPMN documents, registers process definitions and executes process instances on `spring-tasks`; contains the repository API. |
| `spring-bpmn-camunda7` | Camunda 7 REST API (`engine-rest` 7.24, generated from its OpenAPI specification) on the engine through adapters, secured like `spring-bpmn-rest`; unmapped endpoints answer `501`. |
| `spring-bpmn-demo` | Runnable demo application (executable jar) with all modules, H2 and sample processes; not a library. |
| `spring-bpmn-dmn` | Parses DMN documents, registers their decisions and evaluates them; contains its own repository API. |
| `spring-bpmn-repository-jpa` | JPA implementation of the repository API of `spring-bpmn` and, if on the classpath, `spring-bpmn-dmn`. |
| `spring-bpmn-rest` | REST API (JSON) for process definitions, process instances with their steps, and user tasks, secured with Spring Security. |
| `spring-bpmn-ui` | Single page web UI (Alpine.js, static resources) on the REST API of `spring-bpmn-rest`. |
| `spring-tasks` | API and core to schedule and execute tasks (`TaskService`, `TaskImplementation`, `TaskPersistence`). |
| `spring-tasks-jpa` | `TaskPersistence` in a JPA table. |

## Key types

One bullet per type, sorted alphabetically.
Package-private helpers are listed when they hold engine behaviour.

### `de.nemeses.spring.bpmn` (module `spring-bpmn`)

- `BpmnParser`: unmarshals and schema-validates BPMN documents into the generated JAXB model (`BpmnParseException`), after passing them through all `BpmnPreProcessor` beans.
- `BpmnPreProcessor`: beans that change every BPMN document before it is parsed, in their `@Order`; the stored XML stays unchanged.
- `ConfiguredLocationsProcessDefinitionSource`: the default `ProcessDefinitionSource`, reading `spring.bpmn.process-definition-locations`.
- `ProcessDefinitionAutoConfiguration`: component-scans the package and `exec` with its invoker sub-packages, but not the sub-packages of other modules (`repository.jpa`, `rest`); needs a `ProcessDefinitionService`, `ProcessInstanceRepository`, `ProcessStepRepository` and `TaskService` bean.
- `ProcessDefinitionDeployer`: registers a new version of a process definition, unless it is unchanged, and publishes a `ProcessDefinitionRegisteredEvent` in the same transaction; used by everything that deploys BPMN documents.
- `ProcessDefinitionRegistrar`: registers every `process` of every `ProcessDefinitionSource` document on startup, skipping unchanged ones.
- `ProcessDefinitionSource`: contributes BPMN documents to register.
- `XsltBpmnPreProcessor`: abstract `BpmnPreProcessor` that transforms the document with the XSLT stylesheet of its subclass.

### `de.nemeses.spring.bpmn.camunda7` (module `spring-bpmn-camunda7`)

- `api.*Api`, `model.*`: Spring MVC interfaces (one per endpoint group) and models generated at build time from `org.camunda.bpm:camunda-engine-rest-openapi`; every default method throws `Camunda7NotImplementedException`.
- `Camunda7AutoConfiguration`: registers the adapters in a servlet web application with a `ProcessEngineService` and prefixes their paths with `spring.bpmn.camunda7.base-path`; fails the startup without Spring Security like `BpmnRestAutoConfiguration`.
- `Camunda7BpmnAutoConfiguration`: registers `Camunda7BpmnPreProcessor`, also without web server.
- `Camunda7BpmnPreProcessor`: transforms Camunda 7 process definitions to the dialect of the engine with an XSLT stylesheet.
- `Camunda7ExceptionHandler`: maps the exceptions of the adapters to RFC 9457 problem details like `BpmnRestExceptionHandler`.
- `Camunda7NotImplementedException`: `501 Not Implemented` problem detail naming the endpoint and what of it is not implemented.
- `Camunda7Properties`: the `spring.bpmn.camunda7.*` settings.
- `Camunda7SecurityConfiguration`: the replaceable chain `camunda7SecurityFilterChain` for `<base-path>/**`, built from the `spring.bpmn.rest.security.*` properties; endpoints without authority property need an authenticated user.
- `DefinitionVersions`: Camunda ids (`<key>:<version>`), keys and version numbers of the process definition versions.
- `DeploymentAdapter`, `EngineAdapter`, `ProcessDefinitionAdapter`, `ProcessInstanceAdapter`, `TaskAdapter`: the adapters of the supported endpoint groups, calling `ProcessEngineService`, `ProcessDefinitionService`, the repositories and `BpmnParser`.
- `NotImplementedAdapter`: implements the interfaces of all endpoint groups without adapter, whose default methods answer `501`.
- `TypedVariables`: converts Camunda typed variables to and from the JSON values of the engine.

### `de.nemeses.spring.bpmn.demo` (module `spring-bpmn-demo`)

- `AssessClaim`, `CheckOrder`, `Greet`, `NotifyCustomer`: the `BpmnNodeImplementation` beans `assessClaim`, `checkOrder`, `greet` and `notifyCustomer` of the sample processes.
- `DemoApplication`: the `@SpringBootApplication` main class; imports `TaskConfiguration`.
- `DemoUsers`: the in-memory users `viewer` (read only) and `admin` (all authorities) of the REST API and the UI.
- `UiUrlLogger`: logs the UI and REST URLs once the web server listens.

### `de.nemeses.spring.bpmn.dmn` (module `spring-bpmn-dmn`)

- `ConfiguredLocationsDecisionDefinitionSource`: the default `DecisionDefinitionSource`, reading `spring.bpmn.dmn.decision-definition-locations`.
- `DecisionDefinitionRegistrar`: registers every `decision` of every `DecisionDefinitionSource` document on startup, skipping unchanged ones.
- `DecisionDefinitionSource`: contributes DMN documents to register.
- `DmnAutoConfiguration`: registers the beans of the module if there is a `ConditionEvaluator`; needs a `DecisionDefinitionService` bean.
- `DmnParser`: unmarshals and schema-validates DMN documents into the generated JAXB model (`DmnParseException`), after passing them through all `DmnPreProcessor` beans.
- `DmnPreProcessor`: beans that change every DMN document before it is parsed, in their `@Order`; the stored XML stays unchanged.
- `DmnProperties`: the `spring.bpmn.dmn.*` settings.
- `DmnVersionPreProcessor`: the first `DmnPreProcessor`, converting DMN 1.1 to 1.5 documents to DMN 1.6.
- `XsltDmnPreProcessor`: abstract `DmnPreProcessor` that transforms the document with the XSLT stylesheet of its subclass.

### `de.nemeses.spring.bpmn.dmn.exec` (module `spring-bpmn-dmn`)

- `BusinessRuleTaskInvoker`: executes a `businessRuleTask` by evaluating the decision named by `spring:decision` through the `TaskRunner` of the engine; registered by `DmnAutoConfiguration` if there is a `TaskRunner`.
- `DataMapping`: the validated `ioSpecification` and data associations of a `businessRuleTask`.
- `DecisionEvaluation`: one evaluation of a decision with the decisions it requires.
- `DecisionService`: public entry to evaluate the latest version of a decision by name.
- `DecisionTableEvaluation`: matches the rules of a decision table and applies its hit policy.

### `de.nemeses.spring.bpmn.dmn.feel` (module `spring-bpmn-dmn`)

- `FeelArithmetic`: the FEEL arithmetic with exact decimals, dates, times and durations.
- `FeelComparison`: the FEEL comparisons and equality.
- `FeelConverter`: converts FEEL expressions and unary tests to SpEL; entry point of the FEEL conversion.
- `FeelDmnPreProcessor`: the last `DmnPreProcessor`, converting the FEEL expressions of the decisions to SpEL when the document is parsed, so unsupported FEEL fails on registration; marks them with an internal `expressionLanguage` and keeps their FEEL text for error messages.
- `FeelExpressionConverter`: converts the FEEL operators for `FeelConverter`.
- `FeelFunctions`: the static methods that the converted SpEL calls as `#feel$<name>` functions.
- `FeelPrimaryConverter`: converts FEEL literals, lists, names and the supported functions for `FeelConverter`.
- `FeelScanner`: reads the tokens of a FEEL text.
- `FeelTemporals`: parses FEEL dates, times and durations into `java.time` values, also strings that meet them, and reads their properties.

### `de.nemeses.spring.bpmn.dmn.model.*` (module `spring-bpmn-dmn`, generated)

- Generated by XJC like the BPMN model, from the DMN 1.6 XSDs in `spring-bpmn-dmn/src/main/resources/xsd/dmn`, bindings `spring-bpmn-dmn/src/main/xjb/dmn.xjb`.

### `de.nemeses.spring.bpmn.dmn.repository` (module `spring-bpmn-dmn`)

- `DecisionDefinition`: one registered version of a decision (name, DMN XML, MD5 hash).
- `DecisionDefinitionService`: registers and retrieves decision definition versions.
- `NoSuchDecisionDefinitionException`: checked "not found" exception of the service.

### `de.nemeses.spring.bpmn.dmn.repository.jpa` (module `spring-bpmn-repository-jpa`)

- `DecisionDefinitionEntity`: table `spring_bpmn_decision_definition`.
- `JpaDecisionDefinitionService`: the JPA implementation of `DecisionDefinitionService`.
- `JpaDmnRepositoryAutoConfiguration`: registers it and its entity if `spring-bpmn-dmn` is on the classpath and there is an `EntityManagerFactory`.

### `de.nemeses.spring.bpmn.exec` (module `spring-bpmn`)

- `BpmnNodeContext`: what a `BpmnNodeImplementation` sees of its node; collects variable changes (implemented by `task.NodeContext`).
- `BpmnNodeExecutor`: the `bpmnNodeTask` task bean (payload: the step id); executes one `ProcessStep` per task in one transaction under a lock on the instance with `Invoker.execute` for the node type and triggers the target nodes of the flows taken; `failed` records the failure of a step on it; `completeUserTask` executes a waiting `userTask` step the same way with the variables passed from outside; `executeOn` runs other work on a pending step the same way, e.g. a boundary timer; while a step runs, the MDC holds `pid` (process instance id) and `step` (step id).
- `BpmnNodeImplementation`: application code bound to a `serviceTask` by bean name.
- `ConditionEvaluator`: evaluates `conditionExpression`s and loop conditions as SpEL.
- `EventDefinitions`: finds the start events of a process or sub-process and the event definitions of an event.
- `EventNames`: builds the event names `bpmn:message:<id>` and `bpmn:signal:<id>` of messages and signals, identified by the id of their root element, for the waiting tasks of `TaskService`.
- `FlowSelector`: selects the outgoing sequence flows of a node.
- `Invoker`: triggers (`trigger()`, when a node is reached: creates its steps and schedules their tasks) and executes (`execute()`, runs a pending step) the flow nodes of one type (`nodeType()`, exact class); at most one bean per type. The implementations live in the sub-packages below.
- `InvokerEnhancer`: wraps invokers in another `Invoker` of the same node type where needed (e.g. a loop around an activity); all enhancer beans are injected into `InvokerRegistry`, which passes every invoker through each of them in their `@Order`.
- `InvokerRegistry`: collects the `Invoker` beans by node type, enhanced by all `InvokerEnhancer` beans, and triggers nodes through them; used by `BpmnNodeExecutor`, `ProcessEngineService` and `NodeTrigger`.
- `JoinTokens`: decides by the BPMN rule of the inclusive gateway whether a token can still arrive at the join of an inclusive or complex gateway, and whether such a join can continue.
- `NodeExecution`: the step an `Invoker` executes (instance, step, flows, expression language, flow scope, loop instance, completion variables of a user task); completes steps, marks the steps joined by a complex gateway and tells whether a token can still arrive at a join.
- `NodeTrigger`: how an `Invoker` reaches its node (instance, incoming flow, scope, loop data); creates and schedules steps, also for a time, finds the boundary events of the node and triggers other nodes.
- `ProcessDefinitionModelCache`: keeps the parsed BPMN document of each process definition, keyed by name and creation date, held softly; used by `ProcessEngineService` and `BpmnNodeExecutor` instead of parsing `bpmnXml` again.
- `ProcessEngineException`: checked exception of all engine operations.
- `ProcessEngineService`: public entry to start process instances (at the start events without event definition, or at a given one), to deliver messages and broadcast signals (`deliverMessage`, `broadcastSignal`), to list (per instance, or paged across all running instances) and complete their open user tasks and to update their variables (merge or replace, without the instance lock).
- `ProcessInstanceEnd`: ends an instance once a top-level end event was reached and no step is pending, and resumes a waiting call activity step; used by the end event and by a complex gateway finishing its reset.
- `ProcessNavigator`: finds flow nodes and sequence flows in a process, including nested sub-processes.
- `StepTransactions`: runs the execution of a step in a transaction of the application's transaction manager.
- `SubProcessScopes`: triggers the target nodes of the flows taken in their scope, schedules leaving embedded sub-processes and schedules the joins of inclusive and complex gateways that can continue.

### `de.nemeses.spring.bpmn.exec.*` invokers (module `spring-bpmn`)

- `call.CallActivityInvoker`: starts and resumes `callActivity` steps and maps variables to and from the child instance.
- `event.BoundaryEventInvoker`: takes all outgoing flows of a `boundaryEvent`, whose step is created when its timer fires.
- `event.BoundaryTimerEnhancer`: wraps the invoker of every activity type, after the multi-instance loop, and schedules a `boundaryTimerTask` for each timer boundary event when the activity is reached.
- `event.BoundaryTimerTask`: the `boundaryTimerTask` task bean; if the activity step is still pending, schedules the next occurrence of a cycle, interrupts the activity for an interrupting event and triggers the boundary event in the scope of the activity.
- `event.EndEventInvoker`: completes an `endEvent` (a terminate end event with all pending steps of its scope, a message or signal end event after delivering its event), ends the instance and resumes a waiting call activity step.
- `event.EventStartTask`: the `eventStartTask` task bean; lets the message and signal start events of a newly registered definition version wait for their events and starts instances from them.
- `event.IntermediateCatchEventInvoker`: creates the step of a timer `intermediateCatchEvent` with a task at the time of the timer and takes its outgoing flows.
- `event.Interruption`: completes a pending activity step and all pending steps inside it with an error message naming the cause.
- `event.StartEventInvoker`: takes all outgoing flows of a `startEvent`.
- `event.TimerEvaluator`: evaluates the time of the timer of an intermediate or boundary event, also from SpEL, when it is reached.
- `event.TimerSchedule`: calculates the occurrences of a `timerEventDefinition`.
- `event.TimerStartTask`: the `timerStartTask` task bean; schedules the timer start events of a newly registered definition version and starts instances from them.
- `gateway.ComplexGatewayInvoker`: forks at a `complexGateway` and joins on its `activationCondition`, followed by a reset.
- `gateway.ExclusiveGatewayInvoker`: takes one outgoing flow of an `exclusiveGateway`.
- `gateway.InclusiveGatewayInvoker`: forks at an `inclusiveGateway` and joins once no token can arrive on another incoming flow.
- `gateway.ParallelGatewayInvoker`: forks and joins at a `parallelGateway`.
- `loop.MultiInstanceLoop`, `loop.MultiInstanceLoopEnhancer`: wrap the invoker of every activity type and run `multiInstanceLoopCharacteristics` with one step per instance below the pending activity step.
- `subprocess.SubProcessInvoker`: enters and leaves an embedded `subProcess`.
- `task.ActivityLoop`: runs the `standardLoopCharacteristics` of an activity within one step.
- `task.ManualTaskInvoker`: passes a `manualTask` through like a plain `task`.
- `task.ScriptTaskInvoker`, `task.ServiceTaskInvoker`, `task.TaskInvoker`: execute `scriptTask`, `serviceTask` and plain `task`.
- `task.SpelScriptRunner`: runs the SpEL script of a `scriptTask`.
- `task.TaskRunner`: runs the work of a task (with its loop) and stores the variables it changed; public for the `BusinessRuleTaskInvoker` of `spring-bpmn-dmn`.
- `task.UserTaskInvoker`: creates a `userTask` step without task and, when `ProcessEngineService.completeUserTask` executes it, merges the given variables, completes it and selects its flows.

### `de.nemeses.spring.bpmn.model.*` (module `spring-bpmn`, generated)

- Generated by XJC (jaxb2-maven-plugin) from the BPMN 2.0 XSDs in `spring-bpmn/src/main/resources/xsd/bpmn`, bindings `spring-bpmn/src/main/xjb/bpmn.xjb`.
- One package per namespace: `bpmn20` (BPMN20.xsd and Semantic.xsd, which share a namespace), `bpmndi`, `dc`, `di`.
- The `t` type-name prefix is dropped (`TProcess` -> `Process`); `tError` becomes `ErrorType` to avoid `java.lang.Error`.

### `de.nemeses.spring.bpmn.repository` (module `spring-bpmn`)

- `DefinitionNodes`: a filter of `ProcessStepRepository.queryPending`, the node ids of one definition version.
- `NoSuchProcessDefinitionException`, `NoSuchProcessInstanceException`, `NoSuchProcessStepException`: checked "not found" exceptions of the repositories.
- `ProcessDefinition`: one registered version of a process (name, BPMN XML, MD5 hash).
- `ProcessDefinitionService`: registers and retrieves process definition versions; `retrieveLatestAll` lists the latest version of every name.
- `ProcessInstance`: a running or ended instance with its variables; `parentStep()` is the waiting call activity step, if any.
- `ProcessInstanceCount`: number of running and finished instances of one definition name (`ProcessInstanceRepository.countByDefinition`).
- `ProcessInstancePage`: one page of `ProcessInstanceRepository.query` with the total count.
- `ProcessInstanceRepository`: stores instances; `lock` serializes the steps of one instance; `query` pages through the instances filtered by definition and state, `countByDefinition` counts them per definition name.
- `ProcessInstanceSort`: sort order of `ProcessInstanceRepository.query` (start or end date).
- `ProcessStep`: one execution of a flow node; pending while `endDate` is null; `parentStepId()` is the enclosing sub-process or multi-instance activity step; `loopCounter()`/`loopItem()` hold loop data; `errorDate()`/`errorMessage()`/`errorStackTrace()` hold its last failure, or the interruption by a boundary event without stack trace; `joinDate()` marks a step joined by a complex gateway during its reset.
- `ProcessStepPage`: one page of `ProcessStepRepository.queryPending` with the total count.
- `ProcessStepRepository`: stores steps, which are never deleted and form the trail of an instance; `fail` records the last failure of a step; `join` marks steps joined by a complex gateway; `queryPending` pages through the pending steps of running instances at given nodes per definition version (`DefinitionNodes`).
- `ProcessStepSort`: sort order of `ProcessStepRepository.queryPending` (start date, definition name or node id).

### `de.nemeses.spring.bpmn.repository.jpa` (module `spring-bpmn-repository-jpa`)

- `IsolationLevelCheck`: warns on startup if JPA transactions do not run with isolation `READ_COMMITTED`.
- `JpaBpmnRepositoryAutoConfiguration`: registers the JPA repositories if there is an `EntityManagerFactory`.
- `JpaProcessDefinitionService`, `JpaProcessInstanceRepository`, `JpaProcessStepRepository`: the JPA implementations of the repository API.
- `ProcessDefinitionEntity`: table `spring_bpmn_process_definition`.
- `ProcessInstanceEntity`: table `spring_bpmn_process_instance`.
- `ProcessStepEntity`: table `spring_bpmn_process_step`.
- `ProcessVariableEntity`: table `spring_bpmn_process_variable`, one JSON value row per instance and variable.

### `de.nemeses.spring.bpmn.rest` (module `spring-bpmn-rest`)

- `*Dto`, `*Request`: JSON records of the requests and responses; dates are ISO-8601 instants.
- `BpmnRestAutoConfiguration`: registers the controllers in a servlet web application with a `ProcessEngineService` and prefixes their paths with `spring.bpmn.rest.base-path`; fails the startup if Spring Security is missing, unless `spring.bpmn.rest.security.enabled=false` is set explicitly (then it logs a warning).
- `BpmnRestExceptionHandler`: maps the exceptions of the controllers to RFC 9457 problem details (404 for unknown entities, 422 for other `ProcessEngineException`s, 400 for invalid requests).
- `BpmnRestHttpSecurityCustomizer`: beans that adapt the chain `bpmnRestSecurityFilterChain` before it is built, e.g. to add bearer tokens.
- `BpmnRestMdcUserFilter`: in `bpmnRestSecurityFilterChain` before the authorization, puts the name of the authenticated user into the MDC key `user` for the rest of the request.
- `BpmnRestProperties`: the `spring.bpmn.rest.*` settings.
- `BpmnRestSecurityConfiguration`: the replaceable chain `bpmnRestSecurityFilterChain` for `<base-path>/**` (session or HTTP Basic, one authority property per operation, CSRF for cookie sessions), ordered before the application's chains and Spring Boot's default chain.
- `BpmnRestSecurityProblems`: answers rejected requests with `401` or `403` problem details instead of a login redirect.
- `EventController`: `/messages` and `/signals`; delivers messages and broadcasts signals through `ProcessEngineService` and answers the number of waiting tasks made due.
- `Paging`: checks the `page` and `size` parameters of the paged lists and limits the size to `spring.bpmn.rest.max-page-size`.
- `ProcessDefinitionController`: `/process-definitions`, addressed by name; lists the latest versions with instance counts, reads versions and BPMN XML, deploys BPMN documents if enabled; no deletion.
- `ProcessInstanceController`: `/process-instances`; pages, reads and starts instances, serves the BPMN XML of their definition version and lists their steps, filtered and sorted, with the node type from the model.
- `ProcessNodes`: reads the type (BPMN element name) and name of the flow nodes of a definition from the `ProcessDefinitionModelCache`.
- `ProcessStepReader`: reads the steps of an instance for the REST API, with the child instance of a call activity step and whether it has failed.
- `ProcessVariableController`: `/process-instances/{id}/variables`; reads, merges, replaces, sets and removes the variables of a running instance through `ProcessEngineService.updateVariables`, without locking the instance.
- `StatisticsController`: `/statistics`; counts the running process instances, the due tasks (`TaskService.countDue`) and the open user tasks of all running instances.
- `UserTaskController`: `/user-tasks`; lists the open user tasks of an instance, or pages through those of all running instances filtered by definition and sorted, and completes them through `ProcessEngineService`.

### `de.nemeses.spring.bpmn.ui` (module `spring-bpmn-ui`)

- `BpmnUiAutoConfiguration`: in a servlet web application with the REST API, redirects `/bpmn-ui` to `/bpmn-ui/` and forwards that to the static `index.html` of `META-INF/resources/bpmn-ui/` (Alpine.js and the bpmn-js navigated viewer from their WebJars, hash routes, no Node build); documents without BPMN DI are laid out in the browser by the vendored bpmn-auto-layout 2.x.
- `BpmnUiConfigController`: `GET /bpmn-ui/config.json`; tells the pages the REST base path (servlet context path plus `spring.bpmn.rest.base-path`) and whether deployment is enabled (`spring.bpmn.rest.deployment-enabled`).
- `BpmnUiErrorViewResolver`: shows the UI's own error page instead of Spring Boot's "Whitelabel Error Page" for HTML errors below `/bpmn-ui`, without changing the error handling of other paths.
- `BpmnUiProperties`: the `spring.bpmn.ui.*` settings; `config.json` passes the logout path to the pages, which link it in the header, and the interval in which the detail page of a running instance refreshes.

### `de.nemeses.spring.tasks` (module `spring-tasks`)

- `JsonPayloadTaskImplementation`: `TaskImplementation` with a JSON payload (Jackson 3, `tools.jackson`).
- `PayloadException`: the payload cannot be serialized or deserialized.
- `TaskConfiguration`: `@SpringBootConfiguration` that imports `TaskService` explicitly (no component scan) and enables `TaskProperties`.
- `TaskException`: a task failed.
- `TaskImplementation`: a task type, as a Spring bean referenced by its bean name; `failed()` handles the failure of its task, which is not retried.
- `TaskPersistence`: stores tasks and hands due ones to the workers (`next()`, `TaskInfo.complete()`, `TaskInfo.fail()`, both remove the task); a task without earliest execution is not executed; a task stored by `persistWaiting` waits for an event until `deliver(event)` makes it due now (`TaskInfo.waitingFor()`); unclaimed tasks stored with a key, also waiting ones, can be removed, if the backend supports it.
- `TaskProperties`: the `spring.tasks.*` settings.
- `TaskService`: public entry (`trigger`, `schedule`, `remove` by key, `waitFor` an event, optionally with a key, `deliver` an event, which carries only its name); a `SmartLifecycle` running the worker pool; looks up the `TaskImplementation` beans by name in the bean factory when needed, so task beans may depend on it.

### `de.nemeses.spring.tasks.jpa` (module `spring-tasks-jpa`)

- `JpaTaskPersistence`: stores tasks in table `spring_tasks`, claims due ones in batches under its instance id and deletes them when they complete or fail; delivering an event sets `execution` of the unclaimed tasks waiting for it in one update.
- `JpaTaskPersistenceAutoConfiguration`: registers it if there is an `EntityManagerFactory` (runs after `HibernateJpaAutoConfiguration`) and adds the package of `TaskEntity` to the entity scan.
- `JpaTaskProperties`: `spring.tasks.jpa.*`.
- `TaskEntity`: table `spring_tasks`; `running_on` is the instance id of the claiming `JpaTaskPersistence`; `waiting_for` is the event a task waits for; `task_key` is the key to remove it by.
- `TaskInstanceEntity`: table `spring_tasks_instance`, one row per started `JpaTaskPersistence`, whose id from sequence `spring_tasks_instance_seq` is its instance id.

## Flow of a task

1. A caller invokes `TaskService.trigger(beanName, payload)`, `schedule(beanName, payload, earliestExecution)` or `waitFor(beanName, payload, event)`; a waiting task becomes due when a caller invokes `TaskService.deliver(event)`.
2. `TaskService` looks up the `TaskImplementation` by Spring bean name and serializes the payload.
3. The active `TaskPersistence` stores or sends it.
4. Each worker thread loops on `TaskPersistence.next()`, executes the task with its `TaskImplementation` and reports `TaskInfo.complete()` or, after logging the exception as error and calling `TaskImplementation.failed()`, `TaskInfo.fail(e)`.

## Flow of a process instance

1. `ProcessEngineService.startProcess` creates the instance and triggers each start event without event definition (`Invoker.trigger`), which creates a `ProcessStep` and a `bpmnNodeTask` with the step id.
2. The `bpmnNodeTask` bean `BpmnNodeExecutor` locks the instance, runs the node (`Invoker.execute`) and completes the step.
3. For each sequence flow taken, the executor triggers the target node (`Invoker.trigger`), which creates its step and, unless the node waits, a `bpmnNodeTask`, all in the same transaction.
4. A failing step rolls back, the executor records the failure on the step (shown by `GET /process-instances/{id}/steps`) and its task fails and is removed without retry.

## Extension points

- New BPMN element: an `Invoker` bean for its node type in a sub-package of `de.nemeses.spring.bpmn.exec`, plus its line in `docs/bpmn-support.md`.
- New repository backend: new module `spring-bpmn-repository-<name>` implementing the repository interfaces, registered by auto-configuration.
- New task backend: new module `spring-tasks-<name>` providing a `TaskPersistence` bean via auto-configuration (`@ConditionalOnMissingBean(TaskPersistence.class)`).
- New task type: a Spring bean implementing `TaskImplementation`, referenced by bean name.
- Web frontend: the module `spring-bpmn-ui` uses Alpine.js as static resources in its JAR, with Alpine as a WebJar and no Node build (evaluation in #117).
- Engine logic belongs in `spring-bpmn`, built on `TaskService`; do not add a second scheduler.

## Packaging conventions

Implementation modules keep the package names of their API (`...tasks.jpa`, `...tasks.jms`), so consumers are not affected by the module split.
Every package needs `package-info.java`.
`de.nemeses.spring.bpmn.exec` may use `de.nemeses.spring.bpmn`, but never the other way round.
Auto-configurations are registered in `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` of the module that contains them (`spring-tasks` itself has none).

## Configuration properties

Complete list of all configuration properties, sorted alphabetically.
Bind them with one `@ConfigurationProperties` record per module and `@DefaultValue` defaults.

| Property | Module | Default | Description |
|----------|--------|---------|-------------|
| `spring.bpmn.camunda7.base-path` | `spring-bpmn-camunda7` | `/engine-rest` | Path prefix of all Camunda 7 REST endpoints; must start with `/` (`Camunda7Properties`). |
| `spring.bpmn.camunda7.engine-name` | `spring-bpmn-camunda7` | `default` | Name of the process engine answered by `GET /engine` of the Camunda 7 REST API; not empty (`Camunda7Properties`). |
| `spring.bpmn.dmn.decision-definition-locations` | `spring-bpmn-dmn` | `classpath*:/decision-definitions/*.dmn` | Resource patterns scanned on startup for DMN documents whose decisions are registered (`DmnProperties`). |
| `spring.bpmn.process-definition-locations` | `spring-bpmn` | `classpath*:/process-definitions/*.bpmn` | Resource patterns scanned on startup for BPMN documents to register as process definitions (`ConfiguredLocationsProcessDefinitionSource`). |
| `spring.bpmn.rest.base-path` | `spring-bpmn-rest` | `/api/bpmn/v1` | Path prefix of all REST endpoints; must start with `/` (`BpmnRestProperties`). |
| `spring.bpmn.rest.default-page-size` | `spring-bpmn-rest` | `20` | Page size of paged lists (`GET /process-instances`, `GET /user-tasks`) without `size` parameter; positive (`BpmnRestProperties`). |
| `spring.bpmn.rest.deployment-enabled` | `spring-bpmn-rest` | `false` | Whether `POST /process-definitions` deploys BPMN documents at runtime; if `false` it answers `403 Forbidden`; also applies to `POST /deployment/create` of `spring-bpmn-camunda7` (`BpmnRestProperties`). |
| `spring.bpmn.rest.max-page-size` | `spring-bpmn-rest` | `100` | Largest page size; larger `size` parameters are reduced to it; not less than the default page size (`BpmnRestProperties`). |
| `spring.bpmn.rest.security.authority.broadcast-signal` | `spring-bpmn-rest` | empty | Authority required for `POST /signals`; empty means any authenticated user (`BpmnRestProperties`). |
| `spring.bpmn.rest.security.authority.complete-user-task` | `spring-bpmn-rest` | empty | Authority required for `POST /user-tasks/{id}/complete` and Camunda `POST /task/{id}/complete`; empty means any authenticated user (`BpmnRestProperties`). |
| `spring.bpmn.rest.security.authority.deliver-message` | `spring-bpmn-rest` | empty | Authority required for `POST /messages`; empty means any authenticated user (`BpmnRestProperties`). |
| `spring.bpmn.rest.security.authority.deploy` | `spring-bpmn-rest` | empty | Authority required for `POST /process-definitions` and Camunda `POST /deployment/create`; empty means any authenticated user (`BpmnRestProperties`). |
| `spring.bpmn.rest.security.authority.read-definitions` | `spring-bpmn-rest` | empty | Authority required for `GET /process-definitions/**` and Camunda `GET /process-definition/**` and `GET /deployment/**`; empty means any authenticated user (`BpmnRestProperties`). |
| `spring.bpmn.rest.security.authority.read-instances` | `spring-bpmn-rest` | empty | Authority required for `GET /process-instances/**` (with steps and variables), `GET /statistics` and `GET /user-tasks/**`, and Camunda `GET /process-instance/**` and `GET /task/**`; empty means any authenticated user (`BpmnRestProperties`). |
| `spring.bpmn.rest.security.authority.start-instance` | `spring-bpmn-rest` | empty | Authority required for `POST /process-instances` and Camunda `POST /process-definition/{id}/start` (also by key); empty means any authenticated user (`BpmnRestProperties`). |
| `spring.bpmn.rest.security.authority.update-variables` | `spring-bpmn-rest` | empty | Authority required for `PATCH`, `PUT` and `DELETE` of `/process-instances/{id}/variables/**`, and Camunda `POST`, `PUT` and `DELETE` of `/process-instance/{id}/variables/**`; empty means any authenticated user (`BpmnRestProperties`). |
| `spring.bpmn.rest.security.enabled` | `spring-bpmn-rest` | `true` | Whether the module secures the REST API with `bpmnRestSecurityFilterChain`, and `spring-bpmn-camunda7` the Camunda 7 REST API with `camunda7SecurityFilterChain`; if `true` without Spring Security on the classpath the startup fails, only an explicit `false` leaves the API unsecured (`BpmnRestProperties`). |
| `spring.bpmn.rest.security.http-basic` | `spring-bpmn-rest` | `true` | Whether the REST API and the Camunda 7 REST API accept HTTP Basic authentication besides the session of the application's login (`BpmnRestProperties`). |
| `spring.bpmn.ui.logout-path` | `spring-bpmn-ui` | `/logout` | Logout path below the servlet context path that the header of the UI links to; empty hides the link, otherwise it must start with `/` (`BpmnUiProperties`). |
| `spring.bpmn.ui.refresh-interval` | `spring-bpmn-ui` | `10s` | `Duration` in which the detail page of a running process instance reloads its data; `0` disables the auto-refresh, negative values are rejected (`BpmnUiProperties`). |
| `spring.tasks.error-backoff` | `spring-tasks` | `1s` | `Duration` a worker pauses after `TaskPersistence.next()` failed, to avoid a busy loop (`TaskProperties`). |
| `spring.tasks.jpa.max-results` | `spring-tasks-jpa` | `20` | Maximum number of due tasks claimed (`running_on`) per database query and served from memory (`JpaTaskProperties`). |
| `spring.tasks.pool-size` | `spring-tasks` | `10` | Number of worker threads `TaskService` starts; `0` starts none (tasks are only scheduled), negative values are rejected (`TaskProperties`). |
| `spring.tasks.shutdown-timeout` | `spring-tasks` | `30s` | Maximum `Duration` `TaskService` waits for the interrupted workers when the context stops (`TaskProperties`). |
