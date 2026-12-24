# ADR 0006: the history of a list is one log per person, guarded by a time range

Status: accepted for the emulator (M3-06, 2026-12-23); open until M3-07 has tried the query on a real project (M3-O8). Firestore emulator 1.22.0 (firebase-tools 15.38.1), Firebase JS SDK 12.19.0. Re-check when the emulator is upgraded.
**Changed in part by M3-24.8 (2026-12-24, owner 8046639211):** a log lies under a random id and holds the account id in its document, so that one write takes the name out and the changes stay ([M3](../milestones/M3.md) H7 to H11, H15). Where the text below has the id
in the path (`history/{uid}`), own entries deleted on the path alone, or a former member's log deleted, M3.md holds and not this text, until M3-24.9 has changed the block, its tests, the script and this file. The design (A) and the time range stay.

## Context
[M3](../milestones/M3.md) gives each person undo and redo of their own changes in a list, with no limit and on every phone, and shows the other side of a conflict. Four designs were compared (comment 7964533042 on #1299):
**A. One log per person in each list**, in Firestore: each change adds one document in the same batch as the change, never edited. **B. Log on the phone:** each phone remembers what it did, nothing new in Firestore.
**C. Mix:** the phone remembers its own steps; each item also stores the value it last overwrote. **D. One log per list**, shared by all, each entry naming its author.

| | A. Per person | B. Phone | C. Mix | D. Per list |
|---|---|---|---|---|
| "All my changes", also on a new phone | Yes | No: gone at sign-out or reinstall | No | Yes |
| Offline edits by several members | Change and entry succeed or fail together | Only its own | Only its own | As A |
| Other side of a conflict | In the other person's log | The winning phone never saw it | One value; lost with a deleted item | In the log |
| Rules | One new append-only path; the author is in the log's document | None | A new field on every item update | As A, the author in a field |
| Finding my own changes | Newest first in my log | In memory | In memory | Needs a composite index, whose absence the emulator does not show, or reading everyone's |
| Someone leaves | Their log is found and closed: one write takes the account id out, the entries stay (M3-24.8) | Nothing to do | Old value stays | Search for their entries |
| Writes per change (20,000 a day, all users) | +1 (tick 2 to 3, edit 1 to 2) | 0 | 0 | +1 |
| Reads (50,000 a day, all users) | about +30 per list open; up to 8 per change (M3.md section 2); 4 per other member after my edit or removal, and per Undo of an item written again since | 0 | 0 | +23 per open, +1 per change on each open phone |
| Deletes (20,000 a day, all users) | 1 per entry when the list or its creator's account goes. Needs a daily cap (H16) | 0 | 0 | As A, after a search for the person's entries |
| Privacy | Who changed what is stored, and household members can read it from the share on; the app shows names in a conflict and in the log of changes (M3.md H17) | Stays on the phone | One old value per item | As A |
| Complexity | Medium | Low | Medium | Medium, more with the index |

## Decision
**A, reached through B as a small first step** (M3.md section 2). B and C cannot give "all my changes" on a new phone, nor the other side of a conflict; D keeps a person's changes harder to find and to delete. A member reads another log by a query with `at >= historyFrom`, a time the rule reads from the list; the list's creator reads all of it.

## Results
`firebase/test/history.test.ts` puts the history block of `firebase/test/history-try.rules` on top of `firestore.rules`; it was never deployed.
The whole file is what M3-O8 pastes into the throwaway project, and `firebase/test/history-try.ts` asks that project the main ones of the queries below, a queue of 20 offline and a delete of 21 own entries with their list gone (M3-07); `history.test.ts` runs the script on the emulator too.

| Question | Result in the emulator |
|---|---|
| Who reads a log | My own whole, newest first. The list's creator: all. A member: another's or a former member's only from `historyFrom` on: a range, a window, newest first with a limit, and a next page after the last document are allowed; no start, a start 1 ms earlier, only an end, or a start given only as a cursor (`startAt` without a `where` on `at`) are denied. A new share hides what was readable before it. |
| Who deletes entries | My own on the path alone, 100 in one batch, also when the list is gone. A former member's: the creator all, a member from `historyFrom` on. Never a current member's. |
| An entry with its change | A counted add, tick, removal and Undo pass with their entry. An entry in another's log is denied with its edit; a denied second tick leaves no entry. An offline Undo or Redo of a change that was refused is refused too, so Anna's tick stays (ruling 7978532697 on #1299). **This holds only when the change itself was refused.** When my change is in my log and a later step is refused, the step after it still passes and overwrites the other person's tick: a Redo after a refused Undo, an Undo after a refused Redo, as both name the change (H2). When each step names the entry it reverses (a Redo the Undo's, the next Undo the Redo's), the same block refuses both, with no call more. M3-08 decides, before any entry is stored. |
| Two blind renames | The later one wins, and its writer finds the other name in the other log. |
| The offline queue (JS SDK) | 50 changes made offline arrive in their order. Entries of one millisecond sort by the running number their id starts with (H7), so a page must go on after the last document: after its time alone it skips the others of that millisecond. Pending entries sort after all confirmed ones, also after one from an hour ahead of the phone's clock. |

### Calls per batch, worst case (H15)
Counted by hand, no caching, as in [ADR 0002](0002-rules-spike.md) (e): the emulator caches, so it cannot show these counts. The limits are 10 a write or query and 20 a batch.

| Batch or query | Calls | Fits |
|---|---|---|
| Query a log, or the logs of a list; create my log document | the list 1, a member's membership 1 and household 1 = 3 | yes |
| An entry | the same 3, my log document 1, the item after the batch 1 = 5; of an Undo or Redo also the entry it names 1 = 6 | yes |
| With its entry: a counted change; the Undo of a tick; the Undo of a removal; an edit; its Undo | 8 + 5 = 13; 8 + 6 = 14; 9 + 6 = 15; 3 + 5 = 8; 3 + 6 = 9 | yes |
| A page of my own entries | 0 | 100 a page |
| A page of a former member's entries, by a member | each: the same 3, `M()` of the former member 1 = 4; 5 are 20, so 4 a page = 16, 20 with the margin of 1 a write | 4 a page |
| The same, by the creator | each: the list 1, `M()` 1 = 2; 6 a page = 12, 18 with the margin | 6 a page |
| A page of entries while the list is deleting (M3-09, not in the block; `deleting` tested first) | each: the same 3; 5 a page = 15, 20 with the margin | 5 a page |

## Needs care
* An entry of a tick, or of an edit that leaves the name alone, also holds the item's `name` as its writer saw it, for the log of changes (M3.md H18, decided after the spike). The rules check its type and length only: compared with the item after the batch, an offline tick after an unseen rename would be denied.
* **Not shown: production.** The rules guide has no query with a range against a value from `get()`. M3-07 tries it with the script of M3-06.1. If it is refused: a path per sharing period (`history/{uid}/periods/{pid}/changes`, the current `pid` on the list), so the rule compares a path and no range.
* A log needs `historyFrom` on its list: the block denies a log document or an entry without it, or a version that knows no history could delete the list and leave the log behind (H13).
* A cleared year is not in `after`, and the block checks only the keys that are there. M3-08 also checks that a key of `before` that `after` lacks is gone from the item.
* The block does not ask that the item changes in the batch, so an entry alone passes when `after` holds: a modified app can write such a step into its own log. M3-08 decides: for an item that stays, its `updatedAt` and `updatedBy` in the document already read show it, no call; for a removal, `exists` before the batch, one call.
* `at` is the time the server processed the write, in milliseconds. The id orders only equal times, so a server clock that steps back between two writes would swap them. One emulator cannot show that; the script of M3-06.1 checks a queue of 20 on the real project.
* Not tested here: a pending `at` reads as `null` unless the app asks for the estimate. The queue of the Android SDK is M3-15.1's to test.
