# Handoff: M3-11.1.1, PR #1534 (branch m3/undo-removal-conflict-11-1-1)

Delete this file in the PR's final commit.

**Done:** all of the row as it is now in docs/tasks.toml, status `done`. Tests c6651b07 and da8d4bb0, code 67c67749 and 0b17d982. Full `verify.sh` passed on f47a4901.
**Next:** the fix round after review round 1, then this file goes. The review table in the PR body is still empty.
**Decided (implementer):** late Undos and Redos are the new row M3-11.1.3, for the size. After a Redo without a half, others' writes count from that Redo (H4 in M3.md says so).
**Open findings:** none yet.
**Waiting on the owner:** nothing.

**Facts that save time**
- Size: 497 counted lines without this file, so tell the orchestrator if a fix needs more than a few.
- "Number of loaded files in snapshots differs" in a hook or in `detekt`: delete `app/build/kspCaches` and run again.
- `StackFold`: `Conflict.shows` is what no Undo has shown yet, `put` what one has put on the list, `there` what of my edit is on it. `early`: an Undo that was to show her version but showed nothing of it.
- The code for M3-11.1.3 and the simulation: comment 8053888450 on #1534. Put the simulation in `core/domain/src/test` to run it, and never commit it there.
- To resume: fetch and check out the branch, `scripts/install-hooks.sh`, then `./gradlew -q :core:domain:test --tests '*ConflictsTest'`.
