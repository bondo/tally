"""Tests for scripts/check_build_guards.py (M1-51, M1-58 and M1-59, issue 257, checklist follow-ups 3, 4 and 5 in
docs/ANDROID-BEST-PRACTICES.md): catalog-only coordinates, the targetSdk floor, and manifest cleartext and backup.
Failing fixtures (the guard must report them) and passing fixtures (it must not), and checks that it does not pass vacuously on the real
repository (it must have read dependency declarations, a targetSdk and a manifest).
Run: python3 -I scripts/test_check_build_guards.py
"""

import importlib
import os
import re
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, ".."))
sys.path.insert(0, HERE)
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above

cbg = importlib.import_module("check_build_guards")


def tree(files):
    """A temporary directory holding the given {relative path: text} files; returns its path."""
    d = tempfile.mkdtemp(prefix="build-guards-")
    for rel, text in files.items():
        path = os.path.join(d, *rel.split("/"))
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
    return d


MANIFEST_NS = 'xmlns:android="http://schemas.android.com/apk/res/android"'


def manifest(app_attrs="", extra=""):
    return f'<?xml version="1.0"?>\n<manifest {MANIFEST_NS}>\n<application {app_attrs}>{extra}</application>\n</manifest>\n'


class Coordinates(unittest.TestCase):
    OK = "dependencies {\n    implementation(libs.androidx.core.ktx)\n}\n"
    JUST = "// justified: fixture project needs a literal coordinate"

    def problems(self, build_text, name="app/build.gradle.kts", extra=None):
        files = {name: build_text}
        files.update(extra or {})
        return cbg.catalog_problems(tree(files))

    def assert_flagged(self, build_text, count=1, **kw):
        found = self.problems(build_text, **kw)
        self.assertEqual(len(found), count, f"{build_text!r} -> {found}")
        self.assertTrue(all("catalog" in p for p in found), found)
        return found

    def assert_clean(self, build_text, **kw):
        self.assertEqual(self.problems(build_text, **kw), [], build_text)

    def test_catalog_references_pass(self):
        self.assert_clean(
            "dependencies {\n    implementation(libs.a)\n    implementation(platform(libs.bom))\n    testImplementation(project(\":core:testing\"))\n"
            "    debugImplementation(kotlin(\"test\"))\n    detektPlugins(libs.compose.rules.detekt)\n    add(\"classpath\", \"$coordinate:$version\")\n"
            "    implementation(libs.a) { exclude(group = \"org.x\", module = \"y\") }\n}\n"
        )

    def test_a_literal_coordinate_is_flagged_in_any_configuration(self):
        for call in (
            'implementation("androidx.core:core-ktx:1.0.0")',
            'testImplementation("io.kotest:kotest-assertions-core:6.0.0")',
            'androidTestImplementation("a.b:c:1")',
            'api("a.b:c:1")',
            'compileOnly("a.b:c:1")',
            'runtimeOnly("a.b:c:1")',
            'kapt("a.b:c:1")',
            'ksp("a.b:c:1")',
            'detektPlugins("a.b:c:1")',
            'classpath("a.b:c:1")',
            'lintChecks("a.b:c:1")',
            'robolectricAndroidAll("a.b:c:1")',  # any configuration, also one this guard has never heard of
            'customLibs("a.b:c:1")',
            '"implementation"("a.b:c:1")',
            'implementation("a.b:c")',  # no version is still a literal coordinate
            'implementation("a.b:c:1.0:classifier@aar")',
            'implementation("a.b:c:${libs.versions.x.get()}")',  # a version that bypasses the catalog entry
            'implementation(platform("a.b:c:1"))',
            'implementation(enforcedPlatform("a.b:c:1"))',
            'implementation(module("a.b:c:1"))',
            'implementation(dependencies.create("a.b:c:1"))',
            'implementation(libs.a) { because("x") }; implementation("a.b:c:1")',
            'if (ci) implementation("a.b:c:1")',
            'add("implementation", "a.b:c:1")',
            'constraints { implementation("a.b:c:1") }',
            'implementation(group = "a.b", name = "c", version = "1")',
            'implementation(name = "c", group = "a.b")',
            'implementation("a.b", "c", "1")',  # the positional group, name, version form
            'implementation(kotlin("stdlib", "2.0.0"))',  # a literal version next to the module name
        ):
            with self.subTest(call=call):
                self.assert_flagged(f"dependencies {{\n    {call}\n}}\n")

    def test_groovy_forms_are_flagged_in_dot_gradle_files(self):
        for call in (
            "implementation 'a.b:c:1'",
            'testImplementation "a.b:c:1"',
            "implementation('a.b:c:1')",
            "implementation group: 'a.b', name: 'c', version: '1'",
            "implementation([group: 'a.b', name: 'c'])",
            "classpath 'a.b:c:1'",
            "implementation platform('a.b:c:1')",
            "add 'implementation', 'a.b:c:1'",
        ):
            with self.subTest(call=call):
                self.assert_flagged(f"dependencies {{\n    {call}\n}}\n", name="lib/build.gradle")
        self.assert_flagged("dependencies {\n    implementation 'a.b:c:1', 'd.e:f:2'\n}\n", count=2, name="lib/build.gradle")
        self.assert_clean("dependencies {\n    implementation libs.a\n    testImplementation project(':core:testing')\n}\n", name="lib/build.gradle")
        self.assert_clean(
            "dependencies {\n    implementation(libs.a) { exclude group: 'org.x', module: 'y' }\n"
            "    implementation libs.b, { exclude group: 'org.x' }\n    implementation(libs.c) {\n        exclude group: 'org.x'\n    }\n}\n",
            name="lib/build.gradle",
        )

    def test_a_declaration_outside_a_dependencies_block_is_flagged(self):
        for text in (
            'dependencies.add("implementation", "a.b:c:1")\n',
            'project.dependencies { implementation("a.b:c:1") }\n',
            'dependencies.constraints { implementation("a.b:c:1") }\n',
            'configurations.all { resolutionStrategy { force("a.b:c:1") } }\n',
            "configurations.all { resolutionStrategy.force 'a.b:c:1' }\n",
            'configurations.all { resolutionStrategy.dependencySubstitution { substitute(module("a.b:c")).using(module("a.b:d:2")) } }\n',
            'val bom = dependencies.platform("a.b:c:1")\n',
        ):
            with self.subTest(text=text):
                self.assert_flagged(self.OK + text, count=2 if "substitute" in text else 1)

    def test_a_literal_version_next_to_a_catalog_or_kotlin_module_is_flagged(self):
        for call, name in (
            ('classpath(kotlin("gradle-plugin", version = "2.0.0"))', "build.gradle.kts"),
            ('implementation(libs.a) { version { strictly("1.0") } }', "app/build.gradle.kts"),
            ('implementation(libs.a) {\n        version {\n            require("1.0")\n        }\n    }', "app/build.gradle.kts"),
            ("implementation(libs.a) { version { prefer '1.0' } }", "lib/build.gradle"),
            ('constraints { implementation(libs.a) { version { strictly("[1.0, 2.0[") } } }', "app/build.gradle.kts"),
        ):
            with self.subTest(call=call):
                found = self.assert_flagged(f"dependencies {{\n    {call}\n}}\n", name=name)
                self.assertIn("literal version", found[0])
        self.assert_clean(
            "dependencies {\n    implementation(libs.a) { version { strictly(libs.versions.a.get()) } }\n"
            '    implementation(libs.b) { version { reject("1.0") } }\n    implementation(kotlin("test"))\n}\n'
        )
        # one declaration in group notation with a literal version is one problem, not one per argument
        self.assert_flagged('dependencies {\n    implementation(\n        group = "a.b",\n        name = "c",\n        version = "1",\n    )\n}\n')
        self.assert_flagged("dependencies {\n    implementation group: 'a.b', name: 'c', version: '1'\n}\n", name="lib/build.gradle")

    def test_a_configuration_called_on_dependencies_or_in_a_scope_function_is_flagged(self):
        """R1-01: `dependencies.<conf>(...)` and `dependencies.apply { }`-style blocks."""
        for text, name in (
            ('dependencies.implementation("a.b:c:1")', "app/build.gradle.kts"),
            ('dependencies.testImplementation(\n    "a.b:c:1",\n)', "app/build.gradle.kts"),
            ("dependencies.implementation 'a.b:c:1'", "lib/build.gradle"),
            ('dependencies.apply { implementation("a.b:c:1") }', "app/build.gradle.kts"),
            ('dependencies.run {\n    testImplementation("a.b:c:1")\n}', "app/build.gradle.kts"),
            ('with(dependencies) { implementation("a.b:c:1") }', "app/build.gradle.kts"),
            ("dependencies.with { implementation 'a.b:c:1' }", "lib/build.gradle"),
            ('dependencies.implementation(group = "a.b", name = "c", version = "1")', "app/build.gradle.kts"),  # R2-01
            ('dependencies.implementation("a.b", "c", "1")', "app/build.gradle.kts"),
            ('dependencies.implementation(mapOf("group" to "a.b", "name" to "c"))', "app/build.gradle.kts"),
            ("dependencies.implementation group: 'a.b', name: 'c', version: '1'", "lib/build.gradle"),
            ("dependencies.implementation([group: 'a.b', name: 'c'])", "lib/build.gradle"),
        ):
            with self.subTest(text=text):
                self.assert_flagged(self.OK + text + "\n", name=name)
        self.assert_clean(
            'dependencies.implementation(libs.a)\ndependencies.apply { implementation(libs.b) }\nwith(other) { foo("a.b:c:1") }\n'
            'dependencies.implementation(libs.c) { exclude(group = "org.x", module = "y") }\nval p = Pair("a.b", "c")\n'
            'val m = mutableMapOf<String, Int>().apply { put("a.b:c", 1) }\n'
        )

    def test_a_resolution_strategy_target_or_forced_module_is_flagged(self):
        """R1-02: `useTarget` and `forcedModules` pin a version like `force` and `useModule`."""
        for text, name in (
            ('configurations.all { resolutionStrategy.eachDependency { useTarget("a.b:c:1") } }', "app/build.gradle.kts"),
            ("configurations.all { resolutionStrategy.eachDependency { details -> details.useTarget 'a.b:c:1' } }", "lib/build.gradle"),
            (
                "configurations.all { resolutionStrategy.eachDependency { details ->\n    details.useTarget group: 'a.b', name: 'c', version: '1'\n} }",
                "lib/build.gradle",
            ),
            ('configurations.all { resolutionStrategy.eachDependency { useTarget(mapOf("group" to "a.b", "name" to "c")) } }', "app/build.gradle.kts"),
            ("configurations.all { resolutionStrategy.eachDependency { details -> details.useTarget group: 'a.b', name: 'c' } }", "lib/build.gradle"),
            ("configurations.all { resolutionStrategy.eachDependency { DependencyResolveDetails d -> d.useTarget group: 'a.b' } }", "lib/build.gradle"),
            ('configurations.all { resolutionStrategy.forcedModules = setOf("a.b:c:1") }', "app/build.gradle.kts"),
            ("configurations.all { resolutionStrategy.forcedModules = ['a.b:c:1'] }", "lib/build.gradle"),
            ('configurations.all {\n    resolutionStrategy.setForcedModules(\n        "a.b:c:1",\n    )\n}', "app/build.gradle.kts"),
        ):
            with self.subTest(text=text):
                self.assert_flagged(self.OK + text + "\n", name=name)
        self.assert_clean(
            self.OK + "configurations.all {\n    resolutionStrategy.eachDependency { useTarget(libs.a) }\n"
            "    resolutionStrategy.forcedModules = emptySet()\n}\nval allowed = \"a.b:c:1\"\n"
        )

    def test_kotlin_map_notation_and_a_wrapped_named_argument_are_flagged(self):
        """R1-03: `mapOf("group" to ...)` like the Groovy map, and a line break after `=` or `:`."""
        for call, name in (
            ('implementation(mapOf("group" to "a.b", "name" to "c", "version" to "1"))', "app/build.gradle.kts"),
            ('implementation(mapOf("name" to "c", "group" to "a.b"))', "app/build.gradle.kts"),
            ('implementation(\n        group =\n            "a.b",\n        name = "c",\n    )', "app/build.gradle.kts"),
            ('classpath(kotlin("gradle-plugin", version =\n        "2.0.0"))', "build.gradle.kts"),
            ("implementation group:\n        'a.b', name: 'c'", "lib/build.gradle"),
        ):
            with self.subTest(call=call):
                self.assert_flagged(f"dependencies {{\n    {call}\n}}\n", name=name)
        self.assert_clean(
            'dependencies {\n    implementation(libs.a) { exclude(mapOf("group" to "org.x")) }\n'
            '    implementation(project(mapOf("path" to ":core:testing")))\n}\n'
            'val m = mapOf("group" to "x")\n'
        )

    def test_a_call_over_several_lines_is_flagged(self):
        self.assert_flagged('dependencies {\n    implementation(\n        "a.b:c:1",\n    )\n}\n')
        self.assert_flagged('dependencies {\n    implementation(\n        platform(\n            "a.b:c:1"\n        )\n    )\n}\n')
        self.assert_flagged('dependencies {\n    implementation(\n        group = "a.b",\n        name = "c",\n    )\n}\n')

    def test_a_dependency_in_a_buildscript_block_is_flagged(self):
        self.assert_flagged('buildscript { dependencies { classpath("a.b:c:1") } }\n' + self.OK)
        self.assert_flagged("buildscript {\n    dependencies {\n        classpath 'a.b:c:1'\n    }\n}\n" + self.OK, name="build.gradle")

    def test_a_literal_plugin_version_is_flagged_but_none_passes(self):
        for text in (
            'plugins {\n    id("com.example.plugin") version "1.2.3"\n}\n',
            'plugins {\n    id("com.example.plugin") version "1.2.3" apply false\n}\n',
            'plugins {\n    kotlin("jvm") version "2.0.0"\n}\n',
            'plugins {\n    id("com.example.plugin")\n        .version("1.2.3")\n}\n',
            'pluginManagement { plugins { id("com.example.plugin") version "1.2.3" } }\n',
            'pluginManagement { resolutionStrategy { eachPlugin { useVersion("1.2.3") } } }\n',
            'pluginManagement { resolutionStrategy { eachPlugin { useModule("a.b:c:1") } } }\n',
        ):
            with self.subTest(text=text):
                self.assert_flagged(text + self.OK)
        self.assert_flagged("plugins {\n    id 'com.example.plugin' version '1.2.3'\n}\n" + self.OK, name="lib/build.gradle")
        self.assert_clean(
            'plugins {\n    id("app.cash.licensee")\n    alias(libs.plugins.kover) apply false\n    `java-library`\n    kotlin("jvm")\n}\n'
            'version = "1.0"\nval v = libs.versions.kotlin.get()\neachPlugin { useVersion(System.getProperty("x")) }\n' + self.OK
        )

    def test_a_catalog_declared_in_gradle_code_is_flagged(self):
        for name in ("settings.gradle.kts", "settings.gradle"):
            with self.subTest(name=name):
                found = self.assert_flagged(
                    'dependencyResolutionManagement {\n    versionCatalogs {\n        create("tools") { from(files("tools.toml")) }\n    }\n}\n',
                    name=name,
                    extra={"app/build.gradle.kts": self.OK},
                )
                self.assertRegex(found[0], r"^settings\.gradle(\.kts)?:2: .*versionCatalogs")
        found = self.assert_flagged(  # the literal version of a library declared in code is a second problem
            'dependencyResolutionManagement { versionCatalogs {\n    create("tools") { library("x", "a.b", "c").version("1") }\n} }\n',
            count=2,
            name="settings.gradle.kts",
            extra={"app/build.gradle.kts": self.OK},
        )
        self.assertIn("literal version", found[1])
        self.assert_clean('val s = "versionCatalogs"\n' + self.OK)

    def test_comments_do_not_count(self):
        self.assert_clean('dependencies {\n    // implementation("a.b:c:1")\n    implementation(libs.a)\n}\n')
        self.assert_clean('dependencies {\n    /* implementation("a.b:c:1")\n       api("a.b:c:1") */\n    implementation(libs.a)\n}\n')
        self.assert_clean('dependencies {\n    implementation(libs.a) // was implementation("a.b:c:1")\n}\n')
        self.assert_clean('// plugins { id("x") version "1" }\n// versionCatalogs\n' + self.OK)

    def test_a_comment_opener_inside_a_string_does_not_hide_the_next_line(self):
        self.assert_flagged('val u = "http://example.com"\ndependencies {\n    implementation("a.b:c:1")\n}\n')
        self.assert_flagged('val u = "/*"\ndependencies {\n    implementation("a.b:c:1")\n}\n')

    def test_a_brace_inside_a_string_does_not_end_the_dependencies_block(self):
        self.assert_flagged('dependencies {\n    implementation(libs.a) { because("a } b") }\n    implementation("a.b:c:1")\n}\n')

    def test_strings_that_are_not_dependency_declarations_pass(self):
        self.assert_clean(
            self.OK
            + 'val allowed = "fixture:apache:1.0,fixture:mit:1.0"\nval c = licenseeCase("google", "fixture:google-a:1.0", passes = true)\n'
            + 'include(":app", ":core:domain")\ntasks.named("detekt") { dependsOn(":app:licensee") }\nval t = "-Dtally.targetSdk=$targetSdk"\n'
            + 'patched.forEach { (coordinate, version) -> add("classpath", "$coordinate:$version") }\nval m = mapOf("a" to "b")\n'
            + 'extra["x"] = file("a:b:c")\nval list = mutableListOf<String>().apply { add("a.b:c:1") }\n'
        )

    def test_a_justified_literal_passes_only_with_three_words_of_reason_in_a_comment(self):
        self.assert_clean(f'{self.OK}dependencies {{ implementation("a.b:c:1") }} {self.JUST}\n')
        self.assert_clean(f'{self.OK}dependencies {{ implementation("a.b:c:1") /* justified: fixture project needs literal */ }}\n')
        self.assert_clean(f"plugins {{ id 'x' version '1' }} {self.JUST}\n{self.OK}", name="lib/build.gradle")
        self.assert_flagged(f'{self.OK}dependencies {{ implementation("a.b:c:1") }} // justified: ok\n')
        self.assert_flagged(f'{self.OK}dependencies {{ implementation("a.b:c:1") }} // justified:\n')
        self.assert_flagged(f'{self.OK}dependencies {{ implementation("a.b:c:1") }} // justified: x y z\n')
        # The reason must be on the line of the literal, not on the line above, and in a comment, not in a string.
        self.assert_flagged(f'{self.OK}{self.JUST}\ndependencies {{ implementation("a.b:c:1") }}\n')
        self.assert_flagged(f'{self.OK}dependencies {{ implementation("a.b:c:1", "justified: fixture project needs literal") }}\n')
        # One justified literal does not waive another line.
        self.assert_flagged(f'dependencies {{\n    implementation("a.b:c:1") {self.JUST}\n    implementation("d.e:f:1")\n}}\n')

    def test_the_message_names_file_and_line(self):
        found = self.assert_flagged("// one\n// two\ndependencies {\n    implementation(\"a.b:c:1\")\n}\n")
        self.assertRegex(found[0], r"^app/build\.gradle\.kts:4: ")
        self.assertIn("a.b:c", found[0])

    def test_every_gradle_file_is_read_but_not_build_output(self):
        bad = 'dependencies { implementation("a.b:c:1") }\n'
        for name in (
            "build.gradle.kts", "core/domain/build.gradle.kts", "settings.gradle.kts", "buildSrc/src/main/kotlin/x.gradle.kts", "deep/er/mod/build.gradle",
            "init.gradle",
        ):
            with self.subTest(name=name):
                self.assert_flagged(bad, name=name, extra={"app/build.gradle.kts": self.OK})
        for name in ("app/build/tmp/build.gradle.kts", "node_modules/x/build.gradle", "app/.gradle/x.gradle.kts", "firebase/build.gradle.kts.txt"):
            with self.subTest(name=name):
                self.assert_clean(bad, name=name, extra={"app/build.gradle.kts": self.OK})

    def test_a_tree_without_gradle_files_or_declarations_does_not_pass_vacuously(self):
        for files in (
            {},
            {"README.md": "dependencies { implementation(libs.a) }\n"},
            {"app/build.gradle.kts": "plugins { alias(libs.plugins.x) }\n"},
            {"app/build.gradle.kts": "dependencies {\n}\n// dependencies { implementation(libs.a) }\n"},
            {"lib/build.gradle": "dependencies {}\nimplementation(libs.a)\n"},
        ):
            with self.subTest(files=files):
                found = cbg.catalog_problems(tree(files))
                self.assertEqual(len(found), 1, found)
                self.assertIn("vacuously", found[0])

    def test_stats_count_files_and_declarations(self):
        files = {
            "app/build.gradle.kts": self.OK + "dependencies {\n    api(libs.b)\n    testImplementation(libs.c)\n    constraints { api(libs.d) }\n}\n",
            "x/build.gradle": "dependencies {\n    implementation libs.a\n}\n",
            "y/build.gradle": "// none\n",
        }
        self.assertEqual(cbg.catalog_stats(tree(files)), (3, 5))
        self.assertEqual(cbg.catalog_stats(tree({"app/build.gradle.kts": "dependencies.implementation(libs.a)\n"})), (1, 1))

    def test_the_real_repository_passes_and_is_looked_at(self):
        self.assertEqual(cbg.catalog_problems(ROOT), [])
        files, declarations = cbg.catalog_stats(ROOT)
        self.assertGreaterEqual(files, 9)
        self.assertGreaterEqual(declarations, 40)


