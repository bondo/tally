#!/usr/bin/env python3
"""The approver's mechanical facts as PASS/FAIL lines, and the record line with a checked session id (M1-233; candidate 4 of
docs/proposals/scripts-over-agents.md). It reads and prints; it never merges, posts or edits anything.

`big-pr` with its owner record lets the size pass in either mode (7710221310); a compile stub in the failing-test commit counts as
test-first (7688187519 item 1), as does a test-only dependency added with its first test (7804682580); more in ORCHESTRATION §2.0;
a deferral matches only a follow-up whose `**Source:** PR #N` line names this PR (M1-247).

Per PR (agents/prompts/approver.md): item 1 head, item 3 size and test-first order, item 5 required checks, item 6
a `veto #N` comment (its first line) on the state issues, and the shape facts of item 4 (the last round: its kind, its range, whether it covers the
head, findings above nit still open; each deferral: its issue, labels and `decision` comment). Items 2 (scope) and 4 (the quality of the
last round) stay with the approver: INFO lines are facts to read, not verdicts, and PASS on every line is not an approval.

Head and checks are merge_ready.py's own functions (imported, not copied). The size is counted with the CI diff guard's
pathspec (SIZE_EXCLUDES is pr_size.EXCLUDES, which guards.sh runs), over the PR files API (additions + deletions).

--low-risk (owner decision 7680868799 item 1, #884): the orchestrator's own record. Items 2 and 4 become PASS/FAIL facts too: every owner-only path is
low-risk and passes general's content checks, no risk:high or area label, the last round covers the head with nothing above nit open, goldens have
their label and note, and each new task row is named by a round (an existing row may only flip an agent task todo to done).
A FAIL or exit 2 sends the PR to the approver.

Usage:
  python3 -I scripts/approve_facts.py --pr N --sha S [--pr M --sha T ...] [--state-issue N] [--low-risk] [--record SESSION_ID]
  --state-issue N  the state issue named in the spawn message, searched for a veto in addition to the ones found by their label
  --record ID      also print `batch approval: #N@sha, ... (approver session ID)` listing the PRs with no FAIL. ID must be `session_<x>` and, when
                   CLAUDE_CODE_REMOTE_SESSION_ID is `cse_<x>`, the same <x> (the session's own id, never the implementer's); else nothing is printed.
                   --low-risk: `(orchestrator session ID, low-risk approval, 7680868799, approve_facts.py PASS)`, the low-risk form merge_ready accepts.
Exit status: 0 no FAIL, 1 a FAIL line, 2 bad usage, a bad record id or an API problem (`PROBLEM: ...` on stderr).
"""

from __future__ import annotations

import argparse
import base64
import fnmatch
import os
import re
import sys
import tomllib
from collections import Counter
from collections.abc import Callable, Mapping, Sequence
from concurrent.futures import ThreadPoolExecutor
from functools import partial
from pathlib import Path
from typing import Any, Protocol, TextIO
from urllib.parse import quote

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import defer  # noqa: E402  # justified: must follow the sys.path insert above
import exempt_kinds  # noqa: E402  # justified: must follow the sys.path insert above
import findings  # noqa: E402  # justified: must follow the sys.path insert above
import gh_pages  # noqa: E402  # justified: must follow the sys.path insert above
import label_notes  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import pr_size  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above
from label_notes import golden_note  # noqa: E402  # justified: must follow the sys.path insert above

Search = Callable[[str, Sequence[str]], Sequence[str]]  # (commit, names) -> the files at it that mention one of the names
SIZE_LIMIT = 500  # counted lines; the plan is about 400 and a PR above 500 is split before its first review round (REVIEW.md, implementer prompt)
SIZE_EXCLUDES = pr_size.EXCLUDES  # one pathspec: scripts/pr_size.py, which guards.sh runs (M1-237)
WIRING = ("scripts/verify.sh", ".github/workflows/")  # the failing test's wiring may sit in the test commit
TEST_SUFFIXES = ("Test.kt", "Tests.kt", "_test.py", "_test.go", ".test.ts", ".test.js")
TEST_DIRS = {"test", "tests", "androidTest"}
TEST_SET_RE = re.compile(r"(?:test|androidTest)(?:[A-Z]\w*)?")  # testDebug too: the Android plugin allows no build type or flavor of such a name
TEST_MODULE = "processdeath/"  # a com.android.test module: its tests are in src/main, told by their names
BUILD_FILE, CATALOG, METADATA = "build.gradle.kts", "gradle/libs.versions.toml", "gradle/verification-metadata.xml"
# 7804682580 (ORCHESTRATION §2.0): the only lines an added test-only dependency brings, each matched whole.
TEST_DEPENDENCY_RE = re.compile(
    r"\s*(testImplementation|androidTestImplementation)"
    r'\((?:libs\.([\w.]+)|platform\(libs\.([\w.]+)\)|project\("[\w:-]+"\)|testFixtures\(project\("[\w:-]+"\)\))\)\s*(?://.*)?'
)
# §2.0 kind 2: the same lines, or those of a new library the production code gets.
LIBRARY_LINE_RE = re.compile(TEST_DEPENDENCY_RE.pattern.replace("(testImplementation|", "(implementation|api|testImplementation|"))
# No `_` in the alias: Gradle reads zxing_core as zxing-core, so the new line would silently replace that library where the app uses it.
LIBRARY_RE = re.compile(
    r'([A-Za-z0-9-]+)\s*=\s*\{\s*(?:module\s*=\s*"[\w.:-]+"|group\s*=\s*"[\w.-]+"\s*,\s*name\s*=\s*"[\w.-]+")'
    r'(?:\s*,\s*version(\.ref)?\s*=\s*"([\w.+-]+)")?\s*\}\s*(?:#.*)?'
)
VERSION_RE = re.compile(r'([\w-]+)\s*=\s*"[\w.+-]+"\s*(?:#.*)?')
SESSION_RE = re.compile(r"session_[A-Za-z0-9]+")
PROTECTED = ("security-rules", "sync-merge", "release")  # FOLLOW-UPS 2: such a deferral carries `owner-ok` and `area:<area>`, a major one `owner-ok`
WORKERS = 8  # concurrent commit lookups of one PR
LOW_RISK_NOTE = "orchestrator session {}, low-risk approval, 7680868799, approve_facts.py PASS"
# A veto comment's first line: `veto #A, #B`; also `veto PR #A`, `veto of #A`, `, and` and `or` (#888).
VETO_RE = re.compile(r"[\W_]*veto(?:\W+of\b)?\W*((?:(?:PRs?\b\W*)?#\d+(?:\s*(?:,\s*(?:and|or)\b|,|and\b|&|or\b)\s*)?)+)", re.I)


