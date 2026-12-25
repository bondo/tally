"""ORCHESTRATION §2.0 kind 3 (M2-219.1.2): reads a deleted Kotlin test strictly, for exempt_kinds.py, so that no test of kept code leaves with
unused code. Every test function must mention a top-level name of the deleted code file the test is named after, directly or through a helper of
its own class or file. A test that declares such a name itself, a base class, an annotation or a member it does not know: all refused (Refused),
and an approver may then apply the rule by hand. Not checked: that a test which mentions the deleted code tests nothing else beside it, and that
a library has no symbol of the same name."""

from __future__ import annotations

import re
from collections import Counter
from collections.abc import Collection, Sequence
from typing import NamedTuple

TEST_ANNOTATIONS = ("Test", "ParameterizedTest", "RepeatedTest", "TestFactory", "TestTemplate", "Property")
# Annotations that make no test and change no other file's tests. Not here: Module, InstallIn, TestInstallIn, Nested.
WORDS = re.compile(r"\w+").findall
OTHER_ANNOTATIONS = WORDS(
    "After AfterAll AfterClass AfterEach Before BeforeAll BeforeClass BeforeEach BindValue Composable Config Disabled FixMethodOrder GraphicsMode "
    "HiltAndroidTest Ignore Inject JvmField JvmStatic LargeTest MediumTest OptIn Parameters Preview Rule RunWith SmallTest Suppress Synchronized "
    "TempDir UninstallModules Volatile"
)
RUNNERS = ("AndroidJUnit4", "RobolectricTestRunner", "ParameterizedRobolectricTestRunner", "Parameterized")  # they run annotated tests only
MODIFIERS = WORDS("private internal public protected override open final abstract sealed data value inline suspend const lateinit companion inner")
DECLARATIONS = ("fun", "val", "var", "class", "object", "interface")
STARTERS = {*MODIFIERS, *DECLARATIONS, "@", "init", "constructor", "enum", "annotation", "operator", "typealias"}  # what a member can begin with
# The lambdas that give a helper's name no other meaning: they have no receiver, or one of a test library. `apply`, `with` and `run` are not here.
WRAPPERS = WORDS(
    "runTest runBlocking lazy setContent runOnIdle runOnUiThread waitUntil assertThrows assertFailsWith runCatching forEach forEachIndexed map let also "
    "repeat use launch async"
)
CLOSERS = {"(": ")", "[": "]", "{": "}", "${": "}"}


class Refused(Exception):
    """The test cannot be read as a test of the deleted code."""


class Member(NamedTuple):
    start: int  # its first annotation or modifier
    end: int
    keyword: int
    name: int  # the token of its name, 0 for a companion object without one
    body: int  # the token of its block body's "{", 0 for none
    annotations: list[str]
    private: bool


