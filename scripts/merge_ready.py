#!/usr/bin/env python3
"""Deterministic pre-merge checks for the merge agent (issue 136), then a sha-pinned squash merge.

Usage: python3 -I scripts/merge_ready.py [--wait] [--approval <comment-id>] <N> <sha> <kind>
  kind: working-draft-docs | tasks-sync | dependabot   (the owner-authorized merge-agent kinds)
        general      a PR whose every path is on the allowlist (GENERAL_ALLOW), under the owner's standing authorization (#15 comment 7005366747);
                     fail-closed since #15 comment 7058755858: any other path is owner-only
        owner-batch  any paths, but only a PR the owner's batch approval lists (--approval, the id of that comment on the state issue; D1 and D2 of #229)
  --wait  while required checks are pending or not reported yet, poll them (WAIT_POLL s, up to WAIT_SECONDS) instead of refusing; anything else in the
          first evaluation refuses at once, a lone `unknown` state (below) excepted. The full evaluation runs again when the checks stop pending, and before
          any merge
  GitHub reports mergeable_state `unknown` for some seconds after another merge. While that is the only reason, the full evaluation runs again every
  UNKNOWN_POLL s for at most UNKNOWN_SECONDS, with and without --wait (never past --wait's own limit); then it refuses.

Refuses (exit 1, one reason per line, nothing merged) unless ALL hold:
  * the PR head is exactly <sha>;
  * mergeable_state is `clean` (so the branch is up to date and nothing blocks it), or `unstable` only in the CodeQL case: every other check run is
    success or skipped, no commit status is other than success, the latest codeql.yml run on <sha> succeeded, and the github-advanced-security
    `CodeQL` summary check and the `analyze (...)` runs on <sha> report no new alerts (a queued, unreadable or other-titled summary, a failure or annotations
    refuse; owner decisions #490 7355439423 item 1 and #520 7369209055; see codeql_case_problem);
  * every check the base ruleset requires has a latest run (of the newest workflow run, see newest) with conclusion `success`
    (none configured, missing or pending: refused), and so has
    every job of SLOW_JOBS whether the ruleset names it or not: skipped on a draft is no pass (7956734919);
  * the base is `main` and the API's file and commit lists are complete (it caps them at 3000 and 250);
  * main has not changed, since the merge base of the PR head and main (at or before what its CI saw), any file the PR also changes (a rename's old name and a
    delete count, on either side): "Require branches to be up to date" stays off (DECISIONS MG4), so this is what catches a main that moved under
    a green PR (#742 deleted a script that #735 then used; M1-220). The fix is to merge main into the PR and let CI run; see race_problems.
    One exception (owner decision 7985666043; M2-205): every shared file is one of DOCUMENTS, edited in place on both sides, and DOCUMENT_CHECKS
    pass on git's automatic merge of the head and main's tip; see race_problems;
  * every changed file (a rename's old name too) is inside the kind's allowed paths (general: only the allowlist, see owner_only; owner-batch: any).
    For dependabot, a workflow may only
    re-pin the same actions (nothing added or removed) and gradle-wrapper.properties only a services.gradle.org version;
  * for general and tasks-sync, a change of docs/tasks.toml or docs/tasks-done/ touches only agent tasks' `status` (todo to done) and `pr` lines
    (tasks_problems; an owner task's flip is an owner-batch PR, ORCHESTRATION 4.4);
  * for working-draft-docs and general, a new draft, and a file that carried `not owner-approved` at the base, still opens with the status paragraph
    `Status: working draft ...; not owner-approved (see issue #N).` at the head (structural, not a phrase count; R4-02). A diff with no patch, or an
    empty one, cannot be checked and refuses (R5-01).
  * for dependabot, every new `uses: owner/repo@<sha> # <tag>` pin has a tag comment and its sha equals the commit that tag points to
    in owner/repo (`git ls-remote`, annotated tags dereferenced; R2-06, an imposter or fork commit is refused). A failed lookup refuses (fail closed).
  * for owner-batch, the comment is the owner's account (it cannot tell the person from an agent), unedited and on the current or the previous state
    issue (found by its label, find_state_issues; nothing else, owner decisions #15 7076313976 and 7929668571 item 6), its first non-empty line is
    `batch approval: #N@sha, ...` (only entries and (notes)) and lists this PR once with a sha (7+ hex) of one of its commits; earlier listed PRs are
    merged; the head is that commit or only adds update-branch merges of main (second parent in main) whose tree equals git's automatic merge of their
    two parents (`git merge-tree --write-tree`, no conflicts, run in this checkout after fetching main and pull/N/head, deepening a shallow checkout;
    R1-02 of #245). A hand-resolved conflict, an edit or an extra file in the merge commit refuses (a fresh owner approval is needed). A record whose
    note says low-risk is the orchestrator's own and must carry exactly the one note `approve_facts.py --low-risk` prints when it passes (7680868799),
    or a Dependabot bump's 7412178313 item 2 note; its paths, labels and general's content checks run again. For the first note that script runs
    again too, on the approved commit, and every FAIL line or unreadable answer refuses (M2-297; low_risk_fact_problems).
Otherwise it squash-merges via REST with <sha> pinned (GitHub refuses if the head moved) and the checked title and body as commit text.
After a successful merge it closes, as completed, each issue the PR body names as `Closes #N`, `Fixes #N` or `Resolves #N` (the words GitHub closes
issues for) or as `see #N` on a line of its own, when that issue is open, labelled `follow-up` and not titled `[owner]`
(M1-271; FOLLOW-UPS.md section 7), with a one-line comment naming the PR and the merge commit. Each close is
reported on stdout; a failure to close prints a `warning:` line on stderr and never fails or undoes the merge (exit stays 0).
Exit status: 0 merged, 1 refused (or timed out waiting) or API error, 2 bad usage. REST only (`gh api`), never GraphQL; a call is retried only when `gh`
reports HTTP 429, 500, 502, 503 or 504 (the merge PUT included).
"""

import base64
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import tomllib
import xml.etree.ElementTree as ET  # noqa: N817  # justified: the standard name of this module
from collections.abc import Callable, Collection, Iterable, Mapping, Sequence
from typing import Any, TextIO, cast

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above; the repository comes from one place (M1-85)

