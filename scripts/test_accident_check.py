"""Tests for scripts/accident_check.py (M1-157). Run: python3 -I scripts/test_accident_check.py

One fixture per accident case of ORCHESTRATION 7.6 item 2, (a) to (e), and its clean twin; the open PRs' states; and the
inputs that cannot be judged (a problem, never a clean check)."""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import accident_check  # noqa: E402  # justified: must follow the sys.path insert above

SINCE = "2026-11-23T05:27:24Z"
BEFORE = "2026-11-22T10:00:00Z"
AFTER = "2026-11-23T06:00:00Z"
SHA = "0123456789abcdef0123456789abcdef01234567"


def pr(number, ref="claude/work", sha=SHA, draft=True, labels=(), state="clean", repo="bondo/tally"):
    return {
        "number": number,
        "draft": draft,
        "mergeable_state": state,
        "commits": 1,
        "labels": [{"name": n} for n in labels],
        "head": {"ref": ref, "sha": sha, "repo": {"full_name": repo} if repo else None},
        "base": {"repo": {"full_name": "bondo/tally"}},
    }


def merged(number, by, at=AFTER, labels=(), sha=SHA):
    return {
        "number": number,
        "merged_at": at,
        "merged_by": {"login": by} if by else None,
        "labels": [{"name": n} for n in labels],
        "head": {"ref": "claude/old", "sha": sha},
    }


def issue(number, title, by, at=AFTER):
    return {"number": number, "title": title, "state": "closed", "closed_at": at, "closed_by": {"login": by} if by else None}


def commit(sha, author_login, committer_login="web-flow", name="Someone", email="someone@example.com"):
    who = {"login": author_login} if author_login else None
    return {
        "sha": sha,
        "author": who,
        "committer": {"login": committer_login},
        "commit": {"author": {"name": name, "email": email}, "committer": {"name": "GitHub", "email": "noreply@github.com"}},
    }


AGENT = commit("a" * 40, "claude", "claude", "Claude", "noreply@anthropic.com")
OWNER_VIA_MCP = commit("b" * 40, "bondo", "web-flow", "Bjarke", "owner@example.com")
FOREIGN = commit("c" * 40, "carol", "web-flow", "Carol", "carol@example.com")


def note(text, login="bondo"):
    return {"id": 1, "user": {"login": login}, "body": text}


def inputs(**override):
    """A clean wake: one open agent PR on an existing branch with an agent commit, nothing merged or closed since the cursor."""
    base = {
        "open-prs": [pr(12)],
        "merged-prs": [merged(10, "bondo")],
        "closed-issues": [issue(5, "[owner] Decide the name", "bondo")],
        "state-comments": [],
        "pr-checks": {"12": [{"name": "build", "status": "completed", "conclusion": "success"}]},
        "pr-commits": {"12": [AGENT]},
        "pr-branches": {"12": 200},
        "agent-branches": ["claude/work"],  # the state body's `branches` rows (7.6 item 2(e), owner decision 7403202708 item 1 on #545)
    }
    base.update(override)
    return base


def hits_of(**override):
    hits, problems = accident_check.check(inputs(**override), SINCE)
    return hits, problems


class CleanTests(unittest.TestCase):
    def test_a_clean_wake_has_no_hit_and_no_problem(self):
        self.assertEqual(hits_of(), ([], []))

    def test_nothing_open_nothing_merged_is_clean(self):
        self.assertEqual(hits_of(**{"open-prs": [], "merged-prs": [], "closed-issues": [], "pr-checks": {}, "pr-commits": {}, "pr-branches": {}}), ([], []))


class MergedByTests(unittest.TestCase):  # (a)
    def test_a_pr_merged_by_someone_else_is_a_hit(self):
        hits, problems = hits_of(**{"merged-prs": [merged(10, "carol")]})
        self.assertEqual(problems, [])
        self.assertEqual(len(hits), 1)
        self.assertIn("(a)", hits[0])
        self.assertIn("#10", hits[0])
        self.assertIn("carol", hits[0])

    def test_clean_twin_the_owner_merged_it(self):
        self.assertEqual(hits_of(**{"merged-prs": [merged(10, "bondo")]}), ([], []))

    def test_a_merge_before_the_last_wake_is_not_this_wakes_business(self):
        self.assertEqual(hits_of(**{"merged-prs": [merged(10, "carol", BEFORE)]}), ([], []))

    def test_a_merge_exactly_at_the_cursor_is_checked(self):
        self.assertEqual(len(hits_of(**{"merged-prs": [merged(10, "carol", SINCE)]})[0]), 1)

    def test_a_merged_pr_without_merged_by_is_a_problem_not_clean(self):
        hits, problems = hits_of(**{"merged-prs": [merged(10, None)]})
        self.assertEqual(hits, [])
        self.assertEqual(len(problems), 1)
        self.assertIn("#10", problems[0])


class ClosedOwnerIssueTests(unittest.TestCase):  # (b)
    def test_an_owner_issue_closed_by_someone_else_is_a_hit(self):
        hits, _ = hits_of(**{"closed-issues": [issue(5, "[owner] Decide the name", "carol")]})
        self.assertEqual(len(hits), 1)
        self.assertIn("(b)", hits[0])
        self.assertIn("#5", hits[0])
        self.assertIn("carol", hits[0])

    def test_clean_twin_the_owner_closed_it(self):
        self.assertEqual(hits_of(**{"closed-issues": [issue(5, "[owner] Decide the name", "bondo")]}), ([], []))

    def test_an_issue_without_the_owner_title_is_not_checked(self):
        self.assertEqual(hits_of(**{"closed-issues": [issue(6, "Typo in the sign-in text", "carol")]}), ([], []))

    def test_a_close_before_the_last_wake_is_not_checked(self):
        self.assertEqual(hits_of(**{"closed-issues": [issue(5, "[owner] Decide the name", "carol", BEFORE)]}), ([], []))

    def test_a_closed_owner_issue_without_closed_by_is_a_problem_not_clean(self):
        hits, problems = hits_of(**{"closed-issues": [issue(5, "[owner] Decide the name", None)]})
        self.assertEqual(hits, [])
        self.assertIn("#5", problems[0])


