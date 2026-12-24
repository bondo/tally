"""The kinds of commit that need no failing test first (ORCHESTRATION §2.0, M2-219), proven from a diff; approve_facts.py calls it.
It fails closed: what it cannot prove raises Unproven, and an approver may then apply the rule by hand.
Kind 1: only version, lock, checksum and licence-list values differ.
Kind 3: whole Kotlin or Python files are deleted, no file left mentions a name they declared, and a deleted Kotlin test exercises a deleted file.
Kind 4: Kotlin and Python files with the same code, and the same comments that a tool may read, before and after.
Kind 2 comes with M2-219.2.
"""

from __future__ import annotations

import ast
import io
import json
import os
import re
import subprocess
import tokenize
import tomllib
from collections import Counter
from collections.abc import Callable, Mapping, Sequence
from pathlib import Path
from typing import Any

File = Mapping[str, Any]  # one entry of the commits or PR files API
Read = Callable[[str, bool], str]  # (path, after) -> the file's text before or after the change
Search = Callable[[Sequence[str]], Sequence[str]]  # names -> the files left that mention one of them

FILE_LIMIT = 300  # one page of a commit's files; a list this long may be cut off
CATALOG, METADATA = "gradle/libs.versions.toml", "gradle/verification-metadata.xml"
LICENCES = "config/licensee/google-sdk-terms.txt"
NPM_MANIFEST, NPM_LOCK = "firebase/package.json", "firebase/package-lock.json"
WIRING = ("scripts/verify.sh", ".github/workflows/")  # they run the checks, so no document beside an exempt commit
CHECKSUM_RE = re.compile(
    r'\s*(?:<component [^<>]*[^/<>]>|<artifact name="[^"<>]*">|<sha(?:256|512) value="[0-9a-f]+" origin="[^"<>]*"/>|</(?:artifact|component)>)?\s*'
)
LICENCE_RE = re.compile(r"\s*(?:[\w.-]+:[\w.-]+:[\w.+-]+\s*)?(?:#.*)?")
VERSION_RE = re.compile(r"(?!.*\.[xX]\b)\d[\w.-]*(?:\+[\w.-]+)?")  # one version: no `1.+`, no `1.x`
NPM_VERSION_RE = re.compile(r"[\^~]?" + VERSION_RE.pattern)
NPM_SECTIONS = ("dependencies", "devDependencies", "peerDependencies", "optionalDependencies", "overrides")
DEPENDENCY_FILES = (CATALOG, METADATA, LICENCES, NPM_MANIFEST, NPM_LOCK)
TEXT_SUFFIXES = (".kt", ".kts", ".py")  # the files whose comments the script can tell from code
# A comment a tool may read is no descriptive text: `word:` at its start (trace:, type:, justified:, ledger-group:), a TAG-, or a switch.
DIRECTIVE_RE = re.compile(
    r"^(?:#|//|/\*)[\s*-]*(?:[\w-]+:|[A-Z]{3,}-|!)|coding[=:]|@formatter|justified:|gitleaks:allow|trace:"
    r"|(?i:\bno(?:qa|sec|lint|inspection)\b|\b(?:fmt|isort|ruff|mypy|pragma|shellcheck|ktlint)\b)"
)
PLAIN_ANNOTATIONS = ("Composable", "Deprecated", "JvmInline", "OptIn", "Suppress")  # Kotlin annotations that register nothing
DECLARING = ("class", "object", "interface", "fun", "val", "var", "typealias")
OPENING, CLOSING = ("{", "(", "[", "${"), ("}", ")", "]")
WORDS = re.compile(r"\w+").findall
MODIFIERS = tuple(
    WORDS(
        "private internal public protected override open final abstract sealed data enum value inline suspend tailrec infix external const "
        "lateinit expect actual annotation inner companion operator"
    )
)
MEMBER_END = (*MODIFIERS, *DECLARING, "@", "init", "constructor", "}")  # where a property or function of a class can be taken to have ended
# The annotations of a deleted test file: these make a function a test, and the others neither make one nor change another file's tests.
TEST_ANNOTATIONS = ("Test", "ParameterizedTest", "RepeatedTest", "TestFactory", "TestTemplate", "Property")
OTHER_ANNOTATIONS = tuple(
    WORDS(
        "After AfterAll AfterClass AfterEach Before BeforeAll BeforeClass BeforeEach BindValue Composable Config Disabled GraphicsMode "
        "HiltAndroidTest Ignore Inject JvmField JvmStatic LargeTest MediumTest Nested OptIn Parameters Preview Rule RunWith SmallTest Suppress "
        "TempDir UninstallModules Volatile"
    )
)
TEXT = "\0"  # marks the inside of a string in kotlin_tokens, so that a space, a line break or a "{" in it is not read as code


