#!/usr/bin/env python3
"""Test-impact summary (M1-07, PLAN P19): which changed lines do the unit tests not execute?

Usage: python3 -I scripts/coverage_impact.py --xml <kover report.xml> --base <git ref>

Reads the Kover XML report (JaCoCo format, `./gradlew koverXmlReport`) and the diff between the merge base of <ref> and HEAD and the
working tree (committed, staged, unstaged, untracked), and prints a markdown summary: the changed lines that have code and ran no
instruction, per file. It reports and exits 0 (koverVerify is the gate). Two modules with the same package and file name would share
one entry (not a case here). Missing, unreadable or empty coverage data, or a ref that cannot be diffed, exits 2 with nothing on
stdout: "nothing uncovered" only ever means "measured, and covered".

Figures (M2-149, issue 865): `python3 -I scripts/coverage_impact.py --figures`, run at the repository root after the reports are written
(`./gradlew koverXmlReport :core:domain:pitest`), prints one CSV row per FIGURE_REPORTS scope for docs/metrics/coverage.csv: the
commit, line and branch counts, and PIT's detected and total mutants on core/domain. A missing or unusable report exits 2.

Device (M2-149.1): `--device`, run at the repository root by CI's ui job (on the two halves of ui-part, M2-260), reads the JaCoCo report
of :core:data's JVM and emulator tests together (tally.device.coverage), prints its CSV row (scope core/data+emulator) and exits 1 if
line or branch coverage is below DEVICE_FLOOR. A report without the execution data of each, or a missing or malformed report or floor, exits 2.
"""

import argparse
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from itertools import groupby
from pathlib import Path

HUNK = re.compile(r"^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@")

# The scopes R8 item 2 compares (docs/TESTING.md section 6). "overall" is the aggregate of :app and :core:domain that the 80 % floor
# applies to; :core:data is measured from its JVM tests only and is in no floor.
FIGURE_REPORTS = {
    "overall": "build/reports/kover/report.xml",
    "app": "app/build/reports/kover/report.xml",
    "core/domain": "core/domain/build/reports/kover/report.xml",
    "core/data": "core/data/build/reports/kover/report.xml",
}
PIT_SCOPE = "core/domain"
PIT_REPORT = "core/domain/build/reports/pitest/mutations.xml"
# Not in FIGURE_REPORTS: it needs the emulator, so --figures cannot make it, and it is JaCoCo, so it does not compare with core/data.
DEVICE_SCOPE = "core/data+emulator"
DEVICE_REPORT = "core/data/build/reports/tally/device-coverage/report.xml"
DEVICE_DATA = (  # M2-260: the ui job downloads the two halves of the emulator tests into these folders
    ("JVM tests", "unit_test_code_coverage", "*.exec"),
    ("first half of the emulator tests", "code_coverage/data-1", "*.ec"),
    ("second half of the emulator tests", "code_coverage/data-2", "*.ec"),
)
DEVICE_OUTPUTS = "core/data/build/outputs"
DEVICE_FLOOR = "core/data/coverage-floor.properties"
FLOOR_KEYS = ("coverageThreshold.line", "coverageThreshold.branch")
FIGURES_HEADER = "date,commit,scope,line_covered,line_total,branch_covered,branch_total,mutants_detected,mutants_total"


class CoverageError(Exception):
    """The coverage data or the diff cannot be used."""


def unquote(text: str) -> str:
    """Undo git's C-style quoting of a path (`"b/a\\tb.kt"`, octal bytes are UTF-8); an unquoted path is returned as it is."""
    if len(text) < 2 or text[0] != '"' or text[-1] != '"':
        return text
    return text[1:-1].encode().decode("unicode_escape").encode("latin-1").decode("utf-8", "replace")


def changed_lines(diff_text: str) -> dict[str, set[int]]:
    """{path: {line numbers}} of the added or changed lines of a `git diff -U0` text (new-file numbering)."""
    out: dict[str, set[int]] = {}
    path: str | None = None
    in_header = False  # between `diff --git` and the first hunk: only there is `+++ ` a file name, not added content
    for line in diff_text.splitlines():
        if line.startswith("diff --git "):
            in_header, path = True, None
        elif in_header and line.startswith("+++ "):
            target = unquote(line[4:].removesuffix("\t"))  # git adds a tab after a name that contains a space
            path = None if target == "/dev/null" else target.removeprefix("b/")
        elif m := HUNK.match(line):
            in_header = False
            start, count = int(m.group(1)), 1 if m.group(2) is None else int(m.group(2))
            if path and count:
                out.setdefault(path, set()).update(range(start, start + count))
    return out


