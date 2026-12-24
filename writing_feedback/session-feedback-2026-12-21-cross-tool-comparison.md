# Results — Concurrency section (after the Infer heatmap)

**Proposed paragraph**

Based on the rate CSVs, in run 1 CodeQL reported 2.04 findings per analyzed program in Data Structures (345/169), 5.94 in Advanced Data Structures (469/79), and 5.14 in Novel Problems (807/157), while Infer reported 0.89 (150/169), 2.71 (214/79), and 0.81 (127/157), respectively.
For both tools, Advanced Data Structures had the highest rate in run 1; CodeQL's second-highest rate was in Novel Problems, whereas Infer's was in Data Structures.
For the weighted mean across runs 1--3, CodeQL reported 1.86 findings per analyzed program in Data Structures (310.33/166.67), 8.27 in Advanced Data Structures (661.33/80), and 4.75 in Novel Problems (755/159), while Infer reported 0.90 (149.67/166.67), 3.81 (304.67/80), and 0.79 (125.33/159), respectively.
The same category ordering held across runs 1--3: Advanced Data Structures had the highest rate for both tools, but CodeQL's second-highest rate was in Novel Problems and Infer's was in Data Structures.
CodeQL's rate was higher in every category for both periods, with the largest relative gap in Novel Problems.
These are analyzer-reported findings, not validated bugs, and the rates do not establish tool superiority because CodeQL and Infer analyze different properties.

**Placement and sources**

Place this paragraph in `thesis/chapters/results_2.tex` after the Infer heatmap figure and its `\FloatBarrier`, immediately before `\section{Code Quality}`.
The chapter structure confirms this is the Results chapter's Concurrency section; the paragraph provides a cross-tool comparison without interpreting the findings as validated bugs or blending them with Sokrates structural metrics.
The numeric comparisons use the fine-grained rate CSVs `Final_generations/visualisation/codeql_error_rates_run_1.csv`, `codeql_error_rates_avg_runs_1_3.csv`, `infer_error_rates_run_1.csv`, and `infer_error_rates_avg_runs_1_3.csv`; they report findings per analyzed program, not category count-table totals.
