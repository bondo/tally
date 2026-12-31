import { find, readCases, settle, type Stale } from "./fuzz-known";
import * as h from "./harness";

// The mutants of the fuzz (M1-06, P17), one list for the three files fuzz-mutants-0..2.test.ts (M1-213.2):
// jest runs each file in a worker of its own, each worker on its own emulator project (harness.ts), and
// mutantTests(i) registers the mutants i, i + 3, i + 6, ... so that the files together run each once.
// RUNS is the cases a mutant gets to be found, and those of fuzz.test.ts. That run had 3000 until the
// known cases (fuzz-known.ts, M2-183) ended the long mutant searches, which compared the rules with
// the model past case 3000 too, always in the same cases of seed 1; it has a new seed each time.
export const RUNS = 9000;
export const SHARDS = 3;
export const TIMEOUT = 50 * Math.max(RUNS, Number(process.env.FUZZ_RUNS) || 0); // 50 ms a case

// Two texts of the rules of My order that its mutants change: the get of the document, the pattern of its places.
const GETS_ORDER = "followsList(get(listDoc(lid)).data);\n        allow create: if signedIn()\n";
const PLACE = "'[0-9A-Za-z]{0,49}[1-9A-Za-z](,[0-9A-Za-z]{0,49}[1-9A-Za-z])*'";

