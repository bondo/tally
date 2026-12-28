#!/usr/bin/env python3
"""CI scope (issue 229, see 216): can this pull request affect the slow Gradle gate self-tests, or the emulator tests?

Used by CI (checkout of the PR merge commit, fetch-depth 2; the jobs may have no `if:`, see test_ci_scope.py):
    python3 -I scripts/ci_scope.py selftests [--scripts a.py b.py]   the selftests job (M1-198): runs the Gradle gate self-tests, or none,
                                                                     or only the release gate for a change of the Hilt graph (M2-217),
                                                                     of a merged manifest or of app/src/release (M2-217.1)
    python3 -I scripts/ci_scope.py gradle-exclude                    the static job: prints `-x testLicenseeGate` or nothing
    python3 -I scripts/ci_scope.py emulator                          the ui-part job (M2-121): prints the step output `emulator=skip|run`,
                                                                     and for a skip writes why to the job summary
    python3 -I scripts/ci_scope.py documents                         the screenshots and release-smoke jobs (M2-278): the same, as
                                                                     `documents=skip|run`
    python3 -I scripts/ci_scope.py pit                               the pit-part jobs (M2-207.1): the same, as `pit=skip|run`
    python3 -I scripts/ci_scope.py hooks                             the guards job's hook tests (M2-207.1): the same, as `hooks=skip|run`
Used by verify.sh (issue 216, owner decision 7003898899):
    python3 -I scripts/ci_scope.py local-scope                       prints `skip` or `run`
    python3 -I scripts/ci_scope.py local-steps                       prints `skip <steps>` or `run` for hook-tests and
                                                                     firebase-rules (M1-173, owner decision 7337055374; `run` in CI)

`skip` only for a pull request whose merge commit changes, against its first parent, nothing but known-unrelated paths.
Everything else is `run`: a push (main always runs everything), an unknown or odd path, no paths, a git failure.
`local-scope` does the same for everything since the merge base with origin/main (commits, staged, unstaged and untracked
files); no origin/main, no merge base, a shallow clone whose history above the merge base is incomplete (a cut that no tip
reaches does not count), or any error: `run`.
"""

