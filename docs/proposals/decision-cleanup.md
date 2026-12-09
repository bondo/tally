# Proposal: simplify the standing owner decisions

Status: record. The owner answered the open questions in decision 7541568913 (and changed pacing in 7541376561); the
accepted list is `docs/DECISIONS.md`, which differs from section 2 where those answers say so. This file stays as the
record of where every older decision went (sections 2.9 and 3).

**Numbering:** sections 2 and 3 use the proposal's rule ids. In `docs/DECISIONS.md`: PC1 (owner cap) is dropped
(7541568913 item 1), so its cap-value rows are superseded; PC2 → PC1; PC3 → PC2; PC4 → PC3; PC5 and TO4 → PC4;
PC6 → PC5; MS2 (Claude Ship) is dropped (item 9) and MS2 is now "This list"; MT3 is new (7541673061). Other ids keep
their number.

## 1. Summary

**Now:** 173 decision comments are in play, spread over three places:

* 126 in the full standing-decisions list (comment 7457898961 on #640);
* 33 more in the `decisions` block of the state issue #733 (45 entries; 11 repeat the full list, 1 points to it);
* 14 newer `decision` comments on #663, #720 and #733 that neither list carried when this was written (7464100750,
  7464811771, 7464823962, 7466630487, 7486787483, 7488018289, 7488933223, 7507297222, 7522674524, 7524526462,
  7538699994, 7539074418, 7541171035, 7541376561).

Most are not standing rules (section 3): 68 are finished one-offs (a PR approved, a task started), 31 are already in
the process docs or scripts, 21 were replaced by a later decision, and 7 belong to a task still in flight. The other
46 fold into 26 rules (as proposed; the owner's answers then superseded 3 of
them, 7132318359, 7521374760 and 7540998101, and `docs/DECISIONS.md` has 25 rules).

**After:** one list of **26 rules in 8 topics** (section 2), one plain sentence each, replacing the full list and the
block. Everything else is in the docs (section 2.9 says where) or on its task row or PR.

**Main simplifications:**

1. **Values out, rules in.** Today 20 comments each set a new worker cap and 11 record a weekly-usage reading. The list
   keeps one rule for each ("the owner cap applies; today 4", "a reading recalibrates B"); the current values live in
   the state body.
2. **One rule for "over the cap".** Fourteen decisions each let some work start without a free slot (M1 tasks,
   token-saving tasks, rotation pointer PRs, orchestrator unblocking jobs, owner-asked work). PC5 lists them at once.
3. **One handover rule.** Fourteen comments moved the orchestrator handover point (35 → 50 → 30 → 50 → 30 → 50 %).
   HO1 states today's 50 % once.
4. **Task order in two sentences** (TO1, TO2) instead of seven decisions over two days that amend each other.
5. **One-off decisions stay in their comment.** A decision about one PR or one task (approve #N, fix R6-02, try another
   PIT version) is recorded on that PR or task row and never enters the standing list.
6. **Written-down rules leave the list.** Once a decision is in the process docs or a script, that is the source (31).

## 2. Proposed list

Each rule: one sentence, then the comment ids it replaces. "In code" names the file that already enforces it.

### 2.1 Pacing and cap

* **PC1 Owner cap.** Non-M1 work runs under the owner's worker cap, today 4; a new owner cap replaces the previous one
  and its value is kept in the state body, not in this list.
  Replaces 7095943127 i3, 7269468997, 7335516468 i2, 7340582325 i2, 7359140030 i3, 7401925598 i1, 7403202708 i2,
  7434020061 i3, 7435330750, 7443892009 i4, 7454123724 i2, 7464811771, 7472339878 i2, 7472521797, 7488582104 i1,
  7495806605 i1, 7506593188 i1, 7521374760, 7530409280 i2, 7540998101 i1.
* **PC2 Pacing guide.** A daily pacing run (02:13 UTC, carried over at every handover) computes a guide cap
  ceil(((B − S)/H − O)/r), aiming at 100 % of the weekly budget at the next `resetsAt`, clamped to 1..10 while weekly
  usage is below 90 %; the guide is reported next to the owner cap, and the owner cap applies when it is higher (see
  open question 1). In code: `scripts/agent_metrics.py pacing` (still the 90 % / last-24 h form until changed).
  Replaces 7140524328, 7153392516 i3, 7246353514, 7541376561 (which replaced 7159312200, 7403948285, 7412055444).
