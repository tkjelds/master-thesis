# Feedback on `background.tex`, line 97

**Chapter and section:** Background, `Concurrency` → `Java memory model (JMM)` subsection. `thesis/main.tex` includes this chapter.

Line 97 currently reads: “There are many rules in the happens-before relation specified by the JMM, some of the most relevant for this thesis is~\cite[sec.~16.1.3]{goetz2006jcip}:”

The sentence belongs in Background: it introduces established JMM concepts that support the explanation and example that follow. Its main issue is grammatical: “some” refers to plural “rules,” so “is” should be “are.” The phrase “rules in the happens-before relation” is also less direct than “happens-before rules.” Since the selected rules provide concepts needed to follow the JMM discussion, the sentence can explain their relevance without sounding like a thesis-specific methodological choice. This background supports RQ.1’s focus on concurrent-program correctness and concurrency-analysis outcomes.

**Optional revision:**

```latex
The JMM defines several happens-before rules.
The following are particularly relevant to the concepts discussed in this subsection~\cite[sec.~16.1.3]{goetz2006jcip}:
```

# Feedback on `background.tex`, line 133

**Chapter and section:** Background, `Concurrency` → `Java memory model (JMM)` subsection.
`thesis/main.tex` includes this chapter.

Line 133 currently reads: “One way of establishing a happens-before relation is to declare both `x` and `y` volatile removes the reordering, as volatile accesses are ordered consistently across threads, and only the three interleaving outcomes remain.”
In context, this follows the explanation that the plain-field version can produce `(0, 0)`.
The sentence is grammatically malformed (`is to ... removes`) and its claim about volatile fields is too compressed to explain why `(0, 0)` is excluded.
This is background material and supports RQ.1 by clarifying how Java synchronization affects concurrent-program outcomes.

**Suggested revision:**

```latex
Declaring both \texttt{x} and \texttt{y} volatile imposes ordering constraints on their reads and writes.
Under the JMM, these constraints exclude the $(0, 0)$ outcome in this example, leaving the three outcomes explainable by interleaving.
```

# Feedback on `background.tex`, line 138

**Chapter and section:** Background, `Concurrency` → `Java memory model (JMM)` subsection.
`thesis/main.tex` includes this chapter.

Line 138 currently reads: “When two threads access the same variable, at least one access is a write, and the accesses are not ordered by happens-before, the program contains a data race.”
The definition is relevant here, following the distinction between visibility, ordering, and atomicity.
To emphasize that all three properties are required, state them as an explicit set of conditions.
This keeps the explanation focused on the JMM concepts that support RQ.1’s study of concurrent-program correctness and concurrency-analysis findings.
The same definition appears again in the following `Thread safety` subsection, so avoid repeating it there at equal length; a brief cross-reference can preserve continuity.

**Suggested revision:**

```latex
A data race requires three conditions: two threads access the same variable, at least one access is a write, and the accesses are not ordered by happens-before.

# Feedback on `background.tex`, line 150

**Chapter and section:** Background, `Thread safety`.
`thesis/main.tex` includes `background.tex`.

**Verdict:** The claim is accurate.
The cited source is Goetz et al., *Java Concurrency in Practice* (Addison-Wesley, 2006), Chapter 2, §2.2.
Pearson’s publisher page confirms that §2.2 is titled “Atomicity,” which is the relevant context for the distinction between individually thread-safe operations and a compound action.
The claim is also consistent with the section’s examples of compound actions such as check-then-act and read-modify-write.

The important qualification is that this is a possibility, not a claim that every sequence of thread-safe calls is unsafe.
The calls may each be safe individually, while the combined action is not atomic; another thread can interleave and invalidate the assumptions between them.
No substantive correction is needed.
For slightly tighter wording, consider: “A sequence of calls to individually thread-safe methods is not necessarily thread-safe, because another thread can interleave between calls and invalidate the assumptions of the sequence.”
```

# Feedback on the Akhtar et al. passage in `related_works.tex`

**Chapter and section:** Related Work, `LLM Benchmarking`, in the paragraph on benchmark saturation. `thesis/main.tex` includes this chapter.

