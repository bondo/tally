"""Tests for scripts/check_prompt_labels.py (M2-135): the two label lists of the orchestrator prompt and the stale state-file names of
ORCHESTRATION F14, the two things of the deleted prompt wording checker that a machine holds.
Run: python3 -I scripts/test_check_prompt_labels.py"""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "check_prompt_labels.py"
sys.path.insert(0, str(ROOT / "scripts"))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above

import check_prompt_labels  # noqa: E402  # justified: must follow the sys.path insert above

# Owner decision D4 (docs/reviews/collaborator-workflow.md section 4), written out here so a change of the script's lists fails.
TIER0 = "feedback, idea, decision, needs-collaborator, needs-owner"
NEVER = "golden-update, big-pr, owner-todo, orchestrator-state, follow-up, severity:*, target:*, owner-ok, area:*"
NEVER_LABELS = NEVER.split(", ")

PROMPT = f"""# Orchestrator
- Tier 0, no ask: reply; apply labels; open or link an issue.
  Tier 0 labels (only these): {TIER0}.
  Never apply: {NEVER}.
- Tier 1, no ask: spawn a worker to revise the product docs.
- Tier 2 needs the owner in this session: code.
"""


class LabelTests(unittest.TestCase):
    def problems(self, text: str) -> list[str]:
        return check_prompt_labels.label_problems(text)

    def broken(self, old: str, new: str) -> list[str]:
        self.assertIn(old, PROMPT)
        return self.problems(PROMPT.replace(old, new, 1))

    def test_the_decided_lists_pass_in_any_order_wrapped_or_in_backticks(self) -> None:
        self.assertEqual(self.problems(PROMPT), [])
        self.assertEqual(self.broken("feedback, idea", "`idea`,\n  feedback"), [])

    def test_a_label_added_to_tier_0_is_a_problem(self) -> None:
        for label in NEVER_LABELS + ["bug"]:
            with self.subTest(label=label):
                self.assertTrue(self.broken("needs-owner.", f"needs-owner, {label}."))

    def test_a_label_dropped_from_either_list_is_a_problem(self) -> None:
        for old in ("feedback, ", "idea, ", ", needs-owner", "golden-update, ", "big-pr, ", ", area:*"):
            with self.subTest(old=old):
                self.assertTrue(self.broken(old, ""))

    def test_a_reworded_wildcard_or_a_repeated_label_is_a_problem(self) -> None:
        self.assertTrue(self.broken("area:*", "area:x"))
        self.assertTrue(self.broken("feedback, idea", "feedback, feedback, idea"))

    def test_a_missing_second_or_hidden_list_is_a_problem(self) -> None:
        for line in (f"  Tier 0 labels (only these): {TIER0}.\n", f"  Never apply: {NEVER}.\n"):
            with self.subTest(line=line[:20]):
                self.assertTrue(self.broken(line, ""))
                self.assertTrue(self.broken(line, f"<!-- {line} -->\n"))
                self.assertTrue(self.problems(PROMPT + line))

    def test_a_never_apply_label_in_a_tier_bullet_is_a_problem(self) -> None:
        for old, new in (
            ("open or link an issue.", "add big-pr."),
            ("open or link an issue.", "set a severity:minor label."),
            ("spawn a worker to revise the product docs.", "put golden-update on the PR."),
        ):
            with self.subTest(new=new):
                self.assertTrue(self.broken(old, new))
        for label in NEVER_LABELS:
            with self.subTest(label=label):
                self.assertIn(label, self.broken("open or link an issue.", f"add {label}.")[0])

    def test_a_reworded_bullet_or_a_tier_named_inside_one_hides_no_label(self) -> None:
        for old, new in (
            ("Tier 0, no ask: reply;", "Tier 0 (no ask): add big-pr;"),
            ("Tier 1, no ask: spawn", "Tier 1: spawn"),
            ("no ask: reply;", "no ask: reply (tier 1 below), add big-pr;"),
            ("no ask: spawn", "no ask: (not tier 2) put golden-update on it; spawn"),
        ):
            with self.subTest(new=new):
                self.assertTrue(self.broken(old, new))

    def test_an_instruction_to_apply_a_never_apply_label_elsewhere_is_a_problem(self) -> None:
        for words in ("", "to every pull request that a collaborator opens the label "):
            self.assertTrue(self.problems(PROMPT + f"\nAlso apply {words}owner-ok when a collaborator asks.\n"))

    def test_a_longer_word_and_a_mention_without_apply_outside_the_bullets_pass(self) -> None:
        self.assertEqual(self.broken("open or link an issue.", "file a follow-upper."), [])
        self.assertEqual(self.problems(PROMPT + "\nYou add `golden-update` after a review round.\n"), [])