class RecordError(Exception):
    pass


class Api(Protocol):
    """What this script calls on merge_ready.GhApi (and on the tests' fakes)."""

    def get(self, path: str) -> Any: ...
    def _gh(self, args: list[str]) -> str: ...


Fact = tuple[str, str, str, str]  # (item, label, PASS|FAIL|INFO, text)
File = Mapping[str, Any]  # one entry of the PR files API


def all_pages(api: Api, path: str, expected: int | None = None) -> list[Any]:
    """Every item of a list endpoint through the shared page loop; `expected` is the API's own count (M1-253), a mismatch a PageError."""
    return gh_pages.fetch(api._gh, path, expected=expected)  # noqa: SLF001  # justified: the one raw gh call GhApi offers


def excluded(path: str) -> bool:
    return any(fnmatch.fnmatchcase(path, p) if "*" in p else path == p or path.startswith(p + "/") for p in SIZE_EXCLUDES)


def counted_lines(files: Sequence[File]) -> int:
    return sum(f.get("additions", 0) + f.get("deletions", 0) for f in files if not excluded(f["filename"]))


def source_set(path: str) -> str:
    """`main`, `test`, `release` ...: the folder after the first `src/`, which is the module's own; "" outside one. A later `src/test/` or a
    folder `test` below it is a package folder, compiled into that same source set."""
    folder, below, _ = f"/{path}".partition("/src/")[2].partition("/")
    return folder if below else ""


def kind_of(path: str) -> str:
    name, parts = path.rsplit("/", 1)[-1], path.split("/")[:-1]
    if source_set(path) and not TEST_SET_RE.fullmatch(source_set(path)) and not path.startswith(TEST_MODULE):
        return "code"  # shipped, whatever its name says
    if name.startswith("test_") or name.endswith(TEST_SUFFIXES) or TEST_DIRS & set(parts):
        return "test"
    if path.startswith(("docs/", "handoff/")) or name.endswith(".md") or path == "docs/tasks.toml" or path.startswith(WIRING):
        return "doc"  # docs and the wiring of a test are neither the test nor the code
    return "code"


def diff_lines(f: File, sign: str) -> list[str]:
    """The added (`+`) or removed (`-`) lines of a file's patch as the API gives it (hunks only, no file header). A diff line ends at `\\n`
    only: str.splitlines would cut at more, and drop what follows from every check."""
    return [x[1:] for x in (f.get("patch") or "").split("\n") if x.startswith(sign)]


def dependency_file(name: str) -> bool:
    return name in (CATALOG, METADATA) or name.rsplit("/", 1)[-1] == BUILD_FILE


def test_only_dependencies(changed: Sequence[File], line_re: re.Pattern[str] = TEST_DEPENDENCY_RE) -> set[str]:
    """The dependency files among `changed` (one commit's, or the PR's) when together they only add test-only dependencies (7804682580),
    else an empty set. Each added build.gradle.kts line declares a testImplementation or androidTestImplementation dependency, with a test
    of that module and source set in `changed`; each added catalog line is an entry such a line uses; each added verification-metadata line
    is a component or checksum. A removed line, a new file, a patch the API left out or an unprintable character is none of these.
    Not checked: that the test uses the library, and which components the checksums are (transitive ones cannot be told apart).
    build-logic Kotlin and settings.gradle.kts are no dependency files here.
    With LIBRARY_LINE_RE (kind 2) a line may also add a production library, whose catalog entry the change then adds."""
    deps = [f for f in changed if dependency_file(f["filename"])]
    if any(f.get("status") != "modified" or not f.get("patch") or diff_lines(f, "-") for f in deps):
        return set()
    raw = {f["filename"]: diff_lines(f, "+") for f in deps}
    if not all(x.replace("\t", " ").isprintable() for lines in raw.values() for x in lines):  # a `\r` or form feed hides text from a match
        return set()
    added = {name: [x.strip() for x in lines if x.strip()] for name, lines in raw.items()}
    tests = [f["filename"] for f in changed if f.get("status") != "removed" and f["filename"].endswith((".kt", ".java"))]
    aliases, declared, production, defined = set(), False, set(), set()
    for name, lines in added.items():
        if name in (CATALOG, METADATA):
            continue
        for line in lines:
            if "/*" in line or "*/" in line:  # in a comment line too: inside a block comment it would end or open one
                return set()
            if line.startswith("//"):
                continue
            m = line_re.fullmatch(line)
            if not m or m.group(3) and m.group(1) in ("implementation", "api"):  # a production platform moves other libraries' versions
                return set()
            sets = {"testImplementation": ("test",), "androidTestImplementation": ("androidTest",)}.get(m.group(1), ("test", "androidTest"))
            if not any(t.startswith(tuple(f"{name.removesuffix(BUILD_FILE)}src/{x}/" for x in sets)) for t in tests):
                return set()
            declared = True
            aliases.add(m.group(2) or m.group(3))
            production |= {m.group(2) or m.group(3)} if m.group(1) in ("implementation", "api") else set()
    versions, referenced = set(), set()
    for line in (x for x in added.get(CATALOG, []) if not x.startswith("#")):
        if (m := LIBRARY_RE.fullmatch(line)) and re.sub(r"[-_]", ".", m.group(1)) in aliases:
            referenced |= {m.group(3)} if m.group(2) else set()
            defined.add(re.sub(r"[-_]", ".", m.group(1)))
        elif m := VERSION_RE.fullmatch(line):
            versions.add(m.group(1))
        else:
            return set()
    if production - defined or not declared or versions - referenced or not all(exempt_kinds.CHECKSUM_RE.fullmatch(x) for x in added.get(METADATA, [])):
        return set()
    return set(added)


