package de.nemeses.spring.bpmn.dmn.repository.jpa;

import java.util.Date;
import java.util.UUID;

import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinition;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * One registered version of a DMN decision.
 */
@Entity
@Table(name = "spring_bpmn_decision_definition", indexes = @Index(name = "ux_spring_bpmn_decision_definition_name_created",
        columnList = "decision_definition_name, created_date", unique = true))
public class DecisionDefinitionEntity implements DecisionDefinition {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "decision_definition_name", nullable = false)
    private String decisionDefinitionName;

    @Column(name = "created_date", nullable = false)
    private Date created;

    @Lob
    @Column(name = "dmn_xml", nullable = false, updatable = false)
    private String xml;

    DecisionDefinitionEntity() {
        // JPA
    }

    DecisionDefinitionEntity(final String name, final Date createdDate, final String dmnXml) {
        this.decisionDefinitionName = name;
        this.created = createdDate;
        this.xml = dmnXml;
    }

    @PrePersist
    void initCreated() {
        if (this.created == null) {
            this.created = new Date();
        }
    }

    UUID getId() {
        return this.id;
    }

    @Override
    public String name() {
        return this.decisionDefinitionName;
    }

    @Override
    public Date createdDate() {
        return this.created;
    }

    @Override
    public String dmnXml() {
        return this.xml;
    }
}