class Source:
    def __init__(self, tokens: Sequence[str]) -> None:
        """`tokens`: the code of kotlin_tokens, with its spaces and line breaks."""
        self.code: list[str] = []
        self.line_start: set[int] = set()
        self.labels: set[int] = set()  # the "@" of return@forEach
        previous = "\n"
        for token in tokens:
            if token == "\n":
                self.line_start.add(len(self.code))
            elif token != " ":
                if token == "@" and self.is_name(previous):
                    self.labels.add(len(self.code))
                self.code.append(token)
            previous = token
        self.end = len(self.code)
        self.code += ["", "", ""]  # so that looking past either end finds nothing
        self.pair: dict[int, int] = {}
        self.parent: list[int] = []  # the bracket each token is in, -1 for none
        stack: list[int] = []
        for i, token in enumerate(self.code[: self.end]):
            if token in CLOSERS.values():
                if not stack or CLOSERS[self.code[stack[-1]]] != token:
                    raise Refused("has brackets that do not match")
                opener = stack.pop()
                self.pair[opener], self.pair[i] = i, opener
            self.parent.append(stack[-1] if stack else -1)
            if token in CLOSERS:
                stack.append(i)
        if stack:
            raise Refused("has brackets that do not match")

    @staticmethod
    def is_name(token: str) -> bool:
        return bool(re.fullmatch(r"\w+|`.*`", token))

    def name(self, i: int) -> str:
        return self.code[i].strip("`")

    def names_in(self, start: int, end: int) -> list[int]:
        return [i for i in range(start, end) if self.is_name(self.code[i])]

    def declared(self, i: int) -> list[int]:
        """The tokens that the keyword at `i` gives a name to."""
        code = self.code
        if code[i] in ("class", "object", "interface"):
            return [i + 1] if code[i - 1] != ":" and self.is_name(code[i + 1]) else []
        if code[i] == "fun" and code[i + 1] == "(":  # an anonymous function: its parameters
            return self.names_in(i + 2, self.pair[i + 1])
        if code[i] == "fun":
            return next(([j - 1] for j in range(i + 2, self.end) if code[j] == "(" and self.is_name(code[j - 1])), [])
        if code[i + 1] == "(":  # val (a, b), for (a in all)
            return self.names_in(i + 2, self.pair[i + 1])
        last, angle = 0, 0
        for j in range(i + 1, self.end):
            if not angle and (code[j] in ("(", ":", "=", "{", ")", ";", "by", "in") or j in self.line_start and j > i + 1):
                break
            if last and code[j] == "get" and code[j - 1] != ".":  # val Int.twice get() = 2
                break
            angle += (code[j] == "<") - (code[j] == ">" and code[j - 1] != "-")
            if not angle and self.is_name(code[j]):
                last = j
        return [last] if last else []

    def declarations(self, start: int) -> set[int]:
        """Every token from `start` on that declares a name; where it cannot be told, more rather than fewer."""
        code, found = self.code, set[int]()
        for i in range(start, self.end):
            if code[i] in DECLARATIONS:
                found.update(self.declared(i))
            elif code[i] == "for" and code[i + 1] == "(":
                stop = next((j for j in range(i, self.pair[i + 1]) if code[j] == "in"), i)
                found.update(self.names_in(i + 2, stop))
            elif self.is_name(code[i]) and code[i + 1] == ":" and code[i + 2] != ":" and code[i - 1] != ":":  # a parameter or a typed name
                found.add(i)
            elif code[i] == "-" and code[i + 1] == ">":  # a lambda's parameters stand between its "{" and the "->"
                seen: list[int] = []
                for j in range(i - 1, start, -1):
                    if code[j] == "{":
                        found.update(seen)
                        break
                    if self.is_name(code[j]):
                        seen.append(j)
                    elif code[j] not in (",", "(", ")", ":", "<", ">", ".", "?", "*"):
                        break
        return found

    def annotation(self, i: int) -> tuple[str, int]:
        """(the simple name of the annotation at `i`, the token after it)."""
        code, j = self.code, i + 1
        if code[j + 1] == ":" and code[j + 2] != ":":  # @get:Rule
            j += 2
        while code[j + 1] == ".":
            j += 2
        if not self.is_name(code[j]):
            raise Refused("has an annotation the script cannot read")
        return code[j], self.pair[j + 1] + 1 if code[j + 1] == "(" and j + 1 not in self.line_start else j + 1

    def members(self, i: int, end: int) -> list[Member]:
        """The declarations of the file (`i` to `end`) or of a class body; Refused for anything else."""
        code, out = self.code, []
        while i < end:
            start, annotations, private = i, [], False
            if code[i] == ";":
                i += 1
                continue
            while code[i] == "@":
                name, i = self.annotation(i)
                annotations.append(name)
            while code[i] in MODIFIERS:
                private, i = private or code[i] == "private", i + 1
            if i >= end or code[i] not in DECLARATIONS or code[i] == "fun" and code[i + 1] == "interface":
                raise Refused(f"has a member the script cannot read at: {' '.join(code[start : start + 6])}")
            declared = self.declared(i)
            keyword, body, equals, j = i, 0, False, i + 1
            while j < end and not (code[j] == ";" or j in self.line_start and code[j] in STARTERS):
                if j in self.line_start and code[j] == "context":
                    raise Refused("has a context receiver the script cannot read")
                equals = equals or code[j] == "="
                if code[j] == "{" and not body and (code[keyword] in ("class", "object", "interface") or code[keyword] == "fun" and not equals):
                    body, j = j, self.pair[j] + 1  # it ends here, so what follows must be a member of its own
                    break
                j = self.pair[j] + 1 if code[j] in CLOSERS else j + 1
            out.append(Member(start, j, keyword, declared[0] if declared else 0, body, annotations, private))
            i = j
        return out

    def has_supertype(self, m: Member) -> bool:
        i = m.keyword + 1
        while i < (m.body or m.end):
            if self.code[i] == ":":
                return True
            i = self.pair[i] + 1 if self.code[i] in CLOSERS else i + 1
        return False

    def unqualified(self, i: int) -> bool:
        """The name at `i` is not a member of something else: no `x.name` and no `Kept::name`."""
        code = self.code
        if code[i - 1] == ".":
            return code[i - 2] == "this"
        if code[i - 2 : i] == [":", ":"]:
            return code[i - 3] == "this" or not (self.is_name(code[i - 3]) or code[i - 3] in (")", ">", "?", "]"))
        return True

    def plain(self, brace: int) -> bool:
        """The "{" opens a block or a lambda in which a helper's name keeps its meaning."""
        code, j = self.code, brace - 1
        if code[j] == ")":
            return code[self.pair[j] - 1] in {"if", "for", "while", "when", "catch", *WRAPPERS}
        if code[j - 1 : j + 1] == ["-", ">"]:  # a branch of a `when`
            return True
        if code[j] == ">":  # assertFailsWith<Failure> {
            depth = 0
            while j > 0:
                depth += (code[j] == ">") - (code[j] == "<")
                j -= 1
                if not depth:
                    break
        return code[j] in {"else", "try", "finally", "do", "when", *WRAPPERS}


