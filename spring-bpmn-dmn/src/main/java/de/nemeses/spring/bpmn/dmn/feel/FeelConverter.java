package de.nemeses.spring.bpmn.dmn.feel;

import java.util.Collection;
import java.util.StringJoiner;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;

/**
 * Converts FEEL expressions and unary tests to SpEL that {@link de.nemeses.spring.bpmn.exec.ConditionEvaluator} can
 * evaluate, with the functions of {@link FeelFunctions} as SpEL variables; the expressions are converted by
 * {@link FeelExpressionConverter} and {@link FeelPrimaryConverter}.
 * <p>
 * Supported are number, string and boolean literals, {@code null}, lists ({@code [1, 2]}), names, also declared ones
 * with spaces ({@code Risk category}), paths ({@code customer.age}, also the properties of dates, times and durations such as
 * {@code birthday.year}), arithmetic ({@code + - * / **}), comparisons ({@code = != < <= > >=}), {@code and},
 * {@code or}, {@code not(...)}, {@code between}, {@code in}, {@code if ... then ... else}, the literals
 * {@code date("...")}, {@code date(year, month, day)}, {@code time("...")}, {@code date and time("...")},
 * {@code date and time(date, time)}, {@code duration("...")}, {@code years and months duration(from, to)} and
 * {@code @"..."}.
 * <p>
 * Unary tests are {@code -}, comparisons ({@code < 5}), intervals ({@code [1..10]}, {@code ]1..10[}), values
 * ({@code "gold"}, which also match an element of a list value), boolean expressions on {@code ?}
 * ({@code ? > 5 and ? < 10}), lists of them separated by commas, any of which must match, and {@code not(...)} of such
 * a list. {@code null} matches no comparison or interval.
 * <p>
 * Everything else fails with a {@link ProcessEngineException} that names the unsupported part: the function library
 * (e.g. {@code substring}, {@code now()}), {@code for}, {@code some}, {@code every}, filters, contexts,
 * {@code instance of} and function definitions. A name of one word that is not declared is read as it is and fails
 * at evaluation if it is not in scope; an undeclared name of several words fails.
 */
final class FeelConverter extends FeelExpressionConverter {

    private FeelConverter(final String text, final Collection<String> names, final String input) {
        super(text, names, input);
    }

    /**
     * @param text a FEEL expression
     * @param names the declared names, which may contain spaces
     * @return the SpEL expression
     * @throws ProcessEngineException if the expression is invalid, unsupported or reads an undeclared name with spaces
     */
    static String expression(final String text, final Collection<String> names) throws ProcessEngineException {
        final FeelConverter converter = new FeelConverter(text, names, null);
        final String result = converter.expression();
        converter.end();
        return result;
    }

    /**
     * @param text FEEL unary tests, e.g. an input entry
     * @param names the declared names, which may contain spaces
     * @param input the name of the tested value
     * @return the boolean SpEL expression
     * @throws ProcessEngineException if the tests are invalid, unsupported or read an undeclared name with spaces
     */
    static String unaryTests(final String text, final Collection<String> names, final String input)
            throws ProcessEngineException {
        final String stripped = text.strip();
        if (stripped.isEmpty() || "-".equals(stripped)) {
            return "true";
        }
        final FeelConverter converter = new FeelConverter(text, names, FeelPrimaryConverter.name(input));
        final String negated = converter.negatedTests();
        if (negated != null) {
            return negated;
        }
        final String result = converter.positiveTests(converter.input());
        converter.end();
        return result;
    }

    /**
     * @param text comma-separated FEEL expressions, e.g. the {@code outputValues} of a decision table
     * @param names the declared names, which may contain spaces
     * @return the SpEL expression of the list of their values
     * @throws ProcessEngineException if an expression is invalid, unsupported or reads an undeclared name with spaces
     */
    static String list(final String text, final Collection<String> names) throws ProcessEngineException {
        return new FeelConverter(text, names, null).list(null);
    }

    /**
     * The tests that follow {@code in}: parenthesized unary tests, else one unary test.
     */
    @Override
    String inTests(final String value) throws ProcessEngineException {
        final String tests = this.parenthesizedTests(value);
        return tests == null ? this.positiveTest(value) : tests;
    }

    /**
     * @return the SpEL of {@code not(...)} if the whole text is one, else {@code null} with nothing consumed
     */
    private String negatedTests() throws ProcessEngineException {
        final int start = this.scanner().mark();
        if (this.scanner().accept("not") && this.scanner().accept(OPEN)) {
            final String tests = this.positiveTests(this.input());
            if (this.scanner().accept(CLOSE) && this.scanner().atEnd()) {
                return "!" + tests;
            }
        }
        this.scanner().reset(start);
        return null;
    }

    /**
     * @return the SpEL of the parenthesized unary tests that follow, {@code null} with nothing consumed if none follow
     */
    private String parenthesizedTests(final String value) {
        final int start = this.scanner().mark();
        final boolean used = this.inputUsed();
        try {
            if (this.scanner().accept(OPEN)) {
                final String tests = this.positiveTests(value);
                if (this.scanner().accept(CLOSE)) {
                    return tests;
                }
            }
        } catch (final ProcessEngineException e) {
            return this.backtrack(start, used);
        }
        return this.backtrack(start, used);
    }

    private String positiveTests(final String value) throws ProcessEngineException {
        final StringJoiner tests = new StringJoiner(" or ", OPEN, CLOSE);
        do {
            tests.add(this.positiveTest(value));
        } while (this.scanner().accept(COMMA));
        return tests.toString();
    }

    private String positiveTest(final String value) throws ProcessEngineException {
        for (final String operator : COMPARISONS) {
            if (this.scanner().accept(operator)) {
                return FeelPrimaryConverter.call(IS_TRUE,
                        FeelPrimaryConverter.operation(COMPARE_FUNCTION, value, operator, this.additive()));
            }
        }
        final String interval = this.interval(value);
        if (interval != null) {
            return interval;
        }
        final boolean used = this.inputUsed();
        this.inputUsed(false);
        final String expression = this.expression();
        final boolean testsInput = this.inputUsed();
        this.inputUsed(used || testsInput);
        return testsInput ? FeelPrimaryConverter.call(IS_TRUE, expression)
                : FeelPrimaryConverter.call("matches", value, expression);
    }

    /**
     * @return the SpEL of the interval that follows, {@code null} with nothing consumed if none follows
     */
    private String interval(final String value) throws ProcessEngineException {
        final int start = this.scanner().mark();
        final boolean used = this.inputUsed();
        final boolean lowClosed = this.scanner().accept("[");
        if (!lowClosed && !this.scanner().accept(OPEN) && !this.scanner().accept("]")) {
            return null;
        }
        final String low;
        try {
            low = this.additive();
        } catch (final ProcessEngineException e) {
            return this.backtrack(start, used);
        }
        if (!this.scanner().accept("..")) {
            return this.backtrack(start, used);
        }
        final String high = this.upperEndpoint();
        final boolean highClosed = this.scanner().accept("]");
        if (!highClosed && !this.scanner().accept(CLOSE) && !this.scanner().accept("[")) {
            throw this.scanner().unexpected("the end of the interval");
        }
        return FeelPrimaryConverter.call("range", value, low, String.valueOf(lowClosed), high,
                String.valueOf(highClosed));
    }

    private String backtrack(final int start, final boolean used) {
        this.scanner().reset(start);
        this.inputUsed(used);
        return null;
    }
}
