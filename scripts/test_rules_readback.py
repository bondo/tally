"""Tests for scripts/rules_readback.py (M1-133, split from M1-127; owner decision 7242591575 on #399): after the deploy, the released Firestore
ruleset is read back from the Firebase Rules API and compared with the merged file. Runs against a fake Rules API; nothing leaves
the machine. Run: python3 -I scripts/test_rules_readback.py"""

import io
import json
import sys
import tempfile
import unittest
import unittest.mock
import urllib.error
import urllib.request
from collections.abc import Callable
from email.message import Message
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import rules_readback as r  # noqa: E402  # justified: must follow the sys.path insert above

PROJECT = "tally-prod-1"
NAME = f"projects/{PROJECT}/rulesets/0b6a5c1e-1111-4222-8333-944455556666"
RULES = "rules_version = '2';\nservice cloud.firestore {\n}\n"


def api(release: object = None, ruleset: object = None) -> Callable[[str], Any]:
    """A fake Rules API: path -> JSON (or an exception to raise)."""
    pages = {
        f"projects/{PROJECT}/releases/cloud.firestore": {"name": "x", "rulesetName": NAME} if release is None else release,
        NAME: {"name": NAME, "source": {"files": [{"name": "firestore.rules", "content": RULES}]}} if ruleset is None else ruleset,
    }

    def get(path: str) -> Any:
        page = pages.get(path, r.ApiError(f"HTTP 404 on {path}"))
        if isinstance(page, Exception):
            raise page
        return page

    return get


