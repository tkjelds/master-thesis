---
applyTo: "pipeline/**/*.py,src/**/*.py,pyproject.toml,uv.lock,pipeline/**/*.csv"
---

# Python pipeline instructions

## Tooling and commands

- Use `uv` for Python dependency and environment management. Keep dependencies in
  `pyproject.toml`; use `uv add <package>`, `uv sync`, and `uv run <command>`
  rather than invoking `pip` directly.
- Python requires version 3.14 or newer.
- Generate the prompt corpus from the repository root:
  `uv run python -m pipeline.prompt_generator.generator`.
- Run the full test suite with `uv run pytest`.
- Run one test by pytest node ID, for example:
  `uv run pytest pipeline/clients/tests/test_copilot.py::CopilotClientTests::test_passes_prompt_and_model_without_using_a_shell`.
- The prompt-generator tests can also run through their native `unittest`
  runner: `uv run python -m unittest discover -s pipeline/prompt_generator/tests`.

## Results and visualisation

- The results presented in the thesis come from the fine-grained dataset in
  `Final_generations/visualisation/`. Use its CSVs and tables as the
  authoritative evidence for result claims. Do not use coarse-grained results
  or the archived coarse-versus-fine comparison report as thesis evidence.
- For dedicated result analysis, follow
  `.github/skills/results-analysis/SKILL.md` and use the
  `.github/agents/results-analysis.agent.md` as the analysis agent. The thesis
  writing agent should also consult these sources when reviewing result claims.
- Regenerate all outputs from a valid generation directory with
  `uv run python -m pipeline.visualisation <generation-directory>`. Replot an
  already extracted dataset with
  `uv run python -m pipeline.visualisation.plotting <visualisation-dir>/errors.csv`.
  For the presented fine-grained dataset, use
  `Final_generations/Generations/` as the generation directory and
  `Final_generations/visualisation/errors.csv` as the extracted data.
- Keep Sokrates structural-quality measurements separate from CodeQL and Infer
  findings. The `*_error_rates_*.csv` rates are findings per analyzed program,
  not the proportion of programs with findings. Overview figures may report
  the share of compiled programs with at least one finding, using only
  successfully analyzed programs as the denominator and counts summed across
  runs 1–3; label this distinct measure clearly. Compare run 1 separately from
  the mean across runs 1–3 for findings-per-analysis rates. Missing attempts
  are not zero-valued results.
- Infer's `INTERFACE_NOT_THREAD_SAFE` warning remains in the raw analyzer
  reports but is excluded from visualization issue counts and totals via
  `IGNORED_ISSUE_TYPES` in `pipeline/analysis/infer/__init__.py` and
  `pipeline/visualisation/extraction.py`. Preserve this distinction when
  changing collection or plotting logic.