class Unproven(Exception):
    """The script cannot prove that the commit is one of the kinds."""


def changed_lines(f: File) -> tuple[list[str], list[str]]:
    """(removed, added) of a file's patch. A patch the API left out, or a line with a character that ends a line elsewhere, is not proven."""
    patch = f.get("patch")
    if not patch:
        raise Unproven(f"the API gives no patch for {f['filename']}")
    lines = patch.split("\n")
    out = [x[1:] for x in lines if x.startswith("-")], [x[1:] for x in lines if x.startswith("+")]
    if [len(x) for x in out] != [f.get("deletions"), f.get("additions")]:
        raise Unproven(f"the patch of {f['filename']} is not the whole change")
    if not all(x.replace("\t", " ").isprintable() for side in out for x in side):
        raise Unproven(f"{f['filename']} has an unprintable character in a changed line")
    return out


def without_versions(path: str, text: str) -> Any:
    """The version catalog or package.json with every version replaced, so that two that differ only in versions compare equal."""

    def blank(value: Any, pattern: re.Pattern[str]) -> Any:
        return "VERSION" if isinstance(value, str) and pattern.fullmatch(value) else value

    if path == CATALOG:
        data: dict[str, Any] = tomllib.loads(text)
        data["versions"] = {k: blank(v, VERSION_RE) for k, v in data.get("versions", {}).items()}
        for section in ("libraries", "plugins"):
            data[section] = {
                k: {x: blank(y, VERSION_RE) if x == "version" else y for x, y in v.items()} if isinstance(v, dict) else v
                for k, v in data.get(section, {}).items()
            }
        return data
    data = json.loads(text)
    for section in NPM_SECTIONS:
        if isinstance(data.get(section), dict):
            data[section] = {k: blank(v, NPM_VERSION_RE) for k, v in data[section].items()}
    return data


def from_registry(before: str, after: str) -> None:
    """Every package an npm lock gains or changes comes from the registry, under the name it is installed as, with its checksum, one per version."""
    old = json.loads(before)["packages"]
    for key, entry in json.loads(after)["packages"].items():
        name = old.get(key, {}).get("name") or key.rsplit("node_modules/", 1)[-1]  # an alias keeps the name it had
        swapped = key in old and old[key].get("version") == entry.get("version") and old[key].get("integrity") != entry.get("integrity")
        version = "" if swapped else str(entry.get("version"))  # checked, or it could be a path to another package's tarball
        url = re.escape(f"https://registry.npmjs.org/{name}/-/{name.rsplit('/', 1)[-1]}-{version}.tgz") if VERSION_RE.fullmatch(version) else "(?!)"
        if key and entry != old.get(key) and not (re.fullmatch(url, str(entry.get("resolved"))) and str(entry.get("integrity")).startswith("sha512-")):
            raise Unproven(f"{NPM_LOCK}: {key} is not the registry's own package")


def prove_file(f: File, read: Read) -> None:
    """The change of one file is a change of versions, locks, checksums or licence lines only, or of formatting and comments only."""
    path = f["filename"]
    if f.get("status") != "modified":
        raise Unproven(f"{path} is {f.get('status') or 'of no known status'}, not modified")
    if path not in DEPENDENCY_FILES:
        if not path.endswith(TEXT_SUFFIXES):
            raise Unproven(f"{path} is no version, lock, checksum or licence-list file, and no Kotlin or Python file")
        return text_only(path, read(path, False), read(path, True))
    if path in (CATALOG, NPM_MANIFEST, NPM_LOCK):
        try:
            if path == NPM_LOCK:
                return from_registry(read(path, False), read(path, True))
            before, after = (json.dumps(without_versions(path, read(path, side)), sort_keys=True, default=str) for side in (False, True))
        except (ValueError, KeyError, TypeError, AttributeError) as e:
            raise Unproven(f"{path} cannot be parsed ({type(e).__name__})") from e
        if before != after:
            raise Unproven(f"{path} changes more than versions")
        return
    removed, added = changed_lines(f)
    pattern = CHECKSUM_RE if path == METADATA else LICENCE_RE
    if bad := [x for x in removed + added if not pattern.fullmatch(x)]:
        raise Unproven(f"{path} changes more than {'checksums' if path == METADATA else 'the licence list'}: {bad[0].strip()[:60]}")


