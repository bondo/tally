"""Tests for scripts/tasks.py. Run: python3 -I -m unittest discover -s scripts -p 'test_tasks.py'"""

import io
import itertools
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import tomllib
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import tasks  # noqa: E402  # justified: must follow the sys.path insert above


def milestone_tables(*ids):
    return "".join(f'[[milestone]]\nid = "{m}"\ntitle = "Title {m}"\npurpose = "Purpose {m}."\n\n' for m in ids)


HEADER = 'milestones = ["M0", "M1"]\n\n' + milestone_tables("M0", "M1")
DONE = tasks.read_done(None, None)  # M2-303.1.2: the repository's moved rows, parsed with its task file


def task(tid, milestone="M0", status="todo", assignee="implementer", deps=(), risk="normal", **extra):
    if "risk_class" not in extra and assignee == "implementer" and status in ("todo", "parked"):
        extra["risk_class"] = "A" if risk == "high" else "B"  # M2-71: required on open implementer rows
    if extra.get("risk_class", 0) is None:  # risk_class=None: leave the field out
        del extra["risk_class"]
    lines = [
        "[[task]]",
        f'id = "{tid}"',
        f'title = "t {tid}"',
        f'milestone = "{milestone}"',
        f'status = "{status}"',
        f'assignee = "{assignee}"',
        f'risk = "{risk}"',
        "depends_on = [" + ", ".join(f'"{d}"' for d in deps) + "]",
    ]
    lines += [f"{k} = {json.dumps(v)}" for k, v in extra.items()]
    return "\n".join(lines) + "\n"


def graph(*parts):
    return tasks.parse(HEADER + "\n".join(parts), burn_down=False)


def errors_of(*parts, header=HEADER, burn_down=False):
    with unittest.TestCase().assertRaises(tasks.TaskFileError) as cm:
        tasks.parse(header + "\n".join(parts), burn_down=burn_down)
    return "\n".join(cm.exception.errors)


def fu_issue(number, severity="minor", target="M0", labels=(), state="open"):
    names = ["follow-up", f"severity:{severity}", f"target:{target}", *labels]
    return {"number": number, "title": f"[follow-up] thing {number}", "state": state, "labels": [{"name": n} for n in names]}


def ready_ids(g, **kw):
    d = tasks.derive(g, **kw)
    return [t.id for t in sorted(g.tasks, key=lambda t: tasks.order_key(g, t)) if d[t.id]["state"] == "ready"]


class MilestoneNamesTest(unittest.TestCase):
    def test_every_milestone_has_a_title_and_purpose(self):
        g = graph(task("M0-01"))
        self.assertEqual((g.info["M0"].title, g.info["M0"].purpose), ("Title M0", "Purpose M0."))
        self.assertEqual(list(g.info), ["M0", "M1"])

    def test_repository_milestones_have_human_friendly_names(self):
        path = Path(__file__).resolve().parent.parent / tasks.DEFAULT_FILE
        g = tasks.parse(path.read_text(encoding="utf-8"), done=DONE)
        self.assertEqual(list(g.info), g.milestones)
        self.assertEqual(g.info["M0"].title, "Foundation and process")
        for info in g.info.values():
            self.assertTrue(info.title and info.purpose)
            self.assertLessEqual(len(info.title), tasks.MAX_MILESTONE_TITLE)

    def test_a_milestone_without_a_table_fails(self):
        header = 'milestones = ["M0", "M1"]\n\n' + milestone_tables("M0")
        self.assertIn("M1 has no [[milestone]] table", errors_of(task("M0-01"), header=header))

    def test_a_table_for_an_unknown_milestone_fails(self):
        header = HEADER + milestone_tables("M9")
        self.assertIn("unknown milestone 'M9'", errors_of(task("M0-01"), header=header))

    def test_duplicate_tables_fail(self):
        header = HEADER + milestone_tables("M0")
        self.assertIn("duplicate [[milestone]] table for M0", errors_of(task("M0-01"), header=header))

    def test_empty_blank_or_non_string_titles_fail(self):
        for bad in ('""', '"   "', "3"):
            with self.subTest(bad):
                header = f'milestones = ["M0"]\n\n[[milestone]]\nid = "M0"\ntitle = {bad}\npurpose = "p"\n'
                self.assertIn("M0: title must be a non-empty string", errors_of(task("M0-01"), header=header))

    def test_missing_title_or_purpose_fails(self):
        for field in ("title", "purpose"):
            with self.subTest(field):
                other = "purpose" if field == "title" else "title"
                header = f'milestones = ["M0"]\n\n[[milestone]]\nid = "M0"\n{other} = "x"\n'
                self.assertIn(f"M0: missing {field}", errors_of(task("M0-01"), header=header))

    def test_overlong_title_or_purpose_fails(self):
        header = (
            'milestones = ["M0"]\n\n[[milestone]]\nid = "M0"\n'
            f'title = "{"t" * (tasks.MAX_MILESTONE_TITLE + 1)}"\npurpose = "{"p" * (tasks.MAX_MILESTONE_PURPOSE + 1)}"\n'
        )
        errs = errors_of(task("M0-01"), header=header)
        self.assertIn("M0: title is longer than", errs)
        self.assertIn("M0: purpose is longer than", errs)

    def test_unknown_fields_in_a_table_fail(self):
        header = 'milestones = ["M0"]\n\n[[milestone]]\nid = "M0"\ntitle = "t"\npurpose = "p"\nowner = "x"\n'
        self.assertIn("M0: unknown fields ['owner']", errors_of(task("M0-01"), header=header))

    def test_a_milestone_table_must_be_an_array_of_tables(self):
        header = 'milestones = ["M0"]\nmilestone = 3\n'
        self.assertIn("milestone must be an array of tables", errors_of(task("M0-01"), header=header))


class ValidateTest(unittest.TestCase):
    def test_repository_task_file_is_valid(self):
        path = Path(__file__).resolve().parent.parent / tasks.DEFAULT_FILE
        g = tasks.parse(path.read_text(encoding="utf-8"), done=DONE)  # strict: burn-down tasks required
        self.assertGreater(len(g.tasks), 0)

    def test_agent_ids_take_two_or_three_digits(self):
        # M1-99 was used, so M1-100 and up must validate; the pattern is pinned at two or three digits.
        for tid in ("M1-03", "M1-99", "M1-100", "M1-999", "M1-001"):
            self.assertIn(tid, graph(task(tid, milestone="M1")).by_id)
        for tid in ("M1-1", "M1-1000", "M1-0100", "M1-ABC", "M1-1O0", "M1-10x", "M1-O", "M1-FU1", "M1-1 00"):
            self.assertIn("id must look like", errors_of(task(tid, milestone="M1")), tid)

    def test_three_digit_ids_keep_file_order_and_owner_ids(self):
        g = graph(task("M1-100", milestone="M1"), task("M1-99", milestone="M1"), task("M1-O1", milestone="M1", assignee="owner"))
        self.assertEqual(ready_ids(g), ["M1-100", "M1-99", "M1-O1"])  # position in the file, not id order
        self.assertIn("owner tasks (and only they)", errors_of(task("M1-100", milestone="M1", assignee="owner")))
        self.assertIn("id must look like", errors_of(task("M1-O100x", milestone="M1", assignee="owner")))

    def test_rejects_duplicate_ids(self):
        self.assertIn("duplicate id", errors_of(task("M0-01"), task("M0-01")))

    def test_rejects_unknown_dependency(self):
        self.assertIn("unknown task 'M0-09'", errors_of(task("M0-01", deps=["M0-09"])))

    def test_rejects_unknown_and_own_milestone_dependency(self):
        self.assertIn("unknown milestone 'M9'", errors_of(task("M0-01", deps=["milestone:M9"])))
        self.assertIn("its own milestone", errors_of(task("M0-01", deps=["milestone:M0"])))

    def test_rejects_cycles_including_through_milestones(self):
        self.assertIn("cycle", errors_of(task("M0-01", deps=["M0-02"]), task("M0-02", deps=["M0-01"])))
        self.assertIn("cycle", errors_of(task("M0-01", deps=["M1-01"]), task("M1-01", milestone="M1", deps=["milestone:M0"])))

    def test_rejects_unknown_fields_and_bad_enums(self):
        msg = errors_of(task("M0-01", status="doing", depends="x"))
        self.assertIn("unknown fields ['depends']", msg)
        self.assertIn("status must be one of", msg)

    def test_owner_ids_and_assignee_must_agree(self):
        self.assertIn("owner tasks", errors_of(task("M0-O1", assignee="implementer")))
        self.assertIn("owner tasks", errors_of(task("M0-01", assignee="owner")))

    def test_id_prefix_must_match_milestone(self):
        self.assertIn("must start with its milestone", errors_of(task("M1-01", milestone="M0")))

    def test_rejects_duplicate_dependencies_and_non_string_notes(self):
        self.assertIn("duplicates", errors_of(task("M0-01"), task("M0-02", deps=["M0-01", "M0-01"])))
        self.assertIn("notes must be a string", errors_of(task("M0-01", notes=5)))

    def test_done_task_cannot_depend_on_todo_agent_task(self):
        self.assertIn("still todo", errors_of(task("M0-01"), task("M0-02", status="done", deps=["M0-01"])))
        # an owner dependency may be finished on GitHub only (drift), so it is allowed
        graph(task("M0-O1", assignee="owner"), task("M0-02", status="done", deps=["M0-O1"]))
        # owner-only todo members of a milestone are derived from GitHub, so they don't make the file invalid
        graph(task("M0-O1", assignee="owner"), task("M1-01", milestone="M1", status="done", deps=["milestone:M0"]))
        msg = errors_of(task("M0-01"), task("M1-01", milestone="M1", status="done", deps=["milestone:M0"]))
        self.assertIn("still todo", msg)

    def test_parked_is_a_valid_status_and_other_words_are_not(self):
        self.assertEqual(graph(task("M0-01", status="parked")).by_id["M0-01"].status, "parked")
        self.assertIn("status must be one of ('todo', 'done', 'dropped', 'parked')", errors_of(task("M0-01", status="paused")))

    def test_done_task_cannot_depend_on_a_parked_agent_task_just_as_for_todo(self):
        msg = errors_of(task("M0-01", status="parked"), task("M0-02", status="done", deps=["M0-01"]))
        self.assertIn("M0-02: status done but depends on M0-01, which is still parked", msg)
        # a milestone-wide dependency and a burn-down skip parked tasks (owner decision 7436163716); a todo one still counts
        graph(task("M0-01", status="parked"), task("M1-01", milestone="M1", status="done", deps=["milestone:M0"]))
        graph(task("M0-01", status="parked"), task("M0-02", status="done"), task("M0-FU", status="done"))
        self.assertIn(
            "where M0-02 is still todo",
            errors_of(task("M0-01", status="parked"), task("M0-02"), task("M1-01", milestone="M1", status="done", deps=["milestone:M0"])),
        )
        self.assertIn(
            "M0-FU: status done but depends on M0-02, which is still todo",
            errors_of(task("M0-01", status="parked"), task("M0-02"), task("M0-FU", status="done")),
        )
        # a parked task may itself depend on a todo task, and a parked owner task is allowed to stay as it is
        graph(task("M0-01"), task("M0-02", status="parked", deps=["M0-01"]))

    def test_rejects_missing_required_field(self):
        self.assertIn("missing ['risk']", errors_of(task("M0-01").replace('risk = "normal"\n', "")))


class BurnDownTest(unittest.TestCase):
    """Every milestone with agent work has an Mx-FU task that runs after all of that work."""

    def test_milestone_with_agent_tasks_needs_a_burn_down(self):
        self.assertIn("M0 has no burn-down task M0-FU", errors_of(task("M0-01"), burn_down=True))

    def test_milestone_with_only_owner_tasks_needs_none(self):
        tasks.parse(HEADER + task("M0-O1", assignee="owner"))

    def test_burn_down_needs_no_explicit_depends_on(self):
        # owner decision 7242447401 item 2: the burn-down depends on every other non-owner task of its milestone implicitly
        g = tasks.parse(HEADER + "\n".join([task("M0-01"), task("M0-02"), task("M0-FU")]))
        self.assertEqual(tasks.dependencies(g, g.by_id["M0-FU"]), ["M0-01", "M0-02"])

    def test_burn_down_rejects_a_redundant_entry_for_a_task_of_its_milestone(self):
        msg = errors_of(task("M0-01"), task("M0-02"), task("M0-FU", deps=["M0-01"]), burn_down=True)
        self.assertIn("M0-FU lists M0-01 in depends_on, but it depends on every other non-owner task of M0 already", msg)
        self.assertNotIn("M0-02", msg)

    def test_burn_down_keeps_entries_that_are_not_implied(self):
        g = tasks.parse(
            HEADER
            + "\n".join(
                [
                    task("M0-01"),
                    task("M0-O1", assignee="owner"),
                    task("M0-FU", deps=["M0-O1", "M1-01", "milestone:M1"]),
                    task("M1-01", milestone="M1"),
                    task("M1-FU", milestone="M1"),
                ]
            )
        )
        self.assertEqual(tasks.dependencies(g, g.by_id["M0-FU"]), ["M0-01", "M0-O1", "M1-01", "milestone:M1"])

    def test_only_the_burn_down_depends_implicitly(self):
        g = graph(task("M0-01"), task("M0-02"), task("M0-FU"))
        self.assertEqual(tasks.dependencies(g, g.by_id["M0-02"]), [])
        self.assertEqual(tasks.dependencies(g, g.by_id["M0-01"]), [])

    def test_a_burn_down_of_another_milestone_is_not_implied(self):
        g = graph(task("M0-01"), task("M1-01", milestone="M1"), task("M1-FU", milestone="M1"))
        self.assertEqual(tasks.dependencies(g, g.by_id["M1-FU"]), ["M1-01"])

    def test_burn_down_need_not_depend_on_owner_tasks(self):
        tasks.parse(HEADER + "\n".join([task("M0-01"), task("M0-O1", assignee="owner"), task("M0-FU")]))

    def test_a_cycle_through_the_implicit_edges_is_found(self):
        parts = [task("M0-01", deps=["M0-FU"]), task("M0-FU")]
        self.assertIn("dependency cycle: M0-01 -> M0-FU -> M0-01", errors_of(*parts))
        self.assertIn("dependency cycle", errors_of(*parts, burn_down=True))

    def test_burn_down_done_while_a_task_of_its_milestone_is_todo_is_rejected(self):
        msg = errors_of(task("M0-01"), task("M0-02", status="done"), task("M0-FU", status="done"))
        self.assertIn("M0-FU: status done but depends on M0-01, which is still todo", msg)
        self.assertNotIn("M0-02", msg)

    def test_burn_down_done_after_all_work_or_with_only_an_owner_task_todo_is_fine(self):
        graph(task("M0-01", status="done"), task("M0-02", status="dropped"), task("M0-O1", assignee="owner"), task("M0-FU", status="done"))

    def test_burn_down_is_assigned_to_implementer(self):
        msg = errors_of(task("M0-01"), task("M0-FU", assignee="planner", deps=["M0-01"]), burn_down=True)
        self.assertIn("M0-FU must be assigned to implementer", msg)

    def test_ids_other_than_nn_owner_or_fu_are_rejected(self):
        self.assertIn("id must look like", errors_of(task("M0-XX")))
        self.assertIn("id must look like", errors_of(task("M0-FUX")))

    def test_tasks_may_depend_on_the_burn_down_without_a_cycle(self):
        # a task may depend on the burn-down (e.g. the milestone merge) without creating a cycle
        tasks.parse(HEADER + "\n".join([task("M0-01"), task("M0-FU"), task("M0-O1", assignee="owner", deps=["M0-FU"])]))


