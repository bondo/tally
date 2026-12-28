"""Tests for scripts/ui_halves.py: the two `ui-part` data halves together run every :core:data emulator test, each once (M2-260.2).

Run: python3 -I scripts/test_ui_halves.py"""

import contextlib
import io
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ui_halves as h  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
HEAD = "package a.b\n\nimport org.junit.Test\n\n@RunWith(AndroidJUnit4::class)\n"
RESULTS = "core/data/build/outputs/androidTest-results/connected/debug/TEST-emulator.xml"


def part(name: str, index: int | str, count: int | str = 2, more: str = "") -> dict[str, str]:
    return {"part": name, "tasks": f"{h.TASK} {h.ARG}numShards={count} {h.ARG}shardIndex={index}{more}", "outputs": "core/data/build/outputs"}


HALVES = [part("data-1", 0), part("data-2", 1), {"part": "app", "tasks": ":app:connectedDebugAndroidTest", "outputs": "app/build/outputs"}]


class Tree(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.source("One", "class One {\n    @Test\n    fun a() = check()\n\n    @Test // why\n    fun b() {\n    }\n}\n")
        self.source("Two", "class Two {\n    @Test(timeout = 10_000)\n    fun c() = check()\n\n    @Test\n    fun d() = check()\n}\n")

    def source(self, name: str, body: str) -> None:
        path = self.root / h.SOURCES / f"{name}.kt"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(HEAD + body)


# trace: M2-260.2
class Sources(Tree):
    def test_every_test_is_named_as_the_runner_names_it(self) -> None:
        self.assertEqual(h.tests(self.root), ["a(a.b.One)", "b(a.b.One)", "c(a.b.Two)", "d(a.b.Two)"])

    def test_a_test_in_a_comment_is_none_and_a_second_annotation_hides_none(self) -> None:
        self.source("Two", "/** Has no @Test. */\nclass Two {\n    // @Test\n    // fun c() = check()\n    @Test\n    @LargeTest\n    fun d() = check()\n}\n")
        self.assertEqual(h.tests(self.root), ["a(a.b.One)", "b(a.b.One)", "d(a.b.Two)"])

    def test_a_comment_sign_in_a_string_hides_no_test(self) -> None:
        after = "\n\n    @Test\n    fun c() = check()\n\n    /** It's d, \"*/\n    @Test\n    fun d() = check()\n}\n"
        quotes = ('"lists/*"', '"""a "quoted" /*"""', r'"\"/*"', r'"\\" + "/*"', '"it\'s /*"', '"https://a.b/*"')
        for value in (*quotes, """'"' + "/*" + '"'""", r"""'\'' + "/*" """):
            with self.subTest(value):
                self.source("Two", f"class Two {{\n    val glob = {value}{after}")
                self.assertEqual(h.tests(self.root), ["a(a.b.One)", "b(a.b.One)", "c(a.b.Two)", "d(a.b.Two)"])

    def test_a_test_inside_a_block_comment_or_a_string_is_an_error_not_a_missing_line(self) -> None:
        """A `/*` that is none (a string in the template of a string) would hide it the same way."""
        test = "    @Test\n    fun c() = check()\n"
        template = f'    val glob = "${{if (all) "/*" else "a"}}"\n\n{test}\n    /** Why. */\n'
        for body in (f"    /*\n{test}    */\n", template, f'    val code = """\n{test}"""\n'):
            with self.subTest(body):
                self.source("Two", f"class Two {{\n{body}    @Test\n    fun d() = check()\n}}\n")
                with self.assertRaisesRegex(ValueError, r"Two\.kt.*inside"):
                    h.tests(self.root)

    def test_a_test_it_cannot_name_is_an_error_not_a_missing_line(self) -> None:
        for label, body in (
            ("inherited by its subclasses", "open class Two {\n    @Test\n    fun c() = check()\n}\n"),
            ("inherited by its subclasses", "abstract class Two {\n    @Test\n    fun c() = check()\n}\n"),
            ("nested class", "class Two {\n    class In {\n        @Test\n        fun c() = check()\n    }\n}\n"),
            ("no class", "    @Test\n    fun c() = check()\n"),
            ("no function", "class Two {\n    @Test\n    val c = 1\n}\n"),
        ):
            with self.subTest(label, body=body):
                self.source("Two", body)
                with self.assertRaisesRegex(ValueError, r"Two\.kt"):
                    h.tests(self.root)

    def test_the_repository_is_split_about_in_half(self) -> None:
        tests = h.tests(ROOT)
        self.assertEqual(len(tests), len(set(tests)))
        first = sum(h.runs(t, 2, 0) for t in tests)
        self.assertGreater(first, 0.4 * len(tests))
        self.assertLess(first, 0.6 * len(tests))


# trace: M2-260.2
class Split(Tree):
    def test_the_hash_is_javas(self) -> None:
        for text, want in (("", 0), ("hello", 99162322), ("polygenelubricants", -(2**31)), ("\U0001f600", 1772899)):
            self.assertEqual(h.java_hash(text), want, text)

    def test_each_test_is_in_exactly_one_half(self) -> None:
        self.assertEqual(h.problems(self.root, HALVES), [])
        self.assertEqual(h.problems(ROOT, HALVES), [])
        for t in h.tests(ROOT):
            self.assertEqual(h.runs(t, 2, 0) + h.runs(t, 2, 1), 1, t)

    def test_a_new_test_class_is_in_one_half_with_no_list_to_edit(self) -> None:
        for name in ("Three", "Four", "Five"):
            self.source(name, f"class {name} {{\n    @Test\n    fun e() = check()\n}}\n")
        self.assertEqual(h.problems(self.root, HALVES), [])

    def test_a_test_in_no_half_or_in_both_is_named(self) -> None:
        no_half, both = "is in no half", "is in more than one half"
        cases: tuple[tuple[str, list[dict[str, str]], tuple[str, ...]], ...] = (
            ("the first half is gone", HALVES[1:], (no_half,)),
            ("the second half is gone", [HALVES[0], HALVES[2]], (no_half,)),
            ("no half", HALVES[2:], (no_half,)),
            ("the same half twice", [HALVES[0], part("data-2", 0)], (no_half, both)),
            ("a third that nobody runs", [part("data-1", 0, 3), part("data-2", 1, 3)], (no_half,)),
            ("halves and all", [*HALVES, {"part": "all", "tasks": f"{h.TASK} {h.ARG}numShards=1 {h.ARG}shardIndex=0"}], (both,)),
        )
        for label, parts, words in cases:
            with self.subTest(label):
                got = h.problems(ROOT, parts)
                self.assertEqual(len(got), len(words), got)
                for line, word in zip(got, words, strict=True):
                    self.assertRegex(line, rf"\w+\(dk\.bjarkebjarke\.tally\.data\.[\w.]+\) .*{word}")

    # trace: M2-260.3
    def test_the_coverage_flag_is_the_one_other_argument(self) -> None:
        covered = [{**p, "tasks": p["tasks"].replace(h.TASK, f"{h.TASK} -Ptally.deviceCoverage=true")} for p in HALVES]
        self.assertIn("-Ptally.deviceCoverage=true", covered[0]["tasks"])
        self.assertEqual([h.shard(p["tasks"]) for p in covered[:2]], [(2, 0), (2, 1)])
        self.assertEqual(h.problems(self.root, covered), [])

    def test_arguments_it_does_not_know_are_refused(self) -> None:
        flag = " -Ptally.deviceCoverage=true"
        covered = part("data-1", 0)["tasks"].replace(h.TASK, h.TASK + flag, 1)
        cases = (
            ("no arguments", {"part": "data-1", "tasks": h.TASK}),
            ("another filter", part("data-1", 0, more=f" {h.ARG}notClass=a.b.One")),
            ("another option", part("data-1", 0, more=" --dry-run")),
            ("the coverage flag off", {"part": "data-1", "tasks": covered.replace("=true", "=false", 1)}),
            ("the coverage flag twice", {"part": "data-1", "tasks": covered.replace(flag, flag + flag, 1)}),
            ("another property", {"part": "data-1", "tasks": covered.replace("tally.deviceCoverage", "tally.other", 1)}),
            ("an index twice", part("data-1", 0, more=f" {h.ARG}shardIndex=1")),
            ("an index past the end", part("data-1", 2)),
            ("no number", part("data-1", "x")),
            ("no shards", part("data-1", 0, 0)),
            ("another task before it", {"part": "data-1", "tasks": f":app:lint {part('x', 0)['tasks']}"}),
        )
        for label, first in cases:
            with self.subTest(label):
                self.assertTrue(any("data-1" in p and "numShards" in p for p in h.problems(self.root, [first, HALVES[1]])))


class Results(Tree):
    """A half with result files."""

    def ran(self, names: list[str] | None, tasks: str = HALVES[0]["tasks"]) -> tuple[int, str]:
        path = self.root / RESULTS
        path.unlink(missing_ok=True)
        if names is not None:
            cases = "".join('<testcase name="{}" classname="{}" />'.format(*n.rstrip(")").split("(")) for n in names)
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f'<?xml version="1.0"?><testsuites><testsuite name="s">{cases}</testsuite></testsuites>')
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = h.ran(self.root, tasks, self.root / "core/data/build/outputs")
        return code, out.getvalue()

    def share(self, index: int) -> list[str]:
        return [t for t in h.tests(self.root) if h.runs(t, 2, index)]


