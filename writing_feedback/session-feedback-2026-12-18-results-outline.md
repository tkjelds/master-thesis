# Results chapter planning bullets

## Scope and placement

**Chapter and section:** Results chapter, with recommendations for every current heading in `thesis/chapters/results.tex`.

The current results headings are present in `thesis/main.tex` through `chapters/results.tex`. The existing opening sentence, `This section seeks to show the outcomes of running`, is incomplete; leave it unchanged as requested and add any planning material as LaTeX `%` comments so it does not appear in the compiled PDF.

The outline below is deliberately brief and can be adapted into comment blocks beneath the matching headings. It proposes reporting prompts, not results: no values or empirical conclusions should be filled in until they are supported by the collected data.

One useful addition is a separate **Functional-Correctness Estimates** heading between concurrency-analysis outcomes and structural metrics. The methodology describes the local decision model's score, but the current Results outline has no clear place for it. Keep this score distinct from compilation and static-analysis findings; it estimates sequential functional behavior and is not ground truth or a thread-safety measure.

## `Overview`

- State which outcomes the chapter reports and map them briefly to RQ.1–RQ.3.
- Orient the reader to the analysed sample and make clear that the results distinguish compilation and functional-correctness estimates, CodeQL and Infer findings, and Sokrates structural metrics.
- **Display:** No new figure is necessary if the following tables report their sample sizes and analysis coverage. If a compact sample-flow display is genuinely useful, do not repeat the same counts in a second overview table.

## `Concurrency-Analysis Outcomes`

- Briefly introduce the outcome subsections and state that CodeQL and Infer report findings, which have not been manually validated as bugs.
- Keep each tool's findings and taxonomy separate; do not combine unlike alert counts into a single score.
- **Display:** No separate display is needed if the subsections have clear tables. A small coverage summary may be useful only if it avoids repeating the same denominators in every table.

### `Compilation Outcomes`

- Report the number and proportion of generated programs that compile, with the denominator and missing or failed-generation cases stated explicitly.
- Break results down by model and, where useful, problem category; compilation is a correctness/usability outcome, not a Sokrates metric.
- **Display:** One compact table with generated/available counts, compile successes, and compile rates by model (and category if it remains readable). A bar chart is optional; avoid showing the same comparison in both a table and a chart.

### `CodeQL Findings`

- Report which of the three query categories produced findings, how many files were successfully analysed, and how many analysed files had one or more findings.
- Give the denominator for every rate and distinguish a file with no findings from a file that CodeQL skipped or failed to analyse.
- **Display:** A table by query category and model, with analysed-file counts and finding/file counts or rates. If there are many categories or models, a compact heatmap can replace—not duplicate—the table.

### `Infer Findings`

- Report RacerD and starvation-checker findings separately, using the issue types actually present in the reports.
- Show analysed and failed-analysis counts alongside finding counts; do not treat an Infer execution failure as a clean analysis.
- **Display:** A table by checker/issue type and model, with analysed-file denominators and counts or rates. Keep Infer categories distinct from CodeQL query categories.

## `Functional-Correctness Estimates` (recommended additional heading)

- Report the local decision model's probability estimates for whether each program implements the requested sequential behavior.
- Describe the score as an estimate, not verified correctness; do not convert scores to correct/incorrect labels unless a threshold was defined in the methodology.
- **Display:** A table of score summaries and sample counts by model/category, plus an optional distribution plot if it adds information beyond the table. Identify missing scores separately.

## `Structural Code-Quality Metrics`

- Report Sokrates measures separately from correctness and concurrency-analysis outcomes: lines of code, unit count, and unit-size and conditional-complexity totals, maxima, and means.
- Summarise the per-program measurements by model and, if informative, problem category; state the number of files with usable Sokrates output.
- **Display:** One table with a manageable set of clearly labelled summaries and sample counts. A multi-panel distribution plot can show variation in selected measures, such as lines of code, mean unit size, and mean conditional complexity; do not imply that larger or more complex code is inherently worse without considering correctness.

## `Association between Code Quality and Reported Concurrency Findings`

- Describe whether per-program Sokrates measures vary with the presence or number of reported findings, using only records that can be matched at the same program/file level.
- Keep CodeQL and Infer comparisons separate, report the matched sample size, and identify excluded or unanalyzed records.
- Treat patterns as associations, not causes or confirmed defects; account descriptively for program size because larger programs may offer more opportunities for findings.
- **Display:** A small set of plots comparing a selected Sokrates measure across files with and without reported findings, with separate CodeQL and Infer panels. A table of paired sample counts can accompany the plots. Do not promise regression or other inferential analyses unless they are specified and justified in the methodology.

## `Harness versus API Comparison`

- Compare only shared models, prompts, and run setups where the records are genuinely comparable. The methodology identifies Claude Haiku 5.5, Claude Sonnet 5.5, GPT-6 Luna, and GPT-6.1 Terra as models available in both conditions; exclude harness-only models and keep local models as a separate group.
- Report differences in compilation and functional-correctness estimates, CodeQL and Infer findings, and Sokrates metrics as distinct outcome groups.
- State matched sample counts and disclose differences in settings or access that could confound the comparison. Describe these as condition-level differences rather than attributing them to the harness alone.
- Interpret “performance” as these measured generation outcomes unless latency or cost has actually been collected.
- **Display:** Prefer a compact matched comparison table, with separate parts or tables for correctness/concurrency-analysis outcomes and structural metrics. A matched dot plot may replace a dense table, but avoid duplicating every result in both forms.

## `Summary`

- Recap the principal observed patterns for RQ.1–RQ.3 in a few neutral sentences, preserving the distinctions among the outcome groups.
- Point to the Discussion chapter for interpretation and explanations; introduce no new measures or claims here.
- **Display:** No additional table or figure is needed.

## Cross-chapter note

The `Data collection and visualisation` subsection in Methodology is currently empty. Before finalising Results displays, specify there how denominators, skipped/failed analyses, summary statistics, matched comparisons, and any association analyses are defined and aggregated. Results should then report the observations using those definitions rather than introducing new analysis procedures.
