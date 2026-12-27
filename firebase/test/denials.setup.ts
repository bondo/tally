import { withoutDenials } from "./denials";

// M2-382.4: jest.config.cjs runs this before every test file.
console.warn = withoutDenials(console.warn.bind(console));
