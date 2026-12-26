# Writing feedback — Discussion, “Clients and models”

**Scope:** `thesis/chapters/discussion.tex`, `\section{Clients and models}`. This is Discussion prose, so it should interpret the measured outcomes and answer the research question rather than repeat the Results chapter.

- **Preserve the section's cautious answer to RQ.3.** The current text already clearly states that the results do not provide ample evidence of a clear API–harness difference; it does not claim equivalence. The improvement is not to restate or strengthen that caveat, but to support it with a concise synthesis of the matched CodeQL/Infer and Sokrates comparisons. Keep GPT-Luna-6's identical pass@3 counts (29/48) as context rather than sole evidence, since pass@3 is a composite outcome and does not directly establish equivalence in concurrency findings or structural metrics. **Evidence:** `Final_generations/visualisation/passing_rates.csv` (both GPT-6 Luna clients pass 29/48 at k=3; API observed attempts are 143/144, harness 144/144); `Final_generations/visualisation/codeql_error_rates_run_1.csv`, `codeql_error_rates_avg_runs_1_3.csv`, `infer_error_rates_run_1.csv`, and `infer_error_rates_avg_runs_1_3.csv`; `Final_generations/visualisation/tables/sokrates/sokrates_quality_table_run_1.png` and `sokrates_quality_table_avg_runs_1_3.png`.

- **Make the client comparison explicitly matched and qualify causal attribution.** Compare the four model versions available both through their corresponding provider APIs (Anthropic for Claude and OpenAI for GPT) and through the harness on the same prompts, and describe variation by problem category and model rather than generalizing from one matched result. The conditions are not identical apart from client: the Copilot harness could use `javac`, while API reasoning/context parameters were left at provider defaults. Thus, interpret observed differences as differences between these tested configurations, not effects caused by the harness alone. **Evidence for outcomes:** the fine-grained CodeQL and Infer rate CSVs above and the Sokrates tables above; **setup context:** `thesis/chapters/methodology.tex`, lines 143–156.

- **Keep the outcome groups distinct and report static-analysis output as findings.** Separate compilation and the composite pass@3 measure from CodeQL/Infer reported findings, then discuss Sokrates size and complexity measures in their own terms. Do not call CodeQL/Infer findings confirmed errors or present higher/lower LOC, unit size, or complexity as better/worse quality. When comparing tools, make clear whether a statement concerns findings per analyzed program or the share of analyzed programs with at least one finding; the provided rate CSVs report findings per analysis. **Evidence:** `Final_generations/visualisation/errors.csv`; the CodeQL and Infer rate CSVs listed above; the two Sokrates tables above.

- **Treat local models as a separate comparison, not as evidence about harnesses versus APIs.** The lower compilation and pass@3 outcomes can be briefly noted as a distinction between the local and hosted models, but they do not answer the API–harness comparison because the local models are not matched across those client types. Avoid the unqualified phrase “performance gap”; identify the measured outcomes and avoid implying that the local group is a third harness/API condition. **Evidence:** `Final_generations/visualisation/passing_rates.csv`, `tables/compilation/compilation_errors_table_avg_runs_1_3.png`, and `errors.csv`.

- **Reorganize the section around the argument, and trim the unsupported tier claim.** A clearer order is: answer RQ.3 from the matched static-analysis comparison; discuss Sokrates separately; use compilation/pass@3 as secondary context; then briefly distinguish local-model outcomes. The claim that families are published in a fixed performance tier order is not substantiated here and risks distracting from the measured results; remove it or support and narrowly contextualize it. The prospective CodeQL/Infer feedback loop is relevant as an implication, but label it explicitly as proposed future work, distinguish its potential benefits from possible specification drift and token costs, and reserve implementation detail for the Conclusion’s future-work discussion.

## Proposed replacement — Discussion, “Concur results comparison”

**Scope:** Replace the paragraph beginning “The results from Concur showed...” and ending with the frontier-model/client range. This is Discussion prose comparing the relevant outcomes; the surrounding text already explains why the benchmark results are not directly comparable.

