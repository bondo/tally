"""Tests for scripts/guards.sh, run against throwaway git repos. Run: python3 -I -m unittest discover -s scripts/hooks

Every guard has a case that must fail and a neighbouring case that must pass, so a guard that
stops firing (or starts firing on clean code) breaks this suite.
"""

import os
import re
import shutil
import subprocess
import tempfile
import unittest

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)

HERE = os.path.dirname(os.path.abspath(__file__))
GUARDS = os.path.join(HERE, "..", "guards.sh")

GIT_ENV = {
    "GIT_AUTHOR_NAME": "t",
    "GIT_AUTHOR_EMAIL": "t@example.invalid",
    "GIT_COMMITTER_NAME": "t",
    "GIT_COMMITTER_EMAIL": "t@example.invalid",
}


def pad_short_reasons(text):
    """Owner decision (#46): a `justified:` reason needs 3 words. Most fixtures below predate that and use a short reason
    ("CLI output") only as the marker that must waive a hit, so write() pads a reason of 1 or 2 words. A reason with no
    letter or digit at all is left alone, and the tests of the rule itself write with raw=True."""

    def pad(m):
        # Same cut as just() in guards.sh, except the HTML comment closer (CodeQL reads a regex with it as a bad HTML filter; no fixture
        # has words after one).
        reason = re.split(r"\*/|[ \t](?:#|//)[ \t]*[A-Za-z]", m.group(2))[0]
        n = len(re.findall(r"[A-Za-z]{2,}", reason))
        return m.group(1) + ("fixture padding words " if n < 3 and re.search(r"[A-Za-z0-9]", m.group(2)) else "") + m.group(2)

    return re.sub(r"(justified:[ \t]*)([^\n]*)", pad, text)


class Repo:
    def __init__(self):
        self.dir = tempfile.mkdtemp(prefix="guards-test-")
        os.makedirs(os.path.join(self.dir, "scripts"))
        shutil.copy(GUARDS, os.path.join(self.dir, "scripts", "guards.sh"))
        shutil.copy(os.path.join(os.path.dirname(GUARDS), "pr_size.py"), os.path.join(self.dir, "scripts", "pr_size.py"))  # the size count (M1-237)
        self.git("init", "-q", "-b", "work")
        self.write("README.txt", "hello\n")
        self.commit("base")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def git(self, *args):
        r = subprocess.run(["git", *args], cwd=self.dir, capture_output=True, text=True, env=dict(os.environ, **GIT_ENV))
        assert r.returncode == 0, (args, r.stderr)
        return r.stdout

    def write(self, rel, text, raw=False):
        path = os.path.join(self.dir, rel)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w") as f:
            f.write(text if raw else pad_short_reasons(text))

    def write_bytes(self, rel, size):
        path = os.path.join(self.dir, rel)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as f:
            f.write(b"x" * size)

    def commit(self, msg="c"):
        self.git("add", "-A")
        self.git("commit", "-q", "-m", msg)

    def guards(self, *args, **env):
        e = {k: v for k, v in os.environ.items() if k not in ("CI", "GUARD_BASE", "GOLDEN_UPDATE", "GUARD_MAX_DIFF")}
        e.update(env)
        r = subprocess.run(["bash", "scripts/guards.sh", *args], cwd=self.dir, capture_output=True, text=True, env=e)
        return r.returncode, r.stdout + r.stderr

    def cleanup(self):
        shutil.rmtree(self.dir, ignore_errors=True)


class GuardsCase(unittest.TestCase):
    def setUp(self):
        self.repo = Repo()
        self.addCleanup(self.repo.cleanup)

    def assertFails(self, needle, *args, **env):
        rc, out = self.repo.guards(*args, **env)
        self.assertNotEqual(rc, 0, out)
        self.assertIn(needle, out)

    def assertPasses(self, *args, **env):
        rc, out = self.repo.guards(*args, **env)
        self.assertEqual(rc, 0, out)
        self.assertIn("guards: ok", out)


class CleanAndDisabledTests(GuardsCase):
    def test_clean_repo_passes(self):
        self.repo.write("app/src/test/kotlin/A.kt", "class A { @Test fun ok() {} }\n")
        self.repo.commit()
        self.assertPasses()

    def test_disabled_annotation_forms_fail(self):
        forms = [
            "@Ignore",
            "@Ignored",
            "@org.junit.Ignore",
            "@kotlin.test.Ignore",
            "@Disabled",
            '@Disabled("x")',
            "@DisabledOnOs(OS.LINUX)",
            "@org.junit.jupiter.api.Disabled",
            '@org.junit.jupiter.api.DisabledIf("c")',
            '@EnabledIf("c")',
            "@org.junit.jupiter.api.condition.EnabledOnOs(OS.MAC)",
        ]
        for form in forms:
            with self.subTest(form=form):
                self.repo.write("core/src/test/kotlin/B.kt", f"class B {{ {form} @Test fun t() {{}} }}\n")
                self.repo.commit()
                self.assertFails("guard: disabled test:")
        self.repo.write("core/src/test/kotlin/B.kt", "class B { @Test fun t() {} }\n")
        self.repo.commit()
        self.assertPasses()

    def test_aliased_and_backticked_disabled_annotations_fail(self):
        """R10-11."""
        forms = [
            "import org.junit.jupiter.api.Disabled as Off\nclass B { @Off @Test fun t() {} }",
            "typealias Later = org.junit.Ignore\nclass B { @Later @Test fun t() {} }",
            "class B { @`Disabled` @Test fun t() {} }",
            "class B { @org.junit.jupiter.api.`Disabled` @Test fun t() {} }",
        ]
        for form in forms:
            with self.subTest(form=form):
                self.repo.write("core/src/test/kotlin/B.kt", form + "\n")
                self.repo.commit()
                self.assertFails("guard: disabled test:")
        self.repo.write("core/src/test/kotlin/B.kt", "import org.junit.jupiter.api.Test as T\nclass B { @T fun t() {} }\n")
        self.repo.commit()
        self.assertPasses()

    def test_typealias_pattern_does_not_flag_ordinary_production_types(self):
        """R11-09."""
        self.repo.write("app/src/main/kotlin/X.kt", "class DisabledReasons\ntypealias Reasons = DisabledReasons\ntypealias L = OnDisabledChangeListener\n")
        self.repo.commit()
        self.assertPasses()

    def test_typealias_pattern_does_not_flag_production_types_named_disabled_in_on_for(self):
        """R12-03 (#27): only the real JUnit Disabled* annotation names count, not any type that starts with them."""
        self.repo.write(
            "app/src/main/kotlin/Y.kt",
            "typealias A = DisabledInventory\ntypealias B = DisabledOnboardingStep\ntypealias C = DisabledForecast\n"
            "typealias D = DisabledIfaceNotes\ntypealias E = com.example.DisabledInput\n",
        )
        self.repo.commit()
        self.assertPasses()

    def test_typealias_pattern_still_flags_every_real_junit_disabled_annotation(self):
        """R12-03 (#27) negative cases: the aliases the pattern was written for must keep failing."""
        names = [
            "Disabled",
            "DisabledIf",
            "DisabledIfEnvironmentVariable",
            "DisabledIfEnvironmentVariables",
            "DisabledIfSystemProperty",
            "DisabledIfSystemProperties",
            "DisabledOnOs",
            "DisabledOnJre",
            "DisabledOnJreRange",
            "DisabledForJreRange",
            "DisabledInNativeImage",
        ]
        for name in names:
            with self.subTest(name=name):
                self.repo.write("core/src/test/kotlin/Z.kt", f"typealias Later = org.junit.jupiter.api.condition.{name}\n")
                self.repo.commit()
                self.assertFails("guard: disabled test:")

    def test_imported_python_skip_decorators_fail(self):
        """R10-10: the plain imported form."""
        for body in ("from unittest imp" + "ort skip\n@" + "skip('x')\n", "from unittest imp" + "ort skip" + "If\n@" + "skip" + "If(True, 'x')\n"):
            with self.subTest(body=body):
                self.repo.write("scripts/hooks/test_a.py", "import unittest\n" + body + "class T(unittest.TestCase):\n    def test_a(self): pass\n")
                self.repo.commit()
                self.assertFails("guard: skipped python test:")

    def test_python_skip_forms_in_hook_tests_fail_even_in_the_guard_suite(self):
        """R10-10: the hook suites are a CI gate, so skipping one must fail like skipping a Kotlin test."""
        forms = [
            "@unittest." + "skip('flaky')",
            "@unittest." + "skip" + "If(True, 'x')",
            "@unittest." + "skip" + "Unless(False, 'x')",
            "self.skip" + "Test('x')",
            "raise unittest.Skip" + "Test('x')",
            "@unittest.expected" + "Failure",
        ]
        for name in ("test_something.py", "test_guards_sh.py"):
            for form in forms:
                with self.subTest(file=name, form=form):
                    self.repo.write("scripts/hooks/" + name, f"import unittest\nclass T(unittest.TestCase):\n    {form}\n    def test_a(self): pass\n")
                    self.repo.commit()
                    self.assertFails("guard: skipped python test:")
        self.repo.write("scripts/hooks/test_something.py", "import unittest\nclass T(unittest.TestCase):\n    def test_a(self): pass\n")
        self.repo.write("scripts/hooks/test_guards_sh.py", "# skipped diff-based checks are mentioned in prose\n")
        self.repo.commit()
        self.assertPasses()

    def test_focused_and_skipped_js_tests_fail(self):
        for form in ["it.only('a', () => {})", "describe.skip('a', () => {})", "xit('a', () => {})", "fit('a', () => {})"]:
            with self.subTest(form=form):
                self.repo.write("firebase/test/a.test.js", form + "\n")
                self.repo.commit()
                self.assertFails("guard: disabled")
        self.repo.write("firebase/test/a.test.js", "it('a', () => {})\n")
        self.repo.commit()
        self.assertPasses()

    # Compose's WindowInsets.only(WindowInsetsSides) in app/src/main Kotlin is not a focused test.
    # trace: M2-200
    INSETS = "WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)"

    def assertRefused(self, rel, text, *args):
        self.repo.write(rel, text + "\n")
        self.repo.git("add", "-A")
        self.assertFails("guard: disabled test: " + rel + ":", *args)
        self.repo.git("rm", "-q", "-f", rel)

    def test_window_insets_only_passes_in_production_kotlin(self):
        self.repo.write(
            "app/src/main/kotlin/dk/S.kt",
            "\n".join(
                [
                    "val a = Modifier.windowInsetsPadding(" + self.INSETS + ")",
                    "val b = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)",
                    "val c = listOf(x.only(WindowInsetsSides.Start), y.only(WindowInsetsSides.End))",
                ]
            )
            + "\n",
        )
        self.repo.git("add", "-A")
        self.assertPasses("--staged")
        self.repo.commit()
        self.assertPasses()

    def test_window_insets_only_is_still_refused_outside_app_production_kotlin(self):
        paths = [
            "app/src/test/kotlin/A.kt",
            "app/src/androidTest/kotlin/A.kt",
            "app/src/testDebug/kotlin/A.kt",
            "app/src/sharedTest/kotlin/A.kt",
            "app/src/testFixtures/kotlin/A.kt",
            "app/src/debug/kotlin/A.kt",
            "core/testing/src/main/kotlin/A.kt",
            "core/testing-android/src/main/kotlin/A.kt",
            "core/data/src/main/kotlin/A.kt",
            "processdeath/src/main/kotlin/A.kt",
            "firebase/test/a.test.js",
            "firebase/test/a.test.ts",
            "firebase/test/A.kt",
            "app/src/main/assets/a.js",
            "app/src/main/kotlin/a.ts",
            "app/src/main/kotlin/a.kts",
            "app/src/main/java/A.java",
            "odd/ATest.kt",
            "odd/app/src/main/kotlin/A.kt",
            "app/src/test/app/src/main/A.kt",
            "ATest.kt",
            # Test-named folders and files inside app/src/main, and a folder whose name looks like a grep hit.
            "app/src/main/test/kotlin/A.kt",
            "app/src/main/kotlin/test/A.kt",
            "app/src/main/kotlin/androidTest/dk/A.kt",
            "app/src/main/kotlin/testing/A.kt",
            "app/src/main/kotlin/FooTest.kt",
            "app/src/main/kotlin/FooTests.kt",
            "app/src/main/x.kt:1:/a.js",
        ]
        for rel in paths:
            self.repo.write(rel, "val a = " + self.INSETS + "\n")
        self.repo.git("add", "-A")
        for args in ([], ["--staged"]):
            rc, out = self.repo.guards(*args)
            self.assertNotEqual(rc, 0, out)
            for rel in paths:
                with self.subTest(rel=rel, args=args):
                    self.assertIn("guard: disabled test: " + rel + ":1:", out)

    def test_focused_and_skipped_forms_are_still_refused_in_app_production_kotlin(self):
        for line in [
            'describe.only("a") {}',
            'describe.skip("a") {}',
            "it.only('a')",
            "x.only(name)",
            "x.only()",
            "x.only(",
            "x.only(MyWindowInsetsSides.Top)",
            "x.only(WindowInsetsSides)",
            "x.skip(WindowInsetsSides.Top)",
            "x.only(WindowInsetsSides.Top.toString()) {}",
            'x.only(WindowInsetsSides.Top, "a")',
            "x.only(WindowInsetsSides.Top + name)",
            'x.only( "a" ) // .only(WindowInsetsSides.Top)',
            "x.only(WindowInsetsSides.Top,)",
            "x.only( WindowInsetsSides.Top )",
            "x.only(sides = WindowInsetsSides.Top)",
            "x.only(Horizontal)",
            "a(" + self.INSETS + '); describe.only("a") {}',
            'describe.only("a") { a(' + self.INSETS + ") }",
            "a(" + self.INSETS + "); b.skip(1)",
            "@Ignore val a = " + self.INSETS,
            "@Disabled val a = " + self.INSETS,
        ]:
            with self.subTest(line=line):
                self.assertRefused("app/src/main/kotlin/S.kt", line)

    def test_window_insets_exemption_covers_one_line_not_the_whole_file(self):
        self.repo.write("app/src/main/kotlin/S.kt", "val a = " + self.INSETS + '\nfun f() = describe.only("a")\nval b = ' + self.INSETS + "\n")
        self.repo.commit()
        rc, out = self.repo.guards()
        self.assertNotEqual(rc, 0, out)
        self.assertEqual(
            [x for x in out.splitlines() if x.startswith("guard: disabled test:")],
            ['guard: disabled test: app/src/main/kotlin/S.kt:2:fun f() = describe.only("a")'],
        )

    def test_window_insets_exemption_holds_for_a_very_long_line(self):
        """A second hit at the far end of a long line must not be lost with the exemption."""
        self.assertRefused("app/src/main/kotlin/L.kt", "d.skip(1); val a = " + self.INSETS + '; val b = "' + "x" * 300000 + '"')

    def test_window_insets_exemption_keeps_the_hit_when_its_sed_or_grep_fails(self):
        """R1-01: a fake tool earlier on PATH fails only for the exemption's own call, else runs the real one."""
        self.repo.write("app/src/main/kotlin/S.kt", 'describe.only("a")\n')
        self.repo.git("add", "-A")
        for tool, fails_on, rc in (("sed", "*WindowInsetsSides*", 1), ("grep", "-cE", 2)):
            with self.subTest(tool=tool):
                bin_dir = tempfile.mkdtemp(prefix="guards-bin-")
                self.addCleanup(shutil.rmtree, bin_dir)
                fake = os.path.join(bin_dir, tool)
                with open(fake, "w") as f:
                    f.write(f'#!/bin/sh\nfor a; do case $a in {fails_on}) exit {rc};; esac; done\nexec {shutil.which(tool)} "$@"\n')
                os.chmod(fake, 0o755)
                self.assertFails("guard: disabled test: app/src/main/kotlin/S.kt:1:", "--staged", PATH=bin_dir + os.pathsep + os.environ["PATH"])

    def test_enabled_false_is_allowed_in_production_code_only(self):
        self.repo.write("app/src/main/kotlin/P.kt", "val x = Feature(enabled = false)\n")
        self.repo.commit()
        self.assertPasses()
        self.repo.write("app/src/test/kotlin/P.kt", "val x = Feature(enabled = false)\n")
        self.repo.commit()
        self.assertFails("guard: disabled or focused test:")

    def test_disabling_tests_through_build_config_fails(self):
        for line in ["tasks.test { enabled = false }", 'excludeTests("x")', "failOnNoDiscoveredTests = false"]:
            with self.subTest(line=line):
                self.repo.write("core/build.gradle.kts", line + "\n")
                self.repo.commit()
                rc, out = self.repo.guards()
                self.assertNotEqual(rc, 0, out)
        self.repo.write("core/build.gradle.kts", 'plugins { kotlin("jvm") }\n')
        self.repo.commit()
        self.assertPasses()


class Suppressions(GuardsCase):
    def test_unjustified_suppression_fails_and_justified_passes(self):
        self.repo.write("app/src/main/kotlin/S.kt", '@Suppress("X") fun f() {}\n')
        self.repo.commit()
        self.assertFails("guard: unjustified suppression:")
        self.repo.write("app/src/main/kotlin/S.kt", '@Suppress("X") fun f() {} // justified: generated callback signature\n')
        self.repo.commit()
        self.assertPasses()

    def test_empty_justification_fails(self):
        self.repo.write("app/src/main/kotlin/S.kt", '@Suppress("X") fun f() {} // justified:\n')
        self.repo.commit()
        self.assertFails("guard: unjustified suppression:")

    def test_weakened_settings_fail(self):
        for line in [
            "ignoreFailures = true",
            "abortOnError = false",
            "warningsAsErrors = false",
            "active: false",
            "maxIssues: 5",
            'disable += "MissingTranslation"',
        ]:
            with self.subTest(line=line):
                self.repo.write("config/x.txt", line + "\n")
                self.repo.commit()
                self.assertFails("guard: unjustified suppression:")


# (path, unjustified line, same line with the language's justification). The justified form must pass, the bare one must fail.
SUPPRESSION_SYNTAX = [
    ("a.py", "import os  # noqa: F401", "import os  # noqa: F401  # justified: re-export for callers"),
    ("a.py", "import os  # NOQA", "import os  # NOQA  # justified: re-export for callers"),
    ("a.py", "# ruff: noqa: E402", "# ruff: noqa: E402  # justified: path set up first"),
    ("a.py", "# flake8: noqa", "# flake8: noqa  # justified: generated file"),
    ("a.py", "x: int = f()  # type: ignore[attr-defined]", "x: int = f()  # type: ignore[attr-defined]  # justified: stub lacks attr"),
    ("a.py", "# mypy: ignore-errors", "# mypy: ignore-errors  # justified: vendored module"),
    ("a.py", "if x:  # pragma: no cover", "if x:  # pragma: no cover  # justified: debug only"),
    ("a.py", "if x:  # pragma: no branch", "if x:  # pragma: no branch  # justified: loop always runs"),
    ("a.py", "# fmt: off", "# fmt: off  # justified: aligned table"),
    ("a.py", "y = 1  # fmt: skip", "y = 1  # fmt: skip  # justified: aligned table"),
    ("a.py", "# yapf: disable", "# yapf: disable  # justified: aligned table"),
    ("a.py", "import b  # isort: skip", "import b  # isort: skip  # justified: order matters"),
    ("a.ts", "// eslint-disable-next-line no-console", "// eslint-disable-next-line no-console -- justified: CLI output"),
    ("a.ts", "foo(); // eslint-disable-line no-console", "foo(); // eslint-disable-line no-console // justified: CLI output"),
    ("a.js", "/* eslint-disable */", "/* eslint-disable -- justified: generated file */"),
    ("a.ts", "// @ts-ignore", "// @ts-ignore justified: upstream typing bug"),
    ("a.ts", "// @ts-expect-error", "// @ts-expect-error justified: upstream typing bug"),
    ("a.ts", "// @ts-nocheck", "// @ts-nocheck justified: generated file"),
    ("a.js", "/* c8 ignore next */", "/* c8 ignore next -- justified: unreachable guard */"),
    ("a.ts", "/* istanbul ignore next */", "/* istanbul ignore next -- justified: unreachable guard */"),
    ("a.ts", "/* v8 ignore next */", "/* v8 ignore next -- justified: unreachable guard */"),
    ("a.ts", "// prettier-ignore", "// prettier-ignore justified: aligned table"),
    ("a.ts", "// biome-ignore lint/suspicious/noExplicitAny: ok", "// biome-ignore lint/suspicious/noExplicitAny: ok // justified: JSON boundary"),
    ("app/src/main/kotlin/F.kt", "// @formatter:off", "// @formatter:off // justified: aligned table"),
    # R1-03: inline ESLint rule config and mypy per-file flags
    ("a.js", '/* eslint no-console: "off" */', '/* eslint no-console: "off" -- justified: CLI output */'),
    ("a.js", "/* eslint no-console: 0 */", "/* eslint no-console: 0 -- justified: CLI output */"),
    ("a.ts", "/*eslint eqeqeq: 0*/", "/*eslint eqeqeq: 0 -- justified: legacy */"),
    ("a.py", "# mypy: no-strict-optional", "# mypy: no-strict-optional  # justified: migration in progress"),
    ("a.py", "# mypy: no-warn-unused-ignores", "# mypy: no-warn-unused-ignores  # justified: migration in progress"),
    ("a.py", "# mypy: disallow-untyped-defs=False", "# mypy: disallow-untyped-defs=False  # justified: migration in progress"),
    ("a.py", "# mypy: check-untyped-defs=False", "# mypy: check-untyped-defs=False  # justified: migration in progress"),
    ("a.py", "# mypy: ignore-missing-imports", "# mypy: ignore-missing-imports  # justified: untyped dependency"),
    ("a.py", "# mypy: follow-imports=skip", "# mypy: follow-imports=skip  # justified: untyped dependency"),
    # R1-04: coverage.py accepts these spellings of its default exclude regex
    ("a.py", "if x:  # pragma no cover", "if x:  # pragma no cover  # justified: debug only"),
    ("a.py", "if x:  # PRAGMA: NO COVER", "if x:  # PRAGMA: NO COVER  # justified: debug only"),
    ("a.py", "for i in y:  # pragma nobranch", "for i in y:  # pragma nobranch  # justified: loop always runs"),
]

# (path, unjustified line, same line with a justification)
CONFIG_RELAXATIONS = [
    ("ruff.toml", "extend-per-file-ignores = {}", "extend-per-file-ignores = {}  # justified: tests may assert"),
    ("pyproject.toml", 'ignore = ["E501"]', 'ignore = ["E501"]  # justified: long URLs'),
    ("ruff.toml", 'extend-ignore = ["E501"]', 'extend-ignore = ["E501"]  # justified: long URLs'),
    ("ruff.toml", 'exclude = ["gen"]', 'exclude = ["gen"]  # justified: generated code'),
    ("ruff.toml", 'extend-exclude = ["gen"]', 'extend-exclude = ["gen"]  # justified: generated code'),
    (".flake8", "ignore = E501", "ignore = E501  # justified: long URLs"),
    ("mypy.ini", "ignore_errors = True", "ignore_errors = True  # justified: vendored module"),
    ("pyproject.toml", "ignore_errors = true", "ignore_errors = true  # justified: vendored module"),
    ("mypy.ini", "ignore_missing_imports = True", "ignore_missing_imports = True  # justified: untyped dependency"),
    ("mypy.ini", "strict = False", "strict = False  # justified: migration in progress"),
    ("pyproject.toml", "strict = false", "strict = false  # justified: migration in progress"),
    ("mypy.ini", "disallow_untyped_defs = False", "disallow_untyped_defs = False  # justified: migration in progress"),
    ("mypy.ini", "check_untyped_defs = false", "check_untyped_defs = false  # justified: migration in progress"),
    ("mypy.ini", "warn_unused_ignores = False", "warn_unused_ignores = False  # justified: migration in progress"),
    ("mypy.ini", "follow_imports = skip", "follow_imports = skip  # justified: untyped dependency"),
    ("mypy.ini", "disable_error_code = attr-defined", "disable_error_code = attr-defined  # justified: stub lacks attr"),
    ("mypy.ini", "allow_untyped_defs = True", "allow_untyped_defs = True  # justified: migration in progress"),
    ("tsconfig.json", '"strict": false,', '"strict": false, // justified: migration in progress'),
    ("firebase/test/tsconfig.json", '"noImplicitAny": false,', '"noImplicitAny": false, // justified: migration in progress'),
    ("tsconfig.json", '"noUncheckedIndexedAccess": false', '"noUncheckedIndexedAccess": false // justified: migration in progress'),
    ("tsconfig.json", '"exactOptionalPropertyTypes": false', '"exactOptionalPropertyTypes": false // justified: migration in progress'),
    ("tsconfig.base.json", '"checkJs": false', '"checkJs": false // justified: migration in progress'),
    ("eslint.config.js", "'no-console': 'off',", "'no-console': 'off', // justified: CLI output"),
    ("eslint.config.mjs", '"no-console": 0,', '"no-console": 0, // justified: CLI output'),
    ("eslint.config.js", "'no-console': ['off'],", "'no-console': ['off'], // justified: CLI output"),
    ("eslint.config.js", "'no-console': 'warn',", "'no-console': 'warn', // justified: CLI output"),
    ("eslint.config.js", "ignores: ['gen/**'],", "ignores: ['gen/**'], // justified: generated code"),
    (".eslintrc.json", '"ignorePatterns": ["gen"],', '"ignorePatterns": ["gen"], // justified: generated code'),
    ("eslint.config.js", "reportUnusedDisableDirectives: false,", "reportUnusedDisableDirectives: false, // justified: legacy"),
    (".coveragerc", "omit = */tests/*", "omit = */tests/*  # justified: test code"),
    (".coveragerc", "exclude_lines =", "exclude_lines =  # justified: debug only"),
    ("pyproject.toml", 'exclude_also = ["if x:"]', 'exclude_also = ["if x:"]  # justified: debug only'),
    ("vitest.config.ts", "coveragePathIgnorePatterns: ['gen'],", "coveragePathIgnorePatterns: ['gen'], // justified: generated code"),
    ("jest.config.js", "coveragePathIgnorePatterns: ['gen'],", "coveragePathIgnorePatterns: ['gen'], // justified: generated code"),
    # R1-02: dotted and quoted keys, inline tables, configparser booleans
    ("pyproject.toml", 'lint.ignore = ["E501"]', 'lint.ignore = ["E501"]  # justified: long URLs'),
    ("pyproject.toml", 'tool.ruff.lint.extend-ignore = ["E501"]', 'tool.ruff.lint.extend-ignore = ["E501"]  # justified: long URLs'),
    ("ruff.toml", 'lint.extend-ignore = ["E501"]', 'lint.extend-ignore = ["E501"]  # justified: long URLs'),
    ("ruff.toml", 'lint = { ignore = ["E501"] }', 'lint = { ignore = ["E501"] }  # justified: long URLs'),
    ("ruff.toml", 'lint = { extend-ignore = ["E501"] }', 'lint = { extend-ignore = ["E501"] }  # justified: long URLs'),
    ("ruff.toml", '"ignore" = ["E501"]', '"ignore" = ["E501"]  # justified: long URLs'),
    ("pyproject.toml", "'extend-ignore' = [\"E501\"]", "'extend-ignore' = [\"E501\"]  # justified: long URLs"),
    ("ruff.toml", 'lint.exclude = ["gen"]', 'lint.exclude = ["gen"]  # justified: generated code'),
    ("pyproject.toml", '"exclude_also" = ["if x:"]', '"exclude_also" = ["if x:"]  # justified: debug only'),
    ("mypy.ini", "ignore_errors = yes", "ignore_errors = yes  # justified: vendored module"),
    ("mypy.ini", "ignore_errors=on", "ignore_errors=on  # justified: vendored module"),
    ("mypy.ini", "ignore_errors = ON", "ignore_errors = ON  # justified: vendored module"),
    ("mypy.ini", "ignore_missing_imports = Yes", "ignore_missing_imports = Yes  # justified: untyped dependency"),
    ("mypy.ini", "strict = off", "strict = off  # justified: migration in progress"),
    ("mypy.ini", "strict=No", "strict=No  # justified: migration in progress"),
    ("mypy.ini", "disallow_untyped_defs = no", "disallow_untyped_defs = no  # justified: migration in progress"),
    ("mypy.ini", "warn_unused_ignores = OFF", "warn_unused_ignores = OFF  # justified: migration in progress"),
    ("pyproject.toml", '"strict" = false', '"strict" = false  # justified: migration in progress'),
    ("pyproject.toml", "tool.mypy.ignore_errors = true", "tool.mypy.ignore_errors = true  # justified: vendored module"),
    ("pyproject.toml", "mypy = { strict = false }", "mypy = { strict = false }  # justified: migration in progress"),
    # R1-05: noCheck turns type checking off, and a base config outside *tsconfig*.json is not scanned
    ("tsconfig.json", '"noCheck": true', '"noCheck": true // justified: migration in progress'),
    ("tsconfig.json", '"extends": "./base.json",', '"extends": "./base.json", // justified: base is a strict preset'),
    (
        "tsconfig.json",
        '"extends": ["./tsconfig.a.json", "./base.json"],',
        '"extends": ["./tsconfig.a.json", "./base.json"], // justified: base is a strict preset',
    ),
    # R1-06: prettier skips files without a pragma
    (".prettierrc.json", '"requirePragma": true,', '"requirePragma": true, // justified: legacy repo'),
    (".prettierrc", "requirePragma: true", "requirePragma: true  # justified: legacy repo"),
    ("prettier.config.js", "requirePragma: true,", "requirePragma: true, // justified: legacy repo"),
    (".prettierrc.toml", "requirePragma = true", "requirePragma = true  # justified: legacy repo"),
    (".prettierrc.json", '"ignorePath": ".gitignore",', '"ignorePath": ".gitignore", // justified: generated code'),
]

