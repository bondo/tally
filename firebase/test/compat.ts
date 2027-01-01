import { execFileSync } from "node:child_process";
import * as crypto from "node:crypto";
import * as fs from "node:fs";
import * as path from "node:path";
import {
    assertFails,
    assertSucceeds,
    initializeTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";
// M2-77 (docs/TESTING.md section 10): the checked-in write-shape sets (compat-N.json, from M2-76) and the supported
// floor (floor.json): which set is the oldest the rules must still accept, and the version code that first shipped it.
// A field name with an item id in it (placed.{itemId}) is a path of update(), as a move sends it; one with a slash
// (after/name) is a field inside a map that is sent whole, as an entry of the history holds two (M3-15.3.1).
// M2-77.2: the write parser, the seeded world and a scenario for every write. M2-77.3: runCompat sends each group as
// its actor (allowed), as a non-member and as an unverified token (denied); only an actor in UIDS can send.
export interface Write {
    id: string;
    method: (typeof METHODS)[number];
    path: string;
    actor: (typeof ACTORS)[number];
    batch: string | null;
    fields: Record<string, string>;
}
export interface ShapeSet {
    shapeSet: string;
    writes: Write[];
}
export interface Floor {
    shapeSet: string;
    versionCode: number | null;
}

const rank = (name: string): number => {
    const m = /^compat-(\d+)$/.exec(name);
    if (m === null) throw new Error(`not a shape set name: ${name}`);
    return Number(m[1]);
};

const isRecord = (v: unknown): v is Record<string, unknown> =>
    typeof v === "object" && v !== null && !Array.isArray(v);
const text = (o: Record<string, unknown>, key: string): string => {
    const v = o[key];
    if (typeof v !== "string") throw new Error(`compat: ${key} is not a string`);
    return v;
};
const METHODS = ["set", "set-merge", "update", "delete"] as const;
const ACTORS = ["self", "creator", "member", "invitee", "owner"] as const;

// One write of a fixture; each refusal names the file and the write.
function toWrite(file: string, v: unknown): Write {
    if (!isRecord(v)) throw new Error(`${file}: a write is not an object`);
    if (typeof v.id !== "string") throw new Error(`${file}: a write has no string id`);
    const id = v.id;
    const str = (key: string): string => {
        const x = v[key];
        if (typeof x !== "string") throw new Error(`${file}: ${id}: ${key} is not a string`);
        return x;
    };
    const method = METHODS.find((m) => m === str("method"));
    if (method === undefined) throw new Error(`${file}: ${id}: unknown method ${str("method")}`);
    const actor = ACTORS.find((a) => a === str("actor"));
    if (actor === undefined) throw new Error(`${file}: ${id}: unknown actor ${str("actor")}`);
    if (!isRecord(v.fields)) throw new Error(`${file}: ${id}: fields is not an object`);
    const fields: Record<string, string> = {};
    for (const [k, t] of Object.entries(v.fields)) {
        if (typeof t !== "string") throw new Error(`${file}: ${id}.${k} is not a type name`);
        fields[k] = t;
    }
    const batch = v.batch === null ? null : str("batch");
    return { id, method, path: str("path"), actor, batch, fields };
}

export function loadShapeSets(dir: string): ShapeSet[] {
    return fs
        .readdirSync(dir)
        .filter((f) => /^compat-\d+\.json$/.test(f))
        .map((f): ShapeSet => {
            const v: unknown = JSON.parse(fs.readFileSync(path.join(dir, f), "utf8"));
            if (!isRecord(v) || !Array.isArray(v.writes) || v.writes.length === 0)
                throw new Error(`${f}: no writes`);
            const name = text(v, "shapeSet");
            if (`${name}.json` !== f) throw new Error(`${f}: names the shape set ${name}`);
            return { shapeSet: name, writes: v.writes.map((w) => toWrite(f, w)) };
        })
        .sort((a, b) => rank(a.shapeSet) - rank(b.shapeSet));
}

export function parseFloor(source: string): Floor {
    const v: unknown = JSON.parse(source);
    const code = isRecord(v) ? v.versionCode : undefined;
    if (
        !isRecord(v) ||
        typeof v.shapeSet !== "string" ||
        !/^compat-\d+$/.test(v.shapeSet) ||
        !(code === null || (typeof code === "number" && Number.isInteger(code) && code > 0))
    ) {
        throw new Error(
            `floor.json: want {"shapeSet": "compat-N", "versionCode": null or a positive integer}`,
        );
    }
    return { shapeSet: v.shapeSet, versionCode: code };
}

export const readFloor = (dir: string): Floor =>
    parseFloor(fs.readFileSync(path.join(dir, "floor.json"), "utf8"));

// Runs git with these arguments and returns its output; throws when git exits non-zero.
export type Git = (args: string[]) => string;

export const gitIn =
    (cwd: string): Git =>
    (args) =>
        execFileSync("git", args, { cwd, encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] });

// The floor on `base` (default origin/main), or null when there is nothing to compare with: the base has no floor file
// yet (the PR that adds it), or the checkout has no such ref. A missing ref is only skipped outside CI (M2-77.1): the
// firebase job must have fetched main, or the comparison would pass without comparing.
export function readBaseFloor(base: string, git: Git, strict: boolean): Floor | null {
    try {
        git(["rev-parse", "--verify", "--quiet", `${base}^{commit}`]);
    } catch {
        if (strict) {
            throw new Error(
                `floor.json: the base ref ${base} is not in this checkout, so the floor cannot be compared with it; fetch it (fetch-depth: 0) or set GUARD_BASE`,
            );
        }
        return null;
    }
    let source: string;
    try {
        source = git(["show", `${base}:firebase/test/compat/floor.json`]);
    } catch {
        return null;
    }
    return parseFloor(source);
}

// The floor on $GUARD_BASE (default origin/main); CI=true (GitHub sets it) makes a missing base ref fail (M2-77.1).
export const readBaseFloorFromEnv = (env: NodeJS.ProcessEnv, git: Git): Floor | null =>
    readBaseFloor(env.GUARD_BASE ?? "origin/main", git, env.CI === "true");

// The shape sets from the floor up; a floor that names no shape set throws, so it cannot silently run nothing.
export function setsFrom(all: ShapeSet[], floor: string): ShapeSet[] {
    if (!all.some((s) => s.shapeSet === floor)) {
        throw new Error(
            `the floor names ${floor}, which is not a shape set (${all.map((s) => s.shapeSet).join(", ")})`,
        );
    }
    return all.filter((s) => rank(s.shapeSet) >= rank(floor));
}

// Lowering: a lower shape set, or a version code that falls or goes away where main has one, or that does not
// rise with the shape set.
export function lowered(main: Floor, now: Floor): boolean {
    if (rank(now.shapeSet) < rank(main.shapeSet)) return true;
    if (main.versionCode === null) return false;
    // One build ships one shape set, so a raise needs a version code above main's.
    const raised = rank(now.shapeSet) > rank(main.shapeSet);
    return (
        now.versionCode === null ||
        now.versionCode < main.versionCode ||
        (raised && now.versionCode === main.versionCode)
    );
}

// ---- the world ----
const [ALICE, BOB, CAROL, ZED] = ["alice", "bob", "carol", "zed"]; // owner and creator, member, invitee, stranger
const UIDS = { self: ALICE, creator: ALICE, owner: ALICE, member: BOB, invitee: CAROL };
const NEW_HOME = "household00000000002";
const NEW_LIST = "list0000000000000002";
const FV = firebase.firestore.FieldValue;
const HOME = "household00000000001";
const LIST = "list0000000000000001";
const ITEM = "item0000000000000001";
const LOG = "log00000000000000001";
const ENTRY = "00000000000000000001";
const NEW_ENTRY = "00000000000000000002";
const OTHER_ITEM = "2tem0000000000000002"; // a digit first, as an id may have
const CODE = `${HOME}_-_${"s".repeat(20)}`;
const T0 = new Date(0);
const FUTURE = new Date(Date.now() + 3 * 86_400_000);
type Fields = Record<string, unknown>;

