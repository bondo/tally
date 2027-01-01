"""Tests for scripts/startup_measure.py, parts 3a and 3b (M2-43, M2-43.3, #713): seeding, parsing, summary, sign-in, run loop, set P.

Run: python3 -I scripts/test_startup_measure.py

No device and no Firebase: a fake adb (a callable over the argument list) and a fake emulator suite
(a real HTTP server on loopback that speaks the few Auth and Firestore REST calls the script makes).
"""

import http.client
import io
import json
import os
import stat
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from collections.abc import Callable, Iterable
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from types import SimpleNamespace
from typing import Any
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import startup_measure as sm  # noqa: E402  # justified: must follow the sys.path insert above

PKG = "dk.bjarkebjarke.tally"
# `dumpsys activity activities` as far as it is read before an uninstall: its title, and the entry of the launcher's one activity.
ACTIVITIES_TITLE = "ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)\n"
LAUNCHER_ENTRY = "  * Hist  #0: ActivityRecord{154566a u0 com.android.launcher3/.uioverrides.QuickstepLauncher t7}\n"
APP_ENTRY = f"  * Hist  #0: ActivityRecord{{f09ef35 u0 {PKG}/.MainActivity t51 f}}\n"


class FakeSuite:
    """Auth and Firestore emulator REST, in memory: the calls seeding and the marker check make, and the headers they must send."""

    def __init__(self) -> None:
        self.users: dict[str, dict[str, Any]] = {}
        self.docs: dict[str, Any] = {}
        self.requests: list[tuple[str, str, str | None, Any]] = []
        suite = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, format: str, *args: object) -> None:
                pass

            def _body(self) -> Any:
                n = int(self.headers.get("Content-Length") or 0)
                return json.loads(self.rfile.read(n) or b"{}")

            def _send(self, code: int, obj: object) -> None:
                data = json.dumps(obj).encode()
                self.send_response(code)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def _handle(self, method: str) -> None:
                body = self._body() if method in ("POST", "PATCH") else {}
                suite.requests.append((method, self.path, self.headers.get("Authorization"), body))
                path = self.path.split("?")[0]
                if path.endswith("/accounts:signUp"):
                    uid = f"uid{len(suite.users) + 1}"
                    suite.users[uid] = {"email": body["email"], "password": body["password"], "emailVerified": False}
                    return self._send(200, {"localId": uid, "idToken": "tok"})
                if path.endswith("/accounts:update"):
                    if self.headers.get("Authorization") != "Bearer owner":
                        return self._send(403, {"error": "no admin"})
                    suite.users[body["localId"]]["emailVerified"] = body["emailVerified"]
                    return self._send(200, {"localId": body["localId"]})
                _, sep, name = path.partition("/documents/")
                if sep and name:
                    if self.headers.get("Authorization") != "Bearer owner":
                        return self._send(403, {"error": "rules"})
                    if method == "PATCH":
                        suite.docs[name] = body["fields"]
                        return self._send(200, {"name": name})
                    if method == "GET":
                        return self._send(200, {"name": name}) if name in suite.docs else self._send(404, {"error": "none"})
                    if method == "DELETE":
                        suite.docs.pop(name, None)
                        return self._send(200, {})
                self._send(404, {"error": path})

            def do_POST(self) -> None:
                self._handle("POST")

            def do_PATCH(self) -> None:
                self._handle("PATCH")

            def do_GET(self) -> None:
                self._handle("GET")

            def do_DELETE(self) -> None:
                self._handle("DELETE")

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.url = f"http://127.0.0.1:{self.server.server_address[1]}"
        threading.Thread(target=self.server.serve_forever, kwargs={"poll_interval": 0.01}, daemon=True).start()  # close() waits one poll

    def close(self) -> None:
        self.server.shutdown()
        self.server.server_close()


# trace: M2-195
class FakeSuiteClose(unittest.TestCase):
    """M2-195: every test that uses the fake suite stops it, so stopping it must not wait for a slow poll."""

    def test_closing_the_fake_suite_does_not_wait_half_a_second(self) -> None:
        waits = []
        for _ in range(3):
            suite = FakeSuite()
            conn = http.client.HTTPConnection(*suite.server.server_address)
            conn.request("GET", "/nothing")
            conn.getresponse().read()  # the server is inside its serve loop now
            conn.close()
            started = time.monotonic()
            suite.close()
            waits.append(time.monotonic() - started)
        self.assertLess(min(waits), 0.25, waits)  # serve_forever's default poll is 0.5 s


def node(tag: str, x: int, text: str = "", focused: bool = False) -> str:
    return f'<node text="{text}" resource-id="{tag}" focused="{str(focused).lower()}" bounds="[{x},100][{x + 50},200]" />'


def input_method(asked: bool, visible: bool | None = None) -> str:
    """The lines of `dumpsys input_method` that are read: the service's "a show was asked for" and the keyboard's own "my window is
    visible" (the same as `asked` unless given)."""
    window = asked if visible is None else visible
    service = f"  mShowRequested={str(asked).lower()} mShowExplicitlyRequested=false\n  mInputShown={str(asked).lower()}\n"
    return f"{service}  mWindowCreated=true\n  mDecorViewVisible={str(window).lower()} mWindowVisible={str(window).lower()}\n"


class FakeDevice:
    """adb over a list of arguments: a screen machine for sign-in and the start commands. `on_start` runs for every `am start`."""

    def __init__(
        self,
        suite: FakeSuite | None = None,
        drawn: list[tuple[int, int]] | None = None,
        owner_path: bool = True,
        fully_drawn_missing_at: Iterable[int] = (),
        typed_ok: bool = True,
        signin_deletes_marker: bool = True,
        cold_start_deletes: bool = True,
    ) -> None:
        self.calls: list[list[str]] = []
        self.screen = "welcome"
        self.fields: dict[str | None, str] = {}
        self.focus: str | None = None
        self.suite = suite
        self.starts = 0
        self.drawn = drawn or [(500 + i, 800 + i) for i in range(10)]
        self.owner_path = owner_path
        self.missing = set(fully_drawn_missing_at)
        self.typed_ok = typed_ok
        self.log = ""
        self.signed_in = False
        self.signin_deletes_marker = signin_deletes_marker
        self.cold_start_deletes = cold_start_deletes
        self.fail_next_dump = False
        self.fail_dump_after_tap = False
        self.refused = False

    TAGS = {"signin_email_button": 10, "email_signin_email": 210, "email_signin_password": 410, "email_signin_button": 610, "home": 810}

    def __call__(self, args: list[str]) -> tuple[int, str]:
        self.calls.append(list(args))
        joined = " ".join(args)
        if "uiautomator dump" in joined:
            if self.fail_next_dump:
                self.fail_next_dump = False
                return 1, "ERROR: null root node returned by UiTestAutomationBridge."
            tags = {"welcome": ["signin_email_button"], "email": ["email_signin_email", "email_signin_password", "email_signin_button"]}
            xml = "".join(node(t, self.TAGS[t], self.shown(t), self.has_focus(t)) for t in tags.get(self.screen, []))
            xml = node("home", 810) if self.screen == "home" and self.owner_path else xml
            xml += node("", 900, "Wrong email or password") if self.refused and self.screen == "email" else ""
            return 0, f"<?xml version='1.0'?><hierarchy>{xml}</hierarchy>\nUI hierchary dumped to: /dev/tty"
        if "input tap" in joined:
            x = int(args[-2])
            tag = next((t for t, left in self.TAGS.items() if left < x < left + 50), None)
            if tag == "signin_email_button" and self.screen == "welcome":
                self.screen = "email"
            elif tag in ("email_signin_email", "email_signin_password"):
                self.focus = tag
            elif tag == "email_signin_button" and self.screen == "email" and self.suite and self.typed_ok and self.known_email():
                self.screen, self.signed_in = "home", True
                if self.signin_deletes_marker and self.owner_path:
                    self.drop_markers()
            if tag == "email_signin_button":
                self.refused = not self.signed_in
                self.fail_next_dump = self.fail_dump_after_tap
            return 0, ""
        if "dumpsys input_method" in joined:
            return 0, input_method(self.keyboard_shown())
        if "dumpsys activity activities" in joined:
            return 0, ACTIVITIES_TITLE + LAUNCHER_ENTRY
        if "input text" in joined:
            self.fields[self.focus] = args[-1]
            return 0, ""
        if "am start" in joined and "-W" not in args:
            return 0, ""
        if "am start" in joined:
            self.starts += 1
            self.log = ""
            if self.screen == "home" and self.owner_path and self.cold_start_deletes and self.suite is not None:
                self.suite.docs = {k: v for k, v in self.suite.docs.items() if "/removed/" not in k}
            run = self.starts - 1
            total, drawn = self.drawn[min(run, len(self.drawn) - 1)] if self.drawn else (0, 0)
            if run not in self.missing and self.signed_in:
                self.log = f"12-01 10:00:00.000 1 1 I ActivityTaskManager: Fully drawn {PKG}/.MainActivity: +{drawn // 1000}s{drawn % 1000}ms\n"
            return 0, f"Status: ok\nTotalTime: {total}\nWaitTime: {total + 5}\n"
        if "logcat -d" in joined:
            return 0, self.log
        return 0, ""

    def has_focus(self, tag: str) -> bool:
        return tag == self.focus

    def keyboard_shown(self) -> bool:
        return self.focus is not None

    def shown(self, tag: str) -> str:
        """What a dump gives as a node's text: a password field shows one mask character per typed character."""
        value = self.fields.get(tag, "")
        return "\u2022" * len(value) if tag == "email_signin_password" else value

    def drop_markers(self) -> None:
        if self.suite is not None:
            self.suite.docs = {k: v for k, v in self.suite.docs.items() if "/removed/" not in k}

    def known_email(self) -> bool:
        assert self.suite is not None
        return self.fields.get("email_signin_email") in {u["email"] for u in self.suite.users.values()}

    def has(self, text: str) -> bool:
        return any(text in " ".join(c) for c in self.calls)


