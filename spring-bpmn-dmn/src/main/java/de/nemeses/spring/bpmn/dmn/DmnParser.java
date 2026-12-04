package de.nemeses.spring.bpmn.dmn;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.Collection;
import java.util.stream.Stream;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.w3c.dom.Document;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

import de.nemeses.spring.bpmn.dmn.model.dmn16.Definitions;
import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.Unmarshaller;

/**
 * Unmarshals DMN documents into the generated object model of DMN 1.6.
 * <p>
 * A document is read into a namespace-aware DOM (secure processing, no external DTDs or schemas), passed through all
 * {@link DmnPreProcessor} beans in their order, which also convert older DMN versions, and then validated against the
 * DMN 1.6 XML Schema ({@code xsd/dmn/DMN16.xsd} on the classpath). Schema violations are therefore reported without
 * line and column.
 */
public class DmnParser {

    private static final String CONTEXT_PATH = "de.nemeses.spring.bpmn.dmn.model.dmn16"
            + ":de.nemeses.spring.bpmn.dmn.model.dmndi:de.nemeses.spring.bpmn.dmn.model.dc"
            + ":de.nemeses.spring.bpmn.dmn.model.di";

    private static final String SCHEMA_LOCATION = "/xsd/dmn/DMN16.xsd";

    private final JAXBContext context;
    private final Schema schema;
    private final Collection<? extends DmnPreProcessor> preProcessors;
    private final DocumentBuilderFactory documentBuilderFactory;

    @Autowired
    DmnParser(final ObjectProvider<DmnPreProcessor> preProcessors) throws DmnParseException {
        // also respects @Order on @Bean methods, which is not visible on the instances
        this(preProcessors.orderedStream());
    }

    /**
     * @param preProcessors the preprocessors, applied to every document in the order of
     *            {@link org.springframework.core.Ordered} or {@link org.springframework.core.annotation.Order}
     * @throws DmnParseException if the JAXB context or the DMN schema cannot be loaded
     */
    DmnParser(final Collection<? extends DmnPreProcessor> preProcessors) throws DmnParseException {
        this(preProcessors.stream().sorted(AnnotationAwareOrderComparator.INSTANCE));
    }

    private DmnParser(final Stream<? extends DmnPreProcessor> orderedPreProcessors) throws DmnParseException {
        this.preProcessors = orderedPreProcessors.toList();
        this.documentBuilderFactory = DmnParser.createDocumentBuilderFactory();
        try {
            this.context = JAXBContext.newInstance(CONTEXT_PATH, DmnParser.class.getClassLoader());
            this.schema = DmnParser.loadSchema();
        } catch (final JAXBException e) {
            throw new DmnParseException("Cannot create JAXB context", e);
        }
    }

    private static Schema loadSchema() throws DmnParseException {
        try {
            final URL location = DmnParser.class.getResource(SCHEMA_LOCATION);
            if (location == null) {
                throw new DmnParseException("DMN schema " + SCHEMA_LOCATION + " not found on classpath", null);
            }
            final SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            // the schema imports its siblings from the classpath; "nested" is the jar-in-jar URL protocol of an
            // executable Spring Boot jar
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "file,jar,jrt,nested");
            return factory.newSchema(location);
        } catch (final SAXException e) {
            throw new DmnParseException("Cannot load DMN schema " + SCHEMA_LOCATION, e);
        }
    }

    private static DocumentBuilderFactory createDocumentBuilderFactory() throws DmnParseException {
        try {
            final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setExpandEntityReferences(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return factory;
        } catch (final ParserConfigurationException e) {
            throw new DmnParseException("Cannot create XML document builder", e);
        }
    }

    /**
     * @param xml the DMN document (1.1 to 1.6); not closed by this method
     * @return the root {@code definitions} element
     * @throws DmnParseException if the document is not well-formed XML, a preprocessor fails, the preprocessed document
     *             does not conform to the DMN 1.6 schema or its root is not a {@code definitions} element
     */
    public Definitions parse(final InputStream xml) throws DmnParseException {
        try {
            final Unmarshaller unmarshaller = this.context.createUnmarshaller();
            unmarshaller.setSchema(this.schema);
            if (unmarshaller.unmarshal(this.preProcess(xml)) instanceof final JAXBElement<?> element
                    && element.getValue() instanceof final Definitions definitions) {
                return definitions;
            }
            throw new DmnParseException("Document root is not a DMN definitions element", null);
        } catch (final JAXBException e) {
            final Throwable cause = e.getLinkedException() == null ? e : e.getLinkedException();
            throw new DmnParseException("Invalid DMN document: " + cause.getMessage(), e);
        }
    }

    private Document preProcess(final InputStream xml) throws DmnParseException {
        try {
            final DocumentBuilder builder = this.documentBuilderFactory.newDocumentBuilder();
            // reports fatal errors only by exception, not also on standard error like the default handler
            builder.setErrorHandler(new DefaultHandler());
            Document document = builder.parse(xml);
            for (final DmnPreProcessor preProcessor : this.preProcessors) {
                document = preProcessor.process(document);
            }
            return document;
        } catch (final SAXParseException e) {
            throw new DmnParseException("Invalid DMN document at line " + e.getLineNumber() + ", column "
                    + e.getColumnNumber() + ": " + e.getMessage(), e);
        } catch (final SAXException | IOException e) {
            throw new DmnParseException("Cannot read DMN document: " + e.getMessage(), e);
        } catch (final ParserConfigurationException e) {
            throw new DmnParseException("Cannot create XML document builder", e);
        }
    }
}
