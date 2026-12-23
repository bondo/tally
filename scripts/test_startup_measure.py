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
import sys
import tempfile
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import startup_measure as sm  # noqa: E402  # justified: must follow the sys.path insert above

PKG = "dk.bjarkebjarke.tally"


class FakeSuite:
    """Auth and Firestore emulator REST, in memory: the calls seeding and the marker check make, and the headers they must send."""

    def __init__(self):
        self.users = {}
        self.docs = {}
        self.requests = []
        suite = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def _body(self):
                n = int(self.headers.get("Content-Length") or 0)
                return json.loads(self.rfile.read(n) or b"{}")

            def _send(self, code, obj):
                data = json.dumps(obj).encode()
                self.send_response(code)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def _handle(self, method):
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

            def do_POST(self):
                self._handle("POST")

            def do_PATCH(self):
                self._handle("PATCH")

            def do_GET(self):
                self._handle("GET")

            def do_DELETE(self):
                self._handle("DELETE")

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.url = f"http://127.0.0.1:{self.server.server_address[1]}"
        threading.Thread(target=self.server.serve_forever, kwargs={"poll_interval": 0.01}, daemon=True).start()  # close() waits one poll

    def close(self):
        self.server.shutdown()
        self.server.server_close()


# trace: M2-195
class FakeSuiteClose(unittest.TestCase):
    """M2-195: every test that uses the fake suite stops it, so stopping it must not wait for a slow poll."""

    def test_closing_the_fake_suite_does_not_wait_half_a_second(self):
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


def node(tag, x):
    return f'<node resource-id="{tag}" bounds="[{x},100][{x + 50},200]" />'


class FakeDevice:
    """adb over a list of arguments: a screen machine for sign-in and the start commands. `on_start` runs for every `am start`."""

    def __init__(self, suite=None, drawn=None, owner_path=True, fully_drawn_missing_at=(), typed_ok=True, signin_deletes_marker=True, cold_start_deletes=True):
        self.calls = []
        self.screen = "welcome"
        self.fields = {}
        self.focus = None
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

    TAGS = {"signin_email_button": 10, "email_signin_email": 210, "email_signin_password": 410, "email_signin_button": 610, "home": 810}

    def __call__(self, args):
        self.calls.append(list(args))
        joined = " ".join(args)
        if "uiautomator dump" in joined:
            if self.fail_next_dump:
                self.fail_next_dump = False
                return 1, "ERROR: null root node returned by UiTestAutomationBridge."
            tags = {"welcome": ["signin_email_button"], "email": ["email_signin_email", "email_signin_password", "email_signin_button"]}
            xml = "".join(node(t, self.TAGS[t]) for t in tags.get(self.screen, [])) if self.screen != "home" or not self.owner_path else node("home", 810)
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
                self.fail_next_dump = self.fail_dump_after_tap
            return 0, ""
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

    def drop_markers(self):
        if self.suite is not None:
            self.suite.docs = {k: v for k, v in self.suite.docs.items() if "/removed/" not in k}

    def known_email(self):
        return self.fields.get("email_signin_email") in {u["email"] for u in self.suite.users.values()}

    def has(self, text):
        return any(text in " ".join(c) for c in self.calls)


class Clock:
    def __init__(self):
        self.now = 0.0

    def time(self):
        return self.now

    def sleep(self, s):
        self.now += s