class ImplicitBurnDownDeriveTest(unittest.TestCase):
    """M0-FU waits on every other non-owner task of M0 without listing them (owner decision 7242447401 item 2)."""

    def test_blocked_while_any_milestone_task_is_todo_and_waits_on_each_of_them(self):
        g = graph(task("M0-01", status="done"), task("M0-02"), task("M0-03"), task("M0-FU"))
        d = tasks.derive(g)
        self.assertEqual((d["M0-FU"]["state"], d["M0-FU"]["unmet"]), ("blocked", ["M0-02", "M0-03"]))
        self.assertNotIn("M0-FU", ready_ids(g))

    def test_ready_once_every_milestone_task_is_done_or_dropped(self):
        g = graph(task("M0-01", status="done"), task("M0-02", status="dropped"), task("M0-FU"))
        self.assertEqual(ready_ids(g), ["M0-FU"])

    def test_a_claimed_or_in_review_task_still_blocks_it(self):
        g = graph(task("M0-01"), task("M0-FU"))
        self.assertEqual(tasks.derive(g, claimed=["M0-01"])["M0-FU"]["state"], "blocked")
        self.assertEqual(tasks.derive(g, in_review=["M0-01"])["M0-FU"]["state"], "blocked")

    def test_owner_tasks_are_not_implied(self):
        g = graph(task("M0-01", status="done"), task("M0-O1", assignee="owner"), task("M0-FU"))
        self.assertEqual(ready_ids(g), ["M0-O1", "M0-FU"])  # the open owner task does not hold the burn-down back

    def test_an_explicit_owner_dependency_is_still_waited_on(self):
        g = graph(task("M0-01", status="done"), task("M0-O1", assignee="owner"), task("M0-FU", deps=["M0-O1"]))
        self.assertEqual(tasks.derive(g)["M0-FU"], {"state": "blocked", "unmet": ["M0-O1"]})

    def test_tasks_of_other_milestones_are_not_implied(self):
        g = graph(task("M0-01", status="done"), task("M1-01", milestone="M1"), task("M0-FU"))
        self.assertEqual(ready_ids(g), ["M0-FU", "M1-01"])

    def test_an_explicit_entry_is_not_listed_twice(self):
        g = graph(task("M0-01"), task("M0-FU", deps=["M0-01"]))  # lax mode accepts the redundant entry
        self.assertEqual(tasks.derive(g)["M0-FU"]["unmet"], ["M0-01"])

    def test_a_milestone_dependency_on_the_burn_down_waits_for_all_the_work(self):
        g = graph(task("M0-01"), task("M0-FU"), task("M1-01", milestone="M1", deps=["milestone:M0"]))
        self.assertEqual(tasks.derive(g)["M1-01"]["unmet"], ["milestone:M0"])
        self.assertEqual(tasks.edges(g, g.by_id["M0-FU"]), ["M0-01"])


class DeriveTest(unittest.TestCase):
    def test_ready_needs_all_dependencies_done(self):
        g = graph(task("M0-01", status="done"), task("M0-02", deps=["M0-01"]), task("M0-03", deps=["M0-02"]))
        self.assertEqual(ready_ids(g), ["M0-02"])

    def test_claimed_tasks_are_not_ready(self):
        g = graph(task("M0-01"), task("M0-02"))
        self.assertEqual(ready_ids(g, claimed=["M0-01"]), ["M0-02"])

    def test_dropped_dependency_counts_as_satisfied_and_dropped_is_never_ready(self):
        g = graph(task("M0-01", status="dropped"), task("M0-02", deps=["M0-01"]))
        self.assertEqual(ready_ids(g), ["M0-02"])

    def test_a_parked_task_is_never_ready_and_its_dependents_wait_for_it(self):
        g = graph(task("M0-01", status="parked"), task("M0-02", deps=["M0-01"]), task("M0-03"))
        self.assertEqual(ready_ids(g), ["M0-03"])
        d = tasks.derive(g)
        self.assertEqual((d["M0-01"]["state"], d["M0-01"]["unmet"]), ("parked", []))
        self.assertEqual((d["M0-02"]["state"], d["M0-02"]["unmet"]), ("blocked", ["M0-01"]))
        self.assertEqual(ready_ids(g, claimed=["M0-01"]), ["M0-03"])  # a claim does not make it anything but parked
        self.assertEqual(tasks.derive(g, claimed=["M0-01"])["M0-01"]["state"], "parked")

    def test_a_milestone_dependency_skips_parked_tasks_but_not_todo_ones(self):
        # owner decision 7436163716 on #582: a parked task is deferred out of its milestone
        dep = task("M1-01", milestone="M1", deps=["milestone:M0"])
        g = graph(task("M0-01", status="done"), task("M0-02", status="parked"), dep)
        self.assertEqual((ready_ids(g), tasks.derive(g)["M1-01"]["unmet"]), (["M1-01"], []))
        g = graph(task("M0-01", status="done"), task("M0-02", status="parked"), task("M0-03"), dep)
        self.assertEqual(tasks.derive(g)["M1-01"]["unmet"], ["milestone:M0"])
        g = graph(task("M0-01", status="parked"), dep)  # all parked: the milestone still has a task, so it is not "unplanned"
        self.assertEqual(tasks.derive(g)["M1-01"]["unmet"], [])

    def test_a_direct_dependency_on_a_parked_task_stays_unmet(self):
        g = graph(task("M0-01", status="parked"), task("M1-01", milestone="M1", deps=["M0-01", "milestone:M0"]))
        self.assertEqual(tasks.derive(g)["M1-01"]["unmet"], ["M0-01"])

    def test_a_burn_down_skips_parked_tasks_of_its_milestone_and_waits_for_the_rest(self):
        g = graph(task("M0-01", status="parked"), task("M0-02", status="done"), task("M0-FU"))
        self.assertEqual(ready_ids(g), ["M0-FU"])
        g = graph(task("M0-01", status="parked"), task("M0-02"), task("M0-FU"))
        self.assertEqual((ready_ids(g), tasks.derive(g)["M0-FU"]["unmet"]), (["M0-02"], ["M0-02"]))

    def test_milestone_dependency_waits_for_every_task_in_it(self):
        g = graph(task("M0-01", status="done"), task("M0-02"), task("M1-01", milestone="M1", deps=["milestone:M0"]))
        self.assertEqual(ready_ids(g), ["M0-02"])
        self.assertEqual(tasks.derive(g)["M1-01"]["unmet"], ["milestone:M0"])
        g = graph(task("M0-01", status="done"), task("M0-02", status="dropped"), task("M1-01", milestone="M1", deps=["milestone:M0"]))
        self.assertEqual(ready_ids(g), ["M1-01"])

    def test_owner_task_done_when_linked_issue_closed(self):
        g = graph(task("M0-O1", assignee="owner", issue=12), task("M0-01", deps=["M0-O1"]))
        self.assertEqual(ready_ids(g), ["M0-O1"])
        issues = [{"number": 12, "title": "[owner] Add label", "state": "CLOSED"}]
        self.assertEqual(ready_ids(g, issues=issues), ["M0-01"])
        self.assertEqual(ready_ids(g, issues=[{"number": 12, "title": "x", "state": "open"}]), ["M0-O1"])

    def test_owner_task_done_when_issue_title_names_it(self):
        g = graph(task("M0-O2", assignee="owner"), task("M0-01", deps=["M0-O2"]))
        issues = [{"number": 40, "title": "[owner] M0-O2: Do the thing", "state": "closed"}]
        self.assertEqual(ready_ids(g, issues=issues), ["M0-01"])

    def test_closed_issue_does_not_finish_agent_tasks(self):
        g = graph(task("M0-01", issue=5), task("M0-02", deps=["M0-01"]))
        self.assertEqual(ready_ids(g, issues=[{"number": 5, "title": "", "state": "closed"}]), ["M0-01"])

    def test_owner_merge_task_done_when_pr_merged(self):
        g = graph(task("M0-O1", assignee="owner", pr=1), task("M1-01", milestone="M1", deps=["milestone:M0"]))
        self.assertEqual(ready_ids(g, prs=[{"number": 1, "merged": False}]), ["M0-O1"])
        self.assertEqual(ready_ids(g, prs=[{"number": 1, "merged_at": "2026-11-12T00:00:00Z"}]), ["M1-01"])

    def test_not_planned_issue_does_not_finish_owner_task(self):
        g = graph(task("M0-O1", assignee="owner", issue=12), task("M0-01", deps=["M0-O1"]))
        issues = [{"number": 12, "title": "", "state": "closed", "state_reason": "not_planned"}]
        self.assertEqual(ready_ids(g, issues=issues), ["M0-O1"])
        issues[0]["state_reason"] = "completed"
        self.assertEqual(ready_ids(g, issues=issues), ["M0-01"])

    def test_search_item_shape_merged_pr_is_detected(self):
        g = graph(task("M0-O1", assignee="owner", pr=1), task("M0-01", deps=["M0-O1"]))
        item = {"number": 1, "state": "closed", "pull_request": {"merged_at": "2026-11-12T00:00:00Z"}}
        self.assertEqual(ready_ids(g, prs=[item]), ["M0-01"])
        item["pull_request"]["merged_at"] = None
        self.assertEqual(ready_ids(g, prs=[item]), ["M0-O1"])

    def test_duplicate_close_reason_does_not_finish_and_open_issue_wins(self):
        g = graph(task("M0-O1", assignee="owner", issue=12), task("M0-01", deps=["M0-O1"]))
        dup = {"number": 12, "title": "", "state": "closed", "state_reason": "duplicate"}
        self.assertEqual(ready_ids(g, issues=[dup]), ["M0-O1"])
        stray = {"number": 50, "title": "[owner] M0-O1: stray", "state": "closed", "state_reason": "completed"}
        opened = {"number": 12, "title": "", "state": "open"}
        self.assertEqual(ready_ids(g, issues=[opened, stray]), ["M0-O1"])

    def test_duplicate_title_issues_are_order_independent(self):
        g = graph(task("M0-O2", assignee="owner"), task("M0-01", deps=["M0-O2"]))
        closed = {"number": 40, "title": "[owner] M0-O2: a", "state": "closed"}
        opened = {"number": 41, "title": "[owner] M0-O2: b", "state": "open"}
        for order in itertools.permutations([closed, opened]):
            self.assertEqual(ready_ids(g, issues=list(order)), ["M0-O2"])
        self.assertEqual(ready_ids(g, issues=[closed]), ["M0-01"])

    def test_empty_milestone_dependency_is_not_satisfied(self):
        g = tasks.parse(
            'milestones = ["M0", "M1", "M2"]\n' + milestone_tables("M0", "M1", "M2") + task("M1-01", milestone="M1", deps=["milestone:M2"]), burn_down=False
        )
        self.assertEqual(ready_ids(g), [])
        self.assertEqual(tasks.derive(g)["M1-01"]["unmet"], ["milestone:M2"])

    def test_in_review_is_not_ready_and_claim_wins(self):
        g = graph(task("M0-01"), task("M0-02", deps=["M0-01"]), task("M0-03"))
        self.assertEqual(ready_ids(g, in_review=["M0-01"]), ["M0-03"])
        d = tasks.derive(g, in_review=["M0-01"], claimed=["M0-01"])
        self.assertEqual(d["M0-01"]["state"], "claimed")
        self.assertEqual(tasks.derive(g, in_review=["M0-01"])["M0-01"]["state"], "in-review")
        self.assertEqual(tasks.derive(g, in_review=["M0-01"])["M0-02"]["state"], "blocked")

    def test_order_is_milestone_then_file_position(self):
        g = graph(task("M1-01", milestone="M1"), task("M0-02"), task("M0-01"))
        self.assertEqual(ready_ids(g), ["M0-02", "M0-01", "M1-01"])


class DriftTest(unittest.TestCase):
    def test_reports_both_directions_and_unknown_titles(self):
        g = graph(task("M0-O1", assignee="owner", issue=12), task("M0-O2", assignee="owner", status="done", issue=13), task("M0-01", pr=3))
        issues = [
            {"number": 12, "title": "", "state": "closed"},
            {"number": 13, "title": "", "state": "open"},
            {"number": 20, "title": "[owner] M0-O9: ghost", "state": "open"},
        ]
        msgs = "\n".join(tasks.drift(g, issues, [{"number": 3, "merged": True}]))
        self.assertIn("M0-O1: issue closed but status is todo", msgs)
        self.assertIn("M0-O2: status done but its issue is still open", msgs)
        self.assertIn("M0-01: PR #3 merged", msgs)
        self.assertIn("M0-O9: owner issue title names an unknown task id", msgs)

    def test_reports_disagreeing_linked_issues(self):
        g = graph(task("M0-O1", assignee="owner", issue=12))
        issues = [{"number": 12, "title": "", "state": "closed"}, {"number": 50, "title": "[owner] M0-O1: stray", "state": "open"}]
        self.assertIn("linked issues disagree", "\n".join(tasks.drift(g, issues, [])))

    def test_reports_disagreeing_title_linked_issues(self):
        g = graph(task("M0-O4", assignee="owner"))
        issues = [{"number": 60, "title": "[owner] M0-O4: a", "state": "closed"}, {"number": 61, "title": "[owner] M0-O4: b", "state": "open"}]
        self.assertIn("linked issues disagree", "\n".join(tasks.drift(g, issues, [])))

    def test_reports_not_planned_close(self):
        g = graph(task("M0-O1", assignee="owner", issue=12))
        issues = [{"number": 12, "title": "", "state": "closed", "state_reason": "not_planned"}]
        self.assertIn("closed without completion", "\n".join(tasks.drift(g, issues, [])))


def owner_issue(number, tid, state="open", labels=("owner-todo",), **extra):
    return {"number": number, "title": f"[owner] {tid}: do it", "state": state, "labels": [{"name": n} for n in labels], **extra}


class OwnerIssueDriftTest(unittest.TestCase):
    """M1-230: ORCHESTRATION 4.5 says every ready owner task has one open `[owner] <id>:` issue with owner-todo."""

    def lines(self, g, issues):
        return tasks.drift(g, issues, [])

    def test_ready_owner_task_without_an_issue_is_reported(self):  # M1-O24 and M1-O25 on 2026-12-11
        g = graph(task("M0-O1", assignee="owner"))
        self.assertEqual(self.lines(g, []), ["M0-O1: ready owner task has no open [owner] M0-O1: issue"])

    def test_ready_owner_task_with_one_open_issue_and_label_passes(self):
        g = graph(task("M0-O1", assignee="owner"))
        self.assertEqual(self.lines(g, [owner_issue(7, "M0-O1")]), [])

    def test_a_ready_owner_task_linked_only_by_its_issue_field_passes(self):  # the older #12-#14 shape
        g = graph(task("M0-O1", assignee="owner", issue=12))
        self.assertEqual(self.lines(g, [{"number": 12, "title": "Old style", "state": "open", "labels": []}]), [])

    def test_a_ready_owner_task_whose_only_issue_is_closed_is_not_open_drift(self):
        g = graph(task("M0-O1", assignee="owner", issue=12))
        msgs = self.lines(g, [owner_issue(12, "M0-O1", state="closed")])
        self.assertEqual([m for m in msgs if "no open" in m], [])

    def test_not_ready_owner_task_without_an_issue_is_not_reported(self):
        g = graph(task("M0-01"), task("M0-O1", assignee="owner", deps=["M0-01"]))
        self.assertEqual(self.lines(g, []), [])

    def test_done_owner_task_with_a_closed_issue_is_not_reported(self):
        g = graph(task("M0-O1", assignee="owner", status="done"))
        self.assertEqual(self.lines(g, [owner_issue(7, "M0-O1", state="closed")]), [])

    def test_agent_task_without_an_issue_is_not_reported(self):
        self.assertEqual(self.lines(graph(task("M0-01")), []), [])

    def test_two_open_issues_for_one_task_are_reported(self):
        g = graph(task("M0-O1", assignee="owner"))
        msgs = self.lines(g, [owner_issue(7, "M0-O1"), owner_issue(9, "M0-O1")])
        self.assertEqual(msgs, ["M0-O1: 2 open [owner] M0-O1: issues (#7, #9); keep one"])

    def test_an_open_issue_beside_a_closed_one_is_one_issue(self):
        g = graph(task("M0-O1", assignee="owner"))
        msgs = self.lines(g, [owner_issue(7, "M0-O1"), owner_issue(9, "M0-O1", state="closed")])
        self.assertEqual([m for m in msgs if "keep one" in m or "no open" in m], [])

    def test_open_owner_issue_without_the_label_is_reported(self):
        g = graph(task("M0-O1", assignee="owner"))
        msgs = self.lines(g, [owner_issue(7, "M0-O1", labels=("bug",))])
        self.assertEqual(msgs, ["#7: [owner] issue for M0-O1 lacks the owner-todo label"])

    def test_string_labels_count_and_issues_without_label_data_are_not_guessed(self):
        g = graph(task("M0-O1", assignee="owner"), task("M0-O2", assignee="owner"))
        issues = [
            {**owner_issue(7, "M0-O1"), "labels": ["owner-todo"]},
            {"number": 8, "title": "[owner] M0-O2: x", "state": "open"},
        ]  # no "labels" key: nothing known
        self.assertEqual(self.lines(g, issues), [])

    def test_closed_owner_issue_without_the_label_is_history(self):
        g = graph(task("M0-O1", assignee="owner", status="done"))
        self.assertEqual(self.lines(g, [owner_issue(7, "M0-O1", state="closed", labels=())]), [])

    def test_task_issue_field_naming_an_issue_titled_for_another_id_is_reported(self):  # the #744 shape
        g = graph(task("M0-O2", assignee="owner", issue=744))
        issues = [owner_issue(744, "M0-O1", labels=()), owner_issue(745, "M0-O2")]
        msgs = "\n".join(self.lines(g, issues))
        self.assertIn("M0-O2: issue #744 is titled for M0-O1, not M0-O2", msgs)
        self.assertIn("#744: [owner] issue for M0-O1 lacks the owner-todo label", msgs)
        self.assertIn("M0-O1: owner issue title names an unknown task id", msgs)

    def test_task_issue_field_agreeing_with_the_title_passes(self):
        g = graph(task("M0-O1", assignee="owner", issue=7))
        self.assertEqual(self.lines(g, [owner_issue(7, "M0-O1")]), [])

    def test_a_non_owner_title_on_the_issue_field_is_not_a_mismatch(self):
        g = graph(task("M0-O1", assignee="owner", issue=12))
        self.assertEqual(self.lines(g, [{"number": 12, "title": "Plain title", "state": "open"}]), [])

    def test_no_issue_data_reports_nothing_about_issues(self):
        g = graph(task("M0-O1", assignee="owner"))
        self.assertEqual(tasks.drift(g, None, [{"number": 3, "merged": True}]), [])


