"""M2-307: runs a pair of instrumented tests again and again on one emulator, to catch a flake, and stops at the first failure.

`.github/workflows/repeat-tests.yml` (started by hand only) calls it. The module's APKs are built and installed once; each repeat is one
`am instrument` of both tests, so the second runs right after the first in the same process, as in a whole connected run. A failure
leaves the run's output and the logcat of that repeat in --out: they hold the failure. The screen and the activity and window dumps
beside them are taken after the run has ended, so after the tests' clean-up, and help only for a hang. The inputs come from the
environment (MODULE, FIRST, SECOND, REPEATS), never from a shell line.
Commands: check (the inputs), build (gradlew), run --out DIR --summary FILE (install, then loop; inside emulators:exec).
Exit 0: no failure. 1: a failure was caught. 2: no verdict (bad inputs, a failed install, or an adb or emulator that broke).
Tests: scripts/test_repeat_tests.py.
"""

import argparse
import os
import re
import subprocess
import sys
import time
from collections.abc import Callable, Mapping
from pathlib import Path
from typing import NamedTuple

ROOT = Path(__file__).resolve().parent.parent
MAX_REPEATS = 500  # per emulator
BUDGET_S = 90 * 60  # no new repeat after this: the job's 120 minutes also hold the build, the boot and the upload
RUN_S = 600  # one repeat that takes longer hangs
EVIDENCE_S = 60  # per dump of a failure: a hung emulator must not use up the job
PACKAGE = "dk.bjarkebjarke.tally"
TEST = re.compile(rf"{re.escape(PACKAGE)}(\.[A-Za-z_]\w*)+#[A-Za-z_]\w*", re.ASCII)
RUNNER = "androidx.test.runner.AndroidJUnitRunner"


class Suite(NamedTuple):
    tasks: tuple[str, ...]
    apks: tuple[str, ...]
    instrumentation: str


APP_DEBUG = "app/build/outputs/apk/debug/app-debug.apk"
MODULES = {
    # A self-instrumenting test module: its own APK drives the app's benchmark build.
    "processdeath": Suite(
        (":app:assembleBenchmark", ":processdeath:assembleBenchmark"),
        ("app/build/outputs/apk/benchmark/app-benchmark.apk", "processdeath/build/outputs/apk/benchmark/processdeath-benchmark.apk"),
        f"{PACKAGE}.processdeath/{RUNNER}",
    ),
    "app": Suite(
        (":app:assembleDebug", ":app:assembleDebugAndroidTest"),
        (APP_DEBUG, "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"),
        f"{PACKAGE}.test/{PACKAGE}.HiltTestRunner",
    ),
    "core-data": Suite(
        (":core:data:assembleDebugAndroidTest",),
        ("core/data/build/outputs/apk/androidTest/debug/data-debug-androidTest.apk",),
        f"{PACKAGE}.data.test/{RUNNER}",
    ),
}


class Config(NamedTuple):
    module: str
    first: str
    second: str
    repeats: int


class Outcome(NamedTuple):
    passed: int
    problem: str | None
    broken: bool = False  # the problem is adb's or the emulator's, not a test's


# adb's arguments and a timeout in seconds, to its exit code and output.
Adb = Callable[[list[str], int], tuple[int, bytes]]


def inputs(env: Mapping[str, str]) -> tuple[Config | None, list[str]]:
    module, first, second, repeats = (env.get(k, "") for k in ("MODULE", "FIRST", "SECOND", "REPEATS"))
    problems = []
    if module not in MODULES:
        problems.append(f"MODULE must be one of {', '.join(MODULES)}, not {module!r}")
    problems += [
        f"{name} must be one test, {PACKAGE}.<...>.<Class>#<method>, not {test!r}"
        for name, test in (("FIRST", first), ("SECOND", second))
        if not TEST.fullmatch(test)
    ]
    if not (re.fullmatch(r"[0-9]{1,4}", repeats) and 1 <= int(repeats) <= MAX_REPEATS):
        problems.append(f"REPEATS must be a whole number from 1 to {MAX_REPEATS}, not {repeats!r}")
    if not problems and first == second:
        problems.append("FIRST and SECOND must be two different tests")
    return (None, problems) if problems else (Config(module, first, second, int(repeats)), [])


