import unittest

import pandas as pd

from pipeline.visualisation.codeql_heatmap import (
    affected_file_rates,
    plot_bar_chart,
    plot_heatmap,
)
from pipeline.visualisation.dataframes import outcomes_dataframe
from pipeline.visualisation.tests.test_dataframes import result


class CodeQLHeatmapTests(unittest.TestCase):
    def test_compilation_failure_and_findings_count_a_generated_file_once(self):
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
                compilation_status="failed",
                compilation_errors=1,
                codeql_status="failed",
                codeql_issues="",
            ),
        ]))

        row = affected_file_rates(outcomes).iloc[0]

        self.assertEqual(row["generated_files"], 4)
        self.assertEqual(row["compilation_failure_files"], 2)
        self.assertEqual(row["codeql_finding_files"], 2)
        self.assertEqual(row["compilation_failure_or_finding_files"], 3)
        self.assertEqual(row["affected_file_rate"], 3 / 4)

    def test_only_generated_rows_contribute_to_the_denominator(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(run=1, codeql_issues=1),
            result(run=2),
        ]))

        row = affected_file_rates(outcomes).iloc[0]

        self.assertEqual(row["generated_files"], 2)
        self.assertEqual(row["compilation_failure_or_finding_files"], 1)
        self.assertEqual(row["affected_file_rate"], 1 / 2)
        self.assertNotIn("expected_attempts", row.index)

    def test_failed_codeql_analysis_is_in_denominator_not_a_finding(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(
                codeql_status="failed",
                codeql_issues="",
            ),
        ]))

        row = affected_file_rates(outcomes).iloc[0]

        self.assertEqual(row["generated_files"], 1)
        self.assertEqual(row["codeql_finding_files"], 0)
        self.assertEqual(row["compilation_failure_or_finding_files"], 0)
        self.assertEqual(row["affected_file_rate"], 0)

    def test_plots_show_generated_file_denominators(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(model="partial", run=1, codeql_issues=1),
            result(model="partial", run=2),
            result(model="other", category="novel_problems", run=1),
        ]))
        summary = affected_file_rates(outcomes)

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
