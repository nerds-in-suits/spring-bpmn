package de.nemeses.spring.bpmn.rest;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.ProcessDefinition;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepPage;
import de.nemeses.spring.bpmn.repository.ProcessStepSort;

/**
 * Open user tasks ({@link ProcessEngineService#openUserTasks}, {@link ProcessEngineService#completeUserTask}):
 * <ul>
 * <li>{@code GET /user-tasks?processInstance=}: the open user tasks of a process instance, oldest first, as a plain
 * list;</li>
 * <li>{@code GET /user-tasks?definition=&sort=startDate|definition|task&direction=asc|desc&page=&size=}: one page
 * ({@link PageDto}) of the open user tasks of all running process instances, optionally of one definition (all
 * versions); sorted by start date (default), process definition name or task (node id), ties by start date, ascending
 * by default; {@code page} is 0-based, {@code size} defaults to {@code spring.bpmn.rest.default-page-size} and is
 * reduced to {@code spring.bpmn.rest.max-page-size}; the task name is read from the model, so it cannot be sorted
 * by;</li>
 * <li>{@code POST /user-tasks/{id}/complete}: completes an open user task (the id of its step) with the variables of
 * the optional JSON object body, which are added to or replace process variables; answers {@code 204 No Content}.
 * A task that is already completed or not a user task answers {@code 422}.</li>
 * </ul>
 */
@RestController
@RequestMapping("/user-tasks")
class UserTaskController {

    private static final String START_DATE = "startDate";

    private final ProcessEngineService engine;
    private final ProcessInstanceRepository instances;
    private final ProcessNodes nodes;
    private final BpmnRestProperties properties;

    UserTaskController(
            final ProcessEngineService engine,
            final ProcessInstanceRepository instances,
            final ProcessNodes nodes,
            final BpmnRestProperties properties) {
        this.engine = engine;
        this.instances = instances;
        this.nodes = nodes;
        this.properties = properties;
    }

    /**
     * @return the open user tasks as a {@link List}, because they are ordered by start date, oldest first
     */
    @GetMapping(params = "processInstance")
    List<UserTaskDto> list(@RequestParam final UUID processInstance)
            throws ProcessEngineException, NoSuchProcessInstanceException {
        final Collection<ProcessStep> open = this.engine.openUserTasks(processInstance);
        if (open.isEmpty()) {
            return List.of();
        }
        final ProcessDefinition definition = this.instances.retrieve(processInstance).processDefinition();
        final Map<String, ProcessNodes.Node> model = this.nodes.nodes(definition);
        return open.stream()
                .map(step -> UserTaskDto.from(step, definition, model.get(step.nodeId())))
                .sorted(Comparator.comparing(UserTaskDto::startDate))
                .toList();
    }

    /**
     * Reads the definition version and model of the instance of each listed task once per instance.
     */
    @GetMapping(params = "!processInstance")
    PageDto<UserTaskDto> listAll(
            @RequestParam(required = false) final String definition,
            @RequestParam(required = false) final String sort,
            @RequestParam(required = false) final String direction,
            @RequestParam(defaultValue = "0") final int page,
            @RequestParam(required = false) final Integer size)
            throws ProcessEngineException, NoSuchProcessInstanceException {
        final ProcessStepSort order = UserTaskController.taskSort(sort);
        final boolean ascending = State.ascending(direction);
        final int pageSize = Paging.pageSize(this.properties, page, size);
        final ProcessStepPage result = this.engine.openUserTasks(definition, order, ascending,
                Math.multiplyExact(page, pageSize), pageSize);
        final Map<UUID, ProcessDefinition> definitions = new HashMap<>();
        final Map<UUID, Map<String, ProcessNodes.Node>> models = new HashMap<>();
        final List<UserTaskDto> items = new ArrayList<>();
        for (final ProcessStep step : result.items()) {
            final UUID instance = step.processInstanceId();
            if (!definitions.containsKey(instance)) {
                final ProcessDefinition version = this.instances.retrieve(instance).processDefinition();
                definitions.put(instance, version);
                models.put(instance, this.nodes.nodes(version));
            }
            items.add(UserTaskDto.from(step, definitions.get(instance), models.get(instance).get(step.nodeId())));
        }
        return new PageDto<>(items, page, pageSize, result.total());
    }

    @PostMapping("/{id}/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void complete(@PathVariable final UUID id, @RequestBody(required = false) final Map<String, Object> variables)
            throws ProcessEngineException {
        this.engine.completeUserTask(id, variables);
    }

    private static ProcessStepSort taskSort(final String sort) {
        if (sort == null || START_DATE.equals(sort)) {
            return ProcessStepSort.START_DATE;
        }
        if ("definition".equals(sort)) {
            return ProcessStepSort.PROCESS_DEFINITION;
        }
        if ("task".equals(sort)) {
            return ProcessStepSort.NODE_ID;
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Unknown sort '" + sort + "', expected 'startDate', 'definition' or 'task'.");
    }
}
