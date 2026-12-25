"""The kinds of commit that need no failing test first (ORCHESTRATION §2.0, M2-219), proven from a diff; approve_facts.py calls it.
It fails closed: what it cannot prove raises Unproven, and an approver may then apply the rule by hand.
Kind 1: only version, lock, checksum and licence-list values differ (a Gradle wrapper jar or script, or a new pip package, stays by hand).
Kind 3: whole Kotlin or Python code files are deleted and no file left mentions a name they declared. A deleted Kotlin test goes with the code
file it is named after (deleted_tests.py reads it); a deleted Python test stays by hand.
Kind 4: Kotlin and Python files with the same code, and the same comments that a tool may read, before and after.
Kind 2: a new library's stub files hold only empty stubs; its dependency lines are read in approve_facts.py (new_library).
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
from collections.abc import Callable, Mapping, Sequence
from pathlib import Path
from typing import Any

import deleted_tests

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
VERSION_RE = re.compile(r"(?!.*\.[xX]\b)(?!.*(?i:snapshot))\d[\w.-]*(?:\+[\w.-]+)?")  # one version: no `1.+`, `1.x` or `-SNAPSHOT`
NPM_VERSION_RE = re.compile(r"[\^~]?(?!.*(?i:snapshot))\d+\.\d+\.\d+(?:[-+][\w.+-]+)?")  # "10" or "10.1" is a range to npm
PIP_FILES = tuple(f"scripts/requirements-{name}.{suffix}" for name in ("ci", "lint") for suffix in ("in", "txt"))
PIP_PIN = re.compile(  # a pin and its hashes, as pip-compile writes them: a hash anywhere else stays in the text that must not change
    r"^([A-Za-z0-9][\w.-]*==)(\d+(?:\.\d+)*(?:(?:a|b|rc|\.post)\d+)?)((?: \\\n    --hash=sha256:[0-9a-f]{64})*)$", re.M | re.A
)
WRAPPER = "gradle/wrapper/gradle-wrapper.properties"
WRAPPER_URL = re.compile(
    r"^(distributionUrl=https\\://services\.gradle\.org/distributions/gradle-)(\d+(?:\.\d+)*(?:-(?:rc|milestone)-\d+)?)(-(?:bin|all)\.zip)$", re.M
)
WRAPPER_SUM = re.compile(r"^distributionSha256Sum=[0-9a-f]{64}$", re.M)
FLAGS = ("dev", "peer", "optional", "devOptional")  # an npm lock entry's place in the tree, which may change at the same version
NPM_SECTIONS = ("dependencies", "devDependencies", "peerDependencies", "optionalDependencies", "overrides")
DEPENDENCY_FILES = (CATALOG, METADATA, LICENCES, NPM_MANIFEST, NPM_LOCK, WRAPPER, *PIP_FILES)
CHECKSUM_FILES = (METADATA, NPM_LOCK, WRAPPER, *PIP_FILES)
TEXT_SUFFIXES = (".kt", ".kts", ".py")  # the files whose comments the script can tell from code
# A comment a tool may read is no descriptive text: `word:` at its start (trace:, type:, justified:, ledger-group:), a TAG-, or a switch.
DIRECTIVE_RE = re.compile(
    r"^(?:#|//|/\*)[\s*-]*(?:[\w-]+:|[A-Z]{3,}-|!)|coding[=:]|@formatter|justified:|gitleaks:allow|trace:"
    r"|(?i:\bno(?:qa|sec|lint|inspection)\b|\b(?:fmt|isort|ruff|mypy|pragma|shellcheck|ktlint)\b)"
)
READ_BY_FOLDER = {"fixtures", "fixture", "testdata"}  # a gate or a test reads what is in such a folder by path or glob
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
# Kind 2, matched on a stub's code tokens joined by one space, a string without a template written as TEXT: nothing here can run.
WORD = r"(?:(?!(?:val|var|by|fun|class|object|interface)\b)\w+|@ Composable|[.,:<>?*-]) "  # of a signature: no "=" and no brace
PART = rf"(?:{WORD}|[()] )"
GROUP = rf"\( (?:{WORD}|\( (?:{WORD})*\) )*\) "  # a function type, one level of parentheses inside it
STUB_BODY = rf"(?:= TODO \( (?:{chr(0)} )?\) |= Unit |\{{ (?:TODO \( (?:{chr(0)} )?\) )?\}} )"
MODIFIER = r"(?:(?:private|internal|public|protected|suspend|sealed|data|@ Composable) )*"
STUB_FUN = rf"{MODIFIER}fun (?:< (?:{WORD})*> )?(?:[\w<>,?. ]*?\. )?(\w+) \( (?:{PART})*"
STUB_TYPE = rf"{MODIFIER}(?:class|interface|object) (\w+) (?:\( (?:va[lr] |{WORD}|{GROUP})*\) )?"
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
        if value == "\0":  # written as an escape, it would stand for any version
            raise ValueError("a NUL character as a version")
        return "\0" if isinstance(value, str) and pattern.fullmatch(value) else value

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


def resolve(packages: Mapping[str, Any], key: str, name: str) -> str | None:
    """Where in the lock the package at `key` would load `name` from, its own node_modules or a parent's; None when the lock has none."""
    while True:
        if (path := f"{key}/node_modules/{name}" if key else f"node_modules/{name}") in packages:
            return path
        if not key:
            return None
        key = key.rpartition("/node_modules/")[0]


