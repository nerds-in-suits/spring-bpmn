package de.nemeses.spring.bpmn.camunda7;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.repository.NoSuchProcessDefinitionException;
import de.nemeses.spring.bpmn.repository.ProcessDefinition;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.bpmn.camunda7.model.ProcessDefinitionDto;

/**
 * Translates the process definition versions of the engine into Camunda's process definitions:
 * <ul>
 * <li>the Camunda {@code key} is the name of the definition (the {@code name} or else the {@code id} of the BPMN
 * process);</li>
 * <li>the Camunda {@code version} is the 1-based number of the version by creation date, oldest first;</li>
 * <li>the Camunda {@code id} is {@code <key>:<version>}, like the first two parts of Camunda's own ids; it is parsed
 * at the last colon, so a key may contain colons.</li>
 * </ul>
 * The engine has no deployments, tenants, categories, version tags or suspension, so those members are empty and
 * {@code suspended} is {@code false}.
 * <p>
 * Looking up versions reads all versions of the name; {@link #ids()} remembers them for the definitions of one
 * response.
 */
@Component
class DefinitionVersions {

    /** A version number: positive, at most 9 digits, so it is an {@code int}. */
    private static final Pattern VERSION = Pattern.compile("[1-9][0-9]{0,8}");

    private final ProcessDefinitionService definitions;

    DefinitionVersions(final ProcessDefinitionService definitions) {
        this.definitions = definitions;
    }

    /**
     * @param name the definition name
     * @return all versions of the name as a {@link List}, oldest first, so that the index is the version number minus
     *         one; empty if none is registered
     */
    List<ProcessDefinition> versions(final String name) {
        return this.definitions.retrieveAll(name).stream()
                .sorted(Comparator.comparing(ProcessDefinition::createdDate)).toList();
    }

    /**
     * @param id a Camunda process definition id ({@code <key>:<version>})
     * @return the version of that id
     * @throws NoSuchProcessDefinitionException if the id is malformed or there is no such version
     */
    ProcessDefinition retrieve(final String id) throws NoSuchProcessDefinitionException {
        final int colon = id.lastIndexOf(':');
        final String number = id.substring(colon + 1);
        if (colon > 0 && VERSION.matcher(number).matches()) {
            final int version = Integer.parseInt(number);
            final List<ProcessDefinition> versions = this.versions(id.substring(0, colon));
            if (version <= versions.size()) {
                return versions.get(version - 1);
            }
        }
        throw new NoSuchProcessDefinitionException(id);
    }

    /**
     * @return the ids and DTOs of definitions, remembering the versions of each name they read
     */
    DefinitionIds ids() {
        return new DefinitionIds();
    }

    /**
     * Ids and DTOs of the definitions of one response.
     */
    final class DefinitionIds {

        private final Map<String, List<ProcessDefinition>> versions = new HashMap<>();

        private DefinitionIds() {
            // created by ids()
        }

        /**
         * @param definition a definition version
         * @return its version number, 1-based by creation date; {@code 0} if it is not registered (any more)
         */
        int version(final ProcessDefinition definition) {
            final List<ProcessDefinition> all = this.versions.computeIfAbsent(definition.name(),
                    DefinitionVersions.this::versions);
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).createdDate().getTime() == definition.createdDate().getTime()) {
                    return i + 1;
                }
            }
            return 0;
        }

        /**
         * @param definition a definition version
         * @return its Camunda id
         */
        String idOf(final ProcessDefinition definition) {
            return definition.name() + ":" + this.version(definition);
        }

        /**
         * @param definition a definition version
         * @return it as Camunda process definition
         */
        ProcessDefinitionDto dto(final ProcessDefinition definition) {
            return new ProcessDefinitionDto()
                    .id(this.idOf(definition))
                    .key(definition.name())
                    .name(definition.name())
                    .version(this.version(definition))
                    .suspended(false);
        }
    }
}
