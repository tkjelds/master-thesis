import tempfile
import unittest
from pathlib import Path

import pandas as pd

from pipeline.visualisation.dataframes import outcomes_dataframe
from pipeline.visualisation.infer_rates import infer_finding_rates, plot_bar_chart, run
from pipeline.visualisation.tests.test_dataframes import result


class InferFindingRateTests(unittest.TestCase):
    def test_summed_incidence_excludes_compile_and_analysis_failures(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(run=1, problem="counter", infer_issues=2),
            result(run=1, problem="queue", infer_issues=0),
            result(
                run=2, problem="counter",
                compilation_status="failed", compilation_errors=1,
                infer_status="failed", infer_issues="",
            ),
            result(
                run=3, problem="queue",
                infer_status="failed", infer_issues="",
            ),
            result(run=4, problem="counter", infer_issues=9),
        ]))

        row = infer_finding_rates(outcomes).iloc[0]

        self.assertEqual(row["generated_files"], 4)
        self.assertEqual(row["compiled_files"], 3)
        self.assertEqual(row["analyzed_files"], 2)
        self.assertEqual(row["infer_finding_files"], 1)
        self.assertEqual(row["infer_finding_rate"], 1 / 2)

    def test_plot_labels_show_summed_incidence_and_denominators(self):
        outcomes = outcomes_dataframe(pd.DataFrame([
            result(model="partial", run=1, infer_issues=2),
            result(model="partial", run=2, infer_issues=0),
            result(
                model="unavailable", run=1,
                infer_status="failed", infer_issues="",
            ),
        ]))
        summary = infer_finding_rates(outcomes)

        figure = plot_bar_chart(summary)
        self.addCleanup(figure.clear)

        labels = [
            text.get_text()
            for axis in figure.axes
            for text in axis.texts
        ]
        self.assertIn("50.0% (1/2)", labels)
        self.assertIn("N/A", labels)

    def test_run_writes_summed_rate_summary_and_figure_files(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            errors_file = root / "errors.csv"
            pd.DataFrame([
                result(run=1, infer_issues=2),
                result(run=2, infer_issues=0),
            ]).to_csv(errors_file, index=False)
            output = root / "figures"

            stem = run(errors_file, output)

            self.assertEqual(stem, output / "infer_finding_rates_bars")
            for name in (
                "infer_finding_rates.csv",
                "infer_finding_rates_bars.pdf",
                "infer_finding_rates_bars.png",
            ):
                self.assertTrue((output / name).is_file())


if __name__ == "__main__":
    unittest.main()