class SteeringLabelTests(unittest.TestCase):  # (c), on an open PR and (R1-01) on a PR merged since the last wake
    def labelled(self, kind, label, comments, at=AFTER, sha=SHA):
        if kind == "open":
            return hits_of(**{"open-prs": [pr(12, labels=[label], sha=sha)], "state-comments": comments})
        return hits_of(**{"merged-prs": [merged(12, "bondo", at, labels=[label], sha=sha)], "state-comments": comments})

    def each(self, label, comments, want, **kw):
        for kind in ("open", "merged"):
            with self.subTest(kind=kind):
                hits, problems = self.labelled(kind, label, comments, **kw)
                self.assertEqual(problems, [])
                self.assertEqual(len(hits), want, hits)
                for part in hits:
                    self.assertTrue("(c)" in part and "#12" in part and label in part)

    def test_big_pr_without_a_record_is_a_hit(self):
        self.each("big-pr", [], 1)

    def test_clean_twin_big_pr_recorded_by_the_owner(self):
        self.each("big-pr", [note("big-pr on #12: one concern, head 0123456, round 1")], 0)

    def test_golden_update_needs_the_head_sha_in_the_record(self):
        self.each("golden-update", [note("golden-update on #12, round 1")], 1)
        self.each("golden-update", [note("golden-update on #12, head 0123456, round 1")], 0)
        self.each("golden-update", [note("golden-update on #12, head 89abcde, round 1")], 1)  # another head

    def test_a_record_by_someone_else_or_for_another_pr_does_not_count(self):
        for text, login in (("big-pr on #12", "carol"), ("big-pr on #123", "bondo"), ("big-pr on #1", "bondo"), ("golden-update on #12 head 0123456", "bondo")):
            with self.subTest(text=text, login=login):
                self.each("big-pr", [note(text, login=login)], 1)

    def test_other_labels_are_not_steering_labels(self):
        self.each("area:ui", [], 0)

    def test_a_pr_merged_before_the_last_wake_is_not_judged_again(self):
        self.assertEqual(self.labelled("merged", "big-pr", [], at=BEFORE), ([], []))


# M1-228: a golden-update note names the SHA of the round it was written for; GitHub's update-branch merges of main after it (#777's cc79764)
# must not make it a false hit. Chain: NOTED (the note's sha) <- M1 (merge of main) <- HEAD; main's commits are the second parents.
NOTED, M1, M2 = "c2599ec" + "0" * 33, "cc79764" + "1" * 33, "dddddd1" + "2" * 33
MAIN1, MAIN2 = "e" * 40, "f" * 40
TREE = {NOTED: "t0", M1: "t1", M2: "t2"}


def api_commit(sha, parents, tree=None):
    base = commit(sha, "bondo")
    return {**base, "parents": [{"sha": p} for p in parents], "commit": {**base["commit"], "tree": {"sha": tree or TREE[sha]}}}


class FakeApi:
    """The two answers the follower asks of GitHub: compare base...x (is x in main) and the files a merge changed against its first parent."""

    def __init__(self, files=(), status="behind"):
        self.files, self.status = list(files), status

    def get(self, path):
        if "/compare/" in path and "..." in path and path.rsplit("...", 1)[0].endswith("main"):
            return {"status": self.status}
        return {"files": [f if isinstance(f, dict) else {"filename": f} for f in self.files]}


def merge_tree_of(table):
    """merge_tree(p1, p2) -> git's automatic tree, from a table; a missing pair is a conflict (None)."""
    return lambda p1, p2: table.get((p1, p2))


GOLDEN = "app/src/test/screenshots/AccountScreen_da_dark.png"