const household = (extra: Fields = {}): Fields => ({
    ...{ name: "Home", createdBy: ALICE, createdAt: T0, ownerUid: ALICE, deleted: false },
    ...extra,
});
// What every invite leaves on its household for good: here a window of one invite, long ended.
const INVITED = { inviteWindow: T0, invitesInWindow: 1, countedInvite: "0".repeat(64) };
const UNINVITED = { inviteWindow: undefined, invitesInWindow: undefined, countedInvite: undefined };
const NO_HOME = { householdId: null, name: "Old" };
const TOMB = household({ ...INVITED, name: "", createdBy: null, deleted: true });
const member = (role: string): Fields => ({ role, displayName: "Old", joinedAt: T0 });
// Every scenario starts here: a household of alice (owner) and bob (joined by an invite), a list shared with it, an item.
export const BASE: Record<string, Fields> = {
    [`households/${HOME}`]: household(INVITED),
    [`households/${HOME}/members/${ALICE}`]: member("owner"),
    [`households/${HOME}/members/${BOB}`]: { ...member("member"), viaInvite: CODE },
    [`users/${ALICE}`]: { householdId: HOME, name: "Old" },
    [`users/${BOB}`]: { householdId: HOME },
    [`users/${ZED}`]: { householdId: null },
    [`lists/${LIST}`]: {
        ...{
            kind: "COLLECTION",
            name: "List",
            createdBy: ALICE,
            sharedWith: HOME,
            schemaVersion: 1,
        },
        ...{ createdAt: T0, updatedAt: T0, itemCount: 1, haveCount: 1 },
    },
    [`lists/${LIST}/items/${ITEM}`]: {
        ...{ name: "Milk", have: true, createdBy: ALICE, createdAt: T0 },
        ...{ updatedAt: T0, updatedBy: ALICE, releaseYear: 2000 },
    },
};
const invite = (createdBy: string): Fields => ({
    ...{ householdId: HOME, householdName: "Home", createdBy, createdAt: T0, expiresAt: FUTURE },
});
const P = {
    home: `households/${HOME}`,
    inv: `invites/${CODE}`,
    marker: `households/${HOME}/removed/${BOB}`,
    list: `lists/${LIST}`,
    item: `lists/${LIST}/items/${ITEM}`,
    order: `lists/${LIST}/order/hand`,
    log: `lists/${LIST}/history/${LOG}`,
    entry: `lists/${LIST}/history/${LOG}/changes/${ENTRY}`,
    alice: `users/${ALICE}`,
    bob: `households/${HOME}/members/${BOB}`,
};
const listPatch = (extra: Fields): Fields => ({ ...BASE[P.list], ...extra });
const NO_ITEM = { [P.item]: null, [P.list]: listPatch({ itemCount: 0, haveCount: 0 }) };
// The list as after a start of My order, with these places.
const ordered = (placed: Fields = {}): Record<string, Fields> => ({
    [P.list]: listPatch({ sort: "HAND" }),
    [P.order]: { start: ITEM, startedAt: T0, placed },
});

// The list with a history, Bob's log in it and, for an Undo or Redo, the entry it names (M3.md H7).
const STARTED = { [P.list]: listPatch({ historyFrom: T0 }) };
const NAMED_ENTRY: Fields = {
    ...{ item: ITEM, before: { name: "Oat" }, after: { name: "Milk" }, at: T0, base: null },
};
const LOGGED = { ...STARTED, [P.log]: { uid: BOB, since: T0 } };
const NO_ITEM_LOGGED = {
    ...{ ...LOGGED, [P.item]: null },
    [P.list]: listPatch({ historyFrom: T0, itemCount: 0, haveCount: 0 }),
};
// Laid over the entry of a scenario, so that it is an Undo or a Redo.
const UNDID = { undoes: "0".repeat(20) };
const REDONE = { undoes: undefined, redoes: "0".repeat(20) };
const UNDONE = { ...NAMED_ENTRY, ...UNDID };
const REISSUED = { [P.item]: { ...BASE[P.item], reReleaseYear: 2001 } };
const REMOVAL = {
    ...{ ...NAMED_ENTRY, after: null },
    before: { name: "Milk", have: true, createdAt: T0, releaseYear: 2000, reReleaseYear: 2001 },
};

// A patch is a document to add or replace (null removes it); its key is the group: the batch, or the write id.
export const SCENARIOS: Record<string, Record<string, Fields | null>> = {
    "user.saveName": {},
    "user.create": { [P.alice]: null },
    "user.rename": {},
    "user.clearHousehold": { [`households/${HOME}/members/${ALICE}`]: null },
    "user.delete": { [P.alice]: NO_HOME },
    "user.pin": {},
    "user.unpin": { [P.alice]: { ...BASE[P.alice], pinned: [LIST] } },
    "user.archive": {},
    "user.unarchive": { [P.alice]: { ...BASE[P.alice], archived: [LIST] } },
    "household.create": { [P.alice]: NO_HOME },
    "invite.create.window": { [P.home]: household() },
    "invite.create.counted": {
        [P.home]: household({
            inviteWindow: new Date(),
            invitesInWindow: 1,
            countedInvite: "0".repeat(64),
        }),
    },
    "invite.revoke": { [P.inv]: invite(BOB) },
    "household.join": { [P.inv]: invite(ALICE), [`users/${CAROL}`]: NO_HOME },
    "household.leave": { [P.inv]: invite(BOB) },
    "member.remove": { [P.inv]: invite(BOB) },
    "member.remove.markerDelete": { [P.marker]: { removedAt: T0 } },
    "household.transfer": {},
    "household.delete": {},
    "household.cleanup.invites": { [P.home]: TOMB, [P.inv]: invite(BOB) },
    "household.cleanup.removed": { [P.home]: TOMB, [P.marker]: { removedAt: T0 } },
    "household.cleanup.members": { [P.home]: TOMB },
    "household.selfHeal.markers": { [P.home]: TOMB, [P.marker]: { removedAt: T0 } },
    "household.selfHeal.member": { [P.home]: TOMB },
    "list.create": {},
    "list.rename": {},
    "list.share": { [P.list]: listPatch({ sharedWith: null }) },
    "list.share.history": { [P.list]: listPatch({ sharedWith: null, historyFrom: T0 }) },
    "list.stopSharing": {},
    "list.unshare": {},
    "list.flagDeleting": {},
    "list.delete.items": { [P.list]: listPatch({ deleting: true }) },
    "list.delete.history": {
        [P.list]: listPatch({ deleting: true, historyFrom: T0 }),
        [P.log]: { uid: ALICE, since: T0 },
        [P.entry]: NAMED_ENTRY,
    },
    "list.clearHistory": { [P.list]: listPatch({ deleting: true, historyFrom: T0 }) },
    "list.delete": { [P.list]: listPatch({ deleting: true }) },
    "order.start": {},
    "list.sort": { ...ordered(), [P.list]: listPatch({ sort: "KIND" }) },
    "order.move": ordered(),
    "order.move.several": ordered({ [ITEM]: "V" }),
    "order.move.takeOut": ordered({ [OTHER_ITEM]: "V" }),
    "order.move.back": ordered({ [ITEM]: "V" }),
    "item.create": NO_ITEM,
    "item.create.had": NO_ITEM,
    "item.undo": NO_ITEM,
    "item.edit": {},
    "item.edit.clearYear": {},
    "item.tick": {
        [P.item]: { ...BASE[P.item], have: false },
        [P.list]: listPatch({ haveCount: 0 }),
    },
    "item.delete": {},
    "item.anonymise.account": {},
    "item.anonymise.former": {
        [P.item]: { ...BASE[P.item], createdBy: "gone", updatedBy: "gone" },
    },
    "history.start": {},
    "history.log": STARTED,
    "history.close.account": LOGGED,
    "history.close.former": { ...STARTED, [P.log]: { uid: "gone", since: T0 } },
    "history.add": NO_ITEM_LOGGED,
    "history.restore": { ...NO_ITEM_LOGGED, [P.entry]: REMOVAL },
    "history.edit": { ...LOGGED, ...REISSUED },
    "history.clearYear": { ...LOGGED, ...REISSUED },
    "history.tick": {
        ...{ ...LOGGED, [P.item]: { ...BASE[P.item], have: false } },
        [P.list]: listPatch({ historyFrom: T0, haveCount: 0 }),
    },
    "history.remove": { ...LOGGED, ...REISSUED },
    "history.undo": { ...LOGGED, [P.entry]: NAMED_ENTRY },
    "history.redo": { ...LOGGED, [P.entry]: UNDONE },
};
// Groups whose write a stranger may do for itself (its own new household or list, a join with the code; a delete of
// no member doc).
export const SELF_SERVICE = new Set([
    ...["household.create", "list.create", "household.selfHeal.member", "household.join"],
]);
const groupOf = (w: Write): string => w.batch ?? w.id;

