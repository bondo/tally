"""Tests for scripts/min_version_check.py (M2-78; owner decision 7577984652 items 1 and 2, docs/TESTING.md section 10, step 5 of the
rollout recipe): the rules deploy refuses while the live `config/app.minVersionCode` is below the supported floor's version code.
M2-78.1: it reads the document with the deploy's own token, which App Check enforcement does not reject, and never prints that token.
Runs against a fake HTTP opener; nothing leaves the machine. Run: python3 -I scripts/test_min_version_check.py"""

# trace: M2-78
# trace: M2-78.1

import email.message
import http.client
import io
import json
import sys
import tempfile
import unittest
import unittest.mock
import urllib.error
import urllib.request
from collections.abc import Mapping
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import min_version_check as m  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
PROJECT = "tally-prod-1"
URL = f"https://firestore.googleapis.com/v1/projects/{PROJECT}/databases/(default)/documents/config/app"
SECRET = "SECRET-RESPONSE-BODY-4f1c"  # a marker that must never reach the output
TOKEN = "ya29.SECRET-TOKEN-9b2e"  # neither may this one
ENV = {"RULES_ACCESS_TOKEN": TOKEN}


def doc(value: object) -> dict[str, Any]:
    """What the Firestore REST API returns for config/app with minVersionCode = `value` (a typed Value)."""
    return {"name": f"projects/{PROJECT}/databases/(default)/documents/config/app", "fields": {"minVersionCode": value}}


def integer(n: int) -> dict[str, Any]:
    return doc({"integerValue": str(n)})


class Opener:
    """A fake urlopen: returns `body` (JSON) or raises `error`; remembers the requests."""

    def __init__(self, body: object = None, error: BaseException | None = None) -> None:
        self.body, self.error, self.requests = body, error, []

    def __call__(self, req: urllib.request.Request, timeout: float | None = None) -> io.BytesIO:
        self.requests.append((req, timeout))
        if self.error:
            raise self.error
        return io.BytesIO(self.body if isinstance(self.body, bytes) else json.dumps(self.body).encode())

    requests: list[tuple[urllib.request.Request, float | None]]


def http_error(code: int) -> urllib.error.HTTPError:
    return urllib.error.HTTPError(URL, code, SECRET, email.message.Message(), io.BytesIO(SECRET.encode()))


