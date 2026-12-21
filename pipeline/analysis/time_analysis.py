from __future__ import annotations

import argparse
import shutil
import sys
import tempfile
from pathlib import Path
from time import perf_counter

from pipeline.analysis import analyze
from pipeline.helpers import PROMPT_CATEGORIES, generation_model_name


def run(
    source_dir: Path,
    *,
    codeql: str = "codeql",
    infer: str = "infer",
    sokrates: str = "sokrates",
) -> bool:
    source_dir = source_dir.resolve()
    if not source_dir.is_dir():
        raise NotADirectoryError(f"Source directory does not exist: {source_dir}")
    if source_dir.name not in PROMPT_CATEGORIES:
        raise ValueError("Select one category directory within one client/model/run.")
    sources = sorted(source_dir.glob("*.java"))
    if not sources:
        raise ValueError(f"No Java files in {source_dir}")

    print(f"Timing {len(sources)} Java files in {source_dir}", flush=True)
    print("Includes fresh CodeQL database creation, CodeQL, Infer, and Sokrates.")
    print("Excludes correctness judging, source copying, and cleanup.", flush=True)
    with tempfile.TemporaryDirectory(prefix="analysis-timing-") as directory:
        root = Path(directory)
        staged = root / "selected-client" / generation_model_name(source_dir) / source_dir.name
        staged.mkdir(parents=True)
        for source in sources:
            shutil.copy2(source, staged / source.name)

        started = perf_counter()
        try:
            successful = analyze.run(
                root, codeql=codeql, infer=infer, sokrates=sokrates,
                overwrite=True, correctness=False,
            )
        finally:
            elapsed = perf_counter() - started
            print(f"Analysis elapsed: {elapsed:.3f} seconds ({elapsed / 60:.2f} minutes)")
        print(f"Analysis status: {'success' if successful else 'failed'}", flush=True)
        return successful


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Time CodeQL (including database creation), Infer, and Sokrates on "
            "one client/model/run/category in an isolated temporary workspace."
        ),
    )
    parser.add_argument(
        "source_dir", type=Path,
        help="One category directory containing the Java files to analyze.",
    )
    parser.add_argument("--codeql", default="codeql", help="CodeQL executable.")
    parser.add_argument("--infer", default="infer", help="Infer executable.")
    parser.add_argument(
        "--sokrates", default="sokrates",
        help='Sokrates command (e.g. "java -jar /path/sokrates.jar").',
    )
    args = parser.parse_args(argv)
    try:
        return 0 if run(
            args.source_dir, codeql=args.codeql, infer=args.infer, sokrates=args.sokrates,
        ) else 1
    except (OSError, RuntimeError, ValueError) as error:
        print(f"Analysis timing failed: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