def coverage_lines(xml_text: str) -> dict[str, dict[int, bool]]:
    """{package path/file: {line: covered}} for every line with code in a Kover (JaCoCo format) report."""
    try:
        root = ET.fromstring(xml_text)  # the DOCTYPE names a DTD that expat never fetches
    except ET.ParseError as e:
        raise CoverageError(f"the coverage report is not valid XML ({e})") from e
    if root.tag != "report":
        raise CoverageError("the file is not a coverage report (no <report> element)")
    found: dict[str, dict[int, bool]] = {}
    for package in root.iter("package"):
        for source in package.iter("sourcefile"):
            lines = {int(ln.get("nr", "0")): int(ln.get("ci", "0")) > 0 for ln in source.iter("line")}
            if lines:
                found.setdefault(f"{package.get('name', '')}/{source.get('name', '')}", {}).update(lines)
    if not found:
        raise CoverageError("no coverage data: the report has no source file with executable lines (did the tests run?)")
    return found


@dataclass
class Impact:
    uncovered: dict[str, list[int]]  # path -> sorted line numbers
    measured: int  # changed lines that have code
    unmeasured: list[str]  # changed main Kotlin files with no entry in the report


def is_main_kotlin(path: str) -> bool:
    return path.endswith(".kt") and "/src/main/" in path


def impact(changed: dict[str, set[int]], coverage: dict[str, dict[int, bool]]) -> Impact:
    uncovered: dict[str, list[int]] = {}
    unmeasured: list[str] = []
    measured = 0
    for path in sorted(changed):
        entry = next((v for k, v in coverage.items() if path.endswith("/" + k)), None)
        if entry is None:
            if is_main_kotlin(path):
                unmeasured.append(path)
            continue
        hit = sorted(n for n in changed[path] if n in entry)
        measured += len(hit)
        missed = [n for n in hit if not entry[n]]
        if missed:
            uncovered[path] = missed
    return Impact(uncovered, measured, unmeasured)


def ranges(lines: list[int]) -> str:
    """[1, 2, 3, 5, 7, 8] -> '1-3, 5, 7-8'."""
    runs = ([n for _, n in g] for _, g in groupby(enumerate(lines), lambda t: t[1] - t[0]))
    return ", ".join(str(r[0]) if len(r) == 1 else f"{r[0]}-{r[-1]}" for r in runs)


def render(r: Impact) -> str:
    total = sum(len(v) for v in r.uncovered.values())
    if total:
        head = f"### Test impact: {total} uncovered changed lines in {len(r.uncovered)} files ({r.measured} changed executable lines)"
    elif r.measured:
        head = f"### Test impact: {r.measured} changed executable lines, all covered"
    else:
        head = "### Test impact: no changed executable lines in the coverage report"
    out = [head]
    if r.uncovered:
        out += [""] + [f"- `{p}`: {ranges(v)}" for p, v in r.uncovered.items()]
    if r.unmeasured:
        out += ["", "Changed files with no coverage data (excluded, not compiled, or no tests run them):"]
        out += [f"- `{p}`" for p in r.unmeasured]
    return "\n".join(out) + "\n"


def git(*args: str, top: str | None = None) -> str:
    r = subprocess.run(["git", *(["-C", top] if top else []), *args], capture_output=True, encoding="utf-8", errors="replace")
    if r.returncode:
        raise CoverageError(r.stderr.strip() or f"git {args[0]} failed")
    return r.stdout


