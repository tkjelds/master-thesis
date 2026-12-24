# Sokrates Code Quality Results: Review Draft

This draft is based on the current Code Quality section in `thesis/chapters/results.tex`.
It keeps Sokrates measurements separate from static-analysis findings and treats size and complexity as descriptive structural measures, not direct quality scores.

## Draft prose

Appendix~\ref{app:sokrates-statistics} lists the mean, median, minimum, and maximum for each metric, category, and client--model pair.
The figures show the median and interquartile range for compiled programs with successful Sokrates measurements from runs 1--3.
Each dot marks the median, and the whiskers span the middle half of the observations, from the 25th to the 75th percentile.
API and Harness versions of each model appear next to one another, followed by the local models.
The appendix tables summarize successful Sokrates measurements with usable metric values; their footnotes do not state a compilation filter, so the table and figure populations may differ.

### Lines of code

In Data Structures, appendix mean LOC is higher for API than Harness in all four matched model pairs, while both local models have lower means than the hosted models.
In Advanced Data Structures, mean LOC is higher than in Data Structures for every client--model row, and OpenAI API GPT-6 Luna has the largest appendix mean.
The compiled-only plot includes only two Gemma and four Qwen programs in this category.
In Novel Problems, appendix means again place API above Harness for all matched models, but the compiled-only medians reverse the Claude Haiku ordering.
Across categories, appendix means and plotted medians both descend from Advanced Data Structures to Novel Problems to Data Structures for every client--model row.

### Mean unit size

In Data Structures, appendix mean unit size is higher for Harness than API in three of the four matched model pairs.
Harness Claude Sonnet has the largest appendix mean, while Local Gemma has the highest median in the compiled-only figure.
The Harness Claude Sonnet mean is well above its median and accompanies a much larger maximum.
In Advanced Data Structures, API means exceed Harness means in three of the four matched pairs, and OpenAI API GPT-6 Luna has the largest appendix mean.
The compiled-only local samples in this category include only two Gemma and four Qwen programs.
In Novel Problems, Harness means exceed API means in three of the four matched pairs, with Claude Haiku the exception; Harness Claude Sonnet has the largest appendix mean.
Across categories, every appendix mean for Novel Problems exceeds its Data Structures counterpart, but the category with the largest mean varies by client--model pair.
Compiled-only medians are highest in Novel Problems for most client--model pairs.
Appendix means summarize successful Sokrates measurements with usable values, and the table footnotes do not specify a compilation filter; the figures show only compiled programs.

### Mean conditional complexity

In Data Structures, Harness Claude Sonnet has the largest appendix mean conditional complexity, while Local Qwen has the smallest.
The Harness Claude Sonnet mean is also above its median.
In Advanced Data Structures, appendix means are higher for Harness than API for both Claude models, while API means are higher for both GPT models.
Harness Claude Sonnet has the largest appendix mean in this category, followed by OpenAI API GPT-6 Luna.
The compiled-only local samples here include only two Gemma and four Qwen programs.
In Novel Problems, Harness Claude Sonnet has the largest appendix mean, while Local Gemma has the highest median in the compiled-only figure.
Across categories, every appendix mean for Novel Problems exceeds its Data Structures counterpart.
Novel Problems or Advanced Data Structures has the largest appendix mean depending on the client--model pair, while compiled-only medians more often peak in Advanced Data Structures.
Appendix means summarize successful Sokrates measurements with usable values, and the table footnotes do not specify a compilation filter; the figures show only compiled programs.

## Five additional observations to consider

These are ranked by how much they add beyond the current prose, and can be included selectively.

1. **Lines of code, Advanced Data Structures — consistent API/Harness ordering.**
   Suggested point: “In Advanced Data Structures, API mean LOC also exceeds Harness mean LOC for all four matched models.”
   This adds a client comparison not stated in the current paragraph; the compiled-only medians show the same ordering.
   Evidence: `thesis/appendix/tables/sokrates_lines_of_code.tex`; `Final_generations/visualisation/distributions/sokrates/sokrates_quality_distributions_lines_of_code_avg_runs_1_3.pdf`; `Final_generations/visualisation/errors.csv`.

2. **Mean unit size — the API/Harness ordering changes by category.**
   Suggested point: “Harness mean unit size is higher in three of four matched pairs in Data Structures and Novel Problems, whereas API mean unit size is higher in three of four pairs in Advanced Data Structures.”
   The exceptions are close in the latter two comparisons: API is slightly higher for GPT-6.1 Terra in Data Structures, Harness is slightly higher for Claude Haiku in Advanced Data Structures, and API is higher for Claude Haiku in Novel Problems.
   Evidence: `thesis/appendix/tables/sokrates_mean_unit_size.tex`; `Final_generations/visualisation/errors.csv`.

3. **Mean unit size, Data Structures — the table and figure have different leaders.**
   Suggested point: “Harness Claude Sonnet has the largest appendix mean unit size, but Local Gemma has the highest compiled-only median.”
   The appendix mean for Harness Claude Sonnet is far above its median and accompanies an unusually large maximum; the comparison should make clear that the table and figure cover different populations.
   Evidence: `thesis/appendix/tables/sokrates_mean_unit_size.tex`; `Final_generations/visualisation/distributions/sokrates/sokrates_quality_distributions_mean_unit_size_avg_runs_1_3.pdf`; `Final_generations/visualisation/errors.csv`.

4. **Mean conditional complexity, Advanced Data Structures — matched client ordering differs by model family.**
   Suggested point: “Appendix means are higher for Harness than API for both Claude models, while API means are higher for both GPT models.”
   This adds a paired comparison to the current category-level leaders without attributing the differences causally to the client.
   Evidence: `thesis/appendix/tables/sokrates_mean_conditional_complexity.tex`; `Final_generations/visualisation/errors.csv`.

5. **Mean conditional complexity, Novel Problems — the leading model differs between table and figure.**
   Suggested point: “Harness Claude Sonnet has the highest appendix mean conditional complexity, while Local Gemma has the highest compiled-only median.”
   This makes the table/figure distinction more specific than the current statement that both are among the largest values.
   Evidence: `thesis/appendix/tables/sokrates_mean_conditional_complexity.tex`; `Final_generations/visualisation/distributions/sokrates/sokrates_quality_distributions_mean_conditional_complexity_avg_runs_1_3.pdf`; `Final_generations/visualisation/errors.csv`.

