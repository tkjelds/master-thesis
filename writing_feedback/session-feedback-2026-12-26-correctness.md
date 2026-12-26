# Feedback on Discussion > Correctness of generated classes

**Scope:** Feedback only on `thesis/chapters/discussion.tex`, `\section{Correctness of generated classes}` and its four-item outline, using the chapter context.
`thesis/main.tex` includes this chapter after Results and before Conclusion.
No thesis source has been edited.

## Assessment

This belongs in Discussion only if it interprets what the study's evidence does and does not establish about generated-class correctness.
The current four bullets are planning questions rather than an argument, and the section has no explicit mapping to a research question.
Under the current working RQ formulations, it can serve as a short RQ.1 synthesis, but only if it adds interpretation beyond the preceding Results and the adjacent Discussion sections.
Otherwise, omit the standalone section or reduce it to a brief transition/cross-reference.

The first two bullets overlap: the first introduces prompt-requirement compliance, while the second repeats it with examples such as imports and collection-wide locking.
The third and fourth also overlap: both concern how to increase confidence and investigate possible analyzer errors, but the third proposes an evaluation approach and the fourth raises the practical validation burden.
Reframe these as one ordered argument: define the distinct correctness claims, state which claims the results actually support, then explain the limits and suitable follow-up validation.

Keep the correctness dimensions distinct:

- Compilation establishes that the generated source passes the compiler, not that it implements the specification.
- Functional correctness concerns required behavior; concurrency correctness concerns concurrent behavior and must not be reduced to the phrase “free of data races.”
- Prompt-requirement compliance includes explicit constraints such as imports or locking strategy, but should be claimed only where the study actually checked those properties.
- CodeQL and Infer produce reported findings, not manually confirmed defects; no finding does not prove thread safety.
- Sokrates measures size and complexity and belongs with the separate structural-metrics discussion, not as evidence of correctness.

An important scope boundary is that the Results chapter defines pipeline pass@1/pass@3 using compilation and the absence of counted CodeQL and Infer findings.
That composite criterion is not a direct test of functional specification compliance.
The active Methodology describes compilation and static analyses, but this review found no implemented functional-test or requirement-by-requirement audit procedure to support claims that the classes satisfy their full specifications.
Do not imply that an LLM judge, a manual correctness audit, or another oracle was used unless verified in the actual evaluation procedure and reported results.
If those checks were not performed, state the gap rather than answering functional correctness with the pipeline pass rate.

## Suggested section direction

1. Open by distinguishing the possible meanings of “correctness” and link the discussion to RQ.1, without treating them as one measured outcome.
2. Synthesize only the observed evidence reported in Results, making clear that the pipeline pass criterion combines compilation with no counted static-analysis findings and does not establish functional or full requirement correctness.
3. If the results include specific, verified evidence about prompt constraints, interpret it separately; otherwise do not make claims about compliance with constraints such as imports or collection-wide locks.
4. Close with the implication for confidence and future evaluation, briefly referring to the existing static-analysis-then-JPF proposal rather than repeating its explanation.

If there is no additional result to interpret, the most useful opening direction is a short statement that the available checks support only bounded claims about compilability and analyzer-reported concurrency issues, followed by an explicit statement of what remains unverified.
This keeps the section in Discussion rather than turning it into a new method proposal.

## What belongs elsewhere

- **Methodology:** Definitions of the operational pass criterion, tools, checks, prompts, and any procedure for functional tests or requirement-by-requirement review.
Do not introduce a proposed judge or validation protocol here as if it were part of the implemented pipeline.
- **Threats to Validity:** The detailed limits of static-analysis coverage, unvalidated findings, false positives/negatives, and the infeasibility of manually reviewing every generated file.
Discussion may state the interpretive consequence and point to Threats to Validity, but should not reproduce its full limitations analysis.
- **Conclusion/future work:** A concise implication may remain here, but implementation-level plans for tests, manual audit, judging, or oracle combinations belong in future work rather than expanding this section into a methods roadmap.
- **Adjacent Discussion:** The ConCur comparison already proposes static analysis followed by bounded JPF exploration of interleavings.
Do not repeat that proposal; use a short cross-reference if it supports the confidence argument.
The Jåtten comparison already discusses category distributions and the difference in study populations, so this section should not repeat that comparison either.

## Other recent-session points that may help

**Useful here, briefly:**

- **Benchmark-score validity:** Clarify that the reported pipeline pass measure is not equivalent to demonstrated specification correctness.
This is the most directly useful point for preventing overinterpretation in this section and supports RQ.1.
- **Multiple evaluation oracles:** As future work, describe complementary evidence such as executable functional tests, targeted manual review, and concurrency exploration, each addressing a different claim.
Do not imply these were run; the JPF direction is already stated in the adjacent ConCur discussion.
- **LLM-as-judge limitations:** This is relevant only if proposing an LLM-based correctness estimate as future work.
Describe it as an unvalidated candidate, not an oracle; calibration against a manually labelled sample and judge bias would need evaluation before relying on its scores.
The prior discussion of panel judges and bias is general evidence, not proof that a panel would reliably evaluate concurrent Java implementations.
- **Reported findings and manual validation:** If a sentence here refers to CodeQL/Infer, say “reported findings” and state that thesis findings were not manually validated.
Jåtten et al.'s inspection of 1,024 alerts and 110 false positives applies to their inspected subset, not an overall false-positive rate.
The detailed comparison and this caveat are already more naturally handled in “Distribution of errors”; avoid duplicating them here.

**Keep elsewhere or omit from this section:**

- **Sokrates metrics:** Recent feedback stresses that these are structural measurements, not direct correctness or quality scores.
Keep their interpretation with the RQ.2/code-quality discussion, not in this correctness synthesis.
- **Prompt sensitivity and repeated runs:** These are chiefly reproducibility/validity concerns, or method and results context when interpreting run variation.
They do not belong in this section unless a specific correctness result depends on them.
- **Cost:** No generation-cost or judge-cost result is established here.
Do not introduce cost as an observed outcome; it may be a future-work consideration only if it materially motivates a proposed evaluation design.
- **RQ.4 runtime:** Results reports pipeline runtime, but that is a separate outcome and should have its own discussion if RQ.4 remains in scope.
It should not be folded into “Correctness of generated classes.”
- **Harness/API comparison:** This is already the focus of “Clients and models” and RQ.3.
Avoid duplicating it here unless this section supplies a distinct correctness interpretation not already covered.

**Overall recommendation:** Make this a compact RQ.1 synthesis of the limits of the correctness evidence, not a second results section, a list of unchecked prompt requirements, or a proposed evaluation-method section.
