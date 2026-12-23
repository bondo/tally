"""Tests for two narrow exceptions of the guards.sh threshold scan (task 1b, owner decision on #15 comment 7085808506).

1. Plural `thresholds` in markdown prose is prose, even on a line with a digit (see #322 comment 7085656155).
2. A removed line of a non-test .py file that mentions useJUnitPlatform or failOnNoDiscoveredTests only in a comment or a string
   literal is not a check setting (M1-68 part B). Real settings, every other keyword and gate tests (test files) still count.
3. A third exception (issue #1310): a removed `error =` or `error +=` of a Kotlin source file of the app or a core module is
   a named argument, not a check setting. Every other file and every other keyword, on the same line too, still counts.

Run: python3 -I -m unittest discover -s scripts/hooks
"""

import os
import unittest

import test_guards_sh as base

REMOVED = "guard: removed check setting:"
LOWERED = "guard: lowered threshold:"

# agents/prompts/orchestrator.md line 103 before and after PR 322 commit f7cb30e, verbatim.
L103 = (
    "Merge agent (§7.5): the merge agent merges every READY PR except the owner-only ones, one at a time. Owner-only: permissions and "
    "`.claude` settings, guard thresholds, branch protection, repository settings, network allowlists, licence acceptances, design and "
    "product sign-off, docs that are themselves a gate (a decision to approve before work relies on it), naming and protected process "
    "files. A `risk:high` PR is marked READY only after the independent second-reviewer pass is clean. Docs PRs whose owner approval "
    "can wait go to it too and carry the status line `working draft ...; not owner-approved (see issue #15)`. A merge agent you "
)
OLD_103 = L103 + (
    "create has no owner authorization in its own session: the owner authorizes it there before its first merge, and you never pass an approval on to it.\n"
)
NEW_103 = L103 + (
    "spawn needs no owner authorization in its own session (#15 comment 7085221356): it carries the tag `role:merge-agent`, its "
    "`parent_session_id` is you and the body of #15 names it as active; before its first merge it reads comment 7085221356 itself on "
    "#15 and checks that it is the owner's account, unedited, and that its first line starts with `decision (owner` (the same check as "
    "for a batch approval; the check proves the account, not the person); you never pass an approval on to it.\n"
)

# The three lines M1-68 part B changes, verbatim: scripts/check_build_guards.py line 526, scripts/check_ui_emulators.py 126 and 128.
BUILD_GUARDS_526 = "# failOnNoDiscoveredTests stay in the modules for now: the guards script reads a check setting moved to another file as removed (M1-68).\n"
UI_EMULATORS_126 = '    if not re.search(r"(?m)^\\s*unitTests\\.all \\{ it\\.useJUnitPlatform\\(\\) \\}\\s*$", build):\n'
UI_EMULATORS_128 = '            ":core:data must run its unit tests on the JUnit Platform (unitTests.all { it.useJUnitPlatform() }), "\n'


class Case(base.DiffCase):
    # Typed wrappers over the untyped DiffCase helpers, so the calls below need no ignore of their own.
    def base(self, rel: str, text: str) -> None:
        super().base(rel, text)  # type: ignore[no-untyped-call]  # justified: test_guards_sh is not typed yet

    def change(self, rel: str, text: str) -> None:
        super().change(rel, text)  # type: ignore[no-untyped-call]  # justified: test_guards_sh is not typed yet

    def assertFails(self, needle: str, *args: str, **env: str) -> None:
        super().assertFails(needle, *args, **env)  # type: ignore[no-untyped-call]  # justified: test_guards_sh is not typed yet

    def assertPasses(self, *args: str, **env: str) -> None:
        super().assertPasses(*args, **env)  # type: ignore[no-untyped-call]  # justified: test_guards_sh is not typed yet

    def removed(self, rel: str, line: str, needle: str | None = REMOVED) -> None:
        """`line` (one line of `rel`) is removed by the PR."""
        self.base(rel, "x = 1\n" + line + "\n")
        self.change(rel, "x = 1\n")
        if needle:
            self.assertFails(needle)
        else:
            self.assertPasses()


