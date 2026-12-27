"""Tests for the orchestrator's session sweep (M1-207). Run: python3 -I scripts/test_session_sweep.py

Pins that agents/prompts/session-sweep.md exists with both modes and the one-line format, that roles.yaml gives the role a cheap
model, that the card and ORCHESTRATION name the sweep where the orchestrator would otherwise read get_session itself, and that
the worker prompts and spawn texts say a routine result sends no message (owner decision 7457791636 item 1) as a line of its own.
"""

import re
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import trace_check  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
SWEEP = "agents/prompts/session-sweep.md"
ROUTINE = "A routine result (status done, needs_owner none) sends no message: post the WORKER-RESULT on the PR and stop."


def read(path: str) -> str:
    return trace_check.task_text(ROOT) if path == "docs/tasks.toml" else (ROOT / path).read_text(encoding="utf-8")


def section(text: str, start: str, end: str) -> str:
    """The text from the heading line that starts with `start` up to the next heading that starts with `end`."""
    head, found, rest = text.partition(start)
    if not found:
        raise AssertionError(f"no section {start!r}")
    return start + re.split(rf"^{re.escape(end)}", rest, maxsplit=1, flags=re.M)[0]


def own_line(text: str, line: str) -> bool:
    return line in [one.strip() for one in text.splitlines()]


def card_step(n: int) -> str:
    card = read("agents/prompts/orchestrator-card.md")
    found = re.search(rf"^{n}\. .*?(?=^\d+\. |^## )", card, re.S | re.M)
    assert found is not None, f"no card step {n}"
    return found.group(0)


class OwnLineTests(unittest.TestCase):
    def test_a_line_of_its_own_is_found(self) -> None:
        self.assertTrue(own_line("a\n" + ROUTINE + "\nb\n", ROUTINE))

    def test_the_line_run_into_a_paragraph_is_not_found(self) -> None:
        self.assertFalse(own_line("Finish now. " + ROUTINE + " Then more.\n", ROUTINE))
        self.assertFalse(own_line("Finish now.\n", ROUTINE))


class PromptTests(unittest.TestCase):
    def test_the_prompt_has_both_modes_and_the_compact_line(self) -> None:
        text = read(SWEEP)
        for part in (
            "Mode: sweep",
            "Mode: archive",
            "get_session",
            "list_sessions",
            "archive_session",
            "ONE line per session",
            "never the raw",
            "id | role | status | bucket | context % | cost_usd | last action | needs_action",
            "at most 15 words",
            "scripts/agent_metrics.py session-row",
            "one comment on the metrics issue",
        ):
            with self.subTest(part=part):
                self.assertIn(part, text)

    def test_archive_mode_asks_for_one_round_only_for_the_primary_reviewer(self) -> None:
        archive = " ".join(section(read(SWEEP), "## Mode: archive", "## ").split())
        self.assertRegex(archive, r"(?i)`round`.{0,200}primary reviewer.{0,60}recheck-reviewer.{0,80}(only|never).{0,40}second reviewer")
        self.assertRegex(archive, r"(?i)once every findings comment of that round is posted")

    def test_archive_mode_posts_the_rows_before_it_archives(self) -> None:
        archive = section(read(SWEEP), "## Mode: archive", "## ")
        self.assertLess(archive.index("session-row"), archive.index("one comment"))
        self.assertLess(archive.index("one comment"), archive.index("archive_session"))
        self.assertRegex(archive, r"(?i)archive only the ids")
        self.assertRegex(archive, r"(?i)no row, no archive")

    def test_262_archive_mode_is_two_script_runs_around_the_mcp_calls(self) -> None:
        archive = " ".join(section(read(SWEEP), "## Mode: archive", "## ").split())
        plan, post, arch = (archive.index(x) for x in ("session_sweep.py plan", "session_sweep.py post", "`archive_session`"))
        self.assertLess(plan, archive.index("get_session"))
        self.assertLess(archive.index("get_session"), post)
        self.assertLess(post, arch)
        self.assertRegex(archive, r"(?i)never type, edit or retype a row, flag or number")
        self.assertNotRegex(archive, r"session-row <file>|--pr N --batch B|check-archive")  # the script builds flags and comment
        self.assertEqual(archive.count("gh api"), 1)  # the one read of the state body; every row, flag and the comment are the script's
        self.assertRegex(archive, r"(?i)one `archive <id>` line per session")
        self.assertRegex(archive, r"(?i)exactly the ids it printed")

    def test_the_prompt_does_not_widen_what_the_sweep_may_do(self) -> None:
        text = read(SWEEP)
        for stale in ("send_message", "merge", "interrupt_session"):
            with self.subTest(stale=stale):
                self.assertRegex(text, rf"(?i)never[^.\n]*{stale}")


