"""Build guards (M1-51, M1-58 and M1-59, issue 257, checklist follow-ups 3, 4 and 5 in docs/ANDROID-BEST-PRACTICES.md): the targetSdk
floor, the manifest cleartext and backup rules, and catalog-only coordinates.

1. targetSdk floor. Every `targetSdk` in a Gradle build file (`*.gradle.kts`, `*.gradle`) is a literal at or above TARGET_SDK_FLOOR, the Play minimum for new
apps and updates (36 since 2026-08-31). A value this script cannot read (an expression, a variable, a preview) fails too, and so does any
other way of setting it (a qualifier or call chain it does not know), and so does a tree with no targetSdk at all, so a moved or renamed
build file cannot make the check pass vacuously. Comments and strings are ignored.

2. Manifest. No `android:usesCleartextTraffic` or `cleartextTrafficPermitted` other than "false" (every manifest and every network security
   config under `res/xml*`), and an `<application>` whose `allowBackup` is not "false" (a missing one counts as true in the main manifest;
   an overlay manifest inherits it) must have both `android:dataExtractionRules` and `android:fullBackupContent`, each `@xml/<name>` with
   that file present. A value that is not a literal, an unreadable file, and a tree with no manifest that has an `<application>` fail too.
   Attributes are read by namespace (`android:` in a manifest, none in a network security config), so a `tools:` attribute cannot hide one.
   An overlay manifest (`src/<set>/`) without `allowBackup` is skipped only when its module has a main manifest with an `<application>`.
   Scope exceptions: files of a `src/androidTest/` source set are not checked for cleartext (the test APK talks plain HTTP to the
   Auth emulator on 10.0.2.2 and is never shipped), and such a manifest without `allowBackup` needs no main manifest; every other source
   set is checked. M2-42, M2-50.2: a network security config of :app's `src/benchmark/` or `src/debug/` (the benchmark and debug build
   types, never shipped: bundleRelease builds release only) may permit cleartext only on top-level `<domain-config>`s that name
   10.0.2.2 alone, without subdomains and with no nested `<domain-config>` (it would inherit the permission); their manifests are
   checked like any other, so `usesCleartextTraffic` stays off. M2-64: the same exception covers the network security config in
   `processdeath/src/main/res/` alone (the test module whose own process seeds the Auth emulator; it is a com.android.test APK, never shipped).

3. Catalog-only coordinates (M1-59, follow-up 3). Libraries and plugins come from gradle/libs.versions.toml as `libs.<name>`. A Gradle file
   fails on: a string literal that starts with a literal `group:artifact` anywhere inside a `dependencies { }` block (so any
   configuration, Kotlin or Groovy, wrapped in `platform(...)` or not, in `constraints` too; also `dependencies.apply { }`, `run`,
   `also`, `with` and `with(dependencies) { }`); group notation with a literal group (named arguments, a Groovy map, `mapOf`) and
   the positional `(group, name, ...)` form there (`exclude` is not a declaration); outside such a block `add(<conf>, "g:a...")`,
   `dependencies.<conf>("g:a...")`, `force`, `useModule`, `useTarget` (also in group notation), `platform`, `enforcedPlatform`,
   `module` and `create` with a literal coordinate, and one in a `forcedModules` assignment; a literal version
   (`id(...) version "1"`, `.version("1")`, `useVersion("1")`, and `version = "1"` or `strictly("1")` in a dependencies block); and
   a version catalog declared in Gradle code (`versionCatalogs`).
   A literal that has to stay says why in a comment on its line: `// justified: <at least 3 words>` (the rule of scripts/guards.sh).
   No Gradle file, or no dependency declaration in any `dependencies { }` block, fails too. Known gaps (it reads text, not the build):
   a coordinate held in a variable or with an interpolated group (`"$g:a:1"`), and a declaration made through a helper function.

4. Convention plugins (M1-46, issue 217). No Gradle file or build-logic/ Kotlin source reaches other projects: any use of `allprojects`,
   `subprojects` or `childProjects` (also `getAllprojects()` and the like, so a read such as `allprojects.flatMap { ... }` too; M1-68 part B3,
   issue 48), member access on (also after `?` or `!!`) or a configure block for `project(...)`/`findProject(...)`, a `project(path, ...)`
   call with an Action or lambda argument, `evaluationDependsOn`, and
   `gradle.allprojects`/`beforeProject`/`afterProject`/`projectsLoaded`/`projectsEvaluated`. M1-84 (isolated projects): any `rootProject`
   (also `getRootProject()`, passed, held in a variable or in string template code, `gradle.rootProject { }`) other than
   `isolated.rootProject`, which reads the root's directory; in a settings file `rootProject` is the project descriptor, so there only
   `rootProject.name`, `.buildFileName` and `.projectDir` pass. `parent` and `getParent` on any receiver (also a reference such as
   `Project::getParent`; File.parent and Path.parent share the name and fail closed, use `parentFile`). A `project(...)`/`findProject(...)`
   that is not a direct argument of a dependency declaration (an allowlist: a call that is a whole statement in a `dependencies { }` block,
   `"conf"(...)`, Groovy `conf project(...)`, or `dependencies.<conf>(...)`, with only `testFixtures`/`platform`/`enforcedPlatform` in
   between), so one held in a variable or in `configure(listOf(project(...))) { }` fails; so does a callable reference (`::project`, Groovy
   `.&project`) and a quoted `project`/`findProject` call. A backticked name counts as the plain one. Kotlin reaches a name at run time
   only through Gradle's property lookup, the Groovy builder and reflection, so those fail as a class (DYNAMIC_API): `withGroovyBuilder`,
   `properties`, the KClass members API, `javaClass`, method lookups (`getMethod`, `methods` and the like), field lookups (`getField(s)`,
   `getDeclaredField(s)`, a `.fields` member, a bare `declaredFields`, a bare `fields`, also a local variable; issue 400), bean lookups
   (`Introspector`, `BeanInfo`, `PropertyDescriptor`, `propertyDescriptors`, `readMethod`, `writeMethod`, `Expression`), and the packages
   `java.beans`, `java.lang.reflect`, `java.lang.invoke`, `kotlin.reflect`, `org.gradle.internal` and the Groovy runtime (`groovy.lang`,
   `org.codehaus.groovy`) by name, any identifier ending in `DynamicObject` or starting `invokeMethod` (issue 400), and
   `property`/`findProperty`/`hasProperty` with anything but a plain string literal that is not a denied name. So do the APIs that hand out
   a Project without naming it: `.project`/`getProject()` on a task or any other receiver and `::getProject`, `findByPath`, `getByPath`,
   `dependencyProject`, `taskGraph`, and the APIs that hand out another project's tasks: `buildDependencies`, `taskDependencies` and
   `getDependencies` (PROJECT_GETTERS), and `GroovyObject`, `InvokerHelper`, `asDynamicObject` and `MethodHandles`.
   Kotlin text is lexed as Kotlin: block comments nest and a backticked name is one token. Groovy
   resolves every name at run time, so a .gradle file is read by allowlist: it uses only the identifiers in GROOVY_IDENTIFIERS (what the
   licensee policy needs, keywords and the plugins and dependencies DSL), and none of the forms that name something without an identifier:
   a string literal used as a name (after `.`, `.&` or `.@`, called, in command syntax such as `project ':app', { }` or `project':b'`), a
   method pointer, field access or dynamic member (`.&`, `.@`, `.(expr)`), a subscript whose key is not an integer, a slashy string, and a
   `\\uXXXX` escape anywhere (PR 384 R1 to R3). A .gradle file declares no project dependency either: a closure can pose as a configuration
   (`ok project(':b')`). A project dependency (`implementation(project(":x"))`, `dependencies.project(mapOf(...))`) is fine. One finding
   per line. Known gaps: check 4 reads text, so a Kotlin API it does not list that returns a Project or another project's task, a Project
   behind an implicit receiver (`otherTask.run { project }`), or a Project reached through a helper function, passes; Gradle's isolated
   projects mode is what enforces this in the build (M1-98). Fails closed on: a Kotlin parameter or named argument called `parent`,
   File.parent, a settings plugin in build-logic/ Kotlin that reads `settings.rootProject`, and a Groovy `conf project(':a'),
   project(':b')` list.
   Every module in settings.gradle.kts
   `include(...)` applies exactly one module convention plugin (MODULE_CONVENTION) and does not set again what they own (see OWNED). build-logic/ sets no
   targetSdk (check 1 reads Gradle files only).
   M2-113 (issue 1202): a Kotlin test source that names a path Gradle does not track (outside its module, such as `"../../app/src/main"`,
   or an own source set other than main and test; a read of `../..` stands for every other module's src) needs that directory (or a parent,
   or an `include("dir/**")` of a file tree, joined to its base; an `exclude` or another wildcard declares nothing) as a string in an
   `inputs.dir/files/file(...)` call inside a Test task block of the module's build.gradle.kts; Gradle cannot see a
   File built at run time, so the test task would stay UP-TO-DATE or cached after a change there.
   No settings.gradle.kts: the module part is skipped (the real-repository test reads four).
   The root build's `val tallyModules = listOf(...)` names exactly the settings modules, and detekt depends on each one's
   `tallyChecks` by task path (aggregation_problems; M1-68 part B2: each module runs its own checks, the root reads none).

5. Isolated projects (M1-98). gradle.properties sets `org.gradle.isolated-projects=true`, so Gradle itself rejects at configuration
   time the cross-project access check 4 can only read in the text. The file is read as java.util.Properties reads it (`#`/`!` comments,
   `=`, `:` or whitespace separators, backslash continuations and escapes; the last definition wins), and the value must be exactly
   `true`. No other gradle.properties key names the mode (`systemProp.`..., another spelling, the deprecated `org.gradle.unsafe.` name,
   M2-382.7), and no shell script, gradlew, git hook or
   .github yaml file names it outside a `#` comment line, and no scripts/*.py or *.nix passes it as a Gradle argument (`-D`, `-P`,
   `--project-prop`), so nothing turns it off on the command line. No settings.gradle.kts: skipped.

6. Kover filters (issue 386). The `filters { }` of the `kover { }` block in the root build.gradle.kts, which the aggregate "overall line
   coverage" rule applies, and in app/build.gradle.kts, which KoverExclusionsTest judges, hold the same code (comments and layout aside): a
   root filter that is too broad (say `annotatedBy("javax.inject.Singleton")`) leaves out hand-written classes while every gate stays green.
   A missing filters block fails; no `kover { }` block in either file skips it. Any other way to reach the filters (a dotted
   `reports.filters`, `kover.reports.filters`, `filtersAppend`, a `configure<...>` block) fails, except the one read in the statement
   (its lines, by indentation) of app/build.gradle.kts's `val koverFilterSets`.

7. Property delegates (M2-382.2). Gradle 10 removes the Kotlin DSL delegates, so no `*.gradle.kts` file or build-logic/ Kotlin source
   delegates with `by` to `creating`, `registering`, `getting`, `existing` (bare or on a container), `project`, `settings`, `extra`,
   `extensions`, `rootProject`, `tasks`, `configurations`,
   `sourceSets`, `buildTypes`, `signingConfigs` or `productFlavors` (use `create`, `register`, `getByName`, `named`, `property` and the like).
   Comments and strings are ignored. Known gap: a delegate to a `Property`, a provider, a container held in a variable or in
   parentheses, or a receiver whose arguments nest parentheses reads like any other delegation; Kotlin class delegation to a parameter
   with one of those names is flagged too. gradle.properties with `org.gradle.parallel=true` also sets `org.gradle.tooling.parallel`
   to `true` or `false`, which Gradle 10 requires when an IDE builds the model.

8. Lint on the JVM modules (M2-382.3). Where a Gradle file applies the tally.jvm.library convention plugin, build-logic's configureJvmModule
   applies `com.android.lint` with `warningsAsErrors = true` and `abortOnError = true`, and app/build.gradle.kts keeps
   `checkDependencies = true`, so `:app:lintDebug` analyzes those modules. It reads text: a module's own `lint { }` block is not seen.

Run: python3 -I scripts/check_build_guards.py [repo root]   (exit 1 and one `build-guards: ...` line per problem; one line when fine)
"""

