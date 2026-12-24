# Code Quality: Sokrates observations and draft paragraphs

## Suggested opening sentence

Appendix~\ref{app:sokrates-statistics} reports the tabulated numerical summaries for all Sokrates metrics, while the figures below show distributions among compiled programs.

## Scope and evidence

These are review notes for the Code Quality section and its appendix tables. The observations describe Sokrates structural measurements; a larger value is not, by itself, evidence of better or worse code quality.

The appendix tables summarize successful Sokrates program-run measurements with usable metric values across runs 1--3. The refreshed section figures additionally exclude records that did not compile. Their plotted medians, interquartile ranges, and `n` labels therefore need not match the appendix table summaries exactly. The appendix footnotes do not state the figures' compilation filter, so the two views are kept distinct rather than silently reconciled.

The figures show particularly sparse compiled coverage for local models in Advanced Data Structures: Gemma has `n=2` and Qwen has `n=4`. Treat comparisons involving those plotted distributions cautiously.

Source keys used below:

- **CSV:** `Final_generations/visualisation/errors.csv`
- **LOC table:** `thesis/appendix/tables/sokrates_lines_of_code.tex`
- **Unit-size table:** `thesis/appendix/tables/sokrates_mean_unit_size.tex`
- **Complexity table:** `thesis/appendix/tables/sokrates_mean_conditional_complexity.tex`
- **LOC figure:** `Final_generations/visualisation/distributions/sokrates/sokrates_quality_distributions_lines_of_code_avg_runs_1_3.pdf`
- **Unit-size figure:** `Final_generations/visualisation/distributions/sokrates/sokrates_quality_distributions_mean_unit_size_avg_runs_1_3.pdf`
- **Complexity figure:** `Final_generations/visualisation/distributions/sokrates/sokrates_quality_distributions_mean_conditional_complexity_avg_runs_1_3.pdf`

The table observations below use the table's reported mean, median, maximum, and minimum. Figure observations refer to the compiled-only distributions and their `n` labels.

## Lines of code

### Data Structures

1. The appendix table gives Anthropic API Claude Sonnet the largest mean LOC value (185.37), while the compiled-only figure gives Anthropic API Claude Haiku the largest median (179); the table and figure rank these two differently. [LOC table; LOC figure; CSV]
2. The appendix means are higher for API than Harness in all four matched model pairs, with the largest gap for Claude Sonnet (185.37 versus 147.79) and the smallest for GPT-6 Luna (153.40 versus 148.52). [LOC table]
3. Both local means are below every hosted mean in this category: Gemma is 92.28 and Qwen is 62.09, compared with a lowest hosted mean of 147.79. [LOC table]
4. For Anthropic API, Claude Sonnet has a higher mean than Haiku (185.37 versus 175.72), but a lower median (174 versus 179), indicating that the mean and median capture different parts of the distribution. [LOC table]
5. In the compiled-only figure, API medians exceed the corresponding Harness medians for all four matched pairs; the local medians remain below the hosted medians. [LOC figure; CSV]

### Advanced Data Structures

6. OpenAI API GPT-6 Luna has the largest appendix mean (326.67), followed by OpenAI API GPT-6.1 Terra (321.13). [LOC table]
7. Appendix means are higher for API than Harness for each of the four matched pairs, including the two Claude models and both GPT models. [LOC table]
8. The local appendix means are 180.47 for Gemma and 222.07 for Qwen, below the smallest hosted mean (234.30); the figure shows only two and four compiled local observations, respectively. [LOC table; LOC figure; CSV]
9. Anthropic API Claude Sonnet has a table maximum of 591 LOC, well above its mean of 291.83 and median of 273.50, showing a long upper range in the appendix summary. [LOC table]
10. Both OpenAI API means exceed both Anthropic API means in this category: the lower OpenAI mean (321.13) is above the higher Anthropic mean (317.17). [LOC table]

### Novel Problems

