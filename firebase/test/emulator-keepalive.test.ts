import { execFileSync } from "node:child_process";
import * as path from "node:path";

// trace: M2-190

// #1209: the Auth emulator closes an idle connection about 6 s after its answer, while Android keeps it for 5 minutes.
const ANDROID_KEEPS_MS = 300_000;
const PRELOAD = path.join(__dirname, "..", "emulator-keepalive.cjs");
const PRINT_TIMEOUT = `const server = require("node:http").createServer();
server.listen(0, () => { console.log(server.keepAliveTimeout); server.close(); });`;

// As under `npm test` in a terminal, whose jest gives its workers FORCE_COLOR=1.
const IN_A_TERMINAL = { ...process.env, FORCE_COLOR: "1" };

function keepAliveTimeout(nodeArgs: string[], env: NodeJS.ProcessEnv): number {
    return Number(
        execFileSync(process.execPath, [...nodeArgs, "-e", PRINT_TIMEOUT], {
            // Without colours, whose codes make the printed number NaN.
            env: { ...env, FORCE_COLOR: "0" },
            encoding: "utf8",
        }),
    );
}

describe("the keep-alive preload of the emulators", () => {
    it("keeps an idle connection longer than Android does", () => {
        expect(keepAliveTimeout(["--require", PRELOAD], IN_A_TERMINAL)).toBeGreaterThan(
            ANDROID_KEEPS_MS,
        );
    });

    it("is needed: Node alone closes it before Android does", () => {
        expect(keepAliveTimeout([], IN_A_TERMINAL)).toBeLessThan(ANDROID_KEEPS_MS);
    });
});
