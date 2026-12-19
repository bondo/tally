#!/usr/bin/env python3
"""Cold-start measurement, part 3a (M2-43, #713; docs/milestones/M2.md section 6): seed a household owner, parse and summarize.

Seeds the slow path (self-heal plus the owner's marker list) through the Auth and Firestore emulator REST APIs (project demo-tally):
a verified-email user, the users doc's name, a Live household, the owner's member doc and one leftover removed marker. Also the pure
parts of a run: TotalTime and `Fully drawn` parsing, and the summary (the first run is the warm-up and is discarded; median, min and
max of the others, a failed run counted never dropped). Part 3b (M2-43.3) adds adb, the sign-in,
the owner-path check, set P and the CLI; M2-43.1 (3c) adds set O, base and head and the table. Python standard library only.

Part 3c (M2-43.1) adds the sets P (online) and O (airplane mode), base and head alternating run by run on one emulator, and the markdown
table. Part 3c-2 (M2-43.4) adds set P-RTT: a fixed delay on the suite traffic by `adb emu network delay`, checked each time that it reached
the traffic (delay_took_effect). If it did not, P-RTT is dropped with the reason (`dropped` in the JSON, a line under the table), never
kept. M2-43.5 adds the delaying proxy as the second way, M2-43.6 phone mode, M2-43.2 the netem fallback.

Usage: scripts/startup_measure.py --apk head.apk [--base-apk base.apk] [--sets P,O,P-RTT] [--out figures.json] [--table table.md] [--runs 10]
"""

import argparse
import contextlib
import json
import re
import secrets
import subprocess
import sys
import time
import urllib.error
import urllib.request

PACKAGE = "dk.bjarkebjarke.tally"
ACTIVITY = ".MainActivity"
HOME_TAG = "home"
EMAIL_BUTTON_TAG = "signin_email_button"
EMAIL_FIELD_TAG = "email_signin_email"
PASSWORD_FIELD_TAG = "email_signin_password"
SIGN_IN_TAG = "email_signin_button"
FULLY_DRAWN_WAIT_S = 30
MARKER_WAIT_S = 30
SCREEN_WAIT_S = 30
PRTT = "P-RTT"
SETS = ("P", "O", PRTT)
DEFAULT_DELAY_MS = 100


class MeasureError(Exception):
    """Something the measurement cannot go on without: reported, never swallowed."""


class SetFailed(MeasureError):
    """The set did not take the owner path, so its figures would be plausible but wrong (R1-01, R2-01 of PR 714)."""


class DelayUnavailable(MeasureError):
    """A way of delaying the suite traffic that cannot be set up: the next way is tried."""


class Seed:
    def __init__(self, uid, email, password, household_id, marker_uid):
        self.uid = uid
        self.email = email
        self.password = password
        self.household_id = household_id
        self.marker_uid = marker_uid


def _str(value):
    return {"stringValue": value}


class Emulators:
    """The Auth and Firestore emulator REST APIs. The Firestore emulator treats `Authorization: Bearer owner` as an admin, past the rules."""

    def __init__(self, auth_url, firestore_url, project, admin_token="owner"):
        self.auth_url = auth_url.rstrip("/")
        self.firestore_url = firestore_url.rstrip("/")
        self.project = project
        self.admin_token = admin_token

    def _call(self, method, url, body=None, admin=True, ok=(200,)):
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

    def _doc_url(self, path):
        return f"{self.firestore_url}/v1/projects/{self.project}/databases/(default)/documents/{path}"

    def _put(self, path, fields):
        self._call("PATCH", self._doc_url(path), {"fields": fields})

    def seed_marker(self, seed):
        """One leftover removed marker for a uid that is not a member and has no lists: the owner's marker work deletes it."""
        stamp = {"timestampValue": "2026-01-01T00:00:00Z"}
        self._put(f"households/{seed.household_id}/removed/{seed.marker_uid}", {"removedAt": stamp})

    def marker_exists(self, seed):
        status, _ = self._call("GET", self._doc_url(f"households/{seed.household_id}/removed/{seed.marker_uid}"), ok=(200, 404))
        return status == 200

    def seed_owner(self):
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

    def __init__(self, runner):
        self.runner = runner

    def run(self, *args):
        return self.runner(list(args))

    def shell(self, *args):
        return self.run("shell", *args)


