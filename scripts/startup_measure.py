#!/usr/bin/env python3
"""Cold-start measurement, part 3a (M2-43, #713; docs/milestones/M2.md section 6): seed a household owner, parse and summarize.

Seeds the slow path (self-heal plus the owner's marker list) through the Auth and Firestore emulator REST APIs (project demo-tally):
a verified-email user, the users doc's name, a Live household, the owner's member doc and one leftover removed marker. Also the pure
parts of a run: TotalTime and `Fully drawn` parsing, and the summary (the first run is the warm-up and is discarded; median, min and
max of the others, a failed run counted never dropped). Part 3b (M2-43.3) adds adb, the sign-in,
the owner-path check, set P and the CLI; M2-43.1 (3c) adds the other sets, base and head, the table and phone mode. Python standard library only.

Usage: scripts/startup_measure.py --apk app/build/outputs/apk/benchmark/app-benchmark.apk [--out figures.json] [--runs 10] [--serial S]
"""

import argparse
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


class MeasureError(Exception):
    """Something the measurement cannot go on without: reported, never swallowed."""


class SetFailed(MeasureError):
    """The set did not take the owner path, so its figures would be plausible but wrong (R1-01, R2-01 of PR 714)."""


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


def check_owner_path(adb, emulators, seed, sleep, clock):
    """After the warm-up run: the home's tag is on screen, and the seeded marker is gone within 30 s (the owner's marker work ran)."""
    try:
        wait_for(adb, HOME_TAG, sleep, clock, seconds=10)
    except MeasureError as error:
        raise SetFailed("the run did not take the owner path: the home's tag is not on screen") from error
    deadline = clock() + MARKER_WAIT_S
    while emulators.marker_exists(seed):
        if clock() >= deadline:
            raise SetFailed(f"the run did not take the owner path: the seeded marker is still there {MARKER_WAIT_S} s after the warm-up run")
        sleep(1)


def measure_set(adb, emulators, apk, package, name, runs, sleep, clock):
    """One set: a clean install, the seed, one sign-in, the marker re-seeded, then `runs` runs with the owner-path check after the first."""
    adb.run("uninstall", package)
    rc, out = adb.run("install", "-r", "-g", apk)
    if rc != 0:
        raise MeasureError("adb install failed: " + out.strip()[:200])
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
    emulators.seed_marker(seed)  # before each set: its warm-up run must delete it again
    results = []
    for index in range(runs):
        results.append(run_once(adb, package, sleep, clock))
        if index == 0:
            check_owner_path(adb, emulators, seed, sleep, clock)
    return {"set": name, "apk": apk, "runs": results, "summary": summarize(results)}


def parse_args(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--apk", required=True, help="the benchmark APK (M2-42)")
    parser.add_argument("--package", default=PACKAGE)
    parser.add_argument("--runs", type=int, default=10, help="runs per set, the first discarded (at least 2)")
    parser.add_argument("--project", default="demo-tally")
    parser.add_argument("--auth-url", default="http://127.0.0.1:9099")
    parser.add_argument("--firestore-url", default="http://127.0.0.1:8080")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", default=None)
    parser.add_argument("--out", default=None, help="write the JSON here (default: stdout)")
    args = parser.parse_args(argv)
    if args.runs < 2:
        parser.error("--runs must be at least 2 (the first run is discarded)")
    return args


def main(argv=None):
    args = parse_args(sys.argv[1:] if argv is None else argv)
    adb = Adb(subprocess_runner(args.adb, args.serial))
    emulators = Emulators(args.auth_url, args.firestore_url, args.project)
    try:
        result = measure_set(adb, emulators, args.apk, args.package, "P", args.runs, time.sleep, time.monotonic)
    except MeasureError as error:
        print("startup_measure: " + str(error), file=sys.stderr)
        return 1
    text = json.dumps(result, indent=2) + "\n"
    if args.out:
        with open(args.out, "w") as handle:
            handle.write(text)
    else:
        sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
