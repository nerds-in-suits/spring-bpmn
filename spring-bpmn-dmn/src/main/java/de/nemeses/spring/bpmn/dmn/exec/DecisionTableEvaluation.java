package de.nemeses.spring.bpmn.dmn.exec;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.expression.EvaluationException;
import org.springframework.expression.TypeComparator;
import org.springframework.expression.spel.support.StandardTypeComparator;

import de.nemeses.spring.bpmn.dmn.model.dmn16.DecisionRule;
import de.nemeses.spring.bpmn.dmn.model.dmn16.DecisionTable;
import de.nemeses.spring.bpmn.dmn.model.dmn16.HitPolicy;
import de.nemeses.spring.bpmn.dmn.model.dmn16.InputClause;
import de.nemeses.spring.bpmn.dmn.model.dmn16.LiteralExpression;
import de.nemeses.spring.bpmn.dmn.model.dmn16.OutputClause;
import de.nemeses.spring.bpmn.dmn.model.dmn16.UnaryTests;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;

/**
 * One evaluation of a decision table; its semantics are described at {@link DecisionService}. The output of a rule is
 * handled as the list of its output entries until the hit policy is applied.
 */
class DecisionTableEvaluation {

    private static final String CELL_INPUT = "cellInput";

    private final DecisionEvaluation evaluation;
    private final DecisionTable table;
    private final String description;
    private final Map<String, Object> scope;

    DecisionTableEvaluation(final DecisionEvaluation evaluation, final DecisionTable table, final String description,
            final Map<String, Object> scope) {
        this.evaluation = evaluation;
        this.table = table;
        this.description = description;
        this.scope = scope;
    }

    Object evaluate() throws ProcessEngineException {
        final List<List<Object>> hits = this.hits();
        if (hits.isEmpty()) {
            return this.defaultOutput();
        }
        return switch (this.table.getHitPolicy()) {
        case UNIQUE -> this.unique(hits);
        case ANY -> this.any(hits);
        case FIRST -> this.output(hits.getFirst());
        case PRIORITY -> this.output(this.byPriority(hits).getFirst());
        case OUTPUT_ORDER -> this.outputs(this.byPriority(hits));
        case RULE_ORDER -> this.outputs(hits);
        case COLLECT -> this.table.getAggregation() == null ? this.outputs(hits) : this.aggregate(hits);
        };
    }

    private Object unique(final List<List<Object>> hits) throws ProcessEngineException {
        if (hits.size() > 1) {
            throw this.failure("has hit policy UNIQUE, but " + hits.size() + " rules match");
        }
        return this.output(hits.getFirst());
    }

    private Object any(final List<List<Object>> hits) throws ProcessEngineException {
        if (new HashSet<>(hits).size() > 1) {
            throw this.failure("has hit policy ANY, but the matching rules have different outputs");
        }
        return this.output(hits.getFirst());
    }

    /**
     * @return the output entries of the matching rules in rule order; only the first one with hit policy {@code FIRST}
     */
    private List<List<Object>> hits() throws ProcessEngineException {
        final List<Object> inputs = new ArrayList<>();
        for (final InputClause input : this.table.getInput()) {
            if (input.getInputValues() != null) {
                throw this.failure("has inputValues, which are not supported");
            }
            inputs.add(this.evaluation.value("input expression of " + this.description, input.getInputExpression(),
                    this.scope));
        }
        final List<List<Object>> hits = new ArrayList<>();
        for (final DecisionRule rule : this.table.getRule()) {
            if (rule.getInputEntry().size() != inputs.size()
                    || rule.getOutputEntry().size() != this.table.getOutput().size()) {
                throw this.failure("has a rule whose entries do not correspond to the inputs and outputs");
            }
            if (this.matches(rule, inputs)) {
                final List<Object> entries = new ArrayList<>();
                for (final LiteralExpression entry : rule.getOutputEntry()) {
                    entries.add(this.evaluation.value("output entry of " + this.description, entry, this.scope));
                }
                hits.add(entries);
                if (this.table.getHitPolicy() == HitPolicy.FIRST) {
                    return hits;
                }
            }
        }
        return hits;
    }

    private boolean matches(final DecisionRule rule, final List<Object> inputs) throws ProcessEngineException {
        final Map<String, Object> cellScope = new HashMap<>(this.scope);
        for (int i = 0; i < inputs.size(); i++) {
            final UnaryTests entry = rule.getInputEntry().get(i);
            final String text = entry.getText().strip();
            if (!text.isEmpty() && !"-".equals(text)) {
                cellScope.put(CELL_INPUT, inputs.get(i));
                if (!this.evaluation.test("input entry of " + this.description, entry, cellScope)) {
                    return false;
                }
            }
        }
        return true;
    }

