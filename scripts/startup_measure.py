#!/usr/bin/env python3
"""Cold-start measurement, part 3a (M2-43, #713; docs/milestones/M2.md section 6): seed a household owner, parse and summarize.

Seeds the slow path (self-heal plus the owner's marker list) through the Auth and Firestore emulator REST APIs (project demo-tally):
a verified-email user, the users doc's name, a Live household, the owner's member doc and one leftover removed marker. Also the pure
parts of a run: TotalTime and `Fully drawn` parsing, and the summary (the first run is the warm-up and is discarded; median, min and
max of the others, a failed run counted never dropped). Part 3b (M2-43.3) adds adb, the sign-in, the owner-path check, set P and the
CLI; M2-43.1 (3c) the other sets, base and head, the table and phone mode. Python standard library only.
"""

import json
import re
import secrets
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
