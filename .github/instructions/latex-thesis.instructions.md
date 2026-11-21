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

- Add shared thesis packages and bibliography configuration to
  `thesis/preamble.tex`; keep document structure and chapter inclusion in
  `thesis/main.tex`.
- LaTeX build products are generated artifacts covered by `.gitignore`. Edit
  `.tex` and `.bib` sources rather than generated PDFs or auxiliary files.
