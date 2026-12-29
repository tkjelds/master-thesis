# Feedback: Introduction pipeline-runtime motivation

**Chapter and section:** Introduction, motivation immediately before the Research Questions subsection.

## Assessment

This paragraph belongs in the Introduction: it introduces a practical consideration and sets up RQ.4, rather than describing the runtime-measurement procedure or reporting results.
Its purpose is clear, and its final sentence gives RQ.4 a concrete comparison point.
It supports RQ.4 more directly than the preceding general discussion supports any runtime evaluation, but the rationale for choosing 3.4 minutes needs qualification.

## Substantive issues

- **The opening claim is vague and not fully argued.** “As development increases in speed” does not specify what is becoming faster, while “the speed of the tools that provide the feedback need to follow suit” makes an unsupported, broad claim.
The next sentence says runtime is “a practical concern,” but the paragraph should briefly explain the connection: analysis latency can affect whether automated feedback is useful in an iterative development workflow.
- **The cited figure is a comparison point, not yet a justified target.** The text correctly identifies it as mean virtual-machine time for jobs classified as “Analyze” in free-tier GitHub Actions repositories.
However, it does not explain why that workload is a reasonable reference for this thesis's pipeline, or whether the reported virtual-machine time is comparable to the pipeline duration measured here.
The citation supports the reported reference value; by itself, it does not establish 3.4 minutes as a general usability threshold or a standard for acceptable analysis latency.
Call it a reference/comparator unless the thesis can justify it as a target, and briefly state why it is informative.
- **Make the scope consistent with RQ.4.** “Tools that provide the feedback” could suggest end-to-end feedback, while the paragraph and RQ.4 concern analysis-pipeline runtime.
Use “analysis pipeline” consistently; leave the detailed inclusion/exclusion of pipeline stages to Methodology.

## Precision and optional polish

The phrase “goal pipeline runtime” is awkward and less precise than “reference duration” or “comparison point.”
“For automated analysis to support development workflows, its results must be available within a useful time frame” is plausible, but “useful” is undefined and the sentence repeats the opening claim.
Combining the workflow rationale and the RQ.4 link would make the paragraph more focused.

## Possible revision

Analysis runtime is a practical consideration when automated tools are used to provide feedback during development.
To give RQ.4 a concrete comparison point, Bouzenia and Pradel~\cite{bouzenia2024resource} report a mean virtual-machine time of 3.4 minutes for jobs classified as ``Analyze'' in free-tier GitHub Actions repositories.
This thesis therefore measures whether its analysis pipeline completes within that reference duration, while treating the GitHub Actions value as a comparator rather than a universal threshold for useful feedback.

This revision clarifies the motivation and connects it explicitly to RQ.4 without suggesting that the cited study establishes a general runtime requirement.
If the 3.4-minute value is intended as more than a comparator, add a brief justification for its relevance and address comparability in Methodology.

# Feedback: Introducing software quality in the Introduction

**Chapter and section:** Introduction, motivation immediately before the Research Questions subsection.

## Recommended placement

The Introduction currently moves from concurrency-related correctness and static analysis to the benchmark's use of CodeQL and Infer, then to analysis runtime and the research questions.
Add one short paragraph after the existing paragraph beginning “This thesis investigates these questions through a benchmark for concurrent Java class generation” and before the runtime paragraph.
That placement lets the reader see why the thesis measures more than correctness and concurrency-analysis outcomes before encountering RQ.2.

## Focus and chapter boundaries

Motivate the additional measures by noting that compilation, functional correctness, and reported concurrency findings do not describe the generated code's size and internal structure.
Then state that the thesis also characterizes those structural properties, connecting the paragraph explicitly to RQ.2 and to the structural-metric comparison in RQ.3.
Describe Sokrates measures as a limited, descriptive view of code structure, not as direct scores of overall software quality or evidence on their own of maintainability.
The current RQ.2 already names the measured characteristics, so the new paragraph should explain why that perspective complements the other outcomes rather than repeat the metric list at length.

Keep the general meaning and limitations of software-quality measures, and what lines of code, unit size, and conditional complexity represent, in Background.
Keep the thesis-specific Sokrates setup, extracted measures, and aggregation in Methodology.
The existing chapter outline already identifies software quality in Background, and Methodology already specifies the measures; the Introduction only needs the concise motivation and link to the questions.

## Possible paragraph

Correctness and concurrency-analysis outcomes do not, by themselves, describe the size and internal structure of generated programs.
This thesis therefore also characterizes generated code using structural measures, including lines of code, mean unit size, and mean conditional complexity.
These measures provide a limited description of code structure rather than direct scores of overall software quality.
This perspective motivates RQ.2 and provides structural outcomes for the comparison between direct API calls and agentic harnesses in RQ.3.

This addition fills the current motivational gap without implying that higher or lower Sokrates values establish that a program is better.
If you revise RQ.2 later, consider wording it around “structural code characteristics” rather than “the structural code quality” to make the scope of these measures especially clear; this is an optional phrasing suggestion, not a change to the thesis source or an adopted research question.

# Feedback: Background, line 15

**Chapter and section:** Background, “Large Language Models in software engineering.”

The sentence is not missing a verb: “number” is the verb, and “These” refers to the parameters mentioned immediately before.
For clarity, you could write: “These parameters number in the billions for on-device models and in the trillions for frontier-lab models.”
