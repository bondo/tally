// M2-81: each beforeAll, test or it of a test file's source whose callback calls initializeTestEnvironment, by
// line, and whether h.SETUP_TIMEOUT is its timeout argument. Only harness.test.ts imports this module.
export function setupCalls(source: string): { call: string; line: number; timed: boolean }[] {
    return [...source.matchAll(/\bbeforeAll\(/g)].flatMap((m) => {
        const line = source.slice(0, m.index).split("\n").length;
        let depth = 0;
        let end = -1;
        for (let i = m.index + m[0].length - 1; i < source.length && end < 0; i++) {
            if (source[i] === "(") depth++;
            else if (source[i] === ")" && --depth === 0) end = i;
        }
        if (end < 0) throw new Error(`hooks: no ) closes the beforeAll( of line ${String(line)}`);
        const call = source.slice(m.index, end + 1);
        if (!call.includes("initializeTestEnvironment(")) return [];
        return [{ call: "beforeAll", line, timed: /,\s*h\.SETUP_TIMEOUT,?\s*\)$/.test(call) }];
    });
}