# R1-01: a justification on a table header or an array opener must not waive the entry lines after it. Every relaxing entry line
# carries its own justification. (path, text with an unjustified entry, same text with every entry justified)
MULTILINE_RELAXATIONS = [
    (
        "pyproject.toml",
        '[tool.ruff.lint.per-file-ignores]  # justified: tests may assert\n"src/*" = ["ALL"]',
        '[tool.ruff.lint.per-file-ignores]  # justified: tests may assert\n"src/*" = ["ALL"]  # justified: generated code',
    ),
    (
        "pyproject.toml",
        '[tool.ruff.lint.per-file-ignores]\n"src/*" = ["ALL"]  # justified: generated code',
        '[tool.ruff.lint.per-file-ignores]  # justified: tests may assert\n"src/*" = ["ALL"]  # justified: generated code',
    ),
    (
        "ruff.toml",
        '[lint.per-file-ignores]  # justified: tests\n"tests/*" = ["S101"]  # justified: asserts\n"gen/*" = ["ALL"]',
        '[lint.per-file-ignores]  # justified: tests\n"tests/*" = ["S101"]  # justified: asserts\n"gen/*" = ["ALL"]  # justified: generated',
    ),
    (
        "pyproject.toml",
        '[tool.ruff.lint]\nignore = [  # justified: long URLs\n  "E501",\n]',
        '[tool.ruff.lint]\nignore = [  # justified: long URLs\n  "E501",  # justified: long URLs\n]',
    ),
    (
        "ruff.toml",
        '[lint]\nextend-ignore = [  # justified: long URLs\n  "E501",  # justified: long URLs\n  "F401",\n]',
        '[lint]\nextend-ignore = [  # justified: long URLs\n  "E501",  # justified: long URLs\n  "F401",  # justified: re-exports\n]',
    ),
    (
        "ruff.toml",
        'lint.ignore = [  # justified: long URLs\n  "E501", "F401"\n]',
        'lint.ignore = [  # justified: long URLs\n  "E501", "F401"  # justified: long URLs and re-exports\n]',
    ),
    (
        "pyproject.toml",
        '[tool.coverage.report]\nexclude_lines = [  # justified: debug only\n  "if TYPE_CHECKING:",\n]',
        '[tool.coverage.report]\nexclude_lines = [  # justified: debug only\n  "if TYPE_CHECKING:",  # justified: typing only\n]',
    ),
    (
        ".coveragerc",
        "[report]\nexclude_lines =  # justified: debug only\n    if TYPE_CHECKING:",
        "[report]\nexclude_lines =  # justified: debug only\n    if TYPE_CHECKING:  # justified: typing only",
    ),
    (
        ".flake8",
        "[flake8]\nignore =  # justified: legacy\n    E501\n    W503",
        "[flake8]\nignore =  # justified: legacy\n    E501  # justified: long URLs\n    W503  # justified: black style",
    ),
    (
        "eslint.config.js",
        "export default [{\n  ignores: [  // justified: generated\n    'gen/**',\n  ],\n}];",
        "export default [{\n  ignores: [  // justified: generated\n    'gen/**', // justified: generated\n  ],\n}];",
    ),
    (
        "eslint.config.js",
        "export default [{rules: {\n  'no-console': [\n    'warn',\n    { allow: ['error'] },\n  ],\n}}];",
        "export default [{rules: {\n  'no-console': [\n    'warn', // justified: CLI output\n    { allow: ['error'] },\n  ],\n}}];",
    ),
    (
        "eslint.config.js",
        "export default [{rules: {\n  'no-console': [\n    0,\n  ],\n}}];",
        "export default [{rules: {\n  'no-console': [\n    0, // justified: CLI output\n  ],\n}}];",
    ),
    (
        "jest.config.js",
        "module.exports = {\n  coveragePathIgnorePatterns: [  // justified: generated\n    'gen',\n  ],\n};",
        "module.exports = {\n  coveragePathIgnorePatterns: [  // justified: generated\n    'gen', // justified: generated\n  ],\n};",
    ),
]

# Valid, strict settings in the same files must not fire.
CONFIG_CLEAN = [
    ("pyproject.toml", '[tool.ruff.lint]\nselect = ["E", "F", "B"]\n[tool.mypy]\nstrict = true\nwarn_unused_ignores = true\n'),
    ("mypy.ini", "[mypy]\nstrict = True\ndisallow_untyped_defs = True\nignore_errors = False\n"),
    ("tsconfig.json", '{\n  "compilerOptions": {"strict": true, "noImplicitAny": true, "noEmit": true}\n}\n'),
    ("eslint.config.js", "export default [{rules: {'no-console': 'error', 'eqeqeq': ['error', 'always'], 'max-len': [2, 120]}}];\n"),
    # R1-09: option objects hold numbers that are not rule severities
    ("eslint.config.js", "export default [{rules: {'max-params': ['error', { max: 1 }], 'max-depth': ['error', { max: 0 }]}}];\n"),
    (".eslintrc.json", '{"rules": {"max-params": ["error", {"max": 1}]}}\n'),
    ("eslint.config.js", "export default [{rules: {\n  'max-params': [\n    'error',\n    { max: 1 },\n  ],\n}}];\n"),
    # multi-line strict settings, other keys that merely contain the words, indented TOML keys
    ("pyproject.toml", '[tool.ruff.lint]\nselect = [\n  "E",\n  "F",\n]\nignore-init-module-imports = true\n[tool.ruff.format]\nquote-style = "double"\n'),
    ("pyproject.toml", '[tool.ruff]\n  ignore = ["E501"]  # justified: long URLs\n  line-length = 100\n  target-version = "py311"\n'),
    (
        "pyproject.toml",
        '[tool.ruff.lint.per-file-ignores]  # justified: tests\n"tests/*" = ["S101"]  # justified: asserts\n'
        '[tool.mypy]\nstrict = true\nenable_error_code = ["ignore-without-code"]\n',
    ),
    ("eslint.config.js", "export default [{rules: {\n  'eqeqeq': [\n    'error',\n    'always',\n  ],\n}}];\n"),
    ("mypy.ini", "[mypy]\nignore_errors = off\nignore_missing_imports = no\nstrict = on\nwarn_unused_ignores = yes\ndisallow_untyped_defs = 1\n"),
    ("tsconfig.json", '{\n  "extends": "./tsconfig.base.json",\n  "compilerOptions": {"noCheck": false}\n}\n'),
    ("tsconfig.app.json", '{\n  "extends": "@tsconfig/node20/tsconfig.json"\n}\n'),
    ("tsconfig.web.json", '{\n  "extends": ["./tsconfig.a.json", "./tsconfig.b.json"]\n}\n'),
    (".prettierrc.json", '{"semi": true, "requirePragma": false}\n'),
    ("a.py", "# mypy: disallow-untyped-defs=True\n# mypy: warn-unused-ignores\n# mypy: enable-error-code=ignore-without-code\n# pragma: once\n"),
    ("a.js", "/* eslint-env node */\n"),
]


# Round 2 (R2-01..R2-05). (path, text with an unjustified relaxation, same text fully justified)
ROUND2_RELAXATIONS = [
    # R2-01: the opener line need not end in a bracket; every entry carries its own justification
    ("ruff.toml", '[lint]\nignore = ["E501",  # justified: x\n  "F401",\n]', '[lint]\nignore = ["E501",  # justified: x\n  "F401",  # justified: y\n]'),
    (
        "eslint.config.js",
        "export default [{\n  ignores: ['dist/**', // justified: x\n    'src/**',\n  ],\n}];",
        "export default [{\n  ignores: ['dist/**', // justified: x\n    'src/**', // justified: y\n  ],\n}];",
    ),
    (
        "pyproject.toml",
        '[tool.coverage.report]\nexclude_lines = ["if X:",  # justified: x\n  "def ",\n]',
        '[tool.coverage.report]\nexclude_lines = ["if X:",  # justified: x\n  "def ",  # justified: y\n]',
    ),
    (
        "pyproject.toml",
        '[tool.mypy]\ndisable_error_code = [ # justified: x\n  "attr-defined",\n]',
        '[tool.mypy]\ndisable_error_code = [ # justified: x\n  "attr-defined",  # justified: y\n]',
    ),
    (
        "mypy.ini",
        "[mypy]\ndisable_error_code = # justified: x\n    attr-defined\n    misc",
        "[mypy]\ndisable_error_code = # justified: x\n    attr-defined  # justified: y\n    misc  # justified: z",
    ),
    # R2-02: forms real mypy applies
    ("pyproject.toml", "no_strict_optional = true", "no_strict_optional = true  # justified: migration"),
    ("mypy.ini", "no_warn_no_return = True", "no_warn_no_return = True  # justified: migration"),
    ("mypy.ini", "ignore_errors: yes", "ignore_errors: yes  # justified: vendored"),
    ("mypy.ini", "strict_optional: false", "strict_optional: false  # justified: migration"),
    ("a.py", "# mypy:no-strict-optional", "# mypy:no-strict-optional  # justified: migration"),
    ("a.py", "# mypy:allow-untyped-defs", "# mypy:allow-untyped-defs  # justified: migration"),
    ("a.py", "# mypy: strict-optional,no-warn-unused-ignores", "# mypy: strict-optional,no-warn-unused-ignores  # justified: migration"),
    # R2-03
    ("tox.ini", "[flake8]\nextend_ignore = F401", "[flake8]\nextend_ignore = F401  # justified: re-exports"),
    ("setup.cfg", "[flake8]\nignore: F401", "[flake8]\nignore: F401  # justified: re-exports"),
    # R2-04: ESLint 9 treats 0 as off, also for a later key on the line
    (
        "eslint.config.js",
        "export default [{rules: { eqeqeq: 'error', 'no-console': 0 }}];",
        "export default [{rules: { eqeqeq: 'error', 'no-console': 0 }}]; // justified: CLI output",
    ),
    # R2-05: tsc reads nocheck case-insensitively
    ("a.ts", "// @TS-NOCHECK", "// @TS-NOCHECK  // justified: generated"),
    ("a.ts", "// @Ts-NoCheck", "// @Ts-NoCheck  // justified: generated"),
]

ROUND2_CLEAN = [
    ("mypy.ini", "[mypy]\nno_implicit_optional = True\nno_implicit_reexport = True\nstrict_optional: true\nignore_errors: no\n"),
    ("pyproject.toml", "[tool.mypy]\nno_strict_optional = false\nno_warn_no_return = false\n"),
    ("tox.ini", "[flake8]\nmax-line-length = 100\nextend_select = B\n"),
    ("eslint.config.js", "export default [{rules: { eqeqeq: 'error', 'max-params': ['error', { max: 0, min: 1 }], 'no-console': 'error' }}];\n"),
    ("a.py", "# mypy: strict-optional, warn-unused-ignores\n# mypy:disallow-untyped-defs\n"),
    ("a.ts", "// @ts-check\n"),
    ("ruff.toml", '[lint]\nignore = ["E501",  # justified: x\n  "F401",  # justified: y\n]\n'),
    ("eslint.config.js", "export default [{\n  ignores: ['dist/**', // justified: x\n    'src/**', // justified: y\n  ],\n}];\n"),
]


# Round 3 (R3-01..R3-03). (path, text with an unjustified relaxation, same text fully justified)
ROUND3_RELAXATIONS = [
    # R3-01: mypy reads inline flags with underscores too
    ("a.py", "# mypy: ignore_errors", "# mypy: ignore_errors  # justified: vendored"),
    ("a.py", '# mypy: disable_error_code="assignment"', '# mypy: disable_error_code="assignment"  # justified: stubs'),
    ("a.py", "# mypy: allow_untyped_defs", "# mypy: allow_untyped_defs  # justified: migration"),
    ("a.py", "# mypy: no_strict_optional", "# mypy: no_strict_optional  # justified: migration"),
    ("a.py", "# mypy: ignore_missing_imports", "# mypy: ignore_missing_imports  # justified: untyped dependency"),
    ("a.py", "# mypy: follow_imports=skip", "# mypy: follow_imports=skip  # justified: untyped dependency"),
    ("a.py", "# mypy: no_warn_unused_ignores", "# mypy: no_warn_unused_ignores  # justified: migration"),
    # R3-02: flake8 underscore spellings
    ("setup.cfg", "[flake8]\nper_file_ignores = a.py: E501", "[flake8]\nper_file_ignores = a.py: E501  # justified: long URLs"),
    (
        "tox.ini",
        "[flake8]\nextend_per_file_ignores =  # justified: tests\n    a.py: E501",
        "[flake8]\nextend_per_file_ignores =  # justified: tests\n    a.py: E501  # justified: long URLs",
    ),
    (
        "tox.ini",
        "[flake8]\nper_file_ignores =  # justified: tests\n    a.py: E501\n    b.py: F401",
        "[flake8]\nper_file_ignores =  # justified: tests\n    a.py: E501  # justified: urls\n    b.py: F401  # justified: re-exports",
    ),
    # R3-03: implicit_optional = True relaxes mypy
    ("pyproject.toml", "[tool.mypy]\nimplicit_optional = true", "[tool.mypy]\nimplicit_optional = true  # justified: migration"),
    ("mypy.ini", "[mypy]\nimplicit_optional = True", "[mypy]\nimplicit_optional = True  # justified: migration"),
    ("a.py", "# mypy: implicit-optional", "# mypy: implicit-optional  # justified: migration"),
    ("a.py", "# mypy: implicit_optional", "# mypy: implicit_optional  # justified: migration"),
]

# Strict forms stay clean (R3-07: no-implicit-reexport and no-implicit-optional are strict, not relaxing).
ROUND3_CLEAN = [
    ("a.py", "# mypy: no-implicit-reexport\n# mypy: no-implicit-optional\n# mypy: no_implicit_optional\n# mypy: no_implicit_reexport\n"),
    ("a.py", "# mypy: strict_optional, warn_unused_ignores\n# mypy: disallow_untyped_defs=True\n# mypy: enable_error_code=ignore-without-code\n"),
    ("mypy.ini", "[mypy]\nimplicit_optional = False\nno_implicit_optional = True\n"),
    ("tox.ini", "[flake8]\nper_file_ignores =  # justified: tests\n    a.py: E501  # justified: urls\nmax-line-length = 100\n"),
]


class LinterSuppressions(GuardsCase):
    def drop(self, path):
        """Remove a fixture so that one failing case cannot make the cases after it fail too."""
        self.repo.git("rm", "-q", "-f", "--ignore-unmatch", path)
        self.repo.commit("drop")

    def check_pair(self, path, bad, good):
        try:
            self.repo.write(path, bad + "\n")
            self.repo.commit()
            self.assertFails("guard: unjustified suppression:")
            self.repo.write(path, good + "\n")
            self.repo.commit()
            self.assertPasses()
        finally:
            self.drop(path)

    def test_each_linter_suppression_needs_a_justification(self):
        for path, bad, good in SUPPRESSION_SYNTAX:
            with self.subTest(line=bad):
                self.check_pair(path, bad, good)

    def test_each_config_relaxation_needs_a_justification(self):
        for path, bad, good in CONFIG_RELAXATIONS:
            with self.subTest(path=path, line=bad):
                self.check_pair(path, bad, good)

    def test_a_justification_must_sit_on_each_relaxing_entry_line(self):
        for path, bad, good in MULTILINE_RELAXATIONS:
            with self.subTest(path=path, text=bad):
                self.check_pair(path, bad, good)

    def test_round2_relaxations_need_a_justification(self):
        for path, bad, good in ROUND2_RELAXATIONS:
            with self.subTest(path=path, text=bad):
                self.check_pair(path, bad, good)

    def test_round2_legitimate_settings_do_not_fire(self):
        for path, text in ROUND2_CLEAN:
            with self.subTest(path=path, text=text):
                self.repo.write(path, text)
                self.repo.commit()
                try:
                    self.assertPasses()
                finally:
                    self.drop(path)

    def test_round3_relaxations_need_a_justification(self):
        for path, bad, good in ROUND3_RELAXATIONS:
            with self.subTest(path=path, text=bad):
                self.check_pair(path, bad, good)

    def test_round3_strict_forms_do_not_fire(self):
        for path, text in ROUND3_CLEAN:
            with self.subTest(path=path, text=text):
                self.repo.write(path, text)
                self.repo.commit()
                try:
                    self.assertPasses()
                finally:
                    self.drop(path)

    def test_multiline_relaxations_are_checked_in_staged_mode_from_the_index(self):
        self.repo.write("pyproject.toml", '[tool.ruff.lint]\nignore = [  # justified: long URLs\n  "E501",\n]\n')
        self.repo.git("add", "-A")
        self.repo.write("pyproject.toml", '[tool.ruff.lint]\nignore = [  # justified: long URLs\n  "E501",  # justified: long URLs\n]\n')
        self.assertFails("guard: unjustified suppression:", "--staged")  # index still has the unjustified entry
        self.repo.git("add", "-A")
        self.assertPasses("--staged")

    def test_a_justified_path_does_not_waive_suppressions_inside_it(self):
        """R1-08: the justification is read from the line, not from `path:line:` in front of it."""
        self.repo.write("justified:x/a.py", "import os  # noqa\n")
        self.repo.commit()
        self.assertFails("guard:")

    def test_a_justified_path_is_refused_in_staged_mode_too(self):
        self.repo.write("justified:x/a.py", "import os  # noqa\n")
        self.repo.git("add", "-A")
        self.assertFails("guard:", "--staged")

    def test_empty_justification_in_a_block_comment_fails(self):
        self.repo.write("a.js", "/* eslint-disable justified: */\n")
        self.repo.commit()
        self.assertFails("guard: unjustified suppression:")

    def test_justification_on_another_line_does_not_count(self):
        self.repo.write("a.py", "# justified: because\nimport os  # noqa: F401\n")
        self.repo.commit()
        self.assertFails("guard: unjustified suppression:")

    def test_strict_settings_do_not_fire(self):
        for path, text in CONFIG_CLEAN:
            with self.subTest(path=path, text=text):
                self.repo.write(path, text)
                self.repo.commit()
                try:
                    self.assertPasses()
                finally:
                    self.drop(path)

    def test_config_patterns_only_apply_to_config_files(self):
        # `ignore = x`, `strict = false` and rules set to 'off' are ordinary text outside linter config files.
        self.repo.write("app/src/main/kotlin/K.kt", 'val a = mapOf("no-console" to "off")\nval ignores = listOf(1)\nval strict = false\n')
        self.repo.write("config/data.txt", "ignore = x\nstrict = false\nexclude = y\n")
        self.repo.write("a.py", "ignore = 1\nstrict = False\nexclude = [1]\n")
        self.repo.commit()
        self.assertPasses()

    def test_staged_mode_catches_them_too(self):
        self.repo.write("a.ts", "// @ts-ignore\n")
        self.repo.git("add", "-A")
        self.assertFails("guard: unjustified suppression:", "--staged")

    def test_formatter_ignore_files_fail_without_escape_hatch(self):
        for name in (".prettierignore", ".eslintignore", ".stylelintignore", "web/.prettierignore"):
            with self.subTest(name=name):
                self.repo.write(name, "gen/ # justified: generated code\n")
                self.repo.commit()
                self.assertFails("guard: ignore file:")
                self.repo.git("rm", "-q", "-f", name)
                self.repo.commit()

    def test_prose_may_mention_the_directives(self):
        self.repo.write("docs/x.md", "Never write # noqa or // @ts-ignore or eslint-disable or .prettierignore\n")
        self.repo.commit()
        self.assertPasses()

    def test_existing_repo_files_do_not_trip_the_guard(self):
        # False-positive check: the guard run on this repository itself (content checks only) must pass.
        env = {k: v for k, v in os.environ.items() if k not in ("CI", "GOLDEN_UPDATE", "GUARD_MAX_DIFF")}
        env["GUARD_BASE"] = "refs/none/missing"
        r = subprocess.run(["bash", GUARDS], capture_output=True, text=True, env=env)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("guards: ok", r.stdout)

    def test_every_noqa_in_the_repo_is_justified(self):
        root = os.path.join(HERE, "..", "..")
        r = subprocess.run(["git", "grep", "-nI", "-i", "noqa", "--", "*.py", ":!scripts/hooks/test_guards_sh.py"], cwd=root, capture_output=True, text=True)
        lines = r.stdout.splitlines()
        self.assertTrue(lines, "expected the repository to carry noqa lines")
        bare = [ln for ln in lines if "justified:" not in ln]
        self.assertEqual(bare, [])


class Baselines(GuardsCase):
    def test_baseline_file_name_fails(self):
        self.repo.write("config/detekt/baseline.xml", "<x/>\n")
        self.repo.commit()
        self.assertFails("guard: baseline file:")

    def test_baseline_wiring_fails(self):
        self.repo.write("build.gradle.kts", 'detekt { baseline = file("x") }\n')
        self.repo.commit()
        self.assertFails("guard: baseline wiring:")

    # ESLint loads a committed eslint-suppressions.json (bulk suppressions) on its own: it is a baseline, in any directory (#173).
    def test_eslint_suppressions_file_at_the_root_fails(self):
        self.repo.write("eslint-suppressions.json", "{}\n")
        self.repo.commit()
        self.assertFails("guard: baseline file: eslint-suppressions.json")

    def test_eslint_suppressions_file_in_a_subdirectory_fails(self):
        self.repo.write("firebase/test/eslint-suppressions.json", '{"a.ts": {"no-console": {"count": 1}}}\n')
        self.repo.commit()
        self.assertFails("guard: baseline file: firebase/test/eslint-suppressions.json")

    def test_eslint_suppressions_file_changed_fails(self):
        self.repo.write("web/eslint-suppressions.json", "{}\n")
        self.repo.commit("base file")
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.repo.write("web/eslint-suppressions.json", '{"a.ts": {"no-console": {"count": 2}}}\n')
        self.repo.commit()
        self.assertFails("guard: baseline file: web/eslint-suppressions.json")

    def test_staged_eslint_suppressions_file_fails(self):
        self.repo.write("web/eslint-suppressions.json", "{}\n")
        self.repo.git("add", "web/eslint-suppressions.json")
        self.assertFails("guard: baseline file: web/eslint-suppressions.json", "--staged")

    def test_other_file_names_pass(self):
        for name in (
            "eslint-suppressions.txt",
            "web/my-eslint-suppressions.json",
            "web/eslint-suppressions.json.bak",
            "web/eslint-config.json",
            "suppressions/notes.json",
        ):
            with self.subTest(name=name):
                self.repo.write(name, "{}\n")
        self.repo.commit()
        self.assertPasses()

    def test_deleting_the_eslint_suppressions_file_passes(self):
        self.repo.write("web/eslint-suppressions.json", "{}\n")
        self.repo.commit("base file")
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.repo.git("rm", "-q", "web/eslint-suppressions.json")
        self.repo.commit("delete it")
        self.assertPasses()

    # R1-01: `--staged` lists added and modified files; a staged rename or type change into a baseline name has to be seen too.
    def test_staged_rename_into_the_eslint_suppressions_name_fails(self):
        self.repo.write("web/notes.json", '{"a.ts": {"no-console": {"count": 1}}}\n')
        self.repo.commit("base file")
        self.repo.git("mv", "web/notes.json", "web/eslint-suppressions.json")
        self.assertFails("guard: baseline file: web/eslint-suppressions.json", "--staged")

    def test_staged_rename_into_a_baseline_name_fails(self):
        self.repo.write("config/detekt/rules.xml", "<x/>\n")
        self.repo.commit("base file")
        self.repo.git("mv", "config/detekt/rules.xml", "config/detekt/detekt-baseline.xml")
        self.assertFails("guard: baseline file: config/detekt/detekt-baseline.xml", "--staged")

    def test_staged_type_change_to_a_symlink_named_eslint_suppressions_fails(self):
        self.repo.write("web/eslint-suppressions.json", "{}\n")
        self.repo.write("web/other.json", "{}\n")
        self.repo.commit("base files")
        os.remove(os.path.join(self.repo.dir, "web", "eslint-suppressions.json"))
        os.symlink("other.json", os.path.join(self.repo.dir, "web", "eslint-suppressions.json"))
        self.repo.git("add", "web/eslint-suppressions.json")
        self.assertFails("guard: baseline file: web/eslint-suppressions.json", "--staged")

    def test_staged_rename_away_from_the_eslint_suppressions_name_passes(self):
        self.repo.write("web/eslint-suppressions.json", "{}\n")
        self.repo.commit("base file")
        self.repo.git("mv", "web/eslint-suppressions.json", "web/notes.json")
        self.assertPasses("--staged")

    # R2-01: ESLint treats a directory named eslint-suppressions.json as a cache dir and loads suppressions_<hash> from it.
    def test_file_under_an_eslint_suppressions_json_directory_fails(self):
        self.repo.write("firebase/eslint-suppressions.json/suppressions_1uw1oel", "{}\n")
        self.repo.commit()
        self.assertFails("guard: baseline file: firebase/eslint-suppressions.json/suppressions_1uw1oel")

    def test_file_under_a_case_variant_eslint_suppressions_json_directory_fails(self):
        self.repo.write("FIREBASE/ESLINT-Suppressions.JSON/suppressions_1uw1oel", "{}\n")
        self.repo.commit()
        self.assertFails("guard: baseline file: FIREBASE/ESLINT-Suppressions.JSON/suppressions_1uw1oel")

    def test_staged_file_under_an_eslint_suppressions_json_directory_fails(self):
        self.repo.write("eslint-suppressions.json/suppressions_1uw1oel", "{}\n")
        self.repo.git("add", "eslint-suppressions.json/suppressions_1uw1oel")
        self.assertFails("guard: baseline file: eslint-suppressions.json/suppressions_1uw1oel", "--staged")

    def test_directories_that_only_start_with_the_name_pass(self):
        self.repo.write("web/eslint-suppressions.json.d/notes.txt", "x\n")
        self.repo.write("web/eslint-suppressions.jsonl/notes.txt", "x\n")
        self.repo.commit()
        self.assertPasses()

    # R2-02: the staged list must not depend on the diff.renames setting; a copy shows as status C with diff.renames=copies.
    def test_staged_copy_into_the_eslint_suppressions_name_fails_with_copy_detection(self):
        self.repo.write("web/notes.json", '{"a.ts": {"no-console": {"count": 1}}}\n')
        self.repo.commit("base file")
        self.repo.git("config", "diff.renames", "copies")
        self.repo.write("web/eslint-suppressions.json", '{"a.ts": {"no-console": {"count": 1}}}\n')
        self.repo.write("web/notes.json", '{"a.ts": {"no-console": {"count": 1}}, "b": 1}\n')
        self.repo.git("add", "-A")
        self.assertFails("guard: baseline file: web/eslint-suppressions.json", "--staged")

    def test_staged_rename_away_passes_with_copy_detection(self):
        self.repo.write("web/eslint-suppressions.json", "{}\n")
        self.repo.commit("base file")
        self.repo.git("config", "diff.renames", "copies")
        self.repo.git("mv", "web/eslint-suppressions.json", "web/notes.json")
        self.assertPasses("--staged")

    # R1-02: the ESLint Node API loads a suppressions file of any name (applySuppressions, suppressionsLocation).
    def test_eslint_node_api_apply_suppressions_fails(self):
        self.repo.write("firebase/lint.mjs", "const eslint = new ESLint({ applySuppressions: true });\n")
        self.repo.commit()
        self.assertFails("guard: baseline wiring: firebase/lint.mjs:1:")

    def test_eslint_node_api_suppressions_location_fails(self):
        self.repo.write("firebase/lint.ts", "const o = { suppressionsLocation: 'lint-state.json' };\n")
        self.repo.commit()
        self.assertFails("guard: baseline wiring: firebase/lint.ts:1:")

    def test_staged_eslint_node_api_suppressions_fails(self):
        self.repo.write("firebase/lint.mjs", "new ESLint({ applySuppressions: true, suppressionsLocation: 'x.json' });\n")
        self.repo.git("add", "firebase/lint.mjs")
        self.assertFails("guard: baseline wiring: firebase/lint.mjs:1:", "--staged")

    def test_a_longer_identifier_that_only_contains_the_node_api_option_names_passes(self):
        self.repo.write("firebase/report.ts", "const applySuppressionsCount = 3;\nconst suppressionsLocationNote = 1;\nconst xapplySuppressions = 2;\n")
        self.repo.commit()
        self.assertPasses()

    def test_staged_deletion_of_the_eslint_suppressions_file_passes(self):
        self.repo.write("web/eslint-suppressions.json", "{}\n")
        self.repo.commit("base file")
        self.repo.git("rm", "-q", "web/eslint-suppressions.json")
        self.assertPasses("--staged")