class FollowUpTest(unittest.TestCase):
    def test_parses_label_shapes_and_ignores_closed_and_unlabelled(self):
        items = [
            fu_issue(1, "nit", "M0"),
            fu_issue(2, "minor", "M1", state="closed"),
            {"number": 3, "title": "x", "state": "open", "labels": ["follow-up", "severity:minor", "target:M0"]},
            {"number": 4, "title": "no labels", "state": "open"},
        ]
        fus = tasks.load_followups(items)
        self.assertEqual([(f.number, f.severity, f.target) for f in fus], [(1, "nit", "M0"), (3, "minor", "M0")])

    def test_summary_counts_by_severity_in_fixed_order(self):
        fus = tasks.load_followups([fu_issue(1, "nit"), fu_issue(2, "minor"), fu_issue(3, "minor", "M1")])
        self.assertEqual(tasks.followup_summary(fus), "open follow-ups: 3 (blocker 0, major 0, minor 2, nit 1)")
        self.assertEqual(tasks.followup_summary(fus, "M1"), "open follow-ups: 1 (blocker 0, major 0, minor 1, nit 0)")
        self.assertEqual(tasks.followup_summary([]), "open follow-ups: 0 (blocker 0, major 0, minor 0, nit 0)")

    def test_summary_names_unlabelled_follow_ups_when_the_sum_differs(self):  # the 83 vs 81 shape (M1-229)
        items = [fu_issue(1, "minor"), fu_issue(2, "nit"), fu_issue(527, "minor"), fu_issue(529, "nit")]
        for i in items[2:]:
            i["labels"] = [{"name": "follow-up"}, {"name": "target:M0"}]
        text = tasks.followup_summary(tasks.load_followups(items))
        self.assertEqual(text, "open follow-ups: 4 (blocker 0, major 0, minor 1, nit 1), unlabelled 2 (#527, #529)")

    def test_summary_without_unlabelled_has_no_extra_part(self):
        fus = tasks.load_followups([fu_issue(1, "minor"), fu_issue(2, "nit")])
        self.assertNotIn("unlabelled", tasks.followup_summary(fus))

    def test_summary_unlabelled_part_follows_the_target_filter(self):
        bare = {"number": 9, "title": "x", "state": "open", "labels": ["follow-up", "target:M1"]}
        fus = tasks.load_followups([fu_issue(1, "minor", "M0"), bare])
        self.assertNotIn("unlabelled", tasks.followup_summary(fus, "M0"))
        self.assertIn("unlabelled 1 (#9)", tasks.followup_summary(fus, "M1"))

    def test_an_unknown_severity_counts_as_unlabelled(self):
        fus = tasks.load_followups([fu_issue(1, "severe"), fu_issue(2, "nit")])
        self.assertIn("open follow-ups: 2 (blocker 0, major 0, minor 0, nit 1), unlabelled 1 (#1)", tasks.followup_summary(fus))

    def test_two_severity_labels_count_once_and_are_not_unlabelled(self):
        item = fu_issue(1, "minor", labels=("severity:nit",))
        text = tasks.followup_summary(tasks.load_followups([item]))
        self.assertEqual(text, "open follow-ups: 1 (blocker 0, major 0, minor 1, nit 0)")

    def drift_of(self, items, *parts):
        g = graph(*parts)
        return "\n".join(tasks.followup_drift(g, tasks.load_followups(items)))

    def test_drift_missing_labels_and_unknown_target(self):
        items = [{"number": 5, "title": "x", "state": "open", "labels": ["follow-up"]}, fu_issue(6, target="M9")]
        msg = self.drift_of(items, task("M0-01"))
        self.assertIn("#5: follow-up has no severity:<level> label", msg)
        self.assertIn("#5: follow-up has no target:<milestone> label", msg)
        self.assertIn("#6: target milestone 'M9' is unknown", msg)

    def test_drift_blocker_is_never_deferrable(self):
        self.assertIn("#7: blockers are never deferred", self.drift_of([fu_issue(7, "blocker")], task("M0-01")))

    def test_drift_major_and_protected_areas_need_owner_ok(self):
        task0 = task("M0-01")
        self.assertIn("#8: major follow-up needs the owner-ok label", self.drift_of([fu_issue(8, "major")], task0))
        self.assertEqual("", self.drift_of([fu_issue(8, "major", labels=["owner-ok"])], task0))
        for area in ("security-rules", "sync-merge", "release"):
            msg = self.drift_of([fu_issue(9, "nit", labels=[f"area:{area}"])], task0)
            self.assertIn(f"#9: area:{area} follow-up needs the owner-ok label", msg)
            ok = self.drift_of([fu_issue(9, "nit", labels=[f"area:{area}", "owner-ok"])], task0)
            self.assertEqual("", ok)

    def test_drift_minor_and_nit_need_no_owner_ok(self):
        self.assertEqual("", self.drift_of([fu_issue(1, "minor"), fu_issue(2, "nit")], task("M0-01")))

    def test_drift_open_follow_up_after_burn_down_done(self):
        parts = [task("M0-01", status="done"), task("M0-FU", status="done", deps=["M0-01"])]
        msg = self.drift_of([fu_issue(1, "nit", "M0")], *parts)
        self.assertIn("#1: target M0 but burn-down M0-FU is already done (retarget it)", msg)  # 7325527346: no owner OK to retarget
        self.assertNotIn("owner OK", msg)
        self.assertEqual("", self.drift_of([fu_issue(1, "nit", "M1")], *parts))

    def test_drift_open_follow_up_after_burn_down_dropped(self):
        parts = [task("M0-01", status="done"), task("M0-FU", status="dropped", deps=["M0-01"])]
        msg = self.drift_of([fu_issue(1, "nit", "M0")], *parts)
        self.assertIn("#1: target M0 but burn-down M0-FU is already dropped", msg)

    def test_drift_open_follow_up_with_todo_burn_down_is_fine(self):
        parts = [task("M0-01"), task("M0-FU", deps=["M0-01"])]
        self.assertEqual("", self.drift_of([fu_issue(1, "nit", "M0")], *parts))

    def test_drift_conflicting_severity_or_target_labels(self):
        extra_sev = fu_issue(1, "minor", labels=["severity:major"])
        msg = self.drift_of([extra_sev], task("M0-01"))
        self.assertIn("#1: more than one severity: label", msg)
        extra_tgt = fu_issue(2, "minor", "M0", labels=["target:M1"])
        self.assertIn("#2: more than one target: label", self.drift_of([extra_tgt], task("M0-01")))

    def test_ready_burn_down_line_shows_its_open_follow_ups(self):
        g = graph(task("M0-01", status="done"), task("M0-FU", deps=["M0-01"]))
        fus = tasks.load_followups([fu_issue(1, "minor", "M0"), fu_issue(2, "nit", "M1")])
        notes = tasks.followup_notes(g, fus)
        self.assertEqual(notes, {"M0-FU": "open follow-ups: 1 (blocker 0, major 0, minor 1, nit 0)"})


def batch(tid, issues, milestone="M0", **kw):
    """A burn-down batch row (title names its issues, as docs/tasks.toml's M1-FU batch rows do)."""
    nums = ", ".join(f"#{n}" for n in issues)
    return task(tid, milestone, **kw).replace(f'title = "t {tid}"', f'title = "{milestone}-FU batch: thing ({nums})"')


class BatchOrderTest(unittest.TestCase):
    """M1-256 (TO3): ready lists the burn-down batches oldest and most severe first and says when two run."""

    PARENT = task("M0-05", status="done")  # derived batch ids need their parent row, directly above them

    def rows(self, text):
        return self.PARENT + text + task("M0-FU")  # the CLI wants the burn-down row, which a batch title's "M0-FU" hides from run_cli

    def run_ready(self, text, items=(), *args):
        return CliTest().run_fu(self.rows(text), list(items), *args, "ready")

    def ids(self, out):
        return [ln.split()[0] for ln in out.splitlines() if ln.startswith("M0-")]

    def test_most_severe_batch_first_then_oldest_issue(self):
        text = batch("M0-05.1", [30]) + batch("M0-05.2", [40, 41]) + batch("M0-05.3", [20]) + task("M0-01")
        items = [fu_issue(30, "nit"), fu_issue(40, "nit"), fu_issue(41, "major"), fu_issue(20, "nit")]
        code, out, _ = self.run_ready(text, items)
        self.assertEqual(code, 0)
        self.assertEqual(self.ids(out), ["M0-05.2", "M0-05.3", "M0-05.1", "M0-01"])  # M0-01 is no batch: its place stays

    def test_equal_severity_goes_by_oldest_issue_number(self):
        text = batch("M0-05.1", [90]) + batch("M0-05.2", [12, 99]) + batch("M0-05.3", [50])
        code, out, _ = self.run_ready(text, [fu_issue(90), fu_issue(12), fu_issue(99), fu_issue(50)])
        self.assertEqual(self.ids(out), ["M0-05.2", "M0-05.3", "M0-05.1"])

    def test_without_followups_file_batches_go_by_oldest_issue(self):
        text = batch("M0-05.1", [90]) + batch("M0-05.2", [12])
        code, out, _ = CliTest().run_cli(self.rows(text), "ready")
        self.assertEqual(self.ids(out), ["M0-05.2", "M0-05.1"])

    def test_issue_with_no_known_severity_sorts_after_known_ones(self):
        text = batch("M0-05.1", [5]) + batch("M0-05.2", [70])
        code, out, _ = self.run_ready(text, [fu_issue(70, "nit")])
        self.assertEqual(self.ids(out), ["M0-05.2", "M0-05.1"])

    def test_says_how_many_batches_run_and_what_starts_next(self):
        text = batch("M0-05.1", [1]) + batch("M0-05.2", [2]) + batch("M0-05.3", [3])
        code, out, _ = self.run_cli_claimed(text, "M0-05.1")
        self.assertEqual(out.splitlines()[-1], "burn-down batches: 1 of 2 running; start M0-05.2 next (TO3)")

    def test_two_running_says_none_starts(self):
        text = batch("M0-05.1", [1]) + batch("M0-05.2", [2]) + batch("M0-05.3", [3])
        code, out, _ = self.run_cli_claimed(text, "M0-05.1", "--in-review", "M0-05.2")
        self.assertEqual(out.splitlines()[-1], "burn-down batches: 2 of 2 running; no batch starts (TO3)")

    def test_no_open_batch_row_prints_no_line(self):
        text = batch("M0-05.1", [1], status="done")
        code, out, _ = CliTest().run_cli(self.rows(text), "ready")
        self.assertNotIn("burn-down batches", out)  # no open batch row, no line

    def test_one_running_and_the_other_blocked_says_no_batch_is_ready(self):  # R1-01
        text = batch("M0-05.1", [1]) + batch("M0-05.2", [2], deps=["M0-09"]) + task("M0-09")
        code, out, _ = CliTest().run_cli(self.PARENT + text + task("M0-FU"), "--claimed", "M0-05.1", "ready")
        self.assertEqual(out.splitlines()[-1], "burn-down batches: 1 of 2 running; no batch is ready (TO3)")

    def test_no_batch_rows_leave_output_unchanged(self):
        code, out, _ = CliTest().run_cli(task("M0-01"), "ready")
        self.assertNotIn("burn-down batches", out)

    def test_json_output_stays_a_plain_list_in_batch_order(self):
        text = batch("M0-05.1", [90]) + batch("M0-05.2", [12])
        code, out, _ = CliTest().run_cli(self.rows(text), "--json", "ready")
        self.assertEqual([r["id"] for r in json.loads(out)][:2], ["M0-05.2", "M0-05.1"])

    def test_a_non_batch_title_with_issue_numbers_is_not_reordered(self):
        text = task("M0-05.1").replace('title = "t M0-05.1"', 'title = "other (#90)"') + batch("M0-05.2", [12])
        code, out, _ = CliTest().run_cli(self.rows(text), "ready")
        self.assertEqual(self.ids(out), ["M0-05.1", "M0-05.2"])

    def run_cli_claimed(self, text, claimed, *more):
        return CliTest().run_cli(self.rows(text), "--claimed", claimed, *more, "ready")


class SchemaDocTest(unittest.TestCase):
    """ORCHESTRATION 4.2 lists the statuses the validator accepts, and says what parked means (M1-194)."""

    TEXT = (Path(__file__).resolve().parent.parent / "docs" / "ORCHESTRATION.md").read_text(encoding="utf-8")

    def test_the_schema_comment_lists_every_status_in_order(self):
        m = re.search(r'(?m)^status = "todo"\s+# ((?:[a-z]+ \| )*[a-z]+)\b', self.TEXT)
        self.assertIsNotNone(m)
        self.assertEqual(tuple(m.group(1).split(" | ")), tasks.STATUSES)

    def test_the_task_file_header_lists_every_status_and_says_milestone_dependencies_skip_parked(self):
        head = (Path(__file__).resolve().parent.parent / "docs" / "tasks.toml").read_text(encoding="utf-8").split("\nmilestones = ")[0]
        m = re.search(r"(?m)^# status:\s+((?:[a-z]+ \| )*[a-z]+)\b", head)
        self.assertIsNotNone(m)
        self.assertEqual(tuple(m.group(1).split(" | ")), tasks.STATUSES)
        self.assertRegex(head, r"done, dropped or parked")
        self.assertRegex(head, r"7436163716")

    def test_one_line_says_a_parked_task_is_deferred_by_an_owner_decision_and_not_ready(self):
        self.assertRegex(self.TEXT, r"(?i)parked[^\n]*deferred by an owner decision[^\n]*not ready until the owner unparks")

    def test_the_docs_say_milestone_wide_dependencies_skip_parked_tasks_and_cite_the_decision(self):
        self.assertRegex(self.TEXT, r"(?is)milestone-wide[^\n]*skip[^\n]*parked[^\n]*7436163716")


class RiskClassTest(unittest.TestCase):
    """M2-70: the optional risk_class field (docs/TESTING.md section 3)."""

    def test_each_class_validates(self):
        self.assertEqual(graph(task("M0-01", risk="high", risk_class="A")).by_id["M0-01"].risk_class, "A")
        for c in ("B", "C"):
            self.assertEqual(graph(task("M0-01", risk_class=c)).by_id["M0-01"].risk_class, c)

    def test_a_done_row_without_the_field_validates_with_none(self):
        self.assertIsNone(graph(task("M0-01", status="done", risk_class=None)).by_id["M0-01"].risk_class)

    def test_an_open_implementer_row_without_the_field_is_an_error_naming_the_row(self):
        for status in ("todo", "parked"):
            for risk in ("normal", "high"):
                with self.subTest(status=status, risk=risk):
                    e = errors_of(task("M0-01", status=status, risk=risk, risk_class=None))
                    self.assertIn("M0-01", e)
                    self.assertIn("risk_class is required on open implementer rows", e)

    def test_done_dropped_and_non_implementer_rows_do_not_need_the_field(self):
        for status in ("done", "dropped"):
            graph(task("M0-01", status=status, risk_class=None))
        for who in ("planner", "process", "retro"):
            graph(task("M0-01", assignee=who))
        graph(task("M0-O1", assignee="owner"))

    def test_other_values_are_errors_naming_the_row(self):
        for bad in ("a", "D", 1, ""):
            with self.subTest(bad=bad):
                e = errors_of(task("M0-01", risk_class=bad))
                self.assertIn("M0-01", e)
                self.assertIn("risk_class must be one of", e)

    def test_the_field_on_a_non_implementer_row_is_an_error(self):
        for who in ("planner", "process", "retro"):
            with self.subTest(who=who):
                e = errors_of(task("M0-01", assignee=who, risk_class="B"))
                self.assertIn("M0-01", e)
                self.assertIn("only on implementer rows", e)
        self.assertIn("only on implementer rows", errors_of(task("M0-O1", assignee="owner", risk_class="B")))

    def test_class_a_with_risk_normal_is_an_error(self):
        e = errors_of(task("M0-01", risk_class="A"))
        self.assertIn("M0-01", e)
        self.assertIn("class A is exactly risk high", e)

    def test_risk_high_with_class_b_or_c_is_an_error(self):
        for c in ("B", "C"):
            with self.subTest(c=c):
                e = errors_of(task("M0-01", risk="high", risk_class=c))
                self.assertIn("M0-01", e)
                self.assertIn("class A is exactly risk high", e)

    def test_json_rows_carry_risk_class_or_null(self):
        text = task("M0-01", risk="high", risk_class="A") + task("M0-02", status="done", risk_class=None)
        code, out, _ = CliTest().run_cli(text, "--json", "status")
        self.assertEqual(code, 0)
        self.assertEqual({r["id"]: r["risk_class"] for r in json.loads(out) if r["id"] != "M0-FU"}, {"M0-01": "A", "M0-02": None})


