# Results chapter structure feedback

## Scope and interpretation

**Chapter: Results; section: chapter-level structure.**
`thesis/main.tex` includes `chapters/results.tex` after Methodology and before Discussion.
The Results chapter should report measured outcomes neutrally, while explanations, implications, and answers in a broader sense belong in Discussion.

I interpret “categories” primarily as the three prompt categories defined in Methodology: Datastructure, Advanced datastructure, and Novel problem.
The term is ambiguous, however: it could also mean outcome groups such as compilation, functional-correctness estimates, static-analysis findings, and structural metrics.
These are different organizing dimensions, so name the dimension explicitly rather than using “categories” as a heading label.

## Recommendation

**Chapter: Results; section: overall organization.**
Use a research-question and outcome-dimension structure, with CodeQL and Infer as subsections under concurrency-analysis outcomes.
This is more complete than a tool-first chapter: the Methodology describes compilation and a local decision-model estimate in addition to CodeQL, Infer, and Sokrates, while the current Results skeleton includes only the analysis tools.
The structure should keep correctness/concurrency-analysis outcomes distinct from Sokrates structural metrics, and make the harness-versus-API comparison visible rather than leaving it implicit in tool-by-tool reporting.

### Suggested outline

1. **Overview and analysis coverage**
   Briefly state the units summarized (prompts/problems, generation attempts, and clients/models), and give the coverage needed to interpret later tables: generated, compilable, and successfully analysed outputs.
   Keep the prose descriptive; the detailed pipeline and analysis rules remain in Methodology.

2. **Generation correctness and concurrency-analysis outcomes**
   - Compilation outcomes.
   - Functional-correctness estimates from the decision model.
   - CodeQL reported findings, grouped by the query/finding type actually recorded.
   - Infer reported findings, grouped by the issue/checker type actually recorded.

   This section can present the two analysers separately because their reports and finding taxonomies differ, but keep both under the same outcome umbrella.
   Do not combine their alerts into a single “bug” total or describe unvalidated findings as confirmed defects.

3. **Structural code-quality metrics**
   Report Sokrates measures separately, such as lines of code, unit count, unit size, and conditional complexity, using only metrics that are actually collected and intended for the final analysis.

4. **Matched harness-versus-API comparison**
   Summarize the comparison for models and prompts that can be matched across conditions.
   Organize this section by the same outcome dimensions above: correctness/concurrency-analysis outcomes first, then structural metrics.
   Refer back to the relevant overall tables rather than reproducing every result in full.
   Make clear where the comparison is not like-for-like or where setup differences may confound attribution to the harness.

5. **Prompt-category breakdowns**
   Treat Datastructure, Advanced datastructure, and Novel problem as a stratification within the relevant tables or plots, not as the chapter’s top-level structure.
   This lets a reader compare categories without repeating the full CodeQL, Infer, and Sokrates narrative three times.
   Promote a category to a separate subsection only if the category-level results are a central, pre-specified analysis and there is enough data to support a readable account.

This outline follows the current working direction for three questions: the first combines compilation, functional estimates, and concurrency findings; the second concerns Sokrates structural metrics; and the third compares matched harness and API conditions.
These are working formulations, not a claim that the source thesis questions have been formally revised.
The current Introduction still contains a draft four-question list, including a runtime question, so reconcile the final question set across chapters before fixing the Results headings.
If runtime remains an adopted question, add a separate runtime-results section; otherwise do not add one merely because a runtime measure is mentioned in a draft.

## Trade-offs among the options

**Chapter: Results; section: overall organization.**
A **tool-first** layout (CodeQL, Infer, Sokrates) is easy to navigate when readers want each tool’s output in one place, and it fits the present placeholder headings.
On its own, though, it risks making the RQ-level story hard to follow, and it leaves compilation and the decision-model estimate without a natural place.
Use tools as subheadings only where their distinct output warrants it.

A **prompt-category-first** layout foregrounds differences among the three benchmark task groups.
Its cost is substantial repetition: each category would need the same compilation, decision-model, CodeQL, Infer, and Sokrates account.
It can also overstate the role of categories if the main questions concern overall outcomes and the matched harness/API comparison.
Use categories as a cross-cutting breakdown instead.

A **research-question/outcome-first** layout makes the study’s questions and the distinction between outcome types explicit.
The main drawback is that the harness/API question reuses outcomes already reported earlier.
Avoid duplication by making its section a concise matched comparison that points to the main tables and reports only the comparative summaries needed to answer that question.

## Tables, plots, and denominators

**Chapter: Results; sections: analysis outcomes and Sokrates metrics.**
Prefer a small number of summary tables with consistent grouping (model/client, and optionally prompt category) over a separate table for every tool and subgroup.
Keep detailed finding-level or per-file output in an appendix or supplementary artifact if it would make the main chapter unwieldy.

For compilation, report both the number of compilable outputs and the denominator of generated attempts.
For the decision-model estimate, state the number of outputs scored and present the values as estimates, not verified pass rates.
For each static analyser, distinguish the number of analysed programs from the number of programs with one or more reported findings; where useful, show finding counts separately from the share of analysed programs with findings.
Use each tool’s actual analysis-eligible denominator, and disclose skipped or failed analyses rather than silently treating them as finding-free.
For Sokrates, report metric summaries over the stated set of successfully analysed outputs and make clear whether a mean is first calculated within each file or across files.
These denominator distinctions prevent compile failures and analysis failures from appearing equivalent to successful, finding-free analyses.

## Keep in Results versus Discussion

**Chapter: Results; all sections.**
Use Results for counts, rates, distributions, and neutral descriptions of patterns.
Move explanations for why a model, category, or harness might differ—and claims about practical significance—to Discussion.
Methodology should retain the definitions of metrics, tool configuration, aggregation rules, and failure handling; Results should state only enough to make each displayed result interpretable.

## Immediate change to the current skeleton

**Chapter: Results; sections: `Overview`, `CodeQL`, `Infer`, and `Sokrates`.**
Keep an overview, but use it to establish the analysis coverage and preview the outcome-based organization.
Replace the tool-only top-level sequence with the sections above.
CodeQL and Infer can remain as clearly named subsections within the combined concurrency-analysis section, and Sokrates can remain a separate top-level section for structural metrics.
Add compilation, functional-correctness estimates, and the matched harness/API comparison only to the extent that these are in the final study scope and supported by collected results.
Do not fill placeholders with imagined findings.

