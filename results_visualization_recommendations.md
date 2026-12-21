# Visualising the benchmark results

## Recommendation

Make the results chapter more visual, but keep the existing tables available as
an exact-value reference or move them to an appendix. Use separate figures for
Sokrates, CodeQL, and Infer: Sokrates measures code structure, whereas CodeQL
and Infer report static-analysis findings. Do not combine these into a single
quality score or chart.

The strongest opportunity is Sokrates. Its eight structural measures across
three benchmark categories and ten model configurations are difficult to
compare in a single wide table. CodeQL and Infer would also benefit from
category-by-model plots, provided that each plot shows its analyzed-program
denominator and does not imply that alerts are confirmed defects.

## Sokrates: show structural profiles and per-problem variation

### Main figure: small multiples of model summaries

Replace the main Sokrates summary table with a small-multiples figure. Give
each metric its own axis and show the three benchmark categories as panels.
Dot plots are preferable to bars for comparing model summaries: they reduce
visual clutter and make differences between configurations easier to scan.
Keep the metric units and scales explicit; LOC, unit counts, and complexity
should not share an axis.

For a readable main-text figure, prioritize complementary measures such as
LOC, unit count, mean unit size, and mean conditional complexity. Put the
remaining totals and maximums in supplementary panels or retain them in the
reference table. Plot run 1 and the mean across runs 1–3 as separate figures
or clearly separated panels, rather than silently combining them.

The observed spread supports this view: in the advanced-datastructure
three-run averages, mean conditional complexity ranges from 2.52 to 3.38,
while LOC ranges from 180.47 to 326.67 across configurations. These are
different structural dimensions, not evidence for a single ordering of code
quality. Source: [`sokrates_quality_table_avg_runs_1_3_advanced_datastructures.pdf`](Final_generations/visualisation/tables/sokrates/sokrates_quality_table_avg_runs_1_3_advanced_datastructures.pdf).

### Companion figure: per-problem heatmaps

Use one heatmap per metric to show the distribution beneath the summaries:
problems on one axis, model configurations on the other, and problems grouped
by benchmark category. Keep run 1 and the runs 1–3 average separate, with a
shared color scale only when comparing the same metric. Show unavailable
measurements with a distinct missing-value treatment, never as zero.

The existing Sokrates heatmaps are a useful starting point. For example, the
average mean-conditional-complexity heatmap shows both per-problem variation
and unavailable cells, with measured values spanning roughly 1 to 6.7. That
information is obscured by category-level averages. Source:
[`sokrates_quality_heatmap_conditional_complexity_mean_avg_runs_1_3.png`](Final_generations/visualisation/heatmaps/sokrates/sokrates_quality_heatmap_conditional_complexity_mean_avg_runs_1_3.png).

Avoid calling larger LOC or complexity values “worse quality.” Present these
as size and structural-complexity measurements, and discuss their meaning
separately from correctness and static-analysis findings.

## CodeQL and Infer: make rates and coverage visible

Use a separate figure family for each analyzer. For each tool, make a
model-by-category heatmap or dot plot of findings per analyzed program. Use
separate figures for run 1 and the mean across runs 1–3. Label each cell with
the finding rate and its numerator/denominator (findings/analyzed programs).
Where the source provides expected-program counts, expose coverage as a
separate aligned strip or annotation. A zero rate with low coverage should
not look like a confident clean result; mark categories with no analyzed
programs as unavailable, not zero.

This distinction matters in the current data. For example, the average Infer
coverage for local Gemma on advanced datastructures is only 1 of 10 programs,
with 2 of 3 runs represented. A rate plot without coverage would overstate
what can be concluded from that cell. Source:
[`infer_error_rates_avg_runs_1_3.csv`](Final_generations/visualisation/infer_error_rates_avg_runs_1_3.csv).

As a concrete example of category variation, CodeQL reports 40/18, 120/10,
and 119/20 findings/analyzed programs for Claude Haiku across datastructures,
advanced datastructures, and novel problems in run 1. Its runs 1–3 averages
are 53/18, 158.67/10, and 82.33/20. Separate category marks make that
variation clearer than a single model-level total. Sources:
[`codeql_error_rates_run_1.csv`](Final_generations/visualisation/codeql_error_rates_run_1.csv)
and
[`codeql_error_rates_avg_runs_1_3.csv`](Final_generations/visualisation/codeql_error_rates_avg_runs_1_3.csv).

