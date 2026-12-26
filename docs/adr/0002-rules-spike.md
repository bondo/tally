# ADR 0002: rules spike, PLAN 3.1 items (a) to (e)

Status: accepted (M1-09, 2026-11-23). Firestore emulator 1.22.0 (firebase-tools 15.36.0, `@firebase/rules-unit-testing` 5.0.2).
Re-check when the emulator is upgraded: the item (e) tests then show whether its limits changed.

## Context
[PLAN section 3.1](../PLAN.md) asks M1-09, before the rules tasks M1-10 to M1-12, M1-53 and M1-54, to prove in the emulator that
(a) the invite `list` rule filtered on `householdId` with a membership `exists()` is accepted, (b) the join batch with
`existsAfter`/`getAfter` works, (c) the transfer batch works, (d) the list query on `sharedWith` with `M(hid)` and `LIVE` is
accepted, and (e) every batch stays within the access-call limits: 10 `get`/`exists` calls per single-document request, query
or write in a batch, and 20 per batch[^calls]. If (a) failed, invites would move under the household.

## How
A test-only `spike.rules` held one block per item, written from the PLAN 3.1 row with every access call of the row, in
the layout of the Decision. `firebase/test/spike.test.ts` inserted the blocks under the documents match of
`firebase/firestore.rules` and ran 46 allow and deny tests in one seeded world; item (e) adds blocks that only make n calls
on n documents. The blocks were never deployed: `firestore.rules` was unchanged (M1-09). A scratch mutation pass (each condition of the
blocks dropped in turn), the self-review and review round 1 found five conditions no test caught; each now has a test.
M2-08 moved the last block, (d), and deleted `spike.rules`: the (a) to (d) tests run on `firestore.rules` alone, and (e)
still inserts its blocks.

## Results
| Item | Result |
|---|---|
| (a) | Works, also in the shape the owner decided on #280 (M1-O12): a plain member's query filtered on `householdId` and `createdBy == uid`, the owner's on `householdId` alone. Denied: a plain member without the `createdBy` filter or with another's uid in it, no `householdId` filter, no filter, another household, a tombstone (since #281 only without the caller's `createdBy`: the creator lists their own there, M1-35.2), and `householdId in [mine, another]` (each value is checked). |
| (b) | Works: in one batch the member create sees the invite deleted (`existsAfter`) and the users doc set (`getAfter`), the joiner's invite delete sees the new member doc (`getAfter`). Denied: either write missing, a stale `householdId` of the same household (rejoin before the self-heal, OQ-5), a second member doc (#206), another invite of the household deleted in the same batch, role `owner`, `joinedAt` not the request time, an expired invite, a creator who left, another household's invite, a tombstone; the invite's delete by a member whose doc names the code (P3's re-created code) and by a non-member outside a join. |
| (c) | Works: the household update checks both roles after the batch, each role update the `ownerUid` after it. Denied: the household update alone, only one of the role updates, a plain member's whole batch, a non-member as new owner, a tombstone, another field on either document, the owner's role update alone. |
| (d) | Works: `sharedWith == hid` for a member of the live household, and the creator's `createdBy == uid`. Denied: another household, a tombstone, `createdBy` another user, no filter. |
| (e) | The emulator enforces 10 calls per single-document request and per write in a batch, and 20 per batch (permission denied, "Service call error"), and it charges the calls of an `||` operand that fails before the one that grants (a scratch run showed the same for allow statements, in source order). A `let` is evaluated, and its calls charged, when its function runs, and an argument when its function is called, used or not (only an error in an unused one is ignored); `&&` skips its right operand. But it caches calls on one document, also across the writes of a batch (21 writes reading one document pass), and it allows a query 20 calls, not 10. So emulator tests prove counts of distinct documents only, and nothing for a query between 11 and 20 calls. The documentation says only that "some document access calls may be cached"[^calls]; the worst case, every call counted, is counted by hand below. |

