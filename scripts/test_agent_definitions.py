"""Tests for the agent definitions of the orchestrator's helpers (M2-289; finding T3 of docs/reviews/tooling-review-1.md).
Run: python3 -I scripts/test_agent_definitions.py

A helper started as `general-purpose` loads every tool. Each definition under .claude/agents/ gives one helper only the tools its
prompt needs, so it starts smaller and cannot try a call outside its job. Pinned here: each definition has exactly its tools, only the
archive one has archive_session, none can message, interrupt or schedule, roles.yaml and the orchestrator's texts name them, and
model and effort are those of roles.yaml. Each check has a negative case: it reports a definition or text that breaks it.
"""

import re
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import trace_check  # noqa: E402  # justified: must follow the sys.path insert above

AGENTS = ROOT / ".claude" / "agents"
CCR = "mcp__claude-code-remote__"
SWEEP_PROMPT = "agents/prompts/session-sweep.md"
ARCHIVE_TOOL = CCR + "archive_session"
LOOKUP_TOOLS = ("Bash", "Read", "Grep")
# definition name -> (tools, role of roles.yaml, prompt the body points to)
HELPERS = {
    "session-sweep": (("Bash", "Read", "Write", CCR + "get_session", CCR + "list_sessions"), "session-sweep", SWEEP_PROMPT),
    "session-archive": (("Bash", "Read", "Write", CCR + "get_session", ARCHIVE_TOOL), "session-sweep", SWEEP_PROMPT),
    "section-lookup": (LOOKUP_TOOLS, "section-lookup", "agents/prompts/section-lookup.md"),
    "rules-check": (LOOKUP_TOOLS, "rules-check", "agents/prompts/rules-check.md"),
    "ci-red-check": (LOOKUP_TOOLS, "ci-red-check", "agents/prompts/ci-red-check.md"),
}
# A key outside this set (mcpServers, permissionMode, hooks, disallowedTools, ...) can widen what a helper does.
KEYS = ("name", "description", "model", "effort", "tools")
# What no definition of the repository may name, whatever its job: messages, interrupts, triggers, new sessions and agents.
FORBIDDEN = (
    "send_message",
    "interrupt_session",
    "create_trigger",
    "update_trigger",
    "delete_trigger",
    "fire_trigger",
    "send_later",
    "create_session",
    "SendMessage",
    "Agent",
    "Task",
    "Workflow",
)


def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


def flat(text: str) -> str:
    return " ".join(text.split())


def split_definition(text: str) -> tuple[dict[str, str], str]:
    """The frontmatter as {key: value} and the body; a text with no frontmatter has no keys."""
    m = re.match(r"^---\n(.*?)\n---\n(.*)$", text, re.S)
    if not m:
        return {}, text
    keys = {}
    for line in m.group(1).splitlines():
        key, _, value = line.partition(":")
        keys[key.strip()] = value.strip()
    return keys, m.group(2)


def tool_list(keys: dict[str, str]) -> list[str]:
    return [t.strip() for t in keys.get("tools", "").split(",") if t.strip()]


def forbidden_tools(keys: dict[str, str]) -> list[str]:
    """The entries of a `tools` line that no definition may have; a wildcard stands for tools nobody listed."""
    return [t for t in tool_list(keys) if t.removeprefix(CCR) in FORBIDDEN or "*" in t]


def definition_problems(name: str, text: str) -> list[str]:
    tools, _, prompt = HELPERS[name]
    keys, body = split_definition(text)
    out = []
    if sorted(keys) != sorted(KEYS):
        out.append("frontmatter keys")
    if keys.get("name") != name:
        out.append("name")
    if not tool_list(keys):  # a definition without `tools` inherits every tool
        out.append("no tools line")
    elif sorted(tool_list(keys)) != sorted(tools):
        out.append("tools")
    if forbidden_tools(keys):
        out.append("forbidden tool")
    if f"`{prompt}`" not in body:
        out.append("prompt not named")
    return out