class CliTest(unittest.TestCase):
    def run_cli(self, text, *args):
        with tempfile.TemporaryDirectory() as d:
            f = Path(d, "tasks.toml")
            if "M0-FU" not in text:  # the CLI is strict: add the burn-down task the file must have
                text += task("M0-FU")
            f.write_text(HEADER + text, encoding="utf-8")
            Path(d, "milestones").mkdir()
            Path(d, "milestones", "M0.md").write_text("M0 plan\n", encoding="utf-8")  # next-id hands out ids in planned milestones only
            out, err = io.StringIO(), io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = tasks.main(["--file", str(f), *args])
            return code, out.getvalue(), err.getvalue()

    def test_ready_json_filters_by_assignee(self):
        text = task("M0-01") + task("M0-O1", assignee="owner")
        code, out, _ = self.run_cli(text, "--json", "--assignee", "agent", "ready")
        self.assertEqual(code, 0)
        self.assertEqual([r["id"] for r in json.loads(out)], ["M0-01"])

    def test_status_shows_a_parked_task_as_parked_and_ready_leaves_it_out(self):
        text = task("M0-01", status="parked") + task("M0-02", deps=["M0-01"]) + task("M0-03")
        rows = {r.split()[0]: r for r in self.run_cli(text, "status")[1].splitlines()}
        self.assertRegex(rows["M0-01"], r"^M0-01 +implementer +normal +parked +t M0-01$")  # not ready, not blocked, nothing it waits on
        self.assertRegex(rows["M0-02"], r"blocked +t M0-02  \[waits on M0-01\]")
        self.assertEqual([r["id"] for r in json.loads(self.run_cli(text, "--json", "ready")[1])], ["M0-03"])
        self.assertNotIn("M0-01", self.run_cli(text, "ready")[1])

    def test_output_is_independent_of_input_order_and_hash_seed(self):
        text = "".join(task(f"M0-0{i}") for i in range(1, 5)) + task("M0-O1", assignee="owner", issue=3)
        issues = [{"number": n, "title": f"[owner] M0-O{n}: x", "state": "open"} for n in (3, 4, 5)]
        outs = set()
        for claimed in itertools.permutations(["M0-01", "M0-02", "M0-03"]):
            for order in (issues, issues[::-1]):
                with tempfile.TemporaryDirectory() as d:
                    f = Path(d, "issues.json")
                    f.write_text(json.dumps(order))
                    outs.add(self.run_cli(text, "--json", "--issues", str(f), "--claimed", ",".join(claimed), "ready")[1])
        self.assertEqual(len(outs), 1)
        repo_file = Path(__file__).resolve().parent.parent / tasks.DEFAULT_FILE
        runs = {
            subprocess.run(
                [sys.executable, "-I", tasks.__file__, "--file", str(repo_file), "--json", "status"],
                capture_output=True,
                text=True,
                check=True,
                env={**os.environ, "PYTHONHASHSEED": seed},
            ).stdout
            for seed in ("0", "1", "42")
        }
        self.assertEqual(len(runs), 1)

    def test_review_lists_in_review_tasks_and_unknown_ids_exit_1(self):
        text = task("M0-01") + task("M0-02")
        code, out, _ = self.run_cli(text, "--in-review", "M0-01", "review")
        self.assertEqual((code, out.split()[0]), (0, "M0-01"))
        self.assertEqual(self.run_cli(text, "--in-review", "M0-01", "ready")[1].split()[0], "M0-02")
        code, _, err = self.run_cli(text, "--in-review", "M0-99", "review")
        self.assertEqual(code, 1)
        self.assertIn("--in-review", err)

    def test_bad_assignee_filter_exits_1(self):
        code, _, err = self.run_cli(task("M0-01"), "--assignee", "ownr", "ready")
        self.assertEqual(code, 1)
        self.assertIn("--assignee", err)

    def test_drift_without_github_input_exits_2(self):
        code, _, err = self.run_cli(task("M0-01"), "drift")
        self.assertEqual(code, 2)
        self.assertIn("--issues", err)

    def test_invalid_file_exits_1(self):
        code, _, err = self.run_cli(task("M0-01", deps=["nope"]), "ready")
        self.assertEqual(code, 1)
        self.assertIn("unknown task 'nope'", err)

    def test_unknown_claim_exits_1(self):
        code, _, err = self.run_cli(task("M0-01"), "--claimed", "M0-99", "ready")
        self.assertEqual(code, 1)
        self.assertIn("M0-99", err)

    def run_fu(self, text, items, *args):
        with tempfile.TemporaryDirectory() as d:
            fus = Path(d, "fu.json")
            fus.write_text(json.dumps({"items": items}))
            return self.run_cli(text, "--followups", str(fus), *args)

    def test_ready_prints_follow_up_summary_and_burn_down_note(self):
        text = task("M0-01", status="done") + task("M0-FU")
        code, out, _ = self.run_fu(text, [fu_issue(1, "minor", "M0")], "ready")
        self.assertEqual(code, 0)
        self.assertIn("M0-FU", out)
        self.assertIn("M0-FU", out.splitlines()[0])
        self.assertIn("[open follow-ups: 1 (blocker 0, major 0, minor 1, nit 0)]", out.splitlines()[0])
        # total differs from the milestone's count, so the note cannot be mistaken for the summary line
        code, out, _ = self.run_fu(text, [fu_issue(1, "minor", "M0"), fu_issue(2, "nit", "M1")], "ready")
        self.assertIn("[open follow-ups: 1 (", out.splitlines()[0])
        self.assertEqual(out.splitlines()[-1], "open follow-ups: 2 (blocker 0, major 0, minor 1, nit 1)")

    def test_plain_ready_output_is_unchanged_without_followups_file(self):
        text = task("M0-01", status="done") + task("M0-FU")
        code, out, _ = self.run_cli(text, "ready")
        self.assertEqual(code, 0)
        self.assertNotIn("follow-ups", out)

    def test_ready_json_stays_a_plain_list(self):
        text = task("M0-01")
        code, out, _ = self.run_fu(text, [fu_issue(1)], "--json", "ready")
        self.assertEqual(code, 0)
        self.assertIsInstance(json.loads(out), list)

    def test_followups_command_lists_and_summarises(self):
        text = task("M0-01")
        code, out, _ = self.run_fu(text, [fu_issue(1, "nit"), fu_issue(2, "minor")], "followups")
        self.assertEqual(code, 0)
        self.assertIn("#1", out)
        self.assertIn("open follow-ups: 2 (blocker 0, major 0, minor 1, nit 1)", out)
        code, out, _ = self.run_fu(text, [fu_issue(1, "nit"), fu_issue(2, "minor")], "--json", "followups")
        data = json.loads(out)
        self.assertEqual(data["counts"], {"blocker": 0, "major": 0, "minor": 1, "nit": 1})

    def test_drift_includes_follow_up_problems(self):
        code, out, _ = self.run_fu(task("M0-01"), [fu_issue(3, "blocker")], "drift")
        self.assertEqual(code, 0)
        self.assertIn("#3: blockers are never deferred", out)

    def test_followups_without_file_is_reported_not_guessed(self):
        code, out, _ = self.run_cli(task("M0-01"), "followups")
        self.assertEqual(code, 1)

    def test_issues_file_accepts_search_api_shape(self):
        text = task("M0-O1", assignee="owner", issue=12) + task("M0-01", deps=["M0-O1"])
        with tempfile.TemporaryDirectory() as d:
            issues = Path(d, "issues.json")
            issues.write_text(json.dumps({"items": [{"number": 12, "title": "", "state": "closed"}]}))
            code, out, _ = self.run_cli(text, "--issues", str(issues), "ready")
        self.assertEqual(code, 0)
        self.assertTrue(out.startswith("M0-01"))

    def test_empty_github_input_file_is_an_error_not_zero_items(self):
        text = task("M0-01")
        for name, body in {"empty": "", "blank": "\n  \n"}.items():
            for flag in ("--issues", "--prs", "--followups"):
                with self.subTest(name, flag=flag), tempfile.TemporaryDirectory() as d:
                    f = Path(d, "in.json")
                    f.write_text(body)
                    code, _, err = self.run_cli(text, flag, str(f), "ready")
                    self.assertEqual(code, 1)
                    self.assertIn("empty", err)
        with tempfile.TemporaryDirectory() as d:  # a legitimately empty result is still fine
            f = Path(d, "in.json")
            f.write_text('[{"items": []}]')
            self.assertEqual(self.run_cli(text, "--followups", str(f), "ready")[0], 0)

    def test_issues_file_accepts_paginated_slurp_and_json_lines(self):
        text = task("M0-O1", assignee="owner", issue=12) + task("M0-01", deps=["M0-O1"])
        closed = {"number": 12, "title": "", "state": "closed"}
        shapes = {
            "slurp": json.dumps([{"items": [{"number": 1, "title": "", "state": "open"}]}, {"items": [closed]}]),
            "lines": json.dumps({"number": 1, "title": "", "state": "open"}) + "\n" + json.dumps(closed) + "\n",
        }
        for name, body in shapes.items():
            with self.subTest(name), tempfile.TemporaryDirectory() as d:
                f = Path(d, "issues.json")
                f.write_text(body)
                self.assertTrue(self.run_cli(text, "--issues", str(f), "ready")[1].startswith("M0-01"))


class SizeWarningTest(unittest.TestCase):
    """M2-303.1: validate warns before scripts/guards.sh refuses the task file for its size, and names the longest notes of done rows."""

    def run_cli(self, text, size=None, args=("validate",)):
        """The CLI on the fixture, padded with a comment to exactly `size` bytes."""
        text = HEADER + text + task("M0-FU")
        if size is not None:
            pad = size - len(text.encode()) - len("# \n")
            text = f"# {'x' * pad}\n" + text
            self.assertEqual(len(text.encode()), size)
        with tempfile.TemporaryDirectory() as d:
            f = Path(d, "tasks.toml")
            f.write_text(text, encoding="utf-8")
            out, err = io.StringIO(), io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = tasks.main(["--file", str(f), *args])
            return code, out.getvalue(), err.getvalue()

    def test_the_limit_is_the_one_of_the_size_guard_and_the_warning_comes_well_before_it(self):
        # trace: M2-303.1
        guards = (Path(__file__).resolve().parent / "guards.sh").read_text(encoding="utf-8")
        found = re.search(r"^MAX_FILE=\$\(\((\d+) \* (\d+)\)\)$", guards, re.M)
        self.assertIsNotNone(found)
        self.assertEqual(tasks.MAX_BYTES, int(found[1]) * int(found[2]))
        self.assertEqual(tasks.WARN_BYTES, 950_000)

    def test_a_file_up_to_the_warning_size_is_silent(self):
        # trace: M2-303.1
        for size in (None, tasks.WARN_BYTES - 1, tasks.WARN_BYTES):
            with self.subTest(size=size):
                code, out, err = self.run_cli(task("M0-01", status="done", notes="n" * 100), size)
                self.assertEqual((code, out, err), (0, "ok: 2 tasks in 2 milestones\n", ""))

    def test_a_larger_file_warns_and_still_passes(self):
        # trace: M2-303.1
        size = tasks.WARN_BYTES + 1
        code, out, err = self.run_cli(task("M0-01", status="done", notes="n" * 100), size)
        self.assertEqual((code, out), (0, "ok: 2 tasks in 2 milestones\n"))
        lines = err.splitlines()
        self.assertEqual(len(lines), 2, err)
        self.assertTrue(all(line.startswith("warning: ") for line in lines), err)
        for part in (f"docs/tasks.toml is {size} bytes", f"more than {tasks.MAX_BYTES}", f"{tasks.MAX_BYTES - size} left"):
            self.assertIn(part, lines[0])
        # A note cut in a feature PR would make that PR owner-only (merge_ready.tasks_problems), so the advice must not ask for it.
        for part in ("Shorten long notes of done rows in a PR of its own", "a feature PR changes only `status` and `pr`"):
            self.assertIn(part, lines[0])
        self.assertNotIn("a row you set to done", lines[0])
        self.assertEqual(lines[1], "warning: longest notes of done rows: M0-01 (100 bytes)")

    def test_it_names_the_five_longest_notes_of_done_rows_in_bytes_longest_first(self):
        # trace: M2-303.1
        lengths = {"M0-01": 10, "M0-02": 70, "M0-03": 30, "M0-04": 60, "M0-05": 20, "M0-06": 50, "M0-07": 40}
        text = "".join(task(tid, status="done", notes="n" * n) for tid, n in lengths.items())
        text += task("M0-08", status="done", notes="\u00e6" * 40)  # 40 characters, 80 bytes: the file is measured in bytes too
        text += task("M0-09", status="done")  # no note: never named
        err = self.run_cli(text, tasks.WARN_BYTES + 100)[2]
        self.assertEqual(
            err.splitlines()[1],
            "warning: longest notes of done rows: M0-08 (80 bytes), M0-02 (70 bytes), M0-04 (60 bytes), M0-06 (50 bytes), M0-07 (40 bytes)",
        )

    def test_rows_that_are_not_done_are_never_named(self):
        # trace: M2-303.1
        text = "".join(task(f"M0-0{i}", status=status, notes="n" * 500) for i, status in enumerate(("todo", "parked", "dropped"), 1))
        code, _, err = self.run_cli(text, tasks.WARN_BYTES + 1)
        self.assertEqual(code, 0)
        self.assertEqual(len(err.splitlines()), 1, err)  # the size alone: no done row has a note
        self.assertNotIn("M0-0", err)

    def test_only_validate_warns_and_an_invalid_file_gets_its_errors_alone(self):
        # trace: M2-303.1
        big = task("M0-01", status="done", notes="n" * 100)
        for command in ("ready", "status"):
            with self.subTest(command):
                self.assertEqual(self.run_cli(big, tasks.WARN_BYTES + 1, (command,))[2], "")
        code, _, err = self.run_cli(big + task("M0-02", deps=["nope"]), tasks.WARN_BYTES + 1000)
        self.assertEqual(code, 1)
        self.assertNotIn("warning:", err)


# trace: M2-136.1
class NoDriftCheckTest(unittest.TestCase):
    """M2-136 removed the owner drift gate, the only caller of `drift --check` and owner_drift(). Plain `drift` stays and
    still reports what the gate reported, with exit 0."""

    run_cli = CliTest.run_cli

    def closed_issue_drift(self, d, *args):
        f = Path(d, "issues.json")
        f.write_text(json.dumps([{"number": 12, "title": "", "state": "closed"}]))
        return self.run_cli(task("M0-O1", assignee="owner", issue=12), "--issues", str(f), *args)

    def test_check_flag_is_refused(self):
        for args in (("drift", "--check"), ("--check", "drift"), ("--check", "ready")):
            with self.subTest(args=args):
                err = io.StringIO()
                with redirect_stdout(io.StringIO()), redirect_stderr(err), self.assertRaises(SystemExit) as raised:
                    tasks.main(list(args))  # refused while parsing the arguments, before any file is read
                self.assertEqual(raised.exception.code, 2)
                self.assertIn("unrecognized arguments: --check", err.getvalue())

    def test_owner_drift_is_gone(self):
        self.assertFalse(hasattr(tasks, "owner_drift"))

    def test_plain_drift_still_reports_a_closed_owner_issue_and_exits_0(self):
        with tempfile.TemporaryDirectory() as d:
            code, out, _ = self.closed_issue_drift(d, "drift")
        self.assertEqual((code, out), (0, "M0-O1: issue closed but status is todo (set done in the next PR)\n"))


