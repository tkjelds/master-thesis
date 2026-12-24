# Results paragraph feedback

**Applies to:** Results chapter, `thesis/chapters/results_2.tex`, §Concurrency, `\subsection{Infer}`: the paragraph immediately after Figure~`\ref{fig:infer-finding-rates}`. Its closest counterpart is the first interpretive paragraph after the CodeQL rate-bar figure in `\subsection{CodeQL}` (the paragraph beginning “Across all client--model pairs...”); the later API-versus-harness paragraph is a secondary comparison.

## Infer paragraph

- The first sentence describes the figure's outcome as a “relative error finding rate,” but the figure measures the share of compiled programs with a completed analysis and at least one finding. Keep that measure distinct from findings per analyzed program: the `infer_error_rates_run_1.csv` and `infer_error_rates_avg_runs_1_3.csv` files report findings divided by analyzed programs, not the share of programs with any finding.
- The claim that Advanced Data Structures has the highest share may be retained only if the figure's underlying counts support it. State the aggregation (counts summed across runs 1–3) and report numerator and denominator for the overall comparison and category-level claims. Denominators must be compiled programs with completed Infer analyses. `errors.csv` has run-level status and Infer-count fields for checking these shares; do not infer them from the per-analysis rate CSVs.
- “Harness client tending to perform better” is vague and overgeneralized. For RQ.3, compare matched models and categories with counts and denominators, and describe mixed directions if results vary. Do not imply a harness effect without accounting for model, prompt, and run comparability.
- The fewer-programs claim needs a defined comparison: distinguish fewer programs with at least one Infer finding from fewer total Infer findings. The suggestion that this is because unsafe publication contributes findings not checked by Infer is an explanation, not an observed result. Remove it here; if warranted, discuss tool-scope differences in Discussion.
- Replace “errors” with “reported findings,” correct the grammar, and avoid “relative error” unless a specific relative measure is defined. The paragraph belongs in Results, so report what the figure shows without attributing causes.

## Comparison and concrete addition

The CodeQL counterpart gives an overall share with a numerator and denominator, then names category and model observations. Use that as a reporting scaffold, not as evidence for Infer. It also says the novel category was highest “as it was designed to be the most difficult”; the measured ordering does not establish that explanation, so avoid repeating that causal step.

For the Infer paragraph, add (1) the overall number of eligible programs with findings out of eligible completed analyses, (2) category shares with denominators and the run aggregation stated, and (3) a compact matched API-versus-harness comparison only if the data show a defensible pattern. The corresponding Infer per-analysis rates in `Final_generations/visualisation/infer_error_rates_run_1.csv` and `infer_error_rates_avg_runs_1_3.csv` are separate outcomes and should not be substituted for those shares. CodeQL comparison sources are `Final_generations/visualisation/codeql_error_rates_run_1.csv` and `codeql_error_rates_avg_runs_1_3.csv`; these likewise report findings per analyzed program, not shares with any finding.

This focused revision supports RQ.1 by accurately describing Infer findings and RQ.3 only where matched client comparisons are supported. Keep CodeQL and Infer findings labeled as reported findings, not confirmed bugs.