def role_block(name: str) -> str:
    m = re.search(rf"^  {re.escape(name)}:\n((?:    .*\n|  #.*\n)+)", read("agents/roles.yaml"), re.M)
    return m.group(1) if m else ""


def value(block: str, key: str) -> str:
    m = re.search(rf"^    {key}: (\S+)$", block, re.M)
    return m.group(1) if m else ""


def section(text: str, start: str) -> str:
    """The text from the heading that starts with `start` to the next heading (a `# metrics:` line of a code block is none)."""
    head, found, rest = text.partition("\n" + start)
    if not found:
        raise AssertionError(f"no section {start!r}")
    return start + re.split(r"^#{2,4} ", rest, maxsplit=1, flags=re.M)[0]


def definition_text(name: str) -> str:
    path = AGENTS / f"{name}.md"
    return path.read_text(encoding="utf-8") if path.is_file() else ""


# trace: M2-289
class DefinitionTests(unittest.TestCase):
    def test_each_helper_definition_has_exactly_its_tools(self) -> None:
        for name in HELPERS:
            with self.subTest(definition=name):
                self.assertEqual(definition_problems(name, definition_text(name)), [])

    def test_only_the_archive_definition_has_archive_session(self) -> None:
        holders = [p.stem for p in sorted(AGENTS.glob("*.md")) if ARCHIVE_TOOL in tool_list(split_definition(p.read_text(encoding="utf-8"))[0])]
        self.assertEqual(holders, ["session-archive"])

    def test_no_definition_of_the_repository_can_message_interrupt_or_schedule(self) -> None:
        for path in sorted(AGENTS.glob("*.md")):
            keys = split_definition(path.read_text(encoding="utf-8"))[0]
            with self.subTest(definition=path.stem):
                self.assertTrue(tool_list(keys), "a definition without `tools` inherits every tool")
                self.assertEqual(forbidden_tools(keys), [])

    def test_model_and_effort_are_those_of_roles_yaml(self) -> None:
        for name, (_, role, _) in HELPERS.items():
            keys, block = split_definition(definition_text(name))[0], role_block(role)
            for key in ("model", "effort"):
                with self.subTest(definition=name, key=key):
                    self.assertTrue(value(block, key))
                    self.assertEqual(keys.get(key), value(block, key))

    def test_the_sweep_definition_hands_mode_archive_to_the_archive_one(self) -> None:
        # without archive_session an archive run would post its rows and then fail to archive
        self.assertRegex(flat(split_definition(definition_text("session-sweep"))[1]), r"[Mm]ode archive.{0,120}`session-archive`.{0,80}stop")
        self.assertRegex(flat(split_definition(definition_text("session-archive"))[1]), r"Mode: archive")

    def test_a_missing_tool_is_reported_not_worked_around(self) -> None:
        for name in HELPERS:
            with self.subTest(definition=name):
                self.assertRegex(flat(split_definition(definition_text(name))[1]), r"tool .{0,80}is missing.{0,80}say which.{0,40}stop")


class NegativeTests(unittest.TestCase):
    GOOD = "---\nname: section-lookup\ndescription: d\nmodel: haiku\neffort: medium\ntools: Bash, Read, Grep\n---\nFollow `agents/prompts/section-lookup.md`.\n"

    def problems(self, old: str, new: str) -> list[str]:
        self.assertIn(old, self.GOOD)
        return definition_problems("section-lookup", self.GOOD.replace(old, new, 1))

    def test_the_good_text_has_no_problem(self) -> None:
        self.assertEqual(definition_problems("section-lookup", self.GOOD), [])

    def test_a_definition_that_breaks_a_rule_is_reported(self) -> None:
        for old, new, problem in (
            ("tools: Bash, Read, Grep\n", "", "no tools line"),
            ("Bash, Read, Grep", "Bash, Read, Grep, Edit", "tools"),
            ("Bash, Read, Grep", "Bash, Read", "tools"),
            ("Bash, Read, Grep", "Bash, Read, Grep, mcp__claude-code-remote__send_message", "forbidden tool"),
            ("Bash, Read, Grep", "Bash, Read, Grep, mcp__claude-code-remote__*", "forbidden tool"),
            ("Bash, Read, Grep", "Bash, Read, Grep, mcp__claude-code-remote__send_later", "forbidden tool"),
            ("Bash, Read, Grep", "Bash, Read, Grep, SendMessage", "forbidden tool"),
            ("effort: medium\n", "effort: medium\npermissionMode: bypassPermissions\n", "frontmatter keys"),
            ("name: section-lookup", "name: lookup", "name"),
            ("agents/prompts/section-lookup.md", "agents/prompts/other.md", "prompt not named"),
        ):
            with self.subTest(new=new, problem=problem):
                self.assertIn(problem, self.problems(old, new))

    def test_a_text_with_no_frontmatter_is_reported(self) -> None:
        self.assertIn("no tools line", definition_problems("section-lookup", "Follow `agents/prompts/section-lookup.md`.\n"))


