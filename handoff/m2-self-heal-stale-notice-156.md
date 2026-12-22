# Handoff: M2-156, PR #1289 (branch m2/self-heal-stale-notice-156)

Delete this file in the PR's final commit (squash merge keeps it off `main`).
Written because the implementer session was at 34% context when the round 2 fix request came. No round 2 code is written.

## Goal
#1240: OK on a "you were removed" notice checks the membership again before it writes, so a user who has rejoined on another
device keeps their sharing. Row M2-156 in `docs/tasks.toml`. The PR body describes the behaviour.

## Done
- The fix and its tests: `73c451e` to `91bcb17`. Round 1 fixes (R1-02, S1-01, part of R1-01): `7213933`, `61c905d`, `73c3d23`.
- Full `scripts/verify.sh` passed on `73c3d23`, the code head. CI on it was still queued at 2026-12-22 18:29 UTC, `ui` included.

## Next (in order)
1. Read review round 2, comment 7961650321 on #1289 (the second review, 7961647277, has no new findings).
2. **R2-01**, tests only: in `SelfHealTest.kt`, end the property test "OK writes only while..." with an OK on the raised notice and
   expect the last call to be the clear; on line 368 call `notices.acknowledge(HouseholdNotice.Removed("Home"))` directly.
   They pass on the head by design: show each one failing on its mutant instead (keep `seen.householdId` with the new
   notice; act when no notice is held) and say so in the PR.
3. **R1-01**, failing test first: in `cleared()`, do not raise `Removed` for the same household when the acknowledged notice was
   `HouseholdDeleted`. The property test and the second-read test (line 957) change with it, as the finding says.
4. **R2-02** (nit): the size decision below comes first.
5. Refresh the review table and the text of the PR body (fix table, R1-01 paragraph, verify line), delete this file, run the
   full `scripts/verify.sh`, push once (plain), post the WORKER-RESULT.

## Decisions made
- An OK names its notice and `SelfHeal` compares it under the lock (implementer; reasons in the PR body).
- A failed or hung check at OK counts as a failed write: nothing written, the notice is offered again (implementer).
- A queued unshare page that lands late is M2-156.1, not this PR (implementer). Add M2-147 to its `depends_on` once #1263 merges.

## Open findings
- R1-01, minor, open, `SelfHeal.kt:308`. I agree with it: an open listener on `users/{uid}` can answer both reads.
- R2-01, minor, open, `SelfHealTest.kt:933` and `:368`. I agree.
- R2-02, nit, open, `recheck()`, `SelfHeal.kt:270`; the proposed fix is in `FirestoreHouseholdStart.kt`, `FactsReader.facts`.

**Size, for the orchestrator.** The PR is at 492 counted lines, the limit is 500. The reviewer measured 498 with R1-01 and R2-01. R2-02 needs
about 5 more lines and an emulator test with a lagging listener, so all three do not fit. My recommendation: R1-01 and
R2-01 here, R2-02 in a row or issue of its own, as the reviewer also suggests.
If R2-02 is done first instead, its fix at the read should also cover R1-01 (the reviewer saw 0 false notices in 36 tries for OK).

## Commands to resume
```
git fetch origin m2/self-heal-stale-notice-156 && git checkout m2/self-heal-stale-notice-156
scripts/install-hooks.sh
./gradlew -q :core:domain:detektMain :core:domain:test --tests '*SelfHeal*'   # under a minute once warm
scripts/verify.sh
```

## Facts that save time
- Full `verify.sh` takes about 43 minutes and the pre-push hook about 8: run both in the background. The pre-commit hook takes 1 to 4.
- detekt limits that bite here: 11 functions per class (`SelfHealNotices` is at 11), 2 returns per function, 120 characters per line.
- `notices.acknowledge()` without an argument in tests is a helper (`SelfHealTest.kt:146`, `Acknowledge.kt` in `core/data`'s
  household androidTests): OK on the pending notice, and it does nothing when there is none.
- Do not touch the files #1263, #1256 and #1278 hold (`FirestoreHouseholds.kt`, `Households.kt`, `ListUnshare.kt`,
  `RemovedMemberLists.kt`, `FirestoreSession.kt`). #1278 has merged; #1263 and #1256 were open on 2026-12-22.
- **Emulator tests on the JVM** (no Android emulator here), in a throwaway `git worktree`, never pushed:
  - `core/data/build.gradle.kts`: Robolectric, the android-all jar wiring of `app/build.gradle.kts`, JUnit 4 with the vintage
    engine, `androidx.test` junit and runner and `:core:testing-android` as `testImplementation`; `isIncludeAndroidResources = true`.
  - Copy the household androidTests, `FirebaseEmulator.kt`, `InviteCode.kt` and `Acknowledge.kt` into `core/data/src/test/kotlin`.
    `FirebaseEmulator.projectRules()` reads `firebase/firestore.rules` as a file.
  - `robolectric.properties`: `sdk=37` and `looperMode=INSTRUMENTATION_TEST` (without the second, listeners never fire).
  - Remove the network block: `core/testing/src/main/resources/META-INF/services` and the two `SPI` lines in `Conventions.kt`.
  - `EmulatorRest.HOST` is `127.0.0.1`. Use other ports there and in `firebase.json` when `verify.sh` runs beside it.
  - `npx --no-install firebase emulators:start --only auth,firestore --project demo-tally`, then `:core:data:testDebugUnitTest`.

## Waiting on the owner
- none