class PluralThresholdsInMarkdownProse(Case):
    def test_the_pr_322_edit_of_orchestrator_md_line_103_passes(self) -> None:
        self.base("agents/prompts/orchestrator.md", "# Orchestrator\n" + OLD_103)
        self.change("agents/prompts/orchestrator.md", "# Orchestrator\n" + NEW_103)
        self.assertPasses()

    def test_plural_prose_with_a_digit_on_the_line_passes(self) -> None:
        for line in (
            "Owner-only (§7.5): guard thresholds, branch protection and 2 more.",
            "Raise guard thresholds only with the owner (#15).",
            "See #15 for the guard thresholds; they are owner-only.",
            "Owner-only since PR 322: the guard thresholds.",
        ):
            with self.subTest(line=line):
                self.removed("agents/prompts/x.md", line, needle=None)

    def test_a_real_threshold_in_markdown_still_fails(self) -> None:
        for line in (
            "threshold: 80",
            "thresholds: 80",
            "coverage thresholds: 80",
            "coverage thresholds = 80",
            "| coverage thresholds | 80 |",
            "the coverage thresholds 80 and 60",
            "guard thresholds, minBound(80)",
            "guard threshold 600, branch protection",
            "kover thresholds",
            "thresholds, 80",
            "kover.thresholds, 80",
            "coverage thresholds.line 80",
        ):
            with self.subTest(line=line):
                self.removed("agents/prompts/x.md", line)

    def test_lowering_a_threshold_in_markdown_still_fails(self) -> None:
        self.base("agents/prompts/x.md", "coverage thresholds: 80\n")
        self.change("agents/prompts/x.md", "coverage thresholds: 70\n")
        self.assertFails(LOWERED)

    def test_the_same_prose_outside_markdown_still_fails(self) -> None:
        for rel in ("agents/roles.yaml", "config/x.toml", "scripts/gate.txt", "scripts/x.sh"):
            with self.subTest(rel=rel):
                self.removed(rel, "owner-only (7.5): guard thresholds, branch protection")


class CheckKeywordMentionsInPython(Case):
    def test_the_m1_68_part_b_lines_pass(self) -> None:
        for rel, line in (
            ("scripts/check_build_guards.py", BUILD_GUARDS_526),
            ("scripts/check_ui_emulators.py", UI_EMULATORS_126),
            ("scripts/check_ui_emulators.py", UI_EMULATORS_128),
        ):
            with self.subTest(rel=rel, line=line):
                self.removed(rel, line.rstrip("\n"), needle=None)

    def test_mentions_in_comments_and_plain_strings_pass(self) -> None:
        for line in (
            "x = 2  # failOnNoDiscoveredTests and useJUnitPlatform() move to build-logic",
            "msg = 'set failOnNoDiscoveredTests = true'  # useJUnitPlatform",
            'pat = rb"useJUnitPlatform\\(\\)", u"failOnNoDiscoveredTests"',
            'say("a \\" useJUnitPlatform()")',
        ):
            with self.subTest(line=line):
                self.removed("scripts/tool.py", line, needle=None)

    def test_a_real_setting_in_a_build_file_still_fails(self) -> None:
        for rel, line in (
            ("app/build.gradle.kts", "        unitTests.all { it.useJUnitPlatform() }"),
            ("app/build.gradle.kts", "    failOnNoDiscoveredTests = true"),
            ("app/build.gradle.kts", "    failOnNoDiscoveredTests = true // failOnNoDiscoveredTests"),
            ("app/build.gradle.kts", '    // useJUnitPlatform() moved: see "useJUnitPlatform"'),
            ("core/data/build.gradle", "    useJUnitPlatform()"),
            ("scripts/x.sh", "# failOnNoDiscoveredTests"),
        ):
            with self.subTest(rel=rel, line=line):
                self.removed(rel, line)

    def test_a_mention_removed_from_a_gate_test_still_fails(self) -> None:
        for rel in (
            "scripts/test_check_ui_emulators.py",
            "scripts/hooks/test_guards_x.py",
            "scripts/hooks/test_x",
            "scripts/check_ui_emulators_test.py",
        ):
            with self.subTest(rel=rel):
                self.removed(rel, UI_EMULATORS_128.rstrip("\n"))
                self.removed(rel, '        self.assertIn("failOnNoDiscoveredTests = true", out)  # pinned')

    def test_a_rename_to_or_from_a_test_or_non_python_file_still_fails(self) -> None:
        filler = "".join(f"value_{i} = compute_something_long({i})\n" for i in range(40))
        for old, new, line in (
            ("scripts/test_gate.py", "scripts/gate.py", UI_EMULATORS_128),
            ("scripts/gate2.py", "scripts/test_gate2.py", UI_EMULATORS_128),
            ("scripts/gate3.sh", "scripts/gate3.py", "# failOnNoDiscoveredTests\n"),
            ("scripts/gate4.py", "scripts/gate4.sh", "# failOnNoDiscoveredTests\n"),
        ):
            with self.subTest(old=old, new=new):
                self.base(old, filler + line)
                self.repo.git("mv", old, new)
                self.change(new, filler)
                self.assertIn(f"rename from {old}", self.repo.git("diff", "-M", "origin/main", "HEAD"))
                self.assertFails(REMOVED)

    def test_a_gate_test_in_a_path_with_spaces_still_fails(self) -> None:
        # The diff header splits on spaces, so `a/scripts/dir.py` and `x/y.py` must not read as the two paths.
        self.removed("scripts/dir.py x/y.py z/test_gate.py", UI_EMULATORS_128.rstrip("\n"))

    def test_a_keyword_in_code_still_fails(self) -> None:
        for line in (
            "useJUnitPlatform()  # the JUnit Platform runs every engine",
            "failOnNoDiscoveredTests = True  # see failOnNoDiscoveredTests",
            'run("x", failOnNoDiscoveredTests=True)  # "useJUnitPlatform"',
            "s = 'a' + useJUnitPlatform()",
            "s = 'a\\'' + useJUnitPlatform()",
            "s = 'unterminated useJUnitPlatform()",
            'x = f"{useJUnitPlatform()}"',
            'x = F"failOnNoDiscoveredTests"',
            'x = rf"failOnNoDiscoveredTests"',
            'x = """failOnNoDiscoveredTests',
        ):
            with self.subTest(line=line):
                self.removed("scripts/tool.py", line)

    def test_other_keywords_in_comments_and_strings_still_count(self) -> None:
        for line in (
            "x = 2  # useJUnitPlatform and warningsAsErrors",
            '"failOnNoDiscoveredTests at threshold 80",',
            "flags = ['useJUnitPlatform', 'maxIssues']",
        ):
            with self.subTest(line=line):
                self.removed("scripts/tool.py", line)


