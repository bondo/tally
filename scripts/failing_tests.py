"""Names every failing test (class.method) found in JUnit XML result files, for CI jobs that fail (M1-137, see #436).

Usage: python3 -I scripts/failing_tests.py [--summary FILE] <results-dir-or-xml>...
Prints one `class.method` per failing or erroring test, sorted and without duplicates, each followed by the first MAX_LINES lines
of its failure message (indented, each cut at MAX_WIDTH; issue 448), and appends the names to FILE (the job summary) when given.
A run with no failing test prints nothing and leaves FILE alone. An unreadable XML file is named too, since
the test it holds cannot be named. Always exits 0 (the failing job already fails); 2 only for a usage error.
"""

import sys
import xml.etree.ElementTree as ET
from collections.abc import Iterable, Iterator
from pathlib import Path

MAX_LINES = 5
MAX_WIDTH = 300


def xml_files(paths: Iterable[Path]) -> Iterator[Path]:
    for p in paths:
        if p.is_file():
            yield p
        elif p.is_dir():
            yield from sorted(p.rglob("TEST-*.xml"))


def failing(paths: Iterable[Path]) -> tuple[list[tuple[str, str]], list[str]]:
    """(sorted failing test names, sorted unreadable file names)."""
    names: dict[str, str] = {}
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
                names.setdefault(f"{case.get('classname', '?')}.{case.get('name', '?')}", node.get("message") or node.text or "")
    return sorted(names.items()), sorted(unreadable)


def message_lines(message: str) -> list[str]:
    return [f"    {line[:MAX_WIDTH]}" for line in message.splitlines()[:MAX_LINES] if line.strip()]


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
    out = [x for n, m in found for x in [f"failing test: {n}", *message_lines(m)]]
    print("\n".join(out + [f"failing test: (unreadable result file {u})" for u in unreadable]))
    if summary is not None:
        with summary.open("a", encoding="utf-8") as fh:
            fh.write("### Failing tests\n\n" + "\n".join(lines) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