import os
import posixpath
import re
import sys
import xml.etree.ElementTree as ET
from collections.abc import Iterator, Sequence
from functools import partial

# Play: from 2026-08-31 new apps and updates must target API 36 or higher. Raise when the date changes; never lower.
TARGET_SDK_FLOOR = 36

PRUNE = {"build", ".gradle", "node_modules", ".git", ".idea", ".kotlin"}


def walk(root: str) -> Iterator[str]:
    """Relative paths (with `/`) of all files under root, without build output and tool directories."""
    for base, dirs, files in os.walk(root):
        dirs[:] = sorted(d for d in dirs if d not in PRUNE)
        for f in sorted(files):
            yield os.path.relpath(os.path.join(base, f), root).replace(os.sep, "/")


def gradle_files(root: str) -> list[str]:
    return [p for p in walk(root) if p.endswith(".gradle.kts") or p.endswith(".gradle")]


def read(root: str, rel: str) -> str:
    with open(os.path.join(root, *rel.split("/")), encoding="utf-8", errors="replace") as f:
        return f.read()


# -- source text without comments --------------------------------------------------------------------------------------------------

TEMPLATE_NAME = re.compile(r"\$[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*")  # `$name`, Groovy `$a.b.c`


def strip(text: str, blank_strings: bool = False, strings: list[int] | None = None, templates: bool = False, kotlin: bool = False) -> str:
    """The text with every comment replaced by spaces (newlines kept, so offsets and lines stay); with blank_strings also the
    contents of string literals. Reads Kotlin (`"..."` with `${...}`, `\"\"\"...\"\"\"`) and Groovy (`'...'`) strings. A list passed
    as strings receives the offset where the contents of each string literal start. With templates, blank_strings keeps the code of
    `${...}` and `$name` templates (`$a.b.c` for Groovy), so check 4 reads `"${rootProject.projectDir}"`. With kotlin, block comments
    nest and a backticked name is one token, as Kotlin lexes them (a quote inside either is not a string)."""
    out = list(text)
    n = len(text)

    def blank(a: int, b: int) -> None:
        for k in range(a, b):
            if out[k] != "\n":
                out[k] = " "

    def code(i: int, nested: bool) -> int:
        depth = 0
        while i < n:
            c = text[i]
            if text.startswith("//", i):
                j = text.find("\n", i)
                j = n if j < 0 else j
                blank(i, j)
                i = j
            elif text.startswith("/*", i):
                j, depth = i + 2, 1
                while j < n and depth:
                    if kotlin and text.startswith("/*", j):
                        depth, j = depth + 1, j + 2
                    elif text.startswith("*/", j):
                        depth, j = depth - 1, j + 2
                    else:
                        j += 1
                blank(i, j)
                i = j
            elif kotlin and c == "`":
                j = text.find("`", i + 1)
                i = n if j < 0 else j + 1
            elif c in "\"'":
                i = string(i)
            elif nested and c == "{":
                depth += 1
                i += 1
            elif nested and c == "}":
                if depth == 0:
                    return i + 1
                depth -= 1
                i += 1
            else:
                i += 1
        return i

    def string(i: int) -> int:
        start = i
        q = text[i]
        keep = []  # template code spans kept with templates
        triple = text.startswith(q * 3, i)
        i += 3 if triple else 1
        if strings is not None:
            strings.append(i)
        while i < n:
            c = text[i]
            if triple and text.startswith(q * 3, i):
                i += 3
                break
            if not triple and c == "\\":
                i += 2
                continue
            if not triple and c == q:
                i += 1
                break
            if not triple and c == "\n":  # an unterminated string ends at the line
                break
            if q == '"' and c == "$" and text.startswith("{", i + 1):
                j = code(i + 2, True)
                keep.append((i, j))
                i = j
                continue
            m = TEMPLATE_NAME.match(text, i) if q == '"' else None
            if m:
                keep.append((i + 1, m.end()))  # without the `$`, so the name reads as code
                i = m.end()
                continue
            i += 1
        if blank_strings:
            a = start + 1
            for k0, k1 in keep if templates else []:
                blank(a, k0)
                a = k1
            blank(a, max(a, i - 1))
        return i

    code(0, False)
    return "".join(out)


def line_of(text: str, offset: int) -> int:
    return text.count("\n", 0, offset) + 1


# -- targetSdk floor ----------------------------------------------------------------------------------------------------------------

# A statement that sets a target: `targetSdk = 36`, `targetSdk(36)`, `android.defaultConfig.targetSdk = 36`, `this.targetSdk = 36` and the
# setters `setTargetSdk(36)`, `setTargetSdkVersion(36)` (R1-01). A read (`val x = android.defaultConfig.targetSdk`, `f(x.targetSdk)`) is not
# at the start of a statement, so it never matches.
TARGET_STATEMENT = re.compile(r"(?:^|[{;])[ \t]*(?:\w+\??\.)*(setTargetSdk(?:Version)?|targetSdk(?:Version|Preview)?)\b(?=[ \t]*[=({]|[ \t]+[\w\"'])", re.M)
# Every mention of the name. One that is followed by `=`, `(`, `{` or a literal and was not read as a statement above could set a target in
# a form the pattern above does not know (`getByName("x").targetSdk = 30`, `a!!.targetSdk = 30`, a chain split over lines), so it fails
# closed (R2-01) instead of hiding a low value next to a plain one. A read (`f(x.targetSdk)`, `x.targetSdk == 36`, `targetSdk: Int`) is not.
TARGET_TOKEN = re.compile(r"(?<![\w$])(?:setTargetSdk(?:Version)?|targetSdk(?:Version|Preview)?)\b")
TARGET_SETS = re.compile(r"[ \t\r\n]*(?:=(?!=)|\(|\{)|[ \t]+[\d\"']")
TARGET_ASSIGN = re.compile(r"[ \t]*=[ \t]*(\d+)(?=[ \t]*(?:$|;|\}))", re.M)
TARGET_CALL = re.compile(r"[ \t]*\([ \t]*(\d+)[ \t]*\)")
TARGET_GROOVY = re.compile(r"[ \t]+(\d+)(?=[ \t]*(?:$|;|\}))", re.M)
TARGET_BLOCK = re.compile(r"[ \t\r\n]*\{[ \t\r\n]*version[ \t]*=[ \t]*release[ \t]*\([ \t]*(\d+)[ \t]*\)")


def scan_target_sdk(root: str) -> tuple[list[str], list[tuple[str, int, int]]]:
    """(problems, [(path, line, value)]) over every statement that sets a targetSdk in a Gradle file."""
    problems, values = [], []
    for p in gradle_files(root):
        text = strip(read(root, p), blank_strings=True)
        for m in TARGET_STATEMENT.finditer(text):
            name, end = m.group(1), m.end()
            line = line_of(text, m.start(1))
            if name == "targetSdkPreview":
                problems.append(
                    f"{p}:{line}: targetSdkPreview: a preview target is not accepted by Play; use a released targetSdk of at least {TARGET_SDK_FLOOR}"
                )
                continue
            r = TARGET_ASSIGN.match(text, end) or TARGET_CALL.match(text, end) or TARGET_GROOVY.match(text, end) or TARGET_BLOCK.match(text, end)
            if not r:
                problems.append(f"{p}:{line}: {name} is not a plain integer, so the floor of {TARGET_SDK_FLOOR} cannot be checked; write the number")
                continue
            value = int(r.group(1))
            values.append((p, line, value))
            if value < TARGET_SDK_FLOOR:
                problems.append(f"{p}:{line}: targetSdk {value} is below the Play minimum {TARGET_SDK_FLOOR}")
        statements = {m.start(1) for m in TARGET_STATEMENT.finditer(text)}
        for m in TARGET_TOKEN.finditer(text):
            if m.start() not in statements and TARGET_SETS.match(text, m.end()):
                problems.append(
                    f"{p}:{line_of(text, m.start())}: {m.group()} is set in a form this guard cannot read; "
                    f"write `targetSdk = <number>` as its own statement, so the floor of {TARGET_SDK_FLOOR} can be checked"
                )
    return problems, values


def target_sdk_values(root: str) -> list[tuple[str, int, int]]:
    return scan_target_sdk(root)[1]


def target_sdk_problems(root: str) -> list[str]:
    problems, values = scan_target_sdk(root)
    if not values and not problems:
        problems.append("no targetSdk found in any Gradle build file (the floor check would pass vacuously)")
    return problems


# -- 3. manifest -------------------------------------------------------------------------------------------------------------------------


def local(name: str) -> str:
    return name.rsplit("}", 1)[-1]


ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


def android_attrs(element: ET.Element) -> dict[str, str]:
    """The `android:` attributes of a manifest element by local name; `tools:` and other namespaces with the same local name are not read."""
    return {k[len(ANDROID_NS) :]: v for k, v in element.attrib.items() if k.startswith(ANDROID_NS)}


def plain_attrs(element: ET.Element) -> dict[str, str]:
    """The attributes without a namespace (those of a network security config) by name."""
    return {k: v for k, v in element.attrib.items() if not k.startswith("{")}


def xml_resource_dirs(p: str) -> bool:
    parts = p.split("/")
    return len(parts) >= 3 and parts[-2].startswith("xml") and parts[-3] == "res" and p.endswith(".xml")


