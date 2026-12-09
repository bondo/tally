# Handoff: M1-23 Optional TOTP (AUTH-09) (branch m1/totp-23)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Optional TOTP two-step verification for password accounts: enrol (QR code and key, on only after a correct code), second factor at sign-in and at re-auth, turn off. Wireframes 29, 30, 31; docs/milestones/M1.md "M1-23 TOTP" and R2; docs/product/stories.md AUTH-09.

## Done
- Nothing coded. Investigation only: this container has no gcloud credentials and no firebase-tools installed, so the real project and the Auth emulator could not be used to test enrollment.

## Next (in order)
1. Wait for the orchestrator's message that issue 744 is answered (enrollment while mfa.state is DISABLED). If refused, the owner decides the config change; do not change anything before that.
2. Split proposal (task is about 400 lines at least, risk:high; each sub-row its own PR, tests first):
   - M1-23.1 domain: TOTP model, `TotpEnrollment` (secret, otpauth URI, state), result types, the fake, property tests for the URI building. Pure Kotlin, no floating point.
   - M1-23.2 Firebase adapter: `MultiFactor` getSession, `TotpMultiFactorGenerator`, enroll, unenroll, and the resolver for sign-in; emulator or fake tests (record the manual real-project check in the PR if the emulator lacks TOTP).
   - M1-23.3 second factor at sign-in and at re-auth (plugs into PasswordAuthentication.reauthenticate of M1-22.1 and the M1-32 recent sign-in); wireframe 31 view model; wrong code is a field error; too many attempts message.
   - M1-23.4 enrol and turn-off view models (wireframes 29, 30; warning never mentions an administrator, OQ-28).
   - M1-23.5 screens, routes, QR rendering with ZXing core, strings en and da, Compose tests; goldens may split off.
3. Add these rows to docs/tasks.toml with dependencies; set M1-23 done with the last one.

## Decisions made
- QR library: com.google.zxing:core (Apache-2.0) approved by the owner (decision on issue 733). Add it to gradle/libs.versions.toml only in the sub-row that renders the QR code.

## Open findings
- None.

## Commands to resume
```
git fetch origin m1/totp-23 && git checkout m1/totp-23
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- R2 enables TOTP with providerConfigs[0].state=ENABLED and adjacentIntervals 5; it does not set the top-level mfa.state.
- Foreign-commit check on this branch: all commits are by the owner (squash merges, committer noreply@github.com).

## Waiting on the owner
- Issue 744 (mfa.state and enrollment check).
