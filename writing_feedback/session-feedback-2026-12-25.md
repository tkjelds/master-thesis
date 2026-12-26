# Feedback: Lines of code in Code Quality results

**Chapter/section:** Results, `thesis/chapters/results.tex`, Code Quality / LOC subsection.

## Main recommendations

- Fix the stated population before adding interpretation. The subsection says Sokrates is used on compilable files and describes the figures as compiled-only, but the appendix LOC table includes successful Sokrates measurements from some records with `compilation_status=failed`. In `Final_generations/visualisation/errors.csv`, all 300 advanced-data-structure, 535 data-structure, and 599 novel-problem rows have successful LOC measurements, while only 237, 500, and 477 of those rows, respectively, compiled.
- The mismatch is visible in one matched example: for Anthropic API Claude Haiku 5.5 on Advanced Data Structures, `thesis/appendix/tables/sokrates_lines_of_code.tex` reports a mean of 317.17 across 30 measurements; the figure in `Final_generations/visualisation/distributions/sokrates/sokrates_quality_distributions_lines_of_code_avg_runs_1_3_advanced_datastructures.png` labels the compiled-only group `n=28`. The two non-compiling records have LOC values in `errors.csv`; excluding them gives a mean of 322.86. Therefore either recompute the appendix table on the compiled-only scope, or explicitly distinguish the compiled-only figures from the all-successful-Sokrates-measurements table. Clarify the table caption/footnote and the Results introduction accordingly. If the table retains all measured programs, explain the extraction/aggregation scope in Methodology as well.
- As a neutral RQ.2 observation, the appendix means show the same category ordering for every client--model pair: Advanced Data Structures, then Novel Problems, then Data Structures. You could state this compactly after the figure description, while noting that the observed LOC differences describe program size in these task categories, not code-quality rankings.
- The current paragraph's API-versus-Harness comparison is a useful descriptive observation, but keep it explicitly about LOC and matched model pairs; it is not evidence that the harness caused the difference. For the statement about narrower local-model IQRs, mention the smaller local sample sizes shown in the plots, especially `n=2` and `n=4` in Advanced Data Structures, and avoid treating the apparent spread as a robust general difference.
- Keep Results descriptive. If you want to suggest that category differences may reflect different task requirements or implementation volume, reserve that explanation and its implications for Discussion. LOC is a structural size measure, not a quality score or direct indicator of concurrency safety.

## Possible Results prose

Use these only after making the figure/table populations explicit and consistent in the surrounding text:

```latex
Across client--model pairs, mean LOC was highest for Advanced Data Structures, followed by Novel Problems and Data Structures.
These values describe the size of the generated programs and should not be interpreted as a ranking of code quality.
In Data Structures, API mean LOC exceeded Harness mean LOC for all four matched model pairs.
The plots also show narrower LOC distributions for the local models, although their sample sizes are smaller, particularly for Advanced Data Structures.
```

The second sentence is a useful guardrail for Results; any explanation of why LOC varies by category belongs in Discussion. If the table remains all-measured while the plots remain compiled-only, add a concise sentence stating that distinction rather than implying a shared population.

## Evidence checked

- `Final_generations/visualisation/errors.csv` (category-level counts, compilation statuses, LOC values, and the 30 Anthropic API Claude Haiku 5.5 Advanced Data Structures records).
- `Final_generations/visualisation/distributions/sokrates/sokrates_quality_distributions_lines_of_code_avg_runs_1_3.png` and its category-specific panels (compiled-only distribution labels and sample sizes).
- `thesis/appendix/tables/sokrates_lines_of_code.tex` (per-client/model/category summary means and stated summary scope).

---

# Review: introductory paragraph on code quality and reported concurrency findings

**Chapter and section:** Discussion, “Relationship between Code Quality and Reported Concurrency errors.” This paragraph is appropriately placed as a short frame for the section’s interpretation of metric/findings patterns and its comparison with Java concurrency-library implementations.

- **Clarity:** The paragraph announces two related but distinct aims: examining an association between Sokrates metrics and reported findings, then comparing selected generated data structures with library counterparts. The second aim is hard to parse in the current fragment (“Then, investigating…”); make the two aims parallel, complete statements.
- **Academic tone:** “This section seeks to investigate” is wordy and focuses on the act of investigation rather than the interpretive question. Prefer a direct formulation such as “This section examines whether…” Avoid promising a “clear” relationship in advance.
- **Scope and placement:** The framing belongs in Discussion, but “computed Sokrates metrics” sounds like method description. Keep the opening focused on what the observed relationship and comparison mean; leave metric computation and sample-selection procedure to Methodology, with only a brief reference if needed.
- **Terminology and accuracy:** Use “reported concurrency findings” rather than “concurrency errors,” since CodeQL and Infer findings have not necessarily been manually validated as bugs. Avoid calling selected outputs “error-free”; “with no counted findings” is more precise and does not imply confirmed correctness. The standard Java package is `java.util.concurrent`, not `Java.Util.Concurrent`.
- **Specific improvement:** State the first aim as examining whether Sokrates structural metrics are associated with the number of findings reported by CodeQL and Infer, then state the comparison with corresponding `java.util.concurrent` implementations in a complete second sentence. This keeps structural metrics distinct from reported findings and clarifies the transition to the comparison.

---

# Shorter title options for the code-quality/findings discussion

**Chapter and section:** Discussion, “Relationship between Code Quality and Reported Concurrency Findings.”

The section has two aims: interpreting plots of Sokrates structural metrics against reported concurrency findings, and comparing selected generated data structures with corresponding OpenJDK `java.util.concurrent` implementations.

Possible shorter titles:

1. **Structural Metrics, Concurrency Findings, and OpenJDK Comparisons**
2. **Structural Metrics and Reported Concurrency Findings**
3. **Sokrates Metrics and Concurrency Findings**
4. **Generated Data Structures and OpenJDK Comparisons**
5. **Structural Metrics and Java Concurrency Implementations**

**Recommendation:** **Structural Metrics, Concurrency Findings, and OpenJDK Comparisons.** It signals both aims while keeping Sokrates measurements distinct from reported findings; “reported” can be retained in the section’s opening sentence to avoid implying validated bugs.