class GoldenFollowTests(unittest.TestCase):
    def run_check(self, commits, head=M1, files=(), table=None, status="behind", note_sha="c2599ec", api=True):
        prs = [merged(777, "bondo", labels=["golden-update"], sha=head)]
        inp = inputs(
            **{
                "merged-prs": prs,
                "state-comments": [note(f"golden-update on #777, head {note_sha}, round 1")],
                "pr-commits": {"12": [AGENT], **({"777": commits} if commits is not None else {})},
            }
        )
        tree = merge_tree_of(table if table is not None else {(NOTED, MAIN1): "t1"})
        follow = dict(api=FakeApi(files, status), repo="bondo/tally", base="main", merge_tree=tree) if api else {}
        return accident_check.check(inp, SINCE, **follow)

    def chain(self):
        return [api_commit(NOTED, ["9" * 40]), api_commit(M1, [NOTED, MAIN1])]

    def test_777s_shape_an_update_branch_merge_after_the_note_passes(self):
        self.assertEqual(self.run_check(self.chain()), ([], []))

    def test_two_update_branch_merges_pass(self):
        chain = [*self.chain(), api_commit(M2, [M1, MAIN2])]
        self.assertEqual(self.run_check(chain, head=M2, table={(NOTED, MAIN1): "t1", (M1, MAIN2): "t2"}), ([], []))

    def test_a_hand_resolved_merge_after_the_note_hits(self):
        hits, problems = self.run_check(self.chain(), table={(NOTED, MAIN1): "other-tree"})
        self.assertEqual(problems, [])
        self.assertTrue(len(hits) == 1 and "(c)" in hits[0] and "#777" in hits[0], hits)

    def test_a_conflicting_merge_hits(self):
        self.assertEqual(len(self.run_check(self.chain(), table={})[0]), 1)

    def test_a_later_non_merge_commit_hits(self):
        chain = [api_commit(NOTED, ["9" * 40]), api_commit(M1, [NOTED])]
        self.assertEqual(len(self.run_check(chain)[0]), 1)

    def test_a_merge_whose_second_parent_is_not_main_hits(self):
        self.assertEqual(len(self.run_check(self.chain(), status="diverged")[0]), 1)

    def test_a_merge_that_changes_a_golden_hits(self):
        hits, problems = self.run_check(self.chain(), files=[GOLDEN])
        self.assertEqual(problems, [])
        self.assertEqual(len(hits), 1, hits)

    def test_a_merge_that_renames_a_golden_away_hits(self):  # trace: M2-300 (#899)
        moved = {"filename": "docs/screens/home.png", "status": "renamed", "previous_filename": GOLDEN}
        hits, problems = self.run_check(self.chain(), files=[moved])
        self.assertEqual(problems, [])
        self.assertEqual(len(hits), 1, hits)

    def test_a_cut_off_compare_file_list_is_a_problem_never_a_pass(self):
        """The compare API lists at most 300 files; the 301st may be a golden (R1-01 of #836)."""
        files = [f"app/src/main/K{i}.kt" for i in range(accident_check.merge_ready.COMPARE_FILES_CAP)]
        hits, problems = self.run_check(self.chain(), files=files)
        self.assertEqual(len(hits), 1)
        self.assertTrue(any("300" in x or "cut" in x for x in problems), problems)
        self.assertEqual(self.run_check(self.chain(), files=files[:-1]), ([], []))  # one file fewer is the whole list

    def test_a_png_outside_the_screenshots_directory_is_not_a_golden(self):
        self.assertEqual(self.run_check(self.chain(), files=["docs/product/wireframes/home.png"]), ([], []))

    def test_a_merge_that_changes_only_other_files_passes(self):
        self.assertEqual(self.run_check(self.chain(), files=["README.md", "app/src/test/screenshots/notes.txt"]), ([], []))

    def test_an_unreadable_commit_list_is_a_problem_never_a_pass(self):
        for commits in (None, []):
            with self.subTest(commits=commits):
                hits, problems = self.run_check(commits)
                self.assertEqual(len(hits), 1)
                self.assertTrue(problems)

    def test_a_commit_list_without_parents_is_a_problem_never_a_pass(self):
        bare = [{k: v for k, v in c.items() if k != "parents"} for c in self.chain()]
        hits, problems = self.run_check(bare)
        self.assertEqual(len(hits), 1)
        self.assertTrue(problems)

    def test_a_head_that_is_the_noted_sha_needs_no_follower(self):
        self.assertEqual(self.run_check(None, head=NOTED + "", api=False), ([], []))

    def test_a_note_for_a_sha_not_in_the_pr_still_hits(self):
        self.assertEqual(len(self.run_check(self.chain(), note_sha="abcdef0")[0]), 1)

    def test_without_a_follower_the_old_behaviour_holds(self):
        self.assertEqual(len(self.run_check(self.chain(), api=False)[0]), 1)

    def test_merge_tree_for_builds_the_merge_tree_per_pr_number(self):
        seen = []
        inp = inputs(
            **{
                "merged-prs": [merged(777, "bondo", labels=["golden-update"], sha=M1)],
                "state-comments": [note("golden-update on #777, head c2599ec")],
                "pr-commits": {"12": [AGENT], "777": self.chain()},
            }
        )
        out = accident_check.check(
            inp, SINCE, api=FakeApi(), repo="bondo/tally", base="main", merge_tree_for=lambda n: seen.append(n) or merge_tree_of({(NOTED, MAIN1): "t1"})
        )
        self.assertEqual((out, seen), (([], []), [777]))

    def test_an_unreadable_merge_tree_is_a_problem_never_a_pass(self):
        def boom(p1, p2):
            raise accident_check.merge_ready.MergeCheckError("git fetch failed")

        inp = inputs(
            **{
                "merged-prs": [merged(777, "bondo", labels=["golden-update"], sha=M1)],
                "state-comments": [note("golden-update on #777, head c2599ec")],
                "pr-commits": {"12": [AGENT], "777": self.chain()},
            }
        )
        hits, problems = accident_check.check(inp, SINCE, api=FakeApi(), repo="bondo/tally", base="main", merge_tree=boom)
        self.assertEqual(len(hits), 1)
        self.assertTrue(problems)


def pr_note(text, login="bondo", association="OWNER", edited=False):
    when = "2026-11-23T06:00:00Z"
    return {
        "id": 9,
        "user": {"login": login},
        "author_association": association,
        "body": text,
        "created_at": when,
        "updated_at": "2026-11-23T07:00:00Z" if edited else when,
    }


GOLDEN_NOTE = f"golden-update: #12 at {SHA[:7]}, round 1: goldens intended"
BIG_NOTE = "big-pr: #12, one concern"


