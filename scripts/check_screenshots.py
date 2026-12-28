"""Checks that the screenshot gate (M1-03) is wired into verify.sh and CI.

  * verify.sh runs the gate's tests, this check and `scripts/screenshots.sh verify` as active steps,
  * ci.yml's `tasks` job runs the tests and this check; the `screenshots` job (ci.yml or ci-slow.yml, M2-206) runs the gate, then uploads the Roborazzi
    diffs when a step failed (a pinned actions/upload-artifact step after the gate), and none of the three
    commands' steps can be skipped (`if:`, except the gate on the documents-only answer, M2-278),
    allowed to fail (`continue-on-error`) or neutered (a folded `|| true`
    line). It is its own job because test_ci_scope.py forbids `if:` in the jobs that are required checks.
  * the golden set under app/src/test/screenshots is exactly, for every screen found by name, the pairwise set of GoldenCases.kt
    (M2-75: light and dark x en and da, Danish light and English dark at 200 %, offline cases on the Lists and open-list screens;
    valid, small, all different), and TallyApp is always required;
    plus the fixed LauncherIcon_{adaptive,background,foreground,monochrome} set, required whole once any one is present;
  * the Roborazzi build setup compares exactly: no colour distance, shift or changed-pixel tolerance anywhere, and every
    Roborazzi capture call passes ScreenshotOptions.exact;
  * M2-209: screenshots.sh verify compares, and runs only the test classes its --tests filters name; every class that compares
    a golden is one of them, and the unit job and the build leave no app test out, so no test falls between the two jobs;
  * captureRoboImage in app/src/test is called only on a Bitmap (the fresh frame of GoldenCapture.kt), never on a node or onRoot() (#506);
  * every Compose UI test in androidTest (any rule or runner) turns the ATF accessibility checks on, runs them on the
    screen, and none turns them off (P15).
Run: python3 -I scripts/check_screenshots.py  (exit 1 and one line per problem).
"""

import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))  # python3 -I leaves the script's directory off sys.path
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
from check_test_results import CLASS, PACKAGE, test_classes_in  # noqa: E402  # justified: needs the path line above

ROOT = Path(__file__).resolve().parent.parent
TESTS_CMD = "python3 -I scripts/test_screenshots.py"
CHECK_CMD = "python3 -I scripts/check_screenshots.py"
GATE_CMD = "./scripts/screenshots.sh verify"
VERIFY_STEPS = (f"step screenshots-tests {TESTS_CMD}", f"step screenshots-wiring {CHECK_CMD}", f"step screenshots {GATE_CMD}")
DIFF_PATH = "app/build/outputs/roborazzi"
GOLDEN_DIR = "app/src/test/screenshots"
GOLDEN_NAME = re.compile(r"(?P<screen>[A-Za-z][A-Za-z0-9]*)_(?:en|da)_(?:light|dark)(?:_font200)?(?:_offline)?\.png")
# M2-75: the screens that show an offline state (the Lists, Archived and open-list screens, M2-35's banner)
OFFLINE_SCREENS = ("ArchivedLists", "ArchivedListsFiltered", "ListsScreen", "OpenListCollection", "OpenListEmpty", "OpenListPlain")


def screen_goldens(screen: str) -> tuple[str, ...]:
    """The goldens one screen needs: the pairwise set (M2-75, docs/TESTING.md section 4, GoldenCases.kt).

    Light and dark in en and da at 100 % online, Danish light at 200 % and English dark at 200 %. On an offline screen the
    English dark 200 % one is taken offline and Danish light at 100 % offline is added (seven cases cover every pair of the four factors).
    """
    base = tuple(f"{screen}_{lang}_{mode}.png" for lang in ("en", "da") for mode in ("light", "dark")) + (f"{screen}_da_light_font200.png",)
    if screen in OFFLINE_SCREENS:
        return base + (f"{screen}_en_dark_font200_offline.png", f"{screen}_da_light_offline.png")
    return base + (f"{screen}_en_dark_font200.png",)


