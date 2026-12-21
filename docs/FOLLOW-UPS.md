# Follow-ups: deferring minor review findings

Purpose: let a PR be accepted while only minor issues remain, without losing them. A finding that is
real but not worth blocking the merge becomes a **follow-up**: a GitHub issue that a milestone
burn-down task must clear before the milestone closes.

Canonical for this process. `docs/ORCHESTRATION.md` links here; `REVIEW.md` and the role prompts are
aligned to it by task M0-11 (section 8, delivered). This file wins where they still disagree.

## 1. Design, and what changed from the first proposal

A follow-up is an issue labelled `follow-up` (section 7), filed from a fixed body template, tied to
a milestone by a `target:<Mx>` label. The burn-down is a task `Mx-FU` in `docs/tasks.toml`.

Adjustments made while evaluating the first proposal:

| Problem found | Adjustment |
|---|---|
| A hand-written burn-down task goes stale: a planner adds a task and forgets to add it to the burn-down's `depends_on`, so the burn-down could run before the milestone's work is finished. | `scripts/tasks.py` makes the dependency implicit (owner decision 7242447401 item 2 on #399): every milestone with non-owner tasks has exactly one `Mx-FU`, assigned to `implementer`, and `tasks.py` treats it as depending on **every** other non-owner task of that milestone, so there is no list to keep current. `validate` enforces the rest. Later milestones depend on `milestone:Mx`, which includes `Mx-FU`, so the ready query cannot start them early. |
| "Security-rules / sync-merge / release findings are never deferred" needs a machine-readable tag, or it depends on the orchestrator's memory. | Reviewers tag each finding with `area` (section 5). The follow-up issue carries `area:*` and, for a major or a protected area, the `owner-ok` label (it records owner decision 7325527346, not an owner comment). `tasks.py drift` flags violations (blocker; major or protected area without `owner-ok`; missing severity/target). |
| A burn-down inside the last PR of a milestone is the PR being merged, so deferring into it defers nothing. | A finding is deferred to the earliest milestone that still has a **later feature PR** (section 3). Findings from PR #16 (M0's last PR, merged after #1) target `M1`. |
| Deferral with no limit becomes a dumping ground. | Prefer fixing when the fix is small (section 2). There is no cap on open deferral follow-ups (owner decision 7325454068, which dropped the limit of 8 per milestone); `Mx-FU` depends on every task of its milestone, so it cannot start early, and the follow-up labels, the burn-down and the follow-up count on the state issue stay. |
| The reviewer's verdict (`ready_nits_only`) was computed before the deferral decision. | `deferred` is a finding status set by the decider (not the reviewer). The verdict counts only unresolved, non-deferred findings, and the next round re-checks every deferral (section 4). |

## 2. Eligibility (the rules)

Open means status `open` (not `fixed`, `withdrawn`, `disputed` with the reviewer withdrawing, or `deferred`).

| Finding | Deferral |
|---|---|
| `nit` | Allowed once no `blocker` or `major` finding is open on the PR. Usually just accepted as a nit with no issue (ORCHESTRATION §7.2.3 item 1); the decider defers it only when it judges it worth tracking. |
| `minor` | Allowed once no `blocker` or `major` finding is open on the PR, and the conditions below hold. |
| `major` | Allowed when the conditions below hold, with no owner OK (owner decision 7325527346); the issue carries the `owner-ok` label. |
| `blocker` | Never. |
| Any severity, `area` is `security-rules`, `sync-merge` or `release`, **or** the PR's task is `risk = "high"` | Decided by its severity's row, with no owner OK (owner decision 7325527346); a `blocker` is still never deferred; the issue carries the `owner-ok` label. |

A minor or a major may be deferred only if all of these hold:
* The PR's own acceptance criteria and its tests do not depend on the fix (such a test is a `major`, and the PR's tests depend on its fix, so it is not deferrable).
* The fix is not small: more than about 30 changed lines, or it touches files outside the PR's scope.
  Small fixes are made now; follow-ups are for work that costs more than it is worth in this PR.
* The finding is not a regression introduced by this PR in code that already worked.

Deferral never changes severity. A deferred finding keeps its ID and severity.