def kotlin_tokens(text: str) -> tuple[list[str], list[tuple[str, int, int]]]:
    """(code, comments) of Kotlin source, each comment with its offset and the number of code tokens before it. Code is a token list: strings
    verbatim, a run of spaces one " " and a run of line breaks one "\\n", so that indentation, blank lines and comments leave it equal, and a
    split or joined line does not."""
    if re.search(r'\$\$+"', text):
        raise Unproven("a multi-dollar string is not read")
    code: list[str] = []
    comments: list[tuple[str, int, int]] = []
    stack: list[list[Any]] = [["code", 0]]  # ["code", open braces] or ["string", the closing quote]
    i = 0

    def take(pattern: str) -> str:
        nonlocal i
        m = re.compile(pattern, re.S).match(text, i)
        i = m.end() if m else i
        return m.group() if m else ""

    def space(token: str) -> None:
        if token == "\n" and code[-1:] == [" "]:
            code.pop()
        if code and code[-1] not in ("\n", token) and (token == "\n" or code[-1] != " "):
            code.append(token)

    def comment(token: str, at: int) -> None:
        comments.append((token, at, sum(t not in (" ", "\n") for t in code)))

    while i < len(text):
        mode, detail = stack[-1]
        if mode == "string":
            if text.startswith(detail, i):
                code.append(take('"{3,}' if detail == '"""' else '"'))
                stack.pop()
            elif token := take(r"\$\{"):
                code.append(token)
                stack.append(["code", 0])
            else:
                code.append(TEXT + ((detail == '"' and take(r"\\.")) or take(r'[^"$\\]+|.')))
        elif token := take(r"//[^\n]*"):
            comment(token, i - len(token))
            space(" ")
        elif text.startswith("/*", i):
            start, depth = i, 0
            while depth or i == start:
                if not (part := take(r"/\*|\*/|(?:(?!/\*|\*/).)+")):
                    raise Unproven("a block comment is not closed")
                depth += {"/*": 1, "*/": -1}.get(part, 0)
            comment(text[start:i], start)
            # Whether such a comment ends the line is not for this script to say, unless a real line break is beside it.
            if "\n" in comments[-1][0] and code and code[-1] != "\n" and not re.compile(r"[ \t\r]*(\n|$)").match(text, i):
                raise Unproven("a block comment with a line break sits between code on both sides")
            space(" ")
        elif take(r"[ \t\r]+"):
            space(" ")
        elif take(r"\n"):
            space("\n")
        elif token := take('"""|"'):
            code.append(token)
            stack.append(["string", token])
        else:
            token = take(r"'(?:\\u[0-9a-fA-F]{4}|\\.|[^'\\\n])'|`[^`\n]*`|\w+|.")
            if token == "'":
                raise Unproven("a character literal is not read")
            code.append(token)
            if token == "{":
                stack[-1][1] += 1
            elif token == "}" and not detail and len(stack) > 1:
                stack.pop()
            elif token == "}":
                stack[-1][1] -= 1
    if len(stack) > 1:
        raise Unproven("a string is not closed")
    while code[-1:] in ([" "], ["\n"]):
        code.pop()
    return code, comments


def comments_read(path: str, text: str) -> tuple[Any, list[tuple[str, int, bool]]]:
    """(what the file means without comments and layout, the comments a tool may read). Each such comment comes with the number of code
    tokens before it and whether it trails code on its line, so that it cannot move to other code; a shebang or encoding line keeps its place."""
    if re.search(r"\r(?!\n)", text):
        raise Unproven(f"{path} has a carriage return that ends no line")
    lines = text.split("\n")
    found: list[tuple[str, int, int, int]] = []  # (comment, code tokens before it, line, column)
    if path.endswith(".py"):
        layout = (tokenize.NL, tokenize.NEWLINE, tokenize.INDENT, tokenize.DEDENT, tokenize.ENCODING, tokenize.ENDMARKER)
        try:
            meaning: Any = ast.dump(ast.parse(text))
            before = 0
            for t in tokenize.generate_tokens(io.StringIO(text).readline):
                if t.type == tokenize.COMMENT:
                    found.append((t.string, before, t.start[0] - 1, t.start[1]))
                elif t.type not in layout:
                    before += 1
        except (SyntaxError, ValueError, tokenize.TokenError) as e:
            raise Unproven(f"{path} cannot be parsed ({type(e).__name__})") from e
    else:
        meaning, comments = kotlin_tokens(text)
        found = [(c, before, text.count("\n", 0, at), at - text.rfind("\n", 0, at) - 1) for c, at, before in comments]
    read = []
    for c, before, line, column in found:
        if DIRECTIVE_RE.search(c):
            header = f" @{line}" if line < 2 and c.startswith("#") else ""
            read.append((c.strip() + header, before, bool(lines[line][:column].strip())))
    return meaning, read