class ReviewRound1Tests(unittest.TestCase):
    """Fix round of PR #673 (R1-01 to R1-09)."""

    def test_r1_01_ci_runs_the_test_file_too(self) -> None:
        self.assertIn("python3 -I scripts/test_session_sweep.py", read(".github/workflows/ci.yml"))
        self.assertIn("python3 -I scripts/test_session_sweep.py", read("scripts/verify.sh"))

    def test_r1_02_fallback_is_a_change_of_family_not_an_alias(self) -> None:
        text = " ".join(read(SWEEP).split())
        self.assertRegex(text, r"`fallback` only when the model family of `last_served_model` differs from `configured_model`")
        self.assertRegex(text, r"an alias such as `opus`, `sonnet` or `haiku` that is served by its own family is no fallback")

    def test_r1_03_the_all_live_sweep_reads_each_session_with_get_session(self) -> None:
        sweep = " ".join(section(read(SWEEP), "## Mode: sweep", "## Mode: archive").split())
        self.assertRegex(sweep, r"call `get_session` on each id that `ids` printed")
        self.assertRegex(sweep, r"`list_sessions` rows (?:hold|have) no context or cost")

    def test_m2_82_the_subagent_only_makes_the_calls_and_the_script_formats(self) -> None:
        sweep = " ".join(section(read(SWEEP), "## Mode: sweep", "## Mode: archive").split())
        for part in (
            "python3 -I scripts/session_sweep.py ids",
            "python3 -I scripts/session_sweep.py lines",
            "only make the calls",
            "print its output unchanged",
            "mktemp -d",
            "<dir>/page-<n>.json",
            "<dir>/<id>.json",
            "external_metadata.context_usage.used_tokens / max_tokens",
        ):
            with self.subTest(part=part):
                self.assertIn(part, sweep)
        self.assertNotIn("/tmp/sweep-page", sweep)  # R1-02: a fresh directory per sweep, never fixed names a later sweep would glob
        self.assertNotIn("build the line from that reply", sweep)
        self.assertNotIn("keep the rows tagged", sweep)  # the filter is the script's, the subagent never decides which ids to fetch
        self.assertTrue((ROOT / "scripts/session_sweep.py").is_file())

    def test_r1_04_the_model_note_of_session_row_reaches_the_orchestrator(self) -> None:
        archive = " ".join(section(read(SWEEP), "## Mode: archive", "## ").split())
        self.assertRegex(archive, r"`id \| model note: \.\.\.` lines.{0,700}§6\.3 incident row")
        doc = read("docs/ORCHESTRATION.md")
        for start, end in (("### 6.1 ", "### 6.2"), ("### 7.4 ", "### 7.5")):
            with self.subTest(section=start):
                self.assertRegex(" ".join(section(doc, start, end).split()), r"model note.{0,200}incident row")

    def test_2622_plan_state_replaces_the_interim_json_spec(self) -> None:
        for path, start, end in (
            ("agents/prompts/session-sweep.md", "## Mode: archive", "## "),
            ("docs/ORCHESTRATION.md", "### 6.1 ", "### 6.2"),
            ("docs/ORCHESTRATION.md", "### 7.4 ", "### 7.5"),
        ):
            with self.subTest(path=path, start=start):
                text = " ".join(section(read(path), start, end).split())
                self.assertNotRegex(text, r"(?i)interim input|one JSON spec")
                self.assertRegex(text, r"`expects` to text that starts with `archive`")
                self.assertRegex(text, r"plan --state")
        tasks = read("docs/tasks.toml")

        def row(tid: str) -> str:
            return tasks.partition(f'id = "{tid}"')[2].partition("[[task]]")[0]

        self.assertRegex(row("M1-262"), r'status = "done"\n[\s\S]*depends_on = \["M1-261", "M1-262\.1", "M1-262\.2"\]')
        self.assertRegex(row("M1-262.1"), r'depends_on = \["M1-264"\]')
        self.assertRegex(row("M1-262.2"), r'status = "done"\n[\s\S]*depends_on = \["M1-261"\][\s\S]*7861872451[\s\S]*plan --state BODY')

    def test_r1_05_no_text_still_has_the_orchestrator_read_workers_itself(self) -> None:
        self.assertIn(SWEEP, read("agents/prompts/orchestrator.md"))
        doc = read("docs/ORCHESTRATION.md")
        self.assertIn(SWEEP, section(doc, "### 5.1 ", "### 5.2"))
        check = re.search(r"^\* \*\*Post-spawn check\*\*.*?(?=^\* )", doc, re.S | re.M)
        assert check is not None, "no post-spawn check"
        self.assertIn(SWEEP, check.group(0))

    def test_r1_06_the_saved_reply_has_an_absolute_path_and_is_copied_unchanged(self) -> None:
        text = read(SWEEP)
        self.assertIn("<dir>/<id>.json", section(text, "## Mode: archive", "## "))
        self.assertNotIn("/tmp/sweep-<id>.json", text)  # M1-262: the archive saves go to the fresh mktemp directory too
        self.assertNotIn("$TMPDIR", text)
        self.assertIn("never edit or round a number", text)

    def test_906_a_wrapped_reply_is_saved_unchanged_and_the_script_unwraps_it(self) -> None:
        text = " ".join(read(SWEEP).split())
        self.assertIn("<other-session nonce=", text)
        self.assertRegex(text, r"still saved unchanged.{0,80}because `session_sweep.py` and `agent_metrics.py session-row` unwrap")
        self.assertIn("never strip", text)

    def test_261_the_list_note_is_saved_and_the_post_refuses_a_missing_block_before_it_posts(self) -> None:
        text = " ".join(read(SWEEP).split())
        self.assertIn("`More rows exist...`", text)
        post = text.partition("session_sweep.py post")[2].partition("archive_session")[0]
        self.assertRegex(post, r"checks? that no block is missing")
        self.assertRegex(post, r"exits 1, post nothing, archive nothing")

    def test_268_the_post_step_flags_a_re_archive_without_editing_old_comments(self) -> None:
        text = " ".join(read(SWEEP).split())
        post = text.partition("session_sweep.py post")[2].partition("archive_session")[0]
        self.assertIn("re-archive: <id> supersedes <comment id>", post)
        self.assertIn("re-archive: <id> identical to <comment id>", post)
        self.assertRegex(post, r"lower cost or token count.{0,80}exits 1|exits 1.{0,200}lower cost or token count")
        self.assertIn("never edit an old comment", post)

    def test_r1_07_the_bucket_prefix_to_strip_is_the_real_one(self) -> None:
        self.assertIn("`SESSION_STATUS_BUCKET_`", read(SWEEP))

    def test_r1_08_the_row_states_the_real_size(self) -> None:
        self.assertIn("changed lines", read("docs/tasks.toml").partition('id = "M1-207"')[2].partition("[[task]]")[0])
        self.assertNotIn("About 330 changed lines", read("docs/tasks.toml"))

    def test_r1_09_step_5_does_not_read_as_forbidding_list_events(self) -> None:
        self.assertNotRegex(" ".join(card_step(5).split()), r"own context, `list_events`")