def diff_since(base: str) -> dict[str, set[int]]:
    """Added lines since the merge base of `base` and HEAD, in the working tree; untracked files count as all changed."""
    try:
        top = git("rev-parse", "--show-toplevel").strip()
        merge_base = git("merge-base", base, "HEAD", top=top).strip()
        changed = changed_lines(
            git(
                "-c",
                "core.quotePath=false",
                "diff",
                "-U0",
                "--no-color",
                "--no-ext-diff",
                "--no-renames",
                "--src-prefix=a/",
                "--dst-prefix=b/",
                "--no-relative",
                merge_base,
                top=top,
            )
        )
        for name in git("ls-files", "--others", "--exclude-standard", "-z", top=top).split("\0"):
            file = Path(top) / name
            if name and file.is_file():  # not a nested repository (`dir/`) or a broken link
                changed[name] = set(range(1, len(file.read_text(encoding="utf-8", errors="replace").splitlines()) + 1))
    except (CoverageError, OSError) as e:
        raise CoverageError(f"cannot diff against {base}: {e}") from e
    return changed


def read_xml(path: str, root_tag: str) -> ET.Element:
    try:
        root = ET.fromstring(Path(path).read_bytes())
    except OSError as e:
        raise CoverageError(f"cannot read {path}: {e.strerror} (run ./gradlew koverXmlReport :core:domain:pitest first)") from e
    except ET.ParseError as e:
        raise CoverageError(f"{path} is not valid XML ({e})") from e
    if root.tag != root_tag:
        raise CoverageError(f"{path} has no <{root_tag}> root element")
    return root


def head() -> tuple[str, str]:
    """(commit, date) of HEAD, which the rows name."""
    if git("status", "--porcelain", "--untracked-files=all", "--", "*.kt", "*.kts", "*.properties", "*/src/*", "gradle"):
        raise CoverageError("uncommitted source or build changes: the rows name HEAD, so commit first and write the reports again")
    commit, date = git("log", "-1", "--abbrev=12", "--format=%h %cs").split()
    return commit, date


def totals(path: str) -> list[int]:
    """[line covered, line total, branch covered, branch total] from the report's own totals."""
    counters = {c.get("type"): c for c in read_xml(path, "report").findall("counter")}
    counts: list[int] = []
    for kind in ("LINE", "BRANCH"):
        c = counters.get(kind)
        covered, missed = (0, 0) if c is None else (int(c.get("covered", "0")), int(c.get("missed", "0")))
        if not covered + missed:
            raise CoverageError(f"{path} has no {kind} total (did the tests run?)")
        counts += [covered, covered + missed]
    return counts


def figures() -> str:
    """The CSV rows (no header) for the reports under the current directory."""
    commit, date = head()
    rows = []
    for scope, path in FIGURE_REPORTS.items():
        counts = totals(path)
        mutants: list[int | str] = ["", ""]
        if scope == PIT_SCOPE:
            found = read_xml(PIT_REPORT, "mutations").findall("mutation")
            if not found:
                raise CoverageError(f"{PIT_REPORT} has no mutants")
            mutants = [sum(m.get("detected") == "true" for m in found), len(found)]
        rows.append(",".join(str(v) for v in [date, commit, scope, *counts, *mutants]))
    return "".join(row + "\n" for row in rows)


def parse_floor(text: str) -> dict[str, int]:
    """{key: whole percent} of the floor file: each of FLOOR_KEYS once, nothing else."""
    floors: dict[str, int] = {}
    for line in text.splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        key, _, value = line.partition("=")
        if key not in FLOOR_KEYS or key in floors or not re.fullmatch(r"\d{1,3}", value) or int(value) > 100:
            raise CoverageError(f"{DEVICE_FLOOR}: bad line {line!r} (each of {', '.join(FLOOR_KEYS)} once, a whole percent)")
        floors[key] = int(value)
    if len(floors) != len(FLOOR_KEYS):
        raise CoverageError(f"{DEVICE_FLOOR} must set {' and '.join(FLOOR_KEYS)}")
    return floors


