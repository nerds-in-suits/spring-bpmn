package de.nemeses.spring.bpmn.dmn;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.w3c.dom.Element;

import de.nemeses.spring.bpmn.dmn.model.dmn16.BusinessKnowledgeModel;
import de.nemeses.spring.bpmn.dmn.model.dmn16.Decision;
import de.nemeses.spring.bpmn.dmn.model.dmn16.Definitions;
import de.nemeses.spring.bpmn.dmn.model.dmn16.LiteralExpression;
import de.nemeses.spring.bpmn.dmn.model.dmndi.DMNShape;

class DmnParserTest {

    private static final String DMN_16 = "https://www.omg.org/spec/DMN/20240513/MODEL/";

    private static Definitions parse(final String xml, final DmnPreProcessor... preProcessors)
            throws DmnParseException {
        final Collection<DmnPreProcessor> all = new ArrayList<>(List.of(preProcessors));
        // last, because the parser sorts them
        all.add(new DmnVersionPreProcessor());
        return new DmnParser(all).parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static Decision decision(final Definitions definitions) {
        return (Decision) definitions.getDrgElement().getFirst().getValue();
    }

    @ParameterizedTest
    @CsvSource({
        "http://www.omg.org/spec/DMN/20180521/MODEL/, http://www.omg.org/spec/DMN/20180521/DMNDI/",
        "https://www.omg.org/spec/DMN/20191111/MODEL/, https://www.omg.org/spec/DMN/20191111/DMNDI/",
        "https://www.omg.org/spec/DMN/20211108/MODEL/, https://www.omg.org/spec/DMN/20191111/DMNDI/",
        "https://www.omg.org/spec/DMN/20230324/MODEL/, https://www.omg.org/spec/DMN/20230324/DMNDI/",
        "https://www.omg.org/spec/DMN/20240513/MODEL/, https://www.omg.org/spec/DMN/20230324/DMNDI/"
    })
    void parsesDmn12To16(final String model, final String dmndi) throws DmnParseException {
        final String content = """
                <%1$sdecision id="d" name="Discount">
                  <%1$sextensionElements><x:any xmlns:x="urn:x"/></%1$sextensionElements>
                  <%1$sliteralExpression><%1$stext>1 &lt; 2</%1$stext></%1$sliteralExpression>
                </%1$sdecision>
                <di:DMNDI><di:DMNDiagram><di:DMNShape dmnElementRef="own:d">
                  <dc:Bounds height="80" width="180" x="1" y="2"/>
                </di:DMNShape></di:DMNDiagram></di:DMNDI>
                """;
        final String attributes = " name=\"n\" namespace=\"urn:own\" xmlns:own=\"urn:own\" xmlns:di=\"" + dmndi
                + "\" xmlns:dc=\"http://www.omg.org/spec/DMN/20180521/DC/\">";

        for (final Definitions definitions : List.of(
                DmnParserTest.parse("<definitions xmlns=\"" + model + "\"" + attributes + content.formatted("")
                        + "</definitions>"),
                DmnParserTest.parse("<dmn:definitions xmlns:dmn=\"" + model + "\"" + attributes
                        + content.formatted("dmn:") + "</dmn:definitions>"))) {
            final Decision decision = DmnParserTest.decision(definitions);
            Assertions.assertEquals("Discount", decision.getName());
            Assertions.assertEquals("1 < 2", ((LiteralExpression) decision.getExpression().getValue()).getText());
            final DMNShape shape = (DMNShape) definitions.getDMNDI().getDMNDiagram().getFirst().getDMNDiagramElement()
                    .getFirst().getValue();
            Assertions.assertEquals("{urn:own}d", shape.getDmnElementRef().toString());
        }
    }

    @Test
    void parsesDmn11() throws DmnParseException {
        final Definitions definitions = DmnParserTest.parse("""
                <definitions xmlns="http://www.omg.org/spec/DMN/20151101/dmn.xsd" name="n" namespace="urn:own"
                    xmlns:feel="http://www.omg.org/spec/FEEL/20140401">
                  <import namespace="urn:other" importType="http://www.omg.org/spec/DMN/20151101/dmn.xsd"/>
                  <itemDefinition name="amount"><typeRef>feel:number</typeRef></itemDefinition>
                  <decision id="d" name="Discount">
                    <variable name="discount" typeRef="feel:number"/>
                    <literalExpression><text>1</text></literalExpression>
                  </decision>
                  <businessKnowledgeModel id="b" name="Knowledge">
                    <description>about</description>
                    <encapsulatedLogic><literalExpression><text>1</text></literalExpression></encapsulatedLogic>
                    <variable name="knowledge"/>
                  </businessKnowledgeModel>
                </definitions>
                """);
        Assertions.assertEquals("urn:other", definitions.getImport().getFirst().getName());
        Assertions.assertEquals("number", definitions.getItemDefinition().getFirst().getTypeRef());
        Assertions.assertEquals("number", DmnParserTest.decision(definitions).getVariable().getTypeRef());
        final BusinessKnowledgeModel knowledge = (BusinessKnowledgeModel) definitions.getDrgElement().get(1)
                .getValue();
        Assertions.assertEquals("knowledge", knowledge.getVariable().getName());
        Assertions.assertNotNull(knowledge.getEncapsulatedLogic());
    }

    @Test
    void appliesFurtherPreProcessorsToDmn16() throws DmnParseException {
        final Definitions definitions = DmnParserTest.parse("""
                <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/" name="n" namespace="urn:own">
                  <decision id="d" name="Discount"/>
                </definitions>
                """, document -> {
                    ((Element) document.getElementsByTagNameNS(DMN_16, "decision").item(0)).setAttribute("name", "New");
                    return document;
                });
        Assertions.assertEquals("New", DmnParserTest.decision(definitions).getName());
    }

    @Test
    void rejectsInvalidDocuments() {
        for (final String xml : List.of("<definitions>", "<definitions/>",
                "<definitions xmlns=\"" + DMN_16 + "\" name=\"n\" namespace=\"urn:own\"><bogus/></definitions>",
                "<!DOCTYPE d SYSTEM \"http://localhost/d.dtd\"><definitions/>")) {
            Assertions.assertThrows(DmnParseException.class, () -> DmnParserTest.parse(xml), xml);
        }
    }
}