class Parse(unittest.TestCase):
    def test_total_time(self):
        self.assertEqual(sm.parse_total_time("Status: ok\nTotalTime: 1234\nWaitTime: 1300\n"), 1234)

    def test_total_time_missing(self):
        self.assertIsNone(sm.parse_total_time("Error: Activity not started"))

    def test_fully_drawn_forms(self):
        line = f"I ActivityTaskManager: Fully drawn {PKG}/.MainActivity: "
        self.assertEqual(sm.parse_fully_drawn(line + "+1s234ms"), 1234)
        self.assertEqual(sm.parse_fully_drawn(line + "+987ms"), 987)
        self.assertEqual(sm.parse_fully_drawn(line + "+2s0ms"), 2000)
        self.assertEqual(sm.parse_fully_drawn(line + "+1m2s3ms"), 62003)

    def test_fully_drawn_ignores_other_packages_and_lines(self):
        self.assertIsNone(sm.parse_fully_drawn("I ActivityTaskManager: Fully drawn other.app/.Main: +1s0ms"))
        self.assertIsNone(sm.parse_fully_drawn(f"I ActivityTaskManager: Displayed {PKG}/.MainActivity: +1s0ms"))
        self.assertIsNone(sm.parse_fully_drawn(""))


class Summary(unittest.TestCase):
    def test_median_min_max_of_the_runs_after_the_first(self):
        runs = [{"ok": True, "total_time_ms": t, "fully_drawn_ms": t * 2} for t in (9999, 5, 1, 3, 2, 4, 6, 7, 8, 9)]
        s = sm.summarize(runs)
        self.assertEqual(s["total_time_ms"], {"median": 5, "min": 1, "max": 9})
        self.assertEqual(s["fully_drawn_ms"], {"median": 10, "min": 2, "max": 18})
        self.assertEqual(s["counted_runs"], 9)
        self.assertEqual(s["failed_runs"], 0)

    def test_median_of_an_even_count_is_whole_numbers(self):
        runs = [{"ok": True, "total_time_ms": t, "fully_drawn_ms": t} for t in (0, 1, 2, 4, 8)]
        self.assertEqual(sm.summarize(runs)["total_time_ms"]["median"], 3)

    def test_a_failed_run_is_counted_never_dropped(self):
        runs = [
            {"ok": True, "total_time_ms": 1, "fully_drawn_ms": 1},
            {"ok": False, "error": "no Fully drawn"},
            {"ok": True, "total_time_ms": 3, "fully_drawn_ms": 3},
        ]
        s = sm.summarize(runs)
        self.assertEqual(s["failed_runs"], 1)
        self.assertEqual(s["counted_runs"], 1)

    def test_a_failed_first_run_is_not_a_failure_of_the_figures_but_is_still_listed(self):
        runs = [{"ok": False, "error": "x"}, {"ok": True, "total_time_ms": 1, "fully_drawn_ms": 1}]
        s = sm.summarize(runs)
        self.assertEqual(s["failed_runs"], 0)
        self.assertEqual(runs[0]["ok"], False)

    def test_no_good_run_gives_no_figures(self):
        s = sm.summarize([{"ok": True, "total_time_ms": 1, "fully_drawn_ms": 1}, {"ok": False, "error": "x"}])
        self.assertIsNone(s["total_time_ms"])
        self.assertEqual(s["failed_runs"], 1)


class Seeding(unittest.TestCase):
    def setUp(self):
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")

    def test_owner_is_seeded_with_everything_the_slow_path_needs(self):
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

    def test_marker_is_for_a_uid_that_is_not_a_member(self):
        seed = self.emu.seed_owner()
        self.assertNotEqual(seed.marker_uid, seed.uid)
        self.assertIn(f"households/{seed.household_id}/removed/{seed.marker_uid}", self.suite.docs)
        self.assertNotIn(f"households/{seed.household_id}/members/{seed.marker_uid}", self.suite.docs)

    def test_admin_calls_carry_the_owner_bearer(self):
        self.emu.seed_owner()
        self.assertTrue(all(auth == "Bearer owner" for method, path, auth, body in self.suite.requests if "signUp" not in path))

    def test_marker_check_and_reseed(self):
        seed = self.emu.seed_owner()
        self.assertTrue(self.emu.marker_exists(seed))
        self.suite.docs.clear()
        self.assertFalse(self.emu.marker_exists(seed))
        self.emu.seed_marker(seed)
        self.assertTrue(self.emu.marker_exists(seed))

    def test_a_refused_call_fails_loudly(self):
        emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally", admin_token="wrong")
        with self.assertRaises(sm.MeasureError):
            emu.seed_owner()

    def test_an_unreachable_suite_fails_loudly(self):
        emu = sm.Emulators("http://127.0.0.1:1", "http://127.0.0.1:1", "demo-tally")
        with self.assertRaises(sm.MeasureError):
            emu.seed_owner()


