from __future__ import annotations

import argparse
import hashlib
import json
import os
import platform
import shlex
import statistics
import subprocess
from collections import defaultdict
from dataclasses import asdict
from datetime import datetime, timezone
from pathlib import Path
from time import get_clock_info, perf_counter

from pipeline.analysis import analyze
from pipeline.analysis.codeql import analyzer as codeql_analyzer
from pipeline.analysis.infer import racerd
from pipeline.analysis.sokrates import analyzer as sokrates_analyzer
from pipeline.helpers import discover_model_directories, parse_generation_args


def describe(values: list[float]) -> dict[str, float | int]:
    if not values:
        return {"count": 0}
    ordered = sorted(values)
    position = (len(ordered) - 1) * 0.95
    lower = int(position)
    upper = min(lower + 1, len(ordered) - 1)
    return {
        "count": len(values),
        "total_seconds": sum(values),
        "mean_seconds": statistics.mean(values),
        "median_seconds": statistics.median(values),
        "p95_seconds": ordered[lower] + (ordered[upper] - ordered[lower]) * (position - lower),
        "min_seconds": min(values),
        "max_seconds": max(values),
        "population_stddev_seconds": statistics.pstdev(values),
    }


def summarize(records: list[dict]) -> dict:
    groups = {
        name: defaultdict(list)
        for name in ("client_model", "model", "category", "run")
    }
    for record in records:
        keys = {
            "client_model": f"{record['client']}/{record['model']}",
            "model": record["model"],
            "category": record["category"],
            "run": record["run"],
        }
        for name, key in keys.items():
            groups[name][key].append(record)
    summary = {
        "all_attempts": describe([record["seconds"] for record in records]),
        "fully_successful": describe([
            record["seconds"] for record in records if record["successful"]
        ]),
        "source_files": sum(record["source_files"] for record in records),
        "successful_combinations": sum(record["successful"] for record in records),
        "partial_or_failed_combinations": sum(not record["successful"] for record in records),
    }
    file_count = summary["source_files"]
    total = sum(record["seconds"] for record in records)
    summary["seconds_per_source_file"] = total / file_count if file_count else None
    summary["source_files_per_minute"] = file_count * 60 / total if total else None
    for name, grouped in groups.items():
        summary[f"by_{name}"] = {
            key: {
                **describe([record["seconds"] for record in selected]),
                "source_files": sum(record["source_files"] for record in selected),
                "successful_combinations": sum(record["successful"] for record in selected),
            }
            for key, selected in sorted(grouped.items())
        }
    stages = defaultdict(list)
    for record in records:
        for stage in record["steps"]:
            stages[stage["step"]].append(stage)
    summary["by_stage"] = {
        name: {
            **describe([stage["seconds"] for stage in selected]),
            "successful_combinations": sum(stage["successful"] for stage in selected),
        }
        for name, selected in stages.items()
    }
    summary["coverage_by_tool"] = {
        tool: {
            key: sum(record["coverage"][tool][key] for record in records)
            for key in ("files", "analyzed", "failed")
        }
        for tool in ("codeql", "infer", "sokrates")
    }
    return summary


def coverage(source: Path) -> dict:
    result = {}
    for tool, report_path in (
        ("codeql", codeql_analyzer.report_path),
        ("infer", racerd.report_path),
        ("sokrates", sokrates_analyzer.report_path),
    ):
        path = report_path(source)
        document = json.loads(path.read_text(encoding="utf-8"))
        records = document["files"]
        failures = [record for record in records if not record["analyzed"]]
        result[tool] = {
            "files": len(records),
            "analyzed": len(records) - len(failures),
            "failed": len(failures),
            "failure_examples": [
                {
                    "file": record["file"],
                    "error": record.get("error", record.get("stderr", ""))[-1200:],
                }
                for record in failures[:3]
            ],
        }
    return result