import importlib.util
import os
import subprocess
import sys
from collections.abc import Sequence

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
# The slow self-tests, about 20 cold Gradle builds each; the licensee gate's are excluded from detekt by gradle-exclude.
SELFTESTS = (
    "scripts/test_warnings_gate.py",
    "scripts/test_jdk_release_gate.py",
    "scripts/test_java_api_level_gate.py",
    "scripts/test_google_services_release_gate.py",
    "scripts/test_test_settings_gate.py",
    "scripts/test_spotless_gate.py",
    "scripts/test_release_build_gate.py",
)
# M2-217 (#1004): the release gate reads the Hilt graph that the release and benchmark builds generate, so a changed source file that
# names Dagger, Hilt or inject, before or after the change, runs that gate. By content, not by file name: a module or an entry point
# cannot be declared without such a name (an import or a qualified one; test_ci_scope.py refuses a typealias in a file with one, which could hide it).
# CI only: local-scope stays by path.
RELEASE_GATE = "scripts/test_google_services_release_gate.py"
HILT_NAME = r"(dagger|javax\.inject|jakarta\.inject|androidx\.hilt)\."
NOT_IN_GRAPH = ("test", "androidTest", "debug")  # source sets of no release or benchmark build
# M2-217.1: the release gate also asserts on the release and benchmark merged manifests, so a manifest of any module's source set that
# such a build may merge runs it, and so does every other file of app/src/release (code goes by HILT_NAME). By path, not by a module
# list: a new module needs no edit, at the price that test-only modules (processdeath, core/testing-android) run it too. CI only.
MANIFEST = "AndroidManifest.xml"
RELEASE_SRC = "app/src/release/"
CODE = (".kt", ".java")
# Anything that can change what the gate self-tests inspect or how the build is configured.
RUN_SUFFIXES = (".gradle.kts", ".gradle", ".properties")
RUN_PREFIXES = (
    "gradle/",
    "config/",
    "buildSrc/",
    "build-logic/",
    ".github/",
    "app/src/benchmark/",  # M2-42: the benchmark APK's checks
    "app/src/debug/res/",  # M2-50.2: the debug app's network security config (its Kotlin is no gate input)
)
RUN_FILES = {
    "app/src/debug/AndroidManifest.xml",  # M2-50.2: names that network security config
    "gradlew",
    "gradlew.bat",
    "scripts/test_warnings_gate.py",
    "scripts/test_jdk_release_gate.py",
    "scripts/test_java_api_level_gate.py",
    "scripts/test_google_services_release_gate.py",
    "scripts/test_test_settings_gate.py",
    "scripts/test_spotless_gate.py",
    "scripts/test_release_build_gate.py",
    "scripts/check_java_api_level.py",
    "scripts/ci_scope.py",
    "firebase/firebase.json",  # M2-42: the benchmark build's emulator ports
}
# Locations that cannot (docs, tooling, firebase), and module `src` trees, which of these gates only RELEASE_GATE reads (see above).
SKIP_PREFIXES = ("docs/", "handoff/", "agents/", "firebase/", "scripts/", ".githooks/", ".claude/", "metrics/", "design/")
# M2-207.4: also the root settings of the Python linters. No Gradle gate reads them; test_ci_scope.LintConfigGradleScope holds that.
SKIP_FILES = {"README.md", "CLAUDE.md", "REVIEW.md", "mypy.ini", "ruff.toml"}
# M2-121 (review T-04 on #1207): the `ui-part` job boots the emulator unless every changed path is in one of these places, where no emulator
# test and no build input lives. A short list on purpose: app, core, gradle, firebase, workflow and unknown paths are not on it.
EMULATOR_SAFE_PREFIXES = ("docs/", "handoff/", "agents/", "scripts/", ".claude/", ".githooks/")
# M2-207.3: also the root settings of the Python linters. The ui-part and pit-part jobs and their builds do not read them; python-lint and guards.sh do.
EMULATOR_SAFE_FILES = {"README.md", "CLAUDE.md", "REVIEW.md", "mypy.ini", "ruff.toml"}
# Files in those places that the ui-part job or the build names, so they run it. test_ci_scope.EmulatorInputs scans both and wants this set.
# It does not follow imports: these scripts import the standard library only.
EMULATOR_READS = {
    "scripts/ci_scope.py",  # makes this decision
    "scripts/requirements-ci.txt",  # the job installs it
    "scripts/failing_tests.py",  # the job reads a failed run with it
    "scripts/emulator_retries.py",  # the job reports the connect retries with it
    "scripts/coverage_impact.py",  # the `ui` job checks the :core:data coverage floor with it
    "scripts/ui_halves.py",  # the job checks with it that a half ran its tests (M2-260)
    "scripts/emulator_wifi_off.py",  # the job turns the phone's Wi-Fi off with it (M2-393)
    "scripts/check_java_api_level.py",  # a Gradle task input (build-logic)
    "scripts/check_test_results.py",  # named by app/build.gradle.kts
}
# M2-278 (owner decision 7996694984, proposal 13): `screenshots` and `release-smoke` skip for a PR that changes only documents. Narrower
# than the emulator list: these jobs run scripts from scripts/. A document is also `skip` by the emulator rules (no odd path, no build file).
# No build input of the two jobs is a document; test_ci_scope.DocumentsInputs keeps it so.
DOCUMENT_PREFIXES = ("docs/", "handoff/", "agents/")
DOCUMENT_FILES = {"README.md", "CLAUDE.md", "REVIEW.md"}