// The negative case (P17): each mutant weakens one condition of firestore.rules, so the rules
// allow a case the model denies, which the fuzz must find. Measured again with M2-07's list
// templates and M2-15's invite cap as rows of their own: seed 1 finds each within 3741 cases
// (Create list's unknown key; the invite cap's four within 2121), seeds 2 and 3 within 8275 (the
// join's single use on seed 2, as before; M1-90's at 548, 1404 and 834). With M2-08's list world
// and variants (no new template row), its read, rename and share mutants within 1063 cases on seeds
// 1 to 3, measured on the merge with M2-15; any of seeds 1 to 100
// found #372's within 8672 on #372's rules (PR #372 has the reach per seed; not measured again).
// M2-16's createdBy mutant: 1775, 624 and 4574 cases on seeds 1 to 3. M2-15.1's (the invite
// create's count): its count dropped 1067, 559 and 1463, the hash of another code 128, 147 and 671;
// with its code variants, P3's another household's code 1357, 494 and 171, a secret of 21 or 23
// characters 524, 14 and 2488. All under the cap of 9000 (RUNS). With M2-09's item templates (one case
// in 8, drawn last, so the others are drawn as before), measured again on seed 1: each within 5416
// cases (M2-15.1's count dropped; 1067 before), every other within 3741; the item mutants within
// 1189 on seed 1 and 5593 on seeds 1 to 3 (a year in a plain list: 528, 4497, 5593). With M2-10's
// counted item templates, the item mutants and M2-10's thirteen within 3125 cases on seed 1 and 6411
// on seeds 1 to 3 (a year in a plain list: 3125, 1223, 6411; the counted ones within 3784, a second
// tick's count: 1699, 3174, 3784). R1-01's, counts() reduced to countedItem == iid: 963, 199 and 1512,
// and none in 9000 cases on seed 1 without the item world's countedItem (fuzz.ts, ITEMED). R3-01's:
// a create's count of an item not created 1451, 1023, 650; a delete's of a missing item 25, 484,
// 333. R4-01's, a list update that counts nothing: 32, 414, 3. With M2-11's list delete templates
// (one case in 16, by the value the item templates use), its eight on seeds 1 to 3 within 1760
// cases (the counter write while deleting: 127, 249, 1760); the counted delete's, moved into the
// deleting path, 1204, 2824, 1345. M2-17's Undo and anonymise templates (two more of those values):
// without them seed 1 found one of their six mutants in 9000 cases; with them, each on seed 1
// within 3023 (a former member's or stranger's adder 2998 with R1-01's creator variant, another's
// uid nulled 3023, the rest within 2432). R1-01: rules without addedBy's creator operand deny what
// the model allows, which this list (rules that allow more) cannot hold; seeds 1 to 3 find that
// disagreement in 653, 6287 and 2963 cases, none in 9000 before the creator variant. M2-13's
// former-member variants (the anonymise's (n >> 2) % 13), seeds 1 to 3: a current member's uid
// nulled 4675, 635, 732; the creator's 2432, 3748, 1129; a former member's uid set to another 1639,
// 7390, 1831; M2-12's five again, each within 4965 (deleting: 2723, 4965, 2140).
// M2-146's auto-id items (the id tweaks try IIDS) and its 21-character variant of the item create
// ((n >> 2) % 12), seeds 1 to 3: the id of 21 characters 984, 1155, 283 (6976 and 7896 on seeds 1
// and 2 by the rename tweak alone); the near ones as before (a year in a plain list 3125, 1223,
// 6411; a former member's uid set to another 1639, 7390, 1831; deleting: 2224, 4965, 2140).
// Three item mutants need more cases than before it: two items with one count 5148, 1980, 537 (10,
// 1877, 482); a name of 201 code points 4915, 1389, 527 (522, 1388, 239); the 2,001st item 2866,
// 2295, 1571 (98, 1200, 126).
// M2-197's pins (variants of "users doc: name"; of the older mutants only M1-90's moved, 548 to 133): on
// seed 1 an empty text for a list 2678, an id with a _ 951, ids of 19 and 21 characters 510, two
// ids in one entry 240, 501 ids 1.
// M2-199's archived lists (three more variants): its mutant 254 on seed 1; of the older ones only M1-90's moved, 133 to 679.
// M2-270.3's My order (ORDERS in fuzz.ts; an order beside some of the other cases), measured on the merge with M3-08:
// its 30 on seed 1 within 2778, but a move that changes start too 5268; of the older ones none past the 8327 of the
// join batch, which did not move. The rarest seven, counted on the model alone in 9000 cases of each of seeds 1 to
// 20, have at least two cases each; with two places in ITEMS (fuzz.ts) instead of three, two once had none (R1-03).
// M3-09's share and closing took two more of the 32 values of `item` (fuzz.ts), so the templates outside ITEMS get 12, not
// 14: the older mutants on seed 1 within 8554 (an invite's secret of 21 or 23 characters), close to RUNS.
// M3-09.1's deletes took one more (11 now): its own within 4926, the older ones still within 8554.
// A new or renamed mutant has no number in fuzz-cases.json yet: `npm run renew-fuzz-cases` adds it.
export const MUTANTS: [string, string, string][] = [
    ["Signed in without a verified email", "token.email_verified == true", "token != null"],
    [
        "Create household: an id of 21 characters (P3)",
        "hid.matches('^[A-Za-z0-9]{20}",
        "hid.matches('^[A-Za-z0-9]{20,21}",
    ],
    ["users doc: from one household to another (P5)", "(before == null && after", "(after"],
    ["Pins: an empty text, not a list (N1)", "return ids is list && ids", "return ids"],
    ["Pins: 501 list ids (N1)", "ids.size() <= 500", "ids.size() <= 501"],
    [
        "Pins: two ids in one entry (N1)",
        "ids.join(',').size() == ids.size() * 21 - 1\n            && ",
        "",
    ],
    [
        "Pins: ids of 19 and 21 characters (N1)",
        "ids.join(',').matches('[A-Za-z0-9]{20}(,[A-Za-z0-9]{20})*'",
        "ids.join(',').matches('[A-Za-z0-9]{19,21}(,[A-Za-z0-9]{19,21})*'",
    ],
    [
        "Pins: an id with a _ (N1)",
        "ids.join(',').matches('[A-Za-z0-9]{20}(,[A-Za-z0-9]{20})*'",
        "ids.join(',').matches('[A-Za-z0-9_]{20}(,[A-Za-z0-9_]{20})*'",
    ],
    [
        "Archived lists: a list of anything (N1, M2-199)",
        "validListIds(data.archived)",
        "data.archived is list",
    ],
    ["Display name: any value (P4)", "&& validName(doc.displayName))", ")"],
    ["Display name update: the role too (P4)", "['displayName'])", "['displayName', 'role'])"],
    [
        "Member reads under a tombstone (LIVE)",
        "(household.deleted == false && exists(memberDoc(hid, request.auth.uid)))\n        || cleansUp",
        "(exists(memberDoc(hid, request.auth.uid)))\n        || cleansUp",
    ],
    ["Transfer: the old owner keeps the role", "data.role == 'member'", "data.role != null"],
    [
        "Transfer: another id in createdBy (M2-346)",
        "(after.createdBy == null && changed",
        "(changed",
    ],
    ["Member doc: another uid (P1)", "uid == request.auth.uid && validName", "validName"],
    ["Household name: any length (P4)", "validName(data.name) &&", "data.name.trim() != '' &&"],
    [
        "Names: Unicode White_Space not blank, as trim() has it (P4, M1-90)",
        String.raw`\\x{85}\\x{A0}\\x{1680}\\x{2000}-\\x{200A}\\x{2028}\\x{2029}\\x{202F}\\x{205F}\\x{3000}`,
        "",
    ],
    ["Tombstone read: of a live household too", "household.deleted == true && get(", "get("],
    [
        "Invite list: all, by any member (#280)",
        "invite.createdBy == request.auth.uid ||",
        "true ||",
    ],
    ["Invite create: another household's code (P3)", "[0] == invite.householdId", "[0] != ''"],
    ["Invite create: a secret of 21 or 23 characters (P3)", "_-]{22}", "_-]{21,23}"],
    ["Invite create: an expiry up to 9 days ahead (HH-02)", "value(7, 'd')", "value(9, 'd')"],
    ["Invite cleanup under a tombstone (LIVE)", "time && household.deleted == false", "time"],
    [
        "Invite list and delete under a tombstone: another's (#281)",
        "household.deleted == true && invite.createdBy == request.auth.uid",
        "household.deleted == true",
    ],
    [
        "Tombstone cleanup by anyone, not only its owner (O(uid))",
        "return household.deleted == true && household.ownerUid == request.auth.uid;",
        "return household.deleted == true;",
    ],
    ["Soft delete: the name kept (#205)", "after.name == ''", "after.name is string"],
    ["Soft delete: createdBy kept (Q1 A, M2-16)", "&& after.createdBy == null", ""],
    [
        "P6: another member's doc under a tombstone",
        "(uid == request.auth.uid && household.deleted",
        "(household.deleted",
    ],
    [
        "Invite delete: the expired cleanup by a non-member",
        "household.deleted == false\n          && exists(memberDoc(invite.householdId, request.auth.uid)))",
        "household.deleted == false)",
    ],
    ["Join: through an expired invite", "invite.expiresAt > request.time", "true"],
    ["Join: through another household's invite", "invite.householdId == hid && ", ""],
    ["Join: the invite not deleted (single use)", "&& !existsAfter(inviteDoc(code))", "&& true"],
    ["Join: through a former member's invite", "exists(memberDoc(hid, invite.createdBy))", "true"],
    [
        "Invite delete: a member whose doc names the code burns it",
        "&& !exists(memberDoc(invite.householdId, request.auth.uid))",
        "&& true",
    ],
    [
        "Invite delete: a joiner burns another invite in the join batch",
        ".data.viaInvite == code",
        ".data.viaInvite != null",
    ],
    [
        "Invite list: by a non-member who created them or owns the household",
        "uid)\n          && exists(memberDoc(invite.householdId, request.auth.uid)))",
        "uid))",
    ],
    ["Leave: by the owner (!O(uid))", "household.ownerUid != request.auth.uid", "true"],
    ["Leave: another member's doc", "(uid == request.auth.uid && resource", "(resource"],
    ["Leave: no member doc of the caller (M(uid))", "resource != null &&", ""],
    [
        "Remove member: the member delete without the marker",
        "getAfter(markerDoc(hid, uid)).data.removedAt == request.time",
        "true",
    ],
    [
        "Remove member: with a leftover marker",
        "getAfter(markerDoc(hid, uid)).data.removedAt == request.time",
        "getAfter(markerDoc(hid, uid)).data.removedAt != null",
    ],
    [
        "Remove member: the owner removes himself",
        "\n          && uid != household.ownerUid\n          && uid != getAfter(householdDoc(hid)).data.ownerUid",
        "",
    ],
    [
        "Marker: by a plain member (O(uid))",
        "household.ownerUid == request.auth.uid\n        && keys.hasOnly",
        "true\n        && keys.hasOnly",
    ],
    [
        "Marker: under a tombstone (LIVE)",
        "return household.deleted == false && household.ownerUid == request.auth.uid\n        && keys",
        "return household.ownerUid == request.auth.uid\n        && keys",
    ],
    ["Invite cap: a 21st invite in a window", "after.invitesInWindow <= 20", "true"],
    [
        "Invite cap: an early reset, a new window inside the live one",
        "|| request.time >= before.inviteWindow + duration.value(1, 'd'))",
        "|| true)",
    ],
    [
        "Invite cap: counted by a non-member (M(uid))",
        "(countsInvite(before, after) && exists(memberDoc(hid, request.auth.uid)))",
        "countsInvite(before, after)",
    ],
    [
        "Invite cap: +1 that moves the window",
        "changed.hasOnly(['invitesInWindow', 'countedInvite']) &&",
        "changed.hasOnly(['inviteWindow', 'invitesInWindow', 'countedInvite']) &&",
    ],
    [
        "Invite create: without the household's count (M2-15.1)",
        "countsInvite(before, after) && after.countedInvite",
        "after.countedInvite",
    ],
    [
        "Invite create: a count of another code (M2-15.1)",
        "after.countedInvite == hashing.sha256(code).toHexString()",
        "after.countedInvite is string",
    ],
    ["Marker: another field (P4)", "keys.hasOnly(['removedAt'])", "true"],
    ["Marker: of a non-member (M(target))", "&& exists(memberDoc(hid, uid)) &&", "&&"],
    ["Marker: the target still a member", "&& !existsAfter(memberDoc(hid, uid))", ""],
    [
        "Markers: any member of the live household reads them (O(uid))",
        "(household.deleted == false && household.ownerUid == request.auth.uid)\n        || cleansUp",
        "(household.deleted == false)\n        || cleansUp",
    ],
    [
        "Create list: an id of 21 characters (P3, L3)",
        "lid.matches('^[A-Za-z0-9]{20}",
        "lid.matches('^[A-Za-z0-9]{20,21}",
    ],
    [
        "Create list: shared at once (L3)",
        "request.auth.uid && list.sharedWith == null",
        "request.auth.uid",
    ],
    ["Create list: a count above 0 (L3)", "list.itemCount == 0", "list.itemCount >= 0"],
    ["Create list: another kind (L3)", "list.kind in ['PLAIN', 'COLLECTION']", "true"],
    ["Create list: an unknown key (P4)", "list.keys().hasOnly(keys)", "true"],
    ["List names: 81 code points (L1)", "'(?s).{1,80}'", "'(?s).{1,81}'"],
    [
        "List read: anyone's (createdBy)",
        "resource.data.createdBy == request.auth.uid ||",
        "true ||",
    ],
    [
        "List read: a household's non-member (M(uid))",
        "hid is string && exists(memberDoc(hid, request.auth.uid))",
        "hid is string",
    ],
    [
        "List read: a tombstone's member (LIVE)",
        "request.auth.uid))\n        && get(householdDoc(hid)).data.deleted == false;",
        "request.auth.uid));",
    ],
    ["Rename: another user's list", "(before.createdBy == request.auth.uid ||", "(true ||"],
    ["Rename: another shape's key", "hasOnly(['name', 'updatedAt'])", "size() > 0"],
    ["Rename: updatedAt not the request time", "after.updatedAt == request.time &&", ""],
    [
        "Share: a member's stop-share (createdBy)",
        "&& before.createdBy == request.auth.uid\n            &&",
        "\n            &&",
    ],
    [
        "Share: from one household to another",
        "(before.sharedWith == null && inLiveHousehold",
        "(inLiveHousehold",
    ],
    [
        "Share: a rename too",
        "['sharedWith', 'updatedAt']) && before.createdBy",
        "['sharedWith', 'updatedAt', 'name']) && before.createdBy",
    ],
    ["Items: anyone's", "list.createdBy == request.auth.uid ||", "true ||"],
    [
        "Items: a year in a plain list",
        "(list.kind == 'COLLECTION' && validYear(item.releaseYear))",
        "validYear(item.releaseYear)",
    ],
    [
        "Create item: an id of 21 characters (P3, #996)",
        "iid.matches('^[A-Za-z0-9]{20}",
        "iid.matches('^[A-Za-z0-9]{20,21}",
    ],
    ["Items: a name of 201 code points", "'(?s).{1,200}'", "'(?s).{1,201}'"],
    [
        "Item update: createdBy changes",
        "'updatedAt', 'updatedBy'])",
        "'updatedAt', 'updatedBy', 'createdBy'])",
    ],
    ["Item update: no field checks", "&& validItem(item)\n        && ((!flips", "&& ((!flips"],
    [
        "Counted create: without the list's count (L2)",
        "return counts(iid, list, after, 1, item.have ? 1 : 0) && after",
        "return after",
    ],
    ["Counted create: the 2,001st item (L8)", "after.itemCount <= 2000", "after.itemCount <= 2001"],
    [
        "Counted write: two items with one count (L2)",
        "return after.countedItem == iid && ",
        "return ",
    ],
    [
        "Counted flip: without the list's count (L2)",
        "return counts(iid, list, after, 0, item.have ? 1 : -1) && writesItemTo",
        "return writesItemTo",
    ],
    [
        "Counted flip: a name change inside it (L2)",
        "(flips && !changed.hasAny(['name', 'releaseYear', 'reReleaseYear'])",
        "(flips",
    ],
    [
        "Counted delete: without the list's count (L2)",
        "(deleting(list)\n          || counts(iid, list, getAfter(listDoc(lid)).data, -1, resource.data.have == true ? -1 : 0))",
        "true",
    ],
    [
        "Counted write: any counts, the item named (R1-01)",
        "return after.countedItem == iid && after.itemCount == list.itemCount + items\n        && after.haveCount == list.haveCount + haves;",
        "return after.countedItem == iid;",
    ],
    [
        "Counter write: a create's count of an item the batch does not create (R3-01)",
        "\n          && after.haveCount == before.haveCount + (getAfter(item).data.have == true ? 1 : 0))",
        ")",
    ],
    [
        "Counter write: a delete's count of a missing item (R3-01)",
        "\n          && after.haveCount == before.haveCount - (get(item).data.have == true ? 1 : 0))",
        ")",
    ],
    [
        "Counter write: a list update that counts nothing (R4-01)",
        " && (after.haveCount - before.haveCount) in [1, -1]",
        "",
    ],
    ["Counter write: a create's count of a stored item", " && !exists(item)", ""],
    ["Counter write: a delete's count of a kept item", " && !existsAfter(item)", ""],
    [
        "Counter write: a second tick counts again (#207)",
        "get(item).data.have == (after.haveCount < before.haveCount)\n          && ",
        "",
    ],
    ["Flag: back to false (L4)", "after.deleting == true", "after.deleting is bool"],
    ["Flag: with a rename (L4)", "['deleting', 'updatedAt']", "['deleting', 'updatedAt', 'name']"],
    [
        "Flag: by anyone (L4)",
        "after.deleting == true\n            && followsList(before)",
        "after.deleting == true",
    ],
    ["Items: written while the list is deleting (L4)", "return !deleting(list) && (", "return ("],
    ["Counter write: while the list is deleting (L4)", " && !deleting(before)", ""],
    ["List delete: without the flag (L4)", "return deleting(resource.data) && ", "return "],
    ["List delete: by anyone (L4)", " && followsList(resource.data);", ";"],
    [
        "Flagged item delete: by anyone (L4)",
        "resource.data.have == true ? -1 : 0))\n        && followsList(list);",
        "resource.data.have == true ? -1 : 0));",
    ],
    [
        "Undo create: a former member's or a stranger's uid (L5)",
        "\n          && exists(memberDoc(list.sharedWith, uid))",
        "",
    ],
    [
        "Anonymise: another user's uid nulled (AUTH-04)",
        "(before == request.auth.uid && after == null)",
        "(after == null)",
    ],
    [
        "Anonymise: the own uid set to another (AUTH-04)",
        "(before == request.auth.uid && after == null)",
        "(before == request.auth.uid)",
    ],
    [
        "Anonymise: have changed too, uncounted (L2, L6)",
        "changed.hasOnly(['createdBy', 'updatedBy'])",
        "changed.hasOnly(['createdBy', 'updatedBy', 'have'])",
    ],
    [
        "Anonymise: while the list is deleting (L4)",
        "return !deleting(list) && nullsUid(",
        "return nullsUid(",
    ],
    [
        "Anonymise: by anyone",
        "after.updatedBy, list) && followsList(list);",
        "after.updatedBy, list);",
    ],
    [
        "Anonymise: a current member's uid nulled (Q1 A)",
        "(list.sharedWith == null || !exists(memberDoc(list.sharedWith, uid)))",
        "true",
    ],
    [
        "Anonymise: the list creator's uid nulled (Q1 A)",
        "uid is string && uid != list.createdBy",
        "uid is string",
    ],
    [
        "Anonymise: a former member's uid set to another (Q1 A)",
        "(after == null && formerUid(before, list))",
        "formerUid(before, list)",
    ],
    // M2-270.3, My order: its conditions one by one. Not here, as leaving them out changes no verdict: hasAll
    // and `start is string` in startsOrder, since reading a missing or other-typed value fails as well.
    [
        "Order get: by anyone (K14)",
        GETS_ORDER,
        GETS_ORDER.replace("followsList", "signedIn() || followsList"),
    ],
    ["Sort: while the list is deleting (K14)", "(!deleting(before) && changed", "(changed"],
    [
        "Sort: with a rename (K14)",
        "hasOnly(['sort', 'updatedAt'])",
        "hasOnly(['sort', 'updatedAt', 'name'])",
    ],
    ["Sort: another order (K14)", "after.sort in ['HAND', 'KIND']", "after.sort is string"],
    [
        "Sort: the first time without the document (K14)",
        "('sort' in before || existsAfter(orderDoc(lid)))",
        "true",
    ],
    [
        "Sort: by anyone (K14)",
        "existsAfter(orderDoc(lid))) && followsList(before)",
        "existsAfter(orderDoc(lid)))",
    ],
    [
        "Order start: another key (K8)",
        "\n        && order.keys().hasOnly(['start', 'startedAt', 'placed'])",
        "",
    ],
    ["Order start: 2,001 ids (K14)", "order.start.size() <= 40000", "order.start.size() <= 40020"],
    [
        "Order start: an id of 19 or 21 characters (K14)",
        "'([A-Za-z0-9]{20})*'",
        "'([A-Za-z0-9]{19,21})*'",
    ],
    ["Order start: an id with a _ (K14)", "'([A-Za-z0-9]{20})*'", "'([A-Za-z0-9_]{20})*'"],
    [
        "Order start: another time (K14)",
        "order.startedAt == request.time",
        "order.startedAt is timestamp",
    ],
    ["Order start: with places (K14)", "order.placed == {}", "order.placed is map"],
    ["Order start: the list not in My order (K14)", "list.sort == 'HAND' && ", ""],
    ["Order start: while the list is deleting (K14)", "'HAND' && !deleting(list) &&", "'HAND' &&"],
    [
        "Order start: by anyone (K14)",
        "'HAND' && !deleting(list) && followsList(list);",
        "'HAND' && !deleting(list);",
    ],
    ["Move: the start too (K14)", "hasOnly(['placed'])", "hasOnly(['placed', 'start'])"],
    [
        "Move: while the list is deleting (K14)",
        "\n        && !deleting(list) && followsList(list);\n    }\n\n    // The places",
        "\n        && followsList(list);\n    }\n\n    // The places",
    ],
    [
        "Move: by anyone (K14)",
        "\n        && !deleting(list) && followsList(list);\n    }\n\n    // The places",
        "\n        && !deleting(list);\n    }\n\n    // The places",
    ],
    ["Places: an empty text, no map (K14)", "placed is map && ", ""],
    ["Places: the 4,001st (K14)", "placed.size() <= 4000", "placed.size() <= 4001"],
    [
        "Places: two ids in one key (K14)",
        "placed.keys().join(',').size() == placed.size() * 21 - 1",
        "true",
    ],
    [
        "Places: ids of 19 and 21 characters (K14)",
        "placed.keys().join(',').matches('[A-Za-z0-9]{20}(,[A-Za-z0-9]{20})*')",
        "placed.keys().join(',').matches('[A-Za-z0-9]{19,21}(,[A-Za-z0-9]{19,21})*')",
    ],
    [
        "Places: an id with a _ (K14)",
        "placed.keys().join(',').matches('[A-Za-z0-9]{20}(,[A-Za-z0-9]{20})*')",
        "placed.keys().join(',').matches('[A-Za-z0-9_]{20}(,[A-Za-z0-9_]{20})*')",
    ],
    [
        "Places: two in one entry (K14)",
        "placed.values().join(',').split(',').size() == placed.size()",
        "true",
    ],
    ["Places: 51 characters (K1)", PLACE, PLACE.replaceAll("{0,49}", "{0,50}")],
    ["Places: a 0 at the end (K1)", PLACE, PLACE.replaceAll("[1-9A-Za-z]", "[0-9A-Za-z]")],
    [
        "Places: an empty one (K1)",
        PLACE,
        "'([0-9A-Za-z]{0,49}[1-9A-Za-z])?(,([0-9A-Za-z]{0,49}[1-9A-Za-z])?)*'",
    ],
    [
        "Order delete: the list not deleting (K19)",
        "return deleting(list) && followsList(list);",
        "return followsList(list);",
    ],
    [
        "Order delete: by anyone (K19)",
        "return deleting(list) && followsList(list);",
        "return deleting(list);",
    ],
    [
        "Order delete: with the flag in the same batch (K19)",
        "deletesOrder(get(listDoc(lid)).data)",
        "(deletesOrder(get(listDoc(lid)).data) || deletesOrder(getAfter(listDoc(lid)).data))",
    ],
    ["History: started a second time (H7)", " || 'historyFrom' in before", ""],
    [
        "History: started at another time (H10)",
        "after.historyFrom == request.time && followsList",
        "followsList",
    ],
    ["History: started on a deleting list (H13)", "deleting(before) || ", ""],
    ["History: started with a rename (P4)", "(['historyFrom',", "(['name', 'historyFrom',"],
    ["History: started by anyone", "request.time && followsList(before)", "request.time"],
    ["Log: an id of another shape (H8)", "log.matches('^[A-Za-z0-9]{20}$')", "true"],
    ["Log: another's uid, or none (H8)", "doc.uid == request.auth.uid && ", ""],
    ["Log: a since of the phone's own (H9)", " && doc.since == request.time", ""],
    ["Log: with an until (H9)", "doc.keys().hasOnly(['uid', 'since'])", "true"],
    ["Log: on a list without a history (H13)", "'historyFrom' in list && ", ""],
    ["Log: on a deleting list (H11)", "&& !deleting(list) && 'historyFrom'", "&& 'historyFrom'"],
    ["Log: made by anyone", "in list && followsList(list);", "in list;"],
    [
        "Share: of a list with a history, historyFrom as it was (H10)",
        "\n            && (after.sharedWith == null || !('historyFrom' in before))",
        "",
    ],
    [
        "Share: historyFrom at another time (H10)",
        "after.historyFrom == request.time && after.historyPrivate",
        "after.historyPrivate",
    ],
    ["Share: without historyPrivate (H11)", " && after.historyPrivate == true", ""],
    [
        "Share: a history started by it (H13)",
        "before.sharedWith == null && 'historyFrom' in before",
        "before.sharedWith == null",
    ],
    [
        "Share: of a list with a history, from another household (H10)",
        "before.sharedWith == null && 'historyFrom' in before",
        "'historyFrom' in before",
    ],
    [
        "Share: of another's list with a history (VIS-02)",
        "&& before.createdBy == request.auth.uid && before.sharedWith",
        "&& before.sharedWith",
    ],
    [
        "Share: of a list with a history, with any household (VIS-02)",
        "after.historyPrivate == true\n            && inLiveHousehold(after.sharedWith)",
        "after.historyPrivate == true",
    ],
    [
        "Share: of a list with a history, a rename too",
        "['sharedWith', 'historyFrom',",
        "['name', 'sharedWith', 'historyFrom',",
    ],
    ["Close a log: with another key or since (H9)", ".hasOnly(['uid', 'until'])", ".size() > 0"],
    ["Close a log: another's uid in place of null (H9)", "after.uid == null && ", ""],
    ["Close a log: at another time (H9)", " && after.until == request.time", ""],
    ["Close a log: a current member's (H9)", "formerUid(uid, list) && followsList", "followsList"],
    [
        "Close a log: by anyone (H9)",
        "formerUid(uid, list) && followsList(list)",
        "formerUid(uid, list)",
    ],
    ["Logs: found without a start (H10)", "resource.data.since >= list.createdAt && ", ""],
    ["Logs: found by anyone (H10)", "list.createdAt && followsList(list);", "list.createdAt;"],
    [
        "Entries: another's open log read whole (H10)",
        "get(logDoc(lid, log)).data.uid == request.auth.uid",
        "get(logDoc(lid, log)).data.uid != null",
    ],
    ["Entries: read without a start (H10)", "resource.data.at >= historyStart(list) && ", ""],
    [
        "Entries: a member's from before historyFrom (H10)",
        "? list.createdAt : list.historyFrom",
        "? list.createdAt : list.createdAt",
    ],
    [
        "Entries: the creator's from before createdAt (H10)",
        "? list.createdAt : list.historyFrom",
        "? timestamp.value(0) : list.historyFrom",
    ],
    [
        "Entries: read by anyone (H10)",
        "at >= historyStart(list) && followsList(list);",
        "at >= historyStart(list);",
    ],
    [
        "History delete: the list not deleting (H11)",
        "return deleting(list) && (resource == null",
        "return (resource == null",
    ],
    [
        "History delete: what the caller cannot read (H11)",
        "(resource == null || resource.data[time] >= historyStart(list))",
        "true",
    ],
    [
        "History delete: by anyone (H11)",
        "[time] >= historyStart(list))\n        && followsList(list);",
        "[time] >= historyStart(list));",
    ],
    [
        "History delete: one that is gone, by anyone (H11)",
        "resource.data[time] >= historyStart(list))\n        && followsList(list);",
        "(resource.data[time] >= historyStart(list) && followsList(list)));",
    ],
    [
        "History cleared: on a list that is not deleting (H11)",
        "\n            && deleting(before) && (",
        "\n            && (",
    ],
    [
        "History cleared: by a member, with older entries (H11)",
        "(!('historyPrivate' in before) || before.createdBy == request.auth.uid)\n            && ",
        "",
    ],
    [
        "History cleared: by anyone (H11)",
        "before.createdBy == request.auth.uid)\n            && followsList(before)",
        "before.createdBy == request.auth.uid)",
    ],
    ["History cleared: of false (H11)", "after.historyCleared == true", "true"],
    [
        "History cleared: with a rename (P4)",
        "(['historyCleared', 'updatedAt'])",
        "(['name', 'historyCleared', 'updatedAt'])",
    ],
    [
        "List delete: with a history not cleared (H13)",
        "resource.data.get('historyCleared', false) == true",
        "true",
    ],
    [
        "Entry: in another's log or a closed one (H8)",
        "return log.uid == request.auth.uid && ",
        "return ",
    ],
    [
        "Entry: on a deleting list (H11)",
        "auth.uid && !deleting(list)\n        && 'hist",
        "auth.uid && 'hist",
    ],
    ["Entry: on a list without a history (H13)", "\n        && 'historyFrom' in list\n", "\n"],
    ["Entry: in a log from before the share (H9)", "log.since >= list.historyFrom", "true"],
    [
        "Entry: in a log from before my return (H9)",
        " >= get(memberDoc(list.sharedWith, request.auth.uid)).data.joinedAt",
        " is timestamp && exists(memberDoc(list.sharedWith, request.auth.uid))",
    ],
    [
        "Entry: under a tombstone (LIVE)",
        "joinedAt\n            && get(householdDoc(list.sharedWith)).data.deleted == false",
        "joinedAt",
    ],
    [
        "Entry: another after than the item's (H7)",
        "item.diff(entry.after).unchangedKeys().hasAll(entry.after.keys())",
        "true",
    ],
    [
        "Entry: of a change not made (H7)",
        "return item.updatedAt == request.time\n        && ",
        "return ",
    ],
    [
        "Undo: of an entry its log does not hold (H2)",
        "&& exists(entryDoc(lid, log, entry.undoes))",
        "&& entry.undoes is string",
    ],
    ["Undo: that is a Redo too (H2)", "!('redoes' in entry) && exists(", "exists("],
    [
        "Redo: of a change, not of its Undo (H2)",
        "|| get(entryDoc(lid, log, entry.redoes)).data.keys().hasAny(['undoes', 'redoes'])",
        "|| exists(entryDoc(lid, log, entry.redoes))",
    ],
    [
        "Entry: a step beside no Undo or Redo (H5)",
        " && entry.keys().hasAny(['undoes', 'redoes']));",
        ");",
    ],
    ["Entry: any step (H5)", "entry.step in ['other', 'before'] && ", ""],
    ["Entry: any step of an Undo (H5)", "entry.step == 'late' && ", ""],
    [
        "Entry: a late step of a Redo (H5)",
        "== 'late' && 'undoes' in entry)",
        "== 'late' && entry.keys().hasAny(['undoes', 'redoes']))",
    ],
    [
        "Entry: a late step beside no Undo or Redo (H5)",
        "== 'late' && 'undoes' in entry)",
        "== 'late' && !('redoes' in entry))",
    ],
    ["List name entry: another name than the list's (H12)", "list.name == name && ", ""],
    [
        "List name entry: without a rename (H12)",
        "== name && list.updatedAt == request.time",
        "== name",
    ],
    [
        "List name entry: beside another update of the list (H12)",
        ".hasOnly(['updatedAt', 'name'])",
        ".hasAny(['updatedAt', 'name'])",
    ],
    [
        "List name entry: a name of 81 characters (P4)",
        "(['name']) && validListName(fields.name)",
        "(['name']) && validItemName(fields.name)",
    ],
    ["List name entry: an item's field too (P4)", "fields.keys().hasOnly(['name']) && ", ""],
    [
        "List name entry: an item's name or mine (H12)",
        "'at', 'base', 'undoes', 'redoes', 'step'])",
        "'at', 'base', 'undoes', 'redoes', 'step', 'name', 'mine'])",
    ],
    [
        "List name entry: any step, or one beside no Undo or Redo (H5)",
        " is timestamp) && validStep(entry)",
        " is timestamp)",
    ],
    [
        "Move entry: another place than the one written (M3-25.1, K16)",
        "return placed.get(entry.item, null) == entry.after.get('place', null);",
        "return true;",
    ],
    ["Move entry: a mark of false (K16)", "entry.move == true && ", ""],
    [
        "Move entry: an item's id of 21 characters (P4)",
        "entry.item.matches('^[A-Za-z0-9]{20}$')",
        "entry.item.matches('^[A-Za-z0-9]{20,21}$')",
    ],
    [
        "Move entry: a step or mine (K16)",
        "'name', 'move', 'undoes', 'redoes'])",
        "'name', 'move', 'undoes', 'redoes', 'step', 'mine'])",
    ],
    ["Move entry: another key beside a place (P4)", "fields.keys().hasOnly(['place'])", "true"],
    [
        "Move entry: an old place with a 0 at the end (K1)",
        "fields.get('place', 'V').matches('^[0-9A-Za-z]{0,49}[1-9A-Za-z]$')",
        "fields.get('place', 'V').matches('^[0-9A-Za-z]{1,50}$')",
    ],
    ["Move entry: a base (K16)", "entry.base == null && validItemName(", "validItemName("],
    ["Move entry: a blank name (H18)", " && validItemName(entry.name);", ";"],
];

export type Mutant = (typeof MUTANTS)[number];

// The mutants of file `index` of `shards`: every `shards`-th one from `index`, so the files are the same size
// to within one and, with the list in the order of the rules, mix cheap and slow mutants.
export function shard<T>(list: readonly T[], index: number, shards: number): T[] {
    return list.filter((_item, i) => i % shards === index);
}

// Each mutant's `from` occurs once in the rules, so a later rules edit cannot retarget it unseen.
// find() throws unless the emulator allows a case the model denies.
export function mutantTests(index: number): void {
    jest.setTimeout(TIMEOUT);
    const cases = readCases();
    const stale: Stale[] = [];
    test.each(shard(MUTANTS, index, SHARDS))(
        "the fuzz finds the mutant: %s",
        async (what, from, to) => {
            expect(h.RULES.split(from)).toHaveLength(2);
            const known = cases[what];
            const { at } = await find(h.RULES.replace(from, to), known, RUNS);
            if (at !== known) stale.push({ what, known, at });
        },
    );
    afterAll(() => {
        const names = MUTANTS.map(([what]) => what);
        settle(stale, names, Boolean(process.env.FUZZ_RENEW));
    });
}
