# Handoff: M1-39.1 (branch m1/your-name-39)

Delete this file in the PR's final commit (squash merge keeps it off `main`).
Write it when the context hook reminds you (60% of a 1M window, 40% of a 200k one; hard stage 70% / 60%), commit it, and end the session. The next session starts from this file.

## Goal
M1-39.1, the first part of M1-39 (AUTH-12, P9; docs/milestones/M1.md "M1-39 Your name"). It covers `users/{uid}.name` over Firestore: `FirestoreProfileRepository.saveName` (queued, never throws) and `FirestoreNameState` (the name gate's source, not bound yet). M1-39.2 to M1-39.4 are separate PRs.

## Done
- c2358b1: the split, rows M1-39.1 to M1-39.4 in docs/tasks.toml.
- 98fac42: the failing tests (ProfileEmulatorTest in the `ui` job; AppGraphTest binding).
- 6ad5b58: the implementation, with the self-review (verifier subagent) fixes. GateModule binds FirestoreProfileRepository. The users-doc listener is now shared with FirestoreCurrentMembership (`usersDoc`).

## Next (in order)
1. Push, open the draft PR "M1-39.1: ..." (body draft in the session scratchpad; template headings), and run the review rounds.
2. In the final commit: set M1-39.1 `status = "done"` with `pr = N`, and delete this file. M1-39 stays todo.

## Decisions made
- saveName reads the cache only (2 s limit). A known doc gets a merge of `{name}`. An unknown doc gets `{householdId: null, name}`, which the rules refuse over a live household. The name step is safe because the gate shows it only after its listener has the doc (KDoc).
- NameState is not bound in this PR: binding it before the wireframe 42 screen exists would strand Google users on the placeholder. M1-39.2 binds it.
- No rules change: M1-08's users-doc rules already cover `name`.

## Open findings
- Self-review: 3 minor and 4 nits, all addressed in 6ad5b58. The 2 s cache-read timeout has no test: the hang it guards against cannot be timed from an emulator test (stated in the PR body).

## Commands to resume
```
git fetch origin m1/your-name-39 && git checkout m1/your-name-39
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Emulator tests (androidTest) run only in CI's `ui` job. Locally, check them with `./gradlew :core:data:compileDebugAndroidTestKotlin`.
- `git fetch origin main` before verify.sh: a stale origin/main makes the guards see main's PNGs as this branch's (golden-update guard).
- verify.sh can take more than 10 minutes. Run it in the background with a long timeout.

## Waiting on the owner
- none
