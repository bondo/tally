"""Runs one unittest module over N processes, split by test (M1-213.3, check-speed item 3).

A test module ends with: sys.exit(shard_tests.main(sys.modules[__name__], sys.argv[1:]))
Usage: python3 -I scripts/test_prompt_rules.py [--jobs N] [Class.test_name ...]   (default: serial, all tests)

With --jobs N the module's test ids are spread over N child processes (the module run again with the ids of its shard), by the partition
and the count check of scripts/hooks/run_hook_tests.py. The module may define SHARD_WEIGHTS (test id -> rough seconds) to balance the
shards; unlisted tests count 1. The parent fails if a child fails, if a test is in no shard or in two, or if the shards ran a different
number of tests than the module has. Every run, serial or in a child, fails on a skipped test, an expected failure or an unexpected
success, as the hook test runner does. Subtests are counted too: the summary line reads the same serial and sharded.
"""

import argparse
import concurrent.futures
import importlib.util
import os
import subprocess
import sys
import unittest
from collections import Counter
from collections.abc import Iterator
from pathlib import Path
from types import ModuleType
from typing import Any

_spec = importlib.util.spec_from_file_location("run_hook_tests", Path(__file__).resolve().parent / "hooks" / "run_hook_tests.py")
assert _spec is not None and _spec.loader is not None, "scripts/hooks/run_hook_tests.py is missing"
hook_runner = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(hook_runner)
partition = hook_runner.partition
SHARD_LINE = "shard: ran "


class CountingResult(unittest.TextTestResult):
    """Also counts the subtests that ran (testsRun counts a test once, however many subtests it has)."""

    def __init__(self, *args: Any, **kwargs: Any) -> None:
        super().__init__(*args, **kwargs)
        self.subtests = 0

    def addSubTest(self, test: unittest.TestCase, subtest: unittest.TestCase, err: Any) -> None:
        self.subtests += 1
        super().addSubTest(test, subtest, err)


def flatten(suite: unittest.TestSuite) -> Iterator[unittest.TestCase]:
    for t in suite:
        yield from flatten(t) if isinstance(t, unittest.TestSuite) else [t]


def test_ids(module: ModuleType) -> list[str]:
    """Every test of the module as `Class.test_name`, the form the children are given."""
    return [t.id()[len(t.__module__) + 1 :] for t in flatten(unittest.TestLoader().loadTestsFromModule(module))]


def run_serial(module: ModuleType, names: list[str]) -> int:
    loader = unittest.TestLoader()
    suite = loader.loadTestsFromNames(names, module) if names else loader.loadTestsFromModule(module)
    result = unittest.TextTestRunner(stream=sys.stdout, verbosity=1, resultclass=CountingResult).run(suite)
    assert isinstance(result, CountingResult)
    problems = hook_runner.result_problems(result)
    for p in problems:
        print(f"tests: {p}", file=sys.stderr)
    print(f"{SHARD_LINE}{result.testsRun} tests, {result.subtests} subtests")
    return 0 if result.wasSuccessful() and not problems else 1


def split_problem(ids: list[str], shards: list[list[str]]) -> str | None:
    """None when every test is in exactly one shard, else a message naming the tests that are in none or in two."""
    seen = Counter(t for s in shards for t in s)
    missing = sorted(set(ids) - set(seen))
    twice = sorted(t for t, n in seen.items() if n > 1)
    unknown = sorted(set(seen) - set(ids))
    parts = [f"{what}: {', '.join(names)}" for what, names in (("in no shard", missing), ("in two shards", twice), ("not a test", unknown)) if names]
    return "; ".join(parts) or None


def shard_counts(out: str) -> tuple[int, int] | None:
    for ln in reversed(out.splitlines()):
        if ln.startswith(SHARD_LINE):
            tests, subtests = ln[len(SHARD_LINE) :].replace(",", "").split()[::2]
            return int(tests), int(subtests)
    return None


def module_file(module: ModuleType) -> str:
    assert module.__file__ is not None, "the module must be a file"
    return os.path.abspath(module.__file__)


def run_shard(module: ModuleType, names: list[str]) -> tuple[list[str], int, str]:
    r = subprocess.run([sys.executable, "-I", module_file(module), *names], capture_output=True, text=True)
    return names, r.returncode, r.stdout + r.stderr


def run_parallel(module: ModuleType, jobs: int) -> int:
    ids = test_ids(module)
    if not ids:
        print("tests: no tests were found", file=sys.stderr)
        return 1
    shards = partition(ids, jobs, getattr(module, "SHARD_WEIGHTS", {}))
    problem = split_problem(ids, shards)
    if problem:
        print(f"tests: the split is wrong, {problem}", file=sys.stderr)
        return 1
    with concurrent.futures.ThreadPoolExecutor(max_workers=len(shards)) as pool:
        results = list(pool.map(lambda names: run_shard(module, names), shards))
    total, subtests, rc, problems = 0, 0, 0, []
    for i, (names, code, out) in enumerate(results, 1):
        got = shard_counts(out)
        print(f"--- shard {i}: {len(names)} tests (exit {code})")
        print(out if code != 0 else "\n".join(ln for ln in out.splitlines() if ln.startswith(("Ran ", "OK", SHARD_LINE))))
        if got is None or got[0] != len(names):
            problems.append(f"shard {i} ran {'no tests (no count line)' if got is None else f'{got[0]} test(s)'} of its {len(names)}")
        total += got[0] if got else 0
        subtests += got[1] if got else 0
        rc = rc or code
    problems += [p for p in [hook_runner.count_problem("", total, len(ids))] if p]
    for p in problems:
        print(f"tests: {p}", file=sys.stderr)
    print(f"sharded tests: ran {total} tests, {subtests} subtests in {len(shards)} shards")
    return rc or (1 if problems else 0)


def main(module: ModuleType, argv: list[str]) -> int:
    ap = argparse.ArgumentParser(prog=os.path.basename(module_file(module)))
    ap.add_argument("--jobs", type=int, default=1)
    ap.add_argument("tests", nargs="*", help="Class.test_name to run, serially (a child is given its shard this way)")
    args = ap.parse_args(argv)
    if args.jobs < 1:
        print("tests: --jobs needs a whole number of at least 1", file=sys.stderr)
        return 2
    if args.jobs > 1 and not args.tests:
        return run_parallel(module, args.jobs)
    return run_serial(module, args.tests)