// Other forms installed apps send these writes in (#1210), each an allowed row of its groups next to the one as their
// actor: who sends it (`as`), a world laid over the scenario's (fields over a document's own, undefined drops a field,
// null the document) and values over OVERRIDES. A form with values or `adds` skips an alternative it has none for: that
// is its first form again. The fields are the fixture's, but the app leaves out what is not set or not changed (Payloads.kt):
// a value undefined drops its field, and `adds` holds fields the fixture's write does not have (#1281), or one dropped
// so, to send it as another type. `leaves` names
// the writes of the batch that the app does not send in this form. The last forms are at a limit the app allows, upper or
// lower (#1282). compat-run.test.ts narrows a rule for each.
export interface Form {
    name: string;
    groups: string[];
    as?: string;
    verified?: boolean;
    world?: Record<string, Fields | null>;
    values?: Record<string, Fields>;
    adds?: Record<string, Fields>;
    leaves?: string[];
}
const PINS_499 = Array.from({ length: 499 }, (_x, i) => `pin${String(i).padStart(17, "0")}`);
const ARCHIVED_499 = Array.from({ length: 499 }, (_x, i) => `old${String(i).padStart(17, "0")}`);
const NO_YEAR: Fields = { releaseYear: undefined };
const NO_REISSUE: Fields = { reReleaseYear: undefined };
const NO_YEARS: Fields = { ...NO_YEAR, ...NO_REISSUE };
const ADDS = ["item.create", "item.create.had"];
const UNDOS = ["item.undo", "item.undo.stamped", "item.undo.noAdder"];
const NULLED = ["item.anonymise.account", "item.anonymise.former"];
const each = (ids: string[], fields: Fields): Record<string, Fields> =>
    Object.fromEntries(ids.map((id) => [id, fields]));
