# REVIEW.md: how reviews work

Reviewers are fresh Claude sessions with no authoring context. This file is the contract between
author and reviewer. Source of the process: `docs/PLAN.md` section 6.

## What the reviewer gets and does
- Every round, delta reviews included: the whole PR diff (`<base>..<head>`), the PR description, this file, `docs/PLAN.md` for
  the relevant section, and from round 2 the findings JSON of all earlier rounds. Focus on the commits since the last round:
  re-check each open finding, then review the new code and how the fixes interact with the old code.
- Run whatever proves a finding: any test, the app's JVM screenshots, or a script. Findings come with proof.
  On a draft CI skips `firebase`, `pit`, `release-smoke`, `screenshots` and `ui`: run those that bear on the change,
  and name in the review any you could not run (7956734919).
- In the security-rules, sync-merge and release areas a second reviewer (`agents/prompts/second-reviewer.md`) reviews the same round
  independently; the orchestrator merges both reports.
- **Reviewers never edit or push the PR branch.** Report only: severity, file:line, recommendation, and per finding an
  `area` and a `recommend` (`fix-now` or `defer`, see Findings format). The reviewer recommends and never decides deferral:
  the orchestrator (or the implementer in a manual loop) decides by `docs/FOLLOW-UPS.md`. The author fixes. A reviewer may use a throwaway branch or worktree to
  prove a finding; it is never pushed anywhere and is deleted afterwards.

## What to check
1. **Correctness**: logic errors, edge cases, overflow, nullability, concurrency, error handling.
2. **Security rules** (Firestore): every allow has a deny test; no path lets a non-member read or write;
   no privilege escalation; no unbounded writes.
3. **Test adequacy**: would the tests fail if the code were wrong? Look for assertions that cannot fail,
   mocks that replace the thing under test, and missing negative cases.
4. **Offline and sync**: behavior with no network, last-write-wins conflicts, listener cleanup.
5. **i18n**: no hardcoded strings; English and Danish both present; plurals use `<plurals>`.
6. **Accessibility**: touch targets, contrast, content descriptions, dark theme.
7. **Free-tier cost**: Firestore reads and writes per user action; no listeners on large collections without need.
8. **Process files and suppressions**: every `// justified:` reason is true and specific (the guard only requires 3 words); no disabled tests,
   baselines or lowered thresholds (`scripts/guards.sh` catches the mechanical cases; check intent).
9. **Scope**: one concern per PR; flag unrelated changes.
10. **Test-first** (four kinds of commit need none: ORCHESTRATION §2.0): every code change, tooling included (hooks, scripts, guards, CI checks, metrics, status line), needs
    automated tests wired into `scripts/verify.sh` and CI, including negative cases (the check must fail on bad input).
    The commit order must show the failing test first, then the fix. Flag any untested change or untested tooling
    (`major` when it is a gate or guard, otherwise `minor`; see Severity).
11. **Android guidance**: code under `app/` follows `docs/ANDROID-BEST-PRACTICES.md` (implementers too); a deviation needs a recorded decision, otherwise `minor`.
12. **Visual check (R9)**: on a PR that changes a screen, inside this review (no extra session), look at the goldens per state (light and dark, en and da),
    read each `golden-update` diff, and score every changed screen against `docs/product/rubric.md` (1 to 5 per criterion, a one-line reason each, listed in `scores`). Also write the `goldens` key (Findings format): `intended` only when every changed golden is intended, else `not_intended`.
    An agent score below 3 is a `minor` finding, never a `blocker` or `major`. Agent scores are advisory and taste stays with the owner; a disagreement with the
    owner's scores is a calibration note for the rubric, not a finding. Do not judge motion, touch feel, real-device size or density, felt speed or taste.
13. **Rules allow/deny matrix (R7)**: on a PR labelled `area:security-rules`, `area:sync-merge` or `risk:high`, check that the rules allow/deny matrix (D-2.6, `firebase/test`)
    covers each changed rule with an allow case and a deny case. A changed rule without both is a `major` finding (area `security-rules`), and a `blocker` when the missing case hides a real security hole
    (a non-member, or a member without the right, could read or write); name the rule and the missing case.