class Clock:
    def __init__(self) -> None:
        self.now = 0.0

    def time(self) -> float:
        return self.now

    def sleep(self, s: float) -> None:
        self.now += s


class Parse(unittest.TestCase):
    def test_total_time(self) -> None:
        self.assertEqual(sm.parse_total_time("Status: ok\nTotalTime: 1234\nWaitTime: 1300\n"), 1234)

    def test_total_time_missing(self) -> None:
        self.assertIsNone(sm.parse_total_time("Error: Activity not started"))

    def test_fully_drawn_forms(self) -> None:
        line = f"I ActivityTaskManager: Fully drawn {PKG}/.MainActivity: "
        self.assertEqual(sm.parse_fully_drawn(line + "+1s234ms"), 1234)
        self.assertEqual(sm.parse_fully_drawn(line + "+987ms"), 987)
        self.assertEqual(sm.parse_fully_drawn(line + "+2s0ms"), 2000)
        self.assertEqual(sm.parse_fully_drawn(line + "+1m2s3ms"), 62003)

    def test_fully_drawn_ignores_other_packages_and_lines(self) -> None:
        self.assertIsNone(sm.parse_fully_drawn("I ActivityTaskManager: Fully drawn other.app/.Main: +1s0ms"))
        self.assertIsNone(sm.parse_fully_drawn(f"I ActivityTaskManager: Displayed {PKG}/.MainActivity: +1s0ms"))
        self.assertIsNone(sm.parse_fully_drawn(""))


class Summary(unittest.TestCase):
    def test_median_min_max_of_the_runs_after_the_first(self) -> None:
        runs = [{"ok": True, "total_time_ms": t, "fully_drawn_ms": t * 2} for t in (9999, 5, 1, 3, 2, 4, 6, 7, 8, 9)]
        s = sm.summarize(runs)
        self.assertEqual(s["total_time_ms"], {"median": 5, "min": 1, "max": 9})
        self.assertEqual(s["fully_drawn_ms"], {"median": 10, "min": 2, "max": 18})
        self.assertEqual(s["counted_runs"], 9)
        self.assertEqual(s["failed_runs"], 0)

    def test_median_of_an_even_count_is_whole_numbers(self) -> None:
        runs = [{"ok": True, "total_time_ms": t, "fully_drawn_ms": t} for t in (0, 1, 2, 4, 8)]
        self.assertEqual(sm.summarize(runs)["total_time_ms"]["median"], 3)

    def test_a_failed_run_is_counted_never_dropped(self) -> None:
        runs: list[sm.Figures] = [
            {"ok": True, "total_time_ms": 1, "fully_drawn_ms": 1},
            {"ok": False, "error": "no Fully drawn"},
            {"ok": True, "total_time_ms": 3, "fully_drawn_ms": 3},
        ]
        s = sm.summarize(runs)
        self.assertEqual(s["failed_runs"], 1)
        self.assertEqual(s["counted_runs"], 1)

    def test_a_failed_first_run_is_not_a_failure_of_the_figures_but_is_still_listed(self) -> None:
        runs: list[sm.Figures] = [{"ok": False, "error": "x"}, {"ok": True, "total_time_ms": 1, "fully_drawn_ms": 1}]
        s = sm.summarize(runs)
        self.assertEqual(s["failed_runs"], 0)
        self.assertEqual(runs[0]["ok"], False)

    def test_no_good_run_gives_no_figures(self) -> None:
        s = sm.summarize([{"ok": True, "total_time_ms": 1, "fully_drawn_ms": 1}, {"ok": False, "error": "x"}])
        self.assertIsNone(s["total_time_ms"])
        self.assertEqual(s["failed_runs"], 1)


class Seeding(unittest.TestCase):
    def setUp(self) -> None:
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")

    def test_owner_is_seeded_with_everything_the_slow_path_needs(self) -> None:
        seed = self.emu.seed_owner()
        user = self.suite.users[seed.uid]
        self.assertTrue(user["emailVerified"])
        self.assertEqual(user["password"], seed.password)
        docs = self.suite.docs
        self.assertEqual(docs[f"users/{seed.uid}"]["householdId"], {"stringValue": seed.household_id})
        self.assertIn("name", docs[f"users/{seed.uid}"])
        household = docs[f"households/{seed.household_id}"]
        self.assertEqual(household["ownerUid"], {"stringValue": seed.uid})
        self.assertEqual(household["deleted"], {"booleanValue": False})
        self.assertIn("name", household)
        self.assertEqual(docs[f"households/{seed.household_id}/members/{seed.uid}"]["role"], {"stringValue": "owner"})

    def test_marker_is_for_a_uid_that_is_not_a_member(self) -> None:
        seed = self.emu.seed_owner()
        self.assertNotEqual(seed.marker_uid, seed.uid)
        self.assertIn(f"households/{seed.household_id}/removed/{seed.marker_uid}", self.suite.docs)
        self.assertNotIn(f"households/{seed.household_id}/members/{seed.marker_uid}", self.suite.docs)

    def test_admin_calls_carry_the_owner_bearer(self) -> None:
        self.emu.seed_owner()
        self.assertTrue(all(auth == "Bearer owner" for method, path, auth, body in self.suite.requests if "signUp" not in path))

    def test_marker_check_and_reseed(self) -> None:
        seed = self.emu.seed_owner()
        self.assertTrue(self.emu.marker_exists(seed))
        self.suite.docs.clear()
        self.assertFalse(self.emu.marker_exists(seed))
        self.emu.seed_marker(seed)
        self.assertTrue(self.emu.marker_exists(seed))

    def test_a_refused_call_fails_loudly(self) -> None:
        emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally", admin_token="wrong")
        with self.assertRaises(sm.MeasureError):
            emu.seed_owner()

    def test_an_unreachable_suite_fails_loudly(self) -> None:
        emu = sm.Emulators("http://127.0.0.1:1", "http://127.0.0.1:1", "demo-tally")
        with self.assertRaises(sm.MeasureError):
            emu.seed_owner()


class SignIn(unittest.TestCase):
    def setUp(self) -> None:
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")
        self.seed = self.emu.seed_owner()
        self.clock = Clock()

    def test_signs_in_through_the_real_screens(self) -> None:
        device = FakeDevice(self.suite)
        sm.sign_in(sm.Adb(device), self.seed, PKG, self.clock.sleep, self.clock.time)
        self.assertTrue(device.signed_in)
        self.assertEqual(device.fields["email_signin_email"], self.seed.email)
        self.assertEqual(device.fields["email_signin_password"], self.seed.password)

    def test_a_screen_that_never_shows_the_sign_in_button_fails(self) -> None:
        device = FakeDevice(self.suite)
        device.screen = "blank"
        with self.assertRaises(sm.MeasureError):
            sm.sign_in(sm.Adb(device), self.seed, PKG, self.clock.sleep, self.clock.time)

    def test_a_rejected_sign_in_fails(self) -> None:
        device = FakeDevice(self.suite, typed_ok=False)
        with self.assertRaises(sm.MeasureError):
            sm.sign_in(sm.Adb(device), self.seed, PKG, self.clock.sleep, self.clock.time)

    def test_a_failed_dump_after_the_tap_is_not_read_as_signed_in(self) -> None:
        device = FakeDevice(self.suite, typed_ok=False)
        device.fail_dump_after_tap = True
        with self.assertRaises(sm.MeasureError):
            sm.sign_in(sm.Adb(device), self.seed, PKG, self.clock.sleep, self.clock.time)
        self.assertFalse(device.signed_in)

    def test_text_with_spaces_or_shell_characters_is_escaped_for_input_text(self) -> None:
        self.assertEqual(sm.input_text_arg("a b&c"), "a%sb\\&c")


class MovingButton(FakeDevice):
    """The sign-in button moves (the keyboard opens) right after the `after`th dump that follows the password, once or at every dump."""

    def __init__(self, suite: FakeSuite, after: int | None = 1, forever: bool = False) -> None:
        super().__init__(suite)
        self.TAGS = dict(FakeDevice.TAGS)
        self.after = after
        self.forever = forever
        self.dumps_after_password = 0

    def __call__(self, args: list[str]) -> tuple[int, str]:
        answer = super().__call__(args)
        if "uiautomator" in args and "email_signin_password" in self.fields and not self.signed_in:
            self.dumps_after_password += 1
            if self.forever:
                self.TAGS["email_signin_button"] = 610 + 60 * (self.dumps_after_password % 2)
            elif self.dumps_after_password == self.after:
                self.TAGS["email_signin_button"] = 710
        return answer


