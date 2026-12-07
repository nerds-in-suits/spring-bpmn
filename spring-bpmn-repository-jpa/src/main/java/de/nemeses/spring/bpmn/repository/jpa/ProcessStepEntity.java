package de.nemeses.spring.bpmn.repository.jpa;

import java.util.Date;
import java.util.UUID;

import de.nemeses.spring.bpmn.repository.ProcessStep;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 *
 */
@Entity
@Table(name = "spring_bpmn_process_step", indexes = {
    @Index(name = "ix_spring_bpmn_process_step_pending", columnList = "process_instance_id, end_date"),
    @Index(name = "ix_spring_bpmn_process_step_node", columnList = "process_instance_id, node_id, end_date"),
    @Index(name = "ix_spring_bpmn_process_step_parent", columnList = "parent_step_id, end_date") })
public class ProcessStepEntity implements ProcessStep {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID uuid;

    /** Mapped for the foreign key and {@link ProcessInstanceEntity#parentInstance()}; never loaded by the engine. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "process_instance_id", nullable = false, updatable = false)
    private ProcessInstanceEntity instance;

    /** The same column as {@link #instance}, readable without loading the instance. */
    @Column(name = "process_instance_id", nullable = false, insertable = false, updatable = false)
    private UUID instanceId;

    @Column(name = "node_id", nullable = false, updatable = false)
    private String node;

    @Column(name = "incoming_flow_id", updatable = false)
    private String incomingFlow;

    /** The step of the sub-process or multi-instance activity this step runs in; {@code null} at the top level. */
    @Column(name = "parent_step_id", updatable = false)
    private UUID parentStep;

    @Column(name = "loop_counter")
    private Integer counter;

    /** {@link #loopItem()} as JSON; {@code null} if there is none. */
    @Lob
    @Column(name = "loop_item")
    private String itemJson;

    @Column(name = "start_date", nullable = false, updatable = false)
    private Date start;

    @Column(name = "end_date")
    private Date end;

    /** The time a complex gateway joined the pending step; {@code null} for every other step. */
    @Column(name = "join_date")
    private Date joined;

    @Column(name = "error_date")
    private Date failed;

    @Lob
    @Column(name = "error_message")
    private String failureMessage;

    @Lob
    @Column(name = "error_stack_trace")
    private String failureStackTrace;

    ProcessStepEntity() {
        // JPA
    }

    ProcessStepEntity(final UUID id, final ProcessInstanceEntity instance, final String nodeId,
            final String incomingFlowId, final UUID parentStepId, final Date startDate) {
        this.uuid = id;
        this.instance = instance;
        this.instanceId = instance.id();
        this.node = nodeId;
        this.incomingFlow = incomingFlowId;
        this.parentStep = parentStepId;
        this.start = startDate;
    }

    /**
     * Sets the loop data.
     *
     * @param loopCounter the loop counter, may be {@code null}
     * @param loopItem the loop item, may be {@code null}
     */
    void loop(final Integer loopCounter, final Object loopItem) {
        this.counter = loopCounter;
        this.itemJson = loopItem == null ? null : ProcessVariableEntity.toJson(loopItem);
    }

    @Override
    @SuppressWarnings("PMD.ShortMethodName")
    public UUID id() {
        return this.uuid;
    }

    @Override
    public UUID processInstanceId() {
        return this.instanceId;
    }

    @Override
    public String nodeId() {
        return this.node;
    }

    @Override
    public String incomingFlowId() {
        return this.incomingFlow;
    }

    @Override
    public UUID parentStepId() {
        return this.parentStep;
    }

    @Override
    public Integer loopCounter() {
        return this.counter;
    }

    @Override
    public Object loopItem() {
        return this.itemJson == null
                ? null
                : ProcessVariableEntity.fromJson(this.itemJson, "loop item of process step " + this.uuid);
    }

    @Override
    public Date startDate() {
        return this.start;
    }

    @Override
    public Date endDate() {
        return this.end;
    }

    @Override
    public Date joinDate() {
        return this.joined;
    }

    @Override
    public Date errorDate() {
        return this.failed;
    }

    @Override
    public String errorMessage() {
        return this.failureMessage;
    }

    @Override
    public String errorStackTrace() {
        return this.failureStackTrace;
    }

    /**
     * Sets the last failure, replacing an earlier one.
     *
     * @param errorDate the time the execution failed
     * @param errorMessage the message, may be {@code null}
     * @param errorStackTrace the stack trace
     */
    void fail(final Date errorDate, final String errorMessage, final String errorStackTrace) {
        this.failed = errorDate;
        this.failureMessage = errorMessage;
        this.failureStackTrace = errorStackTrace;
    }

    /**
     * @return the owning instance, loaded lazily
     */
    ProcessInstanceEntity processInstance() {
        return this.instance;
    }

    void endDate(final Date endDate) {
        this.end = endDate;
    }

    void joinDate(final Date joinDate) {
        this.joined = joinDate;
    }
}
