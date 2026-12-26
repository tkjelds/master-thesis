# Writing feedback — Discussion, “Distribution of errors”

**Scope:** `thesis/chapters/discussion.tex`, `\section{Distribution of errors}` (included by `thesis/main.tex`). This is Discussion material: interpret the comparison and its limits, rather than introduce more method detail.

- **Lead-in and citation:** The Jåtten et al. numbers are accurate. Their paper reports 3,893 alerts from the top 1,000 GitHub Java repositories: 3,209 (82.4%) for insufficient synchronization, 559 (14.4%) for unsafe publication, and 125 (3.2%) for escaping fields. The paper also says that 1,024 alerts were manually inspected and 110 in that inspected subset were false positives. Retain that subset qualification so readers do not mistake 110/1,024 for a validated overall false-positive rate.

- **Figure reference and numeric interpretation:** The figure reference resolves to the intended comparison. Its generated-program bars show the findings-count distribution summed across runs 1–3: 4,425 (77.6%) insufficient-synchronization findings, 1,246 (21.8%) safe-publication findings, and 34 (0.6%) escaping-field findings. These values are supported by `Final_generations/visualisation/error_counts_avg_runs_1_3.csv` (averages multiplied by three) and the displayed figure. The safe-publication share differs from 14.4% by about 7.5 percentage points using the unrounded shares; the 7.5-point claim is sound. However, “a very similar distribution” overstates the match: only the category ordering is shared, while all three shares differ. Prefer “the same ordering, but a different mix of reported findings.” Call these shares of reported findings, not proportions of programs.

- **Aggregation caveat:** The figure’s count-table total is 5,705 findings summed across runs 1–3. The independent `codeql_error_rates_avg_runs_1_3.csv` table implies 5,180 findings over the same three runs when its per-run findings are summed. This discrepancy means the paragraph should explicitly ground the plotted shares in the count-table aggregation and avoid implying they are findings-per-analyzed-program rates; investigate or document the mismatch rather than silently reconciling the totals. `Final_generations/visualisation/errors.csv` provides the underlying per-program records.

- **Training-data explanation:** The newly completed paragraph appropriately says that the comparison cannot establish whether the models encountered these repositories or whether training data caused the resemblance. Keep this as an explicitly speculative hypothesis: the observed category ordering is not evidence of training-set exposure or causation. The data-population difference and the lack of manual validation are useful qualifications. Consider also stating that these are CodeQL-reported findings under a shared query suite, not confirmed defects or evidence of equal defect prevalence.

- **Flow and unfinished material:** The section moves logically from the prior study, through the figure, to interpretation and caveats. A short bridge before the figure could state that it compares category shares, which prepares the reader for the comparison. The remaining `itemize` TODOs and commented placeholder after the completed paragraph are unfinished drafting material; remove them or resolve them before treating the section as complete.

**Possible replacement for the comparison and interpretation paragraphs:**

```latex
Figure~\ref{fig:codeql-error-distribution-comparison} compares the category shares of Jåtten et al.'s alerts with the CodeQL findings summed across runs 1--3 for the generated programs.
The largest difference is in safe-publication findings, which account for 21.8\% of the generated-program findings and 14.4\% of the alerts reported by Jåtten et al., a difference of approximately 7.5 percentage points.
The category ordering is the same in both datasets, but the shares differ: insufficient-synchronization findings account for 77.6\% versus 82.4\%, and escaping-field findings for 0.6\% versus 3.2\%.

One speculative explanation is that language models reproduce patterns present in human-written code.
This comparison provides no evidence that the models encountered the repositories analysed by Jåtten et al. or that training-data exposure caused the observed ordering.
The datasets also differ: Jåtten et al. analyse existing classes annotated as \texttt{@ThreadSafe}, whereas this thesis analyses generated programs using queries derived from their work.
Moreover, the generated-program findings have not been manually validated, while Jåtten et al. inspected a subset of their alerts.
The shared ordering therefore indicates a similar ranking of reported finding categories, not that the programs share the same underlying defects or defect prevalence.
```

**Verification sources:** Jåtten et al., *Scalable Thread-Safety Analysis of Java Classes with CodeQL*, arXiv:2509.02022, especially the evaluation and manual-inspection results (https://arxiv.org/html/2509.02022); local copy `thesis/references/jåtten2025scalablethreadsafetyanalysisjava.pdf`. Fine-grained thesis evidence: `Final_generations/visualisation/errors.csv`, `error_counts_avg_runs_1_3.csv`, `error_counts_run_1.csv`, `codeql_error_rates_avg_runs_1_3.csv`, and `codeql_error_rates_run_1.csv`; figure source `thesis/figures/codeql_error_distribution_comparison.tex`.