* **PC3 Weekly readings.** Each weekly-usage percentage the owner reads out recalibrates B (B ≈ S / reading) at the next
  pacing run; the reading goes into the state body, not into this list.
  Replaces 7301488046 i4, 7389447445 i1, 7443892009 i2, 7446158097 i2, 7452274390 i4, 7453628849 i1, 7460627820 i2,
  7488018289 i2, 7495806605 i2, 7516269384 i4, 7530409280 i1.
* **PC4 Who holds a slot.** Worker sessions hold a slot, including an implementer whose PR waits for review; one whose
  PR has passed review does not, and reviewers, approvers and the orchestrator never do (7082584746, 7095943127 i3).
  Replaces 7269473325, 7401925598 i1 (with 7377296950, which it cites).
* **PC5 Over the cap.** These start without a free slot: every ready M1 agent task (TO1), token-saving tasks, the
  state-rotation pointer PR, work the owner asks for directly (TO4), and short unblocking jobs the orchestrator chooses
  (a conflict merge, a re-check, an approver), each with its reason in the state body's `updated.after`.
  Replaces 7236959180, 7289099153, 7389447445 i3; generalizes the one-off extra slots of 7161205359, 7165192396,
  7165218915, 7236945029 i1, 7276637780, 7336744983, 7355439423 i2, 7464932794, 7465101259, 7488018289 i4, 7488933223 i1.
* **PC6 Usage limits.** A 5-hour warning or any reached limit blocks new sessions, a `seven_day` warning alone does not,
  and whenever usage is near a limit the orchestrator keeps a self-bound wake a few minutes after `resetsAt`.
  Replaces 7064860659, 7402172642 (the reset wake is partly in ORCHESTRATION §7.7).

### 2.2 Task order and starting work

* **TO1 M1 first.** Every M1 agent task starts as soon as the ready query lists it, over the cap.
  Replaces 7507486489, 7507546454, 7541177966 (which corrects 7541171035).
* **TO2 M2 always moving.** At least one M2 task runs at all times; free non-M1 slots go to the M2 success path in the
  order of 7507409242 (M2-30 split as in 7508819997), and other non-M1 work takes a slot only when no success-path task
  is ready (see open question 2).
  Replaces 7507297222, 7507409242 i1, 7541072627.
* **TO3 Early burn-down.** Follow-up burn-down runs alongside the milestone: up to two batches of related open
  follow-ups at once, oldest and most severe first, about 400 changed lines each.
  Replaces 7454123724 i1.
* **TO4 Owner-asked work.** A task the owner asks for directly starts at once, outside the ready query, and its PR adds
  its own task row.
  Generalizes 7246040918 i1, 7301712027 i2, 7352122080, 7403948285, 7436548042, 7464932794, 7488933223 i1, 7522944997.

### 2.3 Orchestrator handover and wakes

* **HO1 Handover point.** The orchestrator hands over at about 50 % of a 1M window (25 % of a 200k window) at the next
  batch boundary, records its context % at the first check-in and at handover, and the point is revisited by M1-211
  once about 10 such rows exist.
  Replaces 7153510972 i6, 7158603054 i2, 7171186507, 7239676323 i5, 7254118509 i2, 7269544123, 7310852781 i2,
  7340582325 i3, 7457791636 i1 (30 % part), 7465274043, 7485531888, 7506593188 i2, 7516269384 i1, 7530409280 i3.
* **HO2 Owner-started successors.** At lineage depth 6 or more (`get_session` on the orchestrator's own session), the
  outgoing orchestrator posts the handover comment with the bootstrap prompt, sends the owner a push notification, and
  keeps running until the owner-started successor acks.
  Replaces 7258587099 i2, 7488582104 i2, 7345203284 i1; adds to 7292827906 (in the docs).
* **HO3 Rotation timing.** The state issue rotates at a handover at which no merge is queued; the pointer PR goes over
  the cap (PC5) and through the approver.
  Replaces 7246040918 i3, 7455369791 i4, 7472339878 i3, 7389447445 i2; the trigger itself (milestone end, about 250
  comments or 15 KB) is already ORCHESTRATION §5.4 (7076313976).
* **HO4 No compaction.** Orchestrators hand over instead of compacting, and do not rely on autocompaction; revisit only
  if the platform lets us set the compaction point.
  Replaces 7402736223, 7402833875, 7403034555, 7403086226.

### 2.4 Reviews and approvals

* **RA1 Gated docs.** Privacy, product and design docs are not "low-risk docs": their PRs go to the approver, never to
  the orchestrator's own approval record.
  Replaces 7434020061 i2, 7443892009 i3 (narrows 7412178313 i2, which is in the docs).
* **RA2 mypy-strict ignores.** During the mypy-strict steps, `# type: ignore[no-untyped-call]  # justified: <reason>`
  is allowed only on calls into a module that is not strict yet, and each is removed when its callee becomes strict.
  Replaces 7472339878 i1.
* **RA3 Protected edits.** When a worker needs the owner's OK for a protected edit or push (a permission rule, a pinned
  hash, a push the classifier holds), the owner gives it directly in that worker's session; the orchestrator never
  relays an approval.
  Generalizes 7125484823 i1, 7307845333, 7357315243.