# M1-131: the launcher icon is no screen, so its goldens are a fixed set of layers (LauncherIconRenderTest). They are
# expected as a whole as soon as one is present, and any other LauncherIcon_* file is unexpected.
ICON_GOLDENS = tuple(f"LauncherIcon_{layer}.png" for layer in ("adaptive", "background", "foreground", "monochrome"))

GOLDENS = screen_goldens("TallyApp")  # the screen there is today; later screens add their own set, found by name
MAX_GOLDEN_BYTES = 300 * 1024  # the guards.sh limit for a PNG
EXACT_OPTIONS = ("ThresholdValidator(0f)", "maxDistance = 0f", "hShift = 0", "vShift = 0")
TOLERANCE = re.compile(r"changeThreshold|ThresholdValidator\(|SimpleImageComparator\(|(?:resultValidator|imageComparator)\s*=")
INPUT_PROBLEM = "app/build.gradle.kts must declare src/test/screenshots as an input of the test tasks (else verify skips when only goldens changed)"
TOKENS_PROBLEM = (
    "app/build.gradle.kts must pass design/tokens.json to the test tasks as a TokensArgs argument provider with an @get:InputFile "
    "(a plain systemProperty tracks no content and puts the absolute path into the cache key)"
)
OPTIONS_FILE = "app/src/test/kotlin/dk/bjarkebjarke/tally/ScreenshotOptions.kt"
COMPOSE_TEST = re.compile(r"create\w*ComposeRule|run\w*ComposeUiTest")
CAPTURE_CALL = re.compile(r"\bcapture\w*Robo\w*\(|\bRoborazziRule\(")
EXACT_ARGUMENT = re.compile(r"roborazziOptions\s*=\s*ScreenshotOptions\.exact\s*(?:,|\)|$)")
# M2-278: the gate may skip only on the documents-only answer of the step below, which runs before it; no answer runs it.
SKIP_IF = "steps.scope.outputs.documents != 'skip'"
SCOPE_STEP = (
    '      - name: does this change need this job? (M2-278)\n        id: scope\n        run: python3 -I scripts/ci_scope.py documents >> "$GITHUB_OUTPUT"\n'
)
PINNED = re.compile(r"uses:\s*actions/upload-artifact@[0-9a-f]{40}(?:\s|$)")


def _active_lines(text: str) -> list[str]:
    return [ln.strip() for ln in text.splitlines() if ln.strip() and not ln.strip().startswith("#")]


def _job_steps(ci: str, job: str) -> list[str]:
    """One job of a workflow as a list of step texts."""
    m = re.search(rf"^  {job}:\n(.*?)(?=^  [A-Za-z][\w-]*:[ \t]*$|\Z)", ci, re.S | re.M)
    if m is None:
        return []
    return [s for s in re.split(r"(?m)^      - ", m.group(1))[1:]]


def _runs(step: str, command: str) -> bool:
    return any(ln.removeprefix("- ") == f"run: {command}" for ln in _active_lines(step))


def _folded(step: str, entry: str) -> bool:
    """True if the line after `<entry>` is indented further: YAML folds it into the value (`|| true`, extra flags, `&& false`)."""
    lines = step.splitlines()
    for i, ln in enumerate(lines[:-1]):
        if ln.strip().removeprefix("- ") == entry:
            indent = len(ln) - len(ln.lstrip())
            nxt = lines[i + 1]
            if nxt.strip() and len(nxt) - len(nxt.lstrip()) > indent:
                return True
    return False


def _scope_problems(home: str, before: list[str], steps: list[str]) -> list[str]:
    """The answer the gate's `if:` reads: exactly SCOPE_STEP before it, the one step of that id, on a checkout with the first parent."""
    want = _active_lines(SCOPE_STEP.removeprefix("      - "))
    problems = []
    if not any(_active_lines(s) == want for s in before):
        problems.append(f"{home} screenshot gate skips on an answer, but the step that gives it (SCOPE_STEP) does not come before it")
    if sum(ln.removeprefix("- ") == "id: scope" for s in steps for ln in _active_lines(s)) != 1:
        problems.append(f"{home} screenshots job must have exactly one step with id: scope")
    if not any("uses: actions/checkout@" in s and "fetch-depth: 2" in _active_lines(s) for s in before):
        problems.append(f"{home} screenshots job: the checkout must have fetch-depth: 2, or the answer is never `skip`")
    return problems


