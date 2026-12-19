# Handoff: M2-79.2 (branch m2/queued-writes-rules-79, PR #1053)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-79.2, the app part of M2-79 (V4 of docs/TESTING.md section 10): one plural message for dropped changes, gate re-read.

## Done
- Part 1 (M2-79.1) merged as #1056; origin/main merged in at 91d2836, so the diff is the app part only.
- App: UpdateRechecks (core/domain), GateModule recheck, ChangesDropped snackbar (en/da plurals), SYNC-02.6 line.
- Review round 1 done; `golden-update` added (note 7871777496); the six `OpenListDropped_*` goldens are pushed with this file.

## Next (in order): fix round 1 (findings comments 7871356786 R1-*, 7871244506 S1-*), test-first
1. R1-01 / S1-01 (major): an integration test for M2-79.2 in `core/data/src/androidTest` next to `data/config/MinVersionEmulatorTest.kt` (same `setConfig` helper), traced `M2-79.2 SYNC-02.6`.
   - Collect `UpdateRechecks().rechecked(MinVersionGate(FirestoreMinVersionRemote(session), store, INSTALLED))`.
   - `config/app.minVersionCode = INSTALLED` gives false; raise it to `INSTALLED + 1` and `ask()`, and it gives true.
   - Negative case: with no ask, the raised minimum is not read.
2. R1-02 (minor): tag `M2-79` at both levels: `// trace: M2-79 SYNC-02.6` on QueuedWritesRulesEmulatorTest and on OpenListRouteTest (and StartRoutingTest).
3. R1-03 / S1-02 (minor): in AppGraphTest, check that the open list's UpdateRechecks is the one the update gate wraps.
   - `Rechecked` is an inner class, so its `this$0` is the instance; or expose a field.
   - Assert it with `shouldBeSameInstanceAs` against the injected singleton.
4. S1-03 / R1-04 (minor/nit): in the OpenListViewModel Rejected branch, keep a pending ListGone (`if (info.value == OpenListNotice.ListGone) return@collect` after the ask). Test it: AccessLost then Rejected expects ListGone.
5. S1-04 (minor): a negative case in OpenListRouteTest: ItemRemoved, ListFull and AccessLost denials with a counting gate give reads == 1.
6. Full `scripts/verify.sh`, push, WORKER-RESULT on #1053. Then delete this file in the final commit.

## Decisions made
- One ItemDenial(Rejected) per dropped change (Items.denials contract); the screen merges them into one message.

## Facts that save time
- Full `scripts/verify.sh` takes about 25 to 40 minutes here; pre-push runs the unit tests (the goldens must be on disk).
- The rechecked wrapper is `UpdateRechecks.Rechecked` (inner class, field `gate`); AppGraphTest reads `field(update, "gate")`.

## Waiting on the owner
- none (the approver judges the SYNC-02.6 wording at merge)
