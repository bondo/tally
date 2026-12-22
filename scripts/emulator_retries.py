"""Shows the emulator connect retries of a connected test run, passing or not (M2-120.2, review T-03).

The tests print each retry as `EmulatorRetry: ...` (ConnectRetry in :core:testing-android), which Gradle keeps in the per-test
logcat files under `build/outputs/androidTest-results`.

Usage: python3 -I scripts/emulator_retries.py [--summary FILE] <build-outputs-dir>...
Prints the count and every such line after the name of its test, and appends the count and the first MAX_SUMMARY lines to FILE (the
job summary). A directory with no logcat file is named in both; with none at all the count is unknown, not zero: the tests did not
run, or Gradle moved the files.
Always exits 0 (a report never fails the job); 2 only for a usage error.
"""

import sys
from pathlib import Path

MARK = "EmulatorRetry: "
MAX_SUMMARY = 50
MAX_WIDTH = 300


def retries(dirs: list[Path]) -> tuple[list[str], int, list[Path]]:
    """(`test: EmulatorRetry: ...` lines, number of logcat files read, directories with none)."""
    per_dir = {d: sorted(d.glob("androidTest-results/**/logcat-*.txt")) for d in dirs}
    files = [f for logs in per_dir.values() for f in logs]
    found = []
    for f in files:
        test = f.stem.removeprefix("logcat-")
        for line in f.read_text(encoding="utf-8", errors="replace").splitlines():
            at = line.find(MARK)
            if at >= 0:
                found.append(f"{test}: {line[at:]}")
    return found, len(files), [d for d, logs in per_dir.items() if not logs]


def main(argv: list[str]) -> int:
    summary = None
    if argv[:1] == ["--summary"] and len(argv) >= 2:
        summary, argv = Path(argv[1]), argv[2:]
    if not argv:
        print("usage: emulator_retries.py [--summary FILE] <build-outputs-dir>...", file=sys.stderr)
        return 2
    found, files, silent = retries([Path(a) for a in argv])
    count = str(len(found)) if files else "unknown"
    print(f"emulator retries: {len(found)} line(s) in {files} logcat file(s)" if files else "emulator retries: unknown, no logcat file")
    for d in silent:
        print(f"  no logcat file under {d}")
    for line in found:
        print(f"  {line}")
    if summary is not None:
        shown = [f"    {line[:MAX_WIDTH]}" for line in found[:MAX_SUMMARY]]
        if len(found) > MAX_SUMMARY:
            shown += ["", f"{len(found) - MAX_SUMMARY} more in the job log."]
        shown += [x for d in silent for x in ("", f"No logcat file under `{d}`.")]
        with summary.open("a", encoding="utf-8") as fh:
            fh.write("\n".join([f"### Emulator retries: {count}", "", *shown]) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
