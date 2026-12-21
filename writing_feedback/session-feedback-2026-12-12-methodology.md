# Feedback on the Methodology chapter in `thesis/chapters/methodology.tex`

## Review scope and overall assessment

**Chapter: Methodology; sections: all sections in `thesis/chapters/methodology.tex`.**
`thesis/main.tex` includes this file as the Methodology chapter.
The file currently contains the chapter introduction, section and subsection headings, and a commented-out planning outline, but no prose under the headings.
I therefore cannot assess the newly written subsection prose for flow, reproducibility, validity, or grammar: no such prose is present in the file I reviewed.
The chapter introduction is excluded from line editing as requested.

The outline is a useful checklist, but it does not yet align fully with the active heading structure or the chapter introduction's promised sequence.
Develop the subsections before polishing sentence-level style, and remove or update the commented outline once it no longer serves as a drafting plan.

## Structure and promised order

**Chapter: Methodology; section: chapter introduction and `Pipeline overview`.**
The introduction promises an overview followed by prompt design and problem categorisation, models and harnesses, preprocessing, analysis, threats to validity, and reproducibility.
The active outline places problem categorisation and prompt structure/generation before models/harnesses, which is broadly compatible, but it has no explicit preprocessing or verification subsection.
Those are central pipeline stages in the planning outline and should be made visible in the headings or clearly situated within an existing subsection.
The `Pipeline overview` is currently empty; it should describe the stages at a high level and refer to a pipeline figure, while reserving operational detail for the relevant later subsections.

**Chapter: Methodology; sections: `Benchmark`, `Data collection and visualisation`, `Threats to validity`, and `AI usage disclosure`.**
The introduction promises a reproducibility discussion alongside threats to validity, but the active outline has no dedicated reproducibility subsection.
Either add one or make the placement of reproducibility information explicit within the relevant sections.
The planning outline also includes runtime measurement and comparison/statistics, but the active headings do not identify where these procedures will be explained.
If runtime remains in scope, give it a clear home and describe the timing procedure, machine, tool versions, caching or warm-up, and the stated comparison basis.
If it is no longer in scope, remove the old runtime plan rather than leaving an unexplained commitment in the outline.
The data-collection subsection should cover how outputs and analysis records are stored and how the visualisations are produced; it should not substitute for explaining the statistical or aggregation procedures.

## RQ-to-measurement mapping and scope

**Chapter: Methodology; section: `Benchmark` and its analysis subsections.**
The planning outline includes an RQ.4 about pipeline runtime, whereas the current working direction for this review has three questions and treats the harness/API comparison as RQ.3.
This discrepancy should be resolved against the thesis's intended research-question set before the methodology is drafted; do not silently retain runtime as a research question simply because it appears in the old outline.
The introduction currently lists four questions, including runtime, so the chapter and introduction need a consistent scope once that decision is made.

**Chapter: Methodology; sections: `Analysis`, `CodeQL`, `Infer`, `Sokrates`, and `Correctness score using decision models`.**
Make the mapping from each research question to its outcomes explicit.
Keep compilation outcomes, functional-correctness estimates, and CodeQL/Infer reported findings in the correctness or concurrency-analysis group.
Report Sokrates measures separately as structural code-quality metrics, and avoid treating those metrics as correctness evidence.
Describe CodeQL and Infer outputs as reported findings unless they have been manually validated.
For the harness/API comparison, state how the conditions are matched (model, prompts, run setup, and run count where possible) and identify any differences that could confound attribution to the harness.
Do not call generation outcomes “performance” unless latency or cost is measured; here, “performance” should otherwise mean the measured correctness, analysis, and structural outcomes.

The subsection titled `Correctness score using decision models` should explain the model, host, prompt, scoring procedure, and aggregation, as well as why this estimate supplements static analysis.
State clearly that an LLM-based decision is an estimate rather than ground truth and report any manual validation if performed.
Keep this functional-correctness estimate distinct from both static-analysis findings and Sokrates metrics.

