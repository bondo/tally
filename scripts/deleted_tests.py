"""ORCHESTRATION §2.0 kind 3 (M2-219.1.2): reads a deleted Kotlin test strictly, for exempt_kinds.py, so that no test of kept code leaves with
unused code. The file holds one test class, with no base class, and every test function names a top-level declaration of the deleted code in its
own braces; helpers are not followed (M2-219.1.3). Any other form is refused (Refused), and an approver may then apply the rule by hand. Not
checked: that such a test tests nothing else beside the deleted code, and that a library has no symbol of the same name."""

from __future__ import annotations

import re
from collections.abc import Collection, Sequence
from itertools import pairwise

WORDS = re.compile(r"\w+").findall
TEST_ANNOTATIONS = ("Test", "ParameterizedTest", "RepeatedTest")
# Annotations that make no test and change no other file's tests. Not here: Module, InstallIn, TestInstallIn, Nested.
OTHER_ANNOTATIONS = WORDS(
    "After AfterAll AfterClass AfterEach Before BeforeAll BeforeClass BeforeEach BindValue Composable Config Disabled FixMethodOrder GraphicsMode "
    "HiltAndroidTest Ignore Inject JvmField JvmStatic LargeTest MediumTest OptIn Parameters Preview Rule RunWith SmallTest Suppress Synchronized "
    "TempDir UninstallModules Volatile"
)
RUNNERS = ("AndroidJUnit4", "RobolectricTestRunner", "ParameterizedRobolectricTestRunner", "Parameterized")  # they run annotated tests only
MODIFIERS = WORDS(
    "private internal public protected override open final abstract sealed data value inline suspend const lateinit companion inner enum annotation"
)
DECLARING = ("class", "object", "interface", "fun", "val", "var", "typealias")
LABELLED = ("return", "break", "continue", "this", "super")
CLOSERS = {"(": ")", "[": "]", "{": "}", "${": "}"}


class Refused(Exception):
    """The test cannot be read as a test of the deleted code."""


def is_name(token: str) -> bool:
    return bool(re.fullmatch(r"\w+|`.*`", token))


class Source:
    def __init__(self, tokens: Sequence[str]) -> None:
        """`tokens`: the code of kotlin_tokens, with its spaces and line breaks."""
        self.code: list[str] = []
        self.labels: set[int] = set()  # the "@" of return@forEach or this@Old: it touches the word; after a space or a line break it annotates
        for before, token in pairwise(["", *tokens]):
            if token == "@" and before in LABELLED:
                self.labels.add(len(self.code))
            if token not in (" ", "\n"):
                self.code.append(token)
        self.end = len(self.code)
        self.code += [""] * 4  # so that looking past either end finds nothing
        self.pair: dict[int, int] = {}
        self.parent: list[int] = []  # the bracket each token is in, -1 for none
        stack: list[int] = []
        for i, token in enumerate(self.code[: self.end]):
            if token in CLOSERS.values():
                if not stack or CLOSERS[self.code[stack[-1]]] != token:
                    raise Refused("has brackets that do not match")
                self.pair[stack.pop()] = i
            self.parent.append(stack[-1] if stack else -1)
            if token in CLOSERS:
                stack.append(i)
        if stack:
            raise Refused("has brackets that do not match")

    def private(self, i: int) -> bool:
        """The declaration whose keyword is at `i` has `private` among its modifiers."""
        while self.code[i - 1] in MODIFIERS:
            i -= 1
            if self.code[i] == "private":
                return True
        return False

    def annotation(self, i: int) -> tuple[str, int, int]:
        """(the simple name of the annotation at `i`, the token of that name, the token after it)."""
        code, j = self.code, i + 1
        if code[j + 1] == ":" and code[j + 2] != ":":  # @get:Rule
            j += 2
        while code[j + 1] == ".":
            j += 2
        if not is_name(code[j]):
            raise Refused("has an annotation the script cannot read")
        return code[j], j, self.pair[j + 1] + 1 if code[j + 1] == "(" else j + 1

    def test_class(self) -> int:
        """The "{" of the one class the file declares; beside it stand only private top-level functions and values."""
        code = self.code
        keywords = [i for i in range(self.end) if code[i] in DECLARING and code[i - 1] != ":"]  # not Old::class
        top = [i for i in keywords if self.parent[i] == -1]
        classes = [i for i in top if code[i] == "class"]
        body = 0
        if len(classes) == 1:
            body = classes[0] + 2
            body = self.pair[body] + 1 if code[body] == "(" else body
        others = [i for i in top if i not in classes and not (code[i] in ("fun", "val", "var") and self.private(i))]
        if others or not body or code[body] != "{":  # a base class can bring tests that are not in the file
            raise Refused("does not hold just one test class with no base class, beside private functions and values")
        for i in (i for i in keywords if self.parent[i] != -1 and code[i] in ("class", "object", "interface")):
            companion = code[i - 1] == "companion"
            plain_companion = companion and "{" in code[i + 1 : i + 3]
            anonymous = not companion and code[i + 1] in (":", "{")  # object : X {
            if not (plain_companion or anonymous or not companion and self.private(i)):  # JUnit runs a nested class that is not private
                raise Refused(f"has a nested type that may bring tests: {code[i + 1]}")
        return body

    def test_body(self, fun: int) -> tuple[int, int]:
        """The braces of the test function at `fun`: its block, or the lambda of an expression body such as `= runTest { }`."""
        code, j = self.code, fun + 2
        if is_name(code[fun + 1]) and code[j] == "(":
            j = self.pair[j] + 1
            if code[j] == ":":
                j += 1
                while is_name(code[j]) or code[j] in (".", "<", ">", "?", ","):
                    j += 1
            if code[j] == "=":
                j += 3 if code[j + 2] == "." else 1
                if is_name(code[j]):  # = runTest(...) {
                    j += 1
                    j = self.pair[j] + 1 if code[j] == "(" else j
            if code[j] == "{":
                return j, self.pair[j]
        raise Refused(f"has a test whose body the script cannot read: {code[fun + 1]}")

    def after_generics(self, i: int) -> int:
        """The token after the `<...>` that may start at `i`."""
        depth = 0
        while i < self.end and (depth or self.code[i] == "<"):
            depth += (self.code[i] == "<") - (self.code[i] == ">" and self.code[i - 1] != "-")
            i += 1
        return i

    def declared_name(self, i: int) -> int:
        """The token of the name that the fun, val or var at `i` declares, after its receiver: `Old` of fun <T> Kept<T>?.Old()."""
        code, name = self.code, self.after_generics(i + 1)
        while is_name(code[name]) or code[name] == "(":  # "(": a receiver in parentheses, or the names of val (a, b)
            after = self.after_generics(self.pair[name] + 1 if code[name] == "(" else name + 1)
            while code[after] == "?":
                after += 1
            if code[after] != ".":
                return name
            name = after + 1
        raise Refused(f"has a declaration the script cannot read: {code[i]} {code[name]}")

    def use(self, i: int) -> bool:
        """The name at `i` is used as a type, a call or a qualifier there, which declares nothing."""
        code = self.code
        before, after = code[i - 1], code[i + 1]
        if before in DECLARING and after != ".":  # fun Old.state() declares no Old
            return False
        generic = before == "<" and is_name(code[i - 2]) and code[i - 2] not in DECLARING and code[i - 3] not in DECLARING
        return generic or before in (":", "is", "as") or after in ("(", ".", "{", "<") or code[i + 1 : i + 3] == [":", ":"]


