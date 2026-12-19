import * as fs from "node:fs";
import * as path from "node:path";
// M2-77 (docs/TESTING.md section 10): the checked-in write-shape sets (compat-N.json, from M2-76) and the supported
// floor (floor.json): which set is the oldest the rules must still accept, and the version code that first shipped it.
// The runner that sends each write to the rules is the next row (M2-77.2).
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