def module_of(library: Any) -> str:
    """group:name of a version catalog's library entry, in any of its forms."""
    if isinstance(library, str):
        return ":".join(library.split(":")[:2])
    return str(library.get("module") or f"{library.get('group')}:{library.get('name')}")


def new_library(changed: Sequence[File], read: exempt_kinds.Read, search: exempt_kinds.Search) -> None:
    """ORCHESTRATION §2.0 kind 2, proven strictly: the commit holds only the lines of a library new to the catalog, tests of the test source
    sets, documents and new src/main files of empty stubs, whose top-level names no other file mentions (a stub could take over a call, as a
    `require` of its own package would). Not checked: that the module was no transitive dependency, that the tests need the library and fail,
    and that the later commit fills the stubs."""
    deps = test_only_dependencies(changed, LIBRARY_LINE_RE)
    if not deps or len(changed) >= exempt_kinds.FILE_LIMIT:
        raise exempt_kinds.Unproven("the dependency lines do not add a new library with a test of its module, or the file list may be cut off")
    try:
        had, has = (tomllib.loads(read(CATALOG, side)).get("libraries", {}) for side in (False, True))
        modules, aliases = {module_of(v) for v in had.values()}, {re.sub(r"[-_]", ".", k) for k in had}  # Gradle reads a_b and a-b as one alias
        if again := [k for k, v in has.items() if k not in had and (module_of(v) in modules or re.sub(r"[-_]", ".", k) in aliases)]:
            raise exempt_kinds.Unproven(f"the catalog already has the module or the alias of {again[0]}: no new library")
    except (ValueError, AttributeError, TypeError) as e:
        raise exempt_kinds.Unproven(f"{CATALOG} cannot be parsed ({type(e).__name__})") from e
    names: set[str] = set()
    for f in changed:
        path = f["filename"]
        if path in deps or path == exempt_kinds.LICENCES:
            removed, added = exempt_kinds.changed_lines(f)  # the whole change, or Unproven
            if path not in deps and (removed or not all(exempt_kinds.LICENCE_RE.fullmatch(x) for x in added)):
                raise exempt_kinds.Unproven(f"{path} does more than add licence lines")
        elif f.get("status") == "added" and source_set(path) == "main" and path.endswith(".kt"):
            names |= exempt_kinds.stub_names(path, read(path, True))
        elif not (
            f.get("status") in ("added", "modified")
            and harmless(f)
            and (source_set(path) in ("test", "androidTest") or "src" not in path.split("/") and kind_of(path) == "doc")
        ):
            raise exempt_kinds.Unproven(f"{path} is no new source file, test, document or dependency file")
    if not names:
        raise exempt_kinds.Unproven("no new source file declares a stub")
    if used := [x for x in search(sorted(names)) if x not in {f["filename"] for f in changed}]:
        raise exempt_kinds.Unproven(f"{used[0]} already mentions a stub's name")


def task_rows(api: Api, repo: str, base: str, sha: str, files: Sequence[File]) -> tuple[list[str], list[str]]:
    """(new ids, problems): the task rows at the merge base and the head, read as merge_ready.tasks_problems reads them; an existing row may only
    change its pr line and flip an agent task from todo to done (R1-02 of #894)."""
    try:
        a, b = ({t["id"]: t for t in tomllib.loads(text).get("task", [])} for text in merge_ready.task_texts(api, repo, base, sha, files))  # type: ignore[no-untyped-call]  # justified: merge_ready is not typed yet
    except (merge_ready.ApiError, KeyError, ValueError, TypeError) as e:
        return [], [f"docs/tasks.toml unreadable at the merge base or the head ({type(e).__name__})"]

    def edited(i: str) -> bool:
        x, y = a[i], b.get(i)
        keep = ("status", "pr")
        return (
            y is None
            or {k: v for k, v in x.items() if k not in keep} != {k: v for k, v in y.items() if k not in keep}
            or x != y
            and (x.get("assignee") == "owner" or x.get("status") != y.get("status") and (x.get("status"), y.get("status")) != ("todo", "done"))
        )

    bad = [i for i in a if edited(i)]
    return sorted(b.keys() - a.keys()), [f"changes existing rows beyond a todo-to-done flip of an agent task: {', '.join(bad)}"] if bad else []