class NamingTests(unittest.TestCase):
    def test_roles_yaml_names_every_definition_under_its_role(self) -> None:
        for name, (_, role, _) in HELPERS.items():
            key = "archive_definition" if name == "session-archive" else "definition"
            with self.subTest(definition=name):
                self.assertEqual(value(role_block(role), key), f".claude/agents/{name}.md")

    def test_roles_yaml_no_longer_says_general_purpose(self) -> None:
        self.assertNotIn("general-purpose", read("agents/roles.yaml"))

    def test_orchestration_73_names_the_two_session_definitions(self) -> None:
        text = flat(section(read("docs/ORCHESTRATION.md"), "### 7.3 Results"))
        for part in ("`.claude/agents/session-sweep.md`", "`.claude/agents/session-archive.md`"):
            with self.subTest(part=part):
                self.assertIn(part, text)
        self.assertNotIn("general-purpose", text)

    def test_orchestration_73a_names_the_three_definitions_in_place_of_general_purpose(self) -> None:
        text = flat(section(read("docs/ORCHESTRATION.md"), "### 7.3a "))
        self.assertRegex(text, r"`subagent_type`")
        self.assertIn("`.claude/agents/`", text)
        self.assertNotIn("general-purpose", text)
        self.assertNotRegex(text, r"no `\.claude/agents` definition")

    def test_every_text_that_starts_an_archive_run_names_the_archive_agent(self) -> None:
        card = read("agents/prompts/orchestrator-card.md")
        step = re.search(r"^12\. .*?(?=^\d+\. |^## )", card, re.S | re.M)
        doc = read("docs/ORCHESTRATION.md")
        for place, text in (
            ("card step 12", step.group(0) if step else ""),
            ("ORCHESTRATION 6.1", section(doc, "### 6.1 ")),
            ("ORCHESTRATION 7.4", section(doc, "### 7.4 ")),
        ):
            with self.subTest(place=place):
                self.assertIn("`session-archive`", text)

    def test_the_card_says_to_start_each_helper_as_its_own_agent_type(self) -> None:
        card = flat(read("agents/prompts/orchestrator-card.md"))
        self.assertRegex(card, r"`subagent_type`.{0,200}never `general-purpose`")

    def test_the_test_runs_in_verify_and_ci(self) -> None:
        self.assertIn("python3 -I scripts/test_agent_definitions.py", read("scripts/verify.sh"))
        self.assertIn("python3 -I scripts/test_agent_definitions.py", read(".github/workflows/ci.yml"))


class CoverageTests(unittest.TestCase):
    def test_a_trace_tag_here_counts_the_task_row_as_covered(self) -> None:  # R1-01 of PR 1517
        _, tags = trace_check.scan_tags(ROOT, {"M2-289"}, set())
        self.assertIn(("M2-289", "scripts/test_agent_definitions.py"), {(task, rel) for _, rel, task, _ in tags})


if __name__ == "__main__":
    sys.exit(0 if unittest.main(exit=False).result.wasSuccessful() else 1)