class StaleNameTests(unittest.TestCase):
    def test_each_stale_state_file_is_a_problem_in_any_case_and_across_a_line_wrap(self) -> None:
        for old in ("docs/status.md", "docs/STATUS.md", "`docs/Status.md`", "handoff/orchestrator.md", "handoff/Orchestrator.md"):
            with self.subTest(old=old):
                self.assertTrue(check_prompt_labels.stale_problems(f"Write {old} at 50% context.\n"))

    def test_other_files_and_a_hidden_comment_pass(self) -> None:
        for text in ("See docs/orchestrator-state.md.", "Write handoff/<branch>.md.", "<!-- old: docs/status.md -->"):
            with self.subTest(text=text):
                self.assertEqual(check_prompt_labels.stale_problems(text), [])


class CommandTests(unittest.TestCase):
    def prompts(self, **files: str) -> Path:
        d = Path(tempfile.mkdtemp(prefix="prompt-labels-"))
        for name, text in files.items():
            (d / f"{name}.md").write_text(text, encoding="utf-8")
        return d

    def run_script(self, *args: str) -> tuple[int, str]:
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), *args], capture_output=True, text=True)
        return r.returncode, r.stdout

    def test_the_real_prompts_pass(self) -> None:
        self.assertEqual(self.run_script(), (0, "prompt-labels: ok\n"))

    def test_a_good_directory_passes(self) -> None:
        self.assertEqual(self.run_script("--prompts", str(self.prompts(orchestrator=PROMPT, reviewer="x")))[0], 0)

    def test_a_stale_name_in_any_prompt_fails_and_names_the_file(self) -> None:
        code, out = self.run_script("--prompts", str(self.prompts(orchestrator=PROMPT, verifier="Read docs/status.md.")))
        self.assertEqual(code, 1)
        self.assertIn("verifier.md", out)

    def test_a_wrong_list_fails_and_names_the_orchestrator_prompt(self) -> None:
        code, out = self.run_script("--prompts", str(self.prompts(orchestrator=PROMPT.replace("big-pr, ", ""))))
        self.assertEqual(code, 1)
        self.assertIn("orchestrator.md", out)

    def test_only_the_orchestrator_prompt_needs_the_lists(self) -> None:
        self.assertEqual(self.run_script("--prompts", str(self.prompts(orchestrator=PROMPT, implementer="no lists")))[0], 0)

    def test_a_missing_orchestrator_prompt_fails(self) -> None:
        code, out = self.run_script("--prompts", str(self.prompts(reviewer="x")))
        self.assertEqual(code, 1)
        self.assertIn("orchestrator.md", out)

    def test_a_missing_directory_is_bad_usage(self) -> None:
        self.assertEqual(self.run_script("--prompts", "/nonexistent-dir-for-test")[0], 2)


class WiringTests(unittest.TestCase):
    def test_verify_and_ci_run_the_tests_and_the_check(self) -> None:
        verify = (ROOT / "scripts" / "verify.sh").read_text(encoding="utf-8").splitlines()
        ci = ci_jobs.expand((ROOT / ".github" / "workflows" / "ci.yml").read_text(encoding="utf-8")).splitlines()
        for name in ("test_check_prompt_labels", "check_prompt_labels"):
            cmd = f"python3 -I scripts/{name}.py"
            with self.subTest(cmd=cmd):
                self.assertEqual(len([ln for ln in verify if ln.startswith("step ") and ln.endswith(cmd)]), 1)
                self.assertEqual(len([ln for ln in ci if ln.strip() == f"run: {cmd}"]), 1)


if __name__ == "__main__":
    unittest.main()