# trace: M2-260.2
class Ran(Results):
    """After a half: its result files hold exactly the tests that the arguments give it."""

    def test_exactly_its_share_passes(self) -> None:
        for index in (0, 1):
            self.assertTrue(self.share(index), "update the test: this half is empty")
            code, out = self.ran(self.share(index), HALVES[index]["tasks"])
            self.assertEqual(code, 0, out)
            self.assertIn(f"{len(self.share(index))} of 4", out)

    def test_a_test_that_did_not_run_or_belongs_to_the_other_half_fails(self) -> None:
        mine, other = self.share(0), self.share(1)
        cases = (("missing", mine[1:], mine[0]), ("the other half's", [*mine, other[0]], other[0]), ("unknown", [*mine, "x(a.b.New)"], "x(a.b.New)"))
        for label, names, word in cases:
            with self.subTest(label):
                code, out = self.ran(names)
                self.assertEqual(code, 1, out)
                self.assertIn(word, out)

    def test_a_test_reported_as_skipped_did_not_run(self) -> None:
        self.ran(self.share(0))
        path = self.root / RESULTS
        path.write_text(path.read_text().replace(" />", "><skipped /></testcase>", 1))
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(h.ran(self.root, HALVES[0]["tasks"], self.root / "core/data/build/outputs"), 1)

    def test_no_results_an_unreadable_file_and_unknown_arguments_fail(self) -> None:
        self.assertEqual(self.ran(None)[0], 1)
        self.assertEqual(self.ran([])[0], 1)
        self.assertEqual(self.ran(self.share(0), h.TASK)[0], 1)
        (self.root / RESULTS).write_text("<testsuites>")
        self.assertEqual(h.ran(self.root, HALVES[0]["tasks"], self.root / "core/data/build/outputs"), 1)

    def test_a_tree_without_tests_never_passes(self) -> None:
        for f in (self.root / h.SOURCES).glob("*.kt"):
            f.unlink()
        self.assertEqual(self.ran([])[0], 1)

    def test_the_command_line_takes_the_tasks_from_the_environment(self) -> None:
        for args, env in (((), {"TASKS": h.TASK}), (("x",), {}), (("x", "y"), {"TASKS": h.TASK})):
            with self.subTest(args):
                done = subprocess.run([sys.executable, "-I", str(ROOT / "scripts/ui_halves.py"), *args], env=env, capture_output=True, text=True, check=False)
                self.assertEqual(done.returncode, 2, done.stderr)


