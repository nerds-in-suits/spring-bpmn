package de.nemeses.spring.bpmn.camunda7;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.w3c.dom.Element;

import de.nemeses.spring.bpmn.BpmnParseException;
import de.nemeses.spring.bpmn.BpmnParser;
import de.nemeses.spring.bpmn.exec.BpmnNodeExecutor;
import de.nemeses.spring.bpmn.exec.BpmnNodeImplementation;
import de.nemeses.spring.bpmn.model.bpmn20.CallActivity;
import de.nemeses.spring.bpmn.model.bpmn20.FlowElement;
import de.nemeses.spring.bpmn.model.bpmn20.Process;
import de.nemeses.spring.bpmn.model.bpmn20.ServiceTask;

/**
 * {@link Camunda7BpmnPreProcessor} in the parser and the real engine.
 */
@SpringBootTest(classes = { TestEngineConfiguration.class, Camunda7BpmnPreProcessorTest.Beans.class })
class Camunda7BpmnPreProcessorTest {

    private static final String PARENT = "camunda7-parent";

    private static final String CHILD = "camunda7-child";

    private static final String COLLECTED = "collected";

    @Autowired
    private BpmnParser parser;

    @Autowired
    private TestProcesses processes;

    /**
     * @param element the flow element of the process
     * @return the process of a document, which is named "Name" in the document
     */
    private Process parse(final String element) throws BpmnParseException {
        final String xml = "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" id=\"d\""
                + " targetNamespace=\"urn:t\" xmlns:camunda=\"http://camunda.org/schema/1.0/bpmn\""
                + " xmlns:spring=\"" + BpmnNodeExecutor.NAMESPACE + "\">"
                + "<process id=\"p\" name=\"Name\">" + element + "</process></definitions>";
        return (Process) this.parser.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
                .getRootElement().getFirst().getValue();
    }

    private FlowElement element(final String element) throws BpmnParseException {
        return this.parse(element).getFlowElement().getFirst().getValue();
    }

    private String bean(final String attributes) throws BpmnParseException {
        return ((ServiceTask) this.element("<serviceTask id=\"t\" " + attributes + "/>")).getOtherAttributes()
                .get(BpmnNodeExecutor.BEAN_ATTRIBUTE);
    }

    /**
     * @param extensions the extension elements of a call activity
     * @return the direction and source of its variable mappings
     */
    private Collection<String> mappings(final String extensions) throws BpmnParseException {
        final CallActivity call = (CallActivity) this.element("<callActivity id=\"c\" calledElement=\"x\">"
                + "<extensionElements>" + extensions + "</extensionElements></callActivity>");
        final Collection<String> mappings = new ArrayList<>();
        for (final Object any : call.getExtensionElements().getAny()) {
            final Element element = (Element) any;
            Assertions.assertEquals(BpmnNodeExecutor.NAMESPACE, element.getNamespaceURI());
            mappings.add(element.getLocalName() + ":" + element.getAttribute("source"));
        }
        return mappings;
    }

    @Test
    void testExecute() throws Exception {
        try (InputStream in = Camunda7BpmnPreProcessorTest.class.getResourceAsStream("/bpmn/camunda7-parent.bpmn")) {
            this.processes.register(PARENT, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        this.processes.register(CHILD, TestProcesses.straight(CHILD));

        final List<String> items = List.of("a", "b", "c");
        final Map<String, Object> large = this.processes
                .finished(PARENT, Map.of("amount", 10, "items", items, COLLECTED, "")).variables();
        // two of three instances are enough
        Assertions.assertEquals("ab", large.get(COLLECTED));
        Assertions.assertEquals("ab", large.get("output"));
        Assertions.assertFalse(large.containsKey("input"));
        Assertions.assertFalse(this.processes.finished(PARENT, Map.of("amount", 1, "items", items, COLLECTED, ""))
                .variables().containsKey("output"));
    }

    @Test
    void testOtherDocumentsAreUnchanged() throws Exception {
        final Process process = this.parse("<callActivity id=\"c\" calledElement=\"x\"/>");
        Assertions.assertEquals("Name", process.getName());
        Assertions.assertNull(((CallActivity) process.getFlowElement().getFirst().getValue()).getExtensionElements());
    }

    @Test
    void testProcessIsNamedById() throws Exception {
        Assertions.assertNull(this.parse("<userTask id=\"t\" camunda:assignee=\"ann\"/>").getName());
    }

    @Test
    void testDelegateExpression() throws Exception {
        Assertions.assertEquals("ship", this.bean("camunda:delegateExpression=\"${ship}\""));
        Assertions.assertEquals("ship", this.bean("camunda:delegateExpression=\" #{ ship } \""));
        Assertions.assertEquals("own", this.bean("camunda:delegateExpression=\"${ship}\" spring:bean=\"own\""));
        Assertions.assertNull(this.bean("camunda:delegateExpression=\"${ship.by('air')}\""));
        Assertions.assertNull(this.bean("camunda:delegateExpression=\"${ship}${other}\""));
        Assertions.assertNull(this.bean("camunda:class=\"org.example.Ship\""));
    }

    @Test
    void testVariableMappings() throws Exception {
        final String in = "<camunda:in variables=\"all\"/>";
        final String out = "<camunda:out variables=\"all\"/>";
        final String businessKey = "<camunda:in businessKey=\"b\"/>";
        Assertions.assertEquals(List.of(), this.mappings(in + out + businessKey));
        Assertions.assertEquals(List.of("in:camunda:none"), this.mappings(businessKey));
        // a mapping without source is rejected by the engine when the call activity is reached
        Assertions.assertEquals(List.of("in:"), this.mappings(in));
        Assertions.assertEquals(List.of("in:", "out:a"),
                this.mappings("<camunda:out source=\"a\" target=\"b\"/>" + in));
        Assertions.assertEquals(List.of("in:"), this.mappings("<camunda:in sourceExpression=\"${a}\" target=\"b\"/>"));
    }

    /**
     * No {@code @Configuration}, so that no component scan picks it up.
     */
    static class Beans {

        /**
         * @return appends the variable {@code item} to the variable {@code collected}
         */
        @Bean
        BpmnNodeImplementation collector() {
            return context -> context.setVariable(COLLECTED,
                    context.variables().get(COLLECTED).toString() + context.variables().get("item"));
        }
    }
}
