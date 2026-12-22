import * as path from "node:path";
import * as c from "./compat";
import * as h from "./harness";

// M2-77 (owner decision 7577984652 item 1, docs/TESTING.md section 10): every write-shape fixture at or above the
// supported floor runs against firebase/firestore.rules, allowed as its actor and denied as a non-member and as an
// unverified token. The negative cases run on a copy of the rules made here, never the real file.
// trace: M2-77.3
const DIR = path.join(__dirname, "compat");
const ALL = c.loadShapeSets(DIR);
const FLOOR = c.readFloor(DIR);
const ITEM_KEYS = ".concat(['releaseYear', 'reReleaseYear'])";
// Rules that drop a field compat-1 writes (an item's reReleaseYear), so the create of an item is denied.
const DROPPED = h.RULES.replace(ITEM_KEYS, ".concat(['releaseYear'])");
// A later shape set without that field: what the app would write after the field was retired.
const FIRST = ALL.slice(0, 1);
const LATER: c.ShapeSet = {
    shapeSet: "compat-2",
    writes: FIRST.flatMap((x) => x.writes).map((w) =>
        w.id === "item.create" || w.id === "item.create.had"
            ? {
                  ...w,
                  fields: Object.fromEntries(
                      Object.entries(w.fields).filter(([k]) => k !== "reReleaseYear"),
                  ),
              }
            : w,
    ),
};
const CREATE = ["item.create"];
const DENY_ROWS = [
    "as a non-member on the actor's documents",
    "as a non-member on its own uid",
    "as an unverified token",
];
// Each of the three deny rows of one write, and nothing else, failed.
const expectDenyRows = (failures: string[], write: string): void => {
    expect(failures).toHaveLength(DENY_ROWS.length);
    for (const [i, row] of DENY_ROWS.entries())
        expect(failures[i]).toContain(`${write} ${row}: expected denied`);
};

test("the dropped-field copy of the rules differs from the real rules", () => {
    expect(DROPPED).not.toBe(h.RULES);
});

test("the floor names a shape set that exists, and the first one is compat-1", () => {
    expect(ALL.map((s) => s.shapeSet)[0]).toBe("compat-1");
    expect(c.setsFrom(ALL, FLOOR.shapeSet).length).toBeGreaterThan(0);
});

test(
    "compat-1 passes on today's rules: allowed as its actor, denied as a non-member and as an unverified token",
    async () => {
        expect(await c.runCompat(h.RULES, c.setsFrom(ALL, FLOOR.shapeSet))).toEqual([]);
    },
    5 * h.SETUP_TIMEOUT,
);

test(
    "a rule that drops a field compat-1 writes fails the suite and names the fixture and the write",
    async () => {
        const failures = await c.runCompat(DROPPED, ALL.slice(0, 1), { only: CREATE });
        // As its actor, and by the creator on a private list (FORMS).
        expect(failures).toHaveLength(2);
        for (const f of failures) {
            expect(f).toContain("compat-1");
            expect(f).toContain("item.create");
            expect(f).toContain("allowed");
        }
    },
    h.SETUP_TIMEOUT,
);

test(
    "the same copy passes when the floor is above that fixture, and the fixture below the floor is not run",
    async () => {
        const sets = [...ALL.slice(0, 1), LATER];
        expect(c.setsFrom(sets, "compat-2").map((s) => s.shapeSet)).toEqual(["compat-2"]);
        expect(await c.runCompat(DROPPED, c.setsFrom(sets, "compat-2"), { only: CREATE })).toEqual(
            [],
        );
        // In either order, so both sets are run.
        for (const both of [sets, [...sets].reverse()])
            expect(
                await c.runCompat(DROPPED, c.setsFrom(both, "compat-1"), { only: CREATE }),
            ).toHaveLength(2);
    },
    h.SETUP_TIMEOUT,
);

test("a floor naming a missing shape set fails", () => {
    expect(() => c.setsFrom(ALL, "compat-99")).toThrow("compat-99");
    expect(() => c.setsFrom(ALL, "floor")).toThrow("floor");
});

test(
    "a rule that opens a write to everyone fails the deny cases",
    async () => {
        const open = h.RULES.replace(
            "allow update: if signedIn() && updatesList(lid);",
            "allow update: if true;",
        );
        expect(open).not.toBe(h.RULES);
        const failures = await c.runCompat(open, ALL.slice(0, 1), { only: ["list.rename"] });
        expectDenyRows(failures, "list.rename");
    },
    h.SETUP_TIMEOUT,
);

test(
    "a rule that drops the membership check fails the non-member row, not only an impersonation",
    async () => {
        const rules = h.RULES.replace("\n        && followsList(list);", ";");
        expect(rules).not.toBe(h.RULES);
        const failures = await c.runCompat(rules, FIRST, { only: ["item.edit"] });
        expect(failures.join("\n")).toMatch(
            /item\.edit as a non-member on its own uid: expected denied/,
        );
    },
    h.SETUP_TIMEOUT,
);

