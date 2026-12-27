"""Tests for scripts/coverage_impact.py (M1-07, PLAN P19). Run: python3 -I scripts/test_coverage_impact.py

The report lists changed lines that the unit tests do not execute. Missing or empty coverage data must fail clearly:
"nothing uncovered" may only ever mean "measured, and covered".
"""

import re
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Sequence
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_ci_hardening  # noqa: E402  # justified: must follow the sys.path insert above
import coverage_impact as ci  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "coverage_impact.py"
DOMAIN = "core/domain/src/main/kotlin/dk/bjarkebjarke/tally/domain"
DOMAIN_PKG = "dk/bjarkebjarke/tally/domain"
Source = tuple[str, str, Sequence[tuple[int, int, int]]]  # a report() source: (package, file, [(line, missed, covered), ...])
Run = subprocess.CompletedProcess[str]
Counts = tuple[int, int]  # a report-level counter: (missed, covered)


def report(*sources: Source, empty: bool = False) -> str:
    """A Kover (JaCoCo format) XML report. sources: (package, file, [(line, missed, covered), ...])."""
    doctype = '<!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1.1//EN" "report.dtd">'
    out = ['<?xml version="1.0" encoding="UTF-8" standalone="yes"?>', doctype, '<report name="Kover">']
    for pkg, name, lines in sources:
        out.append(f'<package name="{pkg}"><sourcefile name="{name}">')
        out += [f'<line nr="{n}" mi="{mi}" ci="{cv}" mb="0" cb="0"/>' for n, mi, cv in lines]
        out.append("</sourcefile></package>")
    if empty:
        out.append('<counter type="LINE" missed="0" covered="0"/>')
    out.append("</report>")
    return "\n".join(out)


def diff(path: str, *hunks: str) -> str:
    body = f"diff --git a/{path} b/{path}\n--- a/{path}\n+++ b/{path}\n"
    return body + "".join(f"@@ {h} @@\n+x\n" for h in hunks)


class ParseDiff(unittest.TestCase):
    def test_hunks(self) -> None:
        for hunk, want in [("-1,0 +5,3", {5, 6, 7}), ("-3 +3", {3}), ("-4,2 +3,0", set())]:
            with self.subTest(hunk=hunk):
                self.assertEqual(ci.changed_lines(diff("a/B.kt", hunk)), {"a/B.kt": want} if want else {})

    def test_several_hunks_and_files(self) -> None:
        text = diff("a/B.kt", "-1 +1", "-9,0 +10,2") + diff("c/D.kt", "-0,0 +1,1")
        self.assertEqual(ci.changed_lines(text), {"a/B.kt": {1, 10, 11}, "c/D.kt": {1}})

    def test_deleted_file_and_empty_diff_have_no_changed_lines(self) -> None:
        text = "diff --git a/A.kt b/A.kt\ndeleted file mode 100644\n--- a/A.kt\n+++ /dev/null\n@@ -1,3 +0,0 @@\n-x\n"
        self.assertEqual((ci.changed_lines(text), ci.changed_lines("")), ({}, {}))

    def test_added_line_that_looks_like_a_file_header_is_content(self) -> None:
        text = diff("a/B.kt", "-1,0 +5,2", "-9,0 +10,1").replace("+x\n", "+++ b/other/C.kt\n+y\n", 1)
        self.assertEqual(ci.changed_lines(text), {"a/B.kt": {5, 6, 10}})

    def test_quoted_and_tab_terminated_paths_are_decoded(self) -> None:
        cases = [  # (the text after `+++ `, the path)
            ('"b/m/p/S\\303\\246t.kt"', "m/p/S\u00e6t.kt"),
            ('"b/a\\tb\\"c\\\\d.kt"', 'a\tb"c\\d.kt'),
            ("b/m/p/A B.kt\t", "m/p/A B.kt"),
        ]
        for header, path in cases:
            with self.subTest(header=header):
                self.assertEqual(ci.changed_lines(diff("x", "-1,0 +2,1").replace("+++ b/x", f"+++ {header}")), {path: {2}})


class ParseCoverage(unittest.TestCase):
    def test_lines_are_keyed_by_package_path_and_file(self) -> None:
        xml = report((DOMAIN_PKG, "Money.kt", [(3, 0, 2), (4, 1, 0)]))
        self.assertEqual(ci.coverage_lines(xml), {f"{DOMAIN_PKG}/Money.kt": {3: True, 4: False}})

    def test_line_is_covered_when_any_instruction_ran(self) -> None:
        xml = report((DOMAIN_PKG, "Money.kt", [(3, 2, 1)]))
        self.assertEqual(ci.coverage_lines(xml), {f"{DOMAIN_PKG}/Money.kt": {3: True}})

    def test_unusable_reports_are_errors(self) -> None:
        for text in (report(), report(empty=True), "<report><package", "<html/>"):
            with self.subTest(text=text[:20]), self.assertRaises(ci.CoverageError):
                ci.coverage_lines(text)