If issue-type counts are also shown, use grouped horizontal bars or dot plots
by type and category, not a stacked “total” bar: finding types need not
represent mutually exclusive programs, and counts are not rates. Preserve the
native aggregation of the error-count tables separately from the
category-level rate CSVs. The extracted Infer visualization counts omit
`INTERFACE_NOT_THREAD_SAFE`, even though the finding remains in raw reports;
do not add it back into plotted counts.

For both tools, describe the values as reported findings per analyzed
program—not as the percentage of programs containing a defect. They have not
been manually validated here. Keep tool findings distinct from correctness
outcomes and Sokrates measurements.

## Relevant paper precedents

- **CONCUR** uses both compact comparisons and distribution views. Its Table 2
  compares model results with pass@1, pass@3, and CodeBLEU; Table 3
  cross-tabulates compilation and JPF error categories by model. Figure 6
  visualizes compilation-error distribution, while Figure 7 compares
  CodeBLEU distributions for correct and incorrect programs. The useful
  precedent is to show category/distribution detail alongside summary
  comparisons, rather than relying on one aggregate. JPF outcomes are not
  equivalent to CodeQL or Infer alerts, so the measures should not be
  conflated.
  Source: Huang et al., “CONCUR: Benchmarking LLMs for Concurrent Code
  Generation,” *Proceedings of the ACM on Software Engineering*, 3(ISSTA),
  2026, [DOI 10.1145/3832286](https://doi.org/10.1145/3832286),
  [full preprint](https://arxiv.org/html/2603.03683v1).

- **A CodeQL thread-safety study** uses three aligned histograms in Figure 2
  for escaping, safe-publication, and synchronization alerts per repository.
  Figure 3 pairs runtime distributions with scatterplots of runtime against
  analyzed-code size. For this thesis, the transferable design is aligned
  category-specific views and explicit relationships to analysis scale—not
  the assumption that alerts are unique defects. One underlying issue can
  produce multiple alerts; the paper also limits manual review for some
  categories, so its reported validation proportions are not general
  prevalence estimates.
  Source: Jåtten et al., “Scalable Thread-Safety Analysis of Java Classes
  with CodeQL,” 2025,
  [arXiv:2509.02022](https://doi.org/10.48550/arXiv.2509.02022),
  [full preprint](https://arxiv.org/html/2509.02022v1).

- **An LLM-generated-code quality study** keeps structural metrics such as
  LOC and complexity in tables separate from CodeQL vulnerability checks.
  Although it is not a graph-design precedent, this separation supports
  keeping the thesis’s structural and analyzer results in distinct figure
  families.
  Source: Kharma et al., “Security and Quality in LLM-Generated Code: A
  Multi-Language, Multi-Model Analysis,” *IEEE Transactions on Dependable
  and Secure Computing*, 23(3), 2026,
  [DOI 10.1109/TDSC.2026.3672745](https://doi.org/10.1109/TDSC.2026.3672745),
  [full preprint](https://arxiv.org/html/2502.01853).

## Suggested order in the results chapter

1. Lead with the Sokrates small multiples and a selected per-problem heatmap
   to show both category-level profiles and within-category variation.
2. Present CodeQL and Infer separately with rate-and-coverage figures, keeping
   run 1 distinct from the runs 1–3 mean.
3. Use issue-type count plots only where the category breakdown adds
   interpretation; keep detailed numeric tables as references rather than
   the primary way to compare results.

## Fine-grained source files

- Sokrates summary tables and heatmaps:
  [`Final_generations/visualisation/tables/sokrates/`](Final_generations/visualisation/tables/sokrates/)
  and
  [`Final_generations/visualisation/heatmaps/sokrates/`](Final_generations/visualisation/heatmaps/sokrates/).
- CodeQL rates:
  [`codeql_error_rates_run_1.csv`](Final_generations/visualisation/codeql_error_rates_run_1.csv)
  and
  [`codeql_error_rates_avg_runs_1_3.csv`](Final_generations/visualisation/codeql_error_rates_avg_runs_1_3.csv).
- Infer rates:
  [`infer_error_rates_run_1.csv`](Final_generations/visualisation/infer_error_rates_run_1.csv)
  and
  [`infer_error_rates_avg_runs_1_3.csv`](Final_generations/visualisation/infer_error_rates_avg_runs_1_3.csv).
- Issue-type counts:
  [`error_counts_run_1.csv`](Final_generations/visualisation/error_counts_run_1.csv)
  and
  [`error_counts_avg_runs_1_3.csv`](Final_generations/visualisation/error_counts_avg_runs_1_3.csv).
