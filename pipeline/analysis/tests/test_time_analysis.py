import io
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest.mock import patch

from pipeline.analysis.time_analysis import main, run
from pipeline.helpers import discover_model_directories


class AnalysisTimingTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.selected = self.root / "harness" / "gpt-6.1-sol" / "run-2" / "datastructures"
        self.selected.mkdir(parents=True)
        (self.selected / "Counter.java").write_text("class Counter {}\n", encoding="utf-8")

    @patch("pipeline.analysis.time_analysis.perf_counter", side_effect=[100.0, 112.5])
    @patch("pipeline.analysis.time_analysis.analyze.run")
    def test_times_only_selected_sources_without_correctness_or_existing_results(
        self, analyze, clock,
    ):
        existing_report = self.selected / "results" / "old.json"
        existing_report.parent.mkdir()
        existing_report.write_text("original report\n", encoding="utf-8")
        for sibling in (
            self.selected.parent / "novel_problems",
            self.selected.parent.parent / "run-1" / "datastructures",
        ):
            sibling.mkdir(parents=True)
            (sibling / "Other.java").write_text("class Other {}\n", encoding="utf-8")

        def check_workspace(root, **kwargs):
            directories = discover_model_directories(root)
            self.assertEqual(len(directories), 1)
            staged = directories[0]
            self.assertEqual(staged.name, "datastructures")
            self.assertEqual(staged.parent.name, "gpt-6.1-sol")
            self.assertEqual([path.name for path in staged.iterdir()], ["Counter.java"])
            self.assertEqual(
                (staged / "Counter.java").read_text(encoding="utf-8"), "class Counter {}\n",
            )
            (staged / "Counter.java").write_text("changed copy\n", encoding="utf-8")
            return True

        analyze.side_effect = check_workspace
        with redirect_stdout(io.StringIO()) as output:
            self.assertTrue(run(
                self.selected, codeql="/tools/codeql", infer="/tools/infer",
                sokrates="java -jar /tools/sokrates.jar",
            ))
        self.assertIn("Analysis elapsed: 12.500 seconds", output.getvalue())
        self.assertEqual(analyze.call_args.kwargs, {
            "codeql": "/tools/codeql", "infer": "/tools/infer",
            "sokrates": "java -jar /tools/sokrates.jar",
            "overwrite": True, "correctness": False,
        })
        self.assertFalse(analyze.call_args.args[0].exists())
        self.assertEqual(existing_report.read_text(encoding="utf-8"), "original report\n")
        self.assertEqual(
            (self.selected / "Counter.java").read_text(encoding="utf-8"), "class Counter {}\n",
        )

    @patch("pipeline.analysis.time_analysis.analyze.run", return_value=False)
    def test_reports_failed_analysis_time_and_returns_nonzero(self, analyze):
        with redirect_stdout(io.StringIO()) as output:
            self.assertEqual(main([str(self.selected)]), 1)
        self.assertIn("Analysis elapsed:", output.getvalue())
        self.assertIn("Analysis status: failed", output.getvalue())

    @patch("pipeline.analysis.time_analysis.analyze.run")
    def test_rejects_broader_empty_or_missing_directories(self, analyze):
        empty = self.selected.parent / "novel_problems"
        empty.mkdir()
        for path in (self.root, self.selected.parent, empty, self.root / "missing"):
            with self.subTest(path=path), redirect_stderr(io.StringIO()) as errors:
                self.assertEqual(main([str(path)]), 1)
                self.assertIn("Analysis timing failed:", errors.getvalue())
        analyze.assert_not_called()


if __name__ == "__main__":
    unittest.main()
