---
applyTo: "**/*.tex,**/*.bib,.github/workflows/latex.yml"
---

# LaTeX thesis instructions

## Build commands

- From the repository root, build the thesis with
  `cd thesis && latexmk -pdf -interaction=nonstopmode -halt-on-error main.tex`.
- Build the preliminary problem statement separately with
  `cd thesis/preliminary_problem_statement && latexmk -pdf -interaction=nonstopmode -halt-on-error preliminary_problem_statement.tex`.
- Both documents use `biblatex` with the Biber backend. The two builds are
  mirrored by `.github/workflows/latex.yml`.

## Document architecture

- `thesis/main.tex` is the thesis entry point. It loads shared thesis packages
  and `bibliography.bib` through `thesis/preamble.tex`, then explicitly
  includes chapter files from `thesis/chapters/`.
- A file under `thesis/chapters/` is not part of the thesis until it is
  referenced by `thesis/main.tex`.
- The preliminary problem statement is an independent document under
  `thesis/preliminary_problem_statement/`. It uses its own `preamble_PPS.tex`
  and `bibliography_PPS.bib`; keep these separate from the thesis equivalents.

## Conventions

- In LaTeX prose, put each sentence on its own source line, including prose
  inside list items. Preserve paragraph breaks with blank lines; do not insert
  `\\` merely to separate sentences. Do not split at abbreviations, citation
  keys, or decimal points.
- Add shared thesis packages and bibliography configuration to
  `thesis/preamble.tex`; keep document structure and chapter inclusion in
  `thesis/main.tex`.
- LaTeX build products are generated artifacts covered by `.gitignore`. Edit
  `.tex` and `.bib` sources rather than generated PDFs or auxiliary files.

## Writing feedback

- For thesis-writing feedback requests, use the existing `writing` custom agent
  in `.github/agents/writing.agent.md` as the LaTeX feedback agent. These
  instructions authorize spawning that agent for such requests.
- Give the agent the requested files and a bounded feedback objective. Follow
  its feedback-only rules; save its feedback in the repository-root
  `writing_feedback/` folder, do not have it edit thesis sources or delegate
  the same review again.
- Formatting-only edits do not require a feedback-agent invocation.