class ReviewRound2Tests(unittest.TestCase):
    """Fix round 2 of PR #673 (R2-01, R2-02)."""

    def doc(self) -> str:
        return " ".join(read("docs/ORCHESTRATION.md").split())

    def test_r2_01_the_resume_cost_and_successor_reads_use_the_sweep(self) -> None:
        doc = self.doc()
        for start, end in (
            ("2. For each session on the `interrupted:`", "`send_message` the others"),
            ("put the cost of the sessions active in the closing window", "in the `usage-limit` incident row"),
            ("**Predecessor's workers**", "Workers never wake the successor"),
        ):
            with self.subTest(place=start[:40]):
                text = doc.partition(start)[2].partition(end)[0]
                self.assertTrue(text, start)
                self.assertIn(SWEEP, text)
                self.assertNotRegex(text, r"`get_session`")

    def test_r2_01_section_73_names_the_one_targeted_worker_read(self) -> None:
        s73 = " ".join(section(read("docs/ORCHESTRATION.md"), "### 7.3 ", "### 7.4").split())
        self.assertRegex(s73, r"§7\.7\.3 `status_detail` read of one failed worker")

    def test_r2_02_the_row_states_the_size_of_the_pr(self) -> None:
        self.assertIn("About 270 changed lines", read("docs/tasks.toml").partition('id = "M1-207"')[2].partition("[[task]]")[0])