test(
    "a rule that drops the null adder fails the alternative write that uses it",
    async () => {
        const rules = h.RULES.replace("uid == null || ", "");
        expect(rules).not.toBe(h.RULES);
        const failures = await c.runCompat(rules, FIRST, { only: ["item.undo"] });
        expect(failures.join("\n")).toMatch(
            /item\.undo\.noAdder \+ item\.undo\.list as its actor: expected allowed/,
        );
    },
    h.SETUP_TIMEOUT,
);

test(
    "a signedIn() without the email_verified check fails the unverified-token row",
    async () => {
        const rules = h.RULES.replace(" && request.auth.token.email_verified == true", "");
        expect(rules).not.toBe(h.RULES);
        const failures = await c.runCompat(rules, FIRST, { only: ["list.rename"] });
        expect(failures.join("\n")).toMatch(/list\.rename as an unverified token: expected denied/);
    },
    h.SETUP_TIMEOUT,
);

test(
    "a rule that opens the create of an item to everyone fails the row of that write sent alone",
    async () => {
        const rules = h.RULES.replace(
            "allow create: if signedIn() && createsItem(lid, iid);",
            "allow create: if true;",
        );
        expect(rules).not.toBe(h.RULES);
        const failures = await c.runCompat(rules, FIRST, { only: ["item.create"] });
        expectDenyRows(failures, "item.create + item.create.list [alone: item.create]");
    },
    h.SETUP_TIMEOUT,
);

test("a stranger may join with the code, so its own-uid row is skipped, and the stranger has a users doc", () => {
    expect(c.SELF_SERVICE.has("household.join")).toBe(true);
    expect(c.BASE["users/zed"]).toEqual({ householdId: null });
});

test(
    "an invite goes out with the expiry the app sends, so a tighter bound fails both invite creates",
    async () => {
        const rules = h.RULES.replace("duration.value(7, 'd')", "duration.value(1, 'd')");
        expect(rules).not.toBe(h.RULES);
        const only = ["invite.create.window", "invite.create.counted"];
        const failures = (await c.runCompat(rules, FIRST, { only })).join("\n");
        expect(failures).toMatch(/invite\.create \+ invite\.create\.window as its actor/);
        expect(failures).toMatch(
            /invite\.createCounted \+ invite\.createCounted\.household as its actor/,
        );
    },
    h.SETUP_TIMEOUT,
);

test(
    "an item edit changes the year, so a rule that only lets an edit clear it fails",
    async () => {
        const rules = h.RULES.replace(
            "&& validItem(item)\n        && ((!flips",
            "&& validItem(item)\n        && (!changed.hasAny(['releaseYear']) || !('releaseYear' in item))\n        && ((!flips",
        );
        expect(rules).not.toBe(h.RULES);
        const failures = await c.runCompat(rules, FIRST, { only: ["item.edit"] });
        expect(failures.join("\n")).toMatch(/item\.edit as its actor: expected allowed/);
    },
    h.SETUP_TIMEOUT,
);

test(
    "a shape set that retypes an overridden field is refused, naming the write and the field",
    async () => {
        const retyped: c.ShapeSet = {
            shapeSet: "compat-2",
            writes: FIRST.flatMap((x) => x.writes).map((w) =>
                w.id === "list.flagDeleting"
                    ? { ...w, fields: { ...w.fields, deleting: "serverTimestamp" } }
                    : w,
            ),
        };
        await expect(
            c.runCompat(h.RULES, [retyped], { only: ["list.flagDeleting"] }),
        ).rejects.toThrow("list.flagDeleting.deleting");
    },
    h.SETUP_TIMEOUT,
);

test.each([
    [
        "a field type the runner does not know",
        "list.rename",
        { fields: { name: "list" } },
        "list.rename.name",
    ],
    ["one batch with several actors", "item.tick.list", { actor: "creator" as const }, "item.tick"],
])(
    "%s is refused, not sent as something else",
    async (_what, id, change, named) => {
        const writes = FIRST.flatMap((x) => x.writes).map((w) =>
            w.id === id ? { ...w, ...change } : w,
        );
        await expect(
            c.runCompat(h.RULES, [{ shapeSet: "compat-2", writes }], {
                only: [named.replace(".name", "")],
            }),
        ).rejects.toThrow(named);
    },
    h.SETUP_TIMEOUT,
);

