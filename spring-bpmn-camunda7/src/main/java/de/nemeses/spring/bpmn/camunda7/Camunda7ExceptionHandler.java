package de.nemeses.spring.bpmn.camunda7;

import java.net.URI;

import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import de.nemeses.spring.bpmn.BpmnParseException;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.repository.NoSuchProcessDefinitionException;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.NoSuchProcessStepException;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Maps the exceptions of the adapters to RFC 9457 problem details, like {@code BpmnRestExceptionHandler} of
 * {@code spring-bpmn-rest}, with the request path as {@code instance}:
 * <ul>
 * <li>{@code NoSuch*Exception} of the repository API, and a {@link ProcessEngineException} caused by one: {@code 404
 * Not Found};</li>
 * <li>any other {@link ProcessEngineException}: {@code 422 Unprocessable Content};</li>
 * <li>{@link BpmnParseException}, unreadable bodies, missing parts and invalid parameters: {@code 400 Bad
 * Request};</li>
 * <li>{@link ErrorResponseException}s: their own status, e.g. {@code 501 Not Implemented} of a
 * {@link Camunda7NotImplementedException}.</li>
 * </ul>
 * Applies only to the adapters of this package, so the error handling of the application is not changed. The problem
 * details are not Camunda's own error format ({@code type} and {@code message}), but carry the same information.
 */
@RestControllerAdvice(basePackageClasses = Camunda7ExceptionHandler.class)
class Camunda7ExceptionHandler {

    @ExceptionHandler({ NoSuchProcessDefinitionException.class, NoSuchProcessInstanceException.class,
        NoSuchProcessStepException.class })
    ProblemDetail notFound(final Exception e, final HttpServletRequest request) {
        return Camunda7ExceptionHandler.problem(HttpStatus.NOT_FOUND, e.getMessage(), request);
    }

    @ExceptionHandler(ProcessEngineException.class)
    ProblemDetail processEngine(final ProcessEngineException e, final HttpServletRequest request) {
        final Throwable cause = e.getCause();
        if (cause instanceof NoSuchProcessDefinitionException || cause instanceof NoSuchProcessInstanceException
                || cause instanceof NoSuchProcessStepException) {
            return Camunda7ExceptionHandler.problem(HttpStatus.NOT_FOUND, cause.getMessage(), request);
        }
        return Camunda7ExceptionHandler.problem(HttpStatus.UNPROCESSABLE_CONTENT, e.getMessage(), request);
    }

    @ExceptionHandler({ BpmnParseException.class, HttpMessageNotReadableException.class,
        ServletRequestBindingException.class, TypeMismatchException.class, MissingServletRequestPartException.class,
        MultipartException.class })
    ProblemDetail badRequest(final Exception e, final HttpServletRequest request) {
        return Camunda7ExceptionHandler.problem(HttpStatus.BAD_REQUEST, e.getMessage(), request);
    }

    @ExceptionHandler(ErrorResponseException.class)
    ResponseEntity<ProblemDetail> errorResponse(final ErrorResponseException e, final HttpServletRequest request) {
        final ProblemDetail problem = e.getBody();
        problem.setInstance(URI.create(request.getRequestURI()));
        return ResponseEntity.of(problem).build();
    }

    private static ProblemDetail problem(final HttpStatus status, final String detail,
            final HttpServletRequest request) {
        final ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setInstance(URI.create(request.getRequestURI()));
        return problem;
    }
}