class CostSentenceTests(unittest.TestCase):
    """M1-227: running sessions do report cost_usd, so the sweep line must not say it is read only once a session is idle."""

    def sweep(self) -> str:
        return " ".join(section(read(SWEEP), "## Mode: sweep", "## Mode: archive").split())

    def test_the_cost_sentence_says_running_sessions_report_it_and_the_question_mark_stays(self) -> None:
        text = self.sweep()
        self.assertRegex(text, r"`cost_usd`: `external_metadata\.usage\.cost_usd`, copied \(`\?` if the usage field is missing\)")

    def test_the_sentence_no_longer_says_cost_is_read_only_once_idle(self) -> None:
        self.assertNotRegex(self.sweep(), r"(?i)only once a session is idle")
        self.assertNotRegex(read(SWEEP), r"(?i)read only once")


# trace: M1-275
class StateRowsSweepTests(unittest.TestCase):
    """#1010 (M1-275): a full list_sessions sweep cost about 470k tokens and did not finish; the state rows cost 147k."""

    def sweep(self) -> str:
        return " ".join(section(read(SWEEP), "## Mode: sweep", "## Mode: archive").split())

    def test_the_default_sweep_reads_the_state_rows_before_any_listing(self) -> None:
        sweep = self.sweep()
        self.assertRegex(sweep, r"session_sweep\.py ids --state <dir>/state\.md")
        self.assertIn("issues/<N> --jq .body > <dir>/state.md", sweep)
        self.assertLess(sweep.index("ids --state"), sweep.index("list_sessions"))

    def test_the_full_listing_is_only_for_no_usable_state(self) -> None:
        sweep = self.sweep()
        self.assertRegex(sweep, r"(?i)full listing.{0,40}only when the message says there is no usable state \(ORCHESTRATION §5\.3\)")
        self.assertNotRegex(sweep, r'(?i)for "all live tally sessions" call `list_sessions`')

    def test_orchestration_describes_the_state_rows(self) -> None:
        doc = read("docs/ORCHESTRATION.md")
        for start, end in (("### 5.2 ", "### 5.3"), ("### 7.3 ", "### 7.4"), ("### 7.4 ", "### 7.5")):
            with self.subTest(section=start):
                text = " ".join(section(doc, start, end).split())
                self.assertRegex(text, r"(?i)state body's session rows")
                self.assertNotRegex(text, r"calls `get_session` / `list_sessions` itself")
        self.assertRegex(" ".join(section(doc, "### 5.3 ", "### 5.4").split()), r"(?i)sweep.{0,60}full listing")

    def test_the_card_has_the_orchestrator_give_the_state_issue_number(self) -> None:
        self.assertRegex(" ".join(card_step(5).split()), r"session sweep.{0,200}state issue number")


