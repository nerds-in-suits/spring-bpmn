package de.nemeses.spring.bpmn.rest;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;

/**
 * Messages and signals ({@link ProcessEngineService#deliverMessage}, {@link ProcessEngineService#broadcastSignal}):
 * <ul>
 * <li>{@code POST /messages}: delivers the message of the body {@link DeliverMessageRequest};</li>
 * <li>{@code POST /signals}: broadcasts the signal of the body {@link BroadcastSignalRequest}.</li>
 * </ul>
 * A message or signal is identified by the {@code id} of its {@code message} or {@code signal} root element, not by
 * its name, and carries no data. Both answer {@code 200 OK} with the number of waiting tasks made due
 * ({@link EventDeliveryDto}), {@code 0} if nothing waits for the event, which is then dropped; a waiting message or
 * signal start event starts its instance asynchronously, so the instance is not in the response. A missing or blank
 * id answers {@code 400 Bad Request}, a task backend that cannot deliver events {@code 422}.
 */
@RestController
class EventController {

    private final ProcessEngineService engine;

    EventController(final ProcessEngineService engine) {
        this.engine = engine;
    }

    @PostMapping("/messages")
    EventDeliveryDto deliverMessage(@RequestBody final DeliverMessageRequest request) throws ProcessEngineException {
        EventController.require(request.messageId(), "messageId");
        return new EventDeliveryDto(this.engine.deliverMessage(request.messageId()));
    }

    @PostMapping("/signals")
    EventDeliveryDto broadcastSignal(@RequestBody final BroadcastSignalRequest request)
            throws ProcessEngineException {
        EventController.require(request.signalId(), "signalId");
        return new EventDeliveryDto(this.engine.broadcastSignal(request.signalId()));
    }

    private static void require(final String id, final String field) {
        if (id == null || id.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is required.");
        }
    }
}