// The adds and the edit of an item, each with both years set to this one.
const YEARED = [...ADDS, "item.edit"];
const LAST_YEAR = new Date().getUTCFullYear() + 50;
const inYear = (year: number): Record<string, Fields> => ({
    ...each([...YEARED, "history.add.item", "history.edit.item"], {
        ...{ releaseYear: year, reReleaseYear: year },
    }),
    ...each(REMOVALS, { "before/releaseYear": year, "before/reReleaseYear": year }),
});
const USER_NAMES = ["user.saveName", "user.create", "user.rename", "household.create"];
const MEMBER_NAMES = ["user.rename.member", "household.create.member", "household.join.member"];
const ITEM_NAMES = [...ADDS, ...UNDOS, "item.edit", "item.edit.clearYear"];
// Every write of a name, with names of this many code points: a person's or household's, a list's, an item's. Each code
// point is two UTF-16 units, since the limits count code points.
const withNames = (...lengths: [number, number, number]): Record<string, Fields> => {
    const [user, list, item] = lengths.map((n) => "\u{1F600}".repeat(n));
    return {
        ...each(USER_NAMES, { name: user }),
        ...each(MEMBER_NAMES, { displayName: user }),
        ...each(["list.create", "list.rename"], { name: list }),
        ...each([...ITEM_NAMES, "history.add.item", "history.edit.item"], { name: item }),
        ...each(REMOVALS, { "before/name": item }),
        "history.tick.entry": { name: item },
    };
};
const NAMED = [
    ...[...USER_NAMES, "household.join", "list.create", "list.rename"],
    ...[...ADDS, "item.undo", "item.edit", "item.edit.clearYear"],
    ...["history.add", "history.edit", "history.tick", "history.remove"],
];
const DATED = [...YEARED, "history.add", "history.edit", "history.remove"];
const MOVES = ["order.move", "order.move.several", "order.move.takeOut", "order.move.back"];
const ORDERS = ["order.start", "list.sort", ...MOVES];
const HISTORY_GONE = ["list.delete.history", "list.clearHistory"];
const H_START = ["history.start", "history.log"];
const CLOSE = "history.close.account";
const CLOSE_FORMER = "history.close.former";
const UNDOABLE = [
    ...["history.add", "history.edit", "history.clearYear", "history.tick", "history.remove"],
];
const ENTRIES = [...UNDOABLE, "history.restore", "history.undo", "history.redo"];
const REMOVALS = ["history.remove.entry", "history.remove.entry.mine"];
const RESTORED = ["history.restore.item", "history.restore.item.mine"];
const RESTORES = ["history.restore.entry", "history.restore.entry.mine"];
const CHANGES = ["history.add.entry", "history.clearYear.entry", "history.tick.entry"];
const EDIT_ENTRIES = ["history.edit.entry", "history.clearYear.entry"];
// The add first.
const UNDOABLE_ENTRIES = [...CHANGES, "history.edit.entry", ...REMOVALS];
const NO_YEARS_BEFORE: Fields = {
    "before/releaseYear": undefined,
    "before/reReleaseYear": undefined,
};
const RENAMED = { "history.edit.item": NO_YEARS, "history.edit.entry": NO_YEARS_BEFORE };
// The entries that have a base in the fixture.
const WITH_BASE = [
    ...[...CHANGES, ...RESTORES, "history.edit.entry", "history.undo.entry"],
    ...["history.undo.entry.step", "history.redo.entry", "history.redo.entry.step"],
];
const FULL = Array.from({ length: 2000 }, (_x, i) => `full${String(i).padStart(16, "0")}`);
const PLACES_3999 = Array.from({ length: 3999 }, (_x, i) => `gone${String(i).padStart(16, "0")}`);
const CLEANED = { [P.home]: TOMB, [`households/${HOME}/members/${BOB}`]: null };
export const FORMS: Form[] = [
    {
        name: "a PLAIN list, the default kind",
        groups: ["list.create"],
        values: { "list.create": { kind: "PLAIN" } },
    },
    {
        name: "on a PLAIN list",
        groups: [
            ...["list.rename", "list.share", "list.stopSharing", "list.unshare"],
            ...["list.flagDeleting", "item.undo", ...ORDERS, "list.share.history"],
            ...[...HISTORY_GONE, ...H_START, CLOSE, CLOSE_FORMER],
        ],
        world: { [P.list]: { kind: "PLAIN" } },
    },
    {
        name: "on a PLAIN list",
        groups: [
            ...["list.delete.items", "list.delete", "item.tick", "item.delete"],
            ...["item.anonymise.former", "history.tick", "history.undo", "history.redo"],
        ],
        world: { [P.list]: { kind: "PLAIN" }, [P.item]: { releaseYear: undefined } },
    },
    {
        name: "on a PLAIN list",
        groups: ["item.anonymise.account"],
        as: BOB,
        world: {
            [P.list]: { kind: "PLAIN" },
            [P.item]: { createdBy: BOB, updatedBy: BOB, releaseYear: undefined },
        },
    },
    // Every counted item write leaves one, so every list but a new one has it.
    {
        name: "on a list with a countedItem",
        groups: [
            ...["list.rename", "list.share", "list.stopSharing", "list.unshare"],
            ...["list.flagDeleting", "item.undo", "item.tick", "item.delete", ...ORDERS],
            ...["list.share.history", "list.clearHistory", ...H_START, ...ENTRIES],
            ...[CLOSE, CLOSE_FORMER],
        ],
        world: { [P.list]: { countedItem: ITEM } },
    },
    // The app saves a name before the email is verified as user.create; PLAN 3.1 allows the update too.
    {
        name: "before the email is verified",
        groups: ["user.create", "user.saveName"],
        verified: false,
    },
    {
        name: "by the creator on a private list",
        groups: [
            ...["list.rename", "list.flagDeleting", "list.delete.items", "list.delete"],
            ...["item.create", "item.create.had", "item.undo", "item.edit", "item.edit.clearYear"],
            ...["item.tick", "item.delete", "item.anonymise.former", ...ORDERS, ...HISTORY_GONE],
            ...H_START,
        ],
        as: ALICE,
        world: { [P.list]: { sharedWith: null } },
    },
    {
        name: "by the creator on a private list",
        groups: ENTRIES,
        as: ALICE,
        world: { [P.list]: { sharedWith: null }, [P.log]: { uid: ALICE } },
    },
    // The creator's log goes on after a share, a member's starts after it (M3.md H9).
    {
        name: "by the creator, in a log from before the share",
        groups: ENTRIES,
        as: ALICE,
        world: {
            [P.list]: { historyFrom: new Date(1), historyPrivate: true },
            [P.log]: { uid: ALICE },
        },
    },
    {
        name: "by a member, in a log since the share",
        groups: ENTRIES,
        world: {
            [P.list]: { historyFrom: new Date(1), historyPrivate: true },
            [P.log]: { since: new Date(1) },
        },
    },
    {
        name: "by a member, in a log since the share",
        groups: ["history.log"],
        world: { [P.list]: { historyFrom: new Date(1), historyPrivate: true } },
    },
    // A tick made offline, after a rename that the phone has not seen (H18).
    {
        name: "with a name other than the item's",
        groups: ["history.tick"],
        values: { "history.tick.entry": { name: "Oat milk" } },
    },
    // Made before the phone has seen anything from the server (H3), as the first add on a new list.
    {
        name: "with nothing seen from the server",
        groups: ENTRIES.filter((g) => g !== "history.remove"),
        values: each(WITH_BASE, { base: undefined }),
        adds: each(WITH_BASE, { base: null }),
    },
    {
        name: "as an Undo",
        groups: UNDOABLE,
        world: { [P.entry]: NAMED_ENTRY },
        adds: each(UNDOABLE_ENTRIES, { undoes: ENTRY }),
    },
    {
        name: "as a Redo",
        groups: UNDOABLE,
        world: { [P.entry]: UNDONE },
        adds: each(UNDOABLE_ENTRIES, { redoes: ENTRY }),
    },
    // Of an add that was undone: the item comes back as it was, as with the Undo of its removal.
    {
        name: "as a Redo",
        groups: ["history.restore"],
        world: { [P.entry]: UNDID },
        values: each(RESTORES, { undoes: undefined }),
        adds: each(RESTORES, { redoes: ENTRY }),
    },
    {
        name: "with the step to the other version",
        groups: ["history.restore"],
        adds: each(RESTORES, { step: "other" }),
    },
    {
        name: "with the step to the other version",
        groups: ["history.edit", "history.clearYear", "history.tick", "history.remove"],
        world: { [P.entry]: UNDONE },
        adds: each(UNDOABLE_ENTRIES.slice(1), { redoes: ENTRY, step: "other" }),
    },
    {
        name: "without the removal it undoes",
        groups: ["history.restore"],
        values: each(RESTORES, { undoes: undefined }),
    },
    {
        name: "of a change that was undone",
        groups: ["history.undo"],
        world: { [P.entry]: UNDID },
    },
    // Also a Redo without a step: the last one of a conflict after an Undo made before hers was seen (H5).
    {
        name: "of a change that was redone",
        groups: ["history.undo", "history.redo", "history.restore"],
        world: { [P.entry]: REDONE },
    },
    {
        name: "with the step to the value before both",
        groups: ["history.undo", "history.redo", "history.edit", "history.clearYear"],
        world: { [P.entry]: UNDONE },
        adds: each(EDIT_ENTRIES, { undoes: ENTRY, step: "before" }),
        values: each(["history.undo.entry.step", "history.redo.entry.step"], { step: "before" }),
    },
    {
        name: "with the step to the value before both, of a Redo",
        groups: ["history.undo"],
        world: { [P.entry]: REDONE },
        values: { "history.undo.entry.step": { step: "before" } },
    },
    {
        name: "with the step to the value before both, of the change itself",
        groups: ["history.undo"],
        values: { "history.undo.entry.step": { step: "before" } },
    },
    {
        name: "of a late Undo",
        groups: ["history.undo", "history.restore"],
        world: { [P.entry]: UNDID },
        values: { "history.undo.entry.step": { step: "late" } },
        adds: each(RESTORES, { step: "late" }),
    },
    {
        name: "of a late Undo",
        groups: ["history.edit", "history.clearYear"],
        world: { [P.entry]: UNDONE },
        adds: each(EDIT_ENTRIES, { undoes: ENTRY, step: "late" }),
    },
    {
        name: "of a late Redo",
        groups: ["history.undo", "history.restore"],
        world: { [P.entry]: REDONE },
        values: { "history.undo.entry.step": { step: "late" } },
        adds: each(RESTORES, { step: "late" }),
    },
    {
        name: "with an item had",
        groups: ["history.add"],
        values: { "history.add.item": { have: true } },
        adds: { "history.add.list": { haveCount: FV.increment(1) } },
    },
    {
        name: "of an own item that the server has",
        groups: ["history.remove"],
        world: { [P.item]: { createdBy: BOB } },
        adds: { "history.remove.entry": { mine: true } },
    },
    {
        name: "of a year the item did not have",
        groups: ["history.edit"],
        world: { [P.item]: NO_YEARS },
        values: {
            "history.edit.item": { name: undefined, ...NO_REISSUE },
            "history.edit.entry": { "before/name": undefined, ...NO_YEARS_BEFORE },
        },
        adds: { "history.edit.entry": { name: "Milk" } },
    },
    {
        name: "by a member, not the creator",
        groups: [
            ...["list.rename", "list.flagDeleting", "list.delete.items", "list.delete"],
            ...HISTORY_GONE,
        ],
        as: BOB,
    },
    {
        name: "by a member, not the creator",
        groups: ["item.anonymise.account"],
        as: BOB,
        world: { [P.item]: { createdBy: BOB, updatedBy: BOB } },
    },
    // An account deletion closes the person's own logs on other people's lists (M3.md H9), also one from before the share,
    // on a list that is being deleted, where a member leaves that to the creator (H11), and on one whose sharing stops meanwhile.
    // The open list closes one from before the share too, of a former member.
    {
        name: "in a log from before the share",
        groups: [CLOSE, CLOSE_FORMER],
        world: { [P.list]: { historyFrom: new Date(1), historyPrivate: true } },
    },
    {
        name: "on a list that is being deleted",
        groups: [CLOSE],
        world: { [P.list]: { deleting: true } },
    },
    {
        name: "on a list no longer shared",
        groups: [CLOSE],
        world: { [P.list]: { sharedWith: null } },
    },
    // The open list closes the log of a person who is no member any more, for its creator too, who closes every log but
    // their own once the list is not shared: also a member's (H9).
    {
        name: "by the creator on a private list",
        groups: [CLOSE_FORMER],
        as: ALICE,
        world: { [P.list]: { sharedWith: null }, [P.log]: { uid: BOB } },
    },
    { name: "by the list's creator", groups: [CLOSE_FORMER], as: ALICE },
    {
        name: "of an item the list's creator added",
        groups: ["item.undo", "history.restore"],
        values: each(["item.undo", "history.restore.item.mine"], { createdBy: ALICE }),
    },
    {
        name: "of an item another member added",
        groups: ["item.undo"],
        as: ALICE,
        values: { "item.undo": { createdBy: BOB } },
    },
    {
        name: "of an item another member added",
        groups: ["history.restore"],
        as: ALICE,
        world: { [P.log]: { uid: ALICE } },
        values: { "history.restore.item.mine": { createdBy: BOB } },
    },
    {
        name: "an untick",
        groups: ["item.tick", "history.tick"],
        world: { [P.item]: { have: true }, [P.list]: { haveCount: 1 } },
        values: {
            ...each(["item.tick", "history.tick.item"], { have: false }),
            ...each(["item.tick.list", "history.tick.list"], { haveCount: FV.increment(-1) }),
            "history.tick.entry": { "before/have": true },
        },
    },
    {
        name: "after a full window has ended",
        groups: ["invite.create.window"],
        world: {
            [P.home]: {
                inviteWindow: new Date(Date.now() - 2 * 86_400_000),
                invitesInWindow: 20,
                countedInvite: "0".repeat(64),
            },
        },
    },
    {
        name: "after a window of one invite has ended",
        groups: ["invite.create.window"],
        world: { [P.home]: INVITED },
    },
    {
        name: "over a leftover marker",
        groups: ["household.join"],
        world: { [`households/${HOME}/removed/${CAROL}`]: { removedAt: T0 } },
    },
    {
        name: "with an invite a member made",
        groups: ["household.join"],
        world: { [P.inv]: { createdBy: BOB } },
    },
    {
        name: "by the household's creator, who handed it over",
        groups: ["household.leave"],
        world: { [P.home]: { createdBy: BOB }, [P.bob]: { viaInvite: undefined } },
    },
    {
        name: "of the member doc of a creator who handed the household over",
        groups: ["household.cleanup.members", "household.selfHeal.member"],
        world: { [P.bob]: { viaInvite: undefined } },
    },
    {
        name: "of the member doc of a creator who handed the household over",
        groups: ["user.rename"],
        as: BOB,
        world: { [P.home]: { createdBy: BOB }, [P.bob]: { viaInvite: undefined } },
    },
    // After an account deletion, a former member's anonymise or an Undo without an adder.
    {
        name: "with no adder left",
        groups: ["item.edit", "item.edit.clearYear", "item.tick", "item.delete"],
        world: { [P.item]: { createdBy: null, updatedBy: null } },
    },
    {
        name: "over a leftover marker",
        groups: ["member.remove"],
        world: { [P.marker]: { removedAt: T0 } },
    },
    {
        name: "by the owner, of a removed member's list",
        groups: ["list.unshare"],
        world: {
            [P.list]: { createdBy: BOB },
            [P.marker]: { removedAt: T0 },
            [`households/${HOME}/members/${BOB}`]: null,
        },
    },
    {
        name: "by its creator, once the household is deleted and cleaned up",
        groups: ["list.unshare"],
        as: BOB,
        world: { ...CLEANED, [P.list]: { createdBy: BOB } },
    },
    {
        name: "by its creator, once the household is deleted and cleaned up",
        groups: ["invite.revoke"],
        world: CLEANED,
    },
    // An invite nobody used within 7 days: every delete the app sends takes it like an open one.
    {
        name: "of an expired invite",
        groups: ["invite.revoke", "household.leave", "member.remove", "household.cleanup.invites"],
        world: { [P.inv]: { expiresAt: T0 } },
    },
    {
        name: "of an expired invite, once the household is deleted and cleaned up",
        groups: ["invite.revoke"],
        world: { ...CLEANED, [P.inv]: { expiresAt: T0 } },
    },
    {
        name: "by its creator, removed from the household",
        groups: ["list.unshare"],
        as: BOB,
        world: { [P.list]: { createdBy: BOB }, [`households/${HOME}/members/${BOB}`]: null },
    },
    // A Leave, a self-heal and a removal unshare every list, one whose delete was interrupted too.
    {
        name: "of a list being deleted",
        groups: ["list.unshare"],
        world: { [P.list]: { deleting: true } },
    },
    {
        name: "by the owner, of a removed member's list being deleted",
        groups: ["list.unshare"],
        world: { [P.list]: { createdBy: BOB, deleting: true }, [P.bob]: null },
    },
    // The household is deleted and its member docs are cleaned up, but no self-heal has unshared the list yet: its
    // creator goes on using it.
    {
        name: "by the creator, once the household is deleted",
        groups: [
            ...["list.rename", "list.flagDeleting", "list.delete.items", "list.delete"],
            ...["item.create", "item.create.had", "item.undo", "item.edit", "item.edit.clearYear"],
            ...["item.tick", "item.delete", ...ORDERS, ...HISTORY_GONE, ...H_START, ...ENTRIES],
            ...["item.anonymise.former", CLOSE_FORMER],
        ],
        as: BOB,
        world: { ...CLEANED, [P.list]: { createdBy: BOB } },
    },
    { name: "under a tombstone", groups: ["user.clearHousehold"], world: { [P.home]: TOMB } },
    { name: "of a doc already gone", groups: ["user.delete"], world: { [P.alice]: null } },
    { name: "by a member, not the owner", groups: ["user.rename"], as: BOB },
    {
        name: "by someone without a household",
        groups: ["user.saveName", "user.pin", "user.unpin", "user.archive", "user.unarchive"],
        world: { [P.alice]: { householdId: null } },
    },
    // Every other users-doc write an installed app sends goes over the pins it has stored (M2.md N3).
    {
        name: "of someone with pins",
        groups: [
            ...["user.saveName", "user.rename", "user.clearHousehold", "user.delete"],
            ...["household.create", "household.join", "household.leave"],
        ],
        world: Object.fromEntries(
            [ALICE, BOB, CAROL].map((uid) => [`users/${uid}`, { pinned: [LIST] }]),
        ),
    },
    // The same for the archived lists, which a phone with an older app has too, from the user's other phone.
    {
        name: "of someone with archived lists",
        groups: [
            ...["user.saveName", "user.rename", "user.clearHousehold", "user.delete"],
            ...["user.pin", "user.unpin"],
            ...["household.create", "household.join", "household.leave"],
        ],
        world: Object.fromEntries(
            [ALICE, BOB, CAROL].map((uid) => [`users/${uid}`, { archived: [LIST] }]),
        ),
    },
    {
        name: "by a member, not the owner",
        groups: ["list.share", "list.share.history"],
        as: BOB,
        world: { [P.list]: { createdBy: BOB } },
    },
    {
        name: "by the owner",
        groups: ["invite.create.window", "invite.create.counted", "invite.revoke"],
        as: ALICE,
    },
    // No app leaves a users doc without a name, but the rules allow it.
    {
        name: "by someone without a saved name",
        groups: ["user.delete", "household.create", "household.join"],
        world: { [P.alice]: { name: undefined }, [`users/${CAROL}`]: { name: undefined } },
    },
    // Someone alone in a household may never have invited anyone; for its cleanup, only the missing keys matter.
    {
        name: "of a household that made no invite",
        groups: [
            ...["user.rename", "list.share", "household.delete", "household.cleanup.removed"],
            ...["household.cleanup.members", "household.selfHeal.markers", "list.share.history"],
        ],
        world: { [P.home]: UNINVITED },
    },
    // What another device, or this one before it lost the connection, already deleted.
    { name: "of a doc already gone", groups: ["list.delete.items"], world: { [P.item]: null } },
    {
        name: "of a doc already gone",
        groups: ["list.delete.history"],
        world: { [P.log]: null, [P.entry]: null },
    },
    {
        name: "of a doc already gone",
        groups: [
            ...["household.cleanup.removed", "household.cleanup.members"],
            ...["household.selfHeal.markers", "household.selfHeal.member"],
            "member.remove.markerDelete",
        ],
        world: { [P.marker]: null, [`households/${HOME}/members/${BOB}`]: null },
    },
    {
        name: "by an owner who did not create the household",
        groups: [
            ...["household.transfer", "household.delete"],
            ...["member.remove", "member.remove.markerDelete"],
        ],
        world: {
            [P.home]: { createdBy: BOB },
            [`households/${HOME}/members/${ALICE}`]: { viaInvite: CODE },
            [P.bob]: { viaInvite: undefined },
        },
    },
    // A second hand-over: the first one emptied createdBy (M2-347).
    {
        name: "of a household that no longer names its creator",
        groups: ["household.transfer"],
        world: { [P.home]: { createdBy: null } },
    },
    {
        name: "by an owner who did not create the household",
        groups: ["list.unshare"],
        world: { [P.home]: { createdBy: BOB }, [P.list]: { createdBy: BOB }, [P.bob]: null },
    },
    {
        name: "on a PLAIN list",
        groups: ["item.create", "item.create.had", "history.add", "history.restore"],
        world: { [P.list]: { kind: "PLAIN" } },
        values: each([...ADDS, "history.add.item", ...RESTORED], NO_YEARS),
    },
    {
        name: "on a PLAIN list",
        groups: ["item.edit", "history.edit", "history.remove"],
        world: { [P.list]: { kind: "PLAIN" }, [P.item]: NO_YEARS },
        values: { "item.edit": NO_YEARS, ...RENAMED, ...each(REMOVALS, NO_YEARS_BEFORE) },
    },
    {
        name: "with no years, on a COLLECTION list",
        groups: [...ADDS, "history.add", "history.restore"],
        values: each([...ADDS, "history.add.item", ...RESTORED], NO_YEARS),
    },
    {
        name: "with no years, on a COLLECTION list",
        groups: ["item.edit", "history.remove"],
        world: { [P.item]: NO_YEARS },
        values: { "item.edit": NO_YEARS, ...each(REMOVALS, NO_YEARS_BEFORE) },
    },
    { name: "with a release year alone", groups: ADDS, values: each(ADDS, NO_REISSUE) },
    { name: "with a re-release year alone", groups: ADDS, values: each(ADDS, NO_YEAR) },
    {
        name: "of the re-release year, cleared",
        groups: ["item.edit.clearYear"],
        world: { [P.item]: { reReleaseYear: 2001 } },
        values: { "item.edit.clearYear": { releaseYear: undefined } },
        adds: { "item.edit.clearYear": { reReleaseYear: FV.delete() } },
    },
    {
        name: "of the re-release year, cleared",
        groups: ["history.clearYear"],
        values: {
            "history.clearYear.item": NO_YEAR,
            "history.clearYear.entry": { "before/releaseYear": undefined },
        },
    },
    {
        name: "of the release year, cleared",
        groups: ["history.clearYear"],
        values: {
            "history.clearYear.item": NO_REISSUE,
            "history.clearYear.entry": { "before/reReleaseYear": undefined },
        },
    },
    // One person added the item and another edited it last, or the adder is already gone, so only one uid is nulled.
    {
        name: "of the adder alone",
        groups: NULLED,
        world: { [P.item]: { updatedBy: BOB } },
        values: each(NULLED, { updatedBy: undefined }),
    },
    {
        name: "of the last editor alone",
        groups: NULLED,
        world: { [P.item]: { createdBy: BOB } },
        values: each(NULLED, { createdBy: undefined }),
    },
    {
        name: "of the last editor, the adder gone",
        groups: NULLED,
        world: { [P.item]: { createdBy: null } },
        values: each(NULLED, { createdBy: undefined }),
    },
    {
        name: "of the name alone",
        groups: ["item.edit", "history.edit"],
        values: { "item.edit": NO_YEARS, ...RENAMED },
    },
    {
        name: "of a year alone",
        groups: ["item.edit", "item.edit.clearYear", "history.edit", "history.clearYear"],
        values: {
            ...each(["item.edit", "history.edit.item", "history.clearYear.item"], {
                ...{ name: undefined, reReleaseYear: undefined },
            }),
            "item.edit.clearYear": { name: undefined },
            ...each(["history.edit.entry", "history.clearYear.entry"], {
                ...{ "before/name": undefined, "before/reReleaseYear": undefined },
            }),
        },
        adds: each(["history.edit.entry", "history.clearYear.entry"], { name: "Milk" }),
    },
    {
        name: "with an item not had",
        groups: ["item.delete", "history.remove"],
        world: { [P.item]: { have: false }, [P.list]: { haveCount: 0 } },
        values: {
            ...each(["item.delete.list", "history.remove.list"], { haveCount: undefined }),
            ...each(REMOVALS, { "before/have": false }),
        },
    },
    {
        name: "with an item not had",
        groups: ["item.undo", "history.restore"],
        values: {
            ...each([...UNDOS, ...RESTORED], { have: false }),
            ...each(["item.undo.list", "history.restore.list"], { haveCount: undefined }),
        },
    },
    {
        name: "with the deleted item's years",
        groups: ["item.undo"],
        adds: each(UNDOS, { releaseYear: 2000, reReleaseYear: 2001 }),
    },
    { name: "with a name at the limit", groups: NAMED, values: withNames(50, 80, 200) },
    { name: "with a name of one code point", groups: NAMED, values: withNames(1, 1, 1) },
    {
        name: "as the last of its window",
        groups: ["invite.create.counted"],
        world: { [P.home]: { invitesInWindow: 19 } },
    },
    {
        name: "as the last item of a full list",
        groups: ["item.create", "item.create.had", "item.undo"],
        world: { [P.list]: { itemCount: 1999 } },
    },
    {
        name: "on a full list",
        groups: ["item.tick", "item.delete"],
        world: { [P.list]: { itemCount: 2000 } },
    },
    {
        name: "with a re-release year before the release year",
        groups: YEARED,
        values: each(YEARED, { releaseYear: 2001, reReleaseYear: 1999 }),
    },
    { name: "with the first year", groups: DATED, values: inYear(1900) },
    { name: "with the last year", groups: DATED, values: inYear(LAST_YEAR) },
    // A stop sharing leaves both keys of the history as the share before it set them (M3.md H10).
    {
        name: "again, after a stop sharing",
        groups: ["list.share.history"],
        world: { [P.list]: { historyPrivate: true } },
    },
    // Only the creator deletes what is older than the share, and ends the history of a list that was shared with one.
    {
        name: "by the creator, from before the share",
        groups: HISTORY_GONE,
        world: { [P.list]: { historyFrom: new Date(1), historyPrivate: true } },
    },
    // The usual delete by a member after a share (M3.md H11): what is not older than it.
    {
        name: "by a member, since the share",
        groups: ["list.delete.history"],
        as: BOB,
        world: {
            [P.list]: { historyFrom: new Date(1), historyPrivate: true },
            [P.log]: { since: new Date(1) },
            [P.entry]: { at: new Date(1) },
        },
    },
    // A log's document goes with its last entries, so every page before them is entries alone.
    {
        name: "of entries alone, before the last page",
        groups: ["list.delete.history"],
        leaves: ["list.delete.log"],
    },
    {
        name: "of a closed log",
        groups: ["list.delete.history"],
        world: { [P.log]: { uid: null, until: T0 } },
    },
    {
        name: "by the creator, once its history is gone",
        groups: ["list.delete"],
        world: {
            [P.list]: { historyFrom: new Date(1), historyPrivate: true, historyCleared: true },
        },
    },
    {
        name: "by a member, once its history is gone",
        groups: ["list.delete"],
        as: BOB,
        world: { [P.list]: { historyFrom: T0, historyCleared: true } },
    },
    // An installed app mostly pins onto pins already there, up to the limit.
    {
        name: "onto 499 pins, the last the limit allows",
        groups: ["user.pin"],
        world: { [P.alice]: { pinned: PINS_499 } },
    },
    // An installed app that knows no order writes to a list someone else put in My order (M2.md K15). Its delete of the
    // list leaves the order document behind; from compat-5 on, the delete takes it along.
    {
        name: "on a list in My order",
        groups: [
            ...["list.rename", "list.share", "list.stopSharing", "list.unshare"],
            ...["list.flagDeleting", "list.delete.items", "list.delete"],
            ...["item.create", "item.create.had", "item.undo", "item.edit", "item.edit.clearYear"],
            ...["item.tick", "item.delete", ...NULLED, "list.share.history", ...HISTORY_GONE],
            ...[...H_START, ...ENTRIES, CLOSE, CLOSE_FORMER],
        ],
        world: {
            [P.list]: { sort: "HAND" },
            [P.order]: { start: ITEM, startedAt: T0, placed: { [ITEM]: "V" } },
        },
    },
    {
        name: "of an empty list",
        groups: ["order.start"],
        world: NO_ITEM,
        values: { "order.start": { start: "" } },
    },
    {
        name: "of a full list",
        groups: ["order.start"],
        world: { [P.list]: { itemCount: 2000 } },
        values: { "order.start": { start: FULL.join("") } },
    },
    {
        name: "to today's order",
        groups: ["list.sort"],
        world: { [P.list]: { sort: "HAND" } },
        values: { "list.sort": { sort: "KIND" } },
    },
    // A move made offline lands after someone else chose today's order again.
    {
        name: "on a list back in today's order",
        groups: MOVES,
        world: { [P.list]: { sort: "KIND" } },
    },
    {
        name: "to places of 50 characters, the longest",
        groups: ["order.move"],
        values: { "order.move": { "placed.{itemId}": "z".repeat(50) } },
    },
    {
        name: "as the last of 4,000 places",
        groups: ["order.move"],
        world: { [P.order]: { placed: Object.fromEntries(PLACES_3999.map((id) => [id, "V"])) } },
    },
    {
        name: "onto 499 archived lists, the last the limit allows",
        groups: ["user.archive"],
        world: { [P.alice]: { archived: ARCHIVED_499 } },
    },
    // Both writes take the pin off (M2.md N13, LIST-06.4). Brought back, the list is pinned and archived: two phones can
    // leave both marks.
    {
        name: "of a pinned list",
        groups: ["user.archive", "user.unarchive"],
        world: { [P.alice]: { pinned: [LIST] } },
    },
];

