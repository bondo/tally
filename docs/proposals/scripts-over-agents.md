# Proposal: move mechanical agent steps to scripts

Status: proposal for the owner. Nothing here changes a process; the owner picks rows.
Basis: owner decision 7614004730 item 1 on #778, "always prefer a script over an agent when a script can do the same
job more reliably". Scope: steps that agents (orchestrator, subagents, implementers, reviewers, approvers, sweep, planner,
pacing run) do by hand today although they are mechanical. Judgement calls (bugs, design, review verdicts, deferral
reasons such as "not a regression") stay with agents. MCP session calls (`get_session`, `list_sessions`,
`archive_session`, `create_session`, `send_later`) stay with an agent; a script can only take the step after the call.

Already decided, so not proposed again here: scripts/session_sweep.py (7614004730 item 2) and M1-224 to M1-227 (the
pacing chain, `calibrate`, the single ledger, `unrowed`; 7610874705 item 3, branch `planning/cost-accounting-rows`).

## How the savings are estimated

* **Orchestrator call.** Orchestrator #128's session row on #778 shows $27.03 and 104.7M cache-read tokens. Its context
  went from 17 % (first check-in) to 45 % (handover) of 1M, so the average was about 310k. That gives about 340 calls,
  **about $0.08 per orchestrator tool call**, or about $0.26 per million context tokens re-read.
* **Text read into the orchestrator stays there.** A 5k-token comment read at mid-session is re-read on each of the
  remaining ~150 calls: 0.75M tokens, **about $0.20**. It also brings the 50 % handover (HO1) closer, and a handover
  costs a successor start (15–17 % of 1M read before its first check-in).
* **Approver.** The 13 approver rows on #778 add up to $23.30, **about $1.80 per approver session**.
* Sizes count code plus tests (test-first, CLAUDE.md), in lines.

## Ranking

