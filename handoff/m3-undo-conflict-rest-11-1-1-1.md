# Handoff: M3-11.1.1.1, PR #1599 (delete this file in its final commit)

**Done:** the edits, their tests, the docs and the task rows; the self-review is worked in. What was measured is in the PR body.
**Next:** the review rounds of #1599. Then PR 2, M3-11.1.1.2 (removals), on a new branch from main after the merge:
1. Its row has the findings and three cases for tests. Write those first, in the table of `PartlyShownConflictsTest`: `World.play` needs a form for a removal, its Undo and a tick.
2. Let `EditConflict` of `StackFold.kt` hold a removal too: all values with the check, and whether the item is gone. 15e41b56 (class `Conflict`) shows how, but its Redo rules are older than those of `EditConflict`: keep the newer ones.
3. Then delete `sides`, `removals`, `whole`, `remains`, `parts` and `Key.check` from the fold.

**Facts:** a Redo goes back to what the item had before that Undo, not to what the edit itself had left: the other choices tried were 3 to 10 times as often worse than main when two phones edit one item. `showed` and `start` look needless, but each has a case in the table that fails without it.
When KSP fails with "Number of loaded files in snapshots differs", delete the generated folder kspCaches in the build folder of app.