**Judgement:** The cited study supports the general motivation that benchmark design and lifecycle matter, but “one of the authors recommendation was to keep developing benchmarks” is too broad and is not a precise account of its recommendation.
Akhtar et al. analyze saturation across 60 benchmarks and recommend more durable evaluation practices, including monitoring discriminative power and setting criteria for revising or retiring saturated benchmarks.
They do not specifically recommend creating a new benchmark for concurrent code, nor does their study by itself establish the need for this thesis's benchmark.
Use their finding as general motivation, then make the thesis-specific case by positioning this study as a complement to existing coding and concurrency benchmarks, with its particular evaluation outcomes.
I checked the paper's abstract and full text directly: https://arxiv.org/abs/2602.16763

**Suggested replacement passage:**

```latex
Akhtar et al.~\cite{akhtar2026benchmarkplateau} studied saturation across 60 language-model benchmarks and found that nearly half showed reduced ability to distinguish top-performing models.
They also report that expert-curated benchmarks were more resistant to saturation than crowdsourced benchmarks, while keeping test data private did not provide a similar protective effect.
Their recommendations focus on designing and managing benchmarks for continued usefulness, including monitoring their discriminative power and revising or retiring them when they become saturated.
This is a general argument for careful benchmark design, not a specific call for a new concurrency benchmark.
Since prior work already includes coding benchmarks, including work focused on concurrent code, this thesis's benchmark-based study is best presented as a complement that examines concurrent Java generation through functional outcomes and concurrency-related static-analysis findings, with structural code metrics reported separately.
It also compares direct API generation with harness-based generation, a distinct evaluation dimension.
```

The final two sentences connect the general saturation discussion to this thesis without implying that Akhtar et al. studied concurrency or harnesses, or that benchmark novelty alone establishes value.
The sentence on distinct evaluation dimensions also keeps correctness and concurrency-analysis outcomes separate from structural code-quality metrics, consistent with RQ.1–RQ.3.

# Feedback on the coding-benchmarks paragraph in `related_works.tex`

**Chapter and section:** Related Work, `LLM Benchmarking` → `Coding benchmarks`.
`thesis/main.tex` includes `chapters/related_works.tex`.

Guo et al.'s survey supports the paragraph's account of a broad taxonomy: its abstract describes reviewing more than 150 papers, connecting 50+ benchmarks to solution approaches, and classifying benchmarks by tasks such as code generation and solutions as prompt-based, fine-tuning-based, or agent-based.
The specific missing logical link is that this classification locates the thesis in the code-generation area, but does not itself explain what this study adds to existing evaluations.
Make the case that the task-and-solution taxonomy is a useful map, while the thesis examines dimensions it does not evaluate: concurrency-related outcomes for generated Java programs and differences between direct API and harness-based generation.
Keep this claim complementary rather than implying that no concurrent-code benchmark exists; the next paragraph identifies ConCur as prior work on that task.
The statement that developers “continue to migrate” to harnesses is not supported by the survey passage verified here, so remove it or support it with a source that directly documents production adoption.
Likewise, avoid presenting prompt-based, fine-tuning-based, and agent-based approaches as a demonstrated linear progression; Guo et al. classify them as solution paradigms.

**Possible concise replacement:**

```latex
Coding benchmarks make up one of the largest groups of domain-specific LLM benchmarks.
A survey by Guo et al.~\cite{guo2025agenticsesurvey} maps software engineering benchmarks by task and groups evaluated solutions into prompt-based, fine-tuning-based, and agent-based paradigms.
This taxonomy situates the present study within code generation, but does not itself assess concurrency-related outcomes or compare direct API calls with harness-based generation.
This study complements existing code-generation benchmarks by examining concurrent Java programs through compilation and functional-correctness outcomes and concurrency-related static-analysis findings, while reporting structural code metrics separately.
It also compares direct API and harness-based generation; the following paragraph positions this contribution alongside ConCur, a benchmark specifically focused on concurrent code generation.
```

The wording presents this study as a complement to ConCur, not as the first benchmark for concurrent code, and keeps Sokrates-style structural metrics distinct from correctness and static-analysis outcomes.
I verified Guo et al.'s taxonomy and scope against the arXiv abstract and full text: https://arxiv.org/abs/2510.09721