class LosingCharacters(FakeDevice):
    """`input text` into the field tagged `losing` drops the last character."""

    def __init__(self, suite: FakeSuite, losing: str) -> None:
        super().__init__(suite)
        self.losing = losing

    def __call__(self, args: list[str]) -> tuple[int, str]:
        answer = super().__call__(args)
        if args[:3] == ["shell", "input", "text"] and self.focus == self.losing:
            self.fields[self.focus] = self.fields[self.focus][:-1]
        return answer


class LosingSignInTap(MovingButton):
    """The sign-in tap does nothing; `after` moves the button as MovingButton does (None: it never moves)."""

    def __call__(self, args: list[str]) -> tuple[int, str]:
        if args[:3] == ["shell", "input", "tap"] and int(args[3]) > 600:
            self.calls.append(list(args))
            return 0, ""
        return super().__call__(args)


class EveryOtherDumpFails(FakeDevice):
    def __init__(self, suite: FakeSuite) -> None:
        super().__init__(suite)
        self.dumps = 0

    def __call__(self, args: list[str]) -> tuple[int, str]:
        if "uiautomator" in args:
            self.dumps += 1
            if self.dumps % 2 == 0:
                self.calls.append(list(args))
                return 1, "ERROR: null root node returned by UiTestAutomationBridge."
        return super().__call__(args)


class WrongCharacter(FakeDevice):
    """`input text` into the email field changes the first character: the length is right, the text is not."""

    def __call__(self, args: list[str]) -> tuple[int, str]:
        answer = super().__call__(args)
        if args[:3] == ["shell", "input", "text"] and self.focus == "email_signin_email":
            self.fields[self.focus] = "X" + self.fields[self.focus][1:]
        return answer


class DumpsFailAfterTyping(LosingCharacters):
    """After the first text is typed, `working` dumps work and every later one fails."""

    def __init__(self, suite: FakeSuite, working: int) -> None:
        super().__init__(suite, "email_signin_email")
        self.working = working
        self.typed = False

    def __call__(self, args: list[str]) -> tuple[int, str]:
        if "uiautomator" in args and self.typed:
            if not self.working:
                return 1, "ERROR: null root node returned by UiTestAutomationBridge."
            self.working -= 1
        self.typed = self.typed or args[:3] == ["shell", "input", "text"]
        return super().__call__(args)


class SlowField(FakeDevice):
    """The typed text shows only from the third dump after it was typed."""

    def __init__(self, suite: FakeSuite) -> None:
        super().__init__(suite)
        self.pending = 0

    def __call__(self, args: list[str]) -> tuple[int, str]:
        if args[:3] == ["shell", "input", "text"]:
            self.pending = 2
        return super().__call__(args)

    def shown(self, tag: str) -> str:
        if tag == self.focus and self.pending:
            self.pending -= 1
            return ""
        return super().shown(tag)


# trace: M2-305
class SettledTapAndReadBack(unittest.TestCase):
    """#1204: one tap at bounds read while the screen still moved lands nowhere, and nothing said the text arrived."""

    def setUp(self) -> None:
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")
        self.seed = self.emu.seed_owner()
        self.clock = Clock()

    def sign_in(self, device: FakeDevice) -> None:
        sm.sign_in(sm.Adb(device), self.seed, PKG, self.clock.sleep, self.clock.time)

    def failure(self, device: FakeDevice) -> str:
        with self.assertRaises(sm.MeasureError) as ctx:
            self.sign_in(device)
        self.assertFalse(device.signed_in)
        return str(ctx.exception)

    def taps(self, device: FakeDevice, left: int) -> list[list[str]]:
        return [c for c in device.calls if c[:3] == ["shell", "input", "tap"] and left < int(c[3]) < left + 50]

    def test_a_button_that_moves_once_is_tapped_where_it_ends_up_and_only_once(self) -> None:
        for after in (1, 2):  # 1: during the read-back; 2: between the two dumps that must agree
            with self.subTest(after=after):
                device = MovingButton(self.suite, after=after)
                self.sign_in(device)
                self.assertTrue(device.signed_in)
                self.assertEqual(len(self.taps(device, 710)), 1)
                self.assertEqual(self.taps(device, 610), [])

    def test_a_button_that_never_stands_still_fails_within_the_same_30_s_without_a_tap(self) -> None:
        device = MovingButton(self.suite, forever=True)
        message = self.failure(device)
        self.assertIn("'email_signin_button' was not in the same place in two dumps in a row within 30 s", message)
        self.assertEqual(self.taps(device, 610) + self.taps(device, 670), [])
        self.assertLess(self.clock.now, 40)

    def test_a_refused_sign_in_still_fails_after_one_tap(self) -> None:
        device = FakeDevice(self.suite, typed_ok=False)
        self.assertIn("rejected credentials?", self.failure(device))
        self.assertEqual(len(self.taps(device, 610)), 1)

    def test_an_email_field_without_the_typed_text_fails_at_that_step(self) -> None:
        device = LosingCharacters(self.suite, "email_signin_email")
        message = self.failure(device)
        self.assertIn("the field tagged 'email_signin_email' does not hold the typed text", message)
        self.assertEqual(self.taps(device, 410), [])  # it did not go on to the password
        self.assertIn("tags on screen: email_signin_email", message)

    def test_an_email_field_with_a_wrong_text_of_the_same_length_fails(self) -> None:
        message = self.failure(WrongCharacter(self.suite))
        self.assertIn("the field tagged 'email_signin_email' does not hold the typed text", message)

    def test_a_node_that_never_shows_is_named_as_missing_with_the_tags_on_screen(self) -> None:
        device = FakeDevice(self.suite)
        device.screen = "email"  # no signin_email_button here
        message = self.failure(device)
        self.assertIn("no node tagged 'signin_email_button' within 30 s", message)
        self.assertIn("tags on screen: email_signin_email", message)

    def test_a_wait_for_a_tap_that_ends_on_a_failed_dump_reads_the_device_state(self) -> None:
        device = DumpsFailAfterTyping(self.suite, working=0)
        device.typed = True
        self.assertIn("; device state: ", self.failure(device))

    def test_a_failed_dump_at_the_end_does_not_hide_what_the_field_showed(self) -> None:
        message = self.failure(DumpsFailAfterTyping(self.suite, working=1))
        self.assertIn(f"it shows {len(self.seed.email) - 1} characters, {len(self.seed.email)} were typed", message)
        self.assertNotIn("not on screen", message)
        self.assertIn("; device state: ", message)

    def test_a_read_back_with_no_working_dump_says_so(self) -> None:
        message = self.failure(DumpsFailAfterTyping(self.suite, working=0))
        self.assertIn("no dump worked", message)
        self.assertNotIn("not on screen", message)

    def test_a_password_field_that_lost_a_character_fails_and_the_password_is_not_printed(self) -> None:
        device = LosingCharacters(self.suite, "email_signin_password")
        message = self.failure(device)
        self.assertIn("the field tagged 'email_signin_password' does not hold the typed text", message)
        self.assertNotIn(self.seed.password[:-1], message)
        self.assertEqual(self.taps(device, 610), [])

    def test_a_lost_sign_in_tap_is_not_reported_as_a_refused_sign_in(self) -> None:
        for after in (None, 3):  # 3: the button moves after the two dumps that agreed, so the tap misses it
            with self.subTest(after=after):
                device = LosingSignInTap(self.suite, after=after)
                message = self.failure(device)
                self.assertIn("the tap had no effect, or the sign-in never finished", message)
                self.assertNotIn("rejected credentials", message)
                self.assertEqual(len([c for c in device.calls if c[:3] == ["shell", "input", "tap"] and int(c[3]) > 600]), 1)

    def test_dumps_that_fail_in_between_do_not_count_as_a_move(self) -> None:
        device = EveryOtherDumpFails(self.suite)
        self.sign_in(device)
        self.assertTrue(device.signed_in)

    def test_text_that_shows_late_is_waited_for(self) -> None:
        device = SlowField(self.suite)
        self.sign_in(device)
        self.assertTrue(device.signed_in)


class SlowKeyboard(FakeDevice):
    """The keyboard shows only at the `after`th question; what is typed before it is mostly lost, as in #1944."""

    def __init__(self, suite: FakeSuite, after: int) -> None:
        super().__init__(suite)
        self.after = after
        self.asked = 0
        self.typed_early = False

    def keyboard_shown(self) -> bool:
        self.asked += 1
        return super().keyboard_shown() and self.asked >= self.after

    def __call__(self, args: list[str]) -> tuple[int, str]:
        answer = super().__call__(args)
        if args[:3] == ["shell", "input", "text"] and self.asked < self.after:
            self.typed_early = True
            self.fields[self.focus] = self.fields[self.focus][-5:]
        return answer


class NeverFocused(FakeDevice):
    """The field tagged `never` gets the tap but not the focus."""

    def __init__(self, suite: FakeSuite, never: str) -> None:
        super().__init__(suite)
        self.never = never

    def has_focus(self, tag: str) -> bool:
        return tag != self.never and super().has_focus(tag)