def gradle_selftests(paths: list[str] | None) -> str:
    """`skip` when every path is known to be unrelated to the Gradle gates, else `run` (fail closed)."""
    if not paths:
        return "run"
    for p in paths:
        if not p or p.startswith("/") or ".." in p.split("/"):
            return "run"
        if p in RUN_FILES or p.endswith(RUN_SUFFIXES) or p.startswith(RUN_PREFIXES):
            return "run"
        parts = p.split("/")
        in_module_src = len(parts) > 2 and "src" in parts[1:3]
        if p in SKIP_FILES or p.startswith(SKIP_PREFIXES) or in_module_src:
            continue
        return "run"
    return "skip"


def in_release_source_set(p: str) -> bool:
    """True for a file in a module source set that a release or benchmark build may compile or merge."""
    parts = p.split("/")
    if "src" not in parts[1:3]:
        return False
    rest = parts[parts.index("src", 1) + 1 :]
    return len(rest) > 1 and rest[0] not in NOT_IN_GRAPH


def graph_source(p: str) -> bool:
    """True for a Kotlin or Java file that such a build may compile."""
    return p.endswith(CODE) and in_release_source_set(p)


def release_gate_file(p: str) -> bool:
    """True for a file that runs RELEASE_GATE by its path: a manifest such a build may merge, or a file of app/src/release but code."""
    by_path = p.split("/")[-1] == MANIFEST or (p.startswith(RELEASE_SRC) and not p.endswith(CODE))
    return by_path and in_release_source_set(p)


def hilt_in(paths: list[str], trees: Sequence[tuple[str, ...]], top: str | None = None) -> bool:
    """True when one of `paths` holds a Hilt name in one of `trees` (`git grep` arguments). Raises ValueError when git cannot tell."""
    specs = [":(top,literal)" + p for p in paths]
    for tree in trees:
        code = subprocess.run(["git", "grep", "-q", "-E", "-e", HILT_NAME, *tree, "--", *specs], cwd=top, capture_output=True).returncode
        if code == 0:
            return True
        if code != 1:  # 1: no match
            raise ValueError(f"git grep exited {code}")
    return False


# M2-207.1 (owner decision 7985599125): the `pit-part` jobs' Gradle step runs `:core:domain:pitest`, which compiles and runs core/domain and
# core/testing with build-logic, gradle/, config/ and the Gradle files. It is skipped only for paths in these places, none of which it
# reads. test_ci_scope.PitInputs holds the modules, the tests' file reads and the files the job and its build name.
PIT_SAFE_PREFIXES = EMULATOR_SAFE_PREFIXES + (
    "app/",
    "core/data/",
    "core/testing-android/",
    "processdeath/",
    "firebase/",
    "design/",
    "metrics/",
    "site/",
)
PIT_READS = {
    "scripts/ci_scope.py",  # makes this decision
    "scripts/requirements-ci.txt",  # the job installs it
    "scripts/check_java_api_level.py",  # a Gradle task input (build-logic)
    "firebase/firebase.json",  # read while Gradle configures the app (M2-42)
}


def safe_scope(paths: list[str] | None, prefixes: tuple[str, ...], reads: set[str]) -> str:
    """`skip` when every path is in a safe place and is none of the `reads` or a Gradle file, else `run` (fail closed)."""
    if not paths:
        return "run"
    for p in paths:
        if not (p in EMULATOR_SAFE_FILES or p.startswith(prefixes)):
            return "run"
        if {"", ".", ".."} & set(p.split("/")) or p in reads or p.endswith(RUN_SUFFIXES):
            return "run"
    return "skip"


def emulator_scope(paths: list[str] | None) -> str:
    return safe_scope(paths, EMULATOR_SAFE_PREFIXES, EMULATOR_READS)


def pit_scope(paths: list[str] | None) -> str:
    return safe_scope(paths, PIT_SAFE_PREFIXES, PIT_READS)


