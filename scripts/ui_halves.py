"""The two halves of the :core:data emulator tests in the `ui-part` job (M2-260, owner decision 8031249234).

The test runner splits them itself (`numShards`, `shardIndex`), so a new test class needs no list: TestRequestBuilder.ShardingFilter
(androidx.test:runner) runs a test when `Math.abs(description.hashCode()) % numShards == shardIndex`, and that hash is the one of the string
`method(class)`. This script computes the same from the sources, twice:

  * `problems`, before a run (scripts/check_ui_emulators.py): every @Test under SOURCES is in exactly one half; anything but these two
    arguments and the coverage flag (M2-149.1) on the task is refused,
  * the command, after each half: its result files hold exactly the tests its arguments give it. So the halves together ran every test,
    also when the runner changes its rule.

The command also prints what the half's time went on (M2-260.1): the sum of the tests' times, the slowest tests and the slowest classes. It is a
report only: a time that is missing or unreadable counts as nothing, and no time changes the exit code.

`--times` prints that report alone, one per directory, for the app and process-death parts, whose tests are not split (M2-260.1.2). It checks nothing: results it
cannot read are named, and the exit code stays 0.

Usage: TASKS=<the Gradle arguments> python3 -I scripts/ui_halves.py <build-outputs-dir>
       python3 -I scripts/ui_halves.py --times <build-outputs-dir>...
Exits 0 when the tests are the expected ones, 1 when not, 2 for a usage error. Standard library only (ci_scope.EMULATOR_READS)."""

import math
import os
import re
import sys
import xml.etree.ElementTree as ET
from collections.abc import Iterable, Mapping
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SOURCES = "core/data/src/androidTest"
TASK = ":core:data:connectedDebugAndroidTest"
ARG = "-Pandroid.testInstrumentationRunnerArguments."
COVERAGE = "-Ptally.deviceCoverage=true"  # collects the coverage of the same tests, filters none
SHOWN = 5  # names per line of a report
SLOWEST_TESTS = 20
SLOWEST_CLASSES = 10
# A string, a character, a block comment or a line comment. Strings are matched so that a `/*` in one opens no comment.
NO_CODE = re.compile(r'"""[\s\S]*?"""+|"(?:\\.|[^"\\\n])*"|\'(?:\\.[^\'\n]*|[^\'\\\n])\'|/\*[\s\S]*?\*/|//[^\n]*')
TEST = re.compile(r"@(?:org\.junit\.)?Test\b")
HIDDEN = re.compile(r"(?m)^\s*" + TEST.pattern)
FUNCTION = re.compile(r"(?:\([^()]*\))?(?:\s+@\w+(?:\([^()]*\))?)*\s+fun (\w+)\(\)")
CLASS = re.compile(r"(?m)^((?:\w+ )*)class (\w+)")


def tests(root: Path) -> list[str]:
    """Every :core:data emulator test as the runner names it, `method(class)`. A @Test it cannot name is a ValueError, never left out."""
    found = []
    for path in sorted((root / SOURCES).rglob("*.kt")):
        text = path.read_text(encoding="utf-8")
        if any(HIDDEN.search(m[0]) for m in NO_CODE.finditer(text)):
            raise ValueError(f"{path.name}: a line with @Test inside a block comment or a string, or scripts/ui_halves.py misreads where one starts")
        text = NO_CODE.sub("", text)
        package = re.search(r"(?m)^package ([\w.]+)", text)
        for m in TEST.finditer(text):
            function, classes = FUNCTION.match(text, m.end()), CLASS.findall(text, 0, m.start())
            line = text[text.rfind("\n", 0, m.start()) + 1 : m.start()]
            if not (package and function and classes) or line != " " * 4 or {"open", "abstract", "sealed"} & set(classes[-1][0].split()):
                raise ValueError(f"{path.name}: a @Test that is no `fun name()` directly in a final top-level class: scripts/ui_halves.py cannot name it")
            found.append(f"{function[1]}({package[1]}.{classes[-1][1]})")
    return found


def java_hash(text: str) -> int:
    """String.hashCode()."""
    units = text.encode("utf-16-be")
    value = 0
    for i in range(0, len(units), 2):
        value = (31 * value + int.from_bytes(units[i : i + 2], "big")) % 2**32
    return value - 2**32 if value >= 2**31 else value


def runs(test: str, count: int, index: int) -> bool:
    return abs(java_hash(test)) % count == index


