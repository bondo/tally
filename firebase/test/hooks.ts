import * as ts from "typescript";

// M2-81: each beforeAll, test, it, test.each or it.each call of a test file's source whose callback calls
// initializeTestEnvironment, by line, and whether h.SETUP_TIMEOUT is its timeout argument (the one after the
// callback). Parsed with the TypeScript compiler, so strings and comments are never read as code (R1-01); source
// with a syntax error throws, so the check fails closed. A call through a helper (fuzz.ts, recount.ts) is not
// seen: those suites set their own jest.setTimeout. Only harness.test.ts imports this module, so the suites that
// import harness.ts do not load the compiler.
const CALLBACK: Record<string, number> = {
    beforeAll: 0,
    test: 1,
    it: 1,
    "test.each": 1,
    "it.each": 1,
};

// The name of a call's callee: `test` for test(...), `test.each` for test.each(table)(...).
function calleeName(call: ts.CallExpression): string {
    const callee = call.expression;
    if (ts.isIdentifier(callee)) return callee.text;
    if (ts.isCallExpression(callee) && ts.isPropertyAccessExpression(callee.expression)) {
        const { expression, name } = callee.expression;
        if (ts.isIdentifier(expression)) return `${expression.text}.${name.text}`;
    }
    return "";
}

function callsInit(node: ts.Node): boolean {
    if (ts.isCallExpression(node) && calleeName(node) === "initializeTestEnvironment") return true;
    return ts.forEachChild(node, (child) => callsInit(child) || undefined) ?? false;
}

export function setupCalls(source: string): { call: string; line: number; timed: boolean }[] {
    const errors = ts.transpileModule(source, { reportDiagnostics: true }).diagnostics ?? [];
    if (errors.length > 0) {
        const text = ts.flattenDiagnosticMessageText(errors[0]?.messageText, "\n");
        throw new Error(`hooks: the source does not parse: ${text}`);
    }
    const file = ts.createSourceFile("source.ts", source, ts.ScriptTarget.Latest, true);
    const found: { call: string; line: number; timed: boolean }[] = [];
    const visit = (node: ts.Node): void => {
        if (ts.isCallExpression(node)) {
            const call = calleeName(node);
            const at = CALLBACK[call];
            const callback = at === undefined ? undefined : node.arguments[at];
            if (at !== undefined && callback !== undefined && callsInit(callback)) {
                const line = file.getLineAndCharacterOfPosition(node.getStart(file)).line + 1;
                const timed = node.arguments[at + 1]?.getText(file) === "h.SETUP_TIMEOUT";
                found.push({ call, line, timed });
            }
        }
        ts.forEachChild(node, visit);
    };
    visit(file);
    return found;
}
