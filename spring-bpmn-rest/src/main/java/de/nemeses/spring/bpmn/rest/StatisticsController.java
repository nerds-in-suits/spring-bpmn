package de.nemeses.spring.bpmn.rest;

import java.util.OptionalLong;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import de.nemeses.spring.bpmn.repository.ProcessInstanceCount;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.tasks.TaskService;

/**
 * {@code GET /statistics}: the number of running process instances of all definitions and of the due tasks of the
 * {@link TaskService}.
 */
@RestController
@RequestMapping("/statistics")
class StatisticsController {

    private final ProcessInstanceRepository instances;
    private final TaskService tasks;

    StatisticsController(final ProcessInstanceRepository instances, final TaskService tasks) {
        this.instances = instances;
        this.tasks = tasks;
    }

    @GetMapping
    StatisticsDto statistics() {
        final long running = this.instances.countByDefinition().values().stream()
                .mapToLong(ProcessInstanceCount::running).sum();
        final OptionalLong due = this.tasks.countDue();
        return new StatisticsDto(running, due.isPresent() ? due.getAsLong() : null);
    }
}
