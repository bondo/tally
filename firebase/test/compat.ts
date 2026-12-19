import * as fs from "node:fs";
import * as path from "node:path";
// M2-77 (docs/TESTING.md section 10): the checked-in write-shape sets (compat-N.json, from M2-76) and the supported
// floor (floor.json): which set is the oldest the rules must still accept, and the version code that first shipped it.
// The runner that sends each write to the rules is the next row (M2-77.2).
// A write's fields are read by the runner (M2-77.2), which also checks them; here a shape set is its name and its writes.
export interface ShapeSet {
    shapeSet: string;
    writes: unknown[];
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
export function loadShapeSets(dir: string): ShapeSet[] {
    return fs
        .readdirSync(dir)
        .filter((f) => /^compat-\d+\.json$/.test(f))
        .map((f): ShapeSet => {
            const v: unknown = JSON.parse(fs.readFileSync(path.join(dir, f), "utf8"));
            if (!isRecord(v) || !Array.isArray(v.writes) || v.writes.length === 0)
                throw new Error(`${f}: no writes`);
            const name = text(v, "shapeSet");
            rank(name);
            if (`${name}.json` !== f) throw new Error(`${f}: names the shape set ${name}`);
            return { shapeSet: name, writes: v.writes };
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
