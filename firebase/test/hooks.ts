import * as ts from "typescript";

// M2-81: each Jest hook (beforeAll, beforeEach, afterAll, afterEach) and each test or it, in any form (test.only,
// test.concurrent, test.each(table), it.each`table`, ...), of a test file's source whose callback calls
// initializeTestEnvironment, by line, and whether h.SETUP_TIMEOUT is its timeout argument (the one after the
// callback). The call is found by name, through a namespace import (rut.initializeTestEnvironment) or an aliased
// one (S2-01). Parsed with the TypeScript compiler, so strings and comments are never read as code (R1-01); source
// with a syntax error throws, so the check fails closed. A call through a helper (fuzz.ts, recount.ts) is not seen:
// those suites set their own jest.setTimeout. Only harness.test.ts imports this module, so the suites that import
// harness.ts do not load the compiler.
const HOOKS = new Set(["beforeAll", "beforeEach", "afterAll", "afterEach"]);
const TESTS = new Set(["test", "it"]);
const INIT = "initializeTestEnvironment";

// The dotted name of a callee: `test` for test(...), `test.concurrent` for that call, `test.each` for
// test.each(table)(...) and it.each`table`(...), `rut.x` for rut.x(...); "" for anything else.
function nameOf(e: ts.Expression): string {
    if (ts.isIdentifier(e)) return e.text;
    if (ts.isPropertyAccessExpression(e)) {
        const left = nameOf(e.expression);
        return left && `${left}.${e.name.text}`;
    }
    if (ts.isCallExpression(e)) return nameOf(e.expression);
    if (ts.isTaggedTemplateExpression(e)) return nameOf(e.tag);
    return "";
}

export function setupCalls(source: string): { call: string; line: number; timed: boolean }[] {
    const errors = ts.transpileModule(source, { reportDiagnostics: true }).diagnostics ?? [];
    if (errors.length > 0) {
        const text = ts.flattenDiagnosticMessageText(errors[0]?.messageText, "\n");
        throw new Error(`hooks: the source does not parse: ${text}`);
    }
    const file = ts.createSourceFile("source.ts", source, ts.ScriptTarget.Latest, true);
    // The local names of the call: its own, and each `import { initializeTestEnvironment as x }`.
    const inits = new Set([INIT]);
    const imports = (node: ts.Node): void => {
        if (ts.isImportSpecifier(node) && (node.propertyName ?? node.name).text === INIT) {
            inits.add(node.name.text);
        }
        ts.forEachChild(node, imports);
    };
    imports(file);
    const callsInit = (node: ts.Node): boolean => {
        if (ts.isCallExpression(node)) {
            const name = nameOf(node.expression);
            if (inits.has(name) || name.endsWith(`.${INIT}`)) return true;
        }
        return ts.forEachChild(node, (child) => callsInit(child) || undefined) ?? false;
    };
    const found: { call: string; line: number; timed: boolean }[] = [];
    const visit = (node: ts.Node): void => {
        if (ts.isCallExpression(node)) {
            const call = nameOf(node.expression);
            const base = call.split(".")[0] ?? "";
            const at = HOOKS.has(base) ? 0 : TESTS.has(base) ? 1 : undefined;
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
