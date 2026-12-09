import fc from "fast-check";
import { BASES, build, cases, EXTENSIONS, fuzz, type Case } from "./fuzz";
import * as h from "./harness";
import * as m from "./model";

// M1-06 (P17): the rules fuzz (fuzz.ts) against the model of PLAN 3.1 (model.ts): the base case of
// every template, then RUNS random cases on a new seed each time. Replay a failure with FUZZ_SEED
// and FUZZ_PATH (it prints both); FUZZ_RUNS raises the number of random cases, never below RUNS.
const RUNS = 3000;
jest.setTimeout(Math.max(300_000, 50 * (Number(process.env.FUZZ_RUNS) || 0))); // 50 ms a case

const ROWS = Object.entries(m.ROWS)
    .flatMap(([path, row]) => Object.keys(row).map((method) => `${path} ${method}`))
    .sort();

// A rule without a row, or a row without a rule, fails here: the model follows the rules.
test("the model has a row for each method an allow statement of firestore.rules grants", () => {
    expect(ROWS).toEqual(h.allowedMethods(h.RULES));
});

test("the row check sees rules the model lacks (read, write) and a row the rules lack", () => {
    const added = h.underDocuments(h.RULES, "match /x/{id} { allow read, write: if false; }");
    const methods = ["get", "list", "create", "update", "delete"].map((k) => `x/{id} ${k}`);
    expect(h.allowedMethods(added)).toEqual([...ROWS, ...methods].sort());
    const noList = h.RULES.replace("allow list: if signedIn() && readsMembers(hid);", "");
    const members = "households/{hid}/members/{uid} list";
    expect(h.allowedMethods(noList)).toEqual(ROWS.filter((r) => r !== members));
});

// A row template's base case is a request PLAN 3.1 allows; an extension point's is denied until
// its task adds the path to the rules and the model.
test.each(BASES)("the model on the base case of $template", (c) => {
    const { world, caller, request } = build(c);
    const want = EXTENSIONS.includes(c.template) ? "denied" : "allowed";
    expect(m.decide(world, caller, request)).toBe(want);
});

// Not vacuous: in a sample of the cases each row allows a request that is allowed and each row
// that can deny (all but config/app's) denies one, so a new row needs a template (fuzz.ts).
test("in a sample of the cases every row allows and denies", () => {
    const met = new Set<string>();
    for (const c of fc.sample(cases, { seed: 1, numRuns: 3000 })) {
        const { world, caller, request } = build(c);
        const rows = m.explain(world, caller, request);
        const allowed = rows.every((r) => r.allowed);
        for (const r of rows) if (r.allowed === allowed) met.add(`${r.row} ${String(allowed)}`);
    }
    const want = ROWS.flatMap((r) => [`${r} true`, `${r} false`]);
    expect(want.filter((w) => !met.has(w))).toEqual(["config/app get false"]);
});

test("the emulator and the model agree on every case", async () => {
    const { FUZZ_SEED: seed, FUZZ_PATH: path, FUZZ_RUNS: runs } = process.env;
    const examples = BASES.map((c): [Case] => [c]);
    const numRuns = Math.max(RUNS, Number(runs) || 0);
    await fuzz(h.RULES, { numRuns, examples, ...(seed ? { seed: Number(seed), path } : {}) });
});

// The fuzz draws no -0 and no fraction, so the model's whole numbers on Create list (R1-01, R1-02)
// are pinned here: the rules deny each of these (lists.test.ts).
test.each<[string, m.Doc]>([
    ["an itemCount of -0, a double", { itemCount: -0 }],
    ["a haveCount of -0, a double", { haveCount: -0 }],
    ["a schemaVersion of -0, a double", { schemaVersion: -0 }],
    ["a schemaVersion of 1.5", { schemaVersion: 1.5 }],
    ["a schemaVersion of 2 ** 53, which the SDK sends as a double", { schemaVersion: 2 ** 53 }],
])("the model denies a list create with %s", (_what, changed) => {
    const list: m.Doc = {
        kind: "PLAIN",
        name: "Food",
        createdBy: "alice",
        sharedWith: null,
        schemaVersion: 1,
        createdAt: m.NOW,
        updatedAt: m.NOW,
        itemCount: 0,
        haveCount: 0,
    };
    const caller: m.Caller = { uid: "alice", auth: "verified" };
    const write = (data: m.Doc): m.Request => ({
        op: "commit",
        writes: [{ op: "set", path: "lists/Kq3ZtW9xLm2RbV7nPc4D", data }],
    });
    expect(m.decide(new Map(), caller, write(list))).toBe("allowed");
    expect(m.decide(new Map(), caller, write({ ...list, ...changed }))).toBe("denied");
});