// The writes, as "compat-N write.id", whose group has no scenario.
export const uncovered = (sets: ShapeSet[]): string[] =>
    sets.flatMap((s) =>
        s.writes
            .filter((w) => !Object.hasOwn(SCENARIOS, groupOf(w)))
            .map((w) => `${s.shapeSet} ${w.id}`),
    );

// The scenarios of a shape set: one per group, or, where a group holds alternatives for one document (the three
// item.undo shapes: the same method on the same path), one per alternative with the rest of the group.
export function groups(set: ShapeSet): { name: string; key: string; writes: Write[] }[] {
    const by = new Map<string, Write[]>();
    for (const w of set.writes) by.set(groupOf(w), [...(by.get(groupOf(w)) ?? []), w]);
    return [...by].flatMap(([key, writes]) => {
        const seen = new Map<string, Write[]>();
        for (const w of writes)
            seen.set(`${w.method} ${w.path}`, [...(seen.get(`${w.method} ${w.path}`) ?? []), w]);
        const variants = Math.max(...[...seen.values()].map((v) => v.length));
        return Array.from({ length: variants }, (_x, i) => {
            const picked = [...seen.values()].flatMap((v) => v[Math.min(i, v.length - 1)] ?? []);
            return { name: picked.map((w) => w.id).join(" + "), key, writes: picked };
        });
    });
}