class Impact(unittest.TestCase):
    def setUp(self) -> None:
        self.cov = ci.coverage_lines(report((DOMAIN_PKG, "Money.kt", [(3, 0, 2), (4, 1, 0), (5, 1, 0), (9, 1, 0)])))
        self.path = f"{DOMAIN}/Money.kt"

    def test_only_changed_lines_with_code_are_measured_and_only_uncovered_ones_reported(self) -> None:
        cases = [  # (changed lines, reported, measured); line 3 is covered, 4, 5 and 9 are not, 1 and 2 have no code
            ({4}, {self.path: [4]}, 1),
            ({3}, {}, 1),
            ({3, 1}, {}, 1),
            ({1, 2}, {}, 0),
        ]
        for changed, reported, measured in cases:
            with self.subTest(changed=changed):
                r = ci.impact({self.path: changed}, self.cov)
                self.assertEqual((r.uncovered, r.measured), (reported, measured))

    def test_lines_come_back_sorted(self) -> None:
        self.assertEqual(ci.impact({self.path: {9, 4, 5}}, self.cov).uncovered, {self.path: [4, 5, 9]})

    def test_same_file_name_in_another_package_does_not_match(self) -> None:
        other = "core/domain/src/main/kotlin/dk/bjarkebjarke/tally/other/Money.kt"
        r = ci.impact({other: {4}}, self.cov)
        self.assertEqual(r.uncovered, {})
        self.assertEqual(r.unmeasured, [other])

    def test_only_changed_main_kotlin_files_without_a_report_entry_are_unmeasured(self) -> None:
        path = "app/src/main/kotlin/dk/bjarkebjarke/tally/Ui.kt"
        others = ("core/domain/src/test/kotlin/MoneyTest.kt", "docs/PLAN.md", "scripts/x.py", "app/src/main/res/values/strings.xml")
        self.assertEqual(ci.impact({p: {1} for p in (path, *others)}, self.cov).unmeasured, [path])


class Render(unittest.TestCase):
    def test_lines_are_collapsed_into_ranges(self) -> None:
        self.assertEqual(ci.ranges([1, 2, 3, 5, 7, 8]), "1-3, 5, 7-8")

    def test_headline_and_listing(self) -> None:
        cases = [  # (uncovered, measured, headline part, must not be in the headline)
            ({"a/B.kt": [4, 5, 9]}, 6, "3 uncovered changed lines in 1 files", None),
            ({}, 6, "6 changed executable lines, all covered", None),
            ({}, 0, "no changed executable lines", "all covered"),
        ]
        for uncovered, measured, part, absent in cases:
            with self.subTest(part=part):
                text = ci.render(ci.Impact(uncovered, measured, []))
                self.assertIn(part, text.splitlines()[0])
                self.assertNotIn(absent or "\0", text.splitlines()[0])
        self.assertIn("`a/B.kt`: 4-5, 9", ci.render(ci.Impact({"a/B.kt": [4, 5, 9]}, 6, [])))

    def test_unmeasured_files_are_listed(self) -> None:
        text = ci.render(ci.Impact(uncovered={}, measured=2, unmeasured=["app/src/main/kotlin/Ui.kt"]))
        self.assertIn("`app/src/main/kotlin/Ui.kt`", text)
        self.assertIn("no coverage data", text)


def git(cwd: Path, *args: str) -> None:
    subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@t", *args], cwd=cwd, check=True, capture_output=True)


