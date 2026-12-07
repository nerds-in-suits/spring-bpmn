package de.nemeses.spring.bpmn.dmn.feel;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import javax.xml.namespace.QName;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import de.nemeses.spring.bpmn.dmn.DmnParseException;
import de.nemeses.spring.bpmn.dmn.DmnPreProcessor;
import de.nemeses.spring.bpmn.exec.BpmnNodeExecutor;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;

/**
 * Converts the FEEL expressions of the decisions of a DMN document to SpEL, after all other preprocessors that do not
 * have the lowest precedence, too.
 * <p>
 * An expression is FEEL if its {@code expressionLanguage}, else the one of the document, is missing, a FEEL URI of
 * DMN 1.1 to 1.6 or {@code feel}. Converted are the literal expressions of decisions and the input expressions, input
 * entries (unary tests on {@code cellInput}), output entries, default output entries and {@code outputValues}
 * (comma-separated expressions) of decision tables; other expressions are not evaluated anyway. What FEEL is supported
 * is described at {@link FeelConverter}.
 * <p>
 * A converted expression gets the SpEL as text, {@link #LANGUAGE} as {@code expressionLanguage} and its FEEL text in the
 * attribute {@link #FEEL_TEXT} for error messages. Its SpEL calls the functions of {@link #functions()}, which the
 * evaluation must pass as variables. Empty expressions and the input entry {@code -} are only marked as converted.
 * <p>
 * FEEL names may contain spaces, but the variables passed to an evaluation are not known here: a name with spaces is
 * recognised only if it is the name of an {@code inputData} or decision of the document (of its {@code variable}, else
 * its own), or {@code cellInput} in input entries. A name of one word need not be declared; it fails at evaluation if
 * it is not in scope.
 * <p>
 * Invalid or unsupported FEEL fails with a {@link DmnParseException} that names the expression and the part that
 * cannot be converted, so a document with such FEEL cannot be registered.
 */
@Order(Ordered.LOWEST_PRECEDENCE)
public final class FeelDmnPreProcessor implements DmnPreProcessor {

    /** The internal {@code expressionLanguage} of expressions converted from FEEL to SpEL. */
    public static final String LANGUAGE = BpmnNodeExecutor.NAMESPACE + "/feel-spel";

    /** The attribute in which a converted expression keeps its FEEL text. */
    public static final QName FEEL_TEXT = new QName(BpmnNodeExecutor.NAMESPACE, "feel");

    private static final String MODEL = "https://www.omg.org/spec/DMN/20240513/MODEL/";

    /** The FEEL URIs of DMN 1.1 to 1.6; {@code dmn-1.6.xsl} does not convert {@code expressionLanguage}. */
    private static final Collection<String> FEEL_LANGUAGES = Set.of("http://www.omg.org/spec/FEEL/20140401",
            "http://www.omg.org/spec/DMN/20180521/FEEL/", "https://www.omg.org/spec/DMN/20191111/FEEL/",
            "https://www.omg.org/spec/DMN/20211108/FEEL/", "https://www.omg.org/spec/DMN/20230324/FEEL/",
            "https://www.omg.org/spec/DMN/20240513/FEEL/");

    private static final String EXPRESSION_LANGUAGE = "expressionLanguage";
    private static final String NAME = "name";
    private static final String CELL_INPUT = "cellInput";

    FeelDmnPreProcessor() {
        // package-private for Spring
    }

    /**
     * @return the functions that converted expressions call, by the name of the SpEL variable to pass them as
     */
    public static Map<String, Method> functions() {
        return FeelFunctions.FUNCTIONS;
    }

    @Override
    public Document process(final Document document) throws DmnParseException {
        final Element root = document.getDocumentElement();
        if (!MODEL.equals(root.getNamespaceURI())) {
            return document;
        }
        final Collection<String> names = FeelDmnPreProcessor.names(root);
        final Collection<String> entryNames = new HashSet<>(names);
        entryNames.add(CELL_INPUT);
        final String language = root.getAttribute(EXPRESSION_LANGUAGE);
        final NodeList elements = root.getElementsByTagNameNS(MODEL, "*");
        for (int i = 0; i < elements.getLength(); i++) {
            final Element element = (Element) elements.item(i);
            final Kind kind = FeelDmnPreProcessor.kind(element);
            final String own = element.getAttribute(EXPRESSION_LANGUAGE);
            if (kind != null && FeelDmnPreProcessor.isFeel(own.isEmpty() ? language : own)) {
                FeelDmnPreProcessor.convert(element, kind, kind == Kind.TESTS ? entryNames : names);
            }
        }
        return document;
    }