def module_of(p: str) -> str:
    """The directory above `src/<set>/` of a source file, or its own directory (`""` is the repository root)."""
    parts = p.split("/")
    for i in range(len(parts) - 2):
        if parts[i] == "src":
            return "/".join(parts[:i])
    return "/".join(parts[:-1])


def is_overlay(p: str) -> bool:
    return re.search(r"(^|/)src/(?!main/)[^/]+/AndroidManifest\.xml$", p) is not None


def is_android_test(p: str) -> bool:
    """True for a file of a module's `src/androidTest/` source set: it goes into the test APK only, which is never shipped."""
    return "/src/androidTest/" in "/" + p


# :app's build types that are never shipped and reach the Firebase emulator suite, and (M2-64) the :processdeath test module's own process
EMULATOR_SETS = ("app/src/benchmark/res/", "app/src/debug/res/", "processdeath/src/main/res/")
EMULATOR_HOST = "10.0.2.2"  # the host loopback as an Android emulator sees it, where those builds find the Firebase emulator suite


def emulator_host_only(top: ET.Element, element: ET.Element) -> bool:
    """True for a `<domain-config>` directly under `top` whose domains are all exactly EMULATOR_HOST without subdomains, with no
    nested `<domain-config>` (M2-42, the benchmark build type; M2-50.2, the debug build type)."""
    if local(element.tag) != "domain-config" or not any(c is element for c in top):
        return False
    if any(local(c.tag) == "domain-config" for c in element.iter() if c is not element):
        return False
    domains = [c for c in element if local(c.tag) == "domain"]
    return bool(domains) and all((d.text or "").strip() == EMULATOR_HOST and plain_attrs(d).get("includeSubdomains", "false") == "false" for d in domains)


def load_manifests(root: str) -> tuple[dict[str, ET.Element], list[str], int]:
    """(application manifests as {path: root element}, other problems, number of manifest files seen)."""
    found, problems, seen = {}, [], 0
    for p in walk(root):
        if os.path.basename(p) != "AndroidManifest.xml":
            continue
        seen += 1
        try:
            tree = ET.parse(os.path.join(root, *p.split("/")))
        except (ET.ParseError, OSError) as e:
            problems.append(f"{p}: cannot parse the manifest ({e})")
            continue
        if any(local(c.tag) == "application" for c in tree.getroot()):
            found[p] = tree.getroot()
    return found, problems, seen


def application_manifests(root: str) -> list[str]:
    return sorted(load_manifests(root)[0])


def xml_resource(root: str, module: str, value: str | None) -> str | None:
    """None when `value` is `@xml/<name>` and <module>/src/*/res/xml*/<name>.xml exists, else the reason it is not."""
    m = re.fullmatch(r"@xml/([A-Za-z0-9_]+)", value or "")
    if not m:
        return f'"{value}" is not an @xml/<name> resource'
    base = os.path.join(root, *module.split("/")) if module else root
    src = os.path.join(base, "src")
    if os.path.isdir(src):
        for variant in sorted(os.listdir(src)):
            res = os.path.join(src, variant, "res")
            if os.path.isdir(res) and any(os.path.isfile(os.path.join(res, d, m.group(1) + ".xml")) for d in os.listdir(res) if d.startswith("xml")):
                return None
    return f"{value} is missing: no res/xml*/{m.group(1)}.xml in module {module or '.'}"


def manifest_problems(root: str) -> list[str]:
    apps, problems, seen = load_manifests(root)
    for p, top in sorted(apps.items()):
        app = next(c for c in top if local(c.tag) == "application")
        a = android_attrs(app)
        for element in () if is_android_test(p) else top.iter():
            v = android_attrs(element).get("usesCleartextTraffic")
            if v is not None and v.lower() != "false":
                problems.append(f'{p}: android:usesCleartextTraffic="{v}"; cleartext traffic must stay off')
        backup = a.get("allowBackup")
        mod = module_of(p)
        main = apps.get((mod + "/" if mod else "") + "src/main/AndroidManifest.xml")
        if backup is None and is_overlay(p) and (main is not None or is_android_test(p)):
            continue  # inherits the value of the module's main manifest, which has an <application> and is checked itself; a test APK is not shipped
        if backup is not None and backup.lower() == "false":
            continue
        rules = {k: a.get(k) for k in ("dataExtractionRules", "fullBackupContent")}
        if is_overlay(p) and main is not None:  # a rule attribute the overlay lacks comes from the main manifest of the module
            ma = android_attrs(next(c for c in main if local(c.tag) == "application"))
            rules = {k: v if v is not None else ma.get(k) for k, v in rules.items()}
        state = "missing, which means true" if backup is None else f'"{backup}"'
        absent = [f"android:{k}" for k, v in rules.items() if v is None]
        if absent:
            problems.append(f"{p}: android:allowBackup is {state} without {' and '.join(absent)}; turn backup off or add both rule files")
            continue
        for k, v in rules.items():
            why = xml_resource(root, module_of(p), v)
            if why:
                problems.append(f"{p}: android:{k} {why}")
    for p in walk(root):
        if not xml_resource_dirs(p):
            continue
        if is_android_test(p):
            continue  # a network security config of the test APK may allow the emulators' plain HTTP
        try:
            top = ET.parse(os.path.join(root, *p.split("/"))).getroot()
        except (ET.ParseError, OSError) as e:
            problems.append(f"{p}: cannot parse the XML resource ({e})")
            continue
        if local(top.tag) != "network-security-config":
            continue
        for element in top.iter():
            v = plain_attrs(element).get("cleartextTrafficPermitted")
            if v == "true" and p.startswith(EMULATOR_SETS) and emulator_host_only(top, element):
                continue
            if v is not None and v.lower() != "false":
                problems.append(f'{p}: cleartextTrafficPermitted="{v}" on <{local(element.tag)}>; cleartext traffic must stay off')
    if not apps and not any("cannot parse" in x for x in problems):
        problems.append("no manifest with an <application> element found (the manifest check would pass vacuously)")
    return problems


# -- 3. catalog-only coordinates -----------------------------------------------------------------------------------------------------


def justified(line: str) -> bool:
    """True when the line has `justified:` followed by a reason of at least 3 words (runs of 2 or more ASCII letters): just() of
    scripts/guards.sh. The reason ends at `*/`, `-->` and a following comment opener."""
    i = line.find("justified:")
    if i < 0:
        return False
    reason = line[i + 10 :]
    for end in ("*/", "-->"):
        j = reason.find(end)
        if j >= 0:
            reason = reason[:j]
    m = re.search(r"[ \t](#|//)[ \t]*[A-Za-z]", reason)
    if m:
        reason = reason[: m.start() + 1]
    return len(re.findall(r"[A-Za-z][A-Za-z]+", reason)) >= 3


COORD = re.compile(r"[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+(?=[:@\"']|$)", re.M)  # a literal group:artifact; the version may be anything
WS = r"[ \t\r\n]*"
# `dependencies { }`, `dependencies.constraints { }` and the scope functions `dependencies.apply { }` (run, also, with), `with(dependencies) { }`.
DEPS_BLOCK = re.compile(
    rf"(?<![\w$])(?:with[ \t]*\({WS}dependencies{WS}\)|dependencies(?:{WS}\.{WS}constraints)?(?:{WS}\.{WS}(?:apply|run|also|with))?){WS}\{{"
)
# A configuration called on the handler outside a block: `dependencies.implementation(x)`, Groovy `dependencies.implementation x`.
DEPS_CALL = re.compile(rf"""(?<![\w$])dependencies{WS}\.{WS}(?:constraints{WS}\.{WS})?(?!(?:apply|run|also|with)\b)[A-Za-z_]\w*(?=[ \t]*\(|[ \t]+[\w"'\[])""")
# A statement in a dependencies block that is a call: `implementation(x)`, `"implementation"(x)`, Groovy `implementation x`.
STATEMENT = re.compile(r"""(?:^|[{;])[ \t]*("[ \t]*"|'[ \t]*'|[A-Za-z_]\w*)(?=[ \t]*\(|[ \t]+[\w"'\[])""", re.M)
KEYWORDS = {"if", "else", "for", "while", "when", "return", "val", "var", "def", "try", "catch", "throw", "fun", "import", "in", "is", "as"}
# Group notation with a literal group, or a literal version, as a named argument, a Groovy map entry or a Kotlin `mapOf` entry.
NAMED = re.compile(
    rf"""(?<![\w$])(?:group[ \t]*[:=]{WS}["'](?=[A-Za-z0-9_.-])|(version)[ \t]*[:=]{WS}["'])"""
    rf"""|(["'])(?:group\2{WS}to{WS}["'](?=[A-Za-z0-9_.-])|(version)\2{WS}to{WS}["'])"""
)
MAPS = {"mapOf", "mutableMapOf", "hashMapOf", "linkedMapOf"}
FORCED = re.compile(r"(?<![\w$])(?:forcedModules[ \t]*=[ \t]*|setForcedModules[ \t]*)")  # resolutionStrategy.forcedModules = setOf("g:a:1")
RICH = re.compile(r"(?<![\w$])(?:strictly|require|prefer)(?:[ \t]*\([ \t\r\n]*|[ \t]+)[\"']")  # `version { strictly("1.0") }`
POSITIONAL = re.compile(r"""(?<![\w$])([A-Za-z_]\w*)[ \t]*\([ \t\r\n]*(["'])(?=[A-Za-z0-9_.-]+\2[ \t\r\n]*,[ \t\r\n]*["'])""")
NOT_DECLARATIONS = {"exclude", "add", "because", "listOf", "setOf", "arrayOf"}
OPEN = r"(?:[ \t]*\([ \t\r\n]*|[ \t]+)"
ADD = re.compile(r"(?<![\w$])add" + OPEN + r"""(["'])[^"'\n]*\1[ \t\r\n]*,[ \t\r\n]*["'](?=""" + COORD.pattern + ")")
ANYWHERE = re.compile(r"(?<![\w$])(?:force|useModule|useTarget|platform|enforcedPlatform|module|create)" + OPEN + r"""["'](?=""" + COORD.pattern + ")")
PLUGIN_VERSION = re.compile(r"""[)"'`](?:[ \t]+version[ \t]*\(?|[ \t\r\n]*\.[ \t\r\n]*version[ \t]*\()[ \t]*["']""")
USE_VERSION = re.compile(r"(?<![\w$])useVersion" + OPEN + r"""["']""")
CATALOG_IN_CODE = re.compile(r"(?<![\w$])versionCatalogs\b")


def coordinate(code: str, at: int) -> str:
    """The literal group:artifact at offset at, where the caller's pattern already looked ahead for one."""
    m = COORD.match(code, at)
    assert m
    return m.group()