ConCur~\cite{huang2026concur} reports pass@1 rates of 60.00\%--77.39\% and pass@3 rates of 73.91\%--91.30\% for its four proprietary frontier models (GPT-5, Claude Opus 4.1, Gemini 3 Pro, and GPT-4o) across 115 problems.
For its 19 open-source models, ConCur reports pass@1 rates of 2.61\%--49.57\% and pass@3 rates of 12.17\%--66.96\%, using the same denominator.
In this thesis, frontier model--client pairs passed between 21/48 (43.75\%) and 29/48 (60.42\%) of the problems at pass@3, while local models passed between 13/48 (27.08\%) and 15/48 (31.25\%).

**Verification:** ConCur model ranges were checked against Table 2 in `thesis/references/huang2026concur.pdf` and the paper’s HTML version; this thesis’s pass@3 counts were checked against `Final_generations/visualisation/passing_rates.csv`. The text retains the existing section’s warning about differences in problem sets and evaluation procedures rather than presenting these ranges as like-for-like measurements.

## Additional topic ideas — Discussion chapter

**Scope and placement:** I read `thesis/chapters/discussion.tex` as the Discussion chapter, included after Results by `thesis/main.tex`. Its present sections cover client/model differences and feedback-loop prospects, CodeQL finding-category comparison with Jåtten et al., comparison with ConCur, and dimensions of correctness and possible manual/LLM-assisted review. The ideas below avoid extending those topics by renaming them. They interpret patterns already reported in Results; they should not introduce new measurements. The existing validity material is a section inside `thesis/chapters/methodology.tex`; caveats about what the study can establish should be stated there as threats, while their implications can be briefly noted in Discussion.

### 1. Problem categories may represent different kinds of challenge, not one simple difficulty scale

The Discussion could synthesize why CodeQL, Infer, and the Sokrates distributions do not produce a single, consistent ranking of the three task categories. For example, Results reports that the category with the largest share of programs having any CodeQL finding differs from the category with the largest mean CodeQL findings per analyzed program, and that Infer has its own category pattern. This can motivate an interpretation that the benchmark's categories differ in task structure and challenge dimensions, rather than forming a validated monotonic ladder from easy to hard. Keep Sokrates size and complexity patterns as structural observations, distinct from compilation, functional-correctness estimates, and analyzer findings.

**Research-question link:** Primarily RQ.1, with a separate RQ.2 observation where structural metrics vary by category.

**Evidence:** Category-specific results and figures in `thesis/chapters/results.tex`; the fine-grained `Final_generations/visualisation/codeql_error_rates_run_1.csv`, `codeql_error_rates_avg_runs_1_3.csv`, `infer_error_rates_run_1.csv`, `infer_error_rates_avg_runs_1_3.csv`, and Sokrates tables under `Final_generations/visualisation/tables/sokrates/`.

**Caveat:** Distinguish the share of analyzed programs with at least one finding from findings per analyzed program. The categories combine different task types and were designed around assumed familiarity/difficulty, not experimentally controlled difficulty levels; do not claim category membership caused the outcome pattern.

### 2. CodeQL and Infer provide different views, not interchangeable confirmations

A discussion subsection could interpret the different patterns reported by the two analyzers as evidence that their outputs characterize different aspects of the generated classes. This would sharpen what RQ.1's two-tool evaluation can and cannot say: agreement may be informative, but a finding from one analyzer and no finding from the other is not, by itself, proof that one is wrong or that the program is safe. The discussion could connect this point to the limits of using a single composite pass criterion, without repeating the proposed JPF combination already discussed in the ConCur section.

**Research-question link:** RQ.1.

**Evidence:** The separate CodeQL and Infer category summaries and problem-level heatmaps in `thesis/chapters/results.tex`; compare corresponding fine-grained rate/count tables and analysis coverage in `Final_generations/visualisation/`.

**Caveat:** Compare only programs for which both analyses completed when discussing tool-level overlap, and do not call reported findings confirmed defects. Establishing whether findings are overlapping, distinct, true, or false would require a manual validation or an explicit finding-level overlap analysis; do not infer that from category-level totals.