# Relating ConCur and ClassEval to the thesis

**Chapter and section:** Related Work, `LLM Benchmarking` → `Coding benchmarks`, in `thesis/chapters/related_works.tex`, included by `thesis/main.tex`.

The current ConCur evaluation paragraph begins at line 59 and describes bounded Java PathFinder (JPF) evaluation, manual inspection, and the authors' reported results, ending with GPT-5's pass rates at line 68.
The ClassEval discussion begins at line 70; lines 72–77 describe its Python class-level tasks, test-suite evaluation, generation strategies, and findings.
ClassEval-Pro is discussed separately from line 79.

Both additions belong in Related Work because they position earlier benchmark designs and evaluation approaches against this thesis.
The current methodology states that the Novel Problems prompts draw on ClassEval and ClassEval-Pro, with specifications adapted to include concurrency requirements.
The current Introduction and Methodology distinguish CodeQL and Infer concurrency findings from Sokrates structural metrics, and the thesis also compares direct API and harness-based generation.
The proposed wording therefore describes the thesis as complementing these studies, without implying that their findings are directly comparable or that their benchmarks evaluate the same task.

**Suggested addition after the ConCur evaluation/results paragraph:**

```latex
ConCur is the closest prior benchmark to this thesis because it evaluates LLM-generated concurrent Java programs with bounded model checking.
This thesis complements that execution-based evaluation by analyzing generated classes for reported CodeQL and Infer concurrency findings, measuring structural characteristics separately with Sokrates, and comparing API- and harness-based generation.
```

**Suggested addition after the ClassEval results paragraph:**

```latex
ClassEval is relevant to this thesis's class-generation task design: the Novel Problems prompts draw on the ClassEval and ClassEval-Pro datasets, with specifications adapted to require concurrent Java implementations.
The thesis thus applies class-level generation to concurrent programs, reporting CodeQL and Infer findings separately from Sokrates structural metrics.
```

The ConCur addition relates most directly to the thesis's current RQ.1–RQ.3, while the ClassEval addition connects its task design to RQ.1 and RQ.2.
The latter sentence says the thesis reports these outcome groups separately; it does not claim that ClassEval itself evaluates concurrency or that the thesis's static-analysis findings are confirmed bugs.

# Feedback on the ClassEval-Pro sentence in `related_works.tex`

**Chapter and section:** Related Work, `LLM Benchmarking` → `Coding benchmarks`, in `thesis/chapters/related_works.tex`, included by `thesis/main.tex`.

The current sentence around line 88 reads: “Selected ClassEval-Pro problems also inform this benchmark: as it adapts some of them into concurrent Java tasks and provide a behavioral specification for each.”
Besides the grammar error (“as it adapts” and “provide” do not agree), the sentence could better explain the contribution without implying that the adapted tasks have been proven solvable.

The methodology describes the Novel Problems as derived from ClassEval and ClassEval-Pro, with specifications adapted for concurrency.
The current prompt data identifies 18 Novel Problems sourced from `data.json` (ClassEval-Pro) and two from `ClassEval_data.json` (ClassEval).
The candidate-selection notes describe a qualitative ranking based on anticipated concurrency difficulty, domain-specific invariants, and static-analysis opportunities; they do not document a systematic feasibility test of the adapted Java contracts.
ClassEval-Pro's source records include tests and generated solutions, and its own test-based process offers evidence about the original Python tasks.
That evidence does not establish correctness, completeness, or solvability of the new concurrency specifications.

Keep the Related Work sentence focused on how the task material relates to ClassEval-Pro; put a detailed account of the subset-selection rationale in Methodology if it is needed for reproducibility.
Present the source tasks and their test artifacts as a useful starting point, not as a guarantee or proof for the Java adaptations.
This connection supports RQ.1 by explaining the origin of the benchmark's task set, without making a result claim.

**Suggested replacement:**

```latex
The Novel Problems category adapts selected ClassEval-Pro and ClassEval tasks into concurrent Java problems with explicit behavioral contracts.
ClassEval-Pro's tests and generated solutions provide a testable starting point for its original Python tasks, but do not establish that the concurrency-specific Java adaptations are correct or solvable.
```
