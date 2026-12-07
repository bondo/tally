# Handoff: M6-06 (branch m6/release-google-signin-06)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Google sign-in on the Play internal build: picker shows, then back to sign-in with no message (owner decision 7488933223 on #663).
Find the cause with evidence, then fix test-first.

## Done
- Task rows M6-06 (todo, depends on M6-O6) and owner row M6-O6 in docs/tasks.toml; the investigation result is in M6-06's notes.
- R8 ruled out as the cause (local `:app:assembleRelease -Ptally.allowStandInRelease=true`): see the PR's WORKER-RESULT comment.

## Next (in order)
1. Wait for M6-O6 (the owner's logcat status code, the installed APK's signer SHA-1s, the OAuth clients' project).
2. If it is a Google Cloud / Firebase config mismatch: the owner fixes it; this PR then only marks M6-06 done (or dropped) with the cause in its notes.
3. If Firebase shows a sign-in at the time of the try: the stop is after Firebase; look at the start gates in the app.

## Decisions made
- No code fix guessed: the app cannot tell a user's cancel from a Play services refusal, because credentials-play-services-auth 1.6.0
  turns every RESULT_CANCELED into GetCredentialCancellationException before it reads the returned Status.

## Open findings
- none

## Commands to resume
```
git fetch origin m6/release-google-signin-06 && git checkout m6/release-google-signin-06
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Local release build: `./gradlew -q --console=plain -Ptally.allowStandInRelease=true :app:assembleRelease` (about 7 min cold).
- R8 outputs: app/build/outputs/mapping/release/{mapping,usage,seeds}.txt; dex catch handlers via build-tools `dexdump -d`.
- ci.yml's release-smoke job is frozen by scripts/check_release_smoke.py and .github/ is a process file (normal env cannot edit it):
  a new R8 check would have to run inside the Gradle release build to reach CI.
