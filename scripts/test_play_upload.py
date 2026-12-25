"""Tests for scripts/play_upload.py (M6-02, owner decision 7436548042): upload an AAB to the Play internal track through the Play
Developer API. Runs against a fake of the API on 127.0.0.1 (a local http.server, reached without a proxy); nothing leaves the machine.
Run: python3 -I scripts/test_play_upload.py"""

import contextlib
import io
import json
import re
import subprocess
import sys
import tempfile
import threading
import unittest
import unittest.mock
import urllib.error
import urllib.parse
import urllib.request
from collections.abc import Callable
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, NoReturn

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import play_upload as p  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

TOKEN = "fake-play-T0KEN_value"  # no real provider prefix, so no secret scanner pattern matches it
PKG = "dk.bjarkebjarke.tally"
EDIT = "1234567890"
AAB = b"PK\x03\x04" + bytes(range(256)) * 8
BASE = f"/androidpublisher/v3/applications/{PKG}/edits"
DRAFT = "Only releases with status draft may be created on draft app."


def error_body(code: int, message: str) -> bytes:
    return json.dumps({"error": {"code": code, "message": message, "status": "FAILED_PRECONDITION"}}).encode()


def on_track(*codes: object, **over: object) -> bytes:
    """The answer to a read of the internal track: one completed release with these version codes, or none."""
    releases = {"releases": [{"versionCodes": list(codes), "status": "completed"}]} if codes else {}
    return json.dumps({"track": "internal", **releases, **over}).encode()


Reply = tuple[int, bytes] | tuple[int, bytes, dict[str, str]]  # (status, body[, headers])


class FakePlay:
    """The six Play Developer API calls the script makes. `replies` maps a call name to (status, body bytes[, headers])."""

    CALLS = (
        ("POST", re.compile(rf"{re.escape(BASE)}"), "insert"),
        ("POST", re.compile(rf"/upload{re.escape(BASE)}/{EDIT}/bundles"), "upload"),
        ("GET", re.compile(rf"{re.escape(BASE)}/{EDIT}/tracks/internal"), "current"),
        ("PUT", re.compile(rf"{re.escape(BASE)}/{EDIT}/tracks/internal"), "track"),
        ("POST", re.compile(rf"{re.escape(BASE)}/{EDIT}:commit"), "commit"),
        ("DELETE", re.compile(rf"{re.escape(BASE)}/{EDIT}"), "delete"),
    )

    def __init__(self, version_code: int = 42, **replies: Reply) -> None:
        self.seen: list[dict[str, Any]] = []
        self.replies: dict[str, Reply] = {
            "insert": (200, json.dumps({"id": EDIT, "expiryTimeSeconds": "1765000000"}).encode()),
            "upload": (200, json.dumps({"versionCode": version_code, "sha1": "a", "sha256": "b"}).encode()),
            "current": (200, on_track("41")),
            "track": (200, json.dumps({"track": "internal"}).encode()),
            "commit": (200, json.dumps({"id": EDIT}).encode()),
            "delete": (204, b""),
        }
        self.replies.update(replies)
        fake = self

        class Handler(BaseHTTPRequestHandler):
            def handle_any(self) -> None:
                url = urllib.parse.urlsplit(self.path)
                body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
                name = next((n for m, rx, n in FakePlay.CALLS if m == self.command and rx.fullmatch(url.path)), "unknown")
                fake.seen.append(
                    {
                        "call": name,
                        "query": urllib.parse.parse_qs(url.query),
                        "auth": self.headers.get("Authorization"),
                        "type": self.headers.get("Content-Type"),
                        "body": body,
                    }
                )
                status, payload, *headers = fake.replies.get(name, (404, error_body(404, "no such call")))
                self.send_response(status)
                sent = {"Content-Length": str(len(payload)), **(headers[0] if headers else {})}
                for k, v in sent.items():
                    self.send_header(k, v)
                self.end_headers()
                self.wfile.write(payload)

            do_GET = do_POST = do_PUT = do_DELETE = handle_any

            def log_message(self, *args: object) -> None:
                pass

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.url = f"http://127.0.0.1:{self.server.server_address[1]}"
        threading.Thread(target=self.server.serve_forever, kwargs={"poll_interval": 0.02}, daemon=True).start()

    def close(self) -> None:
        self.server.shutdown()
        self.server.server_close()

    def calls(self) -> list[str]:
        return [s["call"] for s in self.seen]


