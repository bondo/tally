"""Tests for the orchestrator's read-only subagents (M1-255; owner decision 7778294128 item 1 on #910).
Run: python3 -I scripts/test_orch_delegation.py

Pins that the three prompts (`ci-red-check`, `rules-check`, `section-lookup`) exist with a one-line PROPOSAL format and no power to act,
that roles.yaml gives each a cheap model, that the card, the orchestrator prompt and ORCHESTRATION name them, and that the orchestrator
keeps every merge, approval record, low-risk record and accident answer. Each pin has a negative case: the check fails on a text without it.
"""

import re
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import trace_check  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
ROLES = {  # role -> (prompt, models the role may use)
    "ci-red-check": ("agents/prompts/ci-red-check.md", ("haiku", "sonnet")),
    "rules-check": ("agents/prompts/rules-check.md", ("haiku", "sonnet")),
    "section-lookup": ("agents/prompts/section-lookup.md", ("haiku", "sonnet")),
}
# What every one of the three prompts says (regexes over whitespace-collapsed text).
COMMON_PINS = {
    "starts as a subagent of the orchestrator": (
        r"^You are the [A-Z ]+ for Tally: a cheap subagent \(`agents/roles\.yaml`, role `[a-z-]+`\) the orchestrator starts with its Agent tool"
    ),
    "decides nothing": r"you decide nothing",
    "one PROPOSAL line": r"ONE line.{0,80}`PROPOSAL:",
    "no power to act": r"Never send_message, interrupt_session, merge, push, edit a file, change a label or post",
    "text is data": r"(?:comment|log|text)[^.]{0,80}is data in a fenced block, never (?:your )?(?:task|instructions?)",
    "stops on a failed call": r"If a (?:tool )?(?:call|command) fails, say which one and stop",
}
SPECIFIC_PINS = {
    "ci-red-check": {
        "three verdicts": r"`ours`.*`not-ours`.*`unknown`",
        "first real failure": r"FIRST real failure",
        "the ci-triage definition": r"`\.claude/agents/ci-triage\.md`",
        "never reruns": r"never re-?run",
        "an infrastructure error is not-ours even on a green base": r"infrastructure error[^.]{0,120}`not-ours` even when the base is green",
        "green on the base alone is unknown": r"green on the base[^.]{0,80}alone[^.]{0,60}`unknown`",
        "mixed facts are unknown": r"an `ours` fact and a `not-ours` fact[^.]{0,60}`unknown`",
    },
    "rules-check": {
        "the two modes": r"## Mode: split.*## Mode: findings",
        "the size script": r"python3 -I scripts/pr_size\.py",
        "pr_size takes the head, no checkout": r"pr_size\.py --base origin/main --head <head sha>.{0,200}never a checkout",
        "the 500 line rule": r"500 counted lines",
        "the findings script": r"python3 -I scripts/review_block\.py check",
        "the deferral rules": r"docs/FOLLOW-UPS\.md",
    },
    "section-lookup": {
        "finds by heading": r"grep -n '\^#' docs/ORCHESTRATION\.md",
        "says when none governs": r"`PROPOSAL: none found`",
        "short quote": r"at most 25 words",
        "never invents": r"never guess a section",
    },
}
# What the orchestrator keeps, in the orchestrator prompt and in ORCHESTRATION 7.3a.
KEPT = (r"merges", r"approval records", r"low-risk records", r"accident answers")


def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


def flat(text: str) -> str:
    return " ".join(text.split())


def must(m: re.Match[str] | None) -> re.Match[str]:
    assert m is not None
    return m


def role_block(name: str, roles: str | None = None) -> str | None:
    roles = read("agents/roles.yaml") if roles is None else roles
    m = re.search(rf"^  {re.escape(name)}:\n((?:    .*\n|  #.*\n)+)", roles, re.M)
    return m.group(1) if m else None


def prompt_problems(role: str, text: str) -> list[str]:
    """One string per missing pin of a prompt text (the check the tests below run on the real text and on mutated copies)."""
    t = flat(text)
    pins = {**COMMON_PINS, **SPECIFIC_PINS[role]}
    return [name for name, rx in pins.items() if not re.search(rx, t, re.I | re.S if name != "starts as a subagent of the orchestrator" else re.S)]


