#!/usr/bin/env python3
"""Installs the release APK on a running emulator, launches it and passes only on the sign-in screen (M2-54, M2.md section 7 F7, F8).

The R8-minified APK is what ships, and nothing else runs it: a missing keep rule shows up as a crash or a blank screen at launch, not at
build time. The `release-smoke` job signs a copy with a throwaway key and runs this inside the emulator runner. It passes only when all
hold: the install works; `am start -W` starts the launcher activity; within --wait seconds (60) a uiautomator dump holds the sign-in
screen's test tag (the app sets testTagsAsResourceId, so tags are resource ids); the app process is alive; and logcat holds no
FATAL EXCEPTION or native crash of the package (a crash of another package does not count). A process that is gone with no crash line
fails too, and the message then says what the device knows about it (M2-281, #1481: death_report). Once the tag shows, the process and logcat
are watched SETTLE_S (5) more seconds, so a crash right after the first frame still fails it. The emulator keeps its default network and the
stand-in project has no backend, so every server call fails and the sign-in screen must show anyway (F8). A launch stuck on Loading is a
finding to report, not an assertion to change. A wait that runs out also names the title of a system dialog on the last readable screen
("... isn't responding" says which app) and the log's `ANR in` lines (M2-281.1). Python standard library only; tests in test_release_launch.py use a fake adb.

Usage: scripts/release_launch.py --apk path/to/signed.apk [--wait 60] [--serial S] [--adb adb]  (exit 1 and the cause on stderr)
"""

import argparse
import html
import re
import subprocess
import sys
import time
from collections.abc import Callable
from pathlib import Path

PACKAGE = "dk.bjarkebjarke.tally"
ACTIVITY = ".MainActivity"
SIGN_IN_TAG = "signin_email_button"  # SIGN_IN_EMAIL_BUTTON_TAG in signin/SignInScreen.kt: only the sign-in screen has it
WAIT_S = 60
SETTLE_S = 5  # after the sign-in tag first shows, the process and logcat are watched this long before the launch passes (S2-02)
LOG_LINES = 30  # the most of a crash report the failure message carries (no full logs)
# A process that is gone with no crash line (M2-281, #1481). The log tags of who starts, kills and reaps a process:
SYSTEM_TAGS = re.compile(r"\b[VDIWEF] (?:ActivityManager|ActivityTaskManager|Zygote|lowmemorykiller|lmkd) *:")
DEATH_LINES = 12  # of the system log the last ones, of exit-info the first ones (it lists the newest first)
LINE_CHARS = 300
NO_PROCESS = "exit 1, no output"  # pidof's own answer, as _pidof words it
DIALOG_TITLE_ID = "android:id/alertTitle"  # a system dialog, as "isn't responding", names what it is about here (M2-281.1)
ANR = re.compile(r"\bE ActivityManager *: ANR in ")  # of any package: the dialog need not be about the app under test


Runner = Callable[[list[str]], tuple[int, str]]


class LaunchError(Exception):
    """The launch failed: the message names the cause."""


class Adb:
    """adb over a runner: runner(args) -> (returncode, output), args without the leading `adb`."""

    def __init__(self, runner: Runner) -> None:
        self.runner = runner

    def run(self, *args: str) -> tuple[int, str]:
        return self.runner(list(args))

    def shell(self, *args: str) -> tuple[int, str]:
        return self.run("shell", *args)


def subprocess_runner(adb: str = "adb", serial: str | None = None) -> Runner:
    prefix = [adb] + (["-s", serial] if serial else [])

    def run(args: list[str]) -> tuple[int, str]:
        try:
            done = subprocess.run(prefix + args, capture_output=True, text=True, errors="replace", timeout=120, check=False)
        except (OSError, subprocess.TimeoutExpired) as error:
            return 255, f"{prefix[0]}: {error}"
        return done.returncode, done.stdout + done.stderr

    return run


def tags_in(xml: str) -> list[str]:
    """Every resource id of the hierarchy once, in order, without the package prefix (`pkg:id/tag` is `tag`)."""
    seen: list[str] = []
    for match in re.finditer(r"<node\b[^>]*>", xml):
        rid = dict(re.findall(r'([\w-]+)="([^"]*)"', match.group(0))).get("resource-id", "")
        tag = rid.rsplit("/", 1)[-1]
        if tag and tag not in seen:
            seen.append(tag)
    return seen


def dialog_titles(xml: str) -> list[str]:
    """The titles of the system dialogs in the hierarchy, each on one bounded line; no other text of the screen."""
    nodes = [dict(re.findall(r'([\w-]+)="([^"]*)"', match.group(0))) for match in re.finditer(r"<node\b[^>]*>", xml)]
    titles = [" ".join(html.unescape(n.get("text", "")).split())[:LINE_CHARS] for n in nodes if n.get("resource-id") == DIALOG_TITLE_ID]
    return [title for title in titles if title]


