# Handoff: M2-168 (branch m2/totp-same-phone-168). Delete before merge.
Goal: issue #1302. Code, strings, docs, task row, tests and self-review are done; no open findings.
Next: once the draft PR is open, record the goldens and commit them last:
`./gradlew :app:recordRoborazziDebug --tests '*TotpEnrolScreenScreenshotTest*'`
The pre-push guard refuses them until the orchestrator adds `golden-update` after a review round.
36 files in app/src/test/screenshots/: 24 changed, `TotpEnrol{Setup,SetupWrongCode,SetupError,SetupSignInAgain}_*`
(new layout, taller window); 12 new, `TotpEnrolSetup{StartedOver,NoApp}_*`. The warning goldens do not change.
Decisions: a closed process cannot keep the setup (Firebase's secret is in memory only), so the start-over message
answers it; saved state holds only the email of the account a key was given to.
Fact: only Robolectric SDK 37 is here, so the pre-13 clipboard branch is tested through `copyTotpKey`'s `sdk` parameter.
Owner: M2-O4 (#1211), real authenticator apps.
