# Structural quality metrics and reported errors

This exploratory analysis looks at how Sokrates structural measurements vary
with reported errors and static-analysis findings. It uses only the fine-grained
data in [`errors.csv`](errors.csv); the row-level fields and the analysis outputs
are available in [`quality_error_relationships/`](quality_error_relationships/).

## Scope and method

The source contains 1,434 model–category–program–run records from 10
client/model configurations, out of 1,440 expected records across three runs.
CodeQL and Sokrates completed for all 1,434 records. Infer completed for 1,214;
the other 220 records have no Infer counts and are treated as missing, not as
zero. Ten records also lack Sokrates maximum/mean unit-size and
maximum/mean-complexity values.

The eight Sokrates measures are lines of code, unit count, total/maximum/mean
unit size, and total/maximum/mean conditional complexity. Correlations use
Spearman's rank coefficient (`rho`) with average ranks for tied values. Each
coefficient is computed from paired, non-missing values within a task category.
The run-1 view uses run 1 records. The runs-1–3 view first averages matched
quality and error measurements within each client/model/program, so each
program configuration contributes at most one observation to a coefficient.
The denominator `n` can differ by metric and error type; exact paired counts
and coverage are in
[`spearman_correlations.csv`](quality_error_relationships/spearman_correlations.csv)
and [`correlation_coverage.csv`](quality_error_relationships/correlation_coverage.csv).

“Combined CodeQL + Infer findings” means the sum of those two tools' total
reported counts, restricted to records where both analyses succeeded. It is
not a count of unique defects: findings from the tools can overlap. Compilation
errors are shown separately because Infer results are missing when that
analysis did not complete. CodeQL's three extracted categories and Infer's two
extracted categories are also shown separately; they are components of the
tool totals, not additional counts to add to those totals. Infer's extracted
counts exclude `INTERFACE_NOT_THREAD_SAFE`.

These are descriptive associations, not causal estimates. The pooled
model–program observations are not adjusted for model or repeated benchmark
program, and no significance tests or multiple-comparison corrections are
applied. Sokrates size and complexity measures describe structure; a higher
value is not, by itself, evidence of better or worse software quality.

## Overall reported findings

The scatter plots show the combined CodeQL + Infer count against two
interpretable structural measurements. The vertical axes use a `log1p`
transformation to make large counts and zeros visible; the reported
correlations use the untransformed counts.

![Combined CodeQL and Infer findings by mean unit size and mean conditional complexity, run 1](quality_error_relationships/figures/combined_findings_scatter_run_1.png)

![Combined CodeQL and Infer findings by mean unit size and mean conditional complexity, mean across runs 1–3](quality_error_relationships/figures/combined_findings_scatter_avg_runs_1_3.png)

The following table reports mean tool findings per program among records with
both CodeQL and Infer results. For runs 1–3, counts are first averaged over
available paired runs for each program configuration, then averaged across
configurations.

| Period | Task category | Complete configurations / expected | Paired run records | Mean CodeQL findings | Mean Infer findings | Mean combined findings |
|---|---|---:|---:|---:|---:|---:|
| Run 1 | Advanced data structures | 79 / 100 | 79 | 5.94 | 2.71 | 8.65 |
| Run 1 | Data structures | 169 / 180 | 169 | 2.04 | 0.89 | 2.93 |
| Run 1 | Novel problems | 157 / 200 | 157 | 5.14 | 0.81 | 5.95 |
| Mean runs 1–3 | Advanced data structures | 84 / 100 | 237 | 8.43 | 3.82 | 12.26 |
| Mean runs 1–3 | Data structures | 178 / 180 | 500 | 1.84 | 0.87 | 2.72 |
| Mean runs 1–3 | Novel problems | 174 / 200 | 477 | 4.72 | 0.79 | 5.51 |

### Combined findings versus Sokrates measures