def low_risk_facts(
    api: Api, repo: str, pr: Mapping[str, Any], n: int, sha: str, files: Sequence[File], comments: list[Any], state_comments: list[Any]
) -> list[Fact]:
    """Item 2 as facts for the orchestrator's own record (7680868799): scope and labels (merge_ready.low_risk_scope), goldens and task rows."""
    labels = {x.get("name") for x in pr.get("labels") or []}
    wide = [p for p in merge_ready.low_risk_scope(files, labels) if not p.startswith("labelled")]  # type: ignore[no-untyped-call]  # justified: merge_ready is not typed yet
    try:
        wide += merge_ready.general_content_problems(api, repo, pr["base"]["ref"], sha, files)  # type: ignore[no-untyped-call]  # justified: merge_ready is not typed yet
    except merge_ready.ApiError as e:
        wide.append(f"general's content checks unreadable: {e}")
    bad = merge_ready.low_risk_scope((), labels)  # type: ignore[no-untyped-call]  # justified: merge_ready is not typed yet
    out = [
        (
            "2",
            "low-risk scope",
            "FAIL" if wide else "PASS",
            f"{wide[0]} (the approver's)"
            if wide
            else "every owner-only path is app code, core/testing, a doc that is not a process file, docs/tasks.toml or a golden",
        )
    ]
    out.append(("2", "low-risk labels", "FAIL" if bad else "PASS", f"{bad[0]} (the approver's)" if bad else "no risk:high or area label"))
    goldens = [f["filename"] for f in files if any((x or "").startswith(merge_ready.GOLDENS) for x in (f["filename"], f.get("previous_filename")))]
    notes = [c.get("id") for c in [*state_comments, *comments] if golden_note(c, n, sha)]
    wanted = f"an unedited comment with first line `golden-update: #{n} at {sha[:7]}, round R`"
    why = ([] if "golden-update" in labels else ["no `golden-update` label"]) + ([] if notes else [f"no golden-update note names #{n} at {sha[:7]} ({wanted})"])
    out.append(
        (
            "2",
            "goldens",
            "FAIL" if goldens and why else "PASS",
            "; ".join(why) if goldens and why else f"{len(goldens)} goldens, label and note {notes[0]}" if goldens else "no golden changed",
        )
    )
    names = [n for f in files for n in (f["filename"], f.get("previous_filename")) if n]
    if not any(n == merge_ready.TASKS_TOML or n.startswith(merge_ready.TASKS_DONE) for n in names):
        return out + [("2", "task rows", "PASS", "docs/tasks.toml unchanged")]
    try:
        new, edits = task_rows(api, repo, api.get(f"repos/{repo}/compare/{pr['base']['ref']}...{sha}")["merge_base_commit"]["sha"], sha, files)
    except (merge_ready.ApiError, KeyError, TypeError) as e:
        new, edits = [], [f"the merge base is unreadable ({type(e).__name__})"]
    rounds = [c.get("body") or "" for c in comments if c.get("author_association") == "OWNER" and '"reviewed_range"' in (c.get("body") or "")]
    unnamed = [i for i in new if not any(re.search(rf"(?<![\w.-]){re.escape(i)}(?!\w|\.\d)", b) for b in rounds)]
    why = edits + ([f"new rows no review round names: {', '.join(unnamed)}"] if unnamed else [])
    out.append(("2", "task rows", "FAIL" if why else "PASS", "; ".join(why) or f"new rows named by a review round: {', '.join(new) or 'none'}"))
    return out


def text_at(api: Api, repo: str, path: str, ref: str) -> str:
    try:
        data = api.get(f"repos/{repo}/contents/{quote(path)}?ref={ref}")
        if data.get("encoding") != "base64":  # a file above 1 MB comes without content
            raise ValueError(path)
        return base64.b64decode(data["content"]).decode()
    except (merge_ready.ApiError, KeyError, ValueError, TypeError, AttributeError) as e:
        raise exempt_kinds.Unproven(f"{path} cannot be read at {ref[:7]}") from e


def harmless(f: File) -> bool:
    """A file that may sit beside an exempt commit: a document that runs no check, or a test added or changed; neither moved from code."""
    names = [f["filename"], f.get("previous_filename") or "" if f.get("status") == "renamed" else f["filename"]]
    kinds = {kind_of(n) for n in names}
    return not any(n.startswith(exempt_kinds.WIRING) for n in names) and (kinds == {"doc"} or kinds == {"test"} and f.get("status") != "removed")


def swapped_checksum(files: Sequence[File], proven: Sequence[File]) -> str:
    """Why a merge commit may have swapped a checksum ("" when it cannot): it keeps the shape the proof of a whole file reads, so in a file
    that holds checksums every changed line of the PR must be one that a commit in `proven` changed. The order of the lines is not checked."""
    try:
        for f in (x for x in files if x["filename"] in exempt_kinds.CHECKSUM_FILES):
            for sign, lines in zip("-+", exempt_kinds.changed_lines(f), strict=True):  # a patch the API left out is not an empty one
                seen = Counter(x.strip() for g in proven if g["filename"] == f["filename"] for x in diff_lines(g, sign))
                if Counter(x.strip() for x in lines) - seen:
                    return f"{f['filename']} has a changed line that no commit changes"
    except exempt_kinds.Unproven as e:
        return str(e)
    return ""


