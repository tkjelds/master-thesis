# Background chapter research

## Executive summary

The outline calls for three foundations: large language models (including chat and agent harnesses), Java concurrency and its errors, and static analysis with CodeQL and Infer.[^0] A strong chapter should define these concepts narrowly, then connect them to the thesis without implying that training-data defects cause particular generated bugs or that any one analyzer proves a program thread-safe. The most useful backbone is original work on Transformers and code models, empirical studies of professional AI-assisted workflows, the Java Language Specification (JLS), and the primary RacerD and CodeQL documentation. Several useful workflow studies and the concurrent-code benchmark are recent preprints or small/selected-sample studies, so label their evidence and limitations.

## 1. Large language models

### Structure, generation, and training

Explain an LLM as a neural language model that learns statistical patterns from large text or code corpora and generates a continuation conditioned on preceding tokens. Use GPT-3 as a concrete autoregressive example, not as the definition of every LLM; distinguish pretraining from later instruction tuning, and explain that tokens are not necessarily words.[^1][^4] Introduce the Transformer’s attention and feed-forward layers, noting that the original 2017 paper describes an encoder–decoder translation architecture rather than every modern generative model.[^2]

For code-specific training context, Codex is a useful documented example: it was fine-tuned from GPT models on public GitHub Python code. This supports the limited point that code models can be trained on code corpora; it does **not** show that any given model saw a particular flawed program, nor that a given generated concurrency bug came from its training set.[^3] If discussing unsafe examples in corpora, state this as a motivation or possibility, not a proven causal mechanism. A small security-focused fine-tuning preprint is too limited to support a conclusion about concurrency bugs.[^6]

For the thesis motivation, CONCUR reports evaluating generated Java concurrent programs using compilation and bounded model checking, with concurrency failures among its findings. It is an arXiv preprint and a bounded benchmark, not an estimate of defect rates in professional software.[^5] This source is relevant to the thesis problem, but is not a substitute for the Java concurrency definitions below.

### Harnesses, chat, and professional use

Define chat completion as an interaction in which a model responds to supplied conversational context. Define a coding-agent harness as the surrounding software that gives a model tools, repository context, observations or feedback, and a loop in which it can propose further actions. ReAct gives a general reasoning/action/observation pattern; SWE-agent shows how the computer interface and tools can affect software-engineering task performance.[^12][^13] These are system designs and capability evaluations, not evidence that professionals use agents in exactly that way.

Empirical usage evidence suggests the chapter should treat real use as a workflow rather than a single prompt. An observational study of 24 professionals across ten organizations found chat used for guidance and learning as well as code-related tasks, but it was small, short, and used GPT-3.5.[^7] Recent studies of professional coding-agent use report planning, constraints, review, and human supervision; one workplace shadowing study involved 11 developers at two organizations, and another study combined observation of 13 professionals with a survey of 99 experienced agent users. These samples are informative examples, not population-wide estimates.[^8][^9] IDE-session studies likewise show iterative prompting and repository context, but their public-session samples should not be equated with all professional developers.[^10]

**Recommended subsections:** (1) neural-network/Transformer structure and token generation; (2) pretraining and post-training; (3) chat, agent harnesses, and tool feedback; (4) observed professional workflows and supervision. Contrast workflow studies with SWE-bench, which measures issue-resolution capability on historical GitHub issues rather than real-world adoption or concurrency safety.[^14]

## 2. Java concurrency and concurrency errors

### Concurrency and thread safety

Describe concurrency as multiple independently progressing activities whose execution may interleave; it does not require simultaneous execution on multiple processors. Explain Java threads, monitors, `synchronized`, `volatile`, locks, atomic variables, and executor/concurrency utilities using the JLS and Java API specifications. The JLS is the normative source for Java thread and memory behavior.[^16][^17]

The outline’s “definition by Goetz” can be made precise with *Java Concurrency in Practice*: a class is thread-safe when it continues to behave according to its specification under concurrent access, without additional synchronization or coordination by its callers.[^15] Clarify that thread safety is a property relative to the specification and usage; making each individual method safe does not automatically make a multi-method or multi-step operation atomic.

