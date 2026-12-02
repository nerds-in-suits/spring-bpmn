package de.nemeses.spring.bpmn;

import java.io.IOException;
import java.io.InputStream;

import javax.xml.XMLConstants;
import javax.xml.transform.Templates;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMResult;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamSource;

import org.springframework.core.io.Resource;
import org.w3c.dom.Document;

/**
 * Base class of {@link BpmnPreProcessor}s that transform the BPMN document with an XSLT 1.0 stylesheet.
 * <p>
 * A subclass passes its stylesheet to the constructor and takes effect once it is registered as a bean; this class
 * itself is no bean. The stylesheet is compiled once, when the preprocessor is created. Transformations run with
 * secure processing: external DTDs are not loaded, and {@code xsl:include}, {@code xsl:import} and
 * {@code document()} resolve only class path, jar and file URLs, relative to the stylesheet.
 */
public abstract class XsltBpmnPreProcessor implements BpmnPreProcessor {

    private static final String LOCAL_PROTOCOLS = "file,jar,jrt,nested";

    private final Templates templates;

    /**
     * @param stylesheet the XSLT stylesheet
     * @throws BpmnParseException if the stylesheet cannot be read or compiled
     */
    protected XsltBpmnPreProcessor(final Resource stylesheet) throws BpmnParseException {
        try (InputStream in = stylesheet.getInputStream()) {
            final TransformerFactory factory = TransformerFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, LOCAL_PROTOCOLS);
            this.templates = factory.newTemplates(new StreamSource(in, XsltBpmnPreProcessor.systemId(stylesheet)));
        } catch (final IOException | TransformerException e) {
            throw new BpmnParseException("Cannot load XSLT stylesheet " + stylesheet.getDescription(), e);
        }
    }

    private static String systemId(final Resource stylesheet) {
        try {
            return stylesheet.getURL().toExternalForm();
        } catch (final IOException e) {
            // e.g. a ByteArrayResource has no URL; then relative includes cannot be resolved
            return null;
        }
    }

    /**
     * Transforms the document with the stylesheet.
     *
     * @param document the document to transform; not changed
     * @return the result of the transformation
     * @throws BpmnParseException if the transformation fails or its result has no root element
     */
    @Override
    public Document process(final Document document) throws BpmnParseException {
        try {
            final DOMResult result = new DOMResult();
            this.templates.newTransformer().transform(new DOMSource(document), result);
            if (result.getNode() instanceof final Document transformed && transformed.getDocumentElement() != null) {
                return transformed;
            }
            throw new BpmnParseException("XSLT transformation of the BPMN document has no root element", null);
        } catch (final TransformerException e) {
            throw new BpmnParseException("Cannot transform BPMN document: " + e.getMessageAndLocation(), e);
        }
    }
}
