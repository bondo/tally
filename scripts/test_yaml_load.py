#!/usr/bin/env python3
"""Tests for yaml_load.py (M2-194): the C parser where it reads like the Python one, the Python parser everywhere else and as the fallback, and
every script and script test reads YAML through it. `yaml.load(text, Loader=yaml.SafeLoader)` (what yaml.safe_load does) is the reference.
Run: python3 -I scripts/test_yaml_load.py"""

import ast
import importlib
import os
import random
import sys
import unittest
from collections.abc import Callable
from pathlib import Path
from typing import Any
from unittest import mock

import yaml

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

# Texts libyaml reads differently from the Python parser (found by random comparison): accepted by one only, or read as another value.
DIFFER = (
    "a:\t1",
    "a: 1 \t\n",
    "a: b\t#c",
    "{\n\ta: 1\n}",
    "[a?b]",
    "{o?}",
    "- [k, v?w]",
    "[[1], a?]",
    "a: {b: [c, d?]}",
    "!",
    "n: !\ne: 1",
    "! &x",
    "- !",
    ">#",
    "a: |-#x",
    "\n\ufeff",
    "a: 1\n\ufeffb: 2",
    "%FOO bar\n---\na: 1",
    'a: "\\ud800"',
    "a: \ud800",
    "[e:]",
    "[" * 600 + "]" * 600,  # the Python parser gives up, libyaml does not
    "[" * 1000 + "]" * 1000,
    # R1-01: a standard tag where the Python parser does not end it, an explicit `?` key, another error than a YAML one from the C path
    "{x: !!null, y: 1}",
    "[!!null,]",
    "{!!null,}",
    "[!!null, a]",
    "%TAG ! tag:yaml.org,2002:\n---\n[!null,]",
    "[!<tag:yaml.org,2002:str>,]",
    "[?,,]",
    "[?,,a]",
    "- [?, , b]",
    "[a, ?,,]",
    "[? #c\n,,]",
    "- !!int >\n- !.! 2",
    '[!!int 2", !.! x]',
    "- 2001-99-99\n- !.! 2",
)
BROKEN = ("a: [", "a: 'x", "a: 1\n b: 2", "a: *none", "a: !!python/name:os.system", "- a\nb: 1", "a: @x")
ATOMS = (
    *("a", "b", "1", " ", " ", " ", "\n", "\n", "\n", ":", ": ", "-", "- ", "?", "? ", "[", "]", "{", "}", ",", ", ", "#", " #", "&x", "*x", "!"),
    *("!!str ", "!x ", "|", "|-", ">", "'", '"', "\\", "%", "@", "`", "=", "<<", "~", ".", "...", "---", "  ", "\r", "\t", "\xe9", "\x85"),
    *("\u2028", "\ufeff", "\x07", "\ud800", "\\ud800", "x", "on", "null", "true", "0x", "_", "+", "${{ x }}"),
    *("!!null", "!!int", "!<tag:yaml.org,2002:str>", "%TAG ! tag:yaml.org,2002:\n---\n", "!.!", ",,", "?,", "2001-99-99"),
)
READERS = {"load", "safe_load", "load_all", "safe_load_all", "full_load", "unsafe_load", "compose", "compose_all", "SafeLoader", "CSafeLoader"}


def outcome(load: Callable[[str], Any], text: str) -> tuple[str, ...]:
    try:
        return ("value", repr(load(text)))
    except yaml.YAMLError as e:
        return ("error", type(e).__name__, str(e))
    except RecursionError:
        return ("recursion",)
    except Exception as e:  # a constructor's own error (ValueError, KeyError, ...) must be the same one too
        return ("raises", type(e).__name__, str(e))


def reference(text: str) -> Any:
    return yaml.load(text, Loader=yaml.SafeLoader)


