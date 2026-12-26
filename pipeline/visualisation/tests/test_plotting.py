import io
import tempfile
import unittest
from contextlib import redirect_stderr
from pathlib import Path
from unittest.mock import patch

import pandas as pd
from matplotlib.colors import PowerNorm

from pipeline.visualisation.dataframes import (
    average_error_counts,
    error_counts,
    heatmap_model_label,
    outcomes_dataframe,
)
from pipeline.visualisation.plotting import (
    error_count_matrices,
    main,
    plot_error_table,
    plot_error_distribution_bars,
    plot_error_count_heatmap,
    plot_metric_bar_panels,
    plot_metric_heatmap,
    plot_quality_error_scatter,
    plot_sokrates_distribution,
    run,
)
from pipeline.visualisation.tests.test_dataframes import result


class PlottingTests(unittest.TestCase):
    def test_heatmap_model_labels_are_compact(self):
        self.assertEqual(
            heatmap_model_label("copilot-tools", "claude-sonnet-5.5"),
            "Harness: claude-sonnet-5.5",
        )
        self.assertEqual(
            heatmap_model_label(
                "lm-studio", "google%2Fgemma-4-e4b@reasoning-off",
            ),
            "Local: gemma-4-e4b",
        )

    def test_error_table_labels_thread_safety_qualifier_categories(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(
                infer_issues=2,
                infer_thread_safety_violation_read_write_race=1,
                infer_thread_safety_violation_unprotected_write=1,
            ),
        ]))
        figure = plot_error_table(error_counts(outcomes))
        self.addCleanup(figure.clear)
        labels = [text.get_text() for text in figure.axes[0].texts]
        self.assertIn("Read/Write Race", labels)
        self.assertIn("Unprotected Write", [label.replace("\n", " ") for label in labels])

    def test_metric_heatmap_enhances_low_values_with_power_normalization(self):
        index = pd.Index(["counter"], name="problem")
        columns = pd.MultiIndex.from_tuples(
            [("client", "zero"), ("client", "typical"), ("client", "outlier")],
            names=("client", "model"),
        )
        values = pd.DataFrame([[0, 4, 30]], index=index, columns=columns)
        figure = plot_metric_heatmap(
            values, domain="codeql", metric="codeql_issues", average_runs=False,
        )
        self.addCleanup(figure.clear)
        norm = figure.axes[0].collections[0].norm
        self.assertIsInstance(norm, PowerNorm)
        self.assertGreater(float(norm(4)), 4 / 30)

    def test_metric_heatmap_marks_non_compilable_cells_with_x(self):
        index = pd.MultiIndex.from_tuples(
            [("datastructures", "counter")], names=("category", "problem"),
        )
        columns = pd.MultiIndex.from_tuples(
            [("client", "missing"), ("client", "compiled")],
            names=("client", "model"),
        )
        values = pd.DataFrame([[float("nan"), 20]], index=index, columns=columns)
        non_compilable = pd.DataFrame(
            [[True, False]], index=index, columns=columns,
        )
        figure = plot_metric_heatmap(
            values, domain="sokrates", metric="sokrates_lines_of_code",
            average_runs=False, non_compilable=non_compilable,
        )
        self.addCleanup(figure.clear)
        self.assertIn("X", [text.get_text() for text in figure.axes[0].texts])

    def test_error_count_matrices_average_findings_and_track_incomplete_runs(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(model="api", problem="counter", run=1, codeql_issues=2),
            result(model="api", problem="counter", run=2, codeql_issues=4),
            result(model="api", problem="counter", run=3, codeql_issues=1),
            result(model="api", problem="queue", run=1),
            result(model="api", problem="queue", run=2),
            result(
                model="partial", problem="counter", run=1,
                infer_status="failed", infer_issues=0,
            ),
            result(
                model="reported", problem="counter", run=1,
                infer_status="failed", infer_issues=1,
            ),
        ]))
        run_one, _ = error_count_matrices(
            outcomes, "codeql", "datastructures", average_runs=False,
        )
        self.assertEqual(run_one.loc[("client", "api"), "counter"], 2)
        self.assertEqual(run_one.loc[("client", "api"), "queue"], 0)
        averaged, partial = error_count_matrices(
            outcomes, "codeql", "datastructures", average_runs=True,
        )
        self.assertAlmostEqual(
            averaged.loc[("client", "api"), "counter"], 7 / 3,
        )
        self.assertEqual(averaged.loc[("client", "api"), "queue"], 0)
        self.assertFalse(partial.loc[("client", "api"), "counter"])
        self.assertTrue(partial.loc[("client", "api"), "queue"])
        infer, _ = error_count_matrices(
            outcomes, "infer", "datastructures", average_runs=True,
        )
        self.assertTrue(pd.isna(infer.loc[("client", "partial"), "counter"]))
        self.assertTrue(pd.isna(infer.loc[("client", "reported"), "counter"]))

    def test_error_count_matrices_exclude_noncompilable_outputs(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(
                model="uncompiled", problem="counter", run=1,
                compilation_status="failed", compilation_errors=1,
                codeql_issues=12,
            ),
            result(
                model="uncompiled", problem="counter", run=2,
                compilation_status="failed", compilation_errors=1,
                codeql_issues=20,
            ),
            result(
                model="uncompiled", problem="counter", run=3,
                compilation_status="failed", compilation_errors=1,
                codeql_issues=30,
            ),
            result(model="partial", problem="counter", run=1, codeql_issues=2),
            result(
                model="partial", problem="counter", run=2,
                compilation_status="failed", compilation_errors=1,
                codeql_issues=100,
            ),
            result(model="partial", problem="counter", run=3, codeql_issues=4),
            result(
                model="missing", problem="counter", run=1,
                compilation_status="missing", compilation_errors="",
                codeql_status="missing", codeql_issues="",
            ),
        ]))

        counts, partial = error_count_matrices(
            outcomes, "codeql", "datastructures", average_runs=True,
        )

        self.assertEqual(counts.loc[("client", "uncompiled"), "counter"], 0)
        self.assertAlmostEqual(counts.loc[("client", "partial"), "counter"], 3)
        self.assertTrue(partial.loc[("client", "uncompiled"), "counter"])
        self.assertTrue(partial.loc[("client", "partial"), "counter"])
        self.assertTrue(pd.isna(counts.loc[("client", "missing"), "counter"]))

    def test_error_count_heatmap_places_models_on_y_and_problems_on_x(self):
        values = pd.DataFrame(
            [[0, 3], [float("nan"), 2]],
            index=pd.MultiIndex.from_tuples(
                [("openai", "model-a"), ("anthropic", "model-b")],
                names=("client", "model"),
            ),
            columns=pd.Index(["counter", "queue"], name="problem"),
        )
        partial = pd.DataFrame(
            [[False, True], [True, False]],
            index=values.index, columns=values.columns,
        )
        figure = plot_error_count_heatmap(
            values, partial, tool="codeql", category="datastructures",
            average_runs=True,
        )
        self.addCleanup(figure.clear)
        axes = figure.axes[0]
        self.assertEqual(axes.get_ylabel(), "Client / model")
        self.assertEqual(axes.get_xlabel(), "Problem")
        self.assertEqual(
            [tick.get_text() for tick in axes.get_xticklabels()],
            ["counter", "queue"],
        )
        self.assertEqual(
            [tick.get_text() for tick in axes.get_yticklabels()],
            ["OpenAI: model-a", "Anthropic: model-b"],
        )
        labels = [text.get_text() for text in axes.texts]
        self.assertNotIn("N/A", labels)
        self.assertIn("0*", labels)
        self.assertIn("3*", labels)

    def test_error_distribution_bars_show_each_finding_type_by_model_pair(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(
                client="openai", model="model-a", codeql_issues=3,
                codeql_escaping=1, codeql_safe_publication=2,
            ),
            result(
                client="anthropic", model="model-b", codeql_escaping=0,
                codeql_safe_publication=0,
            ),
        ]))
        figure = plot_error_distribution_bars(
            error_counts(outcomes), tool="codeql", average_runs=False,
        )
        self.addCleanup(figure.clear)
        axes = figure.axes[0]
        self.assertEqual(axes.get_ylabel(), "Number of findings")
        self.assertEqual(
            set(
                text.get_text()
                for text in figure.axes[1].get_legend().get_texts()
            ),
            {"Escaping", "Safe Publication"},
        )
        self.assertEqual(sum(patch.get_height() for patch in axes.patches), 3)
        self.assertEqual(
            set(tick.get_text() for tick in axes.get_xticklabels()),
            {"OpenAI: model-a", "Anthropic: model-b"},
        )

    def test_error_distribution_bar_chart_averages_runs_one_through_three(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(run=1, codeql_issues=2, codeql_escaping=2),
            result(run=2, codeql_issues=3, codeql_escaping=3),
            result(run=3, codeql_issues=4, codeql_escaping=4),
        ]))
        figure = plot_error_distribution_bars(
            average_error_counts(outcomes), tool="codeql", average_runs=True,
        )
        self.addCleanup(figure.clear)
        axes = figure.axes[0]
        self.assertEqual(axes.get_ylabel(), "Average findings per run")
        self.assertIn("average across runs 1-3", figure.texts[0].get_text())
        self.assertEqual([patch.get_height() for patch in axes.patches], [3])

    def test_metric_bar_panels_show_each_problem_and_client_model_value(self):
        index = pd.MultiIndex.from_tuples(
            [
                ("datastructures", "counter"),
                ("advanced_datastructures", "tree"),
            ],
            names=("category", "problem"),
        )
        columns = pd.MultiIndex.from_tuples(
            [("openai", "model-a"), ("anthropic", "model-b")],
            names=("client", "model"),
        )
        values = pd.DataFrame([[2, 4], [3, 5]], index=index, columns=columns)
        figure = plot_metric_bar_panels(
            values, domain="codeql", metric="codeql_issues",
            average_runs=False, panel="problem",
        )
        self.addCleanup(figure.clear)
        self.assertEqual(len(figure.axes), 2)
        self.assertEqual(
            [axis.get_title() for axis in figure.axes],
            ["Data Structures / counter", "Advanced Data Structures / tree"],
        )
        self.assertEqual(
            [patch.get_height() for patch in figure.axes[0].patches],
            [2, 4],
        )
        self.assertEqual(figure.axes[0].get_ylabel(), "Total findings")
        self.assertEqual(
            [tick.get_text() for tick in figure.axes[0].get_xticklabels()],
            ["OpenAI: model-a", "Anthropic: model-b"],
        )

    def test_sokrates_distribution_shows_mean_median_iqr_and_sample_count(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(
                client="openai", model="model-a", run=1,
                sokrates_status="success", sokrates_lines_of_code=10,
            ),
            result(
                client="openai", model="model-a", run=2,
                sokrates_status="success", sokrates_lines_of_code=30,
            ),
            result(
                client="openai", model="model-a", run=4,
                sokrates_status="failed", sokrates_lines_of_code=1000,
            ),
            result(
                client="openai", model="model-a", run=3,
                sokrates_status="success", sokrates_lines_of_code=40,
            ),
            result(
                client="copilot-tools", model="model-a", run=1,
                sokrates_status="success", sokrates_lines_of_code=20,
            ),
            result(
                client="copilot-tools", model="model-a", run=2,
                compilation_status="failed", compilation_errors=1,
                sokrates_status="success", sokrates_lines_of_code=1000,
            ),
            result(
                client="copilot-tools", model="model-a",
                category="advanced_datastructures", run=1,
                sokrates_status="success", sokrates_lines_of_code=40,
            ),
        ]))
        figure = plot_sokrates_distribution(
            outcomes, "sokrates_lines_of_code",
        )
        self.addCleanup(figure.clear)
        self.assertEqual(len(figure.axes), 2)
        self.assertEqual(
            [axis.get_xlabel() for axis in figure.axes],
            ["", "Lines of code"],
        )
        self.assertTrue(
            all(
                any(
                    label.get_visible() and label.get_text()
                    for label in axis.get_xticklabels()
                )
                for axis in figure.axes
            )
        )
        first_axis = figure.axes[0]
        labels = [tick.get_text() for tick in first_axis.get_yticklabels()]
        self.assertIn("OpenAI: model-a (n=3)", labels)
        self.assertIn("Harness: model-a (n=1)", labels)
        medians = [
            line.get_xdata()[0]
            for line in first_axis.lines
            if line.get_marker() == "o"
        ]
        self.assertEqual(medians, [30, 20])
        means = [
            line.get_xdata()[0]
            for line in first_axis.lines
            if line.get_marker() == "D"
        ]
        self.assertAlmostEqual(means[0], 80 / 3)
        self.assertEqual(means[1], 20)
        self.assertIn(
            "Mean",
            [text.get_text() for text in figure.legends[0].get_texts()],
        )
        first_iqr = (
            first_axis.containers[0].lines[2][0].get_segments()[0][:, 0].tolist()
        )
        self.assertEqual(first_iqr, [20, 35])
        self.assertLess(first_axis.get_xlim()[1], 1000)
        advanced_figure = plot_sokrates_distribution(
            outcomes,
            "sokrates_lines_of_code",
            category="advanced_datastructures",
        )
        self.addCleanup(advanced_figure.clear)
        self.assertEqual(len(advanced_figure.axes), 1)
        self.assertEqual(
            advanced_figure.axes[0].get_title(loc="right"),
            "Advanced Data Structures",
        )
        self.assertLess(
            advanced_figure.get_size_inches()[1],
            figure.get_size_inches()[1] / 2,
        )
        self.assertEqual(
            [
                tick.get_text()
                for tick in advanced_figure.axes[0].get_yticklabels()
                if tick.get_text()
            ],
            ["OpenAI: model-a (n=0)", "Harness: model-a (n=1)"],
        )

    def test_sokrates_category_distributions_share_metric_axis_limits(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(
                model="model-a", category="datastructures", run=1,
                sokrates_status="success", sokrates_lines_of_code=100,
                sokrates_unit_size_mean_loc=8,
                sokrates_conditional_complexity_mean=2,
            ),
            result(
                model="model-a", category="advanced_datastructures", run=1,
                sokrates_status="success", sokrates_lines_of_code=400,
                sokrates_unit_size_mean=14,
                sokrates_conditional_complexity_mean=4,
            ),
        ]))
        for metric in (
            "sokrates_lines_of_code",
            "sokrates_unit_size_mean_loc",
            "sokrates_conditional_complexity_mean",
        ):
            figures = [
                plot_sokrates_distribution(
                    outcomes, metric, category=category,
                )
                for category in ("datastructures", "advanced_datastructures")
            ]
            for figure in figures:
                self.addCleanup(figure.clear)
            self.assertEqual(
                figures[0].axes[0].get_xlim(),
                figures[1].axes[0].get_xlim(),
            )
            if metric == "sokrates_unit_size_mean_loc":
                self.assertEqual(figures[0].axes[0].get_xlim(), (4.0, 17.0))
            elif metric == "sokrates_conditional_complexity_mean":
                self.assertEqual(figures[0].axes[0].get_xlim(), (1.0, 5.0))
                combined_figure = plot_sokrates_distribution(outcomes, metric)
                self.addCleanup(combined_figure.clear)
                self.assertTrue(
                    all(axis.get_xlim() == (1.0, 5.0)
                        for axis in combined_figure.axes),
                )

    def test_quality_error_scatter_uses_compiled_files_with_both_analyses(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(
                problem="first", run=1,
                codeql_issues=2, infer_issues=3,
                sokrates_status="success", sokrates_lines_of_code=30,
                sokrates_unit_size_mean_loc=10,
                sokrates_conditional_complexity_mean=2,
            ),
            result(
                problem="second", category="advanced_datastructures", run=2,
                codeql_issues=0, infer_issues=1,
                sokrates_status="success", sokrates_lines_of_code=50,
                sokrates_unit_size_mean_loc=15,
                sokrates_conditional_complexity_mean=4,
            ),
            result(
                problem="third", category="novel_problems", run=1,
                codeql_issues=1, infer_issues=5,
                sokrates_status="success", sokrates_lines_of_code=70,
                sokrates_unit_size_mean_loc=18,
                sokrates_conditional_complexity_mean=3,
            ),
            result(
                problem="not-compiled", run=1,
                compilation_errors=1, compilation_status="failed",
                codeql_issues=100, infer_issues=100,
                sokrates_status="success", sokrates_lines_of_code=100,
                sokrates_unit_size_mean_loc=20,
                sokrates_conditional_complexity_mean=5,
            ),
            result(
                problem="codeql-missing", run=1,
                codeql_status="failed", codeql_issues=100,
                sokrates_status="success", sokrates_lines_of_code=120,
                sokrates_unit_size_mean_loc=22,
                sokrates_conditional_complexity_mean=6,
            ),
            result(
                problem="infer-missing", run=1,
                infer_status="missing", infer_issues=0,
                sokrates_status="success", sokrates_lines_of_code=140,
                sokrates_unit_size_mean_loc=24,
                sokrates_conditional_complexity_mean=7,
            ),
        ]))
        expected_x = {
            "sokrates_unit_size_mean_loc": [10, 15, 18],
            "sokrates_conditional_complexity_mean": [2, 4, 3],
            "sokrates_lines_of_code": [30, 50, 70],
        }
        expected_colors = None
        expected_categories = [
            "Data Structures",
            "Advanced Data Structures",
            "Novel Problems",
        ]
        for metric, x_values in expected_x.items():
            with self.subTest(metric=metric):
                figure = plot_quality_error_scatter(outcomes, metric)
                self.addCleanup(figure.clear)
                axes = figure.axes[0]
                self.assertEqual(
                    sorted(
                        (float(x), float(y))
                        for collection in axes.collections
                        for x, y in collection.get_offsets()
                    ),
                    sorted(zip(x_values, [5, 1, 6], strict=True)),
                )
                self.assertEqual(
                    [text.get_text() for text in axes.get_legend().get_texts()],
                    expected_categories,
                )
                self.assertEqual(axes.get_legend().get_title().get_text(), "Problem category")
                self.assertTrue(
                    all(collection.get_alpha() == 0.45
                        for collection in axes.collections),
                )
                colors = [
                    tuple(collection.get_facecolors()[0])
                    for collection in axes.collections
                ]
                if expected_colors is None:
                    expected_colors = colors
                else:
                    self.assertEqual(colors, expected_colors)
                self.assertEqual(
                    axes.get_ylabel(),
                    "CodeQL + Infer reported findings per file",
                )

    def test_exports_dataframes_and_nonempty_figures_with_coverage_warning(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            errors_file = root / "errors.csv"
            pd.DataFrame([
                result(run=1, infer_issues=2, infer_thread_safety_violation=2,
                       codeql_escaping=0, sokrates_status="success",
                           sokrates_lines_of_code=30,
                           sokrates_unit_size_mean_loc=10,
                           sokrates_conditional_complexity_mean=2),
                result(run=3, infer_thread_safety_violation=0, codeql_escaping=0,
                           sokrates_status="success", sokrates_lines_of_code=60,
                           sokrates_unit_size_mean_loc=20,
                           sokrates_conditional_complexity_mean=4),
            ]).to_csv(errors_file, index=False)
            (root / "passing_rates_table.png").write_bytes(b"legacy figure")
            stale_outputs = [
                root / "heatmaps/sokrates/sokrates_quality_heatmap_lines_of_code_run_1.png",
                root / "heatmaps/codeql/codeql_errors_heatmap_counts_sum_runs_1_3_datastructures.png",
                root / "bar_charts/codeql/codeql_errors_bars_by_error_type_sum_runs_1_3.png",
                root / "error_counts_sum_runs_1_3.csv",
            ]
            for path in stale_outputs:
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(b"obsolete")
            with redirect_stderr(io.StringIO()) as warnings:
                self.assertEqual(run(errors_file), root)
            self.assertFalse((root / "passing_rates_table.png").exists())
            self.assertTrue(all(not path.exists() for path in stale_outputs))
            self.assertFalse(any((root / "heatmaps").rglob("*_run_1.*")))
            self.assertFalse(any(root.rglob("*_sum_runs_1_3*")))
            self.assertTrue(
                (root / "tables/passing_rates/passing_rates_table.png").is_file(),
            )
            self.assertIn("k=3 has 2/3 attempts", warnings.getvalue())
            outcomes = pd.read_csv(root / "outcomes.csv")
            summary = pd.read_csv(root / "passing_rates.csv")
            errors = pd.read_csv(root / "error_counts_run_1.csv")
            average_errors = pd.read_csv(root / "error_counts_avg_runs_1_3.csv")
            self.assertEqual(outcomes["passed"].tolist(), [False, True])
            self.assertEqual(summary["passed"].tolist(), [0, 1])
            self.assertEqual(
                errors.loc[errors["error_type"].eq("thread_safety_violation"), "count"].tolist(),
                [2],
            )
            self.assertTrue(average_errors["run"].eq("avg_runs_1_3").all())
            for run_slug in ("run_1", "avg_runs_1_3"):
                combined_rates = pd.read_csv(
                    root / f"combined_error_rates_{run_slug}.csv",
                )
                self.assertEqual(
                    combined_rates["category"].tolist(), ["datastructures"],
                )
                self.assertIn("findings_codeql", combined_rates)
                self.assertIn("findings_infer", combined_rates)
                figure_name = f"combined_error_rates_table_{run_slug}"
                figure_directory = root / "tables/error_rates"
                self.assertTrue((figure_directory / f"{figure_name}.png").is_file())
                self.assertTrue((figure_directory / f"{figure_name}.pdf").is_file())
            for tool in ("codeql", "infer"):
                for run_slug in ("run_1", "avg_runs_1_3"):
                    rates = pd.read_csv(root / f"{tool}_error_rates_{run_slug}.csv")
                    self.assertEqual(rates["category"].tolist(), ["datastructures"])
                    figure_directory = root / "tables" / tool
                    figure_name = f"{tool}_errors_rate_table_{run_slug}"
                    self.assertTrue((figure_directory / f"{figure_name}.png").is_file())
                    self.assertTrue((figure_directory / f"{figure_name}.pdf").is_file())
            for directory, name in (
                ("tables/passing_rates", "passing_rates_table"),
                ("heatmaps/passing_rates", "passing_rates_heatmap"),
                ("tables/error_counts", "error_counts_run_1_table"),
                ("tables/error_counts", "error_counts_avg_runs_1_3_table"),
                ("bar_charts/codeql", "codeql_errors_bars_by_error_type_run_1"),
                (
                    "bar_charts/codeql",
                    "codeql_errors_bars_by_error_type_avg_runs_1_3",
                ),
                ("bar_charts/infer", "infer_errors_bars_by_error_type_run_1"),
                (
                    "bar_charts/infer",
                    "infer_errors_bars_by_error_type_avg_runs_1_3",
                ),
                ("tables/sokrates", "sokrates_quality_table_run_1"),
                ("tables/sokrates", "sokrates_quality_table_avg_runs_1_3"),
                (
                    "heatmaps/sokrates",
                    "sokrates_quality_heatmap_lines_of_code_avg_runs_1_3",
                ),
                (
                    "heatmaps/codeql",
                    "codeql_errors_heatmap_escaping_avg_runs_1_3",
                ),
                (
                    "heatmaps/codeql",
                    "codeql_errors_heatmap_counts_avg_runs_1_3_datastructures",
                ),
                (
                    "heatmaps/infer",
                    "infer_errors_heatmap_thread_safety_violation_avg_runs_1_3",
                ),
                (
                    "distributions/sokrates",
                    "sokrates_quality_distributions_lines_of_code_avg_runs_1_3",
                ),
                (
                    "distributions/sokrates",
                    "sokrates_quality_distributions_lines_of_code_avg_runs_1_3_datastructures",
                ),
                (
                    "distributions/sokrates",
                    "sokrates_quality_distributions_mean_unit_size_avg_runs_1_3_datastructures",
                ),
                (
                    "distributions/sokrates",
                    "sokrates_quality_distributions_mean_conditional_complexity_avg_runs_1_3_datastructures",
                ),
                (
                    "quality_error_relationships/figures",
                    "quality_error_relationships_mean_unit_size_scatter",
                ),
                (
                    "quality_error_relationships/figures",
                    "quality_error_relationships_mean_conditional_complexity_scatter",
                ),
                (
                    "quality_error_relationships/figures",
                    "quality_error_relationships_lines_of_code_scatter",
                ),
                (
                    "bar_charts/sokrates",
                    "sokrates_quality_bars_by_problem_lines_of_code_run_1",
                ),
                (
                    "bar_charts/codeql",
                    "codeql_errors_bars_by_category_escaping_avg_runs_1_3",
                ),
                (
                    "bar_charts/compilation",
                    "compilation_errors_bars_by_problem_errors_run_1",
                ),
                (
                    "bar_charts/correctness",
                    "correctness_bars_by_problem_probability_run_1",
                ),
            ):
                png = (root / directory / f"{name}.png").read_bytes()
                pdf = (root / directory / f"{name}.pdf").read_bytes()
                self.assertTrue(png.startswith(b"\x89PNG\r\n\x1a\n"))
                self.assertTrue(pdf.startswith(b"%PDF-"))
                self.assertGreater(len(png), 1000)
                self.assertGreater(len(pdf), 1000)

    def test_legacy_csv_warns_instead_of_guessing_individual_error_types(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "errors.csv"
            pd.DataFrame([result(infer_issues=2)]).to_csv(path, index=False)
            with redirect_stderr(io.StringIO()) as warnings:
                run(path)
            self.assertIn("2 unclassified infer findings", warnings.getvalue())

    def test_cli_reports_invalid_input_without_claiming_success(self):
        with patch("sys.stderr") as errors:
            self.assertEqual(main(["nonexistent/errors.csv"]), 1)
        self.assertIn("Plotting failed", str(errors.write.call_args_list))


if __name__ == "__main__":
    unittest.main()