BASE = "main"
OWNER = "bondo"  # the repository comes from repo_slug.py; the owner is pinned, as in the wrappers (`git remote set-url` is not denied), a rename keeps it
RETRIES = 5
# Rate limit and server flakes, the merge PUT included: a retry after a lost answer fails because the PR is merged already, it never merges twice.
RETRY_STATUSES = {"429", "500", "502", "503", "504"}
# gh prints `gh: <message> (HTTP 502)` for a JSON error body and a line of its own, `gh: HTTP 502`, for an HTML or empty one (R1-01).
GH_STATUS_RE = re.compile(r"\(HTTP (\d{3})\)|^gh: HTTP (\d{3})$", re.M)
# The state issue holds owner decisions, vetoes and batch approvals. Owner decision 7929668571 item 6: it is the one open issue with this label that
# the owner account opened, and the previous one is the most recently closed such issue (find_state_issues). A rotation changes no file.
STATE_LABEL = "orchestrator-state"
STATE_PAGE, STATE_MAX_PAGES = 100, 20  # items per page of the issues list, and the pages read before the answer counts as truncated
TIME_RE = re.compile(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ")
# --wait: how long to wait for required checks, and the poll interval. A foreground call is cut off at 600 s (#1023), so the script gives up first.
WAIT_SECONDS, WAIT_POLL = 480, 30  # the rest of the 600 s is for the full evaluation before a merge
# M2-291: how long to wait while `mergeable_state is unknown` is the only reason (GitHub computes it for some seconds after a merge), and how often.
UNKNOWN_SECONDS, UNKNOWN_POLL = 60, 5
MERGE_TREE_TIMEOUT = 120  # seconds for one git fetch or merge-tree

Api = Any  # GhApi, the narrower protocol of a caller (approve_facts) or a test's fake
Files = Sequence[Mapping[str, Any]]  # the entries of the PR files API
Resolver = Callable[[str, str], str]  # (owner/repo, tag) -> commit sha
MergeTree = Callable[[str, str], str | None]  # GitMergeTree, or a test's fake
DocsMerge = Callable[[str, str, list[str]], list[str]]
FactsRun = Callable[[int, str], tuple[int, str, str]]  # approve_facts_run
StateIssues = dict[int, tuple[str, Any, Any]]  # number -> (state, closed_at, updated_at)

# An explicit list of working drafts (R3-01): naming, docs/reviews/ and other owner-decided or gate docs are owner-only. A new draft needs an owner merge here.
DOC_PREFIXES = ("docs/milestones/", "docs/product/wireframes/")
DOC_FILES = ("docs/PLAN.md", "docs/product/stories.md", "docs/product/flow.md", "docs/product/rubric.md", "design/tokens.json")
DRAFT_STATUS = "not owner-approved"
TASKS_FILES = ("docs/tasks.toml",)
TASKS_TOML = TASKS_FILES[0]
TASKS_DONE = "docs/tasks-done/"  # M2-303.1.1: finished rows moved out of TASKS_TOML. No kind but owner-batch may change them (GENERAL_ALLOW)
# Owner decision 7985666043 (M2-205): the files a PR may share with newer changes on main and still merge without an update. A closed list, compared as
# written; anything else refuses (race_problems). DOCUMENT_CHECKS do not run the tests that read these files (ORCHESTRATION 7.5 names that limit).
DOCUMENTS = (TASKS_TOML, "docs/PLAN.md")
# The checks of documents: (script beside this one, its arguments; {root} is the merged tree). They run from this checkout of main (clean origin/main,
# which the guard requires), never from the PR's tree, which is only their data.
DOCUMENT_CHECKS = (
    ("tasks.py", ("validate", "--file", "{root}/" + TASKS_TOML)),
    ("docs_check.py", ("--root", "{root}")),
    ("trace_check.py", ("check", "--root", "{root}")),
)
SCRIPTS_DIR = os.path.dirname(os.path.abspath(__file__))
# Kind `general` is fail-closed (owner decision #15 7058755858, replacing ruling 1 of 7019683156): only GENERAL_ALLOW paths may merge as general, and
# these explicit lists, compared casefolded, stay as a second layer inside it: the protected process files (the list of
# scripts/hooks/pretooluse_guard.py PROTECTED, which a test keeps in sync), the wrappers by name anywhere, gate docs and approved product and design docs,
# dependency manifests, licence acceptances, canonical process docs and gradlew.
# The owner's batch approval lifts all of it.
OWNER_ONLY_FILES = {
    f.casefold()
    for f in (
        "CLAUDE.md",
        "REVIEW.md",
        "scripts/guards.sh",
        "scripts/pr_size.py",
        "scripts/test_pr_size.py",
        "scripts/install-hooks.sh",
        "scripts/install_linters.sh",
        "scripts/linters.pins",
        "scripts/merge_ready.py",
        "scripts/test_merge_ready.py",
        "scripts/repo_slug.py",
        "scripts/test_repo_slug.py",
        "scripts/test_process_docs.py",
        "scripts/mark-ready.sh",
        "docs/ORCHESTRATION.md",
        "docs/BRANCH-PROTECTION.md",
        "docs/ANDROID-BEST-PRACTICES.md",
        "docs/FOLLOW-UPS.md",
        "docs/SECURITY.md",
        "docs/orchestrator-state.md",
        "docs/COLLABORATING.md",
        "gradle/verification-metadata.xml",
        "gradlew",
        "gradlew.bat",
        "scripts/test_warnings_gate.py",
        "scripts/test_jdk_release_gate.py",
    )
}  # the last two run through `ci_scope.py selftests` (a test keeps them in sync)
OWNER_ONLY_PREFIXES = tuple(
    p.casefold()
    for p in (
        ".claude/",
        ".github/",
        ".githooks/",
        ".tools/",
        "agents/",
        "scripts/hooks/",
        "docs/reviews/",
        "docs/product/",
        "docs/privacy/",
        "design/",
        "gradle/wrapper/",
        "config/licensee/",
    )
)
OWNER_ONLY_BASENAMES = {
    n.casefold()
    for n in (
        "CODEOWNERS",
        "package.json",
        "package-lock.json",
        "libs.versions.toml",
        "mark-ready.sh",
        "update-branch.sh",
        "CLAUDE.md",
        "CLAUDE.local.md",  # Claude Code loads these as agent instructions in any directory
        ".gitattributes",
        ".mcp.json",
        ".gitleaks.toml",
        ".gitleaksignore",  # R5
        "lint.xml",
        "lint-baseline.xml",
        "ProjectConfig.kt",
        "PackageConfig.kt",
    )
}  # R7: lint, Kotest
REQUIREMENTS_RE = re.compile(r"^requirements[\w.-]*\.txt$")
GENERAL_DRAFT_FILES, GENERAL_DRAFT_PREFIXES = ("docs/plan.md",), ("docs/milestones/",)  # drafts without a sign-off (not design/tokens.json, R3-01)
_SEG = r"[A-Za-z0-9_][A-Za-z0-9_.-]*"  # one path component: no dot-prefix, no "..", no space, no odd characters; matched case-sensitively
ROOT = r"dk/bjarkebjarke/tally"  # the Kotlin package root (M1-29; the old root has no file since M1-55 and is owner-only, M1-94)
GENERAL_ALLOW = tuple(
    re.compile(p)
    for p in (
        rf"app/src/(?:main|test|androidTest)/kotlin/{ROOT}(?:/{_SEG})+\.kt",
        rf"app/src/main/res(?:/{_SEG})+\.(?:xml|png|webp)",  # app sources, tests, res
        rf"core/(?!testing/)[a-z][a-z0-9_-]*/src/(?:main|test|androidTest)/kotlin/{ROOT}(?:/{_SEG})+\.kt",  # core sources, tests (not core/testing)
        rf"docs(?:/{_SEG})+\.(?:md|csv|png|txt)",
        r"README\.md",
        r"docs/tasks\.toml",
    )
)  # docs (owner-only ones refused by the lists); tasks.toml: tasks_problems
# Tests and config that are gates, wherever they sit (casefolded): the architecture package, the no-network, Robolectric and JUnit 4 engine tests, classes
# named like core/testing's (R7-02), and res/xml and qualified forms such as xml-v31 (backup, device-transfer, network-security rules; R7-06).
GENERAL_GATE_RE = re.compile(
    r"/architecture/|nonetwork|robolectric|junit4engine|jdkapilevel|"
    rf"/{ROOT}/testing/|/res/xml(?:-[^/]*)?/"
)
KOTEST_CONFIG_RE = re.compile(r"AbstractProjectConfig|AbstractPackageConfig|io\.kotest\.provided|AutoScan")  # R7-01: project-level Kotest config
# Only files whose content this script checks (workflow pins, wrapper properties) or CI validates (the wrapper jar). npm, gradle catalog and
# pip manifests carry runnable or fetchable content (scripts, URLs), so those Dependabot PRs go to the owner (R2-01).
DEPENDABOT_FILES = ("gradle/wrapper/gradle-wrapper.properties", "gradle/wrapper/gradle-wrapper.jar")
WORKFLOW_RE = re.compile(r"^\.github/workflows/[\w.-]+\.ya?ml$")
WRAPPER_PROPS = "gradle/wrapper/gradle-wrapper.properties"
PIN_LINE_RE = re.compile(r"^(\s*(?:-\s+)?uses:\s*[\w.-]+/[\w./-]+)@[0-9a-f]{40}\s*(?:#.*)?$")
WRAPPER_LINE_RE = re.compile(
    r"^(?:distributionUrl=https\\://services\.gradle\.org/distributions/gradle-[\w.-]+-(?:bin|all)\.zip|distributionSha256Sum=[0-9a-f]{64})$"
)
SHA_RE = re.compile(r"[0-9a-f]{40}")
NEW_PIN_RE = re.compile(r"^\s*(?:-\s+)?uses:\s*(?P<repo>[\w.-]+/[\w.-]+)(?:/[\w./-]+)?@(?P<sha>[0-9a-f]{40})\s*(?:#(?P<comment>.*))?$")
REPO_RE = re.compile(r"[A-Za-z0-9][\w.-]*/[\w.-]+")  # owner/repo, no leading dash or further path
TAG_RE = re.compile(r"[\w][\w.+-]*")
LS_REMOTE_TIMEOUT = 30


class ApiError(Exception):
    pass


class StateIssueError(ValueError):
    """The state issue cannot be told from its label, so the caller refuses."""


class PinError(Exception):
    """A re-pinned action could not be tied to its tag (lookup failed, tag unknown or sha mismatch)."""


def ls_remote_resolver(run: Callable[..., subprocess.CompletedProcess[str]] = subprocess.run) -> Resolver:
    """A resolver (owner/repo, tag) -> the commit sha that tag points to, via `git ls-remote` (an annotated tag is dereferenced).
    Raises PinError on any failure, so a network problem refuses the merge. `run` is injectable for tests."""

    def resolve(repo: str, tag: str) -> str:
        if not REPO_RE.fullmatch(repo) or ".." in repo or not TAG_RE.fullmatch(tag):
            raise PinError(f"refusing to look up {repo!r} tag {tag!r}")
        ref = f"refs/tags/{tag}"
        try:
            res = run(
                ["git", "ls-remote", f"https://github.com/{repo}", ref, f"{ref}^{{}}"],
                capture_output=True,
                text=True,
                timeout=LS_REMOTE_TIMEOUT,
                env={**os.environ, "GIT_TERMINAL_PROMPT": "0"},
            )
        except (OSError, subprocess.SubprocessError) as e:
            raise PinError(f"git ls-remote {repo} failed: {type(e).__name__}") from e
        if res.returncode != 0:
            raise PinError(f"git ls-remote {repo} failed: {(res.stderr or '').strip()[:120] or res.returncode}")
        found = {}
        for line in res.stdout.splitlines():
            sha, _, name = line.partition("\t")
            if name in (ref, f"{ref}^{{}}"):
                if not SHA_RE.fullmatch(sha):
                    raise PinError(f"git ls-remote {repo}: unreadable line for tag {tag}")
                found[name] = sha
        commit = found.get(f"{ref}^{{}}") or found.get(ref)  # the peeled line is the commit of an annotated tag
        if not commit:
            raise PinError(f"tag {tag} not found in {repo}")
        return commit

    return resolve


def new_pins(patch: str) -> list[tuple[str, str, str | None]]:
    """(owner/repo, sha, tag or None) for each `uses:` line a diff adds; the tag is the first word of the trailing comment."""
    pins = []
    for _, added in _changed_lines(patch):
        for ln in added:
            m = NEW_PIN_RE.match(ln)
            if m:
                words = (m.group("comment") or "").split()
                pins.append((m.group("repo"), m.group("sha"), words[0] if words else None))
    return pins


def pin_tag_problems(name: str, patch: str, resolve: Resolver) -> list[str]:
    """Reasons a re-pinned action is not tied to its tag: no tag comment, a failed lookup, or a sha other than the tag's commit."""
    problems = []
    added = [ln for _, block in _changed_lines(patch) for ln in block]
    for ln in added:  # pin_only accepted this line, so the tag check must be able to read it too (one gate, no seam between two regexes)
        if PIN_LINE_RE.match(ln) and not NEW_PIN_RE.match(ln):
            problems.append(f"{name}: unparsed pin {ln.strip()[:80]!r}, cannot tie it to a tag")
    for repo, sha, tag in new_pins(patch):
        if not tag:
            problems.append(f"{name}: {repo}@{sha[:7]} has no tag comment (# <tag>), cannot tie the sha to a release")
            continue
        try:
            want = resolve(repo, tag)
        except PinError as e:
            problems.append(f"{name}: {repo} tag {tag}: {e}")
            continue
        except Exception as e:  # noqa: BLE001  # justified: any lookup crash must refuse the merge, never allow it
            problems.append(f"{name}: {repo} tag {tag}: lookup crashed ({type(e).__name__})")
            continue
        if want != sha:
            problems.append(f"{name}: {repo} tag {tag} is commit {want[:7]}, but the pin is {sha[:7]} (not the tagged release)")
    return problems


class GhApi:
    """REST calls through `gh api` (retries the RETRY_STATUSES flakes, matched on the HTTP status gh reports)."""

    def _gh(self, args: list[str]) -> str:
        last = ""
        for attempt in range(RETRIES):
            res = subprocess.run(["gh", "api", *args], capture_output=True, text=True)
            if res.returncode == 0:
                return res.stdout
            last = (res.stderr or res.stdout).strip()
            status = GH_STATUS_RE.search(last)  # what `gh api` reports; a number in a message is not a status (R1-09)
            if not (status and (status.group(1) or status.group(2)) in RETRY_STATUSES) or attempt == RETRIES - 1:
                break
            time.sleep(2**attempt)
        raise ApiError(f"gh api {args[-1]}: {last[:200] or 'failed'}")

    def get(self, path: str) -> Any:
        return json.loads(self._gh(["-X", "GET", path]))

    def pages(self, path: str, key: str | None = None) -> list[Any]:
        out = []
        for page in json.loads(self._gh(["--paginate", "--slurp", "-X", "GET", f"{path}?per_page=100"])):
            out.extend(page[key] if key else page)
        return out

    def send(self, method: str, path: str, fields: Mapping[str, str]) -> Any:
        args = ["-X", method]
        for k, v in fields.items():
            args += ["-f", f"{k}={v}"]
        return json.loads(self._gh([*args, path]))

    def put(self, path: str, fields: Mapping[str, str]) -> Any:
        return self.send("PUT", path, fields)


def owner_only(name: str) -> bool:
    """Whether a path needs the owner's approval first (kind `general` refuses it): fail-closed, so everything but a GENERAL_ALLOW path is."""
    n = name.casefold()
    base = n.rsplit("/", 1)[-1]
    if base in OWNER_ONLY_BASENAMES or REQUIREMENTS_RE.match(base) or n in OWNER_ONLY_FILES or n.startswith(OWNER_ONLY_PREFIXES) or GENERAL_GATE_RE.search(n):
        return True
    return not any(p.fullmatch(name) for p in GENERAL_ALLOW)


def allowed(kind: str, name: str) -> bool:
    """Whether a changed path belongs to the kind (workflow pins are judged on their patch, see pin_only)."""
    if ".." in name.split("/"):
        return False
    if kind == "owner-batch":
        return True
    if kind == "general":
        return not owner_only(name)
    if kind == "working-draft-docs":
        return name in DOC_FILES or name.startswith(DOC_PREFIXES)
    if kind == "tasks-sync":
        return name in TASKS_FILES
    return name in DEPENDABOT_FILES or bool(WORKFLOW_RE.match(name))


def _changed_lines(patch: str) -> list[tuple[list[str], list[str]]]:
    """The (removed, added) lines of each change block of a diff, without the +/- marker."""
    hunks: list[tuple[list[str], list[str]]] = []
    removed: list[str] = []
    added: list[str] = []
    for ln in patch.splitlines():
        if ln.startswith("@@") or ln[:1] == " ":  # a hunk header or a context line ends a change block
            hunks.append((removed, added))
            removed, added = [], []
        elif ln[:1] == "-":
            removed.append(ln[1:])
        elif ln[:1] == "+":
            added.append(ln[1:])
    return [*hunks, (removed, added)]


def pin_only(patch: str) -> bool:
    """True if the diff only re-pins actions: in each change block the removed and added `uses:` lines pair up one to one with the same
    indentation and owner/repo[/path]; only the sha and trailing comment may differ. An added or removed step fails."""
    hunks = _changed_lines(patch)
    for removed, added in hunks:
        pairs = [(PIN_LINE_RE.match(a), PIN_LINE_RE.match(b)) for a, b in zip(removed, added, strict=False)]
        if len(removed) != len(added) or any(not (a and b and a.group(1) == b.group(1)) for a, b in pairs):
            return False
    return any(removed for removed, _ in hunks)


def wrapper_only(patch: str) -> bool:
    """True if every changed line is a services.gradle.org distributionUrl or a distributionSha256Sum."""
    lines = [ln for removed, added in _changed_lines(patch) for ln in (*removed, *added)]
    return bool(lines) and all(WRAPPER_LINE_RE.match(ln) for ln in lines)


def drops_draft_status(patch: str) -> bool:
    """True if the diff removes more 'not owner-approved' status lines than it adds: a sign-off, which is the owner's."""
    count: Callable[[int], int] = lambda i: sum(DRAFT_STATUS in ln for block in _changed_lines(patch) for ln in block[i])  # noqa: E731  # justified: two-use local helper
    return count(0) > count(1)


STATUS_PARAGRAPH_RE = re.compile(r"Status: working draft\b.*not owner-approved \(see issue #\d+\)\.", re.S)
STATUS_WITHIN = 12  # lines from the top of a draft in which its status paragraph must start (title, blank line, status)


def draft_status(text: str) -> bool:
    """True if the text opens with a working-draft status paragraph: within its first STATUS_WITHIN lines, the first blank-line-separated paragraph that
    starts with `Status:` begins `Status: working draft` and ends `not owner-approved (see issue #N).` (R4-02). A phrase elsewhere, in a quote or in a
    code fence, a reworded status or a sign-off that quotes the phrase is not one."""
    top = "\n".join(text.splitlines()[:STATUS_WITHIN])
    para = next((p.strip() for p in re.split(r"\n\s*\n", top) if p.strip().startswith("Status:")), "")
    return bool(STATUS_PARAGRAPH_RE.fullmatch(para))


def _draft_path(kind: str, name: str) -> bool:
    return (
        (name in DOC_FILES or name.startswith(DOC_PREFIXES))
        if kind == "working-draft-docs"
        else (name.casefold() in GENERAL_DRAFT_FILES or name.casefold().startswith(GENERAL_DRAFT_PREFIXES))
    )


def sign_off_problems(api: Api, repo: str, base: str, sha: str, kind: str, files: Files) -> list[str]:
    """Reasons a changed working draft would not be one at the head any more (R4-02): a new draft, or a file that carried the `not owner-approved` phrase
    at the base, must open with a status paragraph at the head (draft_status). A phrase count in the patch cannot tell a reworded or moved status from
    an edit. A file that was never a draft (an approved doc) is not held to it. A head or base that cannot be read refuses (fail closed)."""
    problems = []
    for f in files:
        name, old = f["filename"], f.get("previous_filename") or f["filename"]
        markdown = name.casefold().endswith(".md") or old.casefold().endswith(".md")  # either name, any case (R1-02)
        if kind not in ("working-draft-docs", "general") or f.get("status") == "removed" or not markdown:
            continue
        if not (_draft_path(kind, name) or _draft_path(kind, old)):
            continue
        try:
            text: Callable[[str, str], str] = lambda path, ref: base64.b64decode(api.get(f"repos/{repo}/contents/{path}?ref={ref}")["content"]).decode()  # noqa: E731  # justified: two-use local helper
            was_draft = f.get("status") == "added" or DRAFT_STATUS in text(old, base)
            if was_draft and not draft_status(text(name, sha)):
                problems.append(
                    f"{name}: the head has no working-draft status paragraph (`Status: working draft ...; {DRAFT_STATUS} (see issue #N).` "
                    "at the top); a sign-off or a reworded status is the owner's"
                )
        except (KeyError, ValueError, TypeError, ApiError) as e:
            problems.append(f"{name}: cannot read the file at the base or the head to check its status paragraph ({type(e).__name__}): owner-only")
    return problems


def file_problems(kind: str, files: Files, resolve: Resolver | None) -> list[str]:
    if not files:
        return ["no changed files"]
    problems = []
    for f in files:
        for name in (f["filename"], f.get("previous_filename")):
            if name and not allowed(kind, name):
                problems.append(f"path outside kind {kind}: {name}")
        name, patch = f["filename"], f.get("patch")
        draft = any(x.casefold() in GENERAL_DRAFT_FILES or x.casefold().startswith(GENERAL_DRAFT_PREFIXES) for x in (name, f.get("previous_filename") or name))
        if kind == "general" and draft and (f.get("status") in ("removed", "renamed") or not patch or drops_draft_status(patch)):
            problems.append(
                f"{name}: removes or renames a working draft, has no patch to check, or removes a '{DRAFT_STATUS}' status line (a sign-off is the owner's)"
            )
        added = [ln for _, block in _changed_lines(patch or "") for ln in block]
        if kind == "general" and name.endswith(".kt") and (not patch or any(KOTEST_CONFIG_RE.search(ln) for ln in added)):
            problems.append(f"{name}: no patch to check, or it touches Kotest project config ({KOTEST_CONFIG_RE.pattern})")
        if kind == "dependabot" and f.get("status") != "modified":
            problems.append(f"{name}: status {f.get('status')}; a dependency bump only modifies files")
        if kind == "working-draft-docs" and (drops_draft_status(patch or "") or not patch and not (name.endswith(".png") and f["status"] != "renamed")):
            problems.append(f"{name}: no patch to check, or removes a '{DRAFT_STATUS}' status line (a sign-off is the owner's)")
        check = pin_only if WORKFLOW_RE.match(name) else wrapper_only if name == WRAPPER_PROPS else None
        if kind == "dependabot" and check:
            if not patch:  # missing or empty (R5-01)
                problems.append(f"{name}: no patch from the API, cannot verify a version bump only")
            elif not check(patch):
                problems.append(f"{name}: changes beyond a version bump (re-pinned `uses:` lines, services.gradle.org distribution)")
            elif check is pin_only:
                problems += pin_tag_problems(name, patch, cast(Resolver, resolve))  # None only for kinds other than dependabot
    return problems


def tasks_base(api: Api, repo: str, base: str, sha: str) -> str:
    """What docs/tasks.toml is compared with: the merge base of the head and main, so that only the PR's own change is judged (R1-01 of PR 1072: a status
    flip another PR made on main since is not this PR's, and the race check decides whether the merge is still valid). The ref `base` when the compare API
    gives no readable merge base: stricter, never looser, and race_problems refuses the same unreadable answer."""
    try:
        found = ((api.get(f"repos/{repo}/compare/{base}...{sha}") or {}).get("merge_base_commit") or {}).get("sha")
    except (ApiError, KeyError, TypeError, ValueError, AttributeError):
        return base
    return found if isinstance(found, str) and SHA_RE.fullmatch(found) else base


def task_texts(api: Api, repo: str, base: str, sha: str, files: Files) -> list[str]:
    """The task rows at `base` and at `sha`, each one TOML text: docs/tasks.toml, then the docs/tasks-done/ files the PR changes (the rows of the
    others are the same at both). Raises like the contents API, or KeyError, ValueError or TypeError on an unreadable answer."""
    old = [f.get("previous_filename") or f["filename"] for f in files if f.get("status") != "added"]
    new = [f["filename"] for f in files if f.get("status") != "removed"]
    return [
        "".join(
            base64.b64decode(api.get(f"repos/{repo}/contents/{path}?ref={ref}")["content"]).decode() + "\n"
            for path in [TASKS_TOML, *(p for p in paths if p.startswith(TASKS_DONE))]
        )
        for paths, ref in ((old, base), (new, sha))
    ]


def tasks_problems(api: Api, repo: str, base: str, sha: str, files: Files) -> list[str]:
    """Reasons docs/tasks.toml at the head changes more than the `status` and `pr` lines of agent tasks against the base, and a status only todo to done
    (R7-04, R8-01, R9-01; owner decision #15 7059534826): comments, order, other fields, owner tasks and any other status refuse."""
    strip: Callable[[str], str] = lambda s: re.sub(r'(?m)^(?:status = "[a-z]+"|pr = [1-9][0-9]*)\n', "", s)  # noqa: E731  # justified: two-use local helper
    try:
        old_t, new_t = task_texts(api, repo, base, sha, files)
        a, b = ({task["id"]: task for task in tomllib.loads(text).get("task", [])} for text in (old_t, new_t))
    except (KeyError, ValueError, TypeError) as e:
        return [f"docs/tasks.toml cannot be compared with the base ({type(e).__name__}): owner-only"]
    rest: Callable[[Mapping[str, Any]], dict[str, Any]] = lambda task: {k: v for k, v in task.items() if k not in ("status", "pr")}  # noqa: E731  # justified: one-use local helper
    if strip(old_t) != strip(new_t) or a.keys() != b.keys() or any(rest(a[i]) != rest(b[i]) for i in a):
        return ["docs/tasks.toml: more than the `status` and `pr` lines changed (a comment, the order, another field, a task added or removed)"]
    bad: Callable[[Any, Any], bool] = lambda x, y: x != y and (x, y) != ("todo", "done")  # noqa: E731  # justified: one-use local helper
    return [
        f"docs/tasks.toml: task {i} is an owner task, or its status changes other than todo to done"
        for i in a
        if a[i] != b[i] and ("owner" in (a[i].get("assignee"), b[i].get("assignee")) or bad(a[i].get("status"), b[i].get("status")))
    ]


class _NoDoctype(ET.TreeBuilder):
    """A tree builder that refuses any DOCTYPE: expat skips declarations after a parameter-entity reference, and AGP applies them (R7-06, round 10)."""

    def doctype(self, name: str, pubid: str | None, system: str | None) -> None:
        raise ValueError("DOCTYPE")


def res_xml_problems(api: Api, repo: str, sha: str, files: Files) -> list[str]:
    """Reasons a changed res XML file declares an xml resource alias at the head (R7-06, R9): an element named xml or a `type` attribute of xml makes aapt2
    link @xml/... elsewhere (the backup and device-transfer rules). The head is parsed, so character references and a type split over PRs are seen."""
    problems = []
    for f in files:
        name = f["filename"]
        if f.get("status") == "removed" or not (name.startswith("app/src/main/res/") and name.endswith(".xml")):
            continue
        try:
            root = ET.fromstring(base64.b64decode(api.get(f"repos/{repo}/contents/{name}?ref={sha}")["content"]), parser=ET.XMLParser(target=_NoDoctype()))
        except (KeyError, ValueError, TypeError, ET.ParseError) as e:
            problems.append(f"{name}: cannot be parsed at the head ({type(e).__name__}): owner-only")
            continue
        if any(el.tag.rsplit("}", 1)[-1] == "xml" or (el.get("type") or "").strip() == "xml" for el in root.iter()):
            problems.append(f"{name}: declares an xml resource alias (an element or a type `xml`), which can replace the backup rules")
    return problems


RACE_LISTED = 20  # file names in a refusal; the count is always given
COMPARE_FILES_CAP = 300  # the compare API lists at most this many files, on its first page only (R1-01): a list of this length may be cut off


def plain_edits(entries: Files, paths: Collection[str]) -> bool:
    """True if every entry that names one of <paths> (a rename's old name too) is a plain edit of it: no rename, delete or add (M1-241)."""
    return all(
        f["filename"] in paths and not f.get("previous_filename") and f.get("status") in ("modified", "changed")
        for f in entries
        if f["filename"] in paths or f.get("previous_filename") in paths
    )


def race_problems(api: Api, repo: str, base: str, head: str, files: Files, docs_merge: DocsMerge | None = None) -> list[str]:
    """Reasons main changed, since the merge base of <head> and <base> (at or before what the PR's CI saw), a file the PR also changes (M1-220).

    Up to date is off for good (MG4), so a green PR can be merged although main moved under it: #742 deleted scripts/check_debug_apk.py after #735's
    CI had run, and #735 then merged with a test that calls it. The merge base is at or before what CI saw (CI runs on the merge with main's tip at run
    time, the merge base moves only when main is merged into the PR), so the check may ask for a merge of main that CI did not need; it never asks less.
    Two compare calls: the merge base of the head and main, then the files main changed since it (a rename lists both names, a delete its path). The
    PR's own names (a rename's old name too) are intersected with them. An empty intersection merges as before; one is refused with the files named.
    The compare API puts `files` on the first page of its answer only (later pages hold commits) and lists at most 300 files: the answer is read
    unpaged, and a list of 300 or more refuses, as it may be cut off (R1-01, R1-02). Any unreadable answer refuses (fail closed). The window
    between this check and the merge call remains: a push to main in between is not seen.
    One exception (owner decision 7985666043, which narrows 7562826131; before it, M1-241 for docs/tasks.toml alone): when every shared file is one of
    DOCUMENTS, and both sides only edit each in place (no rename, delete or add), `docs_merge(head, tip of main, shared)` decides: the merge of the two
    must be clean in git and DOCUMENT_CHECKS must pass on the merged tree (the PR's CI never saw the combined text). Then the PR head and its approval
    stand. One shared file that is not a document refuses as before."""
    names: Callable[[Files], set[str]] = lambda entries: {name for f in entries for name in (f["filename"], f.get("previous_filename")) if name}  # noqa: E731  # justified: two-use local helper
    mine = names(files)
    answer = api.get(f"repos/{repo}/compare/{base}...{head}") or {}
    base_sha = (answer.get("merge_base_commit") or {}).get("sha")
    tip = (answer.get("base_commit") or {}).get("sha")  # main's tip when this answer was made
    if not isinstance(base_sha, str) or not SHA_RE.fullmatch(base_sha):
        return [f"the merge base of the PR head and {base} cannot be read from the compare API, so main's changes since it cannot be checked"]
    until = tip if isinstance(tip, str) and SHA_RE.fullmatch(tip) else base  # the tip the merge check uses, so a push to main in between is not half seen
    since = (api.get(f"repos/{repo}/compare/{base_sha}...{until}") or {}).get("files")
    try:
        if not isinstance(since, list):
            raise TypeError("no list")
        theirs = names(since)
    except (KeyError, TypeError, AttributeError):
        return [f"the file list of {base} since the merge base {base_sha[:7]} cannot be read from the compare API, so main's changes cannot be checked"]
    if len(since) >= COMPARE_FILES_CAP:
        return [
            f"{base} changed {len(since)} files or more since the merge base {base_sha[:7]}, and the API lists at most {COMPARE_FILES_CAP} files: "
            f"cannot check them all (merge {base} into the PR and let CI run)"
        ]
    shared = sorted(mine & theirs)
    if not shared:
        return []
    if docs_merge is not None and set(shared) <= set(DOCUMENTS) and plain_edits(files, shared) and plain_edits(since, shared):
        documents = ", ".join(shared)
        if not isinstance(tip, str) or not SHA_RE.fullmatch(tip):
            return [
                f"the tip of {base} cannot be read from the compare API, so {documents}, which {base} changed since this PR's base "
                f"{base_sha[:7]}, cannot be merge-checked: merge {base} into the PR and let CI run"
            ]
        try:
            reasons = docs_merge(head, tip, shared)
        except MergeCheckError as e:
            return [f"cannot check the merge of {documents} with {base}: {e}; merge {base} into the PR and let CI run"]
        return [f"{r}; merge {base} into the PR and let CI run" for r in reasons]
    shown = ", ".join(shared[:RACE_LISTED]) + (f", and {len(shared) - RACE_LISTED} more" if len(shared) > RACE_LISTED else "")
    return [
        f"{base} changed since this PR's base {base_sha[:7]} {len(shared)} file{'s' if len(shared) != 1 else ''} this PR also changes: {shown}; "
        f"merge {base} into the PR and let CI run"
    ]


# 7956734919 (M2-165): the jobs ci.yml skips on a draft PR (test_ci_scope.py ties the two). GitHub counts a skipped required check as passed.
SLOW_JOBS = ("firebase", "pit", "release-smoke", "screenshots", "ui")
ACTIONS_APP_ID = 15368  # GitHub Actions


WORKFLOW_RUN_RE = re.compile(r"/actions/runs/([0-9]+)/")  # in the details_url of a GitHub Actions job's check run


def workflow_run(r: Mapping[str, Any]) -> int | None:
    """The id of the Actions workflow run a check run belongs to, or None (another app, or no such url)."""
    url = r.get("details_url")
    m = WORKFLOW_RUN_RE.search(url) if isinstance(url, str) and (r.get("app") or {}).get("id") == ACTIONS_APP_ID else None
    return int(m.group(1)) if m else None


QUIET_RESULTS = {"success", "skipped", "cancelled"}  # a later check run of an older workflow run with one of these says nothing new


def newest(runs: Sequence[Any]) -> Any:
    """The latest of the check runs of one check: of the newest workflow run, and in it the highest id (a queued re-run counts). A cancelled,
    replaced workflow run may create its check runs after the newer one's (#1338), so the check run id alone decides only when one of them names no
    workflow run. Two workflows may share a job name, so a check run with a higher id that is neither success, skipped nor cancelled (pending
    included) still wins. Limit: until the newest workflow run has created a check run of this name, the older run's result stands."""
    by_run = all(workflow_run(r) is not None for r in runs)
    chosen = max(runs, key=lambda r: (workflow_run(r) if by_run else 0, r.get("id", 0)))
    later = [r for r in runs if r.get("id", 0) > chosen.get("id", 0) and r.get("conclusion") not in QUIET_RESULTS]
    return max(later, key=lambda r: r["id"]) if later else chosen


# M2-260, M2-309: the job each of these required checks waits for; GitHub adds the matrix values in brackets
PART_RES = {name: re.compile(rf"{name}-part(?: \(|$)") for name in ("pit", "ui")}


def settled(r: Any, runs: Sequence[Any]) -> Any:
    """<r>, or a pending copy of it when it is a finished `pit` or `ui` that is older than one of its parts (M2-260). GitHub creates the check run
    of a job with `needs` only when those jobs end, so until then the latest such check is the answer of an earlier
    run (a draft's skip, a failure that is run again). A part is newer unless it ended by the time the check started. Times, not ids: "Re-run
    failed jobs" copies every other job of the run to a new id, in no fixed order, and the copies keep their times. A part without an end (it
    runs) is newer."""
    part = PART_RES.get(str(r.get("name")))
    if part is None or r.get("status") != "completed" or (r.get("app") or {}).get("id") != ACTIONS_APP_ID:
        return r
    mine = workflow_run(r) or 0
    newer = [
        p
        for p in runs
        if isinstance(p, dict)
        and part.match(str(p.get("name")))
        and (p.get("app") or {}).get("id") == ACTIONS_APP_ID
        and p.get("conclusion") != "skipped"
        and (workflow_run(p) or mine) >= mine
        and not "" < (p.get("completed_at") or "") <= (r.get("started_at") or "")
    ]
    return {**r, "status": "in_progress", "conclusion": None} if newer else r


def latest_runs(runs: Sequence[Any]) -> list[Any]:
    """Per app and check name the newest() run, settled(): a later run of a check replaces an earlier one. A run without an id is kept.
    A skipped run replaces another only for the SLOW_JOBS: startup.yml adds a skipped run on every unrelated label, which says nothing of the earlier one."""
    checks: dict[Any, list[Any]] = {}
    for i, r in enumerate(r for r in runs if isinstance(r, dict)):
        checks.setdefault(((r.get("app") or {}).get("id"), r.get("name")) if "id" in r else i, []).append(r)
    return [settled(newest([r for r in same if r.get("conclusion") != "skipped" or r.get("name") in SLOW_JOBS] or same), runs) for same in checks.values()]


def slow_unrun(runs: Sequence[Any]) -> list[str]:
    """The SLOW_JOBS that <runs> do not show as run: no GitHub Actions run, or the latest one was skipped."""
    ran = {r.get("name") for r in latest_runs(runs) if (r.get("app") or {}).get("id", ACTIONS_APP_ID) == ACTIONS_APP_ID and r.get("conclusion") != "skipped"}
    return sorted(set(SLOW_JOBS) - ran)


def check_problems(api: Api, repo: str, base: str, sha: str) -> list[str]:
    """Required checks (from the base branch ruleset) and SLOW_JOBS that lack a latest successful run on <sha>."""
    ruleset = {
        (c["context"], c.get("integration_id"))
        for rule in api.pages(f"repos/{repo}/rules/branches/{base}")
        if rule.get("type") == "required_status_checks"
        for c in rule.get("parameters", {}).get("required_status_checks", [])
    }
    required = sorted(ruleset | {(name, ACTIONS_APP_ID) for name in SLOW_JOBS}, key=str)
    if not ruleset:
        return [f"no required status checks found for branch {base}: cannot tell what must pass"]
    runs = api.pages(f"repos/{repo}/commits/{sha}/check-runs", key="check_runs")
    problems = []
    for name, app_id in required:
        # the latest run (newest(), so a queued re-run counts) from the app the ruleset names, if it names one
        same = [r for r in runs if r["name"] == name and app_id in (None, r.get("app", {}).get("id"))]
        r = settled(newest(same), runs) if same else None
        if r is None:
            problems.append(f"required check {name}: missing (no check run on {sha[:7]})")
        elif r.get("status") != "completed":
            problems.append(f"required check {name}: pending ({r.get('status')})")
        elif r.get("conclusion") != "success":
            problems.append(f"required check {name}: {r.get('conclusion')}")
    return problems


# The owner-decided `unstable` case (#490 comment 7355439423 item 1, seen on #510): when the CodeQL workflow skips an analysis (nothing uploaded),
# the github-advanced-security `CodeQL` summary check can stay queued for hours and GitHub reports `unstable`. Narrowed by M1-182 (owner decision
# 7369209055 on #520, finding R1-01 of #514): the case merges only once the CodeQL check runs on the head give a verdict without new alerts. They are
# read through `commits/{sha}/check-runs` (the code-scanning alerts API is closed to the GitHub App), and unreadable output refuses.
CODEQL_APP, CODEQL_CHECK, CODEQL_WORKFLOW, ANALYZE_PREFIX = "github-advanced-security", "CodeQL", "codeql.yml", "analyze ("
GREEN = {"success", "skipped"}
ALERT_COUNT_RE = re.compile(r"\b[1-9]\d*\s+(?:new\s+)?alerts?\b", re.I)
NO_ALERTS_RE = re.compile(r"no new alerts\b", re.I)  # the title GitHub gives a verdict without alerts; "1 configuration not found" is no verdict


def annotations_count(run: Any) -> int | None:
    """The number of annotations of a check run, or None when its output is missing or not a count (unreadable)."""
    out = run.get("output")
    n = out.get("annotations_count") if isinstance(out, dict) else None
    return n if isinstance(n, int) and not isinstance(n, bool) and n >= 0 else None


def codeql_verdict_problem(codeql: Any, analyses: Iterable[Any]) -> str | None:
    """None if the CodeQL summary check run positively reports `No new alerts` and no per-language analyze run has annotations, else why not."""
    if codeql.get("status") != "completed":
        return f"the {CODEQL_CHECK} summary has no verdict yet ({codeql.get('status')})"
    n, title = annotations_count(codeql), (codeql.get("output") or {}).get("title") if isinstance(codeql.get("output"), dict) else None
    if n is None or not isinstance(title, str) or not title.strip():
        return f"the {CODEQL_CHECK} summary output cannot be read (no title or annotation count), so no verdict"
    if codeql.get("conclusion") not in ("success", "neutral") or n or ALERT_COUNT_RE.search(title):
        return f"the {CODEQL_CHECK} check reports new alerts ({codeql.get('conclusion')}: {title.strip()[:80]!r}, {n} annotations)"
    if not NO_ALERTS_RE.match(title.strip()):
        return f"the {CODEQL_CHECK} summary does not report 'No new alerts' (title {title.strip()[:80]!r}), so no verdict"
    for r in analyses:
        n = annotations_count(r)
        if n is None:
            return f"the {r['name']} run output cannot be read (no annotation count), so no verdict"
        if n:
            return f"the {r['name']} run has {n} annotations (warnings or alerts), so no clean verdict"
    return None


def codeql_case_problem(api: Api, repo: str, sha: str) -> str | None:
    """None if <sha> is `unstable` only through the CodeQL case, else why not: the CodeQL summary check from CODEQL_APP (the latest per app and
    name) has a verdict without new alerts, and so have the `analyze (...)` runs; every other check run is success or skipped, no commit status is
    other than success, and the latest CodeQL workflow run on <sha> succeeded. The required checks are checked on their own (check_problems)."""
    checks: dict[Any, list[Any]] = {}
    for r in api.pages(f"repos/{repo}/commits/{sha}/check-runs", key="check_runs"):
        checks.setdefault((r.get("app", {}).get("slug"), r["name"]), []).append(r)
    latest = {key: newest(same) for key, same in checks.items()}
    codeql = latest.pop((CODEQL_APP, CODEQL_CHECK), None)
    if codeql is None:
        return f"no {CODEQL_CHECK} check from {CODEQL_APP}, so not the CodeQL case"
    red = sorted(n for (_, n), r in latest.items() if r.get("status") != "completed" or r.get("conclusion") not in GREEN)
    red += sorted(s.get("context") or "?" for s in api.pages(f"repos/{repo}/commits/{sha}/status", key="statuses") if s.get("state") != "success")
    if red:
        return f"not green besides the {CODEQL_CHECK} check: {', '.join(red)}"
    verdict = codeql_verdict_problem(codeql, sorted((r for (_, n), r in latest.items() if n.startswith(ANALYZE_PREFIX)), key=lambda r: r["name"]))
    if verdict:
        return verdict
    data = api.get(f"repos/{repo}/actions/workflows/{CODEQL_WORKFLOW}/runs?head_sha={sha}&per_page=100")
    runs = data.get("workflow_runs") or []
    if len(runs) != data.get("total_count"):
        return f"the API listed {len(runs)} of {data.get('total_count')} {CODEQL_WORKFLOW} runs: cannot tell the latest"
    w = max((w for w in runs if w.get("head_sha") == sha), key=lambda w: w["id"], default=None)
    if w is None or (w.get("status"), w.get("conclusion")) != ("completed", "success"):
        return f"the {CODEQL_WORKFLOW} run on {sha[:7]} is {'missing' if w is None else w.get('conclusion') or w.get('status')}, not success"
    return None


APPROVAL_RE = re.compile(r"batch approval:(.*)", re.I)
ENTRY_RE = re.compile(r"#(\d+)@([0-9a-f]{7,40})\b", re.I)


def approval_entries(body: str) -> list[tuple[int, str]]:
    """[(PR, sha)] from a comment whose first non-empty line is `batch approval:` and holds only `#N@sha` entries and (notes): agents post as the owner
    too, so a request, a refusal or a quoted decision (R1-01 of #245) must not read as an approval. [] otherwise."""
    first = next((ln.strip() for ln in body.splitlines() if ln.strip()), "")
    m = APPROVAL_RE.fullmatch(first)
    rest = re.sub(r"\([^()]*\)", " ", m.group(1)) if m else ""
    if not m or re.sub(r"[\s,;]", "", ENTRY_RE.sub("", rest)):
        return []
    return [(int(num), sha.lower()) for num, sha in ENTRY_RE.findall(rest)]


LOW_RISK_NOTE_RE = re.compile(r"orchestrator session session_[A-Za-z0-9]+, low-risk approval, 7680868799, approve_facts\.py PASS")
BUMP_NOTE_RE = re.compile(r"orchestrator session session_[A-Za-z0-9]+, low-risk approval, 7412178313 item 2")  # Dependabot bumps, as before (#894)
# 7680868799 item 1 (M1-243): the owner-only paths the orchestrator's own record may cover (approve_facts.py --low-risk reads the same function)
LOW_RISK_RE = re.compile(
    r"docs/(?:[^./][^/]*/)*[^./][^/]*\.(?:md|csv|png|txt|html|svg)|core/testing/src/.+\.kt|app/src/test/screenshots/[^/]+\.png|"
    r"(?:app|core/[a-z][a-z0-9_-]*)/src/(?:main|test|androidTest)/kotlin/.+\.kt"
)
BUMP_RE = re.compile(
    r"gradle/(?:libs\.versions\.toml|verification-metadata\.xml|wrapper/gradle-wrapper\.(?:properties|jar))|"
    r"(?:.+/)?(?:package(?:-lock)?\.json|requirements[\w.-]*\.txt)"
)  # the dependency files of a Dependabot bump
NOT_LOW_RISK_LABELS = {"risk:high", "area:security-rules", "area:sync-merge", "area:release"}
GOLDENS = "app/src/test/screenshots/"


def low_risk_path(name: str) -> bool:
    """Whether an owner-only path may sit under the orchestrator's own record (7680868799 item 1). Fail-closed: besides scripts, build, CI and process
    files, gate code (core/testing's no-network gate and Blocking* providers included), Kotest config, the owner-only docs (process and gate docs,
    docs/reviews/) and privacy, product and design docs (docs/DECISIONS.md RA1) are not."""
    n = name.casefold()
    if ".." in name.split("/") or not LOW_RISK_RE.fullmatch(name) or n.rsplit("/", 1)[-1] in OWNER_ONLY_BASENAMES or "/testing/blocking" in n:
        return False
    gate = n.replace(f"/{ROOT}/testing/", "/") if n.startswith("core/testing/") else n  # core/testing is listed; its gates are not
    return not (GENERAL_GATE_RE.search(gate) or n in OWNER_ONLY_FILES or n.startswith(OWNER_ONLY_PREFIXES))


def low_risk_scope(files: Files, labels: Iterable[Any], bump: bool = False) -> list[str]:
    """Reasons a PR is not low-risk: owner-only paths outside low_risk_path (for a Dependabot bump's record: outside BUMP_RE and action re-pins), a
    changed golden without its `golden-update` label, a risk:high or area label."""

    def fits(f: Mapping[str, Any], name: str) -> bool:
        return bool(BUMP_RE.fullmatch(name) or WORKFLOW_RE.match(name) and f.get("patch") and pin_only(f["patch"])) if bump else low_risk_path(name)

    names = [(f, x) for f in files for x in dict.fromkeys((f["filename"], f.get("previous_filename"))) if x]  # a rename's old name too (R3-01)
    wide = sorted(x for f, x in names if owner_only(x) and not fits(f, x))
    bad = sorted(set(labels) & NOT_LOW_RISK_LABELS)
    golden = any(x.startswith(GOLDENS) for _, x in names) and "golden-update" not in labels
    return (
        ([f"owner-only paths that are not low-risk: {', '.join(wide)}"] if wide else [])
        + ([f"labelled {', '.join(bad)}"] if bad else [])
        + (["a changed golden has no `golden-update` label"] if golden else [])
    )


def general_content_problems(api: Api, repo: str, base: str, sha: str, files: Files) -> list[str]:
    """general's content checks (a working draft's status, Kotest config, res XML aliases, draft sign-offs) for a low-risk record, which merges as
    owner-batch and so would skip them (R2-01 of #894)."""
    return (
        [p for p in file_problems("general", files, None) if not p.startswith("path outside kind")]
        + sign_off_problems(api, repo, base, sha, "general", files)
        + res_xml_problems(api, repo, sha, files)
    )


def approval_notes(body: str) -> list[str]:
    """The (notes) of a record's first non-empty line."""
    first = next((ln.strip() for ln in body.splitlines() if ln.strip()), "")
    return [x.strip() for x in re.findall(r"\(([^()]*)\)", first)]


def low_risk_problems(body: str, labels: Iterable[Any] = (), files: Files = (), content: Callable[[], list[str]] | None = None) -> list[str]:
    """7680868799 (#884): an orchestrator's own note is approve_facts.py --low-risk's line or a Dependabot bump's 7412178313 item 2 note, and its scope and
    labels hold at merge (low_risk_scope); any other low-risk or orchestrator-session note refuses (`owner approval in orchestrator session` is the owner's)."""
    notes = approval_notes(body)
    own = [
        x
        for x in notes
        if re.search(r"low.?risk", x, re.I) or re.search(r"orchestrator session", x, re.I) and not re.match(r"owner approval in orchestrator session", x, re.I)
    ]  # the owner-relayed form (7378458193 item 2) is not its own
    if not own:
        return []
    if len(notes) == 1 and (LOW_RISK_NOTE_RE.fullmatch(notes[0]) or BUMP_NOTE_RE.fullmatch(notes[0])):  # its scope and labels again (R1-01 of #894)
        scope = low_risk_scope(files, labels, bump=bool(BUMP_NOTE_RE.fullmatch(notes[0])))
        return [f"low-risk record: {p}" for p in scope + (content() if content else [])]
    return [
        "a low-risk record must carry only the note `approve_facts.py --low-risk` prints when it passes "
        "(`orchestrator session <id>, low-risk approval, 7680868799, approve_facts.py PASS`; owner decision 7680868799)"
    ]


class MergeCheckError(Exception):
    """git or a check script could not answer (fetch, merge-tree or the run failed): the check refuses rather than guesses."""


APPROVE_FACTS_TIMEOUT = 90  # seconds for the run; a --wait call is cut off at 600 s, of which WAIT_SECONDS may be spent waiting
# The facts that must appear in the run's answer, and the two this script judges itself: the head (an update-branch head is not the approved commit,
# update_branch_problems) and the required checks (check_problems, which --wait waits for).
FACTS_REQUIRED = ("goldens", "task rows", "round", "veto")
FACTS_OWN = ("head", "checks")
FACT_RE = re.compile(r"^  \S+ ([^:\n]+): (PASS|FAIL|INFO) (.*)$", re.M)


def approve_facts_run(n: int, sha: str) -> tuple[int, str, str]:
    """(exit status, stdout, stderr) of this checkout's `approve_facts.py --low-risk` for PR n at sha: a process of its own, as the
    DOCUMENT_CHECKS scripts are, from the clean checkout of origin/main the guard requires. It reads no cache file from __pycache__: git
    ignores those, so that check does not see a forged one."""
    try:
        with tempfile.TemporaryDirectory(prefix="merge-ready-") as cache:
            argv = [
                sys.executable,
                "-I",
                "-X",
                "utf8",
                "-X",
                f"pycache_prefix={cache}",
                os.path.join(SCRIPTS_DIR, "approve_facts.py"),
                "--low-risk",
                "--pr",
                str(n),
                "--sha",
                sha,
            ]
            res = subprocess.run(argv, cwd=os.path.dirname(SCRIPTS_DIR), capture_output=True, encoding="utf-8", timeout=APPROVE_FACTS_TIMEOUT)
    except (OSError, ValueError, subprocess.SubprocessError) as e:
        raise MergeCheckError(f"scripts/approve_facts.py failed to run: {type(e).__name__}") from e
    return res.returncode, res.stdout, res.stderr


def low_risk_fact_problems(n: int, sha: str, run: FactsRun) -> list[str]:
    """Reasons the facts the orchestrator's record stands on do not hold at merge (M2-297, #897): a note typed without a passing run, or a veto,
    round, golden note or task row that changed since. `run` is approve_facts_run. Fail closed: an answer for another PR or commit, one that
    lacks a fact of FACTS_REQUIRED, or an exit status that does not fit its lines refuses."""
    try:
        code, out, err = run(n, sha)
    except MergeCheckError as e:
        return [f"low-risk record: {e}"]
    facts = FACT_RE.findall(out)
    unread = any(line.startswith("  ") and not FACT_RE.match(line) for line in out.split("\n"))
    failed = [(label, text) for label, status, text in facts if status == "FAIL"]
    missing = [x for x in FACTS_REQUIRED if x not in {label for label, _, _ in facts}]
    if code not in (0, 1) or code != bool(failed) or unread or out.split("\n", 1)[0] != f"PR #{n} @ {sha}" or missing:
        said = (err or "").strip().replace("\n", " | ")[:200]
        return [f"low-risk record: approve_facts.py --low-risk gave no readable answer for {sha[:7]} (exit {code}{': ' + said if said else ''})"]
    return [f"low-risk record: {label} fails on {sha[:7]}: {text}" for label, text in failed if label not in FACTS_OWN]


class GitMergeTree:
    """`merge_tree(p1, p2)`: the tree git makes by merging p2 (a commit of main) into p1 (a commit of the PR), or None if that has conflicts.
    Runs in this checkout (the merge agent's clean checkout of origin/main), after fetching main and refs/pull/N/head once."""

    def __init__(self, n: int, cwd: str | os.PathLike[str] | None = None) -> None:
        self.n, self.cwd, self.fetched = n, cwd, False

    def _git(self, *args: str, what: str | None = None, env: Mapping[str, str] | None = None) -> subprocess.CompletedProcess[str]:
        what = what or args[0]  # the subcommand, when options of git itself come before it
        try:
            res = subprocess.run(
                ["git", *args],
                cwd=self.cwd,
                capture_output=True,
                timeout=MERGE_TREE_TIMEOUT,
                env={**os.environ, "GIT_TERMINAL_PROMPT": "0", **(env or {})},
                encoding="utf-8",
            )
        except (OSError, ValueError, subprocess.SubprocessError) as e:  # a ValueError is undecodable output
            raise MergeCheckError(f"git {what} failed: {type(e).__name__}") from e
        if res.returncode not in (0, 1 if what == "merge-tree" else 0):
            raise MergeCheckError(f"git {what} failed: {(res.stderr or '').strip()[:120] or res.returncode}")
        return res

    def __call__(self, p1: str, p2: str) -> str | None:
        if not self.fetched:  # a shallow checkout may lack the merge base of an old approved commit (R2-01)
            shallow = self._git("rev-parse", "--is-shallow-repository").stdout.strip() == "true"
            self._git("fetch", "--quiet", *(["--unshallow"] if shallow else []), "origin", BASE, f"refs/pull/{self.n}/head")
            self.fetched = True
        res = self._git("merge-tree", "--write-tree", "--no-messages", p1, p2)
        lines = res.stdout.splitlines()
        if not lines or not SHA_RE.fullmatch(lines[0]):  # exit 1 also means a commit git does not have, with nothing on stdout (R3-02)
            what = "missing commit" if res.returncode == 1 else "unreadable output"
            raise MergeCheckError(f"git merge-tree {p1[:7]} {p2[:7]}: {what} ({(res.stderr or '').strip()[:100] or 'no message'})")
        return None if res.returncode == 1 else lines[0]  # exit 1 with the result tree on stdout: conflicts

    def document_problems(self, p1: str, p2: str, documents: Sequence[str]) -> list[str]:
        """Reasons the merge of p2 (main's tip) into p1 (the PR head) cannot stand as far as the shared <documents> go: it conflicts in git, a document is
        no regular file there, a check script is not the one this checkout runs, or a DOCUMENT_CHECKS script fails on the merged tree (7985666043).
        Raises MergeCheckError when git or a check cannot answer."""
        tree = self(p1, p2)
        if tree is None:
            return [f"the merge with the change of {BASE} conflicts in git"]
        for script, _ in DOCUMENT_CHECKS:  # R1-01 of #848: the check main will have after the merge is the one that must run
            merged = self._git("rev-parse", f"{tree}:scripts/{script}").stdout.strip()  # an error (a missing file) refuses
            if merged != self._git("hash-object", os.path.join(SCRIPTS_DIR, script)).stdout.strip():
                return [f"the scripts/{script} of the merged tree is not the one this checkout checks with (the PR or {BASE} changed it)"]
        for path in documents:
            if not self._git("ls-tree", tree, "--", path).stdout.startswith("100644 blob "):
                return [f"{path} merged with {BASE} is not a regular file"]
        with tempfile.TemporaryDirectory(prefix="merge-ready-") as tmp:
            root = os.path.join(tmp, "tree")
            # A repository of its own, so docs_check sees what git tracks, as in CI, and no file of the tree (a top-level HEAD and config) is taken for
            # git's own: git would run that config. Its index, never the checkout's, which stays as clean as the guard wants it.
            self._git("init", "--quiet", root)
            index = {"GIT_INDEX_FILE": os.path.join(root, ".git", "index")}
            self._git("read-tree", tree, env=index)
            # core.symlinks=false: a link is written as a file that holds its target, so no check reads outside the tree
            self._git("-c", "core.symlinks=false", "checkout-index", "--all", f"--prefix={root}/", what="checkout-index", env=index)
            return [p for script, args in DOCUMENT_CHECKS for p in self._check(script, [a.replace("{root}", root) for a in args], documents, tmp)]

    def _check(self, script: str, args: Sequence[str], documents: Sequence[str], cwd: str) -> list[str]:
        """[] when the check of this checkout passes (exit 0), else its reason. -I: nothing in the cwd or the environment is imported."""
        try:
            res = subprocess.run(
                [sys.executable, "-I", "-X", "utf8", os.path.join(SCRIPTS_DIR, script), *args],
                cwd=cwd,
                capture_output=True,
                encoding="utf-8",
                timeout=MERGE_TREE_TIMEOUT,
                env={**os.environ, "GIT_TERMINAL_PROMPT": "0"},
            )
        except (OSError, ValueError, subprocess.SubprocessError) as e:
            raise MergeCheckError(f"scripts/{script} failed to run: {type(e).__name__}") from e
        if res.returncode == 0:
            return []
        what = " | ".join(ln.strip() for ln in (res.stderr or res.stdout or "").splitlines() if ln.strip())[:300] or f"exit {res.returncode}"
        return [f"{', '.join(documents)} merged with {BASE}: scripts/{script} fails on the merged tree: {what}"]


def update_branch_problems(api: Api, repo: str, base: str, head: str, approved: str, commits: Sequence[Mapping[str, Any]], merge_tree: MergeTree) -> list[str]:
    """Reasons the head is not the approved commit plus update-branch merges of the base whose tree is git's automatic merge (D2, R1-02 of #245)."""
    by = {c["sha"]: c for c in commits}
    parents: Callable[[Mapping[str, Any]], list[str]] = lambda c: [p["sha"] for p in c["parents"]]  # noqa: E731  # justified: two-use local helper

    def reach(start: str) -> set[str]:  # the PR's own commits a commit descends from
        seen, todo = set(), [start]
        while todo:
            sha = todo.pop()
            if sha in by and sha not in seen:
                seen.add(sha)
                todo += parents(by[sha])
        return seen

    seen, old = reach(head), reach(approved)
    if approved not in seen:
        return [f"head {head[:7]} does not descend from the approved commit {approved[:7]} (within the PR's commits)"]
    for sha in sorted(seen - old):
        ps = parents(by[sha])
        if len(ps) != 2 or ps[0] not in by:  # a root commit too (R2-04)
            return [f"commit {sha[:7]} after the approved sha is not an update-branch merge of {base}"]
        p1, p2 = ps
        if api.get(f"repos/{repo}/compare/{base}...{p2}").get("status") not in ("behind", "identical"):
            return [f"commit {sha[:7]} after the approved sha is not an update-branch merge of {base} (its second parent is not in {base})"]
        try:  # the merge must be exactly what git makes without help
            auto = merge_tree(p1, p2)
        except MergeCheckError as e:
            return [f"cannot check the merge {sha[:7]}: {e}"]
        if auto is None:
            return [f"merge {sha[:7]} of {base} conflicts in git: a hand-resolved conflict needs a fresh owner approval"]
        if auto != by[sha]["commit"]["tree"]["sha"]:
            return [f"the tree of merge {sha[:7]} is not git's automatic merge of its parents (an edit or an extra file needs a fresh owner approval)"]
    return []


def _labelled_state_issues(api: Api, repo: str) -> StateIssues:
    """{number: (state, closed_at, updated_at)} of the issues labelled STATE_LABEL that the OWNER account opened, pull requests left out.
    Raises StateIssueError when a page of the list cannot be read or the list does not end (fail closed).
    The label, the author and the pull-request marker of each item are checked here again: the query's filter is not trusted. The list carries no
    count, so only an empty page ends it (a short page does not). Limit: an item the server leaves out of a page cannot be seen. A current issue left
    out refuses (none is open); a closed one left out would hide what is on it. A hundred state issues fit one page.
    Its own page loop, not gh_pages: this script imports only repo_slug.py, which the guard pins with it."""
    found = {}
    for page in range(1, STATE_MAX_PAGES + 1):
        try:
            items = api.get(f"repos/{repo}/issues?labels={STATE_LABEL}&state=all&per_page={STATE_PAGE}&page={page}")
            if not isinstance(items, list):
                raise TypeError("not a list")
            for item in items:
                number, state, closed = item["number"], item["state"], item.get("closed_at")
                labels = [x["name"] for x in item["labels"]]
                by_owner = item["user"]["login"] == OWNER and item["author_association"] == "OWNER"
                if "pull_request" in item or STATE_LABEL not in labels or not by_owner:
                    continue
                if type(number) is not int or number <= 0 or state not in ("open", "closed"):  # type() keeps out True
                    raise ValueError(f"issue number {number!r}, state {state!r}")
                if state == "closed" and not (isinstance(closed, str) and TIME_RE.fullmatch(closed)):
                    raise ValueError(f"closed issue {number} without a readable closed_at")
                found[number] = (state, closed, item.get("updated_at"))
        except (ApiError, OSError, ValueError, KeyError, TypeError, AttributeError) as e:
            raise StateIssueError(f"the {STATE_LABEL} issues cannot be read (page {page}): {type(e).__name__}: {str(e)[:150]}") from e
        if not items:
            return found
    raise StateIssueError(f"the list of {STATE_LABEL} issues did not end after {STATE_MAX_PAGES} pages: truncated")


def _current_and_previous(found: StateIssues) -> tuple[int, ...]:
    opened = sorted(n for n, (state, _, _) in found.items() if state == "open")
    if len(opened) != 1:
        listed = ", ".join(f"#{n}" for n in opened)
        raise StateIssueError(
            f"exactly one open issue labelled `{STATE_LABEL}` and opened by {OWNER} is needed, found {len(opened)}" + (f": {listed}" if listed else "")
        )
    last = max(((closed, n) for n, (state, closed, _) in found.items() if state == "closed"), default=None)
    return (opened[0],) if last is None else (opened[0], last[1])


def find_state_issues(api: Api, repo: str) -> tuple[int, ...]:
    """(current,) or (current, previous): the open issue labelled STATE_LABEL that the OWNER account opened, and the most recently closed such issue.
    Raises StateIssueError unless exactly one such issue is open, or when the list cannot be read (_labelled_state_issues)."""
    return _current_and_previous(_labelled_state_issues(api, repo))


def veto_state_issues(api: Api, repo: str, since: Any) -> tuple[int, ...]:
    """The state issues a `veto #N` may sit on, `since` being PR N's created_at: find_state_issues' answer and every other closed state issue updated
    at or after it (a new comment updates an issue). `previous` is the newest closed_at, so an old issue labelled and closed later takes the real
    previous one's place; this way its vetoes are still read. An issue that lost the label is not.
    Raises StateIssueError as find_state_issues does, and on a time it cannot read."""
    found = _labelled_state_issues(api, repo)
    issues = _current_and_previous(found)
    times = {"the PR's created_at": since, **{f"the updated_at of issue {n}": u for n, (state, _, u) in found.items() if state == "closed"}}
    for what, value in times.items():
        if not (isinstance(value, str) and TIME_RE.fullmatch(value)):
            raise StateIssueError(f"{what} is not a time: {str(value)[:40]!r}")
    later = sorted((n for n, (state, _, u) in found.items() if state == "closed" and u >= since and n not in issues), reverse=True)
    return issues + tuple(later)


def batch_problems(
    api: Api,
    repo: str,
    n: int,
    head: str,
    base: str,
    commits: Sequence[Mapping[str, Any]],
    approval_id: str | None,
    merge_tree: MergeTree,
    labels: Iterable[Any] = (),
    files: Files = (),
    content: Callable[[], list[str]] | None = None,
    facts_run: FactsRun = approve_facts_run,
) -> list[str]:
    """Reasons PR n is not covered by the owner's batch approval (the comment on the state issue), see the module header."""
    try:
        issues = find_state_issues(api, repo)
    except StateIssueError as e:
        return [f"{e}: cannot tell which issue an approval must be on"]
    comment = api.get(f"repos/{repo}/issues/comments/{approval_id}")
    if (comment.get("user") or {}).get("login") != repo.split("/")[0] or comment.get("author_association") != "OWNER":
        return [f"approval comment {approval_id} is not by the owner"]
    on = re.fullmatch(rf"https://api\.github\.com/repos/{re.escape(repo)}/issues/([1-9][0-9]*)", str(comment.get("issue_url") or ""))
    if not on or int(on.group(1)) not in issues:
        where = f"the state issue #{issues[0]}" + (f" or the previous state issue #{issues[1]}" if len(issues) > 1 else "")
        return [f"approval comment {approval_id} is not on {where}"]
    if comment.get("created_at") != comment.get("updated_at"):
        return [f"approval comment {approval_id} was edited after it was posted (post a new batch approval)"]
    entries = approval_entries(comment.get("body") or "")
    if not entries:
        return [f"approval comment {approval_id} is not an anchored `batch approval: #N@sha, ...` first line"]
    if low_risk := low_risk_problems(comment.get("body") or "", labels, files, content):
        return low_risk
    numbers = [num for num, _ in entries]
    if len(set(numbers)) != len(numbers):
        return [f"the batch approval lists a PR twice: {sorted(x for x in set(numbers) if numbers.count(x) > 1)}"]
    if n not in numbers:
        return [f"PR {n} is not in the batch approval ({approval_id})"]
    prefix = dict(entries)[n]
    approved = [c["sha"] for c in commits if c["sha"].startswith(prefix)]
    if len(approved) != 1:
        return [f"approved sha {prefix} is not exactly one of the commits of PR {n}"]
    problems = []
    if any(LOW_RISK_NOTE_RE.fullmatch(x) for x in approval_notes(comment.get("body") or "")):
        problems += low_risk_fact_problems(n, approved[0], facts_run)
    for earlier in numbers[: numbers.index(n)]:
        if not api.get(f"repos/{repo}/pulls/{earlier}").get("merged"):
            problems.append(f"PR {earlier} comes earlier in the batch and is not merged yet (the batch is merged in order)")
    if head != approved[0]:
        problems += update_branch_problems(api, repo, base, head, approved[0], commits, merge_tree)
    return problems


def evaluate(
    api: Api,
    repo: str,
    n: int,
    sha: str,
    kind: str,
    resolve: Resolver,
    approval: str | None = None,
    merge_tree: MergeTree | None = None,
    docs_merge: DocsMerge | None = None,
    facts_run: FactsRun = approve_facts_run,
) -> tuple[Any, list[str]]:
    """(the PR, all reasons it must not be merged); no reasons means ready."""
    pr = api.get(f"repos/{repo}/pulls/{n}")
    problems = []
    if pr["base"]["ref"] != BASE:
        problems.append(f"base is {pr['base']['ref']}, not {BASE}")
    if pr["head"]["sha"] != sha:
        problems.append(f"head is {pr['head']['sha'][:7]}, not {sha[:7]}: the PR changed since it was reviewed")
    state = pr.get("mergeable_state")
    why_not = codeql_case_problem(api, repo, sha) if state == "unstable" else "behind, conflicting, blocked or checks not green"
    if state != "clean" and why_not:
        problems.append(f"mergeable_state is {state}, not clean ({why_not})")  # unstable keeps this prefix, so STATE_WAIT_RE still waits
    commits, files = api.pages(f"repos/{repo}/pulls/{n}/commits"), api.pages(f"repos/{repo}/pulls/{n}/files")
    for what, got, field in (("commits", commits, "commits"), ("files", files, "changed_files")):
        if len(got) != pr.get(field):
            problems.append(f"the API listed {len(got)} {what} but the PR has {pr.get(field)}: list truncated, cannot check them all")
    problems += file_problems(kind, files, resolve)
    problems += sign_off_problems(api, repo, pr["base"]["ref"], sha, kind, files)
    names = [n for f in files for n in (f["filename"], f.get("previous_filename")) if n]
    if kind in ("general", "tasks-sync") and any(n == TASKS_TOML or n.startswith(TASKS_DONE) for n in names):  # R8-02 (#275)
        problems += tasks_problems(api, repo, tasks_base(api, repo, pr["base"]["ref"], sha), sha, files)
    if kind == "general":
        problems += res_xml_problems(api, repo, sha, files)
    if kind == "owner-batch" and pr["head"]["sha"] == sha:  # a moved head is already refused above
        problems += batch_problems(
            api,
            repo,
            n,
            sha,
            pr["base"]["ref"],
            commits,
            approval,
            merge_tree or GitMergeTree(n),
            [x.get("name") for x in pr.get("labels") or []],
            files,
            lambda: general_content_problems(api, repo, pr["base"]["ref"], sha, files),
            facts_run,
        )
    if pr["head"]["sha"] == sha and pr["base"]["ref"] == BASE:  # a moved head or another base is refused above, with nothing to compare
        # the default builds the git helper only when a shared document needs it
        problems += race_problems(api, repo, BASE, sha, files, docs_merge or (lambda head, tip, docs: GitMergeTree(n).document_problems(head, tip, docs)))
    problems += check_problems(api, repo, pr["base"]["ref"], sha)
    return pr, problems


FOLLOW_UP_LABEL = "follow-up"
OWNER_TITLE = "[owner]"  # an owner issue (accident_check.py OWNER_TITLE) is never closed by an agent, whatever labels it carries
FOOTER = "---\n_Generated by [Claude Code](https://claude.ai/code)_"  # the repository's footer for text posted on GitHub (the system rules)
# The words GitHub closes issues for (close, fix, resolve in their three forms), an optional colon, then #N; not inside a longer word, and not
# when #N runs on into a word.
CLOSING_RE = re.compile(r"(?<!\w)(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?):?[ \t]+#([1-9][0-9]*)(?!\w)", re.I)
CODE_SPAN_RE = re.compile(r"```.*?(?:```|\Z)|`[^`\n]*`", re.S)  # a fenced block (unclosed: to the end of the body) or an inline code span
SEE_RE = re.compile(r"^[ \t]*see[ \t]+#([1-9][0-9]*)[ \t]*\.?[ \t]*$", re.I | re.M)  # `see #N` alone on its line, not inside a sentence


def named_issues(body: str | None, own: int | None = None) -> list[int]:
    """The issue numbers a PR body names for closing, in order of appearance, each once, without the PR's own number `own` (M1-271): `Closes #N` and the like
    anywhere, or `see #N` on a line of its own. orch_wake.py's drift line reads the same function."""
    # GitHub closes nothing for code either: blank fenced blocks and inline spans first (newlines stay, so `see #N` lines keep their place)
    text = CODE_SPAN_RE.sub(lambda m: re.sub(r"[^\n]", " ", m.group()), body or "")
    hits = sorted((m.start(), int(m.group(1))) for rx in (CLOSING_RE, SEE_RE) for m in rx.finditer(text))
    return [n for n in dict.fromkeys(num for _, num in hits) if n != own]


def close_followups(api: Api, repo: str, n: int, body: str, merge_sha: Any, out: TextIO, err: TextIO) -> None:
    """Close each open follow-up issue the PR body names, as completed, with a one-line comment (M1-271). The PR is merged already, so nothing here may fail:
    any error is a `warning:` line on err, and the next issue is still tried. An issue that is closed, a pull request or without the label is left alone."""
    commit = merge_sha if isinstance(merge_sha, str) and SHA_RE.fullmatch(merge_sha) else "(merge commit not reported)"
    for num in named_issues(body, n):
        path = f"repos/{repo}/issues/{num}"
        try:
            issue = api.get(path)
            labels = {x.get("name") for x in issue.get("labels") or [] if isinstance(x, dict)}
            owner = str(issue.get("title") or "").strip().lower().startswith(OWNER_TITLE)
            if issue.get("state") != "open" or "pull_request" in issue or FOLLOW_UP_LABEL not in labels or owner:
                continue
            api.send("PATCH", path, {"state": "closed", "state_reason": "completed"})
        except Exception as e:  # noqa: BLE001  # justified: the PR is merged already, no failure here may change the exit status
            print(f"merge_ready: warning: follow-up #{num} not closed after the merge of PR {n}: {type(e).__name__}: {str(e)[:150]}", file=err)
            continue
        print(f"merge_ready: closed follow-up #{num} as completed (PR {n}, merge commit {commit})", file=out)
        try:
            api.send("POST", f"{path}/comments", {"body": f"Closed as completed: fixed by PR #{n}, merge commit {commit}.\n\n{FOOTER}"})
        except Exception as e:  # noqa: BLE001  # justified: as above, a missing comment is only worth a warning
            print(f"merge_ready: warning: follow-up #{num} is closed but its comment was not posted: {type(e).__name__}: {str(e)[:150]}", file=err)


KINDS = {"working-draft-docs", "tasks-sync", "dependabot", "general", "owner-batch"}


PENDING_RE = re.compile(r"^required check .*: (?:pending|missing)")
STATE_WAIT_RE = re.compile(r"^mergeable_state is (?:blocked|unknown|unstable),")
UNKNOWN_RE = re.compile(r"^mergeable_state is unknown,")


def only_waiting(problems: Sequence[str]) -> bool:
    """True if every reason is a required check that is pending or not reported yet (the state is blocked meanwhile): worth waiting for."""
    return any(PENDING_RE.match(p) for p in problems) and all(PENDING_RE.match(p) or STATE_WAIT_RE.match(p) for p in problems)


def only_unknown(problems: Sequence[str]) -> bool:
    """True if GitHub has not computed mergeable_state yet and nothing else is wrong: worth evaluating again (M2-291)."""
    return bool(problems) and all(UNKNOWN_RE.match(p) for p in problems)


def pending_only(api: Api, repo: str, sha: str) -> list[str]:
    """The reasons of check_problems while the required checks on <sha> are only pending or not reported, else []: all that --wait reads between two
    full evaluations (#1023)."""
    problems = check_problems(api, repo, BASE, sha)
    return problems if all(PENDING_RE.match(p) for p in problems) else []


def parse_args(argv: Iterable[str]) -> tuple[bool, str | None, int, str, str] | None:
    """(wait, approval id or None, n, sha, kind), or None for bad usage."""
    wait, approval, rest, it = False, None, [], iter(argv)
    for arg in it:
        if arg == "--wait":
            wait = True
        elif arg == "--approval":
            approval = next(it, "")
            if not approval.isdigit():
                return None
        else:
            rest.append(arg)
    if len(rest) != 3 or not rest[0].isdigit() or not SHA_RE.fullmatch(rest[1]) or rest[2].startswith("-"):
        return None
    return wait, approval, int(rest[0]), rest[1], rest[2]


def main(
    argv: Sequence[str],
    api: Api = None,
    out: TextIO = sys.stdout,
    err: TextIO = sys.stderr,
    resolver: Resolver | None = None,
    sleep: Callable[[float], object] = time.sleep,
    clock: Callable[[], float] = time.monotonic,
    merge_tree: MergeTree | None = None,
    repo: str | None = None,
    docs_merge: DocsMerge | None = None,
    facts_run: FactsRun = approve_facts_run,
) -> int:
    args = parse_args(argv)
    if args is None:
        print("usage: merge_ready.py [--wait] [--approval <comment-id>] <N> <40-hex head sha> <kind>", file=err)
        return 2
    wait, approval, n, sha, kind = args
    if kind not in KINDS:
        print(f"merge_ready: unknown kind {kind!r}; expected one of {', '.join(sorted(KINDS))}", file=err)
        return 2
    if (kind == "owner-batch") != (approval is not None):
        print("merge_ready: --approval <comment-id> goes with kind owner-batch, and only with it", file=err)
        return 2
    try:
        repo = repo or repo_slug.resolve(owner=OWNER)
    except repo_slug.RepoSlugError as e:
        print(f"merge_ready: {e}", file=err)
        return 1
    api = api or GhApi()
    resolve = resolver or ls_remote_resolver()

    def full() -> tuple[Any, list[str]]:
        return evaluate(api, repo, n, sha, kind, resolve, approval, merge_tree, docs_merge, facts_run)

    try:
        deadline = clock() + WAIT_SECONDS
        pr, problems = full()
        unknown_until = None  # set while `unknown` is the only reason
        while problems:
            if only_unknown(problems):
                if unknown_until is None:
                    unknown_until = min(clock() + UNKNOWN_SECONDS, deadline)
                if clock() >= unknown_until:
                    problems.append("timed out waiting for GitHub to compute mergeable_state")
                    break
                sleep(max(0, min(UNKNOWN_POLL, unknown_until - clock())))
                pr, problems = full()
                continue
            if not (wait and only_waiting(problems)):
                break
            unknown_until = None  # a later `unknown`, after the checks, gets its own minute
            if clock() >= deadline:
                problems.append(f"timed out after {WAIT_SECONDS}s waiting for the required checks")
                break
            sleep(max(0, min(WAIT_POLL, deadline - clock())))
            pending = pending_only(api, repo, sha)
            if pending:  # the state reason of the last full evaluation stays with them
                problems = [p for p in problems if STATE_WAIT_RE.match(p)] + pending
            else:  # nothing pending any more: everything again before any merge
                pr, problems = full()
        if problems:
            for p in problems:
                print(f"merge_ready: refused PR {n}: {p}", file=err)
            return 1
        text = {"commit_title": f"{pr['title']} (#{n})", "commit_message": pr.get("body") or ""}  # the text checked above
        merged = api.put(f"repos/{repo}/pulls/{n}/merge", {"merge_method": "squash", "sha": sha, **text})
    except ApiError as e:
        print(f"merge_ready: {e}", file=err)
        return 1
    print(f"merge_ready: squash-merged PR {n} at {sha[:7]} ({kind})", file=out)
    close_followups(api, repo, n, text["commit_message"], merged.get("sha") if isinstance(merged, dict) else None, out, err)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
