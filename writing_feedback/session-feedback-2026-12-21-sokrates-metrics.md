# Feedback: Background — “Software quality metrics” > “Sokrates”

**Scope:** `thesis/chapters/background.tex`, checked against RQ.2 in `introduction.tex` and the Sokrates measurement description in `methodology.tex`. The feedback is limited to this subsection; it does not address unrelated edits.

## Suggested direction

Replace the table with a short set of paragraphs that introduces the four concepts in RQ.2: lines of code, a unit, unit size, and conditional (McCabe) complexity. Keep the account conceptual. RQ.2 names lines of code, mean unit size, and mean conditional complexity; unit is the necessary term to explain the latter two. The current table also includes unit count, which is not listed in RQ.2. Either omit it from this Background explanation or briefly identify it as a supplementary structural measure, rather than implying it is one of the RQ.2 metrics.

A possible paragraph order is:

1. Explain that lines of code indicate source-code size, measured in lines, but do not by themselves establish quality: size depends on the task and does not show whether behavior is correct or well structured.
2. Define a unit as an individual method-like block of code. For Java, the Methodology says the analysis records methods and constructors; use that consistent term, while leaving the exact extraction and aggregation procedure there.
3. Define unit size as the lines of code in a unit. Larger units can indicate that more behavior is concentrated in one place and may make comprehension or testing harder, but this is a tendency, not a universal conclusion about maintainability.
4. Define conditional complexity as the McCabe index for a unit: a numeric, dimensionless measure of control-flow complexity based on the number of linearly independent paths. Higher values can indicate more paths to consider and potentially greater testing effort; they are not, on their own, evidence of defects or poor quality.

This sequence would clarify what each metric measures and what it can theoretically indicate, without treating Sokrates measures as direct quality scores. If mentioning that these metrics do not measure correctness, keep it as a brief conceptual boundary; the thesis-specific interpretation alongside correctness outcomes belongs in Discussion.

## Background–Methodology boundary

The subsection currently describes the pipeline (“each generated solution is analysed in isolation”), extraction from Sokrates output, and how Sokrates parses files and computes file/unit metrics. These are study-specific implementation or measurement details and fit better in Methodology, which already explains per-file analysis, what counts as a unit for this study, and storage of totals, maxima, and means.

Keep Background focused on what the concepts and tool outputs mean in general. A short Sokrates introduction is appropriate, but avoid duplicating the operational details from Methodology. The current claim that a unit is “a method or function” should also be reconciled with Methodology’s Java-specific definition of “a method or a constructor.”

The final statements that the metrics are not independent, should be compared relative to size, and are interpreted together with correctness results mix conceptual caution with study-specific interpretation. A concise caveat that size and complexity are related can remain if supported; move the thesis-specific interpretation to Discussion or explain the analysis choices in Methodology.

## Citation check

- The existing `\cite{sokrates}` source is Sokrates’ official homepage. It supports describing Sokrates as free/open-source software analytics and confirms that its reports include size, unit size, and conditional complexity. The checked page does not define the exact meaning of a Java unit, establish the pipeline’s parsing behavior, or substantiate the more specific label “static analysis tool.” Use Methodology for this thesis’s operational unit definition and avoid attributing undocumented details to the homepage.
- `\cite{mccabe1976complexity}` is attached to the McCabe definition. The Crossref record confirms the cited article and bibliographic details, but the IEEE page did not expose the article text during this check. The citation is appropriate to retain for the established McCabe concept; ensure the final wording accurately distinguishes independent paths from a general claim about the probability of defects.
- `\cite{visser2016building}` is attached to the claim that long units are harder to understand and test and thereby reduce maintainability. The cited book is identified in the bibliography, but its publisher page was inaccessible during this check, so I could not verify that it supports this exact claim. Check the relevant passage before retaining the causal wording. Without that verification, use qualified language (“may make”) and cite a source that directly supports the relationship.
- The general point that source-code metrics are indicators rather than direct observations of quality is already cited to Fenton and Bieman. This provides a useful basis for qualifying the claims, but does not by itself establish every specific relationship between unit size, complexity, maintainability, testing effort, and defects.

No sources or quotations have been added.
