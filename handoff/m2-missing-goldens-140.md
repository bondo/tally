# Handoff: M2-140 (branch m2/missing-goldens-140)

## Goal
Goldens for the states of follow-ups #788 and #1195 that have none (row M2-140 in docs/tasks.toml). Tests and goldens only.

## Done
- Screenshot tests: VerifyEmailScreen, ResetPasswordScreen, SignInMessage, TotpTurnOffDialog (new), TotpEnrolScreen and AccountScreen (extended).

- `verify.sh --fast` took 2431 s; its one finding (task row slot) is fixed. Goldens recorded once and looked at (all intended).

## Next (in order)
1. Record with `scripts/screenshots.sh record`; commit only the new PNGs (no existing golden may change) and this file's deletion, last.
2. Expected: 66 files in app/src/test/screenshots: VerifyEmail_*, ResetPassword{Empty,InvalidEmail,Sent}_*, SignInMessage{EmailHasPassword,NeedsConnection}_*,
   TotpTurnOff{Question,SignInAgain}_*, TotpEnrol{WarningSignInAgain,SetupSignInAgain}_*, AccountScreenTwoStepOn_* (6 cases each).
3. The pre-push guard refuses the goldens without the `golden-update` label: report blocked and stop; do not work around it.

## Commands to resume
```
git fetch origin m2/missing-goldens-140 && git checkout m2/missing-goldens-140
scripts/install-hooks.sh
scripts/screenshots.sh record
```

## Waiting on the owner
- none
