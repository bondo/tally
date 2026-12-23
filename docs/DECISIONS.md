# Standing owner decisions

The owner's standing rules for agents that are not yet written into the process docs or scripts, one sentence each,
with the state-issue comment ids they come from. It replaces the standing-decisions comment 7457898961 and the
`decisions` block of the state body (owner decision 7541568913 item 6). The reasoning behind each rule, and where
every older decision went, is in `docs/proposals/decision-cleanup.md`.

**How it changes:** only through a decisions-only PR that cites the new owner decision, reviewed and then approved by
the approver (7239676323 item 4). The state body's `decisions` block keeps only one-off decisions still in flight
(a single PR or task). When a rule here is written into `docs/ORCHESTRATION.md`, a prompt, `agents/roles.yaml` or a
script, the same PR removes it from this file and adds the doc to the pointer list at the end.

## Pacing and cap

* **PC1 Cap.** The orchestrator sets the worker cap for non-M1 work itself, raising and lowering it, from the daily
  pacing run (02:13 UTC, carried over at every handover): cap = ceil(((B − S)/H − O)/r), aiming at 100 % of the fixed weekly
  budget B (PC2) at the next `resetsAt`, clamped to 1..10 while weekly usage is below 90 %.
  The goal is 100 % of the weekly allowance at `resetsAt`; a projection below that means start more work (up to the cap, and rerun the
  pacing run to raise the cap by its formula), never restraint (7812833302).
  (7541568913 item 1, 7541376561, 7140524328, 7246353514; replaces every owner cap value, last 7540998101 item 1.)
* **PC2 Fixed budget.** The weekly budget B is fixed at $2,900 per week. S is read from every state issue in the
  7-day window, following the "replaces #N" chain back past `resetsAt` − 7 days, not only the newest ones. Weekly-usage readings the owner reads out
  no longer recalibrate B; they stay in the state body and its comments, not in this file. A reading only flags a
  mismatch: when it and S/B differ by 15 points or more, the orchestrator tells the owner and B stays as it is; the
  platform's `seven_day` warning is not a brake (PC5).
  (owner decision 7610874705 items 1-2 on #778, which replaces the $1,600 of 7566120962 items 1-2 on #733; replaces the calibration of 7140524328 and 7153392516 item 3.)
* **PC3 Who holds a slot.** Worker sessions hold a slot, including an implementer whose PR waits for review and an
  idle implementer on a parked bug; an implementer whose PR has passed review does not (until its PR comes back to
  it), and reviewers, approvers and the orchestrator never hold a slot. (7269473325, 7377296950, 7401925598 item 1, 7541568913 item 8; 7082584746,
  7095943127 item 3.)
* **PC4 Over the cap.** These start at once without a free slot: every ready M1 agent task (TO1), anything the owner
  asks directly to start (its PR adds its own task row), token-saving tasks, the state-rotation pointer PR, and short
  unblocking jobs the orchestrator chooses (a conflict merge, a re-check, an approver), and flaky-test fix tasks (MG8),
  each with its reason in the state body's `updated.after`. (7541568913 item 7, 7236959180, 7289099153, 7389447445 item 3,
  7797993108.)
* **PC5 Usage limits.** A 5-hour warning or any reached limit blocks new sessions, a `seven_day` warning alone does
  not, and is no reason to hold back work (7812833302); whenever usage is near a limit the orchestrator keeps a self-bound wake a few minutes after `resetsAt`.
  (7064860659, 7402172642.)

## Task order and starting work

* **TO1 M1 first.** Every M1 agent task starts as soon as the ready query lists it, over the cap.
  (7507546454, 7541177966.)
* **TO2 M2 next.** At least one M2 task runs at all times, every free non-M1 slot goes to the next M2 success-path task
  in the order of 7507409242 (M2-30 split as in 7508819997), and other non-M1 work takes a slot only when none is
  ready. (7541072627, 7541568913 item 2, 7507409242 item 1.)
* **TO3 Early burn-down.** Follow-up burn-down runs alongside the milestone: up to two batches of related open
  follow-ups at once, oldest and most severe first, about 400 changed lines each. (7454123724 item 1.)
* **TO4 Critical path.** When no other consideration applies, the orchestrator starts the ready task with the longest
  dependency chain ahead of it: the longest path of not-done tasks in `docs/tasks.toml` that transitively depend on it.
  It is a tie-break only: TO1, TO2's M2 order, TO3, the caps, the over-the-cap rules and conflicts with work in flight
  come first. (7831394474.)