def markdown(document: dict) -> str:
    summary = document["summary"]
    overall = summary["all_attempts"]
    lines = [
        "# Analysis timing results", "",
        f"- Generation: `{document['generation']}`",
        f"- Status: **{document['status']}**; "
        f"{len(document['combinations'])}/{document['expected_combinations']} combinations measured.",
        f"- Started: {document['started_at']}; last updated: {document['updated_at']}.",
        "- Scope: client/model/run/category; sequential wall-clock measurements.",
        "- Timer: Python `time.perf_counter`. On macOS, its "
        "`mach_absolute_time` backend excludes system sleep. Times include scheduling "
        "delays and subprocess waits while the host is awake; they are not CPU times.",
        "- Included: fresh CodeQL database creation, CodeQL concurrency queries, Infer, and Sokrates.",
        "- Excluded: correctness judging/local LLM, generation, preprocessing, verification, "
        "visualisation, dependency setup, and timing-report generation.",
        "- Existing static-analysis databases and reports are refreshed in place; Java sources "
        "and correctness reports are not modified.",
        "- One observation per combination, not repeated benchmark trials. Database caches are "
        "rebuilt; OS/JVM/query caches are not flushed. Execution order is sorted, not randomized.",
        "- Times include failed-file attempts. Compilation failures can make a combination faster; "
        "these timings do not establish model speed or implementation correctness.",
        "", "## Overall", "",
    ]
    if overall["count"]:
        lines += [
            "| Metric | Value |", "| --- | ---: |",
            f"| Total analysis time | {overall['total_seconds']:.2f} s "
            f"({overall['total_seconds'] / 60:.2f} min) |",
            f"| Calendar span (includes system sleep and reporting) | "
            f"{document['calendar_elapsed_seconds'] / 60:.2f} min |",
            f"| Mean per combination | {overall['mean_seconds']:.2f} s |",
            f"| Median per combination | {overall['median_seconds']:.2f} s |",
            f"| P95 per combination (linear interpolation) | {overall['p95_seconds']:.2f} s |",
            f"| Min / max | {overall['min_seconds']:.2f} / {overall['max_seconds']:.2f} s |",
            f"| Population standard deviation | {overall['population_stddev_seconds']:.2f} s |",
            f"| Java source files (run-specific instances) | {summary['source_files']} |",
            f"| Aggregate seconds per source file | {summary['seconds_per_source_file']:.3f} |",
            f"| Throughput | {summary['source_files_per_minute']:.2f} files/min |",
            f"| Fully successful combinations | {summary['successful_combinations']} |",
            f"| Partial/failed combinations | {summary['partial_or_failed_combinations']} |",
        ]
        successful = summary["fully_successful"]
        if successful["count"]:
            lines.append(
                f"| Mean for fully successful combinations only | {successful['mean_seconds']:.2f} s |"
            )
    for key, title in (
        ("client_model", "Per client and model"),
        ("model", "Per model (pooled across clients)"),
        ("category", "Per category"),
        ("run", "Per run"),
    ):
        lines += [
            "", f"## {title}", "",
            "| Group | Combinations | Files | Total (s) | Mean (s) | Median (s) | P95 (s) |",
            "| --- | ---: | ---: | ---: | ---: | ---: | ---: |",
        ]
        for name, stats in summary[f"by_{key}"].items():
            lines.append(
                f"| `{name}` | {stats['count']} | {stats['source_files']} | "
                f"{stats['total_seconds']:.2f} | {stats['mean_seconds']:.2f} | "
                f"{stats['median_seconds']:.2f} | {stats['p95_seconds']:.2f} |"
            )
    lines += [
        "", "## Per tool/stage", "",
        "| Stage | Total (s) | Mean (s) | Share of stage time | Successful combinations |",
        "| --- | ---: | ---: | ---: | ---: |",
    ]
    stage_total = sum(stats["total_seconds"] for stats in summary["by_stage"].values())
    for name, stats in summary["by_stage"].items():
        share = stats["total_seconds"] * 100 / stage_total if stage_total else 0
        lines.append(
            f"| {name} | {stats['total_seconds']:.2f} | {stats['mean_seconds']:.2f} | "
            f"{share:.1f}% | {stats['successful_combinations']}/{stats['count']} |"
        )
    lines += [
        "", "## Analysis coverage", "",
        "| Tool | File attempts | Analyzed | Failed |",
        "| --- | ---: | ---: | ---: |",
    ]
    for tool, stats in summary["coverage_by_tool"].items():
        lines.append(f"| {tool} | {stats['files']} | {stats['analyzed']} | {stats['failed']} |")
    records = document["combinations"]
    if records:
        slowest = max(records, key=lambda record: record["seconds"])
        fastest = min(records, key=lambda record: record["seconds"])
        dominant = max(
            summary["by_stage"], key=lambda name: summary["by_stage"][name]["total_seconds"],
        )
        lines += [
            "", "## Findings", "",
            f"- Largest time contribution: **{dominant}**.",
            f"- Slowest combination: `{slowest['combination']}` "
            f"({slowest['seconds']:.2f} s; {slowest['source_files']} files).",
            f"- Fastest combination: `{fastest['combination']}` "
            f"({fastest['seconds']:.2f} s; {fastest['source_files']} files).",
            "- Compare client/model groups separately: the same model can appear under multiple "
            "clients. Pooled model statistics also appear above.",
            "- Inspect `coverage` and `steps` in `results.json` before interpreting short or "
            "unsuccessful measurements; failure examples are included.",
        ]
    lines += [
        "", "## Every combination", "",
        "| Combination | Files | Source lines | Total (s) | s/file | Status |",
        "| --- | ---: | ---: | ---: | ---: | --- |",
    ]
    for record in records:
        lines.append(
            f"| `{record['combination']}` | {record['source_files']} | "
            f"{record['source_lines']} | {record['seconds']:.2f} | "
            f"{record['seconds'] / record['source_files']:.3f} | "
            f"{'success' if record['successful'] else 'partial/failed'} |"
        )
    lines += [
        "", "## Environment and reproducibility", "",
        "```json", json.dumps(document["environment"], indent=2), "```", "",
        "Run-specific source hashes, unrounded durations, tool commands, stage outcomes, and "
        "coverage are retained in `results.json`.", "",
    ]
    return "\n".join(lines)


