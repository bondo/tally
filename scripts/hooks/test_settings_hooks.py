"""M1-252 (#937 M5): pins the hook wiring of .claude/settings.json. The PreToolUse matcher names exactly the tools the guard
judges (a tool missing from it is never checked), and every hook has an explicit timeout (a hook that runs into the default
limit is cut off without blocking). The checker is itself tested on broken copies.
Run: python3 -I -m unittest discover -s scripts/hooks"""

import copy
import json
import os
import unittest
from collections.abc import Callable
from typing import Any

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)
import pretooluse_guard

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
MAX_TIMEOUT = 120
GUARD_MIN_TIMEOUT = 60  # the guard may run a 15 s git call per path it resolves, and a 30 s child for the merge_ready pin


def load() -> dict[str, Any]:
    with open(os.path.join(ROOT, ".claude", "settings.json"), encoding="utf-8") as f:
        settings: dict[str, Any] = json.load(f)
    return settings


def problems(settings: dict[str, Any]) -> list[str]:
    """What is wrong with the hook wiring of a settings dict (empty list: nothing)."""
    out: list[str] = []
    hooks = settings.get("hooks") or {}
    pre = hooks.get("PreToolUse") or []
    if len(pre) != 1:
        out.append(f"PreToolUse has {len(pre)} entries, expected exactly one")
    else:
        matcher = pre[0].get("matcher")
        if (
            not isinstance(matcher, str)
            or set(matcher.split("|")) != set(pretooluse_guard.GUARDED_TOOLS)
            or matcher.count("|") + 1 != len(pretooluse_guard.GUARDED_TOOLS)
        ):
            out.append(f"PreToolUse matcher {matcher!r} is not exactly {'|'.join(pretooluse_guard.GUARDED_TOOLS)}")
        cmds = [h.get("command", "") for h in pre[0].get("hooks", [])]
        if len(cmds) != 1 or "scripts/hooks/pretooluse_guard.py" not in cmds[0]:
            out.append("the PreToolUse entry must run scripts/hooks/pretooluse_guard.py")
    for event, entries in hooks.items():
        for entry in entries:
            for h in entry.get("hooks", []):
                t = h.get("timeout")
                label = f"{event} hook {h.get('command', '')[:60]!r}"
                if not isinstance(t, int) or isinstance(t, bool) or not 1 <= t <= MAX_TIMEOUT:
                    out.append(f"{label} needs an integer timeout of 1 to {MAX_TIMEOUT} seconds, has {t!r}")
                elif event == "PreToolUse" and t < GUARD_MIN_TIMEOUT:
                    out.append(f"{label} timeout {t} is below {GUARD_MIN_TIMEOUT}")
                if event == "PreToolUse" and h.get("onFailure") != "block":  # R1-01 of #942: a guard that times out must block, not let the call run
                    out.append(f'{label} needs onFailure "block", has {h.get("onFailure")!r}')
    return out


class SettingsHooks(unittest.TestCase):
    def test_the_repository_settings_are_wired_as_pinned(self) -> None:
        self.assertEqual(problems(load()), [])

    def test_the_guard_judges_exactly_the_tools_the_matcher_names(self) -> None:
        self.assertEqual(set(pretooluse_guard.GUARDED_TOOLS), {"Bash", "Edit", "Write", "MultiEdit", "NotebookEdit"})

    def broken(self, edit: Callable[[dict[str, Any]], None]) -> list[str]:
        s = copy.deepcopy(load())
        edit(s)
        return problems(s)

    def test_a_matcher_that_drops_a_tool_or_adds_one_is_a_problem(self) -> None:
        for matcher in (
            "Bash|Edit|Write|MultiEdit",
            "Bash|Edit|Write|NotebookEdit",
            "Edit|Write|MultiEdit|NotebookEdit",
            "Bash",
            "",
            "Bash|Edit|Write|MultiEdit|NotebookEdit|Read",
            "Bash|Bash|Edit|Write|MultiEdit",
            "*",
            None,
        ):
            with self.subTest(matcher=matcher):

                def edit(s: dict[str, Any], m: str | None = matcher) -> None:
                    s["hooks"]["PreToolUse"][0]["matcher"] = m

                self.assertTrue(self.broken(edit))

    def test_a_missing_or_second_pretooluse_entry_is_a_problem(self) -> None:
        def drop(s: dict[str, Any]) -> None:
            del s["hooks"]["PreToolUse"]

        def twice(s: dict[str, Any]) -> None:
            s["hooks"]["PreToolUse"].append(copy.deepcopy(s["hooks"]["PreToolUse"][0]))

        def other(s: dict[str, Any]) -> None:
            s["hooks"]["PreToolUse"][0]["hooks"][0]["command"] = "true"

        for edit in (drop, twice, other):
            with self.subTest(edit=edit.__name__):
                self.assertTrue(self.broken(edit))

    def test_a_missing_or_odd_timeout_is_a_problem(self) -> None:
        for t in (None, 0, -1, 1.5, "60", True, MAX_TIMEOUT + 1, GUARD_MIN_TIMEOUT - 1):
            with self.subTest(timeout=t):

                def edit(s: dict[str, Any], v: object = t) -> None:
                    h = s["hooks"]["PreToolUse"][0]["hooks"][0]
                    if v is None:
                        h.pop("timeout", None)
                    else:
                        h["timeout"] = v

                self.assertTrue(self.broken(edit))

    def test_a_guard_that_can_time_out_without_blocking_is_a_problem(self) -> None:
        for v in (None, "continue", "", "Block", True):
            with self.subTest(onFailure=v):

                def edit(s: dict[str, Any], x: object = v) -> None:
                    h = s["hooks"]["PreToolUse"][0]["hooks"][0]
                    if x is None:
                        h.pop("onFailure", None)
                    else:
                        h["onFailure"] = x

                self.assertTrue(self.broken(edit))

    def test_every_event_needs_its_timeout(self) -> None:
        for event in load()["hooks"]:
            with self.subTest(event=event):

                def edit(s: dict[str, Any], ev: str = event) -> None:
                    s["hooks"][ev][-1]["hooks"][-1].pop("timeout", None)

                self.assertTrue(self.broken(edit))


if __name__ == "__main__":
    unittest.main()
