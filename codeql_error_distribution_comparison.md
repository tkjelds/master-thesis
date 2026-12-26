# Comparison of CodeQL finding distributions

## Study findings

- Jåtten et al. evaluated their CodeQL queries on the top 1,000 Java repositories on GitHub: 3,632,865 classes overall and 1,992 `@ThreadSafe` classes across 71 repositories.
- In Section V-A, they report 3,893 alerts:
  - **P1, no escaping:** 125 alerts (3.2%); fields in an annotated class must be private.
  - **P2, safe publication:** 559 alerts (14.4%).
  - **P3, correctly synchronized:** 3,209 alerts (82.4%); conflicting accesses should use synchronization.
- These are alert counts, not counts of unique defective classes. A P3 alert can identify a pair of conflicting field accesses, and multiple alerts can arise from the same underlying concurrency issue.

## Thesis findings

- The thesis categories correspond approximately to the study properties: `escaping` to P1, `safe_publication` to P2, and `not_threadsafe` to P3.
- **Run 1:** 1,815 reported CodeQL findings in total:
  - `escaping`: 5 (0.28%).
  - `safe_publication`: 400 (22.04%).
  - `not_threadsafe`: 1,410 (77.69%).
- **Runs 1-3 summed:** 5,705 reported CodeQL findings in total:
  - `escaping`: 34 (0.60%).
  - `safe_publication`: 1,246 (21.84%).
  - `not_threadsafe`: 4,425 (77.56%).
- Shares are each category's fraction of findings in that aggregation, not the fraction of generated programs with findings.
- Missing synchronization is the largest category in both datasets. Relative to the study, the thesis has a higher safe-publication share (22.0% in run 1 and 21.8% summed across runs 1-3, versus 14.4%) and a lower escaping share (0.3% and 0.6%, versus 3.2%). Its missing-synchronization share is also lower (about 77.6-77.7%, versus 82.4%).
- Of the ten model/client combinations, Anthropic Claude Haiku 5.5 is closest to the study's category mix by total variation distance using the average counts across runs 1-3: 0.0% escaping, 16.8% safe publication, and 83.2% not-thread-safe findings. It still has no escaping findings, compared with 3.2% in the study.

## Scope and interpretation

- This is a comparison of finding composition, not directly comparable error rates. The study analyzes annotated thread-safe classes in established repositories; the thesis analyzes generated programs from multiple model/client combinations.
- In run 1, 405 of 480 expected thesis programs were both compiled and analyzed by CodeQL. Summed runs include repeated analyses of the same generation settings, so findings are not deduplicated across model/client combinations or runs.
- The study manually inspected 1,024 alerts and identified 110 false positives in that inspected set. This is a selected inspection sample, not an overall false-positive rate for all 3,893 alerts.
- The thesis values are reported CodeQL findings and have not been manually validated; they should not be interpreted as confirmed defects.
- The distribution uses the fine-grained `error_counts` tables, cross-checked against `errors.csv`; the averages in `error_counts_avg_runs_1_3.csv` are multiplied by three for the summed-runs totals.
- The independent findings-per-analysis CSVs report different totals: 1,621 findings for run 1 and an average of 1,726.67 per run (5,180 summed across runs 1-3), compared with 1,815 and 1,901.67 per run (5,705 summed) from the count tables. The source data does not explain this discrepancy, so the rate-table totals are kept separate and are not used to calculate the category shares above.

## Sources

- Jåtten, Jørgensen, Petersen, and Pardo, [“Scalable Thread-Safety Analysis of Java Classes with CodeQL”](https://arxiv.org/html/2509.02022v1), Sections III and V-A.
- Thesis citation and comparison context: `thesis/chapters/discussion.tex` (`jåtten2025scalablethreadsafetyanalysisjava`).
- Fine-grained thesis data: [`errors.csv`](Final_generations/visualisation/errors.csv), [`error_counts_run_1.csv`](Final_generations/visualisation/error_counts_run_1.csv), [`error_counts_avg_runs_1_3.csv`](Final_generations/visualisation/error_counts_avg_runs_1_3.csv), [`codeql_error_rates_run_1.csv`](Final_generations/visualisation/codeql_error_rates_run_1.csv), and [`codeql_error_rates_avg_runs_1_3.csv`](Final_generations/visualisation/codeql_error_rates_avg_runs_1_3.csv).