def verdict(output: str, first: str, second: str) -> str | None:
    """None when exactly the two tests ran, in this order, and both passed; else why not. Anything unread is a failure."""
    started: list[str] = []
    ended: list[tuple[str, int]] = []
    fields: dict[str, str] = {}
    for line in output.splitlines():
        if m := re.fullmatch(r"INSTRUMENTATION_STATUS: (class|test)=(.*)", line.strip()):
            fields[m.group(1)] = m.group(2)
        elif m := re.fullmatch(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", line.strip()):
            test = f"{fields.get('class')}#{fields.get('test')}"
            if int(m.group(1)) == 1:
                started.append(test)
            else:
                ended.append((test, int(m.group(1))))
    failed = [f"{test} (status {code})" for test, code in ended if code != 0]
    if failed:
        return f"failed: {', '.join(failed)}"
    if "INSTRUMENTATION_CODE: -1" not in output.splitlines():
        return "the instrumentation did not finish (a crash, or cut output)"
    if started == [second, first]:
        return "the runner ran the tests in the other order (two methods of one class): start again with FIRST and SECOND swapped"
    if started != [first, second] or [test for test, _ in ended] != [first, second]:
        return f"not exactly the two tests ran to their end: started {started}, ended {[test for test, _ in ended]}"
    return None


def never_ran(output: str) -> bool:
    """Whether a run that did not pass never put the pair to the test: it did not start, a class had no tests to run, or it finished with no test failing."""
    if "INSTRUMENTATION_" not in output or "INSTRUMENTATION_FAILED" in output:
        return True
    lines = output.splitlines()
    if "INSTRUMENTATION_STATUS: test=initializationError" in lines:  # the runner's own test for a class it cannot load or that has no tests
        return True
    failed = any(line.strip() in ("INSTRUMENTATION_STATUS_CODE: -1", "INSTRUMENTATION_STATUS_CODE: -2") for line in lines)
    return "INSTRUMENTATION_CODE: -1" in lines and not failed


def _device_gone(adb: Adb) -> bool:
    try:
        return adb(["get-state"], EVIDENCE_S)[0] != 0
    except subprocess.TimeoutExpired:
        return True


def _evidence(adb: Adb, out: Path, output: bytes) -> None:
    out.mkdir(parents=True, exist_ok=True)
    (out / "instrument.txt").write_bytes(output)
    for name, args in (
        ("logcat.txt", ["logcat", "-b", "all", "-d"]),
        ("screen.png", ["exec-out", "screencap", "-p"]),
        ("activities.txt", ["shell", "dumpsys", "activity", "activities"]),
        ("window.txt", ["shell", "dumpsys", "window"]),
    ):
        try:
            data = adb(args, EVIDENCE_S)[1]
        except subprocess.TimeoutExpired:
            data = b"adb did not answer\n"
        (out / name).write_bytes(data)


def loop(config: Config, adb: Adb, out: Path, clock: Callable[[], float] = time.monotonic) -> Outcome:
    command = ["shell", "am", "instrument", "-w", "-r", "-e", "class", f"{config.first},{config.second}", MODULES[config.module].instrumentation]
    started = clock()
    passed = 0
    while passed < config.repeats and clock() - started < BUDGET_S:
        try:
            adb(["logcat", "-b", "all", "-c"], RUN_S)
        except subprocess.TimeoutExpired:
            return Outcome(passed, "adb did not answer the clearing of the log", broken=True)
        broken = False
        captures = _capture(out, passed + 1)
        try:
            output = adb(command, RUN_S)[1]
            text = output.decode(errors="replace")
            problem = verdict(text, config.first, config.second)
            broken = problem is not None and never_ran(text)
            if "INSTRUMENTATION_" not in text:
                problem = f"am instrument did not run: {text.strip()[-200:]!r}"
        except subprocess.TimeoutExpired as e:
            output, problem = e.output or b"", f"the run did not end within {RUN_S} s"
        _end_capture(captures, adb, out, passed + 1)
        if problem:
            broken = broken or _device_gone(adb)
            _evidence(adb, out, output)
            return Outcome(passed, problem, broken)
        passed += 1
        print(f"repeat {passed} of {config.repeats} passed", flush=True)
    return Outcome(passed, None)


# TEMPORARY (M2-360.2), reverted before review: SYN, FIN and RST of each repeat, in the guest and on the runner's loopback.
GUEST_PCAP = "/data/local/tmp/guest.pcap"


def _capture(out: Path, n: int) -> list[subprocess.Popen]:
    if os.environ.get("GITHUB_ACTIONS") != "true":
        return []
    out.mkdir(parents=True, exist_ok=True)
    filt = "(tcp port 8080 or tcp port 9099) and tcp[tcpflags] & (tcp-syn|tcp-fin|tcp-rst) != 0"
    guest = ["adb", "shell", f"tcpdump -i any -nn -s 96 -U -w {GUEST_PCAP} '{filt}'"]
    host = ["sudo", "timeout", "-s", "INT", str(RUN_S), "tcpdump", "-i", "lo", "-nn", "-s", "96", "-U", "-w", str(out / f"host-{n}.pcap"), filt]
    procs = [subprocess.Popen(c, stdout=subprocess.DEVNULL, stderr=(out / n).open("wb")) for c, n in ((guest, "guest.err"), (host, "host.err"))]
    time.sleep(1)
    return procs


def _end_capture(procs: list[subprocess.Popen], adb: Adb, out: Path, n: int) -> None:
    if not procs:
        return
    adb(["shell", "pkill -INT tcpdump"], EVIDENCE_S)
    subprocess.run(["sudo", "pkill", "-INT", "tcpdump"], check=False)
    for p in procs:
        try:
            p.wait(EVIDENCE_S)
        except subprocess.TimeoutExpired:
            p.kill()
    adb(["pull", GUEST_PCAP, str(out / f"guest-{n}.pcap")], EVIDENCE_S)


def summary(config: Config, outcome: Outcome) -> str:
    lines = [f"`{config.module}`: `{config.first}` then `{config.second}`", "", f"{outcome.passed} of {config.repeats} repeats passed."]
    if outcome.broken:
        lines.append(f"**No verdict, repeat {outcome.passed + 1} could not run:** {outcome.problem}")
    elif outcome.problem:
        lines.append(f"**Caught a failure in repeat {outcome.passed + 1}:** {outcome.problem}. The logcat is in the run's artifact.")
    elif outcome.passed < config.repeats:
        lines.append(f"Stopped at the time budget of {BUDGET_S // 60} minutes; no failure.")
    return "\n".join(lines) + "\n"


def _adb(args: list[str], timeout: int) -> tuple[int, bytes]:
    done = subprocess.run(["adb", *args], capture_output=True, timeout=timeout, check=False)
    return done.returncode, done.stdout + done.stderr


def _gradle(argv: list[str]) -> int:
    return subprocess.run(argv, cwd=ROOT, check=False).returncode


def _run(config: Config, adb: Adb, out: Path, summary_file: Path) -> int:
    for apk in MODULES[config.module].apks:
        code, output = adb(["install", "-r", "-t", apk], RUN_S)
        if code != 0:
            print(f"repeat_tests: adb install {apk} failed: {output.decode(errors='replace')}")
            return 2
    adb(["logcat", "-b", "main,system,crash,events", "-G", "16M"], RUN_S)  # so a long repeat does not lose its start
    if os.environ.get("GITHUB_ACTIONS") == "true":
        adb(["root"], EVIDENCE_S)
        adb(["wait-for-device"], EVIDENCE_S)
    outcome = loop(config, adb, out)
    _report(summary(config, outcome), summary_file)
    return 2 if outcome.broken else 1 if outcome.problem else 0


def _report(text: str, summary_file: Path) -> None:
    print(text)
    with summary_file.open("a", encoding="utf-8") as f:
        f.write(text)


def main(argv: list[str], env: Mapping[str, str], adb: Adb = _adb, gradle: Callable[[list[str]], int] = _gradle) -> int:
    parser = argparse.ArgumentParser(prog="repeat_tests")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("check")
    commands.add_parser("build")
    run = commands.add_parser("run")
    run.add_argument("--out", type=Path, required=True)
    run.add_argument("--summary", type=Path, required=True)
    args = parser.parse_args(argv)
    config, problems = inputs(env)
    if config is None:
        for p in problems:
            print(f"repeat_tests: {p}")
        return 2
    if args.command == "build":
        return gradle(["./gradlew", "--console=plain", *MODULES[config.module].tasks])
    if args.command == "run":
        try:
            return _run(config, adb, args.out, args.summary)
        except subprocess.TimeoutExpired as e:
            _report(f"**No verdict:** adb did not answer within {e.timeout} s ({e.cmd}).\n", args.summary)
            return 2
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:], os.environ))
