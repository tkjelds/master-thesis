# Results — Overview

**Scope:** Replacement prose for only `\section{Overview}` in `thesis/chapters/results.tex`. This section reports outcomes, so the proposed wording stays descriptive and avoids explanations of causes.

**Placement:** Present the compilation table first, directly after its introductory definition, followed by a short description of the observed rates. Then introduce the empirical first-$k$ pipeline pass criterion, place its table immediately after that definition, and report a short descriptive comparison. Keep each `\input` beside the text that introduces its table; the source currently inputs the pass table before the compilation table and separates both from their lead-in. The two tables should remain distinct because compilation outcomes and pipeline pass outcomes measure different criteria.

**Proposed replacement:**

```latex
\section{Overview}
This overview reports compilation and pipeline pass outcomes for 48 benchmark problems: 18 data-structure problems, 10 advanced data-structure problems, and 20 novel problems.
The evaluation covers 12 client--model pairs, with three generation runs planned for each problem and pair.

Table~\ref{tab:overview-compilation} reports compilation outcomes by client and model.
The run columns show compiling programs among observed attempts, while compilation pass@$3$ is the proportion of problems with at least one compiling generation among the first three runs.
The pooled attempt rates are not problem-level pass rates.

\input{tables/overview_compilation}

Across harness and API configurations, 88.19\%--100.00\% of observed attempts compiled, and compilation pass@$3$ ranged from 97.92\% to 100.00\%.
The two local models compiled 35.66\% and 47.18\% of observed attempts, with compilation pass@$3$ of 52.08\% and 64.58\%, respectively.
Three attempts are missing across the local-model runs, as detailed in the table notes.

Table~\ref{tab:overview-pass-at-k} reports empirical first-$k$ pipeline pass rates.
A run passes this criterion when compilation succeeds and CodeQL and Infer complete without counted findings; Infer's \texttt{INTERFACE\_NOT\_THREAD\_SAFE} warnings are excluded.
A problem passes at $k$ if any of its first $k$ runs meets this criterion, so these values are empirical first-$k$ rates rather than the combinatorial pass@$k$ estimator.
Passing this criterion does not establish functional correctness.
The denominator is 48 problems for every client--model pair, and missing generations do not count as passes.

\input{tables/overview_pass_at_k}

Among the harness and API configurations, pass@$1$ ranged from 27.08\% to 50.00\%, while pass@$3$ ranged from 33.33\% to 56.25\%.
The local-model rates were 6.25\% and 18.75\% at pass@$1$, and 10.42\% and 33.33\% at pass@$3$.
These are descriptive outcomes under the stated pipeline criterion, not verified measures of functional correctness.
```

**Evidence and wording notes:** `thesis/main.tex` includes `chapters/results.tex`, and the relevant heading is `\section{Overview}` in the Results chapter. The client/model pairs and counts are listed in the two overview tables; `thesis/chapters/methodology.tex` identifies GitHub Copilot as the harness, Anthropic and OpenAI as API clients, and LocalLLM as the local-model client. The compilation and pass-rate ranges above are calculated from the table entries. The table notes specify 48 problems, three planned runs, the three missing local attempts, and the pass criterion, including the Infer-warning exclusion.

The generation directory and prompt filenames are labeled `date:2026-11-04T10-00-bw9bwb8e` and `date:2026-11-04T10-00.json`, respectively, but the inspected metadata does not establish that this label is the actual generation date. Do not state a definite generation date on this evidence alone. The statement that post-training occurred after the run is also unsupported by the inspected sources; omit it unless independently verified. If later model changes need discussion, frame them as a limitation in Threats to Validity and support the claim with reliable version/date evidence.