class RetroTaskTests(unittest.TestCase):
    """Agent Usage Redesign PR 2: the R6 retro of M0.5 is a task, so M1 (which depends on milestone:M0.5) waits for it.
    The invariants must hold in every valid state of docs/tasks.toml, whatever is done (R1-01 of #128)."""

    TEXT = (Path(__file__).resolve().parent.parent / tasks.DEFAULT_FILE).read_text(encoding="utf-8")

    @staticmethod
    def mark_done(text, ids):
        """The tasks file with the given task ids set to status done."""
        blocks = text.split("[[task]]")
        for i, block in enumerate(blocks):
            if any(f'id = "{task_id}"\n' in block for task_id in ids):
                blocks[i] = block.replace('status = "todo"', 'status = "done"', 1)
        return "[[task]]".join(blocks)

    def invariants(self, graph):
        retro = [t for t in graph.tasks if t.milestone == "M0.5" and t.assignee == "retro"]
        self.assertEqual(len(retro), 1)  # whatever its status
        self.assertIn("R6", retro[0].title)
        before = {t.id for t in graph.tasks if t.milestone == "M0.5" and t.id not in (retro[0].id, "M0.5-FU") and t.assignee != "owner"}
        self.assertLessEqual(before, set(retro[0].depends_on))  # every one of them, open or done: no status filter
        for t in graph.tasks:
            if t.milestone == "M0.5":  # the burn-down gets the retro task implicitly, no other task depends on it
                self.assertEqual(retro[0].id in tasks.dependencies(graph, t), t.id == "M0.5-FU", t.id)
        notes = retro[0].notes.lower()
        for word in ("baseline", "docs/agent-tuning.md", "docs/agent-metrics.csv", "pilot", "at most 3", "kill switch"):
            self.assertIn(word, notes)
        self.assertIn("milestone:M0.5", graph.by_id["M1-01"].depends_on)

    def test_the_invariants_hold_for_the_repository_file(self):
        self.invariants(tasks.parse(self.TEXT, done=DONE))

    def test_the_invariants_hold_when_tasks_are_marked_done_as_work_progresses(self):
        every = [t.id for t in tasks.parse(self.TEXT, done=DONE).tasks if t.milestone == "M0.5"]
        for done in (["M0.5-03", "M0.5-26"], ["M0.5-03", "M0.5-26", "M0.5-28"], every):
            with self.subTest(done=done[:3], n=len(done)):
                self.invariants(tasks.parse(self.mark_done(self.TEXT, done), done=DONE))

    def test_the_invariants_still_catch_a_missing_dependency_and_a_missing_retro(self):
        retro = next(t.id for t in tasks.parse(self.TEXT, done=DONE).tasks if t.milestone == "M0.5" and t.assignee == "retro")
        for tid, old, new in (
            ("M0.5-28", '"M0.5-27", ', ""),  # a done task must stay listed too
            (retro, 'assignee = "retro"', 'assignee = "implementer"'),
        ):
            files = {None: self.TEXT, **DONE}  # the row is in the task file or a moved one (M2-303.1.2)
            name = next(n for n, t in files.items() if f'id = "{tid}"' in t)
            at = files[name].index(f'id = "{tid}"')
            changed = files[name][:at] + files[name][at:].replace(old, new, 1)
            self.assertNotEqual(changed, files[name])
            files[name] = changed
            with self.assertRaises(AssertionError):
                self.invariants(tasks.parse(files.pop(None), done=files))


class StateBodyTest(unittest.TestCase):
    """M1-77: --state reads the claimed and in-review ids from the state issue body's JSON block."""

    TEXT = task("M0-01") + task("M0-02") + task("M0-03") + task("M0-04", deps=["M0-01"])

    def state(self, sessions=(("session_01a", ["M0-01"]),), branches=(("b/x", ["M0-02"]),), schema=1):
        data = {
            "schema": schema,
            "sessions": [{"id": sid, "tasks": ids} for sid, ids in sessions],
            "branches": [{"name": name, "in_review": ids} for name, ids in branches],
        }
        return f"Prose.\n\n```json\n{json.dumps(data)}\n```\n"

    def run_state(self, body, *args):
        with tempfile.TemporaryDirectory() as d:
            f = Path(d, "state.md")
            f.write_text(body, encoding="utf-8")
            return CliTest.run_cli(self, self.TEXT, "--state", str(f), *args)

    def test_ready_and_review_take_their_ids_from_the_body(self):
        code, out, _ = self.run_state(self.state(), "ready")
        self.assertEqual((code, [ln.split()[0] for ln in out.splitlines()]), (0, ["M0-03"]))
        code, out, _ = self.run_state(self.state(), "review")
        self.assertEqual((code, [ln.split()[0] for ln in out.splitlines()]), (0, ["M0-02"]))
        code, out, _ = self.run_state(self.state(), "--json", "status")
        self.assertEqual(
            {r["id"]: r["state"] for r in json.loads(out)}, {"M0-01": "claimed", "M0-02": "in-review", "M0-03": "ready", "M0-04": "blocked", "M0-FU": "blocked"}
        )

    def test_rows_without_tasks_or_in_review_hold_none(self):  # M1-120: a lean block omits empty optional fields
        data = {
            "schema": 1,
            "sessions": [{"id": "session_01a"}, {"id": "session_01b", "tasks": ["M0-01"]}],
            "branches": [{"name": "b/x"}, {"name": "b/y", "in_review": ["M0-02"]}],
        }
        self.assertEqual(tasks.state_ids(f"```json\n{json.dumps(data)}\n```\n"), (["M0-01"], ["M0-02"]))
        code, out, _ = self.run_state(f"```json\n{json.dumps(data)}\n```\n", "ready")
        self.assertEqual((code, [ln.split()[0] for ln in out.splitlines()]), (0, ["M0-03"]))

    def test_state_and_explicit_lists_are_exclusive(self):
        for flag in ("--claimed", "--in-review"):
            code, _, err = self.run_state(self.state(), flag, "M0-03", "ready")
            self.assertEqual(code, 1)
            self.assertIn("--state", err)

    def test_bad_bodies_exit_1(self):
        cases = {
            "Prose only.\n": "no ```json block",
            self.state() + self.state(): "2 ```json blocks",
            '```json\n{"schema": 1,\n```\n': "malformed JSON",
            '```json\n{"schema": 1, "sessions": []}\n': "not closed",
            "```json\n[]\n```\n": "JSON object",
            self.state(schema=2): "schema",
            self.state(sessions=(("session_01a", "M0-01"),)): "sessions[0].tasks",
            self.state(branches=(("b/x", [1]),)): "branches[0].in_review",
            '```json\n{"schema": 1, "sessions": {}, "branches": []}\n```\n': "sessions",
            '```json\n{"schema": 1, "sessions": ["x"], "branches": []}\n```\n': "sessions[0]",
            "": "empty",
        }
        for body, needle in cases.items():
            with self.subTest(body=body[:40]):
                code, out, err = self.run_state(body, "ready")
                self.assertEqual((code, out), (1, ""))
                self.assertIn(needle, err)

    def test_unknown_ids_in_the_body_warn_and_the_command_goes_on(self):  # M1-163: an id only a PR branch adds
        cases = {
            "claimed": (self.state(sessions=(("session_01a", ["M0-01", "M0-99"]),)), "M0-99"),
            "in review": (self.state(branches=(("b/x", ["M0-02", "M0-98"]),)), "M0-98"),
        }
        for name, (body, unknown) in cases.items():
            with self.subTest(name):
                for command in ("ready", "review"):
                    code, out, err = self.run_state(body, command)
                    self.assertEqual((code, out), (0, self.run_state(self.state(), command)[1]))  # output unchanged
                    lines = err.splitlines()
                    self.assertEqual(len(lines), 1)
                    self.assertTrue(lines[0].startswith("warning: --state"), lines[0])
                    self.assertIn(unknown, lines[0])

    def test_one_warning_line_per_unknown_id_even_when_listed_twice(self):
        code, out, err = self.run_state(
            self.state(sessions=(("session_01a", ["M0-99", "M0-01"]),), branches=(("b/x", ["M0-99", "M0-97"]),)), "--json", "status"
        )
        self.assertEqual(code, 0)
        lines = err.splitlines()
        self.assertEqual(len(lines), 2)
        self.assertEqual([("M0-97" in ln, "M0-99" in ln) for ln in lines], [(True, False), (False, True)])
        self.assertEqual(
            {r["id"]: r["state"] for r in json.loads(out)}, {"M0-01": "claimed", "M0-02": "ready", "M0-03": "ready", "M0-04": "blocked", "M0-FU": "blocked"}
        )

    def test_known_ids_in_the_body_give_no_warning(self):
        code, _, err = self.run_state(self.state(), "ready")
        self.assertEqual((code, err), (0, ""))

    def test_unknown_ids_in_the_explicit_flags_still_fail(self):
        for flag in ("--claimed", "--in-review"):
            code, out, err = CliTest.run_cli(self, self.TEXT, flag, "M0-99", "ready")
            self.assertEqual((code, out), (1, ""))
            self.assertIn(flag, err)
            self.assertIn("M0-99", err)
            self.assertNotIn("warning", err)

    def test_reads_the_same_ids_as_state_body_py(self):
        import state_body
        import test_state_body as sample

        text = state_body.render(sample.body())
        claimed, in_review = tasks.state_ids(text)
        data = state_body.load(text)
        self.assertEqual(claimed, [t for s in data["sessions"] for t in s["tasks"]])
        self.assertEqual(in_review, [t for b in data["branches"] for t in b["in_review"]])
        self.assertEqual((claimed, in_review), (["M1-14"], ["M1-44"]))

    def test_splits_lines_and_matches_fences_like_state_body_py(self):
        import state_body
        import test_state_body as sample

        base = state_body.render(sample.body())
        data = sample.changed("next", ["line\u2028separator and next\x85line"])
        variants = {
            "crlf": base.replace("\n", "\r\n"),
            "cr": base.replace("\n", "\r"),
            # the raw characters (render dumps with ensure_ascii=False), so a str.splitlines() split breaks the JSON
            "unicode line separators inside a value": state_body.render(sample.body(data)),
            "trailing blanks on the fences": base.replace("```json\n", "```json \t\n").replace("\n```\n", "\n```\t\n"),
        }
        for name, text in variants.items():
            with self.subTest(name):
                expected = state_body.load(text)
                claimed, in_review = tasks.state_ids(text)
                self.assertEqual(claimed, [t for s in expected["sessions"] for t in s["tasks"]])
                self.assertEqual(in_review, [t for b in expected["branches"] for t in b["in_review"]])

    def test_a_fence_followed_by_a_non_fence_whitespace_char_is_no_fence_for_both_readers(self):
        import state_body
        import test_state_body as sample

        base = state_body.render(sample.body())
        self.assertTrue(base.endswith("\n```\n"))
        for ch in ("\u2028", "\x85", "\x0c"):
            texts = {
                "closing fence": base[:-4] + "```" + ch + "\nafter\n```\n",
                "opening fence": base.replace("```json\n", "```json" + ch + "\n", 1),
            }
            for name, text in texts.items():
                with self.subTest(char=repr(ch), fence=name):
                    with self.assertRaises(state_body.StateError):
                        state_body.load(text)
                    with self.assertRaises(tasks.InputError):
                        tasks.state_ids(text)


REPO_FILE = Path(__file__).resolve().parent.parent / tasks.DEFAULT_FILE


def slots(rows=None):
    """The slot area (M1-184): '# slot 0' to '# slot 9', each followed by the rows given for it in `rows`."""
    rows = rows or {}
    return "".join(f"# slot {n}\n" + "".join(rows.get(n, [])) for n in range(10))


def merge(base, ours, theirs):
    """Three-way merge as git does it for a PR branch and main; returns (clean, merged text)."""
    with tempfile.TemporaryDirectory() as d:
        paths = [Path(d, n) for n in ("ours", "base", "theirs")]
        for path, text in zip(paths, (ours, base, theirs), strict=True):
            path.write_text(text, encoding="utf-8")
        res = subprocess.run(["git", "merge-file", "-p", *map(str, paths)], capture_output=True, text=True)
        return res.returncode == 0, res.stdout


def add_row(text, slot, row):
    """What a PR does: the new row directly below the slot line of its id's last digit."""
    line = f"# slot {slot}\n"
    assert text.count(line) == 1
    return text.replace(line, line + row + "\n")


def flip(text, tid):
    """What a PR does to finish a task: its status line to done (only that row's line)."""
    head = f'id = "{tid}"\n'
    i = text.index(head)
    j = text.index('status = "todo"', i)
    return text[:j] + 'status = "done"' + text[j + len('status = "todo"') :]


class SlotTest(unittest.TestCase):
    """New rows go under the slot of their id's last digit, so parallel PRs do not conflict (M1-184)."""

    def test_rows_in_their_slots_validate_and_sort_after_the_rows_above_in_id_order(self):
        g = graph(
            task("M1-05", milestone="M1"),
            task("M0-01"),
            slots(
                {
                    1: [task("M1-21", milestone="M1"), task("M1-11", milestone="M1")],
                    4: [task("M1-14", milestone="M1")],
                    3: [task("M1-O3", milestone="M1", assignee="owner")],
                }
            ),
        )
        self.assertEqual(ready_ids(g), ["M0-01", "M1-05", "M1-11", "M1-14", "M1-21", "M1-O3"])

    def test_a_row_in_another_slot_fails(self):
        self.assertIn("M1-14: in slot 3, but its number ends in 4", errors_of(slots({3: [task("M1-14", milestone="M1")]})))
        self.assertIn("M1-O2: in slot 0, but its number ends in 2", errors_of(slots({0: [task("M1-O2", milestone="M1", assignee="owner")]})))

    def test_a_burn_down_row_stays_above_the_slots(self):
        self.assertIn("M1-FU: a burn-down row stays above the slot lines", errors_of(slots({9: [task("M1-FU", milestone="M1")]})))

    def test_missing_repeated_or_unordered_slot_lines_fail(self):
        want = "the slot lines must be '# slot 0' to '# slot 9', each once, in order"
        full = slots()
        for bad in (full.replace("# slot 7\n", ""), full + "# slot 9\n", full.replace("# slot 2\n", "# slot 3\n# slot 2\n", 1), "# slot 0\n"):
            self.assertIn(want, errors_of(task("M0-01"), bad))

    def test_only_task_rows_may_follow_the_slot_lines(self):
        bad = slots() + milestone_tables("M0")
        self.assertIn("only [[task]] rows may follow the slot lines, not [[milestone]]", errors_of(task("M0-01"), bad))

    def test_a_row_header_hidden_in_a_string_cannot_be_placed(self):
        hidden = task("M0-02").replace('title = "t M0-02"', 'title = """t\n[[task]]\nM0-02"""')
        self.assertIn("cannot place rows in slots", errors_of(task("M0-01"), hidden, slots()))

    def test_duplicate_ids_across_the_rows_above_and_the_slots_fail(self):
        self.assertIn("duplicate id", errors_of(task("M1-14", milestone="M1"), slots({4: [task("M1-14", milestone="M1")]})))
        self.assertIn("duplicate id", errors_of(slots({4: [task("M1-14", milestone="M1"), task("M1-14", milestone="M1")]})))

    def test_without_slot_lines_every_row_keeps_its_file_position(self):
        g = graph(task("M0-03"), task("M0-01"))
        self.assertEqual(ready_ids(g), ["M0-03", "M0-01"])

    def test_the_repository_file_has_the_slot_area(self):
        text = REPO_FILE.read_text(encoding="utf-8")
        self.assertEqual([ln for ln in text.splitlines() if ln.startswith("# slot ")], [f"# slot {n}" for n in range(10)])
        slot = text.split("# slot 4\n", 1)[1].split("# slot 5\n", 1)[0]
        self.assertIn('id = "M1-184"', slot if 'id = "M1-184"' in text else "".join(DONE.values()))  # or moved (M2-303.1.2)