# trace: M1-275
class SavedReplyArchiveTests(unittest.TestCase):
    """#1020 (M1-275): the archive run skips get_session for the replies `plan` took from a fresh sweep."""

    def test_the_prompt_skips_the_lines_that_end_reply_saved(self) -> None:
        archive = " ".join(section(read(SWEEP), "## Mode: archive", "## ").split())
        self.assertRegex(archive, r"Call `get_session` on the id at the start of each printed line that does not end `reply saved`")
        self.assertRegex(archive, r"`reply saved`.{0,300}(at most )?10 minutes")


# trace: M1-275
class PreviousIssueWordingTests(unittest.TestCase):
    """#1160 (M1-275): re-archives are only seen if every archive run after a rotation names the previous state issue."""

    def test_the_prompt_and_orchestration_ask_for_it_in_every_archive_run_after_a_rotation(self) -> None:
        for path, start, end in ((SWEEP, "## Mode: archive", "## "), ("docs/ORCHESTRATION.md", "### 7.4 ", "### 7.5")):
            with self.subTest(path=path):
                text = " ".join(section(read(path), start, end).split())
                rule = r"every archive run after a state-issue rotation"
                self.assertRegex(text, rf"(?i){rule}.{{0,200}}--previous-issue|--previous-issue.{{0,80}}{rule}")


# trace: M1-275
class LimitWordingTests(unittest.TestCase):
    """What the state-row sweep and the reused replies can no longer see is said where the orchestrator reads it."""

    def part(self, path: str, start: str, end: str) -> str:
        return " ".join(section(read(path), start, end).split())

    def test_no_archive_mark_on_a_session_woken_since_the_sweep(self) -> None:
        rule = r"(?i)never mark `archive` a session you have messaged or that has had a turn since"
        self.assertRegex(self.part("docs/ORCHESTRATION.md", "### 7.4 ", "### 7.5"), rule)
        self.assertRegex(" ".join(card_step(12).split()), rule)

    def test_a_session_with_no_row_shows_only_in_a_full_listing(self) -> None:
        self.assertRegex(self.part("docs/ORCHESTRATION.md", "### 5.2 ", "### 5.3"), r"(?i)session with no row.{0,80}full listing")
        self.assertNotRegex(self.part("docs/ORCHESTRATION.md", "### 7.4 ", "### 7.5"), r"every spawn has one")

    def test_the_archive_text_names_the_reused_reply_wherever_plan_is_described(self) -> None:
        self.assertRegex(self.part(SWEEP, "## Mode: archive", "## "), r"\[\| reply saved\]")
        self.assertRegex(self.part("docs/ORCHESTRATION.md", "### 6.1 ", "### 6.2"), r"reply saved")
        self.assertRegex(" ".join(card_step(12).split()), r"--previous-issue|previous (state )?issue number")