11. OpenAI API GPT-6 Luna has the largest appendix mean (268.02), with OpenAI API GPT-6.1 Terra next (257.68). [LOC table]
12. Appendix means are higher for API than Harness in all four matched pairs, although the Claude Haiku difference is small (248.92 versus 247.40). [LOC table]
13. The local appendix means are lower than the hosted means: Gemma is 179.81 and Qwen is 121.52, while the smallest hosted mean is 183.25. [LOC table]
14. The compiled-only figure reverses the close Claude Haiku mean ordering: its Harness median (247.5) is above its API median (229.5), unlike the appendix means. [LOC table; LOC figure; CSV]
15. The appendix maximum for OpenAI API GPT-6 Luna is 491 LOC, while its median is 257; the compiled-only figure shows the median and interquartile range rather than that maximum. [LOC table; LOC figure]

### Cross-category patterns

16. The appendix means follow Advanced Data Structures > Novel Problems > Data Structures for all ten model/client rows; local Qwen, for example, follows 222.07 > 121.52 > 62.09. [LOC table]
17. The largest Advanced-minus-Data-Structures mean difference is for OpenAI API GPT-6 Luna (173.27 LOC), while the smallest is for Harness Claude Sonnet (86.51 LOC). [LOC table]
18. In each category, both local means are below the hosted means; the Advanced Data Structures chart comparison is especially uncertain because its local `n` values are only two and four. [LOC table; LOC figure; CSV]
19. The appendix means show API above Harness for all four matched pairs in all three categories, whereas the compiled-only figure's Novel Problems medians show one exception: Harness Claude Haiku is above its API counterpart. [LOC table; LOC figure; CSV]
20. For local Gemma, the appendix median in Novel Problems (175) is above its Advanced Data Structures median (167.5), but the compiled-only figure's medians put Advanced above Novel; this is a concrete example of why the two populations should not be treated as identical. [LOC table; LOC figure; CSV]

### Draft paragraph

In Data Structures, appendix mean LOC is higher for API than Harness in all four matched model pairs.
Both local models have lower appendix means than the hosted models.
In Advanced Data Structures, appendix mean LOC exceeds the Data Structures value for every client--model row, and OpenAI API GPT-6 Luna has the largest appendix mean in this category.
The compiled-only plot includes just two Gemma and four Qwen programs here.
In Novel Problems, the appendix means again place API above Harness for every matched pair, but the compiled-only medians place Harness Claude Haiku above its API counterpart.
Across categories, appendix means and plotted medians both descend from Advanced Data Structures to Novel Problems to Data Structures for every client--model row.
The appendix tables include successful Sokrates measurements with usable metric values and do not state a compilation filter, so their summaries and the compiled-only figures describe different populations.
LOC describes program size; a higher or lower value alone does not establish code quality.

## Mean unit size

### Data Structures

1. Harness Claude Sonnet has an appendix mean of 14.08 LOC per unit but a median of 9.54 and maximum of 136; its compiled-only figure median is 9.43, so the mean is strongly affected by the upper tail and the figure uses a different population. [Unit-size table; Unit-size figure; CSV]
2. The local appendix means differ: Gemma is 10.73 LOC per unit and Qwen is 8.47; the compiled-only figure likewise places Gemma's median above Qwen's. [Unit-size table; Unit-size figure; CSV]
3. Harness means exceed API means in three of the four matched pairs; the Terra means are effectively tied, with API at 10.18 and Harness at 10.17. [Unit-size table]
4. In the compiled-only figure, the local Gemma median is the highest plotted median in this category, while Qwen has the lowest. [Unit-size figure; CSV]
5. OpenAI API GPT-6 Luna has a table maximum of 21.25 LOC per unit, while the compiled-only figure shows its central range (Q1 8.22, Q3 12.15) rather than the maximum. [Unit-size table; Unit-size figure; CSV]

### Advanced Data Structures

