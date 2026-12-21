from __future__ import annotations

from pathlib import Path

from pipeline.helpers import timestamp_now
from pipeline.runner.runner import default_clients, load_prompts, run


PROJECT_ROOT = Path(__file__).resolve().parent.parent
PROMPT_FILE = (
    PROJECT_ROOT
    / "Final_generations"
    / "coarse"
    / "prompts"
    / "date:2026-12-19T22-07.json"
)
OUTPUT_DIR = PROJECT_ROOT / "Generations" / "advanced_datastructure_addendum"
CATEGORY = "advanced_datastructures"
RUNS = 3
EXPECTED_CLIENT_MODELS = {
    ("openai", "gpt-6.1-terra"),
    ("openai", "gpt-6-luna"),
    ("anthropic", "claude-haiku-5-5"),
    ("anthropic", "claude-sonnet-5-5"),
    ("copilot-tools", "gpt-6-luna"),
    ("copilot-tools", "claude-haiku-5.5"),
    ("copilot-tools", "gpt-6.1-terra"),
    ("copilot-tools", "claude-sonnet-5.5"),
    ("lm-studio", "qwen2.5-coder-7b-instruct-mlx"),
    ("lm-studio", "google/gemma-4-e4b"),
}


def main() -> int:
    if not PROMPT_FILE.is_file():
        raise FileNotFoundError(f"Coarse prompt file not found: {PROMPT_FILE}")

    prompts = [
        prompt
        for prompt in load_prompts(PROMPT_FILE)
        if prompt.get("category") == CATEGORY
    ]
    if not prompts:
        raise ValueError(f"No prompts found for category {CATEGORY!r}")

    clients = [
        client
        for client in default_clients()
        if (client.name, client.model) in EXPECTED_CLIENT_MODELS
    ]
    selected_client_models = {(client.name, client.model) for client in clients}
    if (
        selected_client_models != EXPECTED_CLIENT_MODELS
        or len(clients) != len(EXPECTED_CLIENT_MODELS)
    ):
        raise RuntimeError(
            "The default client configuration does not match the fine-generation "
            f"models. Expected {sorted(EXPECTED_CLIENT_MODELS)}, "
            f"found {sorted(selected_client_models)}."
        )
    if any(client.runs != RUNS or client.skip_runs != 0 for client in clients):
        raise RuntimeError(
            f"Expected all selected clients to run {RUNS} times with no skipped runs."
        )

    run_directory = OUTPUT_DIR / timestamp_now()
    if run_directory.exists():
        raise FileExistsError(f"Generation output already exists: {run_directory}")

    total_generations = len(prompts) * len(clients) * RUNS
    print(
        f"Generating {len(prompts)} {CATEGORY} prompts with {len(clients)} models "
        f"for {RUNS} runs ({total_generations} generations).",
        flush=True,
    )
    print(f"Prompt file: {PROMPT_FILE}", flush=True)
    print(f"Output directory: {run_directory}", flush=True)
    print("Selected models:", flush=True)
    for client in clients:
        print(
            f"  {client.name}/{client.model} ({client.runs} runs)",
            flush=True,
        )

    failures = run(
        clients,
        prompts,
        output_dir=OUTPUT_DIR,
        generation_dir=run_directory,
    )
    print(
        f"Generation finished: {total_generations - len(failures)} succeeded, "
        f"{len(failures)} failed.",
        flush=True,
    )
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