class Run(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def floor(self, text: object) -> str:
        path = Path(self.tmp.name) / "floor.json"
        path.write_text(text if isinstance(text, str) else json.dumps(text))
        return str(path)

    def run_main(self, opener: Opener, floor: str | None = None, project: str = PROJECT, env: Mapping[str, str] = ENV) -> tuple[int, str, str]:
        floor = floor if floor is not None else self.floor({"shapeSet": "compat-1", "versionCode": 42})
        out, err = io.StringIO(), io.StringIO()
        with unittest.mock.patch("sys.stdout", out), unittest.mock.patch("sys.stderr", err):
            code = m.main([f"--project={project}", f"--floor={floor}"], env, opener)
        self.assertNotIn(TOKEN, out.getvalue() + err.getvalue())
        return code, out.getvalue(), err.getvalue()

    def refused(self, opener: Opener, floor: str | None = None, project: str = PROJECT, env: Mapping[str, str] = ENV) -> str:
        code, out, err = self.run_main(opener, floor, project, env)
        self.assertEqual(code, 1, (out, err))
        self.assertEqual(out, "")
        self.assertTrue(err.startswith("min_version_check: "), err)
        self.assertNotIn(SECRET, out + err)
        return err


class Passes(Run):
    def test_equal_and_above_the_floor_pass_with_one_line(self) -> None:
        for live in (42, 43, 10**12):
            with self.subTest(live):
                code, out, err = self.run_main(Opener(integer(live)))
                self.assertEqual((code, err), (0, ""))
                self.assertEqual(len(out.splitlines()), 1, out)
                self.assertIn(str(live), out)
                self.assertIn("42", out)

    def test_it_passes_exactly_when_the_live_code_is_not_below_the_floor(self) -> None:
        for floor in (1, 2, 41, 42, 1000):
            for live in (0, 1, 2, 40, 41, 42, 43, 999, 1000, 1001):
                with self.subTest(floor=floor, live=live):
                    code, _, _ = self.run_main(Opener(integer(live)), self.floor({"shapeSet": "compat-1", "versionCode": floor}))
                    self.assertEqual(code, 0 if live >= floor else 1)

    def test_the_read_is_one_get_of_config_app_with_the_token_and_a_timeout(self) -> None:
        opener = Opener(integer(42))
        self.run_main(opener)
        ((req, timeout),) = opener.requests
        self.assertEqual(req.full_url, URL)
        self.assertEqual(req.get_method(), "GET")
        self.assertEqual(req.get_header("Authorization"), f"Bearer {TOKEN}")
        self.assertNotIn("Authorization", req.headers, "a redirect must not carry the token to another host")
        self.assertEqual({k.lower() for k, _ in req.header_items()}, {"accept", "authorization"})
        self.assertNotIn(TOKEN, req.full_url)
        self.assertTrue(timeout and 0 < timeout <= 60)

    def test_a_floor_without_a_version_code_passes_with_a_line_that_says_so_and_reads_nothing(self) -> None:
        opener = Opener(error=AssertionError("no read is needed"))
        code, out, err = self.run_main(opener, self.floor({"shapeSet": "compat-1", "versionCode": None}))
        self.assertEqual((code, err, opener.requests), (0, "", []))
        self.assertEqual(len(out.splitlines()), 1)
        self.assertIn("no version code", out)
        self.assertIn("MO-O21", out)

    def test_the_real_floor_file_is_accepted_whatever_version_code_it_records(self) -> None:
        """R1-01: the live code is far above any floor, so this keeps passing when MO-O21 records a version code."""
        real = ROOT / "firebase/test/compat/floor.json"
        code, out, err = self.run_main(Opener(integer(10**12)), str(real))
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(len(out.splitlines()), 1)
        recorded = json.loads(real.read_text())["versionCode"]
        for floor in (None, 1, 57, 10**9):
            with self.subTest(floor):
                copy = self.floor({**json.loads(real.read_text()), "versionCode": floor})
                self.assertEqual(self.run_main(Opener(integer(10**12)), copy)[0], 0)
        if recorded is not None:
            self.assertEqual(self.run_main(Opener(integer(recorded)), str(real))[0], 0)
            self.refused(Opener(integer(recorded - 1)), str(real))


class Refuses(Run):
    def test_below_the_floor(self) -> None:
        err = self.refused(Opener(integer(41)))
        self.assertIn("41", err)
        self.assertIn("42", err)
        self.assertIn("below", err)

    def test_a_missing_document(self) -> None:
        self.assertIn("404", self.refused(Opener(error=http_error(404))))

    def test_a_document_without_fields_or_without_the_field(self) -> None:
        for body in ({"name": "x"}, {"name": "x", "fields": {}}, {"fields": {"other": {"integerValue": "99"}}}):
            with self.subTest(body):
                self.assertIn("minVersionCode", self.refused(Opener(body)))

    def test_a_value_that_is_not_an_integer(self) -> None:
        value: object
        for value in (
            {"stringValue": "42"},
            {"doubleValue": 42.0},
            {"doubleValue": 99},
            {"booleanValue": True},
            {"nullValue": None},
            {"integerValue": "4.2"},
            {"integerValue": "forty-two"},
            {"integerValue": ""},
            {"integerValue": 99},
            {"integerValue": None},
            {"integerValue": "99", "stringValue": "99"},
            {"timestampValue": "2026-01-01T00:00:00Z"},
            {"mapValue": {"fields": {}}},
            {},
            "99",
            99,
            None,
        ):
            with self.subTest(value):
                self.assertIn("integer", self.refused(Opener(doc(value))))

    def test_a_missing_or_empty_token_refuses_before_any_read_also_when_the_floor_has_no_version_code(self) -> None:
        env: dict[str, str]
        for env in ({}, {"RULES_ACCESS_TOKEN": ""}, {"rules_access_token": TOKEN}, {"GH_TOKEN": TOKEN}):
            for code in (42, None):
                with self.subTest(env=sorted(env), floor=code):
                    opener = Opener(integer(10**9))
                    self.assertIn("RULES_ACCESS_TOKEN", self.refused(opener, self.floor({"shapeSet": "compat-1", "versionCode": code}), env=env))
                    self.assertEqual(opener.requests, [])

    def test_an_error_that_quotes_the_token_does_not_print_it(self) -> None:
        """http.client quotes the header value in its ValueError when the token holds a newline."""
        self.assertIn("ValueError", self.refused(Opener(error=ValueError(f"Invalid header value b'Bearer {TOKEN}'"))))

    def test_http_errors_print_no_response_body(self) -> None:
        for code in (400, 401, 403, 404, 429, 500, 503):
            with self.subTest(code):
                self.assertIn(str(code), self.refused(Opener(error=http_error(code))))

    def test_a_timeout_or_a_network_error(self) -> None:
        errors = (
            TimeoutError(SECRET),
            OSError(SECRET),
            urllib.error.URLError(TimeoutError(SECRET)),
            urllib.error.URLError(SECRET),
            ConnectionResetError(SECRET),
            http.client.IncompleteRead(SECRET.encode()),
            http.client.BadStatusLine(SECRET),
        )
        for error in errors:
            with self.subTest(type(error).__name__):
                self.refused(Opener(error=error))

    def test_an_answer_that_is_not_a_document(self) -> None:
        body: object
        for body in (b"", b"not json " + SECRET.encode(), b"\xff\xfe", [], "x", 3, None, {"error": {"code": 403, "message": SECRET}}):
            with self.subTest(body):
                self.refused(Opener(body))

    def test_a_floor_file_that_cannot_be_trusted_refuses_before_any_read(self) -> None:
        bad = (
            "",
            "{",
            "[]",
            "null",
            json.dumps({"shapeSet": "compat-1"}),
            json.dumps({"versionCode": 42}),
            json.dumps({"shapeSet": "", "versionCode": 42}),
            json.dumps({"shapeSet": "compat-1", "versionCode": "42"}),
            json.dumps({"shapeSet": "compat-1", "versionCode": 42.5}),
            json.dumps({"shapeSet": "compat-1", "versionCode": True}),
            json.dumps({"shapeSet": "compat-1", "versionCode": 0}),
            json.dumps({"shapeSet": "compat-1", "versionCode": -3}),
        )
        for text in bad:
            with self.subTest(text):
                opener = Opener(integer(10**9))
                self.refused(opener, self.floor(text))
                self.assertEqual(opener.requests, [])
        opener = Opener(integer(10**9))
        self.refused(opener, str(Path(self.tmp.name) / "missing.json"))
        self.assertEqual(opener.requests, [])

    def test_a_project_that_is_not_a_project_id(self) -> None:
        for project in ("", "x", "Tally-Prod", "a/b", "tally-prod-1/../x", "tally prod", "tally-prod-1?x=1", "-tally-prod", "tally-prod-"):
            with self.subTest(project):
                opener = Opener(integer(10**9))
                self.refused(opener, project=project)
                self.assertEqual(opener.requests, [])

    def test_the_arguments_are_required(self) -> None:
        for argv in ([], ["--project", PROJECT], ["--floor", "f.json"]):
            with self.subTest(argv), unittest.mock.patch("sys.stderr", io.StringIO()):
                with self.assertRaises(SystemExit) as stop:
                    m.main(argv, ENV, Opener(integer(1)))
                self.assertEqual(stop.exception.code, 2)


if __name__ == "__main__":
    unittest.main()