Selected coefficients for the combined CodeQL + Infer count are below. Each
cell gives `rho (n)`; the full matrix includes all eight structural measures.

| Period | Task category | Mean unit size (LOC) | Mean conditional complexity | Lines of code |
|---|---|---:|---:|---:|
| Run 1 | Advanced data structures | +0.38 (77) | -0.02 (77) | +0.32 (79) |
| Run 1 | Data structures | -0.12 (169) | -0.26 (169) | -0.09 (169) |
| Run 1 | Novel problems | -0.08 (155) | -0.18 (155) | +0.25 (157) |
| Mean runs 1–3 | Advanced data structures | +0.50 (84) | -0.06 (84) | +0.35 (84) |
| Mean runs 1–3 | Data structures | -0.06 (178) | -0.20 (178) | -0.04 (178) |
| Mean runs 1–3 | Novel problems | -0.05 (174) | -0.16 (174) | +0.24 (174) |

The clearest positive pattern for the combined count is with mean unit size in
advanced data-structure programs; the other category/metric combinations are
weaker or differ in direction. This pattern is not consistent enough to
describe one general relationship across all task categories.

## Separate error types

Each heatmap shows the rank correlations for all eight Sokrates measures
against the combined count, compilation errors, and the extracted CodeQL and
Infer categories. Red indicates positive association, blue negative, and the
numbers are `rho`. Blank cells mean a coefficient was undefined because a
variable had no variation in the paired observations. Sample sizes are in the
linked CSV tables.

![Sokrates metrics and separate reported error types, run 1](quality_error_relationships/figures/spearman_heatmap_run_1.png)

![Sokrates metrics and separate reported error types, mean across runs 1–3](quality_error_relationships/figures/spearman_heatmap_avg_runs_1_3.png)

Examples of the larger type-specific coefficients in the full matrix are
listed below. The metric shown is the one with the largest absolute
category-specific coefficient among the eight Sokrates measures; these
selected values are descriptive and should not be read as statistically
significant findings.

| Period | Task category | Error type | Sokrates measure | Spearman rho | n |
|---|---|---|---|---:|---:|
| Run 1 | Advanced data structures | Infer read/write race | Total unit size (LOC) | +0.48 | 79 |
| Run 1 | Novel problems | Compilation errors | Lines of code | -0.39 | 200 |
| Mean runs 1–3 | Advanced data structures | CodeQL not-thread-safe | Mean unit size (LOC) | +0.42 | 100 |
| Mean runs 1–3 | Advanced data structures | CodeQL safe publication | Maximum conditional complexity | -0.46 | 100 |
| Mean runs 1–3 | Advanced data structures | Infer read/write race | Mean unit size (LOC) | +0.49 | 84 |
| Mean runs 1–3 | Novel problems | Compilation errors | Lines of code | -0.53 | 200 |
| Mean runs 1–3 | Novel problems | Infer unprotected write | Total unit size (LOC) | +0.39 | 174 |

These associations vary by category and error type. For example, compilation
errors are negatively associated with lines of code in novel problems, while
the strongest compilation-error association in data structures is much
smaller. The result is descriptive and does not establish that program size
causes or prevents compilation failures.

## Data files

- [`spearman_correlations.csv`](quality_error_relationships/spearman_correlations.csv) —
  coefficient, paired sample size, expected configurations, run coverage, and
  coverage percentage for every metric/outcome/category/period combination.
- [`correlation_coverage.csv`](quality_error_relationships/correlation_coverage.csv) —
  same rows with explicit coverage fields for convenient filtering.
- [`combined_findings_summary.csv`](quality_error_relationships/combined_findings_summary.csv) —
  mean CodeQL, Infer, and combined findings per complete program configuration.
- [`strongest_associations.csv`](quality_error_relationships/strongest_associations.csv) —
  largest-absolute coefficient for each category-specific outcome and period.

Source: [`Final_generations/visualisation/errors.csv`](errors.csv).