def test_names(path: str, tokens: Sequence[str], deleted: Collection[str], package: str) -> set[str]:
    """Proves that every test of the deleted test file names one of `deleted`, the top-level names of the deleted code of `package`; returns the
    names by which another file could use the test file."""
    src = Source(tokens)
    code = src.code
    for i in (i for i in range(src.end) if code[i] == "import"):  # wherever it stands: a file annotation or a ";" may come before it
        parts, i = [code[i + 1].strip("`")], i + 2
        while code[i] == ".":
            parts, i = [*parts, code[i + 1].strip("`")], i + 2
        if code[i] == "as":
            raise Refused(f"has an import alias: {code[i + 1]}")
        if parts[-1] in deleted and ".".join(parts[:-1]) != package:
            raise Refused(f"imports {parts[-1]} from another package than the deleted code's")
    body = src.test_class()

    functions: set[int] = set()  # the "fun" of each test
    for j in (j for j in range(src.end) if code[j] == "@" and j not in src.labels):
        name, at, after = src.annotation(j)
        if name not in TEST_ANNOTATIONS and name not in OTHER_ANNOTATIONS:
            raise Refused(f"has an annotation the script cannot judge: @{name}")
        args = code[at + 2 : after - 1]
        if name == "RunWith" and not (args[1:] == [":", ":", "class"] and args[0] in RUNNERS):
            raise Refused("has a runner the script does not know, which may run unannotated functions")
        if name in TEST_ANNOTATIONS:
            while code[after] == "@":
                after = src.annotation(after)[2]
            while code[after] in MODIFIERS:
                after += 1
            if code[after] != "fun" or src.parent[after] != body:
                raise Refused("has a test annotation on no function of the test class")
            functions.add(after)
    if not functions:
        raise Refused("has no test the script can read")

    declared = {src.declared_name(j) for j in range(src.end) if code[j] in ("fun", "val", "var")}
    used: set[int] = set()
    for j in (j for j in range(src.end) if is_name(code[j]) and code[j].strip("`") in deleted):
        if j not in declared and (code[j - 1] == "." or code[j - 2 : j] == [":", ":"]):  # a member of something, which the search of its file covers
            continue
        if j in declared or not src.use(j):
            raise Refused(f"names a deleted declaration in a way the script cannot read: {code[j]}")
        used.add(j)
    for fun in sorted(functions):
        opening, closing = src.test_body(fun)
        if not used.intersection(range(opening, closing)):
            raise Refused(f"has a test the script cannot read as one of the deleted code: not every test mentions it ({code[fun + 1]})")
    name = next(code[j + 1] for j in range(body) if code[j] == "class" and src.parent[j] == -1 and code[j - 1] != ":")
    return {path.rsplit("/", 1)[-1].rsplit(".", 1)[0], name.strip("`")}