### 3. Structural metrics should not be treated as proxies for concurrency correctness

The Results chapter already includes an exploratory relationship between Sokrates measures and reported analyzer findings, but the Discussion has not yet drawn out its implication. A useful interpretation is that source size, unit size, and conditional complexity describe different aspects of program structure and do not, on their own, establish thread safety or functional correctness. This would make RQ.2's contribution clearer without turning its measurements into a quality score, and would explain why structural metrics complement rather than replace the RQ.1 outcomes.

**Research-question link:** RQ.2, with an explicit boundary to RQ.1.

**Evidence:** The subsection “Relationship with reported concurrency findings” in `thesis/chapters/results.tex`, the associated plots, and `Final_generations/visualisation/quality_error_relationships.md` with its paired-observation details.

**Caveat:** The relationship analysis is descriptive and exploratory, with category-specific and coverage limitations; it does not support causal conclusions or a blanket claim of no association. Keep structural measures separate from reported findings and functional-correctness estimates.

### 4. Interpret pass@3 as a best-of-three opportunity, not single-attempt reliability

The Discussion could briefly explain the practical meaning of the benchmark's multi-run results: pass@3 indicates whether at least one of three attempts passes the benchmark criterion, whereas pass@1 describes a single sampled attempt. A gain at pass@3 therefore indicates that repeated sampling can produce a passing result for some tasks; it does not show that a typical first answer is dependable. This adds a sampling/reliability interpretation to RQ.1 and can help contextualize the benchmark comparisons without repeating the existing model ranking.

**Research-question link:** RQ.1; secondarily RQ.3 when comparing the matched API and harness conditions.

**Evidence:** `Final_generations/visualisation/passing_rates.csv` and the repeated-run/pass@k definition in `thesis/chapters/methodology.tex`.

**Caveat:** There are only three attempts per task, and some attempts are incomplete; do not extrapolate these observed pass@1/pass@3 outcomes to long-run success probabilities or make claims about generation latency/cost, which are not measured here. Keep this point short if the Results and Conclusion already explain pass@k sufficiently.

**Priority:** Topics 1–3 offer the strongest additions because they interpret distinct cross-measure patterns already present in Results and clarify what the evidence means for RQ.1 and RQ.2. Topic 4 is a useful, shorter framing point if space permits.

## Proposed outline — Discussion, “Problem categories”

**Scope and placement:** `thesis/main.tex` includes `thesis/chapters/discussion.tex`, where `\section{Problem categories}` currently contains an empty itemize environment. This outline is for Discussion: interpret category patterns already reported in Results, rather than add new measurements or methodological detail. The source paths in parentheses are editorial evidence notes, not thesis prose.

```latex
\begin{itemize}
    \item Frame the categories as different task groups, not as a validated easy-to-hard ranking.
    \begin{itemize}
        \item Explain that the observed differences do not establish that category membership caused an outcome or that the categories form a monotonic difficulty scale.
    \end{itemize}

    \item Interpret category variation in CodeQL and Infer findings as distinct RQ.1 outcomes.
    \begin{itemize}
        \item In the category-level aggregate of run-1 per-analysis rows, Advanced Data Structures has the highest findings-per-analyzed-program rate for both tools; the same category leads in 9 of 10 Infer and 7 of 10 CodeQL configurations in the mean across runs 1--3.
        \item Distinguish this rate from the share of programs with any finding: Results reports that Novel Problems has the highest share for CodeQL, which can coexist with a higher findings-per-analysis rate in Advanced Data Structures.
        \item State the run/aggregation and account for incomplete coverage against the planned category totals of 100 Advanced Data Structures, 180 Data Structures, and 200 Novel Problems programs.
    \end{itemize}

    \item Treat problem-level outliers as candidates for follow-up, not explanations of the category pattern.
    \begin{itemize}
        \item HashedArrayList and HierarchicalScheduler are reported as prominent problem-level hotspots; inspect per-problem, per-generation findings to determine whether a small number of tasks drive category averages.
        \item Compare the corresponding prompt/specification and generated code, check whether patterns recur across models and clients, and manually validate findings before proposing causes.
        \item Note that category-level aggregates alone cannot identify why an outlier occurred.
    \end{itemize}

    \item Discuss Sokrates measures separately as structural observations relevant to RQ.2.
    \begin{itemize}
        \item Compare size and complexity patterns without treating LOC, unit measures, or conditional complexity as correctness outcomes or direct quality scores.
        \item If discussing higher conditional complexity for some Novel Problems configurations, first reconcile the Results prose with the corresponding fine-grained Sokrates table; avoid exact values or a firm category claim until then.
    \end{itemize}

    \item Synthesize the category findings without collapsing the research questions.
    \begin{itemize}
        \item Answer RQ.1 using compilation, functional-correctness estimates, and reported analyzer findings as separate outcomes; use Sokrates measures to address RQ.2.
        \item Emphasize that the measures reveal category-dependent variation, not a single ordering of task difficulty or a causal explanation for the observed outcomes.
    \end{itemize}
\end{itemize}
```

