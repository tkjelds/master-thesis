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