def blocks(blank: str) -> list[tuple[int, int]]:
    """The (start, end) offsets of every `dependencies { }` block body in text with comments and string contents blanked."""
    found = []
    for m in DEPS_BLOCK.finditer(blank):
        depth, i = 1, m.end()
        while i < len(blank) and depth:
            depth += {"{": 1, "}": -1}.get(blank[i], 0)
            i += 1
        found.append((m.end(), i))
    return found


def within(spans: list[tuple[int, int]], i: int) -> bool:
    return any(a <= i < b for a, b in spans)


def enclosing_call(blank: str, pos: int) -> tuple[str, int]:
    """(name, offset) of the call whose argument list holds pos: the identifier before the first unmatched `(`, or for a Groovy call
    without parentheses the first identifier of its statement (after the line start, `{` or `;`)."""
    depth, i, stop = 0, pos, 0
    while i > 0:
        i -= 1
        c = blank[i]
        if c in ")]":
            depth += 1
        elif c in "([":
            if depth:
                depth -= 1
            elif c == "(":
                m = re.search(r"([A-Za-z_]\w*)[ \t]*$", blank[:i])
                return (m.group(1), m.start(1)) if m else ("", i)
        elif c in "{;" and not depth:
            stop = i + 1
            break
    start = max(stop, blank.rfind("\n", 0, pos) + 1)
    # `details.useTarget group: ...`, also after a closure parameter list on the same line (`{ details -> ...`)
    m = re.compile(r"[ \t]*(?:[\w \t,]*->)?[ \t]*(?:[A-Za-z_]\w*[ \t]*\.[ \t]*)*([A-Za-z_]\w*)").match(blank, start)
    return (m.group(1), m.start(1)) if m else ("", pos)


def statement_end(blank: str, i: int) -> int:
    """The offset where the expression starting at i ends: a line end or `;` outside brackets, or a closing bracket it did not open."""
    depth = 0
    while i < len(blank):
        c = blank[i]
        if c in "([{":
            depth += 1
        elif c in ")]}":
            if not depth:
                return i
            depth -= 1
        elif c in "\n;" and not depth:
            return i
        i += 1
    return i


def scan_catalog(root: str) -> tuple[list[str], int, int]:
    """(problems, number of Gradle files, number of dependency declarations in dependencies blocks)."""
    files = gradle_files(root)
    problems, declarations = [], 0
    for p in files:
        raw = read(root, p)
        starts: list[int] = []
        code = strip(raw, strings=starts)
        blank = strip(raw, blank_strings=True)
        comments = "".join(" " if r == c and r != "\n" else r for r, c in zip(raw, code, strict=True)).split("\n")
        spans = blocks(blank) + [(m.end(), statement_end(blank, m.end())) for m in DEPS_CALL.finditer(blank)]  # R2-01: its arguments too
        inside = partial(within, spans)
        hits: dict[int, str] = {}  # offset -> what was found, so one literal found by two patterns is reported once
        for s in starts:
            m = COORD.match(code, s)
            if m and inside(s):
                hits.setdefault(s, f'dependency "{m.group()}"')
        for m in STATEMENT.finditer(blank):
            if inside(m.start(1)) and m.group(1) not in KEYWORDS:
                declarations += 1
        for m in DEPS_CALL.finditer(blank):
            declarations += 1
            lit = re.compile(OPEN + r"""["'](?=""" + COORD.pattern + ")").match(code, m.end())
            if lit:
                hits.setdefault(lit.end(), f'dependency "{coordinate(code, lit.end())}"')
        for m in FORCED.finditer(blank):
            for s in starts:
                if m.end() <= s < statement_end(blank, m.end()) and (coord := COORD.match(code, s)):
                    hits.setdefault(s, f'forced module "{coord.group()}"')
        for m in NAMED.finditer(code):  # reported once per call, at its name; a map is read as the argument of the call around it
            name, at = enclosing_call(blank, m.start())
            while name in MAPS:
                name, at = enclosing_call(blank, at)
            if (inside(m.start()) and name not in NOT_DECLARATIONS) or name == "useTarget":
                what = "literal version (plugin or catalog entry)" if m.group(1) or m.group(3) else "dependency in group notation"
                hits.setdefault(at, what)
        for m in RICH.finditer(blank):
            if inside(m.start()):
                hits.setdefault(m.end(), "literal version (plugin or catalog entry)")
        for m in POSITIONAL.finditer(code):
            if inside(m.end()) and m.group(1) not in NOT_DECLARATIONS:  # the end: a DEPS_CALL span starts after the name
                hits.setdefault(m.end(), "dependency given as separate group, name and version literals")
        for rx in (ADD, ANYWHERE):
            for m in rx.finditer(code):
                hits.setdefault(m.end(), f'dependency "{coordinate(code, m.end())}"')
        for rx in (PLUGIN_VERSION, USE_VERSION):
            for m in rx.finditer(blank):
                hits.setdefault(m.end(), "literal version (plugin or catalog entry)")
        for m in CATALOG_IN_CODE.finditer(blank):
            hits.setdefault(m.start(), "version catalog declared in Gradle code (versionCatalogs)")
        for offset, what in sorted(hits.items()):
            line = line_of(raw, offset)
            if not justified(comments[line - 1]):
                problems.append(
                    f"{p}:{line}: {what} bypasses the version catalog; declare it in gradle/libs.versions.toml and use libs.<name>, "
                    "or say why in `// justified: <reason>` on this line"
                )
    return problems, len(files), declarations


def catalog_stats(root: str) -> tuple[int, int]:
    _problems, files, declarations = scan_catalog(root)
    return files, declarations


def catalog_problems(root: str) -> list[str]:
    problems, files, declarations = scan_catalog(root)
    if not files:
        problems.append("no Gradle build files found (the catalog check would pass vacuously)")
    elif not declarations and not problems:
        problems.append("no dependency declaration found in a dependencies block of any Gradle file (the catalog check would pass vacuously)")
    return problems


# -- 4. convention plugins (M1-46) -------------------------------------------------------------------------------------------------------

# Reaching other projects (M1-68 part B3): any use of the project sets (Kotlin property or Groovy getter), member access on (also after
# `?` or `!!`) or a configure block or Action/lambda argument for another project, evaluationDependsOn, and the Gradle-level hooks.
# String contents are blanked, so `project("...")` is matched with its parentheses (one level of nesting, as in `project(mapOf(...))`).
CROSS_PROJECT = re.compile(
    r"(?<![\w$])(?:get)?(?:[aA]llprojects|[sS]ubprojects|[cC]hildProjects)(?![\w$])"
    r"|(?<![\w$])`?(?:project|findProject)`?\s*\((?:[^()]|\([^()]*\))*\)\s*(?:\?|!!)?\s*[.{]"
    # PR 359 R1-01: project(path, Action { }) and project(path, { }).
    r"|(?<![\w$])`?project`?\s*\([^(){}]*,\s*(?:Action\b|\{)"
    # PR 384 R1-01: a callable reference (Kotlin `::project`, Groovy `.&project`).
    r"|(?:::|\.\s*&)\s*`?(?:project|findProject)`?(?![\w$])"
    # PR 384 R2-02: a Groovy slashy method name (`owner./project/(...)`, `$/project/$`) and a dynamic call by name.
    r"|\.\s*&?\s*\$?/(?:project|findProject)/"
    r"|(?<![\w$])invokeMethod\b"
    r"|(?<![\w$])evaluationDependsOn(?:Children)?\b"
    r"|(?<![\w$])gradle\s*\.\s*(?:lifecycle\s*\.\s*)?(?:allprojects|beforeProject|afterProject|projectsLoaded|projectsEvaluated)\b"
)
# What the convention plugins own; a module build file that sets one again makes a second copy that can drift. Since M1-68 part B
# that includes the JUnit Platform, failOnNoDiscoveredTests (checkTestSettings checks the result per module) and :core:testing.
OWNED = re.compile(
    r"(?<![\w$])(allWarningsAsErrors|jvmTarget|sourceCompatibility|targetCompatibility|jvmToolchain|compileSdk|minSdk"
    r"|useJUnitPlatform|failOnNoDiscoveredTests)\b|(-Xjdk-release)"
    r"|(?<![\w$])testImplementation\s*\(\s*project\s*\(\s*(?:path\s*=\s*)?\":core:testing\""
)
# The five module conventions; tally.dependency.floors is not one (it carries none of the module settings; R1-03).
MODULE_CONVENTION = r"tally\.(?:jvm\.(?:library|testsupport)|android\.(?:library|application|test))"
CONVENTION = re.compile(rf"\balias\s*\(\s*libs\.plugins\.{MODULE_CONVENTION}\s*\)|\bid\s*\(\s*\"{MODULE_CONVENTION}\"\s*\)")
INCLUDE_CALL = re.compile(r"\binclude\s*\(([^)]*)\)")


def module_paths(root: str) -> list[str] | None:
    """The project paths in settings.gradle.kts `include(...)` calls, or None when there is no settings file."""
    if not os.path.isfile(os.path.join(root, "settings.gradle.kts")):
        return None
    text = strip(read(root, "settings.gradle.kts"))
    return [p for m in INCLUDE_CALL.finditer(text) for p in re.findall(r"\"(:[^\"]+)\"", m.group(1))]