def shard(tasks: str) -> tuple[int, int]:
    """(numShards, shardIndex) of the Gradle arguments of a half; a ValueError for anything but the task, these two and COVERAGE."""
    m = re.fullmatch(rf"{re.escape(TASK)}(?: {re.escape(COVERAGE)})? {re.escape(ARG)}numShards=([1-9]\d*) {re.escape(ARG)}shardIndex=(\d+)", tasks)
    if not m or int(m[2]) >= int(m[1]):
        raise ValueError(f"want `{TASK} [{COVERAGE}] {ARG}numShards=<n> {ARG}shardIndex=<0 to n-1>`, not `{tasks}`")
    return int(m[1]), int(m[2])


def _names(found: Iterable[str]) -> str:
    names = sorted(found)
    return ", ".join(names[:SHOWN]) + (f" and {len(names) - SHOWN} more" if len(names) > SHOWN else "")


def problems(root: Path, parts: Iterable[Mapping[str, str]]) -> list[str]:
    """What keeps the parts that run TASK from running every test exactly once."""
    out, halves = [], []
    for part in parts:
        tasks = str(part.get("tasks", ""))
        if TASK in tasks.split():
            try:
                halves.append(shard(tasks))
            except ValueError as e:
                out.append(f"part {part.get('part')}: {e}")
    try:
        times = {t: sum(runs(t, *half) for half in halves) for t in tests(root)}
    except ValueError as e:
        return [*out, str(e)]
    for lost, what in (([t for t, n in times.items() if n == 0], "in no half"), ([t for t, n in times.items() if n > 1], "in more than one half")):
        if lost:
            out.append(f"{_names(lost)} {'is' if len(lost) == 1 else 'each is'} {what} of the :core:data emulator tests")
    return out


def _seconds(case: ET.Element) -> float:
    try:
        value = float(case.get("time", ""))
    except ValueError:
        return 0.0
    return value if math.isfinite(value) and value > 0 else 0.0


def _cases(outputs: Path) -> list[ET.Element]:
    """The tests that ran, from the result files under `outputs` (the AGP layout, as in failing_tests.py); a skipped one did not run."""
    return [c for f in sorted(outputs.rglob("TEST-*.xml")) for c in ET.parse(f).getroot().iter("testcase") if c.find("skipped") is None]


def _times(cases: Iterable[ET.Element], label: str = "") -> None:
    """What the time of these tests went on, slowest first (M2-260.1)."""
    tests_: dict[str, float] = {}
    classes: dict[str, list[float]] = {}
    for c in cases:
        seconds = _seconds(c)
        tests_[f"{c.get('name')}({c.get('classname')})"] = seconds
        classes.setdefault(str(c.get("classname")), []).append(seconds)
    print(f"ui_halves: {label}test time {sum(tests_.values()):.1f} s; slowest tests, then classes:")
    for name, seconds in sorted(tests_.items(), key=lambda t: (-t[1], t[0]))[:SLOWEST_TESTS]:
        print(f"ui_halves: {seconds:7.1f} s  {name}")
    for name, spent in sorted(classes.items(), key=lambda t: (-sum(t[1]), t[0]))[:SLOWEST_CLASSES]:
        print(f"ui_halves: {sum(spent):7.1f} s  ({len(spent)} tests) {name}")


def ran(root: Path, tasks: str, outputs: Path) -> int:
    """After a half: 0 when its result files hold exactly its tests."""
    try:
        every = tests(root)
        want = {t for t in every if runs(t, *shard(tasks))}
        cases = _cases(outputs)
    except (ValueError, OSError, ET.ParseError) as e:
        print(f"ui_halves: {e}")
        return 1
    got = {f"{c.get('name')}({c.get('classname')})" for c in cases}
    print(f"ui_halves: {len(got)} of {len(every)} :core:data emulator tests ran in this half, {len(want)} expected")
    for names, what in ((want - got, "did not run"), (got - want, "ran but not expected here")):
        if names:
            print(f"ui_halves: {what}: {_names(names)}")
    _times(cases)
    return 0 if got and got == want else 1


def report(directories: Iterable[str]) -> int:
    """The times of each directory. Always 0: the connected tasks decide whether the tests passed."""
    for name in directories:
        try:
            cases = _cases(Path(name))
        except (OSError, ValueError, LookupError, ET.ParseError) as e:  # LookupError: an unknown encoding
            print(f"ui_halves: {name}: no times: {e}")
            continue
        if cases:
            _times(cases, f"{name}: ")
        else:
            print(f"ui_halves: {name}: no times: no test ran")
    return 0


def main(argv: list[str]) -> int:
    if len(argv) > 1 and argv[0] == "--times":
        return report(argv[1:])
    if len(argv) != 1 or argv[0] == "--times" or not os.environ.get("TASKS"):
        print("usage: TASKS=<the Gradle arguments> ui_halves.py <build-outputs-dir>, or ui_halves.py --times <build-outputs-dir>...", file=sys.stderr)
        return 2
    return ran(ROOT, os.environ["TASKS"], Path(argv[0]))


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
