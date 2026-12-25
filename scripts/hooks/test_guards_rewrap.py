"""Tests for the guards.sh removed-check-setting rule on a pure reformat (M1-205, owner decision 7460627820 item 4 on #640).

A formatter (ruff format) rewraps a string literal or a comment, joins a parenthesised literal onto one line or swaps the quote
style. The text of the check setting stays in the same file, so nothing was removed. The exemption applies to a .py file only: the
whole old file and the whole new file are compared by Python tokens, after dropping only what a formatter changes: indentation
and blank lines, the quote style, a line break inside brackets, the trailing comma of an exploded call, and the parentheses around
a lone string literal. Equal means a reformat. Anything that changes what the code or the comment says still fails: a setting
joined onto a comment line, put in quotes, made a tuple or an assert tuple, a call dropped, a real removal, a changed value, a
setting moved to another file.

Run: python3 -I -m unittest discover -s scripts/hooks
"""

import os
import shutil
import unittest

import test_guards_sh as base

HERE = os.path.dirname(os.path.abspath(__file__))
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
    # Typed wrappers over the untyped DiffCase helpers, so the calls below need no ignore of their own.
    def base(self, rel: str, text: str) -> None:
        super().base(rel, text)  # type: ignore[no-untyped-call]  # justified: test_guards_sh is not typed yet

    def change(self, rel: str, text: str) -> None:
        super().change(rel, text)  # type: ignore[no-untyped-call]  # justified: test_guards_sh is not typed yet

    def assertFails(self, needle: str, *args: str, **env: str) -> None:
        super().assertFails(needle, *args, **env)  # type: ignore[no-untyped-call]  # justified: test_guards_sh is not typed yet

    def assertPasses(self, *args: str, **env: str) -> None:
        super().assertPasses(*args, **env)  # type: ignore[no-untyped-call]  # justified: test_guards_sh is not typed yet

    def setUp(self) -> None:
        super().setUp()  # type: ignore[no-untyped-call]  # justified: test_guards_sh is not typed yet
        # guards.sh runs the reformat helper from the repo it checks; the fixture repo has only guards.sh
        os.makedirs(os.path.join(self.repo.dir, "scripts", "hooks"), exist_ok=True)
        shutil.copy(os.path.join(HERE, "guards_reformat.py"), os.path.join(self.repo.dir, "scripts", "hooks"))
        self.repo.commit()

    def rewrite(self, rel: str, old: str, new: str, needle: str | None = None) -> None:
        self.base(rel, "x = 1\n" + old)
        self.change(rel, "x = 1\n" + new)
        if needle:
            self.assertFails(needle)
        else:
            self.assertPasses()


class PureReformatPasses(Case):
    TEST = "scripts/hooks/test_x.py"  # a gate test: its mentions count as settings (task 1b)

    def test_the_pr_656_literal_joined_out_of_its_parentheses_passes(self) -> None:
        self.rewrite(self.TEST, JOINED_OLD, JOINED_NEW)

    def test_the_pr_656_literal_with_swapped_quotes_passes(self) -> None:
        self.rewrite(self.TEST, QUOTES_OLD, QUOTES_NEW)

    def test_a_reindented_line_passes(self) -> None:
        for old, new in (
            ("        useJUnitPlatform()\n", "    useJUnitPlatform()\n"),
            ("failOnNoDiscoveredTests = true\n", "\tfailOnNoDiscoveredTests = true\n"),
        ):
            with self.subTest(old=old):
                self.rewrite("app/build.gradle.kts", old, new)

    def test_a_call_rewrapped_over_lines_passes(self) -> None:
        old = 'run("x", failOnNoDiscoveredTests=True, useJUnitPlatform=True, maxIssues=0)\n'
        new = 'run(\n    "x",\n    failOnNoDiscoveredTests=True,\n    useJUnitPlatform=True,\n    maxIssues=0,\n)\n'
        self.rewrite(self.TEST, old, new)
        one = "coverage = dict(fail_under=80, show_missing=True)\n"
        self.rewrite("scripts/tool.py", one, "coverage = dict(\n    fail_under=80,\n    show_missing=True,\n)\n")