class SlotMergeTest(unittest.TestCase):
    """Git's own three-way merge on the repository file: the property the slots exist for (M1-184)."""

    def setUp(self):
        self.base = REPO_FILE.read_text(encoding="utf-8")
        g = tasks.parse(self.base, done=DONE)

        def can_finish(t):  # done must not depend on a todo agent task (validate), so pick rows whose deps are finished
            return (
                t.status == "todo"
                and t.assignee != "owner"
                and not tasks.is_burn_down(t)
                and all(d in g.by_id and (g.by_id[d].status != "todo" or g.by_id[d].assignee == "owner") for d in t.depends_on)
            )

        self.todo = [t.id for t in g.tasks if can_finish(t)][:2]
        self.assertEqual(len(self.todo), 2)
        # A closed burn-down refuses a new todo row (M1-FU is done), so the made-up rows go in a milestone whose burn-down is still open.
        self.open = next(t.milestone for t in g.tasks if tasks.is_burn_down(t) and t.status == "todo")

    def row(self, tid, status="done"):
        return task(tid, milestone=self.open, status=status)

    def test_parallel_prs_in_different_slots_that_each_finish_a_task_merge_cleanly(self):
        for a, b in ((7, 8), (0, 9), (5, 6), (1, 3)):
            new_a, new_todo, new_b = f"{self.open}-90{a}", f"{self.open}-91{a}", f"{self.open}-90{b}"
            pr_a = flip(add_row(add_row(self.base, a, self.row(new_a)), a, self.row(new_todo, "todo")), self.todo[0])
            pr_b = flip(add_row(self.base, b, self.row(new_b)), self.todo[1])
            clean, merged = merge(self.base, pr_a, pr_b)
            self.assertTrue(clean, (a, b))
            g = tasks.parse(merged, done=DONE)
            self.assertTrue({new_a, new_todo, new_b} <= set(g.by_id))
            self.assertEqual([g.by_id[t].status for t in self.todo], ["done", "done"])

    def test_a_pr_that_finishes_a_row_in_a_slot_merges_with_a_new_row_in_that_slot(self):
        first, second = f"{self.open}-907", f"{self.open}-917"
        base = add_row(self.base, 7, self.row(first, "todo"))
        clean, merged = merge(base, flip(base, first), add_row(base, 7, self.row(second)))
        self.assertTrue(clean)
        self.assertEqual(tasks.parse(merged, done=DONE).by_id[first].status, "done")

    def test_branches_on_planned_rows_with_one_last_digit_add_derived_rows_without_conflict(self):
        g = tasks.parse(self.base, done=DONE)
        rows = [t.id for t in g.tasks if t.status == "todo" and t.assignee != "owner" and not tasks.is_burn_down(t)]
        a, b = next((x, y) for x in rows for y in rows if x < y and x[-1] == y[-1])

        def below(text, tid, child):
            i = text.index(f'id = "{tid}"\n')
            end = text.find("\n\n[[task]]", i)  # the row's last line, notes or not (M1-21 has none)
            k = (end if end >= 0 else len(text.rstrip("\n"))) + 1
            return text[:k] + "\n" + task(child, milestone=g.by_id[tid].milestone) + text[k:]  # the parent's milestone

        clean, merged = merge(self.base, below(self.base, a, tasks.next_id(g, a)), below(self.base, b, tasks.next_id(g, b)))
        self.assertTrue(clean, (a, b))
        self.assertTrue({f"{a}.1", f"{b}.1"} <= set(tasks.parse(merged, done=DONE).by_id))

    def test_parallel_branches_that_each_add_an_owner_row_from_the_allocator_merge_cleanly(self):
        g = tasks.parse(self.base, done=DONE)
        first = tasks.new_id(g, "M1", [], owner=True)
        second = tasks.new_id(g, "M1", [first], owner=True)  # the orchestrator records the first id in flight (§4.4)
        self.assertNotEqual(first, second)
        rows = []
        for tid in (first, second):
            row = task(tid, milestone="M1", assignee="owner")
            rows.append(add_row(self.base, tasks.id_key(tid)[0] % 10, row))
        clean, merged = merge(self.base, *rows)
        self.assertTrue(clean, (first, second))
        self.assertTrue({first, second} <= set(tasks.parse(merged, done=DONE).by_id))

    def test_two_prs_that_pick_the_same_id_conflict_instead_of_merging_silently(self):
        clean, _ = merge(self.base, add_row(self.base, 7, self.row("M1-907")), add_row(self.base, 7, self.row("M1-907", "todo")))
        self.assertFalse(clean)

    def test_appending_at_the_end_of_the_file_still_conflicts_and_fails_validation_after_slot_9(self):
        a, b = self.base + "\n" + self.row("M1-907"), self.base + "\n" + self.row("M1-908")
        self.assertFalse(merge(self.base, a, b)[0])
        with self.assertRaises(tasks.TaskFileError) as cm:
            tasks.parse(a)
        self.assertIn("M1-907: in slot 9, but its number ends in 7", "\n".join(cm.exception.errors))


class DerivedIdTest(unittest.TestCase):
    """Rows a branch adds mid-flight take ids derived from its own task (M1-184.1) and sit directly below it (R1-01)."""

    def test_derived_ids_validate_directly_below_their_parent_or_siblings(self):
        rows = [
            task("M1-184", milestone="M1"),
            task("M1-184.1", milestone="M1"),
            task("M1-184.1.1", milestone="M1"),
            task("M1-184.2", milestone="M1"),
            task("M1-185", milestone="M1"),
            task("M0.5-03", milestone="M0.5"),
            task("M0.5-03.1", milestone="M0.5"),
        ]
        g = tasks.parse('milestones = ["M0", "M0.5", "M1"]\n\n' + milestone_tables("M0", "M0.5", "M1") + "\n".join(rows), burn_down=False)
        self.assertEqual(ready_ids(g), ["M0.5-03", "M0.5-03.1", "M1-184", "M1-184.1", "M1-184.1.1", "M1-184.2", "M1-185"])

    def test_malformed_derived_ids_fail(self):
        for bad in ("M1-184.0", "M1-184.01", "M1-184.", "M1-184.a", "M1-184..1", "M1-O4.1", "M1-FU.1", "M1-1.1"):
            assignee = "owner" if "-O" in bad else "implementer"
            self.assertIn("id must look like", errors_of(task("M1-184", milestone="M1"), task(bad, milestone="M1", assignee=assignee)), bad)

    def test_a_derived_row_away_from_its_parent_fails(self):
        err = errors_of(task("M1-184", milestone="M1"), task("M1-185", milestone="M1"), task("M1-184.1", milestone="M1"))
        self.assertIn("M1-184.1: a derived row goes directly below M1-184 or a row derived from it", err)
        self.assertIn("M1-184.1: derived from M1-184, which has no row", errors_of(task("M1-185", milestone="M1"), task("M1-184.1", milestone="M1")))

    def test_derived_rows_follow_their_parent_into_its_slot_and_sort_with_it(self):
        g = graph(
            slots(
                {
                    4: [task("M1-184", milestone="M1"), task("M1-184.1", milestone="M1")],
                    3: [task("M1-193", milestone="M1")],
                    5: [task("M1-185", milestone="M1")],
                }
            )
        )
        self.assertEqual(ready_ids(g), ["M1-184", "M1-184.1", "M1-185", "M1-193"])


class NextIdTest(unittest.TestCase):
    """next-id: a derived id for a branch's extra row, or a new top-level id for the orchestrator (M1-184, R1-01)."""

    def test_derived_next_id_is_the_next_free_child_of_the_task(self):
        g = graph(
            task("M1-184", milestone="M1"),
            task("M1-184.1", milestone="M1"),
            task("M1-184.2", milestone="M1"),
            task("M1-122", milestone="M1"),
            task("M1-102", milestone="M1"),
        )
        self.assertEqual(tasks.next_id(g, "M1-184"), "M1-184.3")
        self.assertEqual(tasks.next_id(g, "M1-184.1"), "M1-184.1.1")
        self.assertNotEqual(tasks.next_id(g, "M1-102"), tasks.next_id(g, "M1-122"))  # same last digit, never the same id
        for bad in ("M1-999", "M1-FU", "M1-O4", "M9-01", "x"):
            with self.assertRaises(tasks.TaskFileError, msg=bad):
                tasks.next_id(g, bad)

    def test_new_id_skips_ids_in_flight_and_their_slots(self):
        g = graph(
            task("M1-180", milestone="M1"),
            task("M1-181", milestone="M1"),
            task("M1-181.1", milestone="M1"),
            task("M1-102", milestone="M1"),
            task("M1-O30", milestone="M1", assignee="owner"),
        )
        self.assertEqual(tasks.new_id(g, "M1", []), "M1-182")
        self.assertEqual(tasks.new_id(g, "M1", ["M1-182", "M1-183", "M1-184", "M1-102"]), "M1-185")
        self.assertEqual(tasks.new_id(g, "M1", ["M1-182", "M1-185"]), "M1-186")  # 185 is free, but slot 5 is in flight
        self.assertEqual(tasks.new_id(g, "M1", ["M0-07"]), "M1-182")
        self.assertEqual(tasks.new_id(g, "M1", ["M0-02"]), "M1-183")  # slots are shared by every milestone

    def test_owner_ids_come_from_the_allocator_and_skip_owner_ids_in_flight(self):
        g = graph(task("M1-181", milestone="M1"), task("M1-O22", milestone="M1", assignee="owner"), task("M1-O30", milestone="M1", assignee="owner"))
        self.assertEqual(tasks.new_id(g, "M1", [], owner=True), "M1-O31")
        self.assertEqual(tasks.new_id(g, "M1", ["M1-O31", "M1-182"], owner=True), "M1-O33")  # O31 taken, slot 2 busy
        self.assertEqual(tasks.new_id(g, "M1", ["M1-O32"]), "M1-183")  # an owner row in flight keeps its slot too
        self.assertEqual(tasks.new_id(g, "M0", [], owner=True), "M0-O1")  # a milestone without owner rows starts at O1
        with redirect_stderr(io.StringIO()) as err:  # M2-159: every slot busy still gives an id
            self.assertEqual(tasks.new_id(g, "M1", [f"M1-O4{n}" for n in range(10)], owner=True), "M1-O50")
        self.assertIn("warning:", err.getvalue())

    def test_new_id_fails_closed(self):
        g = graph(task("M1-180", milestone="M1"), task("M0-01"))
        with self.assertRaises(tasks.TaskFileError):
            tasks.new_id(graph(task("M0-01")), "M1", [])  # no rows yet: its planning PR numbers them
        with self.assertRaises(tasks.TaskFileError):
            tasks.new_id(g, "M9", [])
        with self.assertRaises(tasks.TaskFileError):
            tasks.new_id(graph(task("M1-999", milestone="M1")), "M1", [])

    def test_with_every_slot_busy_new_id_takes_the_least_crowded_one_and_warns(self):  # M2-159
        g = graph(task("M1-180", milestone="M1"), task("M0-01"))
        busy = [f"M1-19{n}" for n in range(10)] + ["M0-10", "M0-11", "M0-12"]  # slots 0 to 2 hold two new rows
        with redirect_stderr(io.StringIO()) as err:
            self.assertEqual(tasks.new_id(g, "M1", busy + ["M1-193", "M1-193"]), "M1-203")  # an id listed twice counts once
        self.assertIn("warning: next-id: every slot has a new row in flight", err.getvalue())
        with redirect_stderr(io.StringIO()) as err:
            self.assertEqual(tasks.new_id(g, "M1", ["M1-181"]), "M1-182")
        self.assertEqual(err.getvalue(), "")

    def test_next_id_reads_the_plan_from_the_ref_and_refuses_stdin(self):
        """R3-02: the documented path is --ref; a broken ref check must not report an unplanned milestone as planned."""
        script = str(Path(__file__).resolve().parent / "tasks.py")
        text = HEADER + task("M0-01") + task("M0-FU") + task("M1-01", milestone="M1") + task("M1-FU", milestone="M1")
        state = '```json\n{"schema": 1, "sessions": [], "branches": []}\n```\n'
        with tempfile.TemporaryDirectory() as d:
            git = ["git", "-C", d, "-c", "user.name=t", "-c", "user.email=t@example.invalid"]
            Path(d, "docs", "milestones").mkdir(parents=True)
            Path(d, "docs", "tasks.toml").write_text(text, encoding="utf-8")
            Path(d, "docs", "milestones", "M0.md").write_text("M0 plan\n", encoding="utf-8")
            Path(d, "state.md").write_text(state, encoding="utf-8")
            for cmd in (["init", "-q"], ["add", "docs"], ["commit", "-q", "-m", "x"]):
                subprocess.run(git + cmd, check=True, capture_output=True)
            Path(d, "docs", "milestones", "M1.md").write_text("only in the work tree\n", encoding="utf-8")
            Path(d, "milestones").mkdir()  # where a '-' file's sibling plan would be: stdin must be refused, not read as planned
            Path(d, "milestones", "M0.md").write_text("M0 plan\n", encoding="utf-8")

            def run(*args, stdin=None):
                return subprocess.run([sys.executable, "-I", script, *args], cwd=d, input=stdin, capture_output=True, text=True)

            for m, want in (("M0", "M0-02"), ("M0-O", "M0-O1")):
                res = run("--ref", "HEAD", "--state", "state.md", "next-id", m)
                self.assertEqual((res.returncode, res.stdout.strip()), (0, want), res.stderr)
            res = run("--ref", "HEAD", "--state", "state.md", "next-id", "M1")  # M1.md is not at HEAD
            self.assertEqual(res.returncode, 1)
            self.assertIn("M1 is not planned yet", res.stderr)
            res = run("--file", "-", "--state", "state.md", "next-id", "M0", stdin=text)  # no plan to look at: refuse
            self.assertEqual(res.returncode, 1)
            self.assertIn("M0 is not planned yet", res.stderr)

    def test_cli_next_id(self):
        run = CliTest.run_cli
        code, out, _ = run(self, task("M0-01") + task("M0-01.1"), "next-id", "M0-01")
        self.assertEqual((code, out.strip()), (0, "M0-01.2"))
        with tempfile.TemporaryDirectory() as d:
            state = Path(d, "state.md")
            state.write_text('x\n```json\n{"schema": 1, "sessions": [{"tasks": ["M0-02"]}], "branches": [{"in_review": ["M0-03"]}]}\n```\n')
            code, out, err = run(self, task("M0-01"), "--state", str(state), "next-id", "M0")
            self.assertEqual((code, out.strip()), (0, "M0-04"), err)
            code, out, err = run(self, task("M0-01") + task("M0-O4", assignee="owner"), "--state", str(state), "next-id", "M0-O")
            self.assertEqual((code, out.strip()), (0, "M0-O5"), err)
            for m in ("M1", "M1-O"):  # M1 has a row but no plan (milestones/M1.md): its planning PR numbers it (R2-02)
                code, _, err = run(self, task("M0-01") + task("M1-01", milestone="M1") + task("M1-FU", milestone="M1"), "--state", str(state), "next-id", m)
                self.assertEqual(code, 1, m)
                self.assertIn("M1 is not planned yet", err)
        code, _, err = run(self, task("M0-01"), "next-id", "M0")
        self.assertEqual(code, 1)
        self.assertIn("a new id needs --state", err)
        code, _, err = run(self, task("M0-01"), "next-id", "M0-O")
        self.assertEqual(code, 1)
        self.assertIn("a new id needs --state", err)
        code, _, err = run(self, task("M0-01"), "next-id")
        self.assertEqual(code, 1)
        self.assertIn("next-id needs one task id", err)
        code, _, err = run(self, task("M0-01"), "ready", "M0-01")
        self.assertEqual(code, 1)
        self.assertIn("only next-id takes a task id", err)


class ChainLengthTest(unittest.TestCase):
    """M1-259: the length of the longest path of not-done tasks that transitively depend on a task."""

    def chains(self, *parts):
        return tasks.chain_lengths(graph(*parts))

    def test_a_chain_of_three_dependants_counts_three(self):
        c = self.chains(task("M0-01"), task("M0-02", deps=["M0-01"]), task("M0-03", deps=["M0-02"]), task("M0-04", deps=["M0-03"]))
        self.assertEqual(c, {"M0-01": 3, "M0-02": 2, "M0-03": 1, "M0-04": 0})

    def test_a_diamond_counts_its_longest_path_not_its_task_count(self):
        c = self.chains(task("M0-01"), task("M0-02", deps=["M0-01"]), task("M0-03", deps=["M0-01"]), task("M0-04", deps=["M0-02", "M0-03"]))
        self.assertEqual(c["M0-01"], 2)  # 01 -> 02 -> 04, not 3 dependants

    def test_the_longer_branch_wins(self):
        c = self.chains(task("M0-01"), task("M0-02", deps=["M0-01"]), task("M0-03", deps=["M0-02"]), task("M0-04", deps=["M0-01"]))
        self.assertEqual(c["M0-01"], 2)

    def test_done_and_dropped_tasks_are_not_counted(self):
        c = self.chains(task("M0-01"), task("M0-02", status="dropped", deps=["M0-01"]), task("M0-04", deps=["M0-01"]))
        self.assertEqual(c["M0-01"], 1)
        c = self.chains(task("M0-01", status="done"), task("M0-02", status="done", deps=["M0-01"]))
        self.assertEqual(c["M0-01"], 0)

    def test_a_not_done_task_behind_a_dropped_one_is_not_reached_through_it(self):
        c = self.chains(task("M0-01"), task("M0-02", status="dropped", deps=["M0-01"]), task("M0-03", deps=["M0-02"]))
        self.assertEqual(c["M0-01"], 0)

    def test_a_parked_dependant_counts_as_not_done(self):
        c = self.chains(task("M0-01"), task("M0-02", status="parked", deps=["M0-01"]))
        self.assertEqual(c["M0-01"], 1)

    def test_no_dependants_is_zero(self):
        self.assertEqual(self.chains(task("M0-01"), task("M0-02")), {"M0-01": 0, "M0-02": 0})

    def test_a_milestone_dependency_counts_as_depending_on_each_task_of_it(self):
        c = self.chains(task("M0-01"), task("M1-01", milestone="M1", deps=["milestone:M0"]))
        self.assertEqual(c["M0-01"], 1)

    def test_a_cycle_is_an_error_naming_its_ids(self):
        g = graph(task("M0-01"), task("M0-02", deps=["M0-01"]), task("M0-03", deps=["M0-02"]))
        g.by_id["M0-01"].depends_on.append("M0-03")  # parse refuses a cycle; this is a graph built some other way
        with self.assertRaises(tasks.TaskFileError) as cm:
            tasks.chain_lengths(g)
        for tid in ("M0-01", "M0-02", "M0-03"):
            self.assertIn(tid, str(cm.exception))


