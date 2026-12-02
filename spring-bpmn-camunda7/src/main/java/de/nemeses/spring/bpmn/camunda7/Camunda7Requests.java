package de.nemeses.spring.bpmn.camunda7;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Helpers of the adapters for the parameters, ids and dates of the Camunda 7 REST API.
 */
final class Camunda7Requests {

    /** Camunda's default date format, {@code yyyy-MM-dd'T'HH:mm:ss.SSSZ}, written in UTC. */
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSZ")
            .withZone(ZoneOffset.UTC);

    private Camunda7Requests() {
        // static helpers only
    }

    /**
     * Rejects request parameters an adapter does not support, instead of ignoring them and answering something the
     * client did not ask for.
     *
     * @param request the request
     * @param endpoint the method and path pattern of the endpoint, for the problem detail
     * @param supported the names of the supported parameters
     * @throws Camunda7NotImplementedException if the request has another parameter
     */
    static void supported(final HttpServletRequest request, final String endpoint, final Set<String> supported) {
        final List<String> unsupported = Collections.list(request.getParameterNames()).stream()
                .filter(name -> !supported.contains(name)).sorted().toList();
        if (!unsupported.isEmpty()) {
            throw Camunda7NotImplementedException.parameters(endpoint, unsupported);
        }
    }

    /**
     * Rejects body members an adapter does not support.
     *
     * @param endpoint the method and path pattern of the endpoint, for the problem detail
     * @param unsupported the names of the members that are set although they are not supported
     * @throws Camunda7NotImplementedException if there is such a member
     */
    static void unsupportedMembers(final String endpoint, final Collection<String> unsupported) {
        if (!unsupported.isEmpty()) {
            throw Camunda7NotImplementedException.parameters(endpoint, unsupported);
        }
    }

    /**
     * Rejects body members an adapter does not support.
     *
     * @param endpoint the method and path pattern of the endpoint, for the problem detail
     * @param members whether each unsupported member is set, by name, in the order to name them
     * @throws Camunda7NotImplementedException if one of them is set
     */
    static void unsupportedMembers(final String endpoint, final Map<String, Boolean> members) {
        Camunda7Requests.unsupportedMembers(endpoint, members.entrySet().stream()
                .filter(Map.Entry::getValue).map(Map.Entry::getKey).toList());
    }

    /**
     * @param id the id of a process instance or task, as in a path
     * @param entity what the id identifies, for the problem detail
     * @return the id as {@link UUID}
     * @throws ResponseStatusException {@code 404} if the id is not a UUID, because no entity has such an id
     */
    static UUID uuid(final String id, final String entity) {
        try {
            return UUID.fromString(String.valueOf(id));
        } catch (final IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No " + entity + " found with id '" + id + "'",
                    e);
        }
    }

    /**
     * @param date a date, may be {@code null}
     * @return the date in Camunda's date format, {@code null} for {@code null}
     */
    static String date(final Date date) {
        return date == null ? null : DATE_FORMAT.format(date.toInstant());
    }

    /**
     * @param first the {@code firstResult} parameter, may be {@code null}
     * @return the number of results to skip, {@code 0} if not given
     */
    static int first(final Integer first) {
        return first == null ? 0 : Math.max(0, first);
    }

    /**
     * @param max the {@code maxResults} parameter, may be {@code null}
     * @return the maximum number of results, all ({@link Integer#MAX_VALUE}) if not given, like Camunda
     */
    static int max(final Integer max) {
        return max == null ? Integer.MAX_VALUE : Math.max(0, max);
    }
}