14. **Dispatchers (`:core:data` and `:app` PRs)**: until detekt 2.0 is stable and gives the Android modules type resolution (#218, tracked on M6),
    check by hand that dispatchers are injected and no `Dispatchers.IO`, `Dispatchers.Default` or `Dispatchers.Main` is hard-coded in a class
    (`docs/ANDROID-BEST-PRACTICES.md` §5); a hard-coded dispatcher is a `minor` finding. When detekt 2.0 is on, this line is removed.
15. **Performance (owner decision 7517126875, `docs/DECISIONS.md` MT1)**: a change made for performance, or one that visibly changes it, states its metric and carries before and after figures from the same setup, or says why none could be taken; a missing statement or figure is a `minor` finding.
16. **Test strategy (owner decision 7576740539, `docs/TESTING.md` sections 3 to 5)**: per finding area. The row's risk class follows `docs/TESTING.md` section 3 (a wrong class is a `minor` finding; a class A row without a test at a required level is a `major` finding). The technique for the area was applied: security-rules: decision table and elementary comparison, an allow and a deny per changed rule, with item 13; sync-merge: state transitions and the property or simulation tests; release: the system level of `release-smoke`; general UI: partitions and boundary values on inputs, goldens on the pairwise set once M2-75 is in; process: item 10's negative cases. Every new or changed test that asserts an acceptance line carries a trace tag naming a real line and its row, and a tag on a test that does not assert its line is a `minor` finding. The findings JSON does not change.
17. **Calls to outside libraries (owner decision 8150265873 on #1704, `docs/TESTING.md` section 12, which defines the terms)**: each new or changed call has a test in which it succeeds with the real library and that asserts the success (a fake of our port or of the library's classes does not count, nor does a test of a refusal only), and in every case its row in `docs/OUTSIDE-CALLS.md`, also updated when the PR changes a listed test. Where no such test is possible (real project, Play or a real account), the row says none and why, and the PR description names the call and says so.

## Severity
| Severity | Meaning | Author must |
|---|---|---|
| `blocker` | Data loss or corruption, security hole, crash on a main path, or a broken build/gate. Must not merge. | Fix |
| `major` | Wrong behavior in a realistic case, a test that cannot catch the bug it claims to, a weakened gate, an untested gate, guard or other tooling check (item 10). | Fix, or `deferred` by the decider under `docs/FOLLOW-UPS.md` §2, with no owner OK (owner decision 7325527346) |
| `minor` | Real but low-impact: edge case, unclear code that invites bugs, other untested change or missing non-critical test (item 10), an agent rubric score below 3 (item 12). | Fix (small fixes, about 30 changed lines or fewer, are always made now), mark `disputed` with a reason, or `deferred` per `docs/FOLLOW-UPS.md` with an issue link (see Loop and cap) |
| `nit` | Style, naming, wording, taste. | Optional, or `deferred` per `docs/FOLLOW-UPS.md` |

When unsure between two levels, choose the lower and say why. Do not pad: no findings is a valid result.
Every finding must be checkable: cite file and line, and describe the failing input or scenario.

## Findings format
Post one PR comment (or write one file for local reviews) containing a fenced `json` block:

```json
{
  "round": 1,
  "reviewed_range": "<base>..<head>",
  "counted_lines": 412,
  "findings": [
    {
      "id": "R1-01",
      "severity": "major",
      "file": "path/File.kt",
      "line": 42,
      "title": "Short statement of the defect",
      "detail": "Failing scenario: input, expected, actual.",
      "recommendation": "What to change.",
      "status": "open",
      "area": "general",
      "recommend": "fix-now",
      "recommend_reason": "",
      "verified": "confirmed"
    }
  ],
  "goldens": {"verdict": "intended", "files": ["ListsScreen_light_en.png"]},
  "verdict": "changes_requested"
}
```

- IDs are `R<round>-<nn>` (reviewer), `S<round>-<nn>` (second reviewer, never `R`: it runs in the same round, so a shared prefix would collide)
  and `D<round>-<nn>` (design-review rounds, `docs/ORCHESTRATION.md` 8.5). They are stable; a finding keeps its ID in later rounds. When the repository has
  earlier review rounds recorded in commit messages or comments, continue the numbering from the last used.
- `verified`: required for every `blocker` and `major`, left out for minor and nit. `confirmed` or `not reproduced`, taken from the answer of a verifier
  subagent (`agents/prompts/verifier.md`) that gets the finding and the code, never the reviewer's reasoning. A `not reproduced` finding is reported as such,
  never as `confirmed`, and does not block: the verdict, the cap and the loop count only findings that are confirmed (minor and nit need no verification).
- `counted_lines` (the primary reviewer's round 1 requires it, later rounds and other reviewers may restate it; M1-260, owner decision 7861818371 item 2 on #1088): the counted PR size, the number
  `python3 -I scripts/pr_size.py --head <head sha>` prints (the CI guard's pathspec, the one `scripts/approve_facts.py` item 3 uses). Above 500 the verdict is `changes_requested` with a `process` finding to split the PR,
  unless the PR carries the `big-pr` label with its record (ORCHESTRATION §1.1; approve_facts item 3 passes it too): then the block says `"big_pr": true` and may be `ready_nits_only`.
  `scripts/review_block.py check` refuses `ready_nits_only` above 500 without `big_pr: true`, and a `big_pr` that is not true or false.
- `scores` (UI PRs, item 12; design reviews too): a list of `{screen, criterion, score, reason}`, left out when no screen changed.
- `goldens` (a PR that changes screenshot goldens, item 12; left out otherwise): `{verdict, files}`, with `verdict` `intended` or `not_intended` and `files` the golden file names
  you judged (no spaces, commas or brackets). Any `not_intended` of the round wins. A malformed `goldens` is read as unparsed, never as intended. The orchestrator
  reads it as the `goldens=` part of the `## PR results` line for the `golden-update` note (M1-256).
- `area`: `security-rules | sync-merge | release | process | general`. Use the first three whenever the finding concerns Firestore
  rules and their tests, offline/last-write-wins merge, or the release workflow (deferred like any other finding, with no owner OK, owner decision 7325527346; `docs/FOLLOW-UPS.md`).
- `recommend` (the reviewer's advice, never a decision): `fix-now`, or `defer` (only for `minor`/`nit`, see below; blockers and majors are always `fix-now`).
  `recommend_reason` is one line, required for `defer`. The decider (orchestrator, or the implementer in a manual loop) may still say fix-now.
- `status`: `open | fixed | disputed | withdrawn | deferred` (`deferred` = moved to a follow-up issue by the decider, who links it). The reviewer sets `fixed` or `withdrawn` after checking;
  the author may set `disputed` with a reason in the PR, never `fixed`.
- `verdict`: `changes_requested`, or `ready_nits_only` when nothing above `nit` is open, or every remaining minor is deferred.
  `ready_deferred` and `cap_reached` are set by the decider, never by the reviewer.

## Loop and cap
1. The author (one implementer holds the branch across rounds; a fix round goes to a fresh implementer from `handoff/<branch>.md` when the running one is above 30% context, `docs/ORCHESTRATION.md` §7.2) fixes everything above `nit` and every `minor` whose fix is small
   (about 30 changed lines or fewer), or disputes with a reason, and pushes every turn.
2. A new reviewer session runs the next round, with the whole PR diff.
3. When only nits or deferred findings remain the reviewer posts `ready_nits_only`; the orchestrator then marks the PR READY and the orchestrator squash-merges it (an owner-only PR waits for the approver's `batch approval:` record (the owner's own only for the owner-retained list, `docs/ORCHESTRATION.md` §1.1); `docs/ORCHESTRATION.md` §7.5).
   Deferral: once no blocker or major is open, a `minor` whose fix is larger than about 30 changed lines or outside the PR's scope, and a `nit` the decider judges worth tracking, may be deferred
   to follow-up issues instead of another round, by the rules and issue template of `docs/FOLLOW-UPS.md` (one issue per deferred finding: title, file:line, scenario; linked in the PR and its review table).
   Blockers are never deferred; majors and protected areas are decided by §2's other conditions, with no owner OK (owner decision 7325527346). If every finding above `nit` was deferred and no commit
   followed the reviewed range, the decider accepts the PR without another round (`ready_deferred`, `accepted:` comment): the signal to mark the PR READY.
4. **Maximum 4 rounds per batch** (a one-batch PR: per PR; `docs/ORCHESTRATION.md` 6.2). The cap and the "only nits remain" test count only unresolved, non-deferred findings.
   If round 4 still has open findings above `nit` (deferred findings do not count), **one escalation reviewer per PR** (Opus, max effort,
   `agents/prompts/escalation-reviewer.md`, started by the orchestrator) reads the whole thread and decides `fix`, `split` or `owner`:
   - `fix`: the author fixes, and one more fresh round (round 5) reviews. Anything above `nit` still open after it goes to the owner.
   - `split`: the work moves to a new PR from `main` that takes `main` in with merge commits, never a rebase or force-push.
   - `owner`: taste or scope questions, which the escalation reviewer decides itself, per finding `fix` or `drop` (owner decision, #15 comment 7075812943).
   A per-finding `fix` gets the same one fresh round 5 as a `fix` ruling (anything above nit still open after it goes to the owner).
   A dropped finding becomes `withdrawn` (ruling `drop`, citing the escalation comment) in the next round's JSON. No finding is left open for the owner.
   There is no second escalation, and no commit lands unreviewed: a commit after a round gets a delta review.
5. Disputes: the reviewer either withdraws or restates with new evidence. If it is still disputed, the escalation reviewer rules with both arguments in front of it
   (this uses the PR's one escalation); taste or scope is decided by it too.
6. **Token rules** (owner decision, #15 comment 7070278995; the rules are in `docs/ORCHESTRATION.md` §7.2.3): a `ready_nits_only` verdict is final, its nits are accepted with no fix round, no re-review and no follow-up issue; a re-check of a small fix-only or docs-only commit, or of a head that only took `main`, is a Sonnet medium reviewer (`recheck-reviewer`), not a full round; on guard hardening PRs the second round that reports new bypass forms ends the PR.
