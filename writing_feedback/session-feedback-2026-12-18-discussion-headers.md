# Discussion chapter — proposed interpretation sections

The current `thesis/main.tex` includes `thesis/chapters/discussion.tex` after Results and before Threats to Validity, and the Discussion file currently contains only its chapter heading.
The two proposed sections below interpret the empirical comparisons retained in Results; they do not repeat the Results displays or introduce new outcomes.
The first connects the association analysis to RQ.1 and RQ.2, while the second addresses the harness/API comparison in RQ.3.

Add these headings and planning comments to `thesis/chapters/discussion.tex`:

```latex
\section{Interpreting the Association between Code Quality and Reported Concurrency Findings}
% {
% - What do the associations reported in Results suggest about structural metrics and reported CodeQL or Infer findings?
% - Interpret each analyser separately, and do not treat a reported finding as a manually confirmed defect.
% - Relate the interpretation to RQ.1 and RQ.2 while keeping Sokrates measures distinct from compilation and analysis outcomes.
% - Consider plausible explanations for observed patterns without claiming that a metric causes, prevents, or proves a concurrency defect.
% - Compare the interpretation with relevant prior work on static-analysis findings and their limitations.
% - Refer to the relevant Results displays rather than repeating their values or tables.
% - Reserve detailed metric limitations and validity concerns for Threats to Validity, with a brief cross-reference where useful.
% }

\section{Interpreting the Harness versus API Comparison}
% {
% - What do the matched harness/API outcomes reported in Results imply for RQ.3?
% - Interpret compilation, reported CodeQL/Infer findings, and any retained functional-correctness estimates separately from Sokrates structural code-quality metrics.
% - Treat functional-correctness estimates as estimates, not verified correctness.
% - Discuss possible reasons for observed differences as hypotheses, not established causes.
% - Explain how differences in models, prompts, run setup, or available outputs limit attribution to the harness alone.
% - Relate the comparison to prior work on model evaluation through harnesses or agentic coding systems where relevant.
% - Refer to the relevant Results displays rather than restating their values or tables, and do not introduce uncollected measures such as latency or cost.
% - Leave detailed confounding and validity analysis to Threats to Validity, using a short cross-reference if needed.
% }
```

These are interpretation-focused prompts rather than claims about the direction or significance of results.
Keep local models separate unless the final RQ.3 comparison explicitly includes them.
