# Feedback: Results and Discussion boundary

## Results chapter — “Association between Code Quality and Reported Concurrency Findings” and “Harness versus API Comparison”

Keep both sections in Results if they report empirical comparisons from the study. The association section reports whether measured Sokrates metrics differ across programs with and without CodeQL or Infer findings. The harness/API section reports observed differences for comparable models, prompts, and runs. These are findings, even when they involve relationships or group comparisons.

Results should not be limited to tables. Add brief, neutral prose that states the main observed pattern, the relevant sample size and denominator, and points the reader to the table or figure. For example, once the data are available: “Among the matched programs, the median [metric] was [value] for programs with a reported [analyser] finding and [value] for programs without one.” For the harness comparison: “For the matched [model/prompt] runs, [outcome] was [higher/lower/similar] in the harness condition than in the API condition.” These are templates, not claims about the study’s results.

Keep the outcome groups distinct: compilation and reported CodeQL/Infer findings are correctness or concurrency-analysis outcomes, while Sokrates measures are structural code-quality metrics. Do not combine tool findings into a total of confirmed bugs unless they have been manually validated. Describe associations as associations, not causes; likewise, do not attribute harness/API differences to the harness alone when setup differences may confound the comparison.

## Discussion chapter — interpretation of the two comparisons

Use Discussion to explain what the reported patterns may mean, how they answer the relevant research questions, how they compare with prior work, and what implications follow. For the association, discuss plausible interpretations and limits without treating a metric as proof of better code or a cause of findings. For harness versus API, consider whether observed differences are meaningful and how model, prompt, or run-setup differences limit attribution. Do not repeat the Results tables; refer back to them.

Move a heading or content to Discussion only if it becomes conceptual interpretation rather than reporting a measured comparison. With the current outline, retaining both empirical sections in Results and interpreting them in Discussion is the clearest division.
