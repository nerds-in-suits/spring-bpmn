package de.nemeses.spring.bpmn;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.Collection;
import java.util.List;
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
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

import de.nemeses.spring.bpmn.model.bpmn20.Definitions;
import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.Unmarshaller;

/**
 * Unmarshals BPMN 2.0 XML documents into the generated object model. Documents are validated against the BPMN 2.0
 * XML Schema ({@code xsd/bpmn/BPMN20.xsd} on the classpath, also inside an executable Spring Boot jar), which is
 * loaded once per parser. Extension attributes
 * and elements in other namespaces (such as {@code spring:bean}) are allowed by the schema.
 * <p>
 * The bean applies all {@link BpmnPreProcessor} beans in their order to every document. With preprocessors, a
 * document is first read into a namespace-aware DOM (secure processing, no external DTDs or schemas), passed through
 * the preprocessors and then validated and unmarshalled; schema violations of the preprocessed document are reported
 * without line and column. Without preprocessors the document is unmarshalled directly.
 */
@Component
public class BpmnParser {

    private static final String CONTEXT_PATH = "de.nemeses.spring.bpmn.model.bpmn20"
            + ":de.nemeses.spring.bpmn.model.bpmndi:de.nemeses.spring.bpmn.model.dc"
            + ":de.nemeses.spring.bpmn.model.di";

    private static final String SCHEMA_LOCATION = "/xsd/bpmn/BPMN20.xsd";

    private final JAXBContext context;
    private final Schema schema;
    private final Collection<? extends BpmnPreProcessor> preProcessors;
    private final DocumentBuilderFactory documentBuilderFactory;

    /**
     * Creates a parser without preprocessors.
     *
     * @throws BpmnParseException if the JAXB context or the BPMN schema cannot be loaded
     */
    public BpmnParser() throws BpmnParseException {
        this(List.of());
    }

    @Autowired
    BpmnParser(final ObjectProvider<BpmnPreProcessor> preProcessors) throws BpmnParseException {
        // also respects @Order on @Bean methods, which is not visible on the instances
        this(preProcessors.orderedStream());
    }

    /**
     * @param preProcessors the preprocessors, applied to every document in the order of
     *            {@link org.springframework.core.Ordered} or {@link org.springframework.core.annotation.Order}
     * @throws BpmnParseException if the JAXB context or the BPMN schema cannot be loaded
     */
    public BpmnParser(final Collection<? extends BpmnPreProcessor> preProcessors) throws BpmnParseException {
        this(preProcessors.stream().sorted(AnnotationAwareOrderComparator.INSTANCE));
    }

    private BpmnParser(final Stream<? extends BpmnPreProcessor> orderedPreProcessors) throws BpmnParseException {
        this.preProcessors = orderedPreProcessors.toList();
        this.documentBuilderFactory = BpmnParser.createDocumentBuilderFactory();
        try {
            this.context = JAXBContext.newInstance(CONTEXT_PATH, BpmnParser.class.getClassLoader());
            this.schema = BpmnParser.loadSchema();
        } catch (final JAXBException e) {
            throw new BpmnParseException("Cannot create JAXB context", e);
        }
    }

    private static Schema loadSchema() throws BpmnParseException {
        try {
            final URL location = BpmnParser.class.getResource(SCHEMA_LOCATION);
            if (location == null) {
                throw new BpmnParseException("BPMN schema " + SCHEMA_LOCATION + " not found on classpath", null);
            }
            final SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            // the schema includes its siblings from the classpath; "nested" is the jar-in-jar URL protocol of an
            // executable Spring Boot jar
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "file,jar,jrt,nested");
            return factory.newSchema(location);
        } catch (final SAXException e) {
            throw new BpmnParseException("Cannot load BPMN schema " + SCHEMA_LOCATION, e);
        }
    }

    private static DocumentBuilderFactory createDocumentBuilderFactory() throws BpmnParseException {
        try {
            final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setExpandEntityReferences(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return factory;
        } catch (final ParserConfigurationException e) {
            throw new BpmnParseException("Cannot create XML document builder", e);
        }
    }

    /**
     * @param xml the BPMN document; not closed by this method
     * @return the root {@code definitions} element
     * @throws BpmnParseException if the document is not well-formed XML, a preprocessor fails, the (preprocessed)
     *             document does not conform to the BPMN 2.0 schema or its root is not a {@code definitions} element
     */
    public Definitions parse(final InputStream xml) throws BpmnParseException {
        try {
            final Unmarshaller unmarshaller = this.context.createUnmarshaller();
            unmarshaller.setSchema(this.schema);
            final Object result = this.preProcessors.isEmpty() ? unmarshaller.unmarshal(xml)
                    : unmarshaller.unmarshal(this.preProcess(xml));
            if (result instanceof JAXBElement<?> element && element.getValue() instanceof Definitions definitions) {
                return definitions;
            }
            throw new BpmnParseException("Document root is not a BPMN definitions element", null);
        } catch (final JAXBException e) {
            throw new BpmnParseException(BpmnParser.message(e), e);
        }
    }

    private Document preProcess(final InputStream xml) throws BpmnParseException {
        try {
            final DocumentBuilder builder = this.documentBuilderFactory.newDocumentBuilder();
            // reports fatal errors only by exception, not also on standard error like the default handler
            builder.setErrorHandler(new DefaultHandler());
            Document document = builder.parse(xml);
            for (final BpmnPreProcessor preProcessor : this.preProcessors) {
                document = preProcessor.process(document);
            }
            return document;
        } catch (final SAXParseException e) {
            throw new BpmnParseException(BpmnParser.message(e), e);
        } catch (final SAXException | IOException e) {
            throw new BpmnParseException("Cannot read BPMN document: " + e.getMessage(), e);
        } catch (final ParserConfigurationException e) {
            throw new BpmnParseException("Cannot create XML document builder", e);
        }
    }

    private static String message(final SAXParseException e) {
        if (e.getLineNumber() < 0) {
            return "Invalid BPMN document: " + e.getMessage();
        }
        return "Invalid BPMN document at line " + e.getLineNumber() + ", column " + e.getColumnNumber() + ": "
                + e.getMessage();
    }

    private static String message(final JAXBException e) {
        final Throwable cause = e.getLinkedException() == null ? e.getCause() : e.getLinkedException();
        if (cause instanceof final SAXParseException parseException) {
            return BpmnParser.message(parseException);
        }
        final String detail = cause == null ? e.getMessage() : cause.getMessage();
        return detail == null ? "Cannot parse BPMN document" : "Cannot parse BPMN document: " + detail;
    }
}
