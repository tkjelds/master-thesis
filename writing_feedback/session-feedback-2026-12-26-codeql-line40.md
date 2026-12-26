# Feedback: Discussion CodeQL comparison paragraph

## Feedback

- **Discussion fit:** Comparing the thesis findings with Jåtten et al. belongs in this section. Keep the corpus-size distinction explicit: the paper reports 3,632,865 Java classes across the top 1,000 repositories, while its alerts came from 1,992 `@ThreadSafe`-annotated classes in 71 repositories.
- **Clarify the benchmark denominator:** The 1,214 figure is compiled generated-program instances with completed CodeQL analyses summed across runs 1–3. Calling these simply “files” can imply 1,214 unique files, rather than repeated program instances across runs.
- **Fix the incomplete sentence:** “This benchmark, completed the CodeQL analysis on 1,214 files ...” is ungrammatical. Make “CodeQL” the subject and explicitly label 5,705 as findings summed across runs 1–3.
- **Temper the similarity claim:** The category ranking is shared, but the distributions are not identical. The shares are 77.6% vs. 82.4% for insufficient-synchronization/not-thread-safe findings, 21.8% vs. 14.4% for safe publication, and 0.6% vs. 3.2% for escaping. “Same ordering, but different shares” is more precise than “similar distribution.”
- **Keep interpretation qualified:** The proposed training-data explanation is plausible but not demonstrated by this comparison. The different populations—annotated classes in existing repositories versus generated benchmark programs—also mean the distributions should not be read as evidence of similar defect prevalence.
- **Make the validation caveat precise:** Jåtten et al. manually inspected 1,024 of 3,893 alerts and found 110 false positives in that inspected subset. This is not an overall false-positive rate; the thesis findings have not been manually validated.

## Other directions to develop

- Briefly compare each category’s share and point out which category contributes most to the difference.
- Explain that query categories and target populations are not perfectly equivalent, so the comparison is descriptive rather than a like-for-like estimate of defect prevalence.
- Discuss whether the safe-publication share could be affected by the benchmark’s task designs or generated-class structure, while clearly presenting this as a hypothesis.
- If supported by a separate analysis, compare category distributions by model or client; avoid implying that all model/harness combinations resemble the study equally.
- End with the implication that the comparison motivates manual validation or follow-up analysis, rather than establishing that generated code reproduces defects from human-written projects.

## Evidence checked

- Jåtten et al., *Scalable Thread-Safety Analysis of Java Classes with CodeQL*, arXiv:2509.02022.
- `Final_generations/visualisation/errors.csv`: summed across runs 1–3, 1,214 compiled instances completed CodeQL analysis; findings total 5,705, comprising 4,425 not-thread-safe, 1,246 safe-publication, and 34 escaping findings.
- `Final_generations/visualisation/error_counts_avg_runs_1_3.csv`: fine-grained count aggregation used for the plotted distribution.