def test_names(path: str, tokens: Sequence[str], deleted: Collection[str], package: str) -> set[str]:
    """Proves that every test of the deleted test file mentions one of `deleted`, the top-level names of the deleted code of `package`; returns
    the names by which another file could use the test file."""
    src = Source(tokens)
    code, i, imports = src.code, 0, []
    while code[i] in ("package", "import"):
        first, i = code[i], i + 2
        parts = [code[i - 1]]
        while code[i] == ".":
            parts, i = [*parts, code[i + 1]], i + 2
        if code[i] == "as":
            raise Refused(f"has an import alias: {code[i + 1]}")
        if first == "import":
            imports.append(parts[-1])
            if parts[-1] in deleted and ".".join(parts[:-1]) != package:
                raise Refused(f"imports {parts[-1]} from another package than the deleted code's")
    top = src.members(i, src.end)
    declarations = src.declarations(i)
    if own := sorted({src.name(j) for j in declarations} & set(deleted)):
        raise Refused(f"declares a deleted name itself: {own[0]}")

    tests: list[tuple[Member, list[Member]]] = []  # each with the other members it can call by name
    annotated = 0
    for m in top:
        if code[m.keyword] in ("class", "object") and not m.private and src.has_supertype(m):
            raise Refused("has a base class or interface, which can bring tests that are not in the file")
        if code[m.keyword] != "class" or not m.body:
            continue
        inner = src.members(m.body + 1, src.pair[m.body])
        own_tests = [x for x in inner if code[x.keyword] == "fun" and set(x.annotations) & set(TEST_ANNOTATIONS)]
        if not own_tests:
            continue
        for companion in [x for x in inner if code[x.keyword] == "object" and x.body and code[x.keyword - 1] == "companion"]:
            inner = [*inner, *src.members(companion.body + 1, src.pair[companion.body])]
        annotated += sum(a in TEST_ANNOTATIONS for x in own_tests for a in x.annotations)
        tests += [(x, [*top, *(y for y in inner if y not in own_tests)]) for x in own_tests]

    for j in (j for j in range(i, src.end) if code[j] == "@" and j not in src.labels):
        name, after = src.annotation(j)
        if name not in TEST_ANNOTATIONS and name not in OTHER_ANNOTATIONS:
            raise Refused(f"has an annotation the script cannot judge: @{name}")
        args = code[j + 3 : after - 1]
        if name == "RunWith" and not (args[1:] == [":", ":", "class"] and args[0] in RUNNERS):
            raise Refused("has a runner the script does not know, which may run unannotated functions")
        annotated -= name in TEST_ANNOTATIONS
    if annotated:
        raise Refused("has a test annotation on no function of a test class")
    if not tests:
        raise Refused("has no test the script can read")

    count = Counter([src.name(j) for j in declarations] + imports)  # a helper's name must mean one thing in the whole file

    def mentions(m: Member, helpers: Collection[str]) -> bool:
        for j in range(m.start, m.end):
            if not src.is_name(code[j]):
                continue
            if code[j - 1] in ("(", ",") and code[j + 1] == "=" and code[j + 2] != "=":  # a named argument
                continue
            if src.name(j) in deleted:
                return True
            if src.name(j) not in helpers or not src.unqualified(j):
                continue
            brace = src.parent[j]
            while brace > m.start and (brace == m.body or code[brace] != "{" or src.plain(brace)):
                brace = src.parent[brace]
            if brace <= m.start:
                return True
        return False

    for test, members in tests:
        helpers = {src.name(x.name): x for x in members if x.name and code[x.keyword] in ("fun", "val", "var") and count[src.name(x.name)] == 1}
        used: set[str] = set()
        while more := {name for name, x in helpers.items() if name not in used and mentions(x, used)}:
            used |= more
        if not mentions(test, used):
            raise Refused(f"has a test the script cannot read as one of the deleted code: not every test mentions it ({src.name(test.name)})")

    public = [m for m in top if m.name and not m.private]
    stem = path.rsplit("/", 1)[-1].rsplit(".", 1)[0]
    return {stem, *(src.name(m.name) for m in public), *([f"{stem}Kt"] if any(code[m.keyword] in ("fun", "val", "var") for m in top) else [])}
