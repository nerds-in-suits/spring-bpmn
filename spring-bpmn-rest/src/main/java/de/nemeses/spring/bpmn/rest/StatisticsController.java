package de.nemeses.spring.bpmn.rest;

import java.util.OptionalLong;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.repository.ProcessInstanceCount;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStepSort;
import de.nemeses.spring.tasks.TaskService;

/**
 * {@code GET /statistics}: the number of running process instances of all definitions, of the due tasks of the
 * {@link TaskService} and of the open user tasks of all running instances (the total of
 * {@link ProcessEngineService#openUserTasks(String, ProcessStepSort, boolean, int, int)}).
 */
@RestController
@RequestMapping("/statistics")
class StatisticsController {

    private final ProcessInstanceRepository instances;
    private final TaskService tasks;
    private final ProcessEngineService engine;

    StatisticsController(final ProcessInstanceRepository instances, final TaskService tasks,
            final ProcessEngineService engine) {
        this.instances = instances;
        this.tasks = tasks;
        this.engine = engine;
    }

    @GetMapping
    StatisticsDto statistics() throws ProcessEngineException {
        final long running = this.instances.countByDefinition().values().stream()
                .mapToLong(ProcessInstanceCount::running).sum();
        final OptionalLong due = this.tasks.countDue();
        final long openUserTasks = this.engine.openUserTasks(null, ProcessStepSort.START_DATE, true, 0, 1).total();
        return new StatisticsDto(running, due.isPresent() ? due.getAsLong() : null, openUserTasks);
    }
}
