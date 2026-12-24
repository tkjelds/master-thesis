# Reviewer feedback log — Raul PDF

## Review scope and transcription conventions

I examined the supplied renders of every page identified as annotated, PDF pages 5–20 (printed pages 4–19).
The source locations below are the current thesis files and line numbers, checked against `thesis/main.tex` and the chapter sources; the PDF's printed page/line layout is not used as a substitute for current source locations.

The log records each marked passage or comment cluster visible on those pages.
Handwriting is quoted only where I can read it with reasonable confidence.
Square-bracketed descriptions and explicit “ambiguous” labels distinguish mark placement or partial readings from certain transcription.
Circles, underlines, arrows, and cross-outs with no confidently legible written comment are reported as marks, not assigned an invented meaning.

The text in the source at `thesis/chapters/background.tex:52` is an author placeholder, not reviewer feedback.
Only the separate bracket/handwritten mark beside it is logged.
Likewise, author TODOs and `comment` environments in the source are not included as reviewer annotations.

## Introduction — `thesis/chapters/introduction.tex`

### PDF page 5 (printed page 4): market-share claim and concurrency motivation

- **Current source:** `thesis/chapters/introduction.tex:5`
- **Reviewer annotation:** The claim about Claude Code and GitHub Copilot maintaining a “large enterprise market share” is underlined, with a left-margin note that appears to read “under what? what this means?” The exact wording is uncertain.
- **Suggested improvement:** Clarify what “enterprise market share” means and support the claim with a verifiable source, or remove the unsupported market-share clause.

- **Current source:** `thesis/chapters/introduction.tex:14`
- **Reviewer annotation:** The sentence about synchronization/object-publication errors is underlined and has a positive note that appears to read, “The example in the next paragraph explains the issue well.”
- **Suggested improvement:** No change is implied by this positive annotation; retain the transition if the following testing paragraph remains adjacent.

### PDF page 6 (printed page 5): tool scope, pipeline runtime, and research questions

- **Current source:** `thesis/chapters/introduction.tex:31`
- **Reviewer annotation:** “Infer” is circled. A note above it is present but not legible enough to transcribe confidently.
- **Suggested improvement:** Make clear in the surrounding introduction what Infer contributes to the benchmark and how its role differs from CodeQL; do not infer a more specific request from the circle alone.

- **Current source:** `thesis/chapters/introduction.tex:34–37`
- **Reviewer annotation:** The runtime paragraph is bracketed, with a right-margin note. The readable fragments refer to “time” and ask a question about what is being timed; the full wording is ambiguous.
- **Suggested improvement:** State explicitly whether the runtime target concerns the whole analysis pipeline, an individual analysis job, or another unit, and explain why the cited GitHub Actions reference is comparable.

- **Current source:** `thesis/chapters/introduction.tex:40`
- **Reviewer annotation:** Beside “As such, the thesis poses the following research questions,” the left note reads, “Maybe you can also say something about the benchmark used to evaluate the RQs.” A second note appears to recommend rephrasing this lead-in to state the thesis's objective; the exact wording is partly unclear.
- **Suggested improvement:** Introduce the research questions with a concise statement of the study's objective and, if useful, a short indication that they are answered using the benchmark described later. Keep benchmark design details in Methodology.

- **Current source:** `thesis/chapters/introduction.tex:42`
- **Reviewer annotation:** RQ.1 is underlined/marked. No separate written comment can be read confidently at this item.
- **Suggested improvement:** Check that “types and amounts” communicates the intended outcomes precisely and consistently with the reported CodeQL/Infer findings.

- **Current source:** `thesis/chapters/introduction.tex:43`
- **Reviewer annotation:** “Structural code quality” is circled, with a note questioning or qualifying what this means; the rest of the handwriting is ambiguous.
- **Suggested improvement:** Name these as structural code-quality metrics and keep the metric examples concrete, rather than implying that Sokrates gives a single overall quality score.

- **Current source:** `thesis/chapters/introduction.tex:44`
- **Reviewer annotation:** RQ.3 is marked, with a nearby note that is not legible enough to transcribe reliably.
- **Suggested improvement:** Check that the question makes the compared outcomes and the matched-model/prompt condition clear; avoid inferring a more specific objection from the mark.

- **Current source:** `thesis/chapters/introduction.tex:45`
- **Reviewer annotation:** “Analysis pipeline” is circled. The note appears to ask whether the question concerns the time for a query or the whole pipeline; this reading is likely but not fully certain.
- **Suggested improvement:** Define the measured runtime scope in the question or surrounding sentence and keep the comparison unit consistent with Methodology.

