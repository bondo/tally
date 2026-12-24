"""The kinds of commit that need no failing test first (ORCHESTRATION §2.0, M2-219), proven from a diff; approve_facts.py calls it.
It fails closed: what it cannot prove raises Unproven, and an approver may then apply the rule by hand.

Kind 1, a dependency update: every file is a version, lock, checksum or licence-list file, and only such values differ.
Kind 2, a new library with its tests and a stub, is in approve_facts.py, beside the test-only dependency rule it widens.
Kind 3, unused code deleted with its tests: whole Kotlin or Python files, and no file left at the commit mentions a name they declared.
Kind 4, formatting, comments or descriptive text: the same code before and after, and the same comments that a tool reads.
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
import xml.etree.ElementTree as ET
from collections.abc import Callable, Mapping, Sequence
from pathlib import Path
from typing import Any

File = Mapping[str, Any]  # one entry of the commits or PR files API
Read = Callable[[str, bool], str]  # (path, after) -> the file's text before or after the change
Search = Callable[[Sequence[str]], Sequence[str]]  # names -> the files left that mention one of them

FILE_LIMIT = 300  # one page of a commit's files; a list this long may be cut off
CATALOG, METADATA = "gradle/libs.versions.toml", "gradle/verification-metadata.xml"
LICENCES = "config/licensee/google-sdk-terms.txt"
WIRING = ("scripts/verify.sh", ".github/workflows/")  # approve_facts counts them as docs; a deletion that edits one is not proven
CHECKSUM_RE = re.compile(
    r'\s*(?:<component [^<>]*[^/<>]>|<artifact name="[^"<>]*">|<sha(?:256|512) value="[0-9a-f]+" origin="[^"<>]*"/>|</(?:artifact|component)>)?\s*'
)
LICENCE_RE = re.compile(r"\s*(?:[\w.-]+:[\w.-]+:[\w.+-]+\s*)?(?:#.*)?")
PIN_RE = re.compile(r"(?:\s*(?:#.*)?|\s*--hash=sha256:[0-9a-f]+\s*\\?|([A-Za-z0-9_.\[\],-]+)==[\w.+!-]+(?:\s*;[\w\s.<>=!\"']*)?\s*\\?)")
VERSION_RE = re.compile(r"\d[\w.+-]*")
NPM_VERSION_RE = re.compile(r"[\^~]?\d[\w.+-]*")
NPM_SECTIONS = ("dependencies", "devDependencies", "peerDependencies", "optionalDependencies", "overrides")
# A comment a tool reads is no descriptive text: a change of one is not proven.
DIRECTIVE_RE = re.compile(
    r"^#!|coding[=:]|\btype:|\bnoqa\b|\bruff:|\bmypy:|\bpylint:|\bpragma\b|\bfmt:|\bisort:|justified:|trace:|ktlint|spotless:|@formatter"
    r"|noinsp" "ection|sup" "press|shellcheck",  # split, so that the guard does not read them as suppressions
    re.I,
)
# Kotlin: annotations that register nothing, so a declaration that carries one can still be unused.
PLAIN_ANNOTATIONS = ("Composable", "Deprecated", "JvmInline", "OptIn", "Suppress")
KOTLIN_DECL_RE = re.compile(
    r"(?P<mods>(?:(?:public|internal|private|protected|open|abstract|final|sealed|data|enum|annotation|value|inline|const|lateinit|suspend|tailrec"
    r"|external|actual|expect|infix)\s+)*)(?:fun\s+interface|class|object|interface|fun|val|var|typealias)\s+"
    r"(?:<(?:[^<>]|<[^<>]*>)*>\s*)?(?:[\w<>?*, ]+\.)*(?P<name>`[^`]+`|\w+)"
)


class Unproven(Exception):
    """The script cannot prove that the commit is one of the kinds."""


def base_name(path: str) -> str:
    return path.rsplit("/", 1)[-1]


def is_dependency_path(path: str) -> bool:
    name = base_name(path)
    return path in (CATALOG, METADATA, LICENCES) or name in ("package.json", "package-lock.json") or bool(re.fullmatch(r"requirements[\w-]*\.(txt|in)", name))


def changed_lines(f: File) -> tuple[list[str], list[str]]:
    """(removed, added) of a file's patch. A patch the API left out, or a line with a character that ends a line elsewhere, is not proven."""
    patch = f.get("patch")
    if not patch:
        raise Unproven(f"the API gives no patch for {f['filename']}")
    lines = patch.split("\n")
    out = [x[1:] for x in lines if x.startswith("-")], [x[1:] for x in lines if x.startswith("+")]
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


