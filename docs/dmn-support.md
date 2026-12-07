# DMN support

Which DMN 1.6 elements `spring-bpmn-dmn` evaluates, and their limits.
One table row per element, sorted alphabetically; one sentence per line.
The details, such as how expressions are written, are in the Javadoc of the class named in each row.
Evaluating a decision that uses an unsupported element fails with `ProcessEngineException`, unless its row says that it is ignored.
Documents of DMN 1.1 to 1.5 are converted to DMN 1.6 when they are read (`DmnVersionPreProcessor`).

## Elements

| Element | Support |
|---------|---------|
| `businessKnowledgeModel` | not supported (#232) |
| `conditional`, `context`, `every`, `filter`, `for`, `functionDefinition`, `invocation`, `list`, `relation`, `some` | not supported (#232) |
| `decision` | supported, with required decisions of the same document (`DecisionService`) |
| `decisionService` | not supported (#232) |
| `decisionTable` | supported with all hit policies and aggregations (`DecisionService`); `inputValues` are not supported (#232) |
| `import` | not supported (#232) |
| `itemDefinition`, `typeRef` | ignored, types are not checked (#232) |
| `literalExpression` | supported in FEEL, the default, which is converted to SpEL when the document is parsed (`FeelDmnPreProcessor`), and in SpEL (`DecisionService`); FEEL names with spaces must be declared as `inputData` or decision, and unsupported FEEL fails on registration; the FEEL function library, `for`, `some`, `every`, filters, contexts and function definitions are not supported (#264) |
