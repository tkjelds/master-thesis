# Feedback on “LLM Benchmarking” in `thesis/chapters/related_works.tex`

This file is included by `thesis/main.tex` as the Related Works chapter.
The general benchmarking overview belongs here insofar as it reviews prior evaluation practices and motivates the gap this thesis addresses.
At present, however, the subsection reads partly as general background and partly as an unfinished outline.
Keep the emphasis on what prior work has evaluated, what its methods can and cannot establish, and how that motivates the present study.

## Highest-priority revisions

1. **Replace the remaining outline and draft notes with a coherent review.**
   The prose already introduces benchmark purpose, pass@k, contamination, saturation, and LLM judges, but the following itemize repeats several of those topics as reminders.
   Remove or convert the first list into finished prose; do not retain “Intro to benchmarking,” “Important concepts,” or “Traininng on benchmarks” as thesis content.
   The sentences “Briefly about benchmarking,” “Talk about only a single case,” and “Other benchmarks have been focusing…” are also notes rather than reader-facing prose.
   The later static-analysis and software-quality lists are likewise placeholders; develop them in their own sections, or remove empty headings and lists if they are no longer in scope.

2. **Make the transition from general benchmarking to software-engineering benchmarks explicit.**
   The opening promises a general survey followed by ConCur, ClassEval, and ClassEval-Pro, but the current prose never makes that transition before returning to outline notes.
   Keep this general subsection concise, then move from broad evaluation concerns to code-generation benchmarks grouped by the kind of task they test.
   For the coding-benchmark outline, the “Focus of different aspects of software” item is a useful organizing principle: distinguish, for example, function/program generation, class-level generation, repository or issue-level tasks, and repair/debugging or code-understanding tasks.
   Use a small number of representative studies to show how task scope and evaluation method differ, rather than producing an unstructured catalogue of “popular” benchmarks.
   Then narrow to the Java/class-level and concurrency work most relevant to this thesis, explaining what each benchmark measures and what it leaves unmeasured.
   The most important missing synthesis is an explicit gap: functional tests and general code quality do not directly measure concurrency-related static-analysis findings, and the harness/API comparison is a separate dimension of evaluation.

3. **Connect the literature to the working research questions without turning this section into methodology.**
   Prior concurrency-generation work such as ConCur is most directly relevant to RQ.1, while class- and code-generation benchmarks establish the task-granularity context.
   Relate work on code metrics and quality to RQ.2, but distinguish structural Sokrates measures from correctness outcomes.
   For RQ.3, the current section needs prior work that treats the harness or scaffold as a variable, and a synthesis of whether model and harness effects have been compared under like-for-like conditions.
   Avoid suggesting that a benchmark’s reported pass@k or quality metric is directly comparable to this study’s functional-correctness estimate, CodeQL/Infer findings, or Sokrates metrics unless the task, setup, and outcome are genuinely aligned.
   The detailed prompts, tools, run counts, aggregation, and LLM-based correctness procedure belong in Methodology, not here.

## Claim and citation checks

- **Ni et al. survey:** The arXiv record confirms the review covers 283 benchmarks and groups them into general-capability, domain-specific, and target-specific categories.
  The draft’s summary of those categories is broadly consistent with the abstract.
  “The authors point towards software engineering as to be the discipline most intertwined with llm benchmarking, with it having the largest collection of benchmarks” is grammatically unclear and should be checked against the survey’s actual comparison before retaining the “largest collection” claim.
  State the domain and comparison precisely, or omit the ranking if the paper does not explicitly establish it.
- **pass@k:** The plain-language explanation is directionally right, but calling it simply “the probability” can blur the distinction between the underlying probability of success and the finite-sample pass@k estimator.
  Explain that it concerns whether at least one of \(k\) sampled solutions passes the task’s evaluation, and cite the code-generation source that defines or operationalizes the estimator (for example, Chen et al.’s HumanEval paper) as well as the survey if you are summarizing the survey.
  Make clear that pass@k requires an explicit pass criterion, commonly executable tests, and is not interchangeable with an LLM-based estimate of functional correctness.
- **Contamination:** The general definition is reasonable, but “benchmark tasks or their solutions appear in a model’s training data” is a simplified description of a difficult-to-observe condition.
  Phrase it as possible overlap between benchmark material and training data, which can inflate measured performance, and cite the source directly at that claim.
  Avoid implying that contamination is known merely because benchmark content is publicly available.
- **Akhtar et al. on saturation:** The paper’s abstract confirms an analysis of 60 benchmarks, that nearly half exhibit saturation, and that saturation rates increase with benchmark age.
  It defines saturation in terms of reduced ability to distinguish top-performing models, not merely reaching a maximum score.
  Revise the current “scores … reach the maximum score” definition so it does not misstate the paper’s operational concept.
  The paper reports resilience associated with expert curation rather than public test data; “benchmarks built with specialized knowledge tasks stayed resilient longer” does not accurately summarize that finding and should be corrected or removed.
  The paper is published at ICML 2026 according to its arXiv record; the bibliography currently labels it only as an arXiv preprint, so update the reference metadata when appropriate.
- **LLM-as-judge and Zheng et al.:** The paper identifies position, verbosity, and self-enhancement biases.
  The draft’s examples are broadly related, but “length of an answer” is more precise as verbosity bias, and “favouring outputs from its own model family” should be presented as self-enhancement or self-preference bias rather than as an unqualified universal tendency.
  Attribute these as risks studied by Zheng et al., not as biases present in every judge or evaluation.
