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
    heatmap_model_label,
    load_results,
    ordered_model_index,
)


def affected_file_rates(outcomes: pd.DataFrame) -> pd.DataFrame:
    """Summarise generated files with compilation failures or CodeQL findings."""
    if outcomes.empty:
        raise ValueError("No evaluation results to summarise")

    models = ordered_model_index(
        pd.MultiIndex.from_frame(outcomes[MODEL_COLUMNS].drop_duplicates()),
    )
    categories = [name for name in CATEGORY_ORDER if outcomes["category"].eq(name).any()]
    categories.extend(sorted(set(outcomes["category"]) - set(categories)))

    compilation_failed = (
        outcomes["compilation_status"].eq("failed")
        | outcomes["compilation_errors"].gt(0).fillna(False)
    )
    codeql_finding = (
        outcomes["codeql_status"].eq("success")
        & outcomes["codeql_issues"].gt(0).fillna(False)
    )
    selected = outcomes.assign(
        compilation_failed=compilation_failed,
        codeql_finding=codeql_finding,
        affected=compilation_failed | codeql_finding,
    )

    index = pd.MultiIndex.from_tuples(
        [(*model, category) for model in models for category in categories],
        names=[*MODEL_COLUMNS, "category"],
    )
    summary = (
        selected.groupby([*MODEL_COLUMNS, "category"], sort=False)
        .agg(
            generated_files=("problem", "size"),
            compilation_failure_files=("compilation_failed", "sum"),
            codeql_finding_files=("codeql_finding", "sum"),
            compilation_failure_or_finding_files=("affected", "sum"),
        )
        .reindex(index, fill_value=0)
        .reset_index()
    )
    summary["affected_file_rate"] = (
        summary["compilation_failure_or_finding_files"]
        .div(summary["generated_files"].where(summary["generated_files"].ne(0)))
    )
    return summary


def plot_heatmap(summary: pd.DataFrame) -> Figure:
    models = ordered_model_index(
        pd.MultiIndex.from_frame(summary[MODEL_COLUMNS].drop_duplicates()),
    )
    categories = summary["category"].drop_duplicates().tolist()
    values = summary.pivot(
        index=MODEL_COLUMNS, columns="category", values="affected_file_rate",
    ).reindex(index=models, columns=categories)
    annotations = pd.DataFrame("", index=models, columns=categories)
    for row in summary.itertuples(index=False):
        annotation = (
            "" if not row.generated_files else
            f"{100 * row.affected_file_rate:.1f}%\n"
            f"({row.compilation_failure_or_finding_files}/{row.generated_files})"
        )
        annotations.loc[(row.client, row.model), row.category] = annotation

    category_labels = {
        "datastructures": "Datastructure",
        "advanced_datastructures": "Advanced\ndatastructure",
        "novel_problems": "Novel problem",
    }
    label = "Generated files with compilation failures or CodeQL findings (%)"
    with sns.axes_style("white"), rc_context({"font.family": "serif"}):
        figure = Figure(
            figsize=(6.7, max(3.2, 0.35 * len(models) + 1.0)),
            layout="constrained",
        )
        axes = figure.subplots()
        axes.set_facecolor("#eeeeee")
        sns.heatmap(
            values.astype(float) * 100,
            annot=annotations.to_numpy(), fmt="", annot_kws={"fontsize": 8},
            cmap="Blues", vmin=0, vmax=100, linewidths=0.5, linecolor="white",
            xticklabels=[
                category_labels.get(name, name.replace("_", " ").title())
                for name in categories
            ],
            yticklabels=[heatmap_model_label(*model) for model in models],
            cbar_kws={
                "label": label,
                "ticks": [0, 25, 50, 75, 100],
                "fraction": 0.05,
                "pad": 0.03,
            },
            ax=axes,
        )
        for row_index, model in enumerate(models):
            for column_index, category in enumerate(categories):
                if pd.isna(values.loc[model, category]):
                    axes.text(
                        column_index + 0.5, row_index + 0.5, "N/A",
                        ha="center", va="center", fontsize=8,
                    )
        boundaries = [
            index for index in range(1, len(models))
            if models[index][0] != models[index - 1][0]
        ]
        if boundaries:
            axes.hlines(boundaries, 0, len(categories), colors="black", linewidth=0.8)
        axes.set(xlabel="", ylabel="")
        axes.tick_params(axis="both", rotation=0, labelsize=8, length=0)
        figure.axes[1].tick_params(labelsize=8)
        figure.axes[1].set_ylabel(label, fontsize=8)
    return figure