class Cli(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.repo = Path(tmp.name) / "repo"
        self.repo.mkdir()
        self.xml = Path(tmp.name) / "report.xml"
        git(self.repo, "init", "-q", "-b", "main")
        self.src = self.repo / DOMAIN / "Money.kt"
        self.src.parent.mkdir(parents=True)
        self.src.write_text("package x\n\nfun a() = 1\nfun b() = 2\n")
        git(self.repo, "add", ".")
        git(self.repo, "commit", "-q", "-m", "base")

    def run_cli(self, *args: str) -> Run:
        return subprocess.run([sys.executable, "-I", str(SCRIPT), *args], cwd=self.repo, capture_output=True, text=True)

    def measure(self, *sources: Source, base: str = "main") -> Run:
        """Write a report for `sources` and run the CLI against `base`."""
        self.xml.write_text(report(*sources))
        return self.run_cli("--xml", str(self.xml), "--base", base)

    def test_committed_uncovered_change_is_reported(self) -> None:
        self.src.write_text("package x\n\nfun a() = 1\nfun b() = 2\nfun c() = 3\n")
        git(self.repo, "commit", "-qam", "change")
        r = self.measure((DOMAIN_PKG, "Money.kt", [(3, 0, 1), (4, 0, 1), (5, 1, 0)]), base="HEAD~1")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn(f"`{DOMAIN}/Money.kt`: 5", r.stdout)
        self.assertIn("1 uncovered", r.stdout.splitlines()[0])

    def test_uncommitted_change_is_included(self) -> None:
        self.src.write_bytes(b"package x\n\nfun a() = 1\nfun b() = 22 // caf\xe9\n")  # a Latin-1 byte: git still diffs it as text
        r = self.measure((DOMAIN_PKG, "Money.kt", [(3, 0, 1), (4, 1, 0)]), base="main")
        self.assertIn(f"`{DOMAIN}/Money.kt`: 4", r.stdout)

    def test_untracked_new_file_counts_as_all_changed(self) -> None:
        (self.src.parent / "New.kt").write_text("package x\n\nfun n() = 1\n")
        r = self.measure((DOMAIN_PKG, "New.kt", [(3, 1, 0)]), base="main")
        self.assertIn(f"`{DOMAIN}/New.kt`: 3", r.stdout)

    def test_covered_change_is_not_reported(self) -> None:
        self.src.write_text("package x\n\nfun a() = 1\nfun b() = 22\n")
        r = self.measure((DOMAIN_PKG, "Money.kt", [(3, 0, 1), (4, 0, 1)]), base="main")
        self.assertEqual(r.returncode, 0)
        self.assertIn("1 changed executable lines, all covered", r.stdout)
        self.assertNotIn("`" + DOMAIN, r.stdout)

    def test_non_ascii_and_spaced_file_names_are_reported(self) -> None:
        for name in ("S\u00e6t.kt", "A B.kt"):
            (self.src.parent / name).write_text("package x\n\nfun n() = 1\n")
        git(self.repo, "add", ".")
        git(self.repo, "commit", "-qm", "names")
        for name in ("S\u00e6t.kt", "A B.kt"):
            (self.src.parent / name).write_text("package x\n\nfun n() = 1\nfun m() = 2\n")
        r = self.measure((DOMAIN_PKG, "S\u00e6t.kt", [(3, 0, 1), (4, 1, 0)]), (DOMAIN_PKG, "A B.kt", [(3, 0, 1), (4, 1, 0)]), base="HEAD")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn(f"`{DOMAIN}/S\u00e6t.kt`: 4", r.stdout)
        self.assertIn(f"`{DOMAIN}/A B.kt`: 4", r.stdout)

    def test_untracked_nested_repository_is_skipped(self) -> None:
        nested = self.repo / ".claude" / "worktrees" / "w"
        nested.mkdir(parents=True)
        git(nested, "init", "-q")
        self.src.write_text("package x\n\nfun a() = 1\nfun b() = 22\n")
        r = self.measure((DOMAIN_PKG, "Money.kt", [(3, 0, 1), (4, 1, 0)]), base="main")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn(f"`{DOMAIN}/Money.kt`: 4", r.stdout)

    def test_ignored_build_output_is_not_a_changed_file(self) -> None:
        (self.repo / ".gitignore").write_text("build/\n")
        git(self.repo, "add", ".")
        git(self.repo, "commit", "-q", "-m", "ignore")
        built = self.repo / "app" / "build" / "generated" / "src" / "main" / "G.kt"
        built.parent.mkdir(parents=True)
        built.write_text("package x\n")
        r = self.measure((DOMAIN_PKG, "Money.kt", [(3, 0, 1)]), base="main")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertNotIn("G.kt", r.stdout)

    def test_ci_merge_commit_in_a_depth_two_clone_with_head_parent_as_base(self) -> None:
        git(self.repo, "checkout", "-q", "-b", "feature")
        self.src.write_text("package x\n\nfun a() = 1\nfun b() = 2\nfun c() = 3\n")
        git(self.repo, "commit", "-qam", "feature")
        git(self.repo, "checkout", "-q", "main")
        (self.repo / "README").write_text("main moved\n")
        git(self.repo, "add", ".")
        git(self.repo, "commit", "-q", "-m", "main moves")
        git(self.repo, "merge", "-q", "--no-ff", "-m", "pr merge commit", "feature")
        clone = self.xml.parent / "clone"
        git(self.xml.parent, "clone", "-q", "--depth", "2", f"file://{self.repo}", str(clone))
        self.xml.write_text(report((DOMAIN_PKG, "Money.kt", [(3, 0, 1), (4, 0, 1), (5, 1, 0)])))
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), "--xml", str(self.xml), "--base", "HEAD^1"], cwd=clone, capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn(f"`{DOMAIN}/Money.kt`: 5", r.stdout)
        self.assertNotIn("README", r.stdout)

    def test_unusable_input_fails_clearly(self) -> None:
        ok = (DOMAIN_PKG, "Money.kt", [(3, 0, 1)])
        missing = self.run_cli("--xml", str(self.xml.with_name("nope.xml")), "--base", "main")
        cases = [
            (missing, "coverage_impact: cannot read"),
            (self.measure(), "no coverage data"),
            (self.measure(ok, base="no-such-ref"), "coverage_impact: cannot diff against no-such-ref"),
        ]
        for r, message in cases:
            with self.subTest(message=message):
                self.assertEqual((r.returncode, r.stdout), (2, ""))
                self.assertIn(message, r.stderr)

    def test_usage_error(self) -> None:
        self.assertEqual(self.run_cli("--xml").returncode, 2)
        self.assertEqual(self.run_cli().returncode, 2)


def active_lines(path: Path) -> list[str]:
    return [ln for ln in path.read_text(encoding="utf-8").splitlines() if not ln.lstrip().startswith("#")]


