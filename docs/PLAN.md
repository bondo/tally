# Tally (repo: bondo/tally) – Implementation Plan

Status: working draft, matched to the owner-approved stories and flow and to the decisions of 2026-11-15 to 2026-11-19
(task OQ-15; OQ-15 decided 2026-11-18, issue #15 comment 6991933333); the plan itself is not owner-approved (see issue #15).

Android app for shared household lists. In v1 every list is private to its creator until the creator shares it
with their household; lists are *plain* or *collection* lists (`docs/product/stories.md`). Changes sync in real
time between members. After v1 (M1, M2 and M6) come undo and redo (M3), then packing lists, trips and barcodes (M4 and M5; section 7, OQ-36, OQ-15).

## 1. Decisions

| Area | Decision |
|---|---|
| Client | Kotlin + Jetpack Compose, single Activity, MVVM + unidirectional state, Hilt DI |
| Backend | Firebase (Spark/free): Auth + Cloud Firestore. **No Cloud Functions** (they need the paid Blaze plan), so all integrity checks live in security rules |
| Sign-in | Google via Credential Manager (the legacy Google Sign-In API is deprecated[^gsi]) **and** email + password with mandatory email verification, both in v1 (OQ-23). Optional TOTP two-step verification for password accounts (OQ-24), only if the Identity Platform upgrade needs no billing (OQ-25). No email-link sign-in (OQ-27). Details: section 3.4 |
| Data location | Firestore database in **`eur3`** (EU multi-region, Belgium and the Netherlands; cannot be changed after creation[^loc]). Firebase Authentication processes data only in the US[^authus]. The privacy text (OQ-30) names both |
| Sync | Firestore snapshot listeners; offline cache on; one document per item; updates write only the changed fields; same-field conflicts resolve last write wins |
| Lists | Private to their creator by default (Q3, VIS-01); the creator may share a list with their household (VIS-02) and stop sharing it (VIS-04). A household is needed only to share (OQ-1). Type `kind` is `PLAIN` or `COLLECTION`, chosen at creation and fixed (OQ-32); M4 adds `PACKING` (a packing list) and `TRIP` (section 3), so four types. Access: the creator does everything; household members of a list shared with their household do everything except stop the share or change its creator or household (OQ-2, OQ-3, OQ-4). A member who joins later sees every list already shared (OQ-16, confirmed 2026-11-18) |
| Items (v1) | Name + "I have it"; collection lists add an optional release year and re-release year (1900 to the current year + 50, OQ-6, OQ-19). Sorted per type (OQ-8, OQ-33), or in "My order", arranged by hand and the same for everyone in the list (ITEM-08), "Missing" and "Have" filters (one at a time, remembered per list on the phone), progress "12 of 30" (OQ-9). Equal names are allowed, with a quiet "Already in this list" hint while typing (OQ-11). An item belongs to its list (OQ-18). No notes, tags, quantity, barcode or search in v1 (stories section 8). From M4 on a line of a packing list or a trip has a number (section 3) |
| Backup | No Firestore backups (they need Blaze). An in-app export of every list I can see (my own lists and lists shared with me) to a JSON or CSV file through the system file picker, in M2, before the first external tester; it also covers data portability (OQ-38, scope decided) |
| Sharing | Households: one per user; members join through a **single-use invite link** (code `<householdId>_<secret>`, a random 22-character secret of 132 bits bound to its household, M1 plan P3, #243; expires after 7 days, can be revoked). Household, invite and sharing actions need a connection (OQ-22) |
| After v1 (M3 to M5 and later) | First, M3: infinite global undo/redo internally for each list, with conflict handling (owner requirement, 2026-11-18, quoted in section 7; plan: `docs/milestones/M3.md`). Then, M4: packing lists, and trips whose numbers are worked out from one packing list by nights and people (section 4; plan: `docs/milestones/M4.md`). Then, M5: barcode scanning (ML Kit + CameraX) and title lookup (UPCitemdb). Not in M1 or M2 (OQ-36 2026-11-17, OQ-15 2026-11-18, section 7) |
| i18n | English + Danish; all strings in resources; CI fails on missing translations. Android 13+: the system per-app language setting, made visible by an auto-generated `LocaleConfig`[^lang]; Android 8-12 follow the phone language; no in-app picker, `minSdk` stays 26 (OQ-12, decided 2026-11-17) |
| Crash reporting | Firebase Crashlytics **off by default**, turned on by an opt-in setting ("Send crash reports")[^crash]; **no Google Analytics**; declared in the privacy text and Play Data safety; in place before the first external tester (decided 2026-11-17) |
| App Check | Play Integrity provider requiring **device integrity only**, not Play recognition or licensing (the default requires `PLAY_RECOGNIZED`, which sideloaded or test builds not installed from Play cannot meet[^pi]); debug provider in CI and the emulator; about two weeks of metrics before enforcing; set up before the first external tester (decided 2026-11-17) and enforced before anyone the owner did not invite joins (owner, #204, section 3.3) |
| AI at runtime | No AI code and no LLM or cloud AI calls (on-device ML Kit only if barcode scanning returns after v1) |
| Distribution | **Google Play internal testing track first** (owner decision 7436548042, issue #582): on merges to `main`, once CI on the merged commit is green (owner decision 7929668571 item 2; `main` is tested one run at a time, so a commit a newer one replaced is skipped, owner decision 7985426907) and at least 10 hours after the last upload, a critical fix aside (owner decision 8226218173), a workflow builds an AAB signed with an owner-held upload key (GitHub environment secrets, never committed; version code = the CI run number) and uploads it to the internal track through a service account limited to testing tracks, reached by Workload Identity Federation; it stays off until the owner's Play setup exists, and Google requires the first bundle to be uploaded by hand. Play App Signing: Google holds the app signing key. There is no GitHub Release on `v*` tags and no GitHub key: the GitHub APK was dropped (owner decision 7459587617 on #663) once the first AAB had been published to the internal track automatically. **Separate keys** (Play app signing and Play upload keys differ), so a debug or locally built APK needs an uninstall before the Play build is installed (cloud data is kept; decided 2026-11-17). The Play internal track is the only install channel: CI no longer uploads a debug APK either (owner decision 7522837739 on #663; tasks M1-216, M1-217). Play account: a standard developer account now (7436548042, not waiting for #120); the 12-tester closed test and production stay deferred until a Play production release is planned. |
| Review | Every change is a PR → CI gates → a separate Claude session with no authoring context reviews it against `REVIEW.md` → fix and re-review until only nits or deferred findings remain (max 4 rounds per batch, then one escalation reviewer decides fix, split or owner) → the orchestrator squash-merges every READY PR that is not owner-only; an owner-only PR waits for the approver's `batch approval:` record (the owner's own only for the owner-retained list, `docs/ORCHESTRATION.md` §1.1, §7.5) |
| Repo | **Public** (unlimited free GitHub Actions minutes). No secrets in the repo; secrets live in GitHub secrets |

[^gsi]: https://developer.android.com/identity/sign-in/legacy-gsi-migration
[^loc]: https://firebase.google.com/docs/firestore/locations
[^authus]: https://firebase.google.com/support/privacy ("Firebase Authentication processes data exclusively in the United States")
[^lang]: https://developer.android.com/guide/topics/resources/app-languages#auto-localeconfig (`androidResources { generateLocaleConfig = true }` plus `res/resources.properties` with `unqualifiedResLocale`; the system setting exists on Android 13+ only)
[^crash]: https://firebase.google.com/docs/crashlytics/android/customize-crash-reports#enable-reporting (manifest `firebase_crashlytics_collection_enabled=false`, then `setCrashlyticsCollectionEnabled(true)` on opt-in)
[^pi]: https://firebase.google.com/docs/app-check/android/play-integrity-provider ("By default, App Check requires the PLAY_RECOGNIZED app recognition label"; the advanced settings can require device integrity instead)

## 2. Repository layout

```
/app                  Android app (Compose UI, navigation, DI wiring)
/core/domain          Pure Kotlin/JVM: models, sorting, filtering, validation (the numbers of a trip in M4)
/core/data            Firestore + Auth repositories, mappers
/core/testing         Fakes (in-memory repositories), test fixtures
/firebase             firestore.rules, firebase.json, rules tests (Jest); firestore.indexes.json comes with the first composite query (none in M1)
/docs                 PLAN.md, ORCHESTRATION.md, ADRs (adr/), milestone plans, product docs
/scripts              verify.sh and guard scripts used by CI and git hooks
REVIEW.md             Review rubric and severity definitions
CLAUDE.md             Agent instructions: the only commands to run, and the rules
```

`core/domain` has **no Android or Firebase dependencies**, so most logic gets fast JVM tests.

## 3. Data model (Firestore)

```
users/{uid}                      { householdId, name?, pinned?,        // only the user; name: AUTH-12 (P9); pinned, archived: my
                                   archived? }                         // pinned and archived lists, at most 500 list ids each; missing = none
households/{hid}                 { name, createdBy|null, createdAt, ownerUid, deleted: bool, // null on a tombstone (M2-16) or after a hand-over that empties it (M2-346)
                                   inviteWindow?, invitesInWindow?,    // invite cap, section 3.1; missing = no window
                                   countedInvite? }                    // upper-case hex SHA-256 of the counted invite's code
households/{hid}/members/{uid}   { role: owner|member, displayName, joinedAt, viaInvite? }
households/{hid}/removed/{uid}   { removedAt }                         // owner only: unsharing still to do
invites/{code}                   { householdId, householdName, createdBy, createdAt, expiresAt }  // code: <householdId>_<secret>
lists/{lid}                      { kind: PLAIN|COLLECTION, name, createdBy, sharedWith: hid|null,
                                   schemaVersion, createdAt, updatedAt,   // lid: Firestore auto-id; no updatedBy (M2 plan L3)
                                   itemCount, haveCount,                  // stored counters (section 3.3)
                                   countedItem?, deleting?,               // counter rule, two-phase delete (section 3.1)
                                   sort?: HAND|KIND,                      // the order everyone sees; missing or unknown = KIND (M2.md 9.2)
                                   historyFrom?, historyPrivate?,         // the start of the history (M3); missing = none; set by a share: older entries are the creator's
                                   historyCleared? }                      // set while the list is being deleted, when its history is gone (M3)
lists/{lid}/items/{iid}          { name, have: bool, releaseYear?, reReleaseYear?,   // years: COLLECTION only
                                   createdBy|null, createdAt, updatedAt, updatedBy|null }  // null = anonymised (proposal, OQ-18)
lists/{lid}/order/hand           { start, startedAt, placed }          // My order (M2.md 9.2): the item ids of the day it was first chosen,
                                                                       // in one text; placed: { item id: place } of the items moved since
lists/{lid}/history/{log}        { uid|null, since, until? }           // a person's log (M3); closed: uid null, until set
lists/{lid}/history/{log}/changes/{cid} { item, before, after, at }    // an entry of it (M3); every key: below
config/app                       { minVersionCode }                    // anyone reads, even signed out; owner edits in the console
```

**Packing lists and trips (M4; not built yet;** [M4](milestones/M4.md) section 2). Two more list types and five fields, no new collection, index or query. M4-06 and M4-06.1 add
them to the block above together with their rules; until then they are here only:
* **On the list:** `kind` is also `PACKING` or `TRIP`, fixed at creation like the others (OQ-32). A `TRIP` has `nights` (1 to 365) and `people` (1 to 50), required, set at creation and never changed.
* **On an item:** `amount`, required in both types: 1 to 999 in a `PACKING` list, 1 to 9,999 in a `TRIP`. In a `PACKING` list also, each optional, `perNights` (1 to 365: the amount is for this many nights) and
  `perPerson` (only ever `true`). All are whole numbers. `have` is always `false` in a `PACKING` list; in a `TRIP` it means packed.
* **A trip is a copy** (M4 K5): it does not store which packing list it came from, because a shared trip would then name a private list.
* **Older versions** skip a list whose `kind` they do not know, so no `minVersionCode` is raised and `schemaVersion` stays 1 (M4 K12; M4-05 proves it for the items, M4-05.2 after M3 for the history).

Lists are **top level**, not under a household: a list exists without a household (OQ-1), and it stays with its
creator when they leave, are removed or the household is deleted (OQ-5, OQ-17), so only `sharedWith` changes and no
data moves. LIST-01 runs two queries: `createdBy == uid` and `sharedWith == myHousehold`. A member who joins later
sees the lists already shared (the second query; OQ-16, confirmed 2026-11-18). An item belongs to the list it is in
(OQ-18): items a person added to other people's lists stay there (v1 shows no adder, M2 plan Q2; M2-37 updates the
stories wording); items others added to that person's shared lists go with those lists (they go with the creator).
`schemaVersion` and the `minVersionCode` field of the app config document let a newer app ask older installs to
update ("Update the app" screen, which links to the Play listing); a sideloaded build cannot be force-updated. "Most recently used" (OQ-35, decided
2026-11-18) is the last time *I* opened the list, kept on the device only (no Firestore reads or writes); lists never
opened on this device follow `updatedAt`. The overview progress counts (OQ-9) are stored on the list doc, `itemCount` and
`haveCount` (M2 plan L2, `docs/milestones/M2.md`; section 3.3). `updatedAt` is the list's "last change" (LIST-01): it moves with a share
change, a rename, a choice of order and every counted item write, not with an item's name or year edit (but when that edit is the first change of a list's history, M3, the list update that starts the history moves it once).

**The history of a list (M3; so far only its rules).** Undo, Redo and the log of changes read a history in Firestore: one log per person in
each list ([M3](milestones/M3.md) H1 to H22, [ADR 0006](adr/0006-history-logs.md)). Its two paths are in the block above
(M3-08, M3-08.1):
* **A log,** `lists/{lid}/history/{log}`: `{ uid, since, until? }`. `{log}` is 20 random letters or digits, never made from the account id, which is
  in `uid` and nowhere else in the history (H7, H8). `since` is when it was made. A *closed* log has `uid: null` and `until`, and stays that way (H9). One person can have two open logs, when two phones each made one offline: both are read, and new entries go to the older.
* **An entry,** `changes/{cid}` in a log: `{ item, before, after, at, base, name?, undoes? | redoes?, step?, mine?, move? }`, written in the batch of its change and never edited. `before` is
  `null` for an add and `after` for a removal, else they hold only the changed fields; an add or a removal holds name, have, years and `createdAt`. `at` is the server's time; `base` is the newest `updatedAt` the writer's phone had seen, or `null`.
  `name` is the item's name on the writer's screen, only on a tick and on an edit that leaves the name alone (H18). `undoes` or `redoes` names the step before it of the same change, in the same log (H2), `step` is `other` or `before`, a half of a conflict, or, only beside `undoes`, `late`: the step it names is a late Undo or Redo of mine that replaced something unseen (H5), and `mine: true` on a removal says that I had added the item (H8).
  `cid` is 20 letters or digits and starts with a running number, which orders entries of one millisecond (H7). A renamed list is an entry with `item: null`, whose `before` and `after` hold the list's `name` alone; it has no `name` or `mine` of its own (H12, M3-19).
  A move in My order, its Undo and its Redo have `move: true`, always the item's `name`, `base` `null`, and `before` and `after` with the item's `place` alone, or nothing when it had or has none of its own (M2.md K16, M3-25.1).
* **On the list,** each missing until it is needed: `historyFrom`, a server time: the list has a history, and a member may read the others' entries only from it on (H10, H13); `historyPrivate: true`, set by a share: there may be entries that only the creator can read; `historyCleared: true`, set while the list is
  being deleted, when the entries are gone (H11).

A member can read who changed what since the last share, with old names and removed items. When someone leaves, is removed, deletes their account or loses the list, what they did stays without a name until the list is deleted (owner, 8046639211).

### 3.1 Security rules (no Cloud Functions, so everything is enforced here)

Every rule below gets at least one allow test and one deny test in the emulator.
A PR that changes a stored shape adds the old shape to the catalogue of older shapes (`OldShape.kt` in `core/data` androidTest, M2-60) and labels itself `test:upgrade` (M2-61).
P1 to P9 are the rules decisions of the M1 plan (`docs/milestones/M1.md` section 8), written into this section by M1-35.
Notation: `uid` is always the caller, `request.auth.uid` (P1, #206), so a path such as `/users/uid` or `members/uid`
is the caller's own doc; `{uid}` in a path is the document id, which a row ties to the caller where it says so. `get`/`exists` see the state **before** a batch, `getAfter`/`existsAfter`
see it **after**. `M(x)` means `exists(/households/$(hid)/members/$(x))`. `O(x)` means
`get(/households/$(hid)).data.ownerUid == x`. `LIVE` means
`get(/households/$(hid)).data.deleted == false`. Every household, member, invite and shared-list rule below
requires `LIVE` **except**: Create household (no doc exists yet); Cleanup; a member's delete of their own member
doc and a creator's list and delete of their own invites, both only when `deleted == true` (P6, #281); and the tombstone read (below); the users-doc set checks the reverse, that the
household is live after the batch (P5). Rules that involve no household need no `LIVE`: `users/{uid}`, the `config` app document, Create
list, the creator's own access to their lists, items and history, and reading and closing one's own open history log (M3).

**Signed in** means `request.auth != null && request.auth.token.email_verified == true`[^ev]. Every rule below,
including the invite `get`, requires it, with two exceptions: the own `users/{uid}` doc needs only
`request.auth != null` (AUTH-06, HH-03), and the `config` app document is readable by anyone, even signed out (so an
old app can say "Update the app" before sign-in or verification). The `config` app document has no client writes. No rule relies on a two-step (MFA) claim.

**Reads**: members (`M(uid)`, `LIVE`) can read the household doc, its members and its invites (a plain member lists
only the invites they created, the owner all: Query invites below, #280); the `removed`
markers are owner-only (no recursive member read rule over the household).
`users/{uid}` can be read and written only by that user, and holds nothing but
`householdId`, which enforces one household per user (HH-01, HH-03), `name`, the user's own name (AUTH-12, P9), and
`pinned` and `archived`, the ids of the lists they pinned (LIST-05, M2-197) and archived (LIST-06, M2-199). The
`householdId` field is always present: the doc is
created with `householdId: null` (first sign-in, or before the first household action), and no write may drop
the field. Deleting the doc is allowed only when `householdId` is `null`, never while it holds a value, live or stale
(P5, #210 item 1; account deletion leaves or self-heals first):
* `name` may be missing (the start gate then shows the name step, AUTH-12; with no doc at all it first asks Firebase about
  the account, which signs out a phone whose account was deleted on another, and asks again 5 s later, as the deletion
  takes the doc before the account; a save that makes a new doc asks first too, M2-315.1); when written it is a string of 1-50 code
  points, not blank (P4, field validation below). The own-doc exception for unverified users (above, Signed in) covers it, so create account
  saves the name before verification. It is not the Auth profile `displayName`, which Google sign-in fills in. The
  member doc's `displayName` is a copy: set from `name` in the create-household and join batches (M1-18) and changed
  together with it in one batch (M1-39); no rule compares the two. Tests (M1-08): allow create with and without
  `name`, an update of `name` alone, by an unverified user too, a 50-code-point name with non-BMP characters; deny a
  51-code-point name, spaces only, a non-string, an unknown field;
* `pinned` may be missing (no pins); when written it is a list of at most 500 entries, each an auto-id (`[A-Za-z0-9]{20}`).
  Rules have no loop, so they check the entries joined with commas: the length (20 characters an entry and a comma between two)
  and a regex. The length keeps one entry from holding many ids, past the limit. No `get` or `exists`: whether the list exists is
  not checked. The app sends one id at a time by `update()` with `arrayUnion` or `arrayRemove`, never `set(merge)`, which could
  bring back the document of a deleted account (`docs/milestones/M2.md` N1, N2). Tests: `firebase/test/pins.test.ts`.
  **One-way (N3):** once someone has pinned a list, also when nothing is pinned any more (the last unpin leaves an empty
  `pinned`), rules from before M2-197 refuse every update of that person's document (a new
  name, joining or leaving a household), so rules without `pinned` are never deployed again: a problem is fixed forward;
* `archived` (M2-199) has the same check, limit, writes and tests as `pinned`, and the same one-way: rules from before M2-199 are
  never deployed again. Archiving adds the id to `archived` and takes it from `pinned` in one `update()` (N13). Bring back takes
  the id from `archived` and from `pinned` in one `update()`, so the list comes back not pinned (LIST-06.4). The rules do not
  refuse an id in both, which two phones can leave: the app then lets archived win;
* set (`null` → `hid`) only together with `existsAfter(/households/hid/members/uid)` **and**
  `getAfter(/households/$(hid)).data.deleted == false` (the create-household and join batches; P5, #210 item 2: a user
  cannot point back at a tombstone whose cleanup still keeps their member doc); a direct change from one household to
  another is denied;
* cleared (`hid` → `null`) only when `!existsAfter(/households/hid/members/uid)` (in the Leave batch, after
  a removal, or under a tombstone once the user's own member doc is gone: P6 deletes it first or in the same batch,
  and the owner's cleanup deletes the owner's). The owner never writes another user's doc: a removed member's or a
  deleted household's former member's app sees the stale value at start and clears it itself (self-heal; the tombstone's own owner clears it after the cleanup instead, see Delete household).
  The start does not wait for that check: it runs behind the home (M2-46). While the app runs it checks again when it comes to the front or a household read is refused (M2-117). Either check shows a notice only after two server reads that both give it. A removal also needs `users/{uid}`, read in a transaction, to still hold that household, as a `get()` can be answered by a listener that lags (M2-299).
  OK on a notice reads the membership once more and writes only if that read gives the same notice, so a notice left open on a second device does not undo a rejoin made before the OK; another notice (removed, then deleted) is shown instead once a second read gives it too, and a failed read writes nothing, so the next check raises the notice again (M2-156).
  Self-heal order: first set `sharedWith = null` on the user's own lists shared with the stale `hid` (all
  pages; M2), then, for a tombstone, delete the user's own invites (#281) and member doc (P6, Delete household row), then clear `householdId`. Join needs a cleared value, so the person cannot rejoin, and so
  re-share their lists, before the unsharing has finished (OQ-5). Each of these writes to the lists, the member doc and the users doc is a one-attempt transaction, not a
  queued write: one that loses the connection fails and is done again at the next start, instead of waiting on the phone and landing after a rejoin and a share on another device (M2-156.1). A write still on its way when the self-heal gives up can arrive a little
  later: an unshare page therefore reads `users/{uid}` first, which a rejoin changes, so the page is not sent when it names another household (M2-156.1.1) and the server refuses it when the rejoin came after that read, and the rules refuse a late clear while the person is a member.
  A list the server already holds as `deleting` is left out of every unshare by its creator: it stays shared until its delete ends, which the creator's next start finishes too. A list flagged and deleted after the query makes the rules deny its whole page: the lists are queried and sent again, up to three tries, here and after Delete household (M2-173.1). A rejoin and a share on another device between two of those tries are undone, as they are just before the first page (accepted, M2-156); not after a Leave or a Delete household (their rows below).
* Tests (M1-08, member and household docs seeded with rules off): allow create with `householdId: null`, set while the
  own member doc exists in a live household (the create-household and join batches themselves: M1-10, M1-54), clear after
  removal, clear under a tombstone once the own member doc is gone, delete the doc when `null`; deny create with a household, set without
  membership, `hid1` → `hid2`, clear while still a member of a live household, clear while the own member doc still exists under a tombstone,
  drop the field, delete the doc while
  `householdId` holds a live household and while it holds a stale one (after removal, and a tombstone; P5), set
  `null` → the id of a tombstone while the user's member doc still exists there (P5), any write to another user's doc
  (all M1-08). Tests where the Leave and P6 member-doc deletes exist: allow the clear in the Leave batch (M1-11) and in
  one batch with the P6 delete under a tombstone (M1-95). A user may also `get` their own `members/{uid}` path in any household (it may not
  exist) and the household doc while it is a tombstone and their `householdId` points at it: that is the
  signal for the HH-06 "household deleted" dialog and for the self-heal, except for the tombstone's own owner (`ownerUid` is the user), whose start, or return to the app, resumes the cleanup and the owner's clear (Delete household row) with no HH-06 dialog and no self-heal clear.
A list is readable by its creator (`createdBy == uid`) always, and by others only when
`sharedWith != null && M(sharedWith) && LIVE(sharedWith)`. Items follow their list (`get` of the parent list). Item rules match `/lists/{lid}/items/{iid}`, never a bare `/lists/{lid}/{document=**}`: with `rules_version = '2'` that also matches the list doc, so the item rule would apply to list writes too (the #199 trap). The order document (`match /order/hand`) is got by whoever reads the list; no query. M2 deny test: a write to the list doc (`createdBy`, `sharedWith`, `kind`) that only the item rule would allow.

[^ev]: https://firebase.google.com/docs/reference/rules/rules.firestore.Request#auth

**Writes**, path by path:

| Path / action | Allowed when |
|---|---|
| Create household + owner (one batch) | Household: `hid.matches('^[A-Za-z0-9]{20}$')` (Firestore's auto-id; P3, #243), `!exists(household)`, `createdBy == ownerUid == uid`, `deleted == false`, **and** `existsAfter(members/uid)`. Member doc: its id is `request.auth.uid` (P1, #206) **and** `!exists(household)` **and** `getAfter(household).ownerUid == uid` **and** `role == owner` **and** `joinedAt == request.time` (as in Join) **and** the one-household check (below). Tests (M1-10): deny a member doc for another uid, alone and as a second member doc next to the caller's own; deny a household id of 19 or 21 characters or with `_`, `-`, `.` or `*` (P3); allow the 20-character auto-id. The P4 key and length tests of both docs are in field validation (below). Household docs are never deleted: no rule allows `delete` on `households/{hid}`, for anyone, live or tombstone (see Delete household). So `!exists` can never be true again for an id that has existed. A former creator can't become owner again, and nobody can reclaim leftover data. Tests: deny re-creating a deleted household's id (tombstone in place), also by its former owner with the owner member doc in the same batch. The app first waits up to 5 s for what the phone has queued (the name step's name can still be on its way, M2-228) and ends the create as failed when it is not all sent. Firestore runs the transaction again when its answer was lost (up to 5 times, about 8 s; without a connection for longer it ends as failed, also when it landed); a create that then finds its own household id in `users/{uid}` is made (M2-315). |
| Create invite `invites/{code}` | `M(uid)` of `householdId`; `createdBy == uid`; `createdAt == request.time`; `expiresAt <= request.time + duration.value(7, 'd')`; `code.matches('^[A-Za-z0-9]{20}_[A-Za-z0-9_-]{22}$') && code.split('_')[0] == householdId`: the code is `<householdId>_<secret>`, the secret 22 characters from a secure random source (132 bits), so a deleted code can be re-created only for its own household (P3, #243, #210 item 3; no data goes into the pattern, so the check holds on its own); `householdName == get(/households/$(householdId)).data.name` (P2, #200; spike (e) counts the read). No updates. The app sets `expiresAt` a margin inside the 7 days (for example 7 days minus 1 hour): a device clock ahead of the server's would be denied, and emulator tests cannot show it (the emulator shares the test's clock). Tests (M1-12): allow a member's create with the household's name and a well-formed code; deny a stored name that differs from the household's, a code with another household's prefix (a revoked or used code of `h1` re-created by a member of `h2`, the #243 probe), a secret of 21 or 23 characters or with a character outside the alphabet, a code without the prefix, and a create by a member of a household seeded (rules off) with a 20-character id holding `.` or `*` that names another household's code. Accepted residual (P3): a member of the same household can re-create a revoked code of that household, except its last counted one (its hash is still `countedInvite`; M2-15.1, #706); they could send a new link anyway. **Invite cap** (M2 plan L8, #204; M2-15 writes the rule and its tests): at most 20 invites are created per 24-hour window per household. The window is fixed: it opens at the first invite after the last window ended, so up to 40 can fall within one rolling 24 hours (20 at the end of one window, 20 at the start of the next). The household doc holds `inviteWindow` (timestamp), `invitesInWindow` and `countedInvite` (the upper-case hex SHA-256 of the counted invite's code, `hashing.sha256(code).toHexString()`); the first two are both present or both missing (no window yet); field validation: `inviteWindow is timestamp`, `invitesInWindow is int`, `countedInvite.matches('^[0-9A-F]{64}$')`. Every invite create is one batch with one household update of one of two shapes: **+1**: `inviteWindow` stays as it is, `request.time < inviteWindow + duration.value(1, 'd')` (the stored value), `invitesInWindow` up by exactly 1 and the result `<= 20`; **new window**: only when the keys are missing or `request.time >= inviteWindow + duration.value(1, 'd')` (the stored value), with `inviteWindow == request.time` and `invitesInWindow == 1`. Both shapes set `countedInvite` to the new invite's hash and change nothing else (`affectedKeys().hasOnly(['inviteWindow', 'invitesInWindow', 'countedInvite'])`, and `hasOnly(['invitesInWindow', 'countedInvite'])` for +1). The household update rule lets a member (`M(uid)`, `LIVE`) make only those two changes, checked on `resource` and `request.resource`. The invite create checks the same two shapes with `get(household)` (before the batch) and `getAfter(household)` (one more call, as the name check already reads the household) **and** `getAfter(household).data.countedInvite == hashing.sha256(code).toHexString()`, so one counted update admits one invite: a second invite create in the same batch names another hash and is denied (as `countedItem` binds one item, Items below). The hash shows members nothing of the code (132-bit secret, #280 holds). The client writes +1 with `FieldValue.increment(1)` and a new window with `serverTimestamp()` (an absolute count would deny one of two members creating invites at once), computes the hash in Kotlin (SHA-256, upper-case hex), reads the household doc, picks the shape from its window and, on a denial, retries once with the other shape (a guess near the end of a window can be wrong); the retry of a new window inside a live window is denied, as it should be. The rules tests and `model.ts` share one TypeScript helper (Node's SHA-256, upper-cased; no hex literal), and the `:core:data` emulator test of the create-invite batch proves the app's hash against the rules. When both shapes are denied and the household doc shows 20 in a live window, the app says the household's invite limit is reached until the window ends (new en and da strings, with the time), not the generic "Try again" (M2-15, with a test). Tests (M2-15): allow the 20th, a new window at `inviteWindow + 1 day` and later, a new window on a household without the keys; deny the 21st, a new window inside a live window (an early reset), a +1 that moves `inviteWindow` forward or back, a +1 on a household without the keys, an update that changes only `countedInvite` (count +0), a new window with `invitesInWindow` other than 1 or `inviteWindow` other than `request.time`, a `countedInvite` that is not 64 upper-case hex characters, a decrease, two invite creates with one +1, a `countedInvite` that is the hash of another code, an invite create without the household update, a household update with another key, and the update by a non-member or under a tombstone. Why a rate and not a count of open invites: counting open invites needs one counted delete per batch, which breaks the Leave, Remove, Join and cleanup batches of M1. Accepted residual: the household update rule cannot see the invite (it holds only the hash), so a member can use up the household's 20 for a window without sending an invite. |
| Read one invite (`get`) | Any signed-in user with a verified email (they need the code). The join screen shows the invite's `householdName`, never a name from the URL (P2, M1-20). Under a tombstone (`LIVE`) and for a code that does not exist (used, revoked or never made) the get is denied; M1-20 shows HH-03's message for either. Tests (M1-12): allow a verified non-member with the code to read it, `householdName` included. |
| Query invites (`list`) | Only queries filtered on `householdId == hid` where `M(uid)`; a plain member's query also on `createdBy == uid`, the owner's (`O(uid)`) on `householdId` alone, so a member sees and revokes the invites they created and the owner all of the household's (HH-02). Owner decision on #280 (M1-O12, #15 comment 7081223083): a plain member cannot list another member's open code, with which they could rejoin alone after a removal. Open residual for the owner to rule on (R1-03 of PR #371; #280 stays open until then): a former owner keeps the codes they listed as owner, so after a transfer (M1-53) and a removal or Leave they could rejoin alone with one still open (7 days at most) while its creator is a member; accept it, as Remove member accepts its 7-day window, or mitigate, for example by revoking the household's open invites on a transfer. Nobody can enumerate other codes. Tests (M1-12): allow a plain member's query on `householdId` and `createdBy == uid` and the owner's on `householdId`; deny a plain member's query without the `createdBy` filter or with another member's uid, a query without the `householdId` filter or on `householdId in [mine, another]`, a query by a non-member, a removed member or another household's owner, and a plain member's under a tombstone on `householdId` alone or on another member's `createdBy`. Under a tombstone the owner's cleanup lists on `householdId` alone and a creator their own on `householdId` and `createdBy == uid` (#281, Delete household row). Accepted residual, as P6's delete of no doc: that query needs no `M(uid)`, so a signed-in user who knows a household id (an invite code's prefix) gets an empty result for a tombstone and a denial for a live household, and so learns that it was deleted; nothing else. |
| Delete invite | Its creator or the owner (revoke); **any member** once `expiresAt < request.time` (cleanup; since #280 the app's cleanup uses the creator's and the owner's paths, see Expired invites, and this path stays: it deletes only invites no join accepts); the joiner in the join batch (below). Under a tombstone: the owner's cleanup and its creator (#281, Delete household row). |
| Join (one batch) | Create `members/{uid}`, its id `request.auth.uid` (P1, #206), with `role == member`, `joinedAt == request.time`, `viaInvite == code`, where: `!M(uid)` before the batch; the invite exists, points at `hid` and hasn't expired; the invite's creator is **still a member** (`M(invite.createdBy)`); **and** `!existsAfter(invites/{code})`, so the join is only valid if the same batch deletes the invite. That delete is allowed only if `!M(uid) && getAfter(member).viaInvite == code`, so an existing member can't burn someone else's invite. Single use follows from the delete. The member create also needs the one-household check. Tests (M1-54, P1): deny the #206 batch (the caller's own member doc, a member doc for another uid, the invite delete and the caller's users-doc set), and a batch whose only member doc is for another uid. The app first waits up to 5 s for what the phone has queued (the name step's name can still be on its way, M2-228) and ends the join as failed when it is not all sent. When `users/{uid}` already holds the invite's household and the own member doc is there, the user has joined and nothing is written: Firestore runs the transaction again when its answer was lost, within the limits of the create (M2-315). |
| One-household check (member create in Create household and Join) | `exists(/users/uid)` **and** `get(/users/uid).data.householdId == null` **and** `getAfter(/users/uid).data.householdId == hid`, so the same batch must write the users doc. A missing doc fails the check (no bypass by deleting it). A stale value (after removal or deletion) must be self-healed first. Deny tests: join or create without the users-doc write; with no users doc; while `householdId` points at another household. The extra `get`/`getAfter` count in spike (e). |
| Update own member doc | Only `displayName` may change (`affectedKeys().hasOnly(['displayName'])`), 1-50 code points, not blank (P4). Tests (M1-10): allow exactly 50 code points; deny 51, spaces only, Unicode spaces only (M1-90), another member's doc, an added field. |
| Leave | A member who is not the owner (`!O(uid)`) deletes their own member doc. The client also deletes that member's invites (allowed: the creator may delete their own invites) and sets `sharedWith = null` on the lists they created (allowed: creator), so those lists go with them (OQ-5). Order, as for the self-heal: first unshare the user's own lists shared with `hid` (all pages; M2), then send the Leave batch (member delete, invite deletes, users-doc clear), so an interrupted Leave leaves a member with private lists, never shared lists with no way to resume (a list being deleted stays shared until its delete ends, M2-173.1). The unshare pages and the batch are one-attempt transactions, not queued writes, and each reads `users/{uid}` and the own member doc first: they are sent only while the person is in no other household and did not join this one again since the Leave's first read (`joinedAt`), and the server refuses them when one of the two changed after the read. So a Leave that loses the connection at one of them ends as failed instead of waiting, and cannot undo a rejoin, a new household or a share made on another device meanwhile (M2-156.1.1); a page of invite deletes beyond the batch is still a queued write, harmless when it lands late. Transactions go past the phone's write queue, so the Leave first waits up to 5 s for what the phone has queued, and ends as failed when it is not all sent: the rules would deny a change to another's list after the Leave. What stays: a rejoin before that first read is answered, and a Leave whose batch landed but whose answer was lost ends as failed, without the last unshare below. After the batch the client unshares once more, for a list the user's other phone shared before the batch landed (M2-147), querying and sending again, up to three tries, when a page is denied (a list deleted after the query); best effort: if that fails, such a list stays shared until its creator stops sharing it. Tests (M1-11): allow the Leave batch with the users-doc clear; deny the owner's Leave, a member's delete of another's member doc, and a Leave without the own member doc (`M(uid)`: a removed member self-heals instead). |
| Remove member | `O(uid)`, and the target isn't the owner before **or after** the batch (`target != getAfter(household).data.ownerUid`), so a batch can't hand ownership to someone and remove them at the same time. The same batch deletes the removed member's open invites and writes the marker `households/{hid}/removed/{uid}` with `removedAt == request.time`: a create **or an overwrite** of a leftover marker, so removing the same person again after a rejoin works (the member delete requires `getAfter(removed/target).data.removedAt == request.time`). Write: only `O(uid)`, only when `M(target)` before and `!existsAfter(members/target)`; the marker holds only `removedAt` (P4). Read, list and delete: only the owner. Tests (M1-11): allow remove, rejoin, remove again; deny a marker create or overwrite with another field (P4); deny a non-owner write, a write while the target stays a member, a non-owner member reading, listing or deleting a marker. **M1 writes and deletes it**: M1 has no lists, so the owner's client deletes the marker right after the Remove batch; M2 inserts the list unsharing below before that delete. The owner's client then sets `sharedWith = null` on the removed member's lists shared with this household, in pages (query `sharedWith == hid && createdBy == target`; allowed to the owner only when `!existsAfter(members/createdBy)`; OQ-5), and deletes the marker last; an unfinished marker is resumed at the owner's next app start. If an unshare is denied because the person is a member again (rejoined through another invite) or the household was deleted meanwhile (the client reads both from the server), the client deletes the marker instead of retrying; denied for another reason, such as a list its creator unshared or deleted after the query, it queries and sends the pages again, and after three denied tries leaves the marker for the owner's next start (M2-147); cleanup deletes any markers left. The removed member's own app also unshares them at its next start (creator path). Until one of them finishes, the remaining members can still read those lists, which they could already read; the removed member loses access to everyone else's lists at once. A list query on `sharedWith` cannot also check that the creator is a member, because rules are not filters: the condition would depend on each document's `createdBy`. Even if that cleanup is skipped, the `M(invite.createdBy)` check makes those invites unusable while the person is not a member. Accepted residual risk: if they rejoin through someone else's link, any of their old invites that haven't expired (7 days at most) start working again. |
| Transfer ownership (one batch) | Updates `household.ownerUid` and the `role` of both member docs. Household update: `O(uid)`, only `ownerUid` changes, and `createdBy` if it becomes `null` (M2-346, R-02 of code review 3: the uid of whoever made the household need not stay on it after they left; the app writes it from M2-347 on, once these rules are live; another id there is denied, and so is `createdBy` without the transfer), the new owner is a member both before and after the batch (`M(new)` and `existsAfter(members/new)`), **and** after the batch the old owner's member doc has `role == member` and the new owner's has `role == owner` (`getAfter(members/<old ownerUid>).data.role` and `getAfter(members/<new ownerUid>).data.role`; two more calls, counted in spike (e)), so a partial transfer is denied. Each member-doc update: only `role` changes, `O(uid)` before the batch, and the new role equals `getAfter(household).ownerUid == thisDoc ? owner : member`. The household's one whole number, `invitesInWindow`, stays whole in this update and in the soft delete ("Whole after every update" below; M2-325); one already stored as a double may stay, so it blocks neither. `ownerUid` is the single source of truth, so there is always exactly one owner. `role` is a cached copy for display, and rules use `O(x)`. The caller check is `O(uid)`, never `M(uid)`: only the current owner can transfer, so a plain member cannot make themselves owner. Tests: allow the owner's transfer batch, also on a household seeded with `createdBy: null`, and with `createdBy` emptied in it; deny it with any other value there, and `createdBy` emptied without the transfer (M2-346); deny a plain member setting `ownerUid` to themselves, with a single household-doc update and with the full transfer batch (the member-doc updates also need `O(uid)`); deny a signed-in non-member setting `ownerUid` to an existing plain member (the role checks deny any household update without both role updates, so a plain member's full batch is the case that tests the caller checks); deny a transfer to a non-member; deny partial transfers: the household update with no role updates, with only the old owner's role update (no owner), and with only the new owner's role update (two owners). |
| Create list | `lid.matches('^[A-Za-z0-9]{20}$')` (Firestore's auto-id, as P3; the client never picks it); `createdBy == uid`, `sharedWith == null`, `kind` in `PLAIN`, `COLLECTION`, `itemCount == 0`, `haveCount == 0`, no `countedItem`, no `deleting` (M2 plan L3), plus field validation (below): the name is 1-80 code points, not blank. Signed in only (a verified email); no household call. Tests (M2-07): allow a create with counts 0, an auto-id, both kinds, a name of exactly 80 code points and one with non-BMP characters; deny a `sharedWith` set, a count above 0, a `countedItem` or `deleting` key, an unknown key, another uid in `createdBy`, an id of 19 or 21 characters, a `kind` outside the two, 81 code points, a blank name, and an unverified token. |
| Update list | The creator, or a member of `sharedWith` while `LIVE` (OQ-3). `kind`, `createdBy` and `createdAt` never change; there is no `updatedBy` on lists (M2 plan L3: no story shows who last changed a list). Every update sets `updatedAt == request.time` and is one of five shapes (M3 adds `historyFrom`, `historyPrivate` and `historyCleared`: the History rows below), each checked with `affectedKeys().hasOnly(...)`: (1) **rename**: `name` and `updatedAt`. (2) **`sharedWith`** and `updatedAt`, changing only: by the creator, `null` → their own household (`M(uid)`, `LIVE`) or back to `null` (VIS-02, VIS-04, and the self-heal after leaving, removal or deletion); by the owner in Remove member (above), to `null` only. The creator's two are never queued (M2-333, SYNC-03): what the phone has queued is sent first (up to 5 s; after that the change is not sent), then the change goes as a transaction with one attempt, as the Leave's writes do, so one that loses the connection is not sent later and the screen of the list says that it could not be changed, or the home when the list was left meanwhile (M2-335.1.1), but not once the list is shown as asked, as when it landed and its answer was lost (the home can take rows from the phone's copy as read, so till the server answers it can still say that such a change failed: #1986); one change of a list is sent at a time, and the menu has both off till it is answered (M2-335.1); a sign-out waits for it, or asks. A share reads the list in its own transaction, past the listener of the open list, which can lag (M2-299), and is sent only while that list is private, not being deleted and not of a newer `schemaVersion`; an answer to that read that took over 5 s counts only when the list is as the phone last heard it at the tap (the same `updatedAt`). The server refuses the share when the list changed after that read, so one that hangs does not undo a stop sharing made on another device. A stop sharing reads nothing first, as any member's change would refuse it. A list that is already as asked is done (M2-335), as when a first try landed and its answer was lost: private, or shared with the household its creator is in now, not with another one. After a change that failed or was not sent, and before a stop sharing of a list that the phone shows as private, a read of the server decides that, in a transaction as well, never the phone's copy. Accepted: one that hangs can still make a list private that its creator shared again from another device within about a minute; a stop sharing made on another device in the up to 5 s before the share's read is answered, or while what the phone has queued is sent, or while the list is first read at the tap (when the open list has no answer yet; that read has no time limit, so on a connection that hangs this can take longer than 5 s), is undone by the share; a share whose read took longer than that is refused when the open list lags or a change of this phone was unsent at the tap; a change of this phone made between that read and the share refuses the share, as an add can on a slow connection, and it is not sent once more: another device can have shared the list and stopped sharing it before that add, and the server's list would look the same; and a change that landed and whose answer was lost says that it could not be changed when the server cannot be read right after it either; the next try, once the server answers, says that it is done. (3) **Counter write** (`itemCount`, `haveCount`, `countedItem`, `updatedAt`), allowed only together with the item write it counts, see Items below. (4) **`deleting`** and `updatedAt`, see Delete list below. (5) **`sort`**, `HAND` or `KIND`, and `updatedAt`, never while the list is `deleting`, the first time only with the order document after the batch, see Order of a list below. A member of `sharedWith` may do (1), (3), (4) and (5), never (2) except by the household owner's unshare. The list read rule does not change: the creator always, a member of `sharedWith` while `LIVE`. Tests: M2-07 (rename by the creator), M2-08 (shape 2 and a member's rename), M2-14 (the owner's unshare), M2-10 (shape 3), M2-11 (shape 4), M2-270.2 (shape 5); allow each shape by each caller named above; deny a mixed-shape update (a member's rename plus a `sharedWith` change, a rename plus a counter key, a rename plus `deleting`), an update without `updatedAt == request.time` in each shape (each shape is its own clause: M2-07 for 1, M2-08 and M2-14 for 2, M2-10 for 3, M2-11 for 4, M2-270.2 for 5), an added `updatedBy` key, and a change of `kind`, `createdBy` or `createdAt`; and the caller denies: another user's rename of a private list (M2-07), a rename by a non-member and by a removed member (M2-08), and, by a tombstone member (their member doc still there after the soft delete, seeded with rules off, in a batch the rules would allow under a live household, so only `LIVE` can deny it), their rename and a creator's share into that household (M2-08), their item create, update and delete (M2-09; the counted batch from M2-10 on) and their flag, flagged item delete and list delete (M2-11), and the owner's unshare under a tombstone once the creator's member doc is gone (M2-14). |
| Items: create, update | Same people as Update list, and only while the list is not `deleting` (deny both, see Delete list). Years only in `COLLECTION` lists. Item name 1-200 code points, not blank (M2 plan L1). **Counted writes (M2 plan L2, #207).** The list doc stores `itemCount` and `haveCount`. Outside a list delete, every item create, delete and change of `have` is **one batch**: the item write plus a list update that changes the counts by `FieldValue.increment(±1)` and sets `countedItem` to the item's id (one counted item per batch) and `updatedAt`. The item rule requires `getAfter(list).data.countedItem == iid` and the matching change of `getAfter(list)`, so one +1 counts one item (two item creates, or two ticks, with one list update that names one of them are denied): a create raises `itemCount` by 1 and `haveCount` by 1 when the new item has `have == true`; a delete lowers `itemCount` by 1 and `haveCount` by 1 when the stored item had `have == true`; an update that flips `have` moves `haveCount` by +1 or -1, leaves `itemCount` and changes only `have`, `updatedAt` and `updatedBy` (`affectedKeys().hasOnly(...)`); an update that leaves `have` as it is (name, years) writes no list and may not touch the counters. So the edit sheet's one Save (wireframe 08, ITEM-02) sends a name or year change as its own uncounted update and the flip as the counted batch, and a denied flip never takes an edit with it (SYNC-02: changes to different fields are both kept). The list's counter write (Update list, shape 3) is allowed only when the item named by `countedItem` changes that way in the same batch (`exists`/`existsAfter` and `get`/`getAfter` of it), and a list write that counts nothing is denied. So the counts only follow real state changes and always equal a recount: a second "I have it" on an item already ticked (another phone, offline) is denied as a whole batch, so is a second delete of the same item and a delete of a missing item. The client treats such a denial on a list it can still read as benign, with no SYNC-02 message (the server already holds that state); a counted batch holds nothing but the counted change, so nothing else is lost with it. **Cap (M2 plan L8, #204):** the counted create requires `getAfter(list).itemCount <= 2000`, which denies the 2,001st item; the add-item UI says the list is full. **Create:** `iid.matches('^[A-Za-z0-9]{20}$')` (Firestore's auto-id, as P3; #996), `createdAt <= request.time` (OQ-37), `updatedBy == uid`, `updatedAt == request.time`, and `createdBy` is one of: the caller; `null`; the list's `createdBy`; or a uid with a member doc in the list's `sharedWith` household (`M(createdBy)`, one call, evaluated only on that path) (M2 plan L5, owner decision 7000527780, section 3.2). A normal create writes the caller, and the client's Undo writes the original adder when that holds and `null` otherwise, so an Undo never brings back the uid of a person who left, was removed or deleted their account. Accepted residual: a member can name another current member, or the list's creator, as an item's adder; v1 shows no adder (M2 plan Q2). **Update:** `createdBy` and `createdAt` never change, with one exception: **anonymise** (OQ-18; the owner decided only that the person's name is removed, the shape is the planner's, kept as the working design in #15 comment 7000527780). An update that only sets `createdBy` and/or `updatedBy` to `null`, changes nothing else (`have` included, so no counter write) and leaves `updatedAt` as it is, by anyone who may update the item, where each uid it nulls is the caller's own (AUTH-04) or a former member's (Q1 A, owner decision 7459231100 on #640; M2 plan L6, L7; M2-13): a uid that is neither the list's `createdBy` nor `M(uid)` of its `sharedWith` household, so on a private list any uid but the creator's. That covers a removed member, a leaver, a member of a household the list is no longer shared with, and, under a tombstone, a member once their member doc is gone (the cleanup or P6); a member doc that still exists counts as a member. One `M()` call per such uid on a shared list, evaluated only on that path (the own uid, the creator's and a private list make none), so a page of these updates holds 3 items (M2 batch sizes below). Any member who opens a list nulls the former members' uids this way (M2-25). Tests: M2-09 (fields, years, names, `createdBy`/`createdAt` changes, years in a `PLAIN` list), M2-10 (the counted writes, the cap: allow the 2,000th and deny the 2,001st, a create without the list update, a list update that counts nothing, a second tick, a second delete, a delete of a missing item, a count off by one or by two, two item creates, ticks or deletes with one list update that names one of them, a delete without the list update, a name or year change inside a counted flip, and M2-09's caller denies (a non-member's and a tombstone member's item create, tick and delete) resent as counted batches the rules would allow for a live member, so only the caller check denies them), M2-12 (Undo create and own-uid anonymise: allow the caller, `null`, the list's creator, a member of the household; deny a uid of a non-member, a former member and a stranger; anonymise: allow the person's own uid → `null`, deny another user's uid → `null`, any other field changed in the same write, `updatedAt` changed, `null` → a uid), M2-13 (former members: allow a removed member's, a leaver's and another household's member's uid → `null`, alone or with the caller's own, by a member, the owner and the creator; any uid but the creator's on a private list; a tombstone member's once their member doc is gone; a page of 3 items with six former members' uids; deny a current member's uid, the creator's (a member or not), a tombstone member's while their member doc stays, a former member's uid → another value, any other field or `updatedAt` changed, a caller who may not update the item, a deleting list, a page of 3 with one current member's uid), M2-146 (the id: allow an add and an Undo under an auto-id, and a tick, a rename and a delete of an item stored under a short id; deny an add and an Undo under an id of 1, 19 or 21 characters, of 1,500 bytes, or with a character outside `A-Za-z0-9`). |
| Order of a list (My order, M2-270.2, the moves M2-270.2.1; M2.md K7, K8, K10, K12, K14, K19) | `order/hand` under the list, by the same people as Update list. **Create** (the start), once: `start`, the ids of all items in one text, `^([A-Za-z0-9]{20})*$`, at most 2,000 (none for an empty list); `startedAt == request.time`; `placed` an empty map; and after the batch the list has `sort == HAND` and is not `deleting`, so no document without `sort` can stand in the way of a later start. A second start is an update that changes `startedAt`, which is denied: of two phones that start offline the first to arrive wins. **Update** (a move): `placed` alone, one or several places set or taken out, whichever order the list shows, never while the list is `deleting`; at most 4,000 places (entries of removed items stay), each under an id of `[A-Za-z0-9]{20}` and `^[0-9A-Za-z]{0,49}[1-9A-Za-z]$`. Accepted: the rules see the places as one joined text, so a value that is no text but reads as a place, such as `true`, passes (two places in one entry do not); only a modified app writes one, and the app reads it as no place. **Delete**: only while the list is `deleting`, also when there is none. Tests: allow each by the creator and by a member; a start with no ids and with 2,000; `sort` alone afterwards, both ways; one place, two in one write, one taken out, one of 50 characters, the 4,000th; the delete with the list. Deny a start with 2,001 ids, a place, another key or another `startedAt`, a second start, `sort` without the document, the document without `sort`, another value of `sort`, a move with `start`, `startedAt` or another key, `placed` that is no map, a place that is empty, of 51 characters, ends in 0 or has another character, two places in one entry, a key that is no item id, the 4,001st place, a move while the list is `deleting` or gone, a delete while the list is not `deleting`, a query, and each by a stranger, a former member, a tombstone member and an unverified token. |
| Delete list, items | Same people as Update list. **Two-phase delete (M2 plan L4, #208).** An update sets `deleting: true` (only that key and `updatedAt`; never back to false or removed). While `deleting` is set, item creates and updates are denied and an item delete needs no counter write; the list doc may be deleted only while `deleting == true` (a list with a history also needs `historyCleared`: the History rows below), and so may its order document (Order of a list). The client sets the flag, deletes the items it read from the server in pages of 5, then the list, in one batch with its order document when the list it read from the server has `sort` (M2-270.7; no order can start once the list is flagged). A pass reads the items only after its own flag write is acknowledged (it awaits the write's task; after a restart, `waitForPendingWrites()`), so no item added before the flag reached the server is missed; a server get of the list is no such check, since `Source.SERVER` shows pending writes. The overview hides a `deleting` list, and any client that can read one finishes the delete at its next app start (resume), not when its listener sees the flag, so the flagging client is not raced at once. The resume runs once a day per process and sign-in, but a run the server did not answer (a start offline) or that stopped in the middle does not count: it runs again when the app next comes to the front (M2-173). A run that stopped only for the day's budget for the entries of the history (section 3.3, H16) counts for that day. The first time that the app comes to the front on a later day (they end at midnight Pacific, as for the budget), it runs again in the same process too, as a phone can keep one for days (M3-12.1.2.2). With under 1 MiB free on the phone a run looks for no lists, or its pass stops before the next page, and it does not count either (M2-372.4); the flagging client's own pass stops too, and a later start finishes it. On one phone the passes on a list take turns, each waiting for the answer to what the one before it sent (M3-12.1.1): a read shows this phone's own unanswered deletes as done, so a second pass beside the first could take a log of the history for empty that is not. Finishers on two phones can still overlap (two starts, or a resume next to the flagging client), so: while flagged, the item delete rule has the caller check of Update list and reads the list, never the item (`resource`), so a page that holds an item another finisher already deleted is still allowed while the list exists; once the list is gone every step is denied, or, when it goes just after the rules looked, the update that says that its history is gone finds no list (M3-12.1.3.1). After either the finisher re-reads the list from the server. A denied re-read counts as finished, with no SYNC-02 message: the list read rule reads `resource.data`, so a get of a deleted list is denied just like one the caller can no longer read, and this finisher is done either way (whoever can still read a list that still exists, the creator always, finishes the rest at a later start; M2-21 handles a denied delete step of a `deleting` list as finished, never access lost; moved from M2-06, whose classification takes counted batches only, R2-03 on #667). Only a re-read that returns the list, still flagged, re-queries the items from the server and retries. A re-read that returns it without the flag means the flag itself was refused (rules changed while it was queued): the flagging client sends it once more, not on a list a newer app wrote, keeps the list hidden meanwhile, and then tells the user that 1 change could not be saved (SYNC-02.6, M2-324). When the connection drops during the re-read after a refused flag, it is made again once the server answers, 5 times in all; never answered, the flag is not sent again and the user is told (M2-371). A connection lost after the server took the flag ends the pass, without a message, and a later start finishes the delete. Each pass reads the list's remaining items once (at most 2,000), counted in the M2 read-cost estimate (section 3.3). Offline the flag of a private list is written at once (the list disappears, SYNC-01, LIST-04.4). A shared list needs a connection (owner decision 8087044782, LIST-04.3), or what others added meanwhile would be lost: offline nothing is written, and the list stays open with "This needs a connection" (M2-330); its flag is never queued (M2-330.1): what the phone has queued is sent first, then the flag goes as a transaction with one attempt, as the Leave's writes do, only while the list is as this phone held it at the tap: the same `updatedAt`, unless a change of this phone still waited then, and `itemCount` and `haveCount` equal to the items, and the ticked ones, in the phone's copy, as the answer to a change of this phone moves `updatedAt` past what others did before it and is not read here yet. So one that loses the connection is not sent later, and one that hangs is refused after someone's add; that one is told of as a change that could not be saved. Till the server answers the list stays open: a second Delete of it is not sent too, and once the list was left, by either Back, the home says "This needs a connection" if the delete did not get through. Accepted: a new name or year of an item (it does not change the list doc) does not refuse a flag, and a change of this phone made while the flag is sent does; what others did unread just before a change of this phone, or till the flag is sent when such a change still waited at the tap, does not refuse it when the counts are the same, as with a new name or order of the list, or one item added and another removed; a flag that landed and whose answer was lost says "This needs a connection" too, and a later start finishes the delete; a private list that its creator shares from another phone while this one is offline, or whose share from this phone landed just as the connection was lost and before the phone heard of it, is still deleted when its queued flag lands, with what others added meanwhile. The flagging client carries on with its own pass when the connection returns (its server reads need it); "resume" means only the start-time finish by any reader, the flagging client after a restart included. Accepted residual: a modified client can delete the flagged list doc with items left; those items are unreadable (item reads need the list doc), and only someone who knew the id, and so could read them before, could re-create the list to read them. Weighed and not chosen: gating the list delete on `itemCount == 0`, which needs one counted delete per batch (twice the writes, five times the batches). Tests (M2-11): allow the flag by the creator and by a member, item deletes without a counter while flagged (also of an item that is already gone), the list delete while flagged; deny the flag with another key or back to false, a non-member's item delete and list delete while flagged, an item create or update while flagged, the list delete without the flag, a non-member's flag, and a tombstone member's flag, flagged item delete and list delete (Update list row). |
| History: start it, make a log (M3-08) | Same people as Update list, and only while the list is not `deleting`. **Start:** a list update that adds `historyFrom == request.time` to a list without it, with `updatedAt` as every list update and no other key; a second one is denied, which is silent and does no harm (section 3.2). **Make a log:** `log.matches('^[A-Za-z0-9]{20}$')` (an account id has 28 characters), on a list with `historyFrom`, exactly `uid == request.auth.uid` and `since == request.time`. 3 calls. Tests: allow both by the creator and by a member, and a second log of mine; deny, one condition each, a second `historyFrom`, one that is not the request time, one with another key, one without `updatedAt` at the request time, and one on a `deleting` list; a log with another's uid or none, a `since` that is not the request time (a later one would let an old log go on after a return, H9; an earlier one would keep a member's list delete from removing it), with `until`, with an id of 19 or 21 characters, on a list without `historyFrom` or a `deleting` one, any change of a log document but its closing, and each by a non-member, a tombstone member and an unverified token. |
| History: write an entry (M3-08.1.1; of an Undo or Redo M3-08.1.1.1, M3-08.1.2; of a move M3-25.1) | In the batch of the change, only into my own open log, `at == request.time`, on a list with `historyFrom` that is not `deleting`. On someone else's list the log's `since` must not be before my `joinedAt` or the list's `historyFrom` (H9); on my own list it always counts. `after` equals what the item holds after the batch (`getAfter`; a removal: the item is gone), which was changed in the batch (`updatedAt == request.time`, no call more; **accepted:** a removal's entry also passes alone when the item is gone already, as `before` is the writer's word anyway), and a key of `before` that `after` lacks is gone from the item (a cleared year). **Bounds,** without a call, as else one account could fill the storage all users share, or an account id could stay in an entry: `cid.matches('^[A-Za-z0-9]{20}$')`; `item` is a string of 1 to 1,500 characters without `/` (not the auto-id shape, as an item under another id can still be changed, M2-146); `before` and `after` are `null` or maps with no keys but `name`, `have`, `releaseYear`, `reReleaseYear` and, on an add or a removal, `createdAt` (these hold at least `name`, `have` and `createdAt`; on a removal whose `createdAt` the phone does not know yet, the server's time), each with the type and length it has on an item. **An Undo or Redo** has `undoes` or `redoes`, never both nor `null`: the id of an entry in the same log, the step before it of the same change (the change itself, else my last Undo or Redo of it), so that after a refused step the next one is refused too and overwrites nobody (ADR 0006). `undoes` names any entry, `redoes` only one that is itself an Undo or Redo; nothing but an entry's id finds one, so this bounds both. **Accepted:** that both are of one change, and that the one named is its latest step, is the writer's word, so only an app that names it right is stopped after a refused step. `step` is `other` or `before`, only beside one of them, or `late`, only beside `undoes` (M3-08.1.2, M3.md H5; **accepted:** that the entry it names is an Undo or Redo and replaced something unseen is the writer's word). `before`, `base` and `name` are the writer's word: types and lengths only, and `name` is never compared with the item, because an offline tick after an unseen rename would be denied (H18). Entries are never updated. 5 calls, 6 for an Undo or Redo; with its change at most 15 of 20. Item writes without an entry still pass, for older versions (H13). **The list's name (M3-19):** an entry with `item` `null`, in the batch of the rename: `before` and `after` are maps with `name` alone, a list name (1 to 80 characters), and `name`, `mine` or any other key is refused. After the batch the list holds the `name` of `after`, and the batch changed no other key of the list than `name` and `updatedAt == request.time`, so such an entry never passes beside a tick or another list update; a rename to the name it has already passes, as it does today. `before` is the writer's word, as two phones can rename blindly. The rest (log, time, `base`, Undo and Redo, `step`) is as for an item. **A move in My order (M3-25.1, M2.md K16):** an entry with `move: true`, in the batch of the move, and no other entry has the key. `item` is an id of `[A-Za-z0-9]{20}`, `base` `null`, `name` an item name, always there; `before` and `after` are maps with `place` alone, `^[0-9A-Za-z]{0,49}[1-9A-Za-z]$`, or empty, never `null`; `step`, `mine` or any other key is refused. After the batch the order document holds for the item the `place` of `after`, and none when it is empty. **Accepted:** such an entry also passes without a move when the item has that place already: the order document has no time of its last move, and two phones that make the same move offline must both pass. That the batch changes no item, that only the Undo of an add's first move leaves no place, and `before` are the writer's word too. The item is not read, as a removed one keeps its place (K12). The rest (log, time, Undo and Redo) is as for an item; 5 calls, 6 for an Undo or Redo; with its move at most 9 of 20. A move without an entry still passes. Tests: allow an entry with each kind of change (add, edit, tick, removal, Undo, Redo, an Undo of a late Undo or Redo), a tick or edit whose `name` differs from the item's, the creator's entry in a log from before the share, and an item write without an entry; deny an entry in another's log, in a closed one, in mine from before my return or the last share, without its log document, on a list without `historyFrom` or a `deleting` one, with an unknown key, `move` on an entry of an item or of the list's name, another key inside `before`, `createdBy` or `updatedBy` inside `after`, a name of 201 characters inside `before`, an id of 19 or 21 characters, an `item` with a `/` or too long, a wrong type or length, on a list whose `sharedWith` is a number (R1-02 of #1523), another time, an item that did not change in the batch, an `after` the item does not hold, a key of `before` that `after` lacks and the item still has, `undoes` with `redoes` or either of them `null`, a wrong `step`, or one without them, a `late` one of a Redo, a wrong `mine`, `name` missing where H18 needs it or present elsewhere, an Undo or Redo of an entry the log does not hold, also one in my other log, a Redo of a plain change, the step after a refused tick, Undo or Redo of mine (end to end), any update of an entry, and each by a non-member, a tombstone member and an unverified token. Of the list's name: allow it with a rename by a member and by the creator, with an old name the list no longer has, as an Undo and a Redo, also of a conflict or a late one, and a rename without an entry; deny it, one condition each, with an item's id, no `item`, `before` or `after` missing, `null`, empty or with another key, a name of 81 characters or a blank one, another name than the list's, `name`, `mine` or an unknown key, a wrong `step`, one without an Undo or Redo or a `late` one of a Redo, without the rename or beside another update of the list, an item's change under `item: null`, and in each log, list and by each caller as above. Of a move: allow a first one, also from no place, a second one, one to a place of 50 characters, of an item that is gone, with a neighbour's new place beside it or to the place it has, each by a member and by the creator, its Undo, also to no place, and its Redo, and a move without an entry; deny it, one condition each, without `name`, `before`, `after`, `base` or the mark, with a mark other than `true`, `before` or `after` `null` or with another key, a wrong old place, another place than the one written, a `base`, a `step`, `mine` or an unknown key, a wrong `undoes` or `redoes`, a wrong item id, without the move, on a list without an order document, and in each log, list and by each caller as above. A denied entry takes its change with it. |
| History: read (the logs M3-08, the entries M3-08.1) | **The log documents of a list:** its creator and, `LIVE`, a member those whose `since` is not before the list's `createdAt`, which is all of them (3 calls); anyone those with their own `uid`. **Entries:** my own open log whole, without a range, on its document alone, which the rule asks first (1 call; also after I left or the list is gone): a phone leaves its unsent changes out of a query with a range on `at` (H10). For the same reason a phone finds its own logs by `uid`, without a range: one it made offline is not in the query from `createdAt` on, which is for the others' logs. Any other log, a closed one too: the list's creator from the list's `createdAt` on, which is the whole log (2 calls), a member only from `historyFrom` on (4 calls). **Why `createdAt`:** a list made again under the id of a deleted one has a new `createdAt` (Create list), so its creator and members read nothing that was left behind, as long as the log's document is still there: without it, whoever knows its id can make the log again as their own and read its old entries whole (accepted, see the delete row). Rules are not filters, so a query must have that start itself (`where since >=`, `where at >=`); a start that the rule reads from the list was tried in production by M3-07, for a member (ADR 0006). Tests, log documents: allow the query from `createdAt` on by the creator and a member, and of my own by `uid` after I left; deny that query without a start or with an earlier one, and the query of all, or of another's by `uid`, to a stranger, a former member and a tombstone member, and every query to an unverified token. Tests, entries: allow my own log newest first without a range, also after I left; another's and a closed one from `historyFrom` on, a window, a page and the next page; any log by the creator from `createdAt` on, also from before the share; deny the creator's query without a start or with an earlier one, every left log and entry to the creator and to a member of a list made again under the id, a member's query of another's, a closed or a current member's, with no start, an earlier start, only an end or the start only as a cursor, a list without `historyFrom`, a stranger, a former member's query of another's log or of what was their own once it is closed, a member's of theirs once it is closed without a start, a tombstone member's of another's, and an unverified token. |
| History: close a log (M3-09) | An update that sets `uid` to `null` and `until == request.time` and changes nothing else (H9). My own open log: on its document alone (0 calls, also after I left or the list is gone). Another's, never the list creator's, by the creator or, `LIVE`, a member: when its writer is no member of the list's household, or the list is not shared (4 calls). Tests: allow each of these; deny it for a current member's log and the creator's, by a stranger, by a former member or a tombstone member on another's log, by an unverified token, with another's uid or none in place of `null` (my changes would stand under their name), with a phone's own time, another `since` or another key, a second time, a uid put back into a closed log, and an entry into a closed log together with its item change. |
| History: share the list (M3-09) | A share (Update list, `null` → household) of a list with `historyFrom`: the same update sets `historyFrom == request.time` again, and `historyPrivate` is `true` after it, so that nobody but the creator reads what is older; without them it is denied. A list without a history is shared as today, by any version, and never with the two keys: the app sends them only when the list has `historyFrom` (M3-12). A stop-share leaves both as they are. Tests: allow the share, again after a stop, and of a list without a history without the keys; a member then reads nothing older; deny it, one condition each, with `historyFrom` as it was, taken out or a phone's own time, without `historyPrivate` or with `false`, with another key, without `updatedAt` at the request time, from one household to another, with a household the creator is no member of or a tombstone, by a member who did not make the list, by an unverified token, and the two keys on a list without a history or in a stop-share. |
| History: delete the list (M3-09.1) | Entries and log documents only while the list is `deleting`, by the same people as Delete list, and only from the time on that they may read entries from: the creator from the list's `createdAt` on, which is all of them (1 call each, 10 a page), a member those whose `at` or `since` is not before `historyFrom` (3 calls each, 5 a page), so a member leaves the older ones to the creator. One that is gone already passes while the list is there, as with an item, since two apps can finish one list. A list delete does this after the items (M3-12.1.3): each log's entries a page at a time, its document in the batch of the last ones; a member who may not delete all of it then stops, with nothing left for them to do, and the creator's next start does the rest. Then an update sets `historyCleared: true` with `updatedAt`, only while `deleting`, with `historyPrivate` only by the creator (it passes without a history too, which does no harm); and Delete list needs `historyCleared` on a list with `historyFrom`, so an older version cannot leave entries behind. **Accepted residual:** a modified client, or a mistake in the pass, can set it with entries left, as with the items (Delete list). They stay stored, but nobody can read or delete them, also not by making the list again under its id (the read row), except that the writer of a log that is still open reads it. **Accepted too (S1-01 of #1656):** a modified client can delete a log before its entries; whoever knows both ids, a former member too, can then make the list and the log again and read them as their own. The rules cannot see whether a log still has entries, and my own log must stay readable without a range (H10). It takes someone who could read those entries themselves, as nobody else may delete their log, and who could as well pass them on. **A share while the list is `deleting`** passes, as of a list without a history, and sets `historyFrom` anew, so that only the creator can delete what is older: accepted, as nobody but the creator could finish the private list before it. Tests: allow each delete, `historyCleared` and the list delete after it, and today's for a list without a history; deny a delete of an entry or a log document while the list is not `deleting` (my own too), a member's delete of an older one, the delete of what was left behind on a list made again under the id, `historyCleared` outside a delete, by a member with `historyPrivate`, with another key or without `updatedAt` at the request time, the list delete without it, and each by a non-member, a tombstone member and an unverified token. |
| Delete household | `O(uid)`. **Soft delete**: first one update sets `deleted: true`. This update **must** clear the name (`request.resource.data.name == ""`, owner decision on #205) and **must** leave `createdBy` `null` (`request.resource.data.createdBy == null`; Q1 A, owner decision 7459231100 on #640; M2 plan L7, M2-16), and may change only `deleted` (false → true), `name` (→ empty) and `createdBy` (→ `null`; already `null` it need not be written); `invitesInWindow` stays whole as in the transfer (M2-325); `ownerUid` and `createdAt` stay as they are, so no household name, for example a street address, outlives the household, and a tombstone keeps no uid but `ownerUid`, which its cleanup and the owner's start need (accepted, and named in the privacy text, M2-37). A tombstone written before the M2-16 rules deploy keeps its `createdBy` uid, since no rule updates a tombstone (the owner can null it in the console); M2-37's text says so. Across that deploy the soft delete fails both ways (an older build omits `createdBy` and the new rules deny it; the M2-16 build writes it and the older rules deny it), so the owner approves the deploy before the M2-16 build reaches testers and raises `minVersionCode` if a tester keeps an older build (M1.md R7). From that moment `LIVE` is false, so every read and write under the household is denied to everyone except the owner's cleanup, a member's delete of their own member doc (P6) and a creator's list and delete of their own invites (#281). Then the client deletes invites → `removed` markers → members in pages. Lists shared with the household go back to their creators (OQ-17) without any owner write: from the moment `LIVE` is false only creators pass the list read rule. Each creator's app other than the owner's (the owner: see the end of this row) sees the tombstone at its next start (the tombstone read above), shows the HH-06 dialog, clears `sharedWith` on its own lists, deletes its own invites (#281) and member doc (P6) and clears its `householdId`. This follows the stories planner note (`docs/product/stories.md` section 11): creators, not the owner, make their lists private again. The tombstone's name is cleared, so the dialog shows the household name from the app's own copy (kept while the household was live, see "HH-06 household name" below) and, when the device has none (after sign-out or a reinstall), the body without the name: "Your household was deleted. ..." / "Din husstand er slettet. ...", the rest of the approved wireframe 20 text unchanged (owner decision, #15 comments 7011161000 and 7013424005). **Cleanup rule**: while `deleted == true`, the owner (`O(uid)`) may read, list (including the invites query on `householdId`) and delete what is under the household: **one rule per subcollection** (`members/{uid}`, `removed/{uid}`), plus the top-level `invites` with that `householdId`. The other writes: a member may delete their own `members/{uid}` (nobody else's), which the self-heal does before it clears `householdId` (P6, #242; M1-31), so no display name stays when the owner never finishes the cleanup. Its sibling (#281, R1-A-02 and R1-B-07 of PR #265): an invite keeps its creator's uid and `householdName` (P2) after the soft delete, so its creator may list their own (`householdId` and `createdBy == uid`; rules are not filters) and delete them (nobody else's), member doc or not, which the self-heal does before P6's delete (M1-35.2.1), so no household name stays on an invite when the owner never finishes the cleanup either. Neither needs `M(uid)`: a start after a crash, or after the owner's cleanup deleted the member doc, finishes. Nobody else may do anything. Test (M1-31, emulator): a plain member's start under a tombstone deletes their own member doc, then clears `householdId`; after a crash between the two, the next start finishes the clear. Test (M1-35.2.1, emulator): it deletes their own invites first, also after a crash. It is never written as `match /households/{hid}/{document=**}`: with `rules_version = '2'` a recursive wildcard also matches zero segments, so it would match the household doc itself, and the owner could delete the tombstone and re-create the id (#199). If a recursive match is used, it needs at least one segment (`/households/{hid}/{sub}/{document=**}`). No rule ever allows `delete` on `households/{hid}`, not even for the owner while `deleted == true`. The household doc itself stays as a tombstone (`{ createdBy: null, createdAt, ownerUid, deleted: true, name: "" }`, plus `inviteWindow`, `invitesInWindow` and `countedInvite` when the household had them: the soft delete keeps them, a window time and a hash of a 132-bit code; field validation accepts the empty name only on tombstones), so its id can never be reused. Tests: allow a soft delete by the owner that clears `name` and nulls `createdBy`, and one that does not write `createdBy` on a household whose `createdBy` is already `null`; deny a soft delete by a member who is not the owner and by a signed-in non-member (with `name` cleared and `createdBy` nulled, so only the caller check can fail); deny a soft delete that leaves `name` non-empty, one that keeps `createdBy` or sets it to a uid (M2-16), one that changes anything besides `deleted`, `name` and `createdBy`, and `deleted` true → false; deny deleting the household doc by the owner while `deleted == true`, by the owner of a live household, and by any other user; allow the cleanup deletes of invites, `removed` markers and members; allow a plain member deleting their own member doc under a tombstone, alone and in one batch with their users-doc clear, and deny them deleting another member's (P6, M1-95; under a live household the Leave row applies unchanged); allow a plain member listing their own invites under a tombstone (`householdId` and `createdBy == uid`) and deleting them, with their member doc and without it, and in one batch with the P6 delete; deny them listing or deleting another member's, a non-member listing a member's, and the get (the owner's cleanup only) (#281, M1-35.2); deny cleanup by a non-owner, and the owner deleting a member doc of a live household outside Remove member (for example their own), which shows that the cleanup rule needs `deleted == true`. Deny every write under a soft-deleted household except the cleanup deletes, P6 and #281: the owner's full transfer batch (the household update plus both role updates; the role checks already deny the household update alone), a join with an unexpired invite, an invite create, a member's `displayName` update, and an owner create or update of a member doc (the cleanup allows only read, list and delete). The end-to-end case (delete the tombstone, re-create the id, read a list still shared with it: deny) needs the list read rule, so it is an M2 list-rules test; in M1 the tombstone-delete deny above catches the same hole. A crash mid-cleanup leaves data no one can access, and the next app start resumes the cleanup; so does the running app's next return to the front, for a deletion that lost the connection (M2-156.1.1). When the cleanup has finished, the owner's client clears its own `householdId` (M1-31; M2 first unshares the owner's own lists shared with the household, as in the self-heal order; both are one-attempt transactions that read `users/{uid}` first and are sent only while it names no other household, so a deletion that lost the connection cannot take the lists out of a new household the owner made on another device, M2-156.1.1) and deletes the household-name copy; the owner sees no HH-06 dialog. Until then the stale `householdId` lets the next start or return resume the cleanup (owner decision, #15 comment 7021901747). |

**HH-06 household name.** The dialog's household name does not come from Firestore's offline cache: once the tombstone is read (by the self-heal or a listener), that cache holds the tombstone with `name: ""`. The app keeps its own copy of the live household's id and name (`{householdId, name}`) in app-private storage: M1-18 owns the store and writes it whenever the app reads the live household doc, replacing a copy that holds another household id. The HH-06 state uses the name only when the copy's `householdId` equals the tombstone's id, and otherwise shows the body without the name. The copy is deleted by the code that ends the state: M1-18 on acknowledgement of its HH-06 state and in the removal self-heal; M1-31 wherever it clears `householdId` itself, in Leave and in the owner's clear once the Delete household cleanup has finished (Delete household row); at a start whose self-heal reads no `householdId` (#542: a clear the server applied after the acknowledgement's time limit, which no client write can confirm); and in the sign-out steps: M1-18 adds the deletion to step 3 of the M1-14 sign-out (next to `clearPersistence`), which M1-32 repeats after the Auth user is deleted, so a device that signed out or deleted the account keeps no name. Tests (M1-18, emulator): the HH-06 state carries the name the device saw while the household was live; a copy saved for household A gives no name for B's tombstone; the copy is gone after acknowledgement, after the removal self-heal and after sign-out. Tests (M1-31): the copy is gone after Leave and after the owner's clear once the cleanup has finished.

**Removal notice** (wireframe 40, P8, #250): the removal self-heal moves the name from the copy, with the same
`householdId` match, into the removal-notice state before it deletes the copy. With no usable copy the notice uses the
approved story text without a name: "You were removed from the household" / "Du er fjernet fra husstanden". Tests:
M1-18 (the state carries the name; a copy for another household gives none), M1-21 (both texts, en and da).

Rules can't count members, so "the owner can't leave while others remain" is
enforced by the rule shapes above: the owner can't use Leave, so they must transfer
ownership or delete the household.

The rules keep a household's data from everyone outside it; between its current members, some of the guarantees above hold only while they use the app as released, which the owner accepts (8087044782).

**Spike (M1-09, after the rules base M1-08, which it builds on; #260 item 5)**: prove in the emulator that (a) the invite `list` rule,
filtered on `householdId` with a membership `exists()`, is accepted, (b) the join
batch with `existsAfter`/`getAfter` works, (c) the transfer batch works, (d) the list query
`sharedWith == hid` with `M(hid)` and `LIVE` is accepted, and (e) every batch stays within the
rules limits of 10 `get`/`exists` calls per single-document request or query and 20 per batch[^calls],
counting the reads added by P2 (household name on invite create) and P5 (tombstone check on the users-doc set)
(Remove member and cleanup batches are paged to fit). If (a)
fails, the fallback is to nest invites under the household, with a top-level
`inviteCodes/{code} → hid` index used only for `get`; that index keeps P2 and P3 (it holds `householdName` with the
same equality check, and its create rule has the same code check), with the Create invite row's allow and deny tests.
**Spike result** ([ADR 0002](adr/0002-rules-spike.md)): (a) to (d) work in the emulator, so invites stay top level, and the
invite list works in the shape decided on #280. (e), with every call counted (the emulator caches calls on one document, so
it cannot show this) and the ADR's rule layout: the join is the largest fixed batch, 12 calls; Leave keeps at most 8
invite deletes in its batch and Remove member at most 6, any more go first in pages of up to 10; pages of tombstone-cleanup
or expired-invite deletes hold up to 10.

**M2 batch sizes (M2 plan L10).** Every M2 batch is sized for the worst case with every call counted, and production caching is not
relied on, so no real-project test is needed. Item writes go in pages: 5 a batch for the list delete and the own-uid anonymise; 3 a
batch for the lazy anonymise of former members (two `M()` calls each, M2-13); a counted write is one item plus the list (about 10
calls); the owner's unshare in Remove member takes 6 lists a batch (L10 of the M2 plan). Each rules task adds its batches to the
ADR 0002 (e) table. Every M2 query uses equality filters only (`createdBy`, `sharedWith`, and both for the Remove unshare: index
merging, "Expired invites" below), so there is no `firestore.indexes.json`; a task that needs an index adds it (P5, M2 plan L11).

**Packing lists and trips (M4; not built yet; `area:security-rules`).** The rows above hold for both new types, with these additions. The keys of the Field validation below grow with them: `nights` and `people` on `lists` (required on a `TRIP`,
only at creation), `amount` on `items` (required in both types), `perNights` and `perPerson` on `items` (optional, `PACKING` only). They add no `get` or `exists`: the item rules read the
list document already, and its `kind` is in it. Every older write still passes. The rules go out before the app that writes the new shapes, and M4-06 before M4-06.1, so no list of a new type can ever get an item without its number.
**Whole after every update:** `affectedKeys()` takes a whole number that is sent again as a double of the same value for no change, so naming the allowed keys does not keep it whole. So every update shape also checks that the
stored numbers of the document are still whole numbers after it, as `listInts` does today for a list's counts and `schemaVersion`. An anonymise keeps
an item's whole years whole (M2-308, #1602), but lets a year already stored as a double stay, so that year never blocks an account deletion.

| Write | Rule and tests |
|---|---|
| Items of both types (M4-06) | `amount`, `perNights` and `perPerson` as in section 3, each a whole number (`perPerson`: `true`), and refused on a type that does not have it; the years stay `COLLECTION` only. An edit of the three is an uncounted update, like a name, alone or with it; `perNights` and `perPerson` can be removed, `amount` cannot. `amount` and `perNights` stay whole numbers in every update, a tick and an anonymise too. In a `PACKING` list a create with `have: true` and every change of `have` are refused. Counted writes and the 2,000 limit hold for both types. Tests: allow, by the creator and by a member, an item with `amount` at 1 and at its limit (999, 9,999), with and without `perNights` (1, 365) and `perPerson`, an edit of each and the removal of the last two, a tick on a trip, an Undo create, the 2,000th item; deny, one condition each, the 2,001st item, a create, a delete or a trip's tick without its counter write, `amount` missing, 0, 1,000 in a packing list, 10,000 in a trip, not whole, removed, or on a plain or collection list; `perNights` 0, 366 or not whole; `perNights` or `perPerson` on a trip, a plain or a collection list; `perPerson: false`; a year on either type; `have: true` or a tick in a packing list; an edit of a number inside a counted flip; `amount` or `perNights` sent again as a double in an edit of the name, a tick (`amount`, on a trip) and an anonymise; and each by a non-member, a tombstone member and an unverified token |
| Create list (M4-06.1) | `kind` may also be `PACKING` or `TRIP`; `nights` and `people` as in section 3, required on a `TRIP` and refused on every other kind. They never change: no shape of Update list names them, and every shape checks that they are still whole numbers. Tests: allow both types, a trip with `nights` at 1 and 365 and `people` at 1 and 50; deny, one condition each, either of them missing, 0, 366 (`nights`), 51 (`people`), not whole, or on another type; a later change or removal of either, alone and with a rename, a share or a counter write; either of them sent again as a double in each shape of Update list (a rename, a share, a counter write, the `deleting` flag, and any shape added by then); a made-up `kind`; an unverified token |
| History entries (M4-07; **rests on M3's plan,** [M3](milestones/M3.md) H7 and H18) | `before` and `after` may also hold `amount`, `perNights` and `perPerson`, in `after` equal to what the item holds after the batch. An entry of an edit of only these carries the item's `name`. Item writes without an entry must still pass for both types: starting a trip relies on it (section 3.2). Tests: allow an entry of an add and of a removal with the fields the item has, of an edit of `amount`, of `perNights` added, changed and removed, and of `perPerson` added and removed, and an item create without an entry; deny a wrong type, a value outside the limits, an `after` that differs from the item, a key of `before` that `after` lacks and the item still has, an edit of only these without `name`, and a field on a type that does not have it |

[^calls]: https://firebase.google.com/docs/firestore/security/rules-conditions#access_call_limits

**Field validation** on every write:
* types, string lengths and allowed enum values. **Keys** (P4, #203): every create checks
  `request.resource.data.keys().hasOnly([...])` and `hasAll([...required])`; every update row checks
  `request.resource.data.diff(resource.data).affectedKeys().hasOnly([...])` with the keys its row names (users doc:
  `householdId`, `name`, `pinned`, `archived`; own member doc: `displayName`; transfer: `ownerUid` and `createdBy` (→ `null`, M2-346) on the household, `role` on each member doc; soft delete: `deleted`, `name`, `createdBy` (→ `null`, M2-16);
  marker overwrite: `removedAt`). Keys, all required unless marked: `users` `householdId`, and `name`, `pinned` and `archived` (each optional);
  `households` `name`, `createdBy`, `createdAt`, `ownerUid`, `deleted`; `members` `role`, `displayName`, `joinedAt`,
  `viaInvite` (Join only); `removed` `removedAt`; `invites` `householdId`, `householdName`, `createdBy`, `createdAt`,
  `expiresAt`, and on the household doc `inviteWindow`, `invitesInWindow`, `countedInvite` (optional, only by the invite cap update); `lists` `kind`, `name`, `createdBy`, `sharedWith`, `schemaVersion`, `createdAt`, `updatedAt`, `itemCount`, `haveCount`, and `countedItem`, `deleting`, `sort` only on the update shapes of Update list (M3 adds `historyFrom`, `historyPrivate`, `historyCleared` the same way, and the keys of a log and an entry as section 3 lists them); `order/hand` `start`, `startedAt`, `placed`; `items` `name`, `have`, `createdBy`, `createdAt`, `updatedAt`, `updatedBy`, and `releaseYear`, `reReleaseYear` (optional, `COLLECTION` only). **Lengths** in code points as the app counts them (in the
  rules `matches('(?s).{1,N}')`, because `size()` counts UTF-16 units; owner decision, #15 comment 7083518706), not blank: household name, `displayName` and `users.name` 1-50 (`householdName` equals the
  household's; a tombstone's empty name is the one exception, Delete household); list names 1-80 and item names 1-200 (M2 plan L1: the same regex shape and blank rule as below, and `Validation` gets both numbers). The same numbers drive the UI field errors
  (M1-13, M2-04). **Blank** (M1-90; owner decision, #373 comment 7125484823: both sides change): a code point is blank when it is
  U+0000 to U+0020, the code points the rules' `trim()` strips, or Unicode White_Space (U+0085, U+00A0, U+1680, U+2000 to
  U+200A, U+2028, U+2029, U+202F, U+205F, U+3000); a name is blank when all its code points are. The rules refuse a
  blank name with one regex of exactly these code points (`trim()` alone keeps U+0085, U+00A0, U+3000 and the other
  Unicode spaces). The app removes blank code points from both ends of its input before it writes and refuses what is
  then empty (`Validation`, M1-13; Kotlin's `trim()` alone keeps U+0000 to U+0008, U+000E to U+001B and U+0085), so the
  app accepts an input exactly when the rules accept the value it saves. Tests per collection (M1-08 users, M1-10 households and members, M1-12 invites, M1-54 the join member doc,
  M1-11 markers, M1-53 the transfer updates): an unknown field on create and an update that adds one (deny); a create without one required key (deny; at least
  the owner's member doc without `joinedAt`, M1-10); a transfer that adds `role` to the household doc (deny, M1-53); for each
  name exactly the maximum (allow), the maximum + 1 and spaces only (deny), and 50 code points with non-BMP characters
  (allow; M1-13 has the matching property). That test showed `size()` counting UTF-16 units (M1-08), so the task stopped
  and asked, and the owner chose the regex above rather than a changed number. M1-90 adds, for each name, Unicode spaces
  only and control characters only (deny), and on the users doc a name of each blank code point alone (deny) and of each
  code point next to one (allow);
* **Item document ids** must match `^[A-Za-z0-9]{20}$` on create, as list and household ids (P3; #203, #996): the app writes Firestore
  auto-ids (`FirestoreItems.kt`), and an Undo writes the deleted item's id again. Only the create checks it, so an item stored under another id
  can still be changed and deleted, but an Undo of its delete is denied. The list's `countedItem` needs no check of its own: it names an item its batch changes, so a create's is an auto-id;
* years: whole numbers from 1900 to `request.time.year() + 50`, both optional, no rule between them (OQ-6, OQ-19);
* on documents that have those fields (items have `updatedBy`, lists do not; P5, #210 item 6), `updatedBy == request.auth.uid` and
  `updatedAt == request.time`; a `removed` marker's `removedAt == request.time`;
* `createdAt` and `createdBy` can't change on update; on create `createdBy == request.auth.uid` and
  `createdAt == request.time`, except items, where `createdAt <= request.time` (OQ-37, decided 2026-11-17) and `createdBy` may also be `null`, the list creator or a member of the list's household (the Undo create, section 3.2);
* type and presence checks accept `null` for `createdBy`, `ownerUid` and `updatedBy` where the stored value is already `null`; comparisons with the caller (`O(x)`, `M(new)`, `updatedBy == request.auth.uid` on the written value) still apply. "Never changes" is a separate clause per field, so a later narrow exception that sets one of them to `null` (on a tombstone, on `households.createdBy`; #205, decided by Q1 A, owner decision 7459231100 on #640: the soft delete, M2-16, and the transfer, M2-346; lists have no `updatedBy`) is an addition, not a rewrite of the rows above. Tests: allow a transfer and a soft delete on a household seeded with `createdBy: null`, and the tombstone read and the cleanup on a tombstone seeded with `createdBy: null` (M1-10, M1-95); an item update on an item seeded with `updatedBy: null` (M2-09). `ownerUid` stays a uid in these tests: `null` there would end the cleanup for good, so Q1 A keeps `ownerUid` on a tombstone (Delete household row);
* three exceptions to the bullets above: (1) the item anonymise write of section 3.1 (the planner's proposal for
  OQ-18) only sets `createdBy` and/or `updatedBy` to `null` (the caller's own uid or a former member's, M2-13), changes nothing else, and leaves `updatedAt` as it is;
  (2) the Undo create that restores the original `createdBy`, which the item create row accepts as the caller, `null`, the list's creator or a member of its household (section 3.2);
  (3) the household soft delete sets `households.createdBy` to `null` (Delete household row; Q1 A, M2-16), and the transfer may (Transfer ownership row; M2-346).

**Account deletion** (required by Google Play): in-app "Delete my account" (AUTH-04). A member
leaves; an owner with other members must transfer ownership first, and the UI
guides them; a last member deletes the household. Before the member leaves, while they can still write to those
lists, the app anonymises the items the user added to or last changed on other people's shared lists. The owner
decided (OQ-18, 2026-11-18) that those items stay and the person's name is removed; how is the planner's proposal,
kept by the owner as the working design (#15 comment 7000527780: own uid → `null`, nothing else) and confirmed in
M2 planning (M2 plan L6; the gap below is closed by the former-member half, M2-13): per list a query on `createdBy == uid` and one on `updatedBy == uid`, in pages,
using the anonymise rule (Items row of the writes table above; M2-12 writes the rule, M2-40 the calls, M2-24 wires them in with the unsharing steps).
From M3-13 on the app then closes the user's history log in each of those lists, after its items and also before the leave (one write a list, no entry is copied or deleted); a list unshared before its items were done keeps its log open, for its creator (H9). The entries in their own lists go with the lists, which can take days (section 3.3, H16): every own list is flagged before the first page of any, so they are gone for everyone at once (on a later day when a page without an answer had ended this one before); the deletion then ends with a dialog that closes the app (AUTH-04.5), each start goes on and says so while it does, and the account goes last.
A list flagged `deleting` is not anonymised (item updates are denied there): the app runs the same finish step at once (Delete
list row), which removes those items (M2-40, emulator test), and then closes the user's own logs that are left there (M3-13), but not when the list could no longer be read before its items were gone. That list's history does not hold the deletion up: its entries are for whoever still sees the list, and none is taken from the day's budget, which the user's own lists need. But a page of it without an answer in 30 seconds (the document of a log without entries, or the word that the history is gone) ends the day as any page does (section 3.3, H16): the deletion then fails before the leave, each start that day fails too, and the next day's goes on. With under 1 MiB free on the phone the steps on lists stop
before their next read or write and the deletion fails, to be tried again (M2-372.4). Then the
member leaves, and the app deletes the lists the user created (items first, which also removes what others added to
them), `users/{uid}` and the Auth user. A last member's household cleanup (all pages) and the clear of their
`householdId` finish before `users/{uid}` and the Auth user are deleted; a crash in between resumes the cleanup first
(P7, #205 item 5). Test (M1-32): crash after the soft delete, restart, then no member doc remains and the account is
gone. The anonymise runs before the leave and before Delete household, never before transfer first; if another member
makes the caller owner during their leave (M2-24), the run ends in transfer first after the anonymise, so the caller's
items keep no uid even if they then keep the account. Deletion needs a recent sign-in[^reauth]
(`FirebaseAuthRecentLoginRequiredException`): the app asks for Google, or the password plus a TOTP code when
two-step verification is on, before it starts, so nothing is left half-done.
**Was open, deferred to M2 planning by the owner (#15 comment 7000513565, on questions 6992973369 and
6994571090); decided and closed below (M2-13):** the proposal works only while the person can still write
to the list. If they already left or were removed, or the list's creator stopped sharing it (VIS-04), or the
household was deleted, and they delete their account later, their uid stays in `createdBy`/`updatedBy` on those items
(no name or profile remains, and the UI shows "former member"). Accept this, or anonymise in those cases too (at leave,
removal, stop sharing and household deletion)? The last two need a different mechanism than the proposal above,
because the person loses write access at that moment.
**Decided (M2-O1 Q1 A, owner decision 7459231100 on #640; M2 plan L6, L7):** close the gap lazily. Any member who opens a list nulls the uids of people who are no longer the list's creator or a member of its household (M2-13 wrote the rule: the Items row of the writes table, a uid that is neither the list's creator nor `M(uid)` of its household; M2-25 the app side), and the household soft delete also nulls `createdBy` (M2-16). Accepted residual (M2 plan L7): a former member's uid stays on an item until someone who can read the list opens it (on a list nobody opens again, until it is deleted); it carries no name, and the privacy text says so (M2-37).
Play also requires a **web** way to request deletion, besides the in-app path[^playdel]. The owner deferred
this decision (2026-11-17): it must be settled before the first external tester and must exist before a Play
release. Options on file: a static page with a mailto link on the owner's domain next to the invite page
(recommended), GitHub Pages, or a Google Form.

[^reauth]: https://firebase.google.com/docs/auth/android/manage-users#re-authenticate_a_user
[^playdel]: https://support.google.com/googleplay/android-developer/answer/13327111 (cited by the 2026-11-17 best-practices investigation, issue #15)

**Expired invites**: the cleanup runs per creator and by the owner (#280). When the household screen opens, a plain
member's app queries the invites it created (`householdId` and `createdBy == uid`), the owner's app all of the
household's (`householdId`), and each deletes the expired ones (the creator's or the owner's path of Delete invite).
The queries have equality filters only and check `expiresAt` on the client, so they need no composite index:
Firestore merges the single-field indexes of equality filters[^merge] (P5, #210 item 5). TTL policies are not relied on.
The delete of an invite that is already gone (revoked, used, or deleted by the other cleanup) is denied, and its whole
batch with it, so a denied cleanup page is re-queried and retried, and Leave and Remove member (M1-31) re-query their
invites on a denied batch.

[^merge]: https://firebase.google.com/docs/firestore/query-data/index-overview ("Use index merging": "Cloud Firestore can merge the indexes for simple equality filters"; fetched 2026-11-24)

**App Check** (Play Integrity, free) as decided in section 1: device integrity only, debug provider
in CI and the emulator[^acdebug], metrics watched for about two weeks before enforcing[^acmon]; set up before the first
external tester and enforced before anyone the owner did not invite joins (#204, section 3.3). It is extra protection against scripted abuse, also of sign-up (email
enumeration protection still returns `EMAIL_EXISTS` on sign-up[^enum]; the owner accepts that for v1, OQ-34(d),
2026-11-18: the app shows the same screen either way).

[^acdebug]: https://firebase.google.com/docs/app-check/android/debug-provider
[^acmon]: https://firebase.google.com/docs/app-check/monitor-metrics
[^enum]: https://cloud.google.com/identity-platform/docs/admin/email-enumeration-protection

**API keys** (owner request of 2026-12-08): the Firebase Android key is trimmed to the nine APIs the app's SDKs
need (plus any the key's measured traffic shows) and restricted to `dk.bjarkebjarke.tally` with the Play signing certificates' SHA-1s
(unless the Auth email links turn out to carry it); the Browser key is limited to
the Auth action pages by HTTP referrer. The keys are not secrets; this limits quota abuse. Runbook, order and the check
after each step: the M1 milestone doc, R8 (MO-O17 to MO-O20, before App Check enforcement).

### 3.2 Sync semantics

* Writes use `update()` on specific fields, never `set(merge)`. An offline edit to an
  item that was deleted meanwhile fails instead of bringing the item back; the UI
  shows "this item was removed".
* "I have it" and edits are last write wins per field. The stored counters (section 3.3) use `FieldValue.increment`, in the
  same batch as the item write they count, and the rules (section 3.1, Items) accept the batch only when the item really changes
  that way. So increments count real state changes only: two phones that tick one item offline move `haveCount` once, and the
  second batch is denied as a whole (the item stays ticked). The client treats a denial of this kind, on a list it can still read,
  as benign: no SYNC-02 message, because the server already holds the state. The same holds for a second delete of one item and a
  delete of an item that is already gone. A counted batch carries nothing but the counted change: an edit saved together with a
  tick goes as its own uncounted update (section 3.1, Items), so a benign denial never drops an edit. (The earlier wording "concurrent changes both count" is withdrawn: with `increment` alone
  two such ticks would count twice and the stored counts would drift from a recount, #207.)
* The lazy anonymise of former members (section 3.1, Items; M2-13 the rule, M2-25 the app) only nulls `createdBy` and
  `updatedBy` and leaves `updatedAt`, so it never wins over an edit: last write wins per field still holds. It writes with
  `update()` in pages of 3 from what it read from the server, and each update names only the keys whose value it read was
  a former member's uid. If an item changed in between (another member edited it, so `updatedBy` is now a current
  member's uid other than the caller's, or someone deleted it) or a person rejoined, the rules deny the page as a whole.
  The client treats that denial as benign, as above (no SYNC-02 message; the page held nothing the user wrote), as it does
  an item deleted in between (its `update()` finds no document). The app then reads the list doc, the page's items and the
  member docs of their former uids again in one transaction, which goes to the server (a `get()` would be answered by the open
  list's own listeners, whose view can lag the change behind the denial), and retries, till three pages in a row failed so (M2-25.1, M2-385). The open list runs it on its first state read from the
  server in which the list is editable (LIST-01.8, M2-377), never from the copy alone, beside the screen and never awaited.
  It goes on after the list is left (M2-385), till it is done, a page fails for good (as above) or a read fails (also offline; a page waits for the connection), the phone has under 1 MiB free before a page (M2-396; nobody is told, as the user changed nothing; with so little at its start it does not begin, and reads no members), the app's process ends or the user signs out. A `schemaVersion` raised after it began is not noticed until a page fails. There is one pass per
  list: the next open of it ends the one that still runs and starts its own on what the server holds then; those of different
  lists run side by side. Nothing takes one up again at the app's start. What meets a running pass waits for the page on its way
  at most, never for the rest: a **sign-out** ends it with the Firestore instance it runs on, so it never goes on as the next user
  (a page not sent yet goes with the write queue); an **account deletion** nulls the own uid beside it and ends in the same
  clear; a **list delete** denies its next page, and the read again finds the list deleting or gone, which ends it; when **the list
  stops being shared**, its creator's pass goes on till a page fails, as the uids it nulls are still nobody's there, and a member's is denied and ends.
  After the items the same pass closes the **history logs** of these people (M3-13.1; M3.md H9), on a list with a `historyFrom`: a member and the creator those of anyone who is no member any more, the creator on a list that is not shared all but their own, and nobody the creator's. It looks for the list's logs from its `createdAt` on, before the items. Then, for each person whose log goes, it waits until the server has every write of this phone and asks the server whether an item still names them: only if none does, one write closes each of their logs. A close that is refused (another phone was first, or the person is back, also one sent late) is silent, and the next log follows. Any other failure ends it. What is left open is closed at the next open of the list.
* Undo after deleting an item (ITEM-03) re-creates the document with its old id and fields. The delete is
  written at once, so other members see it at once. The Undo snackbar stays until the user acts, dismisses it or
  leaves the list; nothing waits on it (OQ-39, decided 2026-11-18, Material 3).
* **OQ-37 (decided 2026-11-17, C5 of the investigation):** Undo keeps the original `createdAt`, so the item
  keeps its place in the "oldest added first" tie-break (ITEM-05). Rules cannot tell an Undo from any other
  create, so every item create accepts any `createdAt` not later than `request.time` (a forged older value
  only changes a tie-break order). `createdBy` is the caller, so a normal create records the caller as the
  adder; an Undo is the exception (below). **OQ-18 addition (owner, #15 comment 7000527780, question 2 of
  6992973369):** an Undo by another member restores the ORIGINAL adder, not the member who pressed Undo. The client
  re-creates the item with its original `createdBy` (and `createdAt`). Rules cannot tell an Undo from a forged
  `createdBy`, so (M2 plan L5) the item create accepts, as for `createdAt`, a fixed set of values instead: the caller,
  `null`, the list's `createdBy`, or a uid that has a member doc in the household the list is shared with (`M(createdBy)`;
  one call, evaluated only on that path). The client's Undo writes the original adder when that holds and `null`
  otherwise, so an Undo never brings back the uid of someone who left, was removed or deleted their account, and does not
  undo an anonymisation. The owner's decision covers the adder only: `updatedBy` stays the caller (section 3.1, field
  validation). Accepted residual: a member can name another current member, or the list's creator, as an item's adder; v1
  shows no adder (M2 plan Q2).
* **History, Undo and Redo (M3; area:sync-merge).** The owner wants undo and redo without a step limit in each list, where an undo after a
  conflict shows the other side (stories section 9, #15 comment 6991020343); only my own changes (7960339699). Items stay last write wins per field, as above; the history
  (section 3) is written beside them, and the app works out from the entries what Undo and Redo do. The rules in full, with examples and accepted limits, are M3.md H1 to H13:
  * *Writing (H7).* An entry is in the same batch as its change, so both land or neither does, offline too, in the order they were made. Before the first entry come two separate writes: `historyFrom`, then the log
    document. Another member or my other phone can have set `historyFrom` first: that denial is benign, with no message, and it does not take the log or the entry with it. When the new list itself was refused, both writes are kept and sent again after it. A counted batch that is denied as benign (above) leaves no entry.
  * *My own order (H1, H2).* My phones compute the same Undo and Redo steps from my entries, by `at`, then id. An Undo is itself a change with an entry, written as an ordinary edit or counted batch. A new change of mine ends my Redo; other people's do not.
  * *A conflict (H3, H5)* is my edit of a name or year that landed on a value my phone had not seen (`base`, `before`). The other value is not lost: it is in the other person's log (not when an older version wrote it, without an entry). Undo then first gives the other version, with a message, and the next Undo the value from before both; Redo walks them back.
    Ticks cannot conflict, as a second tick is denied.
  * *Never someone else's change (H4).* Undo and Redo leave a field alone that someone else has written since, per field, and an add or a removal counts as the whole item. One tap passes over all changes with nothing left to take back, takes back the first one that can be, and says so in one message (8087500540). Offline, when the phone cannot tell, the step stays and a message says that it needs a connection.
  * *Leaving and coming back (H9).* First every item loses the person's uid, confirmed by the server, then one write closes their log. A change of mine that arrives for a log that is closed, or does not count any more, is refused with its item change; the app sends both once more, into a new log, an Undo or Redo as a plain entry. After a return, or a new share by the list's creator, a member's Undo starts anew; the creator's own goes on, also over a share (H10).
  * *Older versions (H13)* go on writing items without entries; Undo then treats the item as changed by someone else. They cannot share or delete a list with a history. So first comes a build that can (M3-12, M3-12.1.3, M3-12.1.2, M3-13.3, M3-13.3.1, M3-13, M3-13.1, M3-13.1.1), then the owner raises `minVersionCode` to it (M3-O6), and only then a build that writes one (M3-15.1). `schemaVersion` stays 1.
  * *The log of changes (H17 to H22)* only reads: my log and the others' merged by `at`, 20 changes a page. The creator's changes always have a name, a current member's only from their `joinedAt` and `historyFrom` on; every other change stays without a name.
* Timestamps use `serverTimestamp()`. They are read with
  `ServerTimestampBehavior.ESTIMATE` so pending local writes still sort correctly.
* Losing access while offline (stop sharing, removal, household deleted): the queued writes are rejected
  by the rules and dropped, and the user sees a short message (SYNC-02).
* The offline banner (OQ-14) uses snapshot metadata (`isFromCache`, `hasPendingWrites`).
* **Starting a trip (M4; not built yet; area:sync-merge; M4 K6 to K10).** The app reads the picked packing list, works out the numbers (section 4), creates a private trip and copies each line into it:
  * *One counted batch per line* (K7), as for an item added by hand, since the rules allow one counted item a batch (section 3.1). All batches are queued at once, so the trip is on the screen at once, also offline, and reaches the server in the background.
  * *No history entries* (K8), so Undo never takes the copied lines away one by one; to undo a start you delete the trip. **Rests on M3's plan:** item writes without an entry stay allowed (M3 H13).
  * *No half trip* (K9). The phone notes the trip's id before the first write and clears the note when its own copy holds every line. A note left at the next start means that the app was stopped in between: that trip is deleted
    with the normal list delete, and the user is told. The note goes at sign-out.
  * *Without a connection* (K10), or when the server does not answer, it starts from the phone's copy only if that holds as many items as the list's `itemCount`, and says that newer changes by others are not in it. Otherwise it says that it needs a
    connection and writes nothing. Accepted: an unseen edit, or one line added and one removed.
* Tests: emulator integration tests for concurrent increments, an edit racing a
  delete, losing access while offline, and offline-then-reconnect (`disableNetwork` / `enableNetwork`).

### 3.3 Free-tier budget

The Spark plan has no billing: past the daily free quota (50,000 reads, 20,000 writes, 20,000 deletes,
1 GiB stored, reset around midnight Pacific[^quota]) requests fail until the reset. `eur3` costs more than a
single region only once billing exists. What is billed[^price]:
* every document a query or listener returns; a listener that was **disconnected for more than 30
  minutes** is billed as a brand-new query, so reopening a list later re-reads all its items;
* every document a rule reads with `get()`/`exists()`, even when the rule denies the request
  (list and item rules read the list and the membership doc);
* `count()` cannot be used offline or with listeners[^count], so the "12 of 30" progress (OQ-9) comes from
  the open list's listener, and the overview from stored counters on the list doc, `itemCount` and `haveCount` (decided in M2
  planning, M2 plan L2): kept with `increment` in the same batch as every item create, delete and change of `have`, and checked
  by the rules (section 3.1, Items), so they equal a recount. There is no recount job. The overview reads only the list docs and
  has no listener per list: a listener per list re-reads every item of every visible list after a 30-minute gap (for example
  5 lists × 300 items × 10 opens × 10 users = 150k reads a day, three times the free quota), so it does not
  fit the free tier at these sizes. The estimate below assumes the stored counters.

Rules of thumb:
* One snapshot listener per open list, detached when the screen closes, so items
  are served from the local cache when you go back. One the server has not answered stays until the answer, 60 s at
  most, so a list closed offline is read once if the connection returns by then (M2-176.1). Sorting and filtering run
  on the client over that listener's data. Lists are capped at 2,000 items: the counted item create is denied past
  `itemCount <= 2000` (section 3.1, Items; M2-10) and the add-item UI says the list is full.
* Estimate (redone for C4): 10 users, each opening a 300-item list 10 times a day, more than 30 minutes
  apart, is about 30k item reads, plus about 10 reads per overview open (two queries and rules reads)
  at 10 overview opens per user a day, 1k reads: about 31k reads a day, under the 50k limit but not with a large margin.
* **Per-screen estimate (M2-18, M2 plan L20; `ReadEstimate` in the `core/domain` tests).** Billed: each document a query or
  listener returns, plus each rules `get()`/`exists()` (per query, also a denied one). A query that returns nothing is still billed one read. A re-read is a screen opened more than
  30 minutes after its listener was detached: it costs the full amount again; within 30 minutes only changed documents.

  | Screen | Reads per open (or re-read after 30 min) |
  |---|---|
  | Overview | own list docs + (in a household: shared list docs, mine among them, so a list I made and share is billed twice (M2-345), + 2 rules reads, the member doc and the household doc; the `createdBy` query has no rules read). Listened to only while the Lists screen shows, and 5 s after (M3-24.6); a start with another screen over it listens for those 5 s. Back within 30 minutes only changed documents (the new listeners' rules reads are not counted). On a change of a shared list each phone on the Lists screen reads the list doc + 2 rules reads, the creator's the list doc once more; one with a list open for over 5 s none of these (`ReadEstimate.overviewChange`) |
  | Open list, own | 1 list doc + n items + 1 rules read (the list doc, for the items query) |
  | Open list, shared | 1 + n + 1 + 2 (the household's two) |
  | A list in My order (M2.md 9.5) | on top of its open: the order document + 1 rules read (+ the household's two on a shared list), so 2 or 4; again up to 3 rules reads when the list document changes (a tick, an add, a removal). Choosing My order the first time: 2 writes and up to 6 rules reads, and the new document on each phone with the list open. A move: 1 write and up to 3 rules reads, and on each phone with the list open 1 read and up to 3 rules reads. Nothing for a list in today's order. Not in the example below; until M2-270.5.1 `ReadEstimate` counts it for the export only |
  | Open list, in a household: the names, and the loss of someone else's list (M2-225) | the household doc (1 + 1 rules read) and the members query (m member docs + 2 rules reads), which the names listen to on any list. The listeners that end someone else's shared list once the household is deleted or the caller removed are on the same two: the client sends one listen per query, so they add nothing. Not in the example below nor in `ReadEstimate` |
  | Open list, anonymise (M2-25.2) | on each open's first state from the server, but none on a list that is read-only for this version (M2-377): on a shared list whose items or open history logs (M3-13.1) hold a uid that is neither the creator's nor the caller's (a current member's too), the members query (m member docs + 2 rules reads); per page of 3 the rules' get of the list doc (+ at most the household's two); on a shared list 1 `exists()` per former uid per page that nulls it; per read again after a benign page failure (two at most with no page that landed between them), one transaction: the list doc, the page's items and, on a shared list, their former uids' member docs, each with at most 3 rules reads; 1 per nulled item the open list's own listener returns again (every other open listener of the list returns it too), none once the list is left. The pass goes on then (M2-385), so one open can cost the whole of it, also in writes (below) |
  | List delete, one pass (M2-21) | the list, to see whether it ever had an order (1, + the household's two on a shared list); the items query: n items (at least 1) + 1 rules read of the list (+ the household's two on a shared list); each page batch of 5 reads the list once (+ the household's two for a member); the list delete (+ the household's two for a member, + 1 and one more write when its order goes with it, M2-270.7); each retry first re-reads the list from the server (1 + the household's two for a member) and then reads the pass again. A 2,000-item shared list: 3 + 2,003 query reads + 1,200 page rules reads + 2 |
  | Delete resume at start (M2-21) | the overview's two queries with `deleting == true`, billed as the overview open, once a day per process and sign-in (M3-12.1.2.2) |
  | Account deletion, list steps (M2-24) | once per deletion run: the `sharedWith == household` query (its list docs, at least 1, + the household's two rules reads); per other person's list and pass (3 passes at most), the `createdBy` and the `updatedBy` items queries (their items, each at least 1, + 1 rules read of the list + the household's two); per anonymise page of 5, the rules' get of the list (+ the household's two); then the `createdBy == uid` query (the own list docs, at least 1) and one List delete pass (above) per own list. A run again after a crash reads the queries again and finds only what is left |
  | Export (M2-28) | the open-list cost of every visible list, once, from the server, and for a list in My order its order document (2 or 4, see A list in My order) |
  | Rename, create | writes, not reads; the overview listener returns the one changed doc |
  | A change of an item (a tick, the dearest) | shared list, open on two phones, neither the creator's: the rules read 4 (list, item, member, household), each phone's listeners return 2 (item, list), and their rules are read again, 5 a phone (items query 3, list 2), as a listener's rules reads are billed again when its results or a document they read change[^price]: 18. My own list on one phone: 5 |
  | History, per open (M3-16) | my newest 20 entries + 1 rules read; my own log document, found by `uid` (no rules read); the list's log documents (up to 5, and 1 for each closed log) + 3 rules reads: about 30 |
  | History, a change (M3-15.1, M3-16) | 3 more: my log document for the rules, the new entry on my phone, 1 rules read of its listener. So 21 for a tick, or 8 on my own list on one phone; counted the same way 19 for a removal (a deleted item is not billed to the listeners) and 15 for a rename (no list write), each plus the next row |
  | History, a look into the others' logs (M3-16) | after my edit or removal, and before an Undo of an item written again since: per other log 4 rules reads (the creator 2) + the entries of that window (at least 1) |
  | Log of changes, per page (M3-24.4.1) | per 10 entries of another's log 10 + 4 rules reads (the creator 2); my own are loaded for the first page, later 10 + 1 |
  | History when the list is deleted (M3-12.1.3) | the log documents (at least 1) + 1 rules read, a member 3; per log its entries (1 more when its last page is full) and per page, 10 entries of the creator, 5 of a member, 2 rules reads for the query + 1 for the batch, a member 4 + 3; a member 2 more for `historyCleared`. When a member had to leave a part, each member's start reads the list and its logs again (about 10 + 6 a log) until the creator's app has finished |
  | Taking a name out (M3-13, M3-13.1) | per person who goes and list 1 write and at most 4 rules reads, however long the log is, and, when the open list does it, 2 queries for an item that names them (each 1 read + at most 3 rules reads); the list's log documents, which it reads for this at each open, are those of History, per open (M3-16 listens to the same query, so they are billed once); at an account deletion no rules reads, and 1 read more a list to find the log |

  Example: 3 own lists, one of them shared, and 2 shared by others: an overview open is 3 + (2 + 1) + 2 = 8. A 300-item own list is 302 per open, so the day above, without a household
  (10 users, 10 list opens, 10 overview opens) is 10 × (10 × 302 + 10 × 3) = 30,500 reads. An emulator test
  (`ListsEmulatorTest`) counts the documents the overview queries return; the
  emulator does not report rules reads, so those stay the estimate's assumption (re-check against the console's usage once
  on the real project).
* **Reads of a change, and the history (M3-07; M3.md section 2).** That day left out what the changes read. With 500 changes, all of them on shared lists that two phones have
  open, it is 30,500 + 500 × 18 = 39,500 reads. The history adds 100 × 30 for opening, 500 × 3 for the changes and about 300 for 20 Undos that look something up: about 44,300 of 50,000 when every change is a tick. An edit or a removal also looks into each other log, 5 reads each, so a removal is 24 in a household of two and 39 in one of five. If one change in three is a removal, that is about 500 or 3,000 more: about 44,800 or 47,300. The log of changes, opened twice a day by each user with one
  "Show older", adds at most about 1,100 in households of two (per page two reads of the other's log, 28; "Show older" also two of mine, 22) and 2,600 in households of five (six reads of the others' logs, 84; "Show older" also one of mine, 11): about 45,900 or 49,900, so in larger households hardly any room is left. The order of "My order" is not in this (M2.md 9.5). All of it is an estimate, checked in the console by M3-22; the pricing page does not say whether a batch bills a
  document its rules read once or per write, and once is assumed.
* **Writes of the anonymise (M2-385).** One write per item that holds a former member's uid. One open of a full list whose items all hold one can so cost 2,000 writes, a tenth of a day's
  20,000 for everyone, where leaving the list used to stop it. An item nulled has nothing left to null, so it is paid once; phones that open the list at the same time can each pay it.
* **Writes and storage of the history.** One write more per change: 500 in the example, about 1,500 of 20,000 writes in all. A change stores up to 4.4 KB, or 0.77 KB once the fields nobody searches are not indexed (M3-O5): about 1.3 or 7.5 years of
  the example day until 1 GiB is full, which would refuse everyone's new data. So the stored size is read once a month (M3-23).
* **Deletes of the history (H16).** Entries are deleted only with their list, 1 delete each; a person's year at 50 changes a day is 18,250, almost everyone's 20,000 of a day. So one phone deletes at most 2,000 entries a day (M3-12.1.2), 5,000 while it deletes an account (none of another person's list, M3-13); the count is kept on the phone until the quota's reset. A page
  without an answer in 30 seconds ends the day's run, and the next start on a later day goes on. The list stays hidden meanwhile, and an account deletion waits for its lists (AUTH-04.5).
* GitHub Actions: the repo is public, so minutes are unlimited.
* No backups on Spark (scheduled backups and point-in-time recovery need Blaze[^backup]), and any member can
  delete a shared list. OQ-38 (decided 2026-11-18): no Blaze; M2 builds an in-app export to a JSON or CSV file through the
  system file picker, before the first external tester (the owner's words). Scope decided (#15 comment 7000534815):
  every list the user can see, their own lists plus the lists shared with them, replacing "my lists" (any member
  can delete a shared list). The export reads every item once, so it is counted in the M2 read-cost estimate.
* **Trips (M4; not built yet; an estimate, M4.md section 2).** A trip of 60 lines, packed by two people who both have it open, neither of whom started it, is about 300 writes (start 121, 60 ticks with M3's entries 180) and about 3,300 reads
  (start 480, ticks 1,920, opening it ten times 940). Ten users with a trip a week each make 1 or 2 trips a day, about 5,000 reads; all ten on one day, as before a holiday, about 33,000. A trip stores 0.2 to 0.4 MB with its history. **Rests on M3's plan:** the ticks are
  counted at 32 reads each, the most M3 first planned; M3 has lowered that since. M4-04.1 puts in what M3-22 measures in the console, and only then is it known how many trips a day fit.
  By the first figures three a day fit beside M3's example day (M3.md section 2, 500 changes) at best and none at worst, and past the limit the server refuses everyone's reads until the reset. If four a day do not fit, M3's next cut in reads comes before M4-13, and if that is not enough, the owner decides.

**Misuse and the shared quota (accepted risk, #204; owner, #15 comment 7003828200).** The quota is project-wide and
the rules cap items per list (2,000) and invites per household (20 per window) but not lists per user or updates, so
one account (with or without a household), a scripted member or a buggy client loop can use up a day's writes or reads
for every household. The owner accepts this risk for people the owner invites; App Check must work and be enforced
before anyone else joins (#204; #1088 comment 7972565311 item 1, which widens 7064913106, the owner's own use only).
Response when it happens, in the Firebase console: disable the account in Authentication, then remove its data in
Firestore, but never delete a `households/{hid}` doc by hand: the #199 rule holds in the console too, because a
deleted household doc frees its id for a takeover. For a household the account owns: soft-delete it (`deleted: true`,
`name: ""`) and delete its invites, `removed` markers and the account's member doc as the cleanup would, or, with
other members, move `ownerUid` and both `role`s to another member first; for a household it only belongs to: delete
its member doc and its invites (as Remove member would). Then delete its own lists with their items, and its users doc
last. Requests work again after the daily reset. Before the first external tester: the rules cap items per list and
invites per household (decided in M2 planning, M2 plan L8). Items: at most 2,000 per list, from the stored counters
(section 3.1, Items; M2-10 writes the tests: allow the 2,000th, deny the 2,001st). Invites: at most 20 created per
24-hour window per household (up to 40 within one rolling 24 hours, across a window's end), from the `inviteWindow`,
`invitesInWindow` and `countedInvite` fields (section 3.1, Create invite; M2-15 writes the tests: allow the 20th and a
new window after 24 hours, deny the 21st, an early reset, a moved window and two invites for one count). A rate, not a
count of open invites, because the latter needs a counted delete in every batch that removes an invite. Accepted
residual: a member can use up the household's 20 for a window without sending an invite. **Lists per user: no cap**
(owner, #15 comment 7064904144, revisited in M2 planning, M2 plan L9). Rules cannot bound updates (an item ticked back
and forth costs writes without adding a document), so a cap on lists would not close the residual: after the two caps
one account can still use up the daily quota through many lists or many updates. App Check and the console response
above are the only controls.

[^quota]: https://firebase.google.com/docs/firestore/quotas
[^price]: https://firebase.google.com/docs/firestore/pricing
[^count]: https://firebase.google.com/docs/firestore/query-data/aggregation-queries
[^backup]: https://firebase.google.com/docs/firestore/backups

### 3.4 Authentication

* Providers: Google (Credential Manager) and email + password, with email enumeration protection on and the
  password policy in Require mode, minimum 12 characters, no composition rules, plus the same check in the
  app[^pw] (OQ-26). One account per email.
* Password accounts must verify their email before the rules let them in (section 3.1, AUTH-06). Email
  templates and the default Firebase pages in English and Danish, language set per request with
  `setLanguageCode`/`useAppLanguage`[^mu] (OQ-29).
* Google is a trusted provider only for `@gmail.com` addresses[^users]. A non-Gmail Google sign-in whose email
  already has a password account fails; v1 shows "This email already has an account. Sign in with your email
  and password." Linking comes after v1 (OQ-31; decided 2026-11-17).
* Optional TOTP (AUTH-09) needs the Identity Platform upgrade (on Spark: up to 3,000 daily active users[^lim])
  and is enabled by the owner through the Admin SDK or REST, not the console[^totp]. A lost authenticator is
  reset by the owner with the Admin SDK[^mfa] (runbook in the M1 plan; OQ-28).
* Recent sign-in before deleting the account and changing the password (AUTH-04, AUTH-11).

[^pw]: https://firebase.google.com/docs/auth/android/password-auth
[^mu]: https://firebase.google.com/docs/auth/android/manage-users
[^users]: https://firebase.google.com/docs/auth/users
[^lim]: https://firebase.google.com/docs/auth/limits
[^totp]: https://firebase.google.com/docs/auth/android/totp-mfa
[^mfa]: https://firebase.google.com/docs/auth/admin/manage-mfa-users

## 4. Domain logic (core/domain)

v1 domain code is sorting (OQ-33), filtering and validation of lists and items. The numbers of a trip are M4 (M4-05.1; [M4](milestones/M4.md) K1 to K5, K13).

All arithmetic uses whole numbers (`Int`/`Long`). No floating point anywhere in the domain.

**The numbers of a trip (M4).** Input: the lines of one packing list, the nights and the people. Output: one line of the trip for each, in the same order, with the
same name and its number. The number is a `Long` product, and inputs are bounded by validation (`nights` 1 to 365, `people` 1 to 50,
`amount` 1 to 999, `perNights` 1 to 365), so nothing overflows before the cap. A day trip is 1 night; 0 is refused:

1. **Base**: without `perNights` → `amount`; with it → `amount * ceilDiv(nights, perNights)`,
   where `ceilDiv(a, b) = (a + b - 1) / b`. For example 1 per night is `perNights = 1`,
   and 1 shampoo per 7 nights is `perNights = 7`, so 2 for 8 nights.
2. If the line is `perPerson`: `× people`. The flag is on the line, not on the packing list: one list holds both toothbrushes and one tent (K2).
3. Final cap at 9,999, shown as 9,999 without a plus, because the stored number cannot tell a cut one from a real one (K1).

Nothing is merged: the same thing on two lines of the packing list is on two lines of the trip (owner, 7986037286: a trip uses exactly one packing list; K4).

**Later, not in M4** (nothing stored stands in its way):
* **`extra`, `min` and `max` on a line** (K3; each <= 999): after step 1, `+ extra` (`extra >= 0`), then clamp to `[min, max]` when set. They
  apply **per person**, because a line describes what one person needs.
* **Several packing lists in one trip** (K4): within one list, duplicate match keys are **summed**; across lists, group by match key and take the **max**; the cap comes after the
  max. When keys collide, the display name comes from the list that is first in the user's selection order. Only the
  names and their order depend on that order, never the numbers.

**Match key** (`CatalogKey`; in v1 for the "Already in this list" hint, OQ-11; for merging only later):
1. Unicode NFC normalization.
2. Remove invisible format and control characters: zero-width space, BOM, and also ZWJ
   and ZWNJ, which is intentional for item names, even though it merges some emoji
   sequences.
3. Collapse every Unicode whitespace, including NBSP and U+0085, into one space; trim.
4. `lowercase(Locale.ROOT)`, then NFC again.

Æ/Ø/Å are kept, so "bær" ≠ "baer".

**Search, sort and filter**: pure functions over item lists (sorting and the "Missing" and "Have" filters in v1; a later text search, on the name
or with M5 a barcode, uses the normalization above).

Testing (strategy: levels, risk classes, techniques and exit criteria in `docs/TESTING.md`, owner decision 7576740539):
* Kotest + JUnit5.
* **Property-based tests** with Unicode-aware generators (not just ASCII). Invariants:
  * a trip has as many lines as its packing list, with the same names in the same order;
  * numbers never decrease as nights or people increase;
  * every number is 1 to 9,999 and equals a slow `BigInteger` reference implementation;
  * later, with several packing lists: the numbers don't depend on the order or grouping of the lists, each is at least
    `min(input number, 9,999)` for every input with that key, and combining a list with itself changes nothing.
* **Mutation testing** (PIT) on `core/domain`, so tests without real assertions
  can't satisfy the coverage gate. The mutation score floor starts at 80% (owner, #254, #15 comment 7057951193;
  raised once measured, and the guard forbids lowering it). PIT stays at 1.22.1, the last version with its own incremental history
  (M1-213.4, owner decision 7541314352 on #733): a pull request run reuses the results of main's latest history while the module's
  test classes are unchanged, and a main run (and any run without a usable history) runs every mutant.
* Kover floors: **95% line and 90% branch on core/domain**, 80% overall across
  `domain`, `data` and `app` (generated and Compose preview code excluded).

## 5. Tooling-first process (guardrails)

The goal: an agent (or a person) *cannot* merge something broken, because tools
enforce the rules rather than goodwill.

1. **One entrypoint**: `./scripts/verify.sh` runs exactly what CI runs: spotless,
   detekt, Android Lint, unit tests, Kover verify, rules tests in the emulator,
   repository integration tests in the emulator. Output is quiet by default: one
   line per step, plus details only for failures. `CLAUDE.md` tells agents to run
   only this.
2. **Git hooks** (installed by `scripts/install-hooks.sh`, which a session-start hook
   runs automatically): pre-commit runs spotless and detekt on the changed modules,
   and pre-push runs the guards, the hook tests and the unit tests (it skips the Gradle unit tests for pushes that only touch
   docs, scripts, hooks, CI, agents or firebase files; unknown paths still build). It runs the hook tests (`--jobs 4`) only
   when the push changes a file they read, run or import (`scripts/hooks/prepush_scope.py --hook-tests`; unknown ranges
   run them); CI's `guards` job asks the same list and every run on `main` runs the full suite (M2-207.1).
   What `docs/tasks.toml`, this plan and `docs/ORCHESTRATION.md` must say is checked by `scripts/test_process_docs.py`,
   which `verify.sh`, CI's `tasks` job and every pre-push run; no hook test reads those three documents.
3. **Claude Code hooks** in `.claude/settings.json`, which agents can't skip:
   * PreToolUse denies `git commit --no-verify`, `git push --force`, `git reset --hard`
     on shared branches, and pushes to `main`.
   * PreToolUse denies agent edits to the process files: every path in `PROTECTED` of `scripts/hooks/pretooluse_guard.py`
     (listed in `docs/ORCHESTRATION.md` §7.1), unless the session
     was started for a `tooling` task (an environment flag set at spawn).
   * A context-% warning (section 9.3).
4. **CI (GitHub Actions)**, required checks on `main`:
   * `wrapper`: Gradle wrapper validation (the checksum of `gradle-wrapper.jar`)
   * `static`: spotless, detekt, Android Lint (warnings are errors, `MissingTranslation`
     and `ExtraTranslation` are errors, `HardcodedText` is an error, for XML only; Compose text is checked only by the
     JUnit rule `UiHardcodedStringRules` (`:core:domain:test`), for the call forms listed in its KDoc, and the
     rest is review). `targetSdk`
     follows `compileSdk`; if they differ, `OldTargetApi` is disabled with a
     `// justified:` comment rather than failing the build silently. Detekt: M0
     evaluates detekt 2.x, which supports Kotlin 2.4 and type resolution
     (`detektMain`/`detektTest`). If it isn't stable enough, M0 stays on 1.23
     without type resolution and records that gap in an ADR.
   * Danish and English plural strings use `<plurals>`, with a unit test per locale
     for 0, 1 and many.
   * `selftests`: the Gradle gate self-tests (`scripts/ci_scope.py selftests`: warnings-as-errors, JDK release and the other
     gates' fixture builds), only when the PR can affect them, always on `main`; its own job since M1-198, so `static` keeps its
     30 minutes for the Gradle checks
   * `unit`: JVM tests + Kover verify (PIT is left out of it with `-x :core:domain:pitest`)
   * `pit`: PIT mutation testing on `core/domain` (threshold 80), its own job since M1-213.5 so it runs beside `unit`; a pull request reuses
     main's history of unchanged classes and tests (M1-213.4). On a PR that changes none of its inputs (`scripts/ci_scope.py pit`) the job
     reports without running PIT; always on `main` (M2-207.1). PIT runs in nine parallel parts (job `pit-part`, M2-309, M2-390, M2-390.1, M2-390.2), each with a part
     of the classes and the threshold on it; `pit` only passes when all did. Each Kotest spec runs once per mutant, the cheapest first, and the history is read
     only while the test classes and our PIT plugin (`build-logic/src/pitPlugin`) are unchanged (M2-390.3)
   * `firebase`: Firebase emulator (project `demo-tally`, **no secrets needed**) → the Jest rules tests
   * `firebase-tooling`: runs beside `firebase` (M1-213.6): `tsc --noEmit` (strict), ESLint `strictTypeChecked` and Prettier over the
     TypeScript rules tests, their tooling tests, and the Nix dev shell check (`scripts/check_nix_shell.py --live`, M1-96)
   * `ui`: Compose UI tests and the Kotlin data-layer integration tests (`connectedDebugAndroidTest` of `:app` and
     `:core:data` inside `firebase emulators:exec --only auth,firestore`; M1-02, #254) on an API 34 emulator against the Firebase emulator,
     with accessibility checks turned on (`enableAccessibilityChecks`: touch target
     size, contrast, content descriptions). On a PR that cannot affect these tests (every changed path on the safe list of
     `scripts/ci_scope.py emulator`: docs, scripts, prompts) the job reports without starting the emulator; always on `main` (M2-121).
     The tests run in four parallel parts (job `ui-part`): two halves of `:core:data`, `:app`, and `:processdeath` (M2-393). `ui` only
     passes when all four did (M2-260). The last two print their slowest tests (M2-260.1.2). The phone's
     Wi-Fi is off: it holds every new connection to the host for half a second (`scripts/emulator_wifi_off.py`, M2-393).
     A phone without a route to the host 20 s later gets its Wi-Fi back, with a warning on the run (M2-393.3)
   * `screenshots` (`scripts/screenshots.sh verify`, M1-03): Roborazzi screenshot tests (JVM), exact-match goldens in
     light/dark × en/da plus one 200 % font-scale Danish light golden per screen; a failing run uploads the diffs as the
     `screenshot-diffs` artifact. It runs only the screenshot tests (M2-209): a class that compares a golden is named `*ScreenshotTest`
     (or `LauncherIconRenderTest`, as listed in `screenshots.sh`; `check_screenshots.py`), and `unit` runs every app test. Its own job because the artifact step needs `if: failure()`, which the required jobs
     that `scripts/test_ci_scope.py` guards may not have. On a PR that changes only documents (`scripts/ci_scope.py documents`) the job
     reports without its work; always on `main` (M2-278)
   * `guards` (`scripts/guards.sh`) fails on:
     * `@Ignore`, `@Disabled`, `xit`, `.only` (not Compose's `.only(WindowInsetsSides.…)` call in `app/src/main` Kotlin, M2-200)
     * `@Suppress`, `tools:ignore`, `ktlint-disable`, `detekt:` suppressions, or
       `lint.disable` / `.editorconfig` rule-offs, unless the line carries
       `// justified: <reason>` of at least 3 words of letters (the reviewer checks the content)
     * a raised line length, a lowered `coverageThreshold` / `fail_under`, a weaker ESLint preset, a dropped ruff `select` item or tsconfig
       `include` entry, a new tsconfig `exclude` entry, by comparing against `main`; linter or test config embedded
       in `package.json`. What is still not caught: `docs/guards-known-gaps.md`
     * a command-line flag that is not on the per-tool allowlist (ruff, mypy, tsc, ESLint, Prettier, shellcheck, actionlint; check 2c), unless the
       line carries a valid `justified:` reason; the lists and their reasons are in `scripts/guards.sh`, the rationale in `docs/guards-known-gaps.md`
     * any detekt or lint baseline file
     * a lowered `minBound`, PIT threshold or lint severity, by comparing against `main`
     * changed screenshot reference images, unless the PR has the `golden-update` label (CI reads it from the event; pre-push looks up
       the open PR of the pushed branch, `scripts/hooks/golden_label.py`, M1-126)
     * a diff over 600 changed lines outside generated files
   * `release-smoke`: the release variant with R8 on builds in CI (`:app:assembleRelease`, demo-tally stand-in config, the build output stays unsigned; M1-33), then a copy signed with a throwaway key made in the job is installed and launched on the emulator (API 34 `google_apis` x86_64, `scripts/release_launch.py`): it passes only when the sign-in screen shows within 60 s, the process is alive and logcat has no crash of the package (M2-54); no secret, nothing published or uploaded; the stand-in opt-in flag is allowed in this job only. Skips its work on a documents-only PR, as `screenshots` does (M2-278)
   * `python-lint`: ruff and mypy on `scripts/`, versions pinned, with tests that deliberate violations fail; `ruff format --check` on every tracked `.py` file (two named exceptions)
   * `workflow-lint`: shellcheck, actionlint and zizmor on `.github/` and `scripts/`, pinned binaries
   * `secrets`: gitleaks
   * `tasks`: `scripts/test_tasks.py` and `scripts/tasks.py validate` (the task graph in
     `docs/tasks.toml`); also run by `scripts/verify.sh`, including `--fast`
   * Unit tests run with network access blocked (a JUnit extension that fails if a
     socket opens), so tests can't silently depend on the internet.
5. **CODEOWNERS**: the owner is the designated reviewer for `.github/`, `scripts/`, `.claude/`,
   `agents/`, `CLAUDE.md`, `REVIEW.md`, `firebase/firestore.rules`, the process docs
   (`docs/ORCHESTRATION.md`, `docs/orchestrator-state.md`, `docs/tasks.toml`,
   `docs/FOLLOW-UPS.md`, listed explicitly because `docs/` has no directory rule), and screenshot
   reference images. CODEOWNERS marks these files and requests the owner's review; it is
   not an enforced approval (see item 6). Labels that agents could set themselves are not
   trusted on their own; the review is the reviewer rounds and the merge under the owner's authorization.
6. **Branch protection** on `main`: PR required, all 15 checks green (`wrapper`, `static`, `selftests`, `unit`, `pit`, `firebase`, `ui`,
   `screenshots`, `release-smoke`, `guards`, `secrets`, `tasks`, `python-lint`, `workflow-lint`, `firebase-tooling`; source: GitHub Actions),
   **squash merge only**, no force-push, no deletion, no up-to-date requirement. **0 required
   approvals and Code Owners review off**: agents act as the owner's GitHub identity and
   GitHub does not let an author approve their own PR, so a required approval could never
   be met; the review is the reviewer rounds and the merge under the owner's authorization. **Empty bypass list**: a standing owner bypass
   would also bypass for agents. The owner adds themselves for an emergency merge only,
   then removes themselves. A separate machine account for agent PRs is a possible later
   improvement (it would allow 1 approval plus Code Owners review). You set this in GitHub
   settings (step-by-step guide: `docs/BRANCH-PROTECTION.md`).
7. **Dependency hygiene**: Gradle version catalog, Dependabot, Gradle wrapper validation.

## 6. Review loop

1. The author session opens a small PR (one concern, target under about 400 changed lines),
   using a PR template that covers scope, test evidence, and screenshots for UI changes.
2. A **fresh Claude session** (no shared context) reviews the diff against `REVIEW.md` as soon as the author has pushed,
   without waiting for CI (`docs/ORCHESTRATION.md` §7.1; the quick checks must be green before the PR is marked READY, the full set before the merge request, 7956734919):
   correctness, security rules, test adequacy (do the tests fail when the
   code is wrong?), offline/sync behavior, i18n, accessibility, free-tier cost, and
   every `// justified:` suppression.
3. Findings are posted as one PR comment containing a JSON block (format in
   `REVIEW.md`; `docs/ORCHESTRATION.md` §7.2 says how it is used): each finding has a stable ID (`R1-03`; rounds are
   numbered per PR and never reset per batch), a severity (`blocker | major | minor | nit`), a file and line,
   and a status (`open | fixed | disputed | withdrawn | deferred`). This makes the round-over-round
   metrics in section 9.4 possible.
4. The author (one implementer holds the branch across rounds; a fix round goes to a fresh implementer from `handoff/<branch>.md` when the running one is above 30% context, `docs/ORCHESTRATION.md` §7.2) fixes everything above nit and every minor whose fix is about 30 changed lines or fewer,
   or marks it `disputed` with a reason, and pushes. Once no blocker or major is open, a larger or out-of-scope minor, and any nit,
   may be `deferred` to follow-up issues instead of another round.
5. Each later round runs in a **new** reviewer session that gets the whole PR diff, the findings JSON of earlier rounds and `REVIEW.md`,
   and focuses on the commits since the last round: it re-checks open findings, reviews the new code and how the fixes interact with the old code.
6. When only nits or deferred findings remain, the reviewer posts "ready (nits only)" and the orchestrator marks the PR READY. The orchestrator squash-merges it, or an owner-only PR waits for the approver's `batch approval:` record (the owner's own only for the owner-retained list, `docs/ORCHESTRATION.md` §1.1, §7.5).
   If round 4 of a batch still has open findings above nit (deferred findings do not count), one escalation reviewer per PR decides
   fix, split or owner (`REVIEW.md`, Loop and cap); its ruling is final; only a finding above nit still open after a `fix` ruling's round 5 reaches you.

## 7. Milestones (each one is one or more PRs, each reviewed)

| # | Scope | Done when |
|---|---|---|
| M0 | **Foundation**: agent setup (section 9: role prompts, `.claude/` settings, status line, handoff template, metrics script) + Gradle multi-module skeleton, version catalog, spotless/detekt/lint/Kover, `verify.sh`, hooks, CI workflows, Firebase emulator config + an empty rules test, REVIEW.md, CLAUDE.md, PR template, branch-protection guide | All CI jobs run green on a hello-world app plus a trivial test, and a test that's deliberately broken makes CI fail |
| M0.5 | **Product design** (no code): user stories with acceptance criteria (`docs/product/stories.md`), app-flow diagram (`docs/product/flow.md`, Mermaid), screen wireframes and design tokens (colors, type, spacing, dark mode) published as an artifact for review | You approve stories, flow and design (owner-only sign-off; the collaborator comments and reviews, `docs/COLLABORATING.md`). Each later milestone's acceptance tests are traced to story IDs |
| M1 | Accounts + households: Google and email + password sign-in (verification, reset, change password), the non-Gmail collision message, create household, single-use invite link, join, leave, remove member, transfer ownership, delete account; rules requiring a verified email (`email_verified`, also to read an invite) + allow and deny tests; `LocaleConfig`; Crashlytics opt-in; App Check (monitoring); privacy text draft (OQ-30). The rules and sign-in PRs are `risk:high` (`area:security-rules` for rules). The list parts of leaving, removal, household deletion and account deletion wait for M2. Plan: the M1 milestone doc (task M1-01) | Two verified emulator users (one Google, one password) join one household; an unverified user and an outsider are denied (rules allow and deny tests) |
| M2 | Lists and items (v1), plus optional TOTP two-step verification (AUTH-09, task M2-49, moved from M1 by owner decision 7575777540): lists without a household, private by default, plain and collection types (`kind`), items with "I have it" and years, sorting per type, "Missing" and "Have" filters, progress, "most recently used" kept on the device (OQ-35), duplicate-name hint (OQ-11), Undo snackbar (OQ-39), share and stop sharing, the creator and household-member access rules, real-time sync, offline banner, export of every list I can see to JSON or CSV (OQ-38), en/da; plus the list parts of HH-05, HH-06 and AUTH-04 (unsharing on leave, the `removed` marker unsharing, the creators' self-heal after deletion, anonymising the user's items on other people's lists and deleting the deleted account's lists, OQ-18) with their rules tests. The list rules, sharing and sync PRs are `risk:high` with `area:security-rules` or `area:sync-merge` | A UI test shows an edit on client A appearing on client B through the emulator; rules tests deny reading another user's private list and allow and deny each list part of HH-05, HH-06 and AUTH-04 |
| M3 | *After v1, first (owner decision 7959054333).* Undo and redo of my own changes in each list (7960339699), without a step limit and on every phone of mine (7960457991); an undo after a conflict shows its other side. And a log of each list's changes, for everyone who sees the list (8038637539). Plan: `docs/milestones/M3.md` | A UI test with two phones: both rename one item offline, then Undo where the name won shows the other name and a second Undo the first one; rules tests deny a member what others did before the share |
| M4 | *After M3 (OQ-36, OQ-15, 7959054333).* Packing lists, and trips made from one packing list with the numbers worked out by nights and people (owner, 7985745323 and 7986037286). The wireframes, texts, domain numbers and the test with an unknown type may come before M3 is done (8069065022). Plan: `docs/milestones/M4.md` | Coverage and mutation floors met, all invariants property-tested; an end-to-end UI test from a packing list to a trip with the expected numbers |
| M5 | *After v1 (OQ-36, OQ-15, decided).* Barcode: CameraX + ML Kit scanning, UPCitemdb lookup | Scanner logic tested with an injected fake decoder, and lookup failure falls back to manual entry |
| M6 | Release: **Play internal track first** (owner decision 7436548042): a commit on `main` is uploaded only when its own CI and Guards runs are green (one that a newer commit replaced may get no build, 7985426907) and at least 10 hours after the last upload (a critical fix aside, 8226218173), as an upload-key-signed AAB to the internal testing track (version code from the CI run number; off until the owner's Play setup exists, owner to-dos M6-O5 and MO-O10 to MO-O14); no GitHub Release (the GitHub APK was dropped, 7459587617); App Check enforcement after the monitoring period | A merge to `main` with a green CI run puts a new build on the Play internal track, within about an hour of the 10 hours after the last one; the app is installable from the Play internal track |

**Before the first external tester** (anyone but the owner installs the app): the privacy text is approved (OQ-30,
names Google as processor, Auth in the US and Firestore in `eur3`, Crashlytics); Crashlytics opt-in is in; the rules
cap items per list and invites per household (#204, section 3.3); the web account-deletion page is decided and the
in-app export (OQ-38, M2) is built; the owner has the developer-verification account if it is required by then (issue
#120). A Play internal-track tester other than the owner counts as an external tester (7436548042). The shared-quota
risk is accepted for people the owner invites; App Check must work and be enforced, after its monitoring, before
anyone else joins (#204, #1088 comment 7972565311 item 1).

**Order after v1.** Packing, trips and barcodes are not part of M1 or M2 (OQ-36, 2026-11-17; OQ-15, 2026-11-18); v1 is M1, M2 and M6.
On 2026-12-22 the owner put undo and redo first (7959054333), so M3 is undo and redo, and M4 takes both packing milestones (the old M3
and M4). Neither had agent tasks, so no id in `docs/tasks.toml` moves; M3-O1 and M3-O2 (Google sign-in, done) keep theirs. Whether
trips and barcodes stay (OQ-36, OQ-15) is answered: both are kept (7959124518). Trips with packing lists in M4 and barcodes in M5 is the
orchestrator's reading, not the owner's words. M4 is planned, with the owner's answers of 2026-12-23; the content of M5 is open until it is planned.

**Owner requirement (2026-11-18, #15 comment 6991020343, verbatim):** "After v1, we need to have infinite global
undo/redo internally for each list. This should include conflict handling, so an undo after a conflict shows the
other side of the conflict." It is M3. The first reading of it (a history of all members' changes, confirmed on 2026-12-06, 7459231100) is
replaced: Undo takes back only my own changes (7960339699 item 3), all I ever made in the list (7960457991 item 1), also before it was shared (7972141982 item 1). The losing side of a conflict is still kept and shown.

## 8. What the owner needs to do (no code)

* Create a Firebase project (Spark plan) named after the app (Tally). Create the Firestore database in
  **`eur3`**: the location cannot be changed later. Enable Google and Email/Password sign-in, email
  enumeration protection, the password policy (Require, minimum 12). Add `google-services.json` as a
  GitHub secret (CI tests use the emulator and don't need it). Step-by-step list: the M1 plan (task M1-01).
* Check that the Identity Platform upgrade asks for no billing (OQ-25); if so, upgrade and enable TOTP
  with the Admin SDK or REST (M1 runbook). Translate the email templates to English and Danish.
* Register the SHA-1 and SHA-256 fingerprints of the debug key and of every release key in Firebase
  (Google sign-in) and App Check; `assetlinks.json` lists the SHA-256 of every release key (decision B): the
  Play app signing key (MO-O13, 7436548042); there is no GitHub key (dropped, 7459587617).
* Google Play internal track (owner decision 7436548042, M6): register a standard Play developer account now
  (M6-O5); create the upload key, keep it yourself (never committed), and add it to the `play-internal`
  environment secrets (MO-O10); create the app in Play Console with Play App Signing on and upload the first
  AAB by hand, from the workflow's artifact (MO-O11); a service account with release rights for testing tracks
  only, reached by Workload Identity Federation like the rules deploy (MO-O12); register the Play app signing
  key's fingerprints (MO-O13); fill in the Play Console declarations: privacy policy link, data safety, content
  rating (MO-O14, from `docs/privacy/`).
* Register App Check (Play Integrity, device integrity only) and a CI debug token; turn enforcement on
  after about two weeks of metrics, before anyone the owner did not invite joins (#204, section 3.3).
* Harden the two Firebase API keys, one step at a time with a check on the Play build after each, before App Check
  enforcement (M1 milestone doc R8, MO-O17 to MO-O20).
* If one account uses up the daily quota: disable it in Authentication and remove its data as section 3.3 says,
  never deleting a `households/{hid}` doc by hand (#199).
* Approve the privacy text (OQ-30) before anyone else installs the app.
* Done (#260 item 4): the repository is public (M0-O3), the CODEOWNERS handle is confirmed (M0-O4), branch protection
  is on (M0-O6), and the collaborator setup with labels, 2FA and the live test is finished (M0.5-O3..O5).
* Done or dropped (#258): the secret scanning options need GitHub Advanced Security and were dropped (M1-O8, 7106703649); CodeQL default
  setup is off since the advanced workflow of M1-73 merged (M1-O9); the repo rename was asked again before M1-O1 and is done (M1-O10).
* Deferred decisions (2026-11-17): the web account-deletion page (before the first external tester) and the Play
  account type and the 12-tester closed test (when Play release is planned). The account type was decided on
  2026-12-05: a standard account now, with the internal track (7436548042); the closed test stays deferred. The palette (T1) was decided later the
  same day: Petrol (issue #15 comment 6956773225). The undo snackbar timing (OQ-39) and backups/export (OQ-38) were
  decided on 2026-11-18 (section 3.2 and 3.3).

## 9. Agents, models and effort levels

### 9.1 Roles

| Role | Model / effort | Runs as | Gets | Produces |
|---|---|---|---|---|
| **Orchestrator** | Opus / medium | One long-lived session | `PLAN.md`, `docs/ORCHESTRATION.md`, the state issue, `WORKER-RESULT` blocks | Spawns sessions, updates the state issue, asks the owner for decisions and, for the owner-retained list only, for batch approvals of owner-only merges (autonomy rules: `docs/ORCHESTRATION.md` §1.1); never commits |
| **Planner** | Opus / high | Fresh session, once per milestone | `PLAN.md`, the milestone, the relevant code | `docs/milestones/Mx.md`: PR breakdown, acceptance tests per PR; the PR-sized tasks with dependencies in `docs/tasks.toml` |
| **Implementer (Opus)** | Opus / high | Fresh session per PR, across its review rounds until it hands off at about 30% (§9.3) | Its PR's section of `Mx.md`, `CLAUDE.md` | Branch + PR; tests written first; `verify.sh` green. For the cases in the split below |
| **Implementer (Sonnet)** | Sonnet / medium (high for tooling) | Same | Same | Same. For every other task |
| **Reviewer** | Opus / high (max in round 1 for the first reviewer of a PR labelled `area:security-rules` or `area:sync-merge`); an ordinary full round is Sonnet / high (`docs/ORCHESTRATION.md` §7.2.4, 7956655498) | Fresh session per review round | Diff, PR description, `REVIEW.md`, previous findings | Findings labeled `blocker / major / minor / nit`, with the file and line; never edits or pushes to the PR branch (`docs/ORCHESTRATION.md` §7.2) |
| **Re-check reviewer** | Sonnet / medium | Fresh session for the re-check of a small fix-only or docs-only commit (the delta review) | The inputs of any delta review (whole PR diff, description, previous findings, `REVIEW.md`) | The same findings block, focused on the fixed findings (`docs/ORCHESTRATION.md` §7.2.3) |
| **Second reviewer** | Opus / high | Fresh session in the same round, for the security-rules, sync-merge and release areas only | Diff, PR description, `REVIEW.md`; not the first reviewer's findings | Findings (`S<round>-<nn>`), merged with the reviewer's |
| **Escalation reviewer** | Opus / max | Fresh session, once per PR after round 4 or on a dispute | The whole review thread | `fix`, `split` or `owner` (`REVIEW.md`, Loop and cap) |
| **Design reviewer** | Opus / high | Fresh session per design-PR round, max 3 rounds | Design PR, review sheet, `design/tokens.json`, wireframes, rubric (`docs/reviews/README.md` §4) | Rubric scores and findings (`D<round>-<nn>`); one joint hand-off comment to the owner and the collaborator; never edits or pushes to the PR branch |
| **Merge agent** | The orchestrator's | The orchestrator's own session, no separate session (owner decision 7412178313 item 1) | The READY PR list; `scripts/merge_ready.py`, `scripts/update-branch.sh` | Squash merges of READY PRs that are not owner-only (in the merge order of `docs/ORCHESTRATION.md` §7.5), and of owner-only PRs once the approver's `batch approval:` record is on the state issue (the owner's own for the owner-retained list; 7007421567 D1, D3; 7379631488 item 2); settings outside git stay the owner's (`docs/ORCHESTRATION.md` §7.5) |
| **Explorer** (subagent) | Sonnet / medium | Subagent inside an implementer or reviewer | A narrow question | File paths and short excerpts, no dumps |
| **CI triage** (subagent) | Sonnet / medium | Subagent inside an implementer | Failing job log | The failing test or rule and the minimal error |

Implementer split (owner decision, #15 comment 7032210967): Sonnet is the default since owner decision 7457791636 item 2 on #640. The Sonnet implementer
takes everything not named here: spikes, design or architecture tasks, docs, strings, UI from an approved design, small fixes, dependency bumps, mechanical
refactors and ordinary features with a clear spec. The Opus implementer takes only a `risk:high` task in the security-rules, sync-merge or release area, and
guard, hook and command-parsing tooling (or other tooling) after a failed review round. Running sessions keep their model. Reviewers stay fresh Opus, except the ordinary full rounds, which are Sonnet (`docs/ORCHESTRATION.md` §7.2.4, 7956655498). The lists are `agents/roles.yaml` (`use_when`).

Escalation rules (written down so agents don't decide on their own):
* Model and effort come from `agents/roles.yaml`. An agent that needs more asks in its `WORKER-RESULT`, and the orchestrator decides within that file.
  An implementer that fails `verify.sh` 3 times on the same error runs a CI-triage pass first, then, if it does not explain the failure, stops and reports.
* Security rules, sync and merge logic, and the release workflow are tagged `risk:high`
  in `Mx.md`. Their implementers run at high effort, the first reviewer of a security-rules or sync-merge PR at max in round 1 (high after, owner decision 8046639482), and a second reviewer (at high) covers the same round in those areas and for release PRs (owner decision 7153510972).
  A PR that changes `firestore.rules` or its rules tests also carries the label `area:security-rules`, and one that
  changes sync, conflict or merge behaviour carries `area:sync-merge` (the reviewer then checks the rules allow/deny
  matrix, `REVIEW.md` item 13). The M1 plan adds the auth flows that decide who is signed in (password, verification,
  reset, same email), account deletion and the household batches to `risk:high`, in PRs split by concern.
* De-escalation (lower effort or a cheaper model for a role) happens only through the
  metrics retro (section 9.4) or an owner decision, never ad hoc.

Role definitions are checked in, so they get reviewed and versioned like code:
* `.claude/agents/`: subagent definitions, with model, effort and the only tools each may call in their frontmatter (`explorer`, `ci-triage`, and the
  orchestrator's helpers `session-sweep`, `session-archive`, `section-lookup`, `rules-check` and `ci-red-check`).
* `agents/prompts/{orchestrator,planner,implementer,reviewer,design-reviewer}.md`, plus `second-reviewer.md`, `escalation-reviewer.md` and `verifier.md`: opening prompts for the sessions.
* `agents/roles.yaml`: the single source of truth for each role's model and effort.

### 9.2 Working rules (in CLAUDE.md)

* Read what you need to understand the change, and read whole files you edit. Broad searches may go to the Explorer.
* Never paste full CI logs. Use CI triage, or the `verify.sh` summary, which prints only failures.
* `verify.sh` has quiet output by default (one line per step, plus failure details).
* One PR = one concern, about 400 lines or fewer. Smaller diffs mean cheaper reviews.
* Reviewers run whatever proves a finding: any test, the app's JVM screenshots or a script.
  On a draft CI skips `firebase`, `pit`, `release-smoke`, `screenshots` and `ui`: run those that bear on the change (7956734919).
* The orchestrator reads results cheapest first and never whole transcripts; targeted `list_events` on a stall, a block, red CI or before an escalation decision
  (the `WORKER-RESULT` block first, `docs/ORCHESTRATION.md` §7.3); tokens and cost come from
  `get_session`, not from the worker.

### 9.3 Context limits and handoff

* **One implementer session holds a PR across its review rounds (a fresh implementer takes a fix round from `handoff/<branch>.md` when the running one is above 30%, `docs/ORCHESTRATION.md` §7.2); a fresh reviewer session per round.**
* A status line shows the context % in every session.
* An implementer hands off at about 30% (`agents/roles.yaml` `context`, owner decision 7153510972 item 2); the orchestrator at 400k tokens or 80% of its window (`docs/ORCHESTRATION.md` §5, `docs/DECISIONS.md` HO1).
  At the hook's **step boundary** (60% of a 1M window, 40% of a 200k one; hard stage 70% / 60%), the backstop for every session, the session finishes its current step, writes
  `handoff/<branch>.md` from a template, commits it, and ends.
  The template covers: goal, what's done, what's next, decisions made, open
  findings, and commands to resume. The orchestrator starts a fresh session with
  that file as input. `/compact` is only a fallback, e.g. in the middle of a step
  that can't be split.
* Handoff files are deleted in the PR's final commit. Because merges are squash-only, they never reach `main`'s history.
* The orchestrator hands over by its own thresholds (above), not the implementer's, and it never commits: its state lives in the state issue
  and it hands over with the checklist in `docs/ORCHESTRATION.md` §5.
* The threshold warning comes from tooling, not memory: a status-line script plus a
  hook that injects a reminder once at each threshold, and again once a compaction re-arms it (`scripts/hooks/context_guard.py`).

### 9.4 Performance reviews

Each metric must have a data source proven in M0; a metric whose source can't be
proven is dropped, not guessed. The sources are the orchestrator's CSV comments on the state issue
(`docs/ORCHESTRATION.md` §6), filled from `get_session` → `external_metadata.usage` (cost and tokens per
session; confirmed to work on 2026-11-10) and from the reviewer's findings.

`scripts/agent_metrics.py` parses those comments, saved under `docs/metrics/`, with no network access, and
writes `docs/agent-metrics.csv` (a row per session, review round and incident):

| Metric | Why |
|---|---|
| Tokens (in/out/cache) per role per PR | Cost |
| Number of sessions and handoffs per PR | How well the context limit works |
| `verify.sh` failures before the first push, and CI red runs | Implementer quality |
| Review rounds; findings by severity | Implementer quality, and whether the reviewer is useful |
| Escaped defects: bugs found after merge, traced back to a PR (a `Caused by: #N` line in the bug issue and one row in the metrics CSV; no per-PR labels) | Reviewer quality, the most important signal |
| Reviewer false positives: findings marked `disputed` and then `withdrawn` (from the JSON findings) | Reviewer precision |

At the **end of each milestone**, a retro session (Opus / high) reads the CSV, `docs/agent-tuning.md` and a sample of transcripts and PR threads. It proposes at most 3 changes, e.g. "drop the implementer to
low effort for UI-only PRs", "tighten REVIEW.md section X". Each change comes as a
reviewed PR to `agents/roles.yaml` or the prompts, with the expected effect logged.
The next retro checks whether that effect happened, and reverts the change if not.

Guardrail: quality metrics take precedence over cost. A change that cuts tokens but
raises escaped defects or blockers per PR gets reverted.

Spend is reported per PR class and milestone; there are no per-session limits on tokens (`agents/roles.yaml`).