class SignIn(unittest.TestCase):
    def setUp(self):
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")
        self.seed = self.emu.seed_owner()
        self.clock = Clock()

    def test_signs_in_through_the_real_screens(self):
        device = FakeDevice(self.suite)
        sm.sign_in(sm.Adb(device), self.seed, PKG, self.clock.sleep, self.clock.time)
        self.assertTrue(device.signed_in)
        self.assertEqual(device.fields["email_signin_email"], self.seed.email)
        self.assertEqual(device.fields["email_signin_password"], self.seed.password)

    def test_a_screen_that_never_shows_the_sign_in_button_fails(self):
        device = FakeDevice(self.suite)
        device.screen = "blank"
        with self.assertRaises(sm.MeasureError):
            sm.sign_in(sm.Adb(device), self.seed, PKG, self.clock.sleep, self.clock.time)

    def test_a_rejected_sign_in_fails(self):
        device = FakeDevice(self.suite, typed_ok=False)
        with self.assertRaises(sm.MeasureError):
            sm.sign_in(sm.Adb(device), self.seed, PKG, self.clock.sleep, self.clock.time)

    def test_a_failed_dump_after_the_tap_is_not_read_as_signed_in(self):
        device = FakeDevice(self.suite, typed_ok=False)
        device.fail_dump_after_tap = True
        with self.assertRaises(sm.MeasureError):
            sm.sign_in(sm.Adb(device), self.seed, PKG, self.clock.sleep, self.clock.time)
        self.assertFalse(device.signed_in)

    def test_text_with_spaces_or_shell_characters_is_escaped_for_input_text(self):
        self.assertEqual(sm.input_text_arg("a b&c"), "a%sb\\&c")


class OneRun(unittest.TestCase):
    def setUp(self):
        self.clock = Clock()

    def run_once(self, device):
        return sm.run_once(sm.Adb(device), PKG, self.clock.sleep, self.clock.time)

    def test_the_command_order_is_force_stop_reset_clear_start(self):
        device = FakeDevice()
        device.signed_in = True
        self.run_once(device)
        words = [" ".join(c) for c in device.calls]
        order = [next(i for i, w in enumerate(words) if key in w) for key in ("force-stop", "compile --reset", "logcat -c", "am start -W")]
        self.assertEqual(order, sorted(order))
        self.assertTrue(device.has(f"compile --reset {PKG}"))

    def test_reads_total_time_and_fully_drawn(self):
        device = FakeDevice(drawn=[(700, 1500)])
        device.signed_in = True
        self.assertEqual(self.run_once(device), {"ok": True, "total_time_ms": 700, "fully_drawn_ms": 1500})

    def test_no_fully_drawn_within_30_s_is_a_failed_run(self):
        device = FakeDevice(fully_drawn_missing_at=(0,))
        device.signed_in = True
        run = self.run_once(device)
        self.assertFalse(run["ok"])
        self.assertIn("Fully drawn", run["error"])
        self.assertGreaterEqual(self.clock.now, 30)

    def test_a_failing_compile_reset_is_a_failed_run(self):
        base = FakeDevice()

        def device(args):
            return (1, "Error") if "compile --reset" in " ".join(args) else base(args)

        run = self.run_once(device)
        self.assertFalse(run["ok"])


