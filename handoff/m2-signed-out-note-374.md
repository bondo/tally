# Handoff: M2-374 (branch m2/signed-out-note-374)

## Goal
The app half of M2-374: the sign-in screen says that the session ended by itself, and that unsent changes are lost.

## Done
- Code, strings, tests and the task row. Everything but the goldens is pushed.

## Next (in order)
1. Record the goldens (`scripts/screenshots.sh record`), `git add app/src/test/screenshots`, commit only them.
   Only new files are expected; an existing golden that changes is a bug.
2. Push them when the orchestrator says so, after it added `golden-update`. Never add the label; push nothing else before.
3. This file is deleted in the last commit after that.

## Screenshot tests and golden files
- `SignInMessageScreenshotTest`, the states `SessionEnded` and `SessionEndedUnsent`.
- 12 files in `app/src/test/screenshots/`: `SignInMessageSessionEnded_` and `SignInMessageSessionEndedUnsent_`
  `{en_light,en_dark,da_light,da_dark,da_light_font200,en_dark_font200}.png`.

## Facts that save time
- KSP fails with "Number of loaded files in snapshots differs": delete the two KSP folders of the app module's build output.
- `SignedOutStartTest` is at detekt's class size limit.
- #1763, #1762 and #1761 touch the same screens and strings: the later one merges `main`.