    private Object defaultOutput() throws ProcessEngineException {
        boolean defined = false;
        final List<Object> entries = new ArrayList<>();
        for (final OutputClause clause : this.table.getOutput()) {
            final LiteralExpression entry = clause.getDefaultOutputEntry();
            defined |= entry != null;
            entries.add(entry == null ? null
                    : this.evaluation.value("default output entry of " + this.description, entry, this.scope));
        }
        return defined ? this.output(entries) : null;
    }

    private Object output(final List<Object> entries) throws ProcessEngineException {
        if (entries.size() == 1) {
            return entries.getFirst();
        }
        final Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < entries.size(); i++) {
            final String name = this.table.getOutput().get(i).getName();
            if (name == null) {
                throw this.failure("has several outputs, but one without name");
            }
            result.put(name, entries.get(i));
        }
        return result;
    }

    private List<Object> outputs(final List<List<Object>> hits) throws ProcessEngineException {
        final List<Object> result = new ArrayList<>();
        for (final List<Object> hit : hits) {
            result.add(this.output(hit));
        }
        return result;
    }

    /**
     * Sorts by the position of the output entries in the {@code outputValues} of their output; outputs to the left take
     * precedence, those without {@code outputValues} are ignored.
     */
    private List<List<Object>> byPriority(final List<List<Object>> hits) throws ProcessEngineException {
        final List<List<?>> outputValues = new ArrayList<>();
        for (final OutputClause clause : this.table.getOutput()) {
            final UnaryTests values = clause.getOutputValues();
            outputValues.add(values == null ? null
                    : this.evaluation.values("output values of " + this.description, values, this.scope));
        }
        if (outputValues.stream().allMatch(Objects::isNull)) {
            throw this.failure("has hit policy " + this.table.getHitPolicy().value() + ", but no outputValues");
        }
        final Map<List<Object>, int[]> priorities = new HashMap<>();
        for (final List<Object> hit : hits) {
            final int[] priority = new int[hit.size()];
            for (int i = 0; i < priority.length; i++) {
                final List<?> values = outputValues.get(i);
                priority[i] = values == null ? 0 : DecisionTableEvaluation.indexOf(values, hit.get(i));
                if (priority[i] < 0) {
                    throw this.failure("has the output " + hit.get(i) + ", which is not in its outputValues " + values);
                }
            }
            priorities.put(hit, priority);
        }
        return hits.stream()
            .sorted((left, right) -> Arrays.compare(priorities.get(left), priorities.get(right)))
            .toList();
    }

    /**
     * @return the index of the first value that equals the output, where numbers match by value regardless of their
     *         type and scale; {@code -1} if none does
     */
    private static int indexOf(final List<?> values, final Object output) {
        for (int i = 0; i < values.size(); i++) {
            if (DecisionTableEvaluation.equal(values.get(i), output)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean equal(final Object left, final Object right) {
        if (left instanceof final Number first && right instanceof final Number second) {
            try {
                return new BigDecimal(first.toString()).compareTo(new BigDecimal(second.toString())) == 0;
            } catch (final NumberFormatException e) {
                // NaN or infinity
                return first.equals(second);
            }
        }
        return Objects.equals(left, right);
    }

    private Object aggregate(final List<List<Object>> hits) throws ProcessEngineException {
        if (this.table.getOutput().size() > 1) {
            throw this.failure("has an aggregation, which is not possible with several outputs");
        }
        try {
            final Collection<Object> values = this.outputs(hits);
            final TypeComparator comparator = new StandardTypeComparator();
            return switch (this.table.getAggregation()) {
            case COUNT -> values.size();
            case MIN -> Collections.min(values, comparator::compare);
            case MAX -> Collections.max(values, comparator::compare);
            case SUM -> values.stream()
                    .map(value -> new BigDecimal(String.valueOf(value)))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            };
        } catch (final EvaluationException | NumberFormatException e) {
            throw new ProcessEngineException("The " + this.description + " has outputs that cannot be aggregated with "
                    + this.table.getAggregation() + ".", e);
        }
    }

    private ProcessEngineException failure(final String problem) {
        return new ProcessEngineException("The " + this.description + " " + problem + ".");
    }
}