// The ids of the writes the scenarios of a shape set send: every write, alternatives included.
export const sentWrites = (set: ShapeSet): string[] =>
    groups(set).flatMap((g) => g.writes.map((w) => w.id));

// ---- the values of a write ----
// What the app sends, not the oldest value: an invite expires in under 7 days, and an edit changes the year.
const EXPIRES = new Date(Date.now() + 7 * 86_400_000 - 3_600_000);
export const OVERRIDES: Record<string, Fields> = {
    "invite.create": { expiresAt: EXPIRES },
    "invite.createCounted": { expiresAt: EXPIRES },
    "item.edit": { releaseYear: 1999 },
    "household.create.member": { role: "owner" },
    "household.transfer.household": { ownerUid: BOB },
    "household.transfer.oldOwner": { role: "member" },
    "household.transfer.newOwner": { role: "owner" },
    "household.delete": { deleted: true, name: "" },
    "list.create": { itemCount: 0, haveCount: 0 },
    "list.flagDeleting": { deleting: true },
    "list.share.history": { historyPrivate: true },
    "list.clearHistory": { historyCleared: true },
    "order.start": { start: ITEM },
    "order.start.list": { sort: "HAND" },
    "list.sort": { sort: "HAND" },
    "order.move": { "placed.{itemId}": "G001V" },
    "order.move.several": { "placed.{itemId}": "Fz", "placed.{otherItemId}": "0001" },
    "order.move.takeOut": { "placed.{itemId}": "G001V" },
    "item.create": { reReleaseYear: 2001 },
    "item.create.had": { have: true },
    "item.undo": { have: true },
    "item.undo.stamped": { have: true },
    "item.undo.noAdder": { have: true },
    "item.undo.list": { haveCount: FV.increment(1) },
    "item.tick": { have: true },
    "item.delete.list": { itemCount: FV.increment(-1), haveCount: FV.increment(-1) },
    "history.restore.item": { have: true },
    "history.restore.item.mine": { have: true },
    "history.edit.item": { releaseYear: 1999, reReleaseYear: 2002 },
    "history.tick.item": { have: true },
    "history.tick.entry": { name: "Milk" },
    "history.remove.list": { itemCount: FV.increment(-1), haveCount: FV.increment(-1) },
    "history.remove.entry": { "before/have": true },
    "history.remove.entry.mine": { "before/have": true, mine: true },
    "history.undo.item": { name: "Oat" },
    "history.redo.item": { name: "Oat" },
};
const YEARS: Fields = { releaseYear: 2000, reReleaseYear: 2001 };

