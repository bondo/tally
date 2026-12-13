# Handoff: M2-20.1 two phones racing counted writes (branch m2/two-phone-counts-20-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-20.1 (docs/tasks.toml, #207): emulator tests in `:core:data` where two phones (Ann on the test app, Bob on
`SecondPhone`) race M2-20's counted writes offline; after each race itemCount and haveCount equal a server recount.

## Done
- `core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/data/list/CountedRacesEmulatorTest.kt`: both tick offline; untick racing untick+tick in both
  sync orders; concurrent deletes; Undo after another phone's delete (adder kept); the 2,001st item (1,999 seeded, both
  add offline, Bob's denied, next add answers ListFull on both phones).
- The production code (FirestoreItems setHave/delete/undo, the rules' countsChange) is M2-20 / M2-20.3 on main; no
  change needed unless the `ui` job shows a failure.
- CI red on 38f009e (`anUndoAfterAnotherPhonesDelete...`, ClassCastException ItemAdd$Failed in `added`): Bob added
  before his open-list listener had put the list doc in his copy, and `add` plans on the copy (Failed when absent, by
  design: the app's add is only reachable from an Open list). Test ordering, not a product defect. `added` now waits
  for the adder's open list and reports the add's answer instead of a cast.

## Next (in order)
1. Round 2 (reviewer max + second) starts once CI is green on the copy-wait fix; then fix findings, refresh the PR body's rounds table.

## Decisions made
- A new test file instead of growing CountedItemsEmulatorTest (single-phone tests stay there).
- `FirebaseEmulator.secondApp` and `SecondPhone` already landed with M2-21.1, so commit c8f0891's helper is not needed.

## Open findings
- R1-01 (body's closing keyword): fixed, body says "see #207"; commits have none.
- S1-01 (per-phone checks could pass on the offline copy): fixed in 7f64415, `Phone.copy` waits for the phone's
  copy with no unsent write; `counts`/`shows` check it before the open list. Test-first n/a: no product defect.
- CI ui red on 8d59a9a (tests 1 and 3: "Failed to get document from cache"): `copy` read Bob's cache before his
  open list had the list doc. 3a366e5 makes `copy` wait for the phone's open list first.
- S1-02, S1-03 nits: accepted, no fix (orchestrator); S1-03's KDoc overstatement corrected in 7f64415.

## Commands to resume
```
git fetch origin m2/two-phone-counts-20-1 && git checkout m2/two-phone-counts-20-1
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- A local verify's `firebase-rules` step can fail in the container when one suite's `beforeAll` (the rules test
  environment) passes jest's 5 s hook timeout; CI's `firebase` job is the reference (green on b2a0d19).
- A first verify in a fresh container takes over 10 minutes (Gradle warm-up); run it in the background.

## Waiting on the owner
- none