### (e) Calls per batch, worst case
Every call counted, no caching, from the PLAN 3.1 rows as the blocks write them. A write is charged its own path and every
path tried before it; under the layout of the Decision each path tried before a batch's own fails on a condition that makes
no call, so a write is charged its own path. Paged batches add a margin of one call per write; the fixed ones have room to
spare (the join's member create: 7 of 10).

| Batch (task) | Calls | Fits 10 / 20 |
|---|---|---|
| Join (M1-54) | member create 7, invite delete 3, users-doc set 2 (P5) = 12 | yes, the largest fixed batch |
| Create household (M1-10) | household 2, owner member doc 6 (the household `let`, then the row's `!exists`), users-doc set 2 = 10 | yes |
| Transfer (M1-53) | household update 4, each role update 2 = 8 | yes |
| Create invite (M1-12, M2-15, M2-15.1) | invite create: membership 1, household 1 (LIVE, P2's name), household after the batch 1 (the invite cap's count) = 3; household update (the invite cap, M(uid)) 1; = 4 | yes |
| Query invites (M1-12) or lists on `sharedWith` (M2-08) | membership 1, household 1 (LIVE or `O(uid)`) = 2 | yes |
| Create list; the creator's get, `createdBy == uid` query and rename (M2-07); stop sharing (M2-08) | 0 | yes |
| A member's get and rename of a shared list; the creator's share (M2-08) | membership 1, household 1 (LIVE) = 2 | yes |
| An item get, query, or update that leaves `have` as it is (M2-09) | the list 1; a member's + membership 1, household 1 (LIVE) = 3 | yes |
| A counted item create, flip of `have` or delete (M2-10) | the item write: the list before and after the batch 2, a member's + membership 1, household 1 = 4; the list's counter write: a member's membership 1, household 1, the counted item before and after the batch 2 = 4; = 8 | yes |
| Undo create (M2-12) | the item write: a counted create's 4, and `M(createdBy)` 1 when `createdBy` is neither the caller, `null` nor the list's creator = 5; the list's counter write 4; = 9 | yes |
| The deleting flag and the list delete (M2-11) | the creator 0, a member's membership 1, household 1 = 2 | yes |
| Start My order (M2-270.2) | the list update: the order document after the batch 1, a member's membership 1, household 1 = 3; the order document: the list after the batch 1, a member's 2 = 3; = 6 | yes |
| A move in the order document, one or several places (M2-270.2.1) | the list 1, a member's membership 1, household 1 = 3 | yes |
| `sort` alone; the order document's get; its delete with the list (M2-270.2) | a member's 2; the list 1 + 2 = 3; the document 3 + the list delete 2 = 5 | yes |
| A page of item deletes while the list is deleting (M2-11) | each: the list 1 (the list after the batch is read only inside the counted operand, never as an argument, which (e) shows is charged unused), a member's + membership 1, household 1 = 3; 5 a page = 15 without the cache, 20 with the margin of 1 a write | yes |
| A page of own-uid anonymise updates (M2-12) | each: the list 1, a member's + membership 1, household 1 = 3; 5 a page = 15 without the cache, 20 with the margin of 1 a write | yes |
| A page of former-member anonymise updates (M2-13) | each: the list 1, a member's + membership 1, household 1, `M()` of each former member's uid it nulls (createdBy, updatedBy) 2 = 5; 3 a page = 15 without the cache, 18 with the margin of 1 a write; a page that nulls only the caller's own uids makes no `M()` call and stays M2-12's | yes |
| Delete an invite (M1-12) | creator's, owner's, tombstone cleanup's or a creator's under a tombstone (#281) 1, a member's expired cleanup 2, the joiner's 3 | yes |
| P6 delete and users-doc clear (M1-95); display name (M1-10, M1-39) | 2; 1 | yes |
| Leave (M1-11, M1-31) | member delete 1, users-doc clear 1, each own invite 1, each + margin 1 = 4 + 2k | k ≤ 8 |
| Remove member (M1-11, M1-31) | member delete 3, marker 3, each invite 1, each + margin 1 = 8 + 2k | k ≤ 6 |
| A page of the owner's unshare in Remove member (M2-14) | each: the household 1 (`O(uid)`, LIVE), the creator's member doc after the batch 1 = 2 (the creator's path before it fails with no call); 6 a page = 12 without the cache, 18 with the margin of 1 a write | yes |
| A page of the creator's unshare before the Leave batch, the self-heal's P6 and clear and the owner's clear (M2-22) | each 0 (the creator's path, as stop sharing) + margin 1, plus the two docs the page checks first (M2-156.1.1): 12 a page of 10 | 10 a page |
| A page of deletes: the invites Leave or Remove leaves out, the tombstone cleanup (M1-95, M1-31), a creator's own invites under a tombstone (#281, M1-35.2.1) | each 1 + margin 1 | 10 a page |
| Expired-invite cleanup (M1-18) | each delete 1 (creator's or owner's path: a plain member lists only their own, #280) + margin 1 | 10 a page |

## What does not work, or needs care
* Rules are not filters, in the emulator too: a query must carry the equality filters the rule reads through `resource.data`.
* Some conditions are checked twice in one batch, so no test can isolate them: in the join `invite.householdId == hid` (the
  invite delete's `getAfter`), `LIVE` in the member create and the invite delete (the users-doc set's P5 check) and
  `exists(users/uid)` (a `get()` of no document fails); in the transfer `LIVE` and `O(uid)` on both documents and `M(new)`
  before and after (the role checks); in the list read and share, `hid is string` for a null `sharedWith` (a number is
  isolated in `firebase/test/sharing.test.ts`); in the invite create, `LIVE` and `M(uid)` (the household update's
  count path, which the create requires since M2-15.1); in a counted item write (M2-10), the caller (the item write and
  the list's counter write both read the list before the batch, and a counted item write needs the counter write). The
  counts' change is checked on both sides too. The item write's is isolated by a write without the list update in a list
  that already names the item. Of the counter write's, its guards and its reads of the item are isolated (a count naming
  a stored item, a count with no item change, a second tick, #207, and a count naming a missing item, R3-01), and the
  flip's step of 1 by a list update that counts nothing (R4-01); the other deltas, itemCount on each path and haveCount
  on the create and delete paths, are checked on both sides and cannot be isolated, like the caller. They stay, as PLAN
  3.1 has them, so each rule holds on its own; their deny tests in M1-53 and M1-54 pass through either check. M1-53 still isolates the transfer's
  `LIVE` and `O(uid)` on each document, in worlds the app never makes (a member's cached role already `owner` while
  `ownerUid` is unchanged); `M(new)` cannot be isolated even so. M1-54 isolates the join's `invite.householdId == hid` the
  same way: another household's invite, deleted in the batch through the owner's path by its owner, who has no member doc
  there.
* Since #281 (M1-35.2) `LIVE` on the invite list's member path and on the creator's invite delete cannot be isolated: under a
  tombstone a creator's leftover path allows the creator's own query and delete, and the owner's cleanup the owner's. It stays,
  as PLAN 3.1 has it, so the live paths hold on their own.
* A field of a document that `getAfter` finds absent is an error, which denies: the joiner's delete relies on that.

## Decision
* Invites stay top level; the nested-invites fallback is not needed.
* M1-12 (a), M1-54 (b), M1-53 (c) and M2 (d) each move their block into `firestore.rules` with its field validation (P4)
  and full allow and deny tests, delete it from `spike.rules` and keep `spike.test.ts` green; with the last block, the file
  and its insertion go and the tests run on `firestore.rules` alone.
* Layout, which the counts rely on (M1-10 to M1-12, M1-53, M1-54, M2): each method of a match has one allow statement,
  whose function reads the household once, in a `let` at its top: every path needs it, and a `let` is charged when its
  function runs. Inside each path the conditions that make no call (document ids and the caller, `createdBy`, `role`,
  `expiresAt`, the changed keys, and `ownerUid` and `deleted` from the `let`) come first; its `get`/`exists` calls follow in
  its `&&` chain, inline or in an argument of a function called there, never in a `let`. The paths go in this order, so
  each path tried before a batch's own fails without a call. Invite delete: creator, owner, tombstone cleanup, a creator's under a tombstone (#281), a member's
  expired cleanup (`expiresAt` first), joiner. Member delete: Leave, P6, tombstone cleanup, Remove. Member create: the
  owner's and the joiner's, told apart by `role`. Batches are sized to the worst case above.

## Consequences
* M1-31: Leave keeps at most 8 of the leaver's invite deletes in its batch and Remove member at most 6 of the removed
  member's; more go first, in pages of up to 10, as do the tombstone cleanup's deletes (PLAN 3.1 spike result).
* M1-18: the expired-invite cleanup deletes in pages of up to 10, each through the creator's or the owner's path.
* M2 planning (M2-01): an item write reads its list and, in a shared list, `M` and `LIVE`, so 3 calls and the margin: 5
  item writes a batch in the worst case (list delete, anonymise). Whether production caches like the emulator is unknown;
  only a test on a real project shows it.
* If a later emulator enforces 10 calls for a query or stops caching, an (e) test fails: revisit this ADR.

[^calls]: https://firebase.google.com/docs/firestore/security/rules-conditions#access_call_limits (10 per single-document request and query, 20 per batched write, 10 per operation in it; "Some document access calls may be cached, and cached calls do not count towards the limits"; fetched 2026-11-23)
