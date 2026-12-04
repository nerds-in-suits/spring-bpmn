package de.nemeses.spring.tasks.jpa;

import java.util.Date;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

/**
 * A stored task, a row of table {@code spring_tasks}.
 * Its state follows from its columns: {@code execution} null means the task is not executed, {@code running_on} holds
 * the id of the {@link TaskInstanceEntity} that claimed it and is null while it is not claimed.
 * {@code waiting_for} holds the name of the event a task waits for, null for tasks that do not wait; a waiting task is
 * stored with {@code execution} null, which delivering the event sets to the current date.
 * {@code task_key} holds the key by which unclaimed tasks can be removed, null for tasks without key.
 * Completed and failed tasks are deleted.
 */
@Entity
@Table(name = "spring_tasks")
public class TaskEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "beanname")
    private String beanName;

    @Lob
    private String payload;

    @Column(name = "execution")
    private Date execution;

    @Column(name = "running_on")
    private Long runningOn;

    @Column(name = "waiting_for")
    private String waitingFor;

    @Column(name = "task_key")
    private String taskKey;

    TaskEntity() {
        // JPA
    }

    TaskEntity(final String beanName, final String payload, final Date execution, final String waitingFor,
            final String taskKey) {
        this.beanName = beanName;
        this.payload = payload;
        this.execution = execution;
        this.waitingFor = waitingFor;
        this.taskKey = taskKey;
    }

    Long getId() {
        return this.id;
    }

    String getBeanName() {
        return this.beanName;
    }

    String getPayload() {
        return this.payload;
    }

    Date getExecution() {
        return this.execution;
    }

    String getWaitingFor() {
        return this.waitingFor;
    }

    void setRunningOn(final Long instanceId) {
        this.runningOn = instanceId;
    }
}
