# Feedback on the “Thread safety” subsection in `thesis/chapters/background.tex`

The subsection has a useful starting point: it grounds thread safety in a class specification and notes that individually thread-safe methods do not automatically make a multi-call operation safe.
The main weakness is that it then narrows thread safety almost entirely to data-race avoidance, which does not cover the full definition or the categories in the following concurrency-errors list.

## Highest-priority conceptual revisions

1. **Distinguish data races from race conditions and broader thread-safety failures.**
   The JMM definition of a data race is already given at the end of the preceding subsection, so the repeated definition could be shortened to a cross-reference.
   Avoid treating “shared state without coordination” as the definition: a data race specifically requires conflicting accesses to the same variable, at least one a write, that are not ordered by happens-before.
   Define “race condition” separately if you use it, since it usually refers to a correctness outcome that depends on timing and is not synonymous with a JMM data race.
   For example, individually synchronized check-then-act methods can still permit an incorrect interleaving between calls without an unsynchronized data race.

2. **Do not equate data-race freedom with thread safety.**
   The claim that a class containing a data race cannot satisfy the cited definition is too categorical without qualification.
   A data race is an important warning sign, but it is neither a complete test for thread safety nor the only way thread safety can fail.
   Higher-level atomicity or protocol errors can occur even when individual accesses are synchronized, while the specification and intended usage determine whether a behavior is incorrect.
   This distinction is central to RQ.1 because static-analysis findings should be reported as tool findings, not treated as a complete verdict on correctness.

3. **Make the dimensions of thread safety explicit.**
   The preceding memory-model subsection already explains visibility and ordering and notes that `volatile` does not make compound operations atomic.
   Use the thread-safety subsection to connect those mechanisms to class-level behavior: methods must preserve invariants and satisfy their postconditions across concurrent operations, including compound actions.
   Briefly distinguish visibility and ordering failures, atomicity violations, and progress failures such as deadlock or starvation where these are in the thesis’s evaluated scope.
   Do not imply that deadlock or starvation is a data race; they are different failure categories.

4. **Add a compact account of how classes avoid unsafe sharing.**
   The introduction mentions safe publication and encapsulation, but the subsection does not explain how they support a thread-safety guarantee.
   A short paragraph could identify synchronization, immutable state, thread confinement or ownership, and safe publication as relevant strategies.
   Link encapsulation to the following list’s escaping-mutable-state category: callers must not be able to bypass the class’s protection by mutating exposed state.
   Keep this brief and focused on concepts needed to interpret the listed findings.

5. **Bridge explicitly to the following concurrency-errors list and evaluated tools.**
   The transition should tell readers that the next list operationalizes selected error patterns, rather than exhaustively defining thread safety.
   Clarify that CodeQL and Infer may report different patterns and that a finding or absence of findings is not, by itself, proof that a class is unsafe or thread-safe.
   This qualification supports interpretation of RQ.1’s static-analysis outcomes without conflating them with functional-correctness estimates.

## Suggested paragraph direction and local edits

Organize the subsection around the class contract: introduce the specification-relative definition, explain why method-level safety does not guarantee atomicity of a larger operation, then distinguish data races from other ways concurrent behavior can violate the contract.
Follow with a short paragraph on the design strategies above and a closing transition to the specific error patterns and analyzer findings in the next subsection.

The sentence fragments “Which describes its invariants and the post-conditions of its operations” and “Which is the case for compound actions” should be joined to their preceding sentences.
The sentence beginning “A central threat to thread safety” repeats material from the JMM subsection and could be revised to make the data-race-versus-race-condition distinction instead.
Correct the typo “concurrenct class.”

# Feedback on the “Infer” subsubsection in `thesis/chapters/background.tex` (updated after revisions)

## Resolved since the first review

- Citations: RacerD scope now cites `infer-racerd`, the Starvation description cites `infer-starvation`, and `infer-issue-types` exists in `bibliography.bib`.
- “manifest” is back to “summary”, and the grammar slips in the RacerD paragraph are fixed (“The tool computes”, “reuse”, “Facebook”, full stop).
- The opening was split into two sentences, and the language list was replaced by “a multitude of languages, Java being one of them”.

## Remaining issues

1. **Opening sentence:** “a collection of static tool analysis tools” is still garbled.
   Suggest “Infer is a framework of static analyzers.”
   The next two sentences then repeat the same idea (“bundled as a single program… a collection of static analysis tools”); merge them.
   Also use “null-pointer dereferences” instead of “null pointer de-references”, and fix “due to not every tool being able to analyse every language” (e.g. “because not every checker supports every language”).
