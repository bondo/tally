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
    return {"number": number, "draft": draft, "mergeable_state": state, "labels": [{"name": n} for n in labels],
            "head": {"ref": ref, "sha": sha, "repo": {"full_name": repo} if repo else None}}


def merged(number, by, at=AFTER, labels=(), sha=SHA):
    return {"number": number, "merged_at": at, "merged_by": {"login": by} if by else None, "labels": [{"name": n} for n in labels],
            "head": {"ref": "claude/old", "sha": sha}}


def issue(number, title, by, at=AFTER):
    return {"number": number, "title": title, "state": "closed", "closed_at": at, "closed_by": {"login": by} if by else None}


def commit(sha, author_login, committer_login="web-flow", name="Someone", email="someone@example.com"):
    who = {"login": author_login} if author_login else None
    return {"sha": sha, "author": who, "committer": {"login": committer_login},
            "commit": {"author": {"name": name, "email": email}, "committer": {"name": "GitHub", "email": "noreply@github.com"}}}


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


class SteeringLabelTests(unittest.TestCase):  # (c)
    def labelled(self, label, comments):
        return hits_of(**{"open-prs": [pr(12, labels=[label])], "state-comments": comments})

    def test_big_pr_without_a_record_is_a_hit(self):
        hits, _ = self.labelled("big-pr", [])
        self.assertEqual(len(hits), 1)
        self.assertIn("(c)", hits[0])
        self.assertIn("big-pr", hits[0])
        self.assertIn("#12", hits[0])

    def test_clean_twin_big_pr_recorded_by_the_owner(self):
        self.assertEqual(self.labelled("big-pr", [note("big-pr on #12: one concern, head 0123456, round 1")]), ([], []))

    def test_golden_update_needs_the_head_sha_in_the_record(self):
        self.assertEqual(len(self.labelled("golden-update", [note("golden-update on #12, round 1")])[0]), 1)
        self.assertEqual(self.labelled("golden-update", [note("golden-update on #12, head 0123456, round 1")]), ([], []))

    def test_a_record_for_another_head_sha_does_not_count(self):
        self.assertEqual(len(self.labelled("golden-update", [note("golden-update on #12, head 89abcde, round 1")])[0]), 1)

    def test_a_record_by_someone_else_does_not_count(self):
        hits, _ = self.labelled("big-pr", [note("big-pr on #12", login="carol")])
        self.assertEqual(len(hits), 1)

    def test_a_record_for_another_pr_or_label_does_not_count(self):
        for text in ("big-pr on #123", "big-pr on #1", "golden-update on #12 head 0123456"):
            with self.subTest(text=text):
                self.assertEqual(len(self.labelled("big-pr", [note(text)])[0]), 1)

    def test_other_labels_are_not_steering_labels(self):
        self.assertEqual(self.labelled("area:ui", []), ([], []))


class MergedSteeringLabelTests(unittest.TestCase):  # (c) on a PR merged since the last wake (R1-01)
    def merged_with(self, label, comments, at=AFTER, sha=SHA):
        return hits_of(**{"merged-prs": [merged(10, "bondo", at, labels=[label], sha=sha)], "state-comments": comments})

    def test_an_unrecorded_label_on_a_merged_pr_is_a_hit(self):
        hits, problems = self.merged_with("big-pr", [])
        self.assertEqual(problems, [])
        self.assertEqual(len(hits), 1)
        self.assertIn("(c)", hits[0])
        self.assertIn("#10", hits[0])
        self.assertIn("big-pr", hits[0])

    def test_clean_twin_the_label_on_the_merged_pr_is_recorded(self):
        self.assertEqual(self.merged_with("big-pr", [note("big-pr on #10, round 1")]), ([], []))

    def test_golden_update_on_a_merged_pr_needs_its_head_sha_in_the_record(self):
        self.assertEqual(len(self.merged_with("golden-update", [note("golden-update on #10, round 1")])[0]), 1)
        self.assertEqual(self.merged_with("golden-update", [note("golden-update on #10, head 0123456, round 1")]), ([], []))

    def test_a_pr_merged_before_the_last_wake_is_not_judged_again(self):
        self.assertEqual(self.merged_with("big-pr", [], at=BEFORE), ([], []))

    def test_a_merged_pr_with_another_label_is_clean(self):
        self.assertEqual(self.merged_with("area:ui", []), ([], []))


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
    def commits(self, *cs, ref="claude/work"):
        return hits_of(**{"open-prs": [pr(12, ref=ref)], "pr-commits": {"12": list(cs)}})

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

    def test_only_claude_branches_are_checked(self):
        self.assertEqual(self.commits(FOREIGN, ref="carol/fix-typo"), ([], []))

    def test_a_claude_pr_without_a_commit_list_is_a_problem_not_clean(self):
        hits, problems = hits_of(**{"pr-commits": {}})
        self.assertEqual(hits, [])
        self.assertIn("#12", problems[0])

    def test_an_empty_commit_list_is_a_problem_not_clean(self):
        _, problems = hits_of(**{"pr-commits": {"12": []}})
        self.assertIn("#12", problems[0])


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
        for name, bad in (("open-prs", {"a": 1}), ("merged-prs", [1, 2]), ("closed-issues", "x"), ("state-comments", {}),
                          ("pr-checks", [{"a": 1}]), ("pr-commits", {"12": "x"}), ("pr-branches", {"12": "200"})):
            with self.subTest(name=name):
                usable, problems = accident_check.usable(inputs(**{name: bad}))
                self.assertNotIn(name, usable)
                self.assertEqual(len(problems), 1)
                self.assertIn(f"{name}.json", problems[0])

    def test_an_absent_file_is_left_to_the_reader(self):
        raw = inputs()
        del raw["pr-checks"]
        usable, problems = accident_check.usable(raw)
        self.assertNotIn("pr-checks", usable)
        self.assertEqual(problems, [])