- **Verga et al.:** The paper’s abstract and methods support a panel of evaluators from different model families and report comparisons over three settings and six datasets.
  The three-judge example in the paper uses Command R, Haiku, and GPT-3.5; identify this as their experimental instantiation rather than a universal requirement.
  “Agreed more strongly with human judgements than a single GPT-4 judge” is broadly consistent, but specify that this was found in their tested settings.
  The cost finding is “over seven times less expensive,” not merely “roughly seven times less.”
  Their evidence comes from QA and chatbot-evaluation tasks; it does not by itself establish that a panel is reliable for judging concurrent Java code.
- **Dell’Acqua et al.:** The cited work is identified by the bibliography as the 2023 SSRN paper with DOI `10.2139/ssrn.4573321`.
  I could not retrieve the SSRN page during this review, so I could not independently verify the detailed claim about 758 consultants or the description of the specific within-/outside-frontier task results.
  Check those details against the paper before retaining them, and avoid saying the study proves that performance on one task is generally a poor guide to another unless that interpretation is carefully qualified.

## Flow, scope, and chapter fit

- The first paragraph’s “This section seeks to give the reader…” describes the chapter’s intentions rather than making a substantive opening claim.
  Replace it with a short synthesis that establishes why evaluation design matters, then preview how the review narrows from general benchmark limitations to coding benchmarks, concurrency work, and the research gap.
- The sentence “It then moves on to give an in-depth view…” begins with an awkward transition, and “Following that, is a section…” is ungrammatical.
  A simple ordered roadmap would be clearer, but ensure it matches the actual sections that follow.
- The opening definition of benchmarking and claims that benchmarks are the “main tool” for tracking progress are broad.
  Cite an appropriate source and qualify the claim; benchmarks are important evaluation instruments, but they are not the only evidence used to characterize a model.
- The benchmark/model-or-model-harness definition risks making the general definition sound like this thesis’s setup.
  Keep the general concept distinct from this study’s specific comparison, which belongs in Methodology.
- The explanation of the “jagged technological frontier” is relevant motivation, but the paragraph is long relative to the thesis’s narrow code/concurrency focus.
  Condense it to the point needed to motivate task-specific evaluation, and verify the 758-participant and task-result details against the source before keeping them.
- The heading “LLM Benchmarking” is suitable for the overview, but “Coding benchmarks” should become a developed subsection with prior studies and a synthesis, not merely a list of intended topics.
  “Static analysis tools for concurrency analysis” is also appropriately placed in Related Works when it reviews prior studies; general definitions of the tools and what their outputs mean belong in Background, while this thesis’s configurations belong in Methodology.
- The “Software quality analysis” heading currently has only a comment indicating uncertainty.
  If prior research on structural code-quality metrics is relevant to RQ.2, review that work and identify the gap; the definitions of LOC, units, and McCabe complexity belong in Background, and the extracted Sokrates statistics belong in Methodology.

## Spelling, grammar, and LaTeX conventions

- Change “This is done, in part to analyze…” to remove the unnecessary comma after “done” and tighten the sentence.
- Change “The authors point towards software engineering as to be the discipline…” to a grammatical, evidence-specific sentence; use “LLM” consistently rather than lowercase “llm.”
- Change “as data contamination, among other” to “including data contamination” (or equivalent).
- Correct “Traininng” to “Training,” “ie.” to “i.e.,” and “pass rate ie. pass @3” to “pass@k” or “pass@3,” as appropriate.
- Avoid the loose use of “pass rate” as a synonym for pass@k; define the exact metric and notation once.
- Use consistent spelling for “judgments/judgements” and “memorisation/memorization” throughout the thesis.
- The existing prose generally places one sentence per source line, but several itemize entries contain multiple sentences or sentence fragments on a single line.
  When converting them to prose, put each sentence on its own source line and preserve paragraph breaks without inserting `\\`.
- The existing citation forms `et al.~\cite{...}` and `~\cite{...}` correctly use a non-breaking space.
  Preserve that convention for every new citation, including citations placed at the end of sentences.

## Sources checked

- Ni et al., “A Survey on Large Language Model Benchmarks,” arXiv:2508.15361: https://arxiv.org/abs/2508.15361
- Akhtar et al., “When AI Benchmarks Plateau: A Systematic Study of Benchmark Saturation,” ICML 2026, arXiv:2602.16763: https://arxiv.org/abs/2602.16763
- Zheng et al., “Judging LLM-as-a-Judge with MT-Bench and Chatbot Arena,” NeurIPS 2023, arXiv:2306.05685: https://arxiv.org/abs/2306.05685
- Verga et al., “Replacing Judges with Juries: Evaluating LLM Generations with a Panel of Diverse Models,” arXiv:2404.18796: https://arxiv.org/abs/2404.18796
- Chen et al., “Evaluating Large Language Models Trained on Code,” arXiv:2107.03374: https://arxiv.org/abs/2107.03374
- Dell’Acqua et al., “Navigating the Jagged Technological Frontier: Field Experimental Evidence of the Effects of AI on Knowledge Worker Productivity and Quality,” SSRN, DOI: https://doi.org/10.2139/ssrn.4573321