class DiffChecks(GuardsCase):
    def test_lowered_threshold_fails_and_raised_passes(self):
        self.repo.write("app/build.gradle.kts", "kover { minBound(80) }\n")
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.repo.write("app/build.gradle.kts", "kover { minBound(90) }\n")
        self.repo.commit()
        self.assertPasses()
        self.repo.write("app/build.gradle.kts", "kover { minBound(70) }\n")
        self.repo.commit()
        self.assertFails("guard: lowered threshold:")

    def test_removed_check_setting_fails(self):
        self.repo.write("app/build.gradle.kts", "kover { minBound(80) }\n")
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.repo.write("app/build.gradle.kts", "kover { }\n")
        self.repo.commit()
        self.assertFails("guard: removed check setting:")

    def test_screenshot_reference_change_needs_label(self):
        self.repo.write("app/src/test/snapshots/a.png", "png1")
        self.repo.commit()
        self.assertFails("screenshot references changed", GUARD_BASE="origin/main")
        self.assertPasses(GOLDEN_UPDATE="1")

    def test_many_changed_goldens_do_not_skip_the_label_check(self):
        """#251: under pipefail `grep -E | grep -q .` died of SIGPIPE when more than one pipe buffer (64 KiB) of golden paths changed."""
        for n in (1, 2000):  # more than a pipe buffer, so the old `grep | grep -q` pipe fails under load too (R7-04)
            with self.subTest(goldens=n):
                for i in range(n):
                    self.repo.write(f"app/src/test/screenshots/{i:04d}_{'x' * 50}.png", "png")
                self.repo.commit()
                self.assertFails("screenshot references changed", GUARD_BASE="origin/main")
                self.repo.git("rm", "-q", "-r", "-f", "app/src/test/screenshots")
                self.repo.commit()

    def test_a_non_ascii_golden_path_needs_the_label_too(self):
        """R3-02: git quotes such a path in `diff --name-only`, and the closing quote hid the `.png` suffix."""
        self.repo.write("app/src/test/screenshots/s\u00f8g_light.png", "png")
        self.repo.commit()
        self.assertFails("screenshot references changed", GUARD_BASE="origin/main")
        self.assertPasses(GOLDEN_UPDATE="1")

    def test_a_golden_renamed_out_of_the_screenshots_folder_needs_the_label(self):
        """trace: M2-300 (#899). With rename detection `diff --name-only` lists only the new name, which is no golden."""
        self.repo.write("app/src/test/screenshots/Home_light.png", "png1")
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        os.makedirs(os.path.join(self.repo.dir, "docs", "screens"))
        self.repo.git("mv", "app/src/test/screenshots/Home_light.png", "docs/screens/home.png")
        self.repo.commit()
        self.assertFails("screenshot references changed", GUARD_BASE="origin/main")
        self.assertPasses(GOLDEN_UPDATE="1")

    def test_diff_size_limit_is_enforced_only_in_ci(self):
        self.repo.write("notes.txt", "x\n" * 50)
        self.repo.commit()
        self.assertPasses()  # not CI
        self.assertFails("changed lines (limit 10)", CI="true", GUARD_MAX_DIFF="10")
        self.assertPasses(CI="true", GUARD_MAX_DIFF="100")

    def test_big_pr_cap_1500_boundaries(self):
        # CI passes GUARD_MAX_DIFF=1500 for PRs labelled big-pr (owner decision D2): above 1500 fails, up to 1500 passes.
        self.repo.write("notes.txt", "x\n" * 3500)
        self.repo.commit()
        self.assertFails("changed lines (limit 1500)", CI="true", GUARD_MAX_DIFF="1500")
        self.repo.write("notes.txt", "x\n" * 1499)
        self.repo.commit()
        self.assertPasses(CI="true", GUARD_MAX_DIFF="1500")  # just under the cap
        self.repo.write("notes.txt", "x\n" * 1500)
        self.repo.commit()
        self.assertPasses(CI="true", GUARD_MAX_DIFF="1500")  # exactly at the cap
        self.repo.write("notes.txt", "x\n" * 1501)
        self.repo.commit()
        self.assertFails("changed lines (limit 1500)", CI="true", GUARD_MAX_DIFF="1500")
        self.repo.write("notes.txt", "x\n" * 6000)
        self.repo.commit()
        self.assertFails("changed lines (limit 1500)", CI="true", GUARD_MAX_DIFF="1500")  # old 6000 cap no longer enough

    def test_default_cap_is_600_without_override(self):
        self.repo.write("notes.txt", "x\n" * 601)
        self.repo.commit()
        self.assertFails("changed lines (limit 600)", CI="true")
        self.repo.write("notes.txt", "x\n" * 600)
        self.repo.commit()
        self.assertPasses(CI="true")

    def test_verification_metadata_is_not_counted_in_the_diff_size(self):
        # Owner decision (issue 15 / PR #158): gradle/verification-metadata.xml is generated, so it is excluded from the limit.
        self.repo.write("gradle/verification-metadata.xml", "<c/>\n" * 5000)
        self.repo.write("notes.txt", "x\n" * 5)
        self.repo.commit()
        self.assertPasses(CI="true")
        self.repo.write("notes.txt", "x\n" * 601)
        self.repo.commit()
        self.assertFails("diff is 601 changed lines (limit 600)", CI="true")  # only the other file counts

    def test_other_xml_files_still_count_towards_the_diff_size(self):
        for rel in (
            "gradle/other.xml",
            "app/src/main/res/values/x.xml",
            "verification-metadata.xml",
            "app/gradle/verification-metadata.xml",
            "gradle/verification-metadata.xml.bak",
        ):
            with self.subTest(rel=rel):
                self.repo.write(rel, "<c/>\n" * 601)
                self.repo.commit()
                self.assertFails("changed lines (limit 600)", CI="true")
                self.repo.git("rm", "-q", "-f", rel)
                self.repo.commit()

    def test_verification_metadata_is_still_scanned_by_the_content_guards(self):
        self.repo.write("gradle/verification-metadata.xml", "<!-- @Ignore -->\n")
        self.repo.commit()
        self.assertFails("guard: disabled test:")

    def test_non_numeric_diff_limit_fails(self):
        self.assertFails("GUARD_MAX_DIFF is not a number", CI="true", GUARD_MAX_DIFF="lots")

    def test_missing_base_is_a_hard_failure_in_ci_only(self):
        self.repo.git("update-ref", "-d", "refs/remotes/origin/main")
        rc, out = self.repo.guards()
        self.assertEqual(rc, 0, out)
        self.assertIn("skipped diff-based checks", out)
        self.assertFails("no base/merge-base", CI="true")


class FileSizeChecks(GuardsCase):
    """Owner decision (#15 comment 6974778901): Git LFS is not adopted, so a guard keeps big binaries out of the repo.
    Any added or changed file over 1 MB fails, and so does a *.png over 300 KB outside docs/product/wireframes/.
    Units are binary (1 MB = 1048576 bytes, 300 KB = 307200 bytes); a file exactly at the limit passes."""

    MB = 1024 * 1024
    PNG = 300 * 1024

    def test_file_at_the_1mb_limit_passes_and_one_byte_over_fails(self):
        self.repo.write_bytes("data/blob.bin", self.MB)
        self.repo.commit()
        self.assertPasses()
        self.repo.write_bytes("data/blob.bin", self.MB + 1)
        self.repo.commit()
        rc, out = self.repo.guards()
        self.assertNotEqual(rc, 0, out)
        for needle in ("guard: file too large:", "data/blob.bin", str(self.MB + 1), str(self.MB), "Git LFS"):
            self.assertIn(needle, out)

    def test_png_at_the_300kb_limit_passes_and_one_byte_over_fails(self):
        self.repo.write_bytes("app/src/main/res/drawable/art.png", self.PNG)
        self.repo.commit()
        self.assertPasses()
        self.repo.write_bytes("app/src/main/res/drawable/art.png", self.PNG + 1)
        self.repo.commit()
        rc, out = self.repo.guards()
        self.assertNotEqual(rc, 0, out)
        for needle in ("guard: file too large:", "app/src/main/res/drawable/art.png", str(self.PNG + 1), str(self.PNG), "Git LFS"):
            self.assertIn(needle, out)

    def test_png_extension_is_matched_case_insensitively(self):
        self.repo.write_bytes("art/Photo.PNG", self.PNG + 1)
        self.repo.commit()
        self.assertFails("guard: file too large: art/Photo.PNG")

    def test_large_png_inside_wireframes_passes_but_the_1mb_limit_still_applies(self):
        self.repo.write_bytes("docs/product/wireframes/tokens-sheet.png", self.MB)
        self.repo.commit()
        self.assertPasses()
        self.repo.write_bytes("docs/product/wireframes/tokens-sheet.png", self.MB + 1)
        self.repo.commit()
        self.assertFails("guard: file too large: docs/product/wireframes/tokens-sheet.png")

    def test_wireframes_exemption_is_only_for_that_directory(self):
        self.repo.write_bytes("docs/product/wireframes-old/a.png", self.PNG + 1)
        self.repo.write_bytes("docs/product/other/wireframes/b.png", self.PNG + 1)
        # Git paths are case-sensitive: other casings of the directory are other directories (R1-02).
        self.repo.write_bytes("DOCS/PRODUCT/WIREFRAMES/c.png", self.PNG + 1)
        self.repo.write_bytes("Docs/Product/Wireframes/d.png", self.PNG + 1)
        self.repo.commit()
        rc, out = self.repo.guards()
        self.assertNotEqual(rc, 0, out)
        for path in (
            "docs/product/wireframes-old/a.png",
            "docs/product/other/wireframes/b.png",
            "DOCS/PRODUCT/WIREFRAMES/c.png",
            "Docs/Product/Wireframes/d.png",
        ):
            self.assertIn(f"guard: file too large: {path}", out)

    def test_renaming_a_large_png_out_of_wireframes_fails_and_within_wireframes_passes(self):
        """R1-01: renames must be seen as an added file (git diff --no-renames), or the new path is never checked."""
        self.repo.write_bytes("docs/product/wireframes/w.png", 400 * 1024)
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.repo.git("mv", "docs/product/wireframes/w.png", "docs/product/wireframes/w2.png")
        self.repo.commit()
        self.assertPasses()
        os.makedirs(os.path.join(self.repo.dir, "app"))
        self.repo.git("mv", "docs/product/wireframes/w2.png", "app/w.png")
        self.repo.commit()
        self.assertFails("guard: file too large: app/w.png")

    def test_non_png_between_300kb_and_1mb_passes(self):
        self.repo.write_bytes("data/photo.jpg", 600 * 1024)
        self.repo.write_bytes("data/blob.bin", self.MB - 1)
        self.repo.commit()
        self.assertPasses()

    def test_deleted_large_files_are_ignored(self):
        self.repo.write_bytes("data/blob.bin", 2 * self.MB)
        self.repo.write_bytes("app/art.png", 2 * self.PNG)
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.repo.git("rm", "-q", "data/blob.bin", "app/art.png")
        self.repo.commit()
        self.assertPasses()

    def test_a_large_file_added_and_removed_on_the_branch_is_ignored(self):
        self.repo.write_bytes("data/blob.bin", 2 * self.MB)
        self.repo.commit()
        self.repo.git("rm", "-q", "data/blob.bin")
        self.repo.commit()
        self.assertPasses()

    def test_changing_an_already_large_file_fails(self):
        self.repo.write_bytes("data/blob.bin", 2 * self.MB)
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.assertPasses()  # untouched since the base
        self.repo.write_bytes("data/blob.bin", 2 * self.MB + 5)
        self.repo.commit()
        self.assertFails("guard: file too large: data/blob.bin")

    def test_every_offending_file_is_named_and_odd_paths_work(self):
        self.repo.write_bytes("data/with space.bin", self.MB + 1)
        self.repo.write_bytes("data/\u00e6\u00f8.bin", self.MB + 2)
        self.repo.write_bytes("data/small.bin", 10)
        self.repo.commit()
        rc, out = self.repo.guards()
        self.assertNotEqual(rc, 0, out)
        self.assertIn("data/with space.bin", out)
        self.assertIn("data/\u00e6\u00f8.bin", out)
        self.assertNotIn("small.bin", out)

    def test_it_fails_outside_ci_too(self):
        self.repo.write_bytes("data/blob.bin", self.MB + 1)
        self.repo.commit()
        self.assertFails("guard: file too large:")
        self.assertFails("guard: file too large:", CI="true")

    def test_staged_mode_checks_the_index(self):
        self.repo.write_bytes("data/blob.bin", self.MB)
        self.repo.write_bytes("art/a.png", self.PNG)
        self.repo.git("add", "-A")
        self.assertPasses("--staged")
        self.repo.write_bytes("data/blob.bin", self.MB + 1)
        self.repo.write_bytes("art/a.png", self.PNG + 1)
        self.repo.git("add", "-A")
        rc, out = self.repo.guards("--staged")
        self.assertNotEqual(rc, 0, out)
        self.assertIn("guard: file too large: data/blob.bin", out)
        self.assertIn("guard: file too large: art/a.png", out)

    def test_a_symlink_replaced_by_a_large_file_is_a_type_change_and_fails(self):
        """R3-01: git reports file-for-symlink at the same path as status T; --diff-filter must include it (AMT, not AM)."""
        os.symlink("target", os.path.join(self.repo.dir, "data-link"))
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        os.remove(os.path.join(self.repo.dir, "data-link"))
        self.repo.write_bytes("data-link", 2 * self.MB)
        self.repo.git("add", "-A")
        self.assertFails("guard: file too large: data-link", "--staged")
        self.repo.commit()
        self.assertFails("guard: file too large: data-link")

    def test_a_submodule_pointer_is_not_a_file_and_is_skipped(self):
        """R2-01: a gitlink (mode 160000) has no blob to size. Its commit is not in this repo (a real submodule is not fetched),
        so without the skip `git cat-file -s` fails."""
        first, second = "1" * 40, "2" * 40
        self.repo.git("update-index", "--add", "--cacheinfo", f"160000,{first},sub")
        self.assertPasses("--staged")
        self.repo.git("commit", "-q", "-m", "add pointer")  # not commit(): its `add -A` would drop the gitlink
        self.assertPasses()
        self.repo.git("update-index", "--cacheinfo", f"160000,{second},sub")  # a changed pointer too
        self.assertPasses("--staged")  # index against HEAD is a real modification (M) here (R3-02)
        self.repo.git("commit", "-q", "-m", "move pointer")
        self.assertPasses()

    def test_staged_mode_ignores_deleted_files_and_unstaged_changes(self):
        self.repo.write_bytes("data/blob.bin", 2 * self.MB)
        self.repo.commit()
        self.repo.git("rm", "-q", "data/blob.bin")
        self.assertPasses("--staged")
        self.repo.write_bytes("data/new.bin", 2 * self.MB)  # not staged
        self.assertPasses("--staged")


class ThresholdTestNames(GuardsCase):
    """Owner decision (#15): a test FUNCTION NAME containing a check keyword is not a check setting.

    Only the declared name is ignored; the rest of the line and every other line still count.
    """

    PY = "scripts/hooks/test_x.py"
    KT = "app/src/test/kotlin/XTest.kt"

    def base(self, rel, text):
        self.repo.write(rel, text)
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def change(self, rel, text):
        self.repo.write(rel, text)
        self.repo.commit()

    def test_removing_or_renaming_a_python_test_named_threshold_passes(self):
        self.base(self.PY, "def test_boundaries_threshold(self):\n    pass\n\n\ndef test_other(self):\n    pass\n")
        self.change(self.PY, "def test_other(self):\n    pass\n")
        self.assertPasses()
        self.base(self.PY, "class T:\n    def test_threshold_env_default(self):\n        pass\n")
        self.change(self.PY, "class T:\n    def test_stage_env_default(self):\n        pass\n")
        self.assertPasses()

    def test_removing_or_renaming_a_kotlin_test_named_threshold_passes(self):
        self.base(self.KT, "class XTest {\n    fun `lowered threshold fails`() {}\n    fun testThresholdEdge() {}\n}\n")
        self.change(self.KT, "class XTest {\n    fun `new stage fails`() {}\n}\n")
        self.assertPasses()

    def test_removing_a_real_setting_in_config_files_still_fails(self):
        for rel, line in (
            ("app/build.gradle.kts", "kover { minBound(80) }"),
            ("pyproject.toml", "fail_threshold = 50"),
            ("config/detekt.yml", "  maxIssues: 0"),
            ("settings.json", '{"threshold": 50}'),
        ):
            with self.subTest(rel=rel):
                self.base(rel, line + "\n")
                self.change(rel, "\n")
                self.assertFails("guard: removed check setting:")

    def test_removing_or_lowering_a_threshold_in_code_still_fails(self):
        self.base("scripts/tool.py", "threshold = 50\n")
        self.change("scripts/tool.py", "\n")
        self.assertFails("guard: removed check setting:")
        self.base("scripts/tool.py", "limit = env.get('X', threshold=50)\n")
        self.change("scripts/tool.py", "limit = env.get('X', threshold=40)\n")
        self.assertFails("guard: lowered threshold:")

    def test_a_non_test_function_named_threshold_still_fails(self):
        self.base("scripts/tool.py", "def threshold_default():\n    return 50\n")
        self.change("scripts/tool.py", "def other():\n    return 50\n")
        self.assertFails("guard: removed check setting: def threshold_default")
        self.base(self.KT, "fun threshold() = 80\n")
        self.change(self.KT, "fun other() = 80\n")
        self.assertFails("guard: removed check setting: fun threshold")

    def test_threshold_lines_inside_a_test_body_still_fail(self):
        self.base(self.PY, "def test_a(self):\n    threshold = 50\n    self.assertEqual(run(), threshold)\n")
        self.change(self.PY, "def test_a(self):\n    self.assertEqual(run(), 50)\n")
        self.assertFails("guard: removed check setting: threshold = 50")
        self.base(self.PY, "def test_a(self):\n    self.assertEqual(threshold(), 50)\n")
        self.change(self.PY, "def test_a(self):\n    self.assertEqual(threshold(), 40)\n")
        self.assertFails("guard: lowered threshold:")

    def test_a_setting_on_the_same_line_as_a_test_declaration_still_fails(self):
        self.base(self.PY, "def test_a(self): threshold = 50\n")
        self.change(self.PY, "def test_b(self): pass\n")
        self.assertFails("guard: removed check setting:")
        self.base(self.KT, "fun `t`() { val threshold = 80 }\n")
        self.change(self.KT, "fun `t`() { val x = 80 }\n")
        self.assertFails("guard: removed check setting:")

    def test_a_value_on_the_same_line_as_a_keyword_test_name_still_fails(self):
        # R1-01: the name is only ignored for a bare declaration; a value on the line keeps it a check setting.
        self.base(self.PY, "def test_threshold(): return 50\n")
        self.change(self.PY, "def test_threshold(): return 40\n")
        self.assertFails("guard: lowered threshold:")
        self.base(self.PY, "def test_threshold(): return 50\n")
        self.change(self.PY, "\n")
        self.assertFails("guard: removed check setting:")
        self.base(self.PY, "def test_threshold(): return 50\n")
        self.change(self.PY, "def test_threshold(): return\n")
        self.assertFails("guard: removed check setting:")
        self.base(self.KT, "fun test_threshold() = 80\n")
        self.change(self.KT, "fun test_threshold() = 60\n")
        self.assertFails("guard: lowered threshold:")

    def test_names_are_only_ignored_in_test_files(self):
        self.base("app/src/main/kotlin/Cfg.kt", "fun `threshold`() = 80\n")
        self.change("app/src/main/kotlin/Cfg.kt", "fun `threshold`() = 60\n")
        self.assertFails("guard: lowered threshold:")
        self.base("app/build.gradle.kts", "fun test_minBound() = 80\n")
        self.change("app/build.gradle.kts", "fun test_minBound() = 60\n")
        self.assertFails("guard: lowered threshold:")
        self.base("scripts/tool.py", "def test_threshold(self):\n    pass\n")
        self.change("scripts/tool.py", "def test_other(self):\n    pass\n")
        self.assertFails("guard: removed check setting:")

    def test_a_non_numeric_same_line_value_after_a_keyword_name_still_fails(self):
        # R2-01: bare means the rest of the line is only the end of the signature.
        self.base(self.KT, "fun `maxIssues`() = ZERO\n")
        self.change(self.KT, "\n")
        self.assertFails("guard: removed check setting:")
        self.base(self.KT, "fun test_warningsAsErrors() = true\n")
        self.change(self.KT, "fun test_warningsAsErrors() = false\n")
        self.assertFails("guard: removed check setting:")
        self.base(self.PY, "def test_threshold(): return MIN_COV\n")
        self.change(self.PY, "def test_threshold(): return LOW\n")
        self.assertFails("guard: removed check setting:")

    def test_signature_ends_with_annotations_and_empty_bodies_are_still_bare(self):
        self.base(self.PY, "def test_threshold(self) -> None:\n    pass\n")
        self.change(self.PY, "def test_stage(self) -> None:\n    pass\n")
        self.assertPasses()
        self.base(self.KT, "fun `threshold`(): Unit {\n}\nfun testMaxIssues() {}\n")
        self.change(self.KT, "fun `stage`(): Unit {\n}\n")
        self.assertPasses()

    def test_only_real_test_directories_count_as_test_files(self):
        # R2-02: src/latest, src/contest and a CfgTest.kt under src/main are not test files.
        for rel in ("app/src/latest/kotlin/Cfg.kt", "app/src/contest/kotlin/Cfg.kt", "app/src/main/kotlin/CfgTest.kt"):
            with self.subTest(rel=rel):
                self.base(rel, "fun `threshold`() {}\n")
                self.change(rel, "fun `stage`() {}\n")
                self.assertFails("guard: removed check setting:")
        for rel in ("app/src/androidTest/kotlin/Cfg.kt", "app/src/testFixtures/kotlin/Cfg.kt", "app/src/integrationTest/kotlin/Cfg.kt"):
            with self.subTest(rel=rel):
                self.base(rel, "fun `threshold`() {}\n")
                self.change(rel, "fun `stage`() {}\n")
                self.assertPasses()

    def test_moving_a_file_out_of_a_test_directory_loses_the_exemption(self):
        # R2-02: classify on both the old and the new path.
        filler = "".join(f"val line{i} = {i}\n" for i in range(30))
        self.base(self.KT, filler + "fun `warningsAsErrors`() = true\n")
        os.makedirs(os.path.join(self.repo.dir, "app/src/main/kotlin"))
        self.repo.git("mv", self.KT, "app/src/main/kotlin/X.kt")
        self.repo.write("app/src/main/kotlin/X.kt", filler + "fun `warningsAsErrors`() = false\n")
        self.repo.commit()
        self.assertFails("guard: removed check setting:")

    def test_non_bare_declarations_are_keyed_on_the_full_line(self):
        # R3-01: with the name dropped from the key every `fun X() = N` collapsed to one key and hid a removal.
        self.base(self.KT, "fun `maxIssues`() = 0\nfun `threshold`() = 80\n")
        self.change(self.KT, "fun `threshold`() = 90\n")
        self.assertFails("guard: removed check setting: fun `maxIssues`() = 0")
        self.base(self.PY, "def test_minBound(): return 70\ndef test_threshold(): return 80\n")
        self.change(self.PY, "def test_threshold(): return 90\n")
        self.assertFails("guard: removed check setting: def test_minBound(): return 70")

    def test_parameters_and_return_types_make_a_declaration_non_bare(self):
        # R3-02: bare = empty parameter list (Python: only self/cls) and no or a plain identifier return type.
        for rel, old, new, needle in (
            (self.PY, "def test_threshold(x=50):\n", "def test_threshold(x=10):\n", "guard: lowered threshold:"),
            (self.PY, "def test_threshold(self, x=50):\n", "def test_threshold(self, x=10):\n", "guard: lowered threshold:"),
            (self.PY, "def test_threshold(minimum=MIN_COV):\n", "def test_threshold(minimum=LOW):\n", "guard: removed check setting:"),
            (self.PY, "def test_threshold() -> Annotated[int, 50]:\n", "def test_threshold() -> Annotated[int, 40]:\n", "guard: lowered threshold:"),
            (self.KT, "fun test_threshold(x: Int = 50) {\n", "fun test_threshold(x: Int = 10) {\n", "guard: lowered threshold:"),
            (self.KT, "fun `maxIssues`(x: Int = ZERO) {}\n", "\n", "guard: removed check setting:"),
            (self.KT, "fun `threshold`(): Limit<50> {\n", "fun `threshold`(): Limit<40> {\n", "guard: lowered threshold:"),
        ):
            with self.subTest(old=old):
                self.base(rel, old)
                self.change(rel, new)
                self.assertFails(needle)

    def test_self_cls_and_identifier_return_types_stay_bare(self):
        self.base(self.PY, "def test_threshold(cls) -> None:\n    pass\n")
        self.change(self.PY, "def test_stage(cls) -> None:\n    pass\n")
        self.assertPasses()
        self.base(self.KT, "fun `threshold`(): Unit { }\n")
        self.change(self.KT, "fun `stage`(): Unit { }\n")
        self.assertPasses()

    def test_a_test_directory_nested_below_a_source_set_is_not_a_test_file(self):
        # R3-03: the test directory must sit directly under a top-level module (app, core/<name>).
        for rel in ("app/src/main/kotlin/a/src/test/Cfg.kt", "app/src/main/kotlin/src/test/Cfg.kt"):
            with self.subTest(rel=rel):
                self.base(rel, "fun `threshold`() {}\n")
                self.change(rel, "fun `stage`() {}\n")
                self.assertFails("guard: removed check setting:")
        self.base("core/domain/src/test/kotlin/Cfg.kt", "fun `threshold`() {}\n")
        self.change("core/domain/src/test/kotlin/Cfg.kt", "fun `stage`() {}\n")
        self.assertPasses()

    def test_a_digit_in_the_test_name_does_not_hide_a_lowered_value(self):
        # R1-03: the first number on the line must not come from the name.
        self.base(self.PY, "def test_2(self): threshold = 50\n")
        self.change(self.PY, "def test_2(self): threshold = 10\n")
        self.assertFails("guard: lowered threshold:")

    def test_lowering_a_number_in_a_test_name_is_ignored_but_not_in_the_body(self):
        self.base(self.PY, "def test_threshold_50(self):\n    threshold = 50\n")
        self.change(self.PY, "def test_threshold_40(self):\n    threshold = 40\n")
        self.assertFails("guard: lowered threshold: threshold = 40")


