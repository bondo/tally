"""Tests for scripts/emulator_retries.py and its wiring (M2-120.2, review T-03): the ui job shows the connect retries of every run.

The wiring of the ui-part step itself is frozen in check_ui_emulators.py (EXPECTED_PART).
Run: python3 -I scripts/test_emulator_retries.py"""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "emulator_retries.py"

RETRY = "12-22 10:00:01.000  4242  4260 I System.out: EmulatorRetry: the connection did not open, trying again: 2 of 3"
OTHER = "12-22 10:00:00.000  4242  4260 I System.out: nothing to see"
RESULTS = "app/build/outputs/androidTest-results/connected/debug/emulator-5554 - 14"


class Cli(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)
        self.summary = self.dir / "summary.md"

    def log(self, rel: str, *lines: str) -> None:
        path = self.dir / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(("\n".join(lines) + "\n").encode("utf-8", "surrogateescape"))

    def run_cli(self, *args: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run([sys.executable, "-I", str(SCRIPT), *args], capture_output=True, text=True, cwd=self.dir)

    def run_on(self, *dirs: str) -> subprocess.CompletedProcess[str]:
        return self.run_cli("--summary", str(self.summary), *(dirs or ("app/build/outputs",)))

    def test_a_retry_line_is_printed_with_its_test_and_put_in_the_summary(self) -> None:
        self.log(f"{RESULTS}/logcat-a.b.SyncTest-syncs.txt", OTHER, RETRY, OTHER)
        r = self.run_on()
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("emulator retries: 1 line(s) in 1 logcat file(s)", r.stdout)
        self.assertIn("a.b.SyncTest-syncs: EmulatorRetry: the connection did not open, trying again: 2 of 3", r.stdout)
        self.assertNotIn("nothing to see", r.stdout)
        text = self.summary.read_text()
        self.assertIn("### Emulator retries: 1", text)
        self.assertIn("    a.b.SyncTest-syncs: EmulatorRetry:", text)

    def test_every_line_of_every_result_directory_counts(self) -> None:
        self.log(f"{RESULTS}/logcat-a.b.OneTest-x.txt", RETRY, RETRY)
        self.log("processdeath/build/outputs/androidTest-results/connected/benchmark/dev/logcat-a.b.TwoTest-y.txt", RETRY)
        r = self.run_on("app/build/outputs", "processdeath/build/outputs", "core/data/build/outputs")
        self.assertIn("emulator retries: 3 line(s) in 2 logcat file(s)", r.stdout)

    def test_a_directory_without_a_logcat_file_is_named_beside_the_count(self) -> None:
        """A module that did not run (Gradle stops at the first failing one) must not hide behind the others' count."""
        self.log(f"{RESULTS}/logcat-a.b.OneTest-x.txt", OTHER)
        r = self.run_on("app/build/outputs", "core/data/build/outputs")
        self.assertIn("no logcat file under core/data/build/outputs", r.stdout)
        self.assertNotIn("no logcat file under app/build/outputs", r.stdout)
        self.assertIn("No logcat file under `core/data/build/outputs`.", self.summary.read_text())

    def test_no_directory_is_named_when_all_have_a_logcat_file(self) -> None:
        self.log(f"{RESULTS}/logcat-a.b.OneTest-x.txt", OTHER)
        self.assertNotIn("no logcat file", self.run_on().stdout)
        self.assertNotIn("No logcat file", self.summary.read_text())

    def test_a_run_without_a_retry_says_zero(self) -> None:
        self.log(f"{RESULTS}/logcat-a.b.SyncTest-syncs.txt", OTHER)
        r = self.run_on()
        self.assertIn("emulator retries: 0 line(s) in 1 logcat file(s)", r.stdout)
        self.assertIn("### Emulator retries: 0", self.summary.read_text())

    def test_no_logcat_file_is_not_a_count_of_zero(self) -> None:
        """A changed Gradle layout, or an emulator that never started, must not read as "no retries"."""
        self.log(f"{RESULTS}/TEST-a.xml", RETRY)
        self.log("app/build/outputs/logs/logcat-elsewhere.txt", RETRY)
        r = self.run_on("app/build/outputs", "missing/build/outputs")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("emulator retries: unknown, no logcat file", r.stdout)
        self.assertNotIn("EmulatorRetry:", r.stdout)
        self.assertIn("### Emulator retries: unknown", self.summary.read_text())

    def test_a_long_list_is_cut_in_the_summary_and_whole_in_the_log(self) -> None:
        self.log(f"{RESULTS}/logcat-a.b.SyncTest-syncs.txt", *[f"{RETRY} n{i} " + "x" * 600 for i in range(60)])
        r = self.run_on()
        self.assertIn(" n59 ", r.stdout)
        text = self.summary.read_text()
        self.assertIn("### Emulator retries: 60", text)
        self.assertIn(" n49 ", text)
        self.assertNotIn(" n50 ", text)
        self.assertIn("10 more in the job log", text)
        self.assertLess(max(map(len, text.splitlines())), 400)

    def test_bytes_that_are_not_utf8_do_not_fail_the_step(self) -> None:
        self.log(f"{RESULTS}/logcat-a.b.SyncTest-syncs.txt", "\udcff\udcfe", RETRY)
        r = self.run_on()
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("emulator retries: 1 line(s)", r.stdout)

    def test_a_printed_line_cannot_be_a_workflow_command(self) -> None:
        self.log(f"{RESULTS}/logcat-a.b.SyncTest-syncs.txt", "::error::x EmulatorRetry: y")
        out = self.run_on().stdout
        self.assertFalse([ln for ln in out.splitlines() if ln.lstrip().startswith("::")], out)

    def test_without_a_summary_file_it_only_prints(self) -> None:
        self.log(f"{RESULTS}/logcat-a.b.SyncTest-syncs.txt", RETRY)
        r = self.run_cli("app/build/outputs")
        self.assertIn("emulator retries: 1 line(s)", r.stdout)
        self.assertFalse(self.summary.exists())

    def test_no_directory_is_a_usage_error(self) -> None:
        for args in ((), ("--summary", "s.md")):
            with self.subTest(args):
                self.assertEqual(self.run_cli(*args).returncode, 2)


class Wiring(unittest.TestCase):
    def test_tasks_job_and_verify_run_these_tests(self) -> None:
        cmd = "python3 -I scripts/test_emulator_retries.py"
        jobs = yaml_load.safe_load(ci_jobs.expand((ROOT / ".github/workflows/ci.yml").read_text()))["jobs"]
        self.assertTrue(any(s.get("run") == cmd for s in jobs["tasks"]["steps"]))
        self.assertRegex((ROOT / "scripts/verify.sh").read_text(), r"(?m)^step \S+ python3 -I scripts/test_emulator_retries\.py$")


if __name__ == "__main__":
    unittest.main()