Introduce the Java Memory Model (JMM) through **happens-before**: program order and synchronization actions establish ordering constraints on which writes may be observed. Examples include unlocking and subsequently locking the same monitor, volatile writes and reads of the same field, and thread start/join relationships. The JMM paper is useful for motivation and the relationship to sequential consistency; use the JLS for current normative wording.[^16][^18]

### Defect taxonomy and consequences

The outline does not yet specify which defects the thesis will attempt to find.[^0] State an explicit scope before evaluating tools. A useful taxonomy separates memory visibility, operation semantics, and progress failures; categories can overlap:

| Category | What to explain | Consequence and scope |
|---|---|---|
| **Data race** | In Java, conflicting accesses to the same variable, at least one a write, are a data race when they are not ordered by happens-before. | Lost updates or unexpected observations are possible; a race is not itself proof that a user-visible failure occurred. Use the JLS definition, not “race condition” as a synonym.[^16][^19] |
| **Atomicity violation** | An intended multi-step operation is interleaved, although its individual reads/writes may each be protected. | A compound update can lose an operation. This can occur without a data race, so race detection alone does not cover it.[^16][^19] |
| **Ordering violation / unsafe publication** | Required protocol ordering or safe visibility of initialized state is missing. | A consumer may observe state before the intended initialization; publication defects can overlap with data races. The JLS documents special guarantees for properly constructed `final` fields, not blanket safety for all fields or later mutation.[^16][^19] |
| **Deadlock** | Threads wait on resources held by one another and cannot progress. | Affected work can stop; distinguish a possible lock-order cycle from a demonstrated deadlocked execution.[^20] |
| **Livelock and starvation** | Threads remain active but make no useful progress (livelock), or an individual thread is repeatedly denied progress (starvation). | These are progress concerns; state scheduling/fairness assumptions rather than treating a long delay as proof of indefinite starvation.[^21] |

Lu et al.’s study of 105 selected real concurrency bugs is useful for motivating atomicity and ordering categories, but its sample is not a prevalence estimate for Java software generally.[^19] Safety and progress are useful explanatory dimensions, but formal classification depends on the property being discussed; avoid implying that all deadlock formulations fit one category.[^21]

## 3. Static analysis tools

### General concepts and tradeoffs

Static analysis reasons about program representations without requiring a particular execution; testing and dynamic analysis observe selected executions. Abstract interpretation explains how a tractable abstraction can approximate program behavior, trading detail for computability.[^22] For concurrent Java, analyses may use dataflow, points-to/alias information, locksets, or happens-before reasoning. Eraser and FastTrack are helpful contrasts for dynamic lockset and happens-before analyses: their observed-trace coverage is not coverage of every input, path, or schedule.[^24][^25]

Explain soundness and precision **relative to a stated property, model, and assumptions**. A sound over-approximation may report infeasible possibilities; practical bug finders may choose tradeoffs that miss some defects to control cost or noise. A warning is not automatically a confirmed bug, and no warning is not a proof unless the analysis’s guarantees justify that conclusion.[^22][^29]

### CodeQL

Introduce CodeQL as a query-based static-analysis platform: it extracts a database from source and runs queries over the program model. Query suites determine which checks run, and the Java libraries provide program and data-flow abstractions.[^26][^27] Use representative concurrency checks—such as unsafe double-checked locking, unsafe publication, an unreleased lock, or a time-of-check/time-of-use race—to show the kinds of patterns the catalog addresses.[^28]

Be explicit that documented query coverage is **not** an exhaustive Java race/deadlock verifier. Some concurrency queries are included only in the distinct `java-code-quality.qls` suite, while others appear in security/quality suites; do not assume all relevant checks run by default. CodeQL precision metadata describes expected true-positive proportion, not recall or a completeness guarantee.[^26][^29] Record the CodeQL version and suite when describing an experiment because query catalogs and selection change.

### Infer and RacerD

