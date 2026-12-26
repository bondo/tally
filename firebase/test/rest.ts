import type { RulesTestEnvironment } from "@firebase/rules-unit-testing";
import * as h from "./harness";

// Commits over REST, for a whole number sent as a double (M2-308, M2-325, M2-348): the JS SDK sends 5.0 as
// an int. With the token of rules-unit-testing's mock users.
export type Rest = Record<string, Record<string, unknown>>;
// An update of exactly `fields` of a document that exists, and of `now`, set to the request time.
export type Write = { path: string; fields: Rest; now?: string[] };

// The status of one commit of these writes, with this bearer token ("owner": rules off).
export async function commit(
    env: RulesTestEnvironment,
    bearer: string,
    writes: Write[],
): Promise<number> {
    const { host, port } = env.emulators.firestore ?? { host: "", port: 0 };
    const docs = `projects/${h.PROJECT}/databases/(default)/documents`;
    const body = JSON.stringify({
        writes: writes.map(({ path, fields, now = [] }) => ({
            update: { name: `${docs}/${path}`, fields },
            updateMask: { fieldPaths: Object.keys(fields) },
            updateTransforms: now.map((fieldPath) => ({
                fieldPath,
                setToServerValue: "REQUEST_TIME",
            })),
            currentDocument: { exists: true },
        })),
    });
    const headers = { Authorization: `Bearer ${bearer}`, "Content-Type": "application/json" };
    const url = `http://${host}:${String(port)}/v1/${docs}:commit`;
    return (await fetch(url, { method: "POST", headers, body })).status;
}

export function token(uid: string, verified = true): string {
    const part = (v: Record<string, unknown>): string =>
        Buffer.from(JSON.stringify(v)).toString("base64url");
    const claims = {
        ...{ iss: `https://securetoken.google.com/${h.PROJECT}`, aud: h.PROJECT },
        ...{ iat: 0, exp: 3600, auth_time: 0, sub: uid, user_id: uid },
        ...{ email: `${uid}@example.com`, email_verified: verified },
        ...{ firebase: { sign_in_provider: "password", identities: {} } },
    };
    return `${part({ alg: "none", type: "JWT" })}.${part(claims)}.`;
}
