# 30 sources: static analysis tools for concurrency analysis

Ranked by relevance to the thesis (Infer and CodeQL on LLM-generated concurrent Java). Sources were checked via paper, DOI or repository pages. Some ACM, IEEE and MDPI pages blocked automated access, so for those only DOI metadata was checked. Check venue details before adding to the `.bib`.

## The "five tools" paper you remember

No paper matched all of: five static tools, Java concurrency bugs, modern tools. Best candidates:

- **#5 Alqaradaghi and Kozsik (IEEE Access 2024)** benchmarks five tools: **Infer, SonarQube, SpotBugs, Find Security Bugs, PMD**. It is on Java security (Juliet), not concurrency. It is the best match if you remember Infer in the set.
- **#6 Rutar et al. (ISSRE 2004)** compares five tools: Bandera, ESC/Java 2, FindBugs, JLint, PMD. It is general bug finding.
- **#7 Al Mamun et al. (2010)** is the closest concurrency-specific comparison, but covers four tools: Coverity, Jtest, FindBugs, JLint.

## Ranked list

### Infer and CodeQL for concurrency (1–3, 13, 18, 30)

1. **RacerD: Compositional Static Race Detection.** Blackshear, Gorogiannis, O'Hearn, Sergey. OOPSLA 2018 (PACMPL). [doi:10.1145/3276514](https://doi.org/10.1145/3276514). Infer's compositional Java race detector and its industrial deployment. It prioritises actionable findings over proving race freedom.
2. **Scalable Thread-Safety Analysis of Java Classes with CodeQL.** Jåtten, Jørgensen, Petersen, Pardo. arXiv 2025. [arXiv:2509.02022](https://arxiv.org/abs/2509.02022). Encodes thread-safety properties as CodeQL queries and runs them on millions of Java classes. It is the closest source for interpreting CodeQL findings.
3. **A Compositional Deadlock Detector for Android Java.** Brotherston, Brunet, Gorogiannis, Kanovich. ASE 2021. [doi:10.1109/ASE51524.2021.9678572](https://doi.org/10.1109/ASE51524.2021.9678572). The Infer Starvation/deadlock analysis, deployed at Meta.

### Tool comparisons (4–9)

4. **Security and Quality in LLM-Generated Code: A Multi-Language, Multi-Model Analysis.** Kharma, Choi, Alkhanafseh, Mohaisen. IEEE TDSC 2026. [arXiv:2502.01853](https://arxiv.org/abs/2502.01853). CodeQL and SonarQube on LLM-generated code, including Java. The methodology is close to yours but not concurrency-focused.
5. **Comprehensive Evaluation of Static Analysis Tools for Their Performance in Finding Vulnerabilities in Java Code.** Alqaradaghi, Kozsik. IEEE Access 2024. [doi:10.1109/ACCESS.2024.3389955](https://doi.org/10.1109/ACCESS.2024.3389955). Five-tool benchmark including Infer (see above).
6. **A Comparison of Bug Finding Tools for Java.** Rutar, Almazan, Foster. ISSRE 2004. [doi:10.1109/ISSRE.2004.1](https://doi.org/10.1109/ISSRE.2004.1). Five-tool classic comparison.
7. **Comparing Four Static Analysis Tools for Java Concurrency Bugs.** Al Mamun, Khanam, Grahn, Feldt. 3rd Swedish Workshop on Multi-Core Computing, 2010. [record](https://swepub.kb.se/bib/swepub:oai:DiVA.org:bth-7470?language=en). Concurrency-specific comparison using bug patterns.
8. **How Good is Static Analysis at Finding Concurrency Bugs?** Kester, Mwebesa, Bradbury. SCAM 2010. [doi:10.1109/SCAM.2010.26](https://doi.org/10.1109/SCAM.2010.26); [PDF](https://www.sqrlab.ca/papers/SCAM2010.pdf). FindBugs, JLint and Chord on 12 programs, with spurious-warning analysis. The DOI ends in `.26`, not `.17`, which an earlier repo note had wrong (`research_notes/can-you-look-at-static-analysis-tools-for-java-con.md`).
9. **JaConTeBe: A Benchmark Suite of Real-World Java Concurrency Bugs.** Lin, Marinov, Zhong, Chen, Zhao. ASE 2015. [doi:10.1109/ASE.2015.87](https://doi.org/10.1109/ASE.2015.87); [PDF](https://mir.cs.illinois.edu/marinov/publications/LinETAL15JaConTeBe.pdf). 47 real bugs and an evaluation of detection tools.

### Related Java race/deadlock analyses and Infer ecosystem (10–18, 30)

10. **SWORD: A Scalable Whole Program Race Detector for Java.** Li, Liu, Huang. ICSE Companion 2019. [doi:10.1109/ICSE-Companion.2019.00042](https://doi.org/10.1109/ICSE-Companion.2019.00042). A whole-program contrast to RacerD.
11. **Hippodrome: Data Race Repair Using Static Analysis Summaries.** Costea et al. TOSEM 2023. [arXiv:2108.02490](https://arxiv.org/abs/2108.02490). Repairs for RacerD-style races.
12. **A True Positives Theorem for a Static Race Detector.** Gorogiannis, O'Hearn, Sergey. POPL 2019. [doi:10.1145/3290370](https://doi.org/10.1145/3290370). Formal guarantees for a RacerD-like analysis, under assumptions.
13. **Scaling Static Analyses at Facebook.** Distefano, Fähndrich, Logozzo, O'Hearn. CACM 2019. [doi:10.1145/3338112](https://doi.org/10.1145/3338112). Deployment context for Infer.
14. **ThreadSafe: Static Analysis for Java Concurrency.** Atkey, Sannella. ECEASST 2015. [doi:10.14279/tuj.eceasst.72.1025](https://doi.org/10.14279/tuj.eceasst.72.1025). A commercial Java concurrency analyser.
15. **Effective Static Race Detection for Java.** Naik, Aiken, Whaley. PLDI 2006. [doi:10.1145/1133981.1134018](https://doi.org/10.1145/1133981.1134018). Foundational whole-program race detection (Chord).
16. **Practical Static Race Detection for Java Parallel Loops.** Radoi, Dig. ISSTA 2013. [doi:10.1145/2483760.2483765](https://doi.org/10.1145/2483760.2483765). Races in library-level parallel abstractions.
17. **Comparison of Static Analysis Tools for Finding Concurrency Bugs.** Manzoor, Munir, Moayyed. ISSRE Workshops 2012. [doi:10.1109/ISSREW.2012.28](https://doi.org/10.1109/ISSREW.2012.28). CheckThread, RacerX, RELAY and others.
18. **From Thread to Pool: Modeling and Static Detection of Thread Pool Misuses in Java Programs.** Cui et al. ASE 2026. [doi:10.1145/3832783.3837508](https://doi.org/10.1145/3832783.3837508). PoolGuard, compared against Infer and SpotBugs.

### LLMs and concurrency (19–24)

19. **CONCUR: Benchmarking LLMs for Concurrent Code Generation.** Huang, Mahmud, Păsăreanu, Yang. PACMSE 2026. [arXiv:2603.03683](https://arxiv.org/abs/2603.03683). The closest benchmark, already cited in the thesis as `huang2026concur`.
20. **Precise LLM-based Semantic Slicing for Deadlock Detection in Concurrent Java Programs.** Martin, Podorozhny, Ahmed. ICPC 2026. [doi:10.1145/3794763.3794793](https://doi.org/10.1145/3794763.3794793). LLM slicing combined with JPF.
21. **Concurrency Bug Detection via Static Analysis and Large Language Models.** Feng et al. Future Internet 2025. [doi:10.3390/fi17120578](https://doi.org/10.3390/fi17120578). ConSynergy: static analysis, LLMs and formal verification.
22. **Generative Reasoning vs. Conventional Analysis: How Well Do LLMs Detect Data Races in Concurrent Programs?** Liao et al. Internetware 2026. [doi:10.1145/3834680.3834692](https://doi.org/10.1145/3834680.3834692). LLMs versus conventional analysis.
23. **Data Race Detection Using Large Language Models.** Chen et al. SC Workshops 2023. [arXiv:2308.07505](https://arxiv.org/abs/2308.07505). OpenMP/DataRaceBench, not Java.
24. **DataRaceBench V1.4.1 and DataRaceBench-ML V0.1.** Chen et al. arXiv 2023. [arXiv:2308.08473](https://arxiv.org/abs/2308.08473). C/C++ race benchmark, useful for evaluation design only.

### General static analysis and generated-code quality (25–29)

25. **Comparison and Evaluation on Static Application Security Testing (SAST) Tools for Java.** Li et al. ESEC/FSE 2023. [doi:10.1145/3611643.3616262](https://doi.org/10.1145/3611643.3616262). Seven tools on synthetic and real benchmarks.
26. **A Critical Comparison on Six Static Analysis Tools: Detection, Agreement, and Precision.** Lenarduzzi et al. JSS 2023. [doi:10.1016/j.jss.2022.111575](https://doi.org/10.1016/j.jss.2022.111575). Low overlap between tools. Not concurrency-specific.
27. **Navigating the Concurrency Landscape: A Survey of Race Condition Vulnerability Detectors.** Upadhyay, Laxmi, Naval. arXiv 2023. [arXiv:2312.14479](https://arxiv.org/abs/2312.14479). Survey and taxonomy.
28. **Bugs in Large Language Models Generated Code: An Empirical Study.** Tambon et al. EMSE 2025. [arXiv:2403.08937](https://arxiv.org/abs/2403.08937). Bug taxonomy for generated code.
29. **No Need to Lift a Finger Anymore? Assessing the Quality of Code Generation by ChatGPT.** Liu, Tang, Luo, Zhou, Zhang. TSE 2024. [arXiv:2308.04838](https://arxiv.org/abs/2308.04838). Multi-dimensional quality evaluation of generated code.

### Industry report (30)

30. **An Open Source Compositional Deadlock Detector for Android Java.** Gorogiannis. Meta Engineering blog, 2022. [article](https://engineering.fb.com/2022/03/08/android/deadlock-detector-for-android-java/). Deployment figures that complement #3.