Explain Infer’s workflow as capturing compiled files and analyzing the resulting representation; the Java example invokes Infer around `javac`. Infer’s RacerD analysis uses compositional method summaries to find likely races, including unprotected shared-state accesses.[^30][^31] Its peer-reviewed paper is the strongest primary source for design and evaluation; deployment results reported by the authors should not be presented as independent or universal precision/recall estimates.[^31]

RacerD is deliberately selective: its documented limitations include missed cases involving aliasing, escaping local objects, accesses protected by different locks, and assumptions about ownership; it does not generally reason about weak-memory `volatile` behavior or check atomicity and check-then-act bugs.[^32] Infer’s separate Starvation checker has Java support, but its documented issue patterns are not a general proof of deadlock- or starvation-freedom.[^30] This distinction matters when comparing tools: **RacerD’s race scope and CodeQL’s catalog patterns are not interchangeable bug taxonomies.**

## Suggested reading order

1. Brown et al. and Vaswani et al. for model/generation foundations; Chen et al. for a concrete code-training example.[^1][^2][^3]
2. ReAct and SWE-agent for the agent/harness concept, followed by professional workflow observations for evidence of actual use.[^8][^9][^12][^13]
3. Goetz et al. and JLS Chapter 17 for thread safety and Java semantics; Lu et al. for real-bug categories.[^15][^16][^19]
4. Cousot & Cousot for analysis foundations, then the original RacerD paper and current CodeQL/Infer documentation for tool-specific scope.[^22][^26][^30][^31]

## Confidence assessment

**High confidence:** The recommended Java definitions and memory-model discussion are grounded in the JLS; the Goetz thread-safety definition is a recognized textbook formulation; and the included CodeQL/Infer scope and limitations are grounded in their official documentation and primary RacerD work.[^15][^16][^28][^30][^31][^32]

**Qualified confidence:** Professional-use findings come from recent observational, survey, or selected trace samples, often small or nonrepresentative. CONCUR and some recent agent studies are preprints; use them as emerging evidence and identify their methods and limitations.[^5][^8][^9][^10]

**Assumptions / open decisions:** The outline says the subject is Java and names CodeQL and Infer, so this report prioritizes Java-specific sources. It does not settle the thesis’s exact target defect set, Java version, analyzer versions/query suites, or whether the study counts races only or also atomicity, ordering, and progress failures. Fix those choices before making claims about analyzer effectiveness.[^0]

## Footnotes

