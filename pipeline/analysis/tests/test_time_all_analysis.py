import io
import json
import tempfile
import unittest
from contextlib import redirect_stdout
from datetime import datetime, timedelta
from pathlib import Path
from unittest.mock import patch

from pipeline.analysis.analyze import StepTiming
from pipeline.analysis.codeql import analyzer as codeql_analyzer
from pipeline.analysis.infer import racerd
from pipeline.analysis.sokrates import analyzer as sokrates_analyzer
from pipeline.analysis.time_all_analysis import main, save


class BatchTimingTests(unittest.TestCase):
    @patch("pipeline.analysis.time_all_analysis.perf_counter", side_effect=[0, 10, 10, 40])
    @patch("pipeline.analysis.time_all_analysis.subprocess.run")
    @patch("pipeline.analysis.time_all_analysis.racerd.infer_version", return_value="infer-test")
    @patch("pipeline.analysis.time_all_analysis.codeql_analyzer.codeql_version", return_value="test")
    @patch("pipeline.analysis.time_all_analysis.analyze.run")
    def test_measures_all_combinations_and_persists_partial_outcomes_and_group_statistics(
        self, analyze, codeql_version, infer_version, java, clock,
    ):
        java.return_value.stderr = "java-test"

        def fake_analyze(source, **kwargs):
            successful = source.parent.name == "run-1"
            self.assertFalse(kwargs["correctness"])
            self.assertTrue(kwargs["overwrite"])
            kwargs["timings"].append(StepTiming("Infer", 5.0, successful, ""))
            for report_path in (
                codeql_analyzer.report_path, racerd.report_path, sokrates_analyzer.report_path,
            ):
                path = report_path(source)
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(json.dumps({"files": [{
                    "file": "Counter.java", "analyzed": successful, "stderr": "compile error",
                }]}), encoding="utf-8")
            return successful

        analyze.side_effect = fake_analyze
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            generation = root / "date:test"
            for run_name in ("run-1", "run-2"):
                source = generation / "client" / "model" / run_name / "datastructures"
                source.mkdir(parents=True)
                (source / "Counter.java").write_text("class Counter {}\n", encoding="utf-8")
            output, report = root / "results.json", root / "timing_results.md"
            with redirect_stdout(io.StringIO()):
                self.assertEqual(main([
                    str(generation), "--output", str(output), "--report", str(report),
                ]), 1)
            document = json.loads(output.read_text(encoding="utf-8"))
            self.assertEqual(document["status"], "completed")
            self.assertEqual(document["expected_combinations"], 2)
            self.assertEqual(len(document["combinations"]), 2)
            self.assertEqual(document["summary"]["all_attempts"]["mean_seconds"], 20)
            self.assertEqual(document["summary"]["fully_successful"]["mean_seconds"], 10)
            self.assertEqual(
                document["summary"]["by_client_model"]["client/model"]["total_seconds"], 40,
            )
            self.assertEqual(document["summary"]["coverage_by_tool"]["infer"], {
                "files": 2, "analyzed": 1, "failed": 1,
            })
            self.assertFalse(document["correctness_enabled"])
            markdown = report.read_text(encoding="utf-8")
            self.assertIn("client/model/run-1/datastructures", markdown)
            self.assertIn("client/model/run-2/datastructures", markdown)
            self.assertIn("Mean per combination | 20.00 s", markdown)
            self.assertIn("partial/failed", markdown)
            calendar_elapsed = document["calendar_elapsed_seconds"]
            completed = document["completed_at"]
            with patch("pipeline.analysis.time_all_analysis.datetime", wraps=datetime) as clock:
                clock.now.return_value = datetime.fromisoformat(completed) + timedelta(hours=1)
                save(document, output, report)
            refreshed = json.loads(output.read_text(encoding="utf-8"))
            self.assertEqual(refreshed["completed_at"], completed)
            self.assertEqual(refreshed["calendar_elapsed_seconds"], calendar_elapsed)
            self.assertEqual(refreshed["summary"]["all_attempts"]["total_seconds"], 40)


if __name__ == "__main__":
    unittest.main()