def beyond_the_commits(
    api: Api,
    repo: str,
    base: str,
    head: str,
    files: Sequence[File],
    exempt: Sequence[File],
    brought: Sequence[File],
    merged: bool,
    search: exempt_kinds.Search,
) -> str:
    """What the PR changes beyond its proven commits ("" when nothing): a merge commit's own change shows in the PR's files only.
    `exempt` are the files of the commits proven exempt, `brought` the dependency files of the test-only dependencies the commits add."""
    covered = {f["filename"] for f in [*exempt, *brought]}
    try:
        merge_base = api.get(f"repos/{repo}/compare/{base}...{head}")["merge_base_commit"]["sha"] if merged else ""
        rest = [x for x in files if not harmless(x)]
        for f in rest:
            if f["filename"] not in covered:
                return f"the PR's change of {f['filename']} is in no proven commit's own files (a merge commit's?)"
        if merged:

            def read(path: str, after: bool) -> str:
                return text_at(api, repo, path, head if after else merge_base)

            def with_after(text: str, path: str, after: bool) -> str:
                return text if after else read(path, False)

            # The deletions of the whole PR are proven together, against the head; every other file by itself.
            if deleted := [f for f in rest if f.get("status") == "removed"]:
                exempt_kinds.unused_deletion(deleted, kind_of, read, search)
            for f in (x for x in rest if x.get("status") != "removed"):
                # What a test-only commit brought is proven there: the rest of a file that is read is proven without it (M2-219 R1-06).
                name = f["filename"]
                added = Counter(x for g in brought if g["filename"] == name for x in diff_lines(g, "+"))
                if not added or name == METADATA:  # proven from its patch, where those lines pass too: it may be too large to read
                    exempt_kinds.prove_file(f, read)
                    continue
                kept = []
                for x in read(name, True).split("\n"):
                    if added[x]:
                        added[x] -= 1
                    else:
                        kept.append(x)
                if (text := "\n".join(kept)) != read(name, False):
                    exempt_kinds.prove_file(f, partial(with_after, text))
    except (exempt_kinds.Unproven, merge_ready.ApiError, KeyError, TypeError) as e:
        return f"the PR's whole change is not proven, with a merge commit in it ({e})"
    return ""


def search_checkout(sha: str, names: Sequence[str]) -> list[str]:
    return exempt_kinds.git_search(HERE.parent, sha, names)


def test_first(api: Api, repo: str, commits: Sequence[Mapping[str, Any]], files: Sequence[File], base: str, head: str, search: Search) -> tuple[str, str]:
    """(status, text): the first commit that changes code comes after a commit that changes a test (update-branch merges skipped). Owner decision
    7688187519 item 1 on #910: a failing-test commit may also add a compile stub, so a commit that changes tests and code counts when a later commit
    changes code again (the real code follows); a code-only commit, or a test-and-code commit with no later code commit, still fails.
    Owner decision 7804682580: the build files of a test-only dependency added with its test are no code (test_only_dependencies), and a
    commit that changes tests and a dependency file in any other way is no stub unless it is proven kind 2 (new_library; a harmless edit there
    takes an RA6 exception).
    A commit proven one of ORCHESTRATION §2.0's kinds needs no test and counts as none; nor does a commit that only removes one."""
    if not any(kind_of(f["filename"]) == "code" for f in files):
        return "PASS", "no code file in the PR"
    own = [c for c in commits if len(c.get("parents", [])) <= 1]
    with ThreadPoolExecutor(max_workers=min(WORKERS, len(own) or 1)) as pool:  # #1021: one GET per commit, side by side, in commit order
        changes = list(pool.map(lambda c: api.get(f"repos/{repo}/commits/{c['sha']}").get("files", []), own))
    test_only = [test_only_dependencies(fs) for fs in changes]
    names = [[f["filename"] for f in fs if f["filename"] not in t] for fs, t in zip(changes, test_only, strict=True)]
    kinds = [{kind_of(n) for n in ns} for ns in names]

    def reader(i: int) -> exempt_kinds.Read:
        sha, parents = own[i]["sha"], own[i].get("parents") or [{}]
        return lambda path, after: text_at(api, repo, path, sha if after else str(parents[0].get("sha")))

    def prove(i: int) -> tuple[str, str]:
        """(the kind of commit `i`, "") or ("", why it is none)."""
        try:
            return exempt_kinds.prove(changes[i], kind_of, reader(i), lambda names: search(own[i]["sha"], names)), ""
        except exempt_kinds.Unproven as e:
            return "", str(e)

    seen_test = False
    exempt: list[int] = []
    taken: list[str] = []  # "<sha> is kind N (...)" of each exempt commit
    for i, c in enumerate(own):
        wrote_test = any(kind_of(f["filename"]) == "test" and f.get("status") != "removed" for f in changes[i])
        label, why = prove(i) if "code" in kinds[i] and not seen_test else ("", "")
        if label:
            exempt.append(i)
            taken.append(f"{c['sha'][:7]} is {label}")
        elif "code" in kinds[i]:
            code = next(n for n in names[i] if kind_of(n) == "code")
            if seen_test:
                return "PASS", f"a test commit comes before the first code commit {c['sha'][:7]}{'; '.join(['', *taken])}"
            if wrote_test and any("code" in kinds[j] and not prove(j)[0] for j in range(i + 1, len(own))):
                if other := [n for n in names[i] if dependency_file(n)]:  # fail closed: no list of the forms a dependency takes
                    try:
                        new_library(changes[i], reader(i), partial(search, c["sha"]))
                    except exempt_kinds.Unproven as e:
                        by_hand = f"nor proven kind 2 of ORCHESTRATION §2.0 ({e}): an approver may apply the rule by hand"
                        return "FAIL", f"commit {c['sha'][:7]} changes tests and {other[0]} beyond a test-only dependency: no compile stub; {by_hand}"
                    return "PASS", (
                        f"commit {c['sha'][:7]} is kind 2 (new library with its tests and empty stubs); a later commit brings the behaviour "
                        f"(that the tests need the library and fail, and that it fills the stubs, is not checked){'; '.join(['', *taken])}"
                    )
                return "PASS", (
                    f"commit {c['sha'][:7]} changes tests and a compile stub ({code}); the real code follows in a later commit "
                    "(7688187519 item 1: read it as a stub)"
                )
            by_hand = f"nor proven a kind of ORCHESTRATION §2.0 ({why}): an approver may apply the rule by hand"
            return "FAIL", f"commit {c['sha'][:7]} changes code ({code}) with no earlier commit that changes a test, {by_hand}"
        seen_test = seen_test or (wrote_test and not label)
    pr_level = test_only_dependencies(files)  # a merge commit's own change shows here only
    rest = [f for f in files if f["filename"] not in pr_level]
    proven = [f for i in exempt for f in changes[i]]
    brought = [f for fs, t in zip(changes, test_only, strict=True) for f in fs if f["filename"] in t]
    # Over all the PR's files: what a test-only dependency takes out of `rest` may hold a checksum of the merge commit's own.
    if len(own) < len(commits) and (proven or brought) and (problem := swapped_checksum(files, [*proven, *brought])):
        return "FAIL", f"the PR's whole change is not proven, with a merge commit in it ({problem})"
    if exempt:
        for i in (i for i in range(len(own)) if i not in exempt):
            cut = ["a file list that may be cut off"] * (len(changes[i]) >= exempt_kinds.FILE_LIMIT)
            if other := cut + [f["filename"] for f in changes[i] if f["filename"] not in test_only[i] and not harmless(f)]:
                return "FAIL", f"commit {own[i]['sha'][:7]} also changes {other[0]}, which is no document or test; {', '.join(taken)}"
        if problem := beyond_the_commits(api, repo, base, head, rest, proven, brought, len(own) < len(commits), lambda names: search(head, names)):
            return "FAIL", f"{problem}; {', '.join(taken)}"
        return "PASS", f"no commit needs an earlier test (ORCHESTRATION §2.0): {', '.join(taken)}"
    if any(test_only):
        if other := [f["filename"] for f in rest if kind_of(f["filename"]) == "code"]:
            return "FAIL", f"the PR's change of {other[0]} is more than a test-only dependency and in no commit's own files (a merge commit's?)"
        return "PASS", "besides tests and docs the PR only adds a test-only dependency (7804682580; that the test uses it is not checked)"
    return "FAIL", "no commit changes code or tests the files list shows"


