import * as fc from "fast-check";
import { details, reported } from "./check";

// M2-127.7: what fast-check 4 gave as includeErrorInReport and fc.check (check.ts), on the real library, no emulator.
const failsFrom = (first: number): fc.Property<[number]> => {
    let sent = 0;
    return fc.property(fc.integer(), () => {
        if (++sent >= first) throw new Error("the emulator says allowed, the model denied");
    });
};
const passes = (): fc.Property<[number]> => fc.property(fc.integer(), () => true);
const PARAMS = { seed: 1, numRuns: 5, endOnFailure: true };

// trace: M2-127.7
test("a failed run's message holds the predicate's error beside the seed and path", async () => {
    await expect(fc.assert(failsFrom(3), reported(PARAMS))).rejects.toThrow(
        /seed: 1, path: "2".*the emulator says allowed, the model denied/s,
    );
});

// trace: M2-127.7
test("the caller's own plugins still run, with either call", async () => {
    let runs = 0;
    const count: fc.Plugin<[number]> = () => ({
        onAllRunsComplete: () => {
            runs++;
        },
    });
    await fc.assert(passes(), reported({ ...PARAMS, plugins: [count] }));
    await details(passes(), { ...PARAMS, plugins: [count] });
    expect(runs).toBe(2);
});

// trace: M2-127.7
test("a passing run reports nothing", async () => {
    await expect(fc.assert(passes(), reported(PARAMS))).resolves.toBeUndefined();
});

// trace: M2-127.7
test("the details of a failed run: the failing case's number and its error", async () => {
    const run = await details(failsFrom(3), PARAMS);
    expect(run).toMatchObject({ failed: true, numRuns: 3, counterexamplePath: "2" });
    expect(run.errorInstance).toEqual(new Error("the emulator says allowed, the model denied"));
});

// trace: M2-127.7
test("the details of a passing run: every case run, no failure", async () => {
    const run = await details(passes(), PARAMS);
    expect(run).toMatchObject({ failed: false, numRuns: 5, errorInstance: null });
});
