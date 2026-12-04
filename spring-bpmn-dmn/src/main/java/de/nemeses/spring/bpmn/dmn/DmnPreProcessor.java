package de.nemeses.spring.bpmn.dmn;

import org.w3c.dom.Document;

/**
 * Changes a DMN document before {@link DmnParser} validates and unmarshals it, like
 * {@link de.nemeses.spring.bpmn.BpmnPreProcessor} does for BPMN documents.
 * <p>
 * {@link DmnParser#parse} applies every bean of this type to every document it reads, on registration and on
 * evaluation; the stored XML of a decision definition is the document as given. The beans run in the order of
 * {@link org.springframework.core.Ordered} or {@link org.springframework.core.annotation.Order}, after the conversion
 * of older DMN versions, so they get DMN 1.6 documents. These are not validated yet; the result of the last
 * preprocessor is validated against the DMN 1.6 schema.
 *
 * @see XsltDmnPreProcessor
 */
@FunctionalInterface
public interface DmnPreProcessor {

    /**
     * @param document the document to change; may be changed in place
     * @return the changed document, either {@code document} itself or a new one
     * @throws DmnParseException if the document cannot be preprocessed
     */
    Document process(Document document) throws DmnParseException;
}
