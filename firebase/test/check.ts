import * as fc from "fast-check";

// Stubs: check.test.ts fails on them.
export const reported = <T>(params: fc.Parameters<T>): fc.Parameters<T> => params;

export function details<T>(
    _property: fc.Property<T>,
    _params: fc.Parameters<T>,
): Promise<fc.RunDetails<T>> {
    return Promise.reject(new Error("not written yet"));
}
