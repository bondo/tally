import { assertFails, initializeTestEnvironment } from "@firebase/rules-unit-testing";
import * as h from "./harness";

// M2-382.4: not a *.test.ts file, so `npm test` does not collect it: denials.test.ts runs it in a jest of
// its own and reads what that prints. Its project is its own, so loading the rules here never changes
// them under another worker.
test(
    "a denied write, and a warning of our own",
    async () => {
        const projectId = `${h.PROJECT}-denials`;
        const env = await initializeTestEnvironment({ projectId, firestore: { rules: h.RULES } });
        try {
            await assertFails(env.unauthenticatedContext().firestore().doc("config/app").set({}));
            console.warn("a warning of our own");
        } finally {
            await env.cleanup();
        }
    },
    h.SETUP_TIMEOUT,
);
