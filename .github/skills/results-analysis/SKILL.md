---
name: results-analysis
description: Analyze or review the thesis's measured results using the fine-grained visualisation tables and CSVs.
---

# Results Analysis

Use this skill when answering or reviewing questions about the benchmark results
that are presented in the thesis.

## Sources

- Use only the fine-grained results in `Final_generations/visualisation/`.
  These are the results presented in the thesis. Do not use the coarse-grained
  dataset or the archived coarse-versus-fine report as evidence for thesis
  claims.
- Verify values against `Final_generations/visualisation/errors.csv` and
  the corresponding fine-grained CSVs and tables. Cite those exact paths.
- Use `codeql_error_rates_run_1.csv` and
  `codeql_error_rates_avg_runs_1_3.csv` for CodeQL findings per analyzed
  program; use the corresponding `infer_error_rates_*.csv` files for Infer.
- Use `error_counts_run_1.csv` and `error_counts_avg_runs_1_3.csv` for
  categorized issue counts. Sokrates measurements are in
  `tables/sokrates/sokrates_quality_table_run_1.png` and
  `tables/sokrates/sokrates_quality_table_avg_runs_1_3.png` under the fine
  visualisation folder.

## Writing style

- When drafting results, use `bachelor2023`, the ConCur paper at
  `thesis/references/huang2026concur.pdf`, and the CodeQL paper at
  `thesis/references/jåtten2025scalablethreadsafetyanalysisjava.pdf` as
  examples of results-writing style. Use them for style and organization, not
  as evidence for this thesis's benchmark claims.

## Analysis rules

1. Keep Sokrates structural-quality measurements separate from CodeQL and
   Infer findings.
2. Report run 1 and the mean across runs 1–3 separately for findings-per-analysis
   rates. For overview figures showing the share of programs with findings,
   sum counts across runs 1–3 and label the aggregation.
3. Keep CodeQL/Infer findings-per-analysis rates distinct from the share of
   programs with findings. For the latter, count each compiled program with at
   least one finding once and use compiled programs with a completed analysis
   as the denominator. Report denominators and avoid percentage-point language
   for findings-per-analysis rates.
4. Describe static-analysis outputs as reported findings unless manually
   validated. Do not equate higher metric values with lower code quality
   without appropriate evidence.
5. Infer `INTERFACE_NOT_THREAD_SAFE` remains in raw reports but is excluded
   from extracted visualization issue counts and totals. Do not count it from
   raw Infer logs when describing the plotted results.
6. If source data or tables have changed, recompute affected summaries rather
   than repeating stale numbers. Note discrepancies between independently
   aggregated tables instead of silently reconciling them.
7. Describe counts combined over runs 1–3 as "summed across runs 1–3", not
   "pooled across runs 1–3".
