# Writing feedback: Methodology chapter

**Scope:** `thesis/chapters/methodology.tex`, included by `thesis/main.tex` as the Methodology chapter.
I also checked `background.tex`, `related_works.tex`, the Introduction's current research questions, and the separate Threats to Validity chapter.

## Overall assessment

The chapter has a useful pipeline-first structure and gives substantial detail about the prompt, clients, preprocessing, and analysis tools.
Its plain, factual prose is broadly in keeping with the Background and Related Work chapters.
However, it is not yet a complete, reproducible methodology: the data-collection section is empty, the generation and compilation procedures are under-specified, and the current Introduction includes a runtime research question for which the chapter does not describe a measurement procedure.
There are also material inconsistencies between the pipeline overview and the detailed subsections, plus unfinished placeholders and commented planning notes.

Prioritise completing the missing method sections and reconciling the pipeline and research-question scope before line-editing.
Keep compilation, functional-correctness estimates, and CodeQL/Infer findings grouped as correctness or concurrency-analysis outcomes; present Sokrates measures separately as structural code-quality metrics.
Describe static-analysis outputs as reported findings, not confirmed bugs, unless they are manually validated.

## Chapter: Methodology — chapter opening and section structure

The opening previews the chapter, as do the Background and Related Work introductions, but its final sentence is a fragment: “Finally, an AI disclosure describing how LLMs were used during this thesis project.”
Make each preview item a complete sentence and use a consistent grammatical structure.
For example, the opening could say that the chapter describes the pipeline, its inputs and analysis procedures, and the study's limitations and AI-use disclosure.

The chapter currently has no explicit section that maps research questions to outcomes and aggregation.
Add a short operationalisation section or subsection that states what is measured for each question, at what unit (file, generation, prompt, or model), and how outcomes are summarised.
This would clarify the distinction between compilation status, the decision model's functional-correctness estimate, CodeQL/Infer findings, and Sokrates metrics.
It should also state how the harness/API comparison is made and which models are excluded from that matched comparison.

The Introduction currently asks four questions, including a runtime question, while the working questions for the writing direction include three and do not currently define runtime as an outcome.
Do not silently treat either set as settled: reconcile the Introduction and Methodology after deciding the thesis scope.
If runtime remains in scope, specify the timed operations, timing unit, repetitions, warm-up/caching policy, and aggregation, and explain how the 3.4-minute reference is comparable.
If it is out of scope, remove the runtime promise from the adopted research-question framing.

## Chapter: Methodology — § Benchmarking pipeline overview

This section gives a helpful high-level sequence, but its account does not consistently match the detailed sections:

- The overview gives a standalone compilation check between preprocessing and analysis, but there is no corresponding detailed compilation subsection describing what is compiled, what is recorded, or how failures are handled.
- It says a program that fails to compile “does not get analyzed,” while the later sections describe analysis separately by tool and indicate that compilation and eligibility differ across tools.
  State precisely whether compilation is a gate for each tool, and whether non-compiling files can still receive a Sokrates measurement or decision-model assessment.
- The overview says each client has a `call` method that takes a prompt and returns text; the Clients and models section says it also takes the model and other arguments.
  Define the interface once and distinguish required arguments from client configuration.
- The overview lists all analysis tools but does not explain that the decision-model score is an estimate of sequential functional behaviour, not a concurrency-safety result.
- “Data collection and visualisation” is named as the final stage, but that section has no content.

Revise the overview after the detailed methods are settled, so each stage, artifact, and eligibility rule has a matching description later in the chapter.
A simple flow figure should show inputs and outputs, including where failed compilations are recorded and which later tools can still process them.
Replace `{ADD FIGURE HERE}` with the figure and a proper reference, or remove the sentence until the figure is ready.
Replace `{GITHUB WILDCARD}` with a stable, specific repository URL or archive/reference to the prompt set; ensure the resource will remain accessible and identify the version used.

The modularity claims need more precise wording.
“Every step [is] able to be ran without direct knowledge of any previous steps” conflicts with the statement that each step consumes artifacts from a preceding step.
Explain instead which stages can be rerun independently when their required input artifact is available.
“Compositionality” is misspelled and the claim that adding tools or clients is “trivial” is unsupported; either describe the actual interface that enables extension or qualify the claim.