def text_only(path: str, before: str, after: str) -> None:
    if before == after:
        raise Unproven(f"{path} has no change of text: what did change, such as its mode, is not seen")
    (old, old_read), (new, new_read) = comments_read(path, before), comments_read(path, after)
    if old != new:
        raise Unproven(f"{path} changes more than formatting and comments")
    if old_read != new_read:
        raise Unproven(f"{path} changes or moves a comment that a tool may read")


def kotlin_declarations(path: str, text: str) -> set[str]:
    """The top-level names of a Kotlin file that another file could use. Unproven when something in it can be used without its name."""
    code = [t for t in kotlin_tokens(text)[0] if t not in (" ", "\n")]
    spaced = kotlin_tokens(text)[0]
    for i, token in enumerate(spaced):
        label = i > 0 and re.fullmatch(r"\w+", spaced[i - 1])  # return@forEach, this@Old: no space before the "@"
        if token == "@" and not label and "".join(spaced[i + 1 : i + 2]) not in PLAIN_ANNOTATIONS:
            raise Unproven(f"{path} has an annotation that can register it without a mention: @{''.join(spaced[i + 1 : i + 2])}")
    if "operator" in code:
        raise Unproven(f"{path} declares an operator, which is used without its name")
    names: set[str] = set()
    depth = 0
    for i, token in enumerate(code):
        depth += (token in OPENING) - (token in CLOSING)
        if depth < 0:
            break
        if depth or token not in DECLARING or code[i - 1 : i] == [":"] or code[i + 1 : i + 2] in ([":"], ["interface"]):
            continue
        j, angle, name = i + 1, 0, ""
        while j < len(code) and (angle or code[j] not in ("(", ":", "=", "{", "by")):
            angle += (code[j] == "<") - (code[j] == ">" and code[j - 1] != "-")  # not the arrow
            if not angle and re.fullmatch(r"\w+|`.*`", code[j]):
                name = code[j].strip("`")
                if token not in ("fun", "val", "var") or code[j + 1 : j + 2] not in (["."], ["<"], ["?"]):
                    break
            j += 1
        if not name:
            raise Unproven(f"{path} has a declaration the script cannot read")
        first = i  # "private" counts only among the modifiers right before this declaration
        while first and code[first - 1] in MODIFIERS:
            first -= 1
        if "private" not in code[first:i]:
            names.add(name)
    if depth:
        raise Unproven(f"{path} has brackets that do not match")
    return names


def local_names(code: Sequence[str]) -> set[str]:
    """The names a file gives to a parameter, lambda parameter, loop variable or destructured value: each can hide a property or a deleted name."""
    found: set[str] = set()

    def group(i: int) -> None:  # the words from code[i] to the end of "(a, b)" or "a in"
        while i < len(code) and code[i] not in (")", "in"):
            found.add(code[i])
            i += 1

    for i, token in enumerate(code):
        before, after = code[i - 1] if i else "", code[i + 1 : i + 3]
        if after[:1] == [":"] and after != [":", ":"] and before not in ("val", "var", "fun", ":"):
            found.add(token)
        elif token in ("val", "var", "for") and after[:1] == ["("]:
            group(i + 2)
        elif token == "-" and after[:1] == [">"] and before == ")":
            group(max((j for j in range(i) if code[j] == "("), default=i))
        elif token == "-" and after[:1] == [">"]:
            j = i - 1
            while j > 1 and code[j - 1] == ",":
                found.add(code[j])
                j -= 2
            if j and code[j - 1] == "{":
                found.add(code[j])
    return found


