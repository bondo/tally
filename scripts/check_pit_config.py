"""Checks that PIT mutation testing stays wired on core/domain (M1-05, PLAN P16). Run: python3 -I scripts/check_pit_config.py

Floor 80 (owner decision, issue 15): raise it later, never lower it. CI runs PIT in its own `pit-part` jobs, which `pit` waits for (M1-213.5,
M2-309; scripts/test_ci_scope.py holds that wiring), and the unit job leaves it out of `koverVerify` with `-x`; the root `koverVerify` task
still depends on `:core:domain:pitest`, so a plain `koverVerify` runs it. verify.sh runs the task as its own step (skipped with --fast, like unit tests).
This checker and its tests run in verify.sh and in the CI `tasks` job, and it requires that wiring to stay in ci.yml.
M1-124: the task comes from the tally.pitest plugin of build-logic (PitestPlugin.kt), not gradle-pitest-plugin, which Gradle's isolated
projects mode rejects. The checker reads that plugin and the version catalog too: they must keep PIT's command line, the JUnit 5 plugin
and the threshold flag, and scripts/test_pit_task.py (the fixture whose surviving mutants fail the task) must run in verify.sh and CI.
"""

import os
import re
import sys

import yaml

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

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
# M1-213.4 (owner decision 7541314352): PIT 1.23.0 removed its own history (only ErroringHistoryFactory is left, which fails a run that asks
# for one; the plugin is Arcmutate's), so the pull request runs that reuse main's results need PIT 1.22.1 or older.
LAST_VERSION_WITH_HISTORY = (1, 22, 1)
CI_SCRIPTS = ("scripts/test_check_pit_config.py", "scripts/check_pit_config.py", "scripts/test_pit_task.py")
# What PitestPlugin.kt must hand to PIT: its entry point, Kotest/JUnit 5 through the JUnit 5 plugin, and the threshold from the module.
PLUGIN_NEEDS = (
    ("MutationCoverageReport", "the PIT command-line entry point (org.pitest.mutationtest.commandline.MutationCoverageReport)"),
    (r'"--mutationUnitSize=\$UNIT_SIZE"', "--mutationUnitSize (a large class is split into units, so one thread does not get all of it; M2-390.1)"),
    (r"const val UNIT_SIZE = (?:[1-9]|[1-4][0-9]|50)\b", "a UNIT_SIZE from 1 to 50 (0 is PIT's default: a whole class; M2-390.1)"),
    ('"--testPlugin=junit5"', "--testPlugin=junit5 (Kotest and JUnit 5 tests)"),
    (r'"--mutationThreshold=\$\{mutationThreshold\.get\(\)\}"', "--mutationThreshold from the module's pitest block"),
    (r'"--mutators=\$\{mutators\.get\(\)\.joinToString', "--mutators from the module's pitest block"),
    ('"pitest-command-line"', "the pitest-command-line catalog library"),
    ('"pitest-junit5-plugin"', "the pitest-junit5-plugin catalog library"),
    (r'"--historyOutputLocation=', "--historyOutputLocation (every run writes PIT's history; main's is the one pull requests read)"),
    (r'"--historyInputLocation=', "--historyInputLocation (a pull request run reuses the results of unchanged classes and tests)"),
    (r'"GITHUB_EVENT_NAME"', "the GITHUB_EVENT_NAME switch (only pull_request runs read the history; main and local runs run every mutant)"),
    (r'"pull_request"', "the pull_request event name (only pull_request runs read the history)"),
    (r"doFirst \{ arguments\.prepareHistory\(\) \}", "doFirst { arguments.prepareHistory() } (reads the history only while the test classes are unchanged)"),
    (r"doLast \{ arguments\.trustHistory\(\) \}", "doLast { arguments.trustHistory() } (a history is trusted only after a passing run)"),
    (r"&& looksLikePitHistory\(file\)", "the shape check of the history (PIT 1.22.1 crashes on a damaged one)"),
    (r'"history\.tests\.sha256"', "the history.tests.sha256 file beside the history (R1-01: Kotest bodies are classes of their own)"),
)


def active(text: str) -> str:
    return "\n".join(ln for ln in text.splitlines() if not ln.strip().startswith(("//", "#")))


def problems(domain: str, root: str, verify: str, ci: str, plugin: str, catalog: str) -> list[str]:
    out = []
    d, r, v, w = active(domain), active(root), active(verify), active(ci_jobs.expand(ci))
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
    m = re.search(r'(?m)^pitest\s*=\s*"(\d+)\.(\d+)\.(\d+)"', c)
    if not m:
        out.append('gradle/libs.versions.toml has no `pitest = "x.y.z"` version (PIT must stay at 1.22.1 or older for its history)')
    elif tuple(int(g) for g in m.groups()) > LAST_VERSION_WITH_HISTORY:
        out.append(f"PIT {'.'.join(m.groups())} has no history (removed in 1.23.0): keep pitest at 1.22.1 or older (M1-213.4)")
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
        out.append("root build.gradle.kts: koverVerify does not depend on " + TASK + " (CI's unit job excludes it with -x and the pit-part jobs run it)")
    if not re.search(rf"(?m)^\s*step\s+mutation\s+gradle\s+{re.escape(TASK)}\s*$", v):
        out.append("verify.sh does not run `step mutation gradle " + TASK + "`")
    if not re.search(r"(?m)^\s*step\s+pit-task-tests\s+python3 -I scripts/test_pit_task\.py\s*$", v):
        out.append("verify.sh does not run `step pit-task-tests python3 -I scripts/test_pit_task.py`")
    for script in CI_SCRIPTS:
        if not re.search(rf"(?m)^\s*(?:-\s+)?run:\s+python3 -I {re.escape(script)}\s*$", w):
            out.append(f"ci.yml does not run `python3 -I {script}`: only verify.sh would notice a broken PIT wiring")
    return out


def dependabot_problems(text: str) -> list[str]:
    """.github/dependabot.yml must ignore PIT versions after the last that has a history, or a Dependabot bump breaks the pull request runs."""
    try:
        updates = (yaml_load.safe_load(text) or {}).get("updates") or []
        gradle = [u for u in updates if isinstance(u, dict) and u.get("package-ecosystem") == "gradle"]
    except (yaml.YAMLError, AttributeError):
        return [".github/dependabot.yml is not valid YAML"]
    last = ".".join(map(str, LAST_VERSION_WITH_HISTORY))
    for update in gradle:
        for ignore in update.get("ignore") or []:
            if isinstance(ignore, dict) and ignore.get("dependency-name") == "org.pitest:pitest-command-line" and f">{last}" in (ignore.get("versions") or []):
                return []
    return [f'.github/dependabot.yml: the gradle updates must ignore org.pitest:pitest-command-line versions [">{last}"] (PIT has no history after it)']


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
    found += dependabot_problems(read(".github", "dependabot.yml"))
    for p in found:
        print(f"pit-config: {p}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