class InputMethodAnswers(FakeDevice):
    """`dumpsys input_method` answers `answer`, whatever the screen does."""

    def __init__(self, suite: FakeSuite, answer: tuple[int, str]) -> None:
        super().__init__(suite)
        self.answer = answer

    def __call__(self, args: list[str]) -> tuple[int, str]:
        real = super().__call__(args)
        return self.answer if "input_method" in args else real


class Mangled(FakeDevice):
    """`input text` into the email field leaves `keep(typed)` there."""

    def __init__(self, suite: FakeSuite, keep: Callable[[str], str]) -> None:
        super().__init__(suite)
        self.keep = keep

    def __call__(self, args: list[str]) -> tuple[int, str]:
        answer = super().__call__(args)
        if args[:3] == ["shell", "input", "text"] and self.focus == "email_signin_email":
            self.fields[self.focus] = self.keep(self.fields[self.focus])
        return answer


# trace: M2-413
class TypingWaitsForTheFieldAndTheKeyboard(unittest.TestCase):
    """#1944: the script typed right after the tap, and the job's first field then held a part of the text."""

    def setUp(self) -> None:
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")
        self.seed = self.emu.seed_owner()
        self.clock = Clock()

    def sign_in(self, device: FakeDevice) -> None:
        sm.sign_in(sm.Adb(device), self.seed, PKG, self.clock.sleep, self.clock.time)

    def failure(self, device: FakeDevice) -> str:
        with self.assertRaises(sm.MeasureError) as ctx:
            self.sign_in(device)
        self.assertFalse(device.signed_in)
        message = str(ctx.exception)
        self.assertNotIn("\n", message)
        self.assertNotIn(self.seed.email, message)
        self.assertNotIn(self.seed.password, message)
        return message

    def test_nothing_is_typed_before_the_keyboard_is_shown(self) -> None:
        device = SlowKeyboard(self.suite, after=4)
        self.sign_in(device)
        self.assertTrue(device.signed_in)
        self.assertFalse(device.typed_early)

    def test_a_keyboard_that_never_shows_fails_without_typing(self) -> None:
        device = SlowKeyboard(self.suite, after=10_000)
        message = self.failure(device)
        self.assertIn("the field tagged 'email_signin_email' was not ready for typing 30 s after the tap", message)
        self.assertIn("it has the focus: yes; the keyboard is shown: no", message)
        self.assertIn("; device state: ", message)
        self.assertFalse(device.has("input text"))
        self.assertLess(self.clock.now, 40)

    def test_a_field_without_the_focus_is_not_typed_into(self) -> None:
        for tag, typed in (("email_signin_email", 0), ("email_signin_password", 1)):
            with self.subTest(tag=tag):
                device = NeverFocused(self.suite, tag)
                message = self.failure(device)
                self.assertIn(f"the field tagged '{tag}' was not ready for typing", message)
                self.assertIn("it has the focus: no", message)
                self.assertEqual(sum(1 for c in device.calls if c[:3] == ["shell", "input", "text"]), typed)

    def test_a_keyboard_asked_for_but_not_yet_visible_is_not_typed_under(self) -> None:
        for asked, visible, off in ((True, False, "mWindowVisible"), (False, True, "mInputShown")):
            with self.subTest(off=off):
                device = InputMethodAnswers(self.suite, (0, input_method(asked, visible)))
                self.assertIn(f"the keyboard is shown: no ({off}=false)", self.failure(device))
                self.assertFalse(device.has("input text"))

    def test_each_field_typed_into_is_logged_with_the_keyboard_flags(self) -> None:
        errors = io.StringIO()
        with redirect_stderr(errors):
            self.sign_in(SlowKeyboard(self.suite, after=4))
        lines = [line for line in errors.getvalue().splitlines() if "typing into" in line]
        flags = "(mInputShown=true mWindowVisible=true)"
        self.assertEqual(
            lines,
            [
                f"startup_measure: typing into the first field 3 s after the tap {flags}",
                f"startup_measure: typing into the second field 0 s after the tap {flags}",
            ],
        )
        self.assertNotIn("password", errors.getvalue())  # CodeQL takes anything so named for a secret, also a tag

    def test_a_keyboard_state_that_cannot_be_read_is_not_taken_for_shown(self) -> None:
        half = "  mInputShown=true\n"
        for answer, why in (
            ((255, "adb: device offline"), "exit 255: adb: device offline"),
            ((0, "nothing here"), "no mInputShown line"),
            ((0, half), "no mWindowVisible line"),
        ):
            with self.subTest(why=why):
                device = InputMethodAnswers(self.suite, answer)
                message = self.failure(device)
                self.assertIn("the keyboard is shown: unknown", message)
                self.assertIn(why, message)
                self.assertFalse(device.has("input text"))

    def test_a_read_back_failure_says_which_part_of_the_email_came(self) -> None:
        cases: tuple[tuple[Callable[[str], str], str], ...] = (
            (lambda t: t[:5], "it shows 5 characters, {n} were typed: the first 5 typed"),
            (lambda t: t[-9:], "it shows 9 characters, {n} were typed: the last 9 typed"),
            (lambda t: t[:3] + t[-3:], "it shows 6 characters, {n} were typed: typed ones in their order, with some missing"),
            (lambda t: "Q" + t[:3], "it shows 4 characters, {n} were typed: not only typed ones in their order"),
            (lambda t: "", "it shows 0 characters, {n} were typed)"),
        )
        for keep, expected in cases:
            with self.subTest(expected=expected):
                message = self.failure(Mangled(self.suite, keep))
                self.assertIn(expected.format(n=len(self.seed.email)), message)
                self.assertIn("after the wait it has the focus: yes; the keyboard is shown: yes", message)
                self.assertIn("; device state: ", message)

    def test_a_read_back_failure_of_the_password_says_only_how_many_came(self) -> None:
        message = self.failure(LosingCharacters(self.suite, "email_signin_password"))
        length = len(self.seed.password)
        self.assertIn(f"it shows {length - 1} characters, {length} were typed)", message)
        self.assertNotIn("typed ones", message)


class OneRun(unittest.TestCase):
    def setUp(self) -> None:
        self.clock = Clock()

    def run_once(self, device: sm.Runner) -> sm.Figures:
        return sm.run_once(sm.Adb(device), PKG, self.clock.sleep, self.clock.time)

    def test_the_command_order_is_force_stop_reset_clear_start(self) -> None:
        device = FakeDevice()
        device.signed_in = True
        self.run_once(device)
        words = [" ".join(c) for c in device.calls]
        order = [next(i for i, w in enumerate(words) if key in w) for key in ("force-stop", "compile --reset", "logcat -c", "am start -W")]
        self.assertEqual(order, sorted(order))
        self.assertTrue(device.has(f"compile --reset {PKG}"))

    def test_reads_total_time_and_fully_drawn(self) -> None:
        device = FakeDevice(drawn=[(700, 1500)])
        device.signed_in = True
        self.assertEqual(self.run_once(device), {"ok": True, "total_time_ms": 700, "fully_drawn_ms": 1500})

    def test_no_fully_drawn_within_30_s_is_a_failed_run(self) -> None:
        device = FakeDevice(fully_drawn_missing_at=(0,))
        device.signed_in = True
        run = self.run_once(device)
        self.assertFalse(run["ok"])
        self.assertIn("Fully drawn", run["error"])
        self.assertGreaterEqual(self.clock.now, 30)

    def test_a_failing_compile_reset_is_a_failed_run(self) -> None:
        base = FakeDevice()

        def device(args: list[str]) -> tuple[int, str]:
            return (1, "Error") if "compile --reset" in " ".join(args) else base(args)

        run = self.run_once(device)
        self.assertFalse(run["ok"])


