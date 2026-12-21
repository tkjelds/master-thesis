# Results chapter introduction

**Location:** `thesis/chapters/results.tex`, introductory prose between `\chapter{Results}` and `\section{Overview}`.

**Proposed replacement:**

This chapter reports the observed results of the benchmark.
It begins with an overview of the generated programs and their compilation outcomes.
It then reports CodeQL and Infer findings, followed by structural code-quality metrics measured with Sokrates: lines of code, unit count, unit size, and conditional complexity.
Next, it examines associations between the Sokrates metrics and reported concurrency findings.
Finally, it compares API and harness outcomes for models and prompts represented in both conditions, before summarising the results.

**Reasoning and scope:** This wording follows the existing section order: overview, concurrency-analysis outcomes, structural code-quality metrics, association analysis, harness-versus-API comparison, and summary. It keeps static-analysis findings distinct from Sokrates metrics and describes findings as reported rather than confirmed defects. The original mentions of pass@k and pipeline run time are omitted because the current Results outline does not identify either as a reported outcome; the opening instead gives a conservative preview of the generation overview and compilation outcomes.