## Background — `thesis/chapters/background.tex`

### PDF page 7 (printed page 6): “Large Language Models in software engineering”

- **Current source:** `thesis/chapters/background.tex:10`
- **Reviewer annotation:** The Transformer-foundation claim is underlined, followed by a handwritten “citation?”.
- **Suggested improvement:** Add an appropriate source for the historical/technical claim, or narrow it to the specific contribution supported by the existing citation.

- **Current source:** `thesis/chapters/background.tex:13–16`
- **Reviewer annotation:** “LLMs” and the parameter-count statement are marked. A left note appears to say “definition” (uncertain); the note beside the billions/trillions figures is unclear.
- **Suggested improvement:** Support the definition and parameter-count comparison with reliable sources, identify what the figures refer to, and fix the unclear antecedent in “These number.”

- **Current source:** `thesis/chapters/background.tex:20`
- **Reviewer annotation:** “Models” is circled with a left-margin question about what is meant; the exact handwriting is ambiguous.
- **Suggested improvement:** Clarify what the tokenizer converts text into and what the model consumes, rather than leaving “models can process” as an unexplained endpoint.

- **Current source:** `thesis/chapters/background.tex:24`
- **Reviewer annotation:** The sentence comparing older precursors with modern Transformers is bracketed, with a handwritten “citation?”.
- **Suggested improvement:** Cite a source for the historical and technical comparison, or qualify the broad statement.

- **Current source:** `thesis/chapters/background.tex:26`
- **Reviewer annotation:** “Pretraining” is circled, with a short question about the transition to post-training; the wording is not fully legible.
- **Suggested improvement:** Define the pretraining/post-training distinction briefly when introducing it.

- **Current source:** `thesis/chapters/background.tex:29`
- **Reviewer annotation:** An arrow from the statement that methods are not publicly disclosed points to a handwritten question/comment that is too ambiguous to quote confidently.
- **Suggested improvement:** Cite or qualify the claim about disclosure, and specify what varies across models if that distinction matters here.

### PDF page 8 (printed page 7): message roles, tokens, inference, and harnesses

- **Current source:** `thesis/chapters/background.tex:40`
- **Reviewer annotation:** “Assistant” is circled. The adjacent note appears to say, “This is the first time you talk about roles in the text,” though a few words are uncertain.
- **Suggested improvement:** Define the message-role terminology before or as it is first used, then make the assistant example explicit.

- **Current source:** `thesis/chapters/background.tex:43`
- **Reviewer annotation:** “How” is circled, with the clearly legible note “how or what type?”
- **Suggested improvement:** Clarify that input/output describe a token's role in an interaction, not different tokenizer token types. The following two sentences already give examples; connect them explicitly to this distinction.

- **Current source:** `thesis/chapters/background.tex:47–52`
- **Reviewer annotation:** The decoder-only diagram placeholder at line 52 is bracketed, with a multi-line handwritten question/comment. Its exact wording is not sufficiently legible to transcribe; the mark does not establish that the reviewer requires a figure.
- **Suggested improvement:** Decide whether a figure adds information beyond the token-by-token explanation. If retained, show the next-token selection and generation loop clearly and replace the author placeholder with a finished, captioned figure; otherwise remove the placeholder.

- **Current source:** `thesis/chapters/background.tex:54–57`
- **Reviewer annotation:** Several handwritten proofing marks appear in the harness/tool-call paragraph, including around “tokens,” “then,” and “I.e.” No complete written instruction is legible.
- **Suggested improvement:** Review the marked wording for grammar and precision, particularly the singular/plural “token,” the tool-call sequence, and the informal “I.e.” example. Do not treat the individual proofing marks as a recoverable full sentence.

### PDF page 9 (printed page 8): reasoning effort and concurrency overview

- **Current source:** `thesis/chapters/background.tex:62`
- **Reviewer annotation:** “Typically” is marked with a handwritten “Typically?”.
- **Suggested improvement:** Avoid repeating “typically” and explain the setting only to the extent supported for the models/interfaces discussed.

- **Current source:** `thesis/chapters/background.tex:63`
- **Reviewer annotation:** “Scaling” is circled, with the legible question “In what sense?”
- **Suggested improvement:** Specify the benchmark/performance relationship and the kind of scaling claimed, or remove the vague statement.