class OneSet(unittest.TestCase):
    def setUp(self) -> None:
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")
        self.clock = Clock()

    def run_set(self, device: sm.Runner, runs: int = 10) -> sm.Figures:
        return sm.measure_set(sm.Adb(device), self.emu, "apk/benchmark.apk", PKG, "P", runs, self.clock.sleep, self.clock.time)

    def test_a_set_installs_signs_in_runs_and_reports_json(self) -> None:
        device = FakeDevice(self.suite)
        result = self.run_set(device)
        self.assertTrue(device.has("install"))
        self.assertTrue(device.signed_in)
        self.assertEqual(len(result["runs"]), 10)
        self.assertEqual(result["set"], "P")
        self.assertEqual(result["summary"]["counted_runs"], 9)
        self.assertEqual(result["summary"]["total_time_ms"], {"median": 505, "min": 501, "max": 509})
        json.dumps(result)

    def test_the_marker_is_reseeded_before_the_set_and_gone_after_the_warm_up(self) -> None:
        device = FakeDevice(self.suite)
        self.run_set(device)
        self.assertFalse(any("/removed/" in k for k in self.suite.docs))
        puts = [path for method, path, auth, body in self.suite.requests if method == "PATCH" and "/removed/" in path]
        self.assertGreaterEqual(len(puts), 2)

    def test_a_set_that_took_a_faster_path_fails(self) -> None:
        device = FakeDevice(self.suite, owner_path=False)
        with self.assertRaises(sm.SetFailed) as ctx:
            self.run_set(device)
        self.assertIn("owner path", str(ctx.exception))

    def test_a_set_whose_marker_survives_the_warm_up_fails(self) -> None:
        # The fake app never deletes the marker: every start puts back what the base fake removed.
        class Lazy(FakeDevice):
            def __call__(inner, args: list[str]) -> tuple[int, str]:
                saved = dict(self.suite.docs)
                out = super().__call__(args)
                if "am start" in " ".join(args):
                    self.suite.docs.update({k: v for k, v in saved.items() if "/removed/" in k})
                return out

        with self.assertRaises(sm.SetFailed) as ctx:
            self.run_set(Lazy(self.suite))
        self.assertIn("marker", str(ctx.exception))
        self.assertGreaterEqual(self.clock.now, 30)

    def test_a_sign_in_marker_delete_that_lands_late_fails_the_set(self) -> None:
        # The sign-in's own delete only lands at the next force-stop, and no cold start deletes anything. Re-seeding at once would let
        # check (2) pass vacuously; waiting for the delete first (and then force-stopping) must fail the set instead.
        class LateDelete(FakeDevice):
            def __call__(inner, args: list[str]) -> tuple[int, str]:
                if "force-stop" in " ".join(args) and inner.signed_in:
                    inner.drop_markers()
                return super().__call__(args)

        device = LateDelete(self.suite, signin_deletes_marker=False, cold_start_deletes=False)
        with self.assertRaises(sm.MeasureError) as ctx:
            self.run_set(device)
        self.assertIn("marker", str(ctx.exception))
        self.assertGreaterEqual(self.clock.now, 30)

    def test_an_install_may_replace_a_newer_version_so_base_and_head_can_alternate(self) -> None:
        # M2-61's head is version code 2 and its base 1: installing the base over the head is a downgrade, which `adb install` refuses
        # (INSTALL_FAILED_VERSION_DOWNGRADE) without -d.
        device = FakeDevice(self.suite)
        self.run_set(device)
        install = next(c for c in device.calls if c[0] == "install")
        self.assertIn("-d", install)

    def test_a_failed_install_fails_the_set_before_any_seed(self) -> None:
        def device(args: list[str]) -> tuple[int, str]:
            return (1, "Failure") if "install" in args else (0, "")

        with self.assertRaises(sm.MeasureError):
            self.run_set(device)
        self.assertEqual(self.suite.users, {})

    def test_a_failed_run_is_reported_in_the_set(self) -> None:
        device = FakeDevice(self.suite, fully_drawn_missing_at=(4,))
        result = self.run_set(device)
        self.assertEqual(result["summary"]["failed_runs"], 1)
        self.assertEqual(len(result["runs"]), 10)

    def test_the_warm_up_run_is_not_in_the_figures(self) -> None:
        device = FakeDevice(self.suite, drawn=[(99999, 99999)] + [(100, 200)] * 9)
        result = self.run_set(device)
        self.assertEqual(result["summary"]["fully_drawn_ms"], {"median": 200, "min": 200, "max": 200})


class ClosingApp(FakeDevice):
    """The app is in front, as an earlier set leaves it (run 53127585129). After a force-stop the system still holds its activity for
    `closing` more reads (the close animation). An uninstall while it is held leaves a kill pending that ends the next start of the
    app, so no dump finds a window from then on."""

    def __init__(self, suite: FakeSuite, closing: int = 2) -> None:
        super().__init__(suite)
        self.held = True
        self.stopped = False
        self.closing = closing
        self.doomed = False

    def __call__(self, args: list[str]) -> tuple[int, str]:
        joined = " ".join(args)
        self.stopped = self.stopped or "force-stop" in joined
        if "dumpsys activity activities" in joined:
            self.calls.append(list(args))
            if self.held and self.stopped:
                self.held = self.closing > 0
                self.closing -= 1
            return 0, ACTIVITIES_TITLE + (APP_ENTRY if self.held else "") + LAUNCHER_ENTRY
        if args[:1] == ["uninstall"]:
            self.doomed, self.held = self.held, False
        if self.doomed and "uiautomator" in args:
            self.calls.append(list(args))
            return NULL_ROOT
        answer: tuple[int, str] = super().__call__(args)
        return answer


# trace: M2-408.1
class UninstallAfterTheActivityIsGone(unittest.TestCase):
    """#1204: uninstalling an app whose activity the system still holds makes the system kill the app's next start a second later."""

    def setUp(self) -> None:
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")
        self.clock = Clock()

    def run_set(self, device: sm.Runner) -> sm.Figures:
        return sm.measure_set(sm.Adb(device), self.emu, "apk/benchmark.apk", PKG, "P", 2, self.clock.sleep, self.clock.time)

    def answering(self, *answers: tuple[int, str]) -> tuple[FakeDevice, sm.Runner]:
        """A device whose reads of the activities give these answers in turn, the last one from then on."""
        device, left = FakeDevice(self.suite), list(answers)

        def runner(args: list[str]) -> tuple[int, str]:
            if "activities" in args:
                device.calls.append(list(args))
                return left.pop(0) if len(left) > 1 else left[0]
            return device(args)

        return device, runner

    def before_uninstall(self, device: FakeDevice) -> list[str]:
        calls = [" ".join(c) for c in device.calls]
        return calls[: calls.index(f"uninstall {PKG}")]

    def test_a_set_over_the_app_in_front_stops_it_and_waits_for_its_activity_to_go(self) -> None:
        device = ClosingApp(self.suite)
        self.assertEqual(self.run_set(device)["summary"]["failed_runs"], 0)
        self.assertEqual(self.before_uninstall(device), [f"shell am force-stop {PKG}"] + ["shell dumpsys activity activities"] * 3)

    def test_an_activity_that_stays_fails_the_set_without_an_uninstall(self) -> None:
        device = ClosingApp(self.suite, closing=1000)
        with self.assertRaises(sm.MeasureError) as ctx:
            self.run_set(device)
        message = str(ctx.exception)
        self.assertIn(f"{PKG} was not uninstalled", message)
        self.assertIn(" ".join(APP_ENTRY.split()), message)
        self.assertNotIn("\n", message)
        self.assertEqual(self.clock.now, sm.SCREEN_WAIT_S)
        self.assertFalse(device.has("install"))  # "uninstall" holds it too
        self.assertEqual(self.suite.users, {})

    def test_an_answer_that_could_not_be_read_is_not_taken_for_no_activity(self) -> None:
        for answer in (
            (255, "adb: device offline\n"),
            (255, ACTIVITIES_TITLE + LAUNCHER_ENTRY),  # cut off by a lost connection
            (0, ""),
            (0, ACTIVITIES_TITLE + "*** SERVICE 'activity' DUMP TIMEOUT (10000ms) EXPIRED ***\n"),
            (0, "Can't find service: activity\n"),
        ):
            with self.subTest(answer=answer):
                device, runner = self.answering(answer)
                with self.assertRaises(sm.MeasureError) as ctx:
                    self.run_set(runner)
                self.assertIn("could not be read", str(ctx.exception))
                self.assertFalse(device.has("install"))

    def test_a_read_that_fails_once_is_read_again(self) -> None:
        device, runner = self.answering((255, "adb: device offline\n"), (0, ACTIVITIES_TITLE + LAUNCHER_ENTRY))
        self.run_set(runner)
        self.assertEqual(self.before_uninstall(device)[1:], ["shell dumpsys activity activities"] * 2)

    def test_an_activity_the_system_no_longer_holds_is_not_waited_for(self) -> None:
        # Named only outside the `Hist` entries (the source of an old rotation), removed from its task (t-1), or the test module's.
        dump = (
            ACTIVITIES_TITLE
            + f"      mLastPausedActivity: ActivityRecord{{cc u0 {PKG}/.MainActivity t9}}\n"
            + f"        source=ActivityRecord{{dd u0 {PKG}/.MainActivity t8}} SCREEN_ORIENTATION_UNSPECIFIED\n"
            + f"  * Hist  #1: ActivityRecord{{bb u0 {PKG}/.MainActivity t-1 f}}\n"
            + f"  * Hist  #2: ActivityRecord{{aa u0 {PKG}.processdeath/.Runner t1}}\n"
        )
        device, runner = self.answering((0, dump))
        self.run_set(runner)
        self.assertEqual(self.before_uninstall(device)[1:], ["shell dumpsys activity activities"])


class Cli(unittest.TestCase):
    def test_requires_an_apk(self) -> None:
        with self.assertRaises(SystemExit):
            sm.parse_args([])

    def test_defaults(self) -> None:
        args = sm.parse_args(["--apk", "a.apk"])
        self.assertEqual(args.runs, 10)
        self.assertEqual(args.project, "demo-tally")
        self.assertEqual(args.auth_url, "http://127.0.0.1:9099")
        self.assertEqual(args.firestore_url, "http://127.0.0.1:8080")

    def test_fewer_than_two_runs_is_refused(self) -> None:
        with self.assertRaises(SystemExit):
            sm.parse_args(["--apk", "a.apk", "--runs", "1"])


