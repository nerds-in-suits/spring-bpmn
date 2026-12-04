package de.nemeses.spring.bpmn.dmn;

import java.util.stream.Stream;

import org.springframework.core.io.Resource;

/**
 * Contributes DMN documents whose decisions are registered on startup.
 */
public interface DecisionDefinitionSource {

    /**
     * @return the DMN documents to register
     */
    Stream<Resource> resources();
}
