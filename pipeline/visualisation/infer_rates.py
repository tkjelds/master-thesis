from __future__ import annotations

import argparse
import sys
from pathlib import Path

import pandas as pd
import seaborn as sns
from matplotlib import rc_context
from matplotlib.figure import Figure

from pipeline.visualisation.dataframes import (
    CATEGORY_ORDER,
    MODEL_COLUMNS,
    category_label,
    heatmap_model_label,
    load_results,
    ordered_model_index,
)


def infer_finding_rates(outcomes: pd.DataFrame) -> pd.DataFrame:
    """Summarise the share of compiled, analyzed programs with Infer findings."""
    selected = outcomes.loc[outcomes["run"].le(3)].copy()
    if selected.empty:
        raise ValueError("No evaluation results in runs 1--3 to summarise")

    models = ordered_model_index(
        pd.MultiIndex.from_frame(selected[MODEL_COLUMNS].drop_duplicates()),
    )
    categories = [
        name for name in CATEGORY_ORDER
        if selected["category"].eq(name).any()
    ]
    categories.extend(
        sorted(set(selected["category"]) - set(categories)),
    )

    compiled = (
        selected["compilation_status"].eq("success")
        & selected["compilation_errors"].eq(0).fillna(False)
    )
    analyzed = compiled & selected["infer_status"].eq("success")
    has_findings = analyzed & pd.to_numeric(
        selected["infer_issues"], errors="coerce",
    ).gt(0).fillna(False)
    selected = selected.assign(
        compiled=compiled,
        analyzed=analyzed,
        has_findings=has_findings,
    )

    index = pd.MultiIndex.from_tuples(
        [(*model, category) for model in models for category in categories],
        names=[*MODEL_COLUMNS, "category"],
    )
    summary = (
        selected.groupby([*MODEL_COLUMNS, "category"], sort=False)
        .agg(
            generated_files=("problem", "size"),
            compiled_files=("compiled", "sum"),
            analyzed_files=("analyzed", "sum"),
            infer_finding_files=("has_findings", "sum"),
        )
        .reindex(index, fill_value=0)
        .reset_index()
    )
    summary["infer_finding_rate"] = (
        summary["infer_finding_files"]
        .div(summary["analyzed_files"].where(summary["analyzed_files"].ne(0)))
    )
    return summary


def plot_bar_chart(summary: pd.DataFrame) -> Figure:
    models = ordered_model_index(
        pd.MultiIndex.from_frame(summary[MODEL_COLUMNS].drop_duplicates()),
    )
    categories = summary["category"].drop_duplicates().tolist()
    category_labels = {
        "datastructures": category_label("datastructures"),
        "advanced_datastructures": category_label("advanced_datastructures"),
        "novel_problems": "Novel Problem",
    }
    label = "Compiled programs with completed Infer analyses and findings (%)"
    colors = sns.color_palette("colorblind", n_colors=len(categories))
    bar_height = 0.72 / max(1, len(categories))

    with sns.axes_style("white"), rc_context({"font.family": "serif"}):
        figure = Figure(
            figsize=(6.7, max(3.2, 0.52 * len(models) + 1.0)),
            layout="constrained",
        )
        axes = figure.subplots()
        for category_index, category in enumerate(categories):
            rows = (
                summary.loc[summary["category"].eq(category)]
                .set_index(MODEL_COLUMNS)
                .reindex(models)
            )
            positions = [
                row + (
                    category_index - (len(categories) - 1) / 2
                ) * bar_height
                for row in range(len(models))
            ]
            axes.barh(
                positions,
                rows["infer_finding_rate"].astype(float) * 100,
                height=bar_height * 0.9,
                color=colors[category_index],
                label=category_labels.get(
                    category, category.replace("_", " ").title(),
                ),
            )
            for position, row in zip(positions, rows.itertuples(), strict=True):
                if not row.analyzed_files:
                    axes.text(1, position, "N/A", va="center", fontsize=8)
                    continue
                percentage = row.infer_finding_rate * 100
                inside = percentage >= 70
                axes.text(
                    percentage + (-1 if inside else 1),
                    position,
                    f"{percentage:.1f}% "
                    f"({row.infer_finding_files}/{row.analyzed_files})",
                    ha="right" if inside else "left",
                    va="center",
                    fontsize=8,
                    bbox={
                        "facecolor": "white",
                        "edgecolor": "none",
                        "alpha": 0.85,
                        "pad": 0.3,
                    },
                )

        for index in range(1, len(models)):
            if models[index][0] != models[index - 1][0]:
                axes.axhline(index - 0.5, color="0.7", linewidth=0.6)
        axes.set(
            xlim=(0, 100),
            ylim=(-0.6, len(models) - 0.4),
            xlabel=label,
            ylabel="",
        )
        axes.set_yticks(
            range(len(models)),
            [heatmap_model_label(*model) for model in models],
        )
        axes.set_xticks([0, 25, 50, 75, 100])
        axes.invert_yaxis()
        axes.grid(axis="x", alpha=0.2)
        axes.set_axisbelow(True)
        axes.tick_params(axis="both", labelsize=8, length=0)
        axes.xaxis.label.set_size(8)
        axes.legend(
            loc="lower center",
            bbox_to_anchor=(0.5, 1.01),
            ncol=1,
            fontsize=8,
            frameon=False,
        )
        sns.despine(ax=axes, left=True)
    return figure


def run(errors_file: Path, output_dir: Path) -> Path:
    summary = infer_finding_rates(load_results(errors_file))
    output_dir.mkdir(parents=True, exist_ok=True)
    summary.to_csv(output_dir / "infer_finding_rates.csv", index=False)
    figure = plot_bar_chart(summary)
    stem = output_dir / "infer_finding_rates_bars"
    for extension in (".pdf", ".png"):
        figure.savefig(output_dir / f"{stem.name}{extension}", dpi=300)
    figure.clear()
    return stem


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Plot the share of compiled programs with Infer findings, "
            "summed across runs 1--3."
        ),
    )
    parser.add_argument("errors_file", type=Path)
    parser.add_argument("--output-dir", type=Path, default=Path("thesis/figures"))
    args = parser.parse_args(argv)
    try:
        stem = run(args.errors_file, args.output_dir)
    except (OSError, ValueError) as error:
        print(f"Infer finding-rate figures failed: {error}", file=sys.stderr)
        return 1
    print(
        "Wrote infer_finding_rates.csv and bar-chart figures "
        f"in {stem.parent}",
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
