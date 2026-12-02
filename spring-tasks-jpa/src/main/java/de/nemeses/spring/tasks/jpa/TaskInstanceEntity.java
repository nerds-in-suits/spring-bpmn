package de.nemeses.spring.tasks.jpa;

import java.util.Date;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

/**
 * A started {@link JpaTaskPersistence}, a row of table {@code spring_tasks_instance}.
 * Its id is taken from the database sequence {@code spring_tasks_instance_seq} on startup, so it is unique across all
 * nodes sharing the database; claimed tasks refer to it in {@code spring_tasks.running_on}.
 */
@Entity
@Table(name = "spring_tasks_instance")
public class TaskInstanceEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "spring_tasks_instance")
    @SequenceGenerator(name = "spring_tasks_instance", sequenceName = "spring_tasks_instance_seq", allocationSize = 1)
    private Long id;

    @Column(name = "started")
    private Date started;

    TaskInstanceEntity() {
        // JPA
    }

    TaskInstanceEntity(final Date started) {
        this.started = started;
    }

    Long getId() {
        return this.id;
    }
}