class ThresholdProse(GuardsCase):
    """Owner decision (#15, comment 6969709604): the word `threshold` inside prose is not a check setting.

    Only an occurrence with a word on each side (`gate or threshold changes`) is prose. Identifiers, keys,
    assignments and calls still count, and so does every other keyword on the same line.
    """

    def base(self, rel, text):
        self.repo.write(rel, text)
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def change(self, rel, text):
        self.repo.write(rel, text)
        self.repo.commit()

    def test_prose_lines_that_merely_mention_a_threshold_pass(self):
        # The three real false positives from redesign PR 4: role-prompt prose, a test pair and a rule regex (both scripts since deleted).
        for rel, old in (
            (
                "agents/prompts/orchestrator.md",
                "Owner acceptance is the only alternative, and never for gate or threshold changes, which always get a delta review.\n",
            ),
            (
                "scripts/test_prompt_rules.py",
                '    ("never for gate or threshold changes, which always get a delta review", "also for gate or threshold changes"),\n',
            ),
            (
                "scripts/prompt_rules.py",
                '    r"owner acceptance is the only alternative, and never for gate or threshold changes, which always get a delta review",\n',
            ),
        ):
            with self.subTest(rel=rel):
                self.base(rel, old)
                self.change(rel, "\n")
                self.assertPasses()

    def test_real_settings_still_fail(self):
        for rel, line in (
            ("scripts/tool.py", "threshold = 50"),
            ("scripts/tool.py", "limit = env.get('X', threshold=50)"),
            ("scripts/tool.py", 'CONFIG = {"threshold": 50}'),
            ("config/detekt.yml", "  threshold: 11"),
            ("pyproject.toml", "fail_threshold = 50"),
            ("app/build.gradle.kts", "val mutationThreshold = 80"),
            ("app/build.gradle.kts", "kover { minBound(80) }"),
            ("app/src/main/kotlin/Cfg.kt", "val threshold = 80"),
        ):
            with self.subTest(rel=rel, line=line):
                self.base(rel, line + "\n")
                self.change(rel, "\n")
                self.assertFails("guard: removed check setting:")

    def test_a_setting_with_a_prose_comment_on_the_same_line_still_fails(self):
        self.base("scripts/tool.py", "threshold = 50  # only raise the threshold with a review\n")
        self.change("scripts/tool.py", "\n")
        self.assertFails("guard: removed check setting:")
        self.base("scripts/tool.py", "limit = 50  # the maxIssues of this threshold are fixed\n")
        self.change("scripts/tool.py", "\n")
        self.assertFails("guard: removed check setting:")

    def test_lowering_a_setting_next_to_prose_still_fails(self):
        self.base("scripts/tool.py", "threshold = 50  # a threshold with a comment\n")
        self.change("scripts/tool.py", "threshold = 40  # a threshold with a comment\n")
        self.assertFails("guard: lowered threshold:")

    def test_code_with_a_word_on_each_side_of_threshold_still_fails(self):
        # PR 135 R1-01: only prose (a markdown file, or inside a double-quoted string, and no digit) is masked.
        for rel, line in (
            ("app/build.gradle.kts", "val threshold by extra(80)"),
            ("app/build.gradle.kts", "val threshold by extra(DEFAULT)"),
            ("app/src/main/kotlin/Cfg.kt", "private val threshold get() = 80"),
            ("scripts/tool.py", "sys.exit(1) if threshold and pct < 80 else None"),
            ("scripts/tool.py", "sys.exit(1) if threshold and pct < LOW else None"),
            ("scripts/tool.py", 'x = 80  # say "a threshold b"'),
        ):
            with self.subTest(rel=rel, line=line):
                self.base(rel, line + "\n")
                self.change(rel, "\n")
                self.assertFails("guard: removed check setting:")

    def test_lowering_a_number_on_a_line_whose_comment_mentions_threshold_still_fails(self):
        # PR 135 R1-02.
        self.base("pyproject.toml", "fail_under = 80  # coverage threshold in percent\n")
        self.change("pyproject.toml", "fail_under = 40  # coverage threshold in percent\n")
        self.assertFails("guard: lowered threshold:")
        self.base("pyproject.toml", "fail_under = LOW  # coverage threshold in percent\n")
        self.change("pyproject.toml", "\n")
        self.assertFails("guard: removed check setting:")

    def test_a_stray_quote_or_escape_earlier_on_a_code_line_does_not_mask_threshold(self):
        # PR 135 R2-01: a char literal or an escaped quote must not turn code into "a string".
        for rel, line in (
            ("app/build.gradle.kts", "val sep = '\"'; val threshold by extra(LOW)"),
            ("app/src/main/kotlin/Cfg.kt", 'val cells = line.split("\\""); val threshold by lazy { LOW }'),
            ("scripts/tool.py", "if c == '\"' or threshold and pct < LOW: sys.exit(EXIT)"),
            ("scripts/tool.py", 'if c == \'"\' or threshold and pct < LOW: sys.exit("a b")'),
        ):
            with self.subTest(rel=rel, line=line):
                self.base(rel, line + "\n")
                self.change(rel, "\n")
                self.assertFails("guard: removed check setting:")

    def test_quoted_text_that_is_not_a_bare_string_line_still_fails(self):
        # PR 135 R2-02: comments, help strings and config values are not prose lines; only a line made of nothing but
        # string literals and punctuation is.
        for rel, line in (
            ("scripts/tool.py", 'fail_under = LOW  # see "coverage threshold rules"'),
            ("scripts/tool.py", 'parser.add_argument("--min", default=LOW, help="fail below this coverage threshold value")'),
            ("config/x.json", '"mode": "fail on threshold breach",'),
            ("config/x.yml", 'level: "coverage threshold low"'),
            ("pyproject.toml", 'mode = "strict threshold check"'),
            ("scripts/x.sh", 'step "mutation threshold gate" ./gradlew pitest'),
        ):
            with self.subTest(rel=rel, line=line):
                self.base(rel, line + "\n")
                self.change(rel, "\n")
                self.assertFails("guard: removed check setting:")

    def test_quoted_words_that_run_code_or_sit_in_config_still_fail(self):
        # PR 135 R3-01: shell/Makefile lines of only quoted words are commands, `$` and `{}` inside a literal run code,
        # an f-string is code, and a quoted list element in a config file is a config value. Only a .py file counts.
        for rel, line in (
            ("scripts/x.sh", '"$ROOT/scripts/step" "coverage threshold check" "$ROOT/gradlew" "koverVerify"'),
            ("scripts/x.sh", '"$STEP" "mutation threshold gate" "$GRADLEW" "pitest"'),
            ("scripts/x.sh", '"$(fail_below threshold LOW)"'),
            ("Makefile", '\t"$(PITEST)" "mutation threshold gate"'),
            ("scripts/tool.py", 'f"{check threshold LOW}"'),
            ("scripts/tool.py", '"${check threshold LOW}",'),
            ("config/x.json", '["coverage threshold check"],'),
            ("app/build.gradle.kts", '"coverage threshold check",'),
        ):
            with self.subTest(rel=rel, line=line):
                self.base(rel, line + "\n")
                self.change(rel, "\n")
                self.assertFails("guard: removed check setting:")

    def test_only_markdown_is_prose_by_file_type(self):
        # PR 135 R3-02: .txt and .rst files are gate config or code here (allowlists, pins, CMake), not prose.
        for rel, line in (
            ("scripts/gate.txt", "fail on threshold breach"),
            ("config/licensee/x.txt", "coverage threshold check"),
            ("CMakeLists.txt", "set(CHECK threshold ON)"),
            ("app/x.rst", "val threshold by extra(LOW)"),
        ):
            with self.subTest(rel=rel, line=line):
                self.base(rel, line + "\n")
                self.change(rel, "\n")
                self.assertFails("guard: removed check setting:")

    def test_a_line_of_only_string_literals_is_prose(self):
        self.base("scripts/tool.py", '    "never for gate or threshold changes",\n    ("a", r"also for gate or threshold changes"),\n')
        self.change("scripts/tool.py", "\n")
        self.assertPasses()

    # Owner decision (orchestrator #40 chat): a reworded prose line that keeps the same `threshold(s) (N/N)` mention, with the
    # same numbers, in the same file is no removed check setting. Prose is the same as above: markdown, or a .py line of only
    # string literals. Changed numbers, a dropped mention, another file, another keyword on the line and non-prose files still fail.
    OWNER_OLD = "Stays with the owner: guard thresholds (600/1500), merges of PRs with security-rules or sync-merge content.\n"
    OWNER_NEW = "Stays with the owner: guard thresholds (600/1500), merges of PRs with sync-merge content.\n"
    OWNER_LINES = (
        ("agents/prompts/approver.md", OWNER_OLD, OWNER_NEW),
        (
            "scripts/prompt_rules.py",
            '    "guard thresholds (600/1500), merges of PRs with security-rules or "\n',
            '    "guard thresholds (600/1500), merges of PRs with "\n',
        ),
        (
            "scripts/test_prompt_rules.py",
            '        "licence acceptances", "guard thresholds (600/1500)", "security-rules",\n',
            '        "licence acceptances", "guard thresholds (600/1500)", "sync-merge content",\n',
        ),
    )

    def test_a_reworded_prose_line_that_keeps_the_threshold_mention_passes(self):
        for rel, old, new in self.OWNER_LINES + (
            ("agents/prompts/orchestrator.md", "Intro.\n" + self.OWNER_OLD + "End.\n", "Intro.\nEnd.\nMoved: " + self.OWNER_NEW),
            ("agents/x.md", "a threshold (5) here and thresholds (600/1500) there\n", "b threshold (5) and thresholds (600/1500)\n"),
        ):
            with self.subTest(rel=rel):
                self.base(rel, old)
                self.change(rel, new)
                self.assertPasses()

    def test_a_prose_line_whose_threshold_numbers_change_or_go_still_fails(self):
        for rel, old, new in self.OWNER_LINES:
            for changed in (
                new.replace("600/1500", "700/1500"),
                new.replace("600/1500", "500/1500"),
                new.replace("600/1500", "600"),
                new.replace("thresholds (600/1500)", "limits"),
                "\n",
            ):
                with self.subTest(rel=rel, new=changed):
                    self.base(rel, old)
                    self.change(rel, changed)
                    self.assertFails("guard: removed check setting:")

    def test_each_copy_of_a_threshold_mention_in_a_file_counts(self):
        # PR 379 R1-01: two lines with the same mention; rewording one must not excuse lowering or dropping the other.
        old = "A guard thresholds (600/1500) one.\nB guard thresholds (600/1500) two.\n"
        for new in (
            "A guard thresholds (500/1500) one.\nB guard thresholds (600/1500) reworded.\n",
            "B guard thresholds (600/1500) reworded.\n",
            "A guard limits one.\nB guard thresholds (600/1500) reworded.\n",
        ):
            with self.subTest(new=new):
                self.base("agents/p.md", old)
                self.change("agents/p.md", new)
                self.assertFails("guard: removed check setting:")
        self.base("agents/p.md", old)
        self.change("agents/p.md", "A guard thresholds (600/1500) reworded.\nB guard thresholds (600/1500) also reworded.\n")
        self.assertPasses()

    def test_a_threshold_mention_moved_to_another_file_still_fails(self):
        self.base("agents/prompts/approver.md", self.OWNER_OLD)
        self.repo.write("agents/prompts/orchestrator.md", self.OWNER_NEW)
        self.change("agents/prompts/approver.md", "\n")
        self.assertFails("guard: removed check setting:")

    def test_a_prose_line_with_another_keyword_still_fails(self):
        for rel, old, new in (
            ("agents/x.md", "guard thresholds (600/1500) and maxIssues 0, old\n", "guard thresholds (600/1500) and maxIssues 0, new\n"),
            ("agents/x.md", "guard thresholds (600/1500) and threshold = 5, old\n", "guard thresholds (600/1500) and threshold = 5, new\n"),
            ("scripts/tool.py", '    "guard thresholds (600/1500)", "error = 1 old",\n', '    "guard thresholds (600/1500)", "error = 1 new",\n'),
        ):
            with self.subTest(rel=rel, old=old):
                self.base(rel, old)
                self.change(rel, new)
                self.assertFails("guard: removed check setting:")

    def test_a_reworded_non_prose_line_with_a_threshold_mention_still_fails(self):
        for rel, old, new in (
            ("scripts/x.sh", 'echo "guard thresholds (600/1500) old"\n', 'echo "guard thresholds (600/1500) new"\n'),
            ("scripts/x.sh", "# guard thresholds (600/1500) old\n", "# guard thresholds (600/1500) new\n"),
            ("config/x.yml", "note: guard thresholds (600/1500) old\n", "note: guard thresholds (600/1500) new\n"),
            ("app/build.gradle.kts", 'val note = "guard thresholds (600/1500) old"\n', 'val note = "guard thresholds (600/1500) new"\n'),
            ("scripts/tool.py", 'NOTE = "guard thresholds (600/1500) old"\n', 'NOTE = "guard thresholds (600/1500) new"\n'),
            ("scripts/tool.py", '    f"guard thresholds (600/1500) {old}",\n', '    f"guard thresholds (600/1500) {new}",\n'),
            ("scripts/gate.txt", "guard thresholds (600/1500) old\n", "guard thresholds (600/1500) new\n"),
            (".github/workflows/ci.yml", "      # guard thresholds (600/1500) old\n", "      # guard thresholds (600/1500) new\n"),
        ):
            with self.subTest(rel=rel, old=old):
                self.base(rel, old)
                self.change(rel, new)
                self.assertFails("guard: removed check setting:")


class StagedMode(GuardsCase):
    def test_staged_flags_only_the_index(self):
        self.repo.write("app/src/main/kotlin/S.kt", '@Suppress("X") fun f() {}\n')
        self.assertPasses("--staged")  # present on disk but not staged
        self.repo.git("add", "app/src/main/kotlin/S.kt")
        self.assertFails("guard: unjustified suppression:", "--staged")

    def test_staged_ignores_a_fixed_working_tree(self):
        self.repo.write("app/src/main/kotlin/S.kt", '@Suppress("X") fun f() {}\n')
        self.repo.git("add", "app/src/main/kotlin/S.kt")
        self.repo.write("app/src/main/kotlin/S.kt", "fun f() {}\n")  # fixed on disk, index still bad
        self.assertFails("guard: unjustified suppression:", "--staged")

    def test_staged_baseline_file_fails(self):
        self.repo.write("config/baseline.xml", "<x/>\n")
        self.repo.git("add", "config/baseline.xml")
        self.assertFails("guard: baseline file:", "--staged")

    def test_staged_clean_passes_without_a_base_ref(self):
        self.repo.git("update-ref", "-d", "refs/remotes/origin/main")
        self.repo.write("app/src/main/kotlin/S.kt", "fun f() {}\n")
        self.repo.git("add", "app/src/main/kotlin/S.kt")
        self.assertPasses("--staged", CI="true")


class DiffCase(GuardsCase):
    """Diff checks compare the head with origin/main: base() sets the starting point, change() is the PR."""

    def base(self, rel, text):
        self.repo.write(rel, text)
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def change(self, rel, text):
        self.repo.write(rel, text)
        self.repo.commit()


class JustifiedReasonWords(GuardsCase):
    """Owner decision (#46, comment 6989538612): a `justified:` reason needs at least 3 words of letters. A word is a run of
    2 or more ASCII letters, so "-", "x", "ok", "two words" and "123 456 789" are refused. Reviewers still judge the content."""

    KT = "app/src/main/kotlin/S.kt"

    def line(self, reason, closer=""):
        return f'@Suppress("X") fun f() {{}} // justified: {reason}{closer}\n'

    def test_reasons_with_fewer_than_three_words_fail(self):
        for reason in ["-", "x", "ok", "two words", "a b c d", "123 456 789", "!!! ??? ...", "e.g. x", "ok.", "", "does-it"]:
            with self.subTest(reason=reason):
                self.repo.write(self.KT, self.line(reason), raw=True)
                self.repo.commit()
                self.assertFails("guard: unjustified suppression:")

    def test_reasons_with_three_words_pass(self):
        for reason in ["the only hook", "generated by the compiler", "well-known JDK hook", "step 2 of rollout", "kun for generated kode", "a to the max"]:
            with self.subTest(reason=reason):
                self.repo.write(self.KT, self.line(reason), raw=True)
                self.repo.commit()
                self.assertPasses()

    def test_a_block_comment_closer_does_not_count_as_a_word(self):
        self.repo.write(self.KT, '@Suppress("X") fun f() {} /* justified: two words */\n', raw=True)
        self.repo.commit()
        self.assertFails("guard: unjustified suppression:")
        self.repo.write(self.KT, '@Suppress("X") fun f() {} /* justified: three real words */\n', raw=True)
        self.repo.commit()
        self.assertPasses()

    def test_code_and_directives_after_the_reason_are_not_counted(self):
        """R1-02: only the reason itself counts, up to a closing */ or the next comment."""
        for path, text in [
            (self.KT, '/* justified: */ @Suppress("UNCHECKED_CAST") fun f() {}'),
            ("a.js", "foo(); /* justified: x */ // eslint-disable-line no-console"),
            (self.KT, '@Suppress("X") fun f() {} /* justified: ok */ val abc = def'),
            ("a.py", "x = 1  # justified: x  # noqa: ARG001, PLR0913"),
            ("a.py", "x = 1  # noqa: ARG001  # justified: x  # more words follow here"),
        ]:
            with self.subTest(text=text):
                self.repo.write(path, text + "\n", raw=True)
                self.repo.commit()
                self.assertFails("guard: unjustified suppression:")
                self.repo.git("rm", "-q", "-f", path)
                self.repo.commit()

    def test_the_reason_ends_at_an_html_comment_closer(self):
        """R2-04: words after `-->` are markup, not reason."""
        xml = "app/src/main/res/layout/a.xml"
        self.repo.write(xml, '<View tools:ignore="X" /> <!-- justified: ok --> <Other android:text="some more words" />\n', raw=True)
        self.repo.commit()
        self.assertFails("guard: unjustified suppression:")
        self.repo.write(xml, '<View tools:ignore="X" /> <!-- justified: a three word reason --> <Other android:text="more" />\n', raw=True)
        self.repo.commit()
        self.assertPasses()

    def test_a_url_or_an_issue_number_inside_the_reason_does_not_cut_it(self):
        for reason in ["see http://example.invalid/a for details", "tracked in issue #46 upstream", "upstream bug, see https://x.invalid/y"]:
            with self.subTest(reason=reason):
                self.repo.write(self.KT, self.line(reason), raw=True)
                self.repo.commit()
                self.assertPasses()
        self.repo.write("a.py", "import os  # noqa: F401  # justified: re-export for callers\n", raw=True)
        self.repo.commit()
        self.assertPasses()

    def test_the_same_rule_holds_for_linter_directives(self):
        for path, bad, good in [
            ("a.py", "import os  # noqa: F401  # justified: ok", "import os  # noqa: F401  # justified: re-export for callers"),
            ("a.ts", "// @ts-ignore justified: -", "// @ts-ignore justified: upstream typing bug"),
        ]:
            with self.subTest(line=bad):
                self.repo.write(path, bad + "\n", raw=True)
                self.repo.commit()
                self.assertFails("guard: unjustified suppression:")
                self.repo.write(path, good + "\n", raw=True)
                self.repo.commit()
                self.assertPasses()

    HDR = "[lint.per-file-ignores]  # justified: the table header is covered\n"

    def test_the_same_rule_holds_for_config_relaxations(self):
        for path, bad, good in [
            (
                "tsconfig.json",
                '{ "compilerOptions": { "strict": false // justified: x\n } }',
                '{ "compilerOptions": { "strict": false // justified: migration in progress\n } }',
            ),
            ("ruff.toml", self.HDR + '"a.py" = ["E501"]  # justified: ok\n', self.HDR + '"a.py" = ["E501"]  # justified: long URLs here\n'),
            ("tsconfig.json", '{ "extends": "@org/base" // justified: -\n }', '{ "extends": "@org/base" // justified: shared strict base\n }'),
        ]:
            with self.subTest(line=bad):
                self.repo.write(path, bad + "\n", raw=True)
                self.repo.commit()
                self.assertFails("guard: unjustified suppression:")
                self.repo.write(path, good + "\n", raw=True)
                self.repo.commit()
                self.assertPasses()
                self.repo.git("rm", "-q", "-f", path)
                self.repo.commit()

    def test_a_multi_line_table_checks_each_entry_reason(self):
        self.repo.write("ruff.toml", self.HDR + '"a.py" = ["E501"]  # justified: long URLs here\n"b.py" = ["F401"]  # justified: ok\n', raw=True)
        self.repo.commit()
        self.assertFails("b.py")


class CoverageThresholdDiffs(DiffCase):
    """#46: coverageThreshold (Jest), fail_under (coverage.py) and the per-metric values on their own lines."""

    JEST = "firebase/jest.config.cjs"
    MULTI = "module.exports = {\n  coverageThreshold: {\n    global: {\n      branches: 80,\n      lines: 90,\n    },\n  },\n};\n"

    def test_lowering_a_single_line_coverage_threshold_fails_and_raising_passes(self):
        self.base(self.JEST, "module.exports = { coverageThreshold: { global: { branches: 80 } } };\n")
        self.change(self.JEST, "module.exports = { coverageThreshold: { global: { branches: 90 } } };\n")
        self.assertPasses()
        self.change(self.JEST, "module.exports = { coverageThreshold: { global: { branches: 70 } } };\n")
        self.assertFails("guard: lowered threshold:")

    def test_removing_the_coverage_threshold_fails(self):
        self.base(self.JEST, "module.exports = { coverageThreshold: { global: { branches: 80 } } };\n")
        self.change(self.JEST, "module.exports = {};\n")
        self.assertFails("guard: removed check setting:")

    def test_lowering_a_metric_on_its_own_line_fails(self):
        for rel in (self.JEST, "firebase/vitest.config.ts", "firebase/vite.config.ts", "firebase/.nycrc.json"):
            with self.subTest(file=rel):
                self.base(rel, self.MULTI)
                self.change(rel, self.MULTI.replace("lines: 90", "lines: 70"))
                self.assertFails("guard: lowered threshold:")

    def test_raising_removing_or_reindenting_a_metric(self):
        self.base(self.JEST, self.MULTI)
        self.change(self.JEST, self.MULTI.replace("lines: 90", "lines: 95"))
        self.assertPasses()
        self.change(self.JEST, self.MULTI.replace("      lines: 90,\n", "          lines: 90,\n"))
        self.assertPasses()
        self.change(self.JEST, self.MULTI.replace("      lines: 90,\n", ""))
        self.assertFails("guard: removed check setting:")

    def test_the_same_key_in_ordinary_code_is_not_a_check_setting(self):
        self.base("app/src/main/kotlin/Cfg.kt", "val limits = mapOf(\n    lines: 90,\n)\n")
        self.change("app/src/main/kotlin/Cfg.kt", "val limits = mapOf(\n    lines: 10,\n)\n")
        self.assertPasses()

    def test_lowering_or_removing_fail_under_fails(self):
        for rel, text in [
            (".coveragerc", "[report]\nfail_under = 80\n"),
            ("pyproject.toml", "[tool.coverage.report]\nfail_under = 80\n"),
            ("pyproject.toml", '[tool.pytest.ini_options]\naddopts = "--cov-fail-under=80"\n'),
            ("setup.cfg", "[coverage:report]\nfail_under = 80\n"),
        ]:
            with self.subTest(file=rel, text=text):
                self.base(rel, text)
                self.change(rel, text.replace("80", "90"))
                self.assertPasses()
                self.change(rel, text.replace("80", "70"))
                self.assertFails("guard: lowered threshold:")
                self.change(rel, text.replace("fail_under = 80\n", "").replace('addopts = "--cov-fail-under=80"\n', ""))
                self.assertFails("guard: removed check setting:")


class LoweredThresholdPosition(DiffCase):
    """M2-222 (#1411): a lowered value is refused wherever its number stands, not only as the first number of the line."""

    # trace: M2-222
    SH = "scripts/cov.sh"
    KT = "app/build.gradle.kts"

    def check(self, rel, old, new, refused):
        with self.subTest(old=old, new=new):
            self.base(rel, old + "\n")
            self.change(rel, new + "\n")
            if refused:
                self.assertFails("guard: lowered threshold: " + new.strip())
            else:
                self.assertPasses()

    def test_a_lowered_value_on_a_python3_line_fails(self):
        line = "python3 -m coverage report --fail-under=80"
        self.check(self.SH, line, line.replace("80", "70"), True)

    def test_only_the_second_of_two_options_lowered_fails(self):
        self.check(self.SH, "./cov --line-threshold 80 --branch-threshold 70", "./cov --line-threshold 80 --branch-threshold 60", True)
        self.check(self.SH, "./cov --line-threshold 80 --branch-threshold 70", "./cov --line-threshold 90 --branch-threshold 60", True)
        self.check(self.KT, "kover { threshold(80, 70) }", "kover { threshold(80, 60) }", True)
        jest = "module.exports = { coverageThreshold: { global: { branches: 80, lines: 90 } } };"
        self.check("firebase/jest.config.cjs", jest, jest.replace("90", "85"), True)

    def test_a_lowered_decimal_value_fails(self):
        for old, new in (("0.80", "0.75"), ("0.9", "0.10"), ("80.5", "80.25"), (".8", ".75"), ("80_900", "80_100")):
            self.check(self.KT, f"kover {{ minBound({old}) }}", f"kover {{ minBound({new}) }}", True)

    def test_a_number_that_may_be_the_threshold_fails(self):
        """What cannot be told apart from the threshold is refused."""
        for old, new in (
            ("./cov --timeout 1 --retries 9 --fail-under 80", "./cov --timeout 1 --retries 9 --fail-under 70"),
            ("python3 cov.py threshold==80", "python3 cov.py threshold==70"),
            ("python3 cov.py threshold==80.5", "python3 cov.py threshold==70.5"),
            ("python3 cov.py -t80 --threshold-file x", "python3 cov.py -t70 --threshold-file x"),
            ("python3 cov.py --threshold 0x50", "python3 cov.py --threshold 0x40"),
            ("python3 cov.py --threshold 0..100", "python3 cov.py --threshold 0..90"),
            ("printf 'python3 threshold\\t80'", "printf 'python3 threshold\\t70'"),
            ("python3 cov.py --fail-under=80", "python3 cov.py --fail-under=N"),
            ("printf 'python3 cov threshold \\t80'", "printf 'python3 cov threshold \\t70'"),
        ):
            self.check(self.SH, old, new, True)

    def test_a_number_joined_to_a_check_setting_name_fails(self):
        """Self-review of PR 1439: a pin or a glued number is no version when the name is the setting."""
        for old, new in (
            ('check3 && assert threshold["lines"]==80.5', 'check3 && assert threshold["lines"]==70.5'),
            ("check3 && assert threshold[lines]==80.5", "check3 && assert threshold[lines]==70.5"),
            ("python3 cov.py thresholds.lines==80.5", "python3 cov.py thresholds.lines==70.5"),
            ("python3 cov.py threshold80", "python3 cov.py threshold70"),
            ("python3 cov.py --fail-under80", "python3 cov.py --fail-under70"),
            ("python3 cov.py --threshold-lines80", "python3 cov.py --threshold-lines70"),
            ("A3=1 ARGS=-t80 ./cov --threshold-file x", "A3=1 ARGS=-t70 ./cov --threshold-file x"),
            ("python3 cov.py --fail-under=1e2", "python3 cov.py --fail-under=1e1"),
            ("python3 cov.py --threshold 0xA9", "python3 cov.py --threshold 0xA1"),
        ):
            self.check(self.SH, old, new, True)

    def test_a_lowered_threshold_beside_max_issues_fails(self):
        self.check(self.KT, "detekt { maxIssues = 5; threshold = 80 }", "detekt { maxIssues = 5; threshold = 70 }", True)
        self.check(self.KT, "detekt { threshold = 80; maxIssues = 5 }", "detekt { threshold = 80; maxIssues = 0 }", False)
        self.check(self.KT, "detekt { x = 1; maxIssues.set(5) /* threshold */ }", "detekt { x = 1; maxIssues.set(0) /* threshold */ }", False)

    def test_a_raised_value_passes(self):
        line = "python3 -m coverage report --fail-under=80"
        self.check(self.SH, line, line.replace("80", "90"), False)
        self.check(self.SH, "./cov --line-threshold 80 --branch-threshold 70", "./cov --line-threshold 80 --branch-threshold 75", False)
        for old, new in (("0.75", "0.8"), ("0.9", "0.95"), ("80", "100")):
            self.check(self.KT, f"kover {{ minBound({old}) }}", f"kover {{ minBound({new}) }}", False)

    def test_a_changed_tool_version_with_the_same_threshold_passes(self):
        run = "--fail-under=80"
        for old, new in (
            ("python3.9 -m coverage report", "python3.10 -m coverage report"),
            ("python3.12 -m coverage report", "python3.11 -m coverage report"),
            ("python3 -m pip install coverage==7.6.1 && cov", "python3 -m pip install coverage==7.5.0 && cov"),
            ("./run tool 7.6.1", "./run tool 7.5.0"),
            ("python3 -m pip install coverage==7.9 && cov", "python3 -m pip install coverage==7.10 && cov"),
            ("./run tool@29.7 cov", "./run tool@29.10 cov"),
            ("pip install coverage[toml]==7.9 && cov", "pip install coverage[toml]==7.10 && cov"),
            ("./run 3 tool v4.2 cov", "./run 3 tool v4.1 cov"),
        ):
            self.check(self.SH, f"{old} {run}", f"{new} {run}", False)

    def test_a_version_that_reads_like_a_value_fails(self):
        """A raised 3.9 to 3.10 is a lowered decimal: without a name or a pin in front of it the guard cannot tell (known gap)."""
        for old, new in (
            ("docker run python:3.9 cov", "docker run python:3.10 cov"),
            ("pip install 'coverage>=7.9' && cov", "pip install 'coverage>=7.10' && cov"),
            ("uvx --python 3.9 coverage", "uvx --python 3.10 coverage"),
        ):
            self.check(self.SH, f"{old} --fail-under=80", f"{new} --fail-under=80", True)

    def test_a_line_refused_for_its_first_number_is_still_refused(self):
        """The rule of before M2-222 stays, also where the first number is a version or the threshold is raised."""
        for old, new in (
            ("python3 -m coverage report --fail-under=80", "python2 -m coverage report --fail-under=80"),
            ("pip install coverage==7.6.1 # fail_under 80", "pip install coverage==6.0.0 # fail_under 80"),
            ("./step 5 --threshold 80", "./step 4 --threshold 90"),
            ("./cov --threshold 80.9", "./cov --threshold 79.9"),
        ):
            self.check(self.SH, old, new, True)