- **Current source:** `thesis/chapters/background.tex:66`
- **Reviewer annotation:** “The property” is circled and a note questions whether concurrency is a property of a program; the remaining handwriting is ambiguous.
- **Suggested improvement:** Use a precise definition that distinguishes a program's capacity for overlapping progress from a particular execution, and support the definition with an appropriate source.

- **Current source:** `thesis/chapters/background.tex:71`
- **Reviewer annotation:** “This hardware” is circled, with the clear question “which hardware?”
- **Suggested improvement:** Name the hardware being referenced (for example, multiple processor cores) rather than relying on a vague antecedent.

- **Current source:** `thesis/chapters/background.tex:78–80`
- **Reviewer annotation:** The synchronization-primitives discussion is marked in the margin. A handwritten note is present but not clear enough to quote.
- **Suggested improvement:** Check that the listed primitives and the explanation of safe publication/private state are distinct and sufficiently introduced; no more specific requested change can be inferred.

- **Current source:** `thesis/chapters/background.tex:81–82`
- **Reviewer annotation:** The fragment “the programmer intended” is marked beside the transition to synchronization granularity; a nearby handwritten “rewrite” is legible.
- **Suggested improvement:** Remove or complete the stray fragment and rewrite the transition so the discussion of synchronization granularity follows coherently.

- **Current source:** `thesis/chapters/background.tex:83–86`
- **Reviewer annotation:** The coarse-/fine-grained synchronization paragraph is bracketed. The note reads, “This paragraph mixes a lot of ideas. Perhaps you can consider splitting it into several, one for each idea.” Minor wording is transcribed with high confidence.
- **Suggested improvement:** Separate the definitions of coarse- and fine-grained synchronization from the trade-off/concluding point, using focused paragraphs.

### PDF page 10 (printed page 9): Java memory model

- **Current source:** `thesis/chapters/background.tex:90–94`
- **Reviewer annotation:** “Absent of threads” and compiler/memory-model wording are marked, with several marginal comments. One comment begins “Technically …” and appears to question the single-threaded description; the rest is not reliably legible.
- **Suggested improvement:** Replace “absent of threads” with a precise description of a single-threaded execution, and explain which compiler/runtime reorderings are relevant to the Java Memory Model. Do not infer a more specific technical correction from the illegible notes.

- **Current source:** `thesis/chapters/background.tex:96–98`
- **Reviewer annotation:** “JMM,” “happens-before relationship,” “rules,” and the transition to examples are circled/marked. The clearest marginal fragments ask for a definition and “for what?”; other words are ambiguous.
- **Suggested improvement:** Expand “JMM” at first use, define happens-before before relying on it, and clarify what the listed rules guarantee and why the selected examples are relevant.

- **Current source:** `thesis/chapters/background.tex:107`
- **Reviewer annotation:** The lead-in to the two-thread example has an arrow and a short handwritten question, but I cannot read it confidently.
- **Suggested improvement:** Make the purpose of the example explicit and connect it directly to the happens-before explanation.

### PDF pages 11–12 (printed pages 10–11): memory-model consequences, thread safety, and concurrency-error taxonomy

- **Current source:** `thesis/chapters/background.tex:137–138`
- **Reviewer annotation:** The explanation of volatile accesses/data races is marked with a long right-margin comment. The readable portion says this is an important part of the section and appears to ask for further explanation; the full text is ambiguous.
- **Suggested improvement:** Explain the relationship between visibility/ordering, atomicity, and the data-race definition in a more direct sequence.