## Chapter: Methodology — § Prompt categorisation and structure

The category descriptions are understandable, but the rationale mixes design assumptions with demonstrated properties.
The claim that familiar structures are likely to occur in training data, while obscure or converted ClassEval classes are rare, is not established by the text.
Present this explicitly as the motivation or hypothesis behind the categories, not as a verified fact.
Likewise, say that the categories are intended to span increasing difficulty unless difficulty was independently measured.
Explain how many tasks fall in each category, how the task set was selected, and how the ClassEval/ClassEval-Pro tasks were adapted into concurrent Java problems.
These details are necessary to interpret results by category and reproduce the benchmark.

The shared prompt skeleton is useful, but “so that differences in the generated code can be attributed to the problem and the model” overstates what a fixed skeleton can establish.
It controls one source of prompt wording variation; it does not establish causality or remove differences in task content, client settings, stochastic output, or harness interaction.
Use a more limited statement about reducing prompt-format variation.

The full TreeSet contract occupies a large portion of the section.
Consider moving the full example to an appendix or repository and retaining a shorter excerpt that demonstrates how the specification is combined with the fixed prompt blocks.
Keep the exact prompt corpus available as a versioned artifact.

## Chapter: Methodology — § Clients and models

This section needs the information required to reproduce generation and assess the harness/API comparison.
Report the number of runs per prompt and model, how runs are identified and resumed, retry and timeout rules, handling of incomplete responses, and whether run counts are the same across clients.
Give exact model identifiers or snapshots, relevant API settings, client/tool versions, and the harness configuration or version.
Saying that API reasoning and context parameters were left at defaults may not be reproducible if provider defaults change; identify the defaults as observed at the time or record the effective settings.

The matched model lists support a comparison, but the text should state whether matched models received the same prompts, run counts, output constraints, and generation period.
The harness has tools and can compile or test its output, whereas a direct API call does not have the same interaction affordances.
Describe these as condition differences and avoid attributing any outcome difference to the harness alone.
Treat local models as a separate group unless the research question explicitly includes them in a particular comparison.

“The choice of models was in part based on their relevance” and the claim that Anthropic and OpenAI dominate enterprise spending need careful scope.
The cited market survey is evidence about its reported time period and measure, not by itself evidence that these exact model versions are representative of enterprise use.
Clarify that the provider selection was a study-design choice informed by the cited survey, and avoid generalising beyond its evidence.
Also explain what “LocalLLM” refers to and how it relates to the later statement that the decision model is served through Ollama.

## Chapter: Methodology — §§ Preprocessing, Analysis, and tool-specific subsections

The analysis subsections are among the clearest parts of the chapter, but the execution and reporting rules need more detail.
For the compile check, CodeQL, Infer, Sokrates, and the decision model, state the relevant input unit, failure/skip conditions, output fields, and how missing or failed records are represented.
Record tool and language versions and the material configuration, including the CodeQL query-suite version, Infer checker configuration, and Sokrates version.
“Each tool is run on every model directory” is too broad given the later per-file processing and tool-specific compile requirements.

Preprocessing is described as necessary to make programs “suitable for analysis,” but it cannot ensure that they compile.
Distinguish format cleanup from the separate compilation outcome.
Explain exactly how `@ThreadSafe` is inserted and made available to the compiler and analyzers, including whether the annotation type is supplied separately.
State whether any other generated text is removed and whether preprocessing can alter program logic; this matters when interpreting both the analyzer findings and the decision-model assessment.

Use the language of reported findings consistently for CodeQL and Infer.
For example, “reports potential data-race findings” is safer than wording that implies RacerD confirms races.
The queried properties and their scope should match the actual query definitions; avoid describing a query as detecting all unsafe publication, escaping, or locking defects unless that coverage is established.
Similarly, the sentence that all files are analyzed with four tools should be qualified where a tool skips files or cannot process them.

