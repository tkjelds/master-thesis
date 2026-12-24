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

## Paper and survey precedents

The examples below were selected to favor established, more frequently cited
work while retaining a directly relevant Sokrates study. Approximate citation
counts are OpenAlex cited-by counts accessed on 24 December 2026. They are a
rough influence indicator, not a quality ranking; newer work has had less time
to accumulate citations. Table and figure numbers refer to the linked
full-text versions and may differ in publisher layouts.

| Study (citations) | Examples of presentation | How to adapt the pattern |
| --- | --- | --- |
| Just et al. (2014), [“Defects4J: a database of existing faults to enable controlled testing studies for Java programs”](https://doi.org/10.1145/2610384.2628055) (~2,225) | Table 1 summarizes benchmark programs, bug counts, source size, and test information. [Full text](https://zenodo.org/api/records/268449/files/defects4j_issta_2014.pdf/content) | Start with a compact corpus table so readers can see the number and size of programs behind each result. For this benchmark, report attempted, compiled, and successfully analyzed outputs. |
| Palomba et al. (2017), [“On the diffuseness and the impact on maintainability of code smells”](https://doi.org/10.1007/s10664-017-9535-z) (~368) | Figure 1 compares absolute smell counts, affected-component percentages, and density per KLOC; Figure 2 compares change-proneness distributions. [Full text](https://zenodo.org/records/14354865) | Pair raw counts with a normalized rate and show distributions, not only group means. Keep denominators visible and adapt the unit of analysis to generated programs. |
| Ghaleb and Pattabiraman (2020), [“How Effective are Smart Contract Analysis Tools?”](https://doi.org/10.1145/3395363.3397385) (~349) | Table 3 maps tools to supported bug types; Table 4 reports false negatives against injected bugs, including unsupported types. [Full text](https://arxiv.org/html/2005.11613) | Document tool coverage and distinguish unsupported or unanalyzed cases from zero findings. Its injected-defect benchmark is not directly equivalent to this thesis’s naturally generated code. |
| Lacerda et al. (2020), [“Code smells and refactoring: A tertiary systematic review of challenges and observations”](https://doi.org/10.1016/j.jss.2020.110610) (~337) | Table 8 cross-references code smells with detection approaches and tools. [Full text](https://arxiv.org/html/2004.10777) | Use a metric/rule definition table to state what each measure means and which tool reports it before comparing outcomes. |
| Wagner et al. (2005), [“Comparing Bug Finding Tools with Reviews and Tests”](https://doi.org/10.1007/11430230_4) (~138) | Table 1 compares defect types found by tools; Figure 1 shows true positives per tool and in total; Table 2 reports false-positive ratios. [Full text](https://arxiv.org/html/1711.05019) | Present analyzer-specific findings and review outcomes separately. Do not treat unreviewed CodeQL or Infer reports as confirmed defects. |
| Lenarduzzi et al. (2020), [“Are SonarQube Rules Inducing Bugs?”](https://doi.org/10.1109/SANER48275.2020.9054821) (~133) | Table I describes projects, LOC, faults, and violations; Table V summarizes rule-level occurrences and analysis results. [Full text](https://arxiv.org/html/1907.00376) | Follow the corpus overview with a ranked or grouped rule table so aggregate alert counts do not hide which rules contribute them. |
| Pereira dos Reis et al. (2021), [“Code Smells Detection and Visualization: A Systematic Literature Review”](https://doi.org/10.1007/s11831-021-09566-x) (~105) | Table 9 ranks smells by count and percentage of studies; Figure 7 shows how many smells each study detects. [Full text](https://arxiv.org/html/2012.08842) | Use counts and percentages together when summarizing categories, and state the denominator explicitly. Here the review’s denominator is studies, not code artifacts. |
| Abidi et al. (2021), [“Are Multi-Language Design Smells Fault-Prone? An Empirical Study”](https://doi.org/10.1145/3432690) (~58) | Tables 5–7 report affected-file percentages and smell density per KLOC, broken down by system and smell. [Full text](https://arxiv.org/html/2010.14331) | Consider a per-category breakdown alongside a normalized measure, but retain raw values because rates can be unstable for small outputs. |
| Alami, Pardo, and Linåker (2024), [“Free Open Source Communities Sustainability: Does It Make a Difference in Software Quality?”](https://doi.org/10.1007/s10664-024-10529-6) (~38) | This study uses Sokrates: Table 2 defines the quality metrics, and Table 4 reports associations separately by metric with varying sample sizes. [Full text](https://arxiv.org/html/2402.06916) | Keep Sokrates metrics separate and show the sample size for each comparison; this is the closest direct precedent for the thesis’s structural measures. |
| Pecorelli et al. (2022), [“On the adequacy of static analysis warnings with respect to code smell prediction”](https://doi.org/10.1007/s10664-022-10126-5) (~26) | Figure 1 compares warning distributions in smelly and non-smelly classes; Tables 6–7 examine overlap between tools. | Use distributions and tool-specific overlap only when findings are mapped on the same programs. The paper is a useful design precedent, though its citation count is lower than the other examples. |

Taken together, these studies suggest a presentation sequence of corpus
description, metric/rule definitions, metric-specific distributions, and
tool-specific findings with coverage and denominators. They do not justify a
combined “quality score”: Sokrates structural measurements, CodeQL/Infer
reports, and manually confirmed defects are different kinds of evidence.

I did not identify a highly cited study combining Sokrates, CodeQL, and Infer
on LLM-generated concurrent Java. The examples above therefore provide
presentation patterns from adjacent settings rather than direct replications.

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