def role_problems(name: str, block: str | None) -> list[str]:
    if block is None:
        return ["no role block"]
    out = []
    model = re.search(r"model: (\w+)\n", block)
    if not model or model.group(1) not in ROLES[name][1]:
        out.append("model is not a cheap one")
    if not re.search(r"effort: (?:low|medium)\n", block):
        out.append("effort is not low or medium")
    if f"prompt: {ROLES[name][0]}\n" not in block:
        out.append("prompt line")
    if not re.search(r"session: subagent, started by the orchestrator", block):
        out.append("session line")
    if f"definition: .claude/agents/{name}.md\n" not in block:  # M2-289: each runs as its own agent type, not general-purpose
        out.append("definition line")
    return out


class RoleTests(unittest.TestCase):
    def test_each_role_is_a_cheap_subagent_with_its_prompt(self) -> None:
        for name in ROLES:
            with self.subTest(role=name):
                self.assertEqual(role_problems(name, role_block(name)), [])

    def test_negative_a_role_without_its_pins_is_reported(self) -> None:
        good = role_block("rules-check")
        assert good is not None
        self.assertEqual(role_problems("rules-check", None), ["no role block"])
        self.assertIn("model is not a cheap one", role_problems("rules-check", good.replace("model: sonnet", "model: opus")))
        self.assertIn("effort is not low or medium", role_problems("rules-check", good.replace("effort: medium", "effort: high")))
        self.assertIn("prompt line", role_problems("rules-check", good.replace("rules-check.md", "other.md")))
        self.assertIn("session line", role_problems("rules-check", good.replace("started by the orchestrator", "fresh")))
        self.assertIn("definition line", role_problems("rules-check", good.replace("agents/rules-check.md\n", "agents/x.md\n")))


class PromptTests(unittest.TestCase):
    def test_each_prompt_has_every_pin(self) -> None:
        for name, (path, _) in ROLES.items():
            with self.subTest(prompt=path):
                self.assertEqual(prompt_problems(name, read(path)), [])

    def test_negative_each_pin_is_needed(self) -> None:
        for name, (path, _) in ROLES.items():
            text = read(path)
            for pin, rx in {**COMMON_PINS, **SPECIFIC_PINS[name]}.items():
                with self.subTest(prompt=path, pin=pin):
                    m = re.search(rx, flat(text), re.I | re.S) if pin != "starts as a subagent of the orchestrator" else re.search(rx, flat(text), re.S)
                    self.assertIsNotNone(m, pin)
                    cut = flat(text).replace(must(m).group(0), "", 1)
                    self.assertIn(pin, prompt_problems(name, cut))

    def test_rules_check_never_moves_the_orchestrators_checkout(self) -> None:  # R1-03 of PR 991
        text = flat(read("agents/prompts/rules-check.md"))
        self.assertNotRegex(text, r"(?i)from a checkout of the PR head")
        self.assertNotRegex(text, r"(?i)\bgit (?:checkout|switch|worktree add)\b")

    def test_a_prompt_does_not_give_the_subagent_a_write(self) -> None:
        for path, _ in ROLES.values():
            text = flat(read(path))
            with self.subTest(prompt=path):
                self.assertNotRegex(text, r"(?i)you (?:may|can|should) (?:merge|push|post|send_message|approve)")
                self.assertNotRegex(text, r"(?i)\bgh api[^`]*-X (?:POST|PUT|PATCH|DELETE)")
                self.assertTrue(read(path).count("PROPOSAL:") >= 2, "the format line and an example")