def class_members(path: str, code: Sequence[str]) -> list[tuple[int, int, bool]]:
    """(start, end, is a test) of every property and function of the file and its classes. Unproven for what could be a test it does not see."""
    bodies: list[bool] = []  # for each open bracket: is it the body of a class or object
    header = test = False  # a class header waits for its body; a test annotation waits for its function
    members: list[tuple[int, int, bool]] = []
    start, of_test = -1, False  # the member being read
    for i, token in enumerate(code):
        before, after = code[i - 1] if i else "", code[i + 1] if i + 1 < len(code) else ""
        if token in CLOSING:
            del bodies[-1:]
        member = all(bodies)  # not inside parentheses, a function body or a lambda
        if member and start >= 0 and token in MEMBER_END and i > start + 1:
            members.append((start, i, of_test))
            start = -1
        if token == "@":
            j = i + 3 if code[i + 2 : i + 3] == [":"] else i + 1  # @get:Rule
            while code[j + 1 : j + 2] == ["."]:  # @org.junit.Test
                j += 2
            name = code[j] if j < len(code) else ""
            test = test or name in TEST_ANNOTATIONS
            if name in TEST_ANNOTATIONS and not member or member and name not in (*TEST_ANNOTATIONS, *OTHER_ANNOTATIONS):
                raise Unproven(f"{path} has an annotation the script cannot judge: @{name}")
        elif member and header and before in (":", ",", ".") and token.endswith(("Spec", "TestCase")):
            raise Unproven(f"{path} has tests that no annotation marks: {token}")
        elif member and token in ("class", "object", "interface") and before != ":":
            header = token != "object" or before == "companion" or after not in ("{", ":")  # not an anonymous object
        elif member and token in ("fun", "val", "var", "init"):
            header = False
            if test and token != "fun":
                break
            if token != "init":
                start, of_test, test = i, test, False
        if token in OPENING:
            bodies.append(token == "{" and member and header)
            header = header and not bodies[-1]
    if test:
        raise Unproven(f"{path} has a test annotation on no function")
    return members if start < 0 else [*members, (start, len(code), of_test)]


def kotlin_test_uses(path: str, text: str, deleted: set[str]) -> None:
    """Every test function mentions a deleted name, directly or through a property or function of the file that does."""
    code = [t.strip("`") for t in kotlin_tokens(text)[0] if t not in (" ", "\n")]
    declared = Counter(code[i + 1] for i, t in enumerate(code[:-1]) if t in ("fun", "val", "var"))
    hidden = local_names(code)
    deleted = deleted - hidden - set(declared)
    funs = Counter(code[i + 1] for i, t in enumerate(code[:-1]) if t == "fun")
    used: set[str] = set()
    called: set[str] = set()  # the functions among the helpers: a local val of the same name does not hide a call

    def mentions(start: int, end: int) -> bool:
        for i in range(start + 2, end):
            if code[i] in deleted:
                return True
            other = code[i - 1] == "." and code[i - 2] != "this"  # a member of something else
            argument = code[i - 1] in ("(", ",") and code[i + 1 : i + 2] == ["="] and code[i + 2 : i + 3] != ["="]
            call = code[i + 1 : i + 2] == ["("] or code[i - 2 : i] == [":", ":"]
            if code[i] in (called if call else used) and not other and not argument:
                return True
        return False

    members = class_members(path, code)
    helpers: dict[str, tuple[int, int]] = {}
    for start, end, is_test in members:
        keyword, name, follows = code[start], code[start + 1], "".join(code[start + 2 : start + 3])
        is_fun = keyword == "fun" and funs[name] == 1 and follows == "("
        if not is_test and (is_fun or keyword != "fun" and declared[name] == 1 and name not in hidden and follows in ("=", ":", "by")):
            helpers[name] = (start, end)
    while more := {name for name, span in helpers.items() if name not in used | called and mentions(*span)}:
        called |= {name for name in more if code[helpers[name][0]] == "fun"}
        used |= more - called
    tests = [(start, end) for start, end, is_test in members if is_test]
    if not tests or not all(mentions(*span) for span in tests):
        raise Unproven(f"{path}: not every test in it can be read as a test of the deleted code")


def declared_names(path: str, text: str) -> set[str]:
    """The names by which other files could use a deleted Kotlin or Python file."""
    name = path.rsplit("/", 1)[-1]
    stem = name.rsplit(".", 1)[0]
    if path.endswith(".py"):
        if name in ("__init__.py", "__main__.py", "conftest.py", "sitecustomize.py") or "__main__" in text:
            raise Unproven(f"{path} can run without being imported")
        return {stem}  # an import or a path names a Python file by its stem
    if not path.endswith(".kt"):
        raise Unproven(f"{path}: only Kotlin and Python files can be proven unused")
    return kotlin_declarations(path, text) | {stem + "Kt"}  # what Java calls the file's top level; the file name itself is no symbol


def tested_file(path: str) -> str:
    """The code file a Kotlin test file is named after ("" for none)."""
    m = re.fullmatch(r"(.*)src/(?:test|androidTest)/(.*?)Tests?\.kt", path)
    return f"{m.group(1)}src/main/{m.group(2)}.kt" if m else ""


