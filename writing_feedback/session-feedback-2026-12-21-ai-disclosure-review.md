# Review: AI usage disclosure

## Methodology — AI usage disclosure

The section fits the Methodology chapter because it documents how LLMs were used in the thesis.

The examples are currently only bold labels, so readers cannot tell what the AI contributed or distinguish model-generated suggestions from actions performed by the harness or its tools.
If these are accurate uses, add a short explanation under each label that states what the LLM did; otherwise, consider omitting the item.
In particular, “Executing commands” and “Monitoring a .log file from a pipeline” could describe tool actions rather than the LLM's contribution.

The paragraph about producing “artifacts” instead of directly editing is difficult to follow.
“Artifacts” is vague, and the next line beginning “With the goal of” is a sentence fragment.
Clarify what outputs this refers to and connect the ownership rationale in a complete sentence.
This also needs reconciliation with the statement that use occurred through the Copilot harness, which had file-editing capability.

For consistency, make all four list items either short labels without terminal periods or complete explanatory sentences with consistent punctuation.
The sentence “They were used through the GitHub Copilot harness” has an ambiguous pronoun; name the subject or clarify whether it refers to both code generation and thesis-writing assistance.
The chapter overview also has a fragment at “Finally, an AI disclosure describing how LLMs were used during this thesis.”

### Claims to confirm with the author

- Confirm the financial statements: that all LLM-service requests were paid for by the author, that benchmarking tokens were purchased, and that the Copilot subscription is personal.
- Confirm the scope of “All generations were judged, validated, and edited,” including whether it covers thesis-writing assistance as well as code generations.
- Confirm that each listed example occurred, and specify whether the AI proposed, generated, or executed the action, rather than attributing harness or tool behavior to the model.
- Confirm that the “artifacts” description and stated ownership rationale accurately characterize the actual workflow.