class Entry(unittest.TestCase):
    def setUp(self) -> None:
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.clock = Clock()
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def main(self, device: sm.Runner, *extra: str, out_args: bool = True, stdout: io.StringIO | None = None) -> tuple[int, Path, str]:
        emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")
        out = Path(self.tmp.name) / "figures.json"
        fake_time = SimpleNamespace(sleep=self.clock.sleep, monotonic=self.clock.time)
        err = io.StringIO()
        self.runner_args: list[tuple[str, str | None]] = []

        def runner(adb: str, serial: str | None) -> sm.Runner:
            self.runner_args.append((adb, serial))
            return device

        with (
            mock.patch.object(sm, "subprocess_runner", runner),
            redirect_stdout(stdout or io.StringIO()),
            mock.patch.object(sm, "Emulators", lambda *a, **k: emu),
            mock.patch.object(sm, "time", fake_time),
            redirect_stderr(err),
        ):
            code = sm.main(["--apk", "a.apk", *(["--out", str(out)] if out_args else []), *extra])
        return code, out, err.getvalue()

    def test_a_good_set_exits_0_and_writes_the_json(self) -> None:
        code, out, _ = self.main(FakeDevice(self.suite))
        self.assertEqual(code, 0)
        self.assertEqual(json.loads(out.read_text())["sets"][0]["set"], "P")

    def test_adb_and_serial_given_to_main_reach_the_runner(self) -> None:
        self.main(FakeDevice(self.suite), "--adb", "myadb", "--serial", "SER1")
        self.assertEqual(self.runner_args, [("myadb", "SER1")])

    def test_without_out_the_json_goes_to_stdout(self) -> None:
        printed = io.StringIO()
        code, out, _ = self.main(FakeDevice(self.suite), out_args=False, stdout=printed)
        self.assertEqual(code, 0)
        self.assertFalse(out.exists())
        self.assertEqual(json.loads(printed.getvalue())["sets"][0]["set"], "P")

    def test_a_failed_install_exits_1_with_a_message_and_no_file(self) -> None:
        code, out, err = self.main(lambda args: (1, "Failure") if "install" in args else (0, ACTIVITIES_TITLE))
        self.assertEqual(code, 1)
        self.assertIn("adb install failed", err)
        self.assertFalse(out.exists())

    def test_a_set_that_took_a_faster_path_exits_1(self) -> None:
        code, out, err = self.main(FakeDevice(self.suite, owner_path=False))
        self.assertEqual(code, 1)
        self.assertIn("owner path", err)

    def test_serial_and_adb_reach_the_runner(self) -> None:
        script = Path(self.tmp.name) / "fakeadb"
        script.write_text('#!/bin/sh\necho "$@"\n')
        script.chmod(script.stat().st_mode | stat.S_IXUSR)
        rc, out = sm.subprocess_runner(str(script), "SER1")(["shell", "x"])
        self.assertEqual((rc, out.strip()), (0, "-s SER1 shell x"))
        rc, out = sm.subprocess_runner(str(script), None)(["shell", "x"])
        self.assertEqual(out.strip(), "shell x")

    def test_a_missing_adb_is_255_not_a_crash(self) -> None:
        rc, out = sm.subprocess_runner(os.path.join(self.tmp.name, "nope"), None)(["devices"])
        self.assertEqual(rc, 255)
        self.assertTrue(out)

    def fake_adb(self, body: str) -> str:
        script = Path(self.tmp.name) / "fakeadb"
        script.write_text("#!/bin/sh\n" + body)
        script.chmod(script.stat().st_mode | stat.S_IXUSR)
        return str(script)

    # trace: M2-252
    def test_a_byte_that_is_not_utf8_is_replaced_and_the_rest_of_the_output_kept(self) -> None:
        # \342\202 is a three-byte character cut after its second byte, as a truncated log message can be
        adb = self.fake_adb("printf 'caf\\303\\251 cut \\342\\202\\nnext line\\n'; printf 'err \\377\\n' >&2; exit 3\n")
        rc, out = sm.subprocess_runner(adb, None)(["shell", "logcat", "-d"])
        self.assertEqual(rc, 3)
        self.assertEqual(out, "caf\u00e9 cut \ufffd\nnext line\nerr \ufffd\n")

    # trace: M2-252
    def test_a_bad_byte_in_the_log_does_not_lose_the_failure_message(self) -> None:
        adb = self.fake_adb(
            'case "$*" in\n'
            "*uiautomator*) echo 'ERROR: null root node returned by UiTestAutomationBridge.';;\n"
            "*logcat*) printf 'E ActivityManager: ANR in com.android.systemui \\342\\202\\n';;\n"
            "esac\n"
        )
        clock = Clock()
        with self.assertRaises(sm.MeasureError) as ctx:
            sm.wait_for(sm.Adb(sm.subprocess_runner(adb, None)), sm.EMAIL_BUTTON_TAG, clock.sleep, clock.time)
        message = str(ctx.exception)
        self.assertIn("no node tagged 'signin_email_button' within 30 s", message)
        self.assertIn("log: E ActivityManager: ANR in com.android.systemui \ufffd", message)


def full_node(rid: str = "", package: str = PKG, text: str = "") -> str:
    return f'<node text="{text}" resource-id="{rid}" package="{package}" bounds="[0,0][10,10]" />'


def dumped(*nodes: str) -> tuple[int, str]:
    return 0, f"<?xml version='1.0'?><hierarchy>{''.join(nodes)}</hierarchy>"


DUMP_ERROR = (137, "ERROR: could not get idle state.\n")


# trace: M2-124
class ScreenInFailures(unittest.TestCase):
    """A wait that fails says what was on screen (#1204): the tags, the packages, a system dialog's title, or that no dump worked."""

    def failure(self, *results: tuple[int, str]) -> str:
        """The message of a failed wait for the sign-in button; each dump takes the next result, the last one repeats."""
        left = list(results)
        clock = Clock()

        def runner(args: list[str]) -> tuple[int, str]:
            return left.pop(0) if len(left) > 1 else left[0]

        with self.assertRaises(sm.MeasureError) as ctx:
            sm.wait_for(sm.Adb(runner), sm.EMAIL_BUTTON_TAG, clock.sleep, clock.time)
        self.assertEqual(clock.now, sm.SCREEN_WAIT_S)  # the wait is no longer than before
        message = str(ctx.exception)
        self.assertIn("no node tagged 'signin_email_button' within 30 s", message)
        self.assertNotIn("\n", message)
        return message

    def test_the_tags_and_the_package_on_screen_are_listed(self) -> None:
        message = self.failure(dumped(full_node("home"), full_node("lists")))
        self.assertIn("tags on screen: home, lists", message)
        self.assertIn(f"packages: {PKG}", message)
        self.assertNotIn("failed", message)
        self.assertNotIn("dialog", message)

    def test_a_screen_without_tags_says_none(self) -> None:
        message = self.failure(dumped(full_node()))
        self.assertIn("tags on screen: none", message)
        self.assertIn(f"packages: {PKG}", message)

    def test_a_system_dialog_is_named_by_its_title(self) -> None:
        title = full_node("android:id/alertTitle", "android", "System UI isn&apos;t responding")
        message = self.failure(dumped(title, full_node("android:id/aerr_wait", "android", "Wait")))
        self.assertIn('dialog title: "System UI isn\'t responding"', message)
        self.assertIn("android:id/aerr_wait", message)
        self.assertIn("packages: android", message)

    def test_a_dialog_title_stays_on_one_line_and_is_cut(self) -> None:
        title = full_node("android:id/alertTitle", "android", "Process system&#10;isn&apos;t " + "x" * 300)
        message = self.failure(dumped(title))  # `failure` asserts that the message has no newline
        self.assertIn("Process system isn't xxx", message)
        self.assertNotIn("x" * 200, message)

    def test_other_text_on_screen_is_not_printed(self) -> None:
        message = self.failure(dumped(full_node("email_signin_email", text="owner-1234@example.test")))
        self.assertNotIn("example.test", message)

    def test_tags_are_listed_once_and_a_long_list_is_cut(self) -> None:
        nodes = [full_node(f"tag{i:02}") for i in range(30)]
        message = self.failure(dumped(*nodes, *nodes))
        self.assertIn("tag00, tag01", message)
        self.assertEqual(message.count("tag05"), 1)
        self.assertIn("tag19 (+10 more)", message)
        self.assertNotIn("tag20", message)

    def test_when_no_dump_worked_the_dump_error_is_reported_and_no_tags(self) -> None:
        message = self.failure(DUMP_ERROR)
        self.assertIn("all 31 uiautomator dumps failed", message)
        self.assertIn("exit 137", message)
        self.assertIn("could not get idle state", message)
        self.assertNotIn("tags on screen", message)

    def test_the_last_dump_that_worked_is_reported_with_the_failed_ones_counted(self) -> None:
        message = self.failure(dumped(full_node("old")), dumped(full_node("home")), DUMP_ERROR)
        self.assertIn("tags on screen: home", message)
        self.assertNotIn("old", message)
        self.assertIn("this is the last dump that worked; 29 of 31 dumps failed", message)

    def test_still_on_the_sign_in_screen_lists_its_tags(self) -> None:
        suite = FakeSuite()
        self.addCleanup(suite.close)
        seed = sm.Emulators(suite.url, suite.url, "demo-tally").seed_owner()
        clock = Clock()
        with self.assertRaises(sm.MeasureError) as ctx:
            sm.sign_in(sm.Adb(FakeDevice(suite, typed_ok=False)), seed, PKG, clock.sleep, clock.time)
        self.assertIn("still on the email sign-in screen", str(ctx.exception))
        self.assertIn("tags on screen: email_signin_email, email_signin_password, email_signin_button", str(ctx.exception))