# The three lines #1310 quotes, verbatim, with the file each one is in.
APP = "app/src/main/kotlin/dk/bjarkebjarke/tally/"
ERROR_ARGS = (
    (APP + "account/DeleteAccountViewModel.kt", "        state.update { it.copy(error = DeleteAccountError.SecondFactorExpired) }"),
    (APP + "start/ResumeDeletion.kt", "        state.change { it.copy(error = DeleteAccountError.SecondFactorExpired) }"),
    (
        "app/src/test/kotlin/dk/bjarkebjarke/tally/start/ResumeDeletionTest.kt",
        "        blocked((before as ResumeState.Blocked).ui.copy(error = DeleteAccountError.SecondFactorExpired))",
    ),
)
ARG_LINE = ERROR_ARGS[0][1]


# trace: M2-171
class KotlinErrorArgumentInAppCode(Case):
    def test_the_issue_1310_lines_pass_when_removed_or_changed(self) -> None:
        for rel, line in ERROR_ARGS:
            with self.subTest(rel=rel, how="removed"):
                self.removed(rel, line, needle=None)
            with self.subTest(rel=rel, how="changed"):
                self.base(rel, line + "\n")
                self.change(rel, line.replace("SecondFactorExpired", "Offline") + "\n")
                self.assertPasses()

    def test_every_kotlin_source_set_of_the_app_and_a_core_module_passes(self) -> None:
        for rel in (
            "app/src/main/kotlin/A.kt",
            "app/src/debug/java/B.kt",
            "app/src/androidTest/kotlin/C.kt",
            "core/data/src/main/kotlin/D.kt",
            "core/domain/src/test/kotlin/E.kt",
        ):
            for line in ("    error = null,", '    error += "second"', "    val failed = result.error == null"):
                with self.subTest(rel=rel, line=line):
                    self.removed(rel, line, needle=None)

    def test_the_same_line_in_any_other_file_still_fails(self) -> None:
        for rel in (
            "app/build.gradle.kts",
            "build.gradle",
            "core/data/build.gradle.kts",
            "build-logic/src/main/kotlin/Convention.kt",
            "build-logic/src/main/kotlin/android.gradle.kts",
            "app/src/main/kotlin/script.kts",
            "app/lint.gradle.kts",
            "app/helper.kt",
            "app/src/main/java/F.java",
            "app/src/main/res/xml/lint.xml",
            "core/src/main/kotlin/G.kt",
            "benchmark/src/main/java/H.kt",
            "tools/app/src/main/kotlin/I.kt",
            "config/detekt/detekt.yml",
            "lint.xml",
        ):
            with self.subTest(rel=rel):
                self.removed(rel, ARG_LINE)
                self.removed(rel, '        error += "MissingTranslation"')

    def test_every_other_keyword_still_counts_in_app_kotlin(self) -> None:
        for line in (
            "it.copy(error = e, threshold = 80)",
            "it.copy(error = e) // useJUnitPlatform",
            "error = warningsAsErrors",
            "error += maxIssues",
            "f(error = e, fail_under = 1)",
            "f(error = e, failOnNoDiscoveredTests = true)",
            "f(error = e, failOnSeverity = s)",
            "f(error = e, fatal = true)",
            "f(error = e, minBound(80))",
            "fatal += error",
        ):
            with self.subTest(line=line):
                self.removed("app/src/main/kotlin/A.kt", line)

    def test_lowering_a_threshold_on_an_error_line_still_fails(self) -> None:
        self.base("core/data/src/main/kotlin/A.kt", "f(error = e, threshold = 80)\n")
        self.change("core/data/src/main/kotlin/A.kt", "f(error = e, threshold = 70)\n")
        self.assertFails(LOWERED)

    def test_a_rename_does_not_open_a_way_around(self) -> None:
        filler = "".join(f"val value{i} = computeSomethingLong({i})\n" for i in range(40))
        for n, (old, new) in enumerate(
            (
                ("app/build.gradle.kts", "app/src/main/kotlin/Moved{n}.kt"),
                ("app/src/main/kotlin/Old{n}.kt", "app/moved{n}.gradle.kts"),
                ("app/src/main/kotlin/Old{n}.kt", "build-logic/src/main/kotlin/Moved{n}.kt"),
                ("lib{n}/settings.gradle", "core/data/src/main/kotlin/Moved{n}.kt"),
            )
        ):
            old, new = old.format(n=n), new.format(n=n)
            with self.subTest(old=old, new=new):
                body = filler.replace("value", f"v{n}x")
                self.base(old, body + ARG_LINE + "\n")
                os.makedirs(os.path.dirname(os.path.join(self.repo.dir, new)), exist_ok=True)
                self.repo.git("mv", old, new)
                self.change(new, body)
                self.assertIn(f"rename from {old}", self.repo.git("diff", "-M", "origin/main", "HEAD"))
                self.assertFails(REMOVED)

    def test_a_rename_between_two_app_or_core_sources_passes(self) -> None:
        body = "".join(f"val value{i} = computeSomethingLong({i})\n" for i in range(40))
        old, new = "app/src/main/kotlin/Old.kt", "core/data/src/main/kotlin/New.kt"
        self.base(old, body + ARG_LINE + "\n")
        os.makedirs(os.path.dirname(os.path.join(self.repo.dir, new)), exist_ok=True)
        self.repo.git("mv", old, new)
        self.change(new, body + ARG_LINE.replace("SecondFactorExpired", "Offline") + "\n")
        self.assertIn(f"rename from {old}", self.repo.git("diff", "-M", "origin/main", "HEAD"))
        self.assertPasses()

    def test_the_exception_ends_at_the_next_file_of_the_same_diff(self) -> None:
        app, build = "app/src/main/kotlin/A.kt", "core/data/build.gradle.kts"  # git lists the app file first
        self.base(app, ARG_LINE + "\n")
        self.base(build, 'x = 1\n        error += "MissingTranslation"\n')
        self.change(app, ARG_LINE.replace("SecondFactorExpired", "Offline") + "\n")
        self.change(build, "x = 1\n")
        self.assertFails(REMOVED + ' error += "MissingTranslation"')

    def test_a_path_with_spaces_still_fails(self) -> None:
        # The diff header splits on spaces, so the first two words here must not read as two app source paths.
        self.removed("app/src/x.kt b/app/src/y.kt z/build.gradle", ARG_LINE)


if __name__ == "__main__":
    unittest.main()