def dependency_update(f: File, read: Read) -> None:
    path, name = f["filename"], base_name(f["filename"])
    if name == "package-lock.json":
        return  # a lock file: every change is a lock change
    if path == CATALOG or name == "package.json":
        try:
            same = without_versions(path, read(path, False)) == without_versions(path, read(path, True))
        except (ValueError, AttributeError) as e:
            raise Unproven(f"{path} cannot be parsed ({type(e).__name__})") from e
        if not same:
            raise Unproven(f"{path} changes more than versions")
        return
    removed, added = changed_lines(f)
    if path in (METADATA, LICENCES):
        pattern = CHECKSUM_RE if path == METADATA else LICENCE_RE
        if bad := [x for x in removed + added if not pattern.fullmatch(x)]:
            raise Unproven(f"{path} changes more than {'checksums' if path == METADATA else 'the licence list'}: {bad[0].strip()[:60]}")
        return
    names: list[list[str]] = []
    for side in (removed, added):
        matches = [PIN_RE.fullmatch(x) for x in side]
        if not all(matches):
            raise Unproven(f"{path} changes more than pins and hashes")
        names.append(sorted(m.group(1) for m in matches if m and m.group(1)))
    if names[0] != names[1]:
        raise Unproven(f"{path} adds or removes a package")


def kotlin_tokens(text: str) -> tuple[list[str], list[str]]:
    """(code, comments) of Kotlin source. Code is a token list in which strings are verbatim, a run of spaces is one " " and a run of line
    breaks one "\\n", so layout that cannot change meaning (indentation, blank lines, comments) leaves it equal; a line split or join does not."""
    code: list[str] = []
    comments: list[str] = []
    stack: list[list[Any]] = [["code", 0]]  # ["code", open braces] or ["string", the closing quote]
    i, size = 0, len(text)

    def take(pattern: str) -> str | None:
        nonlocal i
        m = re.compile(pattern, re.S).match(text, i)
        if not m:
            return None
        i = m.end()
        return m.group()

    def space(token: str) -> None:
        if token == "\n":
            if code and code[-1] == " ":
                code.pop()
            if code and code[-1] != "\n":
                code.append("\n")
        elif code and code[-1] not in (" ", "\n"):
            code.append(" ")

    while i < size:
        mode, detail = stack[-1]
        if mode == "string":
            if text.startswith(detail, i):
                code.append(take('"{3,}' if detail == '"""' else '"') or "")
                stack.pop()
            elif token := take(r"\$\{"):
                code.append(token)
                stack.append(["code", 0])
            elif token := (detail == '"' and take(r"\\.")) or take(r'[^"$\\]+|.'):
                code.append(token)
        elif token := take(r"//[^\n]*"):
            comments.append(token)
            space(" ")
        elif text.startswith("/*", i):
            start, depth = i, 0
            while depth or i == start:
                part = take(r"/\*|\*/|(?:(?!/\*|\*/).)+")
                if part is None:
                    raise Unproven("a block comment is not closed")
                depth += {"/*": 1, "*/": -1}.get(part, 0)
            comments.append(text[start:i])
            space(" ")
        elif take(r"[ \t\r]+"):
            space(" ")
        elif take(r"\n"):
            space("\n")
        elif token := take('"""|"'):
            code.append(token)
            stack.append(["string", token])
        elif token := take(r"'(?:\\[^'\n]+|[^'\\\n])'|`[^`\n]*`|\w+|."):
            code.append(token)
            if token == "{":
                stack[-1][1] += 1
            elif token == "}":
                if not detail and len(stack) > 1:
                    stack.pop()
                else:
                    stack[-1][1] -= 1
    if len(stack) > 1:
        raise Unproven("a string is not closed")
    while code and code[-1] in (" ", "\n"):
        code.pop()
    return code, comments