NULL_ROOT = (0, "ERROR: null root node returned by UiTestAutomationBridge.\n")

# The formats an API 34 emulator printed (M2-252), each among lines of the same command that must not be kept. Times and names are
# edited, and the app's death (another process's line was seen) and the AccessibilityManagerService warning are made up.
STATE_OUTPUT = {
    "dumpsys window": (
        0,
        "  Window #0 Window{4f364533 u0 ShellDropTarget}:\n"
        "  mCurrentFocus=Window{b1957e0 u0 Application Not Responding: com.android.systemui}\n"
        "  mFocusedApp=ActivityRecord{154566a u0 com.android.launcher3/.uioverrides.QuickstepLauncher t7}\n"
        "    mShowingDream=false mDreamingLockscreen=true\n"
        "    isKeyguardShowing=true\n",
    ),
    "dumpsys power": (0, "  mWakefulness=Asleep\n  mWakefulnessChanging=false\n  mHalInteractiveModeEnabled=true\n"),
    "dumpsys activity activities": (
        0,
        "  * Task{154566a #7 type=home}\n      topResumedActivity=ActivityRecord{154566a u0 com.android.launcher3/.uioverrides.QuickstepLauncher t7}\n",
    ),
    f"pidof {PKG}": (1, ""),
    "uptime": (0, " 14:42:54 up 26 min,  0 users,  load average: 15.95, 15.22, 10.12\n"),
    "logcat -d": (
        0,
        "12-24 14:23:32.579   556   556 W ActivityManager: Slow operation: 124ms so far, now at startProcess: done starting proc!\n"
        "12-24 14:24:19.630   556   995 E ActivityManager: ANR in com.android.systemui\n"
        "12-24 14:24:19.630   556   995 E ActivityManager: Reason: executing service com.android.systemui/.wallpapers.ImageWallpaper\n"
        "12-24 14:24:34.513   556   951 I ActivityManager: Process WebViewLoader-x86_64 (pid 1127) has died: psvc PER\n"
        f"12-24 14:25:11.000   556   951 I ActivityManager: Process {PKG} (pid 2201) has died: fg  TOP\n"
        "12-24 14:25:28.244   556   579 W Watchdog: *** WATCHDOG KILLING SYSTEM PROCESS: Blocked in handler on main thread\n"
        "12-24 14:25:30.103   885   885 E AndroidRuntime: FATAL EXCEPTION: main\n"
        "12-24 14:25:30.103   885   885 E AndroidRuntime: Process: com.android.systemui, PID: 885\n"
        "12-24 14:42:15.523  3443  3443 W Looper  : Slow dispatch took 1518ms main h=com.android.server.accessibility.Handler\n"
        "12-24 14:42:18.010  5557  5557 W UiAutomation: Created with deprecatead constructor, assumes DEFAULT_DISPLAY\n"
        "12-24 14:42:19.000  3443  3443 W AccessibilityManagerService: no interaction connection for window 12\n"
        "12-24 14:42:20.239  5557  5557 W AccessibilityNodeInfoDumper: Fetch time: 213ms\n",
    ),
}


# trace: M2-252
class DeviceStateInFailures(unittest.TestCase):
    """uiautomator says nothing about why it has no root node (#1204), so a wait that ends on a failed dump reads the device's state."""

    def run_wait(self, dumps: list[tuple[int, str]], outputs: dict[str, tuple[int, str]] | None = None) -> tuple[str, list[str], Clock]:
        """(the message, "" for a wait that succeeded; the commands run besides the dumps; the clock) of a wait for the sign-in button."""
        left, outputs, commands, clock = list(dumps), STATE_OUTPUT if outputs is None else outputs, [], Clock()

        def runner(args: list[str]) -> tuple[int, str]:
            if "uiautomator" in args:
                return left.pop(0) if len(left) > 1 else left[0]
            command = " ".join(args[1:] if args[0] == "shell" else args)
            commands.append(command)
            return outputs.get(command, (0, ""))

        try:
            sm.wait_for(sm.Adb(runner), sm.EMAIL_BUTTON_TAG, clock.sleep, clock.time)
        except sm.MeasureError as error:
            return str(error), commands, clock
        return "", commands, clock

    def test_every_dump_failed_so_the_state_says_focus_power_app_load_and_log(self) -> None:
        message, _, clock = self.run_wait([NULL_ROOT])
        self.assertEqual(clock.now, sm.SCREEN_WAIT_S)
        self.assertIn("all 31 uiautomator dumps failed", message)
        self.assertNotIn("\n", message)
        state = message.split("; device state: ", 1)[1]
        for kept in (
            "mCurrentFocus=Window{b1957e0 u0 Application Not Responding: com.android.systemui}",
            "mFocusedApp=ActivityRecord{154566a u0 com.android.launcher3/.uioverrides.QuickstepLauncher t7}",
            "mDreamingLockscreen=true",
            "isKeyguardShowing=true",
            "mWakefulness=Asleep",
            "topResumedActivity=ActivityRecord{154566a",
            "app process: none",
            "load average: 15.95, 15.22, 10.12",
        ):
            self.assertIn(kept, state)
        for dropped in ("ShellDropTarget", "mWakefulnessChanging", "Task{154566a"):
            self.assertNotIn(dropped, state)

    def test_a_sleeping_device_has_no_top_resumed_line_but_names_the_activity(self) -> None:
        asleep = (
            "      isSleeping=true\n"
            "  Resumed activities in task display areas (from top to bottom):\n"
            "  ResumedActivity: ActivityRecord{154566a u0 com.android.launcher3/.uioverrides.QuickstepLauncher t7}\n"
        )
        state = self.run_wait([NULL_ROOT], {"dumpsys activity activities": (0, asleep)})[0]
        self.assertIn("activity: isSleeping=true / ResumedActivity: ActivityRecord{154566a", state)
        self.assertNotIn("task display areas", state)

    def test_the_log_keeps_anr_crash_watchdog_accessibility_and_the_apps_death_only(self) -> None:
        outputs = {"logcat -d": STATE_OUTPUT["logcat -d"]}
        state = self.run_wait([NULL_ROOT], outputs)[0].split("; device state: ", 1)[1]
        for kept in (
            "ANR in com.android.systemui",
            "Reason: executing service",
            f"Process {PKG} (pid 2201) has died",
            "WATCHDOG KILLING SYSTEM PROCESS",
            "FATAL EXCEPTION: main",
            "Process: com.android.systemui, PID: 885",
            "W AccessibilityManagerService: no interaction connection",
        ):
            self.assertIn(kept, state)
        for dropped in ("Slow operation", "WebViewLoader", "Slow dispatch", "UiAutomation:", "Fetch time"):
            self.assertNotIn(dropped, state)

    def test_many_accessibility_lines_do_not_push_out_the_anr(self) -> None:
        log = "E ActivityManager: ANR in com.android.systemui\n" + "".join(f"W AccessibilityCache: stale node {i:02}\n" for i in range(30))
        message = self.run_wait([NULL_ROOT], {"logcat -d": (0, log)})[0]
        self.assertIn("log: E ActivityManager: ANR in com.android.systemui", message)
        self.assertIn("accessibility log: ", message)
        self.assertIn("stale node 29", message)
        self.assertNotIn(f"stale node {29 - sm.STATE_LOG_LINES:02}", message)

    def test_a_service_that_did_not_answer_is_said_although_the_command_exits_0(self) -> None:
        outputs = dict(
            STATE_OUTPUT,
            **{
                "dumpsys window": (0, "\n*** SERVICE 'window' DUMP TIMEOUT (10000ms) EXPIRED ***\n\n"),
                "dumpsys power": (0, "Can't find service: power\n"),
            },
        )
        message = self.run_wait([NULL_ROOT], outputs)[0]
        self.assertIn("window: *** SERVICE 'window' DUMP TIMEOUT (10000ms) EXPIRED ***", message)
        self.assertIn("power: Can't find service: power", message)

    def test_only_the_last_matching_log_lines_are_kept_and_each_is_cut(self) -> None:
        log = "".join(f"E ActivityManager: ANR in app{i:02} " + "x" * 400 + "\n" for i in range(30))
        state = self.run_wait([NULL_ROOT], {"logcat -d": (0, log)})[0]
        self.assertIn("ANR in app29", state)
        self.assertIn(f"ANR in app{30 - sm.STATE_LOG_LINES:02}", state)
        self.assertNotIn(f"ANR in app{29 - sm.STATE_LOG_LINES:02}", state)
        self.assertNotIn("x" * sm.SHOWN_CHARS, state)

    def test_the_app_process_is_named_when_it_runs(self) -> None:
        outputs = dict(STATE_OUTPUT, **{f"pidof {PKG}": (0, "4006\n")})
        self.assertIn("app process: 4006", self.run_wait([NULL_ROOT], outputs)[0])

    def test_a_command_that_fails_or_matches_nothing_says_so_and_the_rest_is_read(self) -> None:
        outputs = dict(STATE_OUTPUT, **{"dumpsys window": (255, "adb: device offline\n"), "dumpsys power": (0, "nothing here\n")})
        message = self.run_wait([NULL_ROOT], outputs)[0]
        self.assertIn("window: failed (exit 255: adb: device offline)", message)
        self.assertIn("power: nothing matched", message)
        self.assertIn("load average", message)
        self.assertIn("no node tagged 'signin_email_button' within 30 s", message)

    def test_a_pidof_that_could_not_run_is_not_a_dead_app(self) -> None:
        outputs = dict(STATE_OUTPUT, **{f"pidof {PKG}": (255, "adb: device offline\n")})
        self.assertIn("app process: failed (exit 255: adb: device offline)", self.run_wait([NULL_ROOT], outputs)[0])

    def test_dumps_that_worked_and_then_failed_give_the_tags_and_the_state(self) -> None:
        message = self.run_wait([dumped(full_node("home")), NULL_ROOT])[0]
        self.assertIn("tags on screen: home", message)
        self.assertIn("; device state: ", message)

    def test_a_readable_last_screen_reads_no_state(self) -> None:
        for dumps in ([dumped(full_node("home"))], [NULL_ROOT, dumped(full_node("home"))]):
            message, commands, _ = self.run_wait(dumps)
            self.assertIn("tags on screen: home", message)
            self.assertNotIn("device state", message)
            self.assertEqual(commands, [])

    def test_a_wait_that_succeeds_reads_no_state(self) -> None:
        message, commands, _ = self.run_wait([NULL_ROOT, NULL_ROOT, dumped(full_node("signin_email_button"))])
        self.assertEqual(message, "")
        self.assertEqual(commands, [])


