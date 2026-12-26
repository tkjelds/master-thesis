# Proposed replacement abstract for `thesis/chapters/abstract.tex`

Evaluating concurrent code from large language models remains challenging, and harness effects are unclear.
This thesis evaluates self-contained concurrent Java classes across 48 problems in Data Structures, Advanced Data Structures, and Novel Problems.
Ten client–model pairs, covering direct APIs, agentic harnesses, and local models, generated each problem in three runs.
The pipeline records compilation, pass@3, reported concurrency findings from CodeQL and Infer, Sokrates structural metrics, and analysis runtime.
Pass@3 requires one of three attempts to compile and complete both analyses without counted findings.
Frontier model–client pairs achieved pass@3 rates of 21/48–29/48 (43.75%–60.42%), compared with 13/48–15/48 among local models.
CodeQL most often reported not-thread-safe findings and rarely escaping findings; Infer reported more read/write races than unprotected writes.
Advanced Data Structures had the highest findings-per-analyzed-program rates for both tools.
Sokrates results varied: Advanced Data Structures led in mean lines of code, Novel Problems in mean unit size, and both had higher mean conditional complexity than Data Structures.
Matched API and harness results showed no consistent difference.
Mean runtime was 85.32 seconds over 108 timed runs, below the 3.4-minute reference on the tested setup; timings include partial and failed attempts.
CodeQL and Infer outputs are reported findings, not confirmed defects, and the absence of findings does not establish thread safety.
The benchmark supports comparison across clients and task categories.

## Factual basis

The benchmark design and pipeline description follow `thesis/chapters/methodology.tex` and the Results overview in `thesis/chapters/results.tex`.
The pass@3 range and local-model rates were checked against `Final_generations/visualisation/passing_rates.csv`; finding types and category rates were checked against `error_counts_avg_runs_1_3.csv`, `codeql_error_rates_avg_runs_1_3.csv`, and `infer_error_rates_avg_runs_1_3.csv`.
The category-level Sokrates summary was checked against `Final_generations/visualisation/tables/sokrates/sokrates_quality_table_avg_runs_1_3.png`.
The runtime mean, timed-run count, reference comparison, and partial/failed-attempt caveat follow the Results overview; the API–harness comparison and thread-safety caveat follow `thesis/chapters/conclusion.tex`.
The abstract does not characterize Sokrates measures as a direct quality score or treat analyzer findings as confirmed defects.
