# ADR 0006: the history of a list is one log per person, guarded by a time range

Status: accepted (M3-06, 2026-12-23; logs under a random id that one write closes, M3-24.9, 2026-12-24; the queries tried on a real project, M3-07, 2026-12-25). Firestore emulator 1.22.0 (firebase-tools 15.38.1), Firebase JS SDK 12.19.0. Re-check when the emulator is upgraded.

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
| Someone leaves | Their log is found and closed: one write takes the account id out, the entries stay | Nothing to do | Old value stays | Search for their entries |
| Writes per change (20,000 a day, all users) | +1 (tick 2 to 3, edit 1 to 2) | 0 | 0 | +1 |
| Reads (50,000 a day, all users) | about +30 per list open; 3 per change (the log document for the rules, the new entry on my phone, 1 rules read of its listener); at least 5 per other member after my edit or removal, and per Undo of an item written again since (4 rules reads and at least 1 entry) | 0 | 0 | +23 per open, +1 per change on each open phone |
| Deletes (20,000 a day, all users) | 1 per entry when the list or its creator's account goes. Needs a daily cap (H16) | 0 | 0 | As A, after a search for the person's entries |
| Privacy | Who changed what is stored, and household members can read it from the share on; the app shows names in a conflict and in the log of changes (M3.md H17) | Stays on the phone | One old value per item | As A |
| Complexity | Medium | Low | Medium | Medium, more with the index |

## Decision
**A, reached through B as a small first step** (M3.md section 2). B and C cannot give "all my changes" on a new phone, nor the other side of a conflict; D keeps a person's changes harder to find and to delete. A member reads another log by a query with `at >= historyFrom`, a time the rule reads from the list; the list's creator reads all of it.

**The account id is only in the log's document** (`history/{log}`, `{ uid, since, until? }`; owner, 8046639211): not in a path nor in an entry, so one write *closes* the log of someone who goes, and what they did stays without a name. `{log}` is 20 random letters or digits. M3.md H7 to H9 has the rest, with what was not chosen.

## Results
The spike's test-only files are in the history of this repository, for example in commit 61fd550b: M3-08 to M3-09.1 moved the rules to `firestore.rules`, and M3-09.2 deleted the files and moved the tests that were missing to `firebase/test/history-log.test.ts`. "The block" below is the history block of `history-try.rules` (`git show 61fd550b:firebase/test/history-try.rules`), never deployed; `history.test.ts` put it on top of `firestore.rules`.
The whole file is what M3-O8 pasted into the throwaway project, and `history-try.ts`, beside it, asked that project the main ones of the queries below, a queue of 20 offline, a member's own log without a range, and closing a log with its list gone; `history.test.ts` ran the script on the emulator too.

