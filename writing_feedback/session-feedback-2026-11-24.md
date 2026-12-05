# Feedback on `background.md`

The outline has a useful breadth-first inventory of ideas, and the `{ai_tag}` notes already identify important technical distinctions.
The main risk is scope: if every listed item becomes a full explanation, the background will become a general survey of LLMs, concurrency, and static analysis rather than the foundation for this study.
Use the research questions and the actual benchmark setup to decide what earns space.

## Highest-priority structural changes

1. **Turn the topic questions into a small chapter outline.**
   Keep the questions as drafting prompts if useful, but do not let each one become a standalone subsection.
   The current outline can be condensed to:
   - LLM code generation and coding workflows, including direct API use and agentic harnesses.
   - Concurrent Java: thread safety, the Java Memory Model, and the specific concurrency defects in scope.
   - Static analysis: general concepts, then the capabilities and limits of CodeQL and Infer configurations used in the study.
   - Structural code-quality metrics: Sokrates and the specific measures reported.

2. **Make the scope of concurrency errors explicit before explaining examples.**
   The current list mixes mechanisms (`locks`), error patterns (`unsafe publication`), and outcomes (`starvation`).
   Define which defect classes the study intends to investigate and which the selected tools can report.
   A concise account of data races and visibility, atomicity or ordering violations, unsafe publication, and progress failures is sufficient only where those categories match the benchmark and analysis tools.
   Keep deadlock, livelock, starvation, and broader race conditions out of the detailed discussion unless they are relevant to the evaluated code or tool findings.
   Explain that these categories can overlap, and distinguish safety failures from progress failures.

3. **Add Sokrates as a first-class background topic.**
   The outline currently names CodeQL and Infer but omits Sokrates, although the study uses its measures.
   Add a short subsection describing only the metrics actually reported, such as lines of code, unit count or size, and complexity.
   Interpret these as structural code-quality measures, not correctness or concurrency-safety outcomes.
   Mention that such metrics characterize code structure but do not by themselves establish maintainability or quality.

## Suggestions by topic

### Large language models and coding workflows

- Keep the model explanation selective: tokenization, next-token generation, and a high-level Transformer description are enough to support the later discussion of generated code.
- The distinction between pretraining and post-training is useful, but claims about unsafe concurrent code in training data should remain a motivation or possibility, not an explanation for any observed defect without evidence.
- The questions about professional adoption and usage can help motivate the study, but use a small number of well-scoped studies and qualify what each sample represents.
  Avoid making adoption statistics the center of the background.
- Describe only the workflow distinctions needed for the comparison: direct API generation versus an agentic harness that supplies context, invokes tools, receives observations, and may iterate.
  Note that commercial developer products can combine completion, chat, and agent features.
- Keep claims about particular models' training data or internal reasoning conditional unless reliable public sources establish them.
  These details are not needed to explain the measured outcomes.

### Concurrency and Java

- Begin with the distinction between concurrency and parallelism, then move quickly to shared state and thread safety.
- The Java Memory Model and happens-before relations are valuable, but explain them only to the depth needed to understand visibility, ordering, and synchronization findings.
- The Goetz definition of thread safety may be useful if its exact source and wording are verified.
  Tie thread safety to a class's specification and intended usage rather than treating it as an absolute property.
- Avoid implying that locks or synchronization are errors in themselves.
  Present mechanisms separately from misuse patterns and observable consequences.

### Static analysis and evaluation tools

- Keep the static-versus-dynamic distinction brief and explain that static findings and test results are complementary evidence.
- Soundness, precision, false positives, false negatives, and cost are useful concepts, but a short framing paragraph is enough unless the thesis evaluates these properties directly.
- The outline's model-checking/JPF note is likely optional.
  Include it only if it clarifies a method or comparison that appears in the thesis; otherwise it expands the chapter beyond the selected evaluation.
- Explain CodeQL and Infer separately because their workflows, analyses, and result meanings differ.
  Describe the specific query suite and Infer analysis/version used, not broad tool capabilities that the experiment does not exercise.
- State clearly that a tool finding is a reported finding, not a confirmed bug unless manually validated.
  Likewise, the absence of a finding does not prove that a program is thread-safe.
- Mention tool versions, configuration, target defect classes, and relevant runtime details where needed to interpret the experiment; save procedural details for the methodology chapter.

## A practical way to prioritize

For each candidate topic, ask whether it does at least one of the following:

- Defines a concept necessary to understand a research question or result.
- Explains how a generation condition differs, especially direct API use versus an agentic harness.
- Explains what an evaluated tool or metric can and cannot tell us.
- Provides context needed to interpret a limitation or threat to validity.

If it does none of these, omit it or reduce it to a brief contextual note.
In particular, broad model history, exhaustive concurrency taxonomies, and analysis techniques unused by the study are likely lower priority.

## Suggested drafting order

Draft the concurrency and tool sections first, because their scope depends most directly on the actual Java tasks and analysis configuration.
Then write the short LLM/workflow background that explains the generation modes being compared.
Finish with Sokrates and the metrics, keeping those outcomes distinct from correctness and static-analysis findings.
This ordering should help keep the chapter focused on RQ.1's correctness and concurrency-analysis outcomes, RQ.2's structural metrics, and RQ.3's harness-versus-API comparison.