class ReadyChainColumnTest(unittest.TestCase):
    def ready(self, text, *args):
        return CliTest().run_cli(text, *args, "ready")

    TEXT = task("M0-01") + task("M0-02", deps=["M0-01"]) + task("M0-03", deps=["M0-02"])

    def test_the_line_shows_chain_after_risk_and_keeps_the_id_first(self):
        code, out, _ = self.ready(self.TEXT)
        self.assertEqual(code, 0)
        line = [ln for ln in out.splitlines() if ln.startswith("M0-01")][0]
        self.assertRegex(line, r"^M0-01 +implementer +normal +chain=\d+ +t M0-01")
        self.assertEqual(line.split()[0], "M0-01")

    def test_the_burn_down_task_counts_as_the_last_link(self):
        _, out, _ = self.ready(self.TEXT)  # M0-FU depends on every other M0 task: 01 -> 02 -> 03 -> FU
        self.assertRegex(out.splitlines()[0], r"M0-01 +implementer +normal +chain=3 ")

    def test_json_gets_a_chain_key(self):
        _, out, _ = self.ready(self.TEXT, "--json")
        self.assertEqual({r["id"]: r["chain"] for r in json.loads(out)}, {"M0-01": 3})

    def test_the_ready_order_is_unchanged(self):
        text = task("M0-01") + task("M0-02") + task("M0-03", deps=["M0-02"])
        _, out, _ = self.ready(text)
        self.assertEqual([ln.split()[0] for ln in out.splitlines() if ln.startswith("M0-0")], ["M0-01", "M0-02"])

    def test_status_lines_have_no_chain(self):
        _, out, _ = CliTest().run_cli(self.TEXT, "status")
        self.assertNotIn("chain=", out)

    def test_a_cycle_is_an_error_not_a_hang(self):
        text = task("M0-01", deps=["M0-02"]) + task("M0-02", deps=["M0-01"])
        code, out, err = self.ready(text)  # tasks.py refuses the file while parsing, naming the ids
        self.assertNotEqual(code, 0)
        self.assertIn("M0-01", err)
        self.assertIn("M0-02", err)


# trace: M2-159
class NewRowPlacementTest(unittest.TestCase):
    """M2-159 (#527): validate compares with the base: a new top-level row goes into its slot, not above the slot lines."""

    BASE = HEADER + task("M0-01") + task("M0-FU") + slots()

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.tmp, self.repo = Path(tmp.name), Path(tmp.name, "origin")
        self.write("docs/tasks.toml", self.BASE)
        self.write("docs/milestones/M0.md", "M0 plan\n")
        self.write("docs/milestones/M1.md", "M1 plan\n")
        self.write("scripts/tasks.py", Path(tasks.__file__).read_text(encoding="utf-8"))
        self.git("init", "-q", "-b", "main")
        self.commit()
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def write(self, rel, text):
        path = self.repo / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def env(self, **extra):
        keep = {k: v for k, v in os.environ.items() if k not in ("CI", "GUARD_BASE", "GITHUB_BASE_REF") and not k.startswith("GIT_")}
        return {**keep, **extra}

    def git(self, *args):
        cmd = ["git", "-C", str(self.repo), "-c", "user.name=t", "-c", "user.email=t@example.invalid", *args]
        subprocess.run(cmd, check=True, capture_output=True, env=self.env())

    def commit(self):
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "x")

    def validate(self, repo=None, *args, **env):
        repo = repo or self.repo
        cmd = [sys.executable, "-I", str(repo / "scripts" / "tasks.py"), *(args or ["validate"])]
        res = subprocess.run(cmd, cwd=repo, capture_output=True, text=True, env=self.env(**env))
        self.assertNotIn("Traceback", res.stderr)
        return res.returncode, res.stderr

    def above(self, *rows):
        """The base file with rows added above the slot lines."""
        return self.BASE.replace("# slot 0\n", "".join(rows) + "# slot 0\n")

    def test_a_new_top_level_row_above_the_slot_lines_fails(self):
        for tid, who, slot in (("M0-02", "implementer", 2), ("M0-O13", "owner", 3)):
            self.write("docs/tasks.toml", self.above(task(tid, assignee=who)))
            code, err = self.validate()
            self.assertEqual(code, 1, tid)
            self.assertIn(f"{tid}: a new row goes below '# slot {slot}'", err)

    def test_rows_of_the_base_slot_rows_and_derived_rows_pass(self):
        self.assertEqual(self.validate(), (0, ""))
        derived = self.BASE.replace(task("M0-01"), task("M0-01") + task("M0-01.1"))  # directly below its parent
        self.write("docs/tasks.toml", add_row(derived, 2, task("M0-02")))
        self.assertEqual(self.validate(), (0, ""))

    def test_a_planning_change_that_edits_the_rows_milestone_doc_may_add_rows_above(self):
        self.write("docs/tasks.toml", self.above(task("M0-02")))
        self.write("docs/milestones/M1.md", "M1 replanned\n")  # not this row's milestone
        self.assertEqual(self.validate()[0], 1)
        self.write("docs/milestones/M0.md", "M0 replanned\n")
        self.assertEqual(self.validate(), (0, ""))
        (self.repo / "docs" / "milestones" / "M0.md").unlink()  # deleting the plan is not planning
        self.assertEqual(self.validate()[0], 1)

    def test_a_branch_behind_main_is_compared_with_its_merge_base(self):
        self.git("switch", "-q", "-c", "branch")
        self.git("switch", "-q", "main")
        self.write("docs/milestones/M0.md", "M0 changed on main\n")
        self.commit()
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.git("switch", "-q", "branch")
        self.write("docs/tasks.toml", self.above(task("M0-02")))
        self.assertEqual(self.validate()[0], 1)

    def test_a_missing_or_unreadable_base_is_a_message_not_a_pass(self):
        code, err = self.validate(GUARD_BASE="origin/nowhere")
        self.assertEqual(code, 1)
        self.assertIn("no base 'origin/nowhere'", err)
        self.write("docs/tasks.toml", "not toml [")
        self.commit()
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.write("docs/tasks.toml", self.BASE)
        code, err = self.validate()
        self.assertEqual(code, 1)
        self.assertIn("cannot check where new rows are", err)

    def test_only_validate_on_the_checkouts_own_file_checks_placement(self):  # merge_ready validates with --file
        self.git("switch", "-q", "-c", "branch")
        self.write("docs/tasks.toml", self.above(task("M0-02")))
        self.commit()
        self.assertEqual(self.validate()[0], 1)
        for args in (["--file", "docs/tasks.toml", "validate"], ["--ref", "HEAD", "validate"], ["ready"]):
            self.assertEqual(self.validate(None, *args), (0, ""), args)

    def test_a_depth_1_ci_checkout_fetches_the_base(self):
        self.git("switch", "-q", "-c", "branch")
        self.write("docs/tasks.toml", self.above(task("M0-02")))
        self.commit()
        clone = self.tmp / "clone"
        subprocess.run(["git", "clone", "-q", "--depth=1", "-b", "branch", self.repo.as_uri(), str(clone)], check=True, capture_output=True, env=self.env())
        advice = "no base 'origin/main' (`git fetch origin main:refs/remotes/origin/main`"  # works in a single-branch clone
        for env, want in (
            ({"GITHUB_BASE_REF": "main"}, advice),  # not in CI: no fetch
            ({"GUARD_BASE": "origin/nowhere", "CI": "true"}, "no base 'origin/nowhere'"),  # never swapped for main
            ({"GITHUB_BASE_REF": "main", "CI": "true"}, "M0-02: a new row goes below '# slot 2'"),
            ({"GITHUB_BASE_REF": "gone", "CI": "true"}, "no base 'origin/gone'"),
        ):  # the fetch fails
            code, err = self.validate(clone, **env)
            self.assertEqual(code, 1, env)
            self.assertIn(want, err)
        # A PR run checks out the merge commit: main editing the plan after it was built must not excuse the row (R1-01)
        self.git("switch", "-q", "-c", "pr-merge", "main")
        self.git("merge", "-q", "--no-ff", "branch")
        self.git("switch", "-q", "main")
        self.write("docs/milestones/M0.md", "M0 changed on main\n")
        self.commit()
        merged = self.tmp / "merged"
        subprocess.run(["git", "clone", "-q", "--depth=1", "-b", "pr-merge", self.repo.as_uri(), str(merged)], check=True, capture_output=True, env=self.env())
        code, err = self.validate(merged, CI="true", GITHUB_BASE_REF="main")
        self.assertEqual(code, 1)
        self.assertIn("M0-02: a new row goes below '# slot 2'", err)


def done_row(tid, **kw):
    return task(tid, status="done", **kw)


class TwoPlaces(unittest.TestCase):
    """A task file with its tasks-done/ folder beside it, in a temporary directory."""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)
        self.file = self.dir / "tasks.toml"

    def write(self, live, fu=True, **done):
        """docs/tasks.toml (HEADER and the M0 burn-down added) and one tasks-done file per milestone given."""
        self.file.write_text(HEADER + live + (task("M0-FU") if fu else ""), encoding="utf-8")
        for name, text in done.items():
            (self.dir / "tasks-done").mkdir(exist_ok=True)
            (self.dir / "tasks-done" / f"{name}.toml").write_text(text, encoding="utf-8")

    def run_cli(self, *args):
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = tasks.main(["--file", str(self.file), *args])
        return code, out.getvalue(), err.getvalue()


class DoneFilesTest(TwoPlaces):
    """M2-303.1.1: the rows in tasks-done/<milestone>.toml are read together with the task file."""

    def states(self):
        code, out, err = self.run_cli("--json", "status")
        self.assertEqual(code, 0, err)
        return {r["id"]: r["state"] for r in json.loads(out)}

    def test_a_row_finds_its_dependencies_among_the_moved_rows(self):
        # trace: M2-303.1.1
        self.write(task("M0-02", deps=["M0-01"]), M0=done_row("M0-01"))
        self.assertEqual(self.run_cli("validate"), (0, "ok: 3 tasks in 2 milestones\n", ""))
        self.assertEqual(self.states(), {"M0-01": "done", "M0-02": "ready", "M0-FU": "blocked"})
        (self.dir / "tasks-done" / "M0.toml").unlink()
        code, _, err = self.run_cli("validate")
        self.assertEqual(code, 1)
        self.assertIn("unknown task 'M0-01'", err)

    def test_a_milestone_dependency_counts_the_moved_rows(self):
        # trace: M2-303.1.1
        later = task("M1-01", milestone="M1", deps=["milestone:M0"]) + task("M1-FU", milestone="M1")
        self.write(later, fu=False, M0=done_row("M0-01") + done_row("M0-FU"))
        self.assertEqual(self.states()["M1-01"], "ready")
        self.write(later + task("M0-02") + task("M0-FU"), fu=False, M0=done_row("M0-01"))
        self.assertEqual(self.states()["M1-01"], "blocked")

    def test_a_row_in_two_places_is_an_error_that_names_both(self):
        # trace: M2-303.1.1
        self.write(done_row("M0-01"), M0=done_row("M0-01"))
        code, _, err = self.run_cli("validate")
        self.assertEqual(code, 1)
        self.assertIn("duplicate id (in docs/tasks-done/M0.toml and docs/tasks.toml)", err)
        self.write("", M0=done_row("M0-01"), M1=done_row("M0-01"))
        self.assertIn("duplicate id (in docs/tasks-done/M0.toml and docs/tasks-done/M1.toml)", self.run_cli("validate")[2])

    def test_only_done_and_dropped_rows_may_be_among_the_moved_ones(self):
        # trace: M2-303.1.1
        for status, ok in (("done", True), ("dropped", True), ("todo", False), ("parked", False)):
            with self.subTest(status):
                self.write("", M0=task("M0-01", status=status))
                code, _, err = self.run_cli("validate")
                self.assertEqual(code, 0 if ok else 1, err)
                if not ok:
                    self.assertIn("docs/tasks-done/M0.toml: M0-01: only done or dropped rows", err)

    def test_a_moved_file_holds_rows_and_nothing_else(self):
        # trace: M2-303.1.1
        for what, text in (
            ("a top-level key", 'milestones = ["M0"]\n' + done_row("M0-01")),
            ("a milestone table", done_row("M0-01") + milestone_tables("M0")),
            ("task is no list", "task = 3\n"),
            ("broken TOML", "[[task]\n"),
        ):
            with self.subTest(what):
                self.write("", M0=text)
                code, _, err = self.run_cli("validate")
                self.assertEqual(code, 1)
                self.assertIn("docs/tasks-done/M0.toml", err)

    def test_anything_else_in_the_folder_is_an_error_not_skipped(self):
        # trace: M2-303.1.1
        # A row the reading passed over would give its id away again.
        for name in ("M0.TOML", "M0.toml.bak", "sub/M0.toml"):
            with self.subTest(name):
                self.write(task("M0-01"), M0=done_row("M0-02"))
                other = self.dir / "tasks-done" / name
                other.parent.mkdir(exist_ok=True)
                other.write_text(done_row("M0-05"), encoding="utf-8")
                code, _, err = self.run_cli("validate")
                self.assertEqual(code, 1)
                self.assertIn(f"docs/tasks-done/{name.partition('/')[0]}: only <milestone>.toml files belong in docs/tasks-done", err)
                shutil.rmtree(self.dir / "tasks-done")

    def test_a_moved_row_is_in_the_file_of_its_milestone(self):
        # trace: M2-303.1.1
        self.write("", M1=done_row("M0-01"))
        code, _, err = self.run_cli("validate")
        self.assertEqual(code, 1)
        self.assertIn("docs/tasks-done/M1.toml: M0-01: a row of M0 belongs in docs/tasks-done/M0.toml", err)

    def test_next_id_never_reuses_the_id_of_a_moved_row(self):
        # trace: M2-303.1.1
        (self.dir / "milestones").mkdir()
        (self.dir / "milestones" / "M0.md").write_text("M0 plan\n", encoding="utf-8")
        state = self.dir / "state.md"
        state.write_text('```json\n{"schema": 1, "sessions": [], "branches": []}\n```\n', encoding="utf-8")
        owner = task("M0-O7", status="done", assignee="owner")
        self.write(task("M0-01"), M0=done_row("M0-01.1") + done_row("M0-05") + owner)
        self.assertEqual(self.run_cli("next-id", "M0-01")[:2], (0, "M0-01.2\n"))
        self.assertEqual(self.run_cli("--state", str(state), "next-id", "M0")[:2], (0, "M0-06\n"))
        self.assertEqual(self.run_cli("--state", str(state), "next-id", "M0-O")[:2], (0, "M0-O8\n"))

    def test_a_new_derived_row_of_a_moved_parent_goes_into_its_slot(self):
        # trace: M2-303.1.1
        live = slots({1: [task("M0-01.1"), task("M0-01.1.1")]})
        self.write(task("M0-FU") + live, fu=False, M0=done_row("M0-01"))
        self.assertEqual(self.run_cli("validate")[0], 0, self.run_cli("validate")[2])
        (self.dir / "tasks-done" / "M0.toml").unlink()
        self.assertIn("derived from M0-01, which has no row", self.run_cli("validate")[2])

    def test_a_derived_row_of_a_live_parent_still_goes_directly_below_it(self):
        # trace: M2-303.1.1
        self.write(task("M0-01") + task("M0-02") + task("M0-01.1"), M0=done_row("M0-03"))
        self.assertIn("M0-01.1: a derived row goes directly below M0-01", self.run_cli("validate")[2])

    def test_a_moved_row_is_not_what_a_derived_row_stands_below(self):
        # trace: M2-303.1.1
        self.write(task("M0-01.2") + task("M0-01"), M0=done_row("M0-01.1"))
        code, _, err = self.run_cli("validate")
        self.assertEqual(code, 1)
        self.assertIn("M0-01.2: a derived row goes directly below M0-01", err)

    def test_a_derived_row_of_a_moved_parent_is_not_above_the_slot_lines(self):
        # trace: M2-303.1.1
        self.write(task("M0-02") + task("M0-01.1") + task("M0-FU") + slots(), fu=False, M0=done_row("M0-01"))
        code, _, err = self.run_cli("validate")
        self.assertEqual(code, 1)
        self.assertIn("M0-01.1: derived from M0-01, which is in docs/tasks-done/M0.toml: it goes below '# slot 1'", err)

    def test_stdin_is_one_file_alone(self):
        # trace: M2-303.1.1
        self.write(task("M0-02", deps=["M0-01"]), M0=done_row("M0-01"))
        res = subprocess.run(
            [sys.executable, "-I", tasks.__file__, "--file", "-", "validate"],
            input=self.file.read_text(encoding="utf-8"),
            cwd=self.dir,
            capture_output=True,
            text=True,
        )
        self.assertEqual(res.returncode, 1)
        self.assertIn("unknown task 'M0-01'", res.stderr)