class TargetSdk(unittest.TestCase):
    def problems(self, text, name="app/build.gradle.kts"):
        return cbg.target_sdk_problems(tree({name: text}))

    def cfg(self, line):
        return f"android {{\n    defaultConfig {{\n        minSdk = 26\n        {line}\n    }}\n}}\n"

    def test_at_or_above_the_floor_passes(self):
        for v in (36, 37, 40, 100):
            with self.subTest(v=v):
                self.assertEqual(self.problems(self.cfg(f"targetSdk = {v}")), [])

    def test_below_the_floor_is_flagged(self):
        for v in (35, 34, 30, 1, 0):
            with self.subTest(v=v):
                found = self.problems(self.cfg(f"targetSdk = {v}"))
                self.assertEqual(len(found), 1, found)
                self.assertIn("targetSdk", found[0])
                self.assertRegex(found[0], r"^app/build\.gradle\.kts:4: ")

    def test_every_dsl_form_is_read(self):
        ok = {
            "targetSdk = 36": 36,
            "targetSdk=36": 36,
            "targetSdk(36)": 36,
            "targetSdkVersion(36)": 36,
            "targetSdkVersion 36": 36,
            "targetSdk 36": 36,
            "targetSdk { version = release(36) }": 36,
        }
        for line in ok:
            with self.subTest(line=line):
                self.assertEqual(self.problems(self.cfg(line)), [])
                low = re.sub(r"36", "35", line)
                self.assertEqual(len(self.problems(self.cfg(low))), 1, low)

    def test_a_groovy_build_file_is_read(self):
        """R1-01: `*.gradle` files count, not only `*.gradle.kts`."""
        self.assertEqual(len(self.problems("android { targetSdk 29 }\n", name="lib/build.gradle")), 1)
        self.assertEqual(self.problems("android { targetSdk 36 }\n", name="lib/build.gradle"), [])

    def test_the_multi_line_block_form_is_read(self):
        text = self.cfg("targetSdk {\n            version = release(35)\n        }")
        self.assertEqual(len(self.problems(text)), 1)
        self.assertEqual(self.problems(self.cfg("targetSdk {\n            version = release(37)\n        }")), [])

    def test_a_value_that_cannot_be_read_fails_closed(self):
        for line in (
            "targetSdk = libs.versions.target.get().toInt()", "targetSdk = someVariable", "targetSdkPreview = \"Z\"", "targetSdk = 36 - 1", "targetSdk = 3_5",
        ):
            with self.subTest(line=line):
                found = self.problems(self.cfg(line))
                self.assertEqual(len(found), 1, found)
                self.assertIn("targetSdk", found[0])

    def test_a_preview_target_is_flagged(self):
        self.assertEqual(len(self.problems(self.cfg("targetSdkPreview = \"Baklava\""))), 1)
        self.assertEqual(len(self.problems(self.cfg("targetSdk { version = preview(\"Baklava\") }"))), 1)

    def test_a_lower_value_anywhere_is_flagged_even_if_another_is_fine(self):
        text = (
            "android {\n    defaultConfig { targetSdk = 37 }\n    productFlavors {\n        create(\"old\") { targetSdk = 30 }\n    }\n}\n"
        )
        found = self.problems(text)
        self.assertEqual(len(found), 1, found)
        self.assertRegex(found[0], r":4: ")

    def test_a_qualified_or_setter_assignment_is_read_next_to_a_plain_one(self):
        """R1-01: these forms used to be invisible, so another plain `targetSdk = 37` made the guard pass."""
        plain = "android { defaultConfig { targetSdk = 37 } }\n"
        for low in (
            "android.defaultConfig.targetSdk = 30",
            "defaultConfig.targetSdk = 30",
            "android { productFlavors { create(\"old\") { this.targetSdk = 30 } } }",
            "android { defaultConfig { setTargetSdkVersion(30) } }",
            "android { defaultConfig { setTargetSdk(30) } }",
            "android?.defaultConfig?.targetSdk = 30",
            "android.defaultConfig.targetSdkVersion(30)",
        ):
            with self.subTest(low=low):
                found = self.problems(plain + low + "\n")
                self.assertEqual(len(found), 1, found)
                self.assertIn("below the Play minimum", found[0])
                self.assertRegex(found[0], r":2: ")

    def test_a_qualified_or_setter_assignment_at_the_floor_passes_and_counts(self):
        for ok in ("android.defaultConfig.targetSdk = 36", "this.targetSdk = 37", "defaultConfig { setTargetSdkVersion(37) }"):
            with self.subTest(ok=ok):
                self.assertEqual(self.problems(ok + "\n"), [])
                self.assertEqual(len(cbg.target_sdk_values(tree({"app/build.gradle.kts": ok + "\n"}))), 1)

    def test_a_qualified_or_setter_value_that_cannot_be_read_fails_closed(self):
        plain = "android { defaultConfig { targetSdk = 37 } }\n"
        for bad in (
            "android.defaultConfig.targetSdk = someVariable",
            "this.targetSdk = 36 - 1",
            "defaultConfig.setTargetSdkVersion(v)",
            "android.defaultConfig.targetSdkPreview = \"Z\"",
        ):
            with self.subTest(bad=bad):
                self.assertEqual(len(self.problems(plain + bad + "\n")), 1, bad)

    def test_any_other_assignment_or_call_of_target_sdk_fails_closed(self):
        """R2-01: a qualifier the statement pattern cannot parse must not hide a low target next to a plain `targetSdk = 37`."""
        plain = "android { defaultConfig { targetSdk = 37 } }\n"
        for hidden in (
            'getByName("x").targetSdk = 30',
            'productFlavors["old"].targetSdk = 30',
            "a!!.targetSdk = 30",
            "defaultConfig .targetSdk = 30",
            "defaultConfig\n    .targetSdk = 30",
            "defaultConfig\n    .setTargetSdkVersion(30)",
            "defaultConfig\n    .targetSdk\n    = 30",
            'getByName("x").targetSdk { version = release(30) }',
            "a.targetSdkVersion 30",
            "a().targetSdk(30)",
            "val targetSdk = 30",
        ):
            with self.subTest(hidden=hidden):
                found = self.problems(plain + hidden + "\n")
                self.assertEqual(len(found), 1, found)
                self.assertIn("targetSdk", found[0].replace("TargetSdk", "targetSdk"))
                self.assertRegex(found[0], r":[2-5]: ")

    def test_a_target_sdk_that_only_a_loose_pattern_sees_is_not_a_vacuous_pass(self):
        found = self.problems('getByName("x").targetSdk = 37\n')
        self.assertEqual(len(found), 1, found)  # unreadable, so there is no value to count and the problem says so

    def test_reads_of_a_qualified_target_sdk_do_not_count(self):
        text = (
            "android { defaultConfig { targetSdk = 37 } }\n"
            "val a = android.defaultConfig.targetSdk\nval b = checkNotNull(android.defaultConfig.targetSdk)\n"
            "println(android.defaultConfig.targetSdk)\nfoo(android.defaultConfig.targetSdk, 1)\nif (x == android.defaultConfig.targetSdk) {}\n"
            "if (android.defaultConfig.targetSdk == 36) {}\nval c = x.targetSdk\nval d = 1\nfun f(targetSdk: Int) = targetSdk\n"
            "val e = a.targetSdk ?: 0\nval f = a.targetSdk > 3\n"
        )
        self.assertEqual(self.problems(text), [])

    def test_comments_and_non_declarations_do_not_count(self):
        text = (
            "// targetSdk = 20\n/* targetSdk = 21 */\nandroid { defaultConfig { targetSdk = 37 } }\n"
            "val x = \"targetSdk = 22\"\nclass A(@get:Input val targetSdk: Int)\nval y = checkNotNull(android.defaultConfig.targetSdk)\n"
            "val args = \"-Dtally.targetSdk=$targetSdk\"\n"
        )
        self.assertEqual(self.problems(text), [])

    def test_a_tree_without_a_target_sdk_does_not_pass_vacuously(self):
        for files in ({}, {"app/build.gradle.kts": "android { compileSdk = 37 }\n"}, {"README.md": "targetSdk = 37\n"}):
            with self.subTest(files=files):
                found = cbg.target_sdk_problems(tree(files))
                self.assertTrue(any("no targetSdk" in p for p in found), found)

    def test_build_output_is_not_read(self):
        found = cbg.target_sdk_problems(tree({"app/build.gradle.kts": self.cfg("targetSdk = 37"), "app/build/x.gradle.kts": self.cfg("targetSdk = 20")}))
        self.assertEqual(found, [])

    def test_the_floor_is_pinned_and_a_floor_constant_cannot_quietly_drop(self):
        self.assertEqual(cbg.TARGET_SDK_FLOOR, 36)

    def test_the_real_repository_passes_and_has_a_target_sdk(self):
        self.assertEqual(cbg.target_sdk_problems(ROOT), [])
        values = cbg.target_sdk_values(ROOT)
        self.assertTrue(values and all(v >= 36 for _p, _l, v in values), values)


