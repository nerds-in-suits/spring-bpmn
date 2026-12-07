package de.nemeses.spring.bpmn.repository;

import java.util.List;

/**
 * One page of the result of {@link ProcessStepRepository#queryPending}.
 *
 * @param items the steps of the page, in the requested sort order
 * @param total the number of steps matching the query on all pages
 */
public record ProcessStepPage(List<ProcessStep> items, long total) {

    /**
     * Copies the items.
     */
    public ProcessStepPage {
        items = List.copyOf(items);
    }
}
