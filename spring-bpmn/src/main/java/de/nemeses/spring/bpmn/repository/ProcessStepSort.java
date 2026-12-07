package de.nemeses.spring.bpmn.repository;

/**
 * Sort order of {@link ProcessStepRepository#queryPending}; steps with the same sort value are ordered by start date,
 * then by id.
 */
public enum ProcessStepSort {

    /** By {@link ProcessStep#startDate()}. */
    START_DATE,

    /** By the {@link ProcessDefinition#name()} of the instance of the step. */
    PROCESS_DEFINITION,

    /** By {@link ProcessStep#nodeId()}. */
    NODE_ID
}