// The same for a rename (R2-01, S2-01): a count or schemaVersion resent as -0 on a stored 0 changes
// no key (affectedKeys(), and the model's only(), compare values), so the type checks deny it.
test.each<[string, m.Doc]>([
    ["itemCount", { itemCount: -0 }],
    ["haveCount", { haveCount: -0 }],
    ["schemaVersion", { schemaVersion: -0 }],
])("the model denies a rename plus %s resent as -0, a double", (_what, changed) => {
    const path = "lists/Kq3ZtW9xLm2RbV7nPc4D";
    const stored: m.Doc = {
        kind: "PLAIN",
        name: "Food",
        createdBy: "alice",
        sharedWith: null,
        schemaVersion: 0,
        createdAt: m.T0,
        updatedAt: m.T0,
        itemCount: 0,
        haveCount: 0,
    };
    const caller: m.Caller = { uid: "alice", auth: "verified" };
    const rename = (data: m.Doc): m.Request => ({
        op: "commit",
        writes: [{ op: "update", path, data: { name: "Fish", updatedAt: m.NOW, ...data } }],
    });
    const world = new Map([[path, stored]]);
    expect(m.decide(world, caller, rename({}))).toBe("allowed");
    expect(m.decide(world, caller, rename(changed))).toBe("denied");
});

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
// characters 524, 14 and 2488. All under the cap of 3 * RUNS. With M2-09's item templates (one case
// in 8, drawn last, so the others are drawn as before), measured again on seed 1: each within 5416
// cases (M2-15.1's count dropped; 1067 before), every other within 3741; the item mutants within
// 1189 on seed 1 and 5593 on seeds 1 to 3 (a year in a plain list: 528, 4497, 5593).
const MUTANTS: [string, string, string][] = [
    ["Signed in without a verified email", "token.email_verified == true", "token != null"],
    [
        "Create household: an id of 21 characters (P3)",
        "hid.matches('^[A-Za-z0-9]{20}",
        "hid.matches('^[A-Za-z0-9]{20,21}",
    ],
    ["users doc: from one household to another (P5)", "(before == null && after", "(after"],
    ["Display name: any value (P4)", "&& validName(doc.displayName))", ")"],
    ["Display name update: the role too (P4)", "['displayName'])", "['displayName', 'role'])"],
    [
        "Member reads under a tombstone (LIVE)",
        "(household.deleted == false && exists(memberDoc(hid, request.auth.uid)))\n        || cleansUp",
        "(exists(memberDoc(hid, request.auth.uid)))\n        || cleansUp",
    ],
    ["Transfer: the old owner keeps the role", "data.role == 'member'", "data.role != null"],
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
    ["Create list: shared at once (L3)", "list.sharedWith == null", "true"],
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
    ["Share: a rename too", "['sharedWith', 'updatedAt']", "['sharedWith', 'updatedAt', 'name']"],
    ["Items: anyone's", "list.createdBy == request.auth.uid ||", "true ||"],
    [
        "Items: a year in a plain list",
        "(list.kind == 'COLLECTION' && validYear(item.releaseYear))",
        "validYear(item.releaseYear)",
    ],
    ["Items: a name of 201 code points", "'(?s).{1,200}'", "'(?s).{1,201}'"],
    [
        "Item update: createdBy changes",
        "'updatedAt', 'updatedBy'])",
        "'updatedAt', 'updatedBy', 'createdBy'])",
    ],
    ["Item update: no field checks", "validItem(item) && writesItemTo", "writesItemTo"],
];

// Each mutant's `from` occurs once in the rules, so a later rules edit cannot retarget it unseen.
test.each(MUTANTS)("the fuzz finds the mutant: %s", async (_what, from, to) => {
    expect(h.RULES.split(from)).toHaveLength(2);
    const rules = h.RULES.replace(from, to);
    const run = fuzz(rules, { seed: 1, numRuns: 3 * RUNS, endOnFailure: true });
    await expect(run).rejects.toThrow("the emulator says allowed, the model denied");
});
