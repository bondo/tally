import { execFileSync } from "node:child_process";
import * as path from "node:path";

// trace: M2-190

// #1209: the Auth emulator closes an idle connection about 6 s after its answer, while Android keeps it for 5 minutes.
const ANDROID_KEEPS_MS = 300_000;
const PRELOAD = path.join(__dirname, "..", "emulator-keepalive.cjs");
const PRINT_TIMEOUT = `const server = require("node:http").createServer();
server.listen(0, () => { console.log(server.keepAliveTimeout); server.close(); });`;

function keepAliveTimeout(nodeArgs: string[]): number {
    return Number(
        execFileSync(process.execPath, [...nodeArgs, "-e", PRINT_TIMEOUT], { encoding: "utf8" }),
    );
}

describe("the keep-alive preload of the emulators", () => {
    it("keeps an idle connection longer than Android does", () => {
        expect(keepAliveTimeout(["--require", PRELOAD])).toBeGreaterThan(ANDROID_KEEPS_MS);
    });

    it("is needed: Node alone closes it before Android does", () => {
        expect(keepAliveTimeout([])).toBeLessThan(ANDROID_KEEPS_MS);
    });
});
