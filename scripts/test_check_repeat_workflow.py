"""Tests of scripts/check_repeat_workflow.py (M2-307): each mutation of a copy of the real files must be reported.

Run: python3 -I scripts/test_check_repeat_workflow.py
"""

import shutil
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_repeat_workflow as c  # noqa: E402  # justified: must follow the sys.path insert above
import repeat_tests  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
WORKFLOW = ".github/workflows/repeat-tests.yml"
FILES = (WORKFLOW, ".github/workflows/ci.yml", ".github/workflows/ci-slow.yml", "scripts/verify.sh")


class Checker(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for name in FILES:
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, self.root / name)

    def mutated(self, old: str, new: str, name: str = WORKFLOW) -> list[str]:
        text = (ROOT / name).read_text()
        self.assertIn(old, text, "the mutation must change something")
        (self.root / name).write_text(text.replace(old, new, 1))
        return c.problems(self.root)

    def assertReported(self, found: list[str], part: str) -> None:
        self.assertTrue(any(part in p for p in found), f"no problem with {part!r} in {found}")

    def test_the_repository_passes(self) -> None:
        self.assertEqual(c.problems(ROOT), [])
        self.assertEqual(c.main(ROOT), 0)

    def test_a_missing_workflow_is_reported(self) -> None:
        (self.root / WORKFLOW).unlink()
        self.assertEqual(c.problems(self.root), ["repeat-tests.yml is missing"])
        self.assertEqual(c.main(self.root), 1)

    def test_any_other_trigger_is_refused(self) -> None:
        for trigger in ("push:", "pull_request:", "pull_request_target:", "schedule:\n    - cron: '0 3 * * *'", "workflow_call:", "workflow_run:"):
            self.assertReported(self.mutated("on:\n", f"on:\n  {trigger}\n"), "workflow_dispatch only")

    def test_any_secret_or_token_is_refused(self) -> None:
        for value in ("${{ secrets.ANY }}", "${{ github.token }}", "${{ toJSON(secrets) }}", "$GITHUB_TOKEN"):
            self.assertReported(self.mutated("MODULE: ${{ inputs.module }}", f"MODULE: ${{{{ inputs.module }}}}\n      X: {value}"), "secret")

    def test_the_token_stays_read_only(self) -> None:
        self.assertReported(self.mutated("contents: read", "contents: write"), "permissions")
        self.assertReported(self.mutated("  repeat:\n", "  repeat:\n    permissions: write-all\n"), "permissions")

    def test_the_job_has_a_bounded_timeout(self) -> None:
        for value in ("", "    timeout-minutes: 361\n", "    timeout-minutes: ${{ inputs.repeats }}\n"):
            self.assertReported(self.mutated("    timeout-minutes: 120\n", value), "timeout-minutes")

    def test_the_repeats_have_an_upper_limit_checked_before_the_build(self) -> None:
        self.assertReported(self.mutated("run: python3 -I scripts/repeat_tests.py check", "run: true"), "upper limit")
        self.assertReported(self.mutated("REPEATS: ${{ inputs.repeats }}", "REPEATS: ${{ inputs.repeats }}0"), "upper limit")
        limit = repeat_tests.MAX_REPEATS
        self.addCleanup(setattr, repeat_tests, "MAX_REPEATS", limit)
        repeat_tests.MAX_REPEATS = 100_000
        self.assertReported(c.problems(ROOT), "upper limit")

    def test_the_matrix_cannot_grow(self) -> None:
        self.assertReported(self.mutated("emulator: [1, 2, 3, 4]", "emulator: [1, 2, 3, 4, 5, 6, 7, 8]"), "frozen")

    def test_the_emulator_options_are_frozen(self) -> None:  # trace: M2-382.1
        for old, new in (("-no-boot-anim -no-metrics", "-no-boot-anim"), ("emulator-options: -no-window ", "emulator-options: ")):
            with self.subTest(old):
                self.assertReported(self.mutated(old, new), "frozen")

    def test_the_phone_is_off_the_wifi_as_in_the_ui_job(self) -> None:  # trace: M2-393
        # M2-393.3: without --or-wifi, a phone whose mobile network never comes up fails the run.
        for new in ("", "python3 -I scripts/emulator_wifi_off.py --or-wifi ; ", "python3 -I scripts/emulator_wifi_off.py && "):
            with self.subTest(new):
                self.assertReported(self.mutated("python3 -I scripts/emulator_wifi_off.py --or-wifi && ", new), "frozen")

    def test_no_input_reaches_a_shell_line(self) -> None:
        found = self.mutated("repeat_tests.py build", "repeat_tests.py build ${{ inputs.first }}")
        self.assertReported(found, "only through the job's env")

    def test_an_added_step_job_or_key_is_refused(self) -> None:
        self.assertReported(self.mutated("    steps:\n", "    steps:\n      - run: echo hi\n"), "frozen")
        text = (ROOT / WORKFLOW).read_text()
        (self.root / WORKFLOW).write_text(text + "  other:\n    runs-on: ubuntu-latest\n    steps:\n      - run: echo hi\n")
        self.assertReported(c.problems(self.root), "exactly one job")
        self.assertReported(self.mutated("env:\n  GRADLE_OPTS", "defaults:\n  run:\n    shell: sh\nenv:\n  GRADLE_OPTS"), "top-level")

    def test_a_file_without_a_job_is_a_problem_line_not_a_crash(self) -> None:
        head = (ROOT / WORKFLOW).read_text().split("jobs:\n")[0]
        for jobs in ("", "jobs:\n", "jobs:\n  repeat:\n"):
            (self.root / WORKFLOW).write_text(head + jobs)
            self.assertReported(c.problems(self.root), "frozen")

    def test_an_extra_input_is_refused(self) -> None:  # R1-01
        extra = "      extra:\n        type: string\n      repeats:\n"
        self.assertReported(self.mutated("      repeats:\n", extra), "inputs must be exactly")

    def test_an_extra_workflow_level_env_is_refused(self) -> None:  # R1-01
        extra = "-Dorg.gradle.daemon=false\n  NODE_OPTIONS: --require=./x.js\n"
        self.assertReported(self.mutated("-Dorg.gradle.daemon=false\n", extra), "top-level")

    def test_the_wiring_is_checked(self) -> None:
        verify = "step repeat-workflow python3 -I scripts/check_repeat_workflow.py"
        self.assertReported(self.mutated(verify, f"# {verify}", "scripts/verify.sh"), "verify.sh")
        ci = "          python3 -I scripts/test_repeat_tests.py\n"
        self.assertReported(self.mutated(ci, "", ".github/workflows/ci.yml"), "ci.yml")


if __name__ == "__main__":
    unittest.main()