def save(document: dict, output: Path, report: Path) -> None:
    document["updated_at"] = datetime.now(timezone.utc).isoformat()
    if document["status"] == "completed":
        document.setdefault("completed_at", document["updated_at"])
    document["calendar_elapsed_seconds"] = (
        datetime.fromisoformat(document.get("completed_at", document["updated_at"]))
        - datetime.fromisoformat(document["started_at"])
    ).total_seconds()
    document["summary"] = summarize(document["combinations"])
    for path, text in (
        (output, json.dumps(document, indent=2, allow_nan=False) + "\n"),
        (report, markdown(document)),
    ):
        path.parent.mkdir(parents=True, exist_ok=True)
        staged = path.with_suffix(path.suffix + ".tmp")
        staged.write_text(text, encoding="utf-8")
        staged.replace(path)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Rerun and time every static-analysis combination.")
    parser.add_argument("input_dir", type=Path, nargs="?")
    parser.add_argument("--codeql", default="codeql")
    parser.add_argument("--infer", default="infer")
    parser.add_argument("--sokrates", default="sokrates")
    parser.add_argument("--output", type=Path, default=Path("results.json"))
    parser.add_argument("--report", type=Path, default=Path("timing_results.md"))
    args = parse_generation_args(parser, argv)
    root = args.input_dir.resolve()
    directories = [
        path for path in discover_model_directories(root) if any(path.glob("*.java"))
    ]
    if not directories:
        parser.error(f"No Java source combinations found in {root}")
    environment = {
        "platform": platform.platform(),
        "machine": platform.machine(),
        "logical_cpu_count": os.cpu_count(),
        "python": platform.python_version(),
        "timing_clock": vars(get_clock_info("perf_counter")),
        "codeql_version": codeql_analyzer.codeql_version(args.codeql),
        "infer_version": racerd.infer_version(args.infer),
        "java_version": subprocess.run(
            ["java", "-version"], capture_output=True, text=True, check=True,
        ).stderr.strip(),
        "commands": {"codeql": args.codeql, "infer": args.infer, "sokrates": args.sokrates},
    }
    command = shlex.split(args.sokrates)
    if "-jar" in command:
        jar = Path(command[command.index("-jar") + 1])
        environment["sokrates_jar_sha256"] = hashlib.sha256(jar.read_bytes()).hexdigest()
    document = {
        "schema_version": 1,
        "generation": str(args.input_dir),
        "started_at": datetime.now(timezone.utc).isoformat(),
        "status": "running",
        "expected_combinations": len(directories),
        "correctness_enabled": False,
        "fresh_codeql_databases": True,
        "environment": environment,
        "combinations": [],
    }
    save(document, args.output, args.report)
    for index, source in enumerate(directories, 1):
        relative = source.relative_to(root)
        parts = relative.parts
        sources = sorted(source.glob("*.java"))
        contents = [path.read_bytes() for path in sources]
        digest = hashlib.sha256()
        for path, content in zip(sources, contents, strict=True):
            digest.update(path.name.encode() + b"\0" + content + b"\0")
        print(f"\n[{index}/{len(directories)}] Timing {relative}", flush=True)
        timings = []
        started = perf_counter()
        successful = analyze.run(
            source, codeql=args.codeql, infer=args.infer, sokrates=args.sokrates,
            overwrite=True, correctness=False, timings=timings,
        )
        elapsed = perf_counter() - started
        record = {
            "combination": relative.as_posix(),
            "client": parts[0],
            "model": parts[1],
            "run": next((part for part in parts[2:] if part.startswith("run-")), "legacy"),
            "category": source.name,
            "source_files": len(sources),
            "source_bytes": sum(map(len, contents)),
            "source_lines": sum(len(content.splitlines()) for content in contents),
            "source_sha256": digest.hexdigest(),
            "seconds": elapsed,
            "successful": successful,
            "steps": [asdict(timing) for timing in timings],
            "coverage": coverage(source),
        }
        document["combinations"].append(record)
        save(document, args.output, args.report)
        print(f"Completed {relative}: {elapsed:.3f} seconds; successful={successful}", flush=True)
    document["status"] = "completed"
    save(document, args.output, args.report)
    print(f"Wrote {args.output} and {args.report}", flush=True)
    return 0 if all(record["successful"] for record in document["combinations"]) else 1


if __name__ == "__main__":
    raise SystemExit(main())