NO_PROXY = urllib.request.build_opener(urllib.request.ProxyHandler({})).open


class Upload(unittest.TestCase):
    def fake(self, **kw: Any) -> FakePlay:
        fake = FakePlay(**kw)
        self.addCleanup(fake.close)
        return fake

    def aab(self, data: bytes | None = AAB, name: str = "app-release.aab") -> str:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        path = Path(tmp.name) / name
        if data is not None:
            path.write_bytes(data)
        return str(path)

    def run_main(
        self, fake: FakePlay | None, argv: list[str] | None = None, env: dict[str, str] | None = None, opener: Callable[..., Any] | None = None
    ) -> tuple[int, str]:
        out, err = io.StringIO(), io.StringIO()
        env = {"PLAY_ACCESS_TOKEN": TOKEN} if env is None else env
        url = fake.url if fake else "http://127.0.0.1:9"
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = p.main(
                ["--aab", self.aab()] if argv is None else argv,
                env,
                opener or NO_PROXY,
                api=url + "/androidpublisher/v3/",
                upload=url + "/upload/androidpublisher/v3/",
            )
        text = out.getvalue() + err.getvalue()
        self.assertNotIn(TOKEN, text)
        self.assertNotIn("Traceback", text)
        return code, text

    def test_success_opens_an_edit_uploads_sets_the_internal_track_and_commits(self) -> None:
        fake = self.fake(version_code=2100000000)  # the largest Play accepts
        code, out = self.run_main(fake)
        self.assertEqual((code, fake.calls()), (0, ["insert", "upload", "current", "track", "commit"]), out)
        self.assertTrue(all(s["auth"] == f"Bearer {TOKEN}" for s in fake.seen), fake.seen)
        upload = fake.seen[1]
        self.assertEqual((upload["body"], upload["type"], upload["query"]), (AAB, "application/octet-stream", {"uploadType": ["media"]}))
        self.assertEqual(json.loads(fake.seen[3]["body"]), {"track": "internal", "releases": [{"versionCodes": ["2100000000"], "status": "completed"}]})
        self.assertEqual([(s["body"], s["type"]) for s in (fake.seen[0], fake.seen[4])], [(b"{}", "application/json"), (b"", None)])
        self.assertEqual(fake.seen[3]["type"], "application/json")
        self.assertIn("version code 2100000000 of dk.bjarkebjarke.tally is on the internal track", out)

    def test_a_failure_after_the_edit_opened_deletes_it_and_reports_status_and_message(self) -> None:
        steps = ["upload", "current", "track", "commit"]
        for step in steps:
            with self.subTest(step):
                fake = self.fake(**{step: (403, error_body(403, f"The caller has no permission for {step}."))})
                code, out = self.run_main(fake)
                self.assertNotEqual(code, 0)
                self.assertEqual(fake.calls(), ["insert", *steps[: steps.index(step) + 1], "delete"])
                self.assertIn("HTTP 403", out)
                self.assertIn(f"The caller has no permission for {step}.", out)
                self.assertIn(f"edit {EDIT} deleted, nothing was released", out)
                self.assertNotIn("not deleted", out)

    def test_a_failed_insert_has_no_edit_to_delete(self) -> None:
        fake = self.fake(insert=(404, error_body(404, "Package not found: dk.bjarkebjarke.tally.")))
        code, out = self.run_main(fake)
        self.assertEqual((code, fake.calls()), (1, ["insert"]))
        self.assertIn("HTTP 404 on open edit: Package not found", out)

    def test_a_failed_delete_says_whether_the_commit_may_have_landed(self) -> None:
        cut: Reply = (200, b"{", {"Content-Length": "9"})  # an answer cut short: no status to go by
        gone: Reply = (404, error_body(404, "This Edit has been deleted."))
        failed: Reply = (500, error_body(500, "Delete failed."))
        for replies, landed in (
            ({"commit": (400, error_body(400, "Backend refused.")), "delete": failed}, False),
            ({"track": cut, "delete": gone}, False),
            ({"commit": cut, "delete": gone}, True),
            ({"commit": (500, error_body(500, "Backend error.")), "delete": gone}, True),
        ):
            with self.subTest(replies):
                fake = self.fake(**replies)
                code, out = self.run_main(fake)
                self.assertEqual((code, fake.calls()[-1]), (1, "delete"), out)
                self.assertIn(f"HTTP {replies['delete'][0]} on delete edit", out)
                self.assertIn(f"edit {EDIT} not deleted", out)
                self.assertEqual(("check Play Console for version code 42" in out, "Play drops an uncommitted edit" in out), (landed, not landed))

    def test_the_draft_app_refusal_names_the_owner_order(self) -> None:
        for step in ("track", "commit"):
            with self.subTest(step):
                code, out = self.run_main(self.fake(**{step: (400, error_body(400, DRAFT))}))
                self.assertEqual(code, 1)
                for word in (DRAFT, "M6-O7", "M6-O8"):
                    self.assertIn(word, out)
        clean = self.fake(track=(400, error_body(400, "Version code 3 has already been used.")))
        self.assertNotIn("M6-O8", self.run_main(clean)[1])

    def test_the_token_is_redacted_from_google_messages(self) -> None:
        fake = self.fake(upload=(401, error_body(401, f"Invalid Credentials for Bearer {TOKEN}.")))
        code, out = self.run_main(fake)  # run_main asserts the token is absent
        self.assertEqual(code, 1)
        self.assertIn("Invalid Credentials", out)

    def test_an_unusual_error_body_still_gives_one_line_per_problem(self) -> None:
        for body in (
            b"<html><body>Bad Gateway</body></html>",
            b"",
            b"{}",
            b'{"error": "x"}',
            b'{"error": {"message": 7}}',
            b"\xff\xfe",
            error_body(400, "line one\nline two " + "x" * 2000),
        ):
            with self.subTest(body[:30]):
                code, out = self.run_main(self.fake(upload=(502, body)))
                self.assertEqual(code, 1)
                self.assertIn("HTTP 502", out)
                self.assertTrue(all(len(line) < 800 for line in out.splitlines()), out)
                self.assertNotIn("line one\nline two", out)

    def test_bad_api_answers_fail_and_delete_the_edit(self) -> None:
        for vc in (None, 0, -1, "17", 2100000001, True, 1.5):
            with self.subTest(version_code=vc):
                body = json.dumps({} if vc is None else {"versionCode": vc}).encode()
                fake = self.fake(upload=(200, body))
                self.assertEqual((self.run_main(fake)[0], fake.calls()), (1, ["insert", "upload", "delete"]))
        for body in (b"not json", b"[]", b"{}", json.dumps({"id": "../x"}).encode(), json.dumps({"id": 5}).encode(), json.dumps({"id": ""}).encode()):
            with self.subTest(insert=body):
                fake = self.fake(insert=(200, body))
                self.assertEqual((self.run_main(fake)[0], fake.calls()), (1, ["insert"]))

    # trace: M2-137
    def test_an_upload_never_goes_backwards_in_version_code(self) -> None:
        # M2-137: a re-run of an older run (its CI went green late) must not replace a newer build that testers already have.
        several = json.dumps({"track": "internal", "releases": [{"versionCodes": ["3"]}, {"status": "draft"}, {"versionCodes": ["9", "43"]}]}).encode()
        for current, highest in ((on_track("43"), 43), (on_track("42"), 42), (on_track("7", "100"), 100), (several, 43)):
            with self.subTest(current):
                fake = self.fake(current=(200, current))
                code, out = self.run_main(fake)
                self.assertEqual((code, fake.calls()), (1, ["insert", "upload", "current", "delete"]), out)
                self.assertIn(f"version code 42 is not above {highest}", out)
                self.assertIn("nothing was released", out)

    def test_a_lower_or_no_code_on_the_track_lets_the_upload_through(self) -> None:
        for current in (on_track(), on_track("41"), on_track("9"), on_track(releases=[]), on_track(releases=[{"status": "draft"}])):
            with self.subTest(current):
                fake = self.fake(current=(200, current))
                self.assertEqual((self.run_main(fake)[0], fake.calls()[-1]), (0, "commit"))

    def test_a_track_that_cannot_be_read_releases_nothing(self) -> None:
        bad = (b"", b"{}", b"[]", b"not json", on_track(track="production"), on_track(releases=None), on_track(releases={}), on_track(releases=["x"]))
        for current in (*bad, on_track(releases=[{"versionCodes": "43"}]), on_track("x"), on_track(43), on_track("-1"), on_track("")):
            with self.subTest(current):
                fake = self.fake(current=(200, current))
                code, out = self.run_main(fake)
                self.assertEqual((code, fake.calls()), (1, ["insert", "upload", "current", "delete"]), out)

    def test_a_redirect_is_not_followed_and_the_token_goes_nowhere_else(self) -> None:
        elsewhere = self.fake()
        fake = self.fake(upload=(302, b"", {"Location": elsewhere.url + "/collect"}))
        code, out = self.run_main(fake, opener=p.opener(urllib.request.ProxyHandler({})))
        self.assertEqual((code, fake.calls(), elsewhere.seen), (1, ["insert", "upload", "delete"], []), out)
        self.assertIn("HTTP 302", out)

    def test_a_broken_answer_deletes_the_edit_without_a_traceback(self) -> None:
        for step, calls in (("upload", ["insert", "upload", "delete"]), ("track", ["insert", "upload", "current", "track", "delete"])):
            with self.subTest(step):
                fake = self.fake(**{step: (200, b'{"versionCode": 1', {"Content-Length": "100"})})  # 15 of 100 bytes, then closed
                code, out = self.run_main(fake)
                self.assertEqual((code, fake.calls()), (1, calls), out)
                self.assertIn("IncompleteRead", out)

    def test_network_errors_become_one_line(self) -> None:
        code, out = self.run_main(None)  # nothing listens on port 9
        self.assertTrue(code == 1 and "URLError" in out, out)

    def test_every_request_has_a_timeout(self) -> None:
        seen = []

        def opener(req: urllib.request.Request, timeout: float) -> Any:
            seen.append(timeout)
            return NO_PROXY(req, timeout=timeout)

        self.assertEqual(self.run_main(self.fake(), opener=opener)[0], 0)
        self.assertEqual(seen, [p.TIMEOUT, p.UPLOAD_TIMEOUT, p.TIMEOUT, p.TIMEOUT, p.TIMEOUT])
        self.assertTrue(0 < p.TIMEOUT <= p.UPLOAD_TIMEOUT <= 900)

    def test_a_missing_or_bad_token_sends_nothing(self) -> None:
        for env in (
            {},
            {"PLAY_ACCESS_TOKEN": ""},
            {"PLAY_ACCESS_TOKEN": "a b"},
            {"PLAY_ACCESS_TOKEN": "a\nb"},
            {"PLAY_ACCESS_TOKEN": "tøken"},
            {"OTHER_TOKEN": TOKEN},
        ):
            with self.subTest(env):
                fake = self.fake()
                code, out = self.run_main(fake, env=env)
                self.assertEqual((code, fake.calls()), (1, []))
                self.assertIn("PLAY_ACCESS_TOKEN", out)
                self.assertNotIn("tøken", out)

    def test_the_token_is_never_an_argument(self) -> None:
        fake = self.fake()
        for extra in (["--token", TOKEN], ["--access-token", TOKEN], [TOKEN]):
            with self.subTest(extra[0]):
                err = io.StringIO()
                with contextlib.redirect_stderr(err), self.assertRaises(SystemExit) as ctx:
                    p.main(["--aab", self.aab()] + extra, {}, NO_PROXY, api=fake.url + "/", upload=fake.url + "/")
                self.assertEqual(ctx.exception.code, 2)
                self.assertNotIn(TOKEN, err.getvalue())
        self.assertEqual(fake.calls(), [])

    def test_a_bad_bundle_sends_nothing(self) -> None:
        for data, name in ((None, "missing.aab"), (b"", "empty.aab"), (b"not a zip", "text.aab"), (AAB, "app.apk")):
            with self.subTest(name):
                fake = self.fake()
                code, out = self.run_main(fake, argv=["--aab", self.aab(data, name)])
                self.assertEqual((code, fake.calls()), (1, []), out)
                self.assertIn(name, out)
        fake = self.fake()
        code, out = self.run_main(fake, argv=["--aab", tempfile.gettempdir()])
        self.assertEqual((code, fake.calls()), (1, []), out)


