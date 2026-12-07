package de.nemeses.spring.bpmn.rest;

/**
 * Body of {@code POST /signals}.
 *
 * @param signalId the id of the {@code signal} root element that the signal event definitions refer to; required
 */
public record BroadcastSignalRequest(
        String signalId) {
}
