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

// M2-77 (docs/TESTING.md section 10): the write shapes of each shipped shape set (compat-N.json, from M2-76) run
// against the rules, from the supported floor (floor.json) up. A group is the writes of one batch (a write
// with no batch is its own group). Each group is seeded with rules off from the world below plus its patch
// in SCENARIOS, then sent as one batch as its actor (allowed), as a stranger and as the actor's unverified token
// (both denied). A group whose writes are all on users/{uid} skips the unverified case: that doc is open to an
// unverified caller by design (AUTH-06, HH-03).
export interface Write {
    id: string;
    method: "set" | "set-merge" | "update" | "delete";
    path: string;
    actor: "self" | "creator" | "member" | "invitee" | "owner";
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

function toWrite(v: unknown): Write {
    if (!isRecord(v) || !isRecord(v.fields)) throw new Error("compat: a write is not an object");
    const method = METHODS.find((m) => m === text(v, "method"));
    const actor = ACTORS.find((x) => x === text(v, "actor"));
    if (method === undefined || actor === undefined)
        throw new Error(`compat: ${text(v, "id")}: unknown method or actor`);
    const fields = Object.fromEntries(
        Object.entries(v.fields).map(([k, t]) => {
            if (typeof t !== "string")
                throw new Error(`compat: ${text(v, "id")}.${k} is not a type name`);
            return [k, t];
        }),
    );
    return {
        id: text(v, "id"),
        method,
        path: text(v, "path"),
        actor,
        fields,
        batch: v.batch === null ? null : text(v, "batch"),
    };
}

export function loadShapeSets(dir: string): ShapeSet[] {
    return fs
        .readdirSync(dir)
        .filter((f) => /^compat-\d+\.json$/.test(f))
        .map((f): ShapeSet => {
            const v: unknown = JSON.parse(fs.readFileSync(path.join(dir, f), "utf8"));
            if (!isRecord(v) || !Array.isArray(v.writes)) throw new Error(`${f}: no writes`);
            return { shapeSet: text(v, "shapeSet"), writes: v.writes.map(toWrite) };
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

// The shape sets from the floor up; a floor that names no shape set throws, so it cannot silently run nothing.
export function setsFrom(all: ShapeSet[], floor: string): ShapeSet[] {
    if (!all.some((s) => s.shapeSet === floor)) {
        throw new Error(
            `the floor names ${floor}, which is not a shape set (${all.map((s) => s.shapeSet).join(", ")})`,
        );
    }
    return all.filter((s) => rank(s.shapeSet) >= rank(floor));
}

// Lowering: a lower shape set, or a version code that falls or goes away where main has one.
export function lowered(main: Floor, now: Floor): boolean {
    return (
        rank(now.shapeSet) < rank(main.shapeSet) ||
        (main.versionCode !== null &&
            (now.versionCode === null || now.versionCode < main.versionCode))
    );
}

// ---- the world ----
const [ALICE, BOB, CAROL, ZED] = ["alice", "bob", "carol", "zed"]; // owner and creator, member, invitee, stranger
const UIDS = { self: ALICE, creator: ALICE, owner: ALICE, member: BOB, invitee: CAROL };
const HOME = "household00000000001";
const NEW_HOME = "household00000000002";
const LIST = "list0000000000000001";
const NEW_LIST = "list0000000000000002";
const ITEM = "i1";
const CODE = `${HOME}_${"s".repeat(22)}`;
const T0 = new Date(0);
const FUTURE = new Date(Date.now() + 3 * 86_400_000);
const FV = firebase.firestore.FieldValue;
type Fields = Record<string, unknown>;

const household = (extra: Fields = {}): Fields => ({
    ...{ name: "Home", createdBy: ALICE, createdAt: T0, ownerUid: ALICE, deleted: false },
    ...extra,
});
const TOMB = household({ name: "", createdBy: null, deleted: true });
const member = (role: string): Fields => ({ role, displayName: "Old", joinedAt: T0 });
const BASE: Record<string, Fields> = {
    [`households/${HOME}`]: household(),
    [`households/${HOME}/members/${ALICE}`]: member("owner"),
    [`households/${HOME}/members/${BOB}`]: member("member"),
    [`users/${ALICE}`]: { householdId: HOME, name: "Old" },
    [`users/${BOB}`]: { householdId: HOME },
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
        ...{
            name: "Milk",
            have: true,
            createdBy: ALICE,
            createdAt: T0,
            updatedAt: T0,
            updatedBy: ALICE,
        },
        releaseYear: 2000,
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
    alice: `users/${ALICE}`,
};
const listPatch = (extra: Fields): Fields => ({ ...BASE[P.list], ...extra });
const NO_ITEM = { [P.item]: null, [P.list]: listPatch({ itemCount: 0, haveCount: 0 }) };

// A patch is a document to add or replace (null removes it); its key is the group: the batch, or the write id.
export const SCENARIOS: Record<string, Record<string, Fields | null>> = {
    "user.saveName": {},
    "user.create": { [P.alice]: null },
    "user.rename": {},
    "user.clearHousehold": { [`households/${HOME}/members/${ALICE}`]: null },
    "user.delete": { [P.alice]: { householdId: null } },
    "household.create": { [P.alice]: { householdId: null } },
    "invite.create.window": {},
    "invite.create.counted": {
        [P.home]: household({
            inviteWindow: new Date(),
            invitesInWindow: 1,
            countedInvite: "0".repeat(64),
        }),
    },
    "invite.revoke": { [P.inv]: invite(BOB) },
    "household.join": { [P.inv]: invite(ALICE), [`users/${CAROL}`]: { householdId: null } },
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
    "list.stopSharing": {},
    "list.unshare": {},
    "list.flagDeleting": {},
    "list.delete.items": { [P.list]: listPatch({ deleting: true }) },
    "list.delete": { [P.list]: listPatch({ deleting: true }) },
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
};
const SELF_SERVICE = new Set(["household.create", "list.create", "household.selfHeal.member"]);
const groupOf = (w: Write): string => w.batch ?? w.id;

export const uncovered = (sets: ShapeSet[]): string[] =>
    sets.flatMap((s) =>
        s.writes
            .filter((w) => !(groupOf(w) in SCENARIOS) || !(w.actor in UIDS))
            .map((w) => `${s.shapeSet} ${w.id}`),
    );

// ---- the values of a write ----
const OVERRIDES: Record<string, Fields> = {
    "household.create.member": { role: "owner" },
    "household.transfer.household": { ownerUid: BOB },
    "household.transfer.oldOwner": { role: "member" },
    "household.transfer.newOwner": { role: "owner" },
    "household.delete": { deleted: true, name: "" },
    "list.create": { itemCount: 0, haveCount: 0 },
    "list.flagDeleting": { deleting: true },
    "item.create": { reReleaseYear: 2001 },
    "item.create.had": { have: true },
    "item.undo": { have: true },
    "item.undo.stamped": { have: true },
    "item.undo.noAdder": { have: true },
    "item.undo.list": { haveCount: FV.increment(1) },
    "item.tick": { have: true },
    "item.delete.list": { itemCount: FV.increment(-1), haveCount: FV.increment(-1) },
};
const YEARS: Fields = { releaseYear: 2000, reReleaseYear: 2001 };

function valueOf(w: Write, field: string, type: string, ids: Record<string, string>): unknown {
    const override = OVERRIDES[w.id];
    if (override !== undefined && field in override) return override[field];
    const uid = ids.uid;
    switch (type) {
        case "null":
            return null;
        case "bool":
            return false;
        case "serverTimestamp":
            return FV.serverTimestamp();
        case "timestamp":
            return T0;
        case "increment":
            return FV.increment(1);
        case "delete":
            return FV.delete();
        case "int":
            return field in YEARS ? YEARS[field] : 1;
        case "string":
            break;
        default:
            throw new Error(`${w.id}.${field}: unknown field type ${type}`);
    }
    const named: Record<string, string | undefined> = {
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

function idsOf(w: Write, caller: string | null): Record<string, string> {
    const uid = caller ?? UIDS[w.actor];
    const fresh = w.id.startsWith("household.create");
    return {
        uid,
        targetUid: BOB,
        code: CODE,
        itemId: ITEM,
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

// The scenarios of a shape set: one per group, or, where a group holds alternatives for one document (the three
// item.undo shapes), one per alternative with the rest of the group.
function groups(set: ShapeSet): { name: string; key: string; writes: Write[] }[] {
    const by = new Map<string, Write[]>();
    for (const w of set.writes) by.set(groupOf(w), [...(by.get(groupOf(w)) ?? []), w]);
    return [...by].flatMap(([key, writes]) => {
        const seen = new Map<string, Write[]>();
        for (const w of writes)
            seen.set(`${w.method} ${w.path}`, [...(seen.get(`${w.method} ${w.path}`) ?? []), w]);
        const variants = Math.max(...[...seen.values()].map((v) => v.length));
        return Array.from({ length: variants }, (_x, i) => {
            const picked = [...seen.values()].flatMap((v) => v[Math.min(i, v.length - 1)] ?? []);
            return {
                name:
                    variants > 1
                        ? picked.map((w) => w.id).join(" + ")
                        : writes.map((w) => w.id).join(" + "),
                key,
                writes: picked,
            };
        });
    });
}

// The ids of the writes the scenarios of a shape set send: every write, alternatives included.
export const sentWrites = (set: ShapeSet): string[] =>
    groups(set).flatMap((g) => g.writes.map((w) => w.id));

// Failures, one line each: the fixture, the writes and what was expected. `only`: group names to run (tests).
export async function runCompat(
    rules: string,
    sets: ShapeSet[],
    opts: { only?: string[] } = {},
): Promise<string[]> {
    const env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules } });
    const failures: string[] = [];
    try {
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
                // for itself (its users doc, a new household or list, a delete of no member doc under a tombstone).
                const callers: [string, string, boolean, boolean, boolean][] = [
                    ["as its actor", UIDS[actor], true, true, false],
                    ["as a non-member on the actor's documents", ZED, true, false, false],
                    ["as a non-member on its own uid", ZED, true, false, true],
                    ["as an unverified token", UIDS[actor], false, false, false],
                ];
                for (const [label, uid, verified, allowed, own] of callers) {
                    if (!verified && usersOnly) continue;
                    if (own && (usersOnly || SELF_SERVICE.has(g.key))) continue;
                    await env.clearFirestore();
                    const world = {
                        ...BASE,
                        ...Object.fromEntries(Object.entries(SCENARIOS[g.key] ?? {})),
                    };
                    await env.withSecurityRulesDisabled(async (admin) => {
                        const db = admin.firestore();
                        for (const [p, data] of Object.entries(world))
                            if (data !== null) await db.doc(p).set(data);
                    });
                    const db = connectAs(env, uid, verified);
                    const batch = db.batch();
                    for (const w of g.writes) {
                        const ids = idsOf(w, own ? uid : null);
                        const ref = db.doc(resolve(w.path, ids));
                        const data = Object.fromEntries(
                            Object.entries(w.fields).map(([f, t]) => [f, valueOf(w, f, t, ids)]),
                        );
                        if (w.method === "delete") batch.delete(ref);
                        else if (w.method === "update") batch.update(ref, data);
                        else batch.set(ref, data, w.method === "set-merge" ? { merge: true } : {});
                    }
                    try {
                        await (allowed
                            ? assertSucceeds(batch.commit())
                            : assertFails(batch.commit()));
                    } catch (e) {
                        const want = allowed ? "allowed" : "denied";
                        failures.push(
                            `${set.shapeSet} ${g.name} ${label}: expected ${want}: ${String(e).split("\n")[0] ?? ""}`,
                        );
                    }
                }
            }
        }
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