class NestedFieldTests(unittest.TestCase):
    """R1-02: a nested field that is missing or odd is a problem naming the field, never a crash and never a clean check."""

    def broken(self, name, entry, field):
        raw = inputs(**{name: entry})
        usable, problems = accident_check.usable(raw)
        self.assertEqual(len(problems), 1, problems)
        self.assertIn(field, problems[0])
        self.assertIn(f"{name}.json", problems[0])
        hits, more = accident_check.check(usable, SINCE)  # does not raise
        accident_check.states(usable)
        return usable, hits, more

    def test_an_open_pr_without_a_head_ref_or_sha_is_a_problem_naming_the_field(self):
        for label, head, field in (("no head", None, "head"), ("no ref", {"sha": SHA}, "head.ref"), ("ref not text", {"ref": 7, "sha": SHA}, "head.ref"),
                                   ("no sha", {"ref": "claude/work"}, "head.sha")):
            with self.subTest(label):
                bad = pr(12)
                bad["head"] = head
                usable, _, _ = self.broken("open-prs", [bad], field)
                self.assertEqual(usable["open-prs"], [])  # not judged, so not clean either

    def test_an_open_pr_without_a_number_or_with_odd_labels_is_a_problem(self):
        no_number = pr(12)
        del no_number["number"]
        self.broken("open-prs", [no_number], "number")
        odd = pr(12)
        odd["labels"] = ["big-pr"]
        self.broken("open-prs", [odd], "labels")
        gone = pr(12)
        del gone["labels"]
        self.broken("open-prs", [gone], "labels")

    def test_a_good_entry_next_to_a_bad_one_is_still_judged(self):
        bad = pr(13)
        bad["head"] = None
        usable, problems = accident_check.usable(inputs(**{"open-prs": [pr(12), bad]}))
        self.assertEqual([p["number"] for p in usable["open-prs"]], [12])
        self.assertEqual(len(problems), 1)

    def test_a_commit_without_its_nested_author_is_a_problem_not_a_crash(self):
        for label, bad in (("author null", {"sha": "a" * 40, "commit": {"author": None}}), ("commit not a dict", {"sha": "a" * 40, "commit": "x"}),
                           ("no commit", {"sha": "a" * 40})):
            with self.subTest(label):
                usable, _, _ = self.broken("pr-commits", {"12": [AGENT, bad]}, "commit")
                self.assertEqual(usable["pr-commits"]["12"], [AGENT])

    def test_a_commit_that_is_not_an_object_drops_the_commit_file_with_a_problem(self):
        usable, problems = accident_check.usable(inputs(**{"pr-commits": {"12": [AGENT, "x"]}}))
        self.assertNotIn("pr-commits", usable)
        self.assertEqual(len(problems), 1)
        self.assertIn("pr-commits.json", problems[0])

    def test_a_merged_pr_or_closed_issue_without_a_number_is_a_problem_not_a_crash(self):
        no_number = merged(10, "carol")
        del no_number["number"]
        self.broken("merged-prs", [no_number], "number")
        closed = issue(5, "[owner] Decide", "carol")
        del closed["number"]
        self.broken("closed-issues", [closed], "number")

    def test_a_merged_pr_without_labels_or_head_sha_is_a_problem_naming_the_field(self):
        no_labels = merged(10, "bondo")
        del no_labels["labels"]
        self.broken("merged-prs", [no_labels], "labels")
        no_sha = merged(10, "bondo")
        no_sha["head"] = {}
        self.broken("merged-prs", [no_sha], "head.sha")

    def test_other_hits_survive_a_bad_entry(self):
        bad = pr(13)
        bad["head"] = None
        usable, problems = accident_check.usable(inputs(**{"open-prs": [pr(12), bad], "merged-prs": [merged(10, "carol")]}))
        hits, _ = accident_check.check(usable, SINCE)
        self.assertEqual(len(problems), 1)
        self.assertEqual(len(hits), 1)


class StateTests(unittest.TestCase):
    def lines(self, **override):
        return accident_check.states(inputs(**override))

    def test_each_open_pr_has_draft_sha_checks_and_mergeable_state(self):
        lines, problems = self.lines(**{"open-prs": [pr(12, draft=False, state="blocked")],
                                        "pr-checks": {"12": [{"conclusion": "success"}, {"conclusion": "success"}, {"conclusion": "failure"},
                                                             {"conclusion": None, "status": "in_progress"}]}})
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