**Evidence notes:** The run-1 and runs 1--3 analyzer patterns and denominators are in `Final_generations/visualisation/infer_error_rates_run_1.csv`, `infer_error_rates_avg_runs_1_3.csv`, `codeql_error_rates_run_1.csv`, and `codeql_error_rates_avg_runs_1_3.csv`; incomplete coverage is reflected in those files and `Final_generations/visualisation/errors.csv`. The distinction between CodeQL finding share and findings per analyzed program, along with the named problem hotspots, is described in `thesis/chapters/results.tex`. Sokrates values are in `Final_generations/visualisation/tables/sokrates/sokrates_quality_table_run_1.png` and `sokrates_quality_table_avg_runs_1_3.png`; the discrepancy to reconcile is between those tables and the relevant Sokrates discussion in `thesis/chapters/results.tex`. Do not combine the independently aggregated CodeQL mean table with the mean-run rate CSV, which yield different Data Structures aggregate rates.

## Proposed replacement — Discussion, “Problem categories”

**Scope:** Replace the current prose and unfinished list in `\section{Problem categories}` in `thesis/chapters/discussion.tex`. This is Discussion text: it interprets category-level outcomes and proposes follow-up analysis without treating aggregate patterns as causal explanations.

```latex
The problem categories were designed to represent an intended progression in difficulty, but the observed outcomes do not show a clear progression.
Across runs 1--3, the pass rate for Advanced Data Structures was slightly higher than for Data Structures, while Novel Problems had a lower pass rate than both.
Thus, the results do not support a simple ordering in which each successive category is consistently more difficult than the previous one.

The category patterns also depend on which outcome is considered.
Advanced Data Structures had the highest CodeQL and Infer findings-per-analyzed-program rates, whereas Results reports the highest share of programs with any CodeQL finding for Novel Problems.
These measures describe different aspects of the analyzer results and should not be combined into a single ranking of category difficulty.
Sokrates measures describe structural characteristics such as program size and complexity, and provide a separate perspective for RQ.2 rather than a measure of correctness or a direct quality score.

The heatmaps identify \texttt{HashedArrayList} in Advanced Data Structures and \texttt{HierarchicalScheduler} in Novel Problems as problem-level hotspots.
These are candidates for further investigation, not established explanations for the category-level patterns.
A follow-up could examine findings for each generation alongside its prompt, specification, and generated code, test whether the patterns recur across models and clients, and manually validate reported findings before proposing explanations.
The aggregate results alone do not establish why these problems produced more findings.
```

**Evidence note:** The category pass-rate comparison was checked against `Final_generations/visualisation/outcomes.csv` and should be understood as an observed pass rate, not pass@3. The separate analyzer patterns and coverage are in `Final_generations/visualisation/codeql_error_rates_run_1.csv`, `codeql_error_rates_avg_runs_1_3.csv`, `infer_error_rates_run_1.csv`, `infer_error_rates_avg_runs_1_3.csv`, and `errors.csv`; the distinction between CodeQL findings per analyzed program and the share of programs with any finding, and the named hotspots, is described in `thesis/chapters/results.tex`. No Sokrates values are asserted here; the sentence about structural metrics preserves their distinction from correctness and analyzer outcomes.

