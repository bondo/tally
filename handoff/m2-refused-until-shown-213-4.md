# Handoff: M2-213.4.1 (branch m2/refused-until-shown-213-4)

Delete this file in the PR's final commit.

## Done
- Domain and app half of M2-213.4: `QueuedRecord.refused`, `ItemDenial.onShown`, the messages of the home and the open
  list, `LostAfterRestart` waiting for the network, the mark `refused` in the stored record.
- Round 1: S1-01 (with R1-05), R1-01 to R1-04 and S1-03 fixed; S1-02 (nit) left, as it takes thousands of refused changes in
  one message.

## Next (in order)
1. Review rounds of the PR. The data half (M2-213.4) is another PR: its patch is in a comment on this PR, compiled but not
   run on an emulator. M2-213.4.2 (privacy text) and MO-O36 (the owner approves it) come before it.

## Decisions made
- Split for size by the implementer: with the data half the PR passed 500 counted lines.
- A message cut off by a newer one on the open list forgets nothing: the next start tells of its changes.

## Facts that save time
- Two Gradle runs at once in a fresh container break the Android SDK install; a verify run killed midway breaks KSP's cache
  (delete the build folder of the app module).
