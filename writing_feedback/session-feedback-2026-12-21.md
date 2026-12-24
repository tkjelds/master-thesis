# Writing feedback

## Results — Code Quality

**Assumption:** This feedback applies to the `Code Quality` section in `thesis/chapters/results.tex` and the three included Sokrates tables.

The current presentation keeps Sokrates measurements separate from CodeQL and Infer findings, and the opening correctly warns that these are structural measurements rather than direct quality scores. Retain that distinction. The tables are comprehensive, but each repeats the same ten client--model rows and three task-category columns while placing four statistics in every cell. That makes cross-category and API-versus-harness comparisons hard to scan, especially for a reader trying to compare the same model across clients.

### Recommended presentation

- Replace the three dense tables in the main text with three compact, separate small-multiple figures, one per metric. Facet each figure by task category and display the client--model observations consistently; keep local models visually separate from the API/harness comparison.
- For the API-versus-harness comparison, place the two client rows for each shared model together. This makes the matched comparisons easier to see without suggesting that models or prompts differ only by client.
- Show a distribution summary that is easier to compare than four stacked statistics in every cell: use median and interquartile range as the primary display, and include the mean if it is important to the RQ. Put minima and maxima in an appendix or supplementary table, since extremes can dominate the cell and distract from the typical observation.
- If keeping tables in the main text, use a compact format such as `median [Q1, Q3]`, with mean in a separate column or secondary line. Include the number of usable program-run observations (`n`) for each client--model/category cell, since the current notes say missing metric values are excluded and the number of successful outputs can differ.
- Label the unit and aggregation in captions: these summaries describe usable successful program-run measurements across runs 1--3, not independent models or a single program. Avoid implying inferential comparisons or significance from descriptive summaries; any interpretation of repeated runs and unequal coverage should be explained in the methodology or threats to validity.

The three-figure option retains task-category comparability while reducing repeated cell text and making the broad distributions visible. A compact table can remain as a reference, but placing all four summaries in the main text is more detail than is needed to report the structural patterns. Keep the Sokrates plots and any accompanying text separate from the CodeQL/Infer result displays; size and complexity measures are not static-analysis findings or direct quality scores.

### Results prose

The current introduction explains what each table contains but does not guide the reader to the most visible structural patterns. After redesigning the display, add a short, neutral paragraph that directs attention to a small number of observed contrasts across task categories and matched clients, using values verified from the fine-grained Sokrates tables. Avoid interpreting larger values as better or worse code quality. This would make the section report RQ.2's structural characteristics and support RQ.3's harness/API comparison without blending either with concurrency-analysis outcomes.

## Results — CodeQL

**Assumption:** This review concerns the `CodeQL` subsection in `thesis/chapters/results_2.tex`, especially the prose after the grouped tables and the heatmaps.

The subsection is in the Results chapter, which `thesis/main.tex` includes directly.
Results prose should describe measured outcomes neutrally; claims about task difficulty or explanations of why patterns arise belong in Discussion and need supporting analysis.

### Main corrections

- At line 93, the novel-problem mean is written as `4.74`, but the included table reports `4.75` (`thesis/tables/codeql_novel_problem.tex`, line 27: 2,265 findings over 477 compiled analyses).
  This value is a mean findings-per-analyzed-program rate, not the share of programs with findings.
  Use the table's rounded value and describe all three values as mean reported findings per compiled analyzed program, with denominators 500, 237, and 477 from the respective table totals (`thesis/tables/codeql_datastructure.tex`, line 27; `thesis/tables/codeql_advanced_datastructure.tex`, line 27; `thesis/tables/codeql_novel_problem.tex`, line 27).
- The phrase “progression ... suggesting an increase in difficulty” overstates what these counts show.
  The category means rise from Data Structures to Advanced Data Structures and then fall for Novel Problems; reported finding volume is not an independent measure of problem difficulty.
  Keep the comparison descriptive in Results, and reserve any difficulty interpretation for Discussion with a clear qualification.
- Avoid the phrase “mean findings” without its unit and denominator.
  The table totals are findings summed across runs 1–3, while each table's mean is total findings divided by its count of compiled analyses (`N`); these differ from the share of analyzed programs with at least one finding.