class Constants(unittest.TestCase):
    def test_the_package_is_the_apps_application_id(self) -> None:
        gradle = (ROOT / "app" / "build.gradle.kts").read_text(encoding="utf-8")
        self.assertEqual((re.findall(r'applicationId = "([^"]+)"', gradle), p.PACKAGE), ([PKG], PKG))

    def test_the_real_endpoints_are_googles_over_https(self) -> None:
        self.assertEqual(p.API, "https://androidpublisher.googleapis.com/androidpublisher/v3/")
        self.assertEqual(p.UPLOAD, "https://androidpublisher.googleapis.com/upload/androidpublisher/v3/")
        self.assertEqual((p.TRACK, p.TOKEN_ENV, p.MAX_VERSION_CODE), ("internal", "PLAY_ACCESS_TOKEN", 2100000000))

    def test_main_defaults_to_the_real_endpoints(self) -> None:
        sent = []

        def opener(req: urllib.request.Request, timeout: float) -> NoReturn:
            sent.append(req.full_url)
            raise urllib.error.URLError("offline")

        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(p.main(["--aab", str(Path(__file__))], {"PLAY_ACCESS_TOKEN": "t"}, opener), 1)  # not an .aab: no request
        with tempfile.TemporaryDirectory() as tmp, contextlib.redirect_stderr(io.StringIO()):
            aab = Path(tmp) / "app.aab"
            aab.write_bytes(AAB)
            self.assertEqual(p.main(["--aab", str(aab)], {"PLAY_ACCESS_TOKEN": "t"}, opener), 1)
        self.assertEqual(sent, [f"{p.API}applications/{PKG}/edits"])

    def test_help_runs_without_network(self) -> None:
        res = subprocess.run(
            [sys.executable, "-I", str(ROOT / "scripts" / "play_upload.py"), "--help"],
            capture_output=True,
            text=True,
            timeout=60,
            env={"PATH": "/usr/bin:/bin"},
        )
        self.assertEqual(res.returncode, 0, res.stderr)
        self.assertIn("--aab", res.stdout)
        self.assertIn("PLAY_ACCESS_TOKEN", res.stdout)


class Wiring(unittest.TestCase):
    CMD = "python3 -I scripts/test_play_upload.py"

    def test_verify_sh_runs_these_tests(self) -> None:
        lines = (ROOT / "scripts" / "verify.sh").read_text(encoding="utf-8").splitlines()
        self.assertIn(f"step play-upload-tests {self.CMD}", lines)

    def test_the_ci_tasks_job_runs_these_tests(self) -> None:
        ci = yaml_load.safe_load(ci_jobs.expand((ROOT / ".github" / "workflows" / "ci.yml").read_text(encoding="utf-8")))
        self.assertIn(self.CMD, [s.get("run") for s in ci["jobs"]["tasks"]["steps"]])


if __name__ == "__main__":
    unittest.main()