# M1-84, isolated projects: the root project is read only through `isolated.rootProject` (an IsolatedProject: its directory, name and
# path). In a settings file `rootProject` is the ProjectDescriptor: there only `rootProject.name`, `.buildFileName` and `.projectDir`
# (also on `settings.`) pass.
ROOT_PROJECT = re.compile(r"(?<![\w$])(?:rootProject|getRootProject)(?![\w$])")  # also a reference, Project::getRootProject
ISOLATED_BEFORE = re.compile(r"(?<![\w$])(?:isolated|getIsolated\s*\(\s*\))\s*(?:\?|!!)?\s*\.\s*$")
DESCRIPTOR = re.compile(r"\s*\.\s*(?:name|buildFileName|projectDir)(?![\w$])")
SETTINGS_RECEIVER = re.compile(r"(?:^|[^\w$.\s])\s*(?:settings\s*\.\s*)?$")
# The parent project, by its name on any receiver: File.parent and Path.parent share the name and fail closed (use parentFile).
PARENT = re.compile(r"(?<![\w$])(?:parent|getParent)(?![\w$])")  # on any receiver (R3 self-review); File.parent fails closed
# project(...)/findProject(...) on any receiver but `dependencies.` (DependencyHandler.project, a dependency). It passes only as a direct
# argument of a dependency declaration (an allowlist): a call that is a whole statement in a `dependencies { }` block (`conf(...)`,
# `"conf"(...)`, `add("conf", ...)`, Groovy `conf project(...)`, optionally with a configuration block) or `dependencies.<conf>(...)`,
# with only testFixtures, platform or enforcedPlatform between it and project(...).
PROJECT_CALL = re.compile(r"(?<![\w$])`?(?:project|findProject)`?\s*\(")  # also backticked (PR 384 R1-01)
# A name in a string literal (PR 384 R1-01, R2-02, R3-01, R3-02). Kotlin has none but `"conf"(...)`, so there only a quoted
# project/findProject call fails. Groovy resolves every name at run time, so a .gradle file is read by allowlist (R3 self-review):
# it uses only the identifiers in GROOVY_IDENTIFIERS (what the licensee policy needs, keywords and the plugins/dependencies DSL), and
# none of the forms that name something without an identifier: a string literal used as a name (after `.`, `.&` or `.@`, called, in
# command syntax), a method pointer, field access or dynamic member (`.&`, `.@`, `.(expr)`), a subscript with a key that is not an
# integer, a slashy string, and a `\uXXXX` escape anywhere. A map key or named argument (`[a: 1]`, `project(path: ':x')`) is a
# string, not a name.
PROJECT_NAMES = {"project", "findProject"}
MEMBER_BEFORE = re.compile(r"\.\s*[&@]?\s*$")  # also Groovy method pointer .& and direct field access .@
CALL_AFTER = re.compile(r"\s*\(")
# Groovy command syntax after a name (an argument, not `in`, `instanceof` or `as`; PR 384 R2-01), with no space before a quote (R3-01).
COMMAND_AFTER = re.compile(r"""[ \t]+(?!(?:in|instanceof|as)\b)['"\w$]|['"]""")
GROOVY_COMMAND = re.compile(r"""(?<![\w$])`?(?:project|findProject)`?(?:[ \t]+(?!(?:in|instanceof|as)\b)(?=['"\w$/\[])|(?=['"]))""")
SUBSCRIPT_BEFORE = re.compile(r"[\w$)\]]\s*\[\s*$")
GROOVY_IDENTIFIERS = frozenset(
    [
        # config/licensee/policy.gradle
        "Action",
        "File",
        "GoogleTermsCheck",
        "GradleException",
        "JsonSlurper",
        "List",
        "Map",
        "Override",
        "Serializable",
        "String",
        "Task",
        "allow",
        "allowDependency",
        "allowUrl",
        "allowedSpdxIds",
        "any",
        "approved",
        "approvedCoordinates",
        "artifact",
        "artifactId",
        "artifactTermsUrls",
        "artifactUrls",
        "as",
        "asFile",
        "because",
        "class",
        "collect",
        "configureEach",
        "contains",
        "coordinates",
        "def",
        "doLast",
        "each",
        "every",
        "execute",
        "exists",
        "ext",
        "file",
        "findAll",
        "get",
        "googleTermsFile",
        "googleTermsUrls",
        "groovy",
        "groupId",
        "has",
        "identifier",
        "if",
        "implements",
        "import",
        "indexOf",
        "isEmpty",
        "isolated",
        "it",
        "join",
        "json",
        "jsonOutput",
        "licensee",
        "licenseeTask",
        "line",
        "listName",
        "name",
        "new",
        "ok",
        "parse",
        "parts",
        "problems",
        "project",
        "projectDirectory",
        "readLines",
        "reason",
        "return",
        "rootProject",
        "size",
        "spdx",
        "spdxIds",
        "spdxLicenses",
        "split",
        "startsWith",
        "substring",
        "task",
        "tasks",
        "termsUrls",
        "throw",
        "toString",
        "trim",
        "unknown",
        "unknownLicenses",
        "url",
        "version",
        "void",
        # keywords and literals
        "else",
        "null",
        "true",
        "false",
        "in",
        "instanceof",
        "for",
        "while",
        "try",
        "catch",
        "finally",
        "break",
        "continue",
        "static",
        "final",
        "private",
        "public",
        "protected",
        # the plugins and dependencies DSL, and a settings file's project descriptor
        "plugins",
        "id",
        "alias",
        "libs",
        "dependencies",
        "implementation",
        "api",
        "settings",
        "buildFileName",
        "projectDir",
    ]
)
IDENTIFIER = re.compile(r"(?<![\w$])[A-Za-z_][\w$]*")
MAP_KEY = re.compile(r"\s*:(?!:)")  # after an identifier that follows `[`, `(` or `,`: a map key or named argument
GROOVY_FORMS = re.compile(
    r"(?<!\.)[?*]?\.\s*[&@(]"  # method pointer, direct field access, dynamic member; not a range `0..(n)`
    r"|[\w$)\]]\s*\[(?!\s*\d+\s*\])"  # a subscript whose key is not an integer: project[name], map['key']
    r"|\$/"  # a dollar-slashy string
)
DENIED_NAMES = {
    "parent",
    "getParent",
    "rootProject",
    "getRootProject",
    "allprojects",
    "getAllprojects",
    "subprojects",
    "getSubprojects",
    "childProjects",
    "getChildProjects",
}
# Kotlin reaches a name at run time only through Gradle's property lookup, the Groovy builder and reflection (R3 self-review).
DYNAMIC_API = re.compile(
    r"(?<![\w$])(?:withGroovyBuilder|invokeMethod[\w$]*|metaClass|getMetaClass|getMetaMethod|javaClass|getMethod|getMethods|getDeclaredMethod"
    r"|getDeclaredMethods|methods|declaredMethods|members|declaredMembers|memberFunctions|memberProperties|declaredMemberFunctions"
    r"|declaredMemberProperties|memberExtensionFunctions|memberExtensionProperties|staticProperties|staticFunctions|functions"
    r"|declaredFunctions|callBy|forName|getAt|evaluate|GroovyShell|Eval|GroovyObject|InvokerHelper|asDynamicObject|getAsDynamicObject"
    r"|[\w$]*DynamicObject|DynamicObjectAware|MethodHandles|findVirtual|findGetter"
    # PR 384 R4-02: bean and field lookups, and the reflective packages by name (an import or a qualified name).
    r"|Introspector|BeanInfo|getBeanInfo|PropertyDescriptor|propertyDescriptors|getPropertyDescriptors|readMethod|getReadMethod"
    r"|writeMethod|getWriteMethod|Expression|getField|getFields|getDeclaredField|getDeclaredFields)(?![\w$])"
    r"|\.\s*`?fields`?(?![\w$])"  # a member; a bare `fields` is LOCAL_FIELDS
    # Issue 400 (PR 384 R5-01 to R5-03): a bare declaredFields (an implicit receiver, `it.run { declaredFields }`), the reflective packages
    # of Gradle's dynamic objects and of Groovy's run-time dispatch (a Kotlin build file has no use for any of them).
    r"|(?<![\w$])`?declaredFields`?(?![\w$])"
    r"|(?<![\w$])(?:java\s*\.\s*beans|java\s*\.\s*lang\s*\.\s*(?:reflect|invoke)|kotlin\s*\.\s*reflect"
    r"|org\s*\.\s*gradle\s*\.\s*internal|org\s*\.\s*codehaus\s*\.\s*groovy|groovy\s*\.\s*lang)(?![\w$])"
)
# A bare `fields` (no receiver) may be a field lookup on an implicit receiver, `it.run { fields }`, so it fails wherever it stands, also as
# a local variable (R1-01 of PR 998: a local `fields` must not switch the deny off for the file); name such a local otherwise.
BARE_FIELDS = re.compile(r"(?<![\w$.`])`?fields`?(?![\w$`])")
# A property lookup by name passes only with a plain string literal that is not a denied name: inputs.property("taskCount", x).
PROPERTY_CALL = re.compile(r"(?<![\w$])(?:property|findProperty|hasProperty|getProperty|setProperty)\s*\(\s*")
CLASS_ARGUMENT = re.compile(r"[\w.]+\s*::\s*class(?:\s*\.\s*java)?\s*[,)]")  # objects.property(String::class.java)
# APIs that hand out a Project without naming it: a task's project, a project dependency's project, the task graph (R3 second
# self-review). `.project` as a property on any receiver; `dependencies.project(...)` and `x.project(...)` are calls (PROJECT_CALL).
PROJECT_GETTERS = re.compile(
    r"(?<![\w$])(?:findByPath|getByPath|dependencyProject|getDependencyProject|taskGraph|getTaskGraph"
    # PR 384 R4-03: the APIs that hand out another project's tasks.
    r"|buildDependencies|getBuildDependencies|taskDependencies|getTaskDependencies|getDependencies)(?![\w$])"
    r"|::\s*`?getProject`?(?![\w$])"
    r"|\.\s*`?project`?(?![\w$`])(?!\s*\()|\.\s*`?getProject`?\s*\("
)
PROPERTIES_USE = re.compile(r"(?<![\w$])(?:properties|getProperties)(?=\s*[\[.(])|\.\s*(?:properties|getProperties)(?![\w$])")
DEPENDENCIES_BEFORE = re.compile(r"(?<![\w$])dependencies\s*\.\s*(?:constraints\s*\.\s*)?$")
WRAPPERS = {"testFixtures", "platform", "enforcedPlatform"}
NOT_DEPENDENCY_CALLS = KEYWORDS | {"with", "run", "apply", "also", "let", "configure", "project", "findProject"}
STATEMENT_START = re.compile(r"(?:^|[\n;{])[ \t]*$")
STATEMENT_END = re.compile(r"[ \t]*(?:$|[\n;}]|\{)")
WINDOW = 400  # how far back a receiver is looked for


def literals(raw: str, starts: list[int]) -> Iterator[tuple[int, int, str]]:
    """(quote offset, end offset, contents) of each string literal whose contents start at an offset in starts (see strip)."""
    for s in starts:
        delim = raw[s - 3 : s] if raw[s - 3 : s] in ('"""', "'''") else raw[s - 1 : s]
        i, depth = s, 0
        while i < len(raw) and not (depth == 0 and raw.startswith(delim, i)):
            if len(delim) == 1 and raw[i] == "\\":
                i += 1
            elif delim[0] == '"' and raw.startswith("${", i):
                depth += 1
                i += 1
            elif depth and raw[i] == "}":
                depth -= 1
            elif len(delim) == 1 and raw[i] == "\n":
                break
            i += 1
        closed = raw.startswith(delim, i)
        yield s - len(delim), min(len(raw), i + len(delim)) if closed else i, raw[s:i]


