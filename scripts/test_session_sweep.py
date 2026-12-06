"""Tests for the orchestrator's session sweep (M1-207). Run: python3 -I scripts/test_session_sweep.py

Pins that agents/prompts/session-sweep.md exists with both modes and the one-line format, that roles.yaml gives the role a cheap
model, that the card and ORCHESTRATION name the sweep where the orchestrator would otherwise read get_session itself, and that
the worker prompts and spawn texts say a routine result sends no message (owner decision 7457791636 item 1) as a line of its own.
"""

import re
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SWEEP = "agents/prompts/session-sweep.md"
ROUTINE = "A routine result (status done, needs_owner none) sends no message: post the WORKER-RESULT on the PR and stop."


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


def section(text, start, end):
    """The text from the heading line that starts with `start` up to the next heading that starts with `end`."""
    head, found, rest = text.partition(start)
    if not found:
        raise AssertionError(f"no section {start!r}")
    return start + re.split(rf"^{re.escape(end)}", rest, maxsplit=1, flags=re.M)[0]


def own_line(text, line):
    return line in [one.strip() for one in text.splitlines()]


def card_step(n):
    card = read("agents/prompts/orchestrator-card.md")
    return re.search(rf"^{n}\. .*?(?=^\d+\. |^## )", card, re.S | re.M).group(0)


class OwnLineTests(unittest.TestCase):
    def test_a_line_of_its_own_is_found(self):
        self.assertTrue(own_line("a\n" + ROUTINE + "\nb\n", ROUTINE))

    def test_the_line_run_into_a_paragraph_is_not_found(self):
        self.assertFalse(own_line("Finish now. " + ROUTINE + " Then more.\n", ROUTINE))
        self.assertFalse(own_line("Finish now.\n", ROUTINE))


class PromptTests(unittest.TestCase):
    def test_the_prompt_has_both_modes_and_the_compact_line(self):
        text = read(SWEEP)
        for part in ("Mode: sweep", "Mode: archive", "get_session", "list_sessions", "archive_session", "ONE line per session",
                     "never the raw", "id | role | status | bucket | context % | cost_usd | last action | needs_action",
                     "at most 15 words", "scripts/agent_metrics.py session-row", "one comment on the state issue"):
            with self.subTest(part=part):
                self.assertIn(part, text)

    def test_archive_mode_posts_the_rows_before_it_archives(self):
        archive = section(read(SWEEP), "## Mode: archive", "## ")
        self.assertLess(archive.index("session-row"), archive.index("one comment"))
        self.assertLess(archive.index("one comment"), archive.index("archive_session"))
        self.assertRegex(archive, r"(?i)archive only the ids you were given")
        self.assertRegex(archive, r"(?i)no row, no archive")

    def test_the_prompt_does_not_widen_what_the_sweep_may_do(self):
        text = read(SWEEP)
        for stale in ("send_message", "merge", "interrupt_session"):
            with self.subTest(stale=stale):
                self.assertRegex(text, rf"(?i)never[^.\n]*{stale}")


class RoleTests(unittest.TestCase):
    def role(self):
        roles = read("agents/roles.yaml")
        return re.search(r"^  session-sweep:\n((?:    .*\n|  #.*\n)+)", roles, re.M).group(1)

    def test_the_role_is_cheap_and_points_to_the_prompt(self):
        block = self.role()
        self.assertRegex(block, r"model: haiku\n")
        self.assertRegex(block, r"effort: medium\n")
        self.assertIn(f"prompt: {SWEEP}", block)
        self.assertRegex(block, r"session: subagent")

    def test_no_claude_directory_definition_is_needed(self):
        self.assertNotIn(".claude/", self.role())


class WiringTests(unittest.TestCase):
    def test_the_card_steps_name_the_sweep(self):
        for n in (5, 12):
            with self.subTest(step=n):
                self.assertIn(SWEEP, card_step(n))
        self.assertRegex(" ".join(card_step(5).split()), r"never raw `get_session` calls in your own context")

    def test_orchestration_names_the_sweep_where_it_reads_sessions(self):
        doc = read("docs/ORCHESTRATION.md")
        for start, end in (("### 5.2 ", "### 5.3"), ("### 7.3 ", "### 7.4"), ("### 7.4 ", "### 7.5"), ("### 6.1 ", "### 6.2")):
            with self.subTest(section=start):
                self.assertIn(SWEEP, section(doc, start, end))

    def test_the_card_stays_within_its_line_limit(self):
        self.assertLessEqual(len(read("agents/prompts/orchestrator-card.md").splitlines()), 160)


class RoutineResultTests(unittest.TestCase):
    def test_worker_prompts_carry_the_line_on_its_own(self):
        for path in ("agents/prompts/implementer.md", "agents/prompts/reviewer.md"):
            with self.subTest(path=path):
                self.assertTrue(own_line(read(path), ROUTINE))

    def test_the_spawn_templates_carry_the_line_on_its_own(self):
        doc = read("docs/ORCHESTRATION.md")
        for start, end in (("### 8.2 ", "### 8.3"), ("### 8.3 ", "### 8.4")):
            with self.subTest(section=start):
                self.assertTrue(own_line(section(doc, start, end), ROUTINE))

    def test_section_73_and_the_card_no_longer_demand_a_message_for_every_result(self):
        s73 = section(read("docs/ORCHESTRATION.md"), "### 7.3 ", "### 7.4")
        self.assertNotIn("Every worker's **last action** is a `send_message`", s73)
        self.assertIn(ROUTINE, s73)
        self.assertNotIn("A worker's last action is a `send_message` with the one-line WORKER-RESULT",
                         read("agents/prompts/orchestrator-card.md"))


if __name__ == "__main__":
    sys.exit(0 if unittest.main(exit=False).result.wasSuccessful() else 1)
