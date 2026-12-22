# Handoff: M2-168 (branch m2/totp-same-phone-168)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Issue #1302: two-step setup with the authenticator app on the same phone.

## Done
- Screen, view model, strings en and da, AUTH-09.7 to 09.10, wireframe 30, flow.md, task row (done), tests, self-review.

## Next (in order)
1. Goldens (after the draft PR is open), committed last:
   `./gradlew :app:recordRoborazziDebug --tests '*TotpEnrolScreenScreenshotTest*'`
2. The pre-push guard refuses them without the `golden-update` label: the orchestrator adds it after a review round.

## Golden files expected (app/src/test/screenshots/)
- Screenshot test: `TotpEnrolScreenScreenshotTest`.
- Changed: every `TotpEnrol*` file (Warning, Setup, SetupWrongCode, SetupError and both SignInAgain states). The window
  height changed (640 to 1000 dp, 200 % font 900 to 2000 dp), so the warning goldens change too.
- New: `TotpEnrolSetupStartedOver_*` and `TotpEnrolSetupNoApp_*` (en and da, light and dark, 200 % font).

## Decisions made
- A closed process cannot keep the setup (Firebase's secret is in memory only and is never saved): start-over message.
- Saved state holds only the email of the account a key was given to.

## Open findings
- none

## Commands to resume
```
git fetch origin m2/totp-same-phone-168 && git checkout m2/totp-same-phone-168
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- Robolectric has only SDK 37 here: the pre-13 clipboard branch is tested through `copyTotpKey`'s `sdk` parameter.

## Waiting on the owner
- M2-O4 (#1211): try with real authenticator apps.