def string_names(raw: str, text: str, starts: list[int], groovy: bool) -> list[int]:
    """Offsets of string literals used as a name (see PROJECT_NAMES). raw gives the contents, text (comments and string contents
    blanked, same offsets) what is around them."""
    found = []
    for q, e, contents in literals(raw, starts):
        before = text[max(0, q - WINDOW) : q]
        named = MEMBER_BEFORE.search(before) or (contents in PROJECT_NAMES and CALL_AFTER.match(text, e))
        if named or (groovy and (CALL_AFTER.match(text, e) or COMMAND_AFTER.match(text, e) or SUBSCRIPT_BEFORE.search(before))):
            found.append(q)
    return found


def groovy_problems(raw: str, text: str) -> tuple[list[int], list[tuple[int, str]]]:
    """(strong, weak) offsets in a .gradle file: the forms that name something without an identifier, and identifiers that are not
    on the allowlist (see GROOVY_IDENTIFIERS)."""
    strong = [m.start() for m in GROOVY_FORMS.finditer(text)] + [m.start() for m in re.finditer(r"\\u[0-9a-fA-F]{4}", raw)]
    operand = ""  # the last character before i that is not whitespace
    for i, c in enumerate(text):
        if c == "/" and not (operand.isalnum() or operand in "_$)]'\""):  # where an operand goes: a slashy string, not a division
            strong.append(i)
        if not c.isspace():
            operand = c
    weak = []
    for m in IDENTIFIER.finditer(text):
        if m.group() in GROOVY_IDENTIFIERS:
            continue
        if MAP_KEY.match(text, m.end()) and text[: m.start()].rstrip()[-1:] in ("[", "(", ","):
            continue
        weak.append((m.start(), m.group()))
    return strong, weak


def dynamic_lookups(text: str, lits: dict[int, tuple[int, str]]) -> list[int]:
    """Offsets of a run-time name lookup (DYNAMIC_API, or PROPERTY_CALL without a plain, allowed literal); lits maps a literal's
    quote offset to (end, contents)."""
    found = [m.start() for p in (DYNAMIC_API, PROJECT_GETTERS, PROPERTIES_USE) for m in p.finditer(text)]
    found += [m.start() for m in BARE_FIELDS.finditer(text)]
    for m in PROPERTY_CALL.finditer(text):
        if CLASS_ARGUMENT.match(text, m.end()):
            continue
        end, contents = lits.get(m.end(), (None, ""))
        if end is None or "$" in contents or contents in DENIED_NAMES or not re.match(r"\s*[,)]", text[end:]):
            found.append(m.start())
    return found


def is_settings(p: str) -> bool:
    name = p.rsplit("/", 1)[-1]
    return name in ("settings.gradle.kts", "settings.gradle") or name.endswith((".settings.gradle.kts", ".settings.gradle"))


def opener(blank: str, pos: int) -> int:
    """The offset of the innermost bracket that is open at pos, or -1."""
    depth = 0
    for i in range(pos - 1, -1, -1):
        c = blank[i]
        if c in ")]}":
            depth += 1
        elif c in "([{":
            if not depth:
                return i
            depth -= 1
    return -1


def closer(blank: str, i: int) -> int:
    """The offset just after the bracket that closes the one at i."""
    depth = 0
    for j in range(i, len(blank)):
        depth += {"(": 1, "[": 1, "{": 1, ")": -1, "]": -1, "}": -1}.get(blank[j], 0)
        if not depth:
            return j + 1
    return len(blank)


def declaration(blank: str, start: int, end: int, deps: list[tuple[int, int]], name: str) -> bool:
    """True when the call from start to end is a whole dependency declaration statement (see PROJECT_CALL)."""
    if name in NOT_DEPENDENCY_CALLS or not STATEMENT_END.match(blank, end):
        return False
    head = blank[max(0, start - WINDOW) : start]
    return bool(DEPENDENCIES_BEFORE.search(head) or (within(deps, start) and STATEMENT_START.search(head)))


def dependency_argument(blank: str, pos: int, deps: list[tuple[int, int]], wrapped: int = 0) -> bool:
    """True when the project(...) call at pos is a direct argument of a dependency declaration (see PROJECT_CALL)."""
    o = opener(blank, pos)
    before = blank[max(0, pos - WINDOW) : pos]
    if o >= 0 and blank[o] == "(":
        if not re.search(r"[(,]\s*$|[(,]\s*[A-Za-z_]\w*\s*=\s*$", before):
            return False
        m = re.search(r"(?:([A-Za-z_]\w*)|\"[ \t]*\")[ \t]*$", blank[max(0, o - WINDOW) : o])
        if not m:
            return False
        name, start = m.group(1) or "", o - (len(blank[max(0, o - WINDOW) : o]) - m.start())
        if name in WRAPPERS:
            return wrapped < 2 and dependency_argument(blank, start, deps, wrapped + 1)
        return declaration(blank, start, closer(blank, o), deps, name)
    # Groovy without parentheses: `conf project(':x')` at the start of a statement.
    m = re.search(r"(?:^|(?<=[\n;{]))[ \t]*([A-Za-z_]\w*)[ \t]+$", before)
    if not m or wrapped:
        return False
    start = pos - (len(before) - m.start(1))
    return declaration(blank, start, closer(blank, blank.index("(", pos)), deps, m.group(1))


Finding = tuple[int, str, str]  # (offset, what, hint) of check 4


def cross_project(text: str, settings: bool, extra: Sequence[Finding] = (), weak: Sequence[Finding] = ()) -> list[tuple[int, str, str]]:
    """(line, what, hint) for each line of text (comments and string contents blanked) that reaches other projects, first finding only.
    extra: more (offset, what, hint) findings; weak: findings reported only on a line with no other (the Groovy allowlist)."""
    found = []
    for m in CROSS_PROJECT.finditer(text):
        found.append((m.start(), m.group().strip(), "move it into a convention plugin in build-logic/"))
    for m in ROOT_PROJECT.finditer(text):
        before = text[max(0, m.start() - WINDOW) : m.start()]
        if not (DESCRIPTOR.match(text, m.end()) and SETTINGS_RECEIVER.search(before)) if settings else not ISOLATED_BEFORE.search(before):
            found.append((m.start(), "rootProject", "read root files through isolated.rootProject.projectDirectory"))
    for m in PARENT.finditer(text):
        found.append((m.start(), "parent", "a project reads only its own and isolated.rootProject's state"))
    deps = blocks(text)
    for m in PROJECT_CALL.finditer(text):
        if not DEPENDENCIES_BEFORE.search(text[max(0, m.start() - WINDOW) : m.start()]) and not dependency_argument(text, m.start(), deps):
            call = "findProject" if "findProject" in m.group() else "project"
            found.append((m.start(), f"{call}(...)", "use project(...) only as a dependency, e.g. implementation(project(...))"))
    found += list(extra)
    lines: dict[int, tuple[str, str]] = {}
    for start, what, hint in sorted(found) + sorted(weak):
        lines.setdefault(line_of(text, start), (what, hint))
    return [(line, what, hint) for line, (what, hint) in sorted(lines.items())]


def convention_problems(root: str) -> list[str]:
    problems = []
    for p in gradle_files(root) + [p for p in walk(root) if p.startswith("build-logic/") and p.endswith(".kt")]:
        raw = read(root, p)
        starts: list[int] = []
        text = strip(raw, blank_strings=True, templates=True, strings=starts, kotlin=not p.endswith(".gradle"))
        groovy, lits = p.endswith(".gradle"), {q: (e, c) for q, e, c in literals(raw, starts)}
        runtime = "call methods and read properties by their plain names"
        extra = [(q, "a name in a string", runtime) for q in string_names(raw, text, starts, groovy)]
        extra += [(o, "a name looked up at run time", runtime) for o in dynamic_lookups(text, lits)]
        weak = []
        if groovy:
            extra += [(m.start(), "project(...)", "call project(...) with parentheses, only as a dependency") for m in GROOVY_COMMAND.finditer(text)]
            # A Groovy closure can pose as a configuration (`def ok = { ... }; dependencies { ok project(':b') }`), so a .gradle
            # file declares no project dependency (R3 second self-review).
            extra += [(m.start(), "project(...)", "declare project dependencies in a Kotlin build file") for m in PROJECT_CALL.finditer(text)]
            strong, names = groovy_problems(raw, text)
            extra += [(o, "a name resolved at run time", runtime) for o in strong]
            allowlist = "a .gradle file uses only the names in GROOVY_IDENTIFIERS (Groovy resolves names at run time)"
            weak = [(o, f"`{n}` is not on the Groovy allowlist", allowlist) for o, n in names]
        found = cross_project(text, is_settings(p), extra, weak)
        problems += [f"{p}:{line}: reaches other projects ({what}); {hint}" for line, what, hint in found]
        if p.endswith(".kt"):
            for m in TARGET_TOKEN.finditer(text):
                problems.append(f"{p}:{line_of(text, m.start())}: {m.group()} in build-logic; set it in the module build file, where the floor guard reads it")
    modules = module_paths(root)
    if modules is None:
        return problems
    if not modules:
        problems.append("settings.gradle.kts includes no module (the convention plugin check would pass vacuously)")
    for module in modules:
        base = module.strip(":").replace(":", "/")
        build = next((f"{base}/build.gradle{ext}" for ext in (".kts", "") if os.path.isfile(os.path.join(root, *base.split("/"), "build.gradle" + ext))), None)
        if build is None:
            problems.append(f"{module}: no build file at {base}/build.gradle.kts")
            continue
        text = strip(read(root, build))
        applied = CONVENTION.findall(text)
        if len(applied) != 1:
            problems.append(f"{build}: applies {len(applied)} tally convention plugins; apply exactly one (build-logic/)")
        for m in OWNED.finditer(text):
            problems.append(f"{build}:{line_of(text, m.start())}: {m.group()} is set by the convention plugins in build-logic/; do not set it again here")
    return problems


ROOT_MODULES = re.compile(r"(?m)^val tallyModules =\s*listOf\(([^)]*)\)")
ROOT_WIRING = re.compile(r'(?m)^tasks\.named\("detekt"\)\s*\{\s*dependsOn\(tallyModules\.map\s*\{\s*"\$it:tallyChecks"\s*\}\)\s*\}')


def aggregation_problems(root: str) -> list[str]:
    modules = module_paths(root)
    if modules is None:
        return []
    text = strip(read(root, "build.gradle.kts")) if os.path.isfile(os.path.join(root, "build.gradle.kts")) else ""
    lists = ROOT_MODULES.findall(text)
    if len(lists) != 1:
        return ["build.gradle.kts: no `val tallyModules = listOf(...)` (the root runs every module's tallyChecks by task path)"]
    listed = re.findall(r"\"(:[^\"]+)\"", lists[0])
    problems = [f"build.gradle.kts: tallyModules misses {m} (settings.gradle.kts includes it)" for m in modules if m not in listed]
    problems += [f"build.gradle.kts: tallyModules lists {m}, which settings.gradle.kts does not include" for m in dict.fromkeys(listed) if m not in modules]
    problems += [f"build.gradle.kts: tallyModules lists {m} twice" for m in dict.fromkeys(listed) if listed.count(m) > 1]
    if not ROOT_WIRING.search(text):
        problems.append('build.gradle.kts: detekt does not depend on dependsOn(tallyModules.map { "$it:tallyChecks" })')
    return problems


