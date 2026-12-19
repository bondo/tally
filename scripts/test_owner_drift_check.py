"""Tests for scripts/check_owner_drift.sh (#92): the CI gate that fails when an owner task is `todo` while its GitHub
issue is closed or its PR is merged. A fake `gh` on PATH stands in for GitHub.
Run: python3 -I scripts/test_owner_drift_check.py"""

import json
import os
import shutil
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "check_owner_drift.sh"

FAKE_GH = """#!/usr/bin/env bash
# Fake gh: records every call, fails the first FAKE_GH_FAILS calls, then answers from fixture files.
echo "$*" >> "$FAKE_GH_LOG"
n=$(wc -l < "$FAKE_GH_LOG")
if [ "$n" -le "${FAKE_GH_FAILS:-0}" ]; then echo "gh: HTTP 502" >&2; exit 1; fi
case "$*" in
  *is:pr*) cat "$FAKE_GH_PRS" ;;
  *) # GitHub applies the qualifiers of the issue query: label:owner-todo, is:closed and is:open filter the items
    python3 -I -c 'import json,sys
q = sys.argv[2]
pages = json.load(open(sys.argv[1]))
for p in pages:
    keep = p["items"]
    if "label:owner-todo" in q:
        keep = [i for i in keep if any(l.get("name") == "owner-todo" for l in i.get("labels", []))]
    if "is:closed" in q:
        keep = [i for i in keep if i.get("state") == "closed"]
    if "is:open" in q:
        keep = [i for i in keep if i.get("state") == "open"]
    p["items"] = keep
print(json.dumps(pages))' "$FAKE_GH_ISSUES" "$*" ;;
esac
"""

TASKS = """milestones = ["M0"]

[[milestone]]
id = "M0"
title = "Title M0"
purpose = "Purpose M0."

[[task]]
id = "M0-01"
title = "agent work"
milestone = "M0"
status = "todo"
assignee = "implementer"
risk_class = "B"
risk = "normal"
depends_on = []

[[task]]
id = "M0-O1"
title = "owner work"
milestone = "M0"
status = "todo"
assignee = "owner"
risk = "normal"
depends_on = []
issue = 12

[[task]]
id = "M0-FU"
title = "burn down"
milestone = "M0"
status = "todo"
assignee = "implementer"
risk_class = "B"
risk = "normal"
depends_on = []
"""


def slurp(*items, total=None, incomplete=False):
    """One search/issues page as `gh api --paginate --slurp` prints it."""
    return json.dumps([{"total_count": len(items) if total is None else total, "incomplete_results": incomplete, "items": list(items)}])


