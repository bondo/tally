"""Tests for the guards.sh removed-check-setting rule on a line whose only change is added type annotations (M6-05.1.2.2.2).

mypy --strict makes a step annotate `def run_fixture(self, test_source, threshold, task=":fakes:pitest"):`. The rule keys a removed line
by its whole text, so the annotated line looked like a removed `threshold`. A hunk of a .py file whose old and new tokens are equal
once the parameter annotations (`: type` after a parameter name of a `def`) and the return annotation (`-> type`) are dropped, and
once the trailing comma ruff format adds to an exploded parameter list is dropped, only annotated the code: nothing was removed.
Anything else in the hunk (a changed value, a dropped keyword or parameter, a deleted line, a comment, a string) keeps the line rules.

Run: python3 -I -m unittest discover -s scripts/hooks
"""

import unittest

import test_guards_rewrap as rw

REMOVED = rw.REMOVED
RUN_FIXTURE = '    def run_fixture(self, test_source, threshold, task=":fakes:pitest"):\n'
ANNOTATED = '    def run_fixture(self, test_source: str, threshold: int, task: str = ":fakes:pitest") -> None:\n'
EXPLODED = (
    "    def run_fixture(\n        self,\n        test_source: str,\n        threshold: int,\n"
    '        task: str = ":fakes:pitest",\n    ) -> tuple[int, str]:\n'
)


class Case(rw.Case):
    TEST = "scripts/test_pit_task.py"

    def rewrite(self, rel: str, old: str, new: str, needle: str | None = None) -> None:
        super().rewrite(rel, old, new, needle)  # type: ignore[no-untyped-call]  # justified: test_guards_rewrap is not typed yet

    def annotate(self, old: str, new: str, needle: str | None = None, rel: str | None = None) -> None:
        self.rewrite(rel or self.TEST, "class T:\n" + old + "        pass\n", "class T:\n" + new + "        pass\n", needle)


class AnnotationOnlyPasses(Case):
    def test_the_run_fixture_line_of_m6_05_1_2_2_passes(self) -> None:
        self.annotate(RUN_FIXTURE, ANNOTATED)

    def test_the_same_line_exploded_over_lines_by_ruff_format_passes(self) -> None:
        self.annotate(RUN_FIXTURE, EXPLODED)

    def test_a_parameter_only_and_a_return_only_annotation_pass(self) -> None:
        self.annotate("def run(self, threshold, error=None):\n", "def run(self, threshold: int, error=None):\n")
        self.annotate("def check(threshold=5):\n", "def check(threshold=5) -> None:\n")

    def test_a_default_after_an_annotation_passes(self) -> None:
        self.rewrite("scripts/tool.py", "def run(threshold=5, error=None):\n    pass\n", "def run(threshold: int = 5, error: str | None = None):\n    pass\n")

    def test_star_parameters_keyword_only_and_positional_only_pass(self) -> None:
        old = "def run(a, /, *args, threshold, **kw):\n    pass\n"
        new = "def run(a: int, /, *args: str, threshold: int, **kw: object) -> None:\n    pass\n"
        self.rewrite("scripts/tool.py", old, new)

    def test_nested_brackets_in_an_annotation_pass(self) -> None:
        old = "def run(fatal, error=None):\n    pass\n"
        new = "def run(fatal: dict[str, list[int]], error: Callable[[int], str] | None = None) -> tuple[int, ...]:\n    pass\n"
        self.rewrite("scripts/tool.py", old, new)

    def test_an_async_def_and_a_removed_annotation_pass(self) -> None:
        self.rewrite("scripts/tool.py", "async def run(threshold):\n    pass\n", "async def run(threshold: int) -> None:\n    pass\n")
        self.rewrite("scripts/tool2.py", "def run(threshold: int) -> None:\n    pass\n", "def run(threshold):\n    pass\n")

    def test_a_lambda_default_beside_an_annotation_passes(self) -> None:
        old = "def run(x, gate=lambda a, b: a >= 80):\n    pass\n"
        self.rewrite("scripts/tool.py", old, "def run(x: int, gate=lambda a, b: a >= 80) -> None:\n    pass\n")

    def test_an_annotation_on_a_line_of_an_already_exploded_signature_passes(self) -> None:
        old = "def run(\n    self,\n    threshold,\n    task=None,\n):\n    pass\n"
        new = "def run(\n    self,\n    threshold: int,\n    task: str | None = None,\n) -> None:\n    pass\n"
        self.rewrite("scripts/tool.py", old, new)