class RealChangesStillFail(Case):
    TEST = "scripts/hooks/test_x.py"

    def test_a_real_removal_still_fails(self) -> None:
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

    def test_a_rewrap_that_also_drops_the_setting_fails(self) -> None:
        self.rewrite(self.TEST, JOINED_OLD, f'BUILD_GUARDS_526 = "{LONG.replace("failOnNoDiscoveredTests ", "")}"\n', REMOVED)
        self.rewrite(
            "app/build.gradle.kts",
            "        useJUnitPlatform()\n        failOnNoDiscoveredTests = true\n",
            "    useJUnitPlatform()\n",
            REMOVED,
        )

    def test_a_changed_value_fails_even_when_reformatted(self) -> None:
        self.rewrite("scripts/tool.py", "coverage = dict(fail_under=80)\n", "coverage = dict(\n    fail_under=70,\n)\n", REMOVED)

    def test_a_digit_split_by_layout_fails(self) -> None:
        # Layout only counts between a literal's own characters: `8 0` and `80` are different numbers.
        self.rewrite("scripts/tool.py", "fail_under = 80\n", "fail_under = 8 0\n", REMOVED)
        self.rewrite("scripts/tool2.py", "fail_under = 80\n", "fail_under = 8(0)\n", REMOVED)

    def test_the_setting_commented_out_fails(self) -> None:
        self.rewrite("agents/roles.yaml", "threshold: 80\n", "# threshold: 80\n", REMOVED)

    def test_the_setting_moved_to_another_file_keeps_its_behaviour(self) -> None:
        # Not a reformat: the removed text is in another file's hunk, as before (guards-sh "moved" notes apply only to build-logic).
        self.base("scripts/a.py", "x = 1\nfail_under = 80\n")
        self.repo.write("scripts/a.py", "x = 1\n")
        self.repo.write("scripts/b.py", "fail_under = 80\n")
        self.repo.commit()
        self.assertFails(REMOVED)

    def test_a_reformat_in_one_hunk_does_not_excuse_a_removal_in_another(self) -> None:
        filler = "".join(f"value_{i} = compute_something_long({i})\n" for i in range(10))
        old = JOINED_OLD + filler + "fail_under = 80\n"
        new = JOINED_NEW + filler
        self.rewrite(self.TEST, old, new, REMOVED)


class DisablingEditsStillFail(Case):
    """Round 1 of PR 661 (R1-01): each of these keeps the same characters up to layout and still disables the setting."""

    TEST = "scripts/hooks/test_x.py"

    def test_a_setting_joined_onto_a_comment_line_fails(self) -> None:
        for rel, old, new in (
            ("app/build.gradle.kts", "    // JUnit 5\n    failOnNoDiscoveredTests = true\n", "    // JUnit 5 failOnNoDiscoveredTests = true\n"),
            ("scripts/tool.py", "# the coverage gate\nfail_under = 80\n", "# the coverage gate fail_under = 80\n"),
            ("agents/roles.yaml", "# limits\nthreshold: 80\n", "# limits threshold: 80\n"),
            ("scripts/tool2.py", "fail_under = 80\n# why\n", "fail_under = 80 # why\n"),
        ):
            with self.subTest(rel=rel, new=new):
                self.rewrite(rel, old, new, REMOVED)

    def test_a_setting_put_in_quotes_fails(self) -> None:
        self.rewrite("scripts/tool.py", "fail_under = 80\n", '"fail_under = 80"\n', REMOVED)
        self.rewrite("scripts/tool2.py", "fail_under = 80\n", "'fail_under = 80'\n", REMOVED)

    def test_a_setting_made_an_assert_tuple_fails(self) -> None:
        self.rewrite(self.TEST, 'assert fail_under == 80, "gate"\n', 'assert (fail_under == 80, "gate")\n', REMOVED)
        self.rewrite("scripts/hooks/test_y.py", 'assert fail_under == 80, "gate"\n', 'assert (\n    fail_under == 80, "gate"\n)\n', REMOVED)

    def test_a_value_made_a_tuple_fails(self) -> None:
        self.rewrite("scripts/tool.py", "fail_under = 80\n", "fail_under = 80,\n", REMOVED)
        self.rewrite("scripts/tool2.py", "fail_under = (80)\n", "fail_under = (\n    80,\n)\n", REMOVED)

    def test_a_dropped_call_fails(self) -> None:
        self.rewrite("app/build.gradle.kts", "cfg.useJUnitPlatform()\n", "cfg.useJUnitPlatform\n", REMOVED)
        self.rewrite(self.TEST, 'run("failOnNoDiscoveredTests")\n', 'run "failOnNoDiscoveredTests"\n', REMOVED)
        self.rewrite("scripts/tool.py", 'run("fail_under")\n', 'run\n"fail_under"\n', REMOVED)