class PrNoteTests(unittest.TestCase):  # trace: M1-291 (#1027): the note is on the PR it labels
    def run_check(self, label, comments, number="12"):
        return accident_check.check(inputs(**{"open-prs": [pr(12, labels=[label])], "pr-notes": {number: comments}}), SINCE)

    def test_an_owner_note_on_the_labelled_pr_records_the_label(self):
        for label, text in (("golden-update", GOLDEN_NOTE), ("big-pr", BIG_NOTE), ("big-pr", BIG_NOTE + "\n\n---\n_footer_")):
            with self.subTest(text=text):
                self.assertEqual(self.run_check(label, [pr_note(text)]), ([], []))

    def test_a_label_with_no_note_hits(self):
        for label in accident_check.STEERING_LABELS:
            with self.subTest(label=label):
                self.assertEqual(len(self.run_check(label, [])[0]), 1)

    def test_a_note_by_another_account_hits(self):
        for label, text in (("golden-update", GOLDEN_NOTE), ("big-pr", BIG_NOTE)):
            for who in ({"login": "carol", "association": "COLLABORATOR"}, {"login": "carol"}, {"association": "NONE"}):
                with self.subTest(label=label, **who):
                    self.assertEqual(len(self.run_check(label, [pr_note(text, **who)])[0]), 1)

    def test_an_edited_note_hits(self):
        for label, text in (("golden-update", GOLDEN_NOTE), ("big-pr", BIG_NOTE)):
            with self.subTest(label=label):
                self.assertEqual(len(self.run_check(label, [pr_note(text, edited=True)])[0]), 1)

    def test_a_comment_that_only_mentions_the_label_hits(self):
        """A PR thread is full of findings and results that name the label and the PR."""
        for label, text in (
            ("golden-update", f"R1-01: the golden-update label on #12 at {SHA[:7]}, round 1"),
            ("golden-update", f"see below\n{GOLDEN_NOTE}"),
            ("golden-update", f"golden-update: #12 at {SHA[:7]}: goldens intended"),  # no round
            ("golden-update", f"golden-update: #120 at {SHA[:7]}, round 1"),
            ("golden-update", f"golden-update: #12 at abcdef0, round 1 (head is {SHA[:7]})"),  # only the noted SHA counts
            ("big-pr", "WORKER-RESULT: big-pr needed for #12"),
            ("big-pr", "big-pr: #120, one concern"),
            ("big-pr", "big-pr: #7, like #12"),
        ):
            with self.subTest(text=text):
                self.assertEqual(len(self.run_check(label, [pr_note(text)])[0]), 1)

    def test_a_note_on_another_prs_thread_does_not_count(self):
        self.assertEqual(len(self.run_check("big-pr", [pr_note(BIG_NOTE)], number="13")[0]), 1)

    def test_a_note_on_a_merged_pr_records_its_label(self):
        for label, text in (("golden-update", GOLDEN_NOTE), ("big-pr", BIG_NOTE)):
            with self.subTest(label=label):
                inp = inputs(**{"merged-prs": [merged(12, "bondo", labels=[label])], "pr-notes": {"12": [pr_note(text)]}})
                self.assertEqual(accident_check.check(inp, SINCE), ([], []))

    def test_a_note_on_the_state_issue_still_counts(self):
        inp = inputs(**{"open-prs": [pr(12, labels=["big-pr"])], "state-comments": [note("big-pr on #12")], "pr-notes": {"12": []}})
        self.assertEqual(accident_check.check(inp, SINCE), ([], []))

    def test_a_wrong_shaped_pr_notes_file_is_a_problem(self):
        for bad in ([], {"12": "x"}, {"12": [1]}):
            with self.subTest(bad=bad):
                usable, problems = accident_check.usable(inputs(**{"pr-notes": bad}))
                self.assertNotIn("pr-notes", usable)
                self.assertEqual(len(problems), 1)


class PushApi(FakeApi):
    """compare base...noted: the files of the PR at the noted head; compare noted...head: the files of the push."""

    def __init__(self, before=("app/src/main/kotlin/A.kt",), pushed=(GOLDEN,), pushed_entries=None):
        super().__init__(status="diverged")
        self.before = [{"filename": f} for f in before]
        self.pushed = pushed_entries if pushed_entries is not None else [{"filename": f} for f in pushed]

    def get(self, path):
        if path.endswith(f"compare/main...{NOTED}"):
            return {"status": "ahead", "files": self.before}
        if path.endswith(f"compare/{NOTED}...{M1}"):
            return {"files": self.pushed}
        return super().get(path)


