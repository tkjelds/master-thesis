# Discussion chapter — organization and order

**Scope:** Organization and transitions only, based on `thesis/chapters/discussion.tex`, `thesis/chapters/introduction.tex`, and `thesis/main.tex`.

**Chapter role:** `main.tex` places Discussion after Results and before Conclusion. Its role is to interpret the observed outcomes in relation to the research questions and prior work, rather than report new results.

**Current sequence:** Code quality and reported concurrency errors; clients and models; error distribution compared with related work; ConCur comparison; correctness of generated classes. The Discussion opening previews this exact sequence.

**Assessment and suggested order:** The current sequence is understandable, but it moves from RQ.2 to RQ.3, then back to RQ.1-related comparisons, so it is not organized around the research questions. A clearer sequence would group the two external comparisons with the reported-findings discussion, then proceed through the remaining questions:

1. **Distribution of errors compared with related work** — open with the central reported-finding outcome and position it against prior work (RQ.1).
2. **ConCur benchmark comparison** — follow as a distinct cross-benchmark comparison; transition by noting that the benchmark measures are not necessarily identical.
3. **Relationship between code quality and reported concurrency errors** — move here to interpret the relationship between reported findings and Sokrates structural metrics (RQ.2).
4. **Clients and models** — close the main RQ sequence with the harness/API comparison (RQ.3).
5. **Correctness of generated classes** — retain as a brief synthesis only if it adds an interpretation beyond those sections; it is not clearly mapped to an explicit research question as currently formulated.

The introduction's thesis roadmap describes Discussion generally as interpreting results in relation to the questions and prior work, so it does not conflict with this proposed order. The Discussion chapter's own opening does specify the present sequence and should be revised if the order changes.

**Coverage note:** The introduction also states RQ.4 on analysis-pipeline runtime, but no current Discussion section addresses it. If Results reports an outcome for RQ.4, add a short interpretation section (for example, after the main RQ sections); otherwise clarify the scope of that question elsewhere. The “Correctness of generated classes” section should not substitute for RQ.4.