class MovedCheckSettings(DiffCase):
    """M1-68 (PR 320 R1): useJUnitPlatform() and failOnNoDiscoveredTests = true may move from a module build file into the
    build-logic convention plugins. The removal is accepted only when the diff adds the same setting to code (not a comment,
    string, char literal or backticked name) of a regular .kt/.kts file under build-logic/src/main/kotlin/."""

    MODULE = "app/build.gradle.kts"
    PLUGIN = "build-logic/src/main/kotlin/Conventions.kt"
    MODULE_BASE = (
        "android {\n    testOptions {\n        unitTests.all { it.useJUnitPlatform() }\n    }\n}\n"
        "tasks.withType<Test>().configureEach {\n    failOnNoDiscoveredTests = true\n    maxParallelForks = 2\n}\n"
    )
    MODULE_MOVED = "android {\n}\ntasks.withType<Test>().configureEach {\n    maxParallelForks = 2\n}\n"
    PLUGIN_BASE = 'fun Project.configureTests() {\n    tasks.withType<Test>().configureEach {\n        jvmArgs("-Dx=y")\n    }\n}\n'

    def plugin(self, body):
        """The convention file with `body` (lines of the test-task block) where the settings go."""
        lines = "".join(f"        {line}\n" for line in body.split("\n"))
        return f'fun Project.configureTests() {{\n    tasks.withType<Test>().configureEach {{\n{lines}        jvmArgs("-Dx=y")\n    }}\n}}\n'

    def setUp(self):
        super().setUp()
        self.repo.write(self.MODULE, self.MODULE_BASE)
        self.base(self.PLUGIN, self.PLUGIN_BASE)

    def move(self, body, path=PLUGIN):
        """The PR: both settings leave the module, and `body` goes into the test-task block of the file at `path`."""
        self.repo.write(self.MODULE, self.MODULE_MOVED)
        self.change(path, self.plugin(body))

    def test_removing_the_settings_with_nothing_added_still_fails(self):
        self.change(self.MODULE, self.MODULE_MOVED)
        self.assertFails("guard: removed check setting: unitTests.all { it.useJUnitPlatform() }")
        self.assertFails("guard: removed check setting: failOnNoDiscoveredTests = true")

    def test_a_move_into_build_logic_code_passes(self):
        for body in [
            "useJUnitPlatform()\nfailOnNoDiscoveredTests = true",
            "useJUnitPlatform();  failOnNoDiscoveredTests.set( true )",
            "this.useJUnitPlatform() // the JUnit Platform runs every engine\nfailOnNoDiscoveredTests = true // zero tests fail",
            'val s = "a // b /* c"; useJUnitPlatform()\nval c = \'"\'; failOnNoDiscoveredTests = true',
            'val t = "${"}"} \\" x"; useJUnitPlatform()\nval r = """ a """"; failOnNoDiscoveredTests = true',
            "/* one /* nested */ block */ useJUnitPlatform()\n/*\n x\n*/ failOnNoDiscoveredTests = true",
            "val `name with useJUnitPlatform() in it` = 1; useJUnitPlatform()\nrun { failOnNoDiscoveredTests = true }",
            "useJUnitPlatform(/* no options */)\nfailOnNoDiscoveredTests = /* on */ true",
            'maxParallelForks = 2\nuseJUnitPlatform()\nval s = "x"\n// a comment line\nfailOnNoDiscoveredTests = true',
            "run { -> useJUnitPlatform() }\nthis.failOnNoDiscoveredTests = true",
        ]:
            with self.subTest(body=body):
                self.move(body)
                rc, out = self.repo.guards()
                self.assertEqual(rc, 0, out)
                self.assertIn("guard: note: check setting moved into build-logic: unitTests.all { it.useJUnitPlatform() }", out)
                self.assertIn("guard: note: check setting moved into build-logic: failOnNoDiscoveredTests = true", out)

    def test_a_move_into_a_precompiled_script_plugin_passes(self):
        self.move("useJUnitPlatform()\nfailOnNoDiscoveredTests = true", "build-logic/src/main/kotlin/tally.tests.gradle.kts")
        self.assertPasses()
        # The setting on the file's last code line, so nothing follows it.
        self.change("build-logic/src/main/kotlin/tally.tests.gradle.kts", "useJUnitPlatform()\nfailOnNoDiscoveredTests = true\n// end\n")
        self.assertPasses()

    def test_the_setting_in_a_comment_string_or_name_does_not_count(self):
        for body in [
            "// useJUnitPlatform()\n// failOnNoDiscoveredTests = true",
            "/*\nuseJUnitPlatform()\nfailOnNoDiscoveredTests = true\n*/",
            "/** KDoc\nuseJUnitPlatform()\nfailOnNoDiscoveredTests = true\n */",
            "/* /* nested */\nuseJUnitPlatform()\nfailOnNoDiscoveredTests = true\n*/",
            'val s = "useJUnitPlatform(); failOnNoDiscoveredTests = true"',
            'val s = "\\" useJUnitPlatform(); failOnNoDiscoveredTests = true \\""',
            'val s = """\nuseJUnitPlatform()\nfailOnNoDiscoveredTests = true\n"""',
            'val s = """ x """" + " useJUnitPlatform(); failOnNoDiscoveredTests = true "',
            'val s = "${"\\""} useJUnitPlatform(); failOnNoDiscoveredTests = true "',
            'val s = """${"""x"""} useJUnitPlatform(); failOnNoDiscoveredTests = true """',
            "val c = '\"'; val s = \"'; useJUnitPlatform(); failOnNoDiscoveredTests = true; '\"",
            "val c = '\\''; val s = \"'; useJUnitPlatform(); failOnNoDiscoveredTests = true; '\"",
            "fun `useJUnitPlatform()`() {}\nfun `failOnNoDiscoveredTests = true`() {}",
        ]:
            with self.subTest(body=body):
                self.move(body)
                self.assertFails("guard: removed check setting: unitTests.all { it.useJUnitPlatform() }")
                self.assertFails("guard: removed check setting: failOnNoDiscoveredTests = true")

    def test_a_different_or_weaker_setting_does_not_count(self):
        for body in [
            "xuseJUnitPlatform()\nfailOnNoDiscoveredTests == true",
            "useJUnitPlatformX()\nfailOnNoDiscoveredTestsX = true",
            'useJUnitPlatform { excludeTags("slow") }\nfailOnNoDiscoveredTests = trueish',
            "useJUnitPlatform(options)\nfailOnNoDiscoveredTests = true && flag",
            "useJUnitPlatform\nfailOnNoDiscoveredTests.set(flag)",
            "useJUnitPlatform() {}\nfailOnNoDiscoveredTests = !true",
            'useJUnitPlatform("")\nfailOnNoDiscoveredTests = `true`',
            'useJUnitPlatform(\'x\')\nfailOnNoDiscoveredTests.set("" == "")',
            'useJUnitPlatform(`x`)\nfailOnNoDiscoveredTests = "${true}"',
        ]:
            with self.subTest(body=body):
                self.move(body)
                self.assertFails("guard: removed check setting: unitTests.all { it.useJUnitPlatform() }")
                self.assertFails("guard: removed check setting: failOnNoDiscoveredTests = true")

    def test_a_declaration_or_an_argument_is_not_the_setting(self):
        """Self-review: only a statement sets it; `val`, `fun`, a named argument or an assignment right-hand side does not."""
        long = "c" * 300
        for body in [
            "val failOnNoDiscoveredTests = true\nfun useJUnitPlatform() {}",
            "interface I { fun useJUnitPlatform() }\ng(failOnNoDiscoveredTests = true)",
            "fun\nuseJUnitPlatform() {}\ng(\n    failOnNoDiscoveredTests = true,\n)",
            "val x =\n    useJUnitPlatform()\nval y = listOf(1,\nfailOnNoDiscoveredTests = true)",
            f"val x = /* {long} */\nuseJUnitPlatform()\nval y =\n// {long}\nfailOnNoDiscoveredTests = true",
            "other.useJUnitPlatform()\nxit.failOnNoDiscoveredTests = true",
            "fun <T> useJUnitPlatform() {}\nvar\nfailOnNoDiscoveredTests = true",
            "fun\nuseJUnitPlatform()\nval\nfailOnNoDiscoveredTests = true",
            "get\nuseJUnitPlatform()\nset\nfailOnNoDiscoveredTests = true",
            # R1-03: a line break before `&&`, `||`, `?:`, `?.`, `.`, `::`, `as` or a lambda continues the expression.
            'useJUnitPlatform()\n    .also { }\nfailOnNoDiscoveredTests = true\n    && System.getenv("X") == null',
            'useJUnitPlatform()\n// a comment\n{ includeTags("fast") }\nfailOnNoDiscoveredTests = true\n\n    || flag',
            "useJUnitPlatform()\n?.let { }\nfailOnNoDiscoveredTests.set(true)\n    ?: x",
            "useJUnitPlatform()\n::class\nfailOnNoDiscoveredTests = true\nas Any",
        ]:
            with self.subTest(body=body):
                self.move(body)
                self.assertFails("guard: removed check setting: unitTests.all { it.useJUnitPlatform() }")
                self.assertFails("guard: removed check setting: failOnNoDiscoveredTests = true")

    def test_a_shebang_line_is_a_comment(self):
        """Self-review: Kotlin reads `#!` at the start of a .kt or .kts file as a comment."""
        for path in [self.PLUGIN, "build-logic/src/main/kotlin/tally.tests.gradle.kts"]:
            with self.subTest(path=path):
                self.repo.write(self.MODULE, self.MODULE_MOVED)
                self.change(path, "#! x; useJUnitPlatform(); failOnNoDiscoveredTests = true\n" + self.PLUGIN_BASE)
                self.assertFails("guard: removed check setting: unitTests.all { it.useJUnitPlatform() }")
                self.assertFails("guard: removed check setting: failOnNoDiscoveredTests = true")

    def test_only_code_under_build_logic_src_main_kotlin_counts(self):
        body = "useJUnitPlatform()\nfailOnNoDiscoveredTests = true"
        for path in [
            "build-logic/src/test/kotlin/ConventionsTest.kt",
            "build-logic/src/main/resources/Conventions.kt",
            "build-logic/src/main/java/Conventions.java",
            "build-logic/src/main/kotlin/Conventions.txt",
            "build-logic/build.gradle.kts",
            "app/src/main/kotlin/Conventions.kt",
            "core/other/build.gradle.kts",
            "scripts/test_conventions.py",
            "elsewhere/build-logic/src/main/kotlin/Conventions.kt",
        ]:
            with self.subTest(path=path):
                self.move(body, path)
                self.assertFails("guard: removed check setting: unitTests.all { it.useJUnitPlatform() }")
                self.assertFails("guard: removed check setting: failOnNoDiscoveredTests = true")

    def test_a_symlink_under_build_logic_does_not_count(self):
        self.repo.write(self.MODULE, self.MODULE_MOVED)
        os.symlink("useJUnitPlatform()", os.path.join(self.repo.dir, "build-logic/src/main/kotlin/A.kt"))
        os.symlink("failOnNoDiscoveredTests = true", os.path.join(self.repo.dir, "build-logic/src/main/kotlin/B.kt"))
        self.repo.commit()
        self.assertFails("guard: removed check setting: unitTests.all { it.useJUnitPlatform() }")
        self.assertFails("guard: removed check setting: failOnNoDiscoveredTests = true")

    def test_the_setting_must_be_added_not_already_there(self):
        self.base(self.PLUGIN, self.plugin("useJUnitPlatform()\nfailOnNoDiscoveredTests = true"))
        self.change(self.MODULE, self.MODULE_MOVED)
        self.assertFails("guard: removed check setting: unitTests.all { it.useJUnitPlatform() }")
        self.assertFails("guard: removed check setting: failOnNoDiscoveredTests = true")
        # R1-01: the plugin file is in the diff too, but its added line is another one (only added lines are read).
        self.change(self.PLUGIN, self.plugin("useJUnitPlatform()\nfailOnNoDiscoveredTests = true\nmaxParallelForks = 2"))
        self.assertFails("guard: removed check setting: unitTests.all { it.useJUnitPlatform() }")
        self.assertFails("guard: removed check setting: failOnNoDiscoveredTests = true")

    def test_each_removed_setting_needs_its_own_added_setting(self):
        self.move("useJUnitPlatform()")
        rc, out = self.repo.guards()
        self.assertNotEqual(rc, 0, out)
        self.assertIn("guard: removed check setting: failOnNoDiscoveredTests = true", out)
        self.assertNotIn("guard: removed check setting: unitTests.all", out)

    def test_a_removed_line_with_another_check_setting_still_fails(self):
        for line in [
            "kover { minBound(80) }; tasks.test { useJUnitPlatform() }",
            'tasks.test { useJUnitPlatform(); useJUnitPlatform { includeTags("fast") } }',
            "tasks.test { failOnNoDiscoveredTests = true; maxIssues = 0 }",
        ]:
            with self.subTest(line=line):
                self.repo.write(self.PLUGIN, self.PLUGIN_BASE)
                self.base(self.MODULE, line + "\n")
                self.change(self.MODULE, "\n")
                self.change(self.PLUGIN, self.plugin("useJUnitPlatform()\nfailOnNoDiscoveredTests = true\nminBound(80)\nmaxIssues = 0"))
                self.assertFails("guard: removed check setting: " + line)

    def test_a_configured_platform_does_not_move_to_a_plain_one(self):
        self.base(self.MODULE, 'tasks.test { useJUnitPlatform { includeTags("fast") } }\n')
        self.change(self.MODULE, "\n")
        self.change(self.PLUGIN, self.plugin("useJUnitPlatform()"))
        self.assertFails('guard: removed check setting: tasks.test { useJUnitPlatform { includeTags("fast") } }')

    def test_a_removed_line_outside_build_files_is_not_accepted(self):
        # Task 1b: a .py file's comment or string only mentions the setting (test_guards_mentions.py), so this one is code.
        self.base("scripts/check_x.py", "failOnNoDiscoveredTests = true\n")
        self.change("scripts/check_x.py", "SETTING = ''\n")
        self.change(self.PLUGIN, self.plugin("failOnNoDiscoveredTests = true"))
        self.assertFails("guard: removed check setting: failOnNoDiscoveredTests = true")
        # R1-01: a plain statement removed from a source file (not a build file) does not move either.
        self.base("app/src/main/kotlin/Fixture.kt", "fun f() {\n    tasks.test { useJUnitPlatform() }\n}\n")
        self.change("app/src/main/kotlin/Fixture.kt", "fun f() {\n}\n")
        self.change(self.PLUGIN, self.plugin("useJUnitPlatform()"))
        self.assertFails("guard: removed check setting: tasks.test { useJUnitPlatform() }")

    def test_other_check_settings_do_not_move(self):
        self.base(self.MODULE, "kover { minBound(80) }\n")
        self.change(self.MODULE, "kover { }\n")
        self.change(self.PLUGIN, self.plugin("kover { minBound(80) }"))
        self.assertFails("guard: removed check setting: kover { minBound(80) }")


class CheckSettingsMovedToCiSlow(DiffCase):
    """M2-211 (needed by M2-206): a check-setting line removed from ci.yml passes only when the same diff adds the same line,
    byte for byte and copy for copy, to ci-slow.yml. Every other removal stays refused."""

    # trace: M2-211

    CI = ".github/workflows/ci.yml"
    SLOW = ".github/workflows/ci-slow.yml"
    COMMENT = "  # leaves it out of koverVerify; this job runs only that task, with the same threshold, mutators and targets."
    STEP = "      - name: mutation tests (PIT on core/domain, threshold 80; M1-05, M1-213.5)"
    RUN = "        run: python3 -m coverage report --fail-under=80"
    LINES = (COMMENT, STEP, RUN)
    REFUSED = "guard: removed check setting: "

    def wf(self, *lines):
        """A workflow text: a head that holds no check setting, then `lines`."""
        return "name: w\non: [push]\njobs:\n" + "".join(x + "\n" for x in lines)

    def pr(self, before, after):
        """main holds the files of `before`, the PR turns them into those of `after` (None: the file is absent)."""
        self.repo.git("rm", "-q", "-r", "--ignore-unmatch", ".github")
        for rel, text in before.items():
            self.repo.write(rel, text, raw=True)
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        for rel, text in after.items():
            if text is None:
                self.repo.git("rm", "-q", rel)
            else:
                self.repo.write(rel, text, raw=True)
        self.repo.commit()

    def assertRefused(self, *lines):
        rc, out = self.repo.guards()
        self.assertNotEqual(rc, 0, out)
        for line in lines:
            self.assertIn(self.REFUSED + line.strip(), out)
        return out

    def test_lines_moved_byte_for_byte_into_a_new_ci_slow_pass(self):
        self.pr({self.CI: self.wf("  unit:", *self.LINES)}, {self.CI: self.wf("  unit:"), self.SLOW: self.wf("  pit:", *self.LINES)})
        rc, out = self.repo.guards()
        self.assertEqual(rc, 0, out)
        for line in self.LINES:
            self.assertIn("guard: note: check setting moved to ci-slow.yml: " + line.strip(), out)

    def test_lines_moved_into_an_existing_ci_slow_pass(self):
        self.pr(
            {self.CI: self.wf("  unit:", self.STEP), self.SLOW: self.wf("  ui:")},
            {self.CI: self.wf("  unit:"), self.SLOW: self.wf("  ui:", "  pit:", self.STEP)},
        )
        self.assertPasses()

    def test_two_copies_removed_and_two_added_pass(self):
        self.pr(
            {self.CI: self.wf("  a:", self.RUN, "  b:", self.RUN)}, {self.CI: self.wf("  a:", "  b:"), self.SLOW: self.wf("  a:", self.RUN, "  b:", self.RUN)}
        )
        self.assertPasses()

    def test_a_removal_with_nothing_added_is_refused(self):
        self.pr({self.CI: self.wf(*self.LINES)}, {self.CI: self.wf("  unit:"), self.SLOW: self.wf("  pit:")})
        self.assertRefused(*self.LINES)

    def test_each_moved_line_needs_its_own_added_line(self):
        self.pr({self.CI: self.wf(*self.LINES)}, {self.CI: self.wf("  unit:"), self.SLOW: self.wf(self.STEP)})
        out = self.assertRefused(self.COMMENT, self.RUN)
        self.assertNotIn(self.REFUSED + self.STEP.strip(), out)

    def test_a_changed_value_is_refused(self):
        for value in ("70", "90", "8", "800"):
            with self.subTest(value=value):
                self.pr({self.CI: self.wf(self.RUN)}, {self.CI: self.wf("  unit:"), self.SLOW: self.wf(self.RUN.replace("80", value))})
                self.assertRefused(self.RUN)

    def test_a_line_that_is_not_byte_for_byte_the_same_is_refused(self):
        for name, line in (
            ("less indented", self.RUN[2:]),
            ("more indented", "  " + self.RUN),
            ("trailing space", self.RUN + " "),
            ("carriage return", self.RUN + "\r"),
            ("tab", "\t" + self.RUN.lstrip()),
            ("commented out", "# " + self.RUN),
            ("appended", self.RUN + " || true"),
        ):
            with self.subTest(name=name):
                self.pr({self.CI: self.wf(self.RUN)}, {self.CI: self.wf("  unit:"), self.SLOW: self.wf(line)})
                self.assertRefused(self.RUN)

    def test_two_copies_removed_and_one_added_are_refused(self):
        self.pr({self.CI: self.wf("  a:", self.RUN, "  b:", self.RUN)}, {self.CI: self.wf("  a:", "  b:"), self.SLOW: self.wf(self.RUN)})
        self.assertRefused(self.RUN)

    def test_lines_that_differ_only_in_a_number_each_need_their_own_copy(self):
        """The rule pairs removed and added lines with numbers blanked, so one moved line must not carry the other."""
        first, second = self.RUN, self.RUN.replace("80", "90")
        for moved in (first, second):
            with self.subTest(moved=moved):
                self.pr({self.CI: self.wf(first, second)}, {self.CI: self.wf("  unit:"), self.SLOW: self.wf(moved)})
                self.assertRefused()
        self.pr({self.CI: self.wf(first, second)}, {self.CI: self.wf("  unit:"), self.SLOW: self.wf(first, second)})
        self.assertPasses()

    def test_a_move_into_any_other_file_is_refused(self):
        for other in (
            ".github/workflows/nightly.yml",
            ".github/workflows/ci-slow.yaml",
            ".github/workflows/ci-slow.yml.off",
            ".github/workflows/old/ci-slow.yml",
            ".github/ci-slow.yml",
            "ci-slow.yml",
            "x/.github/workflows/ci-slow.yml",
        ):
            with self.subTest(other=other):
                self.repo.git("rm", "-q", "-r", "--ignore-unmatch", "ci-slow.yml", "x")
                self.pr({self.CI: self.wf(self.RUN)}, {self.CI: self.wf("  unit:"), other: self.wf(self.RUN)})
                self.assertRefused(self.RUN)

    def test_a_move_in_the_opposite_direction_is_refused(self):
        self.pr({self.CI: self.wf("  unit:"), self.SLOW: self.wf(self.RUN)}, {self.CI: self.wf("  unit:", self.RUN), self.SLOW: self.wf("  pit:")})
        self.assertRefused(self.RUN)

    def test_a_move_from_another_file_into_ci_slow_is_refused(self):
        for source in (".github/workflows/guards.yml", ".github/workflows/nightly.yml", "x/.github/workflows/ci.yml"):
            with self.subTest(source=source):
                self.repo.git("rm", "-q", "-r", "--ignore-unmatch", "x")
                self.pr({source: self.wf(self.RUN)}, {source: self.wf("  unit:"), self.SLOW: self.wf(self.RUN)})
                self.assertRefused(self.RUN)

    def test_a_ci_yml_renamed_to_another_file_is_refused(self):
        keep = [f"  # filler line {i}" for i in range(40)]
        self.pr({self.CI: self.wf(*keep, self.RUN)}, {self.CI: None, ".github/workflows/nightly.yml": self.wf(*keep), self.SLOW: self.wf(self.RUN)})
        self.assertRefused(self.RUN)

    def test_a_file_renamed_to_ci_slow_does_not_count(self):
        keep = [f"  # filler line {i}" for i in range(40)]
        other = ".github/workflows/nightly.yml"
        self.pr({self.CI: self.wf(self.RUN), other: self.wf(*keep)}, {self.CI: self.wf("  unit:"), other: None, self.SLOW: self.wf(*keep, self.RUN)})
        self.assertRefused(self.RUN)

    def test_a_threshold_lowered_in_ci_yml_is_not_excused_by_a_copy_in_ci_slow(self):
        line = "        run: ./cov --fail-under=80"  # its only number is the threshold, which is what the number compare reads
        self.pr({self.CI: self.wf(line)}, {self.CI: self.wf(line.replace("80", "70")), self.SLOW: self.wf(line)})
        self.assertFails("guard: lowered threshold: " + line.replace("80", "70").strip())

    def test_a_line_that_was_already_in_ci_slow_does_not_count(self):
        self.pr({self.CI: self.wf(self.RUN), self.SLOW: self.wf("  pit:", self.RUN)}, {self.CI: self.wf("  unit:")})
        self.assertRefused(self.RUN)

    def test_a_line_only_reordered_inside_ci_slow_does_not_count(self):
        jobs = [f"  # filler line {i}" for i in range(6)]
        self.pr({self.CI: self.wf(self.RUN), self.SLOW: self.wf(self.RUN, *jobs)}, {self.CI: self.wf("  unit:"), self.SLOW: self.wf(*jobs, self.RUN)})
        self.assertRefused(self.RUN)

    def test_an_edited_line_of_ci_slow_does_not_count(self):
        """A line ci-slow.yml already had, reindented or with another number, was not added: one line would stand for two."""
        for name, old in (
            ("more indented", "  " + self.RUN),
            ("less indented", self.RUN[2:]),
            ("trailing space", self.RUN + " "),
            ("lower value", self.RUN.replace("80", "70")),
            ("higher value", self.RUN.replace("80", "90")),
        ):
            with self.subTest(name=name):
                self.pr({self.CI: self.wf(self.RUN), self.SLOW: self.wf("  a:", old)}, {self.CI: self.wf("  unit:"), self.SLOW: self.wf("  a:", self.RUN)})
                self.assertRefused(self.RUN)

    def test_an_edited_line_of_ci_slow_cannot_stand_for_one_of_two_copies(self):
        self.pr(
            {self.CI: self.wf("  a:", self.RUN, "  b:", self.RUN), self.SLOW: self.wf(self.RUN.replace("80", "70"))},
            {self.CI: self.wf("  a:", "  b:"), self.SLOW: self.wf(self.RUN, self.RUN)},
        )
        self.assertRefused(self.RUN)

    def test_a_line_added_beside_one_with_another_number_in_ci_slow_counts(self):
        other = self.RUN.replace("80", "70")
        self.pr(
            {self.CI: self.wf(self.RUN), self.SLOW: self.wf("  a:", other)}, {self.CI: self.wf("  unit:"), self.SLOW: self.wf("  a:", other, "  b:", self.RUN)}
        )
        self.assertPasses()

    def test_a_second_copy_added_beside_the_one_in_ci_slow_counts(self):
        self.pr(
            {self.CI: self.wf(self.RUN), self.SLOW: self.wf("  a:", self.RUN)},
            {self.CI: self.wf("  unit:"), self.SLOW: self.wf("  a:", self.RUN, "  b:", self.RUN)},
        )
        self.assertPasses()


class TestPrSizeSettingLines(DiffCase):
    """M2-135.5: the exemption of M2-135.4 is gone, so a removed check-setting line of scripts/test_pr_size.py is refused again."""

    # trace: M2-135.5

    def test_a_line_the_exemption_accepted_is_refused(self):
        line = '        self.check(1, ["fail_under = 90"])'
        self.base("scripts/test_pr_size.py", "import unittest\n" + line + "\n")
        self.change("scripts/test_pr_size.py", "import unittest\n")
        self.assertFails("guard: removed check setting: " + line.strip())


class EmbeddedPackageJsonConfig(GuardsCase):
    """#46: eslintConfig, prettier, jest, nyc and c8 inside package.json are not scanned by the config checks, and JSON has no comment
    to hold a justification, so the config has to live in the dedicated file."""

    def test_embedded_config_objects_fail(self):
        for key in ("eslintConfig", "prettier", "jest", "nyc", "c8"):
            for opener in ('"%s": {', '"%s":{', '  "%s" : {', '"%s":'):
                with self.subTest(key=key, opener=opener):
                    self.repo.write("firebase/package.json", '{\n  "name": "x",\n  ' + (opener % key) + '\n    "rules": {}\n  }\n}\n')
                    self.repo.commit()
                    self.assertFails("guard: embedded config:")

    def test_eslintconfig_in_any_value_form_fails(self):
        self.repo.write("package.json", '{ "eslintConfig": "./legacy.json" }\n')
        self.repo.commit()
        self.assertFails("guard: embedded config:")

    def test_dependency_entries_and_scripts_with_the_same_words_pass(self):
        self.repo.write(
            "firebase/package.json",
            '{\n  "scripts": { "test": "jest --runInBand", "format": "prettier --check ." },\n'
            '  "devDependencies": { "jest": "30.5.2", "prettier": "3.10.1", "eslint": "10.15.0", "nyc": "^17.0.0" }\n}\n',
        )
        self.repo.commit()
        self.assertPasses()

    def test_nested_keys_with_the_same_names_pass_and_eslintignore_fails(self):
        """R1-05: only top-level keys are config. `overrides` and `peerDependenciesMeta` hold dependency data."""
        self.repo.write(
            "firebase/package.json",
            '{\n  "overrides": {\n    "jest": {\n      "glob": "11.0.0"\n    }\n  },\n  "peerDependenciesMeta": { "prettier": { "optional": true } }\n}\n',
        )
        self.repo.commit()
        self.assertPasses()
        self.repo.write("firebase/package.json", '{ "name": "x", "eslintIgnore": ["src/**"] }\n')
        self.repo.commit()
        self.assertFails("guard: embedded config:")
        self.repo.write("firebase/package.json", '{ "name": "x", "nested": { "a": 1 }, "jest": { "preset": "ts-jest" } }\n')
        self.repo.commit()
        self.assertFails("guard: embedded config:")

    def test_a_staged_package_json_is_checked_too(self):
        self.repo.write("package.json", '{ "jest": {} }\n')
        self.repo.git("add", "package.json")
        self.assertFails("guard: embedded config:", "--staged")

    def test_a_lock_file_and_node_modules_are_not_scanned(self):
        self.repo.write("package-lock.json", '{ "packages": { "node_modules/jest": { "jest": {} } } }\n')
        self.repo.write("firebase/node_modules/x/package.json", '{ "jest": {} }\n')
        self.repo.commit()
        self.assertPasses()


class GlobalDirective(GuardsCase):
    """#46: `/* global foo */` (ESLint) switches off no-undef for the names. Any block comment that starts with `global` or `globals` and a
    name, closed on the same line, in a JS or TS file counts (ESLint reads `/* global state is kept */` as a directive too). A comment
    that merely contains the word, a multi-line comment and other languages pass."""

    def test_global_directives_need_a_justification(self):
        for text in [
            "/* global foo */",
            "/*global foo*/",
            "/* globals foo, bar */",
            "/* global foo:readonly, bar:writable */",
            "/* global $, _ */",
            "/* global foo -- injected by the emulator */",
            "/* global foo bar */",
            "/* global state is kept in the store */",
        ]:
            with self.subTest(text=text):
                for ext in ("js", "mjs", "ts", "tsx", "cjs"):
                    self.repo.write(f"firebase/a.{ext}", text + "\nexport {};\n")
                    self.repo.commit()
                    self.assertFails("guard: unjustified suppression:")
                self.repo.write("firebase/a.ts", text + " // justified: the emulator injects it\n")
                for ext in ("js", "mjs", "tsx", "cjs"):
                    self.repo.git("rm", "-q", "-f", f"firebase/a.{ext}")
                self.repo.commit()
                self.assertPasses()

    def test_ordinary_block_comments_and_other_files_pass(self):
        for rel, text in [
            ("firebase/a.ts", "/* the global state is kept in the store */\n"),
            ("firebase/a.ts", "/*\n * global foo\n */\n"),
            ("app/src/main/kotlin/A.kt", "/* global foo */\n"),
            ("firebase/a.ts", "const globalFoo = 1; // global foo\n"),
        ]:
            with self.subTest(rel=rel, text=text):
                self.repo.write(rel, text)
                self.repo.commit()
                self.assertPasses()
                self.repo.git("rm", "-q", "-f", rel)
                self.repo.commit()


