package de.nemeses.spring.bpmn.dmn;

/**
 * Thrown if a DMN document cannot be parsed.
 */
public class DmnParseException extends Exception {

    private static final long serialVersionUID = 1L;

    /**
     * @param message the detail message
     * @param cause the cause, may be {@code null}
     */
    public DmnParseException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