def veto_facts(
    api: Api, repo: str, n: int, since: str | None, state_issue: int | None, cache: dict[int, list[Any]] | None = None
) -> tuple[str, str, list[Any]]:
    """(status, text, comments of the current and previous state issue and of `state_issue`) for PR n, created at `since`. `cache` (a dict kept
    for the run, #1021) holds each state issue's comments once read. State issues that cannot be told are a problem (StateIssueError), never a
    verdict. The older issues searched besides are read for a veto only: their records must not pass an item."""
    cache = {} if cache is None else cache
    found = merge_ready.veto_state_issues(api, repo, since)  # type: ignore[no-untyped-call]  # justified: merge_ready is not typed yet
    given = {state_issue} if state_issue else set()
    issues, record_issues = set(found) | given, set(found[:2]) | given  # found: current, previous, then older ones
    hits: list[str] = []
    texts: list[Any] = []
    for issue in sorted(issues, reverse=True):
        if issue not in cache:
            cache[issue] = all_pages(api, f"repos/{repo}/issues/{issue}/comments", api.get(f"repos/{repo}/issues/{issue}")["comments"])
        for c in cache[issue]:
            if issue in record_issues:
                texts.append(c)
            if (m := VETO_RE.match(((c.get("body") or "").strip() + "\n").splitlines()[0])) and str(n) in re.findall(r"#(\d+)", m.group(1)):
                hits.append(f"#{issue} comment {c.get('id')}")
    where = ", ".join(f"#{i}" for i in sorted(issues, reverse=True))
    return ("FAIL", f"veto #{n} at {', '.join(hits)}", texts) if hits else ("PASS", f"no veto #{n} on {where}", texts)


def own_links(api: Api, repo: str, n: int, pr: Mapping[str, Any], owner_comments: list[Any]) -> dict[str, str]:
    """findings.deferral_links, keeping only follow-ups whose `**Source:** PR #n` line names this PR (the follow-up template, defer.SOURCE_RE):
    finding ids repeat across PRs (R1-02 of #919 matched #908, which is PR #904's R1-02). The pairs are filtered before the last one per id wins
    (R1-02 of #929). An unreadable issue stays linked, so deferral_facts reports it. A decision comment's `deferrals of #N` header for another
    PR drops its lines before that (#917: the state issue's `deferrals of #894` lines matched #913's R1-01)."""
    seen: dict[str, bool] = {}

    def names_this_pr(_fid: str, issue: str) -> bool:
        if issue not in seen:
            try:
                m = defer.SOURCE_RE.search(api.get(f"repos/{repo}/issues/{issue}").get("body") or "")
                seen[issue] = m is not None and int(m.group(1)) == n
            except merge_ready.ApiError:
                seen[issue] = True
        return seen[issue]

    return findings.deferral_links(pr, owner_comments, names_this_pr, number=n)


