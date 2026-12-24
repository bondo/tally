# Tooling review 1: fewer tokens, more reliability (M2-285)

Status: proposal for the owner, 2026-12-24. Report only: no script, prompt or process file is changed. The proposed work is in
`docs/tasks.toml` as M2-287 to M2-296, all `parked`, so none can start by itself. You pick which ones start; those are then set to `todo`.

Plan: comment 7865240221 on #1088. Checked against `main` at 0eff6ab3.

## 0. What I recommend

**Start these four first, in this order.**

1. **M2-287: stop loading tools that nobody uses.** Every session starts with about 80,000 tokens before it does any work, and about
   30,000 of them describe tools Tally never uses (web pages, cloud environments, plugin suggestions). They are read again on
   every step. One list in the settings file removes them. This is the largest saving with no loss of quality. It changes `.claude/`,
   so the merge is yours.
2. **M2-290: stop copying session data by hand.** A small model retypes 15 to 20 long replies per archive run and makes mistakes. The
   exact text is already in a file on the same machine. A script can take it from there.
3. **M2-289: give the helper agents only the tools they need.** A helper starts at about 62,000 tokens today and at about 7,000 with a
   short tool list. A helper that has no archive tool cannot archive anything by mistake either. Also your merge.
4. **M2-291: let the merge script wait a few seconds.** It refuses right after another merge, and the orchestrator has to call it
   again. This is small, and one of the most repeated complaints in the handovers (16 of 54).

**One needs a decision from you: M2-288.** The first reviewer of a sync or security PR runs at the highest effort in every round. I
suggest keeping that for round 1 and using high effort from round 2 on. It saves about $450 a week, the largest single amount
here. The price is real: in 49 later rounds the highest effort found 2 serious problems that the other reviewer missed (T2).

**Good, but not urgent:** M2-292, M2-293, M2-295, M2-296 and M2-294.

**Finish before starting anything new on CI:** M2-207.1, M2-260, M2-224 and M2-278. They are already under way and cover what I
measured (section 4). M2-237.2 (the start-up summary) is the most important open row for the orchestrator's cost.

## 1. How I measured

* **Costs:** all `metrics:session` rows on #1088, #1430 and #1429: 1,583 sessions, posted 2026-12-18 21:42Z to 12-24 18:18Z (5.9 days).
  A session with several rows counts once, with its highest cost. "Per week" means times 7 / 5.86. The dollars are the `cost_usd` the
  platform reports at list prices, not a bill.
* **Review findings:** the findings blocks on the 58 PRs that had a max-effort or a second reviewer, read with `scripts/findings.py` and
  joined to the cost rows by session id.
