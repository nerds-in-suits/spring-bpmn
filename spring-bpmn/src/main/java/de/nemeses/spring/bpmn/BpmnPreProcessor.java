package de.nemeses.spring.bpmn;

import org.w3c.dom.Document;

/**
 * Changes a BPMN document before {@link BpmnParser} validates and unmarshals it, e.g. to translate the dialect of
 * another engine into the one of this engine.
 * <p>
 * {@link BpmnParser#parse} applies every bean of this type in the application context to every document it reads:
 * on startup registration, on deployment through the REST APIs and whenever the engine parses the stored XML of a
 * process definition again. The stored XML of a process definition is the document as given, not the result of the
 * preprocessors, so a changed preprocessor also applies to process definitions registered before.
 * <p>
 * Several preprocessors run one after the other in the order of {@link org.springframework.core.Ordered} or
 * {@link org.springframework.core.annotation.Order}; each one gets the result of the one before. The document is
 * namespace-aware and not validated yet, so a preprocessor may get documents that are not valid BPMN; the result of
 * the last preprocessor is validated against the BPMN 2.0 schema.
 *
 * @see XsltBpmnPreProcessor
 */
@FunctionalInterface
public interface BpmnPreProcessor {

    /**
     * @param document the document to change; may be changed in place
     * @return the changed document, either {@code document} itself or a new one
     * @throws BpmnParseException if the document cannot be preprocessed
     */
    Document process(Document document) throws BpmnParseException;
}