def deferral_facts(
    api: Api, repo: str, n: int, pr: Mapping[str, Any], history: list[findings.Round], owner_comments: list[Any], links: dict[str, str]
) -> list[Fact]:
    latest = findings.latest_findings(history)
    out: list[Fact] = []
    for fid in sorted(latest):
        if not findings.is_deferred(latest[fid], fid, links):
            continue
        label, sev, area = f"deferral {fid}", latest[fid].get("severity"), str(latest[fid].get("area") or "").lower()
        if sev == "blocker":
            out.append(("4", label, "FAIL", "a blocker is never deferred (FOLLOW-UPS 2)"))
            continue
        if fid not in links:
            out.append(
                (
                    "4",
                    label,
                    "FAIL",
                    f"deferred but no follow-up issue that names PR #{n} is linked (PR body list or decision comment; its Source line says `PR #{n}`)",
                )
            )
            continue
        issue = links[fid]
        decision = [
            c.get("id")
            for c in owner_comments
            if re.search(r"\bdecision\b", c.get("body") or "", re.I)
            and any(m.group(1) == fid and m.group(2) == issue for m in findings.DEFER_RE.finditer(c["body"]))
        ]
        try:
            names = [x["name"] for x in api.get(f"repos/{repo}/issues/{issue}").get("labels", [])]
        except merge_ready.ApiError as e:
            out.append(("4", label, "FAIL", f"issue #{issue}: {e}"))
            continue
        needed = ["follow-up", f"severity:{sev}", "target:"] + (["owner-ok", f"area:{area}"] if area in PROTECTED else ["owner-ok"] if sev == "major" else [])
        missing = [n for n in needed if not any(x == n or n.endswith(":") and x.startswith(n) for x in names)]
        why = ([f"issue #{issue} lacks label {', '.join(missing)}"] if missing else []) + ([] if decision else ["no `decision` comment names it"])
        out.append(("4", label, "FAIL" if why else "PASS", "; ".join(why) or f"-> #{issue}, labels {', '.join(names)}, decision comment {decision[0]}"))
    return out


def round_facts(
    api: Api, repo: str, n: int, pr: Mapping[str, Any], sha: str, comments: list[Any], state_comments: list[Any], low_risk: bool = False
) -> list[Fact]:
    owner_comments = [c for c in comments + state_comments if isinstance(c, dict) and c.get("author_association") == "OWNER"]
    try:
        history = findings.rounds(comments, strict=True)
    except findings.FindingsError as e:
        return [("4", "round", "FAIL", f"a findings block is malformed: {e}")]
    if not history:
        return [("4", "round", "FAIL" if low_risk else "INFO", "no finished findings round in the PR comments")]
    in_last = [r for r in history if r.round == history[-1].round]
    primary = [r for r in in_last if findings.is_primary(r, r.round)]  # head coverage is the primary reviewer's (7680868799, #937 M2)
    primary = primary or [r for r in in_last if r.role == "design-reviewer"]  # a design PR's delta round has no R id of its own (#246)
    if not primary:
        roles = ", ".join(sorted({r.role for r in in_last}))
        return [("4", "round", "FAIL" if low_risk else "INFO", f"round {in_last[-1].round} has no primary reviewer comment (only {roles})")]
    last = primary[-1]
    try:
        merge_base = api.get(f"repos/{repo}/compare/{pr['base']['ref']}...{sha}")["merge_base_commit"]["sha"]
        kind = "whole-diff" if merge_base.startswith(last.base or "-") else "delta"
    except (merge_ready.ApiError, KeyError, TypeError):
        kind = "kind unknown (merge base unreadable)"
    covers = "covers head" if sha.startswith(last.head or "-") else f"does not cover head (reviewed up to {last.head})"
    latest, links = findings.latest_findings(history), own_links(api, repo, n, pr, owner_comments)
    above = sorted(findings.open_above_nit(latest, links))
    text = f"last round {last.round} ({kind}), range {last.base}..{last.head}, {covers}; verdict {last.verdict}; open above nit: {', '.join(above) or 'none'}"
    ok = sha.startswith(last.head or "-") and not above and not kind.startswith("kind unknown")  # 7680868799: reviewed through the head
    return [("4", "round", ("PASS" if ok else "FAIL") if low_risk else "INFO", text)] + deferral_facts(api, repo, n, pr, history, owner_comments, links)