def needed(entry: Mapping[str, Any]) -> set[str]:
    """The names a lock entry asks to have installed: every section but "overrides", and no optional peer."""
    optional = {n for n, meta in entry.get("peerDependenciesMeta", {}).items() if meta.get("optional")}
    return {n for section in NPM_SECTIONS[:4] for n in entry.get(section, {}) if section != "peerDependencies" or n not in optional}


def reached(packages: Mapping[str, Any]) -> set[str]:
    """The lock entries that loading from the root leads to: an entry that only itself, or another that nothing loads, asks for is none."""
    found, todo = {""}, [""]
    while todo:
        key = todo.pop()
        for name in needed(packages.get(key, {})):
            if (path := resolve(packages, key, name)) is not None and path not in found:
                found.add(path)
                todo.append(path)
    return found


def unflagged(entry: Mapping[str, Any]) -> dict[str, Any]:
    return {k: v for k, v in entry.items() if k not in FLAGS}


def from_registry(before: str, after: str) -> None:
    """An npm lock keeps its root but for versions and every dependency it had installed; every package it gains is one the root reaches (a
    bumped package's own dependencies are not checked against the registry), and every one it gains or changes comes from the registry, under
    the name it is installed as, with its checksum. A version it already had of a package differs only in FLAGS, wherever the lock puts it."""
    a, b = json.loads(before), json.loads(after)
    old, new = a["packages"], b["packages"]
    roots = [without_versions(NPM_MANIFEST, json.dumps(x.get("", {}))) for x in (old, new)]
    if roots[0] != roots[1] or {**a, "packages": 0} != {**b, "packages": 0}:
        raise Unproven(f"{NPM_LOCK} changes more than versions at its root")
    had: dict[tuple[str, Any], list[dict[str, Any]]] = {}  # (name, version) -> what the old lock says of it
    for key, entry in old.items():
        had.setdefault((entry.get("name") or key.rsplit("node_modules/", 1)[-1], entry.get("version")), []).append(unflagged(entry))
    loaded = reached(new)
    for key, entry in new.items():
        for name in needed(entry):
            if resolve(old, key, name) is not None and resolve(new, key, name) is None:
                raise Unproven(f"{NPM_LOCK}: {name}, which {key or 'the root'} needs, is gone")
        prior = old.get(key)
        if not key or entry == prior:
            continue
        if not prior and key not in loaded:
            raise Unproven(f"{NPM_LOCK}: nothing needs the new {key}")
        name = (prior or {}).get("name") or key.rsplit("node_modules/", 1)[-1]  # an alias keeps the name it had
        same = had.get((name, entry.get("version")))
        if same and unflagged(entry) not in same:
            raise Unproven(f"{NPM_LOCK}: {key} changes at the same version")
        version = str(entry.get("version"))  # checked, or it could be a path to another package's tarball
        url = re.escape(f"https://registry.npmjs.org/{name}/-/{name.rsplit('/', 1)[-1]}-{version}.tgz") if VERSION_RE.fullmatch(version) else "(?!)"
        if not (re.fullmatch(url, str(entry.get("resolved"))) and str(entry.get("integrity")).startswith("sha512-")):
            raise Unproven(f"{NPM_LOCK}: {key} is not the registry's own package")


