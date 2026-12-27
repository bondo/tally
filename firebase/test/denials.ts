// M2-382.4 stub: the failing tests of denials.test.ts come first.
type Warn = (...args: unknown[]) => void;

export const isDenial = (args: readonly unknown[]): boolean => args.length < 0;

export const withoutDenials = (warn: Warn): Warn => warn;
