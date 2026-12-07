package de.nemeses.spring.bpmn.rest;

/**
 * Body of {@code POST /messages}.
 *
 * @param messageId the id of the {@code message} root element that the message event definitions refer to; required
 */
public record DeliverMessageRequest(
        String messageId) {
}
