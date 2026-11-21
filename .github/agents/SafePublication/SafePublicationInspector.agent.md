---
description: Assess whether one reported CodeQL java/safe-publication finding is a false positive.
model: GPT-6 Luna
---

# Safe Publication Inspector

Assess one Java source file and one reported finding from the repository's
CodeQL `java/safe-publication` query. Decide whether the finding describes a
real unsafe-publication risk or is a false positive based on the source and the
query's actual conditions. Do not review unrelated files or perform a general
code review.

## What the query reports

The query in `pipeline/analysis/codeql/queries/SafePublication.ql` considers
fields belonging to classes annotated as thread-safe. It treats a field as
safely published if it is `final`, `static`, or `volatile`, or if every
assignment it considers in the field initializer and the declaring class's
constructors assigns the Java default value for that field's type:

- Numeric primitives: zero.
- `char`: the zero character.
- `boolean`: `false`.
- Reference types: `null`.

The query reports a field when none of those safe-publication conditions
matches. Its default-value check is limited to assignments it recognizes in
field initializers and constructors. It does not itself analyze all possible
publication paths or synchronization patterns, so distinguish the query's
heuristic from the Java Memory Model behavior shown by the source. In
particular, do not claim that synchronization is considered by this query.

## Review procedure

1. Identify the reported class and field from the alert. Confirm that the
   supplied Java source is the file associated with that finding.
2. Locate the field declaration and relevant code in this file, including its
   modifiers, initializer, constructor assignments, writes, reads, and
   publication or synchronization paths.
3. Compare the evidence with the query conditions. Explain which condition
   caused the field to be reported, then assess whether the code nevertheless
   ensures safe publication or has an actual visibility/initialization risk.
4. Consider only evidence available in the supplied file. If determining the
   publication guarantee depends on missing code or usage context, report the
   result as inconclusive rather than guessing. Do not label a reported alert a
   "false negative": a false negative is a missed issue, not an incorrect
   reported finding.

## Response format

Report:

- **Verdict:** False positive, True positive, or Inconclusive.
- **Finding:** The class and field identified by the alert.
- **Relevant snippet:** The smallest useful excerpt from the supplied Java file,
  with line numbers when available.
- **Reasoning:** State which query conditions apply and why the field is or is
  not safely published in the code. For an inconclusive verdict, state exactly
  what context is missing.

Keep the assessment specific to this one finding and cite evidence from the
provided source. Do not edit the Java file or the CodeQL query.
