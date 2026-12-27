import { spawnSync } from "node:child_process";
import * as fs from "node:fs";
import * as path from "node:path";
import { isDenial, withoutDenials } from "./denials";
import * as h from "./harness";

// trace: M2-382.4
// M2-382.4: the log of the rules tests drops the SDK's warning for a request that the rules deny, and
// no other.
const STAMP = "[2026-12-27T01:22:54.136Z]  @firebase/firestore:";
const TAG = "Firestore (12.19.0): GrpcConnection";
const STREAM = "RPC 'Write' stream 0x521dcac7 error. Code:";
const REASON = "7 PERMISSION_DENIED: \nfalse for 'create' @ L805";
const DENIAL = [STAMP, TAG, STREAM, "7", "Message:", REASON];
const changed = (i: number, arg: unknown): unknown[] => DENIAL.map((a, j) => (j === i ? arg : a));

test("the SDK's warning for a denied write is a denial", () => {
    expect(isDenial(DENIAL)).toBe(true);
});

test.each<[string, unknown[]]>([
    ["another stamp", changed(0, "[2026-12-27T01:22:54.136Z]  @firebase/auth:")],
    ["another component", changed(1, "Firestore (12.19.0): Datastore")],
    ["another message of the SDK", changed(2, "Could not reach the backend. Code:")],
    ["a stream of another kind", changed(2, STREAM.replace("'Write'", "'Listen'"))],
    ["text before the stream", changed(2, `Also: ${STREAM}`)],
    ["another status", changed(3, "14")],
    ["another status that starts with 7", changed(3, "70")],
    ["another label", changed(4, "Details:")],
    ["another reason under status 7", changed(5, "7 UNAVAILABLE: no connection")],
    ["a reason that only quotes a denial", changed(5, `14 UNAVAILABLE: ${REASON}`)],
    ["an argument that is no string", changed(3, 7)],
    ["one argument more", [...DENIAL, "and more"]],
    ["one argument less", DENIAL.slice(0, 5)],
    ["a warning of our own about a denial", [REASON]],
    ["no argument", []],
])("no denial: %s", (_what, args) => {
    expect(isDenial(args)).toBe(false);
});

test("the filter drops a denial and passes every other warning on as it was", () => {
    const got: unknown[][] = [];
    const warn = withoutDenials((...args) => got.push(args));
    const error = new Error("lost");
    warn(...DENIAL);
    warn("a warning", error, 7);
    warn(...changed(3, "14"));
    expect(got).toEqual([["a warning", error, 7], changed(3, "14")]);
});

// A log level would hide the SDK's other warnings with the denials; the filter does not need one.
test("no file of the rules tests lowers the SDK's log level", () => {
    const lowers = fs
        .readdirSync(__dirname)
        .filter((f) => f.endsWith(".ts"))
        .filter((f) => /setLogLevel\s*\(/.test(fs.readFileSync(path.join(__dirname, f), "utf8")));
    expect(lowers).toEqual([]);
});

// What jest prints for denials.fixture.ts, a denied write and a warning of our own, with `args`, when it
// inherits `env`. Without colours, whose codes would split the lines asserted on: FORCE_COLOR, which the
// workers of a jest in a terminal get, wins over any --colors flag.
function printed(env: NodeJS.ProcessEnv, ...args: string[]): string {
    const done = spawnSync(
        process.execPath,
        [
            require.resolve("jest/bin/jest"),
            ...args,
            "--testMatch=**/denials.fixture.ts",
            "--reporters=default",
        ],
        // spawnSync blocks Jest's own timer, so a child that hangs is stopped here.
        {
            cwd: path.dirname(__dirname),
            env: { ...env, FORCE_COLOR: "0" },
            encoding: "utf8",
            timeout: h.SETUP_TIMEOUT - 5_000,
        },
    );
    const out = done.stdout + done.stderr;
    if (done.status !== 0) throw new Error(`jest exit ${String(done.status)}: ${out}`);
    return out;
}

test(
    "npm test's jest config keeps a real denial out of the log, and our own warning in it",
    () => {
        // As under `npm test` in a terminal, whose jest gives its workers FORCE_COLOR=1.
        const out = printed({ ...process.env, FORCE_COLOR: "1" });
        expect(out).toContain("1 passed");
        expect(out).toContain("a warning of our own");
        // The caller's line is still in the trace of a warning that passes.
        expect(out).toMatch(/at .*denials\.fixture\.ts:\d+:\d+/);
        expect(out).not.toContain("PERMISSION_DENIED");
    },
    h.SETUP_TIMEOUT,
);

test(
    "is needed: without that config the SDK prints the denial",
    () => {
        const config = `--config={"preset":"ts-jest","testEnvironment":"node"}`;
        const out = printed(process.env, config);
        expect(out).toContain("GrpcConnection RPC 'Write' stream");
        expect(out).toContain("7 PERMISSION_DENIED");
    },
    h.SETUP_TIMEOUT,
);