class OneSet(unittest.TestCase):
    def setUp(self):
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")
        self.clock = Clock()

    def run_set(self, device, runs=10):
        return sm.measure_set(sm.Adb(device), self.emu, "apk/benchmark.apk", PKG, "P", runs, self.clock.sleep, self.clock.time)

    def test_a_set_installs_signs_in_runs_and_reports_json(self):
        device = FakeDevice(self.suite)
        result = self.run_set(device)
        self.assertTrue(device.has("install"))
        self.assertTrue(device.signed_in)
        self.assertEqual(len(result["runs"]), 10)
        self.assertEqual(result["set"], "P")
        self.assertEqual(result["summary"]["counted_runs"], 9)
        self.assertEqual(result["summary"]["total_time_ms"], {"median": 505, "min": 501, "max": 509})
        json.dumps(result)

    def test_the_marker_is_reseeded_before_the_set_and_gone_after_the_warm_up(self):
        device = FakeDevice(self.suite)
        self.run_set(device)
        self.assertFalse(any("/removed/" in k for k in self.suite.docs))
        puts = [path for method, path, auth, body in self.suite.requests if method == "PATCH" and "/removed/" in path]
        self.assertGreaterEqual(len(puts), 2)

    def test_a_set_that_took_a_faster_path_fails(self):
        device = FakeDevice(self.suite, owner_path=False)
        with self.assertRaises(sm.SetFailed) as ctx:
            self.run_set(device)
        self.assertIn("owner path", str(ctx.exception))

    def test_a_set_whose_marker_survives_the_warm_up_fails(self):
        # The fake app never deletes the marker: every start puts back what the base fake removed.
        class Lazy(FakeDevice):
            def __call__(inner, args):
                saved = dict(self.suite.docs)
                out = super().__call__(args)
                if "am start" in " ".join(args):
                    self.suite.docs.update({k: v for k, v in saved.items() if "/removed/" in k})
                return out

        with self.assertRaises(sm.SetFailed) as ctx:
            self.run_set(Lazy(self.suite))
        self.assertIn("marker", str(ctx.exception))
        self.assertGreaterEqual(self.clock.now, 30)

    def test_a_sign_in_marker_delete_that_lands_late_fails_the_set(self):
        # The sign-in's own delete only lands at the next force-stop, and no cold start deletes anything. Re-seeding at once would let
        # check (2) pass vacuously; waiting for the delete first (and then force-stopping) must fail the set instead.
        class LateDelete(FakeDevice):
            def __call__(inner, args):
                if "force-stop" in " ".join(args) and inner.signed_in:
                    inner.drop_markers()
                return super().__call__(args)

        device = LateDelete(self.suite, signin_deletes_marker=False, cold_start_deletes=False)
        with self.assertRaises(sm.MeasureError) as ctx:
            self.run_set(device)
        self.assertIn("marker", str(ctx.exception))
        self.assertGreaterEqual(self.clock.now, 30)

    def test_an_install_may_replace_a_newer_version_so_base_and_head_can_alternate(self):
        # M2-61's head is version code 2 and its base 1: installing the base over the head is a downgrade, which `adb install` refuses
        # (INSTALL_FAILED_VERSION_DOWNGRADE) without -d.
        device = FakeDevice(self.suite)
        self.run_set(device)
        install = next(c for c in device.calls if c[0] == "install")
        self.assertIn("-d", install)

    def test_a_failed_install_fails_the_set_before_any_seed(self):
        def device(args):
            return (1, "Failure") if "install" in args else (0, "")

        with self.assertRaises(sm.MeasureError):
            self.run_set(device)
        self.assertEqual(self.suite.users, {})

    def test_a_failed_run_is_reported_in_the_set(self):
        device = FakeDevice(self.suite, fully_drawn_missing_at=(4,))
        result = self.run_set(device)
        self.assertEqual(result["summary"]["failed_runs"], 1)
        self.assertEqual(len(result["runs"]), 10)

    def test_the_warm_up_run_is_not_in_the_figures(self):
        device = FakeDevice(self.suite, drawn=[(99999, 99999)] + [(100, 200)] * 9)
        result = self.run_set(device)
        self.assertEqual(result["summary"]["fully_drawn_ms"], {"median": 200, "min": 200, "max": 200})


