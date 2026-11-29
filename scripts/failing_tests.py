"""Names every failing test (class.method) found in JUnit XML result files, for CI jobs that fail (M1-137, see #436).

Usage: python3 -I scripts/failing_tests.py [--summary FILE] <results-dir-or-xml>...
Prints one `class.method` per failing or erroring test, sorted and without duplicates, and appends the same list to FILE (the job
summary) when given. A run with no failing test prints nothing and leaves FILE alone. An unreadable XML file is named too, since
the test it holds cannot be named. Always exits 0 (the failing job already fails); 2 only for a usage error.
"""

import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def xml_files(paths):
    for p in paths:
        if p.is_file():
            yield p
        elif p.is_dir():
            yield from sorted(p.rglob("TEST-*.xml"))


def failing(paths):
    """(sorted failing test names, sorted unreadable file names)."""
    names, unreadable = set(), set()
    for f in xml_files(paths):
        try:
            root = ET.parse(f).getroot()
        except (ET.ParseError, OSError):
            unreadable.add(f.name)
            continue
        for case in root.iter("testcase"):
            if case.find("failure") is not None or case.find("error") is not None:
                names.add(f"{case.get('classname', '?')}.{case.get('name', '?')}")
    return sorted(names), sorted(unreadable)


def main(argv):
    summary = None
    if argv[:1] == ["--summary"] and len(argv) >= 2:
        summary, argv = Path(argv[1]), argv[2:]
    if not argv:
        print("usage: failing_tests.py [--summary FILE] <results-dir-or-xml>...", file=sys.stderr)
        return 2
    names, unreadable = failing([Path(a) for a in argv])
    lines = [f"- `{n}`" for n in names] + [f"- unreadable result file `{u}`" for u in unreadable]
    if not lines:
        return 0
    print("\n".join(f"failing test: {n}" for n in names + [f"(unreadable result file {u})" for u in unreadable]))
    if summary is not None:
        with summary.open("a", encoding="utf-8") as out:
            out.write("### Failing tests\n\n" + "\n".join(lines) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