def facts(
    api: Api,
    repo: str,
    n: int,
    sha: str,
    state_issue: int | None,
    low_risk: bool = False,
    cache: dict[int, list[Any]] | None = None,
    search: Search | None = None,
) -> list[Fact]:
    """[(item, label, PASS|FAIL|INFO, text)] for PR n at the head sha the approver (or, with low_risk, the orchestrator) was given."""
    pr = api.get(f"repos/{repo}/pulls/{n}")
    head = pr["head"]["sha"]
    moved = f", not the {sha[:7]} you were given: a later commit needs a new approval"
    out = [("1", "head", "PASS" if head == sha else "FAIL", f"head is {head[:7]}" + ("" if head == sha else moved))]
    commits = all_pages(api, f"repos/{repo}/pulls/{n}/commits", pr["commits"])
    files = all_pages(api, f"repos/{repo}/pulls/{n}/files", pr["changed_files"])
    veto, veto_text, state_comments = veto_facts(api, repo, n, pr.get("created_at"), state_issue, cache)
    count = counted_lines(files)
    comments = all_pages(api, f"repos/{repo}/issues/{n}/comments", pr["comments"])
    big = any(x.get("name") == "big-pr" for x in pr.get("labels") or []) and (  # the label and its record (§1.1), read by the approver too (7710221310)
        any(label_notes.big_note(c, n) for c in comments)  # on the PR (#1027); or, as recorded before, on a state issue
        or any(c.get("author_association") == "OWNER" and "big-pr" in (b := c.get("body") or "") and re.search(rf"#{n}\b", b) for c in state_comments)
    )
    out.append(
        (
            "3",
            "size",
            "FAIL" if count > SIZE_LIMIT and not big else "PASS",
            f"{count} counted lines (the CI guard's pathspec; limit {SIZE_LIMIT}, plan 400"
            f"{', above it with the `big-pr` label and record' if count > SIZE_LIMIT and big else ''})",
        )
    )
    status, text = test_first(api, repo, commits, files, pr["base"]["ref"], head, search or search_checkout)
    out.append(("3", "test-first", status, text))
    try:
        problems = merge_ready.check_problems(api, repo, pr["base"]["ref"], sha)  # type: ignore[no-untyped-call]  # justified: merge_ready is not typed yet
    except merge_ready.ApiError as e:
        problems = [f"checks of {sha[:7]} unreadable: {e}"]
    out.append(("5", "checks", "FAIL" if problems else "PASS", "; ".join(problems) or "every required check succeeded on the head"))
    out.append(("6", "veto", veto, veto_text))
    rounds = round_facts(api, repo, n, pr, sha, comments, state_comments, low_risk)
    return out + (low_risk_facts(api, repo, pr, n, sha, files, comments, state_comments) if low_risk else []) + rounds


def record_line(entries: Sequence[tuple[int, str]], session: str | None, env_session: str | None, low_risk: bool = False) -> str:
    """`batch approval: #N@sha, ... (approver session ID)`; the id must be session_<x> and, with a cse_<x> environment id, the same x."""
    if not entries:
        raise RecordError("no PR without a FAIL line: no record line")
    if not SESSION_RE.fullmatch(session or ""):
        raise RecordError(f"{session!r} is not a session id of the form session_<x> (the approver's own, not the implementer's)")
    own = re.fullmatch(r"cse_([A-Za-z0-9]+)", env_session or "")
    if own and session != f"session_{own.group(1)}":
        raise RecordError(f"{session} is not this session (CLAUDE_CODE_REMOTE_SESSION_ID says session_{own.group(1)}): a record naming another session is void")
    note = LOW_RISK_NOTE.format(session) if low_risk else f"approver session {session}"
    return f"batch approval: {', '.join(f'#{n}@{sha}' for n, sha in entries)} ({note})"


def main(
    argv: list[str] | None = None,
    api: Api | None = None,
    repo: str | None = None,
    env_session: str | None = None,
    out: TextIO | None = None,
    err: TextIO | None = None,
) -> int:
    out, err = out or sys.stdout, err or sys.stderr
    ap = argparse.ArgumentParser(description="the approver's mechanical facts")
    ap.add_argument("--pr", type=int, action="append", default=[])
    ap.add_argument("--sha", action="append", default=[])
    ap.add_argument("--state-issue", type=int)
    ap.add_argument("--record", metavar="SESSION_ID")
    ap.add_argument("--low-risk", action="store_true", help="the orchestrator's own record (owner decision 7680868799)")
    a = ap.parse_args(argv)
    if not a.pr or len(a.pr) != len(a.sha) or not all(re.fullmatch(r"[0-9a-f]{40}", s) for s in a.sha):
        ap.error("give each --pr N its --sha S (the full 40-character head SHA)")
    env = os.environ.get("CLAUDE_CODE_REMOTE_SESSION_ID") if env_session is None else env_session
    try:
        record_line([(1, "0" * 40)], a.record, env) if a.record is not None else None  # the id is checked before any API call
    except RecordError as e:
        print(f"PROBLEM: {e}", file=err)
        return 2
    try:
        api, repo = api or merge_ready.GhApi(), repo or repo_slug.resolve()
        cache: dict[int, list[Any]] = {}  # the state issues' comments, read once for the whole run (#1021)
        results = [(n, sha, facts(api, repo, n, sha, a.state_issue, a.low_risk, cache)) for n, sha in zip(a.pr, a.sha, strict=True)]
    except (merge_ready.ApiError, gh_pages.PageError, findings.FetchError, KeyError, ValueError) as e:
        print(f"PROBLEM: {type(e).__name__}: {e}", file=err)
        return 2
    for n, sha, fs in results:
        print(f"PR #{n} @ {sha}", file=out)
        for item, label, status, text in fs:
            print(f"  {item} {label}: {status} {text}", file=out)
    clean = [(n, sha) for n, sha, fs in results if not any(f[2] == "FAIL" for f in fs)]
    if a.record is not None and clean:
        print(record_line(clean, a.record, env, a.low_risk), file=out)
        print(
            "(every low-risk fact passed: this line is the record's first line, 7680868799)"
            if a.low_risk
            else "(mechanical facts only: items 2 and 4 are yours to read before you post it)",
            file=out,
        )
    return 0 if len(clean) == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