LOG = '"$LOG_DIR/coverage-impact.log"'
SHOW_LINE = (
    f"  if verify_run grep -qE 'uncovered changed lines|no coverage data' {LOG} 2>/dev/null; then\n"
    "    cov_n=0\n"
    "    while IFS= read -r cov_line; do\n"
    "      cov_n=$((cov_n + 1))\n"
    f'      [ "$cov_n" -le 12 ] || {{ echo "      ... more in {LOG[1:-1]}"; break; }}\n'
    '      echo "      $cov_line"\n'
    f"    done <{LOG}\n"
    "  fi"
)


def verify_problems(verify: str) -> list[str]:
    """verify.sh must run the tests always (also with --fast) and the real report after the coverage step, outside --fast."""
    problems = []
    lines = verify.splitlines()
    if "step coverage-impact-tests python3 -I scripts/test_coverage_impact.py" not in lines:
        problems.append("verify.sh does not run the coverage impact tests as a top-level step")
    m = re.search(r"^if \[ \"\$FAST\" = 0 \]; then\n(.*?)^else\n", verify, re.S | re.M)
    block = m.group(1).splitlines() if m else []
    wanted = [
        "  step coverage-xml gradle koverXmlReport",
        "  step coverage-impact python3 -I scripts/coverage_impact.py --xml build/reports/kover/report.xml --base origin/main",
    ]
    idx = {w: block.index(w) if w in block else -1 for w in wanted}
    for w in wanted:
        if idx[w] < 0:
            problems.append(f"verify.sh full-run block lacks `{w.strip()}`")
    shown = "\n".join(block)
    if SHOW_LINE not in shown or (wanted[1] in block and shown.index(SHOW_LINE) < shown.index(wanted[1])):
        problems.append("verify.sh does not show the uncovered lines after the coverage impact step")
    coverage = "  step coverage gradle koverVerify -x :core:domain:pitest"
    if coverage in block and all(i >= 0 for i in idx.values()) and not (block.index(coverage) < idx[wanted[0]] < idx[wanted[1]]):
        problems.append("verify.sh runs the coverage impact before the coverage step")
    return problems


CI_TESTS_STEP = "      - name: coverage impact tests (M1-07)\n        run: python3 -I scripts/test_coverage_impact.py\n"
CI_XML_STEP = (
    "      - name: test impact, uncovered changed lines (M1-07)\n"
    "        run: |\n"
    "          ./gradlew -q --console=plain koverXmlReport\n"
    '          python3 -I scripts/coverage_impact.py --xml build/reports/kover/report.xml --base HEAD^1 >> "$GITHUB_STEP_SUMMARY"\n'
)


def ci_problems(text: str) -> list[str]:
    m = re.search(r"^  unit:\n(.*?)(?=^  [A-Za-z][\w-]*:\n|\Z)", text, re.S | re.M)
    if not m:
        return ["ci.yml has no unit job"]
    unit = m.group(1)
    problems = []
    if "fetch-depth: 2" not in unit:
        problems.append("unit: no two-commit checkout (the report needs HEAD^1)")
    if CI_XML_STEP not in unit:
        problems.append("unit: the coverage impact step is missing or changed")
    elif unit.index("koverVerify") > unit.index(CI_XML_STEP):
        problems.append("unit: the coverage impact step runs before the coverage step")
    if CI_TESTS_STEP not in unit:
        problems.append("unit: the coverage impact tests step is missing or changed")
    elif CI_XML_STEP in unit and unit.index(CI_TESTS_STEP) > unit.index(CI_XML_STEP):
        problems.append("unit: the coverage impact tests run after the report they test")
    # M1-164, M1-217: the only unit step with an `if:` or continue-on-error is the failure-only report upload scripts/check_ci_hardening.py freezes, once.
    if not check_ci_hardening.unit_conditions_ok(text):
        problems.append("unit: if or continue-on-error")
    return problems


class ShowLine(unittest.TestCase):
    def shown(self, log_text: str) -> str:
        text = (ROOT / "scripts" / "verify.sh").read_text(encoding="utf-8")
        m = re.search(r"^  if verify_run grep -qE 'uncovered changed lines.*?^  fi$", text, re.S | re.M)
        assert m is not None, "verify.sh no longer has the block that shows the report"
        line = 'verify_run() { "$@"; }\n' + m.group(0)
        with tempfile.TemporaryDirectory() as tmp:
            (Path(tmp) / "coverage-impact.log").write_text(log_text)
            r = subprocess.run(["bash", "-c", line], env={"LOG_DIR": tmp, "PATH": "/usr/bin:/bin"}, capture_output=True, text=True)
        return r.stdout

    def test_uncovered_lines_and_unmeasured_files_are_shown(self) -> None:
        out = self.shown(ci.render(ci.Impact({"a/B.kt": [4]}, 2, ["m/src/main/kotlin/U.kt"])))
        for part in ("1 uncovered changed lines", "`a/B.kt`: 4", "`m/src/main/kotlin/U.kt`"):
            self.assertIn(part, out)
        self.assertNotIn("more in", out)

    def test_unmeasured_files_are_shown_even_when_nothing_is_uncovered(self) -> None:
        self.assertIn("`m/src/main/kotlin/U.kt`", self.shown(ci.render(ci.Impact({}, 0, ["m/src/main/kotlin/U.kt"]))))

    def test_all_covered_prints_nothing(self) -> None:
        self.assertEqual(self.shown(ci.render(ci.Impact({}, 5, []))), "")

    def test_long_report_is_cut_and_names_the_log(self) -> None:
        out = self.shown(ci.render(ci.Impact({f"f{i}.kt": [1] for i in range(30)}, 30, [])))
        self.assertLessEqual(len(out.splitlines()), 13)
        self.assertIn("more in", out)
        self.assertIn("coverage-impact.log", out)