## Proposed replacement — Discussion, “Problem categories”

Similarly, the absence of reported findings for \texttt{MysteriousHashMap}, \texttt{TreeSet}, and \texttt{TreeDictionary} in Advanced Data Structures merits investigation; CodeQL reported no findings across the eight frontier-model pairs with available analyses, and the Infer heatmaps show no findings in any displayed cell.
These analyzer outputs do not establish correctness, so a follow-up could examine each generation alongside its prompt, specification, and code, and determine whether the pattern persists across models and clients.

**Source note:** Verified against `thesis/chapters/results.tex` and the fine-grained heatmaps in `Final_generations/visualisation/heatmaps/codeql/` and `Final_generations/visualisation/heatmaps/infer/`. Results reports the CodeQL absence across eight frontier-model pairs with available analyses; the Infer heatmaps show no findings for these problems in every displayed cell.

## Proposed final content — Conclusion

**Scope:** Chapter Conclusion, `thesis/chapters/conclusion.tex`, which is included by `thesis/main.tex`. The existing itemize environment has three placeholder items, so the proposed text retains that structure and gives each item one prose paragraph. The second item explicitly answers RQ.1–RQ.4.

```latex
\begin{itemize}
	\item{This thesis investigated the concurrency-related outcomes and structural characteristics of LLM-generated Java classes, as well as differences between direct API calls and agentic harnesses. The benchmark evaluated 48 class-generation problems across Data Structures, Advanced Data Structures, and Novel Problems, using ten client--model pairs and three runs per problem. The pipeline measured compilation, estimated functional correctness, CodeQL and Infer findings, Sokrates structural metrics, and analysis runtime.}
	\item{RQ.1: The general pipeline pass@3 results for frontier model--client pairs ranged from 21/48 (43.75\%) to 29/48 (60.42\%), while local models ranged from 13/48 to 15/48; pass@3 is a composite success condition and does not replace examination of individual finding types. CodeQL most often reported not-thread-safe findings and rarely reported escaping findings, while Infer reported more read/write races than unprotected writes. Advanced Data Structures had the highest findings-per-analyzed-program rates for both analyzers. These are reported findings rather than confirmed defects, and incomplete analysis coverage limits the conclusions that can be drawn. RQ.2: Sokrates profiles varied across task categories, with mean lines of code generally highest for Advanced Data Structures, mean unit size highest for Novel Problems, and conditional complexity higher in Advanced Data Structures and Novel Problems than in Data Structures; these are structural measures, not direct scores of quality or correctness. RQ.3: Matched API-versus-harness results showed no consistent difference and no general advantage for either client type. RQ.4: The reported mean pipeline runtime was 85.32 seconds, below the 3.4-minute reference on the stated setup, although this mean does not imply that every run was below the threshold.}
	\item{Future work should manually validate analyzer findings and assess both functional correctness and the correctness of the prompts and specifications. It should also investigate hotspots and cases with no reported findings, and combine static analysis with bounded model checking to broaden the analysis. Finally, future studies could evaluate analyzer-feedback loops in agentic harnesses while checking that proposed fixes preserve the original specifications.}
\end{itemize}
```

**Evidence note:** The pass@3 range and local-model counts were checked against `Final_generations/visualisation/passing_rates.csv`. CodeQL and Infer finding patterns and findings-per-analyzed-program rates were checked against `codeql_error_rates_avg_runs_1_3.csv`, `infer_error_rates_avg_runs_1_3.csv`, `error_counts_avg_runs_1_3.csv`, and `errors.csv`; the analyzer outputs are described as findings, and `errors.csv` records incomplete analysis coverage. The category-level Sokrates statements were checked against `tables/sokrates/sokrates_quality_table_avg_runs_1_3.png` and its category-specific tables. The runtime figure and reference are taken from the user-provided verified factual brief; the visualisation directory does not include a dedicated runtime table. The proposed wording keeps the analyzer and Sokrates outcomes distinct and does not infer that analyzer findings are confirmed defects.

