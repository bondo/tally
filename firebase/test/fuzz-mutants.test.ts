import * as fc from "fast-check";
import { MUTANTS, SHARDS, shard } from "./fuzz-mutants";

// M1-213.2: the three mutant files run the shared list in thirds (no emulator): each mutant once.
test("any list split into any number of shards has each item in exactly one, shards within one in size", async () => {
    await fc.assert(
        fc.property(
            fc.array(fc.integer(), { maxLength: 200 }),
            fc.integer({ min: 1, max: 8 }),
            (list, n) => {
                const parts = Array.from({ length: n }, (_v, i) => shard(list, i, n));
                expect(parts.flat().sort((a, b) => a - b)).toEqual([...list].sort((a, b) => a - b));
                const sizes = parts.map((p) => p.length);
                expect(Math.max(...sizes) - Math.min(...sizes)).toBeLessThanOrEqual(1);
            },
        ),
    );
});

test("the shards of the mutants are the whole list, each mutant once, none of the shards empty", () => {
    const parts = Array.from({ length: SHARDS }, (_v, i) => shard(MUTANTS, i, SHARDS));
    expect(
        parts
            .flat()
            .map(([what]) => what)
            .sort(),
    ).toEqual(MUTANTS.map(([what]) => what).sort());
    expect(new Set(MUTANTS.map(([what]) => what)).size).toBe(MUTANTS.length);
    for (const p of parts) expect(p.length).toBeGreaterThan(0);
});