class RoundTwoBypassesStillFail(Case):
    """Round 2 of PR 661 (R2-01): each case disables the setting and the base guard refuses it. The exemption is ruff format on
    Python files only, compared by token, so a string cannot swallow code, a keyword is no call, and YAML and shell keep the base."""

    TEST = "scripts/hooks/test_x.py"

    def test_a_quote_inside_a_string_cannot_move_a_string_boundary(self) -> None:
        self.rewrite("scripts/tool.py", 'x = ""; fail_under = 80; y = ""\n', "x = '\";fail_under=80;y=\"'\n", REMOVED)
        old = 'cov = dict(name="", fail_under=80, other="")\n'
        self.rewrite("scripts/tool2.py", old, "cov = dict(name='\",fail_under=80,other=\"')\n", REMOVED)

    def test_the_comma_of_a_tuple_after_a_keyword_stays(self) -> None:
        self.rewrite(self.TEST, "assert(fail_under == 80)\n", "assert (\n    fail_under == 80,\n)\n", REMOVED)
        self.rewrite("scripts/tool.py", "return(cov >= fail_under)\n", "return (\n    cov >= fail_under,\n)\n", REMOVED)

    def test_blanks_in_yaml_and_shell_carry_meaning(self) -> None:
        for rel, old, new in (
            ("agents/roles.yaml", "  - threshold: 80\n", "  -threshold: 80\n"),
            ("agents/roles2.yaml", "  - threshold: 80\n", "  - threshold:80\n"),
            ("agents/roles3.yaml", "threshold: 80 # gate\n", "threshold: 80# gate\n"),
            ("scripts/cov.sh", 'if [ "$cov" -lt "$fail_under" ]; then exit 1; fi\n', 'if ["$cov" -lt "$fail_under" ]; then exit 1; fi\n'),
        ):
            with self.subTest(rel=rel, new=new):
                self.rewrite(rel, old, new, REMOVED)

    def test_only_python_files_get_the_exemption(self) -> None:
        # The same wrap that passes in a .py file (a literal joined out of its parentheses) is refused elsewhere.
        for rel in ("app/build.gradle.kts", "scripts/gate.sh", "agents/roles.yaml", "agents/notes.md"):
            with self.subTest(rel=rel):
                self.rewrite(rel, 'S = (\n    "failOnNoDiscoveredTests"\n)\n', 'S = "failOnNoDiscoveredTests"\n', REMOVED)

    def test_a_subscript_comma_stays(self) -> None:
        self.rewrite("scripts/tool.py", "x = cov[fail_under]\n", "x = cov[\n    fail_under,\n]\n", REMOVED)