class OwnerDriftScriptTest(unittest.TestCase):
    def run_script(self, issues, prs="[]", fails=0, retries="3", tasks=TASKS, repo="acme/widgets", remote=None):
        """repo: GITHUB_REPOSITORY (None: unset). remote: run a copy in a fixture checkout with this `origin` ("" for none), M1-85."""
        with tempfile.TemporaryDirectory() as d:
            d = Path(d)
            script, cwd = SCRIPT, ROOT
            if remote is not None:
                cwd = d / "checkout"
                (cwd / "scripts").mkdir(parents=True)
                for name in ("check_owner_drift.sh", "repo_slug.py", "tasks.py"):
                    shutil.copy(ROOT / "scripts" / name, cwd / "scripts" / name)
                script = cwd / "scripts" / "check_owner_drift.sh"
                git = {"GIT_CONFIG_GLOBAL": os.devnull, "GIT_CONFIG_NOSYSTEM": "1", "PATH": os.environ["PATH"]}
                subprocess.run(["git", "init", "-q", str(cwd)], check=True, env=git)
                if remote:
                    subprocess.run(["git", "-C", str(cwd), "remote", "add", "origin", remote], check=True, env=git)
            (d / "bin").mkdir()
            gh = d / "bin" / "gh"
            gh.write_text(FAKE_GH)
            gh.chmod(gh.stat().st_mode | stat.S_IXUSR)
            (d / "issues.json").write_text(issues)
            (d / "prs.json").write_text(prs)
            (d / "tasks.toml").write_text(tasks)
            env = {
                "PATH": f"{d / 'bin'}:{os.environ['PATH']}",
                "HOME": str(d),
                "FAKE_GH_LOG": str(d / "gh.log"),
                "FAKE_GH_ISSUES": str(d / "issues.json"),
                "FAKE_GH_PRS": str(d / "prs.json"),
                "FAKE_GH_FAILS": str(fails),
                "OWNER_DRIFT_TASKS": str(d / "tasks.toml"),
                "OWNER_DRIFT_RETRIES": retries,
                "OWNER_DRIFT_SLEEP": "0",
            }
            if repo is not None:
                env["GITHUB_REPOSITORY"] = repo
            (d / "gh.log").write_text("")
            p = subprocess.run(["bash", str(script)], capture_output=True, text=True, env=env, cwd=cwd)
            return p.returncode, p.stdout + p.stderr, (d / "gh.log").read_text().splitlines()

    def test_open_issue_with_todo_row_passes(self):
        code, out, _ = self.run_script(slurp({"number": 12, "title": "[owner] M0-O1: x", "state": "open"}))
        self.assertEqual(code, 0, out)
        self.assertIn("no drift", out)

    def test_closed_issue_with_todo_row_fails_and_names_the_task(self):
        code, out, _ = self.run_script(slurp({"number": 12, "title": "[owner] M0-O1: x", "state": "closed"}))
        self.assertEqual(code, 1, out)
        self.assertIn("M0-O1", out)

    def test_searches_the_repository_in_github_repository(self):
        _, _, calls = self.run_script(slurp({"number": 12, "title": "", "state": "open"}))
        self.assertTrue(calls and all("repo:acme/widgets" in c for c in calls), calls)

    def test_without_github_repository_it_searches_the_origin_remote_of_its_checkout(self):
        for remote, slug in (
            ("git@github.com:bondo/listicles2.git", "bondo/listicles2"),
            ("https://github.com/octo-org/renamed-repo", "octo-org/renamed-repo"),
        ):
            code, out, calls = self.run_script(slurp({"number": 12, "title": "", "state": "open"}), repo=None, remote=remote)
            self.assertEqual(code, 0, out)
            self.assertTrue(calls and all(f"repo:{slug} " in c for c in calls), calls)

    def test_github_repository_wins_over_the_remote(self):
        _, _, calls = self.run_script(slurp(), remote="https://github.com/bondo/listicles2")
        self.assertTrue(calls and all("repo:acme/widgets " in c for c in calls), calls)

    def test_no_repository_from_anywhere_fails_before_any_search(self):
        for remote in ("", "https://gitlab.com/x/y.git"):
            code, out, calls = self.run_script(slurp(), repo=None, remote=remote)
            self.assertEqual((code, calls), (1, []), out)
            self.assertIn("origin", out)
        code, out, calls = self.run_script(slurp(), repo="not a slug", remote="https://github.com/bondo/listicles2")
        self.assertEqual((code, calls), (1, []), out)
        self.assertIn("GITHUB_REPOSITORY", out)

    def test_persistent_gh_failure_fails_the_check_after_retries(self):
        code, out, calls = self.run_script(slurp(), fails=99, retries="3")
        self.assertEqual(code, 1, out)
        self.assertEqual(len(calls), 3)
        self.assertIn("gh", out)

    def test_transient_gh_failure_is_retried(self):
        code, out, _ = self.run_script(slurp({"number": 12, "title": "", "state": "open"}), fails=1)
        self.assertEqual(code, 0, out)

    def test_empty_gh_output_is_an_error_not_no_drift(self):
        code, out, _ = self.run_script("")
        self.assertEqual(code, 1, out)
        self.assertNotIn("no drift", out)

    def test_issue_query_does_not_rely_on_the_owner_todo_label(self):
        _, _, calls = self.run_script(slurp())
        issue_calls = [c for c in calls if "is:pr" not in c]
        self.assertTrue(issue_calls and all("is:issue" in c and not any(q in c for q in ("label:", "is:closed", "is:open")) for c in issue_calls), calls)

    def test_closed_unlabelled_issue_linked_by_number_fails(self):
        # live #12-#14 are owner tasks without the owner-todo label; the row links them by `issue = N`
        code, out, _ = self.run_script(slurp({"number": 12, "title": "Set up Firebase", "state": "closed", "labels": []}))
        self.assertEqual(code, 1, out)
        self.assertIn("M0-O1", out)
        self.assertNotIn("no drift", out)

    def test_refiled_issue_open_with_closed_duplicate_passes(self):
        tasks = TASKS.replace("issue = 12\n", "")
        old = {"number": 12, "title": "[owner] M0-O1: x", "state": "closed", "state_reason": "not_planned", "labels": []}
        new = {"number": 30, "title": "[owner] M0-O1: x", "state": "open", "labels": []}
        code, out, _ = self.run_script(slurp(old, new), tasks=tasks)
        self.assertEqual(code, 0, out)
        self.assertIn("no drift", out)

    def test_incomplete_issue_results_fail_the_check(self):
        code, out, _ = self.run_script(slurp(incomplete=True))
        self.assertEqual(code, 1, out)
        self.assertIn("incomplete", out)
        self.assertNotIn("no drift", out)

    def test_issue_results_over_the_search_cap_fail_the_check(self):
        code, out, _ = self.run_script(slurp(total=1001))
        self.assertEqual(code, 1, out)
        self.assertIn("1000", out)
        self.assertNotIn("no drift", out)

    def test_issue_results_at_the_search_cap_are_accepted(self):
        code, out, _ = self.run_script(slurp(total=1000))
        self.assertEqual(code, 0, out)

    def test_incomplete_pr_results_fail_the_check(self):
        code, out, _ = self.run_script(slurp(), prs=slurp(incomplete=True))
        self.assertEqual(code, 1, out)
        self.assertIn("incomplete", out)

    def test_pr_results_over_the_search_cap_fail_the_check(self):
        code, out, _ = self.run_script(slurp(), prs=slurp(total=1001))
        self.assertEqual(code, 1, out)
        self.assertIn("1000", out)

    def test_merged_pr_with_todo_row_fails_and_names_the_task(self):
        tasks = TASKS.replace("issue = 12", "pr = 77")
        merged = {"number": 77, "title": "x", "state": "closed", "pull_request": {"merged_at": "2026-11-01T00:00:00Z"}}
        code, out, _ = self.run_script(slurp(), prs=slurp(merged), tasks=tasks)
        self.assertEqual(code, 1, out)
        self.assertIn("M0-O1", out)

    def test_unmerged_pr_number_with_todo_row_passes(self):
        tasks = TASKS.replace("issue = 12", "pr = 77")
        other = {"number": 78, "title": "x", "state": "closed", "pull_request": {"merged_at": "2026-11-01T00:00:00Z"}}
        code, out, _ = self.run_script(slurp(), prs=slurp(other), tasks=tasks)
        self.assertEqual(code, 0, out)


class ScriptFileTest(unittest.TestCase):
    def test_script_exists_and_is_executable(self):
        self.assertTrue(SCRIPT.is_file(), "scripts/check_owner_drift.sh must exist")
        self.assertTrue(os.access(SCRIPT, os.X_OK), "scripts/check_owner_drift.sh must be executable")


if __name__ == "__main__":
    unittest.main()