// The fixture type name of an override value; the only FieldValue overrides are increments.
function typeOf(v: unknown): string {
    if (v === null) return "null";
    if (v instanceof Date) return "timestamp";
    if (v instanceof FV)
        return [1, -1].some((n) => FV.increment(n).isEqual(v)) ? "increment" : "FieldValue";
    return typeof v === "boolean" ? "bool" : typeof v === "number" ? "int" : typeof v;
}

function valueOf(
    w: Write,
    field: string,
    type: string,
    ids: Record<string, string>,
    form?: Form,
): unknown {
    const override = { ...OVERRIDES[w.id], ...form?.values?.[w.id] };
    if (field in override) {
        const value = override[field];
        // Refused, not skipped: a fixture that retypes the field must not be sent the old type.
        if (typeOf(value) !== type)
            throw new Error(
                `${w.id}.${field}: the fixture says ${type}, the override is ${typeOf(value)}`,
            );
        return value;
    }
    const uid = ids.uid;
    const name = field.split("/").at(-1) ?? field;
    switch (type) {
        case "null":
            return null;
        case "emptyMap":
            return {};
        case "bool":
            return false;
        case "serverTimestamp":
            return FV.serverTimestamp();
        case "arrayUnion":
            return FV.arrayUnion(ids.listId);
        case "arrayRemove":
            return FV.arrayRemove(ids.listId);
        case "timestamp":
            return T0;
        case "increment":
            return FV.increment(1);
        case "delete":
            return FV.delete();
        case "int":
            return name in YEARS ? YEARS[name] : 1;
        case "string":
            break;
        default:
            throw new Error(`${w.id}.${field}: unknown field type ${type}`);
    }
    const named: Record<string, string | undefined> = {
        "before/name": "Milk",
        uid,
        item: ITEM,
        undoes: ENTRY,
        redoes: ENTRY,
        step: "other",
        createdBy: uid,
        updatedBy: uid,
        ownerUid: uid,
        householdId: ids.householdId,
        householdName: "Home",
        role: "member",
        viaInvite: CODE,
        sharedWith: HOME,
        kind: "COLLECTION",
        countedItem: ITEM,
        countedInvite: crypto.createHash("sha256").update(CODE).digest("hex").toUpperCase(),
    };
    return field in named ? named[field] : "Home";
}