- Line 95 says \texttt{safe publication} accounts for about 32\% of novel-problem findings.
  This is supported by 729 of 2,265 findings (32.2\%) in `thesis/tables/codeql_novel_problem.tex`, line 27.
  Preserve the count denominator and call these reported findings, not confirmed bugs.
- The final Data Structures sentence at line 123 infers that the tasks had “similar difficulty” from finding heatmaps.
  This is not established by the reported counts, which vary by problem and client–model pair.
  Replace it with a neutral observation about the observed spread, or omit it; any difficulty claim belongs in Discussion and would need evidence beyond static-analysis counts.

### Additional useful observations

- The advanced-data-structure tables support a concise model-matched API–harness comparison that is more informative than the current general statement that no consistent difference is visible.
  Across runs 1–3, mean findings per analyzed program are lower through the harness for Claude Haiku (7.90 versus 17.00 through the Anthropic API), Claude Sonnet (2.81 versus 5.07), and GPT-6.1 Terra (9.00 versus 13.93), but higher for GPT-6 Luna (6.86 versus 3.55).
  The denominators are respectively 29 versus 28, 27 versus 29, 30 versus 30, and 29 versus 29 compiled analyses in the included table rows (`thesis/tables/codeql_advanced_datastructure.tex`, lines 13–24).
  This is a descriptive, category-specific pattern, not evidence that the harness caused the differences; keep comparisons conditional on observed coverage.
- Run 1 and the runs 1–3 mean also differ for some entries, so a single-run comparison should not stand in for the three-run result.
  For example, Harness GPT-6 Luna in Advanced Data Structures has 0.10 findings per analyzed program in run 1 (1 finding/10 analyzed; `Final_generations/visualisation/codeql_error_rates_run_1.csv`, line 21) and 6.86 across runs 1–3 (66.33 findings/9.67 analyzed on average; `Final_generations/visualisation/codeql_error_rates_avg_runs_1_3.csv`, line 21).
  This is a useful compact caveat about run-to-run variability, not a basis for a causal explanation.
- Clarify that the 23-findings heatmap value for \texttt{list} belongs to Harness GPT-6.1 Terra.
  This avoids ambiguity in the current client-free wording at line 121 and is verifiable in `Final_generations/visualisation/errors.csv` for the \texttt{list} records under `copilot-tools,gpt-6.1-terra`, runs 1–3.
- The local-model coverage note is directionally useful, but say “compiled analyses across runs 1–3” rather than “compilable files” if referring to the table's `N`.
  The table reports 2 analyses for Gemma and 4 for Qwen in Advanced Data Structures (`thesis/tables/codeql_advanced_datastructure.tex`, lines 23–24); the run-1 rate CSV separately reports 1 and 3 analyzed programs, respectively (`Final_generations/visualisation/codeql_error_rates_run_1.csv`, lines 27 and 30).
  Do not combine these run-1 denominators with the three-run table totals.

### Style and sources

The prose immediately after the grouped tables would benefit from shorter, complete sentences and a clearer separation between observed counts and interpretation.
Correct “progresion” to “progression” if that word is retained, and revise the sentence fragments beginning “Suggesting” and “Making it difficult”.
In the heatmap discussion, keep the exact client–model label with each reported maximum and use “reported findings” consistently.

Sources checked: `thesis/main.tex`; `thesis/chapters/results_2.tex`, lines 85–134; the three included CodeQL tables; `Final_generations/visualisation/errors.csv`; `Final_generations/visualisation/codeql_error_rates_run_1.csv`; `Final_generations/visualisation/codeql_error_rates_avg_runs_1_3.csv`; `Final_generations/visualisation/error_counts_avg_runs_1_3.csv`; and the three CodeQL count heatmaps under `Final_generations/visualisation/heatmaps/codeql/`.

## Background — illustrations

`thesis/main.tex` includes `background.tex` as the Background chapter, after the Introduction and before Related Work. This review concerns illustration opportunities only.