def device() -> tuple[str, list[str]]:
    """(the CSV row of the merged report, what is below the floor)."""
    commit, date = head()
    for kind, directory, pattern in DEVICE_DATA:
        if not any(f.stat().st_size for f in (Path(DEVICE_OUTPUTS) / directory).rglob(pattern)):
            raise CoverageError(f"no execution data of the {kind} under {DEVICE_OUTPUTS}/{directory}: the report does not hold it")
    counts = totals(DEVICE_REPORT)
    # The files alone do not show what went into the report: two sessions are the JVM tests (one fork) and one half.
    if len(read_xml(DEVICE_REPORT, "report").findall("sessioninfo")) < len(DEVICE_DATA):
        raise CoverageError(f"{DEVICE_REPORT} holds fewer than one JaCoCo session of the JVM tests and one of each half of the emulator tests")
    try:
        floors = parse_floor(Path(DEVICE_FLOOR).read_text(encoding="utf-8"))
    except OSError as e:
        raise CoverageError(f"cannot read {DEVICE_FLOOR}: {e.strerror}") from e
    below = []
    for kind, key, covered, total in zip(("line", "branch"), FLOOR_KEYS, counts[0::2], counts[1::2], strict=True):
        if covered * 100 < floors[key] * total:  # whole numbers: no rounding up to the floor
            below.append(f":core:data {kind} coverage {covered}/{total} is below the floor of {floors[key]} % ({DEVICE_FLOOR})")
    row = ",".join(str(v) for v in [date, commit, DEVICE_SCOPE, *counts, "", ""])
    return row, below


def figure_problems(text: str) -> list[str]:
    """What is wrong with the text of docs/metrics/coverage.csv: each measured commit has one well-formed row per scope."""
    lines = text.splitlines()
    if not lines or lines[0] != FIGURES_HEADER:
        return [f"the first line must be {FIGURES_HEADER}"]
    problems: list[str] = []
    scopes: dict[str, list[str]] = {}
    for line in lines[1:]:
        cells = line.split(",")
        if len(cells) != 9 or not re.fullmatch(r"\d{4}-\d\d-\d\d", cells[0]) or not re.fullmatch(r"[0-9a-f]{7,40}", cells[1]):
            problems.append(f"bad row: {line}")
            continue
        pairs = [cells[3:5], cells[5:7]]
        if cells[2] == PIT_SCOPE:
            pairs.append(cells[7:9])
        elif cells[7] or cells[8]:
            problems.append(f"only {PIT_SCOPE} has mutants: {line}")
        for covered, total in pairs:
            if not (covered.isdigit() and total.isdigit() and int(covered) <= int(total) and int(total)):
                problems.append(f"bad counts {covered}/{total}: {line}")
        scopes.setdefault(cells[1], []).append(cells[2])
    if not scopes:
        problems.append("no measured commit")
    for commit, found in scopes.items():
        if found.count(DEVICE_SCOPE) > 1:
            problems.append(f"{commit} has more than one {DEVICE_SCOPE} row")
        if sorted(s for s in found if s != DEVICE_SCOPE) != sorted(FIGURE_REPORTS):
            problems.append(f"{commit} needs one row for each of {', '.join(FIGURE_REPORTS)}")
    return problems


def main(argv: list[str]) -> int:
    if argv == ["--figures"]:
        try:
            sys.stdout.write(figures())
        except (CoverageError, ValueError) as e:
            print(f"coverage_impact: {e}", file=sys.stderr)
            return 2
        return 0
    if argv == ["--device"]:
        try:
            row, below = device()
        except (CoverageError, OSError, ValueError) as e:
            print(f"coverage_impact: {e}", file=sys.stderr)
            return 2
        print(row)
        for problem in below:
            print(f"coverage_impact: {problem}", file=sys.stderr)
        return 1 if below else 0
    p = argparse.ArgumentParser(prog="coverage_impact.py", exit_on_error=False)
    p.add_argument("--xml", required=True)
    p.add_argument("--base", required=True)
    try:
        args = p.parse_args(argv)
    except (argparse.ArgumentError, SystemExit):
        print("usage: coverage_impact.py --xml <kover report.xml> --base <git ref> | --figures | --device", file=sys.stderr)
        return 2
    try:
        try:
            text = Path(args.xml).read_text(encoding="utf-8")
        except OSError as e:
            raise CoverageError(f"cannot read {args.xml}: {e.strerror} (run ./gradlew koverXmlReport first)") from e
        coverage = coverage_lines(text)
        result = impact(diff_since(args.base), coverage)
    except CoverageError as e:
        print(f"coverage_impact: {e}", file=sys.stderr)
        return 2
    sys.stdout.write(render(result))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
