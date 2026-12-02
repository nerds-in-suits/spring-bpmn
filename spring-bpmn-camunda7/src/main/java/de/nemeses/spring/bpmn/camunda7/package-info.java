/**
 * Camunda 7 REST API (the {@code engine-rest} API of Camunda 7.24, JSON) on the BPMN engine, below
 * {@code spring.bpmn.camunda7.base-path}: adapters translate the requests into calls of the engine, all other
 * operations answer {@code 501 Not Implemented}. Errors are returned as RFC 9457 problem details.
 */
package de.nemeses.spring.bpmn.camunda7;