def wiring_problems(root: str | Path) -> list[str]:
    root = Path(root)
    problems: list[str] = []
    verify = _active_lines((root / "scripts/verify.sh").read_text())
    problems += [f"verify.sh has no active step: {want}" for want in VERIFY_STEPS if want not in verify]

    files = ci_jobs.read(root)
    home, text, placed = ci_jobs.find(files, "screenshots")
    problems += placed
    for name, job, body, cmds in ((ci_jobs.CI, "tasks", files[ci_jobs.CI], (TESTS_CMD, CHECK_CMD)), (home, "screenshots", text, (GATE_CMD,))):
        steps = _job_steps(body, job)
        problems += [f"{name} {job} job has no step running: {cmd}" for cmd in cmds if not any(_runs(s, cmd) for s in steps)]
        for cmd in cmds:
            for step in (s for s in steps if _runs(s, cmd)):
                conditions = [ln for ln in _active_lines(step) if ln == "if:" or ln.startswith(("if: ", "- if: "))]
                if conditions and not (cmd == GATE_CMD and conditions == [f"if: {SKIP_IF}"]):
                    problems.append(f"{name} step running {cmd} has if:")
                if _folded(step, f"run: {cmd}"):
                    problems.append(f"{name} step running {cmd} is followed by a more-indented line (a folded `|| true` or extra arguments)")
    steps = _job_steps(text, "screenshots")
    gate = next((i for i, s in enumerate(steps) if _runs(s, GATE_CMD)), None)
    if gate is not None and "continue-on-error" in steps[gate]:
        problems.append(f"{home} screenshot gate step has continue-on-error")
    if gate is not None and f"if: {SKIP_IF}" in _active_lines(steps[gate]):
        problems += _scope_problems(home, steps[:gate], steps)
        if _folded(steps[gate], f"if: {SKIP_IF}"):
            problems.append(f"{home} screenshot gate's if: is followed by a more-indented line, which adds to the condition")

    upload = next((i for i, s in enumerate(steps) if "uses: actions/upload-artifact@" in s), None)
    if upload is None:
        problems.append(f"{home} screenshots job has no actions/upload-artifact step")
        return problems
    step = steps[upload]
    lines = _active_lines(step)
    if not PINNED.search(step):
        problems.append(f"{home} upload-artifact must be pinned to a 40-character commit SHA")
    if "if: failure()" not in lines:
        problems.append(f"{home} screenshot-diffs upload must have if: failure()")
    if f"path: {DIFF_PATH}" not in lines:
        problems.append(f"{home} screenshot-diffs upload must have path: {DIFF_PATH}")
    if gate is not None and upload < gate:
        problems.append(f"{home} screenshot-diffs upload must come after the screenshot gate step")
    return problems


def golden_problems(root: str | Path) -> list[str]:
    folder = Path(root) / GOLDEN_DIR
    problems: list[str] = []
    present: dict[str, Path] = {p.name: p for p in folder.glob("*")} if folder.is_dir() else {}
    screens = sorted({m.group("screen") for name in present if (m := GOLDEN_NAME.fullmatch(name))} | {"TallyApp"})
    wanted = [name for screen in screens for name in screen_goldens(screen)]
    if any(name.startswith("LauncherIcon_") for name in present):
        wanted += ICON_GOLDENS
    problems += [f"missing golden {GOLDEN_DIR}/{name}" for name in wanted if name not in present]
    problems += [f"unexpected file {GOLDEN_DIR}/{name}" for name in sorted(present) if name not in wanted]
    seen: dict[bytes, str] = {}
    for name in wanted:
        if name not in present:
            continue
        data = present[name].read_bytes()
        if not data.startswith(b"\x89PNG\r\n\x1a\n"):
            problems.append(f"{GOLDEN_DIR}/{name} is not a PNG")
        elif len(data) > MAX_GOLDEN_BYTES:
            problems.append(f"{GOLDEN_DIR}/{name} is over 300 KB")
        elif data in seen:
            problems.append(f"{GOLDEN_DIR}/{name} and {seen[data]} are identical")
        else:
            seen[data] = name
    return problems


