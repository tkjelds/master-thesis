# Additional neutral results points: Infer tables

**Location:** Chapter 5, Results, Concurrency section, Infer subsection; suggested additions after the three category tables.

The following five points are additional descriptive observations, each grounded in the fine-grained results.

1. Among program configurations with both analyses, CodeQL's mean findings per program exceeded Infer's in all three categories for the mean across runs 1–3: 1.84 versus 0.87 in Data Structures, 8.43 versus 3.82 in Advanced Data Structures, and 4.72 versus 0.79 in Novel Problems (`Final_generations/visualisation/quality_error_relationships/combined_findings_summary.csv`).

2. The category with the largest CodeQL–Infer difference in mean findings per program changes with the aggregation: it is Novel Problems in run 1 (5.14 versus 0.81) and Advanced Data Structures for the mean across runs 1–3 (8.43 versus 3.82) (`Final_generations/visualisation/quality_error_relationships/combined_findings_summary.csv`).

3. Comparing mean findings per analyzed program across the ten client–model pairs and three categories, CodeQL's rate is higher in 28 of 30 comparisons; the two ties are Gemma in Advanced Data Structures and harness Claude Sonnet 5.5 in Data Structures (`Final_generations/visualisation/codeql_error_rates_avg_runs_1_3.csv`; `Final_generations/visualisation/infer_error_rates_avg_runs_1_3.csv`).

4. Advanced Data Structures has the highest Infer mean findings per analyzed program in nine of the ten client–model pairs; Gemma is the exception, with 0.00 there, compared with 0.67 in Data Structures and 0.20 in Novel Problems, based on two completed analyses across two runs in Advanced Data Structures (`Final_generations/visualisation/infer_error_rates_avg_runs_1_3.csv`).

5. For the four models available through both API and harness clients, the harness has a lower Infer mean findings-per-analyzed-program rate in eight of the twelve category comparisons and a higher rate in the other four, so the direction varies by category and model (`Final_generations/visualisation/infer_error_rates_avg_runs_1_3.csv`).
