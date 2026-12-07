package de.nemeses.spring.bpmn.dmn.exec;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.StringJoiner;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;

/**
 * Converts the primary FEEL expressions to SpEL: literals, lists, names, {@code ?} and the supported functions; the
 * operators are in {@link FeelExpressionConverter}, the unary tests and the entry points in {@link FeelConverter},
 * which describes the supported FEEL.
 */
abstract class FeelPrimaryConverter {

    static final String CLOSE = ")";
    static final String COMMA = ",";
    static final String OPEN = "(";

    private final FeelScanner tokens;
    private final List<String> names;
    private final String inputSpel;
    private boolean inputRead;

    /**
     * @param text the FEEL text
     * @param names the names in scope
     * @param input the SpEL of the value that {@code ?} reads, {@code null} if there is none
     */
    FeelPrimaryConverter(final String text, final Collection<String> names, final String input) {
        this.tokens = new FeelScanner(text);
        this.names = names.stream().sorted(Comparator.comparingInt(String::length).reversed()).toList();
        this.inputSpel = input;
    }

    /**
     * @return the SpEL of the FEEL expression that follows
     * @throws ProcessEngineException if it is invalid, unsupported or reads an unknown name
     */
    abstract String expression() throws ProcessEngineException;

    FeelScanner scanner() {
        return this.tokens;
    }

    /**
     * @return the SpEL of the value that {@code ?} reads, {@code null} if there is none
     */
    String input() {
        return this.inputSpel;
    }

    /**
     * @return whether {@code ?} was read since the flag was last set
     */
    boolean inputUsed() {
        return this.inputRead;
    }

    void inputUsed(final boolean used) {
        this.inputRead = used;
    }

    void end() throws ProcessEngineException {
        if (!this.tokens.atEnd()) {
            throw this.tokens.unexpected("an operator or the end");
        }
    }

    String primary() throws ProcessEngineException {
        final String literal = this.literal();
        if (literal != null) {
            return literal;
        }
        if (this.tokens.accept(OPEN)) {
            final String expression = this.expression();
            this.tokens.expect(CLOSE);
            return OPEN + expression + CLOSE;
        }
        if (this.tokens.accept("[")) {
            return this.list("]");
        }
        if (this.inputSpel != null && this.tokens.accept("?")) {
            this.inputRead = true;
            return this.inputSpel;
        }
        final String function = this.function();
        if (function != null) {
            return function;
        }
        final String name = this.tokens.name(this.names);
        return name == null ? this.unknown() : FeelPrimaryConverter.name(name);
    }

    private String literal() throws ProcessEngineException {
        final String number = this.tokens.number();
        if (number != null) {
            return FeelPrimaryConverter.call("number", FeelPrimaryConverter.quote(number));
        }
        final String string = this.tokens.string();
        if (string != null) {
            return FeelPrimaryConverter.quote(string);
        }
        if (this.tokens.accept("@")) {
            final String text = this.tokens.string();
            if (text == null) {
                throw this.tokens.unexpected("a string");
            }
            return FeelPrimaryConverter.call("literal", FeelPrimaryConverter.quote(text));
        }
        for (final String keyword : new String[] {"true", "false", "null" }) {
            if (this.tokens.accept(keyword)) {
                return keyword;
            }
        }
        return null;
    }

    /**
     * @param close the token that ends the list, {@code null} for the end of the text
     * @return the SpEL of the list of the comma-separated expressions that follow, until the given token
     */
    String list(final String close) throws ProcessEngineException {
        final StringJoiner elements = new StringJoiner(", ", "{", "}");
        if (close == null || !this.tokens.accept(close)) {
            do {
                elements.add(this.expression());
            } while (this.tokens.accept(COMMA));
            if (close == null) {
                this.end();
            } else {
                this.tokens.expect(close);
            }
        }
        return elements.toString();
    }

    /**
     * @return the SpEL of the supported function call that follows, {@code null} with nothing consumed if none follows
     */
    private String function() throws ProcessEngineException {
        // the FEEL name, then the function of FeelFunctions by number of arguments
        final String[][] functions = {{"date and time", "dateTime", "dateTimeOf" },
            {"years and months duration", null, "yearsAndMonths" }, {"date", "date", null, "dateOf" },
            {"time", "time" }, {"duration", "duration" }, {"not", "negation" } };
        for (final String[] function : functions) {
            final int start = this.tokens.mark();
            if (this.tokens.acceptWords(function[0]) && this.tokens.peek(OPEN)) {
                final List<String> arguments = this.arguments();
                if (arguments.isEmpty() || arguments.size() >= function.length || function[arguments.size()] == null) {
                    throw new ProcessEngineException("The function '" + function[0] + "' does not take "
                            + arguments.size() + " arguments.");
                }
                return FeelPrimaryConverter.call(function[arguments.size()], arguments.toArray(String[]::new));
            }
            this.tokens.reset(start);
        }
        return null;
    }

    private List<String> arguments() throws ProcessEngineException {
        this.tokens.expect(OPEN);
        final List<String> arguments = new ArrayList<>();
        if (!this.tokens.accept(CLOSE)) {
            do {
                arguments.add(this.expression());
            } while (this.tokens.accept(COMMA));
            this.tokens.expect(CLOSE);
        }
        return arguments;
    }

    private String unknown() throws ProcessEngineException {
        if (this.tokens.peek("{")) {
            throw FeelPrimaryConverter.unsupported("contexts");
        }
        final StringJoiner words = new StringJoiner(" ");
        for (String word = this.tokens.word(); word != null; word = this.tokens.word()) {
            words.add(word);
        }
        if (words.length() == 0) {
            throw this.tokens.unexpected("a value");
        }
        if (this.tokens.peek(OPEN)) {
            throw FeelPrimaryConverter.unsupported("the function '" + words + "'");
        }
        throw new ProcessEngineException("The name '" + words + "' is unknown.");
    }

    /**
     * @return the SpEL that reads a name in scope
     */
    static String name(final String name) {
        return "#root[" + FeelPrimaryConverter.quote(name) + "]";
    }

    /**
     * @return the SpEL that calls a function of {@link FeelFunctions}
     */
    static String call(final String function, final String... arguments) {
        return "#" + FeelFunctions.PREFIX + function + OPEN + String.join(", ", arguments) + CLOSE;
    }

    /**
     * @return the SpEL that applies a comparison or arithmetic operator with {@link FeelFunctions}
     */
    static String operation(final String function, final String left, final String operator, final String right) {
        return FeelPrimaryConverter.call(function, left, FeelPrimaryConverter.quote(operator), right);
    }

    /**
     * @return the SpEL string literal of a text
     */
    static String quote(final String text) {
        return "'" + text.replace("'", "''") + "'";
    }

    static ProcessEngineException unsupported(final String part) {
        return new ProcessEngineException("FEEL " + part + " is not supported.");
    }
}
