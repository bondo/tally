# Handoff: M1-22.1 change password, domain and Firebase (branch m1/change-password-22)

Delete this file in the PR's final commit (squash merge keeps it off `main`).
Write it when the context hook reminds you (60% of a 1M window, 40% of a 200k one; hard stage 70% / 60%), commit it, and end the session. The next session starts from this file.

## Goal
AUTH-11 (docs/milestones/M1.md, "M1-22 / M1-32 Account"): change password after a recent sign-in. M1-22 was split
by size (docs/tasks.toml): this branch delivers only M1-22.1; M1-22.2 (screen, wireframe 32) and M1-22.3 (Account
row and navigation) are later PRs.

## Done
- ca7c917 split rows M1-22.1, M1-22.2, M1-22.3 under M1-22.
- 087330f failing tests (domain property tests; Auth emulator tests in PasswordEmulatorTest).
- Implementation: PasswordAuthentication.reauthenticate / updatePassword (FirebasePasswordAuthentication),
  PasswordAccount.changePassword with ChangePasswordResult, AccountProfile.hasPassword (FirebaseAuthentication).

## Next (in order)
1. Push, open the draft PR "M1-22.1: ...", run the verifier subagent, then review rounds.
2. Final commit: M1-22.1 status = "done" in docs/tasks.toml, delete this file.

## Decisions made
- Empty current password answers WrongPassword before the length check of the new one; neither reaches Firebase.
- The emulator tests record that a wrong current password does not sign the user out (checked in CI only: the
  emulator tests run in the CI job with the Firebase emulators, not locally).
- The second factor at re-auth (TOTP) is M1-23; with it enrolled re-auth answers Failed until then.

## Open findings
- none yet

## Commands to resume
```
git fetch origin m1/change-password-22 && git checkout m1/change-password-22
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- detekt type-resolves tests, so a red-test commit must compile (use a naive stand-in, not a missing function).
- FirebasePasswordAuthentication is at detekt's function limit per class (10 of 11 with the file-level `answer`).

## Waiting on the owner
- none