6. OpenAI API GPT-6 Luna has the largest appendix mean unit size (12.95 LOC), while Local Gemma has the smallest (7.96). [Unit-size table]
7. API means exceed Harness means in three matched pairs; Claude Haiku is the exception, with Harness slightly higher (11.73 versus 11.66). [Unit-size table]
8. The appendix means for local Qwen and Gemma are 9.96 and 7.96, respectively, but their figure sample sizes are only four and two compiled observations. [Unit-size table; Unit-size figure; CSV]
9. OpenAI API GPT-6.1 Terra has a mean of 12.42 and a median of 11.53; the figure's compiled-only median is 11.53 as well, while the table also reports a maximum of 19.43. [Unit-size table; Unit-size figure; CSV]
10. The compiled-only figure's local distributions are based on much smaller samples than the hosted-model distributions, so their apparent IQR widths should not be read as equally stable estimates. [Unit-size figure; CSV]

### Novel Problems

11. Harness Claude Sonnet has the largest appendix mean (14.23), but its median is 11.74 and its maximum is 112; the compiled-only figure median is 11.73, illustrating the influence of an extreme table maximum on the mean. [Unit-size table; Unit-size figure; CSV]
12. Local Gemma's appendix mean (12.92) is close to OpenAI API GPT-6.1 Terra (12.88); the compiled-only medians are also close, at 12.66 and 12.79. [Unit-size table; Unit-size figure; CSV]
13. Local Qwen's appendix mean is 10.32, slightly above Harness Claude Haiku at 10.17, while the figure shows the Qwen median below the Harness median. [Unit-size table; Unit-size figure; CSV]
14. Harness means exceed API means in three of the four matched pairs; Claude Haiku is the exception, with API slightly higher (10.47 versus 10.17). [Unit-size table]
15. Local Gemma has a wider plotted interquartile range than local Qwen in this category, while both samples are much smaller than the hosted-model samples (`n=10` and `n=12`). [Unit-size figure; CSV]

### Cross-category patterns

16. Every appendix mean in Novel Problems exceeds the corresponding Data Structures mean. [Unit-size table]
17. Advanced Data Structures exceeds Data Structures for eight of ten appendix means; Harness Claude Sonnet and Local Gemma are the exceptions. [Unit-size table]
18. Novel Problems has the highest appendix mean for six model/client rows, while Advanced Data Structures is highest for the other four. [Unit-size table]
19. Mean API-versus-Harness direction varies by category: Harness is higher in three Data Structures pairs, API in three Advanced Data Structures pairs, and Harness in three Novel Problems pairs. [Unit-size table]
20. The compiled-only figures place Novel Problems above Data Structures for every row and have Novel Problems as the highest median category for nine of ten rows; this differs from the appendix mean pattern, which splits its category maxima six-to-four. [Unit-size table; Unit-size figure; CSV]

### Draft paragraph

In Data Structures, Harness Claude Sonnet's appendix mean unit size is well above its median, while its compiled-only median is close to those of the other hosted models.
In Advanced Data Structures, OpenAI API GPT-6 Luna has the largest appendix mean unit size.
The compiled-only local-model distributions here include only two Gemma and four Qwen programs.
In Novel Problems, Harness Claude Sonnet has a high appendix mean and a much larger maximum, while Local Gemma and OpenAI API GPT-6.1 Terra have similar plotted medians.
Across categories, every appendix mean is higher for Novel Problems than for Data Structures, but the category with the largest mean varies by client--model row.
The appendix summaries include successful Sokrates measurements with usable values but state no compilation filter, unlike the compiled-only figures.
Mean unit size describes average unit length; its value alone does not establish code quality.

## Mean conditional complexity

### Data Structures

1. Harness Claude Sonnet has the highest appendix mean (3.17), but its table median is 2.46 and its maximum is 19; the compiled-only figure median is 2.42. [Complexity table; Complexity figure; CSV]
2. Harness means exceed API means in all four matched pairs in this category, although the size of the difference varies across models. [Complexity table]
3. Local Qwen has the lowest appendix mean (2.22) and median (1.94); Local Gemma's mean and median are higher at 2.72 and 2.31. [Complexity table]
4. Anthropic API Claude Sonnet's mean (2.88) and median (2.83) are close, unlike Harness Claude Sonnet's mean/median gap, suggesting less influence from an extreme upper value in the API row. [Complexity table]
5. The compiled-only figure shows Harness above API on median for three matched pairs, with Claude Sonnet as the exception. [Complexity figure; CSV]