class RoundThreeBypassesStillFail(Case):
    """Round 3 of PR 661 (R3-01, R3-02): the compare reads the whole file, so text inside a multi-line string is a string, and a
    comma that makes a tuple stays after a soft keyword, in an f-string field and after a closing brace."""

    TEST = "scripts/hooks/test_x.py"
    YAML = 'CFG = """\ncoverage:\n  - threshold: 80\n  fail_under: 80\n  threshold: 80 # gate\n"""\n'

    def test_blanks_in_yaml_inside_a_python_string_carry_meaning(self) -> None:
        for rel, old, new in (
            (self.TEST, "  - threshold: 80\n", "  -threshold: 80\n"),
            (self.TEST, "  fail_under: 80\n", "  fail_under:80\n"),
            (self.TEST, "  threshold: 80 # gate\n", "  threshold: 80# gate\n"),
            ("scripts/tool.py", "  - threshold: 80\n", "  -threshold: 80\n"),
        ):
            with self.subTest(rel=rel, new=new):
                self.rewrite(rel, self.YAML, self.YAML.replace(old, new), REMOVED)

    def test_the_subject_of_a_match_made_a_tuple_fails(self) -> None:
        old = "match (fail_under):\n    case 80:\n        ok()\n"
        self.rewrite("scripts/tool.py", old, "match (\n    fail_under,\n):\n    case 80:\n        ok()\n", REMOVED)

    def test_a_comma_in_an_fstring_field_stays(self) -> None:
        self.rewrite(self.TEST, 'assert out == f"{fail_under}"\n', 'assert out == f"{\n    fail_under,\n}"\n', REMOVED)

    def test_an_index_after_a_closing_brace_keeps_its_comma(self) -> None:
        self.rewrite("scripts/tool.py", 'fail_under = {"ci": 80}[mode]\n', 'fail_under = {"ci": 80}[\n    mode,\n]\n', REMOVED)

    def test_a_rewrap_in_a_file_whose_block_structure_changed_fails(self) -> None:
        old = "if ready:\n    run()\ncfg = dict(fail_under=80, a=1)\n"
        new = "if ready:\n    run()\n    cfg = dict(\n        fail_under=80,\n        a=1,\n    )\n"
        self.rewrite("scripts/tool.py", old, new, REMOVED)


class RoundFourBypassesStillFail(Case):
    """Round 4 of PR 661 (R4-01, escalation ruling 7463774088): an f-string compares as written, and a `[` after any string is a
    subscript. Each case disables the setting, the base refuses it, and ruff format never writes it."""

    TEST = "scripts/hooks/test_x.py"

    def test_a_self_documenting_field_keeps_its_blanks(self) -> None:
        self.rewrite(self.TEST, 'self.assertNotIn(f"{fail_under=}", out)\n', 'self.assertNotIn(f"{fail_under = }", out)\n', REMOVED)
        self.rewrite("scripts/tool.py", 'msg = f"{threshold=}"\n', 'msg = f"{threshold= }"\n', REMOVED)
        self.rewrite("scripts/tool2.py", 'msg = f"{fail_under=}"\n', 'msg = f"{fail_under=\n}"\n', REMOVED)

    def test_a_nested_format_spec_field_keeps_its_comma(self) -> None:
        self.rewrite("scripts/tool.py", 'x = f"{fail_under:{w}}"\n', 'x = f"{fail_under:{\n    w,\n}}"\n', REMOVED)

    def test_an_index_after_an_fstring_keeps_its_comma(self) -> None:
        self.rewrite("scripts/tool.py", 'x = f"{a}"[fail_under]\n', 'x = f"{a}"[\n    fail_under,\n]\n', REMOVED)

    def test_an_fstring_with_swapped_quotes_passes(self) -> None:
        self.rewrite("scripts/tool.py", "msg = f'{fail_under}'\n", 'msg = f"{fail_under}"\n')