# trace: M1-287
class WakeStartTests(unittest.TestCase):
    """#1016 and #1019: the usage read goes through the subagent, and the sweep starts beside the digest."""

    def flat(self, text: str) -> str:
        return " ".join(text.split())

    def usage_mode(self) -> str:
        return self.flat(section(read(SWEEP), "## Mode: usage", "## "))

    def test_the_usage_mode_saves_the_reply_and_returns_only_the_gate_lines(self) -> None:
        mode = self.usage_mode()
        fetch = mode.index("`get_session` with `session_id`")
        gate = mode.index("python3 -I scripts/usage_gate.py <dir>/<ID>.json --reply <ID> --state <dir>/state.md")
        self.assertLess(mode.index("mktemp -d"), fetch)
        self.assertLess(fetch, gate)
        self.assertLess(fetch, mode.index("session_sweep.py collect --dir <dir> <ID>"))  # M2-290: taken from the transcript
        self.assertLess(mode.index("session_sweep.py collect"), mode.index("scripts/usage_gate.py <dir>/<ID>.json"))
        self.assertRegex(mode, r"(?i)if it exits 1.{0,200}save the reply unchanged to `<dir>/<ID>\.json`")  # the old way, the fallback
        self.assertIn("--resume-wake", mode)
        self.assertRegex(mode, r"(?i)print its output unchanged.{0,120}never the raw reply")
        self.assertRegex(mode, r"(?i)exits 1.{0,80}report its message")

    def test_the_card_takes_the_usage_read_from_the_subagent(self) -> None:
        step = self.flat(card_step(1))
        self.assertIn(SWEEP, step)
        self.assertIn("mode usage", step)
        self.assertRegex(step, r"never call `get_session` for it yourself")
        self.assertNotRegex(step, r"save it to a file|`get_session` on your own session, read")

    def test_the_card_starts_the_sweep_in_the_background_beside_the_digest(self) -> None:
        step = self.flat(card_step(2))
        self.assertRegex(step, r"(?i)same message.{0,200}session sweep.{0,200}in the background|session sweep.{0,200}in the background.{0,200}same message")
        self.assertIn("state issue number", step)
        self.assertIn("orch_wake.py", step)

    def test_the_limit_line_is_named_and_a_failed_read_has_a_next_step(self) -> None:
        step = self.flat(card_step(1))
        self.assertIn("`limit:`", step)
        self.assertRegex(self.flat(card_step(2)), r"(?i)ignore its lines.{0,60}not held")

    def test_the_paused_wake_uses_the_same_read(self) -> None:
        pause = self.flat(section(read("docs/ORCHESTRATION.md"), "**§7.7.2 ", "**§7.7.3 "))
        self.assertNotRegex(pause, r"does one `get_session` read")
        self.assertIn("usage read of §7.7.1", pause)
        self.assertRegex(read("agents/roles.yaml"), r"modes usage, sweep and archive")

    def test_step_5_reads_that_sweep_and_starts_no_second_one(self) -> None:
        step = self.flat(card_step(5))
        self.assertRegex(step, r"sweep you started at step 2")
        self.assertRegex(step, r"(?i)reported a failure, start one replacement")
        self.assertRegex(step, r"(?i)still running.{0,80}needs no session lines.{0,40}end the turn.{0,120}continue at step 5.{0,40}not a new wake")
        self.assertNotRegex(step, r"(?i)never start a second one|then one session sweep")

    def test_the_failed_read_fallback_has_the_same_steps_wherever_it_is_said(self) -> None:
        item = re.search(r"^2\. Session state .*?(?=^3\. )", section(read("docs/ORCHESTRATION.md"), "### 7.3 ", "### 7.4"), re.S | re.M)
        assert item is not None, "no 7.3 item 2"
        places = {
            "card step 1": card_step(1),
            "7.7.1": section(read("docs/ORCHESTRATION.md"), "**§7.7.1 ", "**Post-reset wake"),
            "7.3 item 2": item.group(0),
        }
        steps = (
            r"fails twice",
            r"`get_session` yourself",
            r"save the reply",
            r"usage_gate\.py FILE --reply <your session id> --state BODY",
            r"--resume-wake",
            r"if that fails too, start nothing new",
        )
        for name, text in places.items():
            with self.subTest(place=name):
                self.assertRegex(self.flat(text), "(?i)" + ".{0,160}".join(steps))

    def test_a_paused_orchestrator_still_runs_the_read_subagent(self) -> None:
        pause = self.flat(section(read("docs/ORCHESTRATION.md"), "**§7.7.2 ", "**§7.7.3 "))
        self.assertIn("spawn no worker", pause)
        self.assertNotIn("do no spawning", pause)

    def test_the_prompt_and_orchestration_say_the_same(self) -> None:
        prompt = self.flat(read("agents/prompts/orchestrator.md")).partition("Early warning (usage")[2][:700]
        early = self.flat(section(read("docs/ORCHESTRATION.md"), "**§7.7.1 ", "**Post-reset wake"))[:900]
        for name, text in (("orchestrator.md", prompt), ("7.7.1", early)):
            with self.subTest(place=name):
                self.assertIn("mode usage", text)
                self.assertNotRegex(text, r"`get_session` on (your|the orchestrator's) own session")
        s73 = self.flat(section(read("docs/ORCHESTRATION.md"), "### 7.3 ", "### 7.4"))
        self.assertRegex(s73, r"(?i)in the background.{0,120}beside the digest")
        self.assertNotRegex(s73, r"Own session only \(§7\.7\.1,")


