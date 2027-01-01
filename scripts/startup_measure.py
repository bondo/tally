#!/usr/bin/env python3
"""Cold-start measurement, part 3a (M2-43, #713; docs/milestones/M2.md section 6): seed a household owner, parse and summarize.

Seeds the slow path (self-heal plus the owner's marker list) through the Auth and Firestore emulator REST APIs (project demo-tally):
a verified-email user, the users doc's name, a Live household, the owner's member doc and one leftover removed marker. Also the pure
parts of a run: TotalTime and `Fully drawn` parsing, and the summary (the first run is the warm-up and is discarded; median, min and
max of the others, a failed run counted never dropped). Part 3b (M2-43.3) adds adb, the sign-in,
the owner-path check, set P and the CLI; M2-43.1 (3c) adds set O, base and head and the table. Python standard library only.

Part 3c (M2-43.1) adds the sets P (online) and O (airplane mode), base and head alternating run by run on one emulator, and the markdown
table. Part 3c-2 (M2-43.4) adds set P-RTT: a fixed delay on the suite traffic by `adb emu network delay`. Part 3c-3 (M2-43.5) adds the
delaying proxy as the second way: a TCP proxy on loopback in front of the suite ports (--proxy-auth-port and --proxy-firestore-port, which
M2-42's port properties point the APK at). With those ports the proxies run for the whole run as a pass-through (0 ms), so the one
APK, built with the proxy ports, reaches the suite in every set, and delays only in P-RTT's proxy way. Each way is checked that it
reached the traffic (delay_took_effect); if neither did, P-RTT is dropped with both reasons (`dropped` in the JSON, a line under the
table), never kept. Part 3d (M2-43.2) adds the third way: netem on the runner's loopback (`tc qdisc add dev lo root ... netem delay`), limited
by filters to the ports the APK is pointed at (the proxy ports when given, else the suite's own) and removed afterwards, also when the set
fails. A `tc` that is missing or refused (--tc takes the command, e.g. `sudo -n tc`; --no-netem skips the way) is a way that failed, so
P-RTT is dropped with the reason like the others. Loopback only: an emulator whose traffic leaves the host by another route is not delayed,
which the delay check then shows.

A wait that ends on a failed dump also reads the device's state for the failure message (M2-252, #1204: device_state), after the wait,
so it is in no figure. The app's process and death there are the default package's, whatever --package says. With no process, the state also
says why it ended (M2-408): the exit-info records and the system's lines about the process (release_launch.system_lines).

Phone mode (--phone, M2-43.6) measures the owner's phone over adb: no seeding, install or sign-in (signed in by hand), the app as it is
on the phone, P and O only (O in airplane mode, put back also on failure, and run last), labelled `phone`. Known limit: no home-tag check, since the
phone may run a build without test tags, so a start on the wrong screen still counts when its Fully drawn line shows.

`--wifi-off` (M2-393.1) says that the caller turned the emulator's Wi-Fi off (scripts/emulator_wifi_off.py): the table and the JSON then carry
WIFI_OFF_NOTE, which says where the series of figures breaks. The script itself never turns Wi-Fi off; it is refused with --phone.

Usage: scripts/startup_measure.py --apk head.apk [--base-apk base.apk] [--sets P,O,P-RTT] [--wifi-off] [--out figures.json] [--table table.md] [--runs 10]
       scripts/startup_measure.py --phone [--sets P,O] [--out figures.json] [--table table.md] [--runs 10]
"""

import argparse
import contextlib
import html
import json
import queue
import re
import secrets
import shlex
import socket
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from collections.abc import Callable, Iterable, Iterator, Sequence
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))  # the CI step runs this with -I, which leaves the script's directory out
import release_launch  # noqa: E402  # justified: must follow the sys.path insert above

PACKAGE = "dk.bjarkebjarke.tally"
WIFI_OFF_NOTE = (  # M2-393.1: under the figures of a CI run, as the log, the job summary and the artifact are where they are compared
    "Series break (M2-393.1): the phone emulator's Wi-Fi was off. Do not compare with figures that lack this line: with its Wi-Fi, "
    "Fully drawn of the online sets was slower and much less steady."
)
ACTIVITY = ".MainActivity"
HOME_TAG = "home"
EMAIL_BUTTON_TAG = "signin_email_button"
EMAIL_FIELD_TAG = "email_signin_email"
PASSWORD_FIELD_TAG = "email_signin_password"
SIGN_IN_TAG = "email_signin_button"
FULLY_DRAWN_WAIT_S = 30
MARKER_WAIT_S = 30
SCREEN_WAIT_S = 30
KEYBOARD_FLAGS = ("mInputShown", "mWindowVisible")  # of `dumpsys input_method`, both true before anything is typed
TAGS_SHOWN = 20  # of the screen in a failure message
SHOWN_CHARS = 200  # and of a dialog's title or a failed dump's output
DIALOG_TITLE_ID = "android:id/alertTitle"  # a system dialog, as "isn't responding", names what it is about here
# What the device is asked when a wait ends on a failed dump (M2-252, #1204): `null root node` names no reason, and a CI run keeps nothing
# else of the device. (label, adb shell command, the output lines kept); the log is apart, its latest lines are the ones kept.
STATE_COMMANDS = (
    ("window", ("dumpsys", "window"), r"mCurrentFocus=|mFocusedApp=|mDreamingLockscreen=|isKeyguardShowing="),
    ("power", ("dumpsys", "power"), r"mWakefulness="),
    ("activity", ("dumpsys", "activity", "activities"), r"isSleeping=true|topResumedActivity=|\bResumedActivity:"),
    ("load", ("uptime",), r"load average:"),
)
STATE_NO_ANSWER = r"DUMP TIMEOUT|Can't find service"  # dumpsys prints these and can exit 0
STATE_LOGS = (  # apart, so that many lines of the one cannot push out the other's
    (
        "log",
        r"E ActivityManager: (?:ANR in |Reason: )|FATAL EXCEPTION|E AndroidRuntime: Process: |WATCHDOG KILLING"
        rf"|Process {re.escape(PACKAGE)} \(pid \d+\) has died",
    ),
    ("accessibility log", r"\b[WE] Accessibility(?!NodeInfoDumper)\w*:"),  # the dumper's own line comes with every dump that works
)
STATE_LINES = 6  # of one command's matches, the first ones
STATE_LOG_LINES = 8  # of each kind of log line, the last ones
# Why a process is gone (M2-408, #1204): read only when pidof finds none. exit-info lists the newest record first, in three kept lines each.
EXIT_INFO = r"\b(?:pid|reason|description)="
EXIT_LINES = 9
PROCESS_LOG_LINES = 12  # of the system's lines about the process, the last ones
DEATH_CHARS = 300  # of each of these lines: lmkd puts its reason at the end of a long one
ACTIVITIES_TITLE = "ACTIVITY MANAGER ACTIVITIES"  # `dumpsys activity activities` starts with it: an answer without it was not read
PRTT = "P-RTT"
SETS = ("P", "O", PRTT)
DEFAULT_DELAY_MS = 100
PHONE_SETS = ("P", "O")
PHONE_LABEL = "phone"
TABLE_BEGIN = "===== startup table begin ====="  # fixed, to grep the table out of the job log (M2-126)
TABLE_END = "===== startup table end ====="
Runner = Callable[[list[str]], tuple[int, str]]  # args without the command -> (returncode, output)
Sleep = Callable[[float], object]
Clock = Callable[[], float]
Bounds = tuple[int, ...]  # x1, y1, x2, y2
Figures = dict[str, Any]  # a run, a summary, a set or a whole result, as it goes into the JSON
Apks = dict[str, str]  # label -> path, base first
Upstream = tuple[int, str, int]  # a proxy's listen port, upstream host and upstream port