class RoundFiveBypassesStillFail(Case):
    """Round 5 of PR 661 (R5-01): a `[` after a soft keyword used as a name (`match`, `case`, `_`, `type`) is a subscript, so the
    comma ruff format never adds to an index stays. Each case disables the setting and the base refuses it."""

    def test_an_index_after_a_soft_keyword_name_keeps_its_comma(self) -> None:
        self.rewrite("scripts/tool.py", "limit = match[fail_under]\n", "limit = match[\n    fail_under,\n]\n", REMOVED)
        self.rewrite("scripts/hooks/test_x.py", 'self.assertEqual(case["fail_under"], 80)\n', 'self.assertEqual(case[\n    "fail_under",\n], 80)\n', REMOVED)
        self.rewrite("scripts/tool2.py", "threshold = _[key]\n", "threshold = _[\n    key,\n]\n", REMOVED)
        self.rewrite("scripts/tool3.py", "limit = type[fail_under]\n", "limit = type[\n    fail_under,\n]\n", REMOVED)


class WholeFileReformatPasses(Case):
    def test_two_separate_rewraps_in_one_file_pass(self) -> None:
        mid = "".join(f"value_{i} = compute_something({i})\n" for i in range(8))
        old = "cfg = dict(fail_under=80, a=1)\n" + mid + "gate = dict(threshold=90, b=2)\n"
        new = "cfg = dict(\n    fail_under=80,\n    a=1,\n)\n" + mid + "gate = dict(\n    threshold=90,\n    b=2,\n)\n"
        self.rewrite("scripts/tool.py", old, new)

    def test_adjacent_literals_joined_into_one_pass(self) -> None:
        # ruff format joins implicitly concatenated literals that fit on one line (the test_guards_mentions.py lines of PR 656)
        old = "MSG = (\n    'owner authorizes it there: failOnNoDiscoveredTests '\n    'and never passes it on.'\n)\n"
        self.rewrite("scripts/hooks/test_x.py", old, "MSG = 'owner authorizes it there: failOnNoDiscoveredTests and never passes it on.'\n")

    def test_adjacent_literals_joined_with_other_text_fail(self) -> None:
        old = "MSG = (\n    'a failOnNoDiscoveredTests '\n    'b'\n)\n"
        self.rewrite("scripts/hooks/test_x.py", old, "MSG = 'a failOnNoDiscoveredTests  b'\n", REMOVED)
        self.rewrite("scripts/hooks/test_y.py", old, "MSG = 'a failOnNoDiscoveredTests ', 'b'\n", REMOVED)

    def test_a_rewrap_beside_a_real_removal_in_the_same_file_fails(self) -> None:
        mid = "".join(f"value_{i} = compute_something({i})\n" for i in range(8))
        old = "cfg = dict(fail_under=80, a=1)\n" + mid + "gate = dict(threshold=90, b=2)\n"
        new = "cfg = dict(\n    fail_under=80,\n    a=1,\n)\n" + mid
        self.rewrite("scripts/tool.py", old, new, REMOVED)


class FormatterLayoutStillPasses(Case):
    TEST = "scripts/hooks/test_x.py"

    def test_a_call_exploded_with_a_trailing_comma_and_joined_back_passes(self) -> None:
        one = "cfg = dict(fail_under=80, show_missing=True)\n"
        many = "cfg = dict(\n    fail_under=80,\n    show_missing=True,\n)\n"
        self.rewrite("scripts/tool.py", one, many)
        self.rewrite("scripts/tool2.py", many, one)

    def test_a_list_exploded_with_a_trailing_comma_passes(self) -> None:
        self.rewrite("scripts/tool.py", "gates = [fail_under, max_issues]\n", "gates = [\n    fail_under,\n    max_issues,\n]\n")

    def test_a_comment_line_kept_on_its_own_line_passes(self) -> None:
        old = "# the coverage gate\nconfig = dict(fail_under=80, x=1)\n"
        new = "# the coverage gate\nconfig = dict(\n    fail_under=80,\n    x=1,\n)\n"
        self.rewrite("scripts/tool.py", old, new)


if __name__ == "__main__":
    unittest.main()
