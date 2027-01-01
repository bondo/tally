import * as fc from "fast-check";
import { MUTANTS, TIMEOUT } from "./fuzz-mutants";
import * as h from "./harness";
import * as m from "./model";
import {
    drift,
    type Judge,
    LIST,
    play,
    recount,
    RECOUNT_RUNS,
    runs,
    START,
    type Step,
} from "./recount";

// M2-17 (#207, PLAN 3.1 Items): runs of the app's item batches on one shared list, each from a
// phone's view a few steps behind (recount.ts). The model and the rules agree on every batch, and
// after each run the counts equal a recount. Replay a failure with RECOUNT_SEED and RECOUNT_PATH.
jest.setTimeout(TIMEOUT);

const LISTED: m.Doc = { ...(START.get(LIST) ?? {}), itemCount: 2, haveCount: 1 };
const items = (...have: boolean[]): m.Doc[] => have.map((x) => ({ name: "Milk", have: x }));

test("a list whose counts equal a recount has no drift", () => {
    expect(drift(LISTED, items(true, false))).toBeNull();
    expect(drift(START.get(LIST), [])).toBeNull();
});

test.each<[string, m.Doc, m.Doc[]]>([
    ["an item more", LISTED, items(true, false, false)],
    ["an item fewer", LISTED, items(true)],
    ["a tick more", LISTED, items(true, true)],
    ["a tick fewer", LISTED, items(false, false)],
    ["a count not a number", { ...LISTED, haveCount: m.NOW }, items(true, false)],
])("a list with %s than its counts drifts", (_what, list, stored) => {
    expect(drift(list, stored)).toMatch(/itemCount|haveCount/);
});

test("no list drifts as a missing list", () => {
    expect(drift(undefined, [])).toMatch(/no list/);
});

// The model alone, many runs: what it allows keeps the counts equal to a recount.
test("the model keeps the counts equal to a recount on every run", async () => {
    const decide: Judge = (now, caller, b) => Promise.resolve(m.decide(now, caller, b.request));
    await fc.assert(
        fc.property(runs, async (steps) => {
            const world = await play(steps, decide);
            const stored = [...world].filter(([p]) => p.startsWith(`${LIST}/items/`));
            expect(
                drift(
                    world.get(LIST),
                    stored.map(([, d]) => d),
                ),
            ).toBeNull();
        }),
        { seed: 1, numRuns: 2000 },
    );
});

// Not vacuous: in a sample of the runs each step kind is allowed and denied. Bob created the list,
// so his counted steps are denied only from a stale view (#207, the item or list changed since the
// view): each is denied so, and none from a current one.
// S2-01, R1-02's run (all from current views): carol adds i1, bob deletes it and Undoes it. While
// carol is a member of the list's household the Undo keeps her as the adder; once bob has stopped
// sharing the list the view no longer admits her, so it writes null (PLAN 3.2, L5) and is allowed.
test.each<[string, boolean, string | null]>([
    ["shared, carol kept", false, "carol"],
    ["no longer shared, carol nulled", true, null],
])("bob's Undo of carol's item, %s", async (_what, unshare, adder) => {
    const step = (op: Step["op"], by: string): Step => ({
        op,
        iid: h.itemId("i1"),
        by,
        have: false,
        behind: 0,
    });
    const steps = [step("add", "carol"), ...(unshare ? [step("share", "bob")] : [])];
    const undos: h.Outcome[] = [];
    const world = await play(
        [...steps, step("delete", "bob"), step("undo", "bob")],
        (now, c, b, op) => {
            const got = m.decide(now, c, b.request);
            if (op === "undo") undos.push(got);
            return Promise.resolve(got);
        },
    );
    expect(undos).toEqual(["allowed"]);
    expect(world.get(`${LIST}/items/${h.itemId("i1")}`)?.createdBy).toBe(adder);
});

test("in a sample of the runs every step kind is allowed and denied, bob's only when stale", async () => {
    const met = new Set<string>();
    for (const steps of await fc.sample(runs, { seed: 1, numRuns: 300 })) {
        await play(steps, (now, caller, b, op, stale) => {
            const got = m.decide(now, caller, b.request);
            met.add(`${op} ${got}`);
            met.add(`${op} ${caller.uid} ${got}${stale ? " stale" : ""}`);
            return Promise.resolve(got);
        });
    }
    const ops = ["add", "tick", "delete", "undo", "edit", "anonymise", "share"];
    const counted = ["add", "tick", "delete", "undo"];
    const stale = counted.map((op) => `${op} bob denied stale`);
    const want = [...ops.flatMap((op) => [`${op} allowed`, `${op} denied`]), ...stale];
    expect(want.filter((w) => !met.has(w))).toEqual([]);
    expect(counted.map((op) => `${op} bob denied`).filter((w) => met.has(w))).toEqual([]);
});

test("the emulator and the model agree on every batch, and the counts equal a recount", async () => {
    const { RECOUNT_SEED: seed, RECOUNT_PATH: path } = process.env;
    const replay = seed ? { seed: Number(seed), path } : {};
    await recount(h.RULES, { numRuns: RECOUNT_RUNS, ...replay });
});

// The negative cases, on rules that let a stale phone's batch count again: with the model's check
// on, the run finds the model's denial; with it off, the counts drift from a recount.
const STALE = MUTANTS.filter(([what]) =>
    [
        "Counter write: a second tick counts again (#207)",
        "Counter write: a create's count of a stored item",
    ].includes(what),
);
test.each(STALE)("the recount finds the mutant: %s", async (_what, from, to) => {
    expect(STALE).toHaveLength(2);
    expect(h.RULES.split(from)).toHaveLength(2);
    const params = { seed: 1, numRuns: RECOUNT_RUNS, endOnFailure: true };
    const mutant = h.RULES.replace(from, to);
    await expect(recount(mutant, params)).rejects.toThrow(
        "the emulator says allowed, the model denied",
    );
    await expect(recount(mutant, params, false)).rejects.toThrow(
        "the counts differ from a recount",
    );
});