## Proposed replacement — Conclusion, RQ.1–RQ.4 summary

**Scope:** Replace only the paragraph beginning “Acrosesis inier model--client pairs” in `thesis/chapters/conclusion.tex`. Keep it as a single paragraph, with one sentence per source line.

```latex
Across frontier model--client pairs, pipeline pass@3 ranged from 21/48 (43.75\%) to 29/48 (60.42\%), while local models passed 13/48 to 15/48 problems.
Pass@3 is a composite pipeline outcome and does not isolate any one metric group.
For RQ.1, CodeQL most frequently reported not-thread-safe findings and rarely reported escaping findings, whereas Infer reported more read/write races than unprotected writes.
Advanced Data Structures had the highest findings-per-analyzed-program rates for both tools.
These analyzer outputs are reported findings, not confirmed defects.
For RQ.2, Sokrates measures varied across task categories: mean lines of code was generally highest for Advanced Data Structures, mean unit size was highest for Novel Problems, and mean conditional complexity was higher in Advanced Data Structures and Novel Problems than in Data Structures.
These measurements describe program structure, not correctness or a direct quality score.
For RQ.3, matched API and harness results showed no consistent difference, so neither client type had a demonstrated general advantage.
For RQ.4, the reported mean analysis runtime was 85.32 seconds, below the 3.4-minute reference on the tested setup.
However, the timings include partial and failed attempts and do not show that every run was below the reference.
```

**Note:** This revision repairs the corrupted opening, improves grammar and transitions, and preserves the paragraph's outcome claims and numbers while clearly separating analyzer findings from Sokrates structural measures. The pass@3 range, analyzer patterns, and Sokrates category comparisons were checked against the fine-grained visualisation CSVs and tables; no runtime table is present in that visualisation directory, so the existing runtime figures are retained without revalidation.

## Grammar-proofread paragraph — Conclusion

**Scope:** Only the middle paragraph beginning “Acrosesis inier model--client pairs” and ending “catch concurrency errors early.” The correction preserves the original claims, order, and wording wherever possible, while repairing spelling, agreement, and the incomplete final sentence.

```latex
Across frontier model--client pairs, pipeline pass@3 ranged from 21/48 to 29/48, while local models passed 13/48 to 15/48 problems.
For RQ.1, CodeQL most frequently reported not-thread-safe findings and rarely reported escaping findings, whereas Infer reported more read/write races than unprotected writes.
Advanced Data Structures had the highest findings-per-analyzed-program rates for both tools.
As these are reported findings and have not been confirmed, they should not be taken as direct proof of a wrong concurrent implementation.
Although a previous study reported low false-positive rates for both tools, these findings still suggest that modern LLMs have room to improve in regard to concurrent Java code generation.
For RQ.2, Sokrates measures varied across task categories: mean LOC was generally highest for Advanced Data Structures, mean unit size was highest for Novel Problems, and mean conditional complexity was higher in Advanced Data Structures and Novel Problems than in Data Structures.
No observable difference was found between the client-model pairs.
For RQ.3, matched API and harness results showed no consistent difference, so neither client type had a demonstrated general advantage.
Further investigation into harness capabilities using custom tools could provide a clearer picture of potential performance improvements.
For RQ.4, the reported mean analysis runtime was 85.32 seconds, below the 3.4-minute reference on the tested setup.
This shows potential for use in a CI/CD pipeline to catch concurrency errors early.
```

## Grammar-proofread paragraph — Conclusion

**Scope:** Only the final paragraph beginning “Future work could manually review samples...” Minimal grammar, spelling, and capitalization corrections are made while preserving the meaning and phrasing.

```latex
Future work could manually review samples of CodeQL and Infer results, focusing on hotspot and zero-finding programs, in order to get a better understanding of the results and whether they were due to the prompt specification or something else entirely.
A future benchmark could combine static analysis with bounded model checking, such as Java PathFinder, to get a more holistic view of concurrent code generation.
To better test the capabilities of the harness clients, one could develop a runnable tool to provide analyzer feedback, ideally resulting in fewer reported errors.
```