# Made up, in the formats of test_release_launch.py's DEATH_LOG and EXIT_INFO: no real death of this kind has been read yet (M2-408).
DEAD_APP_LOG = (
    f"12-29 19:00:01.000   556   900 I ActivityManager: Start proc 4321:{PKG}/u0a190 for top-activity {{{PKG}/{PKG}.MainActivity}}\n"
    "12-29 19:00:01.100   556   900 I ActivityManager: Start proc 999:com.android.other/u0a9 for service {com.android.other/.S}\n"
    f"12-29 19:00:09.000   300   300 I lowmemorykiller: Kill '{PKG}' (4321), uid 10190, oom_score_adj 0 to free 91234kB rss, 12345kB swap; "
    "reason: low watermark is breached and swap is low (56kB < 209712kB)\n"
    "12-29 19:00:09.010   310   310 I Zygote  : Process 4321 exited due to signal 9 (Killed)\n"
    "12-29 19:00:09.020   310   310 I Zygote  : Process 43210 exited due to signal 11 (Segmentation fault)\n"
    f"12-29 19:00:09.030  4321  4321 D Tally   : {PKG} chatter\n"
)
EXIT_RECORDS = (
    "ACTIVITY MANAGER PROCESS EXIT INFO (dumpsys activity exit-info)\n"
    f"  package: {PKG}\n"
    "    Historical Process Exit for uid=10190\n"
    "        ApplicationExitInfo #0:\n"
    "          timestamp=2026-12-29 19:00:09.040 pid=4321 realUid=10190 packageUid=10190 definingUid=10190 user=0\n"
    f"          process={PKG} reason=3 (LOW_MEMORY) subreason=0 (UNKNOWN) status=0\n"
    "          importance=100 pss=0.00 rss=91MB description=null state=empty trace=null\n"
)
EXIT_INFO_COMMAND = f"dumpsys activity exit-info {PKG}"


# trace: M2-408
class WhyTheAppIsGone(unittest.TestCase):
    """#1204 row 3: every dump failed and the app had no process, with no crash or ANR line. The failure says why the process ended."""

    DEAD = {f"pidof {PKG}": (1, ""), EXIT_INFO_COMMAND: (0, EXIT_RECORDS), "logcat -d": (0, DEAD_APP_LOG)}

    def failed_sign_in(self, outputs: dict[str, tuple[int, str]]) -> tuple[str, list[str]]:
        """(the message, the commands besides the dumps) of a sign-in whose every dump fails, as on main on 2026-12-29."""
        commands: list[str] = []
        clock = Clock()

        def runner(args: list[str]) -> tuple[int, str]:
            if "uiautomator" in args:
                return NULL_ROOT
            command = " ".join(args[1:] if args[0] == "shell" else args)
            commands.append(command)
            return outputs.get(command, (0, ""))

        seed = sm.Seed("uid1", "owner@example.test", "secret", "hh1", "gone1")
        with self.assertRaises(sm.MeasureError) as ctx:
            sm.sign_in(sm.Adb(runner), seed, PKG, clock.sleep, clock.time)
        self.assertEqual(clock.now, sm.SCREEN_WAIT_S)  # the wait is no longer than before
        message = str(ctx.exception)
        self.assertIn("no node tagged 'signin_email_button' within 30 s", message)
        self.assertNotIn("\n", message)
        return message, commands

    def part(self, message: str, label: str) -> str:
        parts = dict(piece.split(": ", 1) for piece in message.split("; device state: ", 1)[1].split(" | "))
        self.assertIn(label, parts)
        return parts[label]

    def test_a_dead_app_shows_the_exit_records_and_the_systems_lines_about_it(self) -> None:
        message, commands = self.failed_sign_in(self.DEAD)
        self.assertIn(EXIT_INFO_COMMAND, commands)
        records = self.part(message, "exit info")
        for kept in ("pid=4321", "reason=3 (LOW_MEMORY)", "description=null", "timestamp=2026-12-29 19:00:09.040"):
            self.assertIn(kept, records)
        lines = self.part(message, "process log")
        for kept in ("Start proc 4321", "lowmemorykiller: Kill", "swap is low (56kB < 209712kB)", "Process 4321 exited due to signal 9"):
            self.assertIn(kept, lines)
        for dropped in ("com.android.other", "Process 43210", "chatter"):
            self.assertNotIn(dropped, lines)

    def test_a_running_app_is_not_asked_why_it_ended(self) -> None:
        message, commands = self.failed_sign_in(dict(self.DEAD, **{f"pidof {PKG}": (0, "4321\n")}))
        self.assertNotIn(EXIT_INFO_COMMAND, commands)
        self.assertNotIn("exit info:", message)
        self.assertNotIn("process log:", message)

    def test_a_pidof_that_could_not_run_is_not_a_dead_app(self) -> None:
        message, commands = self.failed_sign_in(dict(self.DEAD, **{f"pidof {PKG}": (255, "adb: device offline\n")}))
        self.assertNotIn(EXIT_INFO_COMMAND, commands)
        self.assertNotIn("process log:", message)

    def test_nothing_recorded_is_said(self) -> None:
        message, _ = self.failed_sign_in({f"pidof {PKG}": (1, "")})
        self.assertEqual(self.part(message, "exit info"), "nothing matched")
        self.assertEqual(self.part(message, "process log"), "nothing matched")

    def test_an_exit_info_or_a_log_that_cannot_be_read_is_said_to_be(self) -> None:
        outputs = dict(self.DEAD, **{EXIT_INFO_COMMAND: (255, "adb: device offline\n"), "logcat -d": (255, "logcat: read failed\n")})
        message, _ = self.failed_sign_in(outputs)
        self.assertEqual(self.part(message, "exit info"), "failed (exit 255: adb: device offline)")
        self.assertEqual(self.part(message, "process log"), "failed (exit 255: logcat: read failed)")
        timeout = dict(self.DEAD, **{EXIT_INFO_COMMAND: (0, "*** SERVICE 'activity' DUMP TIMEOUT (10000ms) EXPIRED ***\n")})
        self.assertIn("DUMP TIMEOUT", self.part(self.failed_sign_in(timeout)[0], "exit info"))

    def test_the_newest_records_and_the_latest_lines_are_kept_and_each_is_cut(self) -> None:
        records = "".join(f"          process={PKG} reason={i} (OTHER) {'r' * 1000}\n" for i in range(50))
        log = "".join(f"I ActivityManager: Killing {i}:{PKG}/u0a1 end{i:02} {'x' * 1000}\n" for i in range(50))
        message, _ = self.failed_sign_in(dict(self.DEAD, **{EXIT_INFO_COMMAND: (0, records), "logcat -d": (0, log)}))
        kept_records = self.part(message, "exit info").split(" / ")
        kept_lines = self.part(message, "process log").split(" / ")
        self.assertEqual(len(kept_records), sm.EXIT_LINES)  # exit-info lists the newest first
        self.assertIn("reason=0 (", kept_records[0])
        self.assertEqual(len(kept_lines), sm.PROCESS_LOG_LINES)
        self.assertIn("end49", kept_lines[-1])
        self.assertLessEqual(max(map(len, kept_records + kept_lines)), sm.DEATH_CHARS)

    def test_the_script_finds_what_it_imports_when_run_isolated(self) -> None:
        script = str(Path(sm.__file__).resolve())
        done = subprocess.run([sys.executable, "-I", script, "--help"], capture_output=True, text=True, timeout=60, check=False)
        self.assertEqual(done.returncode, 0, done.stderr)


if __name__ == "__main__":
    unittest.main()
