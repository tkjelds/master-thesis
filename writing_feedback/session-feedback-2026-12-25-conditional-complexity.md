# Results — Code Quality: mean conditional complexity

## Feedback

The current text contains useful observations but repeats the category comparison, relies on disputed IQR claims, and emphasizes individual maxima.
Structure the replacement around the cross-category pattern, give a compact comparison of the plotted mean ranges, and note the small compiled-only local samples in Advanced Data Structures.
Keep the passage descriptive: conditional complexity is a structural metric, not direct evidence of code quality or errors.

Evidence checked: the compiled-only distributions in `Final_generations/visualisation/distributions/sokrates/sokrates_quality_distributions_mean_conditional_complexity_avg_runs_1_3_{datastructures,advanced_datastructures,novel_problems}.png`; the corresponding summary in `thesis/appendix/tables/sokrates_mean_conditional_complexity.tex`; and `Final_generations/visualisation/errors.csv`, using rows with successful compilation, zero compilation errors, successful Sokrates analysis, and runs 1--3.
The table caption and footnote confirm the compiled-program population and exclusion of missing metric values.
The Advanced Data Structures figure labels the compiled local samples as \(n=2\) for Gemma and \(n=4\) for Qwen.

## Proposed replacement prose

Figure~\ref{fig:sokrates-mean-conditional-complexity} compares mean conditional complexity (CC) across the three problem categories.
For every client--model pair, mean CC is higher in both Advanced Data Structures and Novel Problems than in Data Structures.
The relative ordering of Advanced Data Structures and Novel Problems varies by pair.

The plotted means range from 2.10 to 2.88 in Data Structures, from 2.96 to 3.52 in Advanced Data Structures, and from 2.66 to 3.88 in Novel Problems.
The Advanced Data Structures distributions for Local Gemma 4 E4B and Local Qwen2.5-Coder 7B Instruct are based on only two and four compiled programs, respectively, so these local-model summaries have smaller samples than the other pairs.