class LineLengthDiffs(DiffCase):
    """#46: a raised line length weakens the style check, like a lowered threshold. A lowered or removed one is stricter and passes."""

    CASES = [
        ("ruff.toml", "line-length = %d\n"),
        ("pyproject.toml", "[tool.ruff]\nline-length = %d\n"),
        (".flake8", "[flake8]\nmax-line-length = %d\n"),
        ("tox.ini", "[flake8]\nmax_line_length = %d\n"),
        (".editorconfig", "[*.{kt,kts}]\nmax_line_length = %d\n"),
        ("firebase/.prettierrc.json", '{ "printWidth": %d }\n'),
        ("config/detekt/detekt.yml", "style:\n  MaxLineLength:\n    maxLineLength: %d\n"),
    ]

    def test_raising_a_line_length_fails(self):
        for rel, tpl in self.CASES:
            with self.subTest(file=rel):
                self.base(rel, tpl % 100)
                self.change(rel, tpl % 160)
                self.assertFails("guard: raised line length:")

    def test_lowering_keeping_or_removing_a_line_length_passes(self):
        for rel, tpl in self.CASES:
            with self.subTest(file=rel):
                self.base(rel, tpl % 120)
                self.change(rel, tpl % 100)
                self.assertPasses()
                self.change(rel, "# nothing here\n")
                self.assertPasses()

    def test_any_other_edit_of_the_setting_line_does_not_hide_a_raise(self):
        """R1-01: the setting is keyed by its name, not by the whole line."""
        for rel, old, new in [
            ("ruff.toml", "line-length = 100\n", "line-length = 160  # wide tables\n"),
            ("ruff.toml", "line-length = 100\n", "line-length=160\n"),
            ("firebase/.prettierrc.json", '{ "printWidth": 100 }\n', '{ "printWidth": 160, "semi": true }\n'),
            ("firebase/.prettierrc.json", '{ "semi": true, "printWidth": 100 }\n', '{ "printWidth": 160, "semi": true }\n'),
            (".editorconfig", "[*.kt]\nmax_line_length = 100\n", "[*.kt]\nmax_line_length = off\n"),
        ]:
            with self.subTest(file=rel, new=new):
                self.base(rel, old)
                self.change(rel, new)
                self.assertFails("guard: raised line length:")

    def test_other_edits_of_the_setting_line_that_do_not_raise_pass(self):
        for rel, old, new in [
            ("ruff.toml", "line-length = 100\n", "line-length = 90  # tighter\n"),
            ("firebase/.prettierrc.json", '{ "printWidth": 100 }\n', '{ "printWidth": 100, "semi": true }\n'),
            (".editorconfig", "[*.kt]\nmax_line_length = off\n", "[*.kt]\nmax_line_length = 120\n"),
        ]:
            with self.subTest(file=rel, new=new):
                self.base(rel, old)
                self.change(rel, new)
                self.assertPasses()

    def test_a_raise_through_an_added_setting_or_another_file_fails(self):
        """R2-02: compared per file by the largest value of the setting family, and across a deleted file and the style files at HEAD."""
        ec = "[*]\nmax_line_length = 100\n"
        pp = "[tool.ruff]\nline-length = 100\n"
        for rel, old, new in [
            (".editorconfig", ec, ec + "[*.kt]\nmax_line_length = 200\n"),
            ("pyproject.toml", pp, pp + "[tool.ruff.lint.pycodestyle]\nmax-line-length = 200\n"),
            ("pyproject.toml", pp, "[tool.ruff.lint.pycodestyle]\nmax-line-length = 200\n"),
            ("config/detekt/detekt.yml", "style:\n  MaxLineLength:\n    maxLineLength: '100'\n", "style:\n  MaxLineLength:\n    maxLineLength: '160'\n"),
        ]:
            with self.subTest(file=rel, new=new):
                self.base(rel, old)
                self.change(rel, new)
                self.assertFails("guard: raised line length:")
        self.base("ruff.toml", "line-length = 100\n")
        self.repo.git("rm", "-q", "-f", "ruff.toml")
        self.change("pyproject.toml", "[tool.ruff]\nline-length = 200\n")
        self.assertFails("guard: raised line length:")

    def test_a_deleted_or_renamed_style_file_is_compared_only_with_the_same_tool(self):
        """R3-01: another tool's larger value must not count (ruff 160 is not a prettier or editorconfig limit)."""
        self.repo.write("ruff.toml", "line-length = 160\n")
        self.repo.write(".editorconfig", "[*.kt]\nmax_line_length = 120\n")
        self.repo.write("firebase/.prettierrc.json", '{ "printWidth": 100 }\n')
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.repo.git("mv", "firebase/.prettierrc.json", "firebase/.prettierrc")
        self.repo.commit()
        self.assertPasses()
        os.makedirs(os.path.join(self.repo.dir, "app"))
        self.repo.git("mv", ".editorconfig", "app/.editorconfig")
        self.repo.commit()
        self.assertPasses()
        self.repo.git("rm", "-q", "-f", "firebase/.prettierrc")
        self.repo.commit()
        self.assertPasses()

    def test_a_rename_that_raises_the_same_tools_value_still_fails(self):
        self.base("firebase/.prettierrc.json", '{ "printWidth": 100 }\n')
        self.repo.write("ruff.toml", "line-length = 160\n")
        self.repo.git("mv", "firebase/.prettierrc.json", "firebase/.prettierrc")
        self.change("firebase/.prettierrc", '{ "printWidth": 200 }\n')
        self.assertFails("guard: raised line length:")

    def test_added_settings_that_do_not_raise_pass(self):
        ec = "[*]\nmax_line_length = 100\n"
        self.base(".editorconfig", ec)
        self.change(".editorconfig", ec + "[*.kt]\nmax_line_length = 80\n")
        self.assertPasses()
        self.change(".editorconfig", ec + "# max_line_length = 300 was tried\n")
        self.assertPasses()
        self.base("ruff.toml", "line-length = 100\n")
        self.repo.git("rm", "-q", "-f", "ruff.toml")
        self.change("pyproject.toml", "[tool.ruff]\nline-length = 100\n")
        self.assertPasses()

    def test_the_words_outside_the_style_config_files_are_not_a_setting(self):
        self.base("app/src/main/kotlin/L.kt", "val maxLineLength = 100\n")
        self.change("app/src/main/kotlin/L.kt", "val maxLineLength = 160\n")
        self.assertPasses()
        self.base("scripts/tool.py", "line_length = 100\n")
        self.change("scripts/tool.py", "line_length = 160\n")
        self.assertPasses()


class LineLengthPerTool(DiffCase):
    """#176: the largest line length is compared per tool across all its style files, per setting and per section, with tool defaults."""

    PP = "[tool.ruff]\nline-length = %d\n"
    PYCODESTYLE = "[tool.ruff.lint.pycodestyle]\nmax-line-length = %d\n"

    def put(self, rel, text):
        """Write a file; `None` removes it, a ("link", target) tuple makes a symlink."""
        path = os.path.join(self.repo.dir, rel)
        if (text is None or isinstance(text, tuple)) and os.path.lexists(path):
            self.repo.git("rm", "-q", "-f", rel)
        if isinstance(text, tuple):
            os.makedirs(os.path.dirname(path) or self.repo.dir, exist_ok=True)
            os.symlink(text[1], path)
        elif text is not None:
            self.repo.write(rel, text, raw=True)

    def base_files(self, files):
        for rel, text in files.items():
            self.put(rel, text)
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def assertRaised(self, files, expect):
        """Each case: base files, then the head changes; `expect` is True (fails) or False (passes)."""
        for name, (base, head) in files.items():
            with self.subTest(case=name):
                self.base_files(base)
                try:
                    for rel, text in head.items():
                        self.put(rel, text)
                    self.repo.commit()
                    if expect:
                        rc, out = self.repo.guards()
                        lines = [ln for ln in out.splitlines() if ln.startswith("guard: raised line length:")]
                        self.assertNotEqual(rc, 0, out)
                        self.assertTrue(lines, out)
                        self.assertEqual(len(lines), len(set(lines)), "a line is printed twice:\n" + out)  # R6-02
                    else:
                        self.assertPasses()
                finally:
                    self.repo.git("rm", "-q", "-f", "--ignore-unmatch", "--", *{**base, **head})
                    if self.repo.git("status", "--porcelain"):
                        self.repo.commit()

    def test_the_same_family_split_over_two_kept_files_fails(self):
        self.assertRaised(
            {
                "ruff.toml and pyproject.toml": ({"ruff.toml": "line-length = 100\n"}, {"pyproject.toml": self.PYCODESTYLE % 200}),
                "pyproject.toml and ruff.toml": ({"pyproject.toml": self.PP % 100}, {"ruff.toml": "line-length = 200\n"}),
                ".flake8 and tox.ini": ({".flake8": "[flake8]\nmax-line-length = 100\n"}, {"tox.ini": "[flake8]\nmax_line_length = 200\n"}),
                "prettier files": (
                    {"firebase/.prettierrc.json": '{ "printWidth": 100 }\n'},
                    {"firebase/prettier.config.js": "export default { printWidth: 200 };\n"},
                ),
            },
            True,
        )

    def test_another_file_of_the_same_tool_that_does_not_raise_passes(self):
        self.assertRaised(
            {
                "lower value in a second file": ({"ruff.toml": "line-length = 100\n"}, {"pyproject.toml": self.PYCODESTYLE % 90}),
                "equal value in a second file": ({".flake8": "[flake8]\nmax-line-length = 100\n"}, {"tox.ini": "[flake8]\nmax_line_length = 100\n"}),
                "a larger value of another tool": ({"ruff.toml": "line-length = 100\n"}, {"tox.ini": "[flake8]\nmax_line_length = 200\n"}),
                "a new tool": ({"firebase/.prettierrc.json": '{ "printWidth": 100 }\n'}, {"ruff.toml": "line-length = 200\n"}),
            },
            False,
        )

    def test_a_raise_masked_by_a_larger_lowering_in_the_same_file_fails(self):
        both = self.PP % 100 + self.PYCODESTYLE % 200
        self.assertRaised(
            {
                "ruff settings": ({"pyproject.toml": both}, {"pyproject.toml": self.PP % 150 + self.PYCODESTYLE % 100}),
            },
            True,
        )
        self.assertRaised(
            {
                "both lowered": ({"pyproject.toml": both}, {"pyproject.toml": self.PP % 90 + self.PYCODESTYLE % 100}),
                "one lowered, one kept": ({"pyproject.toml": both}, {"pyproject.toml": self.PP % 100 + self.PYCODESTYLE % 100}),
                "one removed, one lowered": ({"pyproject.toml": both}, {"pyproject.toml": self.PP % 90}),
            },
            False,
        )

    def test_a_raise_under_a_no_limit_section_fails(self):
        """R3-02 of #159: `[*.md] max_line_length = off` must not hide a raise of `[*.kt]`."""
        ec = "[*.md]\nmax_line_length = off\n[*.kt]\nmax_line_length = 100\n"
        self.assertRaised(
            {
                "raise under off": ({".editorconfig": ec}, {".editorconfig": ec.replace("= 100", "= 300")}),
                "kt turned off": ({".editorconfig": ec}, {".editorconfig": ec.replace("= 100", "= off")}),
            },
            True,
        )
        self.assertRaised(
            {
                "kt lowered": ({".editorconfig": ec}, {".editorconfig": ec.replace("= 100", "= 80")}),
                "md limited": ({".editorconfig": ec}, {".editorconfig": ec.replace("= off", "= 120")}),
            },
            False,
        )

    def test_the_ktlint_rule_switch_is_not_a_line_length(self):
        """`ktlint_standard_max-line-length = enabled` is a rule switch: it used to read as no limit and hide every raise."""
        ec = "[*.kt]\nktlint_standard_max-line-length = enabled\nmax_line_length = 100\n"
        self.assertRaised({"raise beside the switch": ({".editorconfig": ec}, {".editorconfig": ec.replace("= 100", "= 120")})}, True)
        self.assertRaised({"switch only changed": ({".editorconfig": ec}, {".editorconfig": ec + "# note\n"})}, False)

    def test_removing_a_setting_that_was_below_the_tool_default_fails(self):
        self.assertRaised(
            {
                "ruff 60 removed": ({"ruff.toml": "line-length = 60\n"}, {"ruff.toml": '[lint]\nselect = ["E"]\n'}),
                "ruff in pyproject 60 removed": ({"pyproject.toml": self.PP % 60}, {"pyproject.toml": '[tool.ruff]\ntarget-version = "py311"\n'}),
                "ruff file deleted, another ruff config stays": ({"ruff.toml": "line-length = 60\n", "pyproject.toml": "[tool.ruff]\n"}, {"ruff.toml": None}),
                "flake8 60 removed": ({".flake8": "[flake8]\nmax-line-length = 60\n"}, {".flake8": "[flake8]\nselect = E\n"}),
                "flake8 78 removed": ({"tox.ini": "[flake8]\nmax-line-length = 78\n"}, {"tox.ini": "[flake8]\nselect = E\n"}),
            },
            True,
        )

    def test_removing_a_setting_at_or_above_the_tool_default_passes(self):
        self.assertRaised(
            {
                "ruff 88 removed": ({"ruff.toml": "line-length = 88\n"}, {"ruff.toml": '[lint]\nselect = ["E"]\n'}),
                "ruff 100 removed": ({"ruff.toml": "line-length = 100\n"}, {"ruff.toml": '[lint]\nselect = ["E"]\n'}),
                "flake8 79 removed": ({".flake8": "[flake8]\nmax-line-length = 79\n"}, {".flake8": "[flake8]\nselect = E\n"}),
            },
            False,
        )

    def test_known_gaps_dropping_every_ruff_config_and_a_prettier_removal_pass(self):
        """Both loosen the limit and pass on purpose (docs/guards-known-gaps.md); a later fix flips these cases."""
        self.assertRaised(
            {
                "ruff dropped altogether": ({"ruff.toml": "line-length = 60\n"}, {"ruff.toml": None}),
                "prettier removed": ({"firebase/.prettierrc.json": '{ "printWidth": 60 }\n'}, {"firebase/.prettierrc.json": "{}\n"}),
            },
            False,
        )

    def test_a_base_without_the_setting_is_compared_with_the_tool_default(self):
        self.assertRaised(
            {
                "ruff 100 over the default": ({"ruff.toml": '[lint]\nselect = ["E"]\n'}, {"ruff.toml": 'line-length = 100\n[lint]\nselect = ["E"]\n'}),
                "ruff pycodestyle 120": ({"pyproject.toml": "[tool.ruff]\n"}, {"pyproject.toml": "[tool.ruff]\n" + self.PYCODESTYLE % 120}),
                "flake8 100 over the default": ({".flake8": "[flake8]\nselect = E\n"}, {".flake8": "[flake8]\nselect = E\nmax-line-length = 100\n"}),
                "flake8 in tox.ini": ({"tox.ini": "[flake8]\nselect = E\n"}, {"tox.ini": "[flake8]\nselect = E\nmax_line_length = 99\n"}),
            },
            True,
        )
        self.assertRaised(
            {
                "ruff 88": ({"ruff.toml": '[lint]\nselect = ["E"]\n'}, {"ruff.toml": 'line-length = 88\n[lint]\nselect = ["E"]\n'}),
                "ruff 80": ({"ruff.toml": '[lint]\nselect = ["E"]\n'}, {"ruff.toml": 'line-length = 80\n[lint]\nselect = ["E"]\n'}),
                "flake8 79": ({".flake8": "[flake8]\nselect = E\n"}, {".flake8": "[flake8]\nselect = E\nmax-line-length = 79\n"}),
                "flake8 not configured at the base": ({"ruff.toml": "line-length = 88\n"}, {"tox.ini": "[flake8]\nmax_line_length = 120\n"}),
                "pyproject without a ruff table": (
                    {"pyproject.toml": "[tool.black]\nfoo = 1\n"},
                    {"pyproject.toml": "[tool.black]\nfoo = 1\n[tool.ruff]\nline-length = 120\n"},
                ),
                "prettier without the setting is not compared": (
                    {"firebase/.prettierrc.json": "{}\n"},
                    {"firebase/.prettierrc.json": '{ "printWidth": 200 }\n'},
                ),
            },
            False,
        )

    def test_a_setting_group_alone_catches_a_raise(self):
        """R1-09: only the per-setting group (K) sees this: ruff's `line-length` moves from pyproject.toml (100) to a new ruff.toml (200)."""
        py = self.PP % 100 + self.PYCODESTYLE % 300
        self.assertRaised(
            {
                "line-length moved to ruff.toml": (
                    {"pyproject.toml": py},
                    {"pyproject.toml": "[tool.ruff]\n" + self.PYCODESTYLE % 300, "ruff.toml": "line-length = 200\n"},
                ),
            },
            True,
        )

    def test_the_own_setting_group_alone_catches_a_raise(self):
        """R5-01 (o): E501 stays at 300 and only ruff's `line-length` rises, and a wider black value hides it from every other group."""
        base = "[tool.black]\nline-length = 400\n"
        pc = "[tool.ruff.lint.pycodestyle]\nmax-line-length = 300\n"
        cases = {"line-length moved, black wider": ({"pyproject.toml": base + self.PP % 100 + pc}, {"pyproject.toml": base + pc})}
        for width, expect in ((200, True), (100, False)):
            for name, (b, h) in cases.items():
                self.assertRaised({name: (b, {**h, "ruff.toml": f"line-length = {width}\n[lint.pycodestyle]\nmax-line-length = 300\n"})}, expect)

    def test_the_own_section_group_alone_catches_a_raise(self):
        """R6-01: a wider black value and a lowered nearer config hide this from every other group: E501 stays at 300, only ruff's
        `line-length` in the `[tool]` table (or at the root) rises 100 to 200, and the nearer config is lowered 300 to 100."""
        pc = "[tool.ruff.lint.pycodestyle]\nmax-line-length = 300\n"
        tool = "[tool]\nblack.line-length = 400\nruff.line-length = %d\n" + pc
        root = "tool.black.line-length = 400\ntool.ruff.line-length = %d\n" + pc
        for width, expect in ((200, True), (100, False)):
            self.assertRaised(
                {
                    "[tool] keys": (
                        {"pyproject.toml": tool % 100, "scripts/ruff.toml": "line-length = 300\n"},
                        {"pyproject.toml": tool % width, "scripts/ruff.toml": "line-length = 100\n"},
                    ),
                    "root keys": (
                        {"pyproject.toml": root % 100, "scripts/pyproject.toml": self.PP % 300},
                        {"pyproject.toml": root % width, "scripts/pyproject.toml": self.PP % 100},
                    ),
                },
                expect,
            )

    def test_the_own_file_tool_and_fallback_groups_each_catch_a_raise(self):
        """R7-02: E501 for the root files is 100 at the base and 200 at the head in each case, and only one own group sees it."""
        bl = "[tool.black]\nline-length = 400\n" + self.PP % 100
        pc = "[tool.ruff.lint.pycodestyle]\nmax-line-length = %d\n"
        near = {"scripts/ruff.toml": "line-length = 300\n"}
        for width, expect in ((200, True), (100, False)):
            self.assertRaised(
                {
                    "own file group": (
                        {"pyproject.toml": bl, **near},
                        {"pyproject.toml": "[tool.black]\nline-length = 400\n" + pc % width, **near},
                    ),
                    "own tool group": (
                        {"pyproject.toml": bl},
                        {"pyproject.toml": "[tool.black]\nline-length = 400\n", "ruff.toml": f"[lint.pycodestyle]\nmax-line-length = {width}\n"},
                    ),
                },
                expect,
            )
        # the deleted-file fallback of the own groups: the 100 variant fails too, because a deleted file is compared with the widest value
        self.assertRaised(
            {
                "own deleted-file fallback": ({"pyproject.toml": bl, **near}, {"pyproject.toml": None, "ruff.toml": "line-length = 200\n", **near}),
            },
            True,
        )

    def test_a_dot_ruff_toml_and_extend_select_do_not_hide_the_default(self):
        """R7-03: `.ruff.toml` is a ruff config that is in use, and only the key `extend` (not `extend-select`) inherits a limit."""
        ext = '[lint]\nextend-select = ["E501"]\n'
        self.assertRaised(
            {
                ".ruff.toml, 60 removed": ({".ruff.toml": "line-length = 60\n"}, {".ruff.toml": '[lint]\nselect = ["E"]\n'}),
                ".ruff.toml, 100 added": ({".ruff.toml": '[lint]\nselect = ["E"]\n'}, {".ruff.toml": 'line-length = 100\n[lint]\nselect = ["E"]\n'}),
                "extend-select, 60 removed": ({"ruff.toml": "line-length = 60\n" + ext}, {"ruff.toml": ext}),
                "extend-select, 100 added": ({"ruff.toml": ext}, {"ruff.toml": "line-length = 100\n" + ext}),
            },
            True,
        )

    def test_other_flake8_named_sections_are_not_flake8s_own_and_a_raise_prints_one_line_per_group(self):
        """Mutation survivors of round 7 without a finding: `[flake8-x]` is not `[flake8]`; a section group needs no line of its own when the
        setting group already fails; a value on the line after its key keeps the owner of the key (unparsed input)."""
        self.assertRaised(
            {
                "[flake8-x] keeps 60, [flake8] loses it": (
                    {"setup.cfg": "[flake8]\nmax-line-length = 60\n[flake8-x]\nmax-line-length = 60\n"},
                    {"setup.cfg": "[flake8]\nselect = E\n[flake8-x]\nmax-line-length = 60\n"},
                ),
                "[tool] ruff value on the next line": (
                    {"pyproject.toml": '[tool]\nruff.line-length =\n    60\nruff.lint.select = ["E501"]\n'},
                    {"pyproject.toml": '[tool]\nruff.lint.select = ["E501"]\n'},
                ),
            },
            True,
        )
        isort = "[isort]\nline_length = %d\n"
        self.assertRaised(
            {
                "an emptied .flake8 is flake8's default": ({".flake8": "[flake8]\nmax-line-length = 60\n"}, {".flake8": "# nothing\n"}),
                "tool group alone: isort 100, a new flake8 file 200": (
                    {"setup.cfg": isort % 100},
                    {"setup.cfg": isort % 100, "tox.ini": "[flake8]\nmax-line-length = 200\n"},
                ),
                "setting group alone: isort moves to a new section": (
                    {"setup.cfg": isort % 100 + "[flake8]\nmax-line-length = 300\n"},
                    {"setup.cfg": "[tool:isort]\nline_length = 200\n[flake8]\nmax-line-length = 300\n"},
                ),
            },
            True,
        )
        self.assertRaised(
            {
                "a finite section beside `off` is stricter": (
                    {".editorconfig": "[*.md]\nmax_line_length = off\n"},
                    {".editorconfig": "[*.md]\nmax_line_length = off\n[*.kt]\nmax_line_length = 100\n"},
                ),
            },
            False,
        )
        self.base_files({".editorconfig": "[*]\nmax_line_length = 100\n"})
        self.put(".editorconfig", "[*]\nmax_line_length = 100\n[*.kt]\nmax_line_length = 300\n")
        self.repo.commit()
        rc, out = self.repo.guards()
        self.assertEqual(
            sorted(ln for ln in out.splitlines() if ln.startswith("guard: raised")),
            [
                "guard: raised line length: .editorconfig: 100 -> 300",
                "guard: raised line length: editorconfig maxlinelength: 100 -> 300",
                "guard: raised line length: editorconfig: 100 -> 300",
            ],
            out,
        )

    def test_the_own_groups_keep_the_spelling_and_the_finite_bound(self):
        """Mutation survivors of round 6: the `-`/`_` normalisation and the finite base bound of the own groups each decide a case."""
        two = "[flake8]\n%s = %d\n[other]\nmax-line-length = 300\n"
        base = "[tool.black]\nline-length = 400\n[tool.ruff]\nline-length = 1_00\n[tool.ruff.lint.x]\nline-length = 100\n"
        self.assertRaised(
            {
                "respelled in a section, masked by a wider one": ({".flake8": two % ("max-line-length", 100)}, {".flake8": two % ("max_line_length", 200)}),
                "a new section beyond the own finite bound": ({"pyproject.toml": base}, {"pyproject.toml": base + "[tool]\nruff.line-length = 300\n"}),
            },
            True,
        )
        self.assertRaised(
            {
                "respelled, lowered": ({".flake8": two % ("max-line-length", 100)}, {".flake8": two % ("max_line_length", 90)}),
                "a new section within the own finite bound": ({"pyproject.toml": base}, {"pyproject.toml": base + "[tool]\nruff.line-length = 90\n"}),
            },
            False,
        )

    def test_a_deleted_file_is_compared_with_the_tool_at_head(self):
        """R1-09: only the deleted-file fallback sees this: scripts/ruff.toml keeps 200, the root ruff.toml (100) goes, pyproject.toml has 150."""
        self.assertRaised(
            {
                "deleted ruff.toml": (
                    {"ruff.toml": "line-length = 100\n", "scripts/ruff.toml": "line-length = 200\n"},
                    {"ruff.toml": None, "pyproject.toml": self.PP % 150},
                ),
            },
            True,
        )

    def test_many_changed_paths_do_not_skip_the_check(self):
        """R1-10: under pipefail `git diff | grep -q` died of SIGPIPE when the path list was longer than the pipe buffer."""
        many = {f"app/src/main/kotlin/dk/bjarkebjarke/tally/ui/f{i:05d}_{'x' * 60}.kt": "" for i in range(1100)}
        ec = "[*.kt]\nmax_line_length = %d\n"
        self.assertRaised({"raise with 100 KB of other paths": ({".editorconfig": ec % 100}, {".editorconfig": ec % 300, **many})}, True)
        self.assertRaised({"no raise with 100 KB of other paths": ({".editorconfig": ec % 100}, {".editorconfig": ec % 90, **many})}, False)

    def test_a_section_that_is_new_or_renamed_cannot_pass_the_widest_limit(self):
        """R1-01: with `[*.md] max_line_length = off` in the file, the groups of the tool and the setting are already no limit."""
        md = "[*.md]\nmax_line_length = off\n"
        self.assertRaised(
            {
                "reordered header": (
                    {".editorconfig": md + "[*.{kt,kts}]\nmax_line_length = 120\n"},
                    {".editorconfig": md + "[*.{kts,kt}]\nmax_line_length = 300\n"},
                ),
                "split section": (
                    {".editorconfig": md + "[*.{kt,kts}]\nmax_line_length = 120\n"},
                    {".editorconfig": md + "[*.kt]\nmax_line_length = 120\n[*.kts]\nmax_line_length = 300\n"},
                ),
                "added section": (
                    {".editorconfig": "[*]\nmax_line_length = 100\n" + md},
                    {".editorconfig": "[*]\nmax_line_length = 100\n" + md + "[*.kt]\nmax_line_length = 300\n"},
                ),
                "new section off": (
                    {".editorconfig": "[*]\nmax_line_length = 100\n" + md},
                    {".editorconfig": "[*]\nmax_line_length = 100\n" + md + "[*.kt]\nmax_line_length = off\n"},
                ),
            },
            True,
        )
        self.assertRaised(
            {
                "renamed with the same value": (
                    {".editorconfig": md + "[*.{kt,kts}]\nmax_line_length = 120\n"},
                    {".editorconfig": md + "[*.{kts,kt}]\nmax_line_length = 120\n"},
                ),
                "added lower section": (
                    {".editorconfig": "[*]\nmax_line_length = 100\n" + md},
                    {".editorconfig": "[*]\nmax_line_length = 100\n" + md + "[*.kt]\nmax_line_length = 80\n"},
                ),
            },
            False,
        )

    def test_the_default_counts_per_file_and_only_values_of_the_tool_count(self):
        """R1-02: another tool's value of the same width, or another file of the tool, must not hide a removal below the default (R4-02: wider)."""
        black = "[tool.black]\nline-length = 60\n"
        self.assertRaised(
            {
                "black value beside a removed ruff one": ({"pyproject.toml": self.PP % 60 + black}, {"pyproject.toml": "[tool.ruff]\n" + black}),
                "isort value beside a removed flake8 one": (
                    {"setup.cfg": "[flake8]\nmax-line-length = 60\n[isort]\nline_length = 60\n"},
                    {"setup.cfg": "[flake8]\nselect = E\n[isort]\nline_length = 60\n"},
                ),
                "removed from the nearer ruff.toml": (
                    {"ruff.toml": "line-length = 60\n", "scripts/ruff.toml": "line-length = 60\n"},
                    {"scripts/ruff.toml": '[lint]\nselect = ["E"]\n'},
                ),
                "a nearer ruff.toml without the setting": ({"ruff.toml": "line-length = 60\n"}, {"scripts/ruff.toml": '[lint]\nselect = ["E501"]\n'}),
            },
            True,
        )
        self.assertRaised(
            {
                "a nearer ruff.toml that extends": ({"ruff.toml": "line-length = 60\n"}, {"scripts/ruff.toml": 'extend = "../ruff.toml"\n'}),
            },
            False,
        )

    def test_a_kept_file_that_lost_its_setting_is_not_compared_with_other_files(self):
        """R1-03: a removal is stricter than the larger value in another config of the tool (ruff falls back to 88, prettier to 80)."""
        self.assertRaised(
            {
                "ruff.toml": ({"ruff.toml": "line-length = 100\n", "scripts/ruff.toml": "line-length = 120\n"}, {"ruff.toml": '[lint]\nselect = ["E"]\n'}),
                "pyproject.toml": ({"pyproject.toml": self.PP % 100, "tools/ruff.toml": "line-length = 120\n"}, {"pyproject.toml": "[tool.ruff]\n"}),
                "prettier": (
                    {"firebase/.prettierrc.json": '{ "printWidth": 100 }\n', "web/.prettierrc.json": '{ "printWidth": 120 }\n'},
                    {"firebase/.prettierrc.json": "{}\n"},
                ),
            },
            False,
        )

    def test_crlf_files_are_read_like_lf_files(self):
        """R1-04: a trailing carriage return hid every section header and the ruff and flake8 markers."""
        md = "[*.md]\r\nmax_line_length = off\r\n[*.kt]\r\nmax_line_length = %d\r\n"
        self.assertRaised(
            {
                "off section": ({".editorconfig": md % 100}, {".editorconfig": md % 300}),
                "removal below the ruff default": (
                    {"pyproject.toml": "[tool.ruff]\r\nline-length = 60\r\n"},
                    {"pyproject.toml": '[tool.ruff]\r\ntarget-version = "py311"\r\n'},
                ),
            },
            True,
        )
        self.assertRaised({"lowered": ({".editorconfig": md % 100}, {".editorconfig": md % 80})}, False)

    def test_values_that_are_not_a_plain_number_are_no_limit(self):
        """R1-05: valid spellings of a raise were read as their leading digits, and a value on the next line was skipped."""
        pj = '{ "printWidth": 100 }\n'
        yml = "style:\n  MaxLineLength:\n    maxLineLength: %s\n"
        self.assertRaised(
            {
                "TOML 1_60": ({"ruff.toml": "line-length = 100\n"}, {"ruff.toml": "line-length = 1_60\n"}),
                "TOML hex": ({"ruff.toml": "line-length = 100\n"}, {"ruff.toml": "line-length = 0xA0\n"}),
                "JS exponent": (
                    {"firebase/prettier.config.js": "export default { printWidth: 100 };\n"},
                    {"firebase/prettier.config.js": "export default { printWidth: 2e2 };\n"},
                ),
                "JS product": (
                    {"firebase/prettier.config.js": "export default { printWidth: 100 };\n"},
                    {"firebase/prettier.config.js": "export default { printWidth: 100 * 2 };\n"},
                ),
                "JSON next line": ({"firebase/.prettierrc.json": pj}, {"firebase/.prettierrc.json": '{\n  "printWidth":\n    300\n}\n'}),
                "YAML next line": ({"config/detekt/detekt.yml": yml % "100"}, {"config/detekt/detekt.yml": yml % "\n      300"}),
                "INI continuation": ({".flake8": "[flake8]\nmax-line-length = 100\n"}, {".flake8": "[flake8]\nmax-line-length =\n    300\n"}),
            },
            True,
        )
        self.assertRaised(
            {
                "digits then a delimiter": ({"firebase/.prettierrc.json": pj}, {"firebase/.prettierrc.json": '{ "printWidth": 90, "semi": true }\n'}),
                "JSON next line, lowered": ({"firebase/.prettierrc.json": pj}, {"firebase/.prettierrc.json": '{\n  "printWidth":\n    90\n}\n'}),
                "YAML parent key": ({"config/detekt/detekt.yml": yml % "100"}, {"config/detekt/detekt.yml": yml % "90"}),
                "INI continuation, lowered": ({".flake8": "[flake8]\nmax-line-length = 100\n"}, {".flake8": "[flake8]\nmax-line-length =\n    90\n"}),
            },
            False,
        )

    def test_symlinks_and_non_ascii_paths_are_read(self):
        """R1-06: a symlink is no limit (its target is not read), and a non-ASCII path is read like any other."""
        self.assertRaised(
            {
                ".editorconfig to a symlink": ({".editorconfig": "[*.kt]\nmax_line_length = 100\n"}, {".editorconfig": ("link", "config/editorconfig")}),
                "ruff.toml to a symlink": ({"ruff.toml": "line-length = 100\n"}, {"ruff.toml": ("link", "config/ruff-base.toml")}),
                "non-ASCII directory": (
                    {"\u00f8velser/.prettierrc.json": '{ "printWidth": 100 }\n'},
                    {"\u00f8velser/.prettierrc.json": '{ "printWidth": 300 }\n'},
                ),
                "non-ASCII .editorconfig": (
                    {"\u00f8/.editorconfig": "[*.kt]\nmax_line_length = 100\n"},
                    {"\u00f8/.editorconfig": "[*.kt]\nmax_line_length = 300\n"},
                ),
                "non-ASCII ruff.toml": ({"\u00f8/ruff.toml": "line-length = 100\n"}, {"\u00f8/ruff.toml": "line-length = 300\n"}),
                "non-ASCII detekt.yml": (
                    {"\u00f8/detekt.yml": "style:\n  MaxLineLength:\n    maxLineLength: 100\n"},
                    {"\u00f8/detekt.yml": "style:\n  MaxLineLength:\n    maxLineLength: 300\n"},
                ),
            },
            True,
        )
        self.assertRaised(
            {
                "non-ASCII directory, lowered": (
                    {"\u00f8velser/.prettierrc.json": '{ "printWidth": 100 }\n'},
                    {"\u00f8velser/.prettierrc.json": '{ "printWidth": 90 }\n'},
                ),
                "a symlink that stays": ({".editorconfig": ("link", "config/editorconfig")}, {".editorconfig": ("link", "config/other")}),
            },
            False,
        )

    def test_other_spellings_of_the_ruff_and_flake8_tables_are_read(self):
        """R2-01, R3-01: TOML and INI spell the same table in several ways, and all of them are read by ruff and flake8."""
        pp = "[tool.black]\nline-length = 60\n"
        base_py = {"pyproject.toml": pp + self.PP % 100}
        base_fl = {"setup.cfg": "[isort]\nline_length = 60\n[flake8]\nmax-line-length = 100\n"}
        self.assertRaised(
            {
                '[tool."ruff"]': (base_py, {"pyproject.toml": pp + '[tool."ruff"]\nline-length = 300\n'}),
                "[ tool.ruff ]": (base_py, {"pyproject.toml": pp + "[ tool.ruff ]\nline-length = 300\n"}),
                "[tool] ruff.line-length": (base_py, {"pyproject.toml": pp + "[tool]\nruff.line-length = 300\n"}),
                "root tool.ruff.line-length": (base_py, {"pyproject.toml": "tool.ruff.line-length = 300\n" + pp}),
                "[tool] ruff = {}": (base_py, {"pyproject.toml": pp + "[tool]\nruff = { line-length = 300 }\n"}),
                "comment after the header": (base_py, {"pyproject.toml": pp + "[tool.ruff]#c\nline-length = 300\n"}),
                "flake8 header, comment": (base_fl, {"setup.cfg": "[isort]\nline_length = 60\n[flake8];c\nmax-line-length = 300\n"}),
                "tox.ini header, comment": (
                    {"tox.ini": "[tox]\n[flake8]\nmax-line-length = 100\n"},
                    {"tox.ini": "[tox]\n[flake8]#c\nmax-line-length = 300\n"},
                ),
            },
            True,
        )
        self.assertRaised(
            {
                "ruff lowered, comment": (base_py, {"pyproject.toml": pp + "[tool.ruff]#c\nline-length = 90\n"}),
            },
            False,
        )

    def test_extend_only_exempts_ruff_from_the_default(self):
        """R2-04: flake8 has no `extend`, a `[flake8] extend = x` line is ignored and the default applies."""
        self.assertRaised(
            {
                "flake8": ({".flake8": "[flake8]\nmax-line-length = 60\n"}, {".flake8": "[flake8]\nextend = x\n"}),
            },
            True,
        )
        self.assertRaised(
            {
                "ruff": ({"ruff.toml": "line-length = 60\n"}, {"ruff.toml": 'extend = "base.toml"\n'}),
            },
            False,
        )

    def test_block_comments_after_a_value_are_not_part_of_it(self):
        """R2-05: `printWidth: 100 /* c */` was read as no limit, so a raise passed and an added comment failed."""
        js = "export default { printWidth: %s };\n"
        cfg = "firebase/prettier.config.js"
        self.assertRaised({"raise": ({cfg: js % "100 /* c */"}, {cfg: js % "300 /* c */"})}, True)
        self.assertRaised({"added comment": ({cfg: js % "100"}, {cfg: js % "100 /* note */"})}, False)

    def test_style_files_under_docs_handoff_node_modules_and_build_are_not_read(self):
        """R2-06"""
        lowered = {"ruff.toml": "line-length = 90\n"}
        self.assertRaised(
            {
                where: ({"ruff.toml": "line-length = 100\n"}, {**lowered, f"{where}/x/ruff.toml": "line-length = 300\n"})
                for where in ("docs", "handoff", "web/node_modules", "app/build")
            },
            False,
        )

    def test_cr_only_line_ends_are_read(self):
        """R2-07: a lone CR is a line end for flake8 and YAML, and a leading comment hid every value in such a file."""
        self.assertRaised(
            {
                "flake8": ({".flake8": "[flake8]\nmax-line-length = 100\n"}, {".flake8": "# c\r[flake8]\rmax-line-length = 300\r"}),
            },
            True,
        )
        self.assertRaised({"lowered": ({".flake8": "[flake8]\nmax-line-length = 100\n"}, {".flake8": "# c\r[flake8]\rmax-line-length = 90\r"})}, False)

    def test_a_file_that_is_not_parsed_fails_closed(self):
        """R3-01: every value in pyproject.toml, setup.cfg and tox.ini counts, whatever the spelling; another tool's raise there fails too."""
        black = "[tool.black]\nline-length = 60\n"
        base = {"pyproject.toml": black + self.PP % 100}
        for name, head in {
            "quoted root key": 'tool."ruff".line-length = 300\n' + black,
            "all quoted": '"tool"."ruff"."line-length" = 300\n' + black,
            "single quotes": "tool.'ruff'.line-length = 300\n" + black,
            "blanks": "tool . ruff . line-length = 300\n" + black,
            "root inline table": "tool = { ruff = { line-length = 300 } }\n" + black,
            "multi-line inline table": black + "[tool]\nruff = {\n  line-length = 300\n}\n",
            "BOM": "\ufeff[tool.ruff]\nline-length = 300\n" + black,
            "black raised": black.replace("60", "300") + self.PP % 100,
        }.items():
            self.assertRaised({name: (base, {"pyproject.toml": head})}, True)
        fl = "[isort]\nline_length = 60\n[flake8]%s\nmax-line-length = %d\n"
        self.assertRaised(
            {
                "[flake8]x": ({"setup.cfg": fl % ("", 100)}, {"setup.cfg": fl % ("x", 300)}),
                "[flake8] (style)": ({"setup.cfg": fl % ("", 100)}, {"setup.cfg": fl % (" (style)", 300)}),
                "[flake8] // c": ({"tox.ini": "[flake8]\nmax-line-length = 100\n"}, {"tox.ini": "[flake8] // c\nmax-line-length = 300\n"}),
            },
            True,
        )
        self.assertRaised({"lowered": (base, {"pyproject.toml": black + self.PP % 90})}, False)

    def test_the_default_is_counted_when_the_files_own_setting_goes(self):
        """R3-02: the `use` marker of ruff keys outside a `[tool.ruff]` table, and the owner of a value on the next line."""
        self.assertRaised(
            {
                "[tool] ruff keys": (
                    {"pyproject.toml": '[tool]\nruff.line-length = 60\nruff.lint.select = ["E501"]\n'},
                    {"pyproject.toml": '[tool]\nruff.lint.select = ["E501"]\n'},
                ),
                "root ruff keys": (
                    {"pyproject.toml": 'tool.ruff.line-length = 60\ntool.ruff.lint.select = ["E501"]\n'},
                    {"pyproject.toml": 'tool.ruff.lint.select = ["E501"]\n'},
                ),
                "BOM before the ruff table": (
                    {"pyproject.toml": "\ufeff[tool.ruff]\nline-length = 60\n"},
                    {"pyproject.toml": '\ufeff[tool.ruff]\ntarget-version = "py311"\n'},
                ),
                "text after the flake8 header": (
                    {"setup.cfg": "[flake8] (style)\nmax-line-length = 60\n"},
                    {"setup.cfg": "[flake8] (style)\nselect = E\n"},
                ),
                "isort value on the next line": (
                    {"setup.cfg": "[isort]\nline_length =\n    60\n[flake8]\nmax-line-length = 60\n"},
                    {"setup.cfg": "[isort]\nline_length =\n    60\n[flake8]\nselect = E\n"},
                ),
            },
            True,
        )
        self.assertRaised(
            {
                "setting kept": (
                    {"pyproject.toml": '[tool]\nruff.line-length = 60\nruff.lint.select = ["E501"]\n'},
                    {"pyproject.toml": '[tool]\nruff.line-length = 60\nruff.lint.select = ["E"]\n'},
                ),
            },
            False,
        )

    def test_a_multi_line_block_comment_is_not_part_of_a_value(self):
        """R3-03: prose such as `printWidth: 100 matches ktlint.` inside a comment read as no limit."""
        cfg = "firebase/prettier.config.js"
        doc = '/**\n * Prettier settings. printWidth: 100 matches ktlint.\n */\nexport default {\n  printWidth: %d,\n  files: "src/*",\n};\n'
        glob = '{\n  "overrides": [{ "files": "docs/*.md", "options": { "proseWrap": "always" } }],\n  "printWidth": %d\n}\n'
        after = "module.exports = {\n  /* keep in step\n     with ktlint */ printWidth: %d,\n};\n"
        rc, cjs = "firebase/.prettierrc.json", "web/prettier.config.cjs"
        self.assertRaised(
            {
                "raise under the comment": ({cfg: doc % 100}, {cfg: doc % 300}),
                "a glob before printWidth opens no comment": ({rc: glob % 100}, {rc: glob % 300}),
                "a value after the closing */": ({cjs: after % 100}, {cjs: after % 300}),
            },
            True,
        )
        self.assertRaised(
            {
                "comment added": ({cfg: "export default {\n  printWidth: 100,\n};\n"}, {cfg: doc % 100}),
                "lowered": ({cfg: doc % 100}, {cfg: doc % 90}),
                "lowered after a glob": ({rc: glob % 100}, {rc: glob % 90}),
                "lowered after the closing */": ({cjs: after % 100}, {cjs: after % 90}),
            },
            False,
        )

    def test_another_tools_wider_value_does_not_hide_a_raise_of_the_tools_own_limit(self):
        """R4-02: black and isort values count as ruff's and flake8's, so the tools' own values and the default get groups of their own."""
        bl = "[tool.black]\nline-length = %d\n"
        sel = '[tool.ruff]\nselect = ["E"]\n'
        fl = "[isort]\nline_length = 100\n[flake8]\n%s\n"
        self.assertRaised(
            {
                "first ruff setting": ({"pyproject.toml": bl % 120 + sel}, {"pyproject.toml": bl % 120 + sel + "line-length = 110\n"}),
                "first flake8 setting": ({"setup.cfg": fl % "select = E"}, {"setup.cfg": fl % "max-line-length = 100"}),
                "removal below the default": ({"pyproject.toml": bl % 100 + self.PP % 60}, {"pyproject.toml": bl % 100 + sel}),
                "a new key": ({"pyproject.toml": bl % 120 + self.PP % 100}, {"pyproject.toml": bl % 120 + self.PP % 100 + self.PYCODESTYLE % 110}),
                "moved to ruff.toml": ({"pyproject.toml": bl % 120 + self.PP % 100}, {"pyproject.toml": bl % 120, "ruff.toml": "line-length = 110\n"}),
                "moved, pyproject.toml deleted": ({"pyproject.toml": bl % 120 + self.PP % 100}, {"pyproject.toml": None, "ruff.toml": "line-length = 110\n"}),
                "flake8 value on a continuation line": (
                    {"setup.cfg": fl % "select = E"},
                    {"setup.cfg": fl % "max-line-length =\n    100"},
                ),
                "flake8 continuation value removed": (
                    {".flake8": "[flake8]\nmax-line-length =\n    60\n"},
                    {".flake8": "[flake8]\nselect = E\n"},
                ),
            },
            True,
        )
        self.assertRaised(
            {
                "black lowered": ({"pyproject.toml": bl % 120 + self.PP % 100}, {"pyproject.toml": bl % 90 + self.PP % 100}),
                "moved at the same width": ({"pyproject.toml": bl % 120 + self.PP % 100}, {"pyproject.toml": bl % 120, "ruff.toml": "line-length = 100\n"}),
                "the default written out": ({"pyproject.toml": bl % 120 + sel}, {"pyproject.toml": bl % 120 + sel + "line-length = 88\n"}),
                "flake8 continuation value lowered": (
                    {".flake8": "[flake8]\nmax-line-length =\n    100\n"},
                    {".flake8": "[flake8]\nmax-line-length =\n    90\n"},
                ),
            },
            False,
        )


