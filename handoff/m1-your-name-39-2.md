# Handoff: M1-39.2 name step (branch m1/your-name-39-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-39.2 (docs/tasks.toml): the StartStep.EnterName placeholder becomes wireframe 42 (AUTH-12, docs/milestones/M1.md
"M1-39 Your name"), prefilled from the Auth profile's displayName, saved through ProfileRepository.saveName, with
M1-39.1's FirestoreNameState bound in GateModule.

## Done
- Whole task implemented and green on this branch (head pushed): `scripts/verify.sh` full at 2b53cf4 "all steps passed
  (some skipped)"; targeted `dk.bjarkebjarke.tally.start.*` and AppGraphTest green at 019ac7b.
- Test-first: 9d7fccb (failing tests), 8debd08 (code), fcaca7f (AppGraphTest stand-in check removed: it hung on
  Firestore once the real state was bound), 2b53cf4 (test fix), 19ba5e2 + 019ac7b (self-review fixes).
- Self-review (verifier subagent) done: no blocker or major; nits 3-7 fixed in 19ba5e2/019ac7b.
- No PR opened: the diff is 760 counted lines (guards.sh numstat metric), above the 500 split rule (§7.1). Reported
  to the orchestrator with a split proposal.

## Next (in order)
1. Wait for the orchestrator's split decision. Proposal (each under 300 lines, each its own branch from main):
   A: NameStepViewModel + NameStepViewModelTest + ProfileRepository KDoc (~245);
   B: NameStepScreen + strings en/da + NameStepScreenTest (~285);
   C: TallyApp `enterName` slot (placeholder removed), MainActivity wiring, GateModule NameState binding,
      AppGraphTest changes, NameStepRoutingTest (~235). C marks M1-39.2 done.
2. Goldens (verifier minor 2): NameStepScreenScreenshotTest (en/da light/dark + da light 200 %), committed with the
   PNGs only after the orchestrator sets `golden-update` (pre-push guard refuses PNGs without it; PR #591 did the same).
3. Proposed new task (verifier minor 1): offline start with no cached users doc leaves the root on Loading
   (usersDoc drops cached not-exists snapshots), now reachable for a Google user who left the step with Back.

## Decisions made
- Body text: wireframe 42's "We filled this in from your Google account..." only when the field was prefilled;
  otherwise create account's note "Your household sees this name. Your email is never shown." (not a claim that it came
  from Google). Implementer's choice, to be confirmed in review.
- The typed name is kept in SavedStateHandle with the account's email; another account starts from its own profile.
- No timeout fallback to "no name" for the offline case: saving `{householdId: null, name}` over an uncached doc that
  holds a household would show a cleared household locally until the server refuses it. Hence the follow-up task.

## Open findings
- Self-review minor 1 (offline Loading) proposed as a new task; minor 2 (goldens) waits for the label; nit 8
  (focus the field on first show) not done (the keyboard would open over the note).

## Commands to resume
```
git fetch origin m1/your-name-39-2 && git checkout m1/your-name-39-2
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Run Gradle with output to a file in the scratchpad and wait with an until-loop; piping into grep hides progress.
- `git fetch origin main` before pushing, or the pre-push golden guard diffs against a stale origin/main.
- Robolectric `performTextInput` on an unfocused prefilled field inserts at position 0.

## Waiting on the owner
- none