def subprocess_runner(adb="adb", serial=None):
    prefix = [adb] + (["-s", serial] if serial else [])

    def run(args):
        try:
            done = subprocess.run(prefix + args, capture_output=True, text=True, timeout=180, check=False)
        except (OSError, subprocess.TimeoutExpired) as error:
            return 255, str(error)
        return done.returncode, done.stdout + done.stderr

    return run


def parse_total_time(output):
    match = re.search(r"TotalTime:\s*(\d+)", output)
    return int(match.group(1)) if match else None


def parse_fully_drawn(log, package=PACKAGE):
    """The `Fully drawn pkg/.Activity: +1m2s3ms` line of ActivityTaskManager, in whole milliseconds; None when there is none."""
    pattern = rf"Fully drawn {re.escape(package)}/\S+: \+(?:(\d+)m(?!s))?(?:(\d+)s)?(?:(\d+)ms)?"
    match = re.search(pattern, log)
    if not match or not any(match.groups()):
        return None
    minutes, seconds, millis = (int(g or 0) for g in match.groups())
    return (minutes * 60 + seconds) * 1000 + millis


def input_text_arg(text):
    """`adb shell input text` takes %s for a space and the shell would eat these characters."""
    return re.sub(r"([&|;<>()$`\\\"'*?!#~^{}\[\]])", r"\\\1", text.replace(" ", "%s"))


def dump_screen(adb):
    """The uiautomator hierarchy as text, or None when the dump failed (a transition can fail it): a failed dump says nothing."""
    rc, xml = adb.run("exec-out", "uiautomator", "dump", "/dev/tty")
    return xml if rc == 0 and "<hierarchy" in xml else None


def find_node(adb, tag):
    """The centre of the node whose resource id is `tag` (M2-42 sets testTagsAsResourceId), or None (absent, or the dump failed)."""
    xml = dump_screen(adb)
    return None if xml is None else find_in(xml, tag)


def find_in(xml, tag):
    for match in re.finditer(r'<node\b[^>]*>', xml):
        attrs = dict(re.findall(r'([\w-]+)="([^"]*)"', match.group(0)))
        rid = attrs.get("resource-id", "")
        bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", attrs.get("bounds", ""))
        if (rid == tag or rid.endswith("/" + tag)) and bounds:
            x1, y1, x2, y2 = (int(g) for g in bounds.groups())
            return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def wait_for(adb, tag, sleep, clock, seconds=SCREEN_WAIT_S):
    deadline = clock() + seconds
    while True:
        found = find_node(adb, tag)
        if found:
            return found
        if clock() >= deadline:
            raise MeasureError(f"no node tagged {tag!r} within {seconds} s")
        sleep(1)


def _tap_and_type(adb, tag, text, sleep, clock):
    x, y = wait_for(adb, tag, sleep, clock)
    adb.shell("input", "tap", str(x), str(y))
    if text is not None:
        adb.shell("input", "text", input_text_arg(text))


def sign_in(adb, seed, package, sleep, clock):
    """Once, through the real email sign-in screen (M2-42's route); the session stays in the app's data for every later run."""
    adb.shell("am", "start", "-n", f"{package}/{ACTIVITY}")
    _tap_and_type(adb, EMAIL_BUTTON_TAG, None, sleep, clock)
    _tap_and_type(adb, EMAIL_FIELD_TAG, seed.email, sleep, clock)
    _tap_and_type(adb, PASSWORD_FIELD_TAG, seed.password, sleep, clock)
    _tap_and_type(adb, SIGN_IN_TAG, None, sleep, clock)
    deadline = clock() + SCREEN_WAIT_S
    while True:
        xml = dump_screen(adb)  # signed in only on a dump that worked and no longer shows the button, never on a failed dump
        if xml is not None and find_in(xml, SIGN_IN_TAG) is None:
            return
        if clock() >= deadline:
            raise MeasureError(f"still on the email sign-in screen {SCREEN_WAIT_S} s after the sign-in tap (rejected credentials?)")
        sleep(1)


def run_once(adb, package, sleep, clock):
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