| # | Script | Main gain | Error it would have prevented | Size | Process file |
|---|---|---|---|---|---|
| 1 | `orch_wake.py` PR-results section | orchestrator context per wake | – | ~250 | no (card edit: yes) |
| 2 | `round_rows.py` (round rows + PR review table) | lost metrics, implementer time | no `metrics:round` row since #663 | ~350 | sweep prompt: yes |
| 3 | `defer.py` (FOLLOW-UPS §2 gate, issue, labels, record) | a wasted review round | #781 R1-06 deferred while a major was open | ~350 | prompt edit: yes |
| 4 | `approve_facts.py` (approver items 1, 3, 5, 6, 7 + record line) | ~$0.50 per approval | record naming the wrong session (7607438463) | ~300 | approver.md: yes |
| 5 | `accident_check.py` (c): allow update-branch heads | a false accident hit per golden PR | #777 false positive (7611032308) | ~60 | no |
| 6 | `tasks.py followups` total check + `drift` in `orch_wake.py` | right state counts | 83 vs 81 (#527, #529 have no severity) | ~60 | no |
| 7 | `orch_wake.py` owner-task issue check (§4.5) | owner to-dos filed on time | M1-O24/O25 had no issue (#800, #801 late); #744 label and title | ~120 | no |
| 8 | `lock_check` in `orch_wake.py` | one hand rule per wake | – | ~150 | no |
| 9 | `handover_check.py` (§5.2 step 2, §5.1 step 4 skeleton) | ~15 calls per handover | – | ~300 | no |
| 10 | `pr_size.py` + foreign-commit check in `pre-push` | split before R1; one check per push | #782 refused for size | ~200 | `.githooks/`: yes |
| 11 | `spawn_msg.py oneoff` / `design` + `--profile` | hand-filled spawns, environment pick | – | ~200 | no |
| 12 | `usage_gate.py` (§7.7.1 decision table) | rule errors in the pause path | – | ~150 | no |
| 13 | `agent_metrics.py digest` and `ledger` (R3, review ledger) | the weekly digest by hand | – | ~200 | no |

The prompt drift section at the end lists places where a prompt still has an agent do by hand what a script already does.

## 1. `orch_wake.py`: a per-PR results section

**By hand now.** At every wake the orchestrator reads PR comments itself, first in the collect order
(`docs/ORCHESTRATION.md:709`; card step 5, `agents/prompts/orchestrator-card.md:38`; "read every other PR's CI and
new comments at every check-in", `agents/prompts/orchestrator.md:27`). A findings comment is a JSON block plus a
WORKER-RESULT, often 3–8k tokens. An approval basis is 2.5–6.5k characters (7586241133 is 6,450).
**Script.** Extend `scripts/orch_wake.py` (it already fetches every open PR, its head and its checks). For each open PR,
from the comments since `Inbox since:`, it prints one line: the newest WORKER-RESULT (`status`, `role`, `session`,
`needs_owner`, branch@sha), the newest findings block (round, verdict, open counts by severity, ids above nit), a
`ROUND IN PROGRESS` flag (ignore, §7.3), and whether the head moved since the reviewed range. A comment it cannot parse
prints `UNPARSED <comment id>`, so the orchestrator reads only that one. It reuses `spawn_msg.py`'s findings parser.
**Why more reliable.** The fields come from fixed formats (§7.3, REVIEW.md). The script also catches what a skim
misses: a head that moved after the round, or a `needs_owner` that is not `none`.
**Saved.** Say 3 PR comments of about 5k tokens read per wake, about 25 wakes per orchestrator: about $0.60 per wake,
about $15 per orchestrator lineage step against $27–30 per orchestrator session. The handover also comes later.
**Risk.** A stale parser hides a result. The `UNPARSED` line and a test per §7.3 field limit that.
**Process file.** `scripts/orch_wake.py` is not one. The card line that says to read PR comments first is in `agents/`
(tooling env, approver).

## 2. `round_rows.py`: round rows and the PR review table from the findings comments

**By hand now.** The orchestrator writes one `# metrics:round` row per round (§6.2, `docs/ORCHESTRATION.md:565`).
Implementers refresh the PR body's review table from the findings comments (`agents/prompts/implementer.md:12`;
§6.4, `docs/ORCHESTRATION.md:591`).
**Evidence.** Nobody writes the rows any more. #663 has 12 comments with `metrics:round`; #720, #733 and #778 have
none, while #781 alone had rounds 1–4, S1–S3, an escalation and a delta review. `docs/agent-metrics.csv` holds one
round row. Rounds per PR and findings per round are the R3 digest's inputs (`orchestrator.md:85`).
**Script.** `scripts/round_rows.py --pr N` (or `--offline DIR`) reads the PR's comments, takes every fenced findings
block (R, S and D ids), and prints:
(a) one `# metrics:round` block per round: date, pr, round, reviewer session (from the WORKER-RESULT `session:`), base
and head (from `reviewed_range`), counts by severity, disputed, withdrawn and deferred (from the latest statuses),
verdict. The `agent_metrics.py` parser checks it, as `session-row` does.
(b) with `--table`, the markdown review table for the PR body (round, range, findings by severity, fixed, deferred
with issue, verdict).
It runs in the sweep's archive mode next to `session-row` when a reviewer session is archived, so the rows reach the
state issue in the same comment. The implementer runs `--table`.
**Saved.** Rows that are written at all. Each round row by hand would be about 3 calls ($0.25) and a careful
re-count. The implementer saves a table rebuild per batch (about 10 minutes of Sonnet).
**Risk.** Low. It only reads, and a malformed block is an error, never a zero row.
**Process file.** The script is not. The `session-sweep.md` step and `implementer.md` line are (tooling env).

## 3. `defer.py`: the FOLLOW-UPS §2 gate, the issue and the record

**By hand now.** FOLLOW-UPS says the orchestrator decides "by applying section 2 mechanically"
(`docs/FOLLOW-UPS.md:62`). `orchestrator.md:49-55` has it check that no blocker or major is open, file the issue from
the template with all labels, re-read the issue to check every label, create a missing label, post the `decision`
comment and, when everything above nit is deferred, the `accepted:` line. The implementer does the same in a manual loop
(`implementer.md:17-20`).
**Evidence.** 7597208956 deferred #781 R1-06 (minor) while R1-01 (major) was still open. Round 2 raised it as a major
(R2-01). The deferral was withdrawn (7598552806) and redone after round 3 (7602364125). The cost was a reviewer finding
and two extra records. The rule "never defer a minor while a major is open" sits in the handover lessons of 7610994017.
**Script.** `scripts/defer.py --pr N --finding R1-06 --target M2 --reason-not-small TEXT --reason-not-ac TEXT
--reason-not-regression TEXT [--dry-run]`. From the latest finding statuses (the `spawn_msg.py` parser) it refuses a
blocker, and refuses a minor or nit while any blocker or major is open. It sets `area:*` and `owner-ok` from the
finding's area and the task's `risk`. It then fills `.github/ISSUE_TEMPLATE/follow-up.md` and creates the issue with
its labels. It re-reads the issue and refuses (and closes the issue) when a label is missing. It prints the `decision`
comment, and the `accepted:` line when nothing above nit is left. The three §2 conditions that need judgement stay as
the agent's written reasons. The script only checks that they are present.
**Saved.** The withdrawn round above: one delta review ($1–2) and about 6 orchestrator calls. Per deferral, about
5 orchestrator calls (create, re-read, label fix, decision), about $0.40.
**Risk.** It writes issues. `--dry-run` comes first, and the label check fails closed.
**Process file.** The script is not. The `orchestrator.md` and `implementer.md` edits are (tooling env).

## 4. `approve_facts.py`: the approver's mechanical items and the record line

**By hand now.** `agents/prompts/approver.md:6-12`. Item 1 (head), item 3 (size, failing test committed first),
item 5 (required checks green), item 6 (closing keywords) and item 7 (no `veto #N` on the current or previous state
issue) are read by hand from the API. Item 4's shape facts are too: the last round was a whole-diff or delta round, and
each deferral has an issue with its labels and a `decision` comment. Every basis on #778 repeats these checks in prose.
The record line is typed by hand (`approver.md:14`), and so is the orchestrator's own low-risk record (7598537781).
**Evidence.** 7607438463 voids a record that named the implementer's session id instead of the approver's. Items 1,
5 and 6 duplicate `merge_ready.py`, which checks them again at merge.
**Script.** `scripts/approve_facts.py --pr N --sha S [--state-issue N]`. It imports `merge_ready.py`'s checks (head,
required checks, closing keywords) without merging. It counts lines as the CI diff guard does (item 10). It lists the
commits with their changed files, so the approver sees whether a test-only commit came first. It searches both state
issues for `veto #N`. From the findings comments it reports, for the last round, its kind and whether it covers the
head. For each deferred id it checks the issue, the labels and the decision-comment link. It prints a facts block with
PASS/FAIL per item, then a `--record` line `batch approval: #N@sha (approver session <id>)`. The id comes from the
session's own environment: in this session `CLAUDE_CODE_REMOTE_SESSION_ID` is `cse_<x>` and the session id is
`session_<x>`. That mapping must be confirmed before anything relies on it; until then, the script takes the id as an
argument and checks it against the prefix. The approver keeps items 2 and 4 (scope and the quality of the last round) and the decision.
**Saved.** About a third of an approver's reads: about $0.50 of the ~$1.80 per approval. #778 shows 13 approvals in
about 24 h, so about $6 a day. It also prevents a void record, which costs a re-run of about $1.80.
**Risk.** The approver could treat PASS as the whole check. The prompt has to keep items 2 and 4 as reading items.
**Process file.** The script is not. The `approver.md` edit is (tooling env).

## 5. `accident_check.py` (c): a golden note that survives update-branch

**By hand now.** After the accident check flags (c), the orchestrator looks into it (§7.6 item 2(c),
`docs/ORCHESTRATION.md:823`).
**Evidence.** In its ack 7611032308, #130 reported "(c) #777 golden-update without a note" and called it a false
positive: "I will look at why the check missed it." The cause: the notes (7588558698, 7590698427) name c2599ec. #777
merged at cc79764, "Merge branch 'main' into m2/create-list-30-1b", committed by GitHub with parents c2599ec and
311ea5b. `_recorded` (`scripts/accident_check.py:101`) needs the note SHA to be a prefix of the final head.
**Script change.** Accept a note when the commits after the noted SHA are only update-branch merges of `main` that
change no golden `.png`. This is the D2 rule `merge_ready.py` already applies to approvals (`git merge-tree`), applied
here the same way. A test reproduces #777's shape.
**Saved.** One diagnosis per golden PR that is updated before merge: about 5 orchestrator calls. It also keeps
`ACCIDENT:` exit 3 meaningful; a check that cries wolf gets ignored.
**Risk.** Low. It only narrows a hit to a case the approval rule already accepts.

## 6. Follow-up counts that add up, and `drift` in the digest

**By hand now.** Card step 4 (`orchestrator-card.md:36`) keeps `drift` as written, outside `orch_wake.py`, although
the digest already fetches `issues.json`, `prs.json` and `followups.json`. §7.2.1 has the orchestrator count follow-up
targets "minus the repo-wide review issues, which it does not tell apart yet" (`docs/ORCHESTRATION.md:663`).
**Evidence.** 7611032308 says "Follow-ups now 83 (minor 59, nit 22)", and 59 + 22 = 81. #527 and #529 are open
`follow-up` issues with no `severity:` label. `followup_summary` (`scripts/tasks.py:619`) prints a total next to
per-severity counts that leave them out. Only `drift --followups` names them, and no one runs that at a wake.
**Script change.** `followup_summary` prints `unlabelled N (#527, #529)` whenever the sum differs, and `orch_wake.py`
runs `drift` (with `--followups`) on the files it already has.
**Saved.** One `tasks.py` call per wake and the hand count. The bigger gain is that bad labels surface at once.
**Risk.** None of note.

## 7. Owner-task issues checked at every wake

**By hand now.** §4.5 (`docs/ORCHESTRATION.md:384`): every owner task that is ready gets one `[owner] <task id>:
<imperative>` issue with label `owner-todo`, created by the orchestrator, and the number is recorded in the state body
and later in the task's `issue` field. Nothing checks that this happened. `tasks.py drift` only compares the state of
issues that exist (`owner_issue_state`, `scripts/tasks.py:476`).
**Evidence** (reported by orchestrator #130, checked against GitHub). M1-O24 and M1-O25 were ready with no issue. They
were filed late as #800 and #801 (2026-12-11T08:03Z). #744 had no `owner-todo` label and still had the old task id in
its title after M1-23 moved to M2-49. Both have since been fixed by hand.
**Script change.** `tasks.py drift --issues` (and so `orch_wake.py`, which already fetches the issues) reports:
a ready owner task with no open `[owner] <id>:` issue; more than one such issue; an `[owner]` issue without
`owner-todo`; an `[owner]` issue whose title id is no task id, or that a task's `issue` field names under another id;
and a task `issue` field pointing at an issue whose title names another id. Each comes as a drift line, so the wake
digest shows it.
**Saved.** The two slips above, each found only when the owner asked. Per wake it costs nothing, because the data is
already fetched.
**Risk.** Older issues (#12–#14) are linked through `issue` without the title form. The check accepts either link,
as §4.5 does.

## 8. The lock check inside `orch_wake.py`

**By hand now.** Card step 2 and §5.3 (`docs/ORCHESTRATION.md:470`), on every wake: read the state comments since
your own `Updated:`. Find the lowest-id claim after the latest `handover`; an ack after the matching
`handover-released` loses. Check `takeover` conditions: `Updated:` older than 4 h with nothing in flight, or 90 min with
work in flight. Then pick the 3 h or 45 min check-in cadence (§1.1) from whether work is in flight.
**Script.** `orch_wake.py --me SESSION` reads the state comments it already fetches and the body, and prints `LOCK:
held`, `LOCK: lost to <session> (comment <id>)` (exit 4) or `LOCK: holder presumed dead if not working` (with the age).
It also prints `CHECK-IN: 45 min` or `3 h` from the body's running rows.
**Why more reliable.** These are id comparisons and time differences. The `get_session` status of a stale holder
stays an agent call.
**Saved.** About 2 calls and the comment reading on every wake, about $0.15 per wake.
**Risk.** A wrong "lost" stops a live orchestrator. The verdict needs table tests with each row of the §5.3 table as a
case.

## 9. `handover_check.py`: incoming checks and the outgoing skeleton

**By hand now.** §5.2 step 2 (`docs/ORCHESTRATION.md:448`): compare each branch row's SHA with `git ls-remote`, compare
the sweep lines with the session rows, scan PRs touched since the handover for `accepted:` comments with
`metrics:round` blocks, then run the ready query, `review` and `drift`. Both acks on #778 (7594525110, 7611032308) list
the heads one by one. §5.1 step 4 (`:427`): the handover comment lists what merged, the records since the last
handover, triggers and subscriptions, and has exactly one `handover-metrics:` line.
**Script.** `scripts/handover_check.py incoming --sweep FILE` (the sweep subagent saves its lines) prints mismatches
only, then the digest of item 1. `handover_check.py outgoing --since <handover comment id>` prints the mechanical part
of the comment: merged PRs with their titles, every `decision`, `golden-update`, `big-pr`, `batch approval`, `void` and
`metrics:pacing` comment id since then, triggers from the body, and a `handover-metrics:` line it checks with
`agent_metrics.py`'s parser. The orchestrator adds lessons and open questions.
**Saved.** About 15 calls per handover (the acks above list 6 to 8 branches), about $1.20 per handover. With roughly
two handovers a day, about $2.40 a day. A mismatch is not missed.
**Risk.** Low. It only reads.

## 10. `pr_size.py` and the foreign-commit check before a push

**By hand now.** Implementers plan ~400 counted lines and split above 500 before R1 (`implementer.md:22`). Approvers
check size (item 3). The count exists only as the CI guard at 600 (`scripts/guards.sh:1509`). Before each push,
implementers, planners and one-off workers check for foreign commits by hand (`implementer.md:28`,
`agents/prompts/planner.md:10`, the §8.4 template at `docs/ORCHESTRATION.md:1007`).
**Evidence.** #782's approver refused on size. The handover lesson in 7610994017 is "check the counted size before R1.
Above 500, split first."
**Script.** `scripts/pr_size.py [--base origin/main]` prints the counted lines with the guard's exact pathspec
(moved into one shared place so the two cannot drift), and warns above 500. The `pre-push` hook prints the size and runs
the §7.6 item 2(e) author/committer check on `git log origin/main..HEAD` (owner or `noreply@anthropic.com`); a foreign commit
refuses the push.
**Saved.** One command per push for every writer, which agents forget. It also saves a review round on a PR that has
to be split anyway (the 7 reviewer rows on #778 average about $6.50).
**Risk.** A hook that refuses wrongly blocks pushes. It needs negative cases: a web-flow commit by the owner passes,
and a collaborator's web edit refuses.
**Process file.** `.githooks/pre-push` and `scripts/guards.sh` are (tooling env).

## 11. `spawn_msg.py` for one-off and design-reviewer spawns, and the profile line

**By hand now.** Card step 10 (`orchestrator-card.md:56`) says "§8.4 to §8.6 by hand". Environment pick
(`docs/ORCHESTRATION.md:607`), model and effort from `agents/roles.yaml` (including the `use_when` choice between
`implementer` and `implementer-sonnet`, and `approver-sonnet` when `docs/tasks.toml` is the only owner-only path), and
the §2.1 tags are all done by hand. This proposal's own spawn message is a hand-filled §8.4.
**Script.** `spawn_msg.py oneoff --role R --task ID --branch B --inputs TEXT` and `spawn_msg.py design --pr N`, filled
from the §8.4 and §8.5 blocks as for §8.2/§8.3. A `--profile` line gives model, effort, environment (from the task's
`notes` and the branch's changed paths against the process-file list) and tags.
**Saved.** About 1–2k output tokens per spawn. A wrong environment blocks the worker (§7.1), and a respawn costs a
session start.
**Risk.** Low. The template text stays in ORCHESTRATION.md.

## 12. `usage_gate.py`: the §7.7.1 decision table

**By hand now.** `orchestrator.md:10-21` and card step 1. From `status` × `rateLimitType` × `isUsingOverage`, and a
missing type or a missing `rate_limit_info`, the orchestrator decides the `Usage:` text, the throttle stage, an extra
check-in after 10 minutes, pause or resume, and the reminder time (`resetsAt` + 5 min, or now + 60 min).
**Script.** `scripts/usage_gate.py RATE_LIMIT_JSON [--state FILE]` takes the `rate_limit_info` object the orchestrator
already holds (about 10 lines to save). It prints the `Usage:` line, the stage, the action and the reminder time, plus
an `apply` edit for `state_body.py`.
**Saved.** Little per wake. The gain is correctness on a path that rarely runs and has many branches.
**Risk.** Low.

## 13. `agent_metrics.py digest` and `ledger`

**By hand now.** R3 weekly digest: cost per role and per PR, rounds per PR, incidents, never summing the `review`
rows' cost, the week's cost against $3 (`orchestrator.md:83-87`; "the first two digests are written by hand"). The review
ledger tracks open runs until `window_end`, and `findings = acted_on + ignored + disputed + deferred` is checked by hand
(`:88-90`).
**Script.** `agent_metrics.py digest --week 2026-W50` prints the ≤25-line digest body from the CSV (proposals stay the
agent's). `agent_metrics.py ledger` lists open review runs and the ones whose `window_end` has passed.
**Saved.** A weekly Opus summation, about 20 calls. It depends on round rows (item 2) and the ledger (M1-226), which
is why it ranks last.
**Risk.** Low.

## Prompt drift: a script already does it, the prompt still says to do it by hand

| Where | Says | Script that does it |
|---|---|---|
| `agents/prompts/orchestrator.md:6`, card step 13 (`orchestrator-card.md:72`), §5.1 step 3 | edit the block, `render`, `validate --comments N`, then write | `state_body.py apply --issue N EDIT` (the card's step 3 says so) |
| `orchestrator.md:60-62`, card step 7 (`:43`) | save the REST JSON and run `collab_inbox.py` | `orch_wake.py` does both (§7.6 item 1 says so) |
| `orchestrator.md:77-79`, card step 7 | the five accident checks from API fields | `orch_wake.py` via `accident_check.py` (exit 3) |
| card step 4 (`:36`) | `drift` by hand | the files are in `orch_wake.py` already (item 6) |
| `agents/prompts/session-sweep.md:15` | cost `?` until idle | wrong per 7610874705 item 3(d), already M1-227 |
| `docs/ORCHESTRATION.md:663` | count follow-up targets minus review issues by hand | `tasks.py followups` (item 6 should finish it) |
| `agents/prompts/approver.md:6,10,11` | head, CI and closing keywords by hand | `merge_ready.py` checks them again at merge (item 4) |

Each row is a small edit of a process file (tooling env, through the approver). They can share one PR.

## Proposed task rows (titles as proposed)

**Owner decision 7624685995 item 2 (#808):** the owner took all 13 candidates, in groups A (5, 6, 7), B (2, 3, 4),
C (1, 8, 9) and D (10 to 13). They are `docs/tasks.toml` rows M1-228 to M1-240 in that order: A = M1-228 to M1-230,
B = M1-231 to M1-233, C = M1-234 to M1-236, D = M1-237 to M1-240. Each group depends on the one before. M1-241, a
`merge_ready.py` exception for clean `docs/tasks.toml`-only base changes (an owner request of 2026-12-12), comes after
group A. Item 14 below (the prompt pointers) was not taken as a row of its own: each row edits the prompt lines its
script replaces.

1. Tooling: `orch_wake.py` prints one results line per open PR (newest WORKER-RESULT, findings verdict and open counts, round in progress, head moved)
2. Tooling: scripts/round_rows.py: `metrics:round` rows and the PR review table from the findings comments, run by the sweep's archive mode
3. Tooling: scripts/defer.py: the FOLLOW-UPS §2 gate, the follow-up issue with checked labels, and the decision and `accepted:` text
4. Tooling: scripts/approve_facts.py: approver items 1, 3, 5, 6 and 7 and the deferral records as PASS/FAIL facts, plus the record line with the checked session id
5. Tooling: `accident_check.py` (c) accepts a `golden-update` note whose SHA differs from the head only by update-branch merges of main (#777)
6. Tooling: `tasks.py followups` reports unlabelled follow-ups when the total and the severity sum differ, and `orch_wake.py` runs `drift`
7. Tooling: `tasks.py drift` checks owner-task issues (one open `[owner] <id>:` issue with `owner-todo` per ready owner task, title id and `issue` field agree)
8. Tooling: `orch_wake.py --me`: lock verdict (§5.3 arbitration and presumed-dead age) and the check-in cadence
9. Tooling: scripts/handover_check.py: incoming mismatches (§5.2 step 2) and the outgoing comment skeleton (§5.1 step 4)
10. Tooling: scripts/pr_size.py with the guard's count, and a foreign-commit check plus size note in `pre-push`
11. Tooling: `spawn_msg.py oneoff` and `design`, and a `--profile` line (model, effort, environment, tags)
12. Tooling: scripts/usage_gate.py: the §7.7.1 table from a saved `rate_limit_info`
13. Tooling: `agent_metrics.py digest` and `ledger` for R3 and the review ledger
14. Process: point the prompts at the scripts that already do the steps (the prompt drift table)
