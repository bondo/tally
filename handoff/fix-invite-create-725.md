# Handoff: bug #725, invite create fails (branch fix/invite-create-725)

Delete this file in the PR's final commit (squash merge keeps it off `main`).
Write it when the context hook reminds you (60% of a 1M window, 40% of a 200k one; hard stage 70% / 60%), commit it, and end the session. The next session starts from this file.

## Goal
Fix #725: "Invite someone" shows "The invite could not be made" every time, also after a restart. It happens on the
collaborator's phone (Play internal build, Play shows no update), in a household the collaborator created. The owner's
invites work. Failing test first, then the fix (PLAN 3.1 Create invite; M2-15 / M2-15.1).

## Done
- Investigation only, no code change. Findings are on #725 (comments 7531396536 and 7531601722).
- No repro of the current client with main's rules: CI `ui` (`InviteCapEmulatorTest`: create household, then first
  invite, cap, skew retry) is green at 732ac24, 16b456c and ff3bfe9. `invite-cap.test.ts` and `invites.test.ts` pass,
  123/123 locally.
- Deployed rules are identical to main (rules-deploy run 47973728221, `rules_readback.py`, released 2026-12-08T07:57Z).
- A throwaway rules test (not committed) replayed the app's exact writes (users doc, create-household batch, household
  read, new-window invite batch):
  - (a) An M1-schema household without cap keys: allowed, no repro.
  - (b) An unverified email: the invite and the household get are denied. The screen would show Gone, and such a user
    cannot create a household, so this is unlikely.
  - (c) A phone clock 61 min fast: denied in both shapes (59 min: allowed). This is the exact symptom.

## Next (in order)
1. Wait for the owner's answers (see #725): the collaborator's clock settings and the console fields below.
2. If the phone clock is the cause, the collaborator's workaround is to turn on automatic date and time. An app-side
   tolerance is an owner design decision (PLAN 3.1 accepts the limit), so propose it as its own task. Options:
   - a "check your phone's clock" message when both shapes are denied;
   - a server-time estimate (needs a rules change, area:security-rules, with allow and deny tests).
   Failing test: an emulator test in `core/data/src/androidTest` with `FirestoreHouseholds(..., clock = now + 2 h)`,
   like `InviteCapEmulatorTest`'s `ahead` client.
3. If the console shows something else (missing or odd `deleted`/`name`/cap keys, emailVerified false), reproduce that
   state in a rules test (`firebase/test`) and/or an emulator test, commit the failing test first, then fix.
4. With the fix: add a task row in `docs/tasks.toml` (M2, status done, citing #725), run `scripts/tasks.py validate` and
   `scripts/verify.sh`, and open a draft PR "Fix #725: invite create fails" with "Fixes #725".

## Decisions made
- No rules or client change on an unconfirmed cause (implementer; spawn: "if no emulator failure, list differences as
  needs_owner").
- No production probe (orchestrator #123).

## Open findings
- none (no PR yet)

## Commands to resume
```
git fetch origin fix/invite-create-725 && git checkout fix/invite-create-725
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The client sets `expiresAt` = phone now + `Invites.LIFETIME_MS` (7 d minus 1 h), and the rules require
  `expiresAt <= request.time + 7d`. A clock 1 h or more fast is denied on every tap, whatever the window shape.
- A phone set to time zone UTC with the clock set by hand to Danish time is exactly 1 h fast in winter.
- `createInvite` returns null on any `FirebaseFirestoreException`, so the user always sees the generic
  `household_invite_failed`.
- There is no KVM in the cloud container, so Android emulator tests run only in CI's `ui` job. Rules tests run
  locally: `cd firebase && npm ci --ignore-scripts && npx --no-install firebase emulators:exec --only firestore --project demo-tally "npx jest --runInBand test/<file>"`.
- #724 (household shows Gone right after create) is a separate issue.

## Waiting on the owner
- #725