def unused_deletion(files: Sequence[File], kind_of: Callable[[str], str], read: Read, search: Search) -> None:
    """`files` are the commit's files that are no document: all deleted, and nothing left uses them."""
    if other := [f["filename"] for f in files if f.get("status") != "removed"]:
        raise Unproven(f"{other[0]} changes beside the deletion")
    texts: dict[str, str] = {}
    for f in files:
        removed, added = changed_lines(f)  # all of the file, or Unproven: the patch may be cut
        if added:
            raise Unproven(f"the patch of {f['filename']} is not a deletion")
        texts[f["filename"]] = "\n".join(removed)
    code = [p for p in texts if kind_of(p) == "code"]
    if not code:
        raise Unproven("only tests are deleted")
    names = {p: declared_names(p, texts[p]) for p in code}
    wanted = set().union(*names.values())
    for path in (p for p in texts if p not in code):
        if not path.endswith(".kt"):
            raise Unproven(f"{path}: only a Kotlin test can be read")
        if (subject := tested_file(path)) not in names:
            raise Unproven(f"{path} does not go with the code it tests: no deleted file has its name")
        stem = path.rsplit("/", 1)[-1].rsplit(".", 1)[0]
        kotlin_test_uses(path, texts[path], names[subject] | {stem.removesuffix("Test").removesuffix("Tests")})
        wanted.add(stem)
    if used := search(sorted(wanted)):
        raise Unproven(f"{used[0]} still mentions a deleted name")


def git_search(root: Path, sha: str, names: Sequence[str]) -> list[str]:
    """The files of commit `sha`, outside docs/ and handoff/, that mention one of `names` as a word. The commit is fetched if it is missing."""
    if not re.fullmatch(r"[0-9a-f]{40}", sha):
        raise Unproven(f"{sha!r} is no commit id")
    env = {k: v for k, v in os.environ.items() if k not in ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE", "GIT_COMMON_DIR", "GIT_OBJECT_DIRECTORY")}

    def git(*args: str) -> subprocess.CompletedProcess[bytes]:
        try:
            return subprocess.run(["git", "-C", str(root), *args], capture_output=True, timeout=120, env=env)
        except (OSError, subprocess.TimeoutExpired) as e:
            raise Unproven(f"git cannot run ({type(e).__name__})") from e

    if git("cat-file", "-e", f"{sha}^{{commit}}").returncode and git("fetch", "--quiet", "--no-tags", "origin", sha).returncode:
        raise Unproven(f"commit {sha[:7]} cannot be fetched to search it")
    words = [x for name in names for x in ("-e", name)]
    found = git("grep", "-a", "-z", "-w", "-F", "-l", *words, sha, "--", ".", ":(exclude)docs", ":(exclude)handoff")
    if found.returncode not in (0, 1):
        raise Unproven(f"the search of {sha[:7]} failed")
    return [x.split(":", 1)[1] for x in found.stdout.decode(errors="replace").split("\0") if x]


def prove(files: Sequence[File], kind_of: Callable[[str], str], read: Read, search: Search) -> str:
    """The kind a commit with these files is, as text; Unproven when it cannot be told. `files` hold the docs too."""
    if len(files) >= FILE_LIMIT:
        raise Unproven(f"{len(files)} files: the list may be cut off")
    for f in files:
        if f["filename"].startswith(WIRING):
            raise Unproven(f"{f['filename']} runs the checks")
        if f.get("status") == "renamed":
            raise Unproven(f"{f['filename']} is renamed")
    code = [f for f in files if kind_of(f["filename"]) != "doc"]
    if any(f.get("status") == "removed" and f["filename"].endswith(TEXT_SUFFIXES) for f in code):
        unused_deletion(code, kind_of, read, search)
        return "kind 3 (unused code deleted with its tests)"
    for f in code:
        prove_file(f, read)
    dropped = any(f["filename"] == METADATA and any("<sha" in x for x in changed_lines(f)[0]) for f in files)
    if dropped and tomllib.loads(read(CATALOG, False)) == tomllib.loads(read(CATALOG, True)):
        raise Unproven(f"{METADATA} replaces or drops a checksum and no version changes")
    kinds = {"kind 1 (dependency update)" if f["filename"] in DEPENDENCY_FILES else "kind 4 (formatting and comments)" for f in code}
    return " and ".join(sorted(kinds)) or "kind 1 (dependency update)"