def documents_scope(paths: list[str] | None) -> str:
    """`skip` when every path is a document, else `run` (fail closed)."""
    if not paths or emulator_scope(paths) != "skip":
        return "run"
    return "skip" if all(p in DOCUMENT_FILES or p.startswith(DOCUMENT_PREFIXES) for p in paths) else "run"


def changed_paths() -> list[str] | None:
    """Paths of the PR against the base branch tip (first parent of the merge commit), or None when unknown."""
    if os.environ.get("GITHUB_EVENT_NAME") != "pull_request":
        return None
    try:
        parents = subprocess.run(["git", "rev-list", "--parents", "-n", "1", "HEAD"], capture_output=True, text=True, check=True)
        if len(parents.stdout.split()) != 3:  # the commit and exactly two parents
            return None
        diff = subprocess.run(["git", "diff", "-z", "--name-only", "--no-renames", "HEAD^1", "HEAD"], capture_output=True, text=True, check=True)
    except (OSError, ValueError, subprocess.CalledProcessError):  # ValueError: a path that is not UTF-8
        return None
    return [p for p in diff.stdout.split("\0") if p]


def git_lines(top: str | None, *args: str) -> list[str]:
    r = subprocess.run(["git", *args], cwd=top, capture_output=True, text=True, check=True)
    return [p for p in r.stdout.split("\0" if "-z" in args else "\n") if p]


def is_ancestor(top: str, commit: str, tip: str) -> bool:
    """`git merge-base --is-ancestor`: True (exit 0), False (exit 1); anything else (e.g. 128, an unreadable object) is an error."""
    code = subprocess.run(["git", "merge-base", "--is-ancestor", commit, tip], cwd=top, capture_output=True).returncode
    if code not in (0, 1):
        raise ValueError(f"git merge-base --is-ancestor exited {code}")
    return code == 0


def history_complete(top: str, base: str) -> bool:
    """True unless the clone is shallow and a cut-off commit that HEAD or origin/main reaches is not an ancestor of `base`.
    A cut that neither tip reaches (owner decision on #455, rule 7060652618 amended) cannot change the merge base or the diff;
    it is ignored only when `--is-ancestor` exits 1 for the base and for both tips. Any other exit code raises (fail closed).
    When every reachable cut is below `base`, every commit from `base` up to both tips is present."""
    if git_lines(top, "rev-parse", "--is-shallow-repository") == ["false"]:
        return True
    # --git-path, not the git dir: a linked worktree keeps `shallow` in the common git dir.
    with open(os.path.join(top, git_lines(top, "rev-parse", "--git-path", "shallow")[0]), encoding="utf-8") as f:
        cuts = f.read().split()
    if not cuts:
        return False
    for c in cuts:
        if is_ancestor(top, c, base):
            continue
        if is_ancestor(top, c, "HEAD") or is_ancestor(top, c, "refs/remotes/origin/main"):
            return False  # a tip reaches a cut above the merge base: its history is incomplete
    return True


def local_paths() -> list[str] | None:
    """Paths changed since the merge base with origin/main, including the uncommitted ones; None when unknown."""
    try:
        top = git_lines(None, "rev-parse", "--show-toplevel")[0]
        base = git_lines(top, "merge-base", "refs/remotes/origin/main", "HEAD")[0]
        if not history_complete(top, base):
            return None
        return (
            git_lines(top, "diff", "-z", "--name-only", "--no-renames", base)  # the merge base against the working tree
            + git_lines(top, "ls-files", "-z", "--others", "--exclude-standard")
        )
    except (OSError, IndexError, ValueError, subprocess.CalledProcessError):  # ValueError: a path that is not UTF-8
        return None


def local_scope() -> str:
    paths = local_paths()
    return gradle_selftests(paths) if paths is not None else "run"


