# Writing feedback: Methodology chapter

## Review scope and overall assessment

**Chapter: Methodology; sections: all of `thesis/chapters/methodology.tex`.**
`thesis/main.tex` includes this file as the Methodology chapter, followed later by separate Results, Discussion, and Threats to Validity chapters.
The chapter has a useful, broadly chronological pipeline structure and contains substantial implementation detail.
The main revisions needed are to resolve mismatches between the overview and tool-specific procedures, complete the data-collection section, and make the experiments reproducible at the level of runs, model versions, configurations, and aggregation.
Several claims currently sound more certain than the evidence described can support, especially the assumed difficulty progression of problem categories and attribution of output differences to prompts or harnesses.

## Structural issues and chapter boundaries

**Chapter: Methodology; section: chapter introduction.**
The introduction previews the pipeline, prompt design, clients, preprocessing, analysis, threats to validity, and AI disclosure, but it does not preview the later `Data collection and visualisation` section.
It also describes threats to validity as part of this chapter even though `thesis/main.tex` includes a separate Threats to Validity chapter.
Move the validity discussion to that dedicated chapter and retain only a brief cross-reference here.
Keep reproducibility procedures in Methodology, such as recording prompt files, model identifiers, tool versions, and run metadata; discuss the limits of reproducibility in Threats to Validity.
The final sentence, “Finally, an AI disclosure describing how LLMs were used during this thesis project,” is a sentence fragment.
Revise the preview so each sentence states a complete chapter action and so the data-collection section is represented.

**Chapter: Methodology; section: `Threats to validity`.**
This section currently contains validity discussion under a Methodology heading, while the separate chapter included by `main.tex` is presently only a heading.
Move the discussion about stochastic outputs, possible training exposure, manual inspection limits, static-analysis limitations, and the decision model into `chapters/threats_to_validity.tex`.
Keep method-level descriptions of what was recorded or how runs were repeated in Methodology, and refer forward to the validity discussion where appropriate.

**Chapter: Methodology; section: `Data collection and visualisation`.**
The heading has no prose before the next section begins.
Complete it with the collection and aggregation procedure, the outputs and plots produced, and the treatment of missing or failed analyses.
Specify denominators and grouping levels, for example per prompt, category, model/client, and run.
Explain how compilation failures, generation timeouts, missing reports, and per-tool analysis failures enter the reported summaries.
Keep observed patterns for Results and explanations of their significance for Discussion.

**Chapter: Methodology; sections: `Benchmarking pipeline overview`, `Analysis`, and `Data collection and visualisation`.**
Add an explicit mapping from the current working research questions to their measures.
Keep compilation outcomes, the functional-correctness estimate, and CodeQL/Infer reported findings in the correctness or concurrency-analysis outcome group.
Describe Sokrates outputs separately as structural code-quality metrics.
For the API-versus-harness question, specify which matched models and prompts are compared and identify differences in run setup that could confound the comparison.
Treat local models as a separate group unless the question explicitly includes them.

## Pipeline overview versus detailed subsections

**Chapter: Methodology; section: `Benchmarking pipeline overview`.**
The overview says that a program that fails compilation “does not get analyzed,” but the detailed analysis describes per-file records for every tool, and the implementation in `pipeline/analysis/analyze.py` runs the Sokrates and correctness analyses independently of the compiler report.
The CodeQL build skips uncompilable files, whereas Infer attempts compilation as part of its own run.
Replace the blanket statement with a tool-specific account of eligibility and failure handling.
The overview also says every tool runs on “every model directory”; identify the actual analysis unit precisely (including client, model, run, and problem category where applicable).

**Chapter: Methodology; section: `Benchmarking pipeline overview`.**
The claim that every step can run without knowledge of previous steps conflicts with the next sentence, which says that outputs from one step become inputs to the next.
Describe the intended property more precisely: steps are independently invocable when supplied with their required artifacts and arguments.
The claim that a new model or harness can be added “without changes to the rest of the pipeline” is also too absolute if a client must be registered or configured.
State the shared interface and the remaining integration work accurately.