# trace: M2-260.1
class Times(Results):
    """After a half: its log names what the time went on, and the report never changes the verdict."""

    def times(self, seconds: dict[str, str | None]) -> tuple[int, str]:
        self.ran(list(seconds))
        path = self.root / RESULTS
        text = path.read_text()
        for name, value in seconds.items():
            method, classname = name.rstrip(")").split("(")
            if value is not None:
                text = text.replace(f'name="{method}" classname="{classname}"', f'name="{method}" classname="{classname}" time="{value}"')
        path.write_text(text)
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = h.ran(self.root, HALVES[0]["tasks"], self.root / "core/data/build/outputs")
        return code, out.getvalue()

    def test_the_tests_and_the_classes_are_listed_slowest_first(self) -> None:
        a, b, c = self.share(0)[0], "y(a.b.Slow)", "z(a.b.Slow)"
        code, out = self.times({a: "2.5", b: "2.0", c: "1.25"})
        self.assertEqual(code, 1, out)  # y and z are no tests of this tree: the times are printed all the same
        self.assertIn("test time 5.8 s", out)
        lines = [line.split("ui_halves:", 1)[1].split() for line in out.splitlines() if " s  " in line]
        self.assertEqual([x[-1] for x in lines], [a, b, c, "a.b.Slow", a[a.index("(") + 1 : -1]])
        self.assertEqual([x[0] for x in lines], ["2.5", "2.0", "1.2", "3.2", "2.5"])
        self.assertIn("(2 tests)", out)

    def test_only_the_slowest_are_listed(self) -> None:
        names = [f"t{i:02}(a.b.C{i:02})" for i in range(h.SLOWEST_TESTS + 5)]
        _, out = self.times({n: str(i + 1) for i, n in enumerate(names)})
        self.assertIn(f"{names[-1]}", out)
        self.assertNotIn(f"{names[0]}", out.split("slowest", 1)[1])
        self.assertEqual(sum(" s  t" in line for line in out.splitlines()), h.SLOWEST_TESTS)
        self.assertEqual(sum("(1 tests)" in line for line in out.splitlines()), h.SLOWEST_CLASSES)

    def test_a_missing_or_unreadable_time_counts_as_nothing_and_changes_no_verdict(self) -> None:
        mine = self.share(0)
        for value in (None, "", "soon", "nan", "-1", "inf"):
            with self.subTest(value):
                code, out = self.times(dict.fromkeys(mine, value))
                self.assertEqual(code, 0, out)
                self.assertIn("test time 0.0 s", out)


