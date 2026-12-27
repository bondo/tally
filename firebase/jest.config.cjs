module.exports = {
    preset: "ts-jest",
    testEnvironment: "node",
    // M2-382.4: the SDK's warning for a denied write is not printed (test/denials.ts). Resolved here, so
    // a run with another rootDir (scripts/test_firebase_ts.py) finds it too.
    setupFiles: [require.resolve("./test/denials.setup.ts")],
};