* **Handovers:** 54 `handover:` comments (#164 to #217), searched for each repeated lesson. A count says how many handovers name it,
  not how often it happened.
* **Start size of a session:** the token figures of the first turn in this session's own transcript, and in two test helpers I started
  for this (one `general-purpose`, one `explorer`, both Haiku). Tool sizes are the characters of the definitions in the same files.
* **CI:** every job of every run created on 2026-12-24 from 06:00Z to 18:00Z (3,011 jobs, skipped ones left out).
* **Not measured:** the dollar cost of the Haiku helpers (they have no rows of their own), and how many turns a worker session takes.
  Where a saving rests on an estimate, the text says so.

## 2. Where the money goes

$4,888 in 5.9 days, 12.9 billion tokens (nearly all of them stored context that is read again), 313 merged PRs: about $15.60 per merged PR.

| Role | Sessions | Cost | Share | Median |
|---|---|---|---|---|
| implementer | 360 | $1,640 | 34 % | $3.68 |
| reviewer | 483 | $1,503 | 31 % | $1.42 |
| of these: at max effort | 93 | $945 | 19 % | about $10 |
| orchestrator | 55 | $849 | 17 % | $13.67 |
| approver | 247 | $309 | 6 % | $1.20 |
| second reviewer | 130 | $285 | 6 % | $2.06 |
| re-check reviewer | 280 | $135 | 3 % | $0.44 |
| planner, escalation, design, other | 28 | $167 | 3 % | |

All review and approval together is 48 %, more than writing the code.

**Two things to know about the budget.** The rows posted since the weekly reset (12-19 02:00Z) add up to $4,813, against the fixed budget
of $2,900 (PC2), and the platform still reports the limit as `allowed`. So $2,900 no longer matches the real limit. One reading of the
usage page from you, with `agent_metrics.py calibrate`, would tell what does. This needs no task row.

## 3. Findings, ranked

The order is by expected saving, then by failures avoided.

| # | Finding | Expected effect | Row |
|---|---|---|---|
| T1 | Unused tools are loaded in every session | at least 1.4 billion tokens a week, about $240 | M2-287 |
| T2 | Max effort in later review rounds | about 1.1 billion tokens and $450 a week, with a quality cost | M2-288, needs your decision |
| T3 | Helper agents start with every tool | at least 14 million tokens a week; no calls outside their job | M2-289 |
| T4 | Session replies are retyped by a small model | 5 to 9 million tokens a week; copying errors end | M2-290 |
| T5 | The merge script refuses for some seconds after a merge | named in 16 of 54 handovers | M2-291 |
| T6 | The wake digest forgets older review rounds | named in 9 of 54 handovers; wrong next steps | M2-292 |
| T7 | Approved PRs go stale because they share files | named in 20 of 54; 39 repeated approvals, about $60 a week and a CI run each | M2-293 |
| T8 | Small refusals that end in handwork | 8 and 5 handovers | M2-295, M2-296 |
| T9 | The formatting chain has about 40 PRs left | about $80 and 30 CI runs in all | M2-294 |
| T10 | Metrics that nobody fills or reads | no saving; future reviews get easier | no row, question in section 6 |

T1 ranks above T2, although T2 saves more dollars, because T1 saves more tokens and costs no quality.

### T1. Unused tools are loaded in every session

**Evidence.** The first turn of this session was 79,735 tokens. Its 67 tool definitions are 261,039 characters. About 4.2 characters
make one token, so that is about 62,000 tokens. No Tally process uses these:

| Group | Characters |
|---|---|
| web page connector (`claude-artifacts`, 7 tools) | 28,154 |
| docs connector (3 tools) | 2,984 |
| environments: create, update, switch, get | 41,729 |
| credential request, computer folders, repository trust | 20,011 |
| plugin and skill suggestions, role picker | 11,561 |
| `Workflow`, `ScheduleWakeup`, URL watch | 19,686 |
| **Together** | **124,125, about 29,500 tokens (37 % of the start)** |

Claude Code's documentation (permissions page) says that a deny rule with a whole tool name removes the tool from the context, that a
pattern such as `mcp__claude-artifacts__*` works, and that a cloud session with one repository reads the shared settings file.

**Saving, estimated.** Workers read 9.7 billion stored tokens and orchestrators 2.8 billion. If a worker's context is at most 300,000 tokens
and an orchestrator's about 350,000, that is at least 40,000 turns. Each would carry 29,500 tokens less: 1.2 billion in 5.9 days,
1.4 billion a week. Stored tokens cost about $0.21 (Opus) and $0.11 (Sonnet) per million here, so about $240 a week. Most contexts are
smaller, so there are more turns and the real figure should be higher.

**Risk.** Low. I have not tried the deny list in a cloud session; the row starts with that trial and stops if the first turn does not
shrink. You would change environments in the settings page, not through a session. An agent also loses the means to ask for wider network
access, which fits the current rules.

### T2. Max effort in later review rounds

**Evidence.** On sync-merge and security-rules PRs, a max-effort reviewer and a high-effort second reviewer read the same round. 92 such
rounds have both:

| | Max-effort first reviewer | High-effort second reviewer |
|---|---|---|
| Cost | $940 | $215 |
| Findings above nit | 142 | 75 |
| of these, major or blocker | 19 | 6 |
| Rounds where only this one found something above nit | 23 | **0** |

By round:

| First reviewer at max | Rounds | Mean cost | Findings above nit | Cost per finding |
|---|---|---|---|---|
| round 1 | 43 | $10.68 | 95 | $4.83 |
| round 2 and later | 50 | $9.72 | 47 | $10.34 |

Reviews at Opus high cost about $2 each: 3.3 million tokens against 21.7 million.

**What max effort earns.** It finds more, and the second reviewer mostly repeats it: comparing the titles by hand, I count about 22 of its
75 findings as new, and 1 of its 6 majors. In 13 of the 49 later rounds with both reviewers only the max-effort one found something
above nit: 20 findings, 2 of them major (a second Share tap that can crash the app, #1324; a test that fails at random, #1256).

**Proposal.** Keep max in round 1, use high from round 2 on, keep the second reviewer in every round. Saving: 50 rounds x $7.67 = $384 in
5.9 days, about **$455 and 1.1 billion tokens a week**. Expect to lose some findings, now and then a major one. The row has a stop
rule: back to max when a major that a later round should have seen is found after the merge.

**The other way round** would be to drop the second reviewer and keep max everywhere. That saves about $340 a week and loses about 22
findings per six days. I do not recommend it: a second pair of eyes on security rules is worth more than effort on the third reading.

**Not a fair comparison:** ordinary PRs reviewed by Sonnet cost $1.41 per finding above nit, but they are easier PRs.

### T3. Helper agents start with every tool

**Evidence.** I started two helpers that did almost nothing. The `general-purpose` one began with 61,713 tokens, the `explorer` one, whose
definition names three tools (Read, Grep, Glob), with 7,369. The session sweep, the archive run, `section-lookup`, `rules-check` and `ci-red-check` all run as
`general-purpose` (`agents/roles.yaml`). So a lookup of one heading costs 62,000 tokens before it starts.

There were 168 archive comments in 5.9 days (44 on 12-24), and each of the 55 orchestrators runs at least one sweep: about 265 runs a week,
each 54,000 tokens lighter at the start alone. That is at least 14 million tokens a week. Haiku is cheap, so the dollars are small.

**The stronger reason is safety.** Helpers tried calls outside their job at least five times: a message and a reminder (#182), an
interrupt of the orchestrator (#211) and two archive calls (24 December, from the task brief). All were caught, but by a filter and not by
design. A helper without the tool cannot try.

**Risk.** Low. Agent definitions may name connector tools according to the documentation; the row checks it in a real run.

### T4. Session replies are retyped by a small model

**Evidence.** 15 of 54 handovers describe it: wrong years, a wrong cost, a dropped brace, 32 of 55 replies not saved (#178). On 24 December
an archive run took 105,000 to 135,000 tokens for 15 to 20 sessions.

The replies are already on disk. My test helper called `get_session` twice, and both replies were in its transcript file under
`~/.claude/projects/`, complete and with the wrapper the scripts expect (2,470 and 2,895 characters). My own reply parsed as JSON as it was.

**Saving, estimated.** A reply is about 700 tokens to read and the same again to type. Without the typing and its extra turns a run should
drop by 25,000 to 45,000 tokens: 5 to 9 million a week over about 200 archive runs. The gain is mainly reliability, as these numbers feed
the cost rows, this report included.

**Risk.** Medium. The transcript format is not a documented interface and may change. The script must stop with an error then, and the
prompt keeps today's way as the fallback.

### T5. The merge script refuses for some seconds after a merge

**Evidence.** 16 of 54 handovers, from #164 to #215, say the same: right after a merge GitHub reports `mergeable_state` as `unknown`, the script
refuses, call it again. In the code, `only_waiting` waits only when a required check is pending too, and only with `--wait`. A lone `unknown`
always refuses.

**Proposal.** Wait up to one minute when `unknown` is the only reason, then run every check again before the merge. No check gets weaker.

### T6. The wake digest forgets older review rounds

**Evidence.** 9 of 54 handovers, last in #214 and #215. `orch_wake.py` reads comments only since `Inbox since:`, so a PR with older rounds shows as
"round 1, no round comment found" (`scripts/pr_next.py`, line 162). Orchestrators now hold that date back on purpose (#215), which makes
the digest longer.

**Proposal.** For such a PR, read its own comments once. That is one cheap call per PR.

### T7. Approved PRs go stale because they share files

**Evidence.** 20 of 54 handovers. 360 approval entries cover 311 PRs: 42 PRs needed more than one, and 39 entries are for a second or later
head. A new approval costs about $1.25, often after a re-check ($0.48), and a full CI run. M2-205 (#1376) solved it for two documents;
code files, `docs/PLAN.md` and check scripts still collide.

**Proposal.** One command that shows the overlaps and a good order before the approver starts. Handovers #191, #204, #205 and #216 each
describe doing this by hand, or forgetting it. It would also answer most of seed item 3: a PR that needs an update gets its own approval.

### T8. Small refusals that end in handwork

* `spawn_msg.py` refuses a task id over 30 characters (`TASK_ID_RE`). The open formatting row has 41 characters.
* `spawn_msg.py recheck` refuses when no finding is open, so a head that only took `main` gets a full round or a handwritten message
  (5 handovers).
* `spawn_msg.py approver` prints no message for several PRs, only the profile. This is seed item 7, still open.
* `session_sweep.py plan` refuses the whole run when one approver row has two `pr:` tags (8 handovers, last in #213).

### T9. The formatting chain has about 40 PRs left

**Evidence.** `ruff format` would still change 46 files and 12,657 lines. At about 320 lines per PR that is 40 more PRs; the 12 so far in the
rows cost $32 in session costs. I formatted a copy of all 46 files and compared the syntax trees: **no difference in any file**. A
machine can check this better than 40 reviews.

**Proposal.** About ten purely mechanical PRs with the tree comparison as their test. The guard allows at most 1,500 changed lines even with
`big-pr`, so fewer would need a decision from you on that limit. They touch many scripts and should land when few script PRs are open.
The open chunk row is dropped when M2-294 starts, so the two never run side by side.

### T10. Metrics that nobody fills or reads

* `docs/ledger/cost-ledger.txt` has no row, 12 days after it was made. All rows are only in issue comments.
* `docs/agent-metrics.csv` still holds only the first milestone.
* `verify_fails_before_push` and `ci_red_runs` are empty in all 360 implementer rows, and `handoffs` in 358.
* There is no incident row since 18 December, although the handovers describe lost state edits (#191, #195), a locked session (#217) and
  helpers that went off plan.

The metrics issue (M1-289) now does what the ledger was meant for, because it is not rotated. I see no reason to fill the ledger.

## 4. CI: measured, and already covered by rows under way

20 jobs can run at once. From 06:00Z to 18:00Z on 24 December the jobs used 10,482 minutes of the 14,400 available (73 % on average). A tenth of
the jobs waited more than 10 minutes for a runner.

| Job | Runs | Median | Total | Row under way |
|---|---|---|---|---|
| `ui` (all variants) | 82 | 30 to 35 min, max 44 of 45 allowed | 1,935 min | M2-260: three parallel parts, about 15 min |
| `guards` | 192 | 7.6 min, of which the hook tests take 6 to 9 | 1,423 min | M2-207.1: skipped when nothing they read changed |
| `unit` | 191 | 8.7 min | 1,388 min | none |
| `tasks` | 191 | 3.9 min | 713 min | M2-224: four at a time |
| `pit` (all variants) | 82 | 2 to 17 min | 797 min | M2-207.1 |
| `screenshots`, `release-smoke` | 164 | 5 min | 733 min | M2-278: skipped for documents |

I propose no new CI row. **M2-260 comes first**, since `ui` alone sets the time to merge, then M2-207.1, which frees the most runner time.
#1463 (M2-207.1) and #1471 (M2-224.2) are ready PRs, so they should go to the front of the merge order.

## 5. The seed list of 19 December

| Item | State today |
|---|---|
| 1. Spawn messages copied by hand | Done: `--short` (#1475). Its own figures: 3,400 to 5,100 characters per reviewer spawn before, about 1,590 after |
| 2. Script the archive | Mostly done (`plan`, `post`, `state` in `session_sweep.py`). The typing is left: T4 |
| 3. One refused PR blocks a batch | Open (7 handovers). The order is your rule (D1); T7 avoids the case instead of changing it |
| 4. "main moved" refusals | Partly done (M2-205, two documents). The rest: T7 |
| 5. The held-goldens loop | Solved by the patch round (7897304614); #212 describes one leftover, covered by MG7. No row |
| 6. Results that name the wrong session | A wrong name was last reported in #168, an outdated one in #201. Messaging every live worker after a handover (#187) answers it. No row |
| 7. One approver message for a batch | Open: T8 |
| 8. The orchestrator's context per wake | Under way: M2-237.2. T1 and T6 help too |

**On item 8.** The orchestrator's first check-in rose from about 19 % on 20 December to 33 % on the 23rd and 30 % on the 24th, while it hands
over at about 40 %. So a session now manages about one check-in of its own, where it managed about six on the 20th, and 11 to 13
orchestrators a day cost $150 to $167. Every point off the start is worth more than any other saving inside a wake. M2-237.2 should
therefore report its result before anyone changes the handover point.

**Fresh material of 24 December:** the sweep cost is T3 and T4, the off-plan calls T3, the long ids T8, CI section 4.

## 6. Looked at and not recommended

* **Fewer approvers.** 247 sessions cost $309. The orchestrator already writes 51 of 278 approval records itself (low-risk rule), and the
  approver is the only independent look at process files.
* **Dropping re-checks.** 280 sessions found only 18 things above nit, but they cost $0.48 each and catch bad fixes.
* **A cheaper orchestrator model.** The start size is the problem, not the model. Look again after M2-237.2 and M2-287.
* **Loosening the guard's text matches** (5 handovers). The workaround, writing the edit with the Write tool, costs little.
* **A lock on the state body** (2 lost edits, #191 and #195). `state_body.py` already refuses when the body changed since it was read, and
  no handover has named a loss since.

**Two questions for you, neither urgent:** may M2-288 start (T2), and may the empty cost ledger be retired (T10)? If yes, I suggest one small
row for the second.

## 7. Limits of this review

* The cost rows were partly copied by the helpers that T4 describes. Handovers checked samples and found them right, but single rows may be wrong.
* The six days hold unusually many sync-merge and tooling PRs, so a quieter week saves less.
* T2 compares two reviewers on the same PRs, but the second one also differs in its prompt. The overlap count is my reading of the titles.
* I could not see other sessions' transcripts, so the unused-tool list rests on a search of the process documents and the prompts.
