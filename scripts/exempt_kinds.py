"""The kinds of commit that need no failing test first (ORCHESTRATION §2.0, M2-219), proven from a diff; approve_facts.py calls it.
It fails closed: what it cannot prove raises Unproven, and an approver may then apply the rule by hand.
Kind 1: only version, lock, checksum and licence-list values differ.
Kind 4: Kotlin and Python files with the same code, and the same comments that a tool may read, before and after.
Kind 2 comes with M2-219.2, kind 3 with M2-219.1.1.
"""

from __future__ import annotations

import ast
import io
import json
import re
import tokenize
import tomllib
from collections.abc import Callable, Mapping, Sequence
from typing import Any

File = Mapping[str, Any]  # one entry of the commits or PR files API
Read = Callable[[str, bool], str]  # (path, after) -> the file's text before or after the change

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
TEXT = "\0"  # marks the inside of a string in kotlin_tokens, so that it is never taken for a space or a line break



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


def prove(files: Sequence[File], kind_of: Callable[[str], str], read: Read) -> str:
    """The kind a commit with these files is, as text; Unproven when it cannot be told. `files` hold the docs too."""
    if len(files) >= FILE_LIMIT:
        raise Unproven(f"{len(files)} files: the list may be cut off")
    for f in files:
        if f["filename"].startswith(WIRING):
            raise Unproven(f"{f['filename']} runs the checks")
        if f.get("status") == "renamed":
            raise Unproven(f"{f['filename']} is renamed")
    code = [f for f in files if kind_of(f["filename"]) != "doc"]
    for f in code:
        prove_file(f, read)
    dropped = any(f["filename"] == METADATA and any("<sha" in x for x in changed_lines(f)[0]) for f in files)
    if dropped and tomllib.loads(read(CATALOG, False)) == tomllib.loads(read(CATALOG, True)):
        raise Unproven(f"{METADATA} replaces or drops a checksum and no version changes")
    kinds = {"kind 1 (dependency update)" if f["filename"] in DEPENDENCY_FILES else "kind 4 (formatting and comments)" for f in code}
    return " and ".join(sorted(kinds)) or "kind 1 (dependency update)"