class MeasureError(Exception):
    """Something the measurement cannot go on without: reported, never swallowed."""


class SetFailed(MeasureError):
    """The set did not take the owner path, so its figures would be plausible but wrong (R1-01, R2-01 of PR 714)."""


class DelayUnavailable(MeasureError):
    """A way of delaying the suite traffic that cannot be set up: the next way is tried."""


class Seed:
    def __init__(self, uid: str, email: str, password: str, household_id: str, marker_uid: str) -> None:
        self.uid = uid
        self.email = email
        self.password = password
        self.household_id = household_id
        self.marker_uid = marker_uid


def _str(value: str) -> dict[str, str]:
    return {"stringValue": value}


class Emulators:
    """The Auth and Firestore emulator REST APIs. The Firestore emulator treats `Authorization: Bearer owner` as an admin, past the rules."""

    def __init__(self, auth_url: str, firestore_url: str, project: str, admin_token: str = "owner") -> None:
        self.auth_url = auth_url.rstrip("/")
        self.firestore_url = firestore_url.rstrip("/")
        self.project = project
        self.admin_token = admin_token

    def _call(self, method: str, url: str, body: object = None, admin: bool = True, ok: tuple[int, ...] = (200,)) -> tuple[int, Any]:
        headers = {"Content-Type": "application/json"}
        if admin:
            headers["Authorization"] = "Bearer " + self.admin_token
        data = json.dumps(body).encode() if body is not None else None
        request = urllib.request.Request(url, data=data, method=method, headers=headers)
        try:
            with urllib.request.urlopen(request, timeout=20) as response:
                raw = response.read()
                status = response.status
        except urllib.error.HTTPError as error:
            status, raw = error.code, error.read()
        except (urllib.error.URLError, OSError) as error:
            raise MeasureError(f"the emulator suite at {url} is not reachable: {error}") from error
        if status not in ok:
            raise MeasureError(f"{method} {url} answered {status}: {raw[:200].decode(errors='replace')}")
        return status, (json.loads(raw) if raw else {})

    def _doc_url(self, path: str) -> str:
        return f"{self.firestore_url}/v1/projects/{self.project}/databases/(default)/documents/{path}"

    def _put(self, path: str, fields: dict[str, Any]) -> None:
        self._call("PATCH", self._doc_url(path), {"fields": fields})

    def seed_marker(self, seed: Seed) -> None:
        """One leftover removed marker for a uid that is not a member and has no lists: the owner's marker work deletes it."""
        stamp = {"timestampValue": "2026-01-01T00:00:00Z"}
        self._put(f"households/{seed.household_id}/removed/{seed.marker_uid}", {"removedAt": stamp})

    def marker_exists(self, seed: Seed) -> bool:
        status, _ = self._call("GET", self._doc_url(f"households/{seed.household_id}/removed/{seed.marker_uid}"), ok=(200, 404))
        return status == 200

    def seed_owner(self) -> Seed:
        tag = secrets.token_hex(4)
        email, password = f"owner-{tag}@example.test", secrets.token_hex(8)
        base = f"{self.auth_url}/identitytoolkit.googleapis.com/v1"
        _, user = self._call("POST", base + "/accounts:signUp?key=fake", {"email": email, "password": password, "returnSecureToken": True}, admin=False)
        uid = user["localId"]
        # The rules require a verified email (firestore.rules signedIn()).
        self._call("POST", f"{base}/projects/{self.project}/accounts:update", {"localId": uid, "emailVerified": True})
        seed = Seed(uid, email, password, "hh" + secrets.token_hex(6), "gone" + secrets.token_hex(6))
        stamp = {"timestampValue": "2026-01-01T00:00:00Z"}
        # The name gate (users/{uid}.name), a Live household (deleted == false, which managesMarkers also needs) and the owner's member doc.
        self._put("users/" + uid, {"householdId": _str(seed.household_id), "name": _str("Owner")})
        self._put(
            "households/" + seed.household_id,
            {"name": _str("Benchmark home"), "ownerUid": _str(uid), "createdBy": _str(uid), "createdAt": stamp, "deleted": {"booleanValue": False}},
        )
        self._put(
            f"households/{seed.household_id}/members/{uid}",
            {"role": _str("owner"), "displayName": _str("Owner"), "joinedAt": stamp},
        )
        self.seed_marker(seed)
        return seed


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
            # errors="replace": a log can hold a character cut in the middle, and raising on it would lose the failure being reported
            done = subprocess.run(prefix + args, capture_output=True, text=True, errors="replace", timeout=180, check=False)
        except (OSError, subprocess.TimeoutExpired) as error:
            return 255, str(error)
        return done.returncode, done.stdout + done.stderr

    return run


def tc_runner(command: list[str]) -> Runner:
    """`tc` over subprocess: runner(args) -> (returncode, output), args without the command (which may be `sudo -n tc`)."""

    def run(args: list[str]) -> tuple[int, str]:
        try:
            done = subprocess.run([*command, *args], capture_output=True, text=True, timeout=60, check=False)
        except (OSError, subprocess.TimeoutExpired) as error:
            return 255, str(error)
        return done.returncode, done.stdout + done.stderr

    return run


def parse_total_time(output: str) -> int | None:
    match = re.search(r"TotalTime:\s*(\d+)", output)
    return int(match.group(1)) if match else None


def parse_fully_drawn(log: str, package: str = PACKAGE) -> int | None:
    """The `Fully drawn pkg/.Activity: +1m2s3ms` line of ActivityTaskManager, in whole milliseconds; None when there is none."""
    pattern = rf"Fully drawn {re.escape(package)}/\S+: \+(?:(\d+)m(?!s))?(?:(\d+)s)?(?:(\d+)ms)?"
    match = re.search(pattern, log)
    if not match or not any(match.groups()):
        return None
    minutes, seconds, millis = (int(g or 0) for g in match.groups())
    return (minutes * 60 + seconds) * 1000 + millis


def input_text_arg(text: str) -> str:
    """`adb shell input text` takes %s for a space and the shell would eat these characters."""
    return re.sub(r"([&|;<>()$`\\\"'*?!#~^{}\[\]])", r"\\\1", text.replace(" ", "%s"))


def _dump(adb: Adb) -> tuple[int, str, bool]:
    rc, out = adb.run("exec-out", "uiautomator", "dump", "/dev/tty")
    return rc, out, rc == 0 and "<hierarchy" in out


def dump_screen(adb: Adb) -> str | None:
    """The uiautomator hierarchy as text, or None when the dump failed (a transition can fail it): a failed dump says nothing."""
    _, xml, worked = _dump(adb)
    return xml if worked else None


