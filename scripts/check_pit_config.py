"""Checks that PIT mutation testing stays wired on core/domain (M1-05, PLAN P16). Run: python3 -I scripts/check_pit_config.py

Floor 80 (owner decision, issue 15): raise it later, never lower it. CI runs PIT through the unit job's Gradle call, because the root
`koverVerify` task depends on `:core:domain:pitest`; verify.sh runs the same task as its own step (skipped with --fast, like unit tests).
This checker and its tests run in verify.sh and in the CI `tasks` job, and it requires that wiring to stay in ci.yml.
M1-124: the task comes from the tally.pitest plugin of build-logic (PitestPlugin.kt), not gradle-pitest-plugin, which Gradle's isolated
projects mode rejects. The checker reads that plugin and the version catalog too: they must keep PIT's command line, the JUnit 5 plugin
and the threshold flag, and scripts/test_pit_task.py (the fixture whose surviving mutants fail the task) must run in verify.sh and CI.
"""

import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
FLOOR = 80
TASK = ":core:domain:pitest"
# PIT defaults minus VOID_METHOD_CALLS (see core/domain/build.gradle.kts). Extra, stronger mutators are allowed; dropping one is not.
MUTATORS = (
    "CONDITIONALS_BOUNDARY",
    "INCREMENTS",
    "INVERT_NEGS",
    "MATH",
    "NEGATE_CONDITIONALS",
    "EMPTY_RETURNS",
    "FALSE_RETURNS",
    "TRUE_RETURNS",
    "NULL_RETURNS",
    "PRIMITIVE_RETURNS",
)
CI_SCRIPTS = ("scripts/test_check_pit_config.py", "scripts/check_pit_config.py", "scripts/test_pit_task.py")
# What PitestPlugin.kt must hand to PIT: its entry point, Kotest/JUnit 5 through the JUnit 5 plugin, and the threshold from the module.
PLUGIN_NEEDS = (
    ("MutationCoverageReport", "the PIT command-line entry point (org.pitest.mutationtest.commandline.MutationCoverageReport)"),
    ('"--testPlugin=junit5"', "--testPlugin=junit5 (Kotest and JUnit 5 tests)"),
    (r'"--mutationThreshold=\$\{mutationThreshold\.get\(\)\}"', "--mutationThreshold from the module's pitest block"),
    (r'"--mutators=\$\{mutators\.get\(\)\.joinToString', "--mutators from the module's pitest block"),
    ('"pitest-command-line"', "the pitest-command-line catalog library"),
    ('"pitest-junit5-plugin"', "the pitest-junit5-plugin catalog library"),
)


def active(text: str) -> str:
    return "\n".join(ln for ln in text.splitlines() if not ln.strip().startswith(("//", "#")))


def problems(domain: str, root: str, verify: str, ci: str, plugin: str, catalog: str) -> list[str]:
    out = []
    d, r, v, w = active(domain), active(root), active(verify), active(ci)
    p, c = active(plugin), active(catalog)
    if not re.search(r"alias\(libs\.plugins\.tally\.pitest\)", d):
        out.append("core/domain/build.gradle.kts does not apply tally.pitest (build-logic, M1-124)")
    if re.search(r"libs\.plugins\.pitest\b|info\.solidsoft", d + c):
        out.append("gradle-pitest-plugin reads rootProject.buildscript, which isolated projects rejects (M1-98): use tally.pitest")
    if "kotest.pitest" in d:
        out.append("kotest-extensions-pitest 1.2.0 needs Kotest 5 classes and crashes PIT on Kotest 6; the JUnit 5 plugin runs Kotest")
    for pattern, what in PLUGIN_NEEDS:
        if not re.search(pattern, p):
            out.append(f"build-logic PitestPlugin.kt must pass {what}")
    for lib in ("pitest-command-line", "pitest-junit5-plugin"):
        if not re.search(rf'(?m)^{re.escape(lib)}\s*=\s*\{{[^}}]*org\.pitest:{lib}"', c):
            out.append(f"gradle/libs.versions.toml has no {lib} library (org.pitest:{lib})")
    if not re.search(r'targetClasses\.set\(listOf\("dk\.bjarkebjarke\.tally\.domain\.\*"\)\)', d):
        out.append("pitest targetClasses must be dk.bjarkebjarke.tally.domain.*")
    if re.search(r"avoidCallsTo|excludedClasses|excludedMethods|excludedTestClasses", d):
        out.append("pitest must not use avoidCallsTo or exclusions: they drop real mutants and empty the gate")
    for prop in ("mutators", "mutationThreshold"):
        if len(re.findall(rf"\b{prop}\s*(?:\.|=)", d)) > 1:
            out.append(f"pitest {prop} must be assigned exactly once: Gradle keeps the last assignment and would override the pin")
    ml = re.search(r"mutators\.set\(\s*listOf\(([^)]*)\)\s*,?\s*\)", d)
    names = re.findall(r'"(\w+)"', ml.group(1)) if ml else []
    if not names:
        out.append("pitest mutators must be pinned explicitly (PIT defaults without VOID_METHOD_CALLS)")
    else:
        for need in MUTATORS:
            if need not in names:
                out.append(f"pitest mutators must include {need}")
        if "VOID_METHOD_CALLS" in names:
            out.append("pitest mutators must not include VOID_METHOD_CALLS (Kotlin null-check intrinsics are equivalent mutants)")
    m = re.search(r"mutationThreshold\.set\((\w+)\)", d)
    if not m or not m.group(1).isdigit():
        out.append("pitest mutationThreshold must be a literal number")
    elif int(m.group(1)) < FLOOR:
        out.append(f"pitest mutationThreshold {m.group(1)} is below the floor {FLOOR}")
    if not re.search(r'"koverVerify"\)\s*\{\s*dependsOn\("' + re.escape(TASK) + r'"\)', r):
        out.append("root build.gradle.kts: koverVerify does not depend on " + TASK + " (CI runs it through the unit job)")
    if not re.search(rf"(?m)^\s*step\s+mutation\s+gradle\s+{re.escape(TASK)}\s*$", v):
        out.append("verify.sh does not run `step mutation gradle " + TASK + "`")
    if not re.search(r"(?m)^\s*step\s+pit-task-tests\s+python3 -I scripts/test_pit_task\.py\s*$", v):
        out.append("verify.sh does not run `step pit-task-tests python3 -I scripts/test_pit_task.py`")
    for script in CI_SCRIPTS:
        if not re.search(rf"(?m)^\s*(?:-\s+)?run:\s+python3 -I {re.escape(script)}\s*$", w):
            out.append(f"ci.yml does not run `python3 -I {script}`: only verify.sh would notice a broken PIT wiring")
    return out


def read(*parts: str) -> str:
    with open(os.path.join(ROOT, *parts), encoding="utf-8") as f:
        return f.read()


def main() -> int:
    found = problems(
        read("core", "domain", "build.gradle.kts"),
        read("build.gradle.kts"),
        read("scripts", "verify.sh"),
        read(".github", "workflows", "ci.yml"),
        read("build-logic", "src", "main", "kotlin", "PitestPlugin.kt"),
        read("gradle", "libs.versions.toml"),
    )
    for p in found:
        print(f"pit-config: {p}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