def code_and_comments(path: str, text: str) -> tuple[Any, list[str]]:
    """What the file means without its comments and layout, and its comments."""
    try:
        if path.endswith(".py"):
            tree = ast.dump(ast.parse(text))
            tokens = tokenize.generate_tokens(io.StringIO(text).readline)
            return tree, [t.string for t in tokens if t.type == tokenize.COMMENT]
        if path.endswith((".kt", ".kts")):
            return kotlin_tokens(text)
        if path.endswith(".toml"):
            return tomllib.loads(text), re.findall(r"#[^\n]*", text)
        if path.endswith(".xml"):
            return ET.canonicalize(text), re.findall(r"<!--.*?-->", text, re.S)
    except (SyntaxError, ValueError, ET.ParseError, tokenize.TokenError) as e:
        raise Unproven(f"{path} cannot be parsed ({type(e).__name__})") from e
    raise Unproven(f"{path}: comments cannot be told from code in this kind of file")


def text_only(f: File, read: Read) -> None:
    path = f["filename"]
    before, after = (code_and_comments(path, read(path, side)) for side in (False, True))
    if before[0] != after[0]:
        raise Unproven(f"{path} changes more than formatting and comments")
    if [c.strip() for c in before[1] if DIRECTIVE_RE.search(c)] != [c.strip() for c in after[1] if DIRECTIVE_RE.search(c)]:
        raise Unproven(f"{path} changes a comment that a tool reads")


def declared_names(f: File) -> set[str]:
    """The names by which other files could use a removed Kotlin or Python file."""
    path, name = f["filename"], base_name(f["filename"])
    removed, added = changed_lines(f)
    stem = name.rsplit(".", 1)[0]
    if added or len(removed) != f.get("deletions"):
        raise Unproven(f"the patch of {path} is not the whole file")
    if path.endswith(".py"):
        if name in ("__init__.py", "conftest.py", "sitecustomize.py") or any("__main__" in x for x in removed):
            raise Unproven(f"{path} can run without being imported")
        return {stem}  # an import or a path names a Python file by its stem
    if not path.endswith(".kt"):
        raise Unproven(f"{path}: only Kotlin and Python files can be proven unused")
    names = {stem + "Kt"}  # what Java calls a Kotlin file's top level; the file name itself is no symbol
    for line in removed:
        if re.match(rf"\s*@(?!(?:{'|'.join(PLAIN_ANNOTATIONS)})\b)", line):
            raise Unproven(f"{path} has an annotation that can register it without a mention: {line.strip()[:60]}")
        if re.search(r"\boperator\b", line):
            raise Unproven(f"{path} declares an operator, which is used without its name")
        if not line or re.match(r"\s|[)}\]{]|//|/\*|\*|@|(?:package|import)\s", line):
            continue
        if not (m := KOTLIN_DECL_RE.match(line)):
            raise Unproven(f"{path} has a top-level line the script cannot read: {line.strip()[:60]}")
        if "private" not in m.group("mods"):
            names.add(m.group("name").strip("`"))
    return names


def tested_file(path: str) -> str | None:
    """The code file a test file is named after."""
    if m := re.fullmatch(r"(.*)src/(?:test|androidTest)/(.*?)Tests?\.kt", path):
        return f"{m.group(1)}src/main/{m.group(2)}.kt"
    m = re.fullmatch(r"(.*?)(?<![^/])test_(\w+\.py)", path)
    return m.group(1) + m.group(2) if m else None


