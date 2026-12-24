# Handoff: M2-218.1.2 (branch m2/signin-connection-line-218-1-2, PR #1443)

## Goal
Sign-in shows "This needs a connection" as an inline line (docs/tasks.toml M2-218.1.2, wireframe 01, flow.md section 8).

## Done
- Line, view model (`messageShown` keeps it, `opened()` drops it, ADR 0005 row), tests, row set to done.
- Self-review (verifier) done: its major (stale line on a new opening) is fixed.

## Next (in order)
1. Record the goldens and commit only them, last (command below). Expected: the six
   `app/src/test/screenshots/SignInMessageNeedsConnection_{en,da}_{light,dark}*.png`; nothing else changes.
2. The pre-push guard refuses without `golden-update`: post a blocked WORKER-RESULT on #1443 and stop (never add a label).

## Commands to resume
```
git fetch origin m2/signin-connection-line-218-1-2 && git checkout m2/signin-connection-line-218-1-2
scripts/install-hooks.sh
./gradlew -q :app:testDebugUnitTest -Proborazzi.test.record=true --tests '*.SignInMessageScreenshotTest'
git add app/src/test/screenshots && git commit
```

## Facts that save time
- Screenshot test: `app/src/test/kotlin/dk/bjarkebjarke/tally/signin/SignInMessageScreenshotTest.kt`. `verify.sh --fast` and the pre-push hook each take over 10 minutes: run in the background.
- Not changed, on purpose: a second offline try leaves the same state, so TalkBack does not announce the line again (as on the other forms).