def repo_yaml() -> list[Path]:
    skipped = {".git", "node_modules", "build", ".gradle", ".mypy_cache"}
    return sorted(p for pattern in ("*.yml", "*.yaml") for p in ROOT.rglob(pattern) if not skipped & set(p.relative_to(ROOT).parts))


def samples(count: int) -> list[str]:
    """Random short texts, and repo lines with random insertions. Seeded: the same texts for the same repo files."""
    rng = random.Random(194)
    files = [p.read_text(encoding="utf-8").split("\n") for p in repo_yaml()]
    out = []
    for k in range(count):
        if k % 4:
            out.append("".join(rng.choice(ATOMS) for _ in range(rng.randint(1, 16))))
            continue
        lines = rng.choice(files)
        i = rng.randrange(len(lines))
        part = lines[max(0, i - 5) : i + 5]
        j = rng.randrange(len(part))
        at = rng.randrange(len(part[j]) + 1)
        part[j] = part[j][:at] + rng.choice(ATOMS) + part[j][at + rng.randint(0, 2) :]
        out.append("\n".join(part))
    return out


def own_readers(source: str) -> list[int]:
    """The lines of `source` that read YAML without yaml_load: a reader of yaml by attribute or imported from it, or yaml under another name."""
    found = []
    for node in ast.walk(ast.parse(source)):
        if isinstance(node, ast.Attribute) and node.attr in READERS and isinstance(node.value, ast.Name) and node.value.id == "yaml":
            found.append(node.lineno)
        if isinstance(node, ast.ImportFrom) and node.module == "yaml" and READERS & {a.name for a in node.names}:
            found.append(node.lineno)
        if isinstance(node, ast.Import) and any(a.name == "yaml" and a.asname for a in node.names):
            found.append(node.lineno)
    return sorted(set(found))


class Spy(yaml.SafeLoader):
    """Stands in for the C loader, with or without libyaml installed: it reads like the Python one and counts its uses."""

    uses = 0

    def __init__(self, stream: str) -> None:
        Spy.uses += 1
        super().__init__(stream)


class Refuses(Spy):
    def get_single_node(self) -> Any:
        raise yaml.YAMLError("the C parser refuses this")


# trace: M2-194
class SameResultTest(unittest.TestCase):
    def same(self, texts: tuple[str, ...] | list[str]) -> None:
        for text in texts:
            self.assertEqual(outcome(yaml_load.safe_load, text), outcome(reference, text), repr(text[:200]))

    def test_texts_the_two_parsers_read_differently(self) -> None:
        self.same(DIFFER)

    def test_broken_texts_raise_the_python_parsers_error(self) -> None:
        self.same(BROKEN)
        for text in BROKEN:
            self.assertEqual(outcome(yaml_load.safe_load, text)[0], "error", text)

    def test_every_yaml_file_of_the_repo(self) -> None:
        files = repo_yaml()
        self.assertIn(ROOT / ".github/workflows/ci.yml", files)
        self.same([p.read_text(encoding="utf-8") for p in files])

    def test_random_texts(self) -> None:
        self.same(samples(6000))


class Breaks(Spy):
    def get_single_node(self) -> Any:
        raise IndexError("the C path fails with no YAML error")