### 2.5 Merges and CI

* **MG1 Owner-task flips.** When the owner reports an owner task done, its `docs/tasks.toml` status flip lands at once
  in its own status-sync PR, never bundled with a feature PR.
  Replaces 7460577741.
* **MG2 Dependency bumps.** Dependabot PRs wait for the weekly grouped worker PR and close once it merges; action pin
  bumps may be made by an agent through review and the approver.
  Replaces 7258587099 i3, 7446158097 i1, 7452274390 i3, 7506593188 i3.
* **MG3 submit-gradle.** The `submit-gradle` failure (kotlin-dsl not resolved) gets one rerun per PR; at its third
  occurrence the orchestrator files a follow-up to pin or drop that version.
  Replaces 7315685273 i3.
* **MG4 Up-to-date trial.** "Require branches to be up to date" stays off for the trial; update-branch runs only when
  `merge_ready.py` refuses for another reason, and no server-side update-branch is used while it starts no CI.
  Replaces 7368963250 i1, 7355829200 (see open question 4).

### 2.6 Owner questions

* **OW1 Owner to-dos.** The orchestrator does not ask about open owner to-dos (the MO-O rows) until the owner raises
  them; it keeps them in the owner queue.
  Replaces 7530409280 i4, 7453628849 i3, 7389447445 i4 (see open question 3).

### 2.7 Metrics

* **MT1 Performance.** A performance change states its metric and carries before and after figures from the same
  setup, or says why none could be taken; reviewers check for it.
  Replaces 7517126875 (not yet in `implementer.md` or `REVIEW.md`).
* **MT2 Trials.** Every trial names its metric and its end, and at the end the orchestrator reports the figures and asks
  the owner to keep or revert.
  Generalizes 7368963250 i1, 7506807547, 7485531888 i2.

### 2.8 Misc

* **MS1 Scheduled tasks.** Spent one-off scheduled tasks are disabled with `update_trigger enabled=false`, not deleted.
  Replaces 7288334953 i4, 7369209055 (delete_trigger note).