class DoneFilesSizeTest(TwoPlaces):
    """M2-303.1.1: each file is warned about on its own when it is near the size guard, with the notes that are in it."""

    def pad(self, size, text):
        """`text` with a comment in front that makes it exactly `size` bytes."""
        padded = f"# {'x' * (size - len(text.encode()) - len('# ') - 1)}\n{text}"
        self.assertEqual(len(padded.encode()), size)
        return padded

    def warnings(self):
        code, _, err = self.run_cli("validate")
        self.assertEqual(code, 0, err)
        return err.splitlines()

    def test_a_moved_file_over_the_warning_size_is_warned_about_by_name(self):
        # trace: M2-303.1.1
        rows = done_row("M0-01", notes="n" * 30)
        self.write(done_row("M0-02", notes="n" * 90), M0=self.pad(tasks.WARN_BYTES + 1, rows))
        lines = self.warnings()
        self.assertEqual(len(lines), 2, lines)
        self.assertIn(f"warning: docs/tasks-done/M0.toml is {tasks.WARN_BYTES + 1} bytes", lines[0])
        self.assertEqual(lines[1], "warning: longest notes of done rows in docs/tasks-done/M0.toml: M0-01 (30 bytes)")
        self.write(done_row("M0-02"), M0=self.pad(tasks.WARN_BYTES, rows))
        self.assertEqual(self.warnings(), [])

    def test_the_task_file_warning_names_only_the_notes_in_the_task_file(self):
        # trace: M2-303.1.1
        self.write(done_row("M0-02", notes="n" * 20), M0=done_row("M0-01", notes="n" * 900))
        live = self.file.read_text(encoding="utf-8")
        self.file.write_text(self.pad(tasks.WARN_BYTES + 1, live), encoding="utf-8")
        lines = self.warnings()
        self.assertEqual(len(lines), 2, lines)
        self.assertIn("warning: docs/tasks.toml is ", lines[0])
        self.assertEqual(lines[1], "warning: longest notes of done rows: M0-02 (20 bytes)")


class DoneFilesInGitTest(unittest.TestCase):
    """M2-303.1.1: --ref reads the moved rows of that ref, and the placement check knows the base's moved rows."""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.repo = Path(tmp.name)
        self.write("docs/tasks.toml", HEADER + task("M0-02", deps=["M0-01"]) + task("M0-FU") + slots())
        self.write("docs/tasks-done/M0.toml", done_row("M0-01"))
        self.write("docs/milestones/M0.md", "M0 plan\n")
        self.write("scripts/tasks.py", Path(tasks.__file__).read_text(encoding="utf-8"))
        self.git("init", "-q", "-b", "main")
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "x")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def write(self, rel, text):
        path = self.repo / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def env(self):
        return {k: v for k, v in os.environ.items() if k not in ("CI", "GUARD_BASE", "GITHUB_BASE_REF") and not k.startswith("GIT_")}

    def git(self, *args):
        cmd = ["git", "-C", str(self.repo), "-c", "user.name=t", "-c", "user.email=t@example.invalid", *args]
        subprocess.run(cmd, check=True, capture_output=True, env=self.env())

    def run_tasks(self, *args, cwd=""):
        cmd = [sys.executable, "-I", str(self.repo / "scripts" / "tasks.py"), *args]
        res = subprocess.run(cmd, cwd=self.repo / cwd, capture_output=True, text=True, env=self.env())
        self.assertNotIn("Traceback", res.stderr)
        return res.returncode, res.stdout, res.stderr

    def test_ref_reads_the_moved_rows_of_that_ref_from_any_directory(self):
        # trace: M2-303.1.1
        (self.repo / "docs" / "tasks-done" / "M0.toml").unlink()  # the working tree is not what --ref reads
        self.assertEqual(self.run_tasks("validate")[0], 1)
        for cwd in ("", "docs"):
            with self.subTest(cwd=cwd):
                self.assertEqual(self.run_tasks("--ref", "HEAD", "validate", cwd=cwd), (0, "ok: 3 tasks in 2 milestones\n", ""))

    def test_ref_refuses_anything_else_in_the_folder(self):
        # trace: M2-303.1.1
        # The last case is a folder with the name of a milestone file.
        for added, named in (("README.md", "README.md"), ("sub/M1.toml", "sub"), ("M1.toml/notes", "M1.toml")):
            with self.subTest(added):
                self.write(f"docs/tasks-done/{added}", "# only a comment\n")
                self.git("add", "-A")
                self.git("commit", "-q", "-m", added)
                code, _, err = self.run_tasks("--ref", "HEAD", "validate")
                self.assertEqual(code, 1)
                self.assertEqual(err, f"error: docs/tasks-done/{named}: only <milestone>.toml files belong in docs/tasks-done\n")
                self.git("reset", "-q", "--hard", "HEAD~1")  # the temporary repository of setUp

    def test_a_row_moved_back_is_not_a_new_row_but_a_new_one_still_needs_its_slot(self):
        # trace: M2-303.1.1
        (self.repo / "docs" / "tasks-done" / "M0.toml").unlink()
        rows = done_row("M0-01") + task("M0-02", deps=["M0-01"]) + task("M0-FU")
        self.write("docs/tasks.toml", HEADER + rows + slots())
        self.assertEqual(self.run_tasks("validate")[0], 0, self.run_tasks("validate")[2])
        self.write("docs/tasks.toml", HEADER + rows + task("M0-03") + slots())
        code, _, err = self.run_tasks("validate")
        self.assertEqual(code, 1)
        self.assertIn("M0-03: a new row goes below '# slot 3'", err)


class ArchiveTest(TwoPlaces):
    """M2-303.1.1.1: `archive` moves whole families of finished rows into tasks-done/<milestone>.toml and changes no row."""

    def rows(self):
        """id -> row, over the task file and every moved file."""
        found = {}
        for path in (self.file, *sorted((self.dir / "tasks-done").glob("*.toml"))):
            for row in tomllib.loads(path.read_text(encoding="utf-8")).get("task", []):
                self.assertNotIn(row["id"], found)
                found[row["id"]] = row
        return found

    def files(self):
        return {str(p.relative_to(self.dir)): p.read_text(encoding="utf-8") for p in sorted(self.dir.rglob("*.toml"))}

    def ids(self, rel):
        return [row["id"] for row in tomllib.loads(self.files()[rel]).get("task", [])]

    def mixed(self):
        multiline = 'notes = """first\n\n# not a comment\nlast"""\n'
        live = (
            "# ---- the first section\n"
            + done_row("M0-01")
            + multiline
            + "\n"
            + done_row("M0-01.1")
            + "\n"
            + task("M0-02", deps=["M0-01"])
            + "\n# ---- the second section\n"
            + done_row("M0-03")
            + "\n"
            + task("M0-03.1")
            + "\n"
            + task("M1-01", milestone="M1", status="dropped")
            + "\n"
            + task("M0-FU")
            + task("M1-FU", milestone="M1")
            + slots({4: [done_row("M0-14") + "\n"]})
        )
        self.write(live, fu=False)

    def test_it_moves_whole_finished_families_and_keeps_every_row_as_it_was(self):
        # trace: M2-303.1.1.1
        self.mixed()
        before, ready = self.rows(), self.run_cli("ready")[1]
        code, out, err = self.run_cli("archive")
        self.assertEqual((code, err), (0, ""))
        self.assertIn("moved 4 rows", out)
        self.assertEqual(self.ids("tasks.toml"), ["M0-02", "M0-03", "M0-03.1", "M0-FU", "M1-FU"])  # M0-03.1 is open: its family stays
        self.assertEqual(self.ids("tasks-done/M0.toml"), ["M0-01", "M0-01.1", "M0-14"])
        self.assertEqual(self.ids("tasks-done/M1.toml"), ["M1-01"])
        self.assertEqual(self.rows(), before)
        live = self.files()["tasks.toml"]
        self.assertNotIn("\n\n\n", live)  # the blank lines behind a moved row go with it
        for kept in ("# ---- the first section", "# ---- the second section", *(f"# slot {n}" for n in range(10))):
            self.assertIn(kept, live)
        self.assertEqual(self.run_cli("validate")[0], 0, self.run_cli("validate")[2])
        self.assertEqual(self.run_cli("ready")[1], ready)

    def test_a_second_run_moves_nothing_and_a_later_one_appends(self):
        # trace: M2-303.1.1.1
        self.mixed()
        self.run_cli("archive")
        first = self.files()
        code, out, _ = self.run_cli("archive")
        self.assertEqual(code, 0)
        self.assertIn("moved 0 rows", out)
        self.assertEqual(self.files(), first)
        self.file.write_text(
            first["tasks.toml"].replace(
                'id = "M0-03.1"\ntitle = "t M0-03.1"\nmilestone = "M0"\nstatus = "todo"',
                'id = "M0-03.1"\ntitle = "t M0-03.1"\nmilestone = "M0"\nstatus = "done"',
            ),
            encoding="utf-8",
        )
        before = self.rows()
        self.assertIn("moved 2 rows", self.run_cli("archive")[1])
        self.assertEqual(self.ids("tasks-done/M0.toml"), ["M0-01", "M0-01.1", "M0-14", "M0-03", "M0-03.1"])
        self.assertEqual(self.rows(), before)

    def test_max_lines_holds_the_change_and_moves_the_most_bytes_per_line_first(self):
        # trace: M2-303.1.1.1
        sizes = {"M0-01": 10, "M0-02": 900, "M0-03": 20, "M0-04": 500, "M0-05": 700}
        self.write("".join(done_row(tid, notes="n" * n) + "\n" for tid, n in sizes.items()))
        git = ["git", "-C", str(self.dir), "-c", "user.name=t", "-c", "user.email=t@example.invalid"]
        env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        for cmd in (["init", "-q"], ["add", "-A"], ["commit", "-q", "-m", "x"]):
            subprocess.run(git + cmd, check=True, capture_output=True, env=env)
        code, out, err = self.run_cli("--max-lines", "60", "archive")
        self.assertEqual(code, 0, err)
        self.assertEqual(sorted(self.ids("tasks-done/M0.toml")), ["M0-02", "M0-05"])
        subprocess.run([*git, "add", "-A"], check=True, capture_output=True, env=env)
        numstat = subprocess.run([*git, "diff", "--cached", "--numstat"], check=True, capture_output=True, text=True, env=env).stdout
        counted = sum(int(a) + int(d) for a, d, _ in (line.split("\t") for line in numstat.splitlines()))
        self.assertLessEqual(counted, 60)
        self.assertIn(f"{counted} counted lines", out)

    def test_the_row_with_more_bytes_per_line_goes_before_the_longer_row_with_more_bytes(self):
        # trace: M2-303.1.1.1
        # M0-02 frees more bytes in all, but over many short lines; the limit has room for one of the two.
        many_lines = 'notes = """\n' + ("n" * 20 + "\n") * 30 + '"""\n'
        self.write(done_row("M0-01", notes="n" * 500) + "\n" + done_row("M0-02") + many_lines + "\n")
        code, _, err = self.run_cli("--max-lines", "85", "archive")
        self.assertEqual(code, 0, err)
        self.assertEqual(self.ids("tasks-done/M0.toml"), ["M0-01"])

    def test_a_family_that_does_not_fit_is_passed_over_for_a_smaller_one(self):
        # trace: M2-303.1.1.1
        # M0-01's family frees more bytes per line, but has four rows.
        big = "".join(done_row(tid, notes="n" * 900) + "\n" for tid in ("M0-01", "M0-01.1", "M0-01.2", "M0-01.3"))
        self.write(big + done_row("M0-02") + "\n")
        code, _, err = self.run_cli("--max-lines", "30", "archive")
        self.assertEqual(code, 0, err)
        self.assertEqual(self.ids("tasks-done/M0.toml"), ["M0-02"])

    def test_a_task_file_without_a_final_newline_gives_a_moved_file_with_one(self):
        # trace: M2-303.1.1.1
        self.file.write_text(HEADER + task("M0-FU") + "\n" + done_row("M0-01").rstrip("\n"), encoding="utf-8")
        before = self.rows()
        code, _, err = self.run_cli("archive")
        self.assertEqual(code, 0, err)
        self.assertTrue(self.files()["tasks-done/M0.toml"].endswith("\n"))
        self.assertEqual(self.rows(), before)

    def test_a_limit_too_small_for_any_family_writes_nothing(self):
        # trace: M2-303.1.1.1
        self.mixed()
        first = self.files()
        code, out, _ = self.run_cli("--max-lines", "5", "archive")
        self.assertEqual(code, 0)
        self.assertIn("moved 0 rows", out)
        self.assertEqual(self.files(), first)
        self.assertFalse((self.dir / "tasks-done").exists())

    def test_wrong_use_is_an_error_that_writes_nothing(self):
        # trace: M2-303.1.1.1
        self.mixed()
        first = self.files()
        for args, want in (
            (("--max-lines", "0", "archive"), "--max-lines must be a positive number"),
            (("--max-lines", "-3", "archive"), "--max-lines must be a positive number"),
            (("--max-lines", "9", "validate"), "only archive takes --max-lines"),
        ):
            with self.subTest(args=args):
                code, _, err = self.run_cli(*args)
                self.assertEqual(code, 1)
                self.assertIn(want, err)
        for args in (["--ref", "HEAD", "archive"], ["--file", "-", "archive"]):
            with self.subTest(args=args), redirect_stderr(io.StringIO()) as err:
                self.assertEqual(tasks.main(args), 1)
            self.assertIn("archive writes files", err.getvalue())
        self.assertEqual(self.files(), first)

    def test_an_invalid_file_is_left_alone(self):
        # trace: M2-303.1.1.1
        self.write(done_row("M0-01") + task("M0-02", deps=["nope"]))
        first = self.files()
        code, _, err = self.run_cli("archive")
        self.assertEqual(code, 1)
        self.assertIn("unknown task 'nope'", err)
        self.assertEqual(self.files(), first)

    def test_a_move_that_would_not_read_back_the_same_writes_nothing(self):
        # trace: M2-303.1.1.1
        # A table between two rows is valid above the slot lines; moved along with the row above it, it would leave the task file.
        self.file.write_text('milestones = ["M0"]\n\n' + done_row("M0-01") + milestone_tables("M0") + task("M0-FU"), encoding="utf-8")
        self.assertEqual(self.run_cli("validate")[0], 0, self.run_cli("validate")[2])
        first = self.files()
        code, _, err = self.run_cli("archive")
        self.assertEqual(code, 1)
        self.assertIn("nothing written", err)
        self.assertEqual(self.files(), first)

    def test_a_plan_that_changes_a_row_writes_nothing(self):
        # trace: M2-303.1.1.1
        # A plan that parses and validates but has another row than the file had: only the comparison of the rows stops it.
        self.mixed()
        first = self.files()
        plan = tasks.plan_archive

        def altered(*args):
            live, changed, count, counted = plan(*args)
            return live, {name: body.replace('title = "t M0-01"', 'title = "other"') for name, body in changed.items()}, count, counted

        with mock.patch.object(tasks, "plan_archive", altered):
            code, _, err = self.run_cli("archive")
        self.assertEqual(code, 1)
        self.assertIn("nothing written", err)
        self.assertEqual(self.files(), first)

    def test_a_stop_between_the_two_writes_loses_no_row(self):
        # trace: M2-303.1.1.1
        self.write(done_row("M0-01") + "\n")
        before = set(self.rows())
        write, writes = Path.write_text, []

        def stop_at_the_second(path, *args, **kwargs):
            writes.append(path.name)
            if len(writes) == 2:
                raise OSError("stopped")
            return write(path, *args, **kwargs)

        with mock.patch.object(Path, "write_text", stop_at_the_second), self.assertRaises(OSError):
            self.run_cli("archive")
        found = {row["id"] for text in self.files().values() for row in tomllib.loads(text).get("task", [])}
        self.assertEqual(found, before)
        self.assertEqual(self.run_cli("validate")[0], 1)  # the row is in two places until one copy goes

    def test_a_limit_equal_to_the_count_of_the_move_still_moves_it(self):
        # trace: M2-303.1.1.1
        self.write(done_row("M0-01") + "\n")
        first = self.file.read_text(encoding="utf-8")
        out = self.run_cli("archive")[1]
        count = out.rsplit("(", 1)[1].split()[0]
        self.file.write_text(first, encoding="utf-8")
        shutil.rmtree(self.dir / "tasks-done")
        self.assertEqual(self.run_cli("--max-lines", count, "archive")[1], out)

    def test_the_repository_file_moves_without_changing_a_row(self):
        # trace: M2-303.1.1.1
        root = Path(__file__).resolve().parent.parent
        self.file.write_text((root / tasks.DEFAULT_FILE).read_text(encoding="utf-8"), encoding="utf-8")
        (self.dir / "tasks-done").mkdir()
        for path in (root / tasks.DONE_DIR).glob("*.toml"):
            (self.dir / "tasks-done" / path.name).write_text(path.read_text(encoding="utf-8"), encoding="utf-8")
        before = self.rows()
        code, _, err = self.run_cli("archive")
        self.assertEqual(code, 0, err)
        self.assertEqual(self.rows(), before)
        self.assertEqual(self.run_cli("validate")[0], 0)


if __name__ == "__main__":
    unittest.main()