# trace: M2-194
class ParserChoiceTest(unittest.TestCase):
    def setUp(self) -> None:
        Spy.uses = 0

    def test_ci_has_the_c_parser(self) -> None:
        # The fallback is for a workstation: a CI job that installs the hash lock and gets no libyaml would lose the speed without a word.
        if os.environ.get("GITHUB_ACTIONS") == "true":
            self.assertIsNotNone(yaml_load.C_LOADER)

    def test_the_c_parser_reads_and_the_python_one_is_not_used(self) -> None:
        text = "on: push\nname: does it run? (yes)\nrun: |\n  if ! true; then echo ${{ x }}; fi\nwith: {n: 1, m: [a, b], q: 'really?', e: ''}\n"
        want = reference(text)
        with mock.patch.object(yaml_load, "C_LOADER", Spy), mock.patch.object(yaml, "load", side_effect=AssertionError("the Python parser ran")):
            self.assertEqual(yaml_load.safe_load(text), want)
            self.assertIsNone(yaml_load.safe_load(""))
        self.assertEqual(Spy.uses, 2)

    def test_a_tab_a_bom_and_a_block_header_comment_never_reach_the_c_parser(self) -> None:
        with mock.patch.object(yaml_load, "C_LOADER", Spy):
            for text in ("a:\t1", "a: 1\n\ufeffb: 2", ">#"):
                outcome(yaml_load.safe_load, text)
        self.assertEqual(Spy.uses, 0)

    def test_what_the_c_parser_refuses_goes_to_the_python_one(self) -> None:
        with mock.patch.object(yaml_load, "C_LOADER", Refuses):
            self.assertEqual(yaml_load.safe_load("a: 1"), {"a": 1})
        self.assertEqual(Spy.uses, 1)

    def test_any_error_of_the_c_path_goes_to_the_python_parser(self) -> None:
        with mock.patch.object(yaml_load, "C_LOADER", Breaks):
            self.assertEqual(yaml_load.safe_load("a: 1"), {"a": 1})
        self.assertEqual(Spy.uses, 1)

    def test_without_a_c_parser_the_python_one_reads_everything(self) -> None:
        with mock.patch.object(yaml_load, "C_LOADER", None):
            for text in (*DIFFER, *BROKEN, *(p.read_text(encoding="utf-8") for p in repo_yaml())):
                self.assertEqual(outcome(yaml_load.safe_load, text), outcome(reference, text), repr(text[:200]))
        self.assertEqual(Spy.uses, 0)

    def test_a_pyyaml_built_without_libyaml_loads(self) -> None:
        try:
            with mock.patch.dict(yaml.__dict__):
                yaml.__dict__.pop("CSafeLoader", None)
                importlib.reload(yaml_load)
                self.assertIsNone(yaml_load.C_LOADER)
                self.assertEqual(yaml_load.safe_load("a: 1"), {"a": 1})
        finally:
            importlib.reload(yaml_load)
        self.assertIs(yaml_load.C_LOADER, getattr(yaml, "CSafeLoader", None))


# trace: M2-194
class WiringTest(unittest.TestCase):
    def test_every_script_and_script_test_reads_through_yaml_load(self) -> None:
        own = {"yaml_load.py", "test_yaml_load.py"}
        found = [f"{p.name}:{n}" for p in sorted((ROOT / "scripts").rglob("*.py")) if p.name not in own for n in own_readers(p.read_text(encoding="utf-8"))]
        self.assertEqual(found, [], "read YAML with yaml_load.safe_load")

    def test_own_readers_negative_cases(self) -> None:
        self.assertEqual(own_readers("import yaml\nx = yaml.safe_load(t)\ny = yaml.load(t, Loader=yaml.SafeLoader)\n"), [2, 3])
        self.assertEqual(own_readers("from yaml import safe_load\n"), [1])
        self.assertEqual(own_readers("import yaml as y\nimport yaml\nyaml.compose(t)\nyaml.SafeLoader(t).get_single_data()\n"), [1, 3, 4])
        self.assertEqual(own_readers("import yaml, yaml_load\nyaml_load.safe_load(t)\nexcept_ = yaml.YAMLError\ns = 'yaml.safe_load(t)'\n"), [])

    def test_verify_and_ci_run_these_tests(self) -> None:
        command = "python3 -I scripts/test_yaml_load.py"
        self.assertIn(f"\nstep yaml-load-tests {command}\n", (ROOT / "scripts/verify.sh").read_text(encoding="utf-8"))
        jobs = reference(ci_jobs.expand((ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8")))["jobs"]
        self.assertIn(command, [s.get("run") for s in jobs["tasks"]["steps"]])


if __name__ == "__main__":
    unittest.main()