## Missing material from the planning outline

**Chapter: Methodology; sections: `Problem categorisation` and `Prompt structure and generation`.**
The outline calls for a description of the problem corpus, its categories, and how prompts combine the introduction, problem statement, and fixed requirements.
It also identifies specific constraints (single self-contained file, no imports, restricted synchronization primitives, guarded waits, no busy-waiting or `Thread.sleep`, source-only output), their rationale, and timestamped prompt storage.
Include only the constraints actually used, explain how prompts were generated and preserved, and give enough detail to reproduce the prompt set.
Clarify the distinction between the benchmark's problem categories and the generation procedure.

**Chapter: Methodology; section: `Models and harness choice`.**
The outline requests the evaluated providers, local model group, model versions and settings, harness and configuration versions, run counts, retry/timeout policy, and handling of interrupted or skipped runs.
These details are necessary for reproducibility and for interpreting a fair API-versus-harness comparison.
Treat local models as a separate comparison group unless the research question explicitly includes them in the harness/API comparison.
State how timed-out or incomplete attempts are recorded and included or excluded; do not silently drop them.

**Chapter: Methodology; sections: `Preprocessing` and `Verification` (not currently present as headings).**
The outline says to explain response cleanup, addition of `@ThreadSafe`, compilation with `javac`, recorded compiler outcomes, and the handling of uncompilable files in downstream analysis.
Add explicit subsections or place these procedures unambiguously in the pipeline description.
Explain why the annotation is added and support the claim that preprocessing changes formatting/annotation but not generated logic.
State whether compilation failures are excluded from particular analyses or retained as separate outcomes, since this affects denominators and comparisons.

**Chapter: Methodology; sections: `CodeQL`, `Infer`, and `Sokrates`.**
For CodeQL and Infer, specify the query suite or checker, configuration, per-file or project analysis granularity, tool version, finding categories, and counting/aggregation rules.
Include any operational workaround needed to reproduce execution, such as Infer's temporary-path handling, if that remains part of the pipeline.
Describe findings as tool output and state relevant limitations rather than equating them with confirmed defects.
For Sokrates, define the exact extracted measures, the analysis granularity, and how values are aggregated across files, prompts, models, and repeated runs.
Explain why each selected structural metric is relevant without implying that LOC, unit size, or complexity directly measures overall quality.

**Chapter: Methodology; sections: `Data collection and visualisation` and `Threats to validity`.**
The outline calls for run-level storage, aggregation by model/condition/category, treatment of stochastic run-to-run variation, and justified statistical tests with effect sizes.
If inferential tests are used, explain how repeated observations for the same prompt are handled; if the analysis is descriptive, say so and avoid implying statistical significance.
The validity discussion should address the particular limits of static-analysis findings, the decision-model correctness estimate, problem/model coverage, stochasticity and sample size, preprocessing, and confounding differences between harness and API conditions.
Keep mitigation and limitations here, while keeping the procedures themselves in the relevant Methodology subsections.

**Chapter: Methodology; section: `AI usage disclosure`.**
This section is listed in the chapter introduction and active outline but has no corresponding item in the planning outline.
Ensure it reports the thesis-specific use of AI tools accurately and distinguishes assistance with writing or coding from any role in producing or evaluating benchmark results.

## Recommended drafting sequence

**Chapter: Methodology; sections: all.**
A clear order would be: pipeline overview; benchmark corpus and problem categorisation; prompt design; models, clients, and harnesses; generation procedure; preprocessing and compilation; static analysis, functional-correctness estimation, and structural metrics; data collection and statistical/visual analysis; reproducibility and threats to validity; AI usage disclosure.
This order follows the chapter introduction's high-level promise, makes each experimental stage reproducible, and separates the three outcome groups.
After deciding whether runtime is in scope, align the introduction, headings, and RQ mapping with that decision.