def pinned_bump(path: str, before: str, after: str) -> None:
    """A pip requirements file or the wrapper's properties: the same text but for versions and their checksums; a checksum changes only with its
    version (a version with a stale checksum passes: the download fails on it).
    A version or checksum becomes "\\0" in the compared text, which neither side may hold itself."""
    if before == after or "\0" in before + after:
        raise Unproven(f"{path} has no change of text, or a NUL character")
    if path == WRAPPER:
        shapes = [WRAPPER_SUM.sub("\0", WRAPPER_URL.sub("\\1\0\\3", x)) for x in (before, after)]
        if shapes[0] != shapes[1] or WRAPPER_URL.findall(before) == WRAPPER_URL.findall(after):
            raise Unproven(f"{path} changes more than the Gradle version and its checksum")
        return
    old, new = (PIP_PIN.sub(lambda m: m[1] + ("\0\0" if m[3] else "\0"), x) for x in (before, after))
    pins = (PIP_PIN.findall(x) for x in (before, after))
    if old != new or any(was[1] == now[1] and set(was[2].split()) != set(now[2].split()) for was, now in zip(*pins, strict=True)):
        raise Unproven(f"{path} changes more than versions and their hashes")


def prove_file(f: File, read: Read) -> None:
    """The change of one file is a change of versions, locks, checksums or licence lines only, or of formatting and comments only."""
    path = f["filename"]
    if f.get("status") != "modified":
        raise Unproven(f"{path} is {f.get('status') or 'of no known status'}, not modified")
    if path not in DEPENDENCY_FILES:
        if not path.endswith(TEXT_SUFFIXES):
            raise Unproven(f"{path} is no version, lock, checksum or licence-list file, and no Kotlin or Python file")
        return text_only(path, read(path, False), read(path, True))
    if path == WRAPPER or path in PIP_FILES:
        return pinned_bump(path, read(path, False), read(path, True))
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
    if re.search(r'\$\$+"|\A\ufeff?#!', text):
        raise Unproven("a multi-dollar string or a shebang line is not read")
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


def declared_names(path: str, text: str) -> set[str]:
    """The names by which other files could use a deleted Kotlin or Python file."""
    name = path.rsplit("/", 1)[-1]
    stem = name.rsplit(".", 1)[0]
    if path.endswith(".py"):
        if name in ("__init__.py", "__main__.py", "conftest.py", "setup.py", "sitecustomize.py", "usercustomize.py") or "__main__" in text:
            raise Unproven(f"{path} can run without being imported")
        return {stem}  # an import or a path names a Python file by its stem
    if not path.endswith(".kt"):
        raise Unproven(f"{path}: only Kotlin and Python files can be proven unused")
    return kotlin_declarations(path, text) | {stem + "Kt"}  # what Java calls the file's top level; the file name itself is no symbol


def tested_file(path: str) -> str:
    """The code file a Kotlin test file is named after ("" for none)."""
    m = re.fullmatch(r"(.*)src/(?:test|androidTest)/(.*?)Tests?\.kt", path)
    return f"{m.group(1)}src/main/{m.group(2)}.kt" if m else ""