// What each write of one batch sends. In the map `after` of an entry that is what the item's write of the batch sends,
// as the rules compare the two (M3.md H7): so a form gives the item's value alone, and an item without a field has an
// `after` without it. The rules let an `after` pass that lacks a field of the item, so a form may not add one there.
// An entry of the list's name (H12) has no item: M3-19.1 adds it.
export function dataOf(writes: Write[], caller: string | null, form?: Form): Fields[] {
    const item = writes.find((w) => w.path.endsWith("/items/{itemId}"));
    const mirrored = writes.some((w) => Object.keys(w.fields).some((f) => /^after(\/|$)/.test(f)));
    const valueIn = (w: Write, f: string, type: string): unknown => {
        const values = form?.values?.[w.id] ?? {};
        if (f in values && values[f] === undefined) return undefined;
        return valueOf(w, f, type, idsOf(w, caller), form);
    };
    return writes.map((w) => {
        const data: Fields = { ...form?.adds?.[w.id] };
        for (const f of Object.keys(data))
            if ((mirrored && w === item) || /\/|^(before|after)$/.test(f))
                throw new Error(
                    `${w.id}.${f}: a form cannot add it beside or in the map of an entry`,
                );
        const set = { ...OVERRIDES[w.id], ...form?.values?.[w.id] };
        for (const [f, type] of Object.entries(w.fields)) {
            const [map = "", inner, deeper] = f.split("/");
            if (deeper !== undefined) throw new Error(`${w.id}.${f}: a map in a map has no form`);
            const held = map === "after" && inner !== undefined;
            if (held && (item?.fields[inner] !== type || f in set))
                throw new Error(`${w.id}.${f}: not what the item's write in its batch sends`);
            const value = held && item ? valueIn(item, inner, type) : valueIn(w, f, type);
            if (inner !== undefined)
                data[map] = {
                    ...(isRecord(data[map]) ? data[map] : {}),
                    ...(value === undefined ? {} : { [inner]: value }),
                };
            else if (value !== undefined) data[resolve(f, idsOf(w, caller))] = value;
        }
        return data;
    });
}

function idsOf(w: Write, caller: string | null): Record<string, string> {
    const uid = caller ?? UIDS[w.actor];
    const fresh = w.id.startsWith("household.create");
    return {
        uid,
        targetUid: BOB,
        code: CODE,
        itemId: ITEM,
        otherItemId: OTHER_ITEM,
        logId: LOG,
        entryId: w.method === "set" ? NEW_ENTRY : ENTRY, // beside the one an Undo or Redo names
        householdId: fresh ? NEW_HOME : HOME,
        listId: w.id === "list.create" ? NEW_LIST : LIST,
    };
}

const resolve = (template: string, ids: Record<string, string>): string =>
    template.replace(/\{(\w+)\}/g, (_m, name: string) => {
        const id = ids[name];
        if (id === undefined) throw new Error(`no id for {${name}} in ${template}`);
        return id;
    });

// Failures, one line each: the fixture, the writes and what was expected. `only`: group names to run (tests); `list`:
// fields the list has beside its own in every row's world, as a newer version leaves them (M3-10.1).
export async function runCompat(
    rules: string,
    sets: ShapeSet[],
    opts: { only?: string[]; list?: Fields } = {},
): Promise<string[]> {
    const env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules } });
    const failures: string[] = [];
    // One client for each caller and one with rules off for the whole run, since a new client costs a new
    // connection to the emulator: one per row was most of the run's time (M2-392, #1773).
    const clients = new Map<string, h.Db>();
    const clientOf = (uid: string, verified: boolean): h.Db => {
        const key = `${uid} ${String(verified)}`;
        const db = clients.get(key) ?? connectAs(env, uid, verified);
        clients.set(key, db);
        return db;
    };
    const send = async (adminDb: h.Db): Promise<void> => {
        for (const set of sets) {
            for (const g of groups(set)) {
                if (opts.only !== undefined && !opts.only.includes(g.key)) continue;
                const actor = g.writes[0]?.actor;
                if (actor === undefined) continue;
                if (g.writes.some((w) => w.actor !== actor))
                    throw new Error(`${g.key}: one batch, several actors`);
                const usersOnly = g.writes.every((w) => w.path.startsWith("users/"));
                // [label, caller, verified, allowed, the caller's own uid in paths and fields]. The non-member
                // row on its own uid is what catches a dropped membership check; a stranger may do these
                // for itself (its users doc, a new household or list, a join with the code, a delete of no member doc
                // under a tombstone). Then a row per other form of the group (FORMS), on the caller's own uid.
                const callers: [string, string, boolean, boolean, boolean, Form?][] = [
                    ["as its actor", UIDS[actor], true, true, false],
                    ["as a non-member on the actor's documents", ZED, true, false, false],
                    ["as a non-member on its own uid", ZED, true, false, true],
                    ["as an unverified token", UIDS[actor], false, false, false],
                ];
                for (const f of FORMS) {
                    if (!f.groups.includes(g.key)) continue;
                    const changed = Object.keys({ ...f.values, ...f.adds });
                    if (changed.length > 0 && !g.writes.some((w) => changed.includes(w.id)))
                        continue;
                    callers.push([f.name, f.as ?? UIDS[actor], f.verified ?? true, true, true, f]);
                }
                for (const [label, uid, verified, allowed, own, form] of callers) {
                    if (!allowed && !verified && usersOnly) continue;
                    if (!allowed && own && (usersOnly || SELF_SERVICE.has(g.key))) continue;
                    await env.clearFirestore();
                    const world: Record<string, Fields | null> = { ...BASE, ...SCENARIOS[g.key] };
                    for (const [p, over] of Object.entries(form?.world ?? {}))
                        world[p] =
                            over &&
                            Object.fromEntries(
                                Object.entries({ ...world[p], ...over }).filter(
                                    ([, v]) => v !== undefined,
                                ),
                            );
                    if (world[P.list]) world[P.list] = { ...world[P.list], ...opts.list };
                    const seed = adminDb.batch();
                    for (const [p, data] of Object.entries(world))
                        if (data !== null) seed.set(adminDb.doc(p), data);
                    await seed.commit();
                    const db = clientOf(uid, verified);
                    // A deny row also sends each write of a batch alone, so one write's own rule cannot hide behind
                    // the others (a users/ write is the caller's own on those rows, and allowed).
                    const sent = g.writes.filter((w) => !form?.leaves?.includes(w.id));
                    const sends: [string, Write[]][] = [[g.name, sent]];
                    if (!allowed && g.writes.length > 1)
                        for (const w of g.writes)
                            if (w.path.startsWith("users/") ? !(own || !verified) : true)
                                sends.push([`${g.name} [alone: ${w.id}]`, [w]]);
                    const all = dataOf(g.writes, own ? uid : null, form);
                    for (const [name, writes] of sends) {
                        const batch = db.batch();
                        for (const w of writes) {
                            const ref = db.doc(resolve(w.path, idsOf(w, own ? uid : null)));
                            const data = all[g.writes.indexOf(w)] ?? {};
                            if (w.method === "delete") batch.delete(ref);
                            else if (w.method === "update") batch.update(ref, data);
                            else
                                batch.set(
                                    ref,
                                    data,
                                    w.method === "set-merge" ? { merge: true } : {},
                                );
                        }
                        try {
                            await (allowed
                                ? assertSucceeds(batch.commit())
                                : assertFails(batch.commit()));
                        } catch (e) {
                            const want = allowed ? "allowed" : "denied";
                            // On one line, with the reason: a denial's rules lines are on its second.
                            const why = String(e).replaceAll("\n", " ");
                            failures.push(
                                `${set.shapeSet} ${name} ${label}: expected ${want}: ${why}`,
                            );
                        }
                    }
                }
            }
        }
    };
    try {
        await env.withSecurityRulesDisabled((admin) => send(admin.firestore()));
    } finally {
        await env.cleanup();
    }
    return failures;
}

function connectAs(
    env: Awaited<ReturnType<typeof initializeTestEnvironment>>,
    uid: string,
    verified: boolean,
) {
    return env
        .authenticatedContext(uid, {
            email: `${uid}@example.com`,
            email_verified: verified,
            firebase: { sign_in_provider: "password" },
        })
        .firestore();
}