For Sokrates, state the extracted measures and exact aggregation at the file level, including whether zero-unit files yield missing values for means.
The Methodology section appropriately describes how this study collects metrics; leave general definitions and claims about how the metrics relate to maintainability in Background.
There, the statement that “each generated solution is analysed in isolation” and that metrics are extracted in this pipeline is thesis-specific method detail and should be moved here or shortened to a cross-reference.
Align terminology: Background calls the complexity “McCabe's cyclomatic complexity,” while this section calls it “conditional complexity” and “McCabe index.”
Define the Sokrates label once and use it consistently.
Also make clear whether a unit means a method or constructor for this Java analysis.

Rename “Correctness score using decision models” to make clear that this is a functional-correctness estimate.
The returned value is a model-produced score/probability, not established ground-truth correctness or necessarily a calibrated probability.
State whether the judge receives preprocessed or raw generated source and how its rubric and model version are fixed.
The useful distinction between sequential behavior and thread-safety should remain explicit, and the result should not be combined with CodeQL/Infer findings or Sokrates metrics as if they were the same construct.

## Chapter: Methodology — § Data collection and visualisation

This heading is currently empty and should either be completed or removed.
It is the natural place to explain the final pipeline stage: report schemas, aggregation levels, treatment of failed/skipped runs, plots or tables produced, and any statistical summaries or tests.
Connect each analysis to its research question, and distinguish outcome groups: compilation and functional-correctness estimates; CodeQL/Infer findings; and Sokrates structural metrics.
If runtime remains an outcome, describe its measurement and aggregation here or in a dedicated subsection.
Do not leave the reader to infer the analysis plan from plots or the Results chapter.

## Chapter: Methodology — § Threats to validity

The current text under this heading belongs in the separate Threats to Validity chapter, which is already included by `main.tex` but currently contains only its chapter heading.
Move and develop the discussion there, organised around relevant internal, external, construct, and conclusion threats, and leave at most a brief cross-reference here.
The current wording also says functional correctness “was not tested,” even though the Methodology describes a decision-model assessment.
Distinguish the absence of executable tests or manual ground-truth validation from the presence of an LLM-based estimate.

Avoid the broad claim that CodeQL and Infer “showed low false positive ratios” as a general reason for trusting the current findings.
Prior studies' false-positive estimates are specific to their query/checker versions, projects, and inspected samples, and do not validate findings on this benchmark.
Describe them as prior evidence, state their limits, and treat this study's unvalidated tool outputs as reported findings.
The concern about training exposure is more precisely described as potential contamination or memorisation, rather than “incur recall.”

## Chapter: Methodology — § AI usage disclosure

The disclosure says “All generations were judged, validated, and edited,” which appears to conflict with the Threats section's statement that many generated programs were never viewed by a person.
Clarify whether “generations” means thesis prose drafts, benchmark code outputs, or both, and make the scope accurate.
The subscription and personal-expense details may not help reproduce the experiment; retain them only if required by the thesis or institutional disclosure convention.
For methodological transparency, prioritise what LLMs were used for, which outputs were included in the benchmark, and what human review or validation was actually performed.

## Chapter: Methodology — spelling, grammar, and consistency

Representative corrections:

- “processes used in the developed benchmark” → “procedures used in the benchmark”
- “able to be ran” / “pipeline was ran” → “able to be run” / “pipeline was run”
- “compositionalbility” → “composability”
- “wherein its trivial adding” → “which makes it straightforward to add” (if supported)
- “artifacts … which is to be used” → “artifacts … which are used”
- “Macbook pro” → “MacBook Pro”
- “does not only concern” → “covers not only”
- “After, there is a compilation check” and “Next, is analysis” → use direct sentence openings, such as “The pipeline then checks compilation” and “The analysis stage follows.”
- Use one form consistently for “preprocessing”/“pre-processing,” “visualisation”/“visualization,” and “analyse”/“analyze.” The surrounding chapters mostly use British forms such as “analyse” and “visualisation,” so British spelling is a natural choice.

Several paragraphs use long, chained clauses and transition words (“After,” “Next,” “Following that”) where direct subject–verb sentences would improve clarity.
The Background and Related Work chapters generally favour short factual sentences and define terms near first use; keep that style, while preserving the Methodology chapter's necessary procedural detail.
Remove the large commented-out planning outline at the end once its useful content has been incorporated, and remove other obsolete commented notes from the chapter.
