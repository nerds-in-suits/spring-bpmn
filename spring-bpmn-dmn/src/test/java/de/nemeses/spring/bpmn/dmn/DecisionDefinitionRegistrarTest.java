package de.nemeses.spring.bpmn.dmn;

import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ByteArrayResource;

import de.nemeses.spring.bpmn.dmn.repository.DecisionDefinitionService;
import de.nemeses.spring.bpmn.exec.ConditionEvaluator;

class DecisionDefinitionRegistrarTest {

    private final InMemoryDecisionDefinitionService service = new InMemoryDecisionDefinitionService();

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DmnAutoConfiguration.class))
            .withBean(DecisionDefinitionService.class, () -> this.service)
            .withBean(ConditionEvaluator.class);

    private static String document(final String content) {
        return "<definitions xmlns=\"https://www.omg.org/spec/DMN/20191111/MODEL/\" name=\"n\" namespace=\"urn:own\">"
                + content + "</definitions>";
    }

    private void register(final String xml) {
        this.runner
            .withBean(DecisionDefinitionSource.class,
                    () -> () -> Stream.of(new ByteArrayResource(xml.getBytes(StandardCharsets.UTF_8))))
            .run(context -> context.getBean(DecisionDefinitionRegistrar.class).run(null));
    }

    @Test
    void registersEachDecisionWithTheUnchangedDocument() throws Exception {
        final String xml = DecisionDefinitionRegistrarTest
                .document("<decision name=\"A\"/><inputData name=\"I\"/><decision name=\"B\"/>");
        this.register(xml);
        Assertions.assertEquals(xml, this.service.retrieveLatest("A").dmnXml());
        Assertions.assertEquals(xml, this.service.retrieveLatest("B").dmnXml());
        Assertions.assertTrue(this.service.retrieveAll("I").isEmpty());
    }

    @Test
    void registersOnlyChangedDocumentsAgain() throws Exception {
        this.register(DecisionDefinitionRegistrarTest.document("<decision name=\"A\"/>"));
        this.register(DecisionDefinitionRegistrarTest.document("<decision name=\"A\"/>"));
        Assertions.assertEquals(1, this.service.retrieveAll("A").size());

        final String changed = DecisionDefinitionRegistrarTest.document("<decision name=\"A\" label=\"changed\"/>");
        this.register(changed);
        Assertions.assertEquals(2, this.service.retrieveAll("A").size());
        Assertions.assertEquals(changed, this.service.retrieveLatest("A").dmnXml());
    }

    @Test
    void rejectsInvalidDocument() {
        this.runner
            .withBean(DecisionDefinitionSource.class,
                    () -> () -> Stream.of(new ByteArrayResource("<nope/>".getBytes(StandardCharsets.UTF_8))))
            .run(context -> {
                final DecisionDefinitionRegistrar registrar = context.getBean(DecisionDefinitionRegistrar.class);
                final IllegalStateException e = Assertions.assertThrows(IllegalStateException.class,
                        () -> registrar.run(null));
                Assertions.assertInstanceOf(DmnParseException.class, e.getCause());
            });
    }

    @Test
    void readsDefaultAndConfiguredLocations() {
        this.runner.run(context -> {
            context.getBean(DecisionDefinitionRegistrar.class).run(null);
            Assertions.assertEquals(1, this.service.retrieveAll("Default").size());
        });
        this.runner
            .withPropertyValues("spring.bpmn.dmn.decision-definition-locations=classpath:/dmn/configured.dmn")
            .run(context -> {
                context.getBean(DecisionDefinitionRegistrar.class).run(null);
                Assertions.assertEquals(1, this.service.retrieveAll("Configured").size());
            });
    }

    @Test
    void needsEngine() {
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DmnAutoConfiguration.class))
            .run(context -> Assertions.assertTrue(context.getBeansOfType(DmnParser.class).isEmpty()));
    }
}
