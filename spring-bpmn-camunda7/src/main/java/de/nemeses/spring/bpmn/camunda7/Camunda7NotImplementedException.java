package de.nemeses.spring.bpmn.camunda7;

import java.util.Collection;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A request of the Camunda 7 REST API that the engine cannot serve: answered with {@code 501 Not Implemented} as RFC
 * 9457 problem detail naming the endpoint, and what of it is not implemented.
 * <p>
 * Thrown by the default methods of the generated interfaces (see {@code src/main/openapi-templates}) for endpoints
 * without counterpart in the engine, and by the adapters for parameters, variable types and body members they do not
 * support.
 */
public final class Camunda7NotImplementedException extends ErrorResponseException {

    private static final long serialVersionUID = 1L;

    private Camunda7NotImplementedException(final String detail) {
        super(HttpStatus.NOT_IMPLEMENTED, ProblemDetail.forStatusAndDetail(HttpStatus.NOT_IMPLEMENTED, detail), null);
    }

    /**
     * @param endpoint the method and path pattern of the endpoint, e.g. {@code GET /job}
     * @return the exception for an endpoint without counterpart in the engine
     */
    public static Camunda7NotImplementedException endpoint(final String endpoint) {
        return new Camunda7NotImplementedException(endpoint + " is not implemented by spring-bpmn-camunda7.");
    }

    /**
     * @param endpoint the method and path pattern of the endpoint
     * @param parameters the names of the parameters or body members the adapter does not support
     * @return the exception for a supported endpoint called with unsupported parameters
     */
    public static Camunda7NotImplementedException parameters(final String endpoint,
            final Collection<String> parameters) {
        return new Camunda7NotImplementedException(endpoint + " is not implemented by spring-bpmn-camunda7 with "
                + String.join(", ", parameters) + ".");
    }

    /**
     * @param endpoint the method and path pattern of the endpoint
     * @param reason what is not implemented, as a sentence without full stop
     * @return the exception for a supported endpoint called with something the engine cannot do
     */
    public static Camunda7NotImplementedException unsupported(final String endpoint, final String reason) {
        return new Camunda7NotImplementedException(endpoint + ": " + reason + ".");
    }
}
