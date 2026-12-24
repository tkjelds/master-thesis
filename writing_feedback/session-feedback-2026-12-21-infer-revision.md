# Infer-section revision

**Placement:** Results chapter, `Concurrency` section, `Infer` subsection in `thesis/chapters/results_2.tex`.
Replace the existing finding-type and category-distribution discussion with the first paragraph below, and use the second paragraph after the Infer heatmaps.

**Source note:** The prose uses only `thesis/tables/infer_datastructure.tex`, `infer_advanced_datastructure.tex`, and `infer_novel_problem.tex`; the corresponding three CodeQL tables; and the paired Infer and CodeQL count heatmaps for Data Structures, Advanced Data Structures, and Novel Problems. No CSVs, logs, or run-specific summaries were used.

## Suggested prose

Across all reported Infer findings, read/write races accounted for 64.4\%, while unprotected writes accounted for 35.6\%.
Advanced Data Structures contributed the largest share of Infer findings (52.2\%), followed by Data Structures (26.0\%) and Novel Problems (21.8\%).
CodeQL's category distribution was more weighted toward Novel Problems (43.9\%) than Advanced Data Structures (38.0\%) or Data Structures (18.1\%).
Despite this difference, both tools had their highest mean number of findings per analyzed program in Advanced Data Structures.
CodeQL's next-highest category was Novel Problems, whereas Infer's was Data Structures.

The heatmaps show a shared zero-finding pattern across all displayed cells for four Advanced Data Structures problems: \texttt{MysteriousHashMap}, \texttt{TreeBag}, \texttt{TreeDictionary}, and \texttt{TreeSet}.
Outside this overlap, Infer shows zero findings for \texttt{queue} across the displayed Data Structures pairs, while CodeQL reports findings for that problem.
In Novel Problems, Infer also shows all-zero columns for \texttt{GomokuVersionState} and \texttt{LexicalGraphProvider}, for which CodeQL reports findings.
Infer findings are concentrated on problems such as \texttt{HierarchicalScheduler}.
Because starred cells indicate incomplete coverage, their values, including zeros, should be interpreted with that limitation in mind.