def _nodes(xml: str) -> list[dict[str, str]]:
    return [dict(re.findall(r'([\w-]+)="([^"]*)"', match.group(0))) for match in re.finditer(r"<node\b[^>]*>", xml)]


def _listed(values: Iterable[str | None]) -> str:
    unique = list(dict.fromkeys(v for v in values if v))
    more = f" (+{len(unique) - TAGS_SHOWN} more)" if len(unique) > TAGS_SHOWN else ""
    return ", ".join(unique[:TAGS_SHOWN]) + more if unique else "none"


def _one_line(text: str, chars: int = SHOWN_CHARS) -> str:
    return " ".join(text.split())[:chars]


def describe_screen(xml: str) -> str:
    """What a dump shows, for a failure message: the tags (resource ids), the packages and a system dialog's title; no other text."""
    nodes = _nodes(xml)
    shown = f"tags on screen: {_listed(n.get('resource-id') for n in nodes)}; packages: {_listed(n.get('package') for n in nodes)}"
    titles = [_one_line(html.unescape(n.get("text", ""))) for n in nodes if n.get("resource-id") == DIALOG_TITLE_ID]
    return shown + "".join(f'; dialog title: "{title}"' for title in titles if title)


def _failed(rc: int, out: str) -> str:
    return f"failed (exit {rc}: {_one_line(out)})"


def _kept(rc: int, out: str, pattern: str, keep: Callable[[list[str]], list[str]], chars: int = SHOWN_CHARS) -> str:
    """The lines of a shell command's output that match, `keep` choosing among them, or why there are none."""
    if rc != 0:
        return _failed(rc, out)
    lines = [_one_line(line, chars) for line in out.splitlines() if re.search(pattern, line)]
    return " / ".join(keep(lines)) if lines else "nothing matched"


def _why_gone(adb: Adb, log: tuple[int, str]) -> list[str]:
    """What the device recorded of the end of the app's process (or of its start, when it never got one)."""
    exit_info = adb.shell("dumpsys", "activity", "exit-info", PACKAGE)
    rc, out = log
    about = "\n".join(release_launch.system_lines(out, PACKAGE)) if rc == 0 else out
    return [
        f"exit info: {_kept(*exit_info, f'{EXIT_INFO}|{STATE_NO_ANSWER}', lambda lines: lines[:EXIT_LINES], DEATH_CHARS)}",
        f"process log: {_kept(rc, about, '', lambda lines: lines[-PROCESS_LOG_LINES:], DEATH_CHARS)}",
    ]


def device_state(adb: Adb) -> str:
    """The focused window, the power state, the resumed activity, the load, the app's process and the latest ANR, crash and watchdog,
    and accessibility, lines of the log, on one line; with no process, also why it ended (_why_gone). Read only when a wait has already
    failed, so it is in no figure."""
    parts = [
        f"{label}: {_kept(*adb.shell(*command), f'{pattern}|{STATE_NO_ANSWER}', lambda lines: lines[:STATE_LINES])}"
        for label, command, pattern in STATE_COMMANDS
    ]
    rc, out = adb.shell("pidof", PACKAGE)
    pids = _one_line(out)
    if rc == 1 and not pids:  # pidof's own answer for no such process
        pids = "none"
    elif rc != 0:
        pids = _failed(rc, out)
    parts.append(f"app process: {pids}")
    log = adb.shell("logcat", "-d")
    if pids == "none":
        parts += _why_gone(adb, log)
    parts += [f"{label}: {_kept(*log, pattern, lambda lines: lines[-STATE_LOG_LINES:])}" for label, pattern in STATE_LOGS]
    return " | ".join(parts)


class Screen:
    """The dumps of one wait: `dump` as dump_screen, and `seen` says for a failure what the last dump that worked showed, with the
    device's state when the last dump failed."""

    def __init__(self, adb: Adb) -> None:
        self.adb = adb
        self.dumps = 0
        self.failed = 0
        self.last: str | None = None
        self.error = ""
        self.ended_failed = False

    def dump(self) -> str | None:
        rc, out, worked = _dump(self.adb)
        self.dumps += 1
        self.ended_failed = not worked
        if worked:
            self.last = out
            return out
        self.failed += 1
        self.error = f"exit {rc}: {_one_line(out)}"
        return None

    def seen(self, with_state: bool = False) -> str:
        state = f"; device state: {device_state(self.adb)}" if with_state or self.ended_failed else ""
        return self._dumps_showed() + state

    def _dumps_showed(self) -> str:
        if self.last is None:
            return f"nothing to show of the screen: all {self.dumps} uiautomator dumps failed (the last, {self.error})"
        shown = describe_screen(self.last)
        if not self.failed:
            return shown
        return f"{shown} (this is the last dump that worked; {self.failed} of {self.dumps} dumps failed, the last, {self.error})"


def _tagged(xml: str, tag: str) -> tuple[dict[str, str], Bounds] | None:
    """The attributes and bounds of the node whose resource id is `tag` (M2-42 sets testTagsAsResourceId), or None."""
    for attrs in _nodes(xml):
        rid = attrs.get("resource-id", "")
        bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", attrs.get("bounds", ""))
        if (rid == tag or rid.endswith("/" + tag)) and bounds:
            return attrs, tuple(int(g) for g in bounds.groups())
    return None


def _centre(bounds: Bounds) -> tuple[int, int]:
    x1, y1, x2, y2 = bounds
    return (x1 + x2) // 2, (y1 + y2) // 2


def find_in(xml: str, tag: str) -> tuple[int, int] | None:
    """The centre of the node tagged `tag`, or None."""
    node = _tagged(xml, tag)
    return _centre(node[1]) if node else None


def wait_for(adb: Adb, tag: str, sleep: Sleep, clock: Clock, seconds: float = SCREEN_WAIT_S) -> tuple[int, int]:
    deadline = clock() + seconds
    screen = Screen(adb)
    while True:
        xml = screen.dump()
        found = None if xml is None else find_in(xml, tag)
        if found:
            return found
        if clock() >= deadline:
            raise MeasureError(f"no node tagged {tag!r} within {seconds} s; {screen.seen()}")
        sleep(1)


def wait_until_still(adb: Adb, tag: str, sleep: Sleep, clock: Clock, seconds: float = SCREEN_WAIT_S) -> tuple[tuple[int, int], str]:
    """The centre of `tag` and the dump it was read from, once its bounds are the same in two working dumps in a row: a tap at bounds
    read before the form moved lands nowhere (#1204, the likely cause). A move after the second dump is not seen."""
    deadline = clock() + seconds
    screen = Screen(adb)
    last = None
    seen = False
    while True:
        xml = screen.dump()
        node = None if xml is None else _tagged(xml, tag)
        bounds = node[1] if node else None
        if xml is not None and bounds is not None and bounds == last:
            return _centre(bounds), xml
        seen = seen or bounds is not None
        if xml is not None:  # a failed dump says nothing
            last = bounds
        if clock() >= deadline:
            why = f"{tag!r} was not in the same place in two dumps in a row" if seen else f"no node tagged {tag!r}"
            raise MeasureError(f"{why} within {seconds} s; {screen.seen()}")
        sleep(1)