def _stats(values):
    ordered = sorted(values)
    n = len(ordered)
    median = ordered[n // 2] if n % 2 else (ordered[n // 2 - 1] + ordered[n // 2]) // 2  # whole numbers only
    return {"median": median, "min": ordered[0], "max": ordered[-1]}


def summarize(runs):
    """Median, min and max of every run after the first (the warm-up). A failed run is counted, never dropped."""
    rest = runs[1:]
    good = [r for r in rest if r["ok"]]
    return {
        "counted_runs": len(good),
        "failed_runs": len(rest) - len(good),
        "total_time_ms": _stats([r["total_time_ms"] for r in good]) if good else None,
        "fully_drawn_ms": _stats([r["fully_drawn_ms"] for r in good]) if good else None,
    }


def check_owner_path(adb, emulators, seed, sleep, clock, check_marker=True):
    """After the warm-up run: the home's tag is on screen, and the seeded marker is gone within 30 s (the owner's marker work ran;
    not checked offline, where nothing can reach the suite)."""
    try:
        wait_for(adb, HOME_TAG, sleep, clock, seconds=10)
    except MeasureError as error:
        raise SetFailed("the run did not take the owner path: the home's tag is not on screen") from error
    if not check_marker:
        return
    deadline = clock() + MARKER_WAIT_S
    while emulators.marker_exists(seed):
        if clock() >= deadline:
            raise SetFailed(f"the run did not take the owner path: the seeded marker is still there {MARKER_WAIT_S} s after the warm-up run")
        sleep(1)


def _install(adb, apk):
    rc, out = adb.run("install", "-r", "-g", apk)
    if rc != 0:
        raise MeasureError("adb install failed: " + out.strip()[:200])


def _prepare(adb, emulators, apk, package, sleep, clock):
    """A clean install, the seed, one sign-in, and the sign-in's own marker work finished; returns the seed with the app stopped."""
    adb.run("uninstall", package)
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


def _warm_up(adb, emulators, seed, package, sleep, clock, online):
    """The first run of an APK: its marker re-seeded first (online), then the owner-path check. Offline nothing can delete the marker."""
    if online:
        emulators.seed_marker(seed)
    result = run_once(adb, package, sleep, clock)
    check_owner_path(adb, emulators, seed, sleep, clock, check_marker=online)
    return result


def measure_set(adb, emulators, apk, package, name, runs, sleep, clock):
    """One set: a clean install, the seed, one sign-in, the marker re-seeded, then `runs` runs with the owner-path check after the first."""
    seed = _prepare(adb, emulators, apk, package, sleep, clock)
    results = []
    for index in range(runs):
        results.append(_warm_up(adb, emulators, seed, package, sleep, clock, True) if index == 0 else run_once(adb, package, sleep, clock))
    return {"set": name, "apk": apk, "runs": results, "summary": summarize(results)}


def _entry(apk, results):
    return {"apk": apk, "runs": results, "summary": summarize(results)}


@contextlib.contextmanager
def airplane_mode(adb):
    """Offline for the runs; always back online, also when the set fails."""
    try:
        rc, out = adb.shell("cmd", "connectivity", "airplane-mode", "enable")
        if rc != 0:  # the runs would be online starts under the name of the offline set
            raise SetFailed("the airplane-mode command was refused, so the offline set cannot run: " + out.strip()[:200])
        yield
    finally:
        adb.shell("cmd", "connectivity", "airplane-mode", "disable")


def measure_pair(adb, emulators, apks, package, name, runs, sleep, clock, offline=False):
    """One set for one or two APKs (label -> path, base first): the runs alternate base, head, base, head on the same device, so
    device drift hits both alike. Each APK's first run is its warm-up with its own owner-path check (a faster path must fail the set)."""
    labels = list(apks)
    seed = _prepare(adb, emulators, apks[labels[0]], package, sleep, clock)
    results = {label: [] for label in labels}
    with airplane_mode(adb) if offline else contextlib.nullcontext():
        for index in range(runs):
            for label in labels:
                if not (index == 0 and label == labels[0]):  # the first APK is still installed from the prepare
                    _install(adb, apks[label])
                try:
                    if index == 0:
                        results[label].append(_warm_up(adb, emulators, seed, package, sleep, clock, not offline))
                    else:
                        results[label].append(run_once(adb, package, sleep, clock))
                except SetFailed as error:
                    raise SetFailed(f"{label} APK: {error}") from error
    return {"set": name, "apks": {label: _entry(apks[label], results[label]) for label in labels}}


@contextlib.contextmanager
def emu_delay(adb, delay_ms):
    """`adb emu network delay <ms>` for the body, reset to none after it, also when the body fails or the command did not take."""
    try:
        rc, out = adb.run("emu", "network", "delay", str(delay_ms))
        if rc != 0 or "KO" in out:  # the emulator console answers KO with exit code 0
            raise DelayUnavailable("adb emu network delay refused: " + out.strip()[:200])
        yield
    finally:
        adb.run("emu", "network", "delay", "none")


class Delay:
    """What P-RTT needs: the delay (ms) and the sequential reads it must show in Fully drawn (a lower bound on the growth)."""

    def __init__(self, ms, reads=1):
        self.ms = ms
        self.reads = reads


def delay_took_effect(online, delayed, delay_ms, reads):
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


def measure_prtt(adb, emulators, apks, package, runs, sleep, clock, delay, online):
    """P-RTT with `adb emu network delay`: (entry, None), or (None, the reason it did not delay the traffic). A set that fails
    (SetFailed) is not a delay that failed: it propagates, after the delay is put back. M2-43.5 adds the delaying proxy as a second way."""
    try:
        with emu_delay(adb, delay.ms):
            entry = measure_pair(adb, emulators, apks, package, PRTT, runs, sleep, clock)
    except DelayUnavailable as error:
        return None, f"emu: {error}"
    ok, why = delay_took_effect(online, entry, delay.ms, delay.reads)
    if ok:
        return dict(entry, delay_method="emu", delay_ms=delay.ms), None
    return None, f"emu: the delay did not reach the traffic ({why})"


def run_sets(adb, emulators, apks, package, sets, runs, sleep, clock, delay=None):
    """The sets in order: P (online) and O (offline); P-RTT last, whatever its place in the list, as it is checked against P."""
    if PRTT in sets and "P" not in sets:
        raise MeasureError("P-RTT needs set P in the same run: its delay check compares with P")
    if PRTT in sets and delay is None:
        raise MeasureError("P-RTT needs a delay")
    entries = [measure_pair(adb, emulators, apks, package, name, runs, sleep, clock, offline=name == "O") for name in sets if name != PRTT]
    dropped = []
    if PRTT in sets:
        online = next(entry for entry in entries if entry["set"] == "P")
        entry, reason = measure_prtt(adb, emulators, apks, package, runs, sleep, clock, delay, online)
        if entry:
            entries.append(entry)
        else:
            dropped.append({"set": PRTT, "reason": reason})
    return {"sets": entries, "dropped": dropped}


def _cells(stats):
    return [str(stats[k]) if stats else "n/a" for k in ("median", "min", "max")]


def markdown_table(result):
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
    return "\n".join(lines + (["", *dropped] if dropped else [])) + "\n"


def parse_args(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--apk", required=True, help="the head benchmark APK (M2-42)")
    parser.add_argument("--base-apk", default=None, help="the merge base's APK: base and head runs then alternate")
    parser.add_argument("--sets", default="P", help="comma list of P (online), O (offline) and P-RTT (online with a delay; needs P)")
    parser.add_argument("--delay-ms", type=int, default=DEFAULT_DELAY_MS, help="P-RTT's delay on the suite traffic, positive")
    parser.add_argument("--sequential-reads", type=int, default=1, help="P-RTT: the round trips the delay must show in Fully drawn, positive")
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
    return args


def main(argv=None):
    args = parse_args(sys.argv[1:] if argv is None else argv)
    adb = Adb(subprocess_runner(args.adb, args.serial))
    try:
        emulators = Emulators(args.auth_url, args.firestore_url, args.project)
        apks = ({"base": args.base_apk} if args.base_apk else {}) | {"head": args.apk}
        delay = Delay(args.delay_ms, args.sequential_reads)
        result = run_sets(adb, emulators, apks, args.package, args.sets, args.runs, time.sleep, time.monotonic, delay=delay)
    except MeasureError as error:
        print("startup_measure: " + str(error), file=sys.stderr)
        return 1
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
    else:
        sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