def dump_screen(adb: Adb) -> str | None:
    """The uiautomator hierarchy, or None when the dump failed (a transition can fail it): a failed dump says nothing about the screen."""
    rc, xml = adb.run("exec-out", "uiautomator", "dump", "/dev/tty")
    return xml if rc == 0 and "<hierarchy" in xml else None


COMM_LEN = 15  # the main thread's name is cut to the last 15 characters of the package name (TASK_COMM_LEN 16 with the NUL)


def _process_names(package: str) -> set[str]:
    """The names a native crash line can carry: bionic writes the main thread's name, which is the package's last 15 characters (R1-01)."""
    return {package, package[-COMM_LEN:]}


def crash_lines(log: str, package: str) -> list[str]:
    """The lines of a crash of `package` in `log`: a Java FATAL EXCEPTION whose Process line names it, or a native Fatal signal
    whose `pid N (name)` names it, in full or cut to its last 15 characters as bionic writes it (R1-01)."""
    lines = log.splitlines()
    found: list[str] = []
    for i, line in enumerate(lines):
        if "FATAL EXCEPTION" in line and any(re.search(rf"Process: {re.escape(package)},", nxt) for nxt in lines[i + 1 : i + 6]):
            found.extend(lines[i : i + 12])
        elif "Fatal signal" in line and any(f"({name})" in line for name in _process_names(package)):
            found.append(line)
    return found


def _failure(what: str, log: str = "") -> LaunchError:
    return LaunchError(what + ("\n" + "\n".join(log.splitlines()[:LOG_LINES]) if log else ""))


def _crashed(package: str, lines: list[str]) -> LaunchError:
    return _failure(f"{package} crashed at launch (FATAL EXCEPTION or Fatal signal in logcat):", "\n".join(lines))


def _check_crash(adb: Adb, package: str) -> tuple[int, str]:
    """Raises on a crash of the package in logcat; returns logcat's answer for the caller to read on."""
    rc, log = adb.shell("logcat", "-d")
    crashed = crash_lines(log, package)
    if crashed:
        raise _crashed(package, crashed)
    return rc, log


def anr_section(rc: int, log: str) -> str:
    """The log's `ANR in` lines, the latest ones (the log was cleared just before the start)."""
    if rc != 0:
        return _failed("ANR lines", rc, log)
    lines = [line for line in log.splitlines() if ANR.search(line)]
    return _section("ANR lines", lines[-DEATH_LINES:], "none since the log was cleared, just before the start")


def _pidof(adb: Adb, package: str) -> tuple[bool, str]:
    """Whether the process is there, and pidof's answer in words."""
    rc, out = adb.shell("pidof", package)
    return rc == 0 and out.strip() != "", f"exit {rc}, {out.strip()[:LINE_CHARS] or 'no output'}"


def system_lines(log: str, package: str) -> list[str]:
    """The system's lines (SYSTEM_TAGS) that name the package, or a pid it was given: Zygote names only the pid."""
    lines = [line for line in log.splitlines() if SYSTEM_TAGS.search(line)]
    name = rf"(?<![\w.]){re.escape(package)}(?![\w.])"
    given = re.compile(rf"(?:Start proc |Killing )(\d+):{name}|{name} \(pid (\d+)\)")
    pids = sorted({pid for line in lines for match in given.finditer(line) for pid in match.groups() if pid})
    named = re.compile("|".join([name] + [rf"\b[Pp]rocess {pid}\b|\({pid}\)" for pid in pids]))
    return [line for line in lines if named.search(line)]


def _failed(label: str, rc: int, out: str) -> str:
    return f"{label}: failed (exit {rc}: {' '.join(out.split())[:LINE_CHARS]})"


def exit_section(adb: Adb, package: str) -> str:
    """What `dumpsys activity exit-info` recorded of the package's processes (the uninstall before the install clears older records)."""
    rc, out = adb.shell("dumpsys", "activity", "exit-info", package)
    if rc != 0:
        return _failed("exit-info", rc, out)
    records = [line.strip() for line in out.splitlines() if re.search(r"\b(?:pid|reason|description)=", line)]
    return _section("exit-info", records[:DEATH_LINES], "no record")


def _section(label: str, lines: list[str], empty: str) -> str:
    if not lines:
        return f"{label}: {empty}"
    return "\n".join([f"{label}:"] + [f"  {line[:LINE_CHARS]}" for line in lines])


