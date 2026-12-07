package de.nemeses.spring.bpmn.dmn.exec;

import java.util.Collection;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;

/**
 * Converts the FEEL operators to SpEL by recursive descent, from {@code if} and {@code or} down to paths; the primary
 * expressions are in {@link FeelPrimaryConverter}, the unary tests and the entry points in {@link FeelConverter}, which
 * describes the supported FEEL.
 */
abstract class FeelExpressionConverter extends FeelPrimaryConverter {

    /** The comparison operators, longer ones first. */
    static final String[] COMPARISONS = {"<=", ">=", "!=", "<", ">", "=" };

    /** The function of {@link FeelFunctions} that tells whether a value is {@code true}. */
    static final String IS_TRUE = "isTrue";

    /** The function of {@link FeelFunctions} for comparisons. */
    static final String COMPARE_FUNCTION = "compare";

    private static final String[] UNSUPPORTED_KEYWORDS = {"for", "some", "every", "function" };
    private static final String CALCULATE_FUNCTION = "calculate";
    private static final String AND_FUNCTION = "conjunction";

    private boolean inUpperEndpoint;

    /**
     * @param text the FEEL text
     * @param names the names in scope
     * @param input the SpEL of the value that {@code ?} reads, {@code null} if there is none
     */
    FeelExpressionConverter(final String text, final Collection<String> names, final String input) {
        super(text, names, input);
    }

    /**
     * @param value the SpEL of the left operand of {@code in}
     * @return the SpEL of the unary tests that follow {@code in}
     * @throws ProcessEngineException if they are invalid or unsupported
     */
    abstract String inTests(String value) throws ProcessEngineException;

    @Override
    String expression() throws ProcessEngineException {
        for (final String keyword : UNSUPPORTED_KEYWORDS) {
            if (this.scanner().peek(keyword)) {
                throw FeelPrimaryConverter.unsupported("'" + keyword + "'");
            }
        }
        if (this.scanner().accept("if")) {
            final String condition = this.expression();
            this.scanner().expect("then");
            final String then = this.expression();
            this.scanner().expect("else");
            return OPEN + FeelPrimaryConverter.call(IS_TRUE, condition) + " ? " + then + " : " + this.expression()
                    + CLOSE;
        }
        return this.disjunction();
    }

    private String disjunction() throws ProcessEngineException {
        String result = this.conjunction();
        while (this.scanner().accept("or")) {
            result = FeelPrimaryConverter.call("disjunction", result, this.conjunction());
        }
        return result;
    }

    private String conjunction() throws ProcessEngineException {
        String result = this.comparison();
        while (this.scanner().accept("and")) {
            result = FeelPrimaryConverter.call(AND_FUNCTION, result, this.comparison());
        }
        return result;
    }

    private String comparison() throws ProcessEngineException {
        final String left = this.additive();
        for (final String operator : COMPARISONS) {
            if (this.scanner().accept(operator)) {
                return FeelPrimaryConverter.operation(COMPARE_FUNCTION, left, operator, this.additive());
            }
        }
        if (this.scanner().accept("between")) {
            final String low = this.additive();
            this.scanner().expect("and");
            return FeelPrimaryConverter.call(AND_FUNCTION,
                    FeelPrimaryConverter.operation(COMPARE_FUNCTION, left, ">=", low),
                    FeelPrimaryConverter.operation(COMPARE_FUNCTION, left, "<=", this.additive()));
        }
        if (this.scanner().accept("in")) {
            return this.inTests(left);
        }
        if (this.scanner().peek("instance")) {
            throw FeelPrimaryConverter.unsupported("'instance of'");
        }
        return left;
    }

    /**
     * @return the SpEL of the upper endpoint of an interval, which may be followed by {@code [} that is no filter
     */
    String upperEndpoint() throws ProcessEngineException {
        this.inUpperEndpoint = true;
        try {
            return this.additive();
        } finally {
            this.inUpperEndpoint = false;
        }
    }

    /**
     * @return the SpEL of an arithmetic expression, the operand of comparisons and the endpoint of intervals
     */
    String additive() throws ProcessEngineException {
        String result = this.multiplicative();
        while (true) {
            if (this.scanner().accept("+")) {
                result = FeelPrimaryConverter.operation(CALCULATE_FUNCTION, result, "+", this.multiplicative());
            } else if (this.scanner().accept("-")) {
                result = FeelPrimaryConverter.operation(CALCULATE_FUNCTION, result, "-", this.multiplicative());
            } else {
                return result;
            }
        }
    }

    private String multiplicative() throws ProcessEngineException {
        String result = this.power();
        while (true) {
            if (this.scanner().accept("*")) {
                result = FeelPrimaryConverter.operation(CALCULATE_FUNCTION, result, "*", this.power());
            } else if (this.scanner().accept("/")) {
                result = FeelPrimaryConverter.operation(CALCULATE_FUNCTION, result, "/", this.power());
            } else {
                return result;
            }
        }
    }

    private String power() throws ProcessEngineException {
        String result = this.unary();
        while (this.scanner().accept("**")) {
            result = FeelPrimaryConverter.operation(CALCULATE_FUNCTION, result, "**", this.unary());
        }
        return result;
    }

    private String unary() throws ProcessEngineException {
        if (this.scanner().accept("-")) {
            return FeelPrimaryConverter.call("negate", this.unary());
        }
        String result = this.primary();
        while (!this.scanner().peek("..")) {
            if (this.scanner().accept(".")) {
                result = FeelPrimaryConverter.call("property", result,
                        FeelPrimaryConverter.quote(this.propertyName()));
            } else if (!this.inUpperEndpoint && this.scanner().peek("[")) {
                throw FeelPrimaryConverter.unsupported("filters");
            } else if (this.scanner().peek(OPEN)) {
                throw FeelPrimaryConverter.unsupported("invoking a value");
            } else {
                return result;
            }
        }
        return result;
    }

    private String propertyName() throws ProcessEngineException {
        final String word = this.scanner().word();
        if (word == null) {
            throw this.scanner().unexpected("a property name");
        }
        return "time".equals(word) && this.scanner().accept("offset") ? "time offset" : word;
    }
}