2. **Unsourced CI claim:** “runs as part of the continuous integration pipeline to check every code modification” is cited only to the homepage.
   Soften it (“is used in Meta's continuous integration”) or cite the NFM 2015 paper (Calcagno et al.).
3. **Draft placeholder left in the text:** “The issue types reported by these two tools can be found here (cite both racerd and starvation docs.)” and “The most prevalent errors for this thesis is:” must be rewritten.
   Suggested: “The issue types of these checkers that correspond to the concurrency errors in Section~\ref{subsec:concurrency-errors} are listed below\cite{infer-racerd,infer-starvation,infer-issue-types}.”
4. **Starvation scope:** The text still reduces the checker to deadlocks and blocking under a lock.
   The docs also list `LOCK_ON_UI_THREAD`, `STRICT_MODE_VIOLATION`, `LOCKLESS_VIOLATION` and others.
   State that the list is a selection relevant to the thesis, and say that the checker has further Android-specific categories.
5. **No dedicated paper:** The earlier sentence saying that no paper exists was removed.
   Consider keeping a short note, or just let the docs citations speak for themselves.
6. **RacerD trigger wording:** “classes annotated as `@ThreadSafe` or that use `synchronized`” is fine, but say they are alternative triggers, and that RacerD does not prove absence of races.
7. **Deployment claim:** “deployed internally at Facebook since 2017” is attributed only to the docs; check it against the RacerD paper and cite that.
8. **List item grammar:** the `STARVATION` explanation still reads as a separate sentence; fold it into the item.
9. **Framing:** state that these are analyzer-reported findings, not confirmed bugs.

## Sources checked

- Meta, [Starvation checker documentation](https://fbinfer.com/docs/checker-starvation), version 1.3.0.
- Meta, [RacerD documentation](https://fbinfer.com/docs/checker-racerd), version 1.3.0.
- Blackshear et al., “RacerD: Compositional Static Race Detection”, OOPSLA 2018, DOI: [10.1145/3276514](https://doi.org/10.1145/3276514).

# Feedback on “Software quality metrics” in `thesis/chapters/background.tex`

The section currently introduces software quality in a few general sentences, then ends with placeholder bullets under “Sokrates”.
To make it a complete background section, define the quality concept first, explain why this thesis uses a limited set of source-code metrics, and then describe Sokrates and the exact metrics extracted by the pipeline.
This material supports RQ.2, which concerns structural code-quality characteristics; keep it distinct from compilation, functional-correctness estimates, and CodeQL/Infer findings.

## Recommended additions and structure

1. **Give software quality an academic, explicitly scoped definition.**
   Explain that quality is multidimensional and depends on the product properties and stakeholder needs being considered, rather than treating it as one universally agreed score.
   Choose one principal framework to define the scope—for example, an appropriate edition of ISO/IEC 25010—and briefly note that McCall’s and Boehm’s models are earlier quality models, or use Kitchenham and Pfleeger to discuss the difficulty of defining quality.
   Verify the edition, terminology, and bibliographic details of whichever source you cite; avoid listing several models without explaining which ideas matter to this study.
   Then state that this section focuses narrowly on structural source-code indicators, not on all dimensions of software quality.

2. **Introduce Sokrates and its role in the benchmark.**
   Describe Sokrates as the source-code analysis tool used to obtain structural metrics, and cite the tool’s authoritative documentation or publication for its terminology and metric definitions.
   Explain that the pipeline runs Sokrates on each generated Java file in isolation and extracts per-file data.
   `pipeline/analysis/analyze.py` orchestrates the Sokrates step; the metric extraction is implemented in `pipeline/analysis/sokrates/analyzer.py`, and `pipeline/visualisation/extraction.py` carries the resulting fields into the analysis data.
   Define what Sokrates means by a “unit” using the tool’s documentation rather than assuming it means only a method or class.

3. **Describe exactly the eight metrics actually collected and why they are relevant.**
   The pipeline records lines of code, unit count, and unit-size total, maximum, and mean in LOC.
   It also records total, maximum, and mean conditional complexity, calculated from each unit’s Sokrates `mcCabeIndex`.
   Explain that lines of code and unit count describe the amount and decomposition of source structure.
   Unit-size maximum and mean can indicate whether code is concentrated in large units, while total unit size describes the aggregate size of the detected units.
   Total, maximum, and mean conditional complexity describe the decision-structure burden across units and can help characterize code that may be harder to understand, test, or maintain.
   Present these as plausible structural indicators, not as direct measurements of maintainability or overall quality.
   Be precise that the pipeline sums and averages the per-unit LOC and `mcCabeIndex` values; the unit-size total is not simply another name for file-level LOC.
   The per-unit complexity source field is named `mcCabeIndex`, so cite or verify Sokrates’ definition before equating it with a particular formal definition of cyclomatic complexity.
   Maxima and means are absent when no units are detected, so do not imply those statistics always have values.

4. **Add limitations and interpretation guidance.**
   State that static metrics are indicators whose interpretation depends on context, language, unit definitions, and the task; they do not prove that code is correct, maintainable, or high quality.
   Note that size and complexity tend to be related, so they should not be presented as wholly independent evidence or interpreted as causal effects.
   Explain that totals can rise simply because a program contains more code or more units, while maxima and means answer different questions; compare them together and avoid unsupported universal “good” thresholds.
   Clarify that these Sokrates measures characterize structure, not execution-time performance.

## Suggested section flow

Open with a concise, sourced definition of software quality and a sentence narrowing the discussion to structural source-code characteristics.
Introduce Sokrates, its tool-defined units, and its per-file role in the pipeline.
Use a compact table or grouped prose to define each collected measure and state what aspect of structure it can indicate.
Close with the limitations above and a transition explaining that the thesis reports these as structural metrics, separately from correctness and concurrency-analysis outcomes.

## Local language and draft issues

- Correct “different things to to different individuals” by removing the duplicated “to” and tightening the phrasing.
- Change “A organisation” to “An organisation” (or “An organization”, consistently with the thesis’s spelling convention).
- “There have been several attempts made to formalize this concept” is wordy; state directly that researchers and standards bodies have proposed quality models.
- Reconsider “metrics that can be directly computed and checked via static analysis tools”: it overstates what metrics establish, and the pipeline’s Sokrates measurements should be described as extracted structural indicators rather than quality checks.
- Replace the nested placeholder bullets (“What does the metrics mean”, “What is useful about it”) and the empty list item with actual explanatory prose or remove them.
