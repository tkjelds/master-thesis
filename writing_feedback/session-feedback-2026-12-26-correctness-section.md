# Writing feedback — Discussion, “Correctness of generated classes”

**Scope:** The current `\section{Correctness of generated classes}` in `thesis/chapters/discussion.tex`, including its placement after the ConCur comparison and the chapter introduction. `thesis/main.tex` includes this chapter after Results and before Conclusion. This is section-level feedback only; no thesis source has been edited.

## Overall assessment

The section is appropriately placed in Discussion: it can interpret what the evaluation does and does not establish about correctness, and the chapter introduction already previews this topic.
The opening taxonomy is clear and usefully distinguishes compilation, functional behavior, concurrency safety, and compliance with prompt requirements.
The main issue is that the discussion does not yet connect this taxonomy to all of the evidence collected in the benchmark, especially the functional-correctness estimates.
As a result, its account of what was evaluated is currently incomplete.

## Evidence and claim alignment

- **Reconcile the functional-correctness claim with the available results artifacts.** The section says the evaluation “does not directly establish functional correctness,” which is a defensible caveat, but it does not mention the study’s correctness estimates. `Final_generations/visualisation/outcomes.csv` contains `correctness_probability` and `correctness_status` fields, and `Final_generations/visualisation/tables/correctness/correctness_table_run_1.png` and `correctness_table_avg_runs_1_3.png` present correctness-probability summaries. The current Results chapter does not describe these estimates, and the Methodology chapter does not explain their evaluator or procedure. Resolve this cross-chapter mismatch: if these estimates are part of the reported evaluation, describe their method in Methodology, report them in Results, and discuss here that they are estimates rather than validated ground truth; if they are not part of the thesis evidence, do not imply that functional correctness was evaluated.

- **Relate the interpretation to the benchmark’s pass criterion.** Results defines a pipeline pass as successful compilation plus completed CodeQL and Infer analyses with no counted findings. State briefly that this is a composite pipeline outcome, not a direct test of the behavioral specification or every explicit prompt requirement, and cross-reference the Results definition rather than repeating its method details. This makes the section’s caution concrete and aligns it with the working RQ.1, which distinguishes compilation, functional-correctness estimates, and static-analysis findings.

- **Retain the caution about analyzer findings, but distinguish evidence from proof.** The statement that absence of reported findings does not guarantee concurrency safety is appropriate. Keep describing CodeQL and Infer outputs as reported findings, not confirmed defects, and avoid implying that the benchmark has validated all positive or negative findings. Detailed tool coverage and false-positive/false-negative limitations belong in Threats to Validity; a concise interpretive caveat and cross-reference are enough here.

- **Qualify claims about prompt requirements.** The examples of prohibited libraries and global locking correspond to requirements in Methodology, but this discussion should not imply that each generated class was audited against them. Explicitly say that the evaluation does not establish comprehensive requirement compliance unless a documented check was performed. Keep any check procedure in Methodology and its observed outcomes in Results.

## Organization and Discussion fit

The current progression from correctness dimensions, to what the tools establish, to prior work and possible follow-up is sensible.
Strengthen the middle by grounding it in the study’s actual outcome measures before discussing evaluation limitations.
Keep the metric groups separate: compilation and any functional-correctness estimates are distinct from CodeQL/Infer findings, and Sokrates size and complexity measures are not correctness evidence.

The immediately preceding ConCur section already proposes static analysis followed by bounded JPF exploration.
Avoid restating that proposal here; a brief cross-reference can connect it to the concurrency-safety dimension.
This section can then focus future work on behavioral tests or targeted manual review for functional behavior and prompt-requirement compliance.

The ClassEval-Pro example is relevant, but describe its role precisely: the Related Work chapter says its LLM judges check compatibility of task skeletons and generated tests, while generated solutions are evaluated against the accepted tests.
Do not frame this as ClassEval-Pro using LLM judges to verify generated solutions’ correctness.
Explain why this example motivates a possible evaluation approach for this thesis, while noting that the benchmark’s correctness estimates (if retained) need their own validation.

## Citation and future-work framing

The ClassEval-Pro sentence has an appropriate citation marker and its basic description agrees with the Related Work account.
The broader assertion that this approach “does not guarantee” reliable correctness assessment is best framed as a limitation of test and judge coverage, rather than as a finding established about ClassEval-Pro.
If making a general claim about known LLM-judge biases, cite the relevant reviewed work already discussed in Related Work (for example, Zheng et al.); do not use the ClassEval-Pro citation alone as evidence for that broader claim.

Present manual review and LLM judges as proposed future work, not as methods used in this benchmark.
For an LLM judge, specify the bounded role it might serve (such as prioritizing classes for human review or checking explicit requirements), and say that its outputs would need validation against human-labelled examples before being treated as evidence.
Cost and elapsed time are not measured here, so retain them only as prospective evaluation considerations, not as findings.

## Suggested revision order

1. Link the section explicitly to the working RQ.1 and distinguish the correctness dimensions.
2. Summarize what the benchmark actually measures, including the pipeline pass criterion and any reported correctness estimate, while stating what those measures do not establish.
3. State the limits on conclusions about prompt-requirement compliance and unvalidated static-analysis findings.
4. Use ClassEval-Pro as a narrowly described example, then close with a concise, clearly prospective validation direction and a cross-reference to the earlier JPF discussion.

Finally, consider tightening the Discussion chapter introduction’s phrase “the extent the generated programs followed correctness” to preview an assessment of what the available evidence supports about generated-program correctness.