class Cli(unittest.TestCase):
    def test_requires_an_apk(self):
        with self.assertRaises(SystemExit):
            sm.parse_args([])

    def test_defaults(self):
        args = sm.parse_args(["--apk", "a.apk"])
        self.assertEqual(args.runs, 10)
        self.assertEqual(args.project, "demo-tally")
        self.assertEqual(args.auth_url, "http://127.0.0.1:9099")
        self.assertEqual(args.firestore_url, "http://127.0.0.1:8080")

    def test_fewer_than_two_runs_is_refused(self):
        with self.assertRaises(SystemExit):
            sm.parse_args(["--apk", "a.apk", "--runs", "1"])


class Entry(unittest.TestCase):
    def setUp(self):
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.clock = Clock()
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def main(self, device, *extra, out_args=True, stdout=None):
        emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")
        out = Path(self.tmp.name) / "figures.json"
        fake_time = SimpleNamespace(sleep=self.clock.sleep, monotonic=self.clock.time)
        err = io.StringIO()
        self.runner_args = []

        def runner(adb, serial):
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

    def test_a_good_set_exits_0_and_writes_the_json(self):
        code, out, _ = self.main(FakeDevice(self.suite))
        self.assertEqual(code, 0)
        self.assertEqual(json.loads(out.read_text())["sets"][0]["set"], "P")

    def test_adb_and_serial_given_to_main_reach_the_runner(self):
        self.main(FakeDevice(self.suite), "--adb", "myadb", "--serial", "SER1")
        self.assertEqual(self.runner_args, [("myadb", "SER1")])

    def test_without_out_the_json_goes_to_stdout(self):
        printed = io.StringIO()
        code, out, _ = self.main(FakeDevice(self.suite), out_args=False, stdout=printed)
        self.assertEqual(code, 0)
        self.assertFalse(out.exists())
        self.assertEqual(json.loads(printed.getvalue())["sets"][0]["set"], "P")

    def test_a_failed_install_exits_1_with_a_message_and_no_file(self):
        code, out, err = self.main(lambda args: (1, "Failure") if "install" in args else (0, ""))
        self.assertEqual(code, 1)
        self.assertIn("adb install failed", err)
        self.assertFalse(out.exists())

    def test_a_set_that_took_a_faster_path_exits_1(self):
        code, out, err = self.main(FakeDevice(self.suite, owner_path=False))
        self.assertEqual(code, 1)
        self.assertIn("owner path", err)

    def test_serial_and_adb_reach_the_runner(self):
        script = Path(self.tmp.name) / "fakeadb"
        script.write_text('#!/bin/sh\necho "$@"\n')
        script.chmod(script.stat().st_mode | stat.S_IXUSR)
        rc, out = sm.subprocess_runner(str(script), "SER1")(["shell", "x"])
        self.assertEqual((rc, out.strip()), (0, "-s SER1 shell x"))
        rc, out = sm.subprocess_runner(str(script), None)(["shell", "x"])
        self.assertEqual(out.strip(), "shell x")

    def test_a_missing_adb_is_255_not_a_crash(self):
        rc, out = sm.subprocess_runner(os.path.join(self.tmp.name, "nope"), None)(["devices"])
        self.assertEqual(rc, 255)
        self.assertTrue(out)


def full_node(rid="", package=PKG, text=""):
    return f'<node text="{text}" resource-id="{rid}" package="{package}" bounds="[0,0][10,10]" />'


def dumped(*nodes):
    return 0, f"<?xml version='1.0'?><hierarchy>{''.join(nodes)}</hierarchy>"


DUMP_ERROR = (137, "ERROR: could not get idle state.\n")