MODULE_CHECKS = "build-logic/src/main/kotlin/ModuleChecks.kt"
TYPE_RESOLVED_DETEKT = ("detektMain", "detektTest", "detektDebugAndroidTest")


def detekt_type_resolution_problems(root: str) -> list[str]:
    """M1-200: since detekt 2 many rules (LongParameterList, UnusedPrivate*, ...) run only with type resolution, so tallyChecks
    (which the root detekt runs for every module) must depend on the module's type-resolved tasks, named as strings."""
    if not os.path.isfile(os.path.join(root, *MODULE_CHECKS.split("/"))):
        return []
    named = set(re.findall(r'"([^"]+)"', strip(read(root, MODULE_CHECKS), kotlin=True)))
    return [
        f'{MODULE_CHECKS}: tallyChecks does not depend on "{name}" (rules that need type resolution would not run)'
        for name in TYPE_RESOLVED_DETEKT
        if name not in named
    ]


# -- 8. lint on the JVM modules (M2-382.3) -----------------------------------------------------------------------------------------

CONVENTIONS = "build-logic/src/main/kotlin/Conventions.kt"
JVM_CONVENTION = re.compile(r"\balias\s*\(\s*libs\.plugins\.tally\.jvm\.library\s*\)|\bid\s*\(\s*\"tally\.jvm\.library\"\s*\)")
JVM_FUNCTION = re.compile(r"(?ms)^internal fun Project\.configureJvmModule\(.*?^\}")
LINT_PLUGIN = re.compile(r'(?m)^\s*pluginManager\.apply\("com\.android\.lint"\)\s*$')


def jvm_lint_problems(root: str) -> list[str]:
    """Lint skips a pure JVM module unless it applies com.android.lint, with warnings as errors, and :app's lint checks its
    dependencies (that is how `:app:lintDebug` reaches the module). No module on tally.jvm.library: nothing to check
    (tally.jvm.testsupport never ships, so :app's lint does not reach it)."""
    jvm = [p for p in gradle_files(root) if JVM_CONVENTION.search(strip(read(root, p)))]
    if not jvm:
        return []
    problems = []
    text = strip(read(root, CONVENTIONS), kotlin=True) if os.path.isfile(os.path.join(root, *CONVENTIONS.split("/"))) else ""
    function = JVM_FUNCTION.search(text)
    body = function.group() if function else ""
    if not LINT_PLUGIN.search(body) or not all(re.search(rf"(?m)^\s*{s} = true\s*$", body) for s in ("warningsAsErrors", "abortOnError")):
        problems.append(
            f'{CONVENTIONS}: configureJvmModule must apply "com.android.lint" with warningsAsErrors = true and abortOnError = true '
            "(M2-382.3: lint does not analyze a JVM module without it)"
        )
    app = "app/build.gradle.kts"
    checks = os.path.isfile(os.path.join(root, *app.split("/"))) and re.search(r"(?m)^\s*checkDependencies = true\s*$", strip(read(root, app)))
    if not checks:
        problems.append(f"{app}: lint needs checkDependencies = true, or :app:lintDebug does not analyze the JVM modules (M2-382.3)")
    return problems


# -- 6. Kover filters of the root and :app (issue 386) ------------------------------------------------------------------------------------

KOVER_BLOCK = re.compile(r"(?<![\w$.])kover\s*\{")
FILTERS_BLOCK = re.compile(r"(?<![\w$.])filters\s*\{")
KOVER_FILES = ("build.gradle.kts", "app/build.gradle.kts")


def kover_filter_bodies(raw: str) -> list[str]:
    """The `filters { }` bodies of the `kover { }` blocks of a build file, comments dropped and whitespace removed, so only the code
    is compared (a commented-out filter is not one). Brace matching reads the text with strings blanked."""
    code, blank = strip(raw, kotlin=True), strip(raw, blank_strings=True, kotlin=True)
    bodies = []
    for kover in KOVER_BLOCK.finditer(blank):
        end = closer(blank, kover.end() - 1)
        for m in FILTERS_BLOCK.finditer(blank, kover.end(), end):
            bodies.append(re.sub(r"\s+", "", code[m.end() : closer(blank, m.end() - 1) - 1]))
    return bodies


FILTERS_TOKEN = re.compile(r"(?<![\w$])`?filters(?:Append)?`?(?![\w$])")  # filtersAppend adds to the same filters (R3-01 of PR 998)
KOVER_FILTER_SETS = re.compile(r"(?<![\w$])val\s+koverFilterSets\s*=")  # where app/build.gradle.kts reads the filters for KoverExclusionsTest


def statement_span_end(blank: str, start: int) -> int:
    """The offset where the statement that starts at start ends: its lines, and each following line that is indented deeper (R2-01 of
    PR 998: not the next block with braces; the code is formatted by spotless, so indentation says; R4-01: a closing bracket in the
    statement's own column ends it too)."""
    lines = blank[start:].split("\n")
    first = blank.rfind("\n", 0, start) + 1
    indent = start - first
    end = len(lines[0])
    for line in lines[1:]:
        stripped = line.lstrip()
        if stripped and len(line) - len(stripped) <= indent:
            break
        end += 1 + len(line)
    return start + end


def kover_strays(raw: str, allow_read: bool) -> list[int]:
    """Offsets of a `filters` token that does not open a `filters { }` inside a `kover { }` block (R1-02 of PR 998): a dotted
    `reports.filters`, `kover.reports.filters`, a `configure<...> { }` block and the like reach the filters another way, which the
    comparison does not see. With allow_read, the statement `val koverFilterSets = ...` may read them (a read, not a filter)."""
    blank = strip(raw, blank_strings=True, kotlin=True)
    opened = set()
    for kover in KOVER_BLOCK.finditer(blank):
        opened |= {m.start() for m in FILTERS_BLOCK.finditer(blank, kover.end(), closer(blank, kover.end() - 1))}
    reads = [(m.start(), statement_span_end(blank, m.start())) for m in KOVER_FILTER_SETS.finditer(blank)] if allow_read else []
    return [t.start() for t in FILTERS_TOKEN.finditer(blank) if t.start() not in opened and not any(a <= t.start() < b for a, b in reads)]


def kover_problems(root: str) -> list[str]:
    """The aggregate "overall line coverage" rule applies the root build.gradle.kts filters, and KoverExclusionsTest judges :app's: the
    two files must hold the same filters (a root filter that is too broad leaves out hand-written classes and every gate stays green),
    and neither reaches them another way. Skipped when neither file has a `kover { }` block."""
    bodies, has_kover, problems = [], False, []
    for rel in KOVER_FILES:
        raw = read(root, rel) if os.path.isfile(os.path.join(root, *rel.split("/"))) else ""
        has_kover = has_kover or KOVER_BLOCK.search(strip(raw, blank_strings=True, kotlin=True)) is not None
        bodies.append(kover_filter_bodies(raw))
        for line in sorted({line_of(raw, offset) for offset in kover_strays(raw, allow_read=rel == KOVER_FILES[1])}):
            problems.append(
                f"{rel}:{line}: the Kover filters are reached another way than a `filters {{ }}` block inside `kover {{ }}`; "
                "check 6 compares only those blocks, so declare the filters there"
            )
    if not has_kover:
        return []
    if bodies[0] != bodies[1] or not bodies[0]:
        problems.insert(
            0,
            f"kover filters of {KOVER_FILES[0]} and {KOVER_FILES[1]} differ or are missing: the root's decide the aggregate coverage rule, "
            "KoverExclusionsTest judges :app's, so both must list the same filters",
        )
    return problems


# -- 5. isolated projects (M1-98) --------------------------------------------------------------------------------------------------

ISOLATED_PROJECTS = "org.gradle.isolated-projects"
ISOLATED_NAME = re.compile(r"isolated[-_.]?projects", re.I)  # any spelling of the mode's name, in a key or on a command line
PROPERTY_SEPARATORS = "=: \t\f"
PROPERTY_ESCAPE = re.compile(r"\\(u[0-9a-fA-F]{4}|.)", re.S)


def unescape_property(text: str) -> str:
    return PROPERTY_ESCAPE.sub(lambda m: chr(int(m[1][1:], 16)) if len(m[1]) == 5 else {"t": "\t", "n": "\n", "r": "\r", "f": "\f"}.get(m[1], m[1]), text)


def property_pair(line: str) -> tuple[str, str]:
    """Key and value of one logical line: the key ends at the first unescaped `=`, `:` or whitespace, then one separator."""
    i = 0
    while i < len(line) and line[i] not in PROPERTY_SEPARATORS:
        i += 2 if line[i] == "\\" else 1
    key, j = line[:i], i
    while j < len(line) and line[j] in " \t\f":
        j += 1
    if j < len(line) and line[j] in "=:":
        j += 1
    while j < len(line) and line[j] in " \t\f":
        j += 1
    return unescape_property(key), unescape_property(line[j:])


def properties(text: str) -> list[tuple[str, str]]:
    """(key, value) pairs in file order, as java.util.Properties reads them: `#` and `!` comment lines, a line ending in an odd
    number of backslashes continues on the next one (whose leading whitespace is dropped), escapes in keys and values."""
    pairs, joined = [], None
    for raw in re.split(r"\r\n|\r|\n", text):
        line = raw.lstrip(" \t\f") if joined is None else joined + raw.lstrip(" \t\f")
        if joined is None and (not line or line.startswith(("#", "!"))):
            continue
        if (len(line) - len(line.rstrip("\\"))) % 2 == 1:
            joined = line[:-1]
            continue
        joined = None
        pairs.append(property_pair(line))
    if joined is not None:
        pairs.append(property_pair(joined))
    return pairs


ISOLATED_ARGUMENT = re.compile(r"""(?:^|[\s"'\[(,=])(?:-[DP](?:[\s"',]+)?|--(?:project|system)-prop(?:=|[\s"',]+))\s*\S*(?i:isolated[-_.]?projects)""")
OWN_FILES = ("scripts/check_build_guards.py", "scripts/test_check_build_guards.py")  # name the mode as data


def gradle_launchers(root: str) -> list[str]:
    """Files that start Gradle and could set the mode again, read for any mention of the mode's name: shell scripts, gradlew, git
    hooks and every yaml file under .github."""
    return [
        p
        for p in walk(root)
        if p.endswith(".sh") or p in ("gradlew", "gradlew.bat") or p.startswith(".githooks/") or (p.startswith(".github/") and p.endswith((".yml", ".yaml")))
    ]


