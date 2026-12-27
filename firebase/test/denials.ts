// M2-382.4: the Firestore SDK warns about every write that the rules deny, and the deny tests ask for
// thousands of them (a 6 MB log, M2-382). Only that one warning is dropped, and no log level is
// lowered. A denial that no test expects still rejects its write, so the test that sent it sees it.
// Another warning keeps its text and its trace; the code frame jest shows above the trace is the
// filter's, and the caller is the next line.
type Warn = (...args: unknown[]) => void;

// The arguments console.warn gets from the SDK for a write stream that the rules closed: the logger's
// stamp, the component, the stream, the gRPC status (7 is PERMISSION_DENIED) and the status' own text.
const DENIAL: readonly RegExp[] = [
    /^\[[\d\-T:.Z]+\] {2}@firebase\/firestore:$/,
    /^Firestore \([\d.]+\): GrpcConnection$/,
    /^RPC 'Write' stream 0x[\da-f]+ error\. Code:$/,
    /^7$/,
    /^Message:$/,
    /^7 PERMISSION_DENIED: /,
];

export const isDenial = (args: readonly unknown[]): boolean =>
    args.length === DENIAL.length &&
    DENIAL.every((part, i) => {
        const arg = args[i];
        return typeof arg === "string" && part.test(arg);
    });

export const withoutDenials =
    (warn: Warn): Warn =>
    (...args) => {
        if (!isDenial(args)) warn(...args);
    };
