package de.nemeses.spring.bpmn.rest;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * The {@code page} and {@code size} query parameters of the paged lists ({@link PageDto}).
 */
final class Paging {

    private Paging() {
        // static helpers only
    }

    /**
     * @param properties the settings with the default and maximum page size
     * @param page the 0-based page index
     * @param size the requested page size, {@code null} for {@code spring.bpmn.rest.default-page-size}
     * @return the page size to use, reduced to {@code spring.bpmn.rest.max-page-size}
     * @throws ResponseStatusException with {@code 400 Bad Request} if the page is negative or the size not positive
     */
    static int pageSize(final BpmnRestProperties properties, final int page, final Integer size) {
        if (page < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "page must not be negative: " + page);
        }
        if (size == null) {
            return properties.defaultPageSize();
        }
        if (size < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "size must be positive: " + size);
        }
        return Math.min(size, properties.maxPageSize());
    }
}
