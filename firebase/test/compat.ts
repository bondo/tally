import { execFileSync } from "node:child_process";
import * as fs from "node:fs";
import * as path from "node:path";
// M2-77 (docs/TESTING.md section 10): the checked-in write-shape sets (compat-N.json, from M2-76) and the supported
// floor (floor.json): which set is the oldest the rules must still accept, and the version code that first shipped it.
// M2-77.2: the write parser, the seeded world and a scenario for every write; the runner that sends each write
// to the rules is M2-77.3.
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
const [ALICE, BOB, CAROL] = ["alice", "bob", "carol"]; // owner and creator, member, invitee
const HOME = "household00000000001";
const LIST = "list0000000000000001";
const ITEM = "i1";
const CODE = `${HOME}_${"s".repeat(22)}`;
const T0 = new Date(0);
const FUTURE = new Date(Date.now() + 3 * 86_400_000);
type Fields = Record<string, unknown>;

const household = (extra: Fields = {}): Fields => ({
    ...{ name: "Home", createdBy: ALICE, createdAt: T0, ownerUid: ALICE, deleted: false },
    ...extra,
});
const TOMB = household({ name: "", createdBy: null, deleted: true });
const member = (role: string): Fields => ({ role, displayName: "Old", joinedAt: T0 });
// Every scenario starts from this world: a household of alice (owner) and bob, a list shared with it, one item.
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
const groupOf = (w: Write): string => w.batch ?? w.id;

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