def unused_deletion(files: Sequence[File], code: Sequence[File], kind_of: Callable[[str], str], search: Search) -> None:
    if wiring := [f["filename"] for f in files if f.get("status") != "removed" and f["filename"].startswith(WIRING)]:
        raise Unproven(f"the deletion also edits {wiring[0]}")
    if other := [f["filename"] for f in code if f.get("status") != "removed"]:
        raise Unproven(f"{other[0]} changes beside the deletion")
    gone = [f for f in code if kind_of(f["filename"]) == "code"]
    if not gone:
        raise Unproven("only tests are deleted")
    names: set[str] = set()
    for f in gone:
        names |= declared_names(f)
    paths = {f["filename"] for f in gone}
    for f in code:
        if f not in gone:
            if tested_file(f["filename"]) not in paths:
                raise Unproven(f"{f['filename']} does not go with the code it tests: no deleted file has its name")
            names.add(base_name(f["filename"]).rsplit(".", 1)[0])
    if used := search(sorted(names)):
        raise Unproven(f"{used[0]} still mentions a deleted name")


def prove(files: Sequence[File], kind_of: Callable[[str], str], read: Read, search: Search) -> str:
    """The kind a commit with these files is, as text; Unproven when it cannot be told. `files` hold the docs too."""
    if len(files) >= FILE_LIMIT:
        raise Unproven(f"{len(files)} files: the list may be cut off")
    for f in files:
        if f.get("status") == "renamed" and kind_of(f.get("previous_filename") or "") != "doc":
            raise Unproven(f"{f['filename']} is renamed")
    code = [f for f in files if kind_of(f["filename"]) != "doc"]
    if any(f.get("status") == "removed" for f in code):
        unused_deletion(files, code, kind_of, search)
        return "kind 3 (unused code deleted with its tests)"
    kinds: set[str] = set()
    for f in code:
        if f.get("status") != "modified":
            raise Unproven(f"{f['filename']} is {f.get('status') or 'of no known status'}, not modified")
        if is_dependency_path(f["filename"]):
            dependency_update(f, read)
            kinds.add("kind 1 (dependency update)")
        else:
            text_only(f, read)
            kinds.add("kind 4 (formatting, comments or descriptive text)")
    return " and ".join(sorted(kinds))


def git_search(root: Path, sha: str, names: Sequence[str]) -> list[str]:
    """The files of the commit, outside docs/ and handoff/, that mention one of `names` as a word. The commit is fetched if it is not there."""
    if not re.fullmatch(r"[0-9a-f]{40}", sha):
        raise Unproven(f"{sha!r} is no commit id")
    env = {k: v for k, v in os.environ.items() if k not in ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE", "GIT_COMMON_DIR", "GIT_OBJECT_DIRECTORY")}

    def git(*args: str) -> subprocess.CompletedProcess[str]:
        try:
            return subprocess.run(["git", "-C", str(root), *args], capture_output=True, text=True, errors="replace", timeout=120, env=env)
        except (OSError, subprocess.TimeoutExpired) as e:
            raise Unproven(f"git cannot run ({type(e).__name__})") from e

    if git("cat-file", "-e", f"{sha}^{{commit}}").returncode and git("fetch", "--quiet", "--no-tags", "origin", sha).returncode:
        raise Unproven(f"commit {sha[:7]} cannot be fetched to search it")
    words = [x for name in names for x in ("-e", name)]
    found = git("grep", "-I", "-w", "-F", "-l", *words, sha, "--", ".", ":(exclude)docs", ":(exclude)handoff")
    if found.returncode not in (0, 1):
        raise Unproven(f"the search of {sha[:7]} failed")
    return [line.split(":", 1)[1] for line in found.stdout.splitlines()]
