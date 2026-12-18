"""Names every failing test (class.method) found in JUnit XML result files, for CI jobs that fail (M1-137, see #436).

Usage: python3 -I scripts/failing_tests.py [--summary FILE] <results-dir-or-xml>...
Prints one `class.method` per failing or erroring test, sorted and without duplicates, each followed by the first MAX_LINES lines
of its failure message, the test's own first frame and up to MAX_CAUSES `Caused by:` lines when those are cut off (indented, each
cut at MAX_WIDTH; issue 448, #1074), and appends the names to FILE (the job summary) when given.
A run with no failing test prints nothing and leaves FILE alone. An unreadable XML file is named too, since
the test it holds cannot be named. Always exits 0 (the failing job already fails); 2 only for a usage error.
"""

import sys
import xml.etree.ElementTree as ET
from collections.abc import Iterable, Iterator
from pathlib import Path

MAX_LINES = 5
MAX_WIDTH = 300
MAX_CAUSES = 4  # #1074: the `Caused by:` lines named a Firestore panic's cause far below the first MAX_LINES


def xml_files(paths: Iterable[Path]) -> Iterator[Path]:
    for p in paths:
        if p.is_file():
            yield p
        elif p.is_dir():
            yield from sorted(p.rglob("TEST-*.xml"))


def failing(paths: Iterable[Path]) -> tuple[list[tuple[str, tuple[str, str]]], list[str]]:
    """(sorted failing test names, sorted unreadable file names)."""
    names: dict[str, tuple[str, str]] = {}
    unreadable: set[str] = set()
    for f in xml_files(paths):
        try:
            root = ET.parse(f).getroot()
        except (ET.ParseError, OSError):
            unreadable.add(f.name)
            continue
        for case in root.iter("testcase"):
            node = case.find("failure")
            if node is None:
                node = case.find("error")
            if node is not None:
                classname = case.get("classname", "?")
                names.setdefault(f"{classname}.{case.get('name', '?')}", (classname, node.get("message") or node.text or ""))
    return sorted(names.items()), sorted(unreadable)


def message_lines(classname: str, message: str) -> list[str]:
    """The first MAX_LINES lines of the failure, plus what they may cut off.

    Plus the first frame in the test's own class when they hold none (R2-01: bare asserts fill them), and the first
    MAX_CAUSES `Caused by:` lines not yet shown (#1074).
    """
    lines = [ln for ln in message.splitlines() if ln.strip()]
    kept = lines[:MAX_LINES]
    own = (f"at {classname}.", f"at {classname}$")  # `$`: a suspend lambda's frame, Class$method$1.invokeSuspend
    if not any(o in ln for ln in kept for o in own):
        kept += [ln for ln in lines[MAX_LINES:] if any(o in ln for o in own)][:1]
    kept += [ln for ln in lines if ln.startswith("Caused by:") and ln not in kept][:MAX_CAUSES]
    return [f"    {ln[:MAX_WIDTH]}" for ln in kept]


def main(argv: list[str]) -> int:
    summary = None
    if argv[:1] == ["--summary"] and len(argv) >= 2:
        summary, argv = Path(argv[1]), argv[2:]
    if not argv:
        print("usage: failing_tests.py [--summary FILE] <results-dir-or-xml>...", file=sys.stderr)
        return 2
    found, unreadable = failing([Path(a) for a in argv])
    names = [n for n, _ in found]
    lines = [f"- `{n}`" for n in names] + [f"- unreadable result file `{u}`" for u in unreadable]
    if not lines:
        return 0
    out = [x for n, (c, m) in found for x in [f"failing test: {n}", *message_lines(c, m)]]
    print("\n".join(out + [f"failing test: (unreadable result file {u})" for u in unreadable]))
    if summary is not None:
        with summary.open("a", encoding="utf-8") as fh:
            fh.write("### Failing tests\n\n" + "\n".join(lines) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