[^0]: `C:\Users\tti\notes\thesis\background.md:1-34` (local outline). The outline asks for LLM structure and harnesses, Java concurrency and errors, and static analysis including CodeQL and Infer.
[^1]: Tom B. Brown et al., “Language Models are Few-Shot Learners,” *NeurIPS* 33 (2020), [publisher record](https://proceedings.neurips.cc/paper/2020/hash/1457c0d6bfcb4967418bfb8ac142f64a-Abstract.html), [full text](https://arxiv.org/html/2005.14165v4).
[^2]: Ashish Vaswani et al., “Attention Is All You Need,” *NeurIPS* 30 (2017), [publisher record](https://proceedings.neurips.cc/paper/2017/hash/3f5ee243547dee91fbd053c1c4a845aa-Abstract.html), [full text](https://arxiv.org/html/1706.03762v7#S3).
[^3]: Mark Chen et al., “Evaluating Large Language Models Trained on Code,” [arXiv:2107.03374](https://doi.org/10.48550/arXiv.2107.03374), 2021.
[^4]: Long Ouyang et al., “Training Language Models to Follow Instructions with Human Feedback,” *NeurIPS* 35 (2022), [DOI](https://doi.org/10.52202/068431-2011), [arXiv](https://arxiv.org/abs/2203.02155).
[^5]: Jue Huang, Tarek Mahmud, Corina Pasareanu, and Guowei Yang, “CONCUR: Benchmarking LLMs for Concurrent Code Generation,” [arXiv:2603.03683](https://doi.org/10.48550/arXiv.2603.03683), 2026 preprint.
[^6]: Catherine Xia and Manar H. Alalfi, “Taught by the Flawed: How Dataset Insecurity Breeds Vulnerable AI Code,” [arXiv:2511.09879](https://doi.org/10.48550/arXiv.2511.09879), 2025 preprint; small security-focused experiment, not evidence about Java concurrency defects.
[^7]: R. Khojah et al., “Beyond Code Generation: An Observational Study of ChatGPT Usage in Software Engineering Practice,” FSE 2024, [DOI](https://doi.org/10.1145/3660788), [full text](https://arxiv.org/html/2404.14901v2).
[^8]: R. Huang et al., “Professional Software Developers Don’t Vibe, They Control: AI Agent Use for Coding in 2025,” [arXiv:2512.14012v2](https://arxiv.org/html/2512.14012v2), 2026 preprint.
[^9]: Y.-H. Chou et al., “Developers as Managers of AI Agents: A Workplace Shadowing Study,” [arXiv:2610.33588](https://arxiv.org/html/2610.33588v1), 2026 preprint.
[^10]: N. Tang et al., “Programming by Chat: A Large-Scale Behavioral Analysis of 11,579 Real-World AI-Assisted IDE Sessions,” *ASE 2026*, [DOI](https://doi.org/10.1145/3832783.3834377), [full text](https://arxiv.org/html/2604.00436v2).
[^11]: W. Takerngsaksiri et al., “Human-In-the-Loop Software Development Agents,” ICSE-SEIP 2025, [DOI](https://doi.org/10.1109/ICSE-SEIP66354.2025.00036), [full text](https://arxiv.org/html/2411.12924v2).
[^12]: Shunyu Yao et al., “ReAct: Synergizing Reasoning and Acting in Language Models,” ICLR 2023, [arXiv](https://arxiv.org/html/2210.03629v3).
[^13]: John Yang et al., “SWE-agent: Agent-Computer Interfaces Enable Automated Software Engineering,” 2024, [arXiv](https://arxiv.org/html/2405.15793v3).
[^14]: Carlos E. Jimenez et al., “SWE-bench: Can Language Models Resolve Real-world GitHub Issues?,” ICLR 2024, [proceedings record](https://proceedings.iclr.cc/paper_files/paper/2024/hash/edac78c3e300629acfe6cbe9ca88fb84-Abstract.html).
[^15]: Brian Goetz et al., *Java Concurrency in Practice*, 1st ed. (Addison-Wesley, 2006), ch. 2, §2.1, [publisher](https://www.pearson.com/en-us/subject-catalog/p/java-concurrency-in-practice/P200000009374/9780321349606), [chapter excerpt](https://public.dhe.ibm.com/software/dw/java/j-goetzbookchapter2.pdf).
[^16]: James Gosling et al., *The Java Language Specification*, Java SE 25 ed. (2025), Chapter 17, [Threads and Locks](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html), especially §§17.1, 17.4.1–17.4.5, 17.5.
[^17]: Oracle, *Java SE 25 API Specification*, [`java.util.concurrent`](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html) and [`java.util.concurrent.atomic`](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/package-summary.html).
[^18]: Jeremy Manson, William Pugh, and Sarita V. Adve, “The Java Memory Model,” POPL 2005, pp. 378–391, [DOI](https://doi.org/10.1145/1040305.1040336), [paper](https://rsim.cs.illinois.edu/Pubs/popl05.pdf).
[^19]: Shan Lu et al., “Learning from Mistakes: A Comprehensive Study on Real World Concurrency Bug Characteristics,” ASPLOS XIII (2008), pp. 329–339, [DOI](https://doi.org/10.1145/1346281.1346323), [paper](https://pages.cs.wisc.edu/~shanlu/paper/asplos122-lu.pdf); Robert H. B. Netzer and Barton P. Miller, “What Are Race Conditions? Some Issues and Formalizations,” *ACM Letters on Programming Languages and Systems* 1(1) (1992), pp. 74–88, [DOI](https://doi.org/10.1145/130616.130623).
[^20]: Oracle, “Deadlock,” [Java Concurrency Tutorial](https://docs.oracle.com/javase/tutorial/essential/concurrency/deadlock.html); JLS §17.1, cited in [^16].
[^21]: Oracle, “Starvation and Livelock,” [Java Concurrency Tutorial](https://docs.oracle.com/javase/tutorial/essential/concurrency/starvelive.html); Bowen Alpern and Fred B. Schneider, “Defining Liveness,” *Information Processing Letters* 21(4) (1985), pp. 181–185, [DOI](https://doi.org/10.1016/0020-0190(85)90056-0).
[^22]: Patrick Cousot and Radhia Cousot, “Abstract Interpretation: A Unified Lattice Model for Static Analysis of Programs by Construction or Approximation of Fixpoints,” POPL 1977, [DOI](https://doi.org/10.1145/512950.512973).
[^23]: Mayur Naik, Alex Aiken, and John Whaley, “Effective Static Race Detection for Java,” PLDI 2006, pp. 308–319, [DOI](https://doi.org/10.1145/1133981.1134018), [paper](https://suif.stanford.edu/~jwhaley/papers/pldi06.pdf).
[^24]: Stefan Savage et al., “Eraser: A Dynamic Data Race Detector for Multithreaded Programs,” *ACM Transactions on Computer Systems* 15(4) (1997), pp. 391–411, [DOI](https://doi.org/10.1145/265924.265927).
[^25]: Cormac Flanagan and Stephen N. Freund, “FastTrack: Efficient and Precise Dynamic Race Detection,” PLDI 2009, [DOI](https://doi.org/10.1145/1543135.1542490).
[^26]: GitHub, [CodeQL query suites](https://docs.github.com/en/code-security/concepts/code-scanning/codeql/codeql-query-suites#built-in-codeql-query-suites); [CodeQL overview](https://codeql.github.com/docs/codeql-overview/about-codeql/#codeql-analysis).
[^27]: GitHub, [CodeQL library for Java](https://codeql.github.com/docs/codeql-language-guides/codeql-library-for-java/#summary-of-the-library-classes); [Java data flow](https://codeql.github.com/docs/codeql-language-guides/analyzing-data-flow-in-java/#global-data-flow).
[^28]: CodeQL Java query help: [unsafe double-checked locking](https://codeql.github.com/codeql-query-help/java/java-unsafe-double-checked-locking/), [safe publication](https://codeql.github.com/codeql-query-help/java/java-safe-publication/), [unreleased lock](https://codeql.github.com/codeql-query-help/java/java-unreleased-lock/), [TOCTOU race](https://codeql.github.com/codeql-query-help/java/java-toctou-race-condition/).
[^29]: GitHub, [CodeQL query metadata and precision](https://docs.github.com/en/code-security/codeql-cli/using-the-advanced-functionality-of-the-codeql-cli/metadata-for-codeql-queries#metadata-properties).
[^30]: Meta, [Infer workflow, v1.3.0](https://fbinfer.com/docs/infer-workflow/); [Starvation checker, v1.3.0](https://fbinfer.com/docs/checker-starvation/).
[^31]: Sam Blackshear, Nikos Gorogiannis, Peter W. O’Hearn, and Ilya Sergey, “RacerD: Compositional Static Race Detection,” *Proceedings of the ACM on Programming Languages* 2, OOPSLA (2018), article 144, [DOI](https://doi.org/10.1145/3276514).
[^32]: Meta, [RacerD documentation](https://github.com/facebook/infer/blob/2ebceff7ce3c93480bbc0e8d09d11aeec53595d8/infer/documentation/checkers/RacerD.md) at indexed commit `2ebceff7ce3c93480bbc0e8d09d11aeec53595d8`; Nikos Gorogiannis, Peter W. O’Hearn, and Ilya Sergey, “A True Positives Theorem for a Static Race Detector,” POPL 2019, [DOI](https://doi.org/10.1145/3290370), [extended version](https://arxiv.org/abs/1811.03503).