class Manifest(unittest.TestCase):
    RULES = 'android:dataExtractionRules="@xml/data_extraction_rules" android:fullBackupContent="@xml/backup_rules"'
    RULE_FILES = {
        "app/src/main/res/xml/data_extraction_rules.xml": "<data-extraction-rules/>",
        "app/src/main/res/xml/backup_rules.xml": "<full-backup-content/>",
    }

    def problems(self, text, name="app/src/main/AndroidManifest.xml", extra=None):
        files = {name: text}
        files.update(extra or {})
        return cbg.manifest_problems(tree(files))

    def test_backup_off_passes_with_or_without_rules(self):
        self.assertEqual(self.problems(manifest('android:allowBackup="false"')), [])
        self.assertEqual(self.problems(manifest(f'android:allowBackup="false" {self.RULES}'), extra=self.RULE_FILES), [])

    def test_backup_on_with_both_rules_and_their_files_passes(self):
        self.assertEqual(self.problems(manifest(f'android:allowBackup="true" {self.RULES}'), extra=self.RULE_FILES), [])

    def test_backup_on_without_rules_is_flagged(self):
        found = self.problems(manifest('android:allowBackup="true"'))
        self.assertEqual(len(found), 1, found)
        self.assertIn("allowBackup", found[0])

    def test_backup_on_with_only_one_rule_is_flagged(self):
        one = 'android:allowBackup="true" android:dataExtractionRules="@xml/data_extraction_rules"'
        two = 'android:allowBackup="true" android:fullBackupContent="@xml/backup_rules"'
        for attrs in (one, two):
            with self.subTest(attrs=attrs):
                found = self.problems(manifest(attrs), extra=self.RULE_FILES)
                self.assertEqual(len(found), 1, found)

    def test_a_rule_that_points_to_a_missing_file_is_flagged(self):
        found = self.problems(manifest(f'android:allowBackup="true" {self.RULES}'))
        self.assertEqual(len(found), 2, found)
        self.assertTrue(all("missing" in p for p in found), found)

    def test_a_rule_that_is_not_an_xml_resource_is_flagged(self):
        found = self.problems(
            manifest('android:allowBackup="true" android:dataExtractionRules="@string/x" android:fullBackupContent="backup.xml"'),
            extra=self.RULE_FILES,
        )
        self.assertEqual(len(found), 2, found)

    def test_no_allow_backup_attribute_means_on_and_needs_rules(self):
        self.assertEqual(len(self.problems(manifest(""))), 1)
        self.assertEqual(self.problems(manifest(self.RULES), extra=self.RULE_FILES), [])

    def test_an_overlay_manifest_without_the_attribute_inherits_the_main_one(self):
        main = {"app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"')}
        self.assertEqual(self.problems(manifest(""), name="app/src/debug/AndroidManifest.xml", extra=main), [])

    def test_an_overlay_manifest_that_turns_backup_on_is_flagged(self):
        found = self.problems(
            manifest('android:allowBackup="true"'),
            name="app/src/debug/AndroidManifest.xml",
            extra={"app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"')},
        )
        self.assertEqual(len(found), 1, found)
        self.assertIn("src/debug", found[0])

    def test_a_value_that_is_not_a_literal_fails_closed(self):
        for v in ("@bool/backup", "${allowBackup}", "TRUE ", ""):
            with self.subTest(v=v):
                self.assertEqual(len(self.problems(manifest(f'android:allowBackup="{v}"'))), 1)

    def test_true_in_any_letter_case_counts_as_true(self):
        self.assertEqual(len(self.problems(manifest('android:allowBackup="TRUE"'))), 1)
        self.assertEqual(len(self.problems(manifest('android:allowBackup="false" android:usesCleartextTraffic="True"'))), 1)

    def test_an_overlay_without_allow_backup_needs_a_main_application_that_sets_it(self):
        """R1-02: the overlay inherits the main manifest's value only when that manifest has an <application> (and is checked itself)."""
        overlay = manifest('android:label="x"')
        lib = f"<manifest {MANIFEST_NS}><uses-permission android:name=\"x\"/></manifest>"
        for main in ({}, {"app/src/main/AndroidManifest.xml": lib}):
            with self.subTest(main=list(main)):
                found = self.problems(overlay, name="app/src/release/AndroidManifest.xml", extra=main)
                self.assertEqual(len(found), 1, found)
                self.assertIn("allowBackup", found[0])
                self.assertIn("src/release", found[0])
        main = {"app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"')}
        self.assertEqual(self.problems(overlay, name="app/src/release/AndroidManifest.xml", extra=main), [])
        main = {"app/src/main/AndroidManifest.xml": manifest(f'android:allowBackup="true" {self.RULES}')}
        extra = dict(main, **self.RULE_FILES)
        self.assertEqual(self.problems(overlay, name="app/src/release/AndroidManifest.xml", extra=extra), [])

    def test_an_android_test_manifest_without_allow_backup_needs_no_main_manifest(self):
        """A library module has only the test APK's manifest (`core/data/src/androidTest`); that APK is never shipped. Setting it on still needs rules."""
        main = {"app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"')}
        name = "lib/src/androidTest/AndroidManifest.xml"
        self.assertEqual(cbg.manifest_problems(tree(dict(main, **{name: manifest("")}))), [])
        found = cbg.manifest_problems(tree(dict(main, **{name: manifest('android:allowBackup="true"')})))
        self.assertEqual(len(found), 1, found)
        self.assertIn("allowBackup", found[0])

    def test_an_overlay_of_another_module_does_not_inherit_this_modules_main_manifest(self):
        main = {"app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"')}
        found = self.problems(manifest(""), name="other/src/release/AndroidManifest.xml", extra=main)
        self.assertEqual(len(found), 1, found)

    def test_only_the_android_namespace_counts_in_a_manifest(self):
        """R1-03: `tools:` (or any other prefix) with the same local name must not hide or replace the `android:` attribute."""
        tools = 'xmlns:tools="http://schemas.android.com/tools"'

        def tm(attrs):
            return f"<manifest {MANIFEST_NS} {tools}><application {attrs}/></manifest>"
        for bad in (
            'android:allowBackup="false" android:usesCleartextTraffic="true" tools:usesCleartextTraffic="false"',
            'tools:usesCleartextTraffic="false" android:allowBackup="false" android:usesCleartextTraffic="true"',
            'android:allowBackup="true" tools:allowBackup="false"',
            'tools:allowBackup="false" android:allowBackup="true"',
            'android:allowBackup="true" tools:dataExtractionRules="@xml/data_extraction_rules" tools:fullBackupContent="@xml/backup_rules"',
        ):
            with self.subTest(bad=bad):
                found = self.problems(tm(bad), extra=self.RULE_FILES)
                self.assertEqual(len(found), 1, found)
        for ok in (
            'android:allowBackup="false" tools:usesCleartextTraffic="true"',
            'android:allowBackup="false" tools:allowBackup="true"',
            'tools:allowBackup="true" android:allowBackup="false"',
        ):
            with self.subTest(ok=ok):
                self.assertEqual(self.problems(tm(ok)), [])

    def test_only_the_android_namespace_counts_for_the_backup_rules(self):
        tools = 'xmlns:tools="http://schemas.android.com/tools"'
        text = f'<manifest {MANIFEST_NS} {tools}><application android:allowBackup="true" {self.RULES} tools:dataExtractionRules="@xml/other"/></manifest>'
        self.assertEqual(self.problems(text, extra=self.RULE_FILES), [])

    def test_network_security_config_attributes_are_not_namespaced(self):
        """R1-03: a prefixed `cleartextTrafficPermitted` cannot hide the plain one, and a prefixed one alone is not the plain one."""
        tools = 'xmlns:tools="http://schemas.android.com/tools"'
        base = {"app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"')}

        def nsc(attrs):
            return dict(base, **{"app/src/main/res/xml/nsc.xml": f"<network-security-config {tools}><base-config {attrs}/></network-security-config>"})

        for bad in (
            'cleartextTrafficPermitted="true" tools:cleartextTrafficPermitted="false"',
            'tools:cleartextTrafficPermitted="false" cleartextTrafficPermitted="true"',
        ):
            with self.subTest(bad=bad):
                found = cbg.manifest_problems(tree(nsc(bad)))
                self.assertEqual(len(found), 1, found)
        self.assertEqual(cbg.manifest_problems(tree(nsc('tools:cleartextTrafficPermitted="true"'))), [])

    def test_cleartext_traffic_is_flagged_and_false_passes(self):
        found = self.problems(manifest('android:allowBackup="false" android:usesCleartextTraffic="true"'))
        self.assertEqual(len(found), 1, found)
        self.assertIn("usesCleartextTraffic", found[0])
        self.assertEqual(self.problems(manifest('android:allowBackup="false" android:usesCleartextTraffic="false"')), [])

    def test_cleartext_traffic_that_is_not_a_literal_is_flagged(self):
        self.assertEqual(len(self.problems(manifest('android:allowBackup="false" android:usesCleartextTraffic="@bool/clear"'))), 1)
        self.assertEqual(len(self.problems(manifest('android:allowBackup="false" android:usesCleartextTraffic="${clear}"'))), 1)

    def test_cleartext_traffic_in_an_overlay_manifest_is_flagged(self):
        found = self.problems(
            manifest('android:usesCleartextTraffic="true"'),
            name="app/src/debug/AndroidManifest.xml",
            extra={"app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"')},
        )
        self.assertEqual(len(found), 1, found)

    def test_a_network_security_config_with_cleartext_permitted_is_flagged(self):
        main = {"app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false" android:networkSecurityConfig="@xml/nsc"')}
        for body in (
            '<base-config cleartextTrafficPermitted="true"/>',
            '<domain-config cleartextTrafficPermitted="true"><domain>example.com</domain></domain-config>',
            '<base-config cleartextTrafficPermitted="TRUE"><trust-anchors/></base-config>',
            '<base-config cleartextTrafficPermitted="@bool/x"/>',
            '<domain-config><domain>a.com</domain><domain-config cleartextTrafficPermitted="true"><domain>b.a.com</domain></domain-config></domain-config>',
        ):
            with self.subTest(body=body):
                files = dict(main)
                files["app/src/main/res/xml/nsc.xml"] = f"<network-security-config>{body}</network-security-config>"
                found = cbg.manifest_problems(tree(files))
                self.assertEqual(len(found), 1, found)
                self.assertIn("cleartextTrafficPermitted", found[0])
                self.assertIn("nsc.xml", found[0])

    def test_the_android_test_source_set_may_allow_cleartext_for_the_emulators(self):
        """The test APK talks plain HTTP to the Auth emulator on 10.0.2.2 (`core/data/src/androidTest`) and is never shipped, so it is the
        one place where cleartext is accepted: its manifest and its network security configs."""
        nsc = '<network-security-config><base-config cleartextTrafficPermitted="true"/></network-security-config>'
        files = {
            "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"'),
            "app/src/androidTest/AndroidManifest.xml": manifest('android:usesCleartextTraffic="true"'),
            "app/src/androidTest/res/xml/nsc.xml": nsc,
        }
        self.assertEqual(cbg.manifest_problems(tree(files)), [])

    EMULATOR_DOMAIN = '<domain-config cleartextTrafficPermitted="true"><domain includeSubdomains="false">10.0.2.2</domain></domain-config>'

    def emulator_set_problems(self, body, name):
        files = {
            "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"'),
            name: f"<network-security-config>{body}</network-security-config>",
        }
        return cbg.manifest_problems(tree(files))

    def benchmark_problems(self, body, name="app/src/benchmark/res/xml/benchmark_network_security_config.xml"):
        return self.emulator_set_problems(body, name)

    def debug_problems(self, body, name="app/src/debug/res/xml/debug_network_security_config.xml"):
        return self.emulator_set_problems(body, name)

    # The two never-shipped source sets of :app that may reach the Firebase emulator suite (M2-42 benchmark, M2-50.2 debug).
    EMULATOR_SETS = ("benchmark", "debug")

    def test_the_emulator_source_sets_may_allow_cleartext_to_the_emulator_host_only(self):
        """M2-42: the benchmark APK talks plain HTTP to the Firebase emulator suite on the host, 10.0.2.2 from an Android emulator.
        M2-50.2: so does the debug APK, whose process (not the test APK's) the flow tests drive. Only :app's src/benchmark and
        src/debug may allow that, and only as top-level domain-configs that name 10.0.2.2 alone, without subdomains."""
        for ok in (
            self.EMULATOR_DOMAIN,
            '<domain-config cleartextTrafficPermitted="true"><domain> 10.0.2.2 </domain></domain-config>',
            '<base-config cleartextTrafficPermitted="false"/>' + self.EMULATOR_DOMAIN,
        ):
            for src in self.EMULATOR_SETS:
                with self.subTest(ok=ok, src=src):
                    self.assertEqual(self.emulator_set_problems(ok, f"app/src/{src}/res/xml/nsc.xml"), [])

    def test_the_emulator_source_sets_allow_no_other_cleartext(self):
        for bad in (
            '<base-config cleartextTrafficPermitted="true"/>',
            '<domain-config cleartextTrafficPermitted="true"><domain>example.com</domain></domain-config>',
            '<domain-config cleartextTrafficPermitted="true"><domain>10.0.2.2</domain><domain>example.com</domain></domain-config>',
            '<domain-config cleartextTrafficPermitted="true"><domain includeSubdomains="true">10.0.2.2</domain></domain-config>',
            '<domain-config cleartextTrafficPermitted="true"></domain-config>',
            '<domain-config cleartextTrafficPermitted="TRUE"><domain>10.0.2.2</domain></domain-config>',
            '<domain-config cleartextTrafficPermitted="@bool/x"><domain>10.0.2.2</domain></domain-config>',
            # a nested domain-config inherits cleartextTrafficPermitted from the one around it
            '<domain-config cleartextTrafficPermitted="true"><domain>10.0.2.2</domain><domain-config><domain>a.com</domain></domain-config>'
            "</domain-config>",
            '<domain-config><domain>a.com</domain><domain-config cleartextTrafficPermitted="true"><domain>10.0.2.2</domain></domain-config>'
            "</domain-config>",
        ):
            for src in self.EMULATOR_SETS:
                with self.subTest(bad=bad, src=src):
                    found = self.emulator_set_problems(bad, f"app/src/{src}/res/xml/nsc.xml")
                    self.assertEqual(len(found), 1, found)
                    self.assertIn("cleartextTrafficPermitted", found[0])

    def test_only_the_apps_emulator_source_sets_may_allow_the_emulator_host(self):
        """R1-01 of PR 772: the same file in src/main or src/release, a variant or flavor set (`debugX`, `benchmarkRelease`), another
        module's src/debug and a test source set each fail."""
        for name in (
            "app/src/main/res/xml/nsc.xml",
            "app/src/release/res/xml/nsc.xml",
            "app/src/benchmarkRelease/res/xml/nsc.xml",
            "app/src/debugRelease/res/xml/nsc.xml",
            "app/src/releaseDebug/res/xml/nsc.xml",
            "app/src/test/res/xml/nsc.xml",
            "app/src/staging/res/xml/nsc.xml",
            "core/data/src/benchmark/res/xml/nsc.xml",
            "core/data/src/debug/res/xml/nsc.xml",
            "feature/auth/src/debug/res/xml/nsc.xml",
            "app/src/debug/other/res/xml/nsc.xml",
            "app/debug/res/xml/nsc.xml",
        ):
            with self.subTest(name=name):
                self.assertEqual(len(self.emulator_set_problems(self.EMULATOR_DOMAIN, name)), 1)

    PROCESS_DEATH_NSC = "processdeath/src/main/res/xml/processdeath_network_security_config.xml"

    def test_the_process_death_module_may_allow_cleartext_to_the_emulator_host_only(self):
        """M2-64: the :processdeath test module's own process seeds the Auth emulator over plain HTTP at 10.0.2.2. Its network security
        config in src/main gets the same exception as :app's emulator source sets, and nothing wider."""
        self.assertEqual(self.emulator_set_problems(self.EMULATOR_DOMAIN, self.PROCESS_DEATH_NSC), [])
        for bad in (
            '<base-config cleartextTrafficPermitted="true"/>',
            '<domain-config cleartextTrafficPermitted="true"><domain>example.com</domain></domain-config>',
            '<domain-config cleartextTrafficPermitted="true"><domain>10.0.2.2</domain><domain>example.com</domain></domain-config>',
            '<domain-config cleartextTrafficPermitted="true"><domain includeSubdomains="true">10.0.2.2</domain></domain-config>',
        ):
            with self.subTest(bad=bad):
                found = self.emulator_set_problems(bad, self.PROCESS_DEATH_NSC)
                self.assertEqual(len(found), 1, found)
                self.assertIn("cleartextTrafficPermitted", found[0])

    def test_the_process_death_exception_covers_that_modules_main_resources_alone(self):
        for name in (
            "processdeath/src/release/res/xml/nsc.xml",
            "processdeath/src/debug/res/xml/nsc.xml",
            "processdeath/src/androidTestX/res/xml/nsc.xml",
            "processdeath2/src/main/res/xml/nsc.xml",
            "other/processdeath/src/main/res/xml/nsc.xml",
            "app/src/main/res/xml/nsc.xml",
            "core/data/src/main/res/xml/nsc.xml",
        ):
            with self.subTest(name=name):
                self.assertEqual(len(self.emulator_set_problems(self.EMULATOR_DOMAIN, name)), 1)

    def test_the_process_death_manifest_may_not_turn_cleartext_on_itself(self):
        files = {
            "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"'),
            "processdeath/src/main/AndroidManifest.xml": manifest('android:allowBackup="false" android:usesCleartextTraffic="true"'),
        }
        found = cbg.manifest_problems(tree(files))
        self.assertEqual(len(found), 1, found)
        self.assertIn("usesCleartextTraffic", found[0])

    def test_a_debug_network_security_config_in_any_xml_resource_folder_is_judged_the_same(self):
        self.assertEqual(self.debug_problems(self.EMULATOR_DOMAIN, "app/src/debug/res/xml-v24/x.xml"), [])
        self.assertEqual(len(self.debug_problems('<base-config cleartextTrafficPermitted="true"/>', "app/src/debug/res/xml-v24/x.xml")), 1)

    def test_a_debug_manifest_may_not_turn_cleartext_on_itself(self):
        """The exception is for the network security config alone: the manifest attribute allows every host."""
        files = {
            "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"'),
            "app/src/debug/AndroidManifest.xml": manifest('android:usesCleartextTraffic="true"'),
            "app/src/debug/res/xml/debug_network_security_config.xml": f"<network-security-config>{self.EMULATOR_DOMAIN}</network-security-config>",
        }
        found = cbg.manifest_problems(tree(files))
        self.assertEqual(len(found), 1, found)
        self.assertIn("usesCleartextTraffic", found[0])

    def test_every_other_source_set_stays_checked_for_cleartext(self):
        nsc = '<network-security-config><base-config cleartextTrafficPermitted="true"/></network-security-config>'
        bad = 'android:allowBackup="false" android:usesCleartextTraffic="true"'
        srcs = ("debug", "release", "main", "test", "benchmark", "androidTestFixtures", "androidTestDebug", "foo/androidTest", "androidTest2")
        for src in srcs:
            with self.subTest(src=src):
                base = {"app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"')}
                in_manifest = dict(base, **{f"app/src/{src}/AndroidManifest.xml": manifest(bad)})
                self.assertEqual(len(cbg.manifest_problems(tree(in_manifest))), 1)
                self.assertEqual(len(cbg.manifest_problems(tree(dict(base, **{f"app/src/{src}/res/xml/nsc.xml": nsc})))), 1)

    def test_a_malformed_android_test_manifest_still_fails_closed(self):
        files = {
            "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"'),
            "app/src/androidTest/AndroidManifest.xml": "<manifest><application",
        }
        found = cbg.manifest_problems(tree(files))
        self.assertEqual(len(found), 1, found)
        self.assertIn("cannot parse", found[0])

    def test_a_network_security_config_in_any_source_set_is_read(self):
        files = {
            "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"'),
            "app/src/debug/res/xml-v24/x.xml": '<network-security-config><base-config cleartextTrafficPermitted="true"/></network-security-config>',
        }
        self.assertEqual(len(cbg.manifest_problems(tree(files))), 1)

    def test_a_network_security_config_without_cleartext_passes(self):
        files = {
            "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"'),
            "app/src/main/res/xml/nsc.xml": '<network-security-config><base-config cleartextTrafficPermitted="false"/>'
            '<domain-config><domain>a.com</domain><pin-set/></domain-config></network-security-config>',
        }
        self.assertEqual(cbg.manifest_problems(tree(files)), [])

    def test_other_xml_files_are_not_network_security_configs(self):
        files = {
            "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"'),
            "app/src/main/res/layout/x.xml": '<LinearLayout cleartextTrafficPermitted="true"/>',
        }
        self.assertEqual(cbg.manifest_problems(tree(files)), [])

    def test_malformed_xml_fails_closed(self):
        found = self.problems("<manifest><application")
        self.assertEqual(len(found), 1, found)
        self.assertIn("cannot parse", found[0])

    def test_a_malformed_xml_resource_fails_closed(self):
        files = {
            "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"'),
            "app/src/main/res/xml/nsc.xml": "<network-security-config><base-config",
        }
        found = cbg.manifest_problems(tree(files))
        self.assertEqual(len(found), 1, found)
        self.assertIn("nsc.xml", found[0])
        self.assertIn("cannot parse", found[0])

    def test_build_output_is_not_read(self):
        files = {
            "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"'),
            "app/build/intermediates/merged/AndroidManifest.xml": manifest('android:allowBackup="true" android:usesCleartextTraffic="true"'),
        }
        self.assertEqual(cbg.manifest_problems(tree(files)), [])

    def test_a_library_manifest_without_an_application_element_is_not_checked(self):
        lib = f'<manifest {MANIFEST_NS}><uses-permission android:name="x"/></manifest>'
        self.assertEqual(self.problems(manifest('android:allowBackup="false"'), extra={"lib/src/main/AndroidManifest.xml": lib}), [])

    def test_a_tree_without_an_application_manifest_does_not_pass_vacuously(self):
        for files in ({}, {"lib/src/main/AndroidManifest.xml": f'<manifest {MANIFEST_NS}/>'}, {"README.md": "x"}):
            with self.subTest(files=files):
                found = cbg.manifest_problems(tree(files))
                self.assertTrue(any("no manifest" in p for p in found), found)

    def test_the_real_repository_passes_and_has_an_application_manifest(self):
        self.assertEqual(cbg.manifest_problems(ROOT), [])
        self.assertGreaterEqual(len(cbg.application_manifests(ROOT)), 1)


class CommandLine(unittest.TestCase):
    GOOD_BUILD = "android { defaultConfig { targetSdk = 36 } }\ndependencies {\n    implementation(libs.a)\n    testImplementation(libs.b)\n}\n"

    def run_cli(self, root=None):
        args = [sys.executable, "-I", os.path.join(HERE, "check_build_guards.py")] + ([root] if root else [])
        return subprocess.run(args, capture_output=True, text=True)

    def test_the_real_repository_exits_zero_with_one_summary_line(self):
        r = self.run_cli()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(len(r.stdout.strip().splitlines()), 1, r.stdout)

    def test_a_bad_tree_exits_one_and_prints_one_line_per_problem(self):
        root = tree(
            {
                "app/build.gradle.kts": "android { defaultConfig { targetSdk = 30 } }\ndependencies { implementation(libs.a) }\n",
                "lib/build.gradle": "android { targetSdk 29 }\ndependencies {\n    implementation 'a.b:c:1'\n}\n",
                "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="true" android:usesCleartextTraffic="true"'),
            }
        )
        r = self.run_cli(root)
        self.assertEqual(r.returncode, 1, r.stdout + r.stderr)
        lines = [ln for ln in r.stdout.splitlines() if ln.startswith("build-guards: ")]
        # a literal coordinate, two targetSdk, cleartext, allowBackup, and lib/build.gradle:1 (`android` is not on the Groovy allowlist)
        self.assertEqual(len(lines), 6, r.stdout)
        self.assertTrue(any(ln.startswith("build-guards: lib/build.gradle:3: ") and "catalog" in ln for ln in lines), r.stdout)
        self.assertEqual(sum("targetSdk" in ln for ln in lines), 2, r.stdout)
        self.assertTrue(any("usesCleartextTraffic" in ln for ln in lines))
        self.assertTrue(any("allowBackup" in ln for ln in lines))

    def test_a_tree_with_only_a_bad_manifest_exits_one(self):
        root = tree({"app/build.gradle.kts": self.GOOD_BUILD, "app/src/main/AndroidManifest.xml": manifest("")})
        r = self.run_cli(root)
        self.assertEqual(r.returncode, 1, r.stdout + r.stderr)

    def test_a_tree_with_only_a_literal_coordinate_exits_one(self):
        files = {
            "app/build.gradle.kts": self.GOOD_BUILD + 'dependencies { testImplementation("a.b:c:1") }\n',
            "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"'),
        }
        r = self.run_cli(tree(files))
        self.assertEqual(r.returncode, 1, r.stdout + r.stderr)
        self.assertEqual(len(r.stdout.strip().splitlines()), 1, r.stdout)
        self.assertIn("catalog", r.stdout)

    def test_the_summary_line_names_the_manifests_read(self):
        files = {
            "app/build.gradle.kts": self.GOOD_BUILD,
            "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"'),
        }
        root = tree(files)
        r = self.run_cli(root)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("1 manifest", r.stdout)
        self.assertIn("1 Gradle file", r.stdout)
        self.assertIn("2 dependency declarations", r.stdout)

    def test_an_empty_tree_exits_one(self):
        self.assertEqual(self.run_cli(tree({})).returncode, 1)


SETTINGS = 'include(":app", ":core:domain")\n'
APP = 'plugins {\n    alias(libs.plugins.tally.android.application)\n}\nandroid { defaultConfig { targetSdk = 37 } }\n'
DOMAIN = 'plugins {\n    id("tally.jvm.library")\n}\n'


class Conventions(unittest.TestCase):
    def problems(self, override=None):
        files = {"settings.gradle.kts": SETTINGS, "app/build.gradle.kts": APP, "core/domain/build.gradle.kts": DOMAIN, **(override or {})}
        return cbg.convention_problems(tree({k: v for k, v in files.items() if v is not None}))

    def test_modules_on_one_convention_plugin_pass(self):
        self.assertEqual(self.problems(), [])

    def test_cross_project_configuration_is_flagged(self):
        for code in (
            "allprojects { repositories {} }",
            "subprojects {\n    tasks.withType<Test>().configureEach {}\n}",
            "rootProject.subprojects { }",
            "allprojects(Action { })",
            "configure(subprojects.filter { true }) { }",
            "gradle.allprojects { }",
            "gradle.beforeProject { }",
            "gradle.lifecycle.beforeProject { }",
            "gradle.afterProject { }",
            # M1-68 part B3 (issue 48): any use, a read too, and another project's configuration through project(...).
            "val n = allprojects.size",
            "val dirs = rootProject.allprojects.flatMap { it.layout.buildDirectory.get() }",
            "subprojects.forEach { println(it) }",
            "val kids = rootProject.getSubprojects()",
            "val all = getAllprojects()",
            "val kids = rootProject.childProjects",
            "project(\":app\").pluginManager.withPlugin(\"x\") { }",
            "project(\":app\") { }",
            "project(path = \":app\").extensions",
            "rootProject.findProject(\":app\")?.tasks",
            "evaluationDependsOn(\":app\")",
            # PR 359 R1-01: findProject(...)!!.member and the configure forms that take an Action or a lambda argument.
            "val ext = findProject(\":app\")!!.extensions",
            "rootProject.findProject(\":app\")!!.tasks.named(\"x\")",
            "project(\":app\", Action { pluginManager.apply(\"x\") })",
            "project(\":app\", { pluginManager.apply(\"x\") })",
            "project(':app', { p -> p.pluginManager.apply('x') })",
            # M1-84: isolated projects. The root project is read only through isolated.rootProject; no parent; no project(...)
            # held in a variable or passed anywhere but a dependency declaration.
            'apply(from = rootProject.file("config/licensee/policy.gradle"))',
            'val tokens = rootProject.layout.projectDirectory.file("design/tokens.json")',
            "val dir = rootProject.projectDir",
            "val dir = project.rootProject.projectDir",
            "val dir = rootProject?.projectDir",
            "val root = rootProject",
            "f(rootProject)",
            "val dir = getRootProject().getProjectDir()",
            "val dir = isolated.rootProject.projectDirectory.also { rootProject.file(\"x\") }",
            "gradle.rootProject { }",
            "gradle.rootProject(Action { })",
            "val v = parent?.version",
            "val v = project.parent!!.version",
            "val v = getParent().version",
            "val v = project.getParent().version",
            "val p = parent",
            'val app = project(":app")',
            'var app: Project? = findProject(":app")',
            'val app = rootProject.findProject(":app")',
            'configure(listOf(project(":app"))) { }',
            'configure(listOf(project(":app"), project(":core:domain"))) { }',
            'with(project(":app")) { }',
            'run(project(":app")) { }',
            'f(project(":app"))',
            'dependencies { implementation(listOf(project(":app"))) }',
            'dependencies { val p = project(":app") }',
            'dependencies { p = project(":app") }',
            'dependencies { with(project(":app")) { } }',
            "def app = project(':app')",
            # Self-review: an allowlist, not a list of banned wrappers; the template code of a string; this/getProject() receivers.
            'dependencies { (project(":app")).pluginManager.apply("x") }',
            'dependencies { id(project(":app")).version = "x" }',
            'dependencies { arrayListOf(project(":app")).forEach { it.version = "1" } }',
            'dependencies { ps.add(project(":app")) }',
            'dependencies { implementation(Pair(project(":a"), 1).first) }',
            'dependencies { project(":app") }',
            "dependencies { ps = [null, project(':app')] }",
            'val d = "${rootProject.projectDir}/x"',
            'val d = "$rootProject/x"',
            "def d = \"${rootProject.projectDir}/x\"",
            "val v = this.parent?.version",
            "val v = getProject().parent",
            "gradle.projectsLoaded { }",
            "gradle.projectsEvaluated { }",
            # PR 384 R1-01: project/findProject without the literal `project(` token; R1-02: a parenthesized receiver of parent.
            'val app = `project`(":app")',
            '`project`(":app").pluginManager.apply("x")',
            'val app = `findProject`(":app")',
            'val v = project.`project`(":app")',
            'dependencies { `project`(":app") }',
            "val p = ::project",
            "val p = ::`project`",
            '(::project)(":app")',
            "val f = Project::findProject",
            "def app = this.&project",
            "def app = this.& findProject",
            "owner.'project'(':app')",
            'owner."project"(":app")',
            "'findProject' (':app')",
            "val v = (project).parent",
            "val v = (this).parent",
            "val v = ( project )?.parent?.version",
            "val v = (getProject()).parent",
            # PR 384 R2-02, R2-03: a dynamic call, and a backticked, doubly parenthesized, `!!` or cast receiver of parent.
            "this.invokeMethod(\"project\", \":app\")",
            "val v = `project`.parent",
            "val v = `project`.getParent()",
            "val v = `getProject`().parent",
            "val v = ((project)).parent",
            "val v = (project!!).parent",
            "val v = (project as Project).parent",
            "val v = (project as Project?)?.parent?.version",
            # Self-review of R3 (each ran in Gradle 8.14.3): Kotlin reaches a name at run time only through Gradle's property
            # lookup, the Groovy builder and reflection, so those fail as a class; parent fails on any receiver.
            'val p = project.property("parent")',
            'val p = project.findProperty("rootProject")',
            'val n = "parent"; val p = project.property(n)',
            'val p = project.property("$n")',
            'val p = project.properties["parent"]',
            'project.withGroovyBuilder { "getParent"() }',
            "val f = Project::getParent",
            "val f = Project::getRootProject",
            "val v = listOf(project).map { it.parent }",
            'val q = file("a").parent',  # fails closed: File.parent has the name, use parentFile
            "val m = Project::class.members",
            'val m = project.javaClass.getMethod("getParent")',
            "import kotlin.reflect.full.memberProperties",
            # Second self-review of R3 (each ran in Gradle 8.14.3): the lexer follows Kotlin's nested comments and backticked
            # names; a Project from a task, a dependency or the task graph; GroovyObject and InvokerHelper lookups by name.
            '/* /* */ " */ val p = project.parent',
            'val `x\'` = 1; val p = project.parent',
            'val p = tasks.findByPath(":b:help")!!.project',
            'val p = tasks.getByPath(":b:help")',
            'val p = gradle.taskGraph.allTasks.map { it.project }',
            'val p = tasks.named("x").get().getProject()',
            'val p = (dependencies.project(mapOf("path" to ":b")) as ProjectDependency).dependencyProject',
            'val p = (project as groovy.lang.GroovyObject).getProperty("parent")',
            'val p = org.codehaus.groovy.runtime.InvokerHelper.getProperty(project, "parent")',
            'val p = (project as org.gradle.internal.extensibility.DynamicObjectAware).asDynamicObject',
            'val h = java.lang.invoke.MethodHandles.lookup()',
            'val p = properties["parent"]',
            # PR 384 R4-02 (ran in Gradle 8.14.3): reflection fails as a class, by package and by the bean and field lookups.
            "import java.beans.Introspector",
            'val p = Introspector.getBeanInfo(Project::class.java).propertyDescriptors.first { it.name == "par" + "ent" }'
            '.readMethod.invoke(project) as Project',
            'val f = Project::class.java.getDeclaredField("x")',
            "val f = Project::class.java.getFields()",
            "val f = Project::class.java.declaredFields",
            "val f = Project::class.java.fields",
            "import java.beans.Expression",
            'val p = Expression(project, "get" + "Parent", arrayOf()).value as Project',
            "val m: java.lang.reflect.Method? = null",
            "import kotlin.reflect.KProperty1",
            "val h: java.lang.invoke.MethodHandle? = null",
            "val d = PropertyDescriptor(\"parent\", Project::class.java).getReadMethod()",
            # PR 384 R4-03 (ran in Gradle 8.14.3): ::getProject, and the APIs that hand out another project's tasks.
            'val p = configurations.getByName("runtimeClasspath").buildDependencies.getDependencies(null).map(Task::getProject)',
            'configurations.getByName("runtimeClasspath").buildDependencies.getDependencies(null).first().run { println(project.path) }',
            'val t = tasks.named("x").get().taskDependencies.getDependencies(null)',
            "val f = Task::getProject",
            "val f = Task::`getProject`",
            "val f = Task::getTaskDependencies",
        ):
            with self.subTest(code=code):
                found = self.problems({"build.gradle.kts": code + "\n"})
                self.assertEqual(len(found), 1, found)
                self.assertRegex(found[0], r"^build\.gradle\.kts:\d+: reaches other projects")

    def test_gradle_reflection_helpers_groovy_dispatch_and_implicit_receiver_fields_are_flagged(self):
        # Issue 400 (PR 384 R5-01 to R5-03, each ran in Gradle 8.14.3): three more ways to read a project by a computed name.
        for code in (
            # R5-01: Gradle's dynamic-object lookup and reflection helpers, by package and by identifier.
            "import org.gradle.internal.metaobject.BeanDynamicObject",
            "import org.gradle.internal.reflect.JavaPropertyReflectionUtil",
            'val p = org.gradle.internal.reflect.JavaPropertyReflectionUtil.readableProperty(project.javaClass, "x")',
            "val d = BeanDynamicObject(project)",
            "val d = ExtensibleDynamicObject(project)",
            "val d = project.asDynamicObject",
            # R5-02: Groovy run-time dispatch from Kotlin, by package and by the invokeMethod family.
            "import groovy.lang.Closure",
            "import org.codehaus.groovy.runtime.ScriptBytecodeAdapter",
            'val r = ScriptBytecodeAdapter.invokeMethod0(Foo::class.java, project, "getParent")',
            'val r = ScriptBytecodeAdapter.invokeMethodN(Foo::class.java, project, "getParent", arrayOf())',
            'val r = this.invokeMethod0(project, "getParent")',
            # R5-03: a field lookup with an implicit receiver.
            "val f = Project::class.java.run { declaredFields }",
            "val f = project.javaClass.let { it.run { declaredFields } }",
            "val f = Project::class.java.run { fields }",
            "val f = with(Project::class.java) { fields.size }",
            "val f = Project::class.java.run { `fields` }",
            "val declaredFields = 1",  # fails closed: the name is denied wherever it stands
            "val fields = 1\nval f = Project::class.java.fields",  # a local fields does not allow the member
            "val fields = 1\nval f = Project::class.java.run { this.fields }",
            "val fields = 1\nval f = Project::class.java.run { declaredFields }",
            # R1-01 of PR 998: a local `fields` must not switch the bare-fields deny off for the whole file.
            "val fields = 1\nval f = Project::class.java.run { fields }",
            "var fields = 1\nval f = with(Project::class.java) { fields.size }",
            'val fields = "a|b".split(\'|\')\nval first = fields[0]',
            "val `fields` = 1\nval n = `fields`",
        ):
            with self.subTest(code=code):
                found = self.problems({"build.gradle.kts": code + "\n"})
                self.assertGreaterEqual(len(found), 1, code)
                for line in found:
                    self.assertRegex(line, r"^build\.gradle\.kts:\d+: reaches other projects")

    def test_lookalike_names_comments_and_strings_pass(self):
        for code in (
            "val myfields = 1\nval fieldsOf = 2\nval declaredFieldsCount = 3\nval x = myfields + fieldsOf\n",
            "val s = \"fields declaredFields groovy.lang org.gradle.internal invokeMethod0\"\n",
            "// fields declaredFields org.gradle.internal groovy.lang\nval ok = 1\n",
            "val internal = 1\nval lang = 2\nval groovyLang = 3\nval dynamicObjectCount = 4\n",
            "val metaobject = org.gradle.api.Project::class.java.simpleName\n",
        ):
            with self.subTest(code=code):
                self.assertEqual(self.problems({"build.gradle.kts": code}), [])

    def test_groovy_command_syntax_and_dynamic_method_names_are_flagged(self):
        # PR 384 R2-01, R2-02: Groovy calls project(...) without parentheses, and by a method name in any kind of string.
        for code in (
            "project ':app', { apply plugin: 'x' }",
            "def app = project ':app'",
            "findProject ':app'",
            "def app = owner.project \":app\"",
            "owner.'project' ':app', { }",
            "def f = delegate.&\"project\"",
            "def f = delegate.&'findProject'",
            "owner.'''project'''(':app')",
            'owner."""project"""(\':app\')',
            "owner./project/(':app')",
            "owner.$/project/$(':app')",
            "owner.\"${'project'}\"(':app')",
            "owner.\"${name}\"",
            "this.invokeMethod('project', ':app')",
            # PR 384 R3-01, R3-02: Groovy resolves a name at run time in more ways than these lines show, so check 4 denies the class:
            # a string literal used as a name (after a dot, called, in command syntax or as a subscript key), a dynamic member
            # `.(expr)`, the meta and reflection API, and \\u escapes.
            "def r = project':b'",
            "def r = findProject':b'",
            "def r = \"${'project'}\"(':b')",
            "def r = /project/(':b')",
            "def r = $/project/$(':b')",
            "def r = project.'pro\\u006aect'(':b')",
            "def r = pro\\u006aect(':b')",
            "def r = project.('pro' + 'ject')(':b')",
            "def r = project.&('project')",
            "project.metaClass.getMetaMethod('project', String).invoke(project, ':b')",
            "def p = project.'parent'",
            "def p = project.getProperty('parent')",
            "def p = project.property('parent')",
            "def r = project['rootProject']",
            "def r = owner[\"project\"](':b')",
            "project.'allprojects' { println it.path }",
            "def r = 'project' ':b'",
            "def m = project.class.getMethod('project', String)",
            "evaluate('project(\":b\")')",
            "def p = project.@parent",
            "def p = project?.@'parent'",
            # Self-review of R3 (each ran in Gradle 8.14.3): a .gradle file uses only GROOVY_IDENTIFIERS, so a lookup API not on the
            # list fails whatever its name; a non-integer subscript, any slashy string and any \\u escape fail too.
            "def p = project.findProperty('parent')",
            "def p = findProperty('rootProject')",
            "def p = project.properties.parent",
            "def p = project.properties.get('parent')",
            "def p = project.getAt('parent')",
            "def name = 'parent'; def p = project[name]",
            "def f = project.&getParent",
            "def f = project.&getRootProject",
            "def m = project.class.methods.find { it.name == 'getParent' }.invoke(project)",
            "def x = /it's/; def p = project.parent",
            "def x = $/\"/$; def p = project.parent",
            "def p = [project]*.parent",
            "def p = project.with { it.parent }",
            "def e = project.extensions",
            "def r = 'a.b'.split(/\\./)",
            "// \\u0027",
            # Groovy calls a local closure in a dependency statement, so project(...) fails in a .gradle file outright.
            "def ok = { it.version = 'x' }; dependencies { ok project(':b') }",
            "dependencies { implementation project(':core:domain') }",
        ):
            with self.subTest(code=code):
                found = self.problems({"config/licensee/policy.gradle": code + "\n"})
                self.assertEqual(len(found), 1, found)
                self.assertRegex(found[0], r"^config/licensee/policy\.gradle:1: reaches other projects")

    def test_a_slashy_string_cannot_hide_code_from_the_guard(self):
        # A quote inside a slashy string would start a string the guard blanks; the slashy string itself fails.
        found = self.problems({"config/licensee/policy.gradle": "def x = /\'\'\'/\ndef p = project.parent\ndef y = /\'\'\'/\n"})
        self.assertTrue(found and found[0].startswith("config/licensee/policy.gradle:1: reaches other projects"), found)

    def test_a_groovy_name_off_the_allowlist_is_named(self):
        found = self.problems({"config/licensee/policy.gradle": "def ok = project.extensions\n"})
        self.assertEqual(found, ["config/licensee/policy.gradle:1: reaches other projects (`extensions` is not on the Groovy allowlist); "
                                 "a .gradle file uses only the names in GROOVY_IDENTIFIERS (Groovy resolves names at run time)"])

    def test_groovy_reads_of_the_own_project_and_plain_strings_pass(self):
        # Self-review of R3: a .gradle file uses only GROOVY_IDENTIFIERS; these forms of the licensee policy stay fine.
        code = (
            "def ok = project.ext.has('x') ? project.ext.get('x') : null\ndef line = 'project' + \"findProject\" + 'parent'\n"
            "def reason = \"${project.name}: ${version}\".toString()\ndef spdx = 4 / 2 / (1)\n"
            "def parts = 'a:b'.split(':') as List\ndef coordinates = parts[0]\nallowUrl('https://x/y') { because('z') }\n"
            "def unknown = [a: 'b', 'c': 'd']\nif (unknown.isEmpty() && parts.get(1) != null) { return }\n"
        )
        self.assertEqual(self.problems({"config/licensee/policy.gradle": code}), [])

    def test_isolated_project_reads_are_flagged_in_module_build_files_and_build_logic(self):
        # M1-84: the module build files read the root through isolated.rootProject; so do the convention plugins.
        for name in ("app/build.gradle.kts", "core/domain/build.gradle", "config/licensee/policy.gradle", "build-logic/src/main/kotlin/P.kt"):
            for code, shown in (
                ('val f = rootProject.file("x")', "rootProject"),
                ("val v = target.parent?.version", "parent"),
                ('val p = target.project(":app")', "project(...)"),
            ):
                with self.subTest(name=name, code=code):
                    base = {"app/build.gradle.kts": APP, "core/domain/build.gradle": DOMAIN}.get(name, "")
                    lines = base.count("\n")
                    found = self.problems({name: base + code + "\n"} | ({"core/domain/build.gradle.kts": None} if name.startswith("core") else {}))
                    self.assertEqual(len(found), 1, found)
                    self.assertTrue(found[0].startswith(f"{name}:{lines + 1}: reaches other projects ({shown}"), found)

    def test_settings_files_may_name_the_root_project_but_not_configure_it(self):
        # In a settings file rootProject is the ProjectDescriptor (rootProject.name), not a Project; gradle.rootProject { } is a hook.
        names = ("settings.gradle.kts", "build-logic/settings.gradle.kts", "x/settings.gradle", "build-logic/src/main/kotlin/a.settings.gradle.kts",
                 "build-logic/src/main/groovy/a.settings.gradle")
        for name in names:
            ok = SETTINGS if name == "settings.gradle.kts" else ""
            with self.subTest(name=name):
                text = 'rootProject.name = "x"\nrootProject.buildFileName = "b.kts"\nsettings.rootProject.projectDir = file("r")\n'
                self.assertEqual(self.problems({name: ok + text}), [])
            for code in ("gradle.rootProject { }", "val r = rootProject", "f(rootProject)", "it.rootProject.name = \"x\"",
                         "rootProject.children.forEach { }", "gradle.projectsLoaded { rootProject.extensions }"):
                with self.subTest(name=name, code=code):
                    found = self.problems({name: ok + code + "\n"})
                    self.assertEqual(len(found), 1, found)
                    self.assertRegex(found[0], rf"^{re.escape(name)}:\d+: reaches other projects")

    def test_isolated_reads_and_project_dependencies_pass(self):
        code = (
            'apply(from = isolated.rootProject.projectDirectory.file("config/licensee/policy.gradle").asFile)\n'
            'val t = project.isolated.rootProject.projectDirectory.file("design/tokens.json")\n'
            'val d = getIsolated().getRootProject().getProjectDirectory()\n'
            'val n = isolated.rootProject\n'
            "val g = target.isolated.rootProject.projectDirectory\n"
            "val f = layout.projectDirectory.asFile.parentFile\nval myparent = 1\nval parentDir = 2\n"
            "val r = myrootProject\nval s = rootProjectDir\nval own = project\nval path = project.path\n"
            "dependencies {\n    implementation(project(\":core:domain\"))\n    api(project(path = \":core:domain\"))\n"
            "    add(\"implementation\", project(\":core:domain\"))\n    \"implementation\"(project(\":core:domain\"))\n"
            "    testImplementation(testFixtures(project(\":core:domain\")))\n"
            "    implementation(\n        project(\":core:domain\"),\n    )\n}\n"
            "dependencies.implementation(project(\":core:domain\"))\n"
            "dependencies { implementation(`project`(\":core:domain\")) }\n"
            "val q2 = \"project\" + 'findProject'\nval q3 = listOf(\"project\")\n"
            "dependencies {\n    implementation(project(\":core:domain\")) { exclude(group = \"x\") }\n"
            "    testImplementation(platform(project(\":core:domain\")));\n}\n"
            "val s = \"${layout.projectDirectory}/$version: parent rootProject\"\n"
            "val m = mapOf(\"project\" to project.name, \"parent\" to 1)\n"
            "val ins = tasks.register(\"x\") { inputs.property(\"taskCount\", 1) }\nval f2 = file(\"a\").parentFile\n"
            "dependencies { testImplementation(libs.kotest.property) }\n"
            "val op = objects.property(String::class.java)\nval props = java.util.Properties()\nval home = System.getProperty(\"user.home\")\n"
            "/* a /* nested */ comment */ val own = project.name\nval `my name` = 1\n"
            "val parts = \"a|b\".split('|')\nval (name, other) = parts\nval first = parts[0]\n"
            "val d2 = dependencies.project(mapOf(\"path\" to \":x\"))\n"
        )
        groovy = "plugins {\n    id 'com.example'\n}\n"  # a project dependency fails in Groovy (see the Groovy deny cases)
        self.assertEqual(self.problems({"build.gradle.kts": code, "core/domain/build.gradle.kts": DOMAIN + code,
                                        "config/licensee/policy.gradle": groovy}), [])

    def test_build_logic_kotlin_must_not_configure_other_projects_or_set_target_sdk(self):
        for src, want in (("fun f(p: Project) { p.allprojects { } }", "reaches other projects"),
                          ("fun f(a: ApplicationExtension) { a.defaultConfig.targetSdk = 30 }", "targetSdk in build-logic")):
            with self.subTest(want=want):
                found = self.problems({"build-logic/src/main/kotlin/P.kt": src + "\n"})
                self.assertEqual(len(found), 1, found)
                self.assertIn(f"build-logic/src/main/kotlin/P.kt:1: {want}", found[0])

    def test_comments_strings_and_lookalikes_are_not_flagged(self):
        code = (
            "// allprojects { } minSdk\n/* subprojects { } jvmTarget */\nval s = \"allprojects { }\"\nval myallprojects = 1\n"
            "fun mysubprojects(f: () -> Unit) = f()\nval allprojectsCount = 1\n"
            # A project dependency is not a read of the other project's configuration.
            "dependencies { implementation(project(\":core:domain\")) }\nval d = dependencies.project(mapOf(\"path\" to \":x\"))\n"
            "dependencies { kover(project(path = \":app\")) }\nval subproject = project.path\n"
            "dependencies { implementation(project(\":x\", \"cfg\")) }\n"
        )
        self.assertEqual(self.problems({"build.gradle.kts": code, "core/domain/build.gradle.kts": DOMAIN + code}), [])

    def test_a_module_without_a_convention_plugin_is_flagged(self):
        found = self.problems({"core/domain/build.gradle.kts": 'plugins {\n    alias(libs.plugins.kotlin.jvm)\n}\n'})
        self.assertEqual(found, ["core/domain/build.gradle.kts: applies 0 tally convention plugins; apply exactly one (build-logic/)"])

    def test_two_convention_plugins_or_a_commented_out_one_are_flagged(self):
        for text, n in ((DOMAIN.replace("}", '    id("tally.android.library")\n}'), 2), ('plugins {\n    // id("tally.jvm.library")\n}\n', 0)):
            with self.subTest(n=n):
                self.assertEqual([f"core/domain/build.gradle.kts: applies {n} tally convention plugins; apply exactly one (build-logic/)"],
                                 self.problems({"core/domain/build.gradle.kts": text}))

    def test_the_android_test_convention_counts_as_a_module_convention(self):
        """M2-64: :processdeath applies tally.android.test (a com.android.test module), as one convention plugin."""
        for text in ('plugins {\n    alias(libs.plugins.tally.android.test)\n}\n', 'plugins {\n    id("tally.android.test")\n}\n'):
            with self.subTest(text=text):
                self.assertEqual([], self.problems({"core/domain/build.gradle.kts": text}))
        two = DOMAIN.replace("}", '    id("tally.android.test")\n}')
        self.assertEqual(["core/domain/build.gradle.kts: applies 2 tally convention plugins; apply exactly one (build-logic/)"],
                         self.problems({"core/domain/build.gradle.kts": two}))

    def test_the_dependency_floors_plugin_is_not_a_module_convention(self):
        # R1-03 (PR 320): a module with only tally.dependency.floors gets none of the module conventions.
        for text in ('plugins {\n    alias(libs.plugins.tally.dependency.floors)\n}\n', 'plugins {\n    id("tally.dependency.floors")\n}\n'):
            with self.subTest(text=text):
                self.assertEqual(["core/domain/build.gradle.kts: applies 0 tally convention plugins; apply exactly one (build-logic/)"],
                                 self.problems({"core/domain/build.gradle.kts": text}))

    def test_an_old_listicles_convention_id_is_not_a_module_convention(self):
        # M1-93 R1-01: the ids were renamed, so a module still applying listicles.* has no convention (Gradle would fail on it too).
        for text in ('plugins {\n    alias(libs.plugins.listicles.jvm.library)\n}\n', 'plugins {\n    id("listicles.android.library")\n}\n'):
            with self.subTest(text=text):
                self.assertEqual(["core/domain/build.gradle.kts: applies 0 tally convention plugins; apply exactly one (build-logic/)"],
                                 self.problems({"core/domain/build.gradle.kts": text}))

    def test_a_module_without_a_build_file_is_flagged(self):
        found = self.problems({"core/domain/build.gradle.kts": None})
        self.assertEqual(found, [":core:domain: no build file at core/domain/build.gradle.kts"])

    def test_a_groovy_build_file_counts(self):
        self.assertEqual(self.problems({"core/domain/build.gradle.kts": None, "core/domain/build.gradle": DOMAIN}), [])

    def test_settings_without_modules_is_flagged(self):
        found = self.problems({"settings.gradle.kts": 'rootProject.name = "x"\n'})
        self.assertEqual(found, ["settings.gradle.kts includes no module (the convention plugin check would pass vacuously)"])

    def test_owned_settings_repeated_in_a_module_are_flagged(self):
        for line, name in (
            ("kotlin { compilerOptions { allWarningsAsErrors.set(true) } }", "allWarningsAsErrors"),
            ("kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }", "jvmTarget"),
            ("java { sourceCompatibility = JavaVersion.VERSION_17 }", "sourceCompatibility"),
            ("android { compileOptions { targetCompatibility = JavaVersion.VERSION_17 } }", "targetCompatibility"),
            ("kotlin { jvmToolchain(17) }", "jvmToolchain"),
            ("android { compileSdk = 37 }", "compileSdk"),
            ("android { defaultConfig { minSdk = 26 } }", "minSdk"),
            ('kotlin { compilerOptions { freeCompilerArgs.add("-Xjdk-release=17") } }', "-Xjdk-release"),
            # M1-68 part B: the test settings and the test-support classpath come from the plugins too.
            ("tasks.test { useJUnitPlatform() }", "useJUnitPlatform"),
            ("android { testOptions { unitTests.all { it.useJUnitPlatform() } } }", "useJUnitPlatform"),
            ("tasks.withType<Test>().configureEach { failOnNoDiscoveredTests = true }", "failOnNoDiscoveredTests"),
            ('dependencies { testImplementation(project(":core:testing")) }', 'testImplementation(project(":core:testing"'),
            ('dependencies { testImplementation(project(path = ":core:testing")) }', 'testImplementation(project(path = ":core:testing"'),
        ):
            with self.subTest(name=name):
                found = self.problems({"core/domain/build.gradle.kts": DOMAIN + line + "\n"})
                self.assertEqual(len(found), 1, found)
                self.assertRegex(found[0], rf"^core/domain/build\.gradle\.kts:4: {re.escape(name)} is set by the convention plugins")

    def test_the_root_build_file_is_not_a_module(self):
        self.assertEqual(self.problems({"build.gradle.kts": 'tasks.withType<Detekt>().configureEach { jvmTarget = "17" }\n'}), [])

    def test_no_settings_file_skips_the_module_part(self):
        self.assertEqual(cbg.convention_problems(tree({"app/build.gradle.kts": "android { compileSdk = 37 }\n"})), [])

    def test_the_real_repository_has_six_modules_on_convention_plugins(self):
        self.assertEqual(cbg.convention_problems(ROOT), [])
        self.assertEqual(len(cbg.module_paths(ROOT)), 6)

    def test_the_real_build_files_have_no_bare_fields(self):
        for path in ("build.gradle.kts", "app/build.gradle.kts", "core/domain/build.gradle.kts", "core/data/build.gradle.kts"):
            with self.subTest(path=path):
                text = cbg.strip(cbg.read(ROOT, path), blank_strings=True, templates=True, kotlin=True)
                self.assertEqual(cbg.BARE_FIELDS.findall(text), [])

    def test_the_real_module_build_files_read_the_root_through_isolated_projects(self):
        # M1-84: not vacuous: the module build files and the licensee policy do read root files, through isolated.rootProject.
        for rel in ("app/build.gradle.kts", "core/data/build.gradle.kts", "core/domain/build.gradle.kts", "config/licensee/policy.gradle"):
            with self.subTest(rel=rel):
                code = cbg.strip(cbg.read(ROOT, rel), blank_strings=True)
                self.assertRegex(code, r"isolated\s*\.\s*rootProject\s*\.\s*projectDirectory\s*\.\s*file\(", rel)


ROOT_BUILD = 'val tallyModules = listOf(":app", ":core:domain")\ntasks.named("detekt") { dependsOn(tallyModules.map { "$it:tallyChecks" }) }\n'


class Aggregation(unittest.TestCase):
    """M1-68 part B2: the root runs each module's own checks by task path, so its module list must be the settings one."""

    def problems(self, root_build=ROOT_BUILD, settings=SETTINGS):
        files = {"settings.gradle.kts": settings, "build.gradle.kts": root_build}
        return cbg.aggregation_problems(tree({k: v for k, v in files.items() if v is not None}))

    def test_the_settings_modules_on_detekt_pass(self):
        self.assertEqual(self.problems(), [])
        self.assertEqual(self.problems(ROOT_BUILD.replace('":app", ":core:domain"', '":core:domain",\n    ":app",\n')), [])

    def test_a_list_that_spotless_wraps_after_the_equals_sign_counts(self):
        """M2-64: the list grew past the line limit, and the formatter puts `listOf(...)` on the next line."""
        self.assertEqual(self.problems(ROOT_BUILD.replace("modules = ", "modules =\n    ")), [])

    def test_a_missing_or_extra_module_is_flagged(self):
        self.assertEqual(self.problems(settings='include(":app", ":core:domain", ":core:data")\n'),
                         ["build.gradle.kts: tallyModules misses :core:data (settings.gradle.kts includes it)"])
        self.assertEqual(self.problems(ROOT_BUILD.replace('":core:domain"', '":core:domain", ":core:gone"')),
                         ["build.gradle.kts: tallyModules lists :core:gone, which settings.gradle.kts does not include"])
        self.assertEqual(self.problems(ROOT_BUILD.replace('":core:domain"', '":core:domain", ":app"')),
                         ["build.gradle.kts: tallyModules lists :app twice"])

    def test_no_list_or_a_commented_out_one_is_flagged(self):
        want = "build.gradle.kts: no `val tallyModules = listOf(...)` (the root runs every module's tallyChecks by task path)"
        for text in (None, "", "// " + ROOT_BUILD, ROOT_BUILD.replace("val tallyModules", "val modules")):
            with self.subTest(text=text):
                self.assertIn(want, self.problems(text))

    def test_detekt_must_depend_on_every_listed_module_check(self):
        want = ['build.gradle.kts: detekt does not depend on dependsOn(tallyModules.map { "$it:tallyChecks" })']
        for old, new in (("tallyChecks", "checkWarningsAsErrors"), ('tasks.named("detekt")', 'tasks.named("lint")'),
                         ('tasks.named("detekt") {', '// tasks.named("detekt") {')):
            with self.subTest(new=new):
                self.assertEqual(self.problems(ROOT_BUILD.replace(old, new)), want)

    def test_the_old_listicles_names_are_not_accepted(self):
        # M1-93 R1-01: the root list and the wiring must use the tally names.
        for old, new in (("tallyModules", "listiclesModules"), ("tallyChecks", "listiclesChecks")):
            with self.subTest(old=old):
                self.assertNotEqual([], self.problems(ROOT_BUILD.replace(old, new)))

    def test_no_settings_file_skips_it(self):
        self.assertEqual(self.problems(None, settings=None), [])

    def test_the_real_repository_runs_every_module_check(self):
        self.assertEqual(cbg.aggregation_problems(ROOT), [])

    def test_main_reports_it(self):
        d = tree({"settings.gradle.kts": SETTINGS, "build.gradle.kts": "", "app/build.gradle.kts": APP, "core/domain/build.gradle.kts": DOMAIN})
        self.assertIn("tallyModules", "".join(cbg.aggregation_problems(d)))
        self.assertEqual(cbg.main(["x", d]), 1)


IP = "org.gradle.isolated-projects"
OLD_IP = "org.gradle.unsafe.isolated-projects"  # M2-382.7: deprecated by Gradle 9, removed in a later release
PROPS = f"org.gradle.parallel=true\norg.gradle.tooling.parallel=true\norg.gradle.configuration-cache=true\n{IP}=true\nkotlin.code.style=official\n"


# trace: M2-382.7
class IsolatedProjects(unittest.TestCase):
    """M1-98, check 5: gradle.properties keeps Gradle's isolated projects mode on, read as java.util.Properties reads it, and
    nothing that starts Gradle (shell scripts, gradlew, workflows, git hooks) sets it again on the command line."""

    MISSING = f"gradle.properties: {IP}=true missing"

    def problems(self, props=PROPS, extra=None, settings=SETTINGS):
        files = {"settings.gradle.kts": settings, "gradle.properties": props}
        files.update(extra or {})
        return cbg.isolated_projects_problems(tree({k: v for k, v in files.items() if v is not None}))

    def assert_flagged(self, want, props=PROPS, extra=None):
        found = self.problems(props, extra)
        self.assertEqual(len(found), 1, f"{props!r} {extra} -> {found}")
        self.assertIn(want, found[0])
        self.assertIn("M1-98", found[0])

    def test_on_passes_in_every_spelling_java_properties_reads(self):
        for props in (PROPS, f"{IP}=true", f"{IP} = true\n", f"  {IP}:true\n", f"{IP} true\n", f"{IP}\t=\ttrue\n",
                      f"{IP}=false\n{IP}=true\n", f"{IP}=tr\\\n    ue\n", f"# {IP}=false \\\n{IP}=true\n",
                      f"! {IP}=false\n{IP}=true\n", "org.gradle.isolated\\-projects=true\n", f"{IP}=\\u0074rue\n",
                      f"{IP}=true\r\nandroid.useAndroidX=true\r\n"):
            with self.subTest(props=props):
                self.assertEqual(self.problems(props), [])

    def test_off_missing_or_not_exactly_true_is_flagged(self):
        for props in (PROPS.replace(f"{IP}=true", f"{IP}=false"), f"{IP}=true\n{IP}=false\n", f"{IP}=TRUE\n", f"{IP}=yes\n",
                      f"{IP}=true # on\n", f"{IP}=true  \n", f"{IP}=\n", f"{IP}=1\n"):
            with self.subTest(props=props):
                self.assert_flagged(f"gradle.properties: {IP} must be exactly true", props)

    def test_commented_out_or_swallowed_by_a_continuation_counts_as_missing(self):
        for props in ("", PROPS.replace(f"{IP}=true\n", ""), f"# {IP}=true\n", f"! {IP}=true\n", f"   # {IP}=true\n",
                      f"kotlin.code.style=official \\\n{IP}=true\n", f"{IP}x=true\n", f"x.{IP}=true\n",
                      "org.gradle.isolated_projects=true\n"):
            with self.subTest(props=props):
                found = self.problems(props)
                self.assertTrue(found and found[0].startswith(self.MISSING), f"{props!r} -> {found}")

    def test_another_key_for_the_same_mode_is_flagged(self):
        for key in (f"systemProp.{IP}", OLD_IP, f"{IP}.enabled", "org.gradle.isolatedProjects"):
            with self.subTest(key=key):
                self.assert_flagged(f"gradle.properties: {key} also names isolated projects", PROPS + f"{key}=false\n")

    def test_the_deprecated_name_does_not_stand_in_for_the_new_one(self):
        found = self.problems(PROPS.replace(f"{IP}=true", f"{OLD_IP}=true"))
        self.assertEqual(len(found), 2, found)
        self.assertTrue(found[0].startswith(self.MISSING), found)
        self.assertIn(f"gradle.properties: {OLD_IP} also names isolated projects", found[1])

    def test_only_java_line_ends_split_properties(self):
        # java.util.Properties ends a line at \\n, \\r or \\r\\n only: a vertical tab keeps the mode inside the previous value
        for sep in ("\x0b", "\x0c", "\x1c", "\x85", "\u2028"):
            with self.subTest(sep=repr(sep)):
                found = self.problems(f"kotlin.code.style=official{sep}{IP}=true\n")
                self.assertTrue(found and found[0].startswith(self.MISSING), found)
        self.assertEqual(self.problems(f"a=b\r{IP}=true\r"), [])

    def test_no_gradle_properties_is_flagged(self):
        found = self.problems(None)
        self.assertEqual(len(found), 1, found)
        self.assertIn("gradle.properties missing", found[0])

    def test_a_command_line_override_is_flagged(self):
        flag = f"-D{IP}=false"
        for rel, text in (("scripts/verify.sh", f"gradle() {{ ./gradlew -q {flag} \"$@\"; }}\n"),
                          ("scripts/screenshots.sh", f"./gradlew -P{IP}=false verify\n"),
                          ("gradlew", f'DEFAULT_JVM_OPTS="{flag}"\n'),
                          (".github/workflows/ci.yml", f"env:\n  GRADLE_OPTS: -Dorg.gradle.daemon=false {flag}\n"),
                          (".github/workflows/codeql.yaml", "run: ./gradlew -Dorg.gradle.unsafe.isolated-projects=false x\n"),
                          (".githooks/pre-push", "./gradlew --project-prop org.gradle.unsafe.isolatedProjects=false x\n"),
                          ("tools/run.sh", "export GRADLE_OPTS=-Dorg.gradle.unsafe.ISOLATED_PROJECTS=false\n")):
            with self.subTest(rel=rel):
                self.assert_flagged(f"{rel}:{text.count(chr(10))}: names isolated projects", extra={rel: text})

    def test_a_gradle_argument_in_python_nix_or_any_github_yaml_is_flagged(self):
        flag = f"-D{IP}=false"
        for rel, text in (("scripts/run_gradle.py", f'subprocess.run(["./gradlew", "{flag}", "build"])\n'),
                          ("scripts/screenshots.py", f"cmd = './gradlew -P{IP}=false x'\n"),
                          ("scripts/args.py", f'ARGS = ["--project-prop", "{IP}=false"]\n'),
                          ("scripts/split_d.py", f'subprocess.run(["./gradlew", "-D", "{IP}=false", "build"])\n'),
                          ("scripts/split_p.py", f'ARGS = ["-P", "{IP}=false"]\n'),
                          ("shell.nix", f'shellHook = "export GRADLE_OPTS={flag}";\n'),
                          ("flake.nix", "  GRADLE_OPTS = \"-Dorg.gradle.unsafe.isolatedProjects=false\";\n"),
                          (".github/actions/setup.yml", f"run: ./gradlew {flag}\n"),
                          (".github/dependabot.yaml", f"env:\n  GRADLE_OPTS: {flag}\n")):
            with self.subTest(rel=rel):
                self.assert_flagged(f"{rel}:{text.count(chr(10))}: names isolated projects", extra={rel: text})

    def test_python_and_nix_that_only_mention_the_mode_pass(self):
        extra = {"scripts/notes.py": f'KEY = "{IP}"\nDOC = "isolated projects"\n# subprocess.run(["-D{IP}=false"])\n',
                 "scripts/test_check_build_guards.py": f'FLAG = "-D{IP}=false"\n',
                 "scripts/check_build_guards.py": f'FLAG = "-D{IP}=false"\n',
                 "shell.nix": f"# -D{IP}=false is not set here\n", "flake.nix": "{ description = \"isolated projects\"; }\n",
                 ".github/ISSUE_TEMPLATE/idea.yml": "name: isolated projects idea\n"}
        self.assertEqual(self.problems(extra=extra), [])

    def test_comments_and_unrelated_files_pass(self):
        extra = {"scripts/verify.sh": f"# Gradle reads {IP} from gradle.properties (M1-98)\nstep build gradle build\n",
                 ".github/workflows/ci.yml": f"    # {IP} comes from gradle.properties\n    run: ./gradlew build\n",
                 "docs/notes.md": f"{IP}=false\n", "scripts/notes.py": f"KEY = '{IP}'\n",
                 "build/tmp/x.sh": f"./gradlew -D{IP}=false\n"}
        self.assertEqual(self.problems(extra=extra), [])

    def test_no_settings_file_skips_it(self):
        self.assertEqual(self.problems(None, settings=None), [])

    def test_the_real_repository_keeps_it_on(self):
        self.assertEqual(cbg.isolated_projects_problems(ROOT), [])

    def test_main_reports_it(self):
        d = tree({"settings.gradle.kts": SETTINGS, "build.gradle.kts": ROOT_BUILD,
                  "app/build.gradle.kts": APP + "dependencies {\n    implementation(libs.a)\n}\n" + JvmLint.CHECKS,
                  "core/domain/build.gradle.kts": DOMAIN, "gradle.properties": f"{IP}=false\n",
                  cbg.CONVENTIONS: JvmLint.CONVENTIONS,
                  "app/src/main/AndroidManifest.xml": manifest('android:allowBackup="false"')})
        self.assertEqual(cbg.main(["x", d]), 1)
        with open(os.path.join(d, "gradle.properties"), "w", encoding="utf-8") as f:
            f.write(PROPS)
        self.assertEqual(cbg.main(["x", d]), 0)


class DetektTypeResolution(unittest.TestCase):
    """M1-200: since detekt 2 many rules (LongParameterList, UnusedPrivate*, ...) run only with type resolution, so every
    module's tallyChecks (which the root detekt runs) depends on that module's type-resolved detekt tasks (an Android
    module's androidTest one too)."""

    CHECKS = """    tasks.register("tallyChecks") {
        dependsOn(warnings, release, "checkTestSettings", apiLevel, "detektMain", "detektTest", "detektDebugAndroidTest")
    }
"""
    PATH = "build-logic/src/main/kotlin/ModuleChecks.kt"

    def problems(self, text=CHECKS):
        files = {} if text is None else {self.PATH: text}
        return cbg.detekt_type_resolution_problems(tree(files))

    def test_both_type_resolved_tasks_pass(self):
        self.assertEqual(self.problems(), [])

    def test_a_missing_task_is_flagged(self):
        for name in ("detektMain", "detektTest", "detektDebugAndroidTest"):
            with self.subTest(name=name):
                self.assertEqual(self.problems(self.CHECKS.replace(f'"{name}"', '"other"')),
                                 [f'{self.PATH}: tallyChecks does not depend on "{name}" (rules that need type resolution would not run)'])

    def test_a_commented_out_or_unquoted_name_is_flagged(self):
        for text in ('// "detektMain", "detektTest"\n', "detektMain detektTest\n", ""):
            with self.subTest(text=text):
                self.assertEqual(len(self.problems(text)), 3)

    def test_no_file_skips_it(self):
        self.assertEqual(self.problems(None), [])

    def test_the_real_repository_keeps_it(self):
        self.assertEqual(cbg.detekt_type_resolution_problems(ROOT), [])


class KoverFilters(unittest.TestCase):
    """Issue 386: the root build.gradle.kts copy of the Kover filters decides the aggregate 80% rule, and only :app's copy is judged by
    KoverExclusionsTest, so the guard ties the two together."""

    FILTERS = (
        "kover {\n    reports {\n        filters {\n            excludes {\n"
        '                annotatedBy("androidx.compose.runtime.Composable")\n'
        '                classes("dk.bjarkebjarke.tally.R$*", "*ComposableSingletons*")\n'
        '                annotatedBy("dagger.internal.DaggerGenerated")\n'
        "            }\n        }\n        verify { rule(\"x\") { minBound(80) } }\n    }\n}\n"
    )

    def problems(self, root=FILTERS, app=FILTERS):
        files = {"build.gradle.kts": root, "app/build.gradle.kts": app}
        return cbg.kover_problems(tree({k: v for k, v in files.items() if v is not None}))

    def test_the_same_filters_pass_whatever_the_comments_and_layout(self):
        spaced = self.FILTERS.replace("            excludes {", "            // Same as app.\n            excludes   {  /* x */").replace(
            '"dagger.internal.DaggerGenerated")', '\n    "dagger.internal.DaggerGenerated" // justified: generated by Dagger\n)')
        self.assertEqual(self.problems(spaced, self.FILTERS), [])
        self.assertEqual(self.problems(self.FILTERS, spaced), [])

    def test_a_root_filter_that_differs_is_flagged(self):
        for old, new in (
            ('annotatedBy("dagger.internal.DaggerGenerated")', 'annotatedBy("javax.inject.Singleton")'),
            ('annotatedBy("dagger.internal.DaggerGenerated")', 'annotatedBy("dagger.hilt.*")'),
            ('annotatedBy("dagger.internal.DaggerGenerated")', ""),
            ('"*ComposableSingletons*"', '"*ComposableSingletons"'),
            ('annotatedBy("dagger.internal.DaggerGenerated")', 'annotatedBy("dagger.internal.DaggerGenerated")\n                classes("x.*")'),
            ("excludes {", "includes {"),
        ):
            with self.subTest(new=new):
                for root, app in ((self.FILTERS.replace(old, new), self.FILTERS), (self.FILTERS, self.FILTERS.replace(old, new))):
                    found = self.problems(root, app)
                    self.assertEqual(len(found), 1, found)
                    self.assertIn("kover filters of build.gradle.kts and app/build.gradle.kts differ", found[0])

    def test_a_filter_commented_out_in_one_file_makes_them_differ(self):
        commented = self.FILTERS.replace('annotatedBy("dagger.internal.DaggerGenerated")', '// annotatedBy("dagger.internal.DaggerGenerated")')
        self.assertEqual(len(self.problems(commented, self.FILTERS)), 1)
        self.assertEqual(len(self.problems(self.FILTERS, commented)), 1)

    def test_another_reach_of_the_filters_is_flagged(self):
        # R1-02 of PR 998: only the undotted `filters { }` inside `kover { }` is compared, so any other reach fails.
        broad = 'annotatedBy("javax.inject.Singleton")'
        for extra in (
            "kover {\n    reports.filters { excludes { " + broad + " } }\n}\n",
            "kover.reports.filters.excludes." + broad + "\n",
            "kover.reports.total.filters { excludes { " + broad + " } }\n",
            "configure<kotlinx.kover.gradle.plugin.dsl.KoverProjectExtension> { reports { filters { excludes { " + broad + " } } } }\n",
            "val f = kover.reports.total.filters\nf.excludes." + broad + "\n",
            # R3-01 of PR 998: Kover's filtersAppend adds to the same filters.
            "kover {\n    reports {\n        total { filtersAppend { excludes { " + broad + " } } }\n    }\n}\n",
            "kover.reports.total.filtersAppend { excludes { " + broad + " } }\n",
            "kover {\n    reports {\n        variant(\"release\") { filtersAppend { excludes { " + broad + " } } }\n    }\n}\n",
            "kover.reports.total.`filtersAppend` { excludes { " + broad + " } }\n",
        ):
            with self.subTest(extra=extra):
                for root, app in ((self.FILTERS + extra, self.FILTERS), (self.FILTERS, self.FILTERS + extra)):
                    found = self.problems(root, app)
                    self.assertEqual(len(found), 1, found)
                    self.assertIn("another way", found[0])

    def test_the_apps_one_read_of_the_filters_passes_but_not_in_the_root(self):
        read = (
            "val koverFilterSets =\n    objects.mapProperty<String, Set<String>>().apply {\n"
            "        val filters = kover.reports.total.filters\n        put(\"x\", filters.excludes.classes)\n    }\n"
        )
        self.assertEqual(self.problems(self.FILTERS, self.FILTERS + read), [])
        found = self.problems(self.FILTERS + read, self.FILTERS)
        self.assertGreaterEqual(len(found), 1, found)
        self.assertTrue(all("another way" in line for line in found), found)

    def test_the_apps_exemption_ends_with_its_statement(self):
        # R2-01 of PR 998: a one-line `val koverFilterSets = ...` must not exempt the next block that has braces.
        one_line = (
            "val koverFilterSets = kover.reports.total.filters.excludes.classes\n"
            "androidComponents.onVariants(androidComponents.selector().all()) {\n"
            '    kover.reports.total.filters.excludes.annotatedBy("javax.inject.Singleton")\n}\n'
        )
        found = self.problems(self.FILTERS, self.FILTERS + one_line)
        widened = str(self.FILTERS.count("\n") + 3)  # the line inside the androidComponents block
        self.assertEqual([line.split(":")[1] for line in found if line.startswith("app/")], [widened], found)

    def test_a_closing_bracket_does_not_extend_the_apps_exemption(self):
        # R4-01 of PR 998 (escalation ruling 7806195926): code that follows the statement is not part of it, also after a closing bracket.
        broad = 'kover.reports.total.filtersAppend { excludes { annotatedBy("javax.inject.Singleton") } }'
        real = (
            "val koverFilterSets =\n    objects.mapProperty<String, Set<String>>().apply {\n"
            '        val filters = kover.reports.total.filters\n        put("x", filters.excludes.classes)\n    }\n'
        )
        for app in (
            "run {\n    val koverFilterSets = kover.reports.total.filters.excludes.classes\n}.also { " + broad + " }\n",
            real + broad + "\n",
        ):
            with self.subTest(app=app):
                found = self.problems(self.FILTERS, self.FILTERS + app)
                self.assertEqual(len(found), 1, found)
                self.assertIn("another way", found[0])

    def test_a_missing_filters_block_is_flagged(self):
        no_filters = "kover {\n    reports {\n        verify { rule(\"x\") { minBound(80) } }\n    }\n}\n"
        for root, app in ((self.FILTERS, no_filters), (no_filters, self.FILTERS), (self.FILTERS, "val x = 1\n"), ("val x = 1\n", self.FILTERS),
                           (self.FILTERS, None), (None, self.FILTERS)):
            with self.subTest(root=root, app=app):
                found = self.problems(root, app)
                self.assertEqual(len(found), 1, found)
                self.assertIn("kover filters", found[0])

    def test_no_kover_in_either_file_skips_it(self):
        self.assertEqual(self.problems("val x = 1\n", "val y = 2\n"), [])
        self.assertEqual(self.problems(None, None), [])

    def test_the_real_repository_ties_the_root_to_the_app(self):
        self.assertEqual(cbg.kover_problems(ROOT), [])
        for path in ("build.gradle.kts", "app/build.gradle.kts"):
            with self.subTest(path=path):
                bodies = cbg.kover_filter_bodies(cbg.read(ROOT, path))
                self.assertEqual(len(bodies), 1)
                self.assertIn("dagger.internal.DaggerGenerated", bodies[0])


# trace: M2-113
class TestInputs(unittest.TestCase):
    """M2-113 (issue 1202): a test that reads another module's sources through a relative File needs that directory declared as a
    test task input, or an app-only change leaves :core:domain:test UP-TO-DATE or cached and CI stays green on a real failure."""

    READER = 'class T { fun f() = Rules.violations(File("../../app/src/main")) }\n'
    DECLARED = (
        "tasks.test {\n    inputs.dir(isolated.rootProject.projectDirectory.dir(\"app/src/main\"))\n"
        "        .withPropertyName(\"appSources\").withPathSensitivity(PathSensitivity.RELATIVE)\n}\n"
    )

    def problems(self, build, reader=READER, extra=None):
        files = {"core/domain/build.gradle.kts": build, "core/domain/src/test/kotlin/T.kt": reader}
        files.update(extra or {})
        return cbg.test_input_problems(tree(files))

    def test_a_declared_input_passes(self):
        self.assertEqual(self.problems("plugins { }\n" + self.DECLARED), [])

    def test_no_declaration_is_flagged(self):
        found = self.problems("plugins { }\ntasks.test { dependsOn(\":core:testing:test\") }\n")
        self.assertEqual(len(found), 1, found)
        self.assertIn("core/domain/build.gradle.kts", found[0])
        self.assertIn("app/src/main", found[0])

    def test_a_declaration_in_a_comment_or_string_does_not_count(self):
        for text in ("// inputs.dir(\"app/src/main\")\n", '/* inputs.dir("app/src/main") */\n', 'val s = "inputs.dir app/src/main"\n'):
            with self.subTest(text=text):
                self.assertEqual(len(self.problems(text)), 1)

    def test_a_different_directory_does_not_count(self):
        self.assertEqual(len(self.problems(self.DECLARED.replace("app/src/main", "app/src/debug"))), 1)

    def test_every_relative_directory_needs_its_own_declaration(self):
        reader = self.READER + 'class U { val d = File("../../app/src/debug") }\n'
        found = self.problems("plugins { }\n" + self.DECLARED, reader)
        self.assertEqual(len(found), 1, found)
        self.assertIn("app/src/debug", found[0])

    def test_a_fixture_directory_outside_the_module_needs_a_declaration(self):
        reader = 'class T { val f = File("../../firebase/test/compat") }\n'
        self.assertEqual(len(self.problems("plugins { }\n", reader)), 1)
        declared = self.DECLARED.replace("app/src/main", "firebase/test/compat")
        self.assertEqual(self.problems("plugins { }\n" + declared, reader), [])

    def test_a_glob_under_a_declared_directory_counts(self):
        glob = self.DECLARED.replace('dir(\"app/src/main\")', 'dir(\"app\")')
        self.assertEqual(self.problems("plugins { }\n" + glob), [])

    def test_another_source_set_of_the_own_module_needs_a_declaration(self):
        reader = 'class T { val l = File("src/androidTest/kotlin/dk/X.kt") }\n'
        found = self.problems("plugins { }\n", reader)
        self.assertEqual(len(found), 1, found)
        self.assertIn("core/domain/src/androidTest", found[0])
        declared = self.DECLARED.replace("app/src/main", "src/androidTest")
        self.assertEqual(self.problems("plugins { }\n" + declared, reader), [])

    def test_the_own_main_and_test_source_sets_need_nothing(self):
        reader = 'class T { val a = File("src/main/kotlin"); val b = File("src/test/screenshots") }\n'
        self.assertEqual(self.problems("plugins { }\n", reader), [])

    def test_a_read_of_the_whole_repository_needs_every_other_modules_sources(self):
        reader = 'class T { val r = DataSourceRules.uiSourceDirs(File("../..")) }\n'
        extra = {f"{m}/src/main/kotlin/A.kt": "class A\n" for m in ("app", "core/data", "processdeath")}
        found = self.problems("plugins { }\n", reader, extra)
        self.assertEqual(len(found), 3, found)
        some = self.DECLARED.replace("app/src/main", "app/src")
        self.assertEqual(len(self.problems("plugins { }\n" + some, reader, extra)), 2)
        every = "tasks.test {\n    inputs.files(fileTree(d) { include(\"app/src/**\", \"core/data/src/**\", \"processdeath/src/**\") })\n}\n"
        self.assertEqual(self.problems("plugins { }\n" + every, reader, extra), [])

    def test_a_missing_build_file_is_flagged(self):
        found = cbg.test_input_problems(tree({"core/domain/src/test/kotlin/T.kt": self.READER}))
        self.assertEqual(len(found), 1, found)

    def test_a_module_that_reads_only_its_own_files_needs_nothing(self):
        self.assertEqual(self.problems("plugins { }\n", 'class T { val f = File("src/test/resources/x") }\n'), [])

    @staticmethod
    def block(call, head="tasks.test"):
        return f"{head} {{\n    {call}\n}}\n"

    def test_an_include_filter_declares_the_base_joined_with_each_pattern_and_not_the_bare_base(self):
        build = self.block('inputs.files(fileTree(r.dir("firebase")) { include("test/compat/**", "a.json") })')
        for path in ("firebase/test/compat", "firebase/test/compat/x.json", "firebase/a.json"):
            with self.subTest(path=path):
                self.assertEqual(self.problems(build, f'val f = File("../../{path}")\n'), [])
        for path in ("firebase/firestore.rules", "firebase", "firebase/test/rules"):
            with self.subTest(path=path):
                self.assertEqual(len(self.problems(build, f'val f = File("../../{path}")\n')), 1)

    def test_a_filtered_tree_with_an_exclude_or_a_narrow_pattern_declares_nothing(self):
        for call in (
            'inputs.files(fileTree(r) { exclude("app/src/debug/**") })',
            'inputs.files(fileTree(r.dir("app")) { include("src/**"); exclude("src/main/**") })',
            'inputs.files(fileTree(r.dir("app/src/main")) { include("**/*.kt") })',
            'inputs.files(fileTree(r.dir("app/src/main")) { include("*") })',
        ):
            with self.subTest(call=call):
                self.assertEqual(len(self.problems(self.block(call))), 1)

    def test_inputs_file_declares_a_file_and_the_advice_names_it_for_a_file(self):
        reader = 'val f = File("../../firebase/firestore.rules")\n'
        rules = {"firebase/firestore.rules": "x\n"}
        found = self.problems("plugins { }\n", reader, rules)
        self.assertEqual(len(found), 1, found)
        self.assertIn('inputs.file(isolated.rootProject.projectDirectory.file("firebase/firestore.rules"))', found[0])
        declared = self.block('inputs.file(r.file("firebase/firestore.rules"))')
        self.assertEqual(self.problems(declared, reader, rules), [])
        self.assertIn("inputs.dir(", self.problems("plugins { }\n")[0])

    def test_only_a_test_task_configuration_block_counts(self):
        call = 'inputs.dir("app/src/main")'
        for head in (
            "tasks.test",
            "tasks.withType<Test>().configureEach",
            "tasks.withType<Test>().configureEach",
            'tasks.named<Test>("testDebugUnitTest")',
        ):
            with self.subTest(head=head):
                self.assertEqual(self.problems(self.block(call, head)), [])
        for head in ('tasks.register("x")', "tasks.configureEach", "tasks.withType<JavaCompile>().configureEach", "tasks.testClasses"):
            with self.subTest(head=head):
                self.assertEqual(len(self.problems(self.block(call, head))), 1)
        self.assertEqual(len(self.problems(call + "\n")), 1)
        self.assertEqual(len(self.problems("tasks.test { }\n" + self.block(call, 'tasks.register("x")'))), 1)

    def test_the_real_repository_declares_the_input_and_the_guard_saw_the_reader(self):
        self.assertEqual(cbg.test_input_problems(ROOT), [])
        self.assertGreater(len(cbg.test_input_reads(ROOT)), 0)


class DelegatedProperties(unittest.TestCase):
    """M2-382.2: Gradle 10 removes the Kotlin DSL property delegates."""

    def problems(self, text, name="app/build.gradle.kts"):
        return cbg.delegate_problems(tree({name: text}))

    def test_each_delegate_form_is_flagged(self):
        for text in (
            "val a by tasks.registering(Sync::class) { }\n",
            "val a by tasks.registering\n",
            "val a by configurations.creating { isCanBeConsumed = false }\n",
            "val a by creating\n",
            "val a: Configuration by configurations.getting\n",
            "val a by tasks.existing(Copy::class)\n",
            "val a by sourceSets .\n    creating\n",
            "val a by\n    tasks.registering\n",
            "val a by `tasks`.`registering`\n",
            "val a: String by project\n",
            "val a: String? by project.properties\n",
            "val a: String by settings\n",
            'val a by extra("x")\n',
            "val a: String by rootDir.extra\n",
            "val a: Ext by extensions\n",
            "val main: SourceSet by sourceSets\n",
            "val a: Task by tasks\n",
            "val a: Configuration by configurations\n",
            "val a by tasks.withType<Test>().existing\n",
            "val a by the<SourceSetContainer>().getting\n",
            "val a: String by rootProject\n",
            "val a: String by gradle.rootProject\n",
            "val a: BuildType by buildTypes\n",
            "val a: SigningConfig by signingConfigs\n",
            "val a: ProductFlavor by android.productFlavors\n",
            'if (x) {\n    val a by tasks.registering(Check::class) { }\n}\n',
        ):
            with self.subTest(text=text):
                found = self.problems(text)
                self.assertEqual(len(found), 1, found)
                self.assertIn("Gradle 10", found[0])

    def test_the_line_of_the_by_is_named(self):
        self.assertTrue(self.problems("// one\nval a by tasks.registering\n")[0].startswith("app/build.gradle.kts:2:"))

    def test_build_logic_sources_and_settings_are_read(self):
        for name in ("build-logic/src/main/kotlin/X.kt", "settings.gradle.kts", "a.gradle.kts"):
            with self.subTest(name=name):
                self.assertEqual(len(self.problems("val a by tasks.registering\n", name)), 1)

    def test_other_code_passes(self):
        for text in (
            'val a = tasks.register<Sync>("a") { }\n',
            'val a = configurations.create("a")\n',
            "val a by lazy { 1 }\n",
            "val a = list.sortedBy { existing }\n",
            "val a by projectsProvider\n",
            "class A(b: List<Int>) : List<Int> by b\n",
            "// val a by tasks.registering\n",
            "/* val a by project */\n",
            'val a = "made by project"\n',
        ):
            with self.subTest(text=text):
                self.assertEqual(self.problems(text), [])

    def test_app_sources_are_not_read(self):
        self.assertEqual(self.problems("val a by extra\n", "app/src/main/kotlin/A.kt"), [])

    def test_the_command_fails_on_a_delegate(self):
        d = tree({"build.gradle.kts": "val a by tasks.registering\n"})
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "check_build_guards.py"), d], capture_output=True, text=True)
        self.assertEqual(r.returncode, 1)
        self.assertIn("build.gradle.kts:1: ", r.stdout)
        self.assertIn("Gradle 10", r.stdout)

    def test_the_real_repository_has_none(self):
        self.assertEqual(cbg.delegate_problems(ROOT), [])


class ToolingParallel(unittest.TestCase):
    """M2-382.2: Gradle 10 rejects org.gradle.parallel without an explicit org.gradle.tooling.parallel during model building."""

    def problems(self, text):
        return cbg.tooling_parallel_problems(tree({"gradle.properties": text}))

    def test_parallel_without_the_tooling_setting_is_flagged(self):
        for text in ("org.gradle.parallel=true\n", "org.gradle.parallel=true\n# org.gradle.tooling.parallel=true\n",
                     "org.gradle.parallel: true\norg.gradle.tooling.parallel=yes\n"):
            with self.subTest(text=text):
                found = self.problems(text)
                self.assertEqual(len(found), 1, found)
                self.assertIn("org.gradle.tooling.parallel", found[0])

    def test_an_explicit_setting_or_no_parallel_passes(self):
        for text in ("org.gradle.parallel=true\norg.gradle.tooling.parallel=true\n",
                     "org.gradle.parallel=true\norg.gradle.tooling.parallel=false\n", "org.gradle.parallel=false\n", ""):
            with self.subTest(text=text):
                self.assertEqual(self.problems(text), [])

    def test_the_command_reports_it(self):
        d = tree({"gradle.properties": "org.gradle.parallel=true\n"})
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "check_build_guards.py"), d], capture_output=True, text=True)
        self.assertIn("org.gradle.tooling.parallel", r.stdout)

    def test_the_real_repository_sets_it(self):
        self.assertEqual(cbg.tooling_parallel_problems(ROOT), [])


class JvmLint(unittest.TestCase):
    """M2-382.3: lint analyzes the JVM modules too (com.android.lint through :app's checkDependencies)."""

    MODULE = "plugins {\n    alias(libs.plugins.tally.jvm.library)\n}\n"
    CHECKS = "android {\n    lint {\n        checkDependencies = true\n    }\n}\n"
    APP = "plugins {\n    alias(libs.plugins.tally.android.application)\n}\n" + CHECKS
    APPLY = '        pluginManager.apply("com.android.lint")\n'
    STRICT = "        extensions.configure<Lint> {\n            warningsAsErrors = true\n            abortOnError = true\n        }\n"
    CONVENTIONS = f"internal fun Project.configureJvmModule(jdkRelease: Boolean) {{\n    if (jdkRelease) {{\n{APPLY}{STRICT}    }}\n}}\n"

    def problems(self, body=APPLY + STRICT, app=APP, module=MODULE, after=""):
        files = {
            "settings.gradle.kts": 'include(":app", ":core:domain")\n',
            "app/build.gradle.kts": app,
            "core/domain/build.gradle.kts": module,
        }
        if body is not None:
            files["build-logic/src/main/kotlin/Conventions.kt"] = (
                f"internal fun Project.configureJvmModule(jdkRelease: Boolean) {{\n{body}}}\n{after}"
            )
        return cbg.jvm_lint_problems(tree(files))

    def test_the_plugin_with_warnings_as_errors_passes(self):
        self.assertEqual(self.problems(), [])

    def test_no_lint_plugin_is_flagged(self):
        self.assertEqual(len(self.problems(body=self.STRICT)), 1)

    def test_a_commented_out_plugin_is_flagged(self):
        self.assertEqual(len(self.problems(body="    // " + self.APPLY.lstrip() + self.STRICT)), 1)

    def test_the_plugin_in_another_function_does_not_count(self):
        other = "internal fun Project.other() {\n" + self.APPLY + "}\n"
        self.assertEqual(len(self.problems(body=self.STRICT, after=other)), 1)

    def test_lenient_settings_are_flagged(self):
        for setting in ("warningsAsErrors", "abortOnError"):
            for strict in (self.STRICT.replace(f"{setting} = true", f"{setting} = false"), self.STRICT.replace(f"            {setting} = true\n", "")):
                with self.subTest(strict=strict):
                    self.assertEqual(len(self.problems(body=self.APPLY + strict)), 1)

    def test_an_app_that_does_not_check_dependencies_is_flagged(self):
        for app in (self.APP.replace("checkDependencies = true", "checkDependencies = false"), self.APP.replace("checkDependencies = true", "")):
            with self.subTest(app=app):
                self.assertEqual(len(self.problems(app=app)), 1)

    def test_a_missing_conventions_file_is_flagged(self):
        self.assertEqual(len(self.problems(body=None)), 1)

    def test_no_jvm_library_module_skips_it(self):
        for plugin in ("tally.android.library", "tally.jvm.testsupport"):  # test support never ships, so :app's lint skips it
            with self.subTest(plugin=plugin):
                self.assertEqual(self.problems(body=None, module=self.MODULE.replace("tally.jvm.library", plugin)), [])

    def test_the_real_repository_analyzes_its_jvm_modules(self):
        self.assertTrue(any(cbg.JVM_CONVENTION.search(cbg.read(ROOT, p)) for p in cbg.gradle_files(ROOT)), "not vacuous")
        self.assertEqual(cbg.jvm_lint_problems(ROOT), [])

    def test_main_reports_it(self):
        d = tree({"settings.gradle.kts": 'include(":core:domain")\n', "core/domain/build.gradle.kts": self.MODULE})
        run = subprocess.run(
            [sys.executable, "-I", os.path.join(HERE, "check_build_guards.py"), d], capture_output=True, text=True, check=False
        )
        self.assertEqual(run.returncode, 1)
        self.assertIn("com.android.lint", run.stdout)


class Wiring(unittest.TestCase):
    def read(self, *parts):
        with open(os.path.join(ROOT, *parts), encoding="utf-8") as f:
            return f.read()

    def test_verify_sh_runs_the_tests_and_the_check(self):
        text = self.read("scripts", "verify.sh")
        self.assertRegex(text, r"(?m)^step build-guards-tests python3 -I scripts/test_check_build_guards\.py$")
        self.assertRegex(text, r"(?m)^step build-guards python3 -I scripts/check_build_guards\.py$")

    def test_ci_runs_the_tests_and_the_check_in_the_tasks_job(self):
        text = ci_jobs.expand(self.read(".github", "workflows", "ci.yml"))
        m = re.search(r"(?m)^  tasks:\n(.*?)(?=^  [A-Za-z][\w-]*:\n|\Z)", text, re.S)
        self.assertIsNotNone(m)
        for cmd in ("python3 -I scripts/test_check_build_guards.py", "python3 -I scripts/check_build_guards.py"):
            self.assertRegex(m.group(1), rf"(?m)^        run: {re.escape(cmd)}$")


if __name__ == "__main__":
    unittest.main()