- **Large Language Models in software engineering — post-training paragraph, current RLHF figure:** Keep the newly added diagram. Its flow between prompt-response data, human comparisons, reward modelling, and the aligned model gives a useful visual overview of RLHF that complements the short text explanation. **Priority: retain (medium).** The diagram is appropriately placed with the post-training discussion; keep its caption explicit that it is simplified and retain the source attribution.
- **Java memory model — after the two-thread `Example` and its possible-outcomes discussion:** A compact two-lane illustration could materially clarify the distinction between ordinary interleavings and the additional `(0, 0)` outcome permitted without cross-thread happens-before ordering. It should show per-thread program order and distinguish the JMM-permitted outcome from outcomes explained by simple interleaving, rather than implying that the JMM is only a scheduler. The existing code and explanation are already detailed, so this is optional rather than required. **Priority: medium, if a clear and technically precise diagram can be made.**
- **Large Language Models in software engineering — inference paragraph and the decoder-only diagram placeholder:** Do not treat the placeholder as a requirement. A simple prompt/next-token/repeat loop would duplicate the explanation immediately above it, so it is **low priority** unless the figure is designed to clarify how the harness adds tool results to the next model input.
- **Thread safety and concurrency errors:** No additional figure is warranted. The definition and focused code examples explain the relevant ideas more directly than a broad taxonomy graphic would. **Priority: none.**
- **Static-analysis tools, including Infer and CodeQL:** No additional architecture figure is necessary in Background. The text gives the conceptual distinction and concise tool-specific descriptions; a pipeline or internals diagram risks duplicating methodology or suggesting implementation detail not needed here. **Priority: none.**
- **Software quality metrics and Sokrates:** No figure is needed to explain the current definitions of lines of code, unit size, and McCabe complexity. A control-flow illustration for cyclomatic complexity might be possible, but the existing definition is sufficient for this thesis's scope. **Priority: none.**

## Results — Infer

**Assumption:** This proposal applies to the `Infer` subsection in `thesis/chapters/results_2.tex`.

### Proposed LaTeX prose

Place the following after the three Infer tables and before the heatmap introduction.
It reports the category totals and distribution without interpreting findings as confirmed bugs.

```latex
Summed across runs 1--3, Infer reported 281 read/write-race findings and 168 unprotected-write findings for Data Structures, 610 and 292 for Advanced Data Structures, and 222 and 154 for Novel Problems, respectively.
The corresponding totals were 449 findings over 500 completed analyses, 902 over 237, and 376 over 477.
The weighted means were 0.90 (449/500), 3.81 (902/237), and 0.79 (376/477) findings per analyzed program, respectively.

Advanced Data Structures accounted for 52\% of all findings while comprising 20\% of completed analyses.
It contributed 55\% of the read/write-race findings and 48\% of the unprotected-write findings.
Data Structures and Novel Problems accounted for 25\% and 20\% of read/write-race findings, and 27\% and 25\% of unprotected-write findings, respectively, compared with 41\% and 39\% of completed analyses.
Relative to analysis coverage, both finding types were overrepresented in Advanced Data Structures and underrepresented in the other two categories.
These are Infer-reported findings and have not been manually validated as bugs.
```

### Placement, style, and evidence

Replace the red unfinished marker with this subsection's completed results prose, placed after the tables and before the heatmap introduction; retain the existing explanation of table aggregation and the figure lead-in.
This follows the neighboring CodeQL subsection's organization by describing the table totals and category-level pattern before the heatmaps.
The paragraph reports only the runs 1--3 aggregate, so its findings-per-analysis means are not confused with run 1 rates.

The category counts, completed-analysis denominators, and findings-per-analysis means were checked against `thesis/tables/infer_datastructure.tex`, `thesis/tables/infer_advanced_datastructure.tex`, and `thesis/tables/infer_novel_problem.tex`, whose source is `Final_generations/visualisation/errors.csv`.
The runs 1--3 rate cross-check is `Final_generations/visualisation/infer_error_rates_avg_runs_1_3.csv`.
The separate run 1 rates are in `Final_generations/visualisation/infer_error_rates_run_1.csv` and are not used in the proposed figures.
The overall-count cross-checks, aggregated across task categories, are `Final_generations/visualisation/error_counts_run_1.csv` and `Final_generations/visualisation/error_counts_avg_runs_1_3.csv`.
No findings are characterized as validated bugs.