    /**
     * @return the names of the {@code inputData} and decisions of the document
     */
    private static Collection<String> names(final Element root) {
        final Collection<String> names = new HashSet<>();
        for (Node child = root.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof final Element element && MODEL.equals(element.getNamespaceURI())
                    && ("inputData".equals(element.getLocalName()) || "decision".equals(element.getLocalName()))) {
                final Element variable = FeelDmnPreProcessor.child(element, "variable");
                final String name = (variable == null ? element : variable).getAttribute(NAME);
                if (!name.isEmpty()) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    /**
     * @return what the element is if it is a converted expression, else {@code null}
     */
    private static Kind kind(final Element element) {
        final Node parent = element.getParentNode();
        return switch (element.getLocalName()) {
        case "literalExpression" -> parent != null && "decision".equals(parent.getLocalName())
                && MODEL.equals(parent.getNamespaceURI()) ? Kind.EXPRESSION : null;
        case "inputExpression", "outputEntry", "defaultOutputEntry" -> Kind.EXPRESSION;
        case "inputEntry" -> Kind.TESTS;
        case "outputValues" -> Kind.LIST;
        default -> null;
        };
    }

    private static void convert(final Element element, final Kind kind, final Collection<String> names)
            throws DmnParseException {
        element.setAttribute(EXPRESSION_LANGUAGE, LANGUAGE);
        final Element text = FeelDmnPreProcessor.child(element, "text");
        if (text == null) {
            return;
        }
        final String feel = text.getTextContent();
        final String stripped = feel.strip();
        if (stripped.isEmpty() || kind == Kind.TESTS && "-".equals(stripped)) {
            return;
        }
        element.setAttributeNS(FEEL_TEXT.getNamespaceURI(), "spring-bpmn:" + FEEL_TEXT.getLocalPart(), feel);
        try {
            text.setTextContent(switch (kind) {
            case EXPRESSION -> FeelConverter.expression(feel, names);
            case TESTS -> FeelConverter.unaryTests(feel, names, CELL_INPUT);
            case LIST -> FeelConverter.list(feel, names);
            });
        } catch (final ProcessEngineException e) {
            throw new DmnParseException("The " + FeelDmnPreProcessor.describe(element) + " '" + feel
                    + "' cannot be converted from FEEL: " + e.getMessage(), e);
        }
    }

    /**
     * @return what the expression is, e.g. {@code input entry of decision 'Discount'}
     */
    private static String describe(final Element element) {
        final String what = switch (element.getLocalName()) {
        case "literalExpression" -> "expression";
        case "inputExpression" -> "input expression";
        case "inputEntry" -> "input entry";
        case "outputEntry" -> "output entry";
        case "defaultOutputEntry" -> "default output entry";
        default -> "output values";
        };
        Node decision = element.getParentNode();
        while (decision != null && !"decision".equals(decision.getLocalName())) {
            decision = decision.getParentNode();
        }
        return decision instanceof final Element found ? what + " of decision '" + found.getAttribute(NAME) + "'"
                : what;
    }

    private static Element child(final Element parent, final String localName) {
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof final Element element && MODEL.equals(element.getNamespaceURI())
                    && localName.equals(element.getLocalName())) {
                return element;
            }
        }
        return null;
    }

    private static boolean isFeel(final String language) {
        return language.isEmpty() || FEEL_LANGUAGES.contains(language) || "feel".equalsIgnoreCase(language);
    }

    /**
     * What an expression is.
     */
    private enum Kind {
        /** One expression. */
        EXPRESSION,
        /** Unary tests on {@code cellInput}. */
        TESTS,
        /** Comma-separated expressions. */
        LIST
    }
}
