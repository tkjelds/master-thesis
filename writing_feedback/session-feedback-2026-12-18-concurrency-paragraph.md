# Results — Concurrency

The requested paragraph belongs immediately after the concurrency-findings table in the Results chapter. It summarizes reported counts neutrally, keeps CodeQL and Infer categories separate, and clarifies that counts are neither affected-program totals nor confirmed defects. The table notes that failed or missing analyses are excluded from finding counts.

```latex
Across completed analyses, CodeQL reported 1,899 safe-publication findings, 754 thread-safety findings, and 56 escaping findings.
Infer separately reported 138 read/write-race findings and 58 unprotected-write findings.
The highest safe-publication count was 187 for harness Claude Opus 5.5, while the highest thread-safety count was 161 for local Qwen2.5-Coder 7B Instruct (MLX).
Of the escaping findings, 45 were reported for local Gemma 4 E4B and six for local Qwen; the remaining client--model pairs had zero or five.
These counts are not counts of affected programs or confirmed defects, and failed or missing analyses are not represented as finding-free programs.
```
