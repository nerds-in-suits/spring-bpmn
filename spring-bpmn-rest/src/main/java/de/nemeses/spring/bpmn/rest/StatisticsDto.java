package de.nemeses.spring.bpmn.rest;

/**
 * The response of {@code GET /statistics}.
 *
 * @param runningInstances the number of running process instances, including those started by call activities
 * @param dueTasks the number of due tasks no worker has taken yet, {@code null} if the task backend cannot count them
 * @param openUserTasks the number of open user tasks of all running process instances
 */
public record StatisticsDto(long runningInstances, Long dueTasks, long openUserTasks) {
}
