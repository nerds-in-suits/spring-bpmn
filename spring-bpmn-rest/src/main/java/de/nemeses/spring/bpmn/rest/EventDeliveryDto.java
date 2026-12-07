package de.nemeses.spring.bpmn.rest;

/**
 * Response of {@code POST /messages} and {@code POST /signals}.
 *
 * @param delivered the number of waiting tasks made due, {@code 0} if nothing waits for the event
 */
public record EventDeliveryDto(
        int delivered) {
}