def _holds(shown: str, typed: str, masked: bool) -> bool:
    """A password field's dump shows one mask character per typed one, so there only the length can be read back."""
    if masked:
        return len(shown) == len(typed) and (shown == typed or len(set(shown)) == 1)
    return shown == typed


def _has_focus(xml: str, tag: str) -> bool:
    node = _tagged(xml, tag)
    return node is not None and node[0].get("focused") == "true"


def _keyboard(adb: Adb) -> str:
    """Whether the keyboard is shown: "yes", "no (which flag)" or "unknown (why)". mInputShown is set when the show is asked for, and
    mWindowVisible once the keyboard's own window is up; both are needed. Only these flags of the input method's dump are read."""
    rc, out = adb.shell("dumpsys", "input_method")
    if rc != 0:
        return f"unknown ({_failed(rc, out)})"
    off = []
    for name in KEYBOARD_FLAGS:
        flag = re.search(rf"\b{name}=(true|false)\b", out)
        if not flag:
            return f"unknown (no {name} line)"
        if flag.group(1) != "true":
            off.append(f"{name}=false")
    return f"no ({', '.join(off)})" if off else "yes"


def _focus_and_keyboard(focused: bool, keyboard: str) -> str:
    return f"it has the focus: {'yes' if focused else 'no'}; the keyboard is shown: {keyboard}"


def _wait_to_type(adb: Adb, tag: str, sleep: Sleep, clock: Clock) -> None:
    """Returns once the tapped field has the focus and the keyboard is shown: `input text` right after the tap can reach a field that is
    not ready, and only a part of the text then arrives (#1944, the likely cause; the job's first field, on a fresh emulator). Says in
    the job's log what it saw and after how long."""
    started = clock()
    deadline = started + SCREEN_WAIT_S
    screen = Screen(adb)
    while True:
        xml = screen.dump()
        focused = xml is not None and _has_focus(xml, tag)
        keyboard = _keyboard(adb)
        if focused and keyboard == "yes":
            flags = " ".join(f"{name}=true" for name in KEYBOARD_FLAGS)
            field = "the first field" if tag == EMAIL_FIELD_TAG else "the second field"  # not the tag: CodeQL reads its name as a secret
            print(f"startup_measure: typing into {field} {clock() - started:.0f} s after the tap ({flags})", file=sys.stderr, flush=True)
            return
        if clock() >= deadline:
            why = f"the field tagged {tag!r} was not ready for typing {SCREEN_WAIT_S} s after the tap"
            raise MeasureError(f"{why} ({_focus_and_keyboard(focused, keyboard)}); {screen.seen(with_state=True)}")
        sleep(1)


def _which_came(shown: str, typed: str) -> str:
    """Which part of the typed text a shorter or other text is, without any character of either. It names the pattern, not the cause."""
    if not shown:
        return ""
    if typed.startswith(shown):
        return f": the first {len(shown)} typed"
    if typed.endswith(shown):
        return f": the last {len(shown)} typed"
    rest = iter(typed)
    if all(character in rest for character in shown):
        return ": typed ones in their order, with some missing"
    return ": not only typed ones in their order"


def _read_back(adb: Adb, tag: str, text: str, sleep: Sleep, clock: Clock) -> None:
    """Goes on only once the field's own text is what was typed. No text is put in the failure: one of the two is the password."""
    masked = tag == PASSWORD_FIELD_TAG
    deadline = clock() + SCREEN_WAIT_S
    screen = Screen(adb)
    held = "no dump worked"
    focused = False
    while True:
        xml = screen.dump()
        if xml is not None:  # a failed dump says nothing: the last working one is what the field showed
            node = _tagged(xml, tag)
            shown = None if node is None else html.unescape(node[0].get("text", ""))
            if shown is not None and _holds(shown, text, masked):
                return
            focused = _has_focus(xml, tag)
            if shown is None:
                held = "it was not on screen"
            else:
                which = "" if masked else _which_came(shown, text)  # a mask character says nothing about which one it stands for
                held = f"it shows {len(shown)} characters, {len(text)} were typed{which}"
        if clock() >= deadline:
            why = f"the field tagged {tag!r} does not hold the typed text {SCREEN_WAIT_S} s after typing it ({held})"
            after = f"after the wait {_focus_and_keyboard(focused, _keyboard(adb))}"
            raise MeasureError(f"{why}; {after}; {screen.seen(with_state=True)}")
        sleep(1)


def _content(xml: str) -> list[tuple[str | None, str | None]]:
    """What a dump holds, wherever it is: a refused sign-in adds an error line, a moved or untouched form does not."""
    return [(n.get("resource-id"), n.get("text")) for n in _nodes(xml)]


def _tap_and_type(adb: Adb, tag: str, text: str | None, sleep: Sleep, clock: Clock) -> str:
    """Returns the dump the tap was aimed from."""
    (x, y), before = wait_until_still(adb, tag, sleep, clock)
    adb.shell("input", "tap", str(x), str(y))
    if text is not None:
        _wait_to_type(adb, tag, sleep, clock)
        adb.shell("input", "text", input_text_arg(text))
        _read_back(adb, tag, text, sleep, clock)
    return before


def sign_in(adb: Adb, seed: Seed, package: str, sleep: Sleep, clock: Clock) -> None:
    """Once, through the real email sign-in screen (M2-42's route); the session stays in the app's data for every later run."""
    adb.shell("am", "start", "-n", f"{package}/{ACTIVITY}")
    _tap_and_type(adb, EMAIL_BUTTON_TAG, None, sleep, clock)
    _tap_and_type(adb, EMAIL_FIELD_TAG, seed.email, sleep, clock)
    _tap_and_type(adb, PASSWORD_FIELD_TAG, seed.password, sleep, clock)
    before = _tap_and_type(adb, SIGN_IN_TAG, None, sleep, clock)
    deadline = clock() + SCREEN_WAIT_S
    screen = Screen(adb)
    while True:
        xml = screen.dump()  # signed in only on a dump that worked and no longer shows the button, never on a failed dump
        if xml is not None and find_in(xml, SIGN_IN_TAG) is None:
            return
        if clock() >= deadline:
            unchanged = screen.last is not None and _content(screen.last) == _content(before)
            cause = "no error showed: the tap had no effect, or the sign-in never finished" if unchanged else "rejected credentials?"
            why = f"still on the email sign-in screen {SCREEN_WAIT_S} s after the sign-in tap ({cause})"
            raise MeasureError(f"{why}; {screen.seen()}")
        sleep(1)


def run_once(adb: Adb, package: str, sleep: Sleep, clock: Clock) -> Figures:
    adb.shell("am", "force-stop", package)
    rc, out = adb.shell("cmd", "package", "compile", "--reset", package)
    if rc != 0:
        return {"ok": False, "error": "compile --reset failed: " + out.strip()[:200]}
    adb.shell("logcat", "-c")
    rc, out = adb.shell("am", "start", "-W", "-n", f"{package}/{ACTIVITY}")
    total = parse_total_time(out)
    if rc != 0 or total is None:
        return {"ok": False, "error": "am start -W gave no TotalTime: " + out.strip()[:200]}
    deadline = clock() + FULLY_DRAWN_WAIT_S
    while True:
        _, log = adb.shell("logcat", "-d")
        drawn = parse_fully_drawn(log, package)
        if drawn is not None:
            return {"ok": True, "total_time_ms": total, "fully_drawn_ms": drawn}
        if clock() >= deadline:
            return {"ok": False, "error": f"no Fully drawn line within {FULLY_DRAWN_WAIT_S} s"}
        sleep(1)