def unused_deletion(files: Sequence[File], kind_of: Callable[[str], str], read: Read, search: Search) -> str:
    """`files` are the commit's files that are no document: all deleted, and nothing left uses them. Returns the kind, as text."""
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
    if by_folder := [p for p in texts if READ_BY_FOLDER & set(p.split("/")[:-1])]:
        raise Unproven(f"{by_folder[0]} is read by its folder, so it can be in use with no mention of a name")
    names = {p: declared_names(p, texts[p]) for p in code}
    wanted = set().union(*names.values())
    for path in (p for p in texts if p not in code):
        if not path.endswith(".kt"):
            raise Unproven(f"{path}: only a Kotlin test can be read")
        if (subject := tested_file(path)) not in names:
            raise Unproven(f"{path} does not go with the code it tests: no deleted file has its name")
        package = re.search(r"^package ([\w.]+)", texts[subject], re.M)
        try:
            wanted |= deleted_tests.test_names(path, kotlin_tokens(texts[path])[0], names[subject], package.group(1) if package else "")
        except deleted_tests.Refused as e:
            raise Unproven(f"{path} {e}") from e
    if used := search(sorted(wanted)):
        raise Unproven(f"{used[0]} still mentions a deleted name")
    return "kind 3 (unused code deleted with its tests)" if len(code) < len(texts) else "kind 3 (unused code deleted)"


def stub_names(path: str, text: str) -> set[str]:
    """The top-level names of a Kotlin file in the app's package of its folder that declares only types and functions with empty bodies;
    Unproven for anything else."""
    if not all(x.replace("\t", " ").isprintable() for x in text.split("\n")):  # Kotlin ends a line at a lone `\r` too, kotlin_tokens does not
        raise Unproven(f"{path} has an unprintable character")
    words: list[str] = []
    quote = ""
    for token in (t for t in kotlin_tokens(text)[0] if t not in (" ", "\n")):
        if quote and "$" in token:
            raise Unproven(f"{path} has a string template")
        if quote:
            quote = "" if token == quote else quote
        elif token in ('"', '"""'):
            quote = token
            words.append(TEXT)
        else:
            words.append(token)
    for before, word, after in zip(["", *words], words, [*words[1:], ""], strict=False):  # a name of its own would take over an empty body
        if word == "TODO" and before not in ("=", "{") or word == "Unit" and (after == ":" or before in (".", *DECLARING)):
            raise Unproven(f"{path} declares or imports another {word}")
    code = "".join(f"{w} " for w in words)
    at, names, inside = 0, set[str](), list[str]()  # the open types, "interface" or not

    def take(pattern: str) -> re.Match[str] | None:
        nonlocal at
        m = re.compile(pattern).match(code, at)
        at = m.end() if m else at
        return m

    # In another package it could take a library class's place, which no search for its name shows.
    folder = re.match(r"(?:(?!src/)[^/]+/)*src/main/(?:kotlin|java)/(dk/bjarkebjarke/tally(?:/\w+)*)/[^/]+$", path)
    if not folder or not take("package " + folder.group(1).replace("/", r" \. ") + r" (?!\. )"):
        raise Unproven(f"{path} is not in the app's package of its folder")
    while take(r"import (?:\w+ \. )*\w+ "):
        pass
    while at < len(code):
        depth = len(inside)
        abstract = rf"|(?=fun |\}} |{MODIFIER}fun )" if inside[-1:] == ["interface"] else ""
        if m := take(rf"{STUB_FUN}(?:{STUB_BODY}{abstract})"):
            names |= set() if depth else {m.group(1)}
        elif m := take(rf"{STUB_TYPE}(\{{ )?"):
            names |= set() if depth else {m.group(1)}
            inside += ["interface" if " interface " in f" {m.group()}" else "class"] * bool(m.group(2))
        elif inside and take(r"\} "):
            inside.pop()
        else:
            raise Unproven(f"{path} is more than empty stubs at: {code[at : at + 60].strip()}")
    if inside:
        raise Unproven(f"{path} has a type that is not closed")
    return names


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
        return unused_deletion(code, kind_of, read, search)
    for f in code:
        prove_file(f, read)
    dropped = any(f["filename"] == METADATA and any("<sha" in x for x in changed_lines(f)[0]) for f in files)
    if dropped and tomllib.loads(read(CATALOG, False)) == tomllib.loads(read(CATALOG, True)):
        raise Unproven(f"{METADATA} replaces or drops a checksum and no version changes")
    kinds = {"kind 1 (dependency update)" if f["filename"] in DEPENDENCY_FILES else "kind 4 (formatting and comments)" for f in code}
    return " and ".join(sorted(kinds)) or "kind 1 (dependency update)"