**Chapter: Methodology; sections: `Prompt categorisation and structure` and `Clients and models`.**
The prompt-skeleton rationale says that differences in generated code can be attributed to the problem and model rather than prompt wording.
A common skeleton controls some variation but does not establish this attribution: problem wording differs, prompts may contain different contracts, and model/harness configurations may differ.
Describe the skeleton as a consistency measure, not as proof that prompt wording is not a confound.
Likewise, the model-matching paragraph supports a more controlled comparison but should not imply that the harness alone explains differences unless the model, prompt, number of attempts, and other relevant settings are comparable.

**Chapter: Methodology; section: `Preprocessing`.**
The section says preprocessing is required “before a program can be analyzed,” but some analyses do not require the added annotation and some can process code that fails compilation.
Explain which preprocessing operations are required for which tools.
Because the procedure evolved during development, specify the final version applied to the reported data and whether already generated files were reprocessed using that version.
The assertion that preprocessing only removes formatting artifacts and adds an annotation should be supported by a precise description of the transformations; avoid asserting that generated logic is untouched unless this was verified.

**Chapter: Methodology; sections: `CodeQL`, `Infer`, and `Correctness score using decision models`.**
The tool-specific sections explain what findings each tool reports, but be consistent in calling them *reported findings* or *warnings*, not confirmed bugs, unless they were manually validated.
State how findings are counted, deduplicated, grouped, and summarized.
For CodeQL, clarify the database scope and the exact custom query suite/version.
For Infer, state the alias configuration and what qualifies as an analyzed file versus an analysis failure.
For the decision model, explain the probability output and any threshold or aggregation used; without a defined binary criterion, avoid implying that a probability directly supports pass@k.

## Reproducibility and factual consistency

**Chapter: Methodology; section: `Clients and models`.**
The client descriptions need enough information to reproduce the actual experiment: exact model identifiers or snapshots, client/harness and SDK versions, run counts, retry/timeout behavior, relevant settings, and the date or cutoff for model selection.
The text says that clients specify repetitions so pass@k can be evaluated, but does not say which value of *k* was used, which outcome is considered a pass, or how incomplete attempts are treated.
The repository's current `pipeline/runner/runner.py` defines three total runs and skips one run for the default Claude Haiku client, while its current default client list does not enable the listed harness or local-generation clients.
This may differ from the final experiment configuration, so verify the prose against the generation manifests and final dataset rather than assuming the current defaults describe the study.
Report skipped runs and timeout placeholders explicitly if they occur in the analyzed dataset.

**Chapter: Methodology; section: `Harness`.**
Clarify that the harness is the GitHub Copilot CLI and report its version, invocation settings, and the exact configuration used for the benchmark.
The prose says it ran in an empty temporary directory and could not read outputs from other clients; explain that this describes local workspace isolation and avoid implying broader isolation than was implemented.
The enabled `web_fetch` and URL permissions mean that “prevent cheating” should be scoped to preventing access to other generated files, not presented as an absolute guarantee against all external information.
Also explain whether the harness could iterate, edit, compile, or test a candidate before returning its final answer, since that distinguishes this condition from a direct API call.

**Chapter: Methodology; section: `Local model`.**
The thesis calls the generation client “LocalLLM,” while the repository contains an LM Studio client, and the functional-correctness evaluator is served separately through Ollama.
Use the name that corresponds to the actual generation setup and distinguish the generation client from the local decision model.
The sentence “Reasoning was disabled for every model in the benchmark” is ambiguous because the API settings are described separately; scope it explicitly to local-model generation if that is what was done.

**Chapter: Methodology; section: `Model selection`.**
The Menlo Ventures citation is described as reporting enterprise *usage*, but the following rationale says the providers dominate enterprise *spending*.
Do not treat usage share as spending share unless the cited source supports that specific claim.
The claim that larger local models are impractical because of low token throughput should be supported with measured throughput or rewritten as a hardware-feasibility rationale.
Similarly, identify the evidence for local-model popularity or present popularity as a selection consideration rather than a verified fact.

**Chapter: Methodology; sections: `Sokrates` and `Data collection and visualisation`.**
The Sokrates subsection identifies per-file LOC, unit count, and unit size/complexity totals, maxima, and means, but the chapter does not say how these per-file values are aggregated across runs, prompts, or models.
Specify that aggregation and clarify what the mean is taken over (units within a file versus files in a group).
Explain how files with no units or failed Sokrates analysis are represented.
Do not imply that these metrics establish overall code quality; they are structural measures used to describe the generated code.

## Claims and wording that need qualification