# trace: M2-124
class ScreenInFailures(unittest.TestCase):
    """A wait that fails says what was on screen (#1204): the tags, the packages, a system dialog's title, or that no dump worked."""

    def failure(self, *results):
        """The message of a failed wait for the sign-in button; each dump takes the next result, the last one repeats."""
        left = list(results)
        clock = Clock()

        def runner(args):
            return left.pop(0) if len(left) > 1 else left[0]

        with self.assertRaises(sm.MeasureError) as ctx:
            sm.wait_for(sm.Adb(runner), sm.EMAIL_BUTTON_TAG, clock.sleep, clock.time)
        self.assertEqual(clock.now, sm.SCREEN_WAIT_S)  # the wait is no longer than before
        message = str(ctx.exception)
        self.assertIn("no node tagged 'signin_email_button' within 30 s", message)
        self.assertNotIn("\n", message)
        return message

    def test_the_tags_and_the_package_on_screen_are_listed(self):
        message = self.failure(dumped(full_node("home"), full_node("lists")))
        self.assertIn("tags on screen: home, lists", message)
        self.assertIn(f"packages: {PKG}", message)
        self.assertNotIn("failed", message)
        self.assertNotIn("dialog", message)

    def test_a_screen_without_tags_says_none(self):
        message = self.failure(dumped(full_node()))
        self.assertIn("tags on screen: none", message)
        self.assertIn(f"packages: {PKG}", message)

    def test_a_system_dialog_is_named_by_its_title(self):
        title = full_node("android:id/alertTitle", "android", "System UI isn&apos;t responding")
        message = self.failure(dumped(title, full_node("android:id/aerr_wait", "android", "Wait")))
        self.assertIn('dialog title: "System UI isn\'t responding"', message)
        self.assertIn("android:id/aerr_wait", message)
        self.assertIn("packages: android", message)

    def test_a_dialog_title_stays_on_one_line_and_is_cut(self):
        title = full_node("android:id/alertTitle", "android", "Process system&#10;isn&apos;t " + "x" * 300)
        message = self.failure(dumped(title))  # `failure` asserts that the message has no newline
        self.assertIn("Process system isn't xxx", message)
        self.assertNotIn("x" * 200, message)

    def test_other_text_on_screen_is_not_printed(self):
        message = self.failure(dumped(full_node("email_signin_email", text="owner-1234@example.test")))
        self.assertNotIn("example.test", message)

    def test_tags_are_listed_once_and_a_long_list_is_cut(self):
        nodes = [full_node(f"tag{i:02}") for i in range(30)]
        message = self.failure(dumped(*nodes, *nodes))
        self.assertIn("tag00, tag01", message)
        self.assertEqual(message.count("tag05"), 1)
        self.assertIn("tag19 (+10 more)", message)
        self.assertNotIn("tag20", message)

    def test_when_no_dump_worked_the_dump_error_is_reported_and_no_tags(self):
        message = self.failure(DUMP_ERROR)
        self.assertIn("all 31 uiautomator dumps failed", message)
        self.assertIn("exit 137", message)
        self.assertIn("could not get idle state", message)
        self.assertNotIn("tags on screen", message)

    def test_the_last_dump_that_worked_is_reported_with_the_failed_ones_counted(self):
        message = self.failure(dumped(full_node("old")), dumped(full_node("home")), DUMP_ERROR)
        self.assertIn("tags on screen: home", message)
        self.assertNotIn("old", message)
        self.assertIn("this is the last dump that worked; 29 of 31 dumps failed", message)

    def test_still_on_the_sign_in_screen_lists_its_tags(self):
        suite = FakeSuite()
        self.addCleanup(suite.close)
        seed = sm.Emulators(suite.url, suite.url, "demo-tally").seed_owner()
        clock = Clock()
        with self.assertRaises(sm.MeasureError) as ctx:
            sm.sign_in(sm.Adb(FakeDevice(suite, typed_ok=False)), seed, PKG, clock.sleep, clock.time)
        self.assertIn("still on the email sign-in screen", str(ctx.exception))
        self.assertIn("tags on screen: email_signin_email, email_signin_password, email_signin_button", str(ctx.exception))


if __name__ == "__main__":
    unittest.main()