class OtherChangesStillFail(Case):
    def test_a_changed_default_value_fails(self) -> None:
        self.rewrite("scripts/tool.py", "def run(threshold=5):\n    pass\n", "def run(threshold: int = 3):\n    pass\n", REMOVED)
        self.annotate('    def run(self, threshold=5, task=":x"):\n', '    def run(self, threshold: int = 3, task: str = ":x"):\n', REMOVED)

    def test_a_dropped_keyword_or_parameter_fails(self) -> None:
        self.rewrite("scripts/tool.py", "def run(x, threshold=5):\n    pass\n", "def run(x: int):\n    pass\n", REMOVED)
        self.rewrite("scripts/tool2.py", "def run(x, threshold):\n    pass\n", "def run(x: int) -> None:\n    pass\n", REMOVED)

    def test_a_renamed_parameter_fails(self) -> None:
        self.rewrite("scripts/tool.py", "def run(threshold):\n    pass\n", "def run(limit: int):\n    pass\n", REMOVED)

    def test_a_deleted_line_fails(self) -> None:
        self.rewrite("scripts/tool.py", "def run(threshold):\n    pass\nfail_under = 80\n", "def run(threshold: int):\n    pass\n", REMOVED)
        self.rewrite("scripts/tool2.py", "def run(threshold):\n    pass\n", "pass\n", REMOVED)

    def test_an_annotation_in_the_same_hunk_as_a_removal_fails(self) -> None:
        old = "def run(threshold):\n    fail_under = 80\n"
        self.rewrite("scripts/tool.py", old, "def run(threshold: int):\n    pass\n", REMOVED)

    def test_the_setting_inside_the_annotation_does_not_hide_a_change(self) -> None:
        # The annotation is dropped from both sides, but what follows it is compared.
        self.rewrite("scripts/tool.py", "def run(threshold=5):\n    pass\n", "def run(threshold: int, other=5):\n    pass\n", REMOVED)

    def test_a_default_dropped_while_annotating_fails(self) -> None:
        self.rewrite("scripts/tool.py", "def run(threshold=5):\n    pass\n", "def run(threshold: int):\n    pass\n", REMOVED)

    def test_a_colon_that_is_no_parameter_annotation_fails(self) -> None:
        # A dict entry, a slice and a lambda parameter are not def annotations: adding `: x` there changes the code.
        self.rewrite("scripts/tool.py", "cfg = dict(threshold=5)\n", "cfg = {threshold: 5}\n", REMOVED)
        self.rewrite("scripts/tool2.py", "x = lambda threshold=5: 1\n", "x = lambda: 1\n", REMOVED)
        self.rewrite("scripts/tool3.py", "limit = rows[threshold]\n", "limit = rows[:threshold]\n", REMOVED)

    def test_a_comment_or_string_change_on_the_line_fails(self) -> None:
        self.rewrite("scripts/tool.py", "def run(threshold):  # the gate\n    pass\n", "def run(threshold: int):  # a gate\n    pass\n", REMOVED)
        self.rewrite("scripts/tool2.py", 'def run(threshold, name="a"):\n    pass\n', 'def run(threshold: int, name: str = "b"):\n    pass\n', REMOVED)

    def test_annotations_in_a_docstring_beside_the_def_do_not_pass_a_changed_docstring(self) -> None:
        old = 'def run(threshold):\n    """\n    threshold: the gate\n    """\n'
        new = 'def run(threshold: int):\n    """\n    the gate\n    """\n'
        self.rewrite("scripts/tool.py", old, new, REMOVED)

    def test_a_changed_lambda_default_body_fails(self) -> None:
        # R1-01 of PR 1096: the comma between a lambda's parameters in a default is no parameter separator of the def.
        for old, new in (
            ("def run(x, gate=lambda pct, threshold: pct >= 80):\n", "def run(x, gate=lambda pct, threshold: True):\n"),
            ("def run(x, gate=lambda a, *threshold: a >= 80):\n", "def run(x, gate=lambda a, *threshold: True):\n"),
            ("def run(x, gate=lambda threshold, b=lambda c, d: 1: a >= 80):\n", "def run(x, gate=lambda threshold, b=lambda c, d: 1: True):\n"),
            ("def run(x, gate=lambda a, threshold: a >= 80, y=1):\n", "def run(x, gate=lambda a, threshold: True, y=1):\n"),
        ):
            with self.subTest(new=new):
                self.rewrite("scripts/tool.py", old + "    pass\n", new + "    pass\n", REMOVED)

    def test_a_changed_or_dropped_comment_inside_an_annotation_span_fails(self) -> None:
        # R1-02 of PR 1096: a comment is never an annotation; the last parameter of an exploded signature has no trailing comma here.
        old = "def run(\n    x,\n    threshold: int  # threshold 80: the gate\n):\n    pass\n"
        for new in (
            "def run(\n    x,\n    threshold: int  # threshold 80: a gate\n):\n    pass\n",
            "def run(\n    x,\n    threshold: int\n):\n    pass\n",
        ):
            with self.subTest(new=new):
                self.rewrite("scripts/tool.py", old, new, REMOVED)

    def test_only_python_files_get_the_exemption(self) -> None:
        for rel in ("scripts/gate.sh", "agents/notes.md", "app/build.gradle.kts"):
            with self.subTest(rel=rel):
                self.rewrite(rel, "def run(threshold):\n", "def run(threshold: int):\n", REMOVED)

    def test_a_trailing_comma_that_makes_a_tuple_outside_a_def_fails(self) -> None:
        self.rewrite("scripts/tool.py", "x = (threshold)\n", "x = (\n    threshold,\n)\n", REMOVED)


if __name__ == "__main__":
    unittest.main()