# trace: M2-290
class CollectWordingTests(unittest.TestCase):
    """M2-290: the sweep takes the replies from the transcript with `collect`; saving by hand is only the fallback."""

    def test_both_modes_collect_and_keep_the_old_way_as_the_fallback(self) -> None:
        text = read(SWEEP)
        for head, then in (("## Mode: sweep", "session_sweep.py lines"), ("## Mode: archive", "session_sweep.py post ")):
            with self.subTest(mode=head):
                mode = " ".join(section(text, head, "## ").split())
                collect = mode.index("session_sweep.py collect --dir <dir>")
                self.assertLess(mode.index("`get_session`"), collect)
                self.assertLess(collect, mode.index(then, collect))
                self.assertRegex(mode[collect:], r"(?i)if it exits 1.{0,300}`get_session` again.{0,200}save .{0,80}unchanged to `<dir>/<id>\.json`")
                self.assertRegex(mode[:collect], r"(?i)(do not|never) (save|write|type) ")


class RoleTests(unittest.TestCase):
    def role(self) -> str:
        roles = read("agents/roles.yaml")
        found = re.search(r"^  session-sweep:\n((?:    .*\n|  #.*\n)+)", roles, re.M)
        assert found is not None, "no session-sweep role"
        return found.group(1)

    def test_the_role_is_cheap_and_points_to_the_prompt(self) -> None:
        block = self.role()
        self.assertRegex(block, r"model: haiku\n")
        self.assertRegex(block, r"effort: medium\n")
        self.assertIn(f"prompt: {SWEEP}", block)
        self.assertRegex(block, r"session: subagent")

    def test_the_role_names_one_definition_for_the_sweep_and_one_for_the_archive_run(self) -> None:  # M2-289
        self.assertIn("definition: .claude/agents/session-sweep.md\n", self.role())
        self.assertIn("archive_definition: .claude/agents/session-archive.md\n", self.role())


class WiringTests(unittest.TestCase):
    def test_the_card_steps_name_the_sweep(self) -> None:
        for n in (5, 12):
            with self.subTest(step=n):
                self.assertIn(SWEEP, card_step(n))
        self.assertRegex(" ".join(card_step(5).split()), r"never raw `get_session` in your own context")

    def test_orchestration_names_the_sweep_where_it_reads_sessions(self) -> None:
        doc = read("docs/ORCHESTRATION.md")
        for start, end in (("### 5.2 ", "### 5.3"), ("### 7.3 ", "### 7.4"), ("### 7.4 ", "### 7.5"), ("### 6.1 ", "### 6.2")):
            with self.subTest(section=start):
                self.assertIn(SWEEP, section(doc, start, end))

    def test_the_card_stays_within_its_line_limit(self) -> None:
        self.assertLessEqual(len(read("agents/prompts/orchestrator-card.md").splitlines()), 160)


class RoutineResultTests(unittest.TestCase):
    def test_worker_prompts_carry_the_line_on_its_own(self) -> None:
        for path in ("agents/prompts/implementer.md", "agents/prompts/reviewer.md"):
            with self.subTest(path=path):
                self.assertTrue(own_line(read(path), ROUTINE))

    def test_the_spawn_templates_carry_the_line_on_its_own(self) -> None:
        doc = read("docs/ORCHESTRATION.md")
        for start, end in (("### 8.2 ", "### 8.3"), ("### 8.3 ", "### 8.4")):
            with self.subTest(section=start):
                self.assertTrue(own_line(section(doc, start, end), ROUTINE))


if __name__ == "__main__":
    sys.exit(0 if unittest.main(exit=False).result.wasSuccessful() else 1)