## Orchestrator handover and wakes

* **HO1 Handover point.** The orchestrator hands over at 400k tokens or 80 % of its context window, whichever comes first, or
  at the hook hard stage if that is earlier, at the next batch boundary; no orchestrator runs on a 200k window. It records its
  context % at the first check-in and at handover, and the point is revisited by M1-211 once about 10 such rows exist.
  (7648145602 on #808; it replaces the 50 % of a 1M window and the 25 % of a 200k window of 7465274043, 7485531888,
  7516269384 item 1 and 7158603054 item 2.)
* **HO2 Owner-started successors.** At lineage depth 6 or more, the outgoing orchestrator posts the handover comment
  saying to start the next orchestrator with `/orchestrator`, sends the owner a push notification, and keeps running until
  the owner-started successor acks. (7258587099 item 2, 7388825967 item 4, 7488582104 item 2, 7829945878 item 4, 7292827906.)
* **HO3 Rotation timing.** The state issue rotates at a handover at which no merge is queued, and its pointer PR goes
  over the cap (PC4) and through the approver. (7246040918 item 3, 7455369791 item 4, 7472339878 item 3.) The comment limit is 500, raised from 250
  (7800520301 on #1012). The body limit is 25000 UTF-8 bytes, raised from 15000 (7862088239 on #1088): the body is mostly live session and branch rows, which a rotation carries over.
* **HO4 No compaction.** Orchestrators hand over instead of compacting and do not rely on autocompaction, until the
  platform lets us set the compaction point. (7403086226, 7403034555.)

## Reviews and approvals

* **RA1 Gated docs.** Privacy, product and design docs are not low-risk docs: their PRs go to the approver, never to
  the orchestrator's own approval record. (7434020061 item 2, 7443892009 item 3.)
* **RA2 mypy-strict ignores.** During the mypy-strict steps, `# type: ignore[no-untyped-call]  # justified: <reason>`
  is allowed only on calls into a module that is not strict yet, and each is removed when its callee becomes strict.
  (7472339878 item 1.)
* **RA3 Protected edits.** When a worker needs the owner's OK for a protected edit or push (a permission rule, a pinned
  hash, a push the classifier holds), the owner gives it directly in that worker's session, and the orchestrator never
  relays an approval. (7125484823 item 1, 7307845333, 7357315243.)
* **RA4 Script-gated low-risk records.** The orchestrator's own low-risk `batch approval:` record is only the line
  `scripts/approve_facts.py --low-risk` prints when it passes on the head, and the approver keeps process files, the
  security-rules, sync-merge and release areas, `risk:high` PRs and any PR the script fails or cannot decide; written
  into ORCHESTRATION §1.1 and §7.5, the orchestrator and approver prompts, the card and `merge_ready.py`. Dependabot bumps keep the
  7412178313 item 2 note until the owner decides.
  (7680868799; widens 7412178313 item 2.)
