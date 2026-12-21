# Related-works findings: surveys, coding benchmarks, harnesses

All entries below were checked against the arXiv API (title, first author, year, ID). Venue and DOI fields are from memory and need checking on the publisher page or Google Scholar before you add them to the `.bib`. Where I give a venue, it is the one I expect. Every arXiv ID is verified. Items marked **(2026)** are very recent preprints, so check their status.

## 0. Sources in `related_works_candidates.md` I would cite

Human-written: Sources that should be included in bib: Humaneval one, Swe-bench, Concur, classeval, ,https://proceedings.iclr.cc/paper_files/paper/2025/file/e4a46394ba5378b3f9a186a5b4c650d1-Paper-Conference.pdf, https://dl.acm.org/doi/pdf/10.1145/3641289, https://arxiv.org/pdf/2508.15361? , https://arxiv.org/pdf/2406.12655?

Core, cite these:

| # | Paper | Where | Why |
|---|-------|-------|-----|
| 1 | HumanEval / Codex (Chen et al.) | A | Base for functional-correctness benchmarks. |
| 2 | EvalPlus (Liu et al.) | A | Shows that weak tests overstate correctness. This supports using static analysis as a second signal. |
| 3 | SWE-bench (Jimenez et al.) | A | The standard agentic benchmark. |
| 4, 5 | SWE-bench-java, Multi-SWE-bench | A | Java coverage in agentic benchmarks. |
| 6 | Ouyang et al., non-determinism of ChatGPT | A | Motivates repeated runs. |
| 7 | CONCUR (Huang et al. 2026) | B | Closest prior work. Position yourself against it. |
| 9 | DataRaceBench | B | Concurrency ground-truth precedent. |
| 15, 17 | ClassEval, JavaBench | C | Class-level and Java task granularity. |
| 24 | Tambon et al., bugs in LLM code | E | Bug taxonomy. |
| 25 | Security and Quality in LLM-Generated Code | E | Static-analysis methodology close to yours. |
| 28, 29 | Smells by LLMs and agents; Scaffold Effect | F | Direct support for RQ3. |

Cite only if space permits: #8, #10-#14 (parallel code in HPC and education), #18-#23 (static-analysis comparisons), #26-#27, #30. #16 duplicates #15, so cite one of them.

## 1. General surveys on LLM benchmarks / evaluation (Section A, first part)

| Paper | Year / venue | arXiv | Use |
|-------|--------------|-------|-----|
| Chang et al., *A Survey on Evaluation of Large Language Models* | 2023 arXiv; ACM TIST 2024 | 2307.03109 | The most cited general survey. It covers what, where and how to evaluate. Use it as the main reference. |
| Guo et al., *Evaluating Large Language Models: A Comprehensive Survey* | 2023 arXiv | 2310.19736 | Splits evaluation into knowledge, alignment and safety. Use as a second general reference. |
| Ni et al., *A Survey on Large Language Model Benchmarks* | 2025 arXiv | 2508.15361 | Newest survey. It covers benchmark problems such as data contamination and saturation. |
| Liang et al., *Holistic Evaluation of Language Models* (HELM) | 2022 arXiv; TMLR 2023 | 2211.09110 | Argues for multi-metric evaluation, not accuracy alone. This matches your multi-metric analysis (bugs, structure, runtime). |
| Srivastava et al., *Beyond the Imitation Game* (BIG-bench) | 2022 arXiv; TMLR 2023 | 2206.04615 | Example of a broad collaborative benchmark. |
| Hendrycks et al., *Measuring Massive Multitask Language Understanding* (MMLU) | 2020 arXiv; ICLR 2021 | 2009.03300 | The standard knowledge benchmark, a typical example of a "general" benchmark. |

Suggested framing: general surveys (Chang, Guo, Ni) show the field is large and has known problems (contamination, saturation). HELM argues for several metrics. Then narrow to code.

## 2. Code-specific surveys and reviews

| Paper | Year / venue | arXiv | Use |
|-------|--------------|-------|-----|
| Jiang et al., *A Survey on Large Language Models for Code Generation* | 2024 arXiv | 2406.00515 | Overview of code LLMs and their benchmarks. |
| Paul et al., *Benchmarks and Metrics for Evaluations of Code Generation: A Critical Review* | 2024 arXiv | 2406.12655 | Critical look at code benchmarks and metrics. This is the best fit for the transition into the coding-benchmark section. |
| Liu et al., *Large Language Model-Based Agents for Software Engineering: A Survey* | 2024 arXiv | 2409.02977 | Agent survey for SE. Use it for harness/agent background. |

## 3. Coding benchmarks by what they test

The table groups benchmarks by skill, so you can show that benchmarks measure different abilities.