def _stats(values: list[int]) -> dict[str, int]:
    ordered = sorted(values)
    n = len(ordered)
    median = ordered[n // 2] if n % 2 else (ordered[n // 2 - 1] + ordered[n // 2]) // 2  # whole numbers only
    return {"median": median, "min": ordered[0], "max": ordered[-1]}


def summarize(runs: list[Figures]) -> Figures:
    """Median, min and max of every run after the first (the warm-up). A failed run is counted, never dropped."""
    rest = runs[1:]
    good = [r for r in rest if r["ok"]]
    return {
        "counted_runs": len(good),
        "failed_runs": len(rest) - len(good),
        "total_time_ms": _stats([r["total_time_ms"] for r in good]) if good else None,
        "fully_drawn_ms": _stats([r["fully_drawn_ms"] for r in good]) if good else None,
    }


def check_owner_path(adb: Adb, emulators: Emulators, seed: Seed, sleep: Sleep, clock: Clock, check_marker: bool = True) -> None:
    """After the warm-up run: the home's tag is on screen, and the seeded marker is gone within 30 s (the owner's marker work ran;
    not checked offline, where nothing can reach the suite)."""
    try:
        wait_for(adb, HOME_TAG, sleep, clock, seconds=10)
    except MeasureError as error:
        raise SetFailed(f"the run did not take the owner path: the home's tag is not on screen ({error})") from error
    if not check_marker:
        return
    deadline = clock() + MARKER_WAIT_S
    while emulators.marker_exists(seed):
        if clock() >= deadline:
            raise SetFailed(f"the run did not take the owner path: the seeded marker is still there {MARKER_WAIT_S} s after the warm-up run")
        sleep(1)


def _install(adb: Adb, apk: str) -> None:
    rc, out = adb.run("install", "-r", "-g", "-d", apk)
    if rc != 0:
        raise MeasureError("adb install failed: " + out.strip()[:200])


def uninstall_stopped(adb: Adb, package: str, sleep: Sleep, clock: Clock) -> None:
    """Stops the app, waits until the system holds no activity of it, and then uninstalls it (#1204; as #1567 for `pm clear`). The
    uninstall removes the app's task. While the system still holds an activity of that task, it waits one second for the activity to
    report that it was destroyed, which a dead process never does, and then kills every process of the package: the next start's too.
    Only the `Hist` entries count: a dumpsys also names activities let go of long ago."""
    adb.shell("am", "force-stop", package)
    entry = re.compile(rf"^\s*\* Hist\s.*ActivityRecord\{{\w+ u\d+ {re.escape(package)}/\S+ t\d+")
    deadline = clock() + SCREEN_WAIT_S
    while True:
        rc, out = adb.shell("dumpsys", "activity", "activities")
        if rc == 0 and ACTIVITIES_TITLE in out and not re.search(STATE_NO_ANSWER, out):
            held = [_one_line(line) for line in out.splitlines() if entry.search(line)]
            if not held:
                break
            left = "the system still holds " + " / ".join(held[:STATE_LINES])
        else:
            left = f"its activities could not be read (exit {rc}: {_one_line(out)})"
        if clock() >= deadline:
            raise MeasureError(f"{package} was not uninstalled: {SCREEN_WAIT_S} s after force-stop {left}")
        sleep(1)
    adb.run("uninstall", package)  # its absence is no problem


def _prepare(adb: Adb, emulators: Emulators, apk: str, package: str, sleep: Sleep, clock: Clock) -> Seed:
    """A clean install, the seed, one sign-in, and the sign-in's own marker work finished; returns the seed with the app stopped."""
    uninstall_stopped(adb, package, sleep, clock)
    _install(adb, apk)
    seed = emulators.seed_owner()
    sign_in(adb, seed, package, sleep, clock)
    # The sign-in's own marker work must be over first, or its delete could land after the re-seed and let check (2) pass without the
    # warm-up run's work (it can run after the first value, as after M2-46); then stop the app so nothing of it is left in flight.
    deadline = clock() + MARKER_WAIT_S
    while emulators.marker_exists(seed):
        if clock() >= deadline:
            raise SetFailed(f"the run did not take the owner path: the seeded marker is still there {MARKER_WAIT_S} s after the sign-in")
        sleep(1)
    adb.shell("am", "force-stop", package)
    return seed


def _warm_up(adb: Adb, emulators: Emulators, seed: Seed, package: str, sleep: Sleep, clock: Clock, online: bool) -> Figures:
    """The first run of an APK: its marker re-seeded first (online), then the owner-path check. Offline nothing can delete the marker."""
    if online:
        emulators.seed_marker(seed)
    result = run_once(adb, package, sleep, clock)
    check_owner_path(adb, emulators, seed, sleep, clock, check_marker=online)
    return result


def measure_set(adb: Adb, emulators: Emulators, apk: str, package: str, name: str, runs: int, sleep: Sleep, clock: Clock) -> Figures:
    """One set: a clean install, the seed, one sign-in, the marker re-seeded, then `runs` runs with the owner-path check after the first."""
    seed = _prepare(adb, emulators, apk, package, sleep, clock)
    results = []
    for index in range(runs):
        results.append(_warm_up(adb, emulators, seed, package, sleep, clock, True) if index == 0 else run_once(adb, package, sleep, clock))
    return {"set": name, "apk": apk, "runs": results, "summary": summarize(results)}


def _entry(apk: str | None, results: list[Figures]) -> Figures:
    return {"apk": apk, "runs": results, "summary": summarize(results)}


@contextlib.contextmanager
def airplane_mode(adb: Adb) -> Iterator[None]:
    """Offline for the runs; always back online, also when the set fails."""
    try:
        rc, out = adb.shell("cmd", "connectivity", "airplane-mode", "enable")
        if rc != 0:  # the runs would be online starts under the name of the offline set
            raise SetFailed("set O: the airplane-mode command was refused, so the offline set cannot run: " + out.strip()[:200])
        yield
    finally:
        adb.shell("cmd", "connectivity", "airplane-mode", "disable")


@contextlib.contextmanager
def _named(where: str) -> Iterator[None]:
    """A failure of the body says where it happened and keeps its type, which decides what the caller does with it."""
    try:
        yield
    except MeasureError as error:
        raise type(error)(f"{where}: {error}") from error


def measure_pair(
    adb: Adb,
    emulators: Emulators,
    apks: Apks,
    package: str,
    name: str,
    runs: int,
    sleep: Sleep,
    clock: Clock,
    offline: bool = False,
    delayed_by: str | None = None,
) -> Figures:
    """One set for one or two APKs (label -> path, base first): the runs alternate base, head, base, head on the same device, so
    device drift hits both alike. Each APK's first run is its warm-up with its own owner-path check (a faster path must fail the set).
    A failure names the set (`delayed_by`: P-RTT's way and delay) and the APK it happened on."""
    labels = list(apks)
    shown = f"set {name} ({delayed_by})" if delayed_by else f"set {name}"
    where = {label: f"{shown}, {label} APK ({apks[label]})" for label in labels}
    with _named(where[labels[0]]):
        seed = _prepare(adb, emulators, apks[labels[0]], package, sleep, clock)
    results: dict[str, list[Figures]] = {label: [] for label in labels}
    with airplane_mode(adb) if offline else contextlib.nullcontext():
        for index in range(runs):
            for label in labels:
                with _named(where[label]):
                    if not (index == 0 and label == labels[0]):  # the first APK is still installed from the prepare
                        _install(adb, apks[label])
                    if index == 0:
                        results[label].append(_warm_up(adb, emulators, seed, package, sleep, clock, not offline))
                    else:
                        results[label].append(run_once(adb, package, sleep, clock))
    return {"set": name, "apks": {label: _entry(apks[label], results[label]) for label in labels}}


@contextlib.contextmanager
def emu_delay(adb: Adb, delay_ms: int) -> Iterator[None]:
    """`adb emu network delay <ms>` for the body, reset to none after it, also when the body fails or the command did not take."""
    try:
        rc, out = adb.run("emu", "network", "delay", str(delay_ms))
        if rc != 0 or "KO" in out:  # the emulator console answers KO with exit code 0
            raise DelayUnavailable("adb emu network delay refused: " + out.strip()[:200])
        yield
    finally:
        adb.run("emu", "network", "delay", "none")


NETEM_DEV = "lo"


def _netem_commands(ports: list[int], delay_ms: int) -> list[list[str]]:
    """Root prio qdisc whose unfiltered traffic stays in band 1:1 (no delay); two netem bands, one per direction, that add up to the
    delay (a round trip waits it whole); a u32 filter per port and direction (to the port: band 1:2, from it: band 1:3)."""
    to_port = delay_ms // 2
    dev = ["dev", NETEM_DEV]
    commands = [
        ["qdisc", "add", *dev, "root", "handle", "1:", "prio", "bands", "4", "priomap", *["0"] * 16],
        ["qdisc", "add", *dev, "parent", "1:2", "handle", "20:", "netem", "delay", f"{to_port}ms"],
        ["qdisc", "add", *dev, "parent", "1:3", "handle", "30:", "netem", "delay", f"{delay_ms - to_port}ms"],
    ]
    for port in ports:
        for end, band in (("dport", "1:2"), ("sport", "1:3")):
            match = ["u32", "match", "ip", end, str(port), "0xffff", "flowid", band]
            commands.append(["filter", "add", *dev, "parent", "1:", "protocol", "ip", "prio", "1", *match])
    return commands


@contextlib.contextmanager
def netem_delay(tc: Runner, ports: list[int], delay_ms: int) -> Iterator[None]:
    """The third way: netem on the loopback for the body, limited to `ports`, removed after it, also when the body fails. A command that
    fails (tc missing, no right to change qdiscs, a root qdisc already there) is DelayUnavailable; a root qdisc that was not added by us
    is never deleted, and one that cannot be deleted fails the run (MeasureError): the loopback would stay delayed for everything after."""
    if not ports:
        raise DelayUnavailable("no ports to delay")
    first, *rest = _netem_commands(ports, delay_ms)
    rc, out = tc(first)
    if rc != 0:
        raise DelayUnavailable("tc refused: " + out.strip()[:200])
    try:
        for command in rest:
            rc, out = tc(command)
            if rc != 0:
                raise DelayUnavailable("tc refused: " + out.strip()[:200])
        yield
    finally:
        rc, out = tc(["qdisc", "del", "dev", NETEM_DEV, "root"])
        if rc != 0:
            raise MeasureError(f"the netem qdisc could not be removed from {NETEM_DEV}, the loopback stays delayed: {out.strip()[:200]}")


class DelayProxy:
    """A TCP proxy on loopback: each direction waits half the delay, so a round trip waits the whole delay. A chunk is held until its
    arrival plus half the delay (not one sleep after another), so chunks keep their order and do not pile up delay. The upstream being
    unreachable closes the client. `port` is the listening port (the real one after start, when 0 was asked for)."""

    def __init__(self, listen_port: int, host: str, port: int, delay_ms: int) -> None:
        self.port = listen_port
        self.upstream = (host, port)
        self.delay_ms = delay_ms  # may be changed while the proxy runs: each chunk takes the value current when it is written
        self.server: socket.socket | None = None
        self.conns: list[socket.socket] = []
        self.closed = False
        self.lock = threading.Lock()

    def start(self) -> "DelayProxy":
        self.server = socket.socket()
        try:
            self.server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            self.server.bind(("127.0.0.1", self.port))
            self.server.listen()
        except OSError:
            self.server.close()
            raise
        self.port = self.server.getsockname()[1]
        threading.Thread(target=self._accept, daemon=True).start()
        return self

    def close(self) -> None:
        with self.lock:
            self.closed = True
            conns, self.conns = self.conns, []
        for sock in ([self.server] if self.server else []) + conns:
            with contextlib.suppress(OSError):
                sock.shutdown(socket.SHUT_RDWR)  # wakes the thread blocked on it
            sock.close()

    def __enter__(self) -> "DelayProxy":
        return self.start()

    def __exit__(self, *exc: object) -> None:
        self.close()

    def _accept(self) -> None:
        assert self.server is not None  # start() sets it before this thread runs
        while True:
            try:
                client, _ = self.server.accept()
            except OSError:
                return
            threading.Thread(target=self._serve, args=(client,), daemon=True).start()

    def _serve(self, client: socket.socket) -> None:
        try:
            upstream = socket.create_connection(self.upstream, timeout=5)
        except OSError:
            client.close()
            return
        upstream.settimeout(None)
        with self.lock:
            if self.closed:
                client.close()
                upstream.close()
                return
            self.conns += [client, upstream]
        open_directions = [2]

        def finished() -> None:
            with self.lock:
                open_directions[0] -= 1
                last = open_directions[0] == 0
            if last:
                client.close()
                upstream.close()

        self._relay(client, upstream, finished)
        self._relay(upstream, client, finished)

    def _relay(self, src: socket.socket, dst: socket.socket, finished: Callable[[], None]) -> None:
        chunks: queue.Queue[tuple[float, bytes]] = queue.Queue()

        def read() -> None:
            while True:
                try:
                    data = src.recv(65536)
                except OSError:
                    data = b""
                chunks.put((time.monotonic(), data))
                if not data:
                    return

        def write() -> None:
            while True:
                arrived, data = chunks.get()
                wait = arrived + self.delay_ms / 2000 - time.monotonic()
                if wait > 0:
                    time.sleep(wait)
                try:
                    if data:
                        dst.sendall(data)
                    else:
                        dst.shutdown(socket.SHUT_WR)
                except OSError:
                    data = b""
                if not data:
                    finished()
                    return

        threading.Thread(target=read, daemon=True).start()
        threading.Thread(target=write, daemon=True).start()


ProxyFactory = Callable[[int, str, int, int], contextlib.AbstractContextManager[DelayProxy]]


class Delay:
    """What P-RTT needs: the delay (ms), the sequential reads the delay must show (a lower bound on the growth), and the proxies to
    try second as (listen port, upstream host, upstream port); with a `tc` runner, netem on `netem_ports` is the third."""

    def __init__(
        self,
        ms: int,
        reads: int = 1,
        proxies: Iterable[Upstream] = (),
        proxy_factory: ProxyFactory | None = None,
        tc: Runner | None = None,
        netem_ports: Iterable[int] = (),
    ) -> None:
        self.ms = ms
        self.reads = reads
        self.proxies = list(proxies)
        self.proxy_factory = proxy_factory or DelayProxy
        self.tc = tc
        self.netem_ports = list(netem_ports)


@contextlib.contextmanager
def passthrough_proxies(delay: Delay) -> Iterator[list[DelayProxy]]:
    """The proxies for the whole run, at 0 ms (a pass-through), so an APK built with the proxy ports reaches the suite in every set.
    That APK reaches the suite only through them, so a proxy that cannot listen fails the run at once with its reason (MeasureError)."""
    with contextlib.ExitStack() as stack:
        try:
            proxies = [stack.enter_context(delay.proxy_factory(listen_port, host, port, 0)) for listen_port, host, port in delay.proxies]
        except OSError as error:
            raise MeasureError(f"the proxies could not listen (the APK built with the proxy ports cannot reach the suite): {error}") from error
        yield proxies  # outside the try: an OSError of the body is not a proxy that could not listen


@contextlib.contextmanager
def proxy_delay(proxies: Sequence[DelayProxy], delay_ms: int) -> Iterator[None]:
    """The proxy way: the running proxies delay by delay_ms for the body and are put back to a pass-through after, also on failure."""
    try:
        for proxy in proxies:
            proxy.delay_ms = delay_ms
        yield
    finally:
        for proxy in proxies:
            proxy.delay_ms = 0


def delay_took_effect(online: Figures, delayed: Figures, delay_ms: int, reads: int) -> tuple[bool, str]:
    """(ok, why): every APK's Fully drawn median in the delayed set grew over the online set's by at least the delay times the
    sequential reads. A set without figures is no proof."""
    if not online["apks"]:
        return False, "no APK in the set"
    need = delay_ms * reads
    problems = []
    for label in online["apks"]:
        entry = delayed["apks"].get(label)
        before = online["apks"][label]["summary"]["fully_drawn_ms"]
        after = entry["summary"]["fully_drawn_ms"] if entry else None
        if before is None or after is None:
            problems.append(f"{label}: no figures to compare")
        elif after["median"] - before["median"] < need:
            problems.append(f"{label}: Fully drawn grew {after['median'] - before['median']} ms, at least {need} ms needed")
    return not problems, "; ".join(problems)


def measure_prtt(
    adb: Adb,
    emulators: Emulators,
    apks: Apks,
    package: str,
    runs: int,
    sleep: Sleep,
    clock: Clock,
    delay: Delay,
    online: Figures,
    proxies: Sequence[DelayProxy] = (),
) -> tuple[Figures | None, str | None]:
    """P-RTT by the first way that reaches the traffic: (entry, None), or (None, the reason every way failed). A set that fails
    (SetFailed) is not a way that failed: it propagates, after the delay is put back. `proxies` are the running pass-through proxies
    (run_sets starts them for the whole run)."""
    ways: list[tuple[str, Callable[[], contextlib.AbstractContextManager[None]]]] = [("emu", lambda: emu_delay(adb, delay.ms))]
    tc = delay.tc
    if delay.proxies:
        ways.append(("proxy", lambda: proxy_delay(proxies, delay.ms)))
    if tc:
        ways.append(("netem", lambda: netem_delay(tc, delay.netem_ports, delay.ms)))
    reasons = []
    for method, make in ways:
        try:
            with make():
                entry = measure_pair(adb, emulators, apks, package, PRTT, runs, sleep, clock, delayed_by=f"{method} delay {delay.ms} ms")
        except DelayUnavailable as error:
            reasons.append(f"{method}: {error}")
            continue
        ok, why = delay_took_effect(online, entry, delay.ms, delay.reads)
        if ok:
            return dict(entry, delay_method=method, delay_ms=delay.ms), None
        reasons.append(f"{method}: the delay did not reach the traffic ({why})")
    if not delay.proxies:
        reasons.append("proxy: no proxy ports given")
    if not delay.tc:
        reasons.append("netem: not tried (--no-netem)")
    return None, "; ".join(reasons)


def run_sets(
    adb: Adb, emulators: Emulators, apks: Apks, package: str, sets: list[str], runs: int, sleep: Sleep, clock: Clock, delay: Delay | None = None
) -> Figures:
    """The sets in order: P (online) and O (offline); P-RTT last, whatever its place in the list, as it is checked against P."""
    if PRTT in sets and "P" not in sets:
        raise MeasureError("P-RTT needs set P in the same run: its delay check compares with P")
    if PRTT in sets and delay is None:
        raise MeasureError("P-RTT needs a delay")
    dropped = []
    running: contextlib.AbstractContextManager[list[DelayProxy]] = passthrough_proxies(delay) if delay else contextlib.nullcontext([])
    with running as proxies:
        entries = [measure_pair(adb, emulators, apks, package, name, runs, sleep, clock, offline=name == "O") for name in sets if name != PRTT]
        if PRTT in sets and delay is not None:  # None was refused above
            online = next(entry for entry in entries if entry["set"] == "P")
            entry, reason = measure_prtt(adb, emulators, apks, package, runs, sleep, clock, delay, online, proxies)
            if entry:
                entries.append(entry)
            else:
                dropped.append({"set": PRTT, "reason": reason})
    return {"sets": entries, "dropped": dropped}


def measure_phone(adb: Adb, package: str, sets: list[str], runs: int, sleep: Sleep, clock: Clock) -> Figures:
    """The owner's phone: no seeding, install or sign-in (signed in by hand), the app on it as it is. P and O only, no owner-path check."""
    if any(name not in PHONE_SETS for name in sets):
        raise MeasureError("phone mode takes the sets " + ", ".join(PHONE_SETS) + " only")
    entries = []
    for name in PHONE_SETS:  # O last whatever the order given: after airplane mode goes off the phone needs seconds to be online again
        if name not in sets:
            continue
        with airplane_mode(adb) if name == "O" else contextlib.nullcontext():
            results = [run_once(adb, package, sleep, clock) for _ in range(runs)]
        entries.append({"set": name, "apks": {PHONE_LABEL: _entry(None, results)}})
    return {"sets": entries, "dropped": []}


def _cells(stats: dict[str, int] | None) -> list[str]:
    return [str(stats[k]) if stats else "n/a" for k in ("median", "min", "max")]


def markdown_table(result: Figures) -> str:
    """The job summary: per set and APK the median, min and max of Fully drawn and TotalTime (ms) and the failed runs."""
    lines = [
        "| Set | APK | Fully drawn median | min | max | TotalTime median | min | max | Failed runs |",
        "|---|---|---|---|---|---|---|---|---|",
    ]
    for entry in result["sets"]:
        name = entry["set"] + (f" ({entry['delay_method']} delay {entry['delay_ms']} ms)" if "delay_method" in entry else "")
        for label, apk in entry["apks"].items():
            summary = apk["summary"]
            cells = _cells(summary["fully_drawn_ms"]) + _cells(summary["total_time_ms"])
            lines.append("| " + " | ".join([name, label, *cells, str(summary["failed_runs"])]) + " |")
    dropped = [f"{d['set']} dropped: {d['reason']}" for d in result.get("dropped", [])]
    note = ["", result["note"]] if "note" in result else []
    return "\n".join(lines + (["", *dropped] if dropped else []) + note) + "\n"


def _url_port(url: str) -> int | None:
    try:
        return urllib.parse.urlsplit(url).port
    except ValueError:  # a port out of range
        return None


def _suite_port(parser: argparse.ArgumentParser, flag: str, url: str) -> tuple[str, int]:
    try:
        parts = urllib.parse.urlsplit(url)
        host, port = parts.hostname, parts.port
    except ValueError:  # a port out of range
        host = port = None
    if not host or not port:
        parser.error(f"{flag} needs a URL with a host and a valid port, got {url!r}")
    return host, port


def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--apk", default=None, help="the head benchmark APK (M2-42); not with --phone")
    parser.add_argument("--base-apk", default=None, help="the merge base's APK: base and head runs then alternate")
    parser.add_argument("--sets", default="P", help="comma list of P (online), O (offline) and P-RTT (online with a delay; needs P)")
    parser.add_argument("--phone", action="store_true", help="the owner's phone over adb: no seeding, install or sign-in; P and O only")
    parser.add_argument("--delay-ms", type=int, default=DEFAULT_DELAY_MS, help="P-RTT's delay on the suite traffic, positive")
    parser.add_argument("--sequential-reads", type=int, default=1, help="P-RTT: the round trips the delay must show in Fully drawn, positive")
    parser.add_argument("--proxy-auth-port", type=int, default=None, help="P-RTT's delaying proxy listens here for the Auth emulator")
    parser.add_argument("--proxy-firestore-port", type=int, default=None, help="and here for the Firestore emulator (both or neither)")
    parser.add_argument("--tc", default=None, help="P-RTT's third way: the tc command for netem on loopback (default tc; e.g. 'sudo -n tc')")
    parser.add_argument("--no-netem", action="store_true", help="never try netem on the loopback")
    parser.add_argument("--wifi-off", action="store_true", help="the emulator's Wi-Fi was turned off before this: the figures say so")
    parser.add_argument("--package", default=PACKAGE)
    parser.add_argument("--runs", type=int, default=10, help="runs per set, the first discarded (at least 2)")
    parser.add_argument("--project", default="demo-tally")
    parser.add_argument("--auth-url", default="http://127.0.0.1:9099")
    parser.add_argument("--firestore-url", default="http://127.0.0.1:8080")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", default=None)
    parser.add_argument("--out", default=None, help="write the JSON here (default: stdout)")
    parser.add_argument("--table", default=None, help="write the markdown table (the job summary) here")
    args = parser.parse_args(argv)
    args.sets = [name for name in args.sets.split(",") if name]
    if args.runs < 2:
        parser.error("--runs must be at least 2 (the first run is discarded)")
    if not args.sets or any(name not in SETS for name in args.sets) or len(set(args.sets)) != len(args.sets):
        parser.error("--sets takes a comma list of " + ", ".join(SETS) + ", each at most once")
    if args.delay_ms < 1 or args.sequential_reads < 1:
        parser.error("--delay-ms and --sequential-reads must be positive")
    if PRTT in args.sets and "P" not in args.sets:
        parser.error("P-RTT needs P in --sets: its delay check compares with P")
    ports = (args.proxy_auth_port, args.proxy_firestore_port)
    if args.tc is not None and (args.no_netem or not shlex.split(args.tc)):
        parser.error("--tc needs a command, and not with --no-netem")
    args.tc_command = [] if args.no_netem else shlex.split(args.tc or "tc")
    if args.phone:
        if args.apk or args.base_apk:
            parser.error("--phone measures the app on the phone: no --apk or --base-apk")
        if PRTT in args.sets:
            parser.error("P-RTT is refused with --phone (the phone's traffic does not go through the suite)")
        if any(port is not None for port in ports):
            parser.error("the proxy ports are refused with --phone (the phone's traffic does not go through the suite)")
        if args.wifi_off:
            parser.error("--wifi-off is refused with --phone (it is about the emulator's Wi-Fi)")
        if args.tc is not None:
            parser.error("--tc is refused with --phone (the phone's traffic does not go through the loopback)")
    elif not args.apk:
        parser.error("--apk is required (except with --phone)")
    args.proxies = []
    if (ports[0] is None) != (ports[1] is None):
        parser.error("--proxy-auth-port and --proxy-firestore-port go together")
    if ports[0] is not None:
        upstreams = [_suite_port(parser, "--auth-url", args.auth_url), _suite_port(parser, "--firestore-url", args.firestore_url)]
        if not all(0 < port < 65536 for port in ports) or ports[0] == ports[1] or {p for _, p in upstreams} & set(ports):
            parser.error("the proxy ports must be valid, differ from each other and differ from the suite's own ports")
        args.proxies = [(port, host, upstream_port) for port, (host, upstream_port) in zip(ports, upstreams, strict=True)]
    # the ports the APK is pointed at: the proxies' when given, else the suite's own
    args.netem_ports = list(ports) if ports[0] is not None else [p for p in map(_url_port, (args.auth_url, args.firestore_url)) if p]
    return args


def main(argv: list[str] | None = None) -> int:
    args = parse_args(sys.argv[1:] if argv is None else argv)
    adb = Adb(subprocess_runner(args.adb, args.serial))
    try:
        if args.phone:
            result = measure_phone(adb, args.package, args.sets, args.runs, time.sleep, time.monotonic)
        else:
            emulators = Emulators(args.auth_url, args.firestore_url, args.project)
            apks = ({"base": args.base_apk} if args.base_apk else {}) | {"head": args.apk}
            tc = tc_runner(args.tc_command) if args.tc_command else None
            delay = Delay(args.delay_ms, args.sequential_reads, args.proxies, tc=tc, netem_ports=args.netem_ports)
            result = run_sets(adb, emulators, apks, args.package, args.sets, args.runs, time.sleep, time.monotonic, delay=delay)
    except MeasureError as error:
        print("startup_measure: " + str(error), file=sys.stderr)
        return 1
    if args.wifi_off:
        result["note"] = WIFI_OFF_NOTE
    for dropped in result["dropped"]:
        print(f"startup_measure: {dropped['set']} dropped: {dropped['reason']}", file=sys.stderr)
    for path, text in ((args.table, markdown_table(result)),):
        if path:
            with open(path, "w") as handle:
                handle.write(text)
    text = json.dumps(result, indent=2) + "\n"
    if args.out:
        with open(args.out, "w") as handle:
            handle.write(text)
        # The log carries the table too: an agent session cannot read the job summary or the artifact. Without --out, stdout is the JSON.
        print(f"{TABLE_BEGIN}\n{markdown_table(result)}{TABLE_END}", flush=True)
    else:
        sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