def gradle_argument_files(root: str) -> list[str]:
    """Python scripts and Nix files, read only for a Gradle argument (`-D`, `-P`, `--project-prop`) that names the mode."""
    return [p for p in walk(root) if (p.startswith("scripts/") and p.count("/") == 1 and p.endswith(".py") and p not in OWN_FILES) or p.endswith(".nix")]


def isolated_projects_problems(root: str) -> list[str]:
    if not os.path.isfile(os.path.join(root, "settings.gradle.kts")):
        return []
    why = "M1-98: Gradle's isolated projects mode enforces in the build what check 4 reads in the text"
    if not os.path.isfile(os.path.join(root, "gradle.properties")):
        return [f"gradle.properties missing; it must set {ISOLATED_PROJECTS}=true ({why})"]
    pairs = properties(read(root, "gradle.properties"))
    values = [v for k, v in pairs if k == ISOLATED_PROJECTS]
    problems = []
    if not values:
        problems.append(f"gradle.properties: {ISOLATED_PROJECTS}=true missing ({why})")
    elif values[-1] != "true":
        problems.append(f"gradle.properties: {ISOLATED_PROJECTS} must be exactly true, not {values[-1]!r} (the last definition wins; {why})")
    problems += [
        f"gradle.properties: {k} also names isolated projects; set only {ISOLATED_PROJECTS}=true ({why})"
        for k in dict.fromkeys(k for k, _v in pairs if k != ISOLATED_PROJECTS and ISOLATED_NAME.search(k))
    ]
    for rel in gradle_launchers(root):
        for n, line in enumerate(read(root, rel).splitlines(), 1):
            if ISOLATED_NAME.search(line) and not line.lstrip().startswith("#"):
                problems.append(f"{rel}:{n}: names isolated projects; gradle.properties alone keeps the mode on ({why})")
    for rel in gradle_argument_files(root):
        for n, line in enumerate(read(root, rel).splitlines(), 1):
            if ISOLATED_ARGUMENT.search(line) and not line.lstrip().startswith(("#", "//")):
                problems.append(f"{rel}:{n}: names isolated projects as a Gradle argument; gradle.properties alone keeps the mode on ({why})")
    return problems


# -- 7. test inputs (M2-113, issue 1202) ---------------------------------------------------------------------------------------------

TEST_READ = re.compile(r'\bFile\(\s*"([^"$\\\n]+)"')  # a File built from one string literal: "../../app/src/main", "src/androidTest/x"
UNTRACKED_OWN = re.compile(r"src/(?!main(?:/|$)|test(?:/|$))")  # an own source set that is not a task input already
INPUT_CALL = re.compile(r"\binputs\s*\.\s*(?:dir|files|file)\s*\(")
TEST_BLOCK = re.compile(  # the configuration blocks of Test tasks: only an input declared there is one of the test task
    r"\btasks\s*\.\s*(?:test\b(?:\s*\.\s*configure\b)?|withType\s*(?:<\s*Test\s*>\s*\(\s*\)|\(\s*Test::class(?:\.java)?\s*\))(?:\s*\.\s*configureEach\b)?"
    r"|named\s*<\s*Test\s*>\s*\([^()]*\))\s*\{"
)
FILTER_CALL = re.compile(r"\binclude\s*\(")


def modules_with_sources(root: str) -> list[str]:
    """Modules of the build. build-logic is left out: the source scans do read it, but a change there already reruns the test tasks."""
    return sorted({m.group(1) for rel in walk(root) if (m := re.match(r"(.+?)/src/", rel))} - {"build-logic"})


def covers(declared: str, module: str, target: str) -> bool:
    """Whether an input string (root-relative, or relative to the module; a trailing `/**` is a glob over the directory) holds target."""
    return any(
        target == base or target.startswith(base + "/")
        for d in (declared, posixpath.join(module, declared))
        for base in [posixpath.normpath(d.removesuffix("**")).rstrip("/")]
    )


def test_input_reads(root: str) -> dict[tuple[str, str], tuple[str, int]]:
    """{(module, resolved root-relative path): (file, line)} for every Kotlin test source that names a path Gradle does not track: one
    outside the module, or an own source set other than main and test. A read of the repository root stands for every other module's src."""
    reads: dict[tuple[str, str], tuple[str, int]] = {}
    modules = modules_with_sources(root)
    for rel in walk(root):
        m = re.match(r"(.+?)/src/test/.*\.kt$", rel)
        if not m:
            continue
        module, raw = m.group(1), strip(read(root, rel), kotlin=True)
        for hit in TEST_READ.finditer(raw):
            target = posixpath.normpath(posixpath.join(module, hit.group(1)))
            own = target.startswith(module + "/")
            if own and not UNTRACKED_OWN.match(target[len(module) + 1 :]) or target.startswith(".."):
                continue
            where = (rel, line_of(raw, hit.start()))
            for needed in [f"{o}/src" for o in modules if o != module] if target == "." else [target]:
                reads.setdefault((module, needed), where)
    return reads


def closing(code: str, i: int, opening: str, closer: str) -> int:
    """The offset just past the bracket that closes the one before offset i."""
    depth = 1
    while i < len(code) and depth:
        depth += {opening: 1, closer: -1}.get(code[i], 0)
        i += 1
    return i


def call_inputs(code: str, text: str) -> list[str]:
    """The paths one input call declares. A filtered tree declares its base joined with each `include` pattern that names a directory
    or a file (`a/b/**`, `a/b.json`), never the bare base; an `exclude` or any other wildcard declares nothing (fail closed)."""
    if re.search(r"\bexclude\b", code):
        return []
    patterns, rest, last = [], "", 0
    for m in FILTER_CALL.finditer(code):
        end = closing(code, m.end(), "(", ")")
        patterns += re.findall(r'"([^"]+)"', text[m.end() : end])
        rest, last = rest + text[last : m.start()], end
    base = re.findall(r'"([^"]+)"', rest + text[last:])
    paths = [posixpath.join(*base[:1], p.removesuffix("/**")) for p in patterns] if patterns else base
    return [p for p in paths if "*" not in p and "?" not in p]


def declared_inputs(root: str, module: str) -> list[str] | None:
    """The paths the input calls inside the Test task blocks of the module's build file declare (comments and strings ignored when
    finding the blocks and calls)."""
    rel = f"{module}/build.gradle.kts"
    if not os.path.isfile(os.path.join(root, *rel.split("/"))):
        return None
    raw = read(root, rel)
    code, text = strip(raw, blank_strings=True, kotlin=True), strip(raw, kotlin=True)
    blocks_ = [(m.end(), closing(code, m.end(), "{", "}")) for m in TEST_BLOCK.finditer(code)]
    found = []
    for m in INPUT_CALL.finditer(code):
        if any(a <= m.start() < b for a, b in blocks_):
            end = closing(code, m.end(), "(", ")")
            found += call_inputs(code[m.end() : end - 1], text[m.end() : end - 1])
    return found


def test_input_problems(root: str) -> list[str]:
    """A test that reads files Gradle does not track through a relative path must declare that directory as an input of the module's
    test task: Gradle does not see a File built at run time, so an app-only change leaves the task UP-TO-DATE or cached (issue 1202)."""
    problems = []
    for (module, target), (rel, line) in sorted(test_input_reads(root).items()):
        declared = declared_inputs(root, module)
        if declared is None:
            problems.append(f"{rel}:{line}: reads {target}, but {module}/build.gradle.kts is missing to declare it as a test input (M2-113)")
        elif not any(covers(d, module, target) for d in declared):
            kind = "file" if os.path.isfile(os.path.join(root, *target.split("/"))) else "dir"
            problems.append(
                f"{rel}:{line}: reads {target} without a declared input; add `inputs.{kind}(isolated.rootProject.projectDirectory."
                f'{kind}("{target}"))` to the test task in {module}/build.gradle.kts, or an unchanged cache hides a failure there '
                "(M2-113, issue 1202)"
            )
    return problems


DELEGATE = re.compile(
    r"(?<![\w$.`])by\s+(?:`?\w+`?(?:<[\w.?*, ]*>)?(?:\([^()\n]*\))?\s*\??\.\s*)*"
    r"`?(?:creating|registering|getting|existing|project|settings|extra|extensions"
    r"|rootProject|tasks|configurations|sourceSets|buildTypes|signingConfigs|productFlavors)(?![\w$])"
)


def delegate_problems(root: str) -> list[str]:
    """Kotlin DSL property delegates in the build's Kotlin text, which Gradle 10 removes."""
    problems = []
    for rel in walk(root):
        if not (rel.endswith(".gradle.kts") or (rel.startswith("build-logic/") and rel.endswith(".kt"))):
            continue
        code = strip(read(root, rel), blank_strings=True, kotlin=True)
        for m in DELEGATE.finditer(code):
            line = code.count("\n", 0, m.start()) + 1
            problems.append(
                f"{rel}:{line}: a Kotlin DSL property delegate, which Gradle 10 removes; call create, register, getByName, named or property instead (M2-382.2)"
            )
    return problems


def tooling_parallel_problems(root: str) -> list[str]:
    path = os.path.join(root, "gradle.properties")
    if not os.path.isfile(path):
        return []
    set_ = dict(properties(read(root, "gradle.properties")))
    if set_.get("org.gradle.parallel") != "true" or set_.get("org.gradle.tooling.parallel") in ("true", "false"):
        return []
    return ["gradle.properties: org.gradle.parallel=true needs org.gradle.tooling.parallel=true or false, or Gradle 10 fails model building (M2-382.2)"]


def main(argv: list[str]) -> int:
    root = os.path.abspath(argv[1]) if len(argv) > 1 else os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
    problems = catalog_problems(root) + target_sdk_problems(root) + manifest_problems(root) + convention_problems(root) + aggregation_problems(root)
    problems += isolated_projects_problems(root) + detekt_type_resolution_problems(root) + kover_problems(root)
    problems += test_input_problems(root) + delegate_problems(root) + tooling_parallel_problems(root) + jvm_lint_problems(root)
    if problems:
        for p in problems:
            print(f"build-guards: {p}")
        return 1
    sdk = min(v for _p, _l, v in target_sdk_values(root))
    manifests = len(application_manifests(root))
    files, declarations = catalog_stats(root)
    modules = len(module_paths(root) or [])
    print(
        f"build-guards: ok ({files} Gradle file{'s' * (files != 1)}, {declarations} dependency declarations, targetSdk {sdk}, "
        f"floor {TARGET_SDK_FLOOR}, {manifests} manifest, {modules} modules on convention plugins)"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
