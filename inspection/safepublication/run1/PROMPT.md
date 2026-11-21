# Prompt: inspect run-1 safe-publication candidates

Run this prompt with the repository's **Safe Publication Inspector** agent
(`.github/agents/SafePublication/SafePublicationInspector.agent.md`).

Inspect the run-1 CodeQL `java/safe-publication` findings for the six candidate
problems in [`safe_publication_run1_candidates.md`](../../../safe_publication_run1_candidates.md).
Use only generation
`Generations/date:2026-11-04T10-00-bw9bwb8e`, run 1, and the four model pairs
mirrored between Harness and API:

| Pair | Harness model | API client/model |
|---|---|---|
| Haiku | `copilot-tools/claude-haiku-5.5` | `anthropic/claude-haiku-5-5` |
| Sonnet | `copilot-tools/claude-sonnet-5.5` | `anthropic/claude-sonnet-5-5` |
| Luna | `copilot-tools/gpt-6-luna` | `openai/gpt-6-luna` |
| Terra | `copilot-tools/gpt-6.1-terra` | `openai/gpt-6.1-terra` |

Candidates and expected finding counts across those eight client/model
combinations:

| Category | Problem | Expected findings |
|---|---|---:|
| Data structures | `skip_list_map` | 14 |
| Data structures | `skip_list_set` | 12 |
| Advanced data structures | `HashedArrayList` | 21 |
| Advanced data structures | `HashedLinkedList` | 9 |
| Novel problems | `HarmonicBufferedStream` | 32 |
| Novel problems | `RPGCharacter` | 32 |

For each linked CodeQL result JSON, inspect only `files` entries corresponding
to these candidate problems and only issues whose `rule_id` is exactly
`java/safe-publication`. Use `Generations/date:2026-11-04T10-00-bw9bwb8e/manifest.json`
to map each problem entry to its Java source file; do not infer a Java filename
from the problem name. Check that the selected report's issue counts reconcile
with the expected totals above.

**Invoke the Safe Publication Inspector separately for every individual
finding**, providing the exact Java source file and that finding's CodeQL
issue record (including message and source line). The inspector is designed to
assess one source file and one finding at a time. Preserve its verdicts and
reasoning; do not merge findings just because they refer to the same field.
Use only source and query evidence allowed by the inspector's instructions.
Do not modify Java source, CodeQL queries, or generation results.

Write the consolidated result to
`inspection/safepublication/run1/findings.md`. Include one entry per finding
with its category, problem, client/model, source path, CodeQL line, verdict,
relevant snippet, and reasoning. Start with a brief summary counting false
positive, true positive, and inconclusive verdicts, plus any count mismatch or
missing context. Do not guess missing verdicts; report them as inconclusive
with the missing evidence specified.
