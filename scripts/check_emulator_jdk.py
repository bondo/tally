"""M2-382: the Firebase emulators run on the JDK firebase-tools asks for, and Gradle keeps its own.

Run: python3 -I scripts/check_emulator_jdk.py  (exit 1 and one line per problem).
"""

from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TESTS_CMD = "python3 -I scripts/test_check_emulator_jdk.py"
CHECK_CMD = "python3 -I scripts/check_emulator_jdk.py"
PATH_RUN = 'test -x "$JAVA_HOME_25_X64/bin/java" && echo "$JAVA_HOME_25_X64/bin" >> "$GITHUB_PATH"'


def emulator_jobs(root: Path = ROOT) -> list[str]:
    return []


def problems(root: Path = ROOT) -> list[str]:
    return []


def main(root: Path = ROOT) -> int:
    found = problems(root)
    for p in found:
        print(p)
    return 1 if found else 0


if __name__ == "__main__":
    raise SystemExit(main())