def plot_bar_chart(summary: pd.DataFrame) -> Figure:
    models = ordered_model_index(
        pd.MultiIndex.from_frame(summary[MODEL_COLUMNS].drop_duplicates()),
    )
    categories = summary["category"].drop_duplicates().tolist()
    category_labels = {
        "datastructures": "Datastructure",
        "advanced_datastructures": "Advanced datastructure",
        "novel_problems": "Novel problem",
    }
    label = "Generated files with compilation failures or CodeQL findings (%)"
    colors = sns.color_palette("colorblind", n_colors=len(categories))
    bar_height = 0.72 / len(categories)
    with sns.axes_style("white"), rc_context({"font.family": "serif"}):
        figure = Figure(
            figsize=(6.7, max(3.2, 0.52 * len(models) + 1.0)),
            layout="constrained",
        )
        axes = figure.subplots()
        for index, category in enumerate(categories):
            rows = summary.loc[summary["category"].eq(category)].set_index(
                MODEL_COLUMNS,
            ).reindex(models)
            positions = [
                row + (index - (len(categories) - 1) / 2) * bar_height
                for row in range(len(models))
            ]
            axes.barh(
                positions, rows["affected_file_rate"].astype(float) * 100,
                height=bar_height * 0.9, color=colors[index],
                label=category_labels.get(category, category.replace("_", " ").title()),
            )
            for position, row in zip(positions, rows.itertuples(), strict=True):
                if not row.generated_files:
                    axes.text(1, position, "N/A", va="center", fontsize=8)
                    continue
                percentage = row.affected_file_rate * 100
                inside = percentage >= 70
                axes.text(
                    percentage + (-1 if inside else 1), position,
                    f"{percentage:.1f}% "
                    f"({row.compilation_failure_or_finding_files}/{row.generated_files})",
                    ha="right" if inside else "left", va="center", fontsize=8,
                    bbox={"facecolor": "white", "edgecolor": "none", "alpha": 0.85, "pad": 0.3},
                )
        for index in range(1, len(models)):
            if models[index][0] != models[index - 1][0]:
                axes.axhline(index - 0.5, color="0.7", linewidth=0.6)
        axes.set(
            xlim=(0, 100), ylim=(-0.6, len(models) - 0.4),
            xlabel=label, ylabel="",
        )
        axes.set_yticks(range(len(models)), [heatmap_model_label(*model) for model in models])
        axes.set_xticks([0, 25, 50, 75, 100])
        axes.invert_yaxis()
        axes.grid(axis="x", alpha=0.2)
        axes.set_axisbelow(True)
        axes.tick_params(axis="both", labelsize=8, length=0)
        axes.xaxis.label.set_size(8)
        axes.legend(
            loc="lower center", bbox_to_anchor=(0.5, 1.01), ncol=1,
            fontsize=8, frameon=False,
        )
        sns.despine(ax=axes, left=True)
    return figure


def run(errors_file: Path, output_dir: Path) -> Path:
    summary = affected_file_rates(load_results(errors_file))
    output_dir.mkdir(parents=True, exist_ok=True)
    stem = output_dir / "codeql_finding_rates"
    summary.to_csv(stem.with_suffix(".csv"), index=False)
    for name, plot in [
        ("codeql_finding_rates", plot_heatmap),
        ("codeql_finding_rates_bars", plot_bar_chart),
    ]:
        figure = plot(summary)
        for extension in (".pdf", ".png"):
            figure.savefig(output_dir / f"{name}{extension}", dpi=300)
        figure.clear()
    return stem


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Plot generated-file proportions with compilation failures or "
            "reported CodeQL findings."
        )
    )
    parser.add_argument("errors_file", type=Path)
    parser.add_argument("--output-dir", type=Path, default=Path("thesis/figures"))
    args = parser.parse_args(argv)
    try:
        stem = run(args.errors_file, args.output_dir)
    except (OSError, ValueError) as error:
        print(f"CodeQL overview figures failed: {error}", file=sys.stderr)
        return 1
    print(f"Wrote {stem}.csv and heatmap/bar-chart figures in {stem.parent}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