// trace: M2-150
// One rule narrowed for one other form an installed app sends a write in (#1210): the rows of that form fail, each
// naming the write and the form, and no other row does, so the write's first form alone would not show it.
const PLAIN = "on a PLAIN list";
const PRIVATE = "by the creator on a private list";
const MEMBER = "by a member, not the creator";
const LEFT = "by its creator, once the household is deleted and cleaned up";
const OWNER = "by the owner";
const FOLLOWS = "return list.createdBy == request.auth.uid || inLiveHousehold(list.sharedWith);";
const ADDER = `|| uid == list.createdBy
        || (uid is string && list.sharedWith is string
          && exists(memberDoc(list.sharedWith, uid)))`;
const NARROWED: [string, string, string, string, string[]][] = [
    [
        "a PLAIN list, the default kind",
        "to COLLECTION lists",
        "list.kind in ['PLAIN', 'COLLECTION']",
        "list.kind in ['COLLECTION']",
        ["list.create"],
    ],
    [
        PLAIN,
        "to COLLECTION lists, on the list's own updates",
        "allow update: if signedIn() && updatesList(lid);",
        "allow update: if signedIn() && resource.data.kind == 'COLLECTION' && updatesList(lid);",
        ["list.rename", "list.share", "list.stopSharing", "list.unshare", "list.flagDeleting"],
    ],
    [
        PLAIN,
        "to COLLECTION lists, on items and the delete",
        FOLLOWS,
        FOLLOWS.replace("return ", "return list.kind == 'COLLECTION' && (").replace(";", ");"),
        [
            ...["list.delete.items", "list.delete", "item.undo", "item.tick", "item.delete"],
            ...["item.anonymise.account", "item.anonymise.former"],
        ],
    ],
    [
        "on a list with a countedItem",
        "to lists that never counted an item",
        "allow update: if signedIn() && updatesList(lid);",
        "allow update: if signedIn() && !('countedItem' in resource.data) && updatesList(lid);",
        [
            ...["list.rename", "list.share", "list.stopSharing", "list.unshare"],
            ...["list.flagDeleting", "item.undo", "item.tick", "item.delete"],
        ],
    ],
    [
        "before the email is verified",
        "to verified users, on create",
        "allow create: if isCaller(uid)",
        "allow create: if signedIn() && isCaller(uid)",
        ["user.create"],
    ],
    [
        "before the email is verified",
        "to verified users, on update",
        "allow update: if isCaller(uid)",
        "allow update: if signedIn() && isCaller(uid)",
        ["user.saveName"],
    ],
    [
        PRIVATE,
        "to the household's members, on rename",
        "&& (before.createdBy == request.auth.uid || inLiveHousehold(before.sharedWith)))",
        "&& inLiveHousehold(before.sharedWith))",
        ["list.rename"],
    ],
    [
        PRIVATE,
        "to the household's members, on items and deletes",
        FOLLOWS,
        "return inLiveHousehold(list.sharedWith);",
        [
            ...["list.flagDeleting", "list.delete.items", "list.delete"],
            ...["item.create", "item.create.had", "item.undo", "item.edit", "item.edit.clearYear"],
            ...["item.tick", "item.delete", "item.anonymise.former"],
        ],
    ],
    [
        MEMBER,
        "to the creator, on rename",
        "&& (before.createdBy == request.auth.uid || inLiveHousehold(before.sharedWith)))",
        "&& before.createdBy == request.auth.uid)",
        ["list.rename"],
    ],
    [
        MEMBER,
        "to the creator, on the deleting flag",
        "after.deleting == true\n            && followsList(before)",
        "after.deleting == true\n            && before.createdBy == request.auth.uid",
        ["list.flagDeleting"],
    ],
    [
        MEMBER,
        "to the creator, on the items of a list being deleted",
        "return (deleting(list)\n",
        "return ((deleting(list) && list.createdBy == request.auth.uid)\n",
        ["list.delete.items"],
    ],
    [
        MEMBER,
        "to the creator, on the list delete",
        "return deleting(resource.data) && followsList(resource.data);",
        "return deleting(resource.data) && resource.data.createdBy == request.auth.uid;",
        ["list.delete"],
    ],
    [
        MEMBER,
        "to the creator, on nulling the own uid in a COLLECTION list",
        "(before == request.auth.uid && after == null)",
        `(before == request.auth.uid && after == null
          && (list.createdBy == request.auth.uid || list.kind == 'PLAIN'))`,
        ["item.anonymise.account"],
    ],
    [
        "of an item the list's creator added",
        "to the creator's Undo of others",
        ADDER,
        "|| (list.createdBy == request.auth.uid && exists(memberDoc(list.sharedWith, uid)))",
        ["item.undo"],
    ],
    [
        "of an item another member added",
        "to the creator as the other adder",
        ADDER,
        "|| uid == list.createdBy",
        ["item.undo"],
    ],
    [
        "an untick",
        "to ticks",
        "return counts(iid, list, after, 0, item.have ? 1 : -1)",
        "return item.have && counts(iid, list, after, 0, 1)",
        ["item.tick"],
    ],
    [
        "after a full window has ended",
        "to a household's first window",
        `(!('inviteWindow' in before)
              || request.time >= before.inviteWindow + duration.value(1, 'd'))`,
        "!('inviteWindow' in before)",
        ["invite.create.window"],
    ],
    [
        "over a leftover marker",
        "to a marker's create",
        "allow update: if signedIn()\n          && writesMarker(",
        "allow update: if false\n          && writesMarker(",
        ["member.remove"],
    ],
    [
        "by the owner, of a removed member's list",
        "to the creator's unshare",
        "before.createdBy is string && unsharesRemoved(before)",
        "false",
        ["list.unshare"],
    ],
    [
        LEFT,
        "to a live household's lists",
        "&& (after.sharedWith == null\n",
        "&& ((after.sharedWith == null && get(householdDoc(before.sharedWith)).data.deleted == false)\n",
        ["list.unshare"],
    ],
    [
        "by its creator, removed from the household",
        "to the household's members, or under a tombstone",
        "&& (after.sharedWith == null\n",
        `&& ((after.sharedWith == null && (exists(memberDoc(before.sharedWith, request.auth.uid))
              || get(householdDoc(before.sharedWith)).data.deleted == true))\n`,
        ["list.unshare"],
    ],
    [
        "under a tombstone",
        "to a live household's users docs",
        "&& !existsAfter(memberDoc(before, request.auth.uid)));",
        "&& !existsAfter(memberDoc(before, request.auth.uid)) && get(householdDoc(before)).data.deleted == false);",
        ["user.clearHousehold"],
    ],
    [
        "of a doc already gone",
        "to a users doc that exists",
        "(resource == null || resource.data.householdId == null)",
        "resource.data.householdId == null",
        ["user.delete"],
    ],
    [
        "by a member, not the owner",
        "to the household's owner",
        "(before.sharedWith == null && inLiveHousehold(after.sharedWith))",
        `(before.sharedWith == null && inLiveHousehold(after.sharedWith)
                && get(householdDoc(after.sharedWith)).data.ownerUid == request.auth.uid)`,
        ["list.share"],
    ],
    [
        LEFT,
        "to a live household's invites",
        "        || leftover(invite, household)\n        || (invite.expiresAt",
        "        || (invite.expiresAt",
        ["invite.revoke"],
    ],
    [
        "by a member, not the owner",
        "to the owner's member doc",
        "(uid == request.auth.uid && changed.hasOnly(['displayName'])",
        "(uid == household.ownerUid && uid == request.auth.uid && changed.hasOnly(['displayName'])",
        ["user.rename"],
    ],
    [
        OWNER,
        "to plain members, on create",
        "return code.matches(",
        "return household.ownerUid != request.auth.uid && code.matches(",
        ["invite.create.window", "invite.create.counted"],
    ],
    [
        OWNER,
        "to the invite's creator",
        "|| (household.ownerUid == request.auth.uid && household.deleted == false)\n",
        "\n",
        ["invite.revoke"],
    ],
];
test("every form names groups, writes and fields that exist, and has a narrowed rule for each group", () => {
    const writes = FIRST.flatMap((s) => s.writes);
    const cases = NARROWED.flatMap(([form, , , , only]) => only.map((g) => `${g} ${form}`));
    expect(c.FORMS.flatMap((f) => f.groups.map((g) => `${g} ${f.name}`)).sort()).toEqual(
        cases.sort(),
    );
    for (const f of c.FORMS) {
        for (const g of f.groups) expect(writes.map((w) => w.batch ?? w.id)).toContain(g);
        for (const [id, values] of Object.entries(f.values ?? {})) {
            const w = writes.find((x) => x.id === id);
            expect(f.groups).toContain(w?.batch ?? w?.id);
            expect(Object.keys(w?.fields ?? {})).toEqual(
                expect.arrayContaining(Object.keys(values)),
            );
        }
    }
});

test.each(NARROWED)(
    "%s: a rule narrowed %s fails that form's rows and no other",
    async (form, _to, needle, narrowed, only) => {
        expect(h.RULES.split(needle)).toHaveLength(2);
        const rules = h.RULES.replace(needle, narrowed);
        const failures = await c.runCompat(rules, FIRST, { only });
        const rows = FIRST.flatMap((s) => c.groups(s))
            .filter((g) => only.includes(g.key))
            // Only the alternative that names the adder from the item has the form.
            .filter((g) => !form.startsWith("of an item") || g.writes[0]?.id === "item.undo")
            .map((g) => `compat-1 ${g.name} ${form}`);
        expect(rows).not.toEqual([]);
        expect(failures.map((f) => f.split(": expected allowed")[0])).toEqual(rows);
    },
    h.SETUP_TIMEOUT,
);
