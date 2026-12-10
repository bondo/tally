"""Tests for scripts/startup_measure.py, part 1a (M2-43, #713): seeding the owner, parsing, the summary.

Run: python3 -I scripts/test_startup_measure.py

No Firebase: a fake emulator suite (a real HTTP server on loopback that speaks the few Auth and Firestore REST calls the script makes).
"""

import json
import re
import sys
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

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
                m = re.search(r"/documents/(.+)$", path)
                if m:
                    name = m.group(1)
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
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def close(self):
        self.server.shutdown()
        self.server.server_close()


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


if __name__ == "__main__":
    unittest.main()


if __name__ == "__main__":
    unittest.main()
