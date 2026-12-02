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

    TaskEntity() {
        // JPA
    }

    TaskEntity(final String beanName, final String payload, final Date execution) {
        this.beanName = beanName;
        this.payload = payload;
        this.execution = execution;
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

    void setRunningOn(final Long instanceId) {
        this.runningOn = instanceId;
    }
}
