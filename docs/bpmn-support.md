# BPMN support

Which BPMN 2.0 elements and engine features `spring-bpmn` executes, and their limits.
One table row per element, one details bullet per supported element and one bullet per engine feature, each sorted alphabetically; one sentence per line.
The notation icons in `docs/notation/` are self-made, simplified BPMN 2.0 shapes, one SVG per element named after it.
The details are in the Javadoc of the class named in each row.
A step that reaches a flow node not listed as supported fails with `ProcessEngineException`.
Do not invent Camunda-like APIs to fill a gap.

## Elements

| Notation | Element | Support |
|----------|---------|---------|
| ![adHocSubProcess](notation/adHocSubProcess.svg) | `adHocSubProcess` | not supported (#77) |
| ![boundaryEvent](notation/boundaryEvent.svg) | `boundaryEvent` | supported with `timerEventDefinition` (`BoundaryTimerEnhancer`, `BoundaryTimerTask`, `BoundaryEventInvoker`); error (#235), message and signal (#236), escalation, compensate and conditional (#237) and cancel (#77) definitions are not supported |
| ![businessRuleTask](notation/businessRuleTask.svg) | `businessRuleTask` | supported with `spring-bpmn-dmn` (`dmn.exec.BusinessRuleTaskInvoker`, `DecisionService`) |
| ![callActivity](notation/callActivity.svg) | `callActivity` | supported (`CallActivityInvoker`) |
| ![complexGateway](notation/complexGateway.svg) | `complexGateway` | supported (`ComplexGatewayInvoker`, `FlowSelector`, `JoinTokens`) |
| ![endEvent](notation/endEvent.svg) | `endEvent` | supported without event definition and with `terminateEventDefinition`, `messageEventDefinition` and `signalEventDefinition` (`EndEventInvoker`); error (#235), escalation and compensate (#237, #90) and cancel (#77) definitions are not supported |
| ![eventBasedGateway](notation/eventBasedGateway.svg) | `eventBasedGateway` | not supported (#233) |
| ![exclusiveGateway](notation/exclusiveGateway.svg) | `exclusiveGateway` | supported (`ExclusiveGatewayInvoker`, `FlowSelector`) |
| ![inclusiveGateway](notation/inclusiveGateway.svg) | `inclusiveGateway` | supported (`InclusiveGatewayInvoker`, `FlowSelector`, `JoinTokens`) |
| ![intermediateEvent](notation/intermediateEvent.svg) | `intermediateCatchEvent`, `intermediateThrowEvent` | `intermediateCatchEvent` supported with `timerEventDefinition` (`IntermediateCatchEventInvoker`); none and link (#234), message and signal (#236) and conditional (#237) events and all `intermediateThrowEvent`s are not supported |
| ![manualTask](notation/manualTask.svg) | `manualTask` | supported (`ManualTaskInvoker`) |
| ![multiInstanceLoopCharacteristics](notation/multiInstanceLoopCharacteristics.svg) | `multiInstanceLoopCharacteristics` | supported on `task`, `serviceTask` and `scriptTask` (`loop.MultiInstanceLoop`) |
| ![parallelGateway](notation/parallelGateway.svg) | `parallelGateway` | supported (`ParallelGatewayInvoker`) |
| ![receiveTask](notation/receiveTask.svg) | `receiveTask` | not supported (#69) |
| ![scriptTask](notation/scriptTask.svg) | `scriptTask` | supported (`ScriptTaskInvoker`, `SpelScriptRunner`) |
| ![sendTask](notation/sendTask.svg) | `sendTask` | not supported (#68) |
| ![sequenceFlow](notation/sequenceFlow.svg) | `sequenceFlow` | supported, with optional `conditionExpression` (see "Expressions") |
| ![serviceTask](notation/serviceTask.svg) | `serviceTask` | supported (`ServiceTaskInvoker`) |
| ![standardLoopCharacteristics](notation/standardLoopCharacteristics.svg) | `standardLoopCharacteristics` | supported on `task`, `serviceTask` and `scriptTask` (`ActivityLoop`) |
| ![startEvent](notation/startEvent.svg) | `startEvent` | supported without event definition (`StartEventInvoker`, `ProcessEngineService`, `SubProcessInvoker`), with `timerEventDefinition` (`TimerStartTask`) and with `messageEventDefinition` and `signalEventDefinition` (`EventStartTask`); conditional (#201) definitions are not supported |
| ![subProcess](notation/subProcess.svg) | `subProcess` (embedded) | supported (`SubProcessInvoker`, `SubProcessScopes`) |
| ![task](notation/task.svg) | `task` | supported (`TaskInvoker`) |
| ![transaction](notation/transaction.svg) | `transaction` | not supported (#77) |
| ![userTask](notation/userTask.svg) | `userTask` | supported (`UserTaskInvoker`, `ProcessEngineService`) |

## Element details

- `boundaryEvent`: reaching its activity starts its timer, counted from that moment; a multi-instance activity has one timer per boundary event.
  Its time is ISO 8601 or a SpEL expression in `${...}`, evaluated once when the activity is reached (`TimerEvaluator`).
  If the activity completes first, the timer has no effect, and a boundary event gets a step only when its timer fires.
  An interrupting event (`cancelActivity="true"`, the default) completes the activity step and all pending steps inside it, with an error date and a message naming the boundary event, and takes its own outgoing flows instead of those of the activity.
  A non-interrupting event takes its outgoing flows, and the activity continues; only it may have a `timeCycle`, which stops when the activity ends.
  An interrupting timer on a call activity, or on a sub-process with a pending call activity, fails on the activity step and the activity continues, because the called instance cannot be ended yet (#118).
  A timer cannot interrupt code that is already running, so it is useful for activities that wait and for activities whose step has failed.
  Every other event definition, and an invalid or forbidden time, fails the step that takes the flow to the activity.
- `businessRuleTask`: evaluates the latest version of the DMN decision named by the extension attribute `spring:decision`.
  Inputs and result are mapped with the `ioSpecification` and its `dataInputAssociation`s and `dataOutputAssociation`s, whose process variables are declared as `dataObject`, `dataObjectReference` or `property`; an association may have a SpEL `transformation`.
  The decision sees only the inputs, each under the name of its `dataInput`; a missing variable fails the step unless the input is in `optionalInputRefs`.
  The single `dataOutput` receives the result; a `null` result removes the target variable.
  Standard and multi-instance loops run like those of a `serviceTask`.
  `assignment`s, several input or output sets and "while executing" inputs or outputs fail the step; a missing input does not wait until it exists.
  Without `spring-bpmn-dmn` on the classpath the step fails like for any unsupported element.
- `callActivity`: a wait state: reaching it starts the latest definition named by the local part of `calledElement` as a child instance whose `ProcessInstance.parentStep()` is the call step.
  When the child ends, the call step runs, passes the variables back, completes and takes its outgoing flows like any activity.
  Without mapping, all variables are copied in and merged back; any `spring:in`/`spring:out` extension element (`source`, `target`) makes both directions explicit.
  A missing or unknown `calledElement` or an invalid mapping fails the step that takes the flow to the call activity.
  A technical failure stays in the child: the parent keeps waiting, and the REST API and the UI show the failure on its call step.
  Ending a parent does not end its children (#118).
  Loop characteristics fail (#59).
- `complexGateway`: with at most one incoming flow it is a fork like an `inclusiveGateway`.
  With more incoming flows it is a join: every arriving step evaluates the SpEL `activationCondition`, which also sees `activationCount` (a map from each incoming flow id to the number of steps waiting on it) and `totalActivationCount` (their sum).
  Once the condition is true, it joins the oldest waiting step of each incoming flow that has one and takes its outgoing flows like a fork.
  Then it resets: it absorbs one step from each incoming flow not yet joined without continuing again, until no token can arrive on such a flow any more (rule of the `inclusiveGateway`); a second step on a joined flow waits for the next activation.
  The joined steps stay pending until the reset is finished, marked by `ProcessStep.joinDate()`.
  Without `activationCondition` the join behaves like that of an `inclusiveGateway`; a condition that never becomes true keeps the instance running forever (#91).
- `endEvent`: at the top level it ends the instance once no step of the instance is pending; inside a sub-process it only completes its step.
  With `terminateEventDefinition` it first completes all pending steps of the instance, or of the sub-process it is in.
  With `messageEventDefinition` or `signalEventDefinition` it first delivers its message or broadcasts its signal (the id of the root element referred to by `messageRef` or `signalRef`) in the transaction of its step, then ends like an end event without event definition; without reference, or with a task backend that cannot deliver events, it fails the step.
  Other event definitions fail the step.
  If the instance was started by a call activity, its end resumes the waiting call step.
- `exclusiveGateway`: takes the first non-default outgoing flow in document order without condition or with a true condition, else the `default` flow, and fails if there is none.
- `inclusiveGateway`: with at most one incoming flow it is a fork: it takes every non-default outgoing flow without condition or with a true condition, the `default` flow only if it takes no other, and fails if there is none.
  With more incoming flows it is a join: its steps wait without task until no token can arrive on an incoming flow without step any more, then it joins the oldest step of each incoming flow that has one and takes its outgoing flows like a fork.
  A token can arrive if a pending step of the same scope has a path of sequence flows (also through boundary events) to an incoming flow without step that does not pass through the gateway, unless it also has such a path to an incoming flow with step (BPMN rule for loops).
  The joins of a scope are checked after every step of it, so a join also continues when an upstream path ends elsewhere.
- `intermediateCatchEvent`: a timer event waits in its pending step until its `timeDate`, or its `timeDuration` after the event was reached, then takes its outgoing flows.
  Its time is ISO 8601 or a SpEL expression in `${...}`, evaluated once when the event is reached (`TimerEvaluator`).
  A `timeDate` in the past is due at once; a `timeCycle`, an invalid time and every other event definition fail the step that takes the flow to the event.
- `manualTask`: passed through like a plain `task`, without waiting; its standard and multi-instance loops run like those of a plain `task`.
- `multiInstanceLoopCharacteristics`: one step per instance, below the pending step of the activity; parallel loops create all instance steps at once, sequential loops one after the other.
  The number of instances is `loopCardinality` (SpEL) or the size of the collection variable named by `loopDataInputRef`.
  It is determined when the activity is reached, so an invalid loop fails the step that takes the flow to the activity.
  `inputDataItem` and `outputDataItem` are local to an instance; the outputs become the list variable named by `loopDataOutputRef`.
  `completionCondition` (SpEL) sees the BPMN names `loopCounter`, `numberOfInstances`, `numberOfActiveInstances`, `numberOfCompletedInstances` and `numberOfTerminatedInstances`.
  `behavior` other than `All` and `complexBehaviorDefinition` fail.
- `parallelGateway`: with at most one incoming flow it is a fork and takes all outgoing flows.
  With more incoming flows it is a join: it continues once a step is pending at the gateway for every incoming flow of the same scope, and parks the step without task otherwise.
  A join that can never complete keeps the instance running forever (#91).
- `scriptTask`: SpEL only (`scriptFormat` absent or `https://nemeses.de/spring-bpmn/spel`); statements are separated by `;`.
  Writes only by assigning plain variable names (`amount = amount * 2`, `count++`); no `null`, no removal.
- `sequenceFlow`: an activity takes every flow without condition and every flow whose condition is true, and its `default` flow only if no condition is true.
  Conditional flows out of start events and parallel gateways fail.
- `serviceTask`: calls the `BpmnNodeImplementation` bean named by the extension attribute `spring:bean` (namespace `https://nemeses.de/spring-bpmn`).
- `standardLoopCharacteristics`: all iterations run in one step and transaction; `loopCondition` (SpEL, with the variable `loopCounter`), `testBefore` and `loopMaximum` are evaluated.
  A loop whose condition never becomes false and has no `loopMaximum` runs forever in its worker.
- `startEvent`: every start event without event definition of the process (or of the entered sub-process) gets a step.
  A timer start event starts instances by itself at the ISO 8601 times of its `timeDate`, `timeDuration` or `timeCycle` (see `TimerSchedule`), scheduled when a new version of the definition is registered.
  A message or signal start event starts an instance, without variables, of the latest version of its definition each time its message is delivered (`ProcessEngineService.deliverMessage`) or its signal broadcast (`ProcessEngineService.broadcastSignal`), identified by the id of the root element referred to by `messageRef` or `signalRef`.
  Every definition waiting for the event starts an instance; an event nobody waits for is dropped, and events delivered while the start event has not waited again yet are lost for it.
  A start event with event definition in an embedded sub-process fails the step that takes the flow to the sub-process.
- `subProcess` (embedded): its start events get steps whose `ProcessStep.parentStepId()` is the sub-process step, which stays pending until none of its child steps is pending, then is left in a task of its own and takes its outgoing flows like an activity.
  Nested sub-processes and parallel paths inside one work.
  A top-level sub-process without outgoing flow does not end the instance; only a top-level `endEvent` does.
  Event sub-processes (`triggeredByEvent`, #90), a sub-process without start event and loop characteristics (#59) fail the step that takes the flow to the sub-process.
- `task`: does nothing and takes its outgoing flows like any activity.
- `userTask`: a wait state: reaching it only creates its pending step, the open user task, which gets no `bpmnNodeTask` and keeps the instance running.
  `ProcessEngineService.openUserTasks` lists the open user tasks of an instance, or pages through those of all running instances, optionally of one definition, sorted by start date, definition or node id; both include those inside embedded sub-processes.
  `ProcessEngineService.completeUserTask(stepId, variables)` adds or replaces the given variables, completes the step and takes its outgoing flows like any activity.
  Completing an unknown or completed step, a step that is no user task or one of an ended instance fails with `ProcessEngineException`.
  Loop characteristics fail the step that takes the flow to the user task (#100).

## Engine features

- Execution model: reaching a node creates its `ProcessStep` (`Invoker.trigger`, in the transaction of the step that takes the flow), and one `bpmnNodeTask` (`BpmnNodeExecutor`) per step runs it with the `Invoker` for the node type (`Invoker.execute`).
  A step runs under a pessimistic lock on its instance, so the steps of one instance run one after the other.
  Steps have no state: pending means `endDate` is null, and steps are never deleted.
- Expressions: Spring SpEL (`ConditionEvaluator`), language `https://nemeses.de/spring-bpmn/spel` or the BPMN default XPath URI, which is treated as SpEL.
  Variables are readable by name, as `#name` and via `['name']`; the evaluation context is read-only.
- Preprocessing: `BpmnPreProcessor` beans change every BPMN document as DOM before it is validated and parsed, in their `@Order`, e.g. with an XSLT stylesheet (`XsltBpmnPreProcessor`).
  This applies on startup registration, on deployment through the REST APIs and whenever the engine parses a stored process definition.
  The stored XML of a process definition is the document as deployed, not the preprocessed one.
- Process variables: service tasks change them through `BpmnNodeContext.setVariable`/`removeVariable`, script tasks by assignment (`BpmnNodeContext`).
  The changes are stored after the node, in its transaction, so the conditions on its outgoing flows see them and parallel paths of one instance change variables one after the other.
  From outside, `ProcessEngineService.updateVariables` merges or replaces the variables of a running instance in its own transaction without the instance lock, so it may interleave with executing steps.
- Step failures: a step whose execution or commit fails rolls back, and its time, message and stack trace are recorded on the step (`BpmnNodeExecutor.failed`, `ProcessStep.errorMessage()`) and listed by `GET /process-instances/{id}/steps`.
  Only the last failure is kept, also after a later attempt succeeds.
  A step interrupted by a boundary event is completed and gets an error date and message, but no stack trace.
  The UI marks the node of a pending step with a failure red in the diagram and shows the error of each step in its steps table.
