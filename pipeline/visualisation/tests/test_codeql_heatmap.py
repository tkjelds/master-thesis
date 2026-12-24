import unittest

import pandas as pd

from pipeline.visualisation.codeql_heatmap import (
    codeql_finding_rates,
    plot_bar_chart,
    plot_heatmap,
)
from pipeline.visualisation.dataframes import outcomes_dataframe
from pipeline.visualisation.tests.test_dataframes import result


class CodeQLHeatmapTests(unittest.TestCase):
    def test_only_compiled_programs_with_completed_analysis_are_in_rate(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(run=1, codeql_issues=4),
            result(run=2),
            result(
                run=3,
                compilation_status="failed",
                compilation_errors=1,
                codeql_issues=12,
            ),
            result(
                run=4,
                compilation_status="success",
                compilation_errors=0,
                codeql_status="failed",
                codeql_issues="",
            ),
            result(
                run=5,
                compilation_status="missing",
                compilation_errors="",
                codeql_status="missing",
                codeql_issues="",
            ),
        ]))

        row = codeql_finding_rates(outcomes).iloc[0]

        self.assertEqual(row["generated_files"], 5)
        self.assertEqual(row["compiled_files"], 3)
        self.assertEqual(row["analyzed_files"], 2)
        self.assertEqual(row["codeql_finding_files"], 1)
        self.assertEqual(row["codeql_finding_rate"], 1 / 2)

    def test_only_generated_rows_contribute_to_the_denominator(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(run=1, codeql_issues=1),
            result(run=2),
        ]))

        row = codeql_finding_rates(outcomes).iloc[0]

        self.assertEqual(row["generated_files"], 2)
        self.assertEqual(row["analyzed_files"], 2)
        self.assertEqual(row["codeql_finding_files"], 1)
        self.assertEqual(row["codeql_finding_rate"], 1 / 2)
        self.assertNotIn("expected_attempts", row.index)

    def test_failed_codeql_analysis_is_excluded_from_the_denominator(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(
                codeql_status="failed",
                codeql_issues="",
            ),
        ]))

        row = codeql_finding_rates(outcomes).iloc[0]

        self.assertEqual(row["generated_files"], 1)
        self.assertEqual(row["compiled_files"], 1)
        self.assertEqual(row["analyzed_files"], 0)
        self.assertEqual(row["codeql_finding_files"], 0)
        self.assertTrue(pd.isna(row["codeql_finding_rate"]))

    def test_plots_show_analyzed_file_denominators(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(model="partial", run=1, codeql_issues=1),
            result(model="partial", run=2),
            result(model="other", category="novel_problems", run=1),
        ]))
        summary = codeql_finding_rates(outcomes)

        heatmap = plot_heatmap(summary)
        self.addCleanup(heatmap.clear)
        self.assertIn("50.0%\n(1/2)", [text.get_text() for text in heatmap.axes[0].texts])
        self.assertIn("N/A", [text.get_text() for text in heatmap.axes[0].texts])

        bars = plot_bar_chart(summary)
        self.addCleanup(bars.clear)
        self.assertIn("50.0% (1/2)", [text.get_text() for text in bars.axes[0].texts])
        self.assertIn("N/A", [text.get_text() for text in bars.axes[0].texts])


if __name__ == "__main__":
    unittest.main()