- **Current source:** `thesis/chapters/background.tex:141–150`
- **Reviewer annotation:** The Goetz thread-safety definition, citation, and following explanation are heavily marked, with arrows and a bracket. A handwritten fragment appears to question the relevance/length of the quotation (“I don't think this is the most important part of the JMM” is a possible reading); other text is not legible enough to quote confidently.
- **Suggested improvement:** Introduce why this definition is selected, consider paraphrasing rather than relying on a long quotation, and connect the definition to the thesis's class-level analysis. Also revise the sentence fragment at lines 145–146 (“Which describes…”).

- **Current source:** `thesis/chapters/background.tex:153–159`
- **Reviewer annotation:** The data-race/thread-safety connection is marked with a margin comment; its exact wording is ambiguous.
- **Suggested improvement:** Make the relationship between data-race freedom, the cited CodeQL definition, and the thesis's operational notion of thread safety explicit, without implying the concepts are interchangeable in every context.

- **Current source:** `thesis/chapters/background.tex:161–165`
- **Reviewer annotation:** The concurrency-errors introduction is marked, “Data races” is circled, and a right-margin note appears to comment on how the listed errors relate to data races. The precise wording is uncertain.
- **Suggested improvement:** Explain whether the listed categories are distinct detector categories, overlapping manifestations, or a subset of data-race concerns, and align the labels with the tools' terminology.

- **Current source:** `thesis/chapters/background.tex:169–173`
- **Reviewer annotation:** The data-race description is bracketed with a handwritten question/comment that is not legible enough to transcribe.
- **Suggested improvement:** Check whether the paragraph clearly distinguishes read-write conflicts, write-write conflicts, and lost updates, and avoid repeating the preceding JMM example without explaining its added purpose.

- **Current source:** `thesis/chapters/background.tex:196–201`
- **Reviewer annotation:** The unsafe-publication explanation is marked with an arrow and a short, ambiguous margin note.
- **Suggested improvement:** Clarify the conditions that make publication unsafe and ensure the definition/example distinguish publication from initialization.

- **Current source:** `thesis/chapters/background.tex:218–221`
- **Reviewer annotation:** The escaping-mutable-state passage is bracketed with question marks; no complete comment is legible.
- **Suggested improvement:** Clarify what state escapes, who can access it, and how this differs from unsafe publication.

### PDF pages 12–14 (printed pages 11–13): static analysis, tools, and software-quality metrics

- **Current source:** `thesis/chapters/background.tex:227–243`
- **Reviewer annotation:** The general static-analysis discussion has crossed/underlined wording and a left note that appears to read, “not sure how this follows from the previous paragraph.” A long right-margin bracket/comment is too unclear to transcribe fully.
- **Suggested improvement:** Add a clear transition from concurrency errors to static analysis, correct the marked grammar, and distinguish syntactic pattern matching from deeper semantic analysis without adding unnecessary tool internals.

- **Current source:** `thesis/chapters/background.tex:245–256`
- **Reviewer annotation:** The Infer/RacerD description is circled/bracketed. “Definition” and “Why?” are legible near the description, while the rest of the marginal handwriting is uncertain.
- **Suggested improvement:** Give a concise and accurate definition of Infer and RacerD, explain why RacerD is relevant to the thesis, and support claims about which code it analyzes.

- **Current source:** `thesis/chapters/background.tex:270–283`
- **Reviewer annotation:** The CodeQL description and query discussion are marked with an arrow/bracket. A note appears to question whether the description covers other methods or how it relates to the thesis; the exact wording is uncertain.
- **Suggested improvement:** Keep the general explanation of CodeQL/QL distinct from the thesis-specific query set, and explain only the tool concepts needed to understand those queries.

- **Current source:** `thesis/chapters/background.tex:279–283`
- **Reviewer annotation:** The data-flow/query passage has a long arrow to a top-right note; its wording cannot be transcribed confidently.
- **Suggested improvement:** Define data flow at the level needed by the reader and connect it explicitly to the query behavior described next.

- **Current source:** `thesis/chapters/background.tex:296–310`
- **Reviewer annotation:** The opening software-quality definition is underlined, with a right-margin comment whose wording is ambiguous.
- **Suggested improvement:** Keep the general definition and established metric meanings in Background, but avoid a broad or subjective framing that does not lead into the structural measures used here.

## Related Work — `thesis/chapters/related_works.tex`

### PDF pages 15–17 (printed pages 14–16): chapter introduction and LLM benchmarks

- **Current source:** `thesis/chapters/related_works.tex:2–5`
- **Reviewer annotation:** The chapter overview is bracketed with a right-margin comment. The writing is too unclear to transcribe reliably.
- **Suggested improvement:** Make the overview concise and ensure it previews the actual Related Work subsections, not general background or this thesis's methodology.

- **Current source:** `thesis/chapters/related_works.tex:8–35`
- **Reviewer annotation:** The opening benchmark-survey discussion is marked across the page. A larger note at the top of printed page 15 reads, with high confidence: “The first 4 paragraphs in section 3.1 seem to have a lot of the same. You should try to relate [them] to an aspect of your work … Otherwise it is not clear why they are discussed.” The words in the parenthetical example are partly uncertain.
- **Suggested improvement:** Condense the general benchmark overview and retain only concepts needed to position this study; connect each retained point to the benchmark, evaluation choices, or research gap.

- **Current source:** `thesis/chapters/related_works.tex:39–45`
- **Reviewer annotation:** The survey citation/description and the claim about migration toward harnesses are bracketed or marked. A nearby note is not sufficiently legible to quote.
- **Suggested improvement:** State why the survey is relevant to this thesis and support the claim about migration to harness-based tools, or remove that claim if it is not needed to position the work.

- **Current source:** `thesis/chapters/related_works.tex:46–65`
- **Reviewer annotation:** The ConCur account is marked around its evaluation details, manual inspection, and pass@k discussion. A right-margin note includes the readable challenge, “Why should you tell me this? I don't see what this has to do …”; its ending is unclear. Several pass@k/details are circled without a legible separate instruction.
- **Suggested improvement:** Prioritize the features that establish the gap or directly distinguish ConCur from this thesis. Retain evaluation details only when their relevance to the present benchmark is stated.

- **Current source:** `thesis/chapters/related_works.tex:66–74`
- **Reviewer annotation:** The ClassEval discussion has an arrow and a short note that appears to ask how it is similar to the thesis; exact wording is uncertain.
- **Suggested improvement:** State the specific comparison (class-level generation, task construction, or evaluation) and the difference from concurrent Java generation.

- **Current source:** `thesis/chapters/related_works.tex:75–82`
- **Reviewer annotation:** The ClassEval-Pro discussion is marked with a handwritten question about its relation to the thesis; only the question/“your work” portion is reasonably clear.
- **Suggested improvement:** Explain why ClassEval-Pro is included and which aspect is comparable, rather than presenting benchmark details without a direct comparison.

### PDF pages 18–19 (printed pages 17–18): concurrency static-analysis related work

- **Current source:** `thesis/chapters/related_works.tex:107–118`
- **Reviewer annotation:** The section heading and the opening survey/race-detector discussion are marked. A note appears to ask how the tools/survey were selected and how the discussion relates to the thesis; the exact wording of the longer margin comments is ambiguous.
- **Suggested improvement:** Explain the selection/relevance of this survey and connect its scope to the concurrency properties and tools examined here. Keep general definitions of static analysis in Background.

- **Current source:** `thesis/chapters/related_works.tex:113–118`
- **Reviewer annotation:** “Data races” and the survey's conclusions about false positives/negatives are marked, with a note that appears to say it is hard to see how this is relevant to the thesis; this reading is likely but not fully certain.
- **Suggested improvement:** Relate the survey's evidence directly to CodeQL/Infer or the thesis's evaluation, and qualify any comparison because the survey does not cover the same tools.

- **Current source:** `thesis/chapters/related_works.tex:120–132`
- **Reviewer annotation:** The Jåtten/CodeQL passage is bracketed, with a note that appears to say, “This paragraph could go in background.”
- **Suggested improvement:** Move neutral descriptions of CodeQL and query operation to Background; retain in Related Work the prior study's design, findings, and explicit comparison with this thesis.

- **Current source:** `thesis/chapters/related_works.tex:134–141`
- **Reviewer annotation:** The Infer/RacerD paragraph is crossed/marked and has several margin notes. The clearest concluding note reads: “Similar to the previous paragraph, this paragraph seems more appropriate for background. If you keep it here, you should discuss the implications for your work.” A separate short question near the paragraph is not fully legible.
- **Suggested improvement:** Move neutral tool descriptions to Background. If the study remains here, focus on its empirical findings and explain their relevance and limits for the present evaluation.

- **Current source:** `thesis/chapters/related_works.tex:2–5, 37–141`
- **Reviewer annotation:** The end-of-review summary reads: “Overall, I would say that only section 3.1.1 is related work. The text from 3.1 to 3.1.1 can become related work if you relate it to your benchmarks, analysis pipeline or results (in the sense of saying how these directly differ from your work). The last section 3.2 seems to [be] more appropriate for being integrated in the background section, though you can discuss the implications of the reported false positive and false negative rates in your evaluation.” The bracketed “be” is supplied for grammar; the source handwriting appears to omit it.
- **Suggested improvement:** Rework the chapter boundary accordingly: make the benchmark section comparative rather than textbook-like, and move general static-analysis/tool explanations to Background. Preserve a Related Work discussion of prior empirical results where their implications for this thesis are made explicit. This is structural reviewer guidance, not an instruction to move thesis-specific method or results into Background.

## Completeness and remaining uncertainty

This revision covers all supplied annotated-page renders, PDF pages 5–20, rather than only the three marks in the earlier provisional log.
Several marginal notes—especially those on PDF pages 6–7 and 9–14—remain ambiguous; their locations and visible marks are recorded without fabricating a full transcription.
The inventory should therefore be treated as a complete pass over the supplied annotated pages, with partial/uncertain readings where stated, not as a claim that every handwritten word has been decoded.