class Readback(unittest.TestCase):
    def test_the_released_ruleset_matches(self) -> None:
        self.assertEqual(r.compare(PROJECT, RULES, api()), ([], NAME))

    def test_a_different_release_is_flagged(self) -> None:
        for content in (RULES + "\n", RULES.replace("2", "1"), "", None):
            with self.subTest(content):
                problems, _ = r.compare(PROJECT, RULES, api(ruleset={"source": {"files": [{"name": "firestore.rules", "content": content}]}}))
                self.assertTrue(any("differs" in p for p in problems), problems)

    def test_an_unexpected_ruleset_shape_is_flagged(self) -> None:
        two = {"source": {"files": [{"name": "firestore.rules", "content": RULES}, {"name": "x.rules", "content": ""}]}}
        ruleset: object
        for ruleset in (
            two,
            {"source": {"files": [{"name": "other.rules", "content": RULES}]}},
            {"source": {}},
            {},
            [],
            {"source": "x"},
            {"source": []},
            {"source": {"files": "x"}},
            {"source": {"files": ["x"]}},
        ):
            with self.subTest(ruleset):
                problems, _ = r.compare(PROJECT, RULES, api(ruleset=ruleset))
                self.assertTrue(problems)

    def test_a_release_of_another_project_or_none_is_flagged(self) -> None:
        for release in ({"rulesetName": NAME.replace(PROJECT, "other-project")}, {"rulesetName": NAME + "/../x"}, {}, {"rulesetName": 3}):
            with self.subTest(release):
                problems, _ = r.compare(PROJECT, RULES, api(release=release))
                self.assertTrue(any("release" in p for p in problems), problems)

    def test_api_errors_are_flagged(self) -> None:
        problems, _ = r.compare(PROJECT, RULES, api(release=r.ApiError("HTTP 403 on x")))
        self.assertEqual(problems, ["HTTP 403 on x"])
        self.assertEqual(r.compare(PROJECT, RULES, api(ruleset=r.ApiError("HTTP 404 on y"))), (["HTTP 404 on y"], NAME))

    def run_main(self, argv: list[str], env: dict[str, str], opener: Callable[..., Any]) -> tuple[int, str]:
        out, err = io.StringIO(), io.StringIO()
        with unittest.mock.patch("sys.stdout", out), unittest.mock.patch("sys.stderr", err):
            code = r.main(argv, env, opener)
        return code, out.getvalue() + err.getvalue()

    def rules_file(self, text: str = RULES) -> str:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        path = Path(tmp.name) / "firestore.rules"
        path.write_bytes(text.encode(errors="surrogateescape"))  # "\udcff" writes the invalid UTF-8 byte 0xff
        return str(path)

    def test_main_fetches_with_the_token_and_never_prints_it_or_the_rules(self) -> None:
        seen: list[tuple[str, str | None, float]] = []

        def opener(req: urllib.request.Request, timeout: float) -> io.BytesIO:
            seen.append((req.full_url, req.get_header("Authorization"), timeout))
            return io.BytesIO(json.dumps(api()(req.full_url.removeprefix(r.API))).encode())

        code, out = self.run_main(["--project", PROJECT, "--rules", self.rules_file()], {"RULES_ACCESS_TOKEN": "t0ken"}, opener)
        self.assertEqual(code, 0, out)
        self.assertEqual([u for u, _, _ in seen], [f"{r.API}projects/{PROJECT}/releases/cloud.firestore", r.API + NAME])
        self.assertTrue(all(a == "Bearer t0ken" and 0 < t <= 60 for _, a, t in seen))
        self.assertIn(NAME, out)
        self.assertNotIn("t0ken", out)
        self.assertNotIn("service cloud.firestore", out)

    def test_main_compares_the_file_bytes_as_they_are(self) -> None:
        def opener(req: urllib.request.Request, timeout: float) -> io.BytesIO:
            return io.BytesIO(json.dumps(api()(req.full_url.removeprefix(r.API))).encode())

        code, out = self.run_main(["--project", PROJECT, "--rules", self.rules_file(RULES.replace("\n", "\r\n"))], {"RULES_ACCESS_TOKEN": "t"}, opener)
        self.assertEqual(code, 1, out)
        self.assertIn("differs", out)

    def test_an_unreadable_rules_file_is_one_line(self) -> None:
        def opener(req: urllib.request.Request, timeout: float) -> io.BytesIO:
            raise AssertionError("no request may be sent")

        for path in (self.rules_file() + ".missing", self.rules_file("\udcff")):
            with self.subTest(path):
                code, out = self.run_main(["--project", PROJECT, "--rules", path], {"RULES_ACCESS_TOKEN": "t"}, opener)
                self.assertEqual(code, 1)
                self.assertTrue(out.startswith("rules_readback: cannot read"), out)

    def test_http_errors_are_closed(self) -> None:
        closed: list[bool] = []

        class Err(urllib.error.HTTPError):
            def close(self) -> None:
                closed.append(True)
                super().close()

        def opener(req: urllib.request.Request, timeout: float) -> io.BytesIO:
            raise Err("u", 500, "x", Message(), io.BytesIO(b""))

        with self.assertRaises(r.ApiError):
            r.get_json("p", "t", opener)
        self.assertTrue(closed)

    def test_main_refuses_a_bad_project_or_a_missing_token(self) -> None:
        def opener(req: urllib.request.Request, timeout: float) -> io.BytesIO:
            raise AssertionError("no request may be sent")

        for project in ("", "../x", "a/b", "Tally", "x" * 31, "p?q=1"):
            with self.subTest(project):
                code, out = self.run_main(["--project", project, "--rules", self.rules_file()], {"RULES_ACCESS_TOKEN": "t"}, opener)
                self.assertEqual(code, 1)
                self.assertIn("project", out)
        code, out = self.run_main(["--project", PROJECT, "--rules", self.rules_file()], {}, opener)
        self.assertEqual(code, 1)
        self.assertIn("RULES_ACCESS_TOKEN", out)

    def test_http_and_network_errors_become_one_line(self) -> None:
        def failing(exc: Exception) -> Callable[..., Any]:
            def opener(req: urllib.request.Request, timeout: float) -> io.BytesIO:
                raise exc

            return opener

        for exc, word in (
            (urllib.error.HTTPError("u", 403, "Forbidden", Message(), io.BytesIO(b"{}")), "HTTP 403"),
            (urllib.error.URLError("down"), "URLError"),
            (TimeoutError(), "TimeoutError"),
        ):
            with self.subTest(word):
                code, out = self.run_main(["--project", PROJECT, "--rules", self.rules_file()], {"RULES_ACCESS_TOKEN": "t"}, failing(exc))
                self.assertEqual(code, 1)
                self.assertIn(word, out)


if __name__ == "__main__":
    unittest.main()