**Repo-wide reviews (owner decision, #15 comment 7003661679):** there is no cap since owner decision 7325454068; the follow-up count on the state issue counts every follow-up deferred from an individual PR
review, whatever its body looks like (older issues have no `Source:` line). Only issues that a repo-wide (programme) review filed, such as the
`Repo review (...)` issues under #65, do not count. At M1 planning the planner sorts every
`target:M1` issue into: before the first M1 code, during M1, move to M2 or later, or close. `tasks.py followups` counts every follow-up issue today, so
subtract the repo-wide review issues by hand (no label tells them apart).

## 3. Target milestone

`target:<Mx>` names the milestone whose burn-down must clear the issue. Pick the earliest milestone that
still has a **feature PR** (not its own `Mx-FU` burn-down PR) to come after the one being reviewed, and prefer the one
whose code the fix touches. Examples: a finding from M1 PR 2 of 3 targets `M1`; one from the last M1 feature PR
targets `M2` (the `M1-FU` PR is too late and too small to take new work); one from PR #16 (M0's last PR, merged after #1) targets `M1`;
one from PR #1 (PR #16 still follows) targets `M0`. `M0.5` is design-only, so code follow-ups never target it.

## 4. Who decides, and how a round ends

* **Reviewers recommend, never decide.** Each finding carries `recommend: fix-now | defer` (section 5).
* **The orchestrator decides** by applying section 2 mechanically to the recommendation, the finding's
  severity and `area`, and the open-finding list. It records the decision (section 6) and files the issue.
  If no orchestrator session is active (a manually run loop), the implementer decides by the same rules.
  Reviewers and implementers never decide for their own findings or work alone; no deferral needs owner OK any more
  (owner decisions 7325454068 and 7325527346), and any other owner question goes in `needs_owner` of their `WORKER-RESULT`.
* `recommend: defer` is advice. The decider may still say fix-now. A fix-now recommendation on a
  `major` can be turned into a deferral by the decider under section 2 (owner decision 7325527346), and on a `blocker` never.

Round flow with deferral:
1. Reviewer posts the round with recommendations.
2. Decider fixes, defers, or disputes each finding (disputes as in `REVIEW.md`).
3. If every finding above `nit` was deferred and no commit followed the reviewed range, the PR is accepted
   **without another review round**: nothing unreviewed exists. The orchestrator sets the round's verdict to
   `ready_deferred` (round row, PR table) and posts `accepted: all findings above nit deferred (#a, #b)`; that is the
   signal to mark the PR READY (the orchestrator merges it; an owner-only PR waits for the approver's `batch approval:` record, `ORCHESTRATION.md` §7.5). Post the `accepted:` comment on the PR (copy it to the state issue when wanted): `round_rows.py` reads the PR's comments only, so an `accepted:` posted only on the state issue shows no `ready_deferred`. An implementer deciding without an orchestrator posts the same `accepted:` comment on the PR, with the
   round row (verdict `ready_deferred`) as a `metrics:round` block inside it; it writes nothing to the state issue, and the
   next orchestrator copies the row into the log. If this happens in round 4, `ready_deferred` takes precedence over `cap_reached`. If any fix was committed, `reviewed_through`
   rules apply (`ORCHESTRATION.md` §7.2) and the next round runs as usual. Deferrals are re-checked when the
   approver approves an owner-only PR (PR review table, `Deferred` column; in a manual loop, from the decision and `accepted:` PR comments, since nobody refreshes the table) and by the next round if one happens.
4. The **4-round cap** and the **"only nits remain"** test count only unresolved, non-deferred findings.
   Deferred findings are listed in the report to the owner but do not hold a round open.
5. A deferral that violates section 2, or lacks the issue or decision record, is a finding itself
   (`major`, tagged `area: process`) in the next round, and the finding returns to `open`.

## 5. Reviewer report format change

Each finding in the `REVIEW.md` JSON block gains three fields (existing fields are unchanged):

```json
{
  "id": "R9-03",
  "severity": "minor",
  "file": "scripts/tasks.py",
  "line": 120,
  "title": "…",
  "detail": "Failing scenario: …",
  "status": "open",
  "area": "general",
  "recommend": "defer",
  "recommend_reason": "Cosmetic edge case, not covered by the acceptance criteria; fix is ~40 lines in another module."
}
```

* `area`: `security-rules | sync-merge | release | process | general`. Use the first three whenever the
  finding concerns Firestore rules and their tests, offline/last-write-wins merge, or the release workflow.
* `recommend`: `fix-now | defer`. Blockers and majors are always `fix-now`. `recommend_reason` is one line, required
  for `defer`.
* `status` gains `deferred`. Only the decider sets it, and only together with the issue link in the PR.
* The reviewer's `verdict` keeps its two values (`ready_deferred` and `cap_reached` are set by the decider, section 4: the orchestrator, or the implementer in a manual loop through its PR comment). `ready_nits_only` means: nothing above `nit` is **open**, where `deferred`
  findings are not open. A reviewer who sees a deferred finding re-checks only that the record is complete
  and section 2 is respected; if it is, the finding is not counted against the verdict.
* The round row (`ORCHESTRATION.md` §6.2) gets a `deferred` column.

The reviewer's rule of thumb for `defer`: the defect is real, has a clear scope of its own, is not
needed for this PR's behaviour to be correct, and the fix would add noticeable size or risk to this PR.
When in doubt: `fix-now`.

## 6. Where the decision is recorded

1. **Findings comment** stays the reviewer's source (never edited by others). The decider's decision goes in a
   `decision` log comment on the state issue (`defer R9-03 → #52, owner-ok label: no`); an implementer deciding
   without an active orchestrator posts it as a PR comment instead (the only case where a non-orchestrator
   writes this record). A decision comment that lists deferrals of one PR opens with `decision: deferrals of #N` and the `defer R9-03 -> #52` lines below it;
   `approve_facts.py` counts those lines for PR N only (finding ids repeat across PRs, #917).
2. **PR review table** (a view: refreshed at batch close, and no later than when the PR is declared ready): one row per round, columns
   `Round | Blocker | Major | Minor | Nit | Deferred | Verdict`, plus a **Deferred** list under it:
   `R9-03 minor → #52 (target M1)`.
3. **The follow-up issue** names the finding ID, PR, round and reason (section 7), and the finding's
   status in the PR becomes `deferred` with that issue number.
4. **State issue**: the `Follow-ups` line shows open counts by severity (from `tasks.py followups`).

## 7. The issue

Issue title: `Follow-up from PR #<n>: <finding title>` (the form in use) or `[follow-up] <finding title>`; a standing item is `Track: <what>`, a finding of a repo-wide review is `Repo review (<aspect>): <finding title>`. Labels (created once by task M0-O10; the orchestrator
checks they exist before the first filing and creates a missing label with `gh api`. It files with all labels in the same call and on **every** filing checks that the returned issue carries every
label (the API can drop labels silently, e.g. without push access). If any is still missing it closes that issue, keeps the finding
`open` (fix-now, or ask the owner), stops deferring and asks the owner):

| Label | Meaning |
|---|---|
| `follow-up` | Marks the issue. Always present |
| `severity:nit`, `severity:minor`, `severity:major` | The finding's severity (`severity:blocker` exists only so a mistake is visible in drift) |
| `target:M1` … | Milestone whose burn-down clears it |
| `area:security-rules`, `area:sync-merge`, `area:release` | Only when the finding has that area |
| `owner-ok` | Set on a major or protected-area deferral; records owner decision 7325527346 (no owner comment is needed) |

Body template (copy exactly; `.github/` is a protected path, so it is mirrored in
`.github/ISSUE_TEMPLATE/follow-up.md` (M0-11; `scripts/hooks/test_wiring.py` checks its fields), section 8):

```markdown
**Finding:** R9-03 (<severity>, area: <general|security-rules|sync-merge|release|process>)
**Where:** `path/File.kt:42`
**Source:** PR #<n>, review round <R>, batch <id>
**Problem:** <the reviewer's title and failing scenario, copied from the findings comment>
**Why deferred:** <which part of docs/FOLLOW-UPS.md section 2 applies; the reviewer's recommend_reason>
**Suggested fix:** <one paragraph; files and the shape of the change>
**Burn down in:** <Mx> (the milestone's `Mx-FU` task must close this or re-defer it)
**Owner OK:** <"not required", or "owner decision 7325527346" for a major or a protected area>
**Decided by:** <orchestrator or implementer session id>
```

Closing: the fixing PR may say `see #<n>` (a closing keyword is allowed; owner decision 7695898772 item 1), and the orchestrator closes the follow-up as completed after the merge (owner decision 7315685273 item 2). Since M1-271 `scripts/merge_ready.py` does that close itself, right after the squash merge, because the manual close was skipped (58 fixed follow-ups stayed open): the orchestrator closes by hand only an issue that the script reported as not closed. It closes each issue the PR body names as `Closes #<n>`, `Fixes #<n>` or `Resolves #<n>` or with `see #<n>` on a line of its own (a `see #<n>` inside a sentence does not count), when that issue is open and labelled `follow-up`; a closed issue, a pull request, an issue without the label, an `[owner]`-titled issue and a reference to another repository (`owner/repo#<n>`) are left alone. GitHub's own auto-close of linked issues is off in this repository on purpose (earlier slip-ups), so this narrow close replaces the manual step and nothing else closes an issue on merge. It posts a one-line comment naming the PR and the merge commit and reports each close on stdout; a failure prints a `warning:` line on stderr and never fails the merge, and then the orchestrator closes that issue by hand. The wake digest's Drift section lists any open follow-up that a PR merged since `Inbox since:` names this way, so a missed close shows at the next wake. Re-deferral to a later milestone changes the `target:` label (no owner OK, owner decision 7325527346); a follow-up older than one milestone is reported to the owner.

## 8. Burn-down, queries, state, and files for M0-11

**Burn-down task `Mx-FU`** (in `docs/tasks.toml`, enforced by `tasks.py validate`): an implementer task that
runs after all of the milestone's work: `tasks.py` treats it as depending on **every other non-owner task of its
milestone** (parked ones excepted, owner decision 7436163716 on #582) without a `depends_on` entry for each (owner decision 7242447401 item 2 on #399; the explicit list made every
PR that adds a task edit the same `Mx-FU` line, so parallel PRs conflicted there). Its own `depends_on` keeps only what is not
implied (owner tasks, tasks of other milestones, `milestone:` entries); `validate` rejects an entry naming a non-owner task of its own
milestone as redundant. Owner tasks are never implied. Done means every issue labelled `target:Mx` is closed or has been
re-targeted. It is a normal PR (one concern, small), which may be empty when no follow-up exists:
then it only sets `status = "done"`. It also reviews every open Dependabot alert (`docs/SECURITY.md` §1 item 2). The milestone's merge/close task depends on it.

**Ready query** (`ORCHESTRATION.md` §4.3): add a third file and pass it as `--followups`:

```bash
gh api -X GET search/issues -f q='repo:bondo/tally is:issue is:open label:follow-up' -f per_page=100 \
  --jq '{items: [.items[] | {number, title, state, labels: [.labels[].name]}]}' > "$T/followups.json"
python3 -I "$T/tasks.py" … --followups "$T/followups.json" ready
```

`ready` then prints `open follow-ups: N (blocker 0, major 0, minor 2, nit 1)` and annotates the ready `Mx-FU` line
with its milestone's own count. `tasks.py followups` lists them by severity; `drift` adds label violations and
"burn-down already done or dropped but issues still target it", and more than one `severity:`/`target:` label on an issue. `--json` output of `ready` is unchanged.

**State issue**: one line `Follow-ups: <summary from tasks.py followups>` (template updated in `orchestrator-state.md`).

**Protected files for task M0-11** (a `LISTICLES_TASK=tooling` session; delivered by M0-11, except that the PreToolUse guard already allowed the read-only mentions below, so it needed no change, only regression tests):

| File | Change |
|---|---|
| `REVIEW.md` | Findings format: add `area`, `recommend`, `recommend_reason` and the `deferred` status (section 5). Severity table: minor/nit "Fix, or defer per `docs/FOLLOW-UPS.md`". Loop and cap: the cap and the "only nits remain" test count unresolved non-deferred findings; the reviewer recommends and never decides; the `ready_deferred` acceptance path (section 4 step 3) as a second signal to merge |
| `agents/prompts/reviewer.md` | Tag every finding with `area` and `recommend`; re-check deferral records; never decide |
| `agents/prompts/orchestrator.md`, `agents/prompts/implementer.md` | Orchestrator applies section 2 and files the issue; implementer proposes in `WORKER-RESULT` and fixes everything not deferred; neither defers majors or protected areas alone |
| `.github/ISSUE_TEMPLATE/follow-up.md` (new) | Section 7 body, with front matter `labels: follow-up` |
| `.github/pull_request_template.md` | Review table gets the `Deferred` column and a "Deferred follow-ups" list |
| `.github/workflows/*` (CI) | Run `scripts/tasks.py validate` and `scripts/test_tasks.py` (already in M0-10); burn-down checks run inside `validate` |
| `.github/CODEOWNERS` | `docs/FOLLOW-UPS.md` is a process doc: owner reviews it |
| `scripts/guards.sh` / `scripts/hooks/pretooluse_guard.py` | Nothing required. Note: the PreToolUse guard also blocks read-only commands that merely **mention** a protected path (`ls .github`, `wc -l REVIEW.md`); consider matching only writing commands |

## 9. Failure modes

| Failure | Mitigation |
|---|---|
| Deferral used to dodge a fix | Section 2 size and acceptance-criteria tests; reviewers re-check deferrals; no cap on open deferrals (owner decision 7325454068), so the burn-down and the state count are what keep them in view |
| A follow-up is forgotten | `Mx-FU` is a dependency of everything later; `drift` flags open issues targeting a done or dropped burn-down |
| Protected area slips through | Reviewer `area` tag, `owner-ok` label (owner decision 7325527346), `drift` check, PR task `risk = "high"` check by the orchestrator |
| Labels missing, so issues are unqueryable | Owner task M0-O10; `drift` reports follow-ups lacking `severity:`/`target:` (only works for issues that carry the `follow-up` label, so the orchestrator creates them with all labels in one call) |
| Search API lag hides a just-filed issue | Re-run the query; the orchestrator also holds the number in its decision comment |