class GoldenPushTests(unittest.TestCase):  # trace: M1-291 (#886): note at the reviewed head, then the held goldens are pushed
    def run_check(self, api=None, commits=None, head=M1, comments=None, where="pr-notes"):
        comments = [pr_note(f"golden-update: #12 at {NOTED[:7]}, round 1: goldens intended")] if comments is None else comments
        chain = [api_commit(NOTED, ["9" * 40]), api_commit(M1, [NOTED])] if commits is None else commits
        over = {"pr-notes": {"12": comments}} if where == "pr-notes" else {"state-comments": comments}
        inp = inputs(**{"open-prs": [pr(12, sha=head, labels=["golden-update"])], "pr-commits": {"12": chain}, **over})
        return accident_check.check(inp, SINCE, api=api or PushApi(), repo="bondo/tally", base="main", merge_tree=merge_tree_of({}))

    def assert_hit(self, **kw):
        hits = [h for h in self.run_check(**kw)[0] if not h.startswith("(e)")]  # a foreign commit is also its own hit
        self.assertTrue(len(hits) == 1 and "(c)" in hits[0], hits)

    def test_one_golden_only_commit_on_the_noted_head_passes(self):
        for where in ("pr-notes", "state-comments"):
            with self.subTest(where=where):
                self.assertEqual(self.run_check(where=where), ([], []))

    def test_a_push_that_changes_anything_else_hits(self):
        for files in ((GOLDEN, "app/src/main/kotlin/A.kt"), ("docs/x.png",), ()):
            with self.subTest(files=files):
                self.assert_hit(api=PushApi(pushed=files))

    def test_a_file_renamed_into_the_goldens_hits(self):
        entry = {"filename": GOLDEN, "status": "renamed", "previous_filename": "app/src/main/res/drawable/a.png"}
        self.assert_hit(api=PushApi(pushed_entries=[entry]))

    def test_goldens_changed_after_the_re_check_hit(self):  # goldens at the noted head were reviewed: not the held push
        self.assert_hit(api=PushApi(before=(GOLDEN,)))

    def test_a_second_golden_commit_hits(self):
        chain = [api_commit(NOTED, ["9" * 40]), api_commit(M1, [NOTED]), api_commit(M2, [M1])]
        self.assert_hit(commits=chain, head=M2)

    def test_a_merge_as_the_push_hits(self):
        self.assert_hit(commits=[api_commit(NOTED, ["9" * 40]), api_commit(M1, [NOTED, MAIN1])])

    def test_a_foreign_golden_commit_hits(self):
        foreign = {**api_commit(M1, [NOTED]), "author": {"login": "carol"}, "committer": {"login": "carol"}}
        self.assert_hit(commits=[api_commit(NOTED, ["9" * 40]), foreign])

    def test_no_note_or_a_note_that_does_not_count_hits(self):
        text = f"golden-update: #12 at {NOTED[:7]}, round 1"
        for name, comments in (
            ("none", []),
            ("another account", [pr_note(text, login="carol", association="COLLABORATOR")]),
            ("edited", [pr_note(text, edited=True)]),
            ("loose mention", [pr_note(f"golden-update on #12, head {NOTED[:7]}")]),
        ):
            with self.subTest(name=name):
                self.assert_hit(comments=comments)
        self.assert_hit(comments=[pr_note(f"golden-update on #12, head {NOTED[:7]}, round 1")], where="state-comments")

    def test_a_golden_note_never_records_big_pr(self):  # The held push allowance is the golden-update label's only
        chain, golden = [api_commit(NOTED, ["9" * 40]), api_commit(M1, [NOTED])], pr_note(f"golden-update: #12 at {NOTED[:7]}, round 1")
        inp = inputs(**{"open-prs": [pr(12, sha=M1, labels=["big-pr"])], "pr-commits": {"12": chain}, "state-comments": [golden]})
        hits, _ = accident_check.check(inp, SINCE, api=PushApi(), repo="bondo/tally", base="main", merge_tree=merge_tree_of({}))
        self.assertTrue(len(hits) == 1 and "(c)" in hits[0] and "big-pr" in hits[0], hits)

    def test_a_merged_pr_needs_the_note_at_its_head(self):  # The re-check and the new note are owed before the merge: the allowance is for an open PR only
        over = {
            "merged-prs": [merged(12, "bondo", labels=["golden-update"], sha=M1)],
            "open-prs": [],
            "pr-notes": {"12": [pr_note(f"golden-update: #12 at {NOTED[:7]}, round 1")]},
        }
        chain = [api_commit(NOTED, ["9" * 40]), api_commit(M1, [NOTED])]
        hits, _ = accident_check.check(
            inputs(**over, **{"pr-commits": {"12": chain}}), SINCE, api=PushApi(), repo="bondo/tally", base="main", merge_tree=merge_tree_of({})
        )
        self.assertEqual(len(hits), 1, hits)

    def test_only_the_newest_golden_note_allows_a_push(self):  # the re-check's note ends the earlier one's
        first = pr_note(f"golden-update: #12 at {NOTED[:7]}, round 1")
        later = {**pr_note("golden-update: #12 at abcdef0, round 2"), "id": 10}
        self.assert_hit(comments=[first, later])
        self.assert_hit(comments=[later, first])

    def test_an_unreadable_parent_is_a_hit_never_a_crash(self):
        for parents in (["x"], [None], [{}]):
            with self.subTest(parents=parents):
                tip = {**api_commit(M1, [NOTED]), "parents": parents}
                self.assert_hit(commits=[api_commit(NOTED, ["9" * 40]), tip])

    def test_a_cut_off_file_list_is_a_problem_never_a_pass(self):
        many = [f"app/src/main/K{i}.kt" for i in range(accident_check.merge_ready.COMPARE_FILES_CAP)]
        goldens = [f"app/src/test/screenshots/{i}.png" for i in range(accident_check.merge_ready.COMPARE_FILES_CAP)]
        for api in (PushApi(before=many), PushApi(pushed=goldens)):
            hits, problems = self.run_check(api=api)
            self.assertEqual(len(hits), 1)
            self.assertTrue(problems)


class HeadBranchTests(unittest.TestCase):  # (d)
    def test_an_open_pr_whose_head_branch_is_gone_is_a_hit(self):
        hits, _ = hits_of(**{"pr-branches": {"12": 404}})
        self.assertEqual(len(hits), 1)
        self.assertIn("(d)", hits[0])
        self.assertIn("#12", hits[0])
        self.assertIn("claude/work", hits[0])

    def test_clean_twin_the_branch_exists(self):
        self.assertEqual(hits_of(**{"pr-branches": {"12": 200}}), ([], []))

    def test_a_deleted_head_repository_is_a_gone_branch(self):
        hits, _ = hits_of(**{"open-prs": [pr(12, repo=None)], "pr-branches": {"12": 404}})
        self.assertIn("(d)", hits[0])

    def test_an_unanswered_or_odd_status_is_a_problem_not_clean(self):
        for branches in ({}, {"12": 500}, {"12": None}):
            with self.subTest(branches=branches):
                hits, problems = hits_of(**{"pr-branches": branches})
                self.assertEqual(hits, [])
                self.assertIn("#12", problems[0])


