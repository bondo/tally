import * as fc from "fast-check";

// M2-127.7: two things fast-check 5 no longer takes or has, done with its plugins. The default reporter is the only
// default plugin, so turning the defaults off leaves nothing else out.

// `params` with a failed run's error in the message instead of as its cause: fast-check 4's includeErrorInReport.
export const reported = <T>(params: fc.Parameters<T>): fc.Parameters<T> => ({
    ...params,
    noDefaultPlugins: true,
    plugins: [...(params.plugins ?? []), fc.defaultReporter({ includeErrorInReport: true })],
});

// Runs the property and returns what came of it, a failure included: fast-check 4's check.
export async function details<T>(
    property: fc.Property<T>,
    params: fc.Parameters<T>,
): Promise<fc.RunDetails<T>> {
    const runs: fc.RunDetails<T>[] = [];
    const collect: fc.Plugin<T> = () => ({
        onAllRunsComplete: (run) => {
            runs.push(run);
        },
    });
    const plugins = [...(params.plugins ?? []), collect];
    await fc.assert(property, { ...params, noDefaultPlugins: true, plugins });
    const [run] = runs;
    if (run === undefined) throw new Error("fast-check reported no run");
    return run;
}