* **MS2 Claude Ship.** Claude Ship (#383) stays parked; if taken up, Standard review level with a low monthly cap.
  Replaces 7132318359.

### 2.9 Already in the docs (dropped from the list)

* Approval and merge authority, owner-retained list, veto, batch approvals: ORCHESTRATION §1.1 and §7.5,
  `approver.md`, the card (7075812943, 7123360368, 7239676323, 7243276183, 7379631488, 7412178313, 7368963250 i2).
* Review rules (nits accepted, delta re-checks, effort, second reviewer, task-row checklist, reviews on push):
  ORCHESTRATION §7.2, `roles.yaml`, REVIEW.md (7070278995, 7075952806, 7153510972 i1-4, 7158603054 i1, 7254118509 i3-4,
  7457791636 i2-3).
* Deferrals decided by agents: FOLLOW-UPS.md, ORCHESTRATION §7.2.1 (7325527346).
* Implementer practice (routine follow-ups, verify, no `docs/product/` edits, `--fast` for UI and docs):
  `implementer.md` (7242447401 i1, 7335894389 i2, 7337236274, 7506807547).
* Orchestrator wakes, lease, subscriptions, handover messages, depth: ORCHESTRATION §1.1, §5, the card (7136480651,
  7136535861, 7254118509 i1, 7259231377, 7289078829, 7292827906, 7457791636 i1).
* State issue shape, rotation, pruning: ORCHESTRATION §3, §5.4 (7076085601, 7076313976, 7140391316 i3, 7443892009 i1).
* Licences (standing Google SDK terms acceptance): ORCHESTRATION, `approver.md` (7239863908).
* Labels `golden-update` and `big-pr` by the orchestrator: ORCHESTRATION §1.1 (7082564807, 7457668816 i3).
* Code: parked status (`tasks.py`, 7435408408, 7436163716), MO milestone (`docs/milestones/MO.md`, 7453732821), CodeQL
  merge case (`merge_ready.py`, 7355439423 i1, 7369209055), verify skips (`ci_scope.py`, 7292575713, 7337055374),
  agent branches list (`accident_check.py`, 7403202708 i1), closing keywords (FOLLOW-UPS.md §7, 7315685273 i2).

## 3. Change table

Actions: **keep → X** (stays as rule X), **merge → X** (folded into X), **general → X** (one-off made into rule X),
**docs** (already written down; where), **superseded** (by the id named), **done** (finished one-off), **task**
(belongs on a task row or PR still open). "i2" = item 2 of that comment. Chronological.

| id | what | action | reason |
|---|---|---|---|
| 7064860659 | ignore weekly warning | merge → PC6 | weekly part replaced by pacing (7140524328); 5-hour part stays |
| 7070278995 | nits, delta checks, hardening cap | docs | ORCHESTRATION §7.2, roles.yaml, REVIEW.md |
| 7075812943 | delegation to agents | docs | §1.1/§7.5; approver scope widened by 7379631488, i3 by 7325527346 |
| 7075952806 | hook scope, reviews on push, shards | docs | ORCHESTRATION, implementer.md, hook tests |
| 7076085601 | state issue comments and body | docs | ORCHESTRATION §3, state_body.py |
| 7076313976 | rotation trigger | docs | ORCHESTRATION §5.4, merge_ready.py |
| 7082564807 | golden-update by orchestrator | docs | ORCHESTRATION §1.1 |
| 7085175461 | licences A, B, C | done | config landed |
| 7085221356 | merge-agent authorization | superseded | 7412178313: the orchestrator merges, no merge agent |
| 7095943127 | licences, rename deferred, cap 10, M1-61 | merge → PC4 | i3: reviewers, approvers, orchestrator exempt → PC4 (with 7082584746); waiting implementers by 7269473325; cap 10 by PC1; i2 by 7124795794; i1, i4 done |
| 7122801876 | approve #359/#367 | done | merged |
| 7122886941 | M1-86 depends on M1-16 | done | in tasks.toml |
| 7123360368 | approver: security rules, privacy | superseded | 7379631488 (in docs) |
| 7124735855 | guard false positive, option 1 | done | fixed |
| 7124795794 | rename to tally everywhere | done | TALLY_TASK in use |
| 7125484823 | allow rules, #371 residual, blank names | done | i1 pattern → RA3; rest in PLAN and tasks |
| 7127528405 | Kover: Dagger classes | done | in build files |
| 7129260438 | Kover: InstanceHolder | done | in build files |
| 7132318359 | Claude Ship parked | superseded | dropped by 7541568913 item 9 |
| 7133502151 | #384 fix R2 | done | merged |
| 7136480651 | incoming messages outgoing | docs | ORCHESTRATION §5, orchestrator.md |
| 7136535861 | outgoing messages incoming | docs | same |
| 7136806608 | M1-96 Nix shell | done | check_nix_shell.py |
| 7140391316 | #384, #393, 15 KB, archive #44 | done | i3 in docs (§3) |
| 7140524328 | daily pacing | merge → PC2 | formula in agent_metrics.py; 90-min check-in replaced by 7254118509 |
| 7153392516 | #398, #405, 80 %, queue | done | i3 reading → PC3 |
| 7153510972 | token savings 1-6 | docs | i1-4 in docs; i5 superseded (7412178313); i6 35 % → HO1 |
| 7158603054 | primary reviewer, 200k 25 %, trigger perm | docs | i1 in docs; i2 → HO1; i3, i4 done |
| 7159312200 | 90 % pacing target | superseded | 7541376561: aim for 100 % at every reset |
| 7161205359 | #408 R3 over cap 0 | general → PC5 | one-off extra slot |
| 7165192396 | M1-O17 flip over cap | general → PC5 | one-off extra slot |
| 7165218915 | #393 conflict over cap | general → PC5 | one-off extra slot |
| 7171186507 | #393 approval, 35 %, no exceptions | done | approval record; 35 % → HO1 |
| 7236613543 | #402, #395 no split, M1-O6 | done | merged |
| 7236699849 | merge agent outside cap | superseded | 7412178313: no merge agent |
| 7236945029 | #396 over cap, one-off approver | done | i1 → PC5 |
| 7236959180 | orchestrator controls cap | merge → PC5 | exceptions with reason in `updated.after` |
| 7239508302 | #395, #417 guard, one licence | done | licence widened by 7239863908 |
| 7239676323 | autonomy 1, 2, 4, 5 | docs | §1.1/§7.5; rules deploy done; i5 → HO1 |
| 7239863908 | Google SDK terms standing | docs | ORCHESTRATION, approver.md |
| 7242447401 | routine follow-ups, FU dependency | docs | implementer.md, tasks.py; i3, i4 done |
| 7242591575 | rules deploy keyless, per-run OK | done | check_rules_deploy.py, firebase-prod |
| 7242783951 | app icon 04-4 | done | shipped |
| 7243276183 | goldens to approver | docs | widened by 7379631488 |
| 7243432828 | in-app mark, no manual deploy | done | shipped |
| 7244849469 | batch approval #427 | done | approval record |
| 7244965392 | conditional approvals #424, #423 | done | merged |
| 7246040918 | M1-127 early, slot order, rotation | done | i1 → TO4; i3 → HO3 |
| 7246285026 | privacy link on GitHub | task | follow-up: link moves to tally.bjarkebjarke.dk (7301712027 i4) |
| 7246353514 | cap floor 1 | merge → PC2 | clamp in agent_metrics.py |
| 7254118509 | check-ins, 30 %, row checklist, approver model | docs | i1, i3, i4 in docs; i2 replaced → HO1 |
| 7255378847 | first CI rules deploy | done | M1-O6 done |
| 7258587099 | M1-139 600, depth 6, Dependabot | merge → HO2 | i2 → HO2; i3 → MG2; i1, i4 done |
| 7259231377 | lease 4 h / 90 min | docs | ORCHESTRATION §5.3 |
| 7269468997 | #449 approval, cap 2 | superseded | cap → PC1 |
| 7269473325 | waiting implementers count | merge → PC4 | |
| 7269544123 | handover 50 % | merge → HO1 | |
| 7269669470 | token-saving tooling groups | done | M1-152, M1-156..163 done |
| 7272832415 | public email, Google sign-in in v1 | done | privacy docs, tasks |
| 7274588481 | CI debug APK with test key | superseded | 7522837739 drops the debug APK |
| 7275559508 | test-key secret names | superseded | 7522837739 (owner deletes them after M1-217) |
| 7276637780 | #448 extra slot | general → PC5 | one-off extra slot |
| 7282829689 | #454 done, card first | done | |
| 7288334953 | archive 5, no 2nd reviewer, triggers | merge → MS1 | i4 → MS1; rest done |
| 7289078829 | no draft subscriptions | docs | card, narrowed by 7457791636 i1 |
| 7289099153 | token-saving over cap | merge → PC5 | |
| 7292575713 | shallow-clone amendment | done | ci_scope.py (M1-166) |
| 7292827906 | depth from get_session | docs | ORCHESTRATION §5, card; depth-6 step → HO2 |
| 7301488046 | #476/#468, S1-03/05, 60 % | done | i4 → PC3 |
| 7301712027 | tally.bjarkebjarke.dk on Pages | done | M1-170/171; i2 → TO4; i4 is a follow-up |
| 7303734005 | CodeQL dismiss, #448 wait | done | |
| 7307845333 | push OK in worker session | general → RA3 | |
| 7310852781 | #487 deferral, 50 % | done | i2 → HO1 |
| 7315685273 | #491, closing keywords, submit-gradle | keep → MG3 | i3 → MG3; i2 in FOLLOW-UPS.md; i1, i4 done |
| 7325401403 | defer #493 R1-02 | done | |
| 7325527346 | agents decide deferrals | docs | FOLLOW-UPS.md, ORCHESTRATION §7.2.1 |
| 7335516468 | #495, cap 2, M1-153 | superseded | cap → PC1 |
| 7335894389 | #448 now, no docs/product edits | docs | i2 in implementer.md; i1 done |
| 7336054669 | M1-153 verified | done | |
| 7336744983 | M1-O19 done, rules PR over cap | done | → PC5 |
| 7337055374 | verify.sh local skip | done | verify.sh, ci_scope.py |
| 7337236274 | implementer verify practice | docs | implementer.md |
| 7340582325 | #501, cap 2, 50 %, Robolectric | done | i2 → PC1; i3 → HO1/HO2 |
| 7345203284 | #87, Robolectric draft, #500 | done | |
| 7352122080 | AI-features task | done | docs/proposals/ai-features.md; → TO4 |
| 7352886225 | #509 deferral | done | |
| 7355439423 | CodeQL queued case, docs PR | docs | i1 in merge_ready.py; i2 → PC5 |
| 7355474708 | M1-175 | done | |
| 7355829200 | #509 on old green, update-branch quirk | merge → MG4 | quirk rule may still hold (open question 4) |
| 7357315243 | pin edit OK in worker session | general → RA3 | |
| 7359140030 | M1-174/157 approver, #515, cap 2 | superseded | 7379631488, 7369209055, PC1 |
| 7368963250 | strict-off trial, batch approvals | merge → MG4 | i1 → MG4/MT2; i2 in docs; i3 in tasks.toml |
| 7369209055 | #515 via check runs | done | merge_ready.py; trigger note → MS1 |
| 7379631488 | approver takes all | docs | §1.1/§7.5, approver.md, card |
| 7389447445 | 89 %, pointer pre-approved | merge → PC5 | i1 → PC3; i2 superseded (approver); i3 → PC5; i4 → OW1 |
| 7401925598 | cap 1, #549, #374 | merge → PC4 | slot counting → PC4; cap value superseded |
| 7402060404 | M1-189, process-file review | done | M1-189 done; review in tasks.toml |
| 7402172642 | wake after reset | merge → PC6 | |
| 7402736223 | /compact trial | done | → HO4 |
| 7402833875 | compaction plan | superseded | 7403086226 withdrew it |
| 7403034555 | autocompact override ignored | merge → HO4 | |
| 7403086226 | handovers kept | merge → HO4 | |
| 7403202708 | branch list, cap 1, M1-138 parked | docs | i1 accident_check.py; i3 parked status; i2 superseded |
| 7403948285 | pacing 100 % in last 24 h | superseded | 7541376561 (one target, no 24 h switch) |
| 7409567714 | batch approval #560 | done | |
| 7412178313 | orchestrator merges, low-risk approve | docs | §1.1/§7.5, card, guard |
| 7434020061 | #579, gated docs, cap 3 | keep → RA1 | i2 → RA1; i1 done; i3 → PC1 |
| 7435330750 | cap 7 | superseded | PC1 |
| 7435408408 | parked status | docs | tasks.py (M1-194) |
| 7436163716 | milestone deps skip parked | docs | ORCHESTRATION, tasks.py |
| 7436548042 | Play internal track | done | tasks, PLAN; → TO4 |
| 7443892009 | prune, 12 %, gated docs, cap 7 | docs | i1 §3.5 (M1-196); i2 → PC3; i3 → RA1 |
| 7446158097 | group deps, 14 %, M1-196 | merge → MG2 | i1 → MG2; i2 → PC3; rest done |
| 7447170647 | M6-O5 done | done | |
| 7452274390 | static split, WIF, pin bumps, 18 % | merge → MG2 | i3 → MG2; i4 → PC3; i1, i2 done |
| 7452464017 | M1-O23 parked | task | parked row in tasks.toml |
| 7452728764 | #537 close, M1-199/200 | done | |
| 7453628849 | 19 %, M1-201, no owner to-dos | merge → OW1 | i1 → PC3; i3 → OW1; i2 done |
| 7453646656 | owner tasks to next milestone | superseded | 7453732821 |
| 7453683649 | owner tasks to MO | superseded | 7453732821 |
| 7453732821 | MO move now, plan M2 early | docs | docs/milestones/MO.md |
| 7454123724 | FU early, cap 9 | keep → TO3 | i2 cap → PC1 |
| 7454621469 | detekt 2, no rule loss | done | M1-200/202/203 done |
| 7455369791 | ruleset, wireframe 32, rotation | done | i4 → HO3 |
| 7457668816 | #643, pinned list, big-pr format | superseded | i2 by this list; i3 in §1.1; i1 done |
| 7457791636 | wakes, Sonnet, 30 % handover | docs | i1 subscriptions, i2, i3 in docs; 30 % replaced by 7465274043 |
| 7457898961 | full standing list | superseded | by this list |
| 7459587617 | drop GitHub APK after Play upload | done | trigger passed 2026-12-07; PLAN, tasks |
| 7460577741 | owner-task flip at once | keep → MG1 | not yet in ORCHESTRATION |
| 7460627820 | owner tasks, 30 %, wip branch, guards | done | i2 → PC3 |
| 7464100750 | #646 S5-01 fix | done | |
| 7464811771 | 37 %, cap 4 | superseded | PC1, PC3 |
| 7464823962 | #661 R5-01 fix | done | |
| 7464932794 | M1-207..209 over cap | done | → PC5, TO4 |
| 7465101259 | start M1-208 | done | → PC5 |
| 7465274043 | handover 50 % again | merge → HO1 | |
| 7466630487 | big-pr on #661 | done | orchestrator record |
| 7472339878 | mypy ignores, cap 4, rotation | keep → RA2 | i1 → RA2; i2 → PC1; i3 → HO3 |
| 7472521797 | 40 %, cap 5 | superseded | PC1, PC3 |
| 7485531888 | 50 % kept and measured | merge → HO1 | columns in ORCHESTRATION §6 |
| 7486787483 | Play age group 13+ | done | tasks.toml, MO-O15 |
| 7488018289 | testers, 47 %, 13-17 text | done | i2 → PC3 and open question 1; i4 → PC5 |
| 7488582104 | cap 3, push at handover | merge → HO2 | i2 → HO2; i1 → PC1; i3 done |
| 7488933223 | M6-06 worker over cap | done | → PC5, TO4 |
| 7495806605 | cap 3, 49 %, MO-04 wording | superseded | PC1, PC3; i3 done |
| 7506593188 | cap 3, 50 %, Dependabot, #706 | merge → MG2 | i3 → MG2; i2 → HO1; i1 → PC1; i4 done |
| 7506807547 | verify --fast trial | docs | implementer.md (M1-212); trial end → MT2 |
| 7506927235 | check-speed measurement | done | M1-213 done |
| 7507297222 | M2-18 before M2-09 | superseded | 7507409242 |
| 7507409242 | M2 success path, split M2-30 | merge → TO2 | i1 → TO2; i2 superseded by 7508819997 |
| 7507486489 | M1 first, then M2 | merge → TO1 | "M2 only when no M1 ready" superseded by 7541072627 |
| 7507546454 | M1 starts over the cap | merge → TO1 | |
| 7508819997 | M2-30 in three rows | done | tasks.toml |
| 7516269384 | 50 %, #693, #694, 53 % | merge → HO1 | i4 → PC3; i2, i3 done |
| 7517070670 | #713 measure first | done | task rows exist |
| 7517126875 | measure before and after | keep → MT1 | not yet in prompts |
| 7517172417 | #713 CI measurement first | task | M2.md rows |
| 7521374760 | cap 3 → 4 | superseded | 7541568913 item 1: no owner cap |
| 7521575637 | check-speed items 4, 5, 7 | task | M1-213.x rows |
| 7522674524 | close duplicate owner issues | done | |
| 7522837739 | Play update link, drop debug APK | task | M1-216, M1-217 open |
| 7522944997 | assetlinks fix now | done | → TO4 |
| 7524526462 | rotation #663 → #720 | done | |
| 7526372590 | #712 misplaced note | done | |
| 7530409280 | 57 %, cap 4, 50 % docs later, to-dos | merge → OW1 | i4 → OW1; i1 → PC3; i2 → PC1; i3 → HO1 |
| 7538699994 | defer #727 R1-03 | done | |
| 7539074418 | rotation #720 → #733 | done | |
| 7540921875 | #718 R6-02, #721 big-pr | task | PRs open |
| 7540998101 | cap 4, start four tasks, park #725 | superseded | i1 by 7541568913 item 1; i2 done; i3 on a branch row |
| 7541072627 | at least one M2 running | merge → TO2 | |
| 7541171035 | start all ready M2 | superseded | corrected by 7541177966 |
| 7541177966 | start all ready M1 | merge → TO1 | |
| 7541314352 | M1-213.4: try another PIT version | task | #735 open |
| 7541376561 | pacing: 100 % at reset, round up | merge → PC2 | current formula; agent_metrics.py still to change |
| 7541673061 | verify --fast permanent (after this proposal) | keep → DECISIONS.md MT3 | ends the trial of 7506807547 |

## 4. Contradictions

1. **M1 first vs. M2 always running.** 7507486489 gives M2 a slot "only when no M1 task is ready"; 7541072627 keeps
   "at least one M2 task running at all times". **Today 7541072627 wins** (M2-09 started while M1 tasks were ready).
   They stop conflicting once 7507546454 is read with them: M1 tasks start over the cap, so they never compete with M2
   for a slot. TO1 and TO2 say exactly that.
2. **Handover point.** 35 % (7153510972 i6) → 50 % (7239676323 i5) → 30 % (7254118509 i2) → 50 % (7269544123) → 30 %
   (7457791636 i1) → 50 % (7465274043, kept in 7485531888, 7506593188 i2, 7516269384 i1). **50 % wins today.** The docs
   still say 30 %: `orchestrator-card.md` step 15, ORCHESTRATION §5 trigger and §8.1, and the `roles.yaml` comment
   (owner deferred the fix, 7530409280 i3).
3. **Cap below the owner's?** 7488018289 says lowering the cap below the owner's cap is the orchestrator's own call
   under pacing; 7540998101 keeps the owner's 4 against a formula 2 and "accepts the gap". **Today the owner cap of 4
   applies.** See open question 1.
4. **Who holds a slot.** 7095943127 i3 (waiting implementers do not count) → 7269473325 (they count) → 7401925598 i1
   (they count until their PR has passed review). **7401925598 wins.**
5. **Subscriptions.** 7289078829 (subscribe when READY) → 7457791636 i1 (only when the merge is next). **7457791636
   wins**; the card already says so.
6. **Approval scope.** 7075812943 keeps process files and sync-merge with the owner; 7379631488 sends all owner-only
   merges to the approver; 7412178313 lets the orchestrator approve the low-risk set. **7412178313 with 7379631488
   win**, narrowed by RA1. `roles.yaml` still carries the Sonnet approver for tasks.toml-only PRs (7254118509 i4),
   which is now rarely used because the orchestrator records those itself.
7. **Merge agent.** 7085221356, 7153510972 i5, 7236699849 and 7355474708 describe a merge agent; 7412178313 removed
   it. **7412178313 wins.**
8. Smaller ones, each resolved by the later comment: 7541171035 → 7541177966 (M1, not M2); 7095943127 i2 → 7124795794
   (rename); 7274588481 → 7522837739 (no debug APK); 7402833875 → 7403086226 (no compaction); 7359140030 i2 →
   7369209055 (#515 via check runs); 7453646656 → 7453683649 → 7453732821 (MO); 7239676323 i3 "not chosen" →
   7239863908 (chosen 15 minutes later); 7064860659 "ignore weekly" → 7140524328 (pacing); pacing target 100 % at
   reset (7140524328) → 90 % (7159312200) → 100 % in the last 24 h (7403948285) → 100 % always, rounded up (7541376561).

## 5. Open questions for the owner (answered: 7541568913)

Answers, 2026-12-09: (1) the orchestrator raises and lowers the cap itself by the formula, no separate owner cap;
(2) M2 first for every free non-M1 slot; (3) not until the owner raises them; (4) up to date stays off for good;
(5) report the verify --fast figures now; (6) `docs/DECISIONS.md`; (7) start now, over the cap; (8) an idle parked
implementer holds a slot; (9) Claude Ship dropped. The questions as asked:


1. **Pacing vs. owner cap.** When the formula is below your cap, may the orchestrator lower the cap on its own
   (7488018289), or is your cap always the one used until you change it (7540998101)? PC2 assumes the second.
2. **Non-M1 slot order.** Beyond "at least one M2 task", should every free non-M1 slot go to the next M2 success-path
   task before tooling, M6 or MO work (7507409242 i1, as TO2 says), or is one M2 task enough?
3. **Owner to-dos.** 7530409280 i4 says "none this week". Does OW1 end on a date (2026-12-14?) or only when you raise
   them?
4. **Up-to-date trial.** The one-week trial of 7368963250 i1 started 2026-12-03 and is due to end about 2026-12-10.
   Make it permanent, or turn "up to date" back on? And does the update-branch quirk of 7355829200 still hold?
5. **verify --fast trial.** 7506807547 asked for a review after about 5 UI or docs PRs. Should the orchestrator report
   it now (MT2)?
6. **Where the list lives.** Options: (a) keep a pinned comment re-posted on each change, with the short list in the
   state body (today); (b) one file `docs/DECISIONS.md`, changed only by decisions-only PRs through the approver
   (7239676323 i4), with the state body keeping only one-offs still in flight. (b) gives one place with history and a
   review; (a) needs no PR. Which do you want?
7. **Owner-asked work (TO4, PC5).** Is it right to read every direct owner request to start something as "start now,
   over the cap", or should the orchestrator still ask about the slot each time?
8. **Idle parked implementers.** Does an idle implementer on a parked bug (#725, 7540998101 i3) hold a slot?
9. **Claude Ship (MS2).** Keep it on the list as parked, or drop it and reopen it only if you raise it again?

## 6. If accepted

A decisions-only process PR (approver scope, 7239676323 i4) writes the accepted rules where they belong: HO1's 50 % into
the card, §5 and §8.1; MG1, MT1 and PC4 into ORCHESTRATION and the prompts; then the list is re-posted (or filed, per
question 6) with only the rules not yet in the docs, and the state body's `decisions` block keeps only one-offs that
are still in flight.
