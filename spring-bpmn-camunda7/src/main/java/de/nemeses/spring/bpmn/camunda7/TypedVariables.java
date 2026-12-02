package de.nemeses.spring.bpmn.camunda7;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import de.nemeses.spring.bpmn.camunda7.model.VariableValueDto;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Translates between Camunda's typed variables ({@code {"value": ..., "type": ..., "valueInfo": {...}}}) and the plain
 * JSON values of the engine's process variables.
 * <p>
 * Writing a variable maps its value by type: {@code String}, {@code Boolean}, {@code Short}, {@code Integer},
 * {@code Long} and {@code Double} are converted to that type; {@code Json}, and {@code Object} with
 * {@code valueInfo.serializationDataFormat} {@code application/json}, are parsed from their JSON string (or taken as
 * they are if the value is not a string); without type the value is taken as it is. Other types ({@code Null},
 * {@code Date}, {@code Bytes}, {@code File}, {@code Xml}, Java-serialized {@code Object}s) and {@code null} values are
 * not supported ({@code 501}), because the engine stores JSON values only and treats {@code null} as removal.
 * <p>
 * Reading a variable derives its type from the stored value: strings, booleans and numbers get their type
 * ({@code BigDecimal} as {@code Double}, {@code BigInteger} as {@code Long}), objects and arrays become {@code Json}
 * with the value as JSON string.
 */
@Component
class TypedVariables {

    private static final String JSON = "Json";

    /** The primitive types by lower case name, and the class their values are converted to. */
    private static final Map<String, Class<?>> SIMPLE = Map.of("string", String.class, "boolean", Boolean.class,
            "short", Short.class, "integer", Integer.class, "long", Long.class, "double", Double.class);

    private final JsonMapper json;

    TypedVariables(final JsonMapper json) {
        this.json = json;
    }

    /**
     * @param variables the process variables
     * @return the variables as typed values, in the order of the map
     */
    Map<String, VariableValueDto> typed(final Map<String, Object> variables) {
        final Map<String, VariableValueDto> typed = new LinkedHashMap<>();
        variables.forEach((name, value) -> typed.put(name, this.typed(value)));
        return typed;
    }

    /**
     * @param value a variable value
     * @return the typed value
     */
    VariableValueDto typed(final Object value) {
        final VariableValueDto dto = new VariableValueDto().valueInfo(Map.of());
        return switch (value) {
        case null -> dto.type("Null");
        case final String string -> dto.type("String").value(string);
        case final Boolean bool -> dto.type("Boolean").value(bool);
        case final Short number -> dto.type("Short").value(number);
        case final Integer number -> dto.type("Integer").value(number);
        case final Long number -> dto.type("Long").value(number);
        case final BigInteger number -> dto.type("Long").value(number.longValue());
        case final BigDecimal number -> dto.type("Double").value(number.doubleValue());
        case final Number number -> dto.type("Double").value(number.doubleValue());
        default -> dto.type(JSON).value(this.json.writeValueAsString(value));
        };
    }

    /**
     * @param endpoint the method and path pattern of the endpoint, for the problem details
     * @param variables typed variables, may be {@code null}
     * @return the plain values, in the order of the map; empty for {@code null}
     */
    Map<String, Object> plain(final String endpoint, final Map<String, VariableValueDto> variables) {
        final Map<String, Object> plain = new LinkedHashMap<>();
        if (variables != null) {
            variables.forEach((name, value) -> plain.put(name, this.plain(endpoint, name, value)));
        }
        return plain;
    }

    /**
     * @param endpoint the method and path pattern of the endpoint, for the problem details
     * @param name the variable name, for the problem details
     * @param typed a typed value
     * @return the plain value, never {@code null}
     * @throws Camunda7NotImplementedException for an unsupported type or a {@code null} value
     * @throws ResponseStatusException {@code 400} if the value does not match its type
     */
    Object plain(final String endpoint, final String name, final VariableValueDto typed) {
        final Object value = typed == null ? null : typed.getValue();
        if (value == null) {
            throw Camunda7NotImplementedException.unsupported(endpoint, "variable '" + name + "' has no value,"
                    + " but the engine does not store null values");
        }
        final String declared = typed.getType();
        final String type = declared == null ? "" : declared.toLowerCase(Locale.ROOT);
        try {
            final Class<?> simple = SIMPLE.get(type);
            if (simple != null) {
                return this.json.convertValue(value, simple);
            }
            return this.structured(endpoint, name, typed, type);
        } catch (final JacksonException | IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The value of variable '" + name
                    + "' is not of type '" + declared + "'.", e);
        }
    }

    /**
     * @param names the names of the variables to remove
     * @return the changes that remove them in {@code ProcessEngineService.updateVariables}: each name with value
     *         {@code null}
     */
    static Map<String, Object> removals(final Collection<String> names) {
        final Map<String, Object> removals = new LinkedHashMap<>();
        for (final String name : names) {
            removals.put(name, null);
        }
        return removals;
    }

    /**
     * @return the value of a variable without type, of type {@code Json} or {@code Object}
     */
    private Object structured(final String endpoint, final String name, final VariableValueDto typed,
            final String type) {
        final Object value = typed.getValue();
        if (type.isEmpty()) {
            return value;
        }
        if ("json".equals(type)) {
            return this.parse(value);
        }
        if ("object".equals(type)) {
            return this.object(endpoint, name, typed);
        }
        throw Camunda7NotImplementedException.unsupported(endpoint, "variable '" + name + "' has type '"
                + typed.getType() + "', which the engine does not support");
    }

    private Object object(final String endpoint, final String name, final VariableValueDto typed) {
        final Map<String, Object> info = typed.getValueInfo();
        final Object format = info == null ? null : info.get("serializationDataFormat");
        if (!"application/json".equals(format)) {
            throw Camunda7NotImplementedException.unsupported(endpoint, "variable '" + name + "' is an Object with"
                    + " serialization data format '" + format + "', the engine supports only application/json");
        }
        return this.parse(typed.getValue());
    }

    private Object parse(final Object value) {
        return value instanceof final String string ? this.json.readValue(string, Object.class) : value;
    }
}
