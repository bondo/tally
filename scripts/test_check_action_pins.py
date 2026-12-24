"""Tests for scripts/check_action_pins.py (issue #494): every `uses: owner/repo@<sha> # vX.Y` pin is the commit of that tag in that repository.

GitHub resolves a commit that exists only in a fork through the parent repository (an impostor commit), so a pin that only has the format of a
sha proves nothing. The tests run `git ls-remote` against local repositories laid out as <base>/owner/repo; no network.
Run: python3 -I scripts/test_check_action_pins.py"""

import os
import re
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Sequence
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_action_pins as c  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
ENV = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}


def git(cwd: Path, *args: str) -> str:
    return subprocess.run(
        ["git", "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "-c", "tag.gpgsign=false", *args],
        cwd=cwd,
        check=True,
        capture_output=True,
        text=True,
        env=ENV,
    ).stdout.strip()


class Pins(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.tmp = Path(tmp.name)
        self.remotes = self.tmp / "remotes"
        self.root = self.tmp / "repo"
        (self.root / ".github/workflows").mkdir(parents=True)
        self.base = f"{self.remotes}/"

    def remote(self, repo: str, tags: Sequence[str] = (), annotated: Sequence[str] = ()) -> dict[str, str]:
        """A local repository owner/name with one commit per tag; returns {tag: commit sha}."""
        path = self.remotes / repo
        path.mkdir(parents=True)
        git(path, "init", "-q", "-b", "main")
        shas = {}
        for tag in (*tags, *annotated):
            (path / "f").write_text(tag)
            git(path, "add", "f")
            git(path, "commit", "-q", "-m", tag)
            shas[tag] = git(path, "rev-parse", "HEAD")
            git(path, "tag", *(["-a", "-m", tag] if tag in annotated else []), tag)
        return shas

    def workflow(self, name: str, *uses: str) -> None:
        (self.root / ".github/workflows" / name).write_text("name: x\njobs:\n  a:\n    steps:\n" + "".join(f"      - {u}\n" for u in uses))

    def found(self) -> list[str]:
        return c.problems(self.root, self.base, retries=1)

    def test_pins_equal_to_the_commit_of_their_tag_pass_lightweight_and_annotated(self) -> None:
        sha = self.remote("actions/checkout", tags=["v7.0.1"])
        deploy = self.remote("actions/deploy-pages", annotated=["v5.0.1"])  # the tag object has its own sha; the pin is the commit
        self.workflow("ci.yml", f"uses: actions/checkout@{sha['v7.0.1']} # v7.0.1")
        self.workflow("pages.yml", f"uses: actions/deploy-pages@{deploy['v5.0.1']} # v5.0.1")
        self.assertEqual(self.found(), [])

    def test_a_sha_that_is_not_the_commit_of_the_tag_is_flagged(self) -> None:
        self.remote("actions/deploy-pages", annotated=["v5.0.1"])
        for label, sha in (("impostor", "1" * 40), ("another commit of the repository", "2" * 40)):
            with self.subTest(label):
                self.workflow("pages.yml", f"uses: actions/deploy-pages@{sha} # v5.0.1")
                found = self.found()
                self.assertEqual(len(found), 1, found)
                for word in ("pages.yml", "actions/deploy-pages", "v5.0.1", sha[:12]):
                    self.assertIn(word, found[0])

    def test_the_tag_object_sha_of_an_annotated_tag_is_not_the_commit(self) -> None:
        deploy = self.remote("actions/deploy-pages", annotated=["v5.0.1"])
        tag_object = git(self.remotes / "actions/deploy-pages", "rev-parse", "v5.0.1")
        self.assertNotEqual(tag_object, deploy["v5.0.1"])
        self.workflow("pages.yml", f"uses: actions/deploy-pages@{tag_object} # v5.0.1")
        self.assertEqual(len(self.found()), 1)

    def test_a_tag_that_does_not_exist_and_a_repository_that_cannot_be_read_are_flagged(self) -> None:
        sha = self.remote("actions/checkout", tags=["v7.0.1"])["v7.0.1"]
        self.workflow("ci.yml", f"uses: actions/checkout@{sha} # v9.9.9")
        found = self.found()
        self.assertEqual(len(found), 1, found)
        self.assertIn("v9.9.9", found[0])
        self.workflow("ci.yml", f"uses: actions/missing@{sha} # v1.0.0")
        found = self.found()
        self.assertEqual(len(found), 1, found)
        self.assertIn("actions/missing", found[0])

    def test_a_tag_comment_that_is_only_a_prefix_of_another_tag_does_not_match_it(self) -> None:
        sha = self.remote("actions/checkout", tags=["v7.0.10"])["v7.0.10"]
        self.workflow("ci.yml", f"uses: actions/checkout@{sha} # v7.0.1")
        self.assertEqual(len(self.found()), 1)

    def test_a_subpath_action_is_checked_against_its_repository(self) -> None:
        sha = self.remote("github/codeql-action", tags=["v4.39.5"])["v4.39.5"]
        self.workflow("codeql.yml", f"uses: github/codeql-action/init@{sha} # v4.39.5", f"uses: github/codeql-action/analyze@{'3' * 40} # v4.39.5")
        found = self.found()
        self.assertEqual(len(found), 1, found)
        self.assertIn("333333333333", found[0])  # the second pin is the wrong one; the first matched the repository

    def test_every_workflow_file_is_checked_and_local_actions_are_skipped(self) -> None:
        sha = self.remote("actions/checkout", tags=["v7.0.1"])["v7.0.1"]
        self.workflow("ci.yml", f"uses: actions/checkout@{sha} # v7.0.1", "uses: ./.github/actions/local", "uses: $/.github/workflows/ci-slow.yml")
        self.workflow("other.yaml", f"uses: actions/checkout@{'4' * 40} # v7.0.1")
        found = self.found()
        self.assertEqual(len(found), 1, found)
        self.assertIn("other.yaml", found[0])

    def test_a_remote_uses_line_the_pin_pattern_cannot_read_is_flagged_not_skipped(self) -> None:
        sha = self.remote("actions/checkout", tags=["v7.0.1"])["v7.0.1"]
        for comment in ("# v7.0.1-rc1", "# 7.0.1", "# main", ""):
            with self.subTest(comment):
                self.workflow("ci.yml", f"uses: actions/checkout@{sha} # v7.0.1", f"uses: actions/checkout@{sha} {comment}")
                found = self.found()
                self.assertEqual(len(found), 1, found)
                self.assertIn("ci.yml", found[0])
        self.workflow("ci.yml", f"uses: actions/checkout@{sha} # v7.0.1", "uses: actions/checkout@v7")
        self.assertEqual(len(self.found()), 1)

    def test_no_pinned_action_at_all_is_a_finding_so_a_changed_layout_cannot_pass_silently(self) -> None:
        self.workflow("ci.yml", "run: echo hi")
        self.assertEqual(len(self.found()), 1)

    def test_the_real_workflows_are_read_with_a_tag_for_every_pin(self) -> None:
        pins = c.pins(ROOT)
        self.assertGreaterEqual(len(pins), 10)
        self.assertTrue(any(repo == "actions/deploy-pages" for _file, repo, _sha, _tag in pins))
        self.assertTrue(all(len(sha) == 40 and tag.startswith("v") for _file, _repo, sha, tag in pins))

    def test_the_real_workflows_use_the_same_pins_the_hardening_check_accepts(self) -> None:
        # every remote `uses:` line is a pin this check reads (check_ci_hardening.py makes every line one); a local ./ call has no sha (M2-206)
        lines = 0
        for path in (ROOT / ".github/workflows").glob("*.y*ml"):
            lines += len([ln for ln in path.read_text().splitlines() if re.match(r"\s*(?:-\s+)?uses:\s*(?!\./)[\w.-]+/", ln)])
        self.assertEqual(lines, len(c.pins(ROOT)))


if __name__ == "__main__":
    unittest.main()
