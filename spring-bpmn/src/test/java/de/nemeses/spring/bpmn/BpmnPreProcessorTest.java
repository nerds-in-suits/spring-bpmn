package de.nemeses.spring.bpmn;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import de.nemeses.spring.bpmn.model.bpmn20.Definitions;
import de.nemeses.spring.bpmn.model.bpmn20.Process;

class BpmnPreProcessorTest {

    private static final String BPMN_NAMESPACE = "http://www.omg.org/spec/BPMN/20100524/MODEL";

    private static final String DOCUMENT = "<definitions xmlns=\"" + BPMN_NAMESPACE
            + "\" id=\"d\" targetNamespace=\"urn:t\"><process id=\"p\" name=\"Original\"><task id=\"t\"/></process>"
            + "</definitions>";

    private static Definitions parse(final BpmnParser parser, final String xml) throws BpmnParseException {
        return parser.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static String processName(final Definitions definitions) {
        return ((Process) definitions.getRootElement().get(0).getValue()).getName();
    }

    private static Element process(final Document document) {
        return (Element) document.getElementsByTagNameNS(BPMN_NAMESPACE, "process").item(0);
    }

    @Test
    void appliesPreProcessorsInTheirOrder() throws Exception {
        final BpmnParser parser = new BpmnParser(List.of(new Rename("B", 2), new Rename("A", 1)));
        Assertions.assertEquals("OriginalAB", processName(parse(parser, DOCUMENT)));
    }

    @Test
    void validatesPreProcessedDocument() throws Exception {
        final BpmnParser parser = new BpmnParser(List.<BpmnPreProcessor>of(document -> {
            process(document).appendChild(document.createElementNS(BPMN_NAMESPACE, "noSuchTask"));
            return document;
        }));
        final BpmnParseException e = Assertions.assertThrows(BpmnParseException.class,
                () -> parse(parser, DOCUMENT));
        Assertions.assertTrue(e.getMessage().startsWith("Invalid BPMN document: "), e.getMessage());
        Assertions.assertTrue(e.getMessage().contains("noSuchTask"), e.getMessage());
    }

    @Test
    void rejectsMalformedXmlBeforePreProcessing() throws Exception {
        final BpmnParser parser = new BpmnParser(List.<BpmnPreProcessor>of(document -> {
            throw new AssertionError("not called");
        }));
        final BpmnParseException e = Assertions.assertThrows(BpmnParseException.class,
                () -> parse(parser, "<definitions>"));
        Assertions.assertTrue(e.getMessage().startsWith("Invalid BPMN document at line 1"), e.getMessage());
    }

    @Test
    void transformsWithStylesheet() throws Exception {
        final BpmnParser parser = new BpmnParser(List.of(new NameProcesses()));
        Assertions.assertEquals("Transformed", processName(parse(parser, DOCUMENT)));
    }

    @Test
    void rejectsInvalidStylesheet() {
        Assertions.assertThrows(BpmnParseException.class, () -> new XsltBpmnPreProcessor(
                new ByteArrayResource("<no-stylesheet/>".getBytes(StandardCharsets.UTF_8))) {
            // anonymous subclass of the abstract base class
        });
    }

    @Test
    void parserBeanAppliesPreProcessorBeansInTheirOrder() {
        final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PreProcessorConfiguration.class)
            .withBean(BpmnParser.class);
        runner.run(context -> Assertions.assertEquals("TransformedAB",
                processName(parse(context.getBean(BpmnParser.class), DOCUMENT))));
    }

    /**
     * Appends its suffix to the name of the process.
     */
    private record Rename(String suffix, int order) implements BpmnPreProcessor, Ordered {

        @Override
        public Document process(final Document document) {
            final Element process = BpmnPreProcessorTest.process(document);
            process.setAttribute("name", process.getAttribute("name") + this.suffix);
            return document;
        }

        @Override
        public int getOrder() {
            return this.order;
        }
    }

    /**
     *
     */
    static final class NameProcesses extends XsltBpmnPreProcessor implements Ordered {

        NameProcesses() throws BpmnParseException {
            super(new ClassPathResource("xslt/name-processes.xsl"));
        }

        @Override
        public int getOrder() {
            return 0;
        }
    }

    /**
     * Registers the preprocessors in another order than they run; no {@code @Configuration}, so that the component
     * scans of other tests do not pick it up.
     */
    static class PreProcessorConfiguration {

        @Bean
        BpmnPreProcessor second() {
            return new Rename("B", 2);
        }

        @Bean
        @Order(1)
        BpmnPreProcessor first() {
            // a lambda has no order of its own, only the one of the bean method
            return document -> new Rename("A", 0).process(document);
        }

        @Bean
        BpmnPreProcessor transform() throws BpmnParseException {
            return new NameProcesses();
        }
    }
}