# trace: M2-260.1.2
class AppTimes(unittest.TestCase):
    """`--times`: what the time of the app and process-death parts went on, per output directory. No source and no share is read: any test may be in it."""

    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)

    def results(self, module: str, cases: str) -> str:
        path = self.root / module / "build/outputs/androidTest-results/connected/debug/TEST-emulator.xml"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f'<?xml version="1.0"?><testsuites><testsuite name="s">{cases}</testsuite></testsuites>')
        return f"{module}/build/outputs"

    def times(self, *args: str) -> tuple[int, list[str], str]:
        command = [sys.executable, "-I", str(ROOT / "scripts/ui_halves.py"), "--times", *args]
        done = subprocess.run(command, cwd=self.root, env={}, capture_output=True, text=True, check=False)
        return done.returncode, [line.removeprefix("ui_halves:").strip() for line in done.stdout.splitlines()], done.stderr

    def test_each_module_has_its_own_total_and_slowest_tests(self) -> None:
        app = self.results("app", '<testcase name="a" classname="x.A" time="1.5" /><testcase name="b" classname="x.B" time="4" />')
        death = self.results("processdeath", '<testcase name="c" classname="x.C" time="12.5" />')
        code, lines, err = self.times(app, death)
        self.assertEqual((code, err), (0, ""))
        first, second = (i for i, line in enumerate(lines) if "test time" in line)
        self.assertRegex(lines[first], r"^app/build/outputs: test time 5\.5 s")
        self.assertRegex(lines[second], r"^processdeath/build/outputs: test time 12\.5 s")
        self.assertEqual(lines[first + 1 : second], ["4.0 s  b(x.B)", "1.5 s  a(x.A)", "4.0 s  (1 tests) x.B", "1.5 s  (1 tests) x.A"])
        self.assertEqual(lines[second + 1 :], ["12.5 s  c(x.C)", "12.5 s  (1 tests) x.C"])

    def test_a_skipped_test_has_no_time(self) -> None:
        app = self.results("app", '<testcase name="a" classname="x.A" time="1" /><testcase name="b" classname="x.B" time="9"><skipped /></testcase>')
        code, lines, _ = self.times(app)
        self.assertEqual(code, 0)
        self.assertIn("test time 1.0 s", lines[0])
        self.assertNotIn("x.B", "\n".join(lines))

    def test_results_it_cannot_read_are_named_and_never_fail_the_part(self) -> None:
        """A report only: the connected tasks decide. The other module's times are still printed."""
        death = self.results("processdeath", '<testcase name="c" classname="x.C" time="2" />')
        (self.root / "app/build/outputs").mkdir(parents=True)
        bogus = '<?xml version="1.0" encoding="bogus"?><a />'
        for label, text in (("no file", None), ("broken", "<testsuites>"), ("unknown encoding", bogus), ("no test", "<testsuites />")):
            with self.subTest(label):
                if text is not None:
                    self.results("app", "")
                    next((self.root / "app").rglob("TEST-*.xml")).write_text(text)
                code, lines, err = self.times("app/build/outputs", death)
                self.assertEqual((code, err), (0, ""))
                self.assertRegex(lines[0], "^app/build/outputs: no times: ")
                self.assertIn("2.0 s  c(x.C)", lines)

    def test_no_directory_is_a_usage_error(self) -> None:
        code, lines, err = self.times()
        self.assertEqual((code, lines), (2, []))
        self.assertIn("usage:", err)


if __name__ == "__main__":
    unittest.main()