def death_report(adb: Adb, package: str, first_pidof: str, started: str, sleep: Callable[[float], None]) -> str:
    """Why the process is gone, as far as the device says. Read once the launch has already failed: nothing here changes that."""
    sleep(1)  # the system's lines about a death can land after pidof first misses the process
    again = _pidof(adb, package)[1]
    rc, log = adb.shell("logcat", "-d")
    crashed = crash_lines(log, package)
    if crashed:  # it landed after the first read of the log
        raise _crashed(package, crashed)
    system = _failed("system log", rc, log)
    if rc == 0:
        system = _section("system log", system_lines(log, package)[-DEATH_LINES:], "no lines of the system about it")
    return "\n".join(
        [
            f"pidof: {first_pidof}; pidof again 1 s later: {again}",
            f"am start: {' '.join(started.split())[:LINE_CHARS]}",
            system,
            exit_section(adb, package),
        ]
    )


def launch(
    adb_runner: Runner | Adb,
    apk: str,
    package: str = PACKAGE,
    sleep: Callable[[float], None] = time.sleep,
    clock: Callable[[], float] = time.monotonic,
    wait: int = WAIT_S,
) -> None:
    if wait < 1:
        raise ValueError("wait must be at least one second")
    adb = adb_runner if isinstance(adb_runner, Adb) else Adb(adb_runner)
    adb.run("uninstall", package)  # an earlier install may carry another signature; its absence is no problem
    rc, out = adb.run("install", "-r", "-g", apk)
    if rc != 0 or "Failure" in out or "Success" not in out:
        raise _failure(f"adb install of {apk} failed: {out.strip()[:300]}")
    adb.shell("logcat", "-c")
    rc, out = adb.shell("am", "start", "-W", "-n", f"{package}/{ACTIVITY}")
    if rc != 0 or "Error" in out or "Status: ok" not in out:
        raise _failure(f"am start of {package}/{ACTIVITY} failed: {out.strip()[:300]}")
    started = out
    deadline = clock() + wait
    seen: list[str] = []
    readable = False
    titles: list[str] = []
    shown_at: float | None = None
    while shown_at is not None or clock() < deadline:
        alive, pidof = _pidof(adb, package)
        if not alive:
            _check_crash(adb, package)  # a crash line is the better cause when there is one
            when = "before" if shown_at is None else "right after"
            # pidof answers exit 1 with no output for no such process; anything else is adb or pidof failing, not a death it saw
            what = "died" if pidof == NO_PROCESS else "could not be checked"
            report = death_report(adb, package, pidof, started, sleep)
            raise LaunchError(f"the app process {package} {what} {when} the sign-in screen showed\n{report}")
        if shown_at is not None:
            # S2-02: the screen showing is not the end of the launch; a crash a few seconds later (a server call that fails with no
            # backend, a lazily started component) must still fail it, so watch SETTLE_S more seconds.
            _check_crash(adb, package)
            if clock() - shown_at >= SETTLE_S:
                return
            sleep(1)
            continue
        xml = dump_screen(adb)
        if xml is not None:
            readable = True
            tags = tags_in(xml)
            if SIGN_IN_TAG in tags:
                shown_at = clock()
                continue
            seen, titles = tags, dialog_titles(xml)
        sleep(1)
    anr = anr_section(*_check_crash(adb, package))
    if not readable:
        raise LaunchError(f"no sign-in screen within {wait} s: the uiautomator dump was unreadable every time (device not ready?)\n{anr}")
    shown = "".join(f'; dialog title: "{title}"' for title in titles)
    raise LaunchError(
        f"no sign-in screen within {wait} s: no node tagged {SIGN_IN_TAG!r} (a wait for the sign-in screen that ends on Loading is a finding, #713); "
        f"tags seen on the last screen: {', '.join(seen) or 'none'}{shown}\n{anr}"
    )


def main(
    argv: list[str] | None = None,
    runner: Runner | None = None,
    sleep: Callable[[float], None] = time.sleep,
    clock: Callable[[], float] = time.monotonic,
) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--apk", required=True)
    parser.add_argument("--wait", type=int, default=WAIT_S, help="seconds to wait for the sign-in screen")
    parser.add_argument("--package", default=PACKAGE)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial")
    args = parser.parse_args(argv)
    if args.wait < 1:
        parser.error("--wait must be at least 1")
    if not Path(args.apk).is_file():
        print(f"release_launch: no APK at {args.apk}", file=sys.stderr)
        return 1
    try:
        launch(runner or subprocess_runner(args.adb, args.serial), args.apk, args.package, sleep, clock, args.wait)
    except LaunchError as error:
        print(f"release_launch: {error}", file=sys.stderr)
        return 1
    print(f"release_launch: {args.package} installed and launched, the sign-in screen showed, no crash")
    return 0


if __name__ == "__main__":
    sys.exit(main())