class ForeignCommitTests(unittest.TestCase):  # (e)
    def commits(self, *cs, ref="claude/work", listed=("claude/work",)):
        return hits_of(**{"open-prs": [pr(12, ref=ref)], "pr-commits": {"12": list(cs)}, "agent-branches": list(listed)})

    def test_a_collaborators_web_edit_is_foreign(self):
        hits, _ = self.commits(AGENT, FOREIGN)
        self.assertEqual(len(hits), 1)
        self.assertIn("(e)", hits[0])
        self.assertIn("#12", hits[0])
        self.assertIn("carol", hits[0])
        self.assertIn("cccccccc", hits[0])  # the short sha, to find the commit

    def test_clean_twin_agent_and_owner_commits(self):
        self.assertEqual(self.commits(AGENT, OWNER_VIA_MCP), ([], []))

    def test_the_owner_as_committer_counts_as_the_owner(self):
        self.assertEqual(self.commits(commit("d" * 40, "someone-else", "bondo")), ([], []))

    def test_the_agent_identity_is_judged_by_the_author_field(self):
        pretender = commit("e" * 40, "mallory", "web-flow", "Claude", "mallory@example.com")
        self.assertEqual(len(self.commits(pretender)[0]), 1)
        committer_only = commit("f" * 40, "mallory", "claude", "Mallory", "mallory@example.com")
        self.assertEqual(len(self.commits(committer_only)[0]), 1)

    def test_a_co_authored_by_trailer_does_not_make_a_commit_the_agents(self):
        trailer = dict(FOREIGN, commit=dict(FOREIGN["commit"], message="x\n\nCo-Authored-By: Claude <noreply@anthropic.com>"))
        self.assertEqual(len(self.commits(trailer)[0]), 1)

    def test_a_commit_without_any_author_is_foreign(self):
        self.assertEqual(len(self.commits(commit("9" * 40, None, "web-flow", "", ""))[0]), 1)

    def test_a_listed_pr_without_a_commit_list_is_a_problem_not_clean(self):
        hits, problems = hits_of(**{"pr-commits": {}})
        self.assertEqual(hits, [])
        self.assertIn("#12", problems[0])

    def test_an_empty_commit_list_is_a_problem_not_clean(self):
        _, problems = hits_of(**{"pr-commits": {"12": []}})
        self.assertIn("#12", problems[0])


TASK_REF = "m1/orch-wake-157"


