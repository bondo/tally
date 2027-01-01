module.exports = {
    preset: "ts-jest",
    testEnvironment: "node",
    // fast-check 5 ships ES modules only, which Jest cannot require() before Node 24.9, and CI runs 22: ts-jest turns
    // it into CommonJS on load. Everything else in node_modules stays untransformed.
    transform: {
        "/node_modules/fast-check/.+\\.js$": [
            require.resolve("ts-jest"),
            { tsconfig: { allowJs: true, module: "commonjs" } },
        ],
    },
    transformIgnorePatterns: ["/node_modules/(?!fast-check/)"],
    // M2-382.4: the SDK's warning for a denied write is not printed (test/denials.ts). Resolved here, so
    // a run with another rootDir (scripts/test_firebase_ts.py) finds it too.
    setupFiles: [require.resolve("./test/denials.setup.ts")],
};
