package de.nemeses.spring.bpmn.dmn.repository;

/**
 * Thrown if no {@link DecisionDefinition} exists for a requested name.
 */
public class NoSuchDecisionDefinitionException extends Exception {

    private static final long serialVersionUID = 1L;

    /**
     * @param name the name for which no definition was found
     */
    public NoSuchDecisionDefinitionException(final String name) {
        super("No decision definition found with name '" + name + "'");
    }
}