### Advanced Data Structures

6. Harness Claude Sonnet has the largest appendix mean (3.51), followed by OpenAI API GPT-6 Luna (3.38); their compiled-only medians are 3.33 and 3.07. [Complexity table; Complexity figure; CSV]
7. Local Qwen's appendix mean (3.27) is higher than Local Gemma's (2.52), but the figure covers only four and two compiled observations, respectively. [Complexity table; Complexity figure; CSV]
8. The Claude API/Harness comparisons have higher Harness means, while both GPT comparisons have higher API means. [Complexity table]
9. OpenAI API GPT-6 Luna has a larger table maximum than GPT-6.1 Terra (6.67 versus 4.64), although their means are close (3.38 versus 3.19). [Complexity table]
10. Advanced Data Structures has a higher appendix mean than Data Structures for nine of ten rows; Local Gemma is the exception. [Complexity table]

### Novel Problems

11. Harness Claude Sonnet has the largest appendix mean (4.28) and maximum (26), while its median is 4.03; the compiled-only figure median is lower at 3.70. [Complexity table; Complexity figure; CSV]
12. Local Gemma is also among the largest values in this category: its appendix mean is 4.03 and median 3.77, and the compiled-only figure median is 3.88 (`n=10`). [Complexity table; Complexity figure; CSV]
13. Harness GPT-6.1 Terra's mean (3.67) is higher than OpenAI API GPT-6.1 Terra's (3.34); the same direction appears for GPT-6 Luna, but only slightly. [Complexity table]
14. Harness means exceed API means in three of four matched pairs; Claude Haiku is the exception. [Complexity table]
15. The appendix maxima for Harness Claude Sonnet, Local Gemma, and Local Qwen are substantially above their medians, while the figure emphasizes compiled-only medians and IQRs instead of maxima. [Complexity table; Complexity figure; CSV]

### Cross-category patterns

16. Every model/client row has a higher appendix mean in Novel Problems than in Data Structures. [Complexity table]
17. Advanced Data Structures exceeds Data Structures in nine of ten appendix means; Local Gemma is the exception. [Complexity table]
18. Novel Problems has the highest appendix mean for six rows, while Advanced Data Structures is highest for four. [Complexity table]
19. API-versus-Harness mean direction changes across categories: Harness is higher for all matched pairs in Data Structures, the GPT API rows are higher in Advanced Data Structures, and Harness is higher in three Novel Problems pairs. [Complexity table]
20. The compiled-only figure gives Advanced Data Structures the highest median for six model/client rows and Novel Problems the highest for four; the appendix means reverse this split, favoring Novel Problems in six rows. [Complexity table; Complexity figure; CSV]

### Draft paragraph

In Data Structures, Harness Claude Sonnet has the largest appendix mean conditional complexity and Local Qwen the smallest.
The Harness Claude Sonnet mean is also notably above its median.
In Advanced Data Structures, Harness Claude Sonnet and OpenAI API GPT-6 Luna have the highest appendix means.
The compiled-only local-model distributions here include only two Gemma and four Qwen programs.
In Novel Problems, Harness Claude Sonnet and Local Gemma have among the largest appendix means and plotted medians, while appendix maxima exceed medians substantially for several rows.
Across categories, every appendix mean is higher for Novel Problems than for Data Structures, but the category with the highest mean varies between Novel Problems and Advanced Data Structures across client--model rows.
The appendix summaries include successful Sokrates measurements with usable values but state no compilation filter, unlike the compiled-only figures.
Mean conditional complexity describes program structure; a higher or lower value alone does not establish code quality.