# M1-173 (owner decision 7337055374 on #490): verify.sh's two slowest steps, in the order it runs them, skip when the change since the
# merge base reads none of their inputs. A path is either a known location or it makes every step run (fail closed, as for the gates).
SLOW_STEPS = ("hook-tests", "firebase-rules")
KNOWN_PREFIXES = (
    "docs/",
    "handoff/",
    "agents/",
    "firebase/",
    "scripts/",
    ".githooks/",
    ".claude/",
    ".github/",
    "metrics/",
    "design/",
    "site/",
    "app/",
    "core/",
    "gradle/",
    "config/",
    "build-logic/",
    "buildSrc/",
)
KNOWN_FILES = {
    "README.md",
    "CLAUDE.md",
    "REVIEW.md",
    ".gitignore",
    ".gitattributes",
    ".gitmodules",
    ".editorconfig",
    "build.gradle.kts",
    "settings.gradle.kts",
    "gradle.properties",
    "gradlew",
    "gradlew.bat",
    "flake.nix",
    "flake.lock",
    "shell.nix",
    "mypy.ini",
    "ruff.toml",
}
# firebase-rules (`cd firebase && npm test`): the emulator, jest, the rules and the tests in firebase/, plus docs/PLAN.md, which
# firebase/test/harness.ts reads for the data model (R1-01). SlowSteps.test_firebase_reads_only_files_that_run_its_step scans every firebase/
# source for literal path reads and for any `..` segment it cannot resolve, and fails on a file read here that is not in this list;
# verify.sh and this file choose the step.
FIREBASE_PREFIXES = ("firebase/",)
FIREBASE_FILES = {"docs/PLAN.md"}
SHARED_FILES = {"scripts/verify.sh", "scripts/ci_scope.py"}
# hook-tests takes its answer from the loaded scripts/hooks/prepush_scope.py, so a change to the file that decides (or to this one,
# which loads it) runs the step whatever that file says (R1-03).
HOOK_SCOPE_FILES = {"scripts/hooks/prepush_scope.py", "scripts/ci_scope.py", "scripts/verify.sh"}


def hook_suite_reads(paths: list[str]) -> bool:
    """True when a path can affect the hook suite: the list of the pre-push scope (scripts/hooks/prepush_scope.py, one list for both,
    whose own tests check it against the hook code). Fail closed: a module that does not load means true."""
    try:
        spec = importlib.util.spec_from_file_location("prepush_scope", os.path.join(ROOT, "scripts", "hooks", "prepush_scope.py"))
        if spec is None or spec.loader is None:
            return True
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        verdict: str = module.hook_tests_scope(paths)
        return verdict != "skip"
    except Exception:  # any failure to load the list means the step runs
        return True


def slow_steps_to_skip(paths: list[str] | None) -> list[str]:
    """The slow verify.sh steps (in verify.sh order) that none of `paths` can affect; none for no paths, an odd path or an unknown location."""
    if not paths:
        return []
    for p in paths:
        if not p or p.startswith("/") or {".", ".."} & set(p.split("/")) or not (p in KNOWN_FILES or p.startswith(KNOWN_PREFIXES)):
            return []
    reads = {
        "hook-tests": any(p in HOOK_SCOPE_FILES for p in paths) or hook_suite_reads(paths),
        "firebase-rules": any(p in SHARED_FILES or p in FIREBASE_FILES or p.startswith(FIREBASE_PREFIXES) for p in paths),
    }
    return [step for step in SLOW_STEPS if not reads[step]]


def hook_scope(paths: list[str] | None) -> str:
    """CI's answer for the hook tests (M2-207.1): the list verify.sh and pre-push use; `skip` only when they would skip too."""
    return "skip" if paths and "hook-tests" in slow_steps_to_skip(paths) else "run"


def local_steps() -> str:
    """`skip <steps>` when the change since the merge base leaves some slow steps' inputs alone, else `run`, and always `run` in CI."""
    if os.environ.get("GITHUB_ACTIONS") or os.environ.get("CI"):
        return "run"
    paths = local_paths()
    skip = slow_steps_to_skip(paths) if paths is not None else []
    return "skip " + " ".join(skip) if skip else "run"