| Skill tested | Benchmark | Year / venue | arXiv | Note |
|--------------|-----------|--------------|-------|------|
| Function synthesis from docstring | HumanEval (Chen et al.) | 2021 | 2107.03374 (in your candidates) | Unit tests, pass@k. |
| Function synthesis, entry-level | MBPP, *Program Synthesis with LLMs* (Austin et al.) | 2021 | 2108.07732 | Short Python tasks. |
| Competitive programming | APPS (Hendrycks et al.) | 2021, NeurIPS D&B | 2105.09938 | Harder algorithmic tasks. |
| Competitive programming | AlphaCode / CodeContests (Li et al.) | 2022, Science | 2203.07814 | Contest-level problems. |
| Task suite across code tasks | CodeXGLUE (Lu et al.) | 2021, NeurIPS D&B | 2102.04664 | Understanding and generation tasks in many languages. |
| Data-science, library use | DS-1000 (Lai et al.) | 2022, ICML 2023 | 2211.11501 | Realistic library use, with perturbation against memorisation. |
| Complex instructions, many function calls | BigCodeBench (Zhuo et al.) | 2024, ICLR 2025 | 2406.15877 | Library-heavy, more realistic than HumanEval. |
| Pragmatic, repo-context generation | CoderEval (Yu et al.) | 2023 | 2302.00288 | Non-standalone functions that depend on context. |
| Class-level generation | ClassEval (Du et al.) | 2023 | 2308.01861 (in your candidates) | Matches your granularity. |
| Repository-level completion | RepoBench (Liu et al.) | 2023, ICLR 2024 | 2306.03091 | Cross-file context. |
| Library generation from scratch | Commit0 (Zhao et al.) | 2024 | 2412.01769 | Whole library from a spec. |
| Code reasoning / execution prediction | CRUXEval (Gu et al.) | 2024, ICML | 2401.03065 | Predict output or input. Tests understanding, not writing. |
| Debugging / bug finding | DebugBench (Tian et al.) | 2024, ACL Findings | 2401.04621 | Bugs across languages (C++, Java, Python), several bug types. |
| Bug fixing / instruction tuning | HumanEvalFix in OctoPack (Muennighoff et al.) | 2023, ICLR 2024 | 2308.07124 | Repair of injected bugs, across 6 languages including Java. |
| Program repair leaderboard | RepairBench (Silva and Monperrus) | 2024 | 2409.18952 | Repair of real bugs (Defects4J, GitBug-Java) for frontier models. Java based. |
| Real issue resolution (agentic) | SWE-bench (Jimenez et al.) | 2024, ICLR | 2310.06770 (in your candidates) | Real GitHub issues. |
| Harder, long-horizon issue resolution | SWE-Bench Pro (Deng et al.) | 2025 | 2509.16941 | Long-horizon tasks, aimed at contamination and saturation. |
| Contamination-free, holistic | LiveCodeBench (Jain et al.) | 2024, ICLR 2025 | 2403.07974 | New problems over time. Covers generation, self-repair, test-output prediction and code execution. Very good as an example of "different ways to test". |

Suggested paragraph structure for the section:
1. Generation: HumanEval, MBPP, then EvalPlus (stronger tests).
2. Harder or more realistic generation: APPS/CodeContests, BigCodeBench, DS-1000.
3. Class and repository level: ClassEval, JavaBench, CoderEval, RepoBench, Commit0.
4. Understanding and reasoning: CRUXEval.
5. Repair and debugging: DebugBench, HumanEvalFix, RepairBench.
6. Issue resolution by agents: SWE-bench, SWE-bench-java, Multi-SWE-bench, SWE-Bench Pro.
7. Holistic and contamination-aware: LiveCodeBench.

Then state the gap: almost all of these check functional correctness through tests, and none targets concurrency bugs found by static analysis (CONCUR is the closest).

## 4. Harnesses / scaffolds

| Paper | Year / venue | arXiv | Use |
|-------|--------------|-------|-----|
| Yang et al., *SWE-agent: Agent-Computer Interfaces Enable Automated Software Engineering* | 2024, NeurIPS | 2405.15793 | Shows that the interface (the harness) changes agent performance. The central citation for "harness matters". |
| Wang et al., *OpenHands: An Open Platform for AI Software Developers as Generalist Agents* | 2024, ICLR 2025 | 2407.16741 | Open platform with agent harness. |
| Xia et al., *Agentless: Demystifying LLM-based Software Engineering Agents* | 2024 | 2407.01489 | Counterpoint: a simple non-agentic pipeline can match agents. Useful for RQ3 (API vs. harness). |
| Zhang et al., *AutoCodeRover: Autonomous Program Improvement* | 2024, ISSTA | 2404.05427 | Agent with program-structure aware search. |
| Vats et al., *The Scaffold Effect in Coding Agents: Harness Choice as a Hidden Variable in Coding-Agent Evaluation* **(2026)** | 2026 | 2607.22585 | Already in your candidates (#29). Same model gives different results with different harnesses. |
| Rombaut et al., *Inside the Scaffold: A Source-Code Taxonomy of Coding Agent Architectures* **(2026)** | 2026 | 2604.03515 | Taxonomy of how coding-agent scaffolds are built. Good for defining "harness". |
| Ding et al., *OctoBench: Benchmarking Scaffold-Aware Instruction Following in Repository-Grounded Agentic Coding* **(2026)** | 2026 | 2601.10343 | Evaluates across scaffolds. |
| Ning et al., *Code as Agent Harness* **(2026)** | 2026 | 2605.18747 | Treats the harness as a research topic. |
| Buchanan et al., *Benchmarks as Software: Terminal-Bench and the Case for Continuous Benchmarks* **(2026)** | 2026 | 2611.08417 | Terminal-Bench evaluates agents in a terminal harness. Relevant because you run CLI-style tools. |
| Wong et al., *Confucius Code Agent: Scalable Agent Scaffolding for Real-World Codebases* | 2025 | 2512.10398 | Scaffolding for large codebases. |

Recommended minimum for RQ3: SWE-agent (harness matters), Agentless (counterpoint), OpenHands (open harness), Scaffold Effect (direct evidence), Liu et al. 2409.02977 (survey), plus #28 and #30 from your candidates.

## 5. Caveats

- I searched through the arXiv API, not Google Scholar directly, so citation counts and published venues are not checked. Search each title on Google Scholar and use the published version (BibTeX) when one exists.
- The 2026 entries (IDs starting 26xx) may be revised or withdrawn. Read them before citing.
- Author names are the first authors reported by arXiv. Take full author lists from the BibTeX export.
- I did not find a Terminal-Bench original paper in this search, only items about it. Look for the original release if you want to cite it.
