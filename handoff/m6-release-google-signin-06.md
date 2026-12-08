# Handoff: MO-05 (was proposed as M6-06; from 7488933223) (branch m6/release-google-signin-06)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Google sign-in on the Play internal build: picker shows, then back to sign-in with no message (owner decision 7488933223 on #663).
Find the cause with evidence, then fix test-first.

## Done
- Task rows MO-05 (todo, depends on MO-O16) and owner row MO-O16 in docs/tasks.toml (milestone MO, docs/milestones/MO.md); the investigation result is in MO-05's notes.
- R8 ruled out as the cause (local `:app:assembleRelease -Ptally.allowStandInRelease=true`): see the PR's WORKER-RESULT comment.

- MO-O16 (issue #695) step 1, from the owner via the orchestrator: no sign-in reaches Firebase Users, also with a second, new
  Google account, so Play services refuses before Firebase (step 3 below is ruled out). The adb evidence is still pending.

- Cause found (MO-O16 / #695, comments 7520167082, 7520218415, 7520357827): the installed Play base.apk is signed (APK Signature
  Scheme v3 only) with SHA-1 10:81:0D:F1:EB:36:CA:2F:07:2A:BD:B1:40:A0:D2:FF:8D:4D:FA:C7, which none of the three Android OAuth
  clients in tally-c1a15 had; logcat shows UNREGISTERED_ON_API_CONSOLE. The owner added that fingerprint in Firebase; a retry follows.
  Orchestrator #122: no app code change. If the retry works, #694 becomes docs only (which certificate is which, the logcat recipe)
  or is closed, on the orchestrator's word.

## Next (in order)
1. Wait for MO-O16 (#695): the owner's logcat status code, the installed APK's signer SHA-1s, the OAuth clients' project.
2. If it is a Google Cloud / Firebase config mismatch: the owner fixes it; this PR then only marks MO-05 done (or dropped) with the cause in its notes.
3. If Firebase shows a sign-in at the time of the try: the stop is after Firebase; look at the start gates in the app.

## Decisions made
- No code fix guessed: the app cannot tell a user's cancel from a Play services refusal, because credentials-play-services-auth 1.6.0
  turns every RESULT_CANCELED into GetCredentialCancellationException before it reads the returned Status.

- Ids: the orchestrator moved the rows to milestone MO as MO-05 and MO-O16 (M6-O6 is MO-O10's retired id; docs/milestones/MO.md
  puts a new owner task and the agent task that waits on it in MO). The branch name stays. Then MO-O15 -> MO-O16, because #693
  adds its own MO-O15 and merges first (orchestrator #122); issue #695 is titled MO-O16.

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