class WeakerPresets(DiffCase):
    """#46: a lint preset swapped for a weaker one (strictTypeChecked, strict, recommendedTypeChecked, recommended, in that order)."""

    FLAT = "firebase/eslint.config.mjs"

    def flat(self, *presets):
        return "export default defineConfig({\n    extends: [" + ", ".join(presets) + "],\n});\n"

    def test_swapping_a_flat_config_preset_for_a_weaker_one_fails(self):
        order = ["strictTypeChecked", "strict", "recommendedTypeChecked", "recommended"]
        for i, strong in enumerate(order):
            for weak in order[i + 1 :]:
                with self.subTest(strong=strong, weak=weak):
                    self.base(self.FLAT, self.flat("eslint.configs.recommended", f"tseslint.configs.{strong}"))
                    self.change(self.FLAT, self.flat("eslint.configs.recommended", f"tseslint.configs.{weak}"))
                    self.assertFails("guard: weaker lint preset:")

    def test_removing_the_preset_fails(self):
        self.base(self.FLAT, self.flat("eslint.configs.recommended", "tseslint.configs.strictTypeChecked"))
        self.change(self.FLAT, self.flat("eslint.configs.recommended"))
        self.assertFails("guard: weaker lint preset:")

    def test_eslintrc_plugin_presets_count_too(self):
        self.base(".eslintrc.json", '{ "extends": ["plugin:@typescript-eslint/strict-type-checked"] }\n')
        self.change(".eslintrc.json", '{ "extends": ["plugin:@typescript-eslint/recommended"] }\n')
        self.assertFails("guard: weaker lint preset:")

    def test_stronger_equal_moved_and_unrelated_presets_pass(self):
        self.base(self.FLAT, self.flat("eslint.configs.recommended", "tseslint.configs.recommended"))
        self.change(self.FLAT, self.flat("eslint.configs.recommended", "tseslint.configs.strictTypeChecked"))
        self.assertPasses()
        self.change(self.FLAT, self.flat("tseslint.configs.strictTypeChecked", "eslint.configs.recommended"))  # reordered
        self.assertPasses()
        self.change(self.FLAT, self.flat("eslint.configs.recommended", "tseslint.configs.strictTypeChecked", "tseslint.configs.stylistic"))
        self.assertPasses()
        self.change(self.FLAT, self.flat("eslint.configs.recommended", "tseslint.configs.strictTypeChecked").replace("    extends", "        extends"))
        self.assertPasses()

    def test_a_weaker_preset_of_another_plugin_does_not_hide_behind_a_stronger_one(self):
        self.base(self.FLAT, self.flat("tseslint.configs.strictTypeChecked", "react.configs.strict"))
        self.change(self.FLAT, self.flat("tseslint.configs.strictTypeChecked", "react.configs.recommended"))
        self.assertFails("guard: weaker lint preset:")

    def test_the_same_names_outside_eslint_config_files_pass(self):
        self.base("app/src/main/kotlin/P.kt", "val p = tseslint.configs.strictTypeChecked\n")
        self.change("app/src/main/kotlin/P.kt", "val p = tseslint.configs.recommended\n")
        self.assertPasses()


class NarrowedLists(DiffCase):
    """#46: ruff select, tsconfig include and tsconfig exclude, compared with the base. Arrays may span lines."""

    def test_dropping_a_ruff_select_item_fails(self):
        for rel, text in [
            ("ruff.toml", '[lint]\nselect = ["E", "F", "W"]\n'),
            ("ruff.toml", '[lint]\nselect = [\n    "E",\n    "F",\n    "W",\n]\n'),
            ("ruff.toml", "[lint]\nselect = ['E', 'F', 'W']\n"),
            ("ruff.toml", 'lint.select = ["E", "F", "W"]\n'),
            ("ruff.toml", '[lint]\nextend-select = ["E", "F", "W"]\n'),
            ("pyproject.toml", '[tool.ruff.lint]\nselect = ["E", "F", "W"]\n'),
        ]:
            with self.subTest(file=rel, text=text):
                self.base(rel, text)
                self.change(rel, text.replace('"W"', '"E"').replace("'W'", "'E'").replace('    "W",\n', ""))
                self.assertFails("guard: narrowed ruff select:")

    def test_adding_reordering_or_widening_a_ruff_select_passes(self):
        text = '[lint]\nselect = ["E", "F", "W"]\n'
        self.base("ruff.toml", text)
        self.change("ruff.toml", '[lint]\nselect = ["E", "F", "W", "B"]\n')
        self.assertPasses()
        self.change("ruff.toml", '[lint]\nselect = ["W", "F", "E"]\n')
        self.assertPasses()
        self.change("ruff.toml", '[lint]\nselect = ["ALL"]\n')
        self.assertPasses()
        self.change("ruff.toml", '[lint]\nselect = [\n    "E",\n    "F",\n    "W",\n]\n')
        self.assertPasses()

    def test_widening_a_ruff_select_to_a_parent_prefix_passes(self):
        """R2-01: `E` covers E4, E7 and E9, `PL` covers PLR."""
        for old, new in [('["E4", "E7", "E9", "F"]', '["E", "F"]'), ('["E", "PLR"]', '["E", "PL"]')]:
            with self.subTest(old=old):
                self.base("ruff.toml", f"[lint]\nselect = {old}\n")
                self.change("ruff.toml", f"[lint]\nselect = {new}\n")
                self.assertPasses()

    def test_narrowing_a_ruff_select_to_a_longer_prefix_fails(self):
        self.base("ruff.toml", '[lint]\nselect = ["E", "F"]\n')
        self.change("ruff.toml", '[lint]\nselect = ["E4", "F"]\n')
        self.assertFails("guard: narrowed ruff select:")
        self.base("ruff.toml", '[lint]\nselect = ["PL", "F"]\n')
        self.change("ruff.toml", '[lint]\nselect = ["PLR", "F"]\n')
        self.assertFails("guard: narrowed ruff select:")

    def test_a_renamed_tsconfig_cannot_add_an_exclude_entry_unchecked(self):
        """R2-03: a rename is a delete plus an add."""
        self.base("firebase/tsconfig.json", '{ "exclude": ["node_modules"] }\n')
        self.repo.git("mv", "firebase/tsconfig.json", "firebase/tsconfig.app.json")
        self.change("firebase/tsconfig.app.json", '{ "exclude": ["node_modules", "test"] }\n')
        self.assertFails("guard: widened tsconfig exclude:")
        self.change("firebase/tsconfig.app.json", '{ "exclude": ["node_modules", "test"] } // justified: tests have their own project\n')
        self.assertPasses()
        self.base("firebase/tsconfig.app.json", '{ "exclude": ["node_modules", "test"] }\n')
        self.repo.git("mv", "firebase/tsconfig.app.json", "firebase/tsconfig.json")
        self.change("firebase/tsconfig.json", '{ "exclude": ["test", "node_modules"] }\n')
        self.assertPasses()

    def test_a_new_ruff_config_and_other_arrays_pass(self):
        self.base("notes.txt", "hello\n")
        self.change("ruff.toml", '[lint]\nselect = ["E"]\n')
        self.assertPasses()
        self.base("pyproject.toml", '[tool.other]\nitems = ["a", "b"]\n[tool.ruff.lint]\nselect = ["E"]\n')
        self.change("pyproject.toml", '[tool.other]\nitems = ["a"]\n[tool.ruff.lint]\nselect = ["E"]\n')
        self.assertPasses()

    def test_comments_do_not_hide_a_removed_preset_or_include_entry(self):
        """R1-04."""
        base = "export default defineConfig({\n    extends: [tseslint.configs.strictTypeChecked],\n});\n"
        for new in [
            "    extends: [tseslint.configs.recommended], // was tseslint.configs.strictTypeChecked\n",
            "    extends: [tseslint.configs.recommended], /* tseslint.configs.strictTypeChecked */\n",
        ]:
            with self.subTest(new=new):
                self.base("firebase/eslint.config.mjs", base)
                self.change("firebase/eslint.config.mjs", base.replace("    extends: [tseslint.configs.strictTypeChecked],\n", new))
                self.assertFails("guard: weaker lint preset:")
        for new in [
            '{ "include": ["src/**/*.ts" /* , "test/**/*.ts" */] }\n',
            '{\n  "include": [\n    "src/**/*.ts",\n    /*\n    "test/**/*.ts"\n    */\n  ]\n}\n',
        ]:
            with self.subTest(new=new):
                self.base("firebase/tsconfig.json", '{ "include": ["src/**/*.ts", "test/**/*.ts"] }\n')
                self.change("firebase/tsconfig.json", new)
                self.assertFails("guard: narrowed tsconfig include:")

    def test_comments_that_keep_every_item_pass(self):
        self.base("firebase/tsconfig.json", '{ "include": ["src/**/*.ts", "test/**/*.ts"] }\n')
        self.change("firebase/tsconfig.json", '{ "include": ["src/**/*.ts", /* tests */ "test/**/*.ts"] } // note\n')
        self.assertPasses()

    def test_renaming_or_moving_a_config_does_not_hide_a_dropped_item(self):
        """R1-03: a rename or a move shows as a deleted file plus a new one."""
        text = '[lint]\nselect = ["E", "F", "W"]\n'
        less = '[lint]\nselect = ["E", "F"]\n'
        self.base("ruff.toml", text)
        self.repo.git("mv", "ruff.toml", ".ruff.toml")
        self.change(".ruff.toml", less)
        self.assertFails("guard: narrowed ruff select:")
        self.repo.git("rm", "-q", "-f", ".ruff.toml")
        self.base("ruff.toml", text)
        self.repo.git("rm", "-q", "-f", "ruff.toml")
        self.change("pyproject.toml", '[tool.ruff.lint]\nselect = ["E", "F"]\n')
        self.assertFails("guard: narrowed ruff select:")
        self.base("firebase/tsconfig.json", '{ "include": ["src/**/*.ts", "test/**/*.ts"] }\n')
        self.repo.git("mv", "firebase/tsconfig.json", "firebase/tsconfig.app.json")
        self.change("firebase/tsconfig.app.json", '{ "include": ["src/**/*.ts"] }\n')
        self.assertFails("guard: narrowed tsconfig include:")

    def test_renaming_or_moving_a_config_that_keeps_every_item_passes(self):
        text = '[lint]\nselect = ["E", "F", "W"]\n'
        self.base("ruff.toml", text)
        self.repo.git("mv", "ruff.toml", ".ruff.toml")
        self.change(".ruff.toml", text + 'extend-select = ["B"]\n')
        self.assertPasses()
        self.repo.git("rm", "-q", "-f", ".ruff.toml")
        self.base("ruff.toml", text)
        self.repo.git("rm", "-q", "-f", "ruff.toml")
        self.change("pyproject.toml", '[tool.ruff.lint]\nselect = ["E", "F", "W", "B"]\n')
        self.assertPasses()

    def test_dropping_a_tsconfig_include_entry_fails(self):
        for rel, text in [
            ("firebase/tsconfig.json", '{ "include": ["src/**/*.ts", "test/**/*.ts"] }\n'),
            ("firebase/tsconfig.json", '{\n  "include": [\n    "src/**/*.ts",\n    "test/**/*.ts"\n  ]\n}\n'),
            ("tsconfig.app.json", '{ "include": ["src/**/*.ts", "test/**/*.ts"] }\n'),
        ]:
            with self.subTest(file=rel, text=text):
                self.base(rel, text)
                self.change(rel, text.replace('"test/**/*.ts"', '"src/other.ts"').replace(', "src/other.ts"', "").replace(',\n    "src/other.ts"', ""))
                self.assertFails("guard: narrowed tsconfig include:")

    def test_adding_an_include_entry_or_dropping_an_exclude_entry_passes(self):
        self.base("firebase/tsconfig.json", '{ "include": ["src/**/*.ts"], "exclude": ["node_modules", "dist"] }\n')
        self.change("firebase/tsconfig.json", '{ "include": ["src/**/*.ts", "test/**/*.ts"], "exclude": ["node_modules"] }\n')
        self.assertPasses()

    def test_adding_a_tsconfig_exclude_entry_needs_a_justification(self):
        self.base("firebase/tsconfig.json", '{ "exclude": ["node_modules"] }\n')
        self.change("firebase/tsconfig.json", '{ "exclude": ["node_modules", "test"] }\n')
        self.assertFails("guard: widened tsconfig exclude:")
        self.change("firebase/tsconfig.json", '{ "exclude": ["node_modules", "test"] } // justified: tests have their own project\n')
        self.assertPasses()
        self.change("firebase/tsconfig.json", '{ "exclude": ["node_modules", "dist"] } // justified: ok\n'.replace("ok", "-"))
        self.assertFails("guard: widened tsconfig exclude:")

    def test_a_multi_line_exclude_needs_the_justification_on_the_added_entry(self):
        nm = '"node_modules", // justified: dependencies are not ours'
        self.base("firebase/tsconfig.json", '{\n  "exclude": [\n    ' + nm + "\n  ]\n}\n")
        self.change("firebase/tsconfig.json", '{\n  "exclude": [\n    ' + nm + '\n    "dist" // justified: build output is generated\n  ]\n}\n')
        self.assertPasses()
        self.change("firebase/tsconfig.json", '{\n  "exclude": [\n    ' + nm + '\n    "dist" // justified: -\n  ]\n}\n')
        self.assertFails("guard: widened tsconfig exclude:")


class SkipLibCheck(GuardsCase):
    """#46: skipLibCheck hides errors in declaration files; it does not touch our own code, so a short justification is enough."""

    def test_skip_lib_check_true_needs_a_justification(self):
        for text in [
            '{ "compilerOptions": { "skipLibCheck": true } }',
            '{ "compilerOptions": { "skipLibCheck":true } }',
            '{ "compilerOptions": {\n "skipDefaultLibCheck": true,\n "skipLibCheck": true\n } }',
        ]:
            with self.subTest(text=text):
                self.repo.write("firebase/tsconfig.json", text + "\n")
                self.repo.commit()
                self.assertFails("guard: unjustified suppression:")
        self.repo.write("firebase/tsconfig.json", '{ "compilerOptions": {\n "skipLibCheck": true // justified: a vendored typing is broken\n } }\n')
        self.repo.commit()
        self.assertPasses()

    def test_skip_lib_check_false_and_other_files_pass(self):
        self.repo.write("firebase/tsconfig.json", '{ "compilerOptions": { "skipLibCheck": false } }\n')
        self.repo.write("firebase/notes.json", '{ "skipLibCheck": true }\n')
        self.repo.commit()
        self.assertPasses()


class Exclusions(GuardsCase):
    def test_prose_and_docs_may_mention_patterns(self):
        self.repo.write("docs/notes.md", 'Use @Ignore never; baseline.xml is forbidden; Suppress("x")\n')
        self.repo.write("handoff/h.md", "@Disabled\n")
        self.repo.commit()
        self.assertPasses()