* **RA5 Test-only dependency.** A test-only dependency (`testImplementation` or `androidTestImplementation` with its
  version-catalog and verification-metadata entries) added in the same commit as the first test that uses it counts as
  test-first. `approve_facts.py` accepts that shape, and a compile stub (7688187519 item 1) when a later commit changes
  code. To the script, a commit with tests that edits a build file, the version catalog or the verification metadata in
  any other way is no compile stub, a harmless edit too (a new module's build file, say): that takes an RA6 exception
  (M2-174). (7804682580, extending 7688187519.)
* **RA6 Test-first exceptions.** The orchestrator, or an agent it delegates the decision to (for example the approver),
  may make an exception to the test-first rule; each exception is a one-line `decision` comment on the state issue
  naming the PR, the commit and the reason, and the approver applies an `approve_facts.py` test-first FAIL by hand for a
  recorded exception. (7873642338; first use 7873629332.)

## Merges and CI

* **MG1 Owner-task flips.** When the owner reports an owner task done, its `docs/tasks.toml` status flip lands at once
  in its own status-sync PR, never bundled with a feature PR. (7460577741.)
* **MG2 Dependency bumps.** Dependabot PRs wait for the weekly grouped worker PR and close once it merges, and action
  pin bumps may be made by an agent through review and the approver. (7446158097 item 1, 7452274390 item 3,
  7506593188 item 3.)
* **MG3 submit-gradle.** The `submit-gradle` failure (kotlin-dsl not resolved) gets one rerun per PR, and at its third
  occurrence the orchestrator files a follow-up to pin or drop that version. (7315685273 item 3.)
* **MG4 Up to date off.** "Require branches to be up to date" stays off for good, update-branch runs only when
  `merge_ready.py` refuses for another reason, and no server-side update-branch is used while one starts no CI.
  (7541568913 item 4, 7368963250 item 1, 7355829200.)
* **MG5 Subscriptions.** The orchestrator subscribes to a PR only when its merge has to wait (CI pending or a branch
  update), not when `merge_ready.py` can merge it at once. It amends the subscription part of 7457791636 item 1 and
  7289078829. (7730767085 item 2.)
* **MG6 CI re-run.** After a triage reads the failure of a required check as a flake (for example emulator timeouts
  unrelated to the diff), the orchestrator may re-run that check's failed jobs itself, once per head; a second failure on
  the same head goes to the implementer as a real bug, failing test first. No empty commits. (7759872691 item 2.)
* **MG7 Golden re-note.** After a head move by our own sessions (a main merge, update-branch, the pushed held goldens),
  accident check (c) is not a stop-and-ask: a re-check round confirms the goldens are identical or judges any change, then
  the orchestrator re-notes `golden-update` at the new head. A label without any note, or a head moved by someone else,
  still stops and asks (ORCHESTRATION 7.6 item 2). The single golden-only commit on a noted head that had no goldens is
  not a hit on the open PR while the re-check is owed (#886). (7759872691 item 3.)
* **MG8 Flaky tests.** A flaky test seen in CI gets an issue (label `bug`) at once, naming the test and the jobs and
  heads where it failed and passed on re-run; its fix task starts at the next spawn, first in order, one implementer per
  flake, outside the M2 and pacing caps; the one re-run per head (MG6) may still unblock a PR but never replaces the fix.
  (7797500111 items 1-3, confirmed by 7797993108.)

## Owner questions

* **OW1 Owner to-dos.** The orchestrator does not ask about open owner to-dos (the MO-O rows) until the owner raises
  them, and keeps them in the owner queue. (7541568913 item 3, 7530409280 item 4.)

## Metrics

* **MT1 Performance.** A performance change states its metric and carries before and after figures from the same
  setup, or says why none could be taken, and reviewers check for it. (7517126875.)
* **MT2 Trials.** Every trial names its metric and its end, and at the end the orchestrator reports the figures and
  asks the owner to keep or revert. (Derived from the pattern of 7368963250 item 1, 7506807547, 7541568913 item 5
  and 7541673061; no single comment states it.)
* **MT3 verify --fast for UI and docs.** Implementers on UI and docs tasks run `scripts/verify.sh --fast` instead of
  the full local run, for good, and record their local run times; spawn prompts for those tasks say so.
  (7541673061, ending the trial of 7506807547.)

## Misc

* **MS1 Scheduled tasks.** Spent one-off scheduled tasks are disabled with `update_trigger enabled=false`, not deleted.
  (7288334953 item 4, 7369209055.)
* **MS2 This list.** The state body's `decisions` block keeps only one-off decisions still in flight, a one-off never
  enters this file, and a standing rule enters it only through a decisions-only PR. (7541568913 item 6.)
* **MS3 Scripts over agents.** Always prefer a script over an agent when a script can do the same job more reliably.
  (owner decision 7614004730 item 1 on #778.)

## Already in the docs

Approval and merge authority, the owner-retained list and the veto (ORCHESTRATION §1.1, §7.5, `approver.md`); review
rules (§7.2, `agents/roles.yaml`, REVIEW.md); deferrals (FOLLOW-UPS.md); implementer practice (`implementer.md`);
orchestrator wakes, lease, subscriptions and lineage depth (§1.1, §5, the card); state issue shape, rotation trigger and
pruning (§3, §5.4); the Google SDK terms acceptance; `golden-update` and `big-pr` labels (§1.1); parked tasks
(`tasks.py`); the MO milestone (`docs/milestones/MO.md`); the CodeQL merge case (`merge_ready.py`); local verify skips
(`ci_scope.py`); a compile stub in the failing-test commit counts as test-first (`approve_facts.py`, 7688187519 item 1);
the dropped closing-keyword rule (7695898772 item 1: gone from the approver prompt and `approve_facts.py`); the slim state
body, with no `expects` or `checked` rows (ORCHESTRATION §3, 7714596259); the Opus orchestrator (§1 table, 7795928328);
the owner starting the successor at lineage depth 6 (§5.1 step 5, §9 F3, 7829945878 item 4; HO2). The full mapping is section 2.9 and section 3 of `docs/proposals/decision-cleanup.md`.