def _calls(text: str, opener: re.Pattern[str]) -> list[str]:
    """The argument text of each call whose opening matches the regex `opener` (up to its balanced closing parenthesis)."""
    calls: list[str] = []
    for m in opener.finditer(text):
        depth, i = 1, m.end()
        while i < len(text) and depth:
            depth += {"(": 1, ")": -1}.get(text[i], 0)
            i += 1
        calls.append(text[m.end() : i - 1].strip())
    return calls


def build_problems(root: str | Path) -> list[str]:
    root = Path(root)
    problems: list[str] = []
    if "alias(libs.plugins.roborazzi)" not in (root / "app/build.gradle.kts").read_text():
        problems.append("app/build.gradle.kts does not apply the Roborazzi plugin")
    if not re.search(r"(?m)^roborazzi = \{ id = ", (root / "gradle/libs.versions.toml").read_text()):
        problems.append("libs.versions.toml has no roborazzi plugin")
    # files(fileTree(..)), not dir(..): a directory input must exist, a file tree may be empty (R1-07).
    if not re.search(r'inputs\s*\.files\(\s*fileTree\("src/test/screenshots"\)', (root / "app/build.gradle.kts").read_text()):
        problems.append(INPUT_PROBLEM)
    gradle = (root / "app/build.gradle.kts").read_text()
    if not (
        re.search(r"@get:InputFile[^)]*\)?[^)]*\bval tokensFile\b", gradle)
        and "-Dtally.tokensFile=" in gradle
        and re.search(r"jvmArgumentProviders\.add\(\s*TokensArgs\(", gradle)
    ) or re.search(r"systemProperty\(\s*\"tally\.tokensFile\"", gradle):
        problems.append(TOKENS_PROBLEM)
    options = root / OPTIONS_FILE
    text = options.read_text() if options.is_file() else ""
    if not all(want in text for want in EXACT_OPTIONS) or len(re.findall(r"ThresholdValidator\(", text)) != 1:
        problems.append("ScreenshotOptions.kt must compare exactly: " + ", ".join(EXACT_OPTIONS))
    for source in sorted((root / "app/src/test").rglob("*.kt")):
        text, name = source.read_text(), source.relative_to(root)
        if source != options and TOLERANCE.search(text):
            problems.append(f"{name} sets a comparison tolerance")
        # Every capture entry point defaults to Roborazzi's own options, which forgive a colour distance of 0.007 per pixel
        # (R1-04, R2-14); `.exact.copy(..)` would undo the exactness too, so the argument must end at the comma or the call.
        if any(not EXACT_ARGUMENT.search(call) for call in _calls(text, CAPTURE_CALL)):
            problems.append(f"{name} captures without roborazziOptions = ScreenshotOptions.exact")
    return problems


CAPTURE_IMAGE = re.compile(r"\bcaptureRoboImage\(")
BITMAP_RECEIVER = re.compile(r"(?i)^(?:captureFreshFrame|\w*bitmap)$")
BITMAP_FUN = re.compile(r"fun\s+(?:<[^>]*>\s*)?Bitmap\.")


