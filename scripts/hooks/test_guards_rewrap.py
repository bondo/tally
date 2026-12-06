"""Tests for the guards.sh removed-check-setting rule on a pure reformat (M1-204, owner decision 7460627820 item 4 on #640).

A formatter (ruff format) rewraps a string literal or a comment, joins a parenthesised literal onto one line or swaps the quote
style. The text of the check setting stays in the same file, so nothing was removed. The rule compares, per hunk of the diff,
the removed text with the added text after dropping the layout (whitespace, quotes, parentheses, commas); equal means a reformat.
A real removal, a rewrap that also drops the setting, a changed value and a setting moved to another file still fail.

Run: python3 -I -m unittest discover -s scripts/hooks
"""

import unittest

import test_guards_sh as base

REMOVED = "guard: removed check setting:"

# The two lines of PR 656 (ruff format on scripts/hooks/*.py) that the rule refused, verbatim: a literal joined out of its
# parentheses, and a literal whose quotes ruff swapped.
LONG = "# failOnNoDiscoveredTests stay in the modules for now: the guards script reads a check setting moved to another file as removed (M1-68).\\n"
JOINED_OLD = f'BUILD_GUARDS_526 = (\n    "{LONG}"\n)\n'
JOINED_NEW = f'BUILD_GUARDS_526 = "{LONG}"\n'
PROSE = "`.claude` settings, guard thresholds, branch protection, repository settings, network allowlists, licence acceptances, design and "
QUOTES_OLD = f"L = (\n    'Owner-only: permissions and '\n    '{PROSE}'\n    'product sign-off.'\n)\n"
QUOTES_NEW = f'L = (\n    "Owner-only: permissions and "\n    "{PROSE}"\n    "product sign-off."\n)\n'


class Case(base.DiffCase):
    def rewrite(self, rel, old, new, needle=None):
        self.base(rel, "x = 1\n" + old)
        self.change(rel, "x = 1\n" + new)
        if needle:
            self.assertFails(needle)
        else:
            self.assertPasses()


class PureReformatPasses(Case):
    TEST = "scripts/hooks/test_x.py"  # a gate test: its mentions count as settings (task 1b)

    def test_the_pr_656_literal_joined_out_of_its_parentheses_passes(self):
        self.rewrite(self.TEST, JOINED_OLD, JOINED_NEW)

    def test_the_pr_656_literal_with_swapped_quotes_passes(self):
        self.rewrite(self.TEST, QUOTES_OLD, QUOTES_NEW)

    def test_a_reindented_line_passes(self):
        for old, new in (
            ("        useJUnitPlatform()\n", "    useJUnitPlatform()\n"),
            ("failOnNoDiscoveredTests = true\n", "\tfailOnNoDiscoveredTests = true\n"),
        ):
            with self.subTest(old=old):
                self.rewrite("app/build.gradle.kts", old, new)

    def test_a_call_rewrapped_over_lines_passes(self):
        old = 'run("x", failOnNoDiscoveredTests=True, useJUnitPlatform=True, maxIssues=0)\n'
        new = 'run(\n    "x",\n    failOnNoDiscoveredTests=True,\n    useJUnitPlatform=True,\n    maxIssues=0,\n)\n'
        self.rewrite(self.TEST, old, new)
        one = "coverage = dict(fail_under=80, show_missing=True)\n"
        self.rewrite("scripts/tool.py", one, "coverage = dict(\n    fail_under=80,\n    show_missing=True,\n)\n")


class RealChangesStillFail(Case):
    TEST = "scripts/hooks/test_x.py"

    def test_a_real_removal_still_fails(self):
        for rel, line in (
            (self.TEST, f"msg = '{LONG}'\n"),
            ("app/build.gradle.kts", "    failOnNoDiscoveredTests = true\n"),
            ("scripts/tool.py", "fail_under = 80\n"),
            ("agents/roles.yaml", "threshold: 80\n"),
        ):
            with self.subTest(rel=rel, line=line):
                self.base(rel, "x = 1\n" + line)
                self.change(rel, "x = 1\n")
                self.assertFails(REMOVED)

    def test_a_rewrap_that_also_drops_the_setting_fails(self):
        self.rewrite(self.TEST, JOINED_OLD, f'BUILD_GUARDS_526 = "{LONG.replace("failOnNoDiscoveredTests ", "")}"\n', REMOVED)
        self.rewrite(
            "app/build.gradle.kts",
            "        useJUnitPlatform()\n        failOnNoDiscoveredTests = true\n",
            "    useJUnitPlatform()\n",
            REMOVED,
        )

    def test_a_changed_value_fails_even_when_reformatted(self):
        self.rewrite("scripts/tool.py", "coverage = dict(fail_under=80)\n", "coverage = dict(\n    fail_under=70,\n)\n", REMOVED)

    def test_a_digit_split_by_layout_fails(self):
        # Layout only counts between a literal's own characters: `8 0` and `80` are different numbers.
        self.rewrite("scripts/tool.py", "fail_under = 80\n", "fail_under = 8 0\n", REMOVED)
        self.rewrite("scripts/tool2.py", "fail_under = 80\n", "fail_under = 8(0)\n", REMOVED)

    def test_the_setting_commented_out_fails(self):
        self.rewrite("agents/roles.yaml", "threshold: 80\n", "# threshold: 80\n", REMOVED)

    def test_the_setting_moved_to_another_file_keeps_its_behaviour(self):
        # Not a reformat: the removed text is in another file's hunk, as before (guards-sh "moved" notes apply only to build-logic).
        self.base("scripts/a.py", "x = 1\nfail_under = 80\n")
        self.repo.write("scripts/a.py", "x = 1\n")
        self.repo.write("scripts/b.py", "fail_under = 80\n")
        self.repo.commit()
        self.assertFails(REMOVED)

    def test_a_reformat_in_one_hunk_does_not_excuse_a_removal_in_another(self):
        filler = "".join(f"value_{i} = compute_something_long({i})\n" for i in range(10))
        old = JOINED_OLD + filler + "fail_under = 80\n"
        new = JOINED_NEW + filler
        self.rewrite(self.TEST, old, new, REMOVED)


if __name__ == "__main__":
    unittest.main()
