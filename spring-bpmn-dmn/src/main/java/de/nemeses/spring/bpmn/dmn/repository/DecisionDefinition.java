package de.nemeses.spring.bpmn.dmn.repository;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import org.springframework.util.DigestUtils;

/**
 * One registered version of a DMN decision.
 */
public interface DecisionDefinition {

    /**
     * @return the name of the decision
     */
    String name();

    /**
     * @return when this version was registered; {@code null} if it is not registered yet
     */
    Date createdDate();

    /**
     * @return the whole DMN document that contains the decision, as given
     */
    String dmnXml();

    /**
     * @return lower case hex MD5 hash of the UTF-8 encoded {@link #dmnXml()}
     */
    default String md5Hash() {
        return DigestUtils.md5DigestAsHex(this.dmnXml().getBytes(StandardCharsets.UTF_8));
    }
}