def scope() -> str:
    """CI's answer: `run` (every gate self-test), `release-gate` (only RELEASE_GATE) or `skip`."""
    paths = changed_paths()
    if paths is None:
        return "run"
    answer = gradle_selftests(paths)
    if answer != "skip":
        return answer
    if any(release_gate_file(p) for p in paths):
        return "release-gate"
    sources = [p for p in paths if graph_source(p)]
    if not sources:
        return "skip"
    try:
        return "release-gate" if hilt_in(sources, (("HEAD^1",), ("HEAD",))) else "skip"
    except (OSError, ValueError):
        return "run"


def selftests(scripts: Sequence[str]) -> int:
    answer = scope()
    if answer == "skip":
        print("gradle gate self-tests skipped: this PR changes nothing they inspect (see scripts/ci_scope.py)")
        return 0
    if answer == "release-gate":
        why = "the Hilt graph, a merged manifest or app/src/release"
        print(f"this PR may change {why}: only the release gate self-test runs (see scripts/ci_scope.py)", flush=True)
        scripts = [s for s in scripts if os.path.basename(s) == os.path.basename(RELEASE_GATE)]
    failed = []
    for script in scripts:
        path = script if os.path.isabs(script) else os.path.join(ROOT, script)
        if subprocess.run([sys.executable, "-I", path]).returncode != 0:  # all of them run, so one failure hides nothing
            failed.append(script)
    if failed:
        print("gradle gate self-tests failed: " + ", ".join(failed), file=sys.stderr)
    return 1 if failed else 0


# The CI steps whose job asks before it runs them: {command: (decision, summary title, what was not run)}.
SKIPPABLE = {
    "emulator": (emulator_scope, "Emulator tests skipped (M2-121)", "The emulator was not started"),
    "documents": (documents_scope, "Skipped: only documents changed (M2-278)", "The work of this job was not done"),
    "pit": (pit_scope, "Mutation tests skipped (M2-207.1)", "PIT was not run"),
    "hooks": (hook_scope, "Hook tests skipped (M2-207.1)", "The hook tests were not run"),
}


def step_output(command: str) -> int:
    """Prints the step output `<command>=skip|run`. A skip is also written to the job summary, with why; only the top level of each
    path goes into it."""
    decide, title, not_run = SKIPPABLE[command]
    paths = changed_paths()
    answer = decide(paths)
    print(f"{command}={answer}")
    if answer == "skip" and paths:
        places = ", ".join(sorted({p.split("/")[0] + "/" if "/" in p else p for p in paths}))
        text = (
            f"### {title}\n\n"
            f"{not_run}: none of the {len(paths)} changed path(s) of this pull request ({places}) is an input of it "
            "(scripts/ci_scope.py). Every run on main runs it.\n"
        )
        print(text, file=sys.stderr)
        summary = os.environ.get("GITHUB_STEP_SUMMARY")
        if summary:
            with open(summary, "a", encoding="utf-8") as f:
                f.write(text)
    return 0


def main(argv: list[str]) -> int:
    if argv[1:2] == ["gradle-exclude"] and len(argv) == 2:
        print("" if scope() == "run" else "-x testLicenseeGate")
        return 0
    if len(argv) == 2 and argv[1] in SKIPPABLE:
        return step_output(argv[1])
    if argv[1:] == ["local-scope"]:
        print(local_scope())
        return 0
    if argv[1:] == ["local-steps"]:
        print(local_steps())
        return 0
    if argv[1:2] == ["selftests"]:
        if len(argv) == 2:
            return selftests(SELFTESTS)
        if argv[2] == "--scripts" and len(argv) > 3:
            return selftests(argv[3:])
    print("usage: ci_scope.py selftests [--scripts FILE...] | gradle-exclude | emulator | documents | pit | hooks | local-scope | local-steps", file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
