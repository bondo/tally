"""Tests for scripts/orchestrator_skill.py (M1-190: the /orchestrator skill equals ORCHESTRATION 8.1). Run: python3 -I scripts/test_orchestrator_skill.py"""

import io
import re
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import orchestrator_skill  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
REAL_DOC = (ROOT / "docs" / "ORCHESTRATION.md").read_text(encoding="utf-8")
REAL_SKILL = (ROOT / ".claude" / "skills" / "orchestrator" / "SKILL.md").read_text(encoding="utf-8")
LOOKUP = (
    "gh api -X GET repos/bondo/tally/issues -f labels=orchestrator-state -f state=open -f creator=bondo -f per_page=100 "
    """--jq '[.[] | select(.pull_request == null and .user.login == "bondo") | .number]'"""
)
BOOT = "You are the orchestrator. Read state issue #{state_issue}. Predecessor: {session_id}."
DOC = (
    "### 5.1 Outgoing\n\n"
    "4. Post a handover comment; it does not carry the §8.1 prompt (it says: start with /orchestrator).\n"
    "5. Spawn the successor (the owner types /orchestrator).\n\n"
    "### 8.1 Orchestrator bootstrap\n\nThe owner types /orchestrator.\n\n"
    f"```\n{BOOT}\n```\n\n### 8.2 Implementer\n"
)
SKILL = (
    "---\nname: orchestrator\ndescription: Start the orchestrator.\ndisable-model-invocation: true\n---\n"
    f"The state issue: `{LOOKUP}`; with none or more than one, or if the call fails, say so and stop.\n"
    "The predecessor is on the Orchestrator: line: the first backticked id,\n"
    'not the one after "predecessor".\n\n## Bootstrap\n\n'
    "```\nYou are the orchestrator. Read state issue #<STATE_ISSUE>. Predecessor: <PREDECESSOR>.\n```\n"
)


def problems(doc: str = DOC, skill: str = SKILL) -> list[str]:
    with tempfile.TemporaryDirectory() as tmp:
        d, s = Path(tmp) / "O.md", Path(tmp) / "SKILL.md"
        d.write_text(doc, encoding="utf-8")
        s.write_text(skill, encoding="utf-8")
        return orchestrator_skill.check(d, s)


class SkillTest(unittest.TestCase):
    def assertProblem(self, found: list[str], text: str) -> None:
        self.assertTrue(any(text in p for p in found), found)

    def test_matching_files_pass(self) -> None:
        self.assertEqual(problems(), [])

    def test_the_repo_files_pass(self) -> None:
        self.assertEqual(orchestrator_skill.check(), [])

    def test_the_repo_skill_carries_the_doc_text_word_for_word(self) -> None:
        block = re.search(r"### 8\.1 .*?^```\n(.*?)^```", REAL_DOC, re.S | re.M)
        assert block is not None
        want = block.group(1)
        want = want.replace("{state_issue}", "<STATE_ISSUE>").replace("{session_id}", "<PREDECESSOR>")
        self.assertIn(want, REAL_SKILL)

    def test_drift_in_the_skill_fails(self) -> None:
        self.assertProblem(problems(skill=SKILL.replace("Read state issue", "Look at state issue")), "differs")

    def test_drift_in_the_doc_fails(self) -> None:
        self.assertProblem(problems(doc=DOC.replace("Predecessor:", "Previous:")), "differs")

    def test_an_unresolved_placeholder_in_the_skill_fails(self) -> None:
        self.assertProblem(problems(skill=SKILL.replace("#<STATE_ISSUE>", "#{state_issue}")), "differs")

    def test_an_unknown_placeholder_in_the_doc_fails(self) -> None:
        self.assertProblem(problems(doc=DOC.replace("{session_id}", "{who}")), "unknown placeholder")

    def test_a_doc_without_the_section_or_fence_fails(self) -> None:
        self.assertProblem(problems(doc="### 8.2 x\n"), "8.1")
        self.assertProblem(problems(doc=DOC.replace("```", "~~~")), "fenced")

    def test_a_skill_without_the_bootstrap_fence_fails(self) -> None:
        self.assertProblem(problems(skill=SKILL.replace("```", "~~~")), "fenced")

    def test_skill_frontmatter_is_checked(self) -> None:
        self.assertProblem(problems(skill=SKILL.replace("name: orchestrator", "name: orch")), "name")
        self.assertProblem(problems(skill=SKILL.replace("disable-model-invocation: true\n", "")), "disable-model-invocation")
        self.assertProblem(problems(skill=SKILL.replace("description: Start the orchestrator.\n", "")), "description")
        self.assertProblem(problems(skill=SKILL.split("---\n", 2)[2]), "frontmatter")

    def test_the_skill_finds_the_state_issue_by_label_and_owner(self) -> None:
        for old, new in (
            ("labels=orchestrator-state", "labels=follow-up"),
            ("state=open", "state=all"),
            (" -f creator=bondo", ""),
            (' and .user.login == "bondo"', ""),
            (".pull_request == null and ", ""),
        ):
            self.assertProblem(problems(skill=SKILL.replace(old, new)), "state issue lookup")

    def test_an_unknown_repository_is_a_problem_not_a_crash(self) -> None:
        error = repo_slug.RepoSlugError("no origin remote")
        with mock.patch.object(repo_slug, "resolve", side_effect=error):
            self.assertProblem(problems(), "no origin remote")

    def test_the_skill_stops_unless_exactly_one_state_issue_is_open(self) -> None:
        for gone in ("none or more than one", "if the call fails", "say so and stop"):
            self.assertProblem(problems(skill=SKILL.replace(gone, "elsewhere")), gone)

    def test_the_skill_no_longer_reads_the_pointer_line(self) -> None:
        self.assertProblem(problems(skill=SKILL + "Read the `STATE_ISSUE = ` line.\n"), "pointer line")

    def test_the_skill_says_where_the_predecessor_comes_from(self) -> None:
        self.assertProblem(problems(skill=SKILL.replace("Orchestrator:", "elsewhere")), "Orchestrator:")

    def test_the_skill_names_which_id_on_the_orchestrator_line_is_the_predecessor(self) -> None:
        self.assertProblem(problems(skill=SKILL.replace("the first backticked id", "a backticked id")), "first backticked id")
        self.assertProblem(problems(skill=SKILL.replace('not the one after "predecessor"', "")), "predecessor")

    def test_the_doc_points_at_the_skill_in_8_1_and_5_1(self) -> None:
        self.assertProblem(problems(doc=DOC.replace("The owner types /orchestrator.", "")), "8.1")
        self.assertProblem(problems(doc=DOC.replace("(the owner types /orchestrator)", "")), "5.1")
        self.assertProblem(problems(doc=DOC.replace("does not carry the §8.1 prompt", "may carry the prompt")), "5.1 step 4")

    def test_a_missing_file_is_a_problem_not_a_crash(self) -> None:
        self.assertTrue(orchestrator_skill.check(ROOT / "nope.md", ROOT / "nope2.md"))

    def test_cli_exit_codes(self) -> None:
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            self.assertEqual(orchestrator_skill.main([]), 0)
            self.assertEqual(orchestrator_skill.main(["--doc", str(ROOT / "nope.md")]), 1)
        self.assertIn("PROBLEM:", err.getvalue())


if __name__ == "__main__":
    unittest.main()