def totals(line: Counts | None = (1, 9), branch: Counts | None = (2, 8)) -> str:
    """A report with only the report-level counters, each (missed, covered); None leaves one out. A package counter differs."""
    out = ['<report name="Kover"><package name="p"><counter type="LINE" missed="500" covered="500"/></package>']
    out += [f'<counter type="{k}" missed="{v[0]}" covered="{v[1]}"/>' for k, v in (("LINE", line), ("BRANCH", branch)) if v]
    return "".join(out) + "</report>"


def mutations(*detected: str) -> str:
    return "<mutations>" + "".join(f'<mutation detected="{d}"/>' for d in detected) + "</mutations>"


class RepoFiles(unittest.TestCase):
    """A scratch repository that a test writes files into."""

    repo: Path

    def write(self, path: str, text: str) -> None:
        (self.repo / path).parent.mkdir(parents=True, exist_ok=True)
        (self.repo / path).write_text(text)


# trace: M2-149
class Figures(RepoFiles):
    """M2-149 (issue 865): the Kover and PIT figures per module that R8 item 2 compares between milestones."""

    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.repo = Path(tmp.name)
        git(self.repo, "init", "-q", "-b", "main")
        git(self.repo, "commit", "-q", "--allow-empty", "-m", "base")
        for path in ci.FIGURE_REPORTS.values():
            self.write(path, totals())
        self.write(ci.PIT_REPORT, mutations("true", "true", "false"))

    def run_figures(self) -> Run:
        return subprocess.run([sys.executable, "-I", str(SCRIPT), "--figures"], cwd=self.repo, capture_output=True, text=True)

    def test_every_module_is_reported(self) -> None:
        self.assertEqual(list(ci.FIGURE_REPORTS), ["overall", "app", "core/domain", "core/data"])

    def test_counts_come_from_the_report_counters_and_pit_is_on_core_domain_only(self) -> None:
        self.write(ci.FIGURE_REPORTS["core/data"], totals(line=(30, 10), branch=(7, 0)))
        r = self.run_figures()
        self.assertEqual(r.returncode, 0, r.stderr)
        rows = [line.split(",") for line in r.stdout.splitlines()]
        self.assertEqual(
            [x[2:] for x in rows],
            [
                ["overall", "9", "10", "8", "10", "", ""],
                ["app", "9", "10", "8", "10", "", ""],
                ["core/domain", "9", "10", "8", "10", "2", "3"],
                ["core/data", "10", "40", "0", "7", "", ""],
            ],
        )
        self.assertRegex(rows[0][0], r"^\d{4}-\d\d-\d\d$")
        self.assertRegex(rows[0][1], r"^[0-9a-f]{12}$")
        self.assertEqual(ci.figure_problems("\n".join([ci.FIGURES_HEADER, *r.stdout.splitlines()]) + "\n"), [])

    def test_missing_or_unusable_input_prints_nothing(self) -> None:
        data = ci.FIGURE_REPORTS["core/data"]
        cases = [
            (data, None),
            (ci.PIT_REPORT, None),
            (data, "<report"),
            (data, "<html/>"),
            (data, totals(line=None)),
            (data, totals(branch=None)),
            (data, totals(line=(0, 0))),
            (ci.PIT_REPORT, mutations()),
        ]
        for path, text in cases:
            with self.subTest(path=path, text=text):
                good = (self.repo / path).read_text()
                (self.repo / path).unlink() if text is None else self.write(path, text)
                r = self.run_figures()
                self.assertEqual((r.returncode, r.stdout), (2, ""), r.stderr)
                self.assertIn("coverage_impact:", r.stderr)
                self.write(path, good)

    def test_uncommitted_sources_are_refused(self) -> None:
        """The rows name HEAD, so a source or build file that differs from it would be recorded on the wrong commit."""
        for name in ("core/A.kt", "build.gradle.kts", "gradle/libs.versions.toml"):
            self.write(name, "a\n")
            git(self.repo, "add", name)
            git(self.repo, "commit", "-qm", name)
            with self.subTest(name=name):
                self.write(name, "b\n")
                r = self.run_figures()
                self.assertEqual((r.returncode, r.stdout), (2, ""), r.stderr)
                self.assertIn("uncommitted", r.stderr)
                self.write(name, "a\n")
        self.write("docs/metrics/coverage.csv", "a\n")
        git(self.repo, "add", "docs")
        self.assertEqual(self.run_figures().returncode, 0)  # the file the rows go into may be edited

    def assert_refused(self) -> None:
        r = self.run_figures()
        self.assertEqual((r.returncode, r.stdout), (2, ""), r.stderr)
        self.assertIn("uncommitted", r.stderr)

    def test_untracked_sources_are_refused(self) -> None:
        """Gradle compiles and counts a file git does not track yet (R1-01); ignored build output is not a source."""
        self.write(".gitignore", "build/\n")
        self.write("core/domain/build/generated/Gen.kt", "a\n")
        self.assertEqual(self.run_figures().returncode, 0)
        for name in ("core/domain/src/test/kotlin/NewTest.kt", "core/data/src/main/res/values/new.xml"):
            with self.subTest(name=name):
                self.write(name, "a\n")
                self.assert_refused()
                (self.repo / name).unlink()

    def test_modified_properties_are_refused(self) -> None:
        self.write("gradle.properties", "a=1\n")
        git(self.repo, "add", "gradle.properties")
        git(self.repo, "commit", "-qm", "properties")
        self.write("gradle.properties", "a=2\n")
        self.assert_refused()

    def test_checked_in_figures_are_well_formed(self) -> None:
        self.assertEqual(ci.figure_problems((ROOT / "docs/metrics/coverage.csv").read_text(encoding="utf-8")), [])

    def test_malformed_figure_files_are_flagged(self) -> None:
        rows = [f"2026-12-22,abcdef012345,{s},9,10,8,10,{'2,3' if s == 'core/domain' else ','}" for s in ci.FIGURE_REPORTS]
        good = "\n".join([ci.FIGURES_HEADER, *rows]) + "\n"
        self.assertEqual(ci.figure_problems(good), [])
        cases = [
            good.replace(ci.FIGURES_HEADER, "date,commit"),
            ci.FIGURES_HEADER + "\n",  # no rows: no baseline
            good.replace("9,10", "11,10", 1),
            good.replace("9,10", "x,10", 1),
            good.replace("9,10", "0,0", 1),
            good.replace("2,3", ","),
            good.replace("2026-12-22", "today", 1),
            good.replace(rows[3] + "\n", ""),  # a module is missing
            good + rows[0] + "\n",  # a module twice
        ]
        for text in cases:
            with self.subTest(text=text):
                self.assertNotEqual(ci.figure_problems(text), [])

    def test_core_data_applies_kover(self) -> None:
        text = (ROOT / "core/data/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn("\n    alias(libs.plugins.kover)\n", text)


FLOOR = "coverageThreshold.line=60\ncoverageThreshold.branch=40\n"
EXEC = "core/data/build/outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec"
EC = [f"core/data/build/outputs/code_coverage/{half}/debugAndroidTest/connected/test(AVD) - 14/coverage.ec" for half in ("data-1", "data-2")]


def merged(sessions: int = 3, **counts: Counts | None) -> str:
    """A totals() report made from `sessions` JaCoCo sessions (one of the JVM tests, at least one of each half of the emulator tests)."""
    info = "".join(f'<sessioninfo id="s{n}" start="1" dump="2"/>' for n in range(sessions))
    return totals(**counts).replace('<report name="Kover">', '<report name="Kover">' + info)


# trace: M2-149.1
class DeviceCoverage(RepoFiles):
    """M2-149.1: :core:data's JVM and emulator tests together (one JaCoCo report) have a floor, and give a row for coverage.csv."""

    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.repo = Path(tmp.name)
        git(self.repo, "init", "-q", "-b", "main")
        git(self.repo, "commit", "-q", "--allow-empty", "-m", "base")
        self.write(ci.DEVICE_FLOOR, "# a comment\n\n" + FLOOR)
        git(self.repo, "add", ci.DEVICE_FLOOR)
        git(self.repo, "commit", "-qm", "floor")
        self.write(".gitignore", "build/\n")
        self.write(ci.DEVICE_REPORT, merged(line=(40, 60), branch=(60, 40)))
        self.write(EXEC, "x")
        for path in EC:
            self.write(path, "x")

    def run_device(self) -> Run:
        return subprocess.run([sys.executable, "-I", str(SCRIPT), "--device"], cwd=self.repo, capture_output=True, text=True)

    def test_a_report_at_the_floor_passes_and_prints_its_row(self) -> None:
        r = self.run_device()
        self.assertEqual(r.returncode, 0, r.stderr)
        (row,) = r.stdout.splitlines()
        self.assertRegex(row, r"^\d{4}-\d\d-\d\d,[0-9a-f]{12},core/data\+emulator,60,100,40,100,,$")

    def test_below_either_floor_fails_and_still_prints_the_row(self) -> None:
        for name, line, branch in [("line", (41, 59), (60, 40)), ("branch", (40, 60), (61, 39)), ("line", (401, 599), (60, 40))]:
            with self.subTest(line=line, branch=branch):
                self.write(ci.DEVICE_REPORT, merged(line=line, branch=branch))
                r = self.run_device()
                self.assertEqual(r.returncode, 1, r.stderr)
                self.assertIn(f"{name} coverage", r.stderr)
                self.assertIn("below the floor", r.stderr)
                self.assertIn(",core/data+emulator,", r.stdout)

    def assert_unusable(self, what: str) -> None:
        r = self.run_device()
        self.assertEqual((r.returncode, r.stdout), (2, ""), r.stderr)
        self.assertIn(what, r.stderr)

    def test_a_report_without_the_data_of_both_test_kinds_is_refused(self) -> None:
        """A report made from the JVM tests alone would pass a low floor and be recorded as the merged figure."""
        for path, what in [(EXEC, "JVM tests"), (EC[0], "first half"), (EC[1], "second half")]:  # M2-260: the halves come from two jobs
            with self.subTest(path=path):
                (self.repo / path).unlink()
                self.assert_unusable(what)
                self.write(path, "")  # an empty file holds no execution data either
                self.assert_unusable(what)
                self.write(path, "x")

    def test_a_report_without_a_session_of_each_is_refused(self) -> None:
        """An .ec with no session in it, or one that arrived after the report, leaves the sessions of the others alone."""
        for sessions in (0, 1, 2):
            with self.subTest(sessions=sessions):
                self.write(ci.DEVICE_REPORT, merged(sessions, line=(0, 100), branch=(0, 100)))
                self.assert_unusable("session")

    def test_a_missing_or_unusable_report_is_refused(self) -> None:
        for text in (None, "<report", merged(line=None), merged(branch=(0, 0))):
            with self.subTest(text=text):
                if text is None:
                    (self.repo / ci.DEVICE_REPORT).unlink()
                else:
                    self.write(ci.DEVICE_REPORT, text)
                self.assert_unusable(ci.DEVICE_REPORT)

    def test_a_missing_or_malformed_floor_is_refused(self) -> None:
        (self.repo / ci.DEVICE_FLOOR).unlink()
        git(self.repo, "commit", "-qam", "no floor")
        self.assert_unusable(ci.DEVICE_FLOOR)
        cases = [
            "",
            "coverageThreshold.line=60\n",
            FLOOR + "coverageThreshold.line=0\n",  # twice: the last one would win in silence
            FLOOR.replace("60", "101"),
            FLOOR.replace("60", "-1"),
            FLOOR.replace("60", "6.5"),
            FLOOR.replace("60", ""),
            FLOOR + "coverageThreshold.lines=0\n",
        ]
        for text in cases:
            with self.subTest(text=text):
                self.write(ci.DEVICE_FLOOR, text)
                git(self.repo, "add", ci.DEVICE_FLOOR)
                git(self.repo, "commit", "-qm", "floor", "--allow-empty")
                self.assert_unusable(ci.DEVICE_FLOOR)

    def test_uncommitted_sources_are_refused(self) -> None:
        self.write("core/data/src/main/kotlin/New.kt", "a\n")
        self.assert_unusable("uncommitted")

    def test_the_figures_file_may_hold_the_merged_row_of_a_commit_once(self) -> None:
        rows = [f"2026-12-22,abcdef012345,{s},9,10,8,10,{'2,3' if s == 'core/domain' else ','}" for s in ci.FIGURE_REPORTS]
        row = "2026-12-22,abcdef012345,core/data+emulator,9,10,8,10,,"
        good = "\n".join([ci.FIGURES_HEADER, *rows, row]) + "\n"
        self.assertEqual(ci.figure_problems(good), [])
        self.assertEqual(len(ci.figure_problems(good + row + "\n")), 1)
        self.assertIn("more than one core/data+emulator row", ci.figure_problems(good + row + "\n")[0])
        for text in (
            good + row + "\n",
            good.replace(row, row.replace("9,10", "11,10")),
            good.replace(row, row + "2,3"),
            "\n".join([ci.FIGURES_HEADER, row]) + "\n",  # not instead of the four rows of a commit
        ):
            with self.subTest(text=text):
                self.assertNotEqual(ci.figure_problems(text), [])

    def test_the_floor_is_at_or_below_a_recorded_figure(self) -> None:
        """A floor comes from a measurement that docs/metrics/coverage.csv holds: at or below the merged row's percent."""
        lines = (ROOT / "docs/metrics/coverage.csv").read_text(encoding="utf-8").splitlines()
        rows = [c for c in (ln.split(",") for ln in lines) if len(c) == 9 and c[2] == ci.DEVICE_SCOPE]
        self.assertTrue(rows, f"no {ci.DEVICE_SCOPE} row")
        floors = ci.parse_floor((ROOT / ci.DEVICE_FLOOR).read_text(encoding="utf-8"))
        for key, covered, total in (("coverageThreshold.line", 3, 4), ("coverageThreshold.branch", 5, 6)):
            self.assertLessEqual(floors[key], max(100 * int(c[covered]) // int(c[total]) for c in rows), key)

    def test_the_repository_wires_it(self) -> None:
        build = (ROOT / "core/data/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn("\n    alias(libs.plugins.tally.device.coverage)\n", build)
        floors = ci.parse_floor((ROOT / ci.DEVICE_FLOOR).read_text(encoding="utf-8"))
        self.assertTrue(all(floors.values()), floors)
        plugin = (ROOT / "build-logic/src/main/kotlin/DeviceCoveragePlugin.kt").read_text(encoding="utf-8")
        report = ci.DEVICE_REPORT.removeprefix("core/data/build/")
        parts = (
            report,
            'gradleProperty("tally.deviceCoverage")',
            "enableAndroidTestCoverage",
            "enableUnitTestCoverage",
            'dependsOn("testDebugUnitTest")',
            # The JVM tests run after the emulator tests: beside them they would share the CPU, before them a failure would stop them.
            'val jvmTests = tasks.matching { it.name == "testDebugUnitTest" }',
            'jvmTests.configureEach { mustRunAfter("connectedDebugAndroidTest") }',
            'mustRunAfter("connectedDebugAndroidTest")\n                    executionData',
            '"unit_test_code_coverage/debugUnitTest/*.exec"',
            '"code_coverage/**/*.ec"',
        )
        for part in parts:
            self.assertIn(part, plugin)
        # The report is made from files: the job that joins split emulator jobs has no connected run of its own.
        self.assertNotRegex(plugin, r'dependsOn\([^)]*"connected')


class Wiring(unittest.TestCase):
    def test_repo_wiring_has_no_problems(self) -> None:
        self.assertEqual(verify_problems("\n".join(active_lines(ROOT / "scripts" / "verify.sh")) + "\n"), [])
        self.assertEqual(ci_problems((ROOT / ".github" / "workflows" / "ci.yml").read_text(encoding="utf-8")), [])

    def test_verify_mutations_are_flagged(self) -> None:
        good = "\n".join(active_lines(ROOT / "scripts" / "verify.sh")) + "\n"
        tests = "step coverage-impact-tests python3 -I scripts/test_coverage_impact.py"
        xml = "  step coverage-xml gradle koverXmlReport\n"
        impact = "  step coverage-impact python3 -I scripts/coverage_impact.py --xml build/reports/kover/report.xml --base origin/main\n"
        cases = [
            (tests + "\n", ""),
            (tests, "  " + tests),
            (xml, ""),
            (impact, ""),
            (impact, impact.replace("--base origin/main", "--base HEAD")),
            (xml + impact, impact + xml),
        ]
        show = SHOW_LINE
        cases += [
            (show + "\n", ""),
            (show, show.replace("uncovered changed lines", "- ")),
            (show, show.replace("|no coverage data", "")),
            (show, show.replace("-le 12 ] ||", "-le 12 ] &&")),
            (show, show.replace("-le 12 ]", "-le 99 ]")),
            (impact + show + "\n", show + "\n" + impact),
        ]
        for old, new in cases:
            self.assertIn(old, good)
            self.assertNotEqual(verify_problems(good.replace(old, new, 1)), [], f"not flagged: {old!r} -> {new!r}")

    def test_ci_mutations_are_flagged(self) -> None:
        good = (ROOT / ".github" / "workflows" / "ci.yml").read_text(encoding="utf-8")
        unit = good[good.index("\n  unit:\n") :]
        cases = [
            ("fetch-depth: 2", "fetch-depth: 1"),
            (CI_XML_STEP, ""),
            (CI_TESTS_STEP, ""),
            (CI_TESTS_STEP + CI_XML_STEP, CI_XML_STEP + CI_TESTS_STEP),
            (CI_XML_STEP, CI_XML_STEP.replace(">> ", "> ")),
            (CI_XML_STEP, CI_XML_STEP.replace("HEAD^1", "origin/main")),
            (CI_XML_STEP, CI_XML_STEP.replace("      - name:", "      - if: false\n        name:")),
            ("      - name: test-results gate tests", "      - continue-on-error: true\n        name: test-results gate tests"),
            ("    timeout-minutes: 30\n", "    if: false\n    timeout-minutes: 30\n"),  # a job-level if (R1-02 on #470)
        ]
        # M1-63, M1-153: the push-to-main condition is allowed on the frozen steps only, never on another step (R1-01).
        run = "        run: python3 -I scripts/test_check_test_results.py\n"
        cond = "github.event_name == 'push' && github.ref == 'refs/heads/main'"
        cases += [
            (run, f"        if: {cond}\n" + run),
            (run, f"        if: {cond} || true\n" + run),
            (run, "        if: github.event_name == 'push'\n" + run),
            (run, "        if: github.ref == 'refs/heads/main'\n" + run),
            # M1-164: the failure-only report upload's condition is allowed once, and no other form of it.
            (run, "        if: failure()\n" + run),  # on a run step the allowance (tied to the upload step) does not apply: flagged
            (run, "        if: always()\n" + run),
            (run, "        if: failure() || always()\n" + run),
            ("        if: failure()\n", "        if: always()\n"),
            ("        if: failure()\n", "        if: failure() || true\n"),
            ("        if: failure()\n", "        if: failure()\n        continue-on-error: true\n"),
        ]
        for old, new in cases:
            self.assertIn(old, unit, old)
            mutated = good.replace(unit, unit.replace(old, new, 1), 1)
            self.assertNotEqual(ci_problems(mutated), [], f"not flagged: {old!r} -> {new!r}")


if __name__ == "__main__":
    unittest.main()