def _receiver_is_bitmap(text: str, call: int) -> bool:
    """Whether `captureRoboImage(` at index `call` has a Bitmap receiver, judged by name (no type information: a heuristic).

    An explicit receiver counts when its last segment is captureFreshFrame() or a name ending in `bitmap` (goldenBitmap(), bitmap,
    Bitmap.createBitmap(..)) and no segment of its chain is captureToImage() (R1-01). Without one, the nearest function above must be
    an extension on Bitmap. Known limits (it reads text, not types): a variable named like a Bitmap is trusted, a receiver-less call in
    a lambda inside a `fun Bitmap.x()` or in `with(node) { .. }` is judged by the function above it, a `//` inside a string literal
    hides the rest of its line, and parentheses inside strings count when matching a receiver call.
    """
    before = text[:call].rstrip()
    if before.endswith("."):
        names: list[str] = []  # the segments of the receiver chain, last first
        while before.endswith("."):
            before = before[:-1].rstrip()
            if before.endswith(")"):
                depth, i = 0, len(before)
                while i > 0:
                    i -= 1
                    depth += {")": 1, "(": -1}.get(before[i], 0)
                    if depth == 0:
                        break
                before = before[:i].rstrip()
            name = re.search(r"\w*$", before)
            names.append(name.group() if name else "")
            before = before[: name.start()].rstrip() if name else before
        # captureToImage() copies the window's last frame (the stale frame of #448, #501), whatever it is turned into afterwards
        return "captureToImage" not in names and bool(BITMAP_RECEIVER.match(names[0]))
    fun = before.rfind("fun ")
    return fun >= 0 and bool(BITMAP_FUN.match(before[fun:]))


def capture_problems(root: str | Path) -> list[str]:
    """#506: a golden captured from a node or onRoot() copies the window's stale last frame (#448, #501); only a Bitmap may be captured."""
    root = Path(root)
    problems: list[str] = []
    for source in sorted((root / "app/src/test").rglob("*.kt")):
        text = re.sub(r"//[^\n]*", "", source.read_text())
        if any(not _receiver_is_bitmap(text, m.start()) for m in CAPTURE_IMAGE.finditer(text)):
            problems.append(
                f"{source.relative_to(root)} calls captureRoboImage on a receiver that is not a Bitmap "
                "(use captureGolden or goldenBitmap() from GoldenCapture.kt)"
            )
    return problems


SELECTED_RUN = re.compile(r"(?m)^\s*(?:if ! )?\./gradlew [^\n#]*:app:testDebugUnitTest [^\n#]*-Proborazzi\.test\.verify=true(?=[ ;])[^\n#]*")
TEST_FILTER = re.compile(r"--tests '(\*[\w.*]*)'")
GOLDEN_CAPTURE = re.compile(r"\bcaptureGolden\b|\bcapture\w*Robo\w*|\bRoborazziRule\b")  # bare names: imports and references too
CAPTURE_HELPER = "app/src/test/kotlin/dk/bjarkebjarke/tally/GoldenCapture.kt"
HELPER_FUNCTIONS = {"goldenBitmap", "captureGolden"}  # a further wrapper there would be a capture the names above miss
# A top-level declaration (column 0) that a test class in another file could call or extend.
SHAREABLE = re.compile(
    r"(?m)^(?:@\S+[ \t]+)*(?:(?:internal|public|inline|suspend|const|data|lateinit|sealed|fun|override|operator|infix|tailrec)\s+)*"
    r"(?:fun|val|var|object|interface|typealias)\b|^(?:(?:internal|public)\s+)*(?:abstract|open)\s+class\b"
)
# A string literal is matched first, so a `//` inside it starts no comment.
STRING_OR_COMMENT = re.compile(r'("(?:\\.|[^"\\\n])*")|//[^\n]*|/\*(?s:.*?)\*/')
BUILD_FILTER = re.compile(
    r"(?<![.\w])filter\s*(?:\{|\.(?:include|exclude|set|is))|TestsMatching|(?:include|exclude)(?:Categories|Tags|Engines)|setExcludes|\bexclude\([^)\n]*Test"
)


def _code(text: str) -> str:
    """Kotlin source without its comments."""
    return STRING_OR_COMMENT.sub(lambda m: m.group(1) or "", text)