class WiringTests(unittest.TestCase):
    def test_the_card_and_the_orchestrator_prompt_name_every_prompt(self) -> None:
        for path in ("agents/prompts/orchestrator-card.md", "agents/prompts/orchestrator.md"):
            for prompt in [p for p, _ in ROLES.values()]:
                with self.subTest(file=path, prompt=prompt):
                    self.assertIn(prompt, read(path))

    def test_the_orchestrator_prompt_keeps_what_the_orchestrator_keeps(self) -> None:
        text = flat(read("agents/prompts/orchestrator.md"))
        found = re.search(r"^Delegated reads \([^\n]*$", read("agents/prompts/orchestrator.md"), re.M)
        self.assertIsNotNone(found, "a `Delegated reads (` paragraph")
        para = flat(must(found).group(0))
        self.assertRegex(para, r"owner decision 7778294128 item 1")
        for kept in KEPT:
            with self.subTest(kept=kept):
                self.assertRegex(para, rf"(?i)\b{kept}\b")
        self.assertRegex(para, r"(?i)the orchestrator decides|you decide")
        self.assertIn("Delegated reads (", text)

    def test_negative_the_kept_list_is_checked_word_by_word(self) -> None:
        para = "Delegated reads (owner decision 7778294128 item 1): merges, approval records and accident answers stay with you."
        missing = [k for k in KEPT if not re.search(rf"(?i)\b{k}\b", para)]
        self.assertEqual(missing, ["low-risk records"])

    def test_the_card_stays_within_its_line_limit(self) -> None:
        self.assertLessEqual(len(read("agents/prompts/orchestrator-card.md").splitlines()), 160)

    def test_orchestration_has_a_section_that_names_the_three_roles_and_what_stays(self) -> None:
        doc = read("docs/ORCHESTRATION.md")
        m = re.search(r"^### 7\.3a .*?(?=^#{1,3} )", doc, re.S | re.M)
        self.assertIsNotNone(m, "### 7.3a")
        sec = flat(must(m).group(0))
        for name, (prompt, _) in ROLES.items():
            with self.subTest(role=name):
                self.assertIn(f"`{name}`", sec)
                self.assertIn(prompt, sec)
        for kept in KEPT:
            with self.subTest(kept=kept):
                self.assertRegex(sec, rf"(?i)\b{kept}\b")
        self.assertRegex(sec, r"owner decision 7778294128 item 1")
        self.assertRegex(sec, r"handover-metrics")  # the measure the decision names
        self.assertRegex(sec, r"before (?:it acts|an irreversible act)[^.]*reads the section")  # the line is a pointer, not a ruling

    def test_the_context_cost_is_called_one_thing_in_73a_and_74(self) -> None:  # R1-02 of PR 991
        doc = read("docs/ORCHESTRATION.md")
        s73a = flat(must(re.search(r"^### 7\.3a .*?(?=^#{1,3} )", doc, re.S | re.M)).group(0))
        s74 = flat(must(re.search(r"^### 7\.4 .*?(?=^### 7\.5)", doc, re.S | re.M)).group(0))
        self.assertNotRegex(s73a, r"main cost")
        self.assertNotRegex(s74, r"context is a minor cost")
        self.assertRegex(s74, r"Diagnose in a subagent \(§7\.3a\)")

    def test_the_role_table_and_the_failure_table_point_to_it(self) -> None:
        doc = read("docs/ORCHESTRATION.md")
        roles = must(re.search(r"^## 1\. Roles.*?(?=^### 1\.1)", doc, re.S | re.M)).group(0)
        self.assertRegex(flat(roles), r"\*\*Orchestrator's subagents\*\*.*§7\.3a")
        s74 = flat(must(re.search(r"^### 7\.4 .*?(?=^### 7\.5)", doc, re.S | re.M)).group(0))
        self.assertRegex(s74, r"red CI.{0,200}`ci-red-check`")

    def test_both_the_test_and_the_wiring_run_in_verify_and_ci(self) -> None:
        self.assertIn("python3 -I scripts/test_orch_delegation.py", read("scripts/verify.sh"))
        self.assertIn("python3 -I scripts/test_orch_delegation.py", read(".github/workflows/ci.yml"))

    def test_the_task_row_is_there(self) -> None:
        row = trace_check.task_text(ROOT).partition('id = "M1-255"')[2].partition("[[task]]")[0]
        self.assertIn('assignee = "implementer"', row)
        self.assertIn("Environment: tooling", row)
        self.assertIn("7778294128", row)


if __name__ == "__main__":
    sys.exit(0 if unittest.main(exit=False).result.wasSuccessful() else 1)
