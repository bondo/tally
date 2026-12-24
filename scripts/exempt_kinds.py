"""The kinds of commit that need no failing test first (ORCHESTRATION §2.0, M2-219), proven from a diff; approve_facts.py calls it.
It fails closed: what it cannot prove raises Unproven, and an approver may then apply the rule by hand.
Kind 1: only version, lock, checksum and licence-list values differ.
Kind 3: whole Kotlin or Python files are deleted, no file left mentions a name they declared, and a deleted test exercises a deleted file.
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
import sys
import tokenize
import tomllib
from collections.abc import Callable, Iterator, Mapping, Sequence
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
DIRECTIVE_RE = re.compile(r"^(?:#|//|/\*)[\s*-]*(?:[\w-]+:|[A-Z]{3,}-|!)|coding[=:]|@formatter|\bno(?:qa|sec|lint|inspection)\b|\b(?:fmt|isort|ruff|mypy|pragma|shellcheck)\b")
PLAIN_ANNOTATIONS = ("Composable", "Deprecated", "JvmInline", "OptIn", "Suppress")  # Kotlin annotations that register nothing
DECLARING = ("class", "object", "interface", "fun", "val", "var", "typealias")
TEXT = "\0"  # marks the inside of a string in kotlin_tokens, so that a "{" or "@" in it is not read as code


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


def kotlin_tokens(text: str) -> tuple[list[str], list[str]]:
    """(code, comments) of Kotlin source. Code is a token list: strings verbatim, a run of spaces one " " and a run of line breaks one "\\n",
    so that indentation, blank lines and comments leave it equal, and a split or joined line does not."""
    if re.search(r'\$\$+"', text):
        raise Unproven("a multi-dollar string is not read")
    code: list[str] = []
    comments: list[str] = []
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
            comments.append(token)
            space(" ")
        elif text.startswith("/*", i):
            start, depth = i, 0
            while depth or i == start:
                if not (part := take(r"/\*|\*/|(?:(?!/\*|\*/).)+")):
                    raise Unproven("a block comment is not closed")
                depth += {"/*": 1, "*/": -1}.get(part, 0)
            comments.append(text[start:i])
            # Whether such a comment ends the line is not for this script to say, unless a real line break is beside it.
            if "\n" in comments[-1] and code and code[-1] != "\n" and not re.compile(r"[ \t\r]*(\n|$)").match(text, i) and "\n" not in code[-2:]:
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
            token = take(r"'(?:\\[^'\n]+|[^'\\\n])'|`[^`\n]*`|\w+|.")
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


def comments_read(path: str, text: str) -> tuple[Any, list[tuple[str, str]]]:
    """(what the file means without comments and layout, its comments a tool may read, each with the line it is on)."""
    lines = text.split("\n")
    if path.endswith(".py"):
        try:
            meaning: Any = ast.dump(ast.parse(text))
            tokens = tokenize.generate_tokens(io.StringIO(text).readline)
            found = [(t.string, t.start[0] - 1) for t in tokens if t.type == tokenize.COMMENT]
        except (SyntaxError, ValueError, tokenize.TokenError) as e:
            raise Unproven(f"{path} cannot be parsed ({type(e).__name__})") from e
    else:
        meaning, comments = kotlin_tokens(text)
        found, at = [], 0
        for comment in comments:
            at = text.index(comment, at)
            found.append((comment, text.count("\n", 0, at)))
            at += len(comment)
    # A shebang and an encoding line also count by where they stand.
    return meaning, [(c, f"{n if n < 2 and c.startswith('#') else ''} {lines[n].strip()}") for c, n in found if DIRECTIVE_RE.search(c)]


def text_only(path: str, before: str, after: str) -> None:
    (old, old_read), (new, new_read) = comments_read(path, before), comments_read(path, after)
    if old != new:
        raise Unproven(f"{path} changes more than formatting and comments")
    if old_read != new_read:
        raise Unproven(f"{path} changes a comment that a tool may read, or the line it is on")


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
    depth, private = 0, False
    for i, token in enumerate(code):
        depth += (token in ("{", "(", "[")) - (token in ("}", ")", "]"))
        private = private or token == "private"
        if depth or token not in DECLARING or code[i - 1 : i] == [":"] or code[i + 1 : i + 2] in ([":"], ["interface"]):
            continue
        j, angle, name = i + 1, 0, ""
        while j < len(code) and (angle or code[j] not in ("(", ":", "=", "{", "by")):
            angle += (code[j] == "<") - (code[j] == ">")
            if not angle and re.fullmatch(r"\w+|`.*`", code[j]):
                name = code[j].strip("`")
                if token not in ("fun", "val", "var") or code[j + 1 : j + 2] not in (["."], ["<"], ["?"]):
                    break
            j += 1
        if not name:
            raise Unproven(f"{path} has a declaration the script cannot read")
        if not private:
            names.add(name)
        private = False
    return names


def kotlin_test_uses(path: str, text: str, deleted: set[str]) -> None:
    """Every test function mentions a deleted name, directly or through a property or function of the file that does."""
    code = [t for t in kotlin_tokens(text)[0] if t not in (" ", "\n")]
    starts = [i for i, t in enumerate(code) if t in ("fun", "val", "var")]
    members = [code[a:b] for a, b in zip(starts, [*starts[1:], len(code)], strict=False)]
    heads = [code[a:b] for a, b in zip([0, *starts], starts, strict=False)]  # what precedes each member: its annotations
    tests = [m for head, m in zip(heads, members, strict=True) if any(a == "@" and b.endswith(("Test", "Property")) for a, b in zip(head, head[1:]))]
    used = set(deleted)
    while more := {m[1].strip("`") for m in members if len(m) > 1 and used & set(m[2:])} - used:
        used |= more
    if not tests or not all(used & set(m[2:]) for m in tests):
        raise Unproven(f"{path}: not every test in it can be read as a test of the deleted code")


def python_test_uses(path: str, text: str, deleted: set[str]) -> None:
    """The test imports nothing of ours but deleted files, names no other script, and every test function mentions a deleted one."""
    try:
        nodes = list(ast.walk(ast.parse(text)))
    except (SyntaxError, ValueError) as e:
        raise Unproven(f"{path} cannot be parsed ({type(e).__name__})") from e

    def words(node: ast.AST) -> Iterator[str]:
        for n in ast.walk(node):
            yield from [getattr(n, "id", None) or getattr(n, "attr", None) or ""]

    used = set(deleted)
    for node in nodes:
        if isinstance(node, ast.Import | ast.ImportFrom):
            modules = [node.module or ""] if isinstance(node, ast.ImportFrom) else [a.name for a in node.names]
            for module in (m.split(".")[0] for m in modules):
                if module in ("importlib", "runpy") or module not in deleted | sys.stdlib_module_names:
                    raise Unproven(f"{path} imports {module or 'by a relative path'}, which is not deleted")
            used |= {a.asname or a.name for a in node.names if set(modules) & deleted}
        elif isinstance(node, ast.Constant) and isinstance(node.value, str):
            if other := [x for x in re.findall(r"([\w-]+)\.(?:py|sh)\b", node.value) if x not in deleted]:
                raise Unproven(f"{path} names another script, {other[0]}")
    functions = [n for n in nodes if isinstance(n, ast.FunctionDef | ast.AsyncFunctionDef)]
    while True:
        more = {f.name for f in functions if used & set(words(f))}
        more |= {w for n in nodes if isinstance(n, ast.Assign) and used & set(words(n.value)) for t in n.targets for w in words(t)}
        if not (more := more - used - {"", "self"}):
            break
        used |= more
    tests = [f for f in functions if f.name.startswith("test")]
    if not tests or not all(used & set(words(f)) for f in tests):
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
    """The code file a test file is named after ("" for none)."""
    if m := re.fullmatch(r"(.*)src/(?:test|androidTest)/(.*?)Tests?\.kt", path):
        return f"{m.group(1)}src/main/{m.group(2)}.kt"
    m = re.fullmatch(r"(.*?)(?<![^/])test_(\w+\.py)", path)
    return m.group(1) + m.group(2) if m else ""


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
        if (subject := tested_file(path)) not in names:
            raise Unproven(f"{path} does not go with the code it tests: no deleted file has its name")
        stem = path.rsplit("/", 1)[-1].rsplit(".", 1)[0]
        if path.endswith(".py"):
            python_test_uses(path, texts[path], names[subject])
        else:
            kotlin_test_uses(path, texts[path], names[subject] | {subject.rsplit("/", 1)[-1].removesuffix(".kt")})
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
