import { mutantTests } from "./fuzz-mutants";

// The mutants 0, 3, ... of the shared list: one of three files that jest runs in parallel workers.
mutantTests(0);
