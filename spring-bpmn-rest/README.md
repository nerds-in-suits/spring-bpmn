# spring-bpmn-rest

REST API (JSON) of [`spring-bpmn`](../spring-bpmn/README.md) (`de.nemeses.spring:spring-bpmn-rest`).

- Messages and signals: delivery of a message and broadcast of a signal, by the id of its root element, to the start events waiting for it.
- Process definitions, addressed by name: list with instance counts, versions, BPMN XML and, if enabled, deployment of BPMN documents.
- Process instances: paged list filtered by definition and state, details with variables, the BPMN XML of their definition version, start, and their steps filtered and sorted by state, node type and dates.
- Process variables: read, merge (JSON Merge Patch), replace, and set or remove a single variable of a running instance.
- Statistics: the number of running process instances, due tasks and open user tasks.
- User tasks: the open user tasks of an instance, a paged list of the open user tasks of all running instances filtered by definition and sorted by start date, definition or task, and their completion with variables.
- Auto-configured in a servlet web application with the engine; endpoints below `spring.bpmn.rest.base-path` (default `/api/bpmn/v1`).
- Errors are RFC 9457 problem details.
- Secured with Spring Security (optional dependency): the application adds `spring-boot-starter-security` and its own login, or opts out explicitly with `spring.bpmn.rest.security.enabled=false`; otherwise the startup fails.
- The API accepts the session of the application's login and HTTP Basic, answers `401`/`403` problem details, and requires the authority of `spring.bpmn.rest.security.authority.<operation>` per operation (any authenticated user if empty); see `BpmnRestSecurityConfiguration`.
- Configured by the `spring.bpmn.rest.*` properties.

See [`../ARCHITECTURE.md`](../ARCHITECTURE.md) for the key types and the configuration properties, and the Javadoc of the controllers for the endpoints.
