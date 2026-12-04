package de.nemeses.spring.bpmn.dmn;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;

/**
 * Converts DMN 1.1 to 1.5 documents to DMN 1.6 with the stylesheet {@code xslt/dmn-1.6.xsl}, before all other
 * preprocessors.
 * <p>
 * DMN 1.2 to 1.5 documents only get the new namespaces. In DMN 1.1 documents, imports also get their namespace as the
 * required {@code name}, type references lose their prefix and the variable of a business knowledge model is moved to
 * its new position. Expression languages are not changed.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
final class DmnVersionPreProcessor extends XsltDmnPreProcessor {

    DmnVersionPreProcessor() throws DmnParseException {
        super(new ClassPathResource("xslt/dmn-1.6.xsl", DmnVersionPreProcessor.class.getClassLoader()));
    }
}