class AgentBranchTests(unittest.TestCase):  # (e): an agent branch is one the state body lists, not one with a name prefix (M1-178)
    TASK = "m1/orch-wake-157"  # a task branch the orchestrator names
    LISTED = (TASK, "tooling/accident-agent-branches-178")

    def judged(self, ref, *cs, listed=LISTED):
        return hits_of(**{"open-prs": [pr(12, ref=ref)], "pr-commits": {"12": list(cs)}, "agent-branches": list(listed)})

    def test_a_listed_agent_branch_that_is_not_a_claude_branch_is_judged(self):
        hits, problems = self.judged(self.TASK, AGENT, FOREIGN)
        self.assertEqual(problems, [])
        self.assertEqual(len(hits), 1)
        self.assertIn("(e)", hits[0])
        self.assertIn("#12", hits[0])
        self.assertIn("carol", hits[0])

    def test_clean_twin_a_listed_agent_branch_with_agent_and_owner_commits(self):
        self.assertEqual(self.judged(self.TASK, AGENT, OWNER_VIA_MCP), ([], []))

    def test_an_unlisted_branch_is_not_judged_a_collaborators_pr_is_foreign_by_design(self):
        self.assertEqual(self.judged("carol/fix-typo", FOREIGN), ([], []))

    def test_clean_twin_an_unlisted_branch_with_agent_commits(self):
        self.assertEqual(self.judged("carol/fix-typo", AGENT), ([], []))

    def test_a_claude_branch_that_is_not_listed_is_not_judged(self):
        self.assertEqual(self.judged("claude/stray", FOREIGN), ([], []))

    def test_clean_twin_the_same_claude_branch_once_listed_is_judged(self):
        hits, _ = self.judged("claude/stray", AGENT, FOREIGN, listed=("claude/stray",))
        self.assertEqual(len(hits), 1)
        self.assertIn("(e)", hits[0])
        self.assertEqual(self.judged("claude/stray", AGENT, listed=("claude/stray",)), ([], []))

    def test_a_listed_name_is_matched_whole_never_as_a_prefix_or_case_insensitively(self):
        for ref in (self.TASK + "-2", "m1/orch-wake", self.TASK.upper(), "x/" + self.TASK):
            with self.subTest(ref=ref):
                self.assertEqual(self.judged(ref, FOREIGN), ([], []))

    def test_an_empty_list_judges_no_branch(self):
        self.assertEqual(self.judged(self.TASK, FOREIGN, listed=()), ([], []))

    def test_without_the_list_part_e_is_skipped_for_the_reader_to_report(self):
        raw = inputs(**{"open-prs": [pr(12, ref=self.TASK)], "pr-commits": {"12": [FOREIGN]}})
        del raw["agent-branches"]
        self.assertEqual(accident_check.check(raw, SINCE), ([], []))

    def test_a_listed_branch_without_a_commit_list_is_a_problem_not_clean(self):
        hits, problems = hits_of(**{"open-prs": [pr(12, ref=self.TASK)], "pr-commits": {}, "agent-branches": [self.TASK]})
        self.assertEqual(hits, [])
        self.assertIn("(e)", problems[0])
        self.assertIn("#12", problems[0])

    def test_an_unlisted_branch_needs_no_commit_list(self):
        self.assertEqual(hits_of(**{"open-prs": [pr(12, ref="carol/fix-typo")], "pr-commits": {}, "agent-branches": [self.TASK]}), ([], []))

    def test_only_the_listed_one_of_two_open_prs_is_judged(self):
        hits, problems = hits_of(
            **{
                "open-prs": [pr(12, ref=self.TASK), pr(13, ref="carol/fix-typo")],
                "pr-commits": {"12": [AGENT], "13": [FOREIGN]},
                "pr-branches": {"12": 200, "13": 200},
                "pr-checks": {"12": [], "13": []},
                "agent-branches": [self.TASK],
            }
        )
        self.assertEqual((hits, problems), ([], []))

    def test_a_fork_pr_whose_branch_name_is_listed_is_not_an_agent_branch(self):
        fork = pr(12, ref=self.TASK, repo="carol/tally")
        self.assertEqual(hits_of(**{"open-prs": [fork], "pr-commits": {}, "agent-branches": [self.TASK]}), ([], []))
        self.assertEqual(hits_of(**{"open-prs": [fork], "pr-commits": {"12": [FOREIGN]}, "agent-branches": [self.TASK]}), ([], []))

    def test_clean_twin_the_same_listed_name_from_this_repository_is_judged(self):
        hits, _ = hits_of(**{"open-prs": [pr(12, ref=self.TASK)], "pr-commits": {"12": [FOREIGN]}, "agent-branches": [self.TASK]})
        self.assertEqual(len(hits), 1)

    def test_a_pr_without_a_readable_head_or_base_repository_is_still_judged(self):
        for edit in ({"head": {"ref": TASK_REF, "sha": SHA, "repo": None}}, {"base": {}}, {"base": None}):
            with self.subTest(edit=edit):
                p = dict(pr(12, ref=self.TASK), **edit)
                hits, _ = hits_of(**{"open-prs": [p], "pr-commits": {"12": [FOREIGN]}, "pr-branches": {"12": 200}, "agent-branches": [self.TASK]})
                self.assertEqual(len(hits), 1)

    def test_listed_branches_reads_the_names_of_the_state_rows(self):
        data = {"branches": [{"name": self.TASK, "disposition": "implementing"}, {"name": "claude/a", "pr": 3, "disposition": "R1"}]}
        self.assertEqual(accident_check.listed_branches(data), [self.TASK, "claude/a"])

    def test_listed_branches_ignores_what_is_no_branch_row_and_an_absent_list_is_empty(self):
        for data in ({}, {"branches": None}, {"branches": "x"}, None, {"branches": [1, None, {}, {"name": ""}, {"name": 5}, {"pr": 4}]}):
            with self.subTest(data=data):
                self.assertEqual(accident_check.listed_branches(data), [])

    def test_the_prefix_constant_is_gone(self):
        self.assertFalse(hasattr(accident_check, "AGENT_BRANCH"))


class PartialInputTests(unittest.TestCase):
    def test_a_check_whose_input_is_absent_is_skipped_and_the_others_still_run(self):
        raw = inputs(**{"merged-prs": [merged(10, "carol")], "pr-commits": {"12": [FOREIGN]}})
        del raw["pr-branches"]
        hits, problems = accident_check.check(raw, SINCE)
        self.assertEqual(problems, [])  # the absent file is reported by the reader, not here
        self.assertEqual(sorted(h[:3] for h in hits), ["(a)", "(e)"])

    def test_states_without_open_prs_input_shows_nothing(self):
        self.assertEqual(accident_check.states({}), ([], []))


class UsableTests(unittest.TestCase):
    def test_well_shaped_inputs_pass_unchanged(self):
        usable, problems = accident_check.usable(inputs())
        self.assertEqual((usable, problems), (inputs(), []))

    def test_a_wrong_shape_is_dropped_with_a_problem_naming_the_file(self):
        for name, bad in (
            ("open-prs", {"a": 1}),
            ("merged-prs", [1, 2]),
            ("closed-issues", "x"),
            ("state-comments", {}),
            ("pr-checks", [{"a": 1}]),
            ("pr-commits", {"12": "x"}),
            ("pr-branches", {"12": "200"}),
            ("agent-branches", "claude/work"),
            ("agent-branches", {"claude/work": 1}),
            ("agent-branches", [1]),
            ("agent-branches", ["a", None]),
        ):
            with self.subTest(name=name):
                usable, problems = accident_check.usable(inputs(**{name: bad}))
                self.assertNotIn(name, usable)
                self.assertEqual(len(problems), 1)
                self.assertIn(name, problems[0])

    def test_an_empty_branch_name_drops_only_that_entry_with_a_problem(self):
        usable, problems = accident_check.usable(inputs(**{"agent-branches": ["m1/a", "", "m1/b"]}))
        self.assertEqual(usable["agent-branches"], ["m1/a", "m1/b"])
        self.assertEqual(len(problems), 1)
        self.assertIn("agent-branches", problems[0])

    def test_an_absent_file_is_left_to_the_reader(self):
        raw = inputs()
        del raw["pr-checks"]
        usable, problems = accident_check.usable(raw)
        self.assertNotIn("pr-checks", usable)
        self.assertEqual(problems, [])