def selection_problems(root: str | Path) -> list[str]:
    """M2-209: the screenshots job runs the tests its --tests filters name, the unit job every app test. It reads text, not types.

    Sharing a capture is judged by top-level declarations only (R2-01). Not covered: a capture that another class reaches through a
    member of a screenshot test class (a function, property, nested or companion object that is not private, a constructor or `init`
    of a nested class). Review has to catch that; members cannot be judged by text without refusing valid tests.
    """
    root = Path(root)
    problems: list[str] = []
    run = SELECTED_RUN.search((root / "scripts/screenshots.sh").read_text())
    if run is None:
        return ["screenshots.sh verify must compare: ./gradlew .. :app:testDebugUnitTest -Proborazzi.test.verify=true .."]
    filters = TEST_FILTER.findall(run.group())
    if not filters:
        problems.append("screenshots.sh verify must name the screenshot tests with --tests '*<class name pattern>'")
    selected = [re.compile(re.escape(f).replace(r"\*", ".*")) for f in filters]
    for source in sorted(p for p in root.glob("app/src/test*/**/*") if p.suffix in (".kt", ".java")):
        name = source.relative_to(root).as_posix()
        text = _code(source.read_text())
        if name == CAPTURE_HELPER:
            declared = set(re.findall(r"\bfun\s+(?:[\w.]+\.)?(\w+)", text))
            if declared - HELPER_FUNCTIONS or re.search(r"\b(?:class|object|interface)\s+\w", text):
                problems.append(f"{name} may declare only goldenBitmap and captureGolden: the selection check knows a capture by its name")
            continue
        if not GOLDEN_CAPTURE.search(text):
            continue
        package = PACKAGE.search(text)
        prefix = f"{package.group(1)}." if package else ""
        classes = test_classes_in(text)
        unselected = [c for c in classes if not any(f.fullmatch(c) for f in selected)]
        # any other class that is not private: a test class could call or extend it
        unselected += [prefix + d.group(2) for d in CLASS.finditer(text) if "private" not in d.group(1).split() and prefix + d.group(2) not in classes]
        if unselected or not classes:
            what = ", ".join(unselected) or "no test class"
            problems.append(f"{name} compares a golden but the screenshots job does not run it ({what}): name the class *ScreenshotTest")
        if SHAREABLE.search(text):
            problems.append(f"{name} compares a golden in a file that other tests could share: keep top-level helpers private, classes final")

    ci = (root / ".github/workflows/ci.yml").read_text()
    runs = [ln for step in _job_steps(ci, "unit") for ln in _active_lines(step) if ln.startswith("./gradlew ")]
    runs_all = any(re.search(r" testDebugUnitTest(?= |$)", ln) for ln in runs)
    if not runs_all or any(re.search(r"--tests|(?:-x|--exclude-task)[\s=]+(?::app:)?testDebugUnitTest", ln) for ln in runs):
        problems.append("ci.yml unit job must run testDebugUnitTest with no --tests filter and no -x: it runs every app test")
    convention = sorted(p.relative_to(root).as_posix() for p in root.glob("build-logic/*/src/**/*.kt"))
    for build in ("app/build.gradle.kts", "build.gradle.kts", *convention):
        if BUILD_FILTER.search(_code((root / build).read_text())):
            problems.append(f"{build} filters the tests of a test task, so a test could be left out of both jobs")
    return problems


def accessibility_problems(root: str | Path) -> list[str]:
    root = Path(root)
    problems: list[str] = []
    if "androidTestImplementation(libs.compose.ui.test.junit4.accessibility)" not in (root / "app/build.gradle.kts").read_text():
        problems.append("app/build.gradle.kts does not add compose.ui.test.junit4.accessibility to androidTestImplementation")
    for source in sorted(root.glob("**/src/androidTest/**/*.kt")):
        text, name = source.read_text(), source.relative_to(root)
        if COMPOSE_TEST.search(text) and "enableAccessibilityChecks()" not in text:
            problems.append(f"{name} uses a Compose test rule but never calls enableAccessibilityChecks()")
        elif COMPOSE_TEST.search(text) and "tryPerformAccessibilityChecks()" not in text:
            # The checks run only inside actions (performClick and so on); assertions and captureToImage() run none (R1-03).
            problems.append(f"{name} never calls tryPerformAccessibilityChecks(), so the checks never evaluate the screen")
        if "disableAccessibilityChecks" in text:
            problems.append(f"{name} calls disableAccessibilityChecks()")
    return problems


def main(root: str | Path = ROOT) -> int:
    problems = (
        wiring_problems(root) + golden_problems(root) + build_problems(root) + capture_problems(root) + selection_problems(root) + accessibility_problems(root)
    )
    for p in problems:
        print(f"check_screenshots: {p}")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