| Question | Result in the emulator |
|---|---|
| Who reads a log | My own open log whole, newest first, without a range, also when I have left or the list is gone; never once it is closed. The list's creator: all. A member: another's, a former member's or a closed one only from `historyFrom` on: a range, a window, newest first with a limit, and a next page after the last document are allowed; no start, a start 1 ms earlier, only an end, or a start given only as a cursor (`startAt` without a `where` on `at`) are denied. A new share hides what was readable before it. |
| Who finds the logs of a list | A member and the creator all of them; someone who left their own, by a query on `uid`. |
| Who closes a log | I my own, also when I have left or the list is gone. A former member's: a member and the creator. Every log but the creator's: the creator, when the list is not shared. Never another current member's, nor the creator's by anyone else; never by a stranger or by a former member another's; not with another key, another `since` or a phone's own time, or twice; nobody puts a uid back. |
| Which log takes an entry | My own open one, unless it is from before my `joinedAt` or the list's `historyFrom`; the creator's goes on over a share. A refused entry takes its item change with it, and a new log takes both. Two phones that each make a log offline lose nothing. An Undo or Redo only in the log that holds the entry it names (with both keys, or a null one, the block looks at one only: M3-08.1.1 refuses such an entry). |
| Who deletes entries and log documents | Nobody, until the list is deleting: then the creator all, 10 in one batch, and a member those from `historyFrom` on, 5 in one batch, also of their own. |
| An entry with its change | A counted add, tick, removal and Undo pass with their entry. An entry in another's log is denied with its edit; a denied second tick leaves no entry. An offline Undo or Redo of a change that was refused is refused too, so Anna's tick stays (ruling 7978532697 on #1299). **This holds only when the change itself was refused.** When my change is in my log and a later step is refused, the step after it still passes and overwrites the other person's tick: a Redo after a refused Undo, an Undo after a refused Redo, as both name the change (H2). When each step names the entry it reverses (a Redo the Undo's, the next Undo the Redo's), the same block refuses both, with no call more. **Decided (M3-08.1.1):** each step names the one before it of the same change. **The rules that ship (M3-08.1.1.1)** read the entry it names (one call, as in the block) and also refuse a Redo that names a plain change, so an app that names the change each time is refused at its first Redo. |
| Two blind renames | The later one wins, and its writer finds the other name in the other log. |
| The offline queue (JS SDK) | 50 changes made offline arrive in their order. Entries of one millisecond sort by the running number their id starts with (H7), so a page must go on after the last document: after its time alone it skips the others of that millisecond. Pending entries sort after all confirmed ones, also after one from an hour ahead of the phone's clock. A pending entry is in a query without a range and **not in one with a range on `at`**, so my own log is read without one (H10). |

### On a real project (M3-07)
2026-12-25, 12:29 UTC, the throwaway project of M3-O8 with the rules of `history-try.rules`, never Tally's own: `history-try.ts` ran twice, each time with two new made-up accounts and a new list. All nine checks passed both times, so production answers as the emulator does.

| Check | Production |
|---|---|
| My own log newest first, the list's creator's; a member's own without a range | allowed, all entries |
| Another's log from `historyFrom` on; a window with both ends; newest first with a limit; the next page after the last document | allowed, the right entries in the right order |
| Another's log with no start; with a start 1 ms before `historyFrom` | denied |
| Closing my own log with its list gone | allowed |

The 20 changes made offline arrived in their order. So the range rule stays as decided, and a path per sharing period, the way out had production refused the query, is not needed.

### Calls per batch, worst case (H15)
Counted by hand, no caching, as in [ADR 0002](0002-rules-spike.md) (e): the emulator caches, so it cannot show these counts. The limits are 10 a write or query and 20 a batch.

| Batch or query | Calls | Fits |
|---|---|---|
| Query the logs of a list; create my log document | the list 1, a member's membership 1 and household 1 = 3 | yes |
| Query my own log; another's | the log document 1, asked first, so that the phone's own listener costs least; with the same 3 = 4. Asked last, my own cost a member 4 too, as `at` has no value in a query without a range | yes |
| An entry | the same 3 (the membership with a `get`, for `joinedAt`), my log document 1, the item after the batch 1 = 5; of an Undo or Redo also the entry it names 1 = 6. Of the list's name (M3-19) the same, with the list after the batch in place of the item; of a move (M3-25.1) the same, with the order document after the batch in its place | yes |
| With its entry: a counted change; the Undo of a tick; the Undo of a removal; an edit; its Undo; a list's rename; its Undo; a move; its Undo | 8 + 5 = 13; 8 + 6 = 14; 9 + 6 = 15; 3 + 5 = 8; 3 + 6 = 9; 2 + 5 = 7; 2 + 6 = 8; 3 + 5 = 8; 3 + 6 = 9 | yes |
| Close my own log | 0 | yes |
| Close another's log | the same 3, a former member's membership 1 = 4 | yes |
| A page of entries or log documents while the list is deleting, by the creator | each: the list 1; 10 a page = 10, 20 with the margin of 1 a write | 10 a page |
| The same, by a member | each: the same 3; 5 a page = 15, 20 with the margin | 5 a page |

## Needs care
* An entry of a tick, or of an edit that leaves the name alone, also holds the item's `name` as its writer saw it, for the log of changes (M3.md H18, decided after the spike). The rules check its type and length only: compared with the item after the batch, an offline tick after an unseen rename would be denied.
* The rules guide has no query with a range against a value from `get()`: production allows it (above), but no text promises it. The script is gone with the test-only rules (M3-09.2), so a later doubt means running it again from the history of this repository (Results).
* A log needs `historyFrom` on its list: the block denies a log document or an entry without it, or a version that knows no history could delete the list and leave the log behind (H13).
* The block lets the list's creator read other logs without a start. A list deleted with entries left behind could then be made again under its id by someone who knew it, who would read them all, with the account ids in the log documents (tried in the review of #1573). So M3-08 and M3-08.1 let the creator read from the list's `createdAt` on, and the log documents too; a list made again has a new one. No call more. Limit: entries whose log document is gone too can be read by whoever makes the log again under its id, as their own (S1-01 on #1656). **Accepted (M3-09.1, PLAN 3.1):** the rules cannot see whether a log still has entries. But the block lets the creator delete any log, so whoever made the list again could delete one left behind, make it again and read it: the rules that ship let them delete only from `createdAt` on, no call more.
* The form of the condition that ships (M3-08.1) picks the start, `createdAt` for the creator or `historyFrom` for a member, and the creator's query has a start of its own. Both have run on the emulator only: M3-07 tried a member's start, with the condition of `history-try.rules`.
* The block does not bound what is inside `before` and `after`, nor an entry's id: M3-08.1.1 allows only the item's fields there, with their types and lengths (PLAN 3.1).
* A cleared year is not in `after`, and the block checks only the keys that are there. M3-08.1.1 also checks that a key of `before` that `after` lacks is gone from the item.
* The block does not ask that the item changes in the batch, so an entry alone passes when `after` holds: a modified app can write such a step into its own log. The rules that ship (M3-08.1.1) refuse it for an item that stays: its `updatedAt`, in the document already read, must be the request time, no call. For a removal it would take an `exists` before the batch, one call; not taken, as `before` is the writer's word anyway, and adding and removing an item gives the same entry.
* The entry of a move (M3-25.1) also passes alone when the item has the place of `after` already: the order document has no time of its last move to compare. Asking that the place changes would take a call more, and refuse the second of two phones that make the same move offline.
* `at` is the time the server processed the write, in milliseconds. The id orders only equal times, so a server clock that steps back between two writes would swap them. Neither the emulator nor two runs on the real project showed it; it stays possible.
* Not tested here: a pending `at` reads as `null` unless the app asks for the estimate. The queue of the Android SDK is M3-15.1's to test.