class NestedFieldTests(unittest.TestCase):
    """R1-02: a nested field that is missing or odd is a problem naming the field, never a crash and never a clean check."""

    def bad(self, make, **change):
        entry = make()
        for key, value in change.items():
            entry.pop(key, None) if value is None else entry.__setitem__(key, value)
        return entry

    def test_an_entry_with_a_missing_or_odd_nested_field_is_dropped_with_a_problem_naming_it(self):
        cases = [
            ("open-prs", lambda: self.bad(lambda: pr(12), head=None), "head"),
            ("open-prs", lambda: self.bad(lambda: pr(12), head={"sha": SHA}), "head.ref"),
            ("open-prs", lambda: self.bad(lambda: pr(12), head={"ref": 7, "sha": SHA}), "head.ref"),
            ("open-prs", lambda: self.bad(lambda: pr(12), head={"ref": "claude/work"}), "head.sha"),
            ("open-prs", lambda: self.bad(lambda: pr(12), number=None), "number"),
            ("open-prs", lambda: self.bad(lambda: pr(12), labels=["big-pr"]), "labels"),
            ("open-prs", lambda: self.bad(lambda: pr(12), labels=None), "labels"),
            ("merged-prs", lambda: self.bad(lambda: merged(10, "carol"), number=None), "number"),
            ("merged-prs", lambda: self.bad(lambda: merged(10, "bondo"), labels=None), "labels"),
            ("merged-prs", lambda: self.bad(lambda: merged(10, "bondo"), head={}), "head.sha"),
            ("closed-issues", lambda: self.bad(lambda: issue(5, "[owner] Decide", "carol"), number=None), "number"),
        ]
        for name, make, field in cases:
            with self.subTest(name=name, field=field):
                usable, problems = accident_check.usable(inputs(**{name: [make()]}))
                self.assertEqual(usable[name], [])  # not judged, so not clean either
                self.assertEqual(len(problems), 1, problems)
                self.assertIn(field, problems[0])
                self.assertIn(f"{name}.json", problems[0])
                accident_check.check(usable, SINCE)  # does not raise
                accident_check.states(usable)

    def test_a_commit_without_its_nested_author_is_dropped_with_a_problem_not_a_crash(self):
        for label, bad in (
            ("author null", {"sha": "a" * 40, "commit": {"author": None}}),
            ("commit not a dict", {"sha": "a" * 40, "commit": "x"}),
            ("no commit", {"sha": "a" * 40}),
        ):
            with self.subTest(label):
                usable, problems = accident_check.usable(inputs(**{"pr-commits": {"12": [AGENT, bad]}}))
                self.assertEqual(usable["pr-commits"]["12"], [AGENT])
                self.assertEqual(len(problems), 1)
                self.assertIn("commit", problems[0])
                accident_check.check(usable, SINCE)

    def test_an_entry_that_is_not_an_object_drops_its_file_with_a_problem(self):
        usable, problems = accident_check.usable(inputs(**{"pr-commits": {"12": [AGENT, "x"]}}))
        self.assertNotIn("pr-commits", usable)
        self.assertIn("pr-commits.json", problems[0])

    def test_a_good_entry_next_to_a_bad_one_is_still_judged_and_other_hits_survive(self):
        bad = self.bad(lambda: pr(13), head=None)
        usable, problems = accident_check.usable(inputs(**{"open-prs": [pr(12), bad], "merged-prs": [merged(10, "carol")]}))
        hits, _ = accident_check.check(usable, SINCE)
        self.assertEqual([p["number"] for p in usable["open-prs"]], [12])
        self.assertEqual((len(problems), len(hits)), (1, 1))


class StateTests(unittest.TestCase):
    def lines(self, **override):
        return accident_check.states(inputs(**override))

    def test_each_open_pr_has_draft_sha_checks_and_mergeable_state(self):
        lines, problems = self.lines(
            **{
                "open-prs": [pr(12, draft=False, state="blocked")],
                "pr-checks": {
                    "12": [{"conclusion": "success"}, {"conclusion": "success"}, {"conclusion": "failure"}, {"conclusion": None, "status": "in_progress"}]
                },
            }
        )
        self.assertEqual(problems, [])
        self.assertEqual(len(lines), 1)
        for part in ("#12", "ready", "0123456", "2 success", "1 failure", "1 pending", "blocked"):
            self.assertIn(part, lines[0])

    def test_a_draft_says_draft(self):
        lines, _ = self.lines()
        self.assertIn("draft", lines[0])
        self.assertNotIn("ready", lines[0])

    def test_a_pr_with_no_check_runs_says_so(self):
        lines, problems = self.lines(**{"pr-checks": {"12": []}})
        self.assertEqual(problems, [])
        self.assertIn("no checks", lines[0])

    def test_prs_are_listed_by_number(self):
        lines, _ = self.lines(**{"open-prs": [pr(30), pr(12)], "pr-checks": {"12": [], "30": []}})
        self.assertTrue(lines[0].startswith("#12") and lines[1].startswith("#30"), lines)

    def test_a_pr_without_a_check_answer_or_mergeable_state_is_a_problem(self):
        _, problems = self.lines(**{"pr-checks": {}})
        self.assertIn("#12", problems[0])
        broken = pr(12)
        del broken["mergeable_state"]
        _, problems = self.lines(**{"open-prs": [broken]})
        self.assertIn("#12", problems[0])

    def test_no_open_pr_is_an_answer_not_an_error(self):
        lines, problems = self.lines(**{"open-prs": [], "pr-checks": {}})
        self.assertEqual((lines, problems), ([], []))


if __name__ == "__main__":
    unittest.main(verbosity=1)