**Chapter: Methodology; section: `Prompt categorisation and structure`.**
The text says the categories separate easier from harder problems, predicts which solutions are likely to occur in training data, and says models “can therefore recall” solutions in one category but “have to reason” in later categories.
These are hypotheses about difficulty and training-data exposure, not established properties of the models or corpus.
Call the categories an intended progression motivated by an assumed difference in familiarity, and state that the study does not verify training-data exposure or category difficulty unless you have an independent validation.

**Chapter: Methodology; section: `Prompt categorisation and structure`.**
The claim that the shared skeleton makes output differences attributable to problem and model is too strong.
Say instead that the shared intro and requirements improve consistency while problem descriptions and contracts remain task-specific.
If you intend to compare categories as a difficulty progression, explain how difficulty was assessed rather than relying only on presumed familiarity.

**Chapter: Methodology; sections: `Clients and models` and `Analysis`.**
The manuscript states that harnesses could compile and test generated classes before answering, but does not describe whether this behavior was allowed, how often it occurred, or what information the final response included.
This is a central treatment difference from direct API generation and should be stated as an experimental capability, not assumed to be used in every run.
The comparison should therefore be described as a comparison of the configured harness and API conditions, with relevant differences noted, rather than a causal estimate of the harness effect alone.

## Flow, clarity, spelling, and grammar

**Chapter: Methodology; section: `Benchmarking pipeline overview`.**
The paragraph mixes pipeline rationale, implementation dependencies, hardware, and stage-by-stage procedure.
Give the reader the sequence first, ideally with a figure, then briefly identify the implementation environment.
Move exact tool versions and any detailed run configuration to a reproducibility subsection or table.
The explanation of the `call` interface belongs in the client subsection rather than being repeated in the overview.

**Chapter: Methodology; sections: all.**
The chapter generally uses short declarative prose, which is compatible with the plain, factual style in Background and Related Work.
Preserve that approach, but break up some long sentences and avoid repeated transitions such as “The step after...,” “Following that...,” and “Next, is analysis.”
Use consistent category names and consistent spelling throughout.
Related Work predominantly uses British forms such as “visualisation,” “categorises,” and “analysers,” while this chapter also uses American forms such as “analyzed”; choose one convention and apply it consistently.

**Chapter: Methodology; sections: chapter introduction and `Benchmarking pipeline overview`.**
Examples of sentence-level corrections:

- “the developed benchmark” → “the benchmark developed for this thesis.”
- “every step able to be ran” → “each step can be run.”
- “compositionalbility” → “composability.”
- “wherein its trivial adding” → “which makes it straightforward to add.”
- “artifacts ... which is to be used” → “artifacts ... which are used.”
- “The pipeline was ran” → “The pipeline was run.”
- “M5 Macbook pro” → “M5 MacBook Pro.”
- “The output from the tools are” → “The outputs from the tools are.”
- “Next, is analysis” → “Next, the compiled files are analysed.”

Check `pre-processing` versus `preprocessing`, `datastructure` versus `data structure`, and the capitalization of category labels for consistency.
Use non-breaking spaces before citation commands in any revised LaTeX prose, as in the other chapters.

## Placeholders and unfinished material

**Chapter: Methodology; sections: `Benchmarking pipeline overview` and `Prompt categorisation and structure`.**
Replace `{ADD FIGURE HERE}` with the pipeline figure or remove the sentence until the figure is ready.
The figure should match the detailed procedure, including generation, preprocessing, compilation, each analysis tool, collection, and visualization; show failures or skipped files where that helps explain the flow.
Replace `{GITHUB WILDCARD}` with a stable URL or repository reference to the prompt set, ideally with a revision or release identifier.
If the prompt corpus cannot be shared, say so and describe where the exact prompts and metadata are archived.

## Suggested revised chapter opening

**Chapter: Methodology; section: chapter introduction.**
The following is a possible direction, subject to confirming that the chapter contents remain as described:

> This chapter describes the methodology used to evaluate LLM-generated concurrent Java programs.
> It first outlines the benchmark pipeline and prompt corpus.
> It then describes the generation clients, preprocessing, compilation, and analyses.
> The chapter concludes with data collection, reproducibility details, and an AI-use disclosure.

This version previews the active methodological stages without placing the threats-to-validity discussion in the wrong chapter.