class Detekt2MaxIssues(GuardsCase):
    """M1-203 (owner decision 7454621469 item 2 on #593): detekt 2 has no `build:` section and fails on any finding by default, so
    removing `maxIssues: 0` from config/detekt/detekt.yml passes only with the detekt 2 config in place and no new leniency."""

    CAT = "gradle/libs.versions.toml"
    CFG = "config/detekt/detekt.yml"
    GRADLE = "build.gradle.kts"
    CAT1 = (
        '[versions]\ndetekt = "1.23.8"\n\n[libraries]\n'
        'detekt-gradle-plugin = { group = "io.gitlab.arturbosch.detekt", name = "detekt-gradle-plugin", version.ref = "detekt" }\n\n'
        '[plugins]\ndetekt = { id = "io.gitlab.arturbosch.detekt", version.ref = "detekt" }\n'
    )
    CAT2 = (
        '[versions]\ndetekt = "2.0.0-alpha.7"\n\n[libraries]\n'
        'detekt-gradle-plugin = { group = "dev.detekt", name = "detekt-gradle-plugin", version.ref = "detekt" }\n\n'
        '[plugins]\ndetekt = { id = "dev.detekt", version.ref = "detekt" }\n'
    )
    CFG1 = "build:\n  maxIssues: 0\nconfig:\n  warningsAsErrors: true\nstyle:\n  MagicNumber:\n    active: true\n"
    CFG2 = "config:\n  warningsAsErrors: true\nstyle:\n  MagicNumber:\n    active: true\n"
    BLOCK = (
        'detekt {\n    buildUponDefaultConfig = true\n    allRules = false\n    config.setFrom("config/detekt/detekt.yml")\n'
        "    // No baseline: findings must be fixed, not recorded.\n}\n"
    )
    GRADLE1 = "import io.gitlab.arturbosch.detekt.Detekt\n\n" + BLOCK
    GRADLE2 = "import dev.detekt.gradle.Detekt\n\n" + BLOCK
    REMOVED = "guard: removed check setting: maxIssues: 0"
    ACCEPTED = "guard: note: maxIssues: 0 removed with the detekt 2 config"

    def setUp(self):
        super().setUp()
        for rel, text in ((self.CAT, self.CAT1), (self.CFG, self.CFG1), (self.GRADLE, self.GRADLE1), ("scripts/verify.sh", "step detekt gradle detekt\n")):
            self.repo.write(rel, text)
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def migrate(self, cat=None, cfg=None, gradle=None, extra=None):
        """The detekt 2 migration as one commit; extra maps more paths to their content."""
        files = {self.CAT: cat or self.CAT2, self.CFG: cfg or self.CFG2, self.GRADLE: gradle or self.GRADLE2}
        files.update(extra or {})
        for rel, text in files.items():
            self.repo.write(rel, text)
        self.repo.commit()

    def assertRefused(self, reason):
        rc, out = self.repo.guards()
        self.assertNotEqual(rc, 0, out)
        self.assertIn(self.REMOVED, out)
        self.assertIn("guard: note: maxIssues: 0 may go only with the detekt 2 config: " + reason, out)
        self.assertNotIn(self.ACCEPTED, out)

    def test_removal_with_the_detekt_2_config_passes(self):
        self.migrate()
        rc, out = self.repo.guards()
        self.assertEqual(rc, 0, out)
        self.assertIn(self.ACCEPTED, out)

    def test_inline_plugin_version_and_moved_or_stricter_settings_pass(self):
        cat = self.CAT2.replace('detekt = { id = "dev.detekt", version.ref = "detekt" }', '# detekt 2\ndetekt = { id = "dev.detekt", version = "2.0.0" }')
        block = self.BLOCK.replace("    allRules = false\n", "").replace("detekt {\n", "detekt {\n  allRules = false\n")
        block = block.replace("}\n", "    failOnSeverity = FailOnSeverity.Info\n}\n")
        self.migrate(cat=cat, gradle="import dev.detekt.gradle.Detekt\n" + block, extra={"app/src/main/kotlin/A.kt": "val m = Modifier.alignByBaseline()\n"})
        rc, out = self.repo.guards()
        self.assertEqual(rc, 0, out)
        self.assertIn(self.ACCEPTED, out)

    def test_removal_under_detekt_1_is_refused(self):
        self.migrate(cat=self.CAT1, gradle=self.GRADLE1)
        self.assertRefused("no dev.detekt 2.x plugin in gradle/libs.versions.toml (found none)")

    def test_a_plugin_that_is_not_dev_detekt_2_is_refused(self):
        for cat, found in (
            (self.CAT2.replace('"2.0.0-alpha.7"', '"1.23.8"'), "1.23.8"),
            (self.CAT2.replace('"2.0.0-alpha.7"', '"20.0.0"'), "20.0.0"),
            (self.CAT2.replace('"2.0.0-alpha.7"', '"3.0.0"'), "3.0.0"),
            ('[plugins]\n# detekt = { id = "dev.detekt", version = "2.0.0" }\n', "none"),
            ('[plugins]\ndetekt = { id = "io.gitlab.arturbosch.detekt", version = "1.23.8" }  # dev.detekt 2.0.0 later\n', "none"),
            ('[libraries]\ndetekt = { id = "dev.detekt", version = "2.0.0" }\n', "none"),
            ('[plugins]\ndetekt = { id = "dev.detekt", version.ref = "missing" }\n', "none"),
        ):
            with self.subTest(cat=cat):
                self.migrate(cat=cat)
                self.assertRefused(f"no dev.detekt 2.x plugin in gradle/libs.versions.toml (found {found})")

    def test_a_remaining_detekt_1_reference_is_refused(self):
        self.migrate(gradle=self.GRADLE1)
        self.assertRefused("detekt 1 still referenced in build.gradle.kts")
        self.migrate(cat=self.CAT2 + 'old = { module = "io.gitlab.arturbosch.detekt:detekt-api", version = "1.23.8" }\n')
        self.assertRefused("detekt 1 still referenced in gradle/libs.versions.toml")
        self.migrate(extra={"legacy/build.gradle": "apply plugin: 'io.gitlab.arturbosch.detekt'\n"})
        self.assertRefused("detekt 1 still referenced in legacy/build.gradle")

    def test_a_config_not_in_detekt_2_shape_is_refused(self):
        for cfg in ("build:\n  excludeCorrectable: true\n" + self.CFG2, self.CFG2 + "# maxIssues: 0 was here\n"):
            with self.subTest(cfg=cfg):
                self.migrate(cfg=cfg)
                self.assertRefused("config/detekt/detekt.yml at HEAD is not in detekt 2 shape")

    def test_new_leniency_with_the_removal_is_refused(self):
        def block(line):
            return self.GRADLE2.replace("}\n", "    " + line + "\n}\n")

        for extra, line in (
            ({"gradle": block("ignoreFailures.set(true)")}, "ignoreFailures.set(true)"),
            ({"gradle": block('baseline = file("config/detekt/baseline.xml")')}, 'baseline = file("config/detekt/baseline.xml")'),
            ({"gradle": block("allRules = false")}, "allRules = false"),
            ({"gradle": block("buildUponDefaultConfig = false")}, "buildUponDefaultConfig = false"),
            ({"gradle": block("failOnSeverity = FailOnSeverity.Never")}, "failOnSeverity = FailOnSeverity.Never"),
            ({"gradle": block("failOnSeverity.set(severity)")}, "failOnSeverity.set(severity)"),
            ({"gradle": block("disableDefaultRuleSets = true")}, "disableDefaultRuleSets = true"),
            ({"gradle": block('source.setFrom(fileTree(rootDir) { exclude("**/legacy/**") })')}, 'exclude("**/legacy/**")'),
            ({"extra": {"build-logic/src/main/kotlin/D.kt": 'fun f() { baseline.set(file("b.xml")) }\n'}}, "baseline.set"),
            ({"extra": {"gradle.properties": "detekt.ignoreFailures=true\n"}}, "detekt.ignoreFailures=true"),
            ({"cfg": self.CFG2.replace("    active: true\n", "    active: false  # justified: fixture keeps rule two quiet\n")}, "active: false"),
            ({"cfg": self.CFG2 + "complexity:\n  LongMethod:\n    threshold: 200\n"}, "threshold: 200"),
            ({"cfg": self.CFG2 + "complexity:\n  LongMethod:\n    allowedLines: 200\n"}, "allowedLines: 200"),
            ({"cfg": self.CFG2 + "  UnusedPrivateMember:\n    ignoreAnnotated: ['Preview']\n"}, "ignoreAnnotated"),
            ({"extra": {"config/detekt/detekt-baseline.xml": "<x/>\n"}}, "a baseline file: config/detekt/detekt-baseline.xml"),
            ({"extra": {"app/lint-Baseline.xml": "<x/>\n"}}, "a baseline file: app/lint-Baseline.xml"),
            # Self-review (verifier): other spellings of false, a redirected config or source, and per-rule YAML keys.
            ({"cfg": self.CFG2.replace("    active: true\n", "    active: False\n")}, "active: False"),
            ({"cfg": self.CFG2.replace("    active: true\n", "    active: 'false'\n")}, "active: 'false'"),
            ({"cfg": self.CFG2.replace("    active: true\n", "    active: no\n")}, "active: no"),
            ({"cfg": self.CFG2.replace("  warningsAsErrors: true\n", "  warningsAsErrors: off\n")}, "warningsAsErrors: off"),
            (
                {"gradle": self.GRADLE2.replace('config.setFrom("config/detekt/detekt.yml")', 'config.setFrom("lenient/detekt.yml")')},
                'config.setFrom("lenient/detekt.yml")',
            ),
            ({"gradle": block('source.setFrom(files("app/src/main/kotlin/Only.kt"))')}, 'source.setFrom(files("app/src/main/kotlin/Only.kt"))'),
            ({"gradle": block('setSource(files("Only.kt"))')}, 'setSource(files("Only.kt"))'),
            ({"cfg": self.CFG2 + "    severity: info\n"}, "severity: info"),
            ({"cfg": self.CFG2 + "    includes: ['**/nothing/**']\n"}, "includes: ['**/nothing/**']"),
            ({"cfg": self.CFG2 + "    ignoreHashCodeFunction: true\n"}, "ignoreHashCodeFunction: true"),
            ({"cfg": self.CFG2 + "    ignoreNumbers: ['-1', '0', '1', '2']\n"}, "ignoreNumbers:"),
            ({"cfg": self.CFG2 + "    allowedNames: '.*'\n"}, "allowedNames: '.*'"),
            ({"extra": {'config/detekt/we"ird.yml': "x: 1\n"}}, "a quoted path: "),
        ):
            with self.subTest(line=line):
                self.repo.git("reset", "-q", "--hard", "origin/main")
                self.migrate(**extra)
                self.assertRefused("new detekt leniency: ")
                rc, out = self.repo.guards()
                self.assertIn(line, out)

    def test_round_1_leniency_and_removed_strictness_are_refused(self):
        """PR 638 round 1: leniency outside the first scope (R1-01), removed strictness lines (R1-02), Groovy accessors (R1-03),
        config keys with no keyword (R1-04) and a line attributed to another file (R1-05)."""

        def block(line):
            return self.GRADLE2.replace("}\n", "    " + line + "\n}\n")

        for kw, line in (
            ({"extra": {"buildSrc/src/main/kotlin/D.kt": "tasks.withType<Detekt>().configureEach { ignoreFailures.set(true) }\n"}}, "ignoreFailures.set(true)"),
            (
                {"gradle": block('config.from("gradle/detekt-extra.yml")'), "extra": {"gradle/detekt-extra.yml": "x:\n  functionPattern: '.*'\n"}},
                'config.from("gradle/detekt-extra.yml")',
            ),
            (
                {
                    "gradle": block('config.from("config/detekt/fixtures/x.yml")'),
                    "extra": {"config/detekt/fixtures/x.yml": "x:\n  active: false  # justified: legacy code is noisy\n"},
                },
                "active: false",
            ),
            (
                {
                    "extra": {
                        "tools/settings.gradle.kts": 'rootProject.name = "tools"\n',
                        "tools/src/main/kotlin/P.kt": "fun f(t: Task) { (t as VerificationTask).isIgnoreFailures = true }\n",
                    }
                },
                "isIgnoreFailures = true",
            ),
            ({"extra": {"scripts/lint.sh": "./gradlew detekt -Pdetekt.ignoreFailures=true\n"}}, "detekt.ignoreFailures=true"),
            (
                {"gradle": self.GRADLE2.replace('    config.setFrom("config/detekt/detekt.yml")\n', "")},
                'removed detekt strictness: config.setFrom("config/detekt/detekt.yml")',
            ),
            ({"gradle": self.GRADLE2.replace("    buildUponDefaultConfig = true\n", "")}, "removed detekt strictness: buildUponDefaultConfig = true"),
            ({"cfg": "config:\n  warningsAsErrors: true\n"}, "removed detekt strictness: active: true"),
            ({"extra": {"legacy.gradle": "tasks.withType(dev.detekt.gradle.Detekt) { setIgnoreFailures(true) }\n"}}, "setIgnoreFailures(true)"),
            ({"extra": {"legacy.gradle": "tasks.withType(dev.detekt.gradle.Detekt) { getIgnoreFailures().set(true) }\n"}}, "getIgnoreFailures().set(true)"),
            ({"cfg": self.CFG2 + "naming:\n  FunctionNaming:\n    functionPattern: '.*'\n"}, "functionPattern: '.*'"),
            ({"cfg": self.CFG2 + "comments:\n  ForbiddenComment:\n    comments: []\n"}, "comments: []"),
            ({"cfg": self.CFG2 + "  MaxLineLength:\n    maxLineLength: 500\n", "gradle": self.GRADLE2 + "/*\nmaxLineLength: 500\n*/\n"}, "maxLineLength: 500"),
        ):
            with self.subTest(line=line):
                self.repo.git("reset", "-q", "--hard", "origin/main")
                self.migrate(**kw)
                rc, out = self.repo.guards()
                self.assertNotEqual(rc, 0, out)
                self.assertIn("guard: note: maxIssues: 0 may go only with the detekt 2 config: ", out)
                self.assertIn(line, out)
                self.assertNotIn(self.ACCEPTED, out)

    def test_a_realistic_migration_with_version_bumps_and_kept_lines_passes(self):
        """Version strings in the catalog and lines naming detekt 1 may go; moved lines within a file net out."""
        cat = self.CAT2 + 'compose = "0.5.0"\n'
        base_cat = self.CAT1 + 'compose = "0.4.28"\n'
        self.repo.write(self.CAT, base_cat)
        self.repo.commit()
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        gradle = self.GRADLE2.replace("    allRules = false\n", "")
        gradle = gradle.replace("detekt {\n", "detekt {\n    allRules = false\n")
        self.migrate(cat=cat, gradle=gradle)
        rc, out = self.repo.guards()
        self.assertEqual(rc, 0, out)
        self.assertIn(self.ACCEPTED, out)

    def refusedWith(self, *needles, **kw):
        self.repo.git("reset", "-q", "--hard", "origin/main")
        self.migrate(**kw)
        rc, out = self.repo.guards()
        self.assertNotEqual(rc, 0, out)
        self.assertIn("guard: note: maxIssues: 0 may go only with the detekt 2 config: ", out)
        self.assertNotIn(self.ACCEPTED, out)
        for needle in needles:
            self.assertIn(needle, out)

    def test_round_2_disabled_tasks_redirects_and_reindents_are_refused(self):
        """PR 638 round 2: a disabled or skipped detekt task (R2-02), a config redirect not on one line (R2-03), a YAML re-indent that
        moves `active: true` off its rule (R2-04). Build files allow only the known detekt 1 -> 2 edits now, so each is refused."""

        def block(*lines):
            return self.GRADLE2.replace("}\n", "".join("    " + line + "\n" for line in lines) + "}\n")

        lenient = {"gradle/lenient.yml": "naming:\n  FunctionNaming:\n    functionPattern: '.*'\n"}
        for kw, line in (
            (
                {"extra": {"build-logic/src/main/kotlin/D.kt": "fun f(p: Project) { p.tasks.withType<Detekt>().configureEach { enabled = false } }\n"}},
                "enabled = false",
            ),
            ({"gradle": self.GRADLE2 + 'tasks.withType<Detekt>().configureEach { enabled = System.getenv("CI") == null }\n'}, "enabled = System"),
            ({"gradle": self.GRADLE2 + 'tasks.withType<Detekt>().configureEach { onlyIf { System.getenv("CI") == null } }\n'}, "onlyIf"),
            ({"gradle": self.GRADLE2 + 'tasks.named("check") { setDependsOn(dependsOn.filterNot { it.toString().contains("etekt") }) }\n'}, "setDependsOn"),
            ({"extra": {"scripts/verify.sh": "step detekt gradle help\n"}}, "removed detekt strictness: step detekt gradle detekt"),
            ({"gradle": block('config.apply { setFrom("gradle/lenient.yml") }'), "extra": lenient}, 'config.apply { setFrom("gradle/lenient.yml") }'),
            ({"gradle": block('with(config) { from("gradle/lenient.yml") }'), "extra": lenient}, 'with(config) { from("gradle/lenient.yml") }'),
            ({"gradle": block("config", '.setFrom("gradle/lenient.yml")'), "extra": lenient}, '.setFrom("gradle/lenient.yml")'),
            ({"extra": lenient}, "functionPattern: '.*'"),
            ({"cfg": self.CFG2.replace("    active: true\n", "  active: true\n")}, "removed detekt strictness: active: true (at style>MagicNumber"),
            ({"cfg": self.CFG2 + "style2: &x\n  MagicNumber:\n    active: false\n"}, "style2: &x"),
        ):
            with self.subTest(line=line):
                self.refusedWith(line, **kw)

    # The real shapes M1-200 starts from (build.gradle.kts, build-logic, the catalog, the config; #639's plan), abridged.
    REAL_CAT = (
        '[versions]\ndetekt = "1.23.8"\ncomposeRulesDetekt = "0.4.28"\n\n[libraries]\n'
        'compose-rules-detekt = { module = "io.nlopez.compose.rules:detekt", version.ref = "composeRulesDetekt" }\n'
        'detekt-gradle-plugin = { group = "io.gitlab.arturbosch.detekt", name = "detekt-gradle-plugin", version.ref = "detekt" }\n\n'
        '[plugins]\ndetekt = { id = "io.gitlab.arturbosch.detekt", version.ref = "detekt" }\n'
    )
    REAL_GRADLE = """import io.gitlab.arturbosch.detekt.Detekt

detekt {
    buildUponDefaultConfig = true
    allRules = false
    config.setFrom("config/detekt/detekt.yml")
    // No baseline: findings must be fixed, not recorded. scripts/guards.sh enforces this.
}

tasks.withType<Detekt>().configureEach {
    jvmTarget = "17"
    reports {
        html.required.set(true)
        txt.required.set(false)
        sarif.required.set(false)
        md.required.set(false)
        xml.required.set(false)
    }
}

dependencies {
    detektPlugins(libs.compose.rules.detekt)
}

fun registerFixtureDetekt(dirName: String) =
    tasks.register<Detekt>("detektFixture$dirName") {
        config.setFrom("config/detekt/detekt.yml")
        ignoreFailures = !failOnFindings
        reports {
            xml.required.set(true)
            xml.outputLocation.set(layout.buildDirectory.file("reports/detekt-fixtures/$dirName.xml"))
        }
    }

val detektFixtureCases =
    mapOf(
        "violating" to
            listOf(
                "LongParameterList",
            ),
        "violating-typed" to
            listOf(
                "InjectDispatcher",
            ),
    )

val lintChecks =
    listOf(
        "NewApi",
    )
"""
    REAL_CONV = """internal fun Project.configureJvmModule() {
    pluginManager.apply("io.gitlab.arturbosch.detekt")
    extensions.configure<io.gitlab.arturbosch.detekt.extensions.DetektExtension> {
        buildUponDefaultConfig = true
        config.setFrom(isolated.rootProject.projectDirectory.file("config/detekt/detekt.yml"))
    }
    val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
    dependencies.add("detektPlugins", libs.findLibrary("compose-rules-detekt").get())
}

internal fun Project.configureAndroidModule(pluginId: String) {
    pluginManager.apply(pluginId)
    configureKotlinModule(extensions.getByType<KotlinAndroidProjectExtension>().compilerOptions)
}
"""
    # PR 638 round 3 (R2-01): the type-resolution wiring for :app and :core:data, copied from the JVM module function.
    ANDROID_WIRING = """    pluginManager.apply("dev.detekt")
    extensions.configure<dev.detekt.gradle.extensions.DetektExtension> {
        // Type-resolved tasks for the Android module too.
        buildUponDefaultConfig = true
        config.setFrom(isolated.rootProject.projectDirectory.file("config/detekt/detekt.yml"))
    }
    val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
    dependencies.add("detektPlugins", libs.findLibrary("compose-rules-detekt").get())
"""
    ANDROID_TEST = '    val androidTestDetekt = if (pluginManager.hasPlugin("com.android.application")) listOf("detektAndroidTest") else emptyList()\n'
    REAL_CHECKS = """fun Project.registerTallyChecks() {
    tasks.register("tallyChecks") {
        dependsOn(warnings, release, "checkTestSettings", apiLevel)
    }
    tasks.register("lintChecks") {
        dependsOn("lintDebug")
    }
}
"""
    REAL_CFG = """build:
  maxIssues: 0
config:
  warningsAsErrors: true
style:
  MagicNumber:
    excludes: ['**/test/**', '**/androidTest/**']  # justified: test literals are not magic numbers
  UnusedPrivateMember:
    ignoreAnnotated: ['Preview']
coroutines:
  InjectDispatcher:
    active: true
"""
    CHECKS_KT = "build-logic/src/main/kotlin/ModuleChecks.kt"
    REAL_META = """<component group="io.gitlab.arturbosch.detekt" name="detekt-api" version="1.23.8">
   <artifact name="detekt-api-1.23.8.jar">
   </artifact>
</component>
"""

    def real_base(self):
        self.repo.git("reset", "-q", "--hard", "origin/main")
        for rel, text in (
            (self.CAT, self.REAL_CAT),
            (self.GRADLE, self.REAL_GRADLE),
            ("build-logic/src/main/kotlin/Conventions.kt", self.REAL_CONV),
            ("build-logic/src/main/kotlin/ModuleChecks.kt", self.REAL_CHECKS),
            (self.CFG, self.REAL_CFG),
            ("gradle/verification-metadata.xml", self.REAL_META),
        ):
            self.repo.write(rel, text, raw=True)
        self.repo.git("add", "-A")
        self.repo.git("commit", "-q", "--allow-empty", "-m", "real base")
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def real_migration(self, change=None):
        """#639's plan: catalog bump, renamed import, plugin id and extension, report API (xml -> checkstyle, md -> markdown, txt gone),
        UnusedPrivateMember renamed (R3-01), the type-resolved wiring for the Android modules and in tallyChecks (R2-01), more expected
        rules in the fixture gate, build: dropped."""
        files = {
            self.CAT: self.REAL_CAT.replace('"1.23.8"', '"2.0.0-alpha.6"').replace('"0.4.28"', '"0.6.8"').replace("io.gitlab.arturbosch.detekt", "dev.detekt"),
            self.GRADLE: self.REAL_GRADLE.replace("import io.gitlab.arturbosch.detekt.Detekt", "import dev.detekt.gradle.Detekt")
            .replace("        txt.required.set(false)\n", "")
            .replace("md.required", "markdown.required")
            .replace("xml.", "checkstyle.")
            .replace('"LongParameterList",\n', '"MagicNumber",\n')  # escalation ruling 7456922705: typed rules move to violating-typed
            .replace('"InjectDispatcher",\n', '"InjectDispatcher",\n                "LongParameterList",\n                "UnusedPrivateFunction",\n'),
            "build-logic/src/main/kotlin/Conventions.kt": self.REAL_CONV.replace('apply("io.gitlab.arturbosch.detekt")', 'apply("dev.detekt")')
            .replace("io.gitlab.arturbosch.detekt.extensions.DetektExtension", "dev.detekt.gradle.extensions.DetektExtension")
            .replace("    pluginManager.apply(pluginId)\n", "    pluginManager.apply(pluginId)\n" + self.ANDROID_WIRING),
            "build-logic/src/main/kotlin/ModuleChecks.kt": self.REAL_CHECKS.replace(
                "apiLevel)", 'apiLevel, "detektMain", "detektTest", androidTestDetekt)'
            ).replace('    tasks.register("tallyChecks") {\n', self.ANDROID_TEST + '    tasks.register("tallyChecks") {\n'),
            self.CFG: self.REAL_CFG.replace("build:\n  maxIssues: 0\n", "").replace("  UnusedPrivateMember:\n", "  UnusedPrivateFunction:\n"),
            "gradle/verification-metadata.xml": self.REAL_META.replace("io.gitlab.arturbosch.detekt", "dev.detekt").replace("1.23.8", "2.0.0-alpha.6"),
            "config/detekt/fixtures/clean-typed/fixture/Preview.kt": "package fixture\n",
            "scripts/test_x.py": "def test_detekt_main():\n    pass\n",
        }
        for rel, (old, new) in (change or {}).items():
            self.assertIn(old, files[rel])
            files[rel] = files[rel].replace(old, new)
        for rel, text in files.items():
            self.repo.write(rel, text, raw=True)
        self.repo.commit()
        return self.repo.guards()

    def test_the_real_detekt_2_migration_passes(self):
        """PR 638 round 2 (R2-01): the migration M1-200 has to make passes."""
        self.real_base()
        rc, out = self.real_migration()
        self.assertEqual(rc, 0, out)
        self.assertIn(self.ACCEPTED, out)

    def test_the_real_migration_with_one_weaker_edit_is_refused(self):
        for rel, old, new, needle in (
            ("build-logic/src/main/kotlin/ModuleChecks.kt", ", apiLevel, ", ", ", "removed detekt strictness: dependsOn(warnings"),
            (self.GRADLE, '                "LongParameterList",\n', "", 'removed detekt strictness: "LongParameterList",'),
            (self.GRADLE, "        html.required.set(true)\n", "        html.required.set(false)\n", "html.required.set(false)"),
            (
                self.GRADLE,
                '    jvmTarget = "17"\n',
                '    jvmTarget = "17"\n    ignoreFailures = true  // justified: fixture keeps rule two quiet\n',
                "ignoreFailures = true",
            ),
            (
                self.CFG,
                "  UnusedPrivateFunction:\n",
                "  UnusedPrivateProperty:\n    ignoreAnnotated: ['Preview']\n  UnusedPrivateFunction:\n",
                "new detekt leniency: ignoreAnnotated: ['Preview'] (at style>UnusedPrivateProperty",
            ),
            # Round 3: R3-02 (a list element or dependsOn out of place) and R2-01 (wiring copies that are not wiring).
            (self.GRADLE, '        "NewApi",\n', '        "NewApi",\n        "MissingTranslation",\n', 'new detekt leniency: "MissingTranslation",'),
            (self.CHECKS_KT, '"checkTestSettings", apiLevel, ', '"checkTestSettings", ', "removed detekt strictness: dependsOn(warnings"),
            (
                self.CHECKS_KT,
                'apiLevel, "detektMain", "detektTest", androidTestDetekt)\n    }\n    tasks.register("lintChecks") {\n        dependsOn("lintDebug")',
                '"detektMain", "detektTest", androidTestDetekt)\n    }\n    tasks.register("lintChecks") {\n        dependsOn("lintDebug", apiLevel)',
                "removed detekt strictness: dependsOn(warnings",
            ),
            (
                "build-logic/src/main/kotlin/Conventions.kt",
                "        // Type-resolved tasks for the Android module too.\n",
                "        ignoreFailures = !failOnFindings\n",
                "new detekt leniency: ignoreFailures = !failOnFindings",
            ),
            (
                "build-logic/src/main/kotlin/Conventions.kt",
                ".get())\n    configureKotlinModule",
                ".get())\n    }\n    configureKotlinModule",
                "new detekt leniency: } (in build-logic",
            ),
            (
                "build-logic/src/main/kotlin/ModuleChecks.kt",
                'listOf("detektAndroidTest") else',
                'listOf("detektAndroidTest").also { tasks.clear() } else',
                "new detekt leniency: val androidTestDetekt",
            ),
            (self.CFG, "coroutines:\n  InjectDispatcher:\n    active: true\n", "", "removed detekt strictness: active: true (at coroutines>InjectDispatcher"),
        ):
            with self.subTest(needle=needle):
                self.real_base()
                rc, out = self.real_migration({rel: (old, new)})
                self.assertNotEqual(rc, 0, out)
                self.assertNotIn(self.ACCEPTED, out)
                self.assertIn(needle, out)

    def test_other_check_settings_stay_refused_under_detekt_2(self):
        self.migrate(cfg="style:\n  MagicNumber:\n    active: true\n")
        rc, out = self.repo.guards()
        self.assertNotEqual(rc, 0, out)
        self.assertIn("guard: removed check setting: warningsAsErrors: true", out)
        # PR 638 round 1 (R1-02): another removed strictness line also refuses the maxIssues exception.
        self.assertIn("may go only with the detekt 2 config: removed detekt strictness: warningsAsErrors: true", out)
        self.assertNotIn(self.ACCEPTED, out)
        self.repo.git("reset", "-q", "--hard", "origin/main")
        for rel, base, line in (
            ("config/other/detekt.yml", "build:\n  maxIssues: 0\n", "maxIssues: 0"),
            ("app/build.gradle.kts", "detekt { maxIssues = 0 }\n", "detekt { maxIssues = 0 }"),
            (self.CFG, self.CFG1.replace("  maxIssues: 0\n", "  maxIssues: 0  # strict\n"), "maxIssues: 0  # strict"),
        ):
            with self.subTest(rel=rel):
                self.repo.git("reset", "-q", "--hard", "origin/main")
                self.repo.write(rel, base)
                self.repo.commit()
                self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
                self.migrate(extra=None if rel == self.CFG else {rel: "\n"})
                rc, out = self.repo.guards()
                self.assertNotEqual(rc, 0, out)
                self.assertIn("guard: removed check setting: " + line, out)


if __name__ == "__main__":
    unittest.main()
