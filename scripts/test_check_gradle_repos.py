"""Tests for scripts/check_gradle_repos.py. Run: python3 -I scripts/test_check_gradle_repos.py"""

import contextlib
import io
import random
import re
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_gradle_repos as c  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
GOOD_REPOS = f"""
        google {{
            content {{ includeGroupAndSubgroups("androidx") }}
        }}
        maven("{c.MIRROR}")
        mavenCentral()
"""
CHECK_CMD = "python3 -I scripts/check_gradle_repos.py"
TEST_CMD = "python3 -I scripts/test_check_gradle_repos.py"
GOOD_PROPS = f"{c.TENTATIVES}=6\n{c.BACKOFF}=1000\n"


def settings(plugin_repos=GOOD_REPOS, dep_repos=GOOD_REPOS):
    return f"pluginManagement {{\n    repositories {{{plugin_repos}    }}\n}}\ndependencyResolutionManagement {{\n    repositories {{{dep_repos}    }}\n}}\n"


class Settings(unittest.TestCase):
    def test_good_settings_pass(self):
        self.assertEqual(c.check_settings(settings()), [])

    def test_mirror_missing(self):
        bad = GOOD_REPOS.replace(f'maven("{c.MIRROR}")', "")
        self.assertIn("pluginManagement: Maven Central mirror", c.check_settings(settings(plugin_repos=bad))[0])

    def test_mirror_after_central(self):
        bad = 'google() { content { includeGroup("x") } }\nmavenCentral()\nmaven("' + c.MIRROR + '")\n'
        self.assertEqual(
            c.check_settings(settings(dep_repos=bad)),
            ["dependencyResolutionManagement: Maven Central mirror must come before mavenCentral()"],
        )

    def test_central_fallback_missing(self):
        bad = GOOD_REPOS.replace("mavenCentral()", "")
        self.assertIn("mavenCentral() fallback missing", c.check_settings(settings(dep_repos=bad))[0])

    def test_unfiltered_google(self):
        bad = f'google()\nmaven("{c.MIRROR}")\nmavenCentral()\n'
        self.assertEqual(c.check_settings(settings(plugin_repos=bad)), ["pluginManagement: google() needs a content filter"])

    def test_google_with_parentheses_and_filter_passes(self):
        ok = GOOD_REPOS.replace("google {", "google() {")
        self.assertEqual(c.check_settings(settings(plugin_repos=ok)), [])

    def test_line_commented_mirror_does_not_count(self):
        bad = 'google { content { includeGroup("androidx") } }\n// maven("' + c.MIRROR + '")\nmavenCentral()\n'
        self.assertIn("Maven Central mirror " + c.MIRROR + " missing", c.check_settings(settings(dep_repos=bad))[0])

    def test_block_commented_central_does_not_count(self):
        bad = 'google { content { includeGroup("androidx") } }\nmaven("' + c.MIRROR + '")\n/* mavenCentral() */\n'
        self.assertIn("mavenCentral() fallback missing", c.check_settings(settings(dep_repos=bad))[0])

    def test_commented_out_mirror_on_one_line(self):
        bad = 'google{content{includeGroup("androidx")}} // maven("' + c.MIRROR + '") mavenCentral()\n'
        self.assertNotEqual(c.check_settings(settings(dep_repos=bad)), [])

    def test_no_google_is_fine_despite_googleapis_url(self):
        ok = f'maven("{c.MIRROR}")\nmavenCentral()\n'
        self.assertEqual(c.check_settings(settings(plugin_repos=ok, dep_repos=ok)), [])

    def test_second_unfiltered_google(self):
        bad = GOOD_REPOS + "        google()\n"
        self.assertEqual(c.check_settings(settings(dep_repos=bad)), ["dependencyResolutionManagement: google() needs a content filter"])

    def test_empty_content_filter(self):
        bad = GOOD_REPOS.replace('includeGroupAndSubgroups("androidx")', "")
        self.assertEqual(c.check_settings(settings(plugin_repos=bad)), ["pluginManagement: google() needs a content filter"])

    def test_google_block_without_content(self):
        bad = f'google {{ }}\nmaven("{c.MIRROR}")\nmavenCentral()\n'
        self.assertEqual(c.check_settings(settings(plugin_repos=bad)), ["pluginManagement: google() needs a content filter"])

    def test_second_outer_block_with_unfiltered_google(self):
        bad = settings() + "dependencyResolutionManagement {\n    repositories {\n        google()\n    }\n}\n"
        self.assertEqual(c.check_settings(bad), ["dependencyResolutionManagement: google() needs a content filter"])

    def test_second_repositories_block_with_unfiltered_google(self):
        bad = settings(dep_repos=GOOD_REPOS + "    }\n    repositories {\n        google()\n")
        self.assertEqual(c.check_settings(bad), ["dependencyResolutionManagement: google() needs a content filter"])

    def test_qualified_unfiltered_google(self):
        bad = GOOD_REPOS + "        this.google()\n"
        self.assertEqual(c.check_settings(settings(plugin_repos=bad)), ["pluginManagement: google() needs a content filter"])

    def test_central_before_mirror_across_repositories_blocks(self):
        first = 'google { content { includeGroup("androidx") } }\nmavenCentral()\n'
        bad = settings(dep_repos=first + f'    }}\n    repositories {{\n        maven("{c.MIRROR}")\n')
        self.assertEqual(
            c.check_settings(bad),
            ["dependencyResolutionManagement: Maven Central mirror must come before mavenCentral()"],
        )

    def test_missing_block(self):
        self.assertIn("pluginManagement: no repositories block", c.check_settings('rootProject.name = "x"\n'))


GOOGLE = 'google { content { includeGroup("androidx") } }\n'
MIRROR_CALL = f'maven("{c.MIRROR}")\n'
MISSING = [f"dependencyResolutionManagement: Maven Central mirror {c.MIRROR} missing"]
BEFORE = ["dependencyResolutionManagement: Maven Central mirror must come before mavenCentral()"]
UNFILTERED = ["dependencyResolutionManagement: google() needs a content filter"]
NO_CENTRAL = ["dependencyResolutionManagement: mavenCentral() fallback missing"]


class Hardening(unittest.TestCase):
    """Follow-up for issue 54: nested comments and valid forms that were rejected; every bypass must stay an error."""

    def dep(self, repos):
        return c.check_settings(settings(dep_repos=repos))

    # Item 1: Kotlin block comments nest.
    def test_mirror_inside_nested_block_comment_does_not_count(self):
        self.assertEqual(self.dep(GOOGLE + f"/* a /* b */ {MIRROR_CALL} */\nmavenCentral()\n"), MISSING)

    def test_central_inside_nested_block_comment_does_not_count(self):
        self.assertEqual(self.dep(GOOGLE + MIRROR_CALL + "/* a /* b */ mavenCentral() */\n"), NO_CENTRAL)

    def test_nested_comment_then_real_code_passes(self):
        self.assertEqual(self.dep(GOOGLE + "/* a /* b */ c */\n" + MIRROR_CALL + "mavenCentral()\n"), [])

    def test_unterminated_nested_comment_hides_the_rest(self):
        # the swallowed closing braces leave no repositories block, which is an error as well
        got = self.dep(GOOGLE + f"/* a /* b */ {MIRROR_CALL}mavenCentral()\n")
        self.assertEqual(got, ["dependencyResolutionManagement: no repositories block"])

    def test_comment_markers_inside_strings_do_not_open_a_comment(self):
        self.assertEqual(self.dep(GOOGLE + 'val s = "/*"\n' + MIRROR_CALL + "mavenCentral()\n"), [])

    def test_block_comment_does_not_glue_tokens_into_a_call(self):
        self.assertEqual(self.dep(GOOGLE + MIRROR_CALL + "maven/**/Central()\n"), NO_CENTRAL)

    # Item 2a: exclusiveContent { forRepository { google() } filter { include...() } } is a valid filter.
    def exclusive(self, filter_body='includeGroupAndSubgroups("androidx")'):
        return f"exclusiveContent {{ forRepository {{ google() }} filter {{ {filter_body} }} }}\n" + MIRROR_CALL + "mavenCentral()\n"

    def test_exclusive_content_with_include_filter_passes(self):
        self.assertEqual(self.dep(self.exclusive()), [])
        self.assertEqual(self.dep(self.exclusive('includeGroup("androidx")')), [])

    def test_exclusive_content_without_filter_still_fails(self):
        bad = "exclusiveContent { forRepository { google() } }\n" + MIRROR_CALL + "mavenCentral()\n"
        self.assertEqual(self.dep(bad), UNFILTERED)

    def test_exclusive_content_with_empty_or_exclude_only_filter_still_fails(self):
        self.assertEqual(self.dep(self.exclusive("")), UNFILTERED)
        self.assertEqual(self.dep(self.exclusive('excludeGroup("androidx")')), UNFILTERED)

    def test_exclusive_content_filter_commented_out_still_fails(self):
        bad = 'exclusiveContent { forRepository { google() } filter { /* includeGroup("x") */ } }\n' + MIRROR_CALL + "mavenCentral()\n"
        self.assertEqual(self.dep(bad), UNFILTERED)

    def test_exclusive_content_filter_does_not_cover_google_outside_it(self):
        self.assertEqual(self.dep(self.exclusive() + "google()\n"), UNFILTERED)
        other = 'exclusiveContent { forRepository { maven("https://x.example") } filter { includeGroup("x") } }\ngoogle()\n'
        self.assertEqual(self.dep(other + MIRROR_CALL + "mavenCentral()\n"), UNFILTERED)

    def test_filter_of_one_exclusive_content_does_not_cover_a_second_one(self):
        self.assertEqual(self.dep(self.exclusive() + "exclusiveContent { forRepository { google() } }\n"), UNFILTERED)

    def test_filter_nested_inside_forrepository_does_not_count(self):
        bad = 'exclusiveContent { forRepository { google() ; filter { includeGroup("x") } } }\n' + MIRROR_CALL + "mavenCentral()\n"
        self.assertEqual(self.dep(bad), UNFILTERED)

    def test_forrepository_body_must_be_exactly_google(self):
        # Gradle applies the exclusive filter only to the repository the lambda returns, so any other repository
        # or statement in the body means a google() there may be asked first for every group.
        for body in (
            'google(); maven("https://x.example")',
            'maven { url = uri("https://x.example"); google() }',
            'maven("https://x.example"); google()',
            "google(); google()",
            "val g = google()",
            "this.google()",
            "google",
        ):
            with self.subTest(body=body):
                bad = f'exclusiveContent {{ forRepository {{ {body} }} filter {{ includeGroup("x") }} }}\n'
                self.assertEqual(self.dep(bad + MIRROR_CALL + "mavenCentral()\n"), UNFILTERED)

    def test_forrepository_with_only_google_in_any_layout_passes(self):
        for body in ("google()", " google() ", "\n google()\n", "google();", "google ( )", "/* c */ google() /* c */"):
            with self.subTest(body=body):
                ok = f'exclusiveContent {{ forRepository {{ {body} }} filter {{ includeGroup("x") }} }}\n'
                self.assertEqual(self.dep(ok + MIRROR_CALL + "mavenCentral()\n"), [])

    def test_google_with_its_own_filter_inside_forrepository_passes(self):
        ok = "exclusiveContent { forRepository { " + GOOGLE + "} }\n" + MIRROR_CALL + "mavenCentral()\n"
        self.assertEqual(self.dep(ok), [])

    # Item 2b: mavenCentral { } is the same repository as mavenCentral().
    def test_central_with_empty_block_passes(self):
        for call in ("mavenCentral { }", "mavenCentral {}", "mavenCentral() { }", "mavenCentral()"):
            with self.subTest(call=call):
                self.assertEqual(self.dep(GOOGLE + MIRROR_CALL + call + "\n"), [])

    def test_central_with_block_still_must_come_after_the_mirror(self):
        self.assertEqual(self.dep(GOOGLE + "mavenCentral { }\n" + MIRROR_CALL), BEFORE)

    def test_central_mentioned_without_call_does_not_count(self):
        for text in ("val mavenCentral = 1", "mavenCentral", "mavenCentral.foo"):
            with self.subTest(text=text):
                self.assertEqual(self.dep(GOOGLE + MIRROR_CALL + text + "\n"), NO_CENTRAL)

    # Item 2c: braces inside strings must not move block bounds (already handled by taking bounds from the blanked text).
    def test_closing_brace_in_string_before_the_mirror_passes(self):
        for before in ('maven("a}b")\n', 'val s = "}"\n', 'val s = "\\"}"\n', 'val s = "{"\n'):
            with self.subTest(before=before):
                self.assertEqual(self.dep(GOOGLE + before + MIRROR_CALL + "mavenCentral()\n"), [])

    def test_brace_in_string_does_not_end_the_repositories_block(self):
        bad = settings(dep_repos=GOOGLE + 'val s = "}"\n' + MIRROR_CALL + "mavenCentral()\n    }\n    repositories {\n        google()\n")
        self.assertEqual(c.check_settings(bad), UNFILTERED)

    def test_brace_in_string_does_not_hide_an_unfiltered_google(self):
        self.assertEqual(self.dep(GOOGLE + 'val s = "{"\ngoogle()\n' + MIRROR_CALL + "mavenCentral()\n"), UNFILTERED)

    # Item 2d: a char literal of a double quote is not the start of a string.
    def test_double_quote_char_literal_passes(self):
        self.assertEqual(self.dep(GOOGLE + "val q = '\"'\n" + MIRROR_CALL + "mavenCentral()\n"), [])

    def test_escaped_char_literals_pass(self):
        ok = GOOGLE + "val a = '\\''\nval b = '\\u0022'\nval c = '\\\\'\n" + MIRROR_CALL + "mavenCentral()\n"
        self.assertEqual(self.dep(ok), [])

    def test_double_quote_char_literal_does_not_hide_a_commented_mirror(self):
        bad = GOOGLE + "val q = '\"'\n// " + MIRROR_CALL + "mavenCentral()\n"
        self.assertEqual(self.dep(bad), MISSING)

    def test_double_quote_char_literal_keeps_the_mirror_order_check(self):
        self.assertEqual(self.dep(GOOGLE + "val q = '\"'\nmavenCentral()\n" + MIRROR_CALL), BEFORE)

    def test_double_quote_char_literal_does_not_hide_an_unfiltered_google(self):
        self.assertEqual(self.dep("val q = '\"'\ngoogle()\n" + MIRROR_CALL + "mavenCentral()\n"), UNFILTERED)

    def test_apostrophe_in_comment_or_string_is_not_a_char_literal(self):
        ok = GOOGLE + "// it's\n/* don't */\nval s = \"it's\"\n" + MIRROR_CALL + "mavenCentral()\n"
        self.assertEqual(self.dep(ok), [])


PLUGIN_UNFILTERED = ["pluginManagement: google() needs a content filter"]
OUTSIDE = ["settings.gradle.kts: google() outside pluginManagement and dependencyResolutionManagement needs a content filter"]
TAIL = MIRROR_CALL + "mavenCentral()\n"


def with_extra(extra, plugin_extra=""):
    """Settings whose two good repositories blocks are followed by `extra` statements inside their outer blocks."""
    return (
        f"pluginManagement {{\n    repositories {{{GOOD_REPOS}    }}\n{plugin_extra}}}\n"
        f"dependencyResolutionManagement {{\n    repositories {{{GOOD_REPOS}    }}\n{extra}\n}}\n"
    )


class DottedGoogle(unittest.TestCase):
    """Issue 226: google() written as repositories.google() (or any form outside a braced repositories block) needs the same filter."""

    def test_unfiltered_dotted_forms_are_flagged(self):
        for extra in (
            "repositories.google()",
            "repositories.google",
            "this.repositories.google()",
            "repositories.google { }",
            "repositories.google() { }",
            "repositories.google { content { } }",
            'repositories.google { content { excludeGroup("x") } }',
            "repositories.apply { google() }",
            "with(repositories) { google() }",
            "val g = repositories::google",
            "repositories.exclusiveContent { forRepository { google() } }",
            "repositories.exclusiveContent { forRepository { google() } filter { } }",
        ):
            with self.subTest(extra=extra):
                self.assertEqual(c.check_settings(with_extra(extra)), UNFILTERED)

    def test_unfiltered_dotted_google_in_plugin_management_is_flagged(self):
        self.assertEqual(c.check_settings(with_extra("", plugin_extra="    repositories.google()\n")), PLUGIN_UNFILTERED)

    def test_dotted_google_outside_both_outer_blocks_is_flagged(self):
        for extra in (
            "pluginManagement.repositories.google()",
            "settings.dependencyResolutionManagement.repositories { google() }",
            "buildscript { repositories { google() } }",
            "gradle.settings.pluginManagement.repositories.google()",
        ):
            with self.subTest(extra=extra):
                self.assertEqual(c.check_settings(with_extra("") + extra + "\n"), OUTSIDE)

    def test_dotted_google_without_a_braced_repositories_block_reports_both(self):
        text = f"pluginManagement {{\n    repositories {{{GOOD_REPOS}    }}\n}}\ndependencyResolutionManagement {{ repositories.google() }}\n"
        self.assertEqual(c.check_settings(text), ["dependencyResolutionManagement: no repositories block"] + UNFILTERED)

    def test_every_unfiltered_place_is_reported_once_per_block(self):
        got = c.check_settings(with_extra("repositories.google()\nrepositories.google()", "    repositories.google()\n") + "repositories.google()\n")
        self.assertEqual(got, PLUGIN_UNFILTERED + UNFILTERED + OUTSIDE)

    def test_filtered_dotted_forms_pass(self):
        for extra in (
            'repositories.google { content { includeGroup("androidx") } }',
            'repositories.google() { content { includeGroupAndSubgroups("androidx") } }',
            'repositories.exclusiveContent { forRepository { google() } filter { includeGroup("x") } }',
            'with(repositories) { google { content { includeGroup("x") } } }',
        ):
            with self.subTest(extra=extra):
                self.assertEqual(c.check_settings(with_extra(extra)), [])

    def test_google_in_comments_and_strings_outside_the_block_is_not_a_call(self):
        extra = '// repositories.google()\n/* repositories.google() */\nval s = "repositories.google()"\nval r = """repositories.google()"""'
        self.assertEqual(c.check_settings(with_extra(extra) + "// google()\n"), [])


OUTSIDE_CENTRAL = ["settings.gradle.kts: mavenCentral() outside pluginManagement and dependencyResolutionManagement cannot be ordered after the mirror"]


def with_head(head, plugin_head=""):
    """Settings whose outer blocks start with `head` statements, before their braced repositories blocks."""
    return (
        f"pluginManagement {{\n{plugin_head}    repositories {{{GOOD_REPOS}    }}\n}}\n"
        f"dependencyResolutionManagement {{\n{head}\n    repositories {{{GOOD_REPOS}    }}\n}}\n"
    )


PORTAL = "gradlePluginPortal()\n"
PORTAL_LATE = ["pluginManagement: gradlePluginPortal() must come before mavenCentral()"]
PORTAL_EARLY = ["pluginManagement: Maven Central mirror must come before gradlePluginPortal()"]


# trace: M2-151
class PluginPortalOrder(unittest.TestCase):
    """M2-151 (issue 870): plugin markers such as org.gradle.kotlin.kotlin-dsl live on the Plugin Portal only. Gradle stops at a
    repository that answers 429 instead of asking the next one, so a portal listed after Maven Central is never reached then
    (submit-gradle starts with an empty cache)."""

    def plugins(self, repos):
        return c.check_settings(settings(plugin_repos=repos))

    def test_portal_between_the_mirror_and_central_passes(self):
        self.assertEqual(self.plugins(MIRROR_CALL + PORTAL + "mavenCentral()\n"), [])

    def test_portal_after_central_is_flagged_in_every_form(self):
        for repos in (
            MIRROR_CALL + "mavenCentral()\n" + PORTAL,
            MIRROR_CALL + "mavenCentral { }\n" + PORTAL,
            MIRROR_CALL + 'maven("https://repo.maven.apache.org/maven2/")\n' + PORTAL + "mavenCentral()\n",
            MIRROR_CALL + "mavenCentral()\n" + PORTAL + "mavenCentral()\n",
        ):
            with self.subTest(repos=repos):
                self.assertEqual(self.plugins(repos), PORTAL_LATE)

    def test_a_commented_or_quoted_portal_before_central_does_not_count(self):
        for decoy in ("// " + PORTAL, f'val x = "{PORTAL.strip()}"\n'):
            with self.subTest(decoy=decoy):
                self.assertEqual(self.plugins(MIRROR_CALL + decoy + "mavenCentral()\n" + PORTAL), PORTAL_LATE)

    def test_the_portal_counts_as_a_call_or_its_url_not_as_a_mention(self):
        by_url = 'maven("https://plugins.gradle.org/m2/")\n'
        self.assertEqual(self.plugins(MIRROR_CALL + by_url + "mavenCentral()\n"), [])
        self.assertEqual(self.plugins(MIRROR_CALL + "mavenCentral()\n" + by_url), PORTAL_LATE)
        mention = "val p = ::gradlePluginPortal\n"
        self.assertEqual(self.plugins(MIRROR_CALL + mention + "mavenCentral()\n" + PORTAL), PORTAL_LATE)
        self.assertEqual(self.plugins(MIRROR_CALL + "mavenCentral()\ngradlePluginPortal { }\n"), PORTAL_LATE)

    def test_portal_before_the_mirror_is_flagged_as_a_call_and_by_url(self):
        # The portal redirects artifacts hosted on Maven Central to Central itself, so the mirror has to be asked first.
        for portal in (PORTAL, 'maven("https://plugins.gradle.org/m2/")\n'):
            with self.subTest(portal=portal):
                self.assertEqual(self.plugins(portal + MIRROR_CALL + "mavenCentral()\n"), PORTAL_EARLY)

    def test_dependency_repositories_are_not_held_to_the_order(self):
        self.assertEqual(c.check_settings(settings(dep_repos=MIRROR_CALL + "mavenCentral()\n" + PORTAL)), [])

    def test_the_real_settings_list_the_portal_in_plugin_management(self):
        for rel in ("settings.gradle.kts", "build-logic/settings.gradle.kts"):
            with self.subTest(rel=rel):
                text = c._strip((ROOT / rel).read_text(encoding="utf-8"), blank_strings=True)
                repos, _ = c._repositories(text, text, "pluginManagement")
                self.assertRegex(repos, r"(?s)gradlePluginPortal\(\).*mavenCentral\(\)")


class MirrorOrder(unittest.TestCase):
    """R1-03: mavenCentral() written outside the braced repositories block still has to come after the mirror."""

    def test_dotted_central_before_the_braced_block_is_flagged(self):
        for head in (
            "repositories.mavenCentral()",
            "this.repositories.mavenCentral()",
            "repositories.mavenCentral { }",
            "with(repositories) { mavenCentral() }",
            "repositories.apply { mavenCentral() }",
            "val c = repositories::mavenCentral",
        ):
            with self.subTest(head=head):
                self.assertEqual(c.check_settings(with_head(head)), BEFORE)
                plugin = c.check_settings(with_head("", plugin_head=f"    {head}\n"))
                self.assertEqual(plugin, ["pluginManagement: Maven Central mirror must come before mavenCentral()"])

    def test_dotted_central_after_the_mirror_passes(self):
        for extra in ("repositories.mavenCentral()", "with(repositories) { mavenCentral() }", "repositories.mavenCentral { }"):
            with self.subTest(extra=extra):
                self.assertEqual(c.check_settings(with_extra(extra)), [])

    def test_dotted_mirror_before_the_braced_block_passes(self):
        head = f'repositories.maven("{c.MIRROR}")'
        self.assertEqual(c.check_settings(with_head(head)), [])

    def test_central_outside_both_outer_blocks_is_flagged(self):
        for extra in ("pluginManagement.repositories.mavenCentral()", "settings.dependencyResolutionManagement.repositories { mavenCentral() }"):
            with self.subTest(extra=extra):
                self.assertEqual(c.check_settings(with_extra("") + extra + "\n"), OUTSIDE_CENTRAL)

    def test_central_in_comments_and_strings_does_not_count(self):
        head = '// repositories.mavenCentral()\n/* mavenCentral() */\nval s = "mavenCentral()"\nval r = """mavenCentral()"""'
        self.assertEqual(c.check_settings(with_head(head) + "// mavenCentral()\n"), [])


PLUGIN_REACHES_DEP = ["pluginManagement: refers to dependencyResolutionManagement, so repositories added there come before its own mirror"]


def dep_text(repos, head=""):
    """Good pluginManagement, and a dependencyResolutionManagement with `head` statements before `repositories { repos }`."""
    return f"pluginManagement {{\n    repositories {{{GOOD_REPOS}    }}\n}}\ndependencyResolutionManagement {{\n{head}\n    repositories {{{repos}    }}\n}}\n"


class MirrorIsARepository(unittest.TestCase):
    """R2-01: the mirror counts only where it is a repository URL, not as any string literal in the block."""

    def test_mirror_url_held_in_a_val_does_not_count(self):
        val = f'val centralMirror = "{c.MIRROR}"'
        self.assertEqual(c.check_settings(dep_text(GOOGLE + 'mavenCentral()\nmaven(centralMirror) { name = "m" }\n', head=val)), MISSING)
        self.assertEqual(c.check_settings(dep_text(GOOGLE + "mavenCentral()\n", head=val.replace("centralMirror", "unused"))), MISSING)

    def test_vals_named_url_do_not_count(self):
        for decl in (
            f'val url = "{c.MIRROR}"',
            f'var url = "{c.MIRROR}"',
            f'val url = uri("{c.MIRROR}")',
            f'val url: String = "{c.MIRROR}"',
            f'val setUrl = "{c.MIRROR}"',
            f'val x = 1; val url = "{c.MIRROR}"',
            f'{{ val url = "{c.MIRROR}" }}',
        ):
            with self.subTest(decl=decl):
                self.assertEqual(c.check_settings(dep_text(GOOGLE + 'mavenCentral()\nmaven(url) { name = "m" }\n', head=decl)), MISSING)
                self.assertEqual(c.check_settings(dep_text(GOOGLE + "mavenCentral()\n" + decl + "\nmaven(url)\n")), MISSING)

    def test_url_assignment_outside_a_maven_block_does_not_count(self):
        for stray in (
            f'url = "{c.MIRROR}"',
            f'repos.configureEach {{ url = "{c.MIRROR}" }}',
            f'foo {{ setUrl("{c.MIRROR}") }}',
            f'other {{ url = uri("{c.MIRROR}") }}',
        ):
            with self.subTest(stray=stray):
                self.assertEqual(c.check_settings(dep_text(GOOGLE + stray + "\nmavenCentral()\n")), MISSING)

    # R3-02: the mirror counts only on this block's own repositories, not on another object's repository handler.
    def test_mirror_on_another_objects_repositories_does_not_count(self):
        for call in (
            f'pluginManagement.repositories.maven("{c.MIRROR}") {{ name = "m" }}',
            f'settings.pluginManagement.repositories.maven("{c.MIRROR}")',
            f'with(pluginManagement.repositories) {{ maven("{c.MIRROR}") }}',
            f'settings.buildscript.repositories.maven("{c.MIRROR}")',
            f'with(settings.buildscript.repositories) {{ maven("{c.MIRROR}") }}',
            f'pluginManagement.repositories.maven {{ url = uri("{c.MIRROR}") }}',
            f'settings.buildscript.repositories.maven {{ setUrl("{c.MIRROR}") }}',
            f'pluginManagement.repositories.maven(url = "{c.MIRROR}")',
            f'foo.maven("{c.MIRROR}")',
            f'foo().repositories.maven("{c.MIRROR}")',
        ):
            with self.subTest(call=call):
                self.assertEqual(c.check_settings(dep_text(GOOGLE + "mavenCentral()\n", head=call)), MISSING)
                plugin = with_extra("", plugin_extra=f"    {call}\n").replace(GOOD_REPOS, GOOD_REPOS.replace(MIRROR_CALL, ""), 1)
                self.assertEqual(c.check_settings(plugin), [f"pluginManagement: Maven Central mirror {c.MIRROR} missing"])

    # R5-01: each clause of the rule "the mirror counts only as a direct statement of a top-level braced repositories body of the same
    # block" has a test that fails without it: the top-level check, the lookbehind in OWN, and the dot rule (plus the two allow spellings).
    def test_only_the_blocks_own_top_level_braced_repositories_counts(self):
        m = c.MIRROR
        for head in (
            f'with(pluginManagement) {{ repositories {{ maven("{m}") }} }}',
            f'settings.pluginManagement {{ repositories {{ maven("{m}") }} }}',
            f'pluginManagement.repositories {{ maven("{m}") }}',
            f'settings.buildscript.repositories {{ maven("{m}") }}',
        ):
            with self.subTest(head=head):
                self.assertEqual(c.check_settings(dep_text(GOOGLE + "mavenCentral()\n", head=head)), MISSING)
        for stray in (f'pluginManagement.repositories.maven("{m}")', f'settings.buildscript.repositories.maven("{m}")'):
            with self.subTest(stray=stray):
                self.assertEqual(c.check_settings(dep_text(GOOGLE + stray + "\nmavenCentral()\n")), MISSING)
        for own in (f'this.repositories {{ maven("{m}") }}', f'repositories() {{ maven("{m}") }}'):
            with self.subTest(own=own):
                self.assertEqual(c.check_settings(dep_text(GOOGLE + "mavenCentral()\n", head=own)), [])

    # R3-01: a backtick name is the plain identifier, and what stands before it must still tell whose repositories it is.
    def test_a_backtick_or_spaced_name_after_a_dot_is_still_another_objects_repositories(self):
        m = c.MIRROR
        for head in (
            f'other.`repositories` {{ maven("{m}") }}',
            f'other.`repositories`() {{ maven("{m}") }}',
            f'`this`.repositories {{ maven("{m}") }}',
            f'`this`.`repositories` {{ maven("{m}") }}',
            f'other. repositories {{ maven("{m}") }}',
            f'other .repositories {{ maven("{m}") }}',
            f'other.\nrepositories {{ maven("{m}") }}',
            f'other.\n    `repositories` {{ maven("{m}") }}',
            f'other. this.repositories {{ maven("{m}") }}',
            f'other().`repositories` {{ maven("{m}") }}',
            f'other[0].`repositories` {{ maven("{m}") }}',
            f'settings.`pluginManagement`.`repositories` {{ maven("{m}") }}',
        ):
            with self.subTest(head=head):
                self.assertEqual(c.check_settings(dep_text(GOOGLE + "mavenCentral()\n", head=head)), MISSING)

    def test_the_blocks_own_repositories_in_any_spelling_still_counts(self):
        m = c.MIRROR
        for own in (
            f'`repositories` {{ maven("{m}") }}',
            f'this.`repositories` {{ maven("{m}") }}',
            f'this . repositories {{ maven("{m}") }}',
            f'include(":a")\nrepositories {{ maven("{m}") }}',
            f'rootProject.name = "x"\n`repositories`() {{ maven("{m}") }}',
            f'repositories {{ `maven`("{m}") }}',
            f'repositories {{ `maven` {{ `url` = `uri`("{m}") }} }}',
        ):
            with self.subTest(own=own):
                self.assertEqual(c.check_settings(dep_text(GOOGLE + "mavenCentral()\n", head=own)), [])

    def test_mirror_nested_in_another_receivers_block_inside_the_repositories_body_does_not_count(self):
        for wrap in (f'with(pluginManagement.repositories) {{ maven("{c.MIRROR}") }}', f'apply {{ maven("{c.MIRROR}") }}', f'run {{ maven("{c.MIRROR}") }}'):
            with self.subTest(wrap=wrap):
                self.assertEqual(c.check_settings(dep_text(GOOGLE + "mavenCentral()\n" + wrap + "\n")), MISSING)

    # Escalation ruling: whether a dotted repositories.maven(...) reaches the block's own handler and runs depends on receivers,
    # local names and control flow that a scanner cannot see, so it never counts. Main did not count it either.
    def test_dotted_mirror_call_never_counts(self):
        for head in (
            f'repositories.maven("{c.MIRROR}")',
            f'this.repositories.maven("{c.MIRROR}")',
            f'repositories.maven {{ url = uri("{c.MIRROR}") }}',
            f'repositories.maven {{ name = "m"; setUrl("{c.MIRROR}") }}',
            f'repositories.maven("{c.MIRROR}") {{ name = "MavenCentralMirror" }}',
        ):
            with self.subTest(head=head):
                self.assertEqual(c.check_settings(dep_text(GOOGLE + "mavenCentral()\n", head=head)), MISSING)

    def test_mirror_calls_that_reach_another_handler_or_never_run_do_not_count(self):
        m = c.MIRROR
        for head in (
            f'with(pluginManagement) {{ repositories.maven("{m}") {{ name = "MavenCentralMirror" }} }}',
            f'settings.pluginManagement {{ repositories.maven("{m}") }}',
            f'with(settings.buildscript) {{ repositories.maven("{m}") }}',
            f'val repositories = pluginManagement.repositories\nrepositories.maven("{m}")',
            f'settings.pluginManagement.\nrepositories.maven("{m}")',
            f'pluginManagement.run {{ repositories.maven("{m}") }}',
            f'settings.buildscript.apply {{ repositories.maven("{m}") }}',
            f'with(pluginManagement) {{ this.repositories.maven("{m}") }}',
            f'with(pluginManagement) {{ repositories.maven {{ url = uri("{m}") }} }}',
            f'if (false) repositories.maven("{m}")',
            f'fun addMirror() = repositories.maven("{m}")',
            f'for (x in emptyList<Int>()) repositories.maven("{m}")',
            f'while (false) repositories.maven("{m}")',
        ):
            with self.subTest(head=head):
                self.assertEqual(c.check_settings(dep_text(GOOGLE + "mavenCentral()\n", head=head)), MISSING)
        plugin = with_extra("", plugin_extra=f'    with(settings.buildscript) {{ repositories.maven("{m}") }}\n')
        plugin = plugin.replace(GOOD_REPOS, GOOD_REPOS.replace(MIRROR_CALL, ""), 1)
        self.assertEqual(c.check_settings(plugin), [f"pluginManagement: Maven Central mirror {m} missing"])

    def test_mirror_url_in_maven_block_with_other_statements_counts(self):
        call = f'maven {{\n    name = "m"\n    url = uri("{c.MIRROR}")\n}}'
        self.assertEqual(c.check_settings(dep_text(GOOGLE + call + "\nmavenCentral()\n")), [])

    def test_mirror_url_in_other_calls_and_vals_inside_the_block_does_not_count(self):
        for stray in (f'val s = "{c.MIRROR}"', f'println("{c.MIRROR}")', f'maven("{c.MIRROR}x")', f'listOf("{c.MIRROR}")'):
            with self.subTest(stray=stray):
                self.assertEqual(c.check_settings(dep_text(GOOGLE + stray + "\nmavenCentral()\n")), MISSING)

    def test_every_form_of_a_mirror_repository_counts(self):
        for call in (
            f'maven("{c.MIRROR}")',
            f'maven("{c.MIRROR}") {{ name = "m" }}',
            f'maven(url = "{c.MIRROR}")',
            f'maven(uri("{c.MIRROR}"))',
            f'maven {{ url = "{c.MIRROR}" }}',
            f'maven {{ url = uri("{c.MIRROR}") }}',
            f'maven {{ setUrl("{c.MIRROR}") }}',
            f'maven {{ setUrl(uri("{c.MIRROR}")) }}',
            f'maven(\n  "{c.MIRROR}"\n)',
            f'maven("""{c.MIRROR}""")',
        ):
            with self.subTest(call=call):
                self.assertEqual(c.check_settings(dep_text(GOOGLE + call + "\nmavenCentral()\n")), [])
                self.assertEqual(c.check_settings(dep_text(GOOGLE + "mavenCentral()\n" + call + "\n")), BEFORE)

    def test_dotted_mirror_repository_does_not_count_without_a_braced_mirror(self):
        self.assertEqual(c.check_settings(dep_text(GOOGLE + "mavenCentral()\n", head=f'repositories.maven("{c.MIRROR}")')), MISSING)


class PluginManagementReachesDependencies(unittest.TestCase):
    """R2-03: pluginManagement runs first, so a mention of dependencyResolutionManagement in it adds repositories ahead of the mirror."""

    def test_dependency_repositories_changed_from_plugin_management_are_flagged(self):
        for extra in (
            "dependencyResolutionManagement.repositories.mavenCentral()",
            "settings.dependencyResolutionManagement.repositories.mavenCentral()",
            "dependencyResolutionManagement.repositories { mavenCentral() }",
            "with(dependencyResolutionManagement.repositories) { mavenCentral() }",
            "dependencyResolutionManagement { repositories { mavenCentral() } }",
            "settings.getDependencyResolutionManagement().repositories.mavenCentral()",
            "settings.getDependencyResolutionManagement().getRepositories().mavenCentral()",
            "getDependencyResolutionManagement().repositories { mavenCentral() }",
            "with(getDependencyResolutionManagement().repositories) { mavenCentral() }",
            "val d = settings::getDependencyResolutionManagement",
            "val d by settings::dependencyResolutionManagement",
            'settings.dependencyResolutionManagement { repositories.maven("https://example.invalid") }',
        ):
            with self.subTest(extra=extra):
                got = c.check_settings(with_extra("", plugin_extra=f"    {extra}\n"))
                self.assertEqual([p for p in got if p.startswith("pluginManagement")], PLUGIN_REACHES_DEP)  # a nested block may add more

    def test_the_reverse_direction_is_harmless(self):
        extra = "pluginManagement.repositories.mavenCentral()"
        self.assertEqual(c.check_settings(with_extra(extra)), [])

    def test_the_name_in_a_comment_or_string_inside_plugin_management_is_fine(self):
        extra = '    // dependencyResolutionManagement\n    val s = "dependencyResolutionManagement"\n'
        self.assertEqual(c.check_settings(with_extra("", plugin_extra=extra)), [])


NESTED = 'val s = "${ if (c) "}" else "" }"\n'


class Strings(unittest.TestCase):
    """Issue 227: raw strings and string templates with nested strings, braces or code must not hide an unfiltered google()."""

    def dep(self, repos):
        return c.check_settings(settings(dep_repos=repos))

    def hidden(self, before):
        """`before` is a statement that must not swallow the unfiltered google() that follows it."""
        return self.dep(GOOGLE + TAIL + before + "google()\n")

    def test_nested_string_with_brace_in_a_template_does_not_hide_google(self):
        self.assertEqual(self.hidden(NESTED), UNFILTERED)

    def test_raw_string_with_an_odd_number_of_quotes_does_not_hide_google(self):
        for before in ('val s = """a"b"""\n', 'val s = """x""""\n', 'val s = """\\"""\n', 'val s = """"""\n', 'val s = """a""b"""\n'):
            with self.subTest(before=before):
                self.assertEqual(self.hidden(before), UNFILTERED)

    def test_templates_inside_raw_strings_and_nested_templates_do_not_hide_google(self):
        for before in (
            'val s = """${ "}" }"""\n',
            'val s = """${ "${ "}" }" }"""\n',
            'val s = "${ "${ "}" }" }"\n',
            "val s = \"${ '}' }\"\n",
            'val s = "${ /* } */ 1 }"\n',
            'val s = "${ 1 // }\n }"\n',
            'val s = "${ mapOf("a" to "}").size }"\n',
        ):
            with self.subTest(before=before):
                self.assertEqual(self.hidden(before), UNFILTERED)

    def test_google_called_inside_a_template_is_code(self):
        for before in ('val s = "${google()}"\n', 'val s = """${ google() }"""\n', 'val s = "${ "${ google() }" }"\n'):
            with self.subTest(before=before):
                self.assertEqual(self.dep(GOOGLE + TAIL + before), UNFILTERED)

    def test_filtered_google_inside_a_template_passes(self):
        ok = 'val s = "${ google { content { includeGroup("x") } } }"\n'
        self.assertEqual(self.dep(GOOGLE + TAIL + ok), [])

    def test_valid_strings_keep_the_check_green(self):
        for before in (
            NESTED,
            'val s = """a"b"""\n',
            'val s = """x""""\n',
            'val s = """\\"""\n',
            'val s = """a\n}\n"{"\n"""\n',
            'val s = """${ "}" }"""\n',
            'val s = "${ "${ "}" }" }"\n',
            "val s = \"${ if (c) '}' else '{' }\"\n",
            'val s = "$x and ${y} and \\$z and \\${w}"\n',
            'val s = """$ $x ${\'$\'}"""\n',
            'val s = "// /* \\" \'"\n',
            'val s = ""\nval t = ""\n',
            "val q = '\"'\nval s = \"it's\"\n",
        ):
            with self.subTest(before=before):
                self.assertEqual(self.dep(GOOGLE + TAIL + before), [])
                self.assertEqual(self.dep(GOOGLE + before + TAIL), [])

    def test_mirror_in_a_raw_string_call_counts(self):
        self.assertEqual(self.dep(GOOGLE + f'maven("""{c.MIRROR}""")\nmavenCentral()\n'), [])

    def test_mirror_order_and_missing_checks_survive_nested_templates(self):
        self.assertEqual(self.dep(GOOGLE + NESTED + "mavenCentral()\n" + MIRROR_CALL), BEFORE)
        self.assertEqual(self.dep(GOOGLE + NESTED + "mavenCentral()\n"), MISSING)

    def test_commented_mirror_after_nested_template_does_not_count(self):
        self.assertEqual(self.dep(GOOGLE + NESTED + "// " + MIRROR_CALL + "mavenCentral()\n"), MISSING)

    def test_unparsable_strings_fail_closed(self):
        for before in (
            'val s = "abc\n',
            'val s = "abc',
            'val s = """abc\n',
            'val s = "${ x\n',
            'val s = "${ "}" \n',
            'val s = """${ x """\n',
            'val s = "${ "abc }"\n',
            'val s = "\\',
        ):
            with self.subTest(before=before):
                got = self.dep(GOOGLE + TAIL + before)
                self.assertEqual(len(got), 1)
                self.assertTrue(got[0].startswith("settings.gradle.kts: cannot parse"), got)

    def cannot_parse(self, before):
        got = self.dep(GOOGLE + TAIL + before)
        self.assertEqual(len(got), 1, before)
        self.assertTrue(got[0].startswith("settings.gradle.kts: cannot parse"), got)

    # R1-01: Kotlin 2.2+ multi-dollar strings ($$"${" is plain text) are not modelled, so they fail closed.
    def test_multi_dollar_strings_fail_closed(self):
        for before in (
            'val s = $$"${"; google(); val t = "}"\n',
            'val s = $$"""${"""; google(); val t = """}"""\n',
            'val s = $$$"${"\n',
            'val s = $"x"\n',
        ):
            with self.subTest(before=before):
                self.cannot_parse(before)

    def test_dollar_next_to_quotes_inside_strings_is_fine(self):
        for before in ('val s = "$"\n', 'val s = "cost: 5$"\n', 'val s = """5$"""\n', 'val s = "$$"\n', "val s = '$'\n"):
            with self.subTest(before=before):
                self.assertEqual(self.dep(GOOGLE + TAIL + before), [])

    # R1-02: backtick identifiers may hold quotes and braces; they must neither open a string nor move a block bound.
    def test_backtick_identifier_with_a_quote_does_not_hide_google(self):
        self.assertEqual(self.dep(GOOGLE + TAIL + 'val `a"` = 1; google(); val `b"` = 2\n'), UNFILTERED)

    def test_backtick_identifier_with_a_brace_does_not_move_a_block_bound(self):
        before = 'google { val `{` = 0 }\nmaven("https://example.invalid/maven2") { content { includeGroup("x") } }\nval `}` = 0\n'
        self.assertEqual(self.dep(GOOGLE + TAIL + before), UNFILTERED)

    def test_backtick_google_is_still_google(self):
        self.assertEqual(self.dep(GOOGLE + TAIL + "`google`()\n"), UNFILTERED)
        self.assertEqual(self.dep(GOOGLE + TAIL + '`google` { content { includeGroup("x") } }\n'), [])

    def test_backtick_identifiers_in_valid_code_pass(self):
        for before in ('val `a"` = 1\n', "val `{` = 0\nval `}` = 0\n", "val `a b` = 1\n", "val `it's` = 1\n", "val s = \"a`b\" + '`'\n", "// `\n/* ` */\n"):
            with self.subTest(before=before):
                self.assertEqual(self.dep(GOOGLE + TAIL + before), [])

    def test_unterminated_backtick_and_backtick_in_a_short_template_fail_closed(self):
        for before in ("val `abc\n", "val `a\nb`\n", 'val s = "$`a"`"\n', 'val s = """$`a"`"""\n'):
            with self.subTest(before=before):
                self.cannot_parse(before)

    # Oracle: random valid string literals (escapes, raw strings, nested templates) must blank to exactly the known text.
    def test_random_valid_literals_blank_exactly(self):
        rng = random.Random(263)

        def plain(depth):
            src, exp = '"', '"'
            for _ in range(rng.randint(0, 4)):
                kind = rng.randint(0, 3 if depth else 2)
                if kind == 0:
                    piece = rng.choice(["a", " ", "{", "}", "'", "/", "*", "//", "/*", "`", "$ "])
                    src, exp = src + piece, exp + " " * len(piece)
                elif kind == 1:
                    piece = rng.choice(['\\"', "\\\\", "\\$", "\\n", "\\u0041"])
                    src, exp = src + piece, exp + " " * len(piece)
                elif kind == 2:
                    src, exp = src + "$x", exp + "  "
                else:
                    t_src, t_exp = code(depth - 1)
                    src, exp = src + "${" + t_src + "}", exp + "${" + t_exp + "}"
            return src + '"', exp + '"'

        def raw(depth):
            body, exp_body = "", ""
            for _ in range(rng.randint(0, 4)):
                if depth and rng.random() < 0.3:
                    t_src, t_exp = code(depth - 1)
                    body, exp_body = body + "${" + t_src + "}", exp_body + "${" + t_exp + "}"
                else:
                    piece = rng.choice(["a", "\n", "{", "}", "\\", '"', '""', "$ ", "'", "`"])
                    body, exp_body = body + piece + "a", exp_body + " " * len(piece) + " "  # a letter keeps quotes from running together
            tail = rng.choice(["", '"', '""'])  # quotes right before the closing delimiter belong to the content
            return '"""' + body + tail + '"""', '"""' + exp_body + " " * len(tail) + '"""'

        def code(depth):
            kind = rng.randint(0, 4 if depth else 2)
            if kind == 0:
                return "x", "x"
            if kind == 1:
                return "f { y }", "f { y }"
            if kind == 2:
                return rng.choice([("'}'", "' '"), ("'\"'", "' '")])  # a char literal blanks to one space between its quotes
            return (plain if kind == 3 else raw)(depth)

        for _ in range(400):
            src, exp = (plain if rng.random() < 0.5 else raw)(3)
            self.assertEqual(c._strip(src + " google()", blank_strings=True), exp + " google()", src)
            self.assertEqual(c._strip(src + " google()"), src + " google()")

    def test_strip_on_random_input_only_raises_unparsable_and_only_blanks(self):
        rng = random.Random(227)
        alphabet = ['"', '"""', "$", "${", "{", "}", "'", "\\", "/", "*", "//", "/*", "*/", "\n", "a", " ", "google()"]
        for _ in range(3000):
            text = "".join(rng.choice(alphabet) for _ in range(rng.randint(1, 14)))
            try:
                blanked, kept = c._strip(text, blank_strings=True), c._strip(text)
            except c.Unparsable:
                continue
            self.assertEqual(len(blanked), len(kept), repr(text))
            self.assertTrue(all(b in (k, " ") for b, k in zip(blanked, kept, strict=True)), repr(text))  # blanking only ever writes spaces


class Properties(unittest.TestCase):
    def test_good_properties_pass(self):
        self.assertEqual(c.check_properties(GOOD_PROPS), [])

    def test_missing_properties(self):
        self.assertEqual(len(c.check_properties("org.gradle.parallel=true\n")), 2)

    def test_too_few_retries(self):
        self.assertEqual(
            c.check_properties(f"{c.TENTATIVES}=3\n{c.BACKOFF}=1000\n"),
            [f"gradle.properties: {c.TENTATIVES}=3 is below {c.MIN_TENTATIVES}"],
        )

    def test_commented_out_does_not_count(self):
        self.assertEqual(len(c.check_properties(f"# {c.TENTATIVES}=6\n{c.BACKOFF}=1000\n")), 1)

    def test_not_a_number(self):
        self.assertEqual(len(c.check_properties(f"{c.TENTATIVES}=lots\n{c.BACKOFF}=1000\n")), 1)


HASH = "a" * 64
GOOD_META = (
    '<?xml version="1.0" encoding="UTF-8"?>\n'
    '<verification-metadata xmlns="https://schema.gradle.org/dependency-verification">\n'
    "   <configuration>\n      <verify-metadata>true</verify-metadata>\n      <verify-signatures>false</verify-signatures>\n"
    "   </configuration>\n   <components>\n"
    '      <component group="g" name="n" version="1">\n'
    f'         <artifact name="n-1.jar">\n            <sha256 value="{HASH}" origin="Generated by Gradle"/>\n         </artifact>\n'
    "      </component>\n   </components>\n</verification-metadata>\n"
)


class Verification(unittest.TestCase):
    def check(self, meta=GOOD_META, props=GOOD_PROPS):
        return c.check_verification(meta, props)

    def test_good_metadata_passes(self):
        self.assertEqual(self.check(), [])

    def test_missing_metadata_file(self):
        self.assertEqual(self.check(meta=None), ["verification-metadata.xml missing"])

    def test_not_xml(self):
        self.assertEqual(self.check(meta="<oops"), ["verification-metadata.xml is not well-formed XML"])

    def test_verification_switched_off_in_metadata(self):
        bad = GOOD_META.replace("<verify-metadata>true", "<verify-metadata>false")
        self.assertEqual(self.check(meta=bad), ["verification-metadata.xml: verify-metadata must be true"])

    def test_no_components(self):
        bad = GOOD_META[: GOOD_META.index("<components>")] + "<components/>\n</verification-metadata>\n"
        self.assertEqual(self.check(meta=bad), ["verification-metadata.xml: no components"])

    def test_artifact_without_sha256(self):
        bad = GOOD_META.replace(f'<sha256 value="{HASH}" origin="Generated by Gradle"/>', "")
        self.assertEqual(self.check(meta=bad), ["verification-metadata.xml: artifact n-1.jar of g:n:1 has no sha256"])

    def test_malformed_sha256_value(self):
        bad = GOOD_META.replace(HASH, "abc")
        self.assertEqual(self.check(meta=bad), ["verification-metadata.xml: artifact n-1.jar of g:n:1 has no sha256"])

    def aapt2(self, oses):
        arts = "".join(f'<artifact name="aapt2-9-{o}.jar"><sha256 value="{HASH}" origin="Generated by Gradle"/></artifact>' for o in oses)
        return GOOD_META.replace("</components>", f'<component group="com.android.tools.build" name="aapt2" version="9">{arts}</component></components>')

    def test_aapt2_for_all_three_operating_systems_passes(self):
        self.assertEqual(self.check(meta=self.aapt2(["linux", "osx", "windows"])), [])

    def test_aapt2_missing_an_operating_system(self):
        self.assertEqual(
            self.check(meta=self.aapt2(["linux"])),
            ["verification-metadata.xml: aapt2 9 lacks osx, windows jars (see docs/ANDROID-BEST-PRACTICES.md section 11)"],
        )
        self.assertEqual(
            self.check(meta=self.aapt2(["osx", "windows"])),
            ["verification-metadata.xml: aapt2 9 lacks linux jar (see docs/ANDROID-BEST-PRACTICES.md section 11)"],
        )

    def test_trusted_artifacts_bypass(self):
        bad = GOOD_META.replace("</configuration>", '<trusted-artifacts><trust group="g"/></trusted-artifacts></configuration>')
        self.assertEqual(self.check(meta=bad), ["verification-metadata.xml: trusted-artifacts bypass verification"])

    def test_gradle_properties_switch_off(self):
        for value in ("off", "lenient"):
            self.assertEqual(
                self.check(props=GOOD_PROPS + f"org.gradle.dependency.verification={value}\n"),
                [f"gradle.properties: org.gradle.dependency.verification={value} disables verification"],
            )

    def test_gradle_properties_equivalent_spellings(self):
        for line in (
            "org.gradle.dependency.verification=LENIENT",
            "org.gradle.dependency.verification:lenient",
            "org.gradle.dependency.verification lenient",
            "org.gradle.dependency.verification = Off",
            "  org.gradle.dependency.verification\t=\toff  ",
        ):
            with self.subTest(line=line):
                self.assertEqual(len(self.check(props=GOOD_PROPS + line + "\n")), 1)

    def test_cli_flags_in_verify_script(self):
        for text in (
            "./gradlew -F off build",
            "./gradlew -F=lenient build",
            "./gradlew --dependency-verification=lenient x",
            "./gradlew --dependency-verification off x",
            "./gradlew -Dorg.gradle.dependency.verification=off x",
            "./gradlew --DEPENDENCY-VERIFICATION=Off x",
        ):
            with self.subTest(text=text):
                self.assertEqual(
                    c.check_verification(GOOD_META, GOOD_PROPS, text),
                    ["scripts/verify.sh: switches Gradle dependency verification off"],
                )

    def test_quoted_and_attached_flag_forms(self):
        for text in (
            './gradlew -F "lenient" x',
            "./gradlew -F 'off' x",
            './gradlew --dependency-verification="lenient" x',
            "./gradlew -Flenient x",
            "./gradlew -F=off x",
        ):
            with self.subTest(text=text):
                self.assertEqual(
                    c.check_verification(GOOD_META, GOOD_PROPS, text),
                    ["scripts/verify.sh: switches Gradle dependency verification off"],
                )

    def test_strict_flag_forms_pass(self):
        for text in ("./gradlew -F strict x", "./gradlew -Fstrict x", './gradlew -F "strict" x'):
            with self.subTest(text=text):
                self.assertEqual(c.check_verification(GOOD_META, GOOD_PROPS, text), [])

    def test_properties_line_continuation(self):
        bad = GOOD_PROPS + "org.gradle.dependency.verification=\\\n    lenient\n"
        self.assertEqual(self.check(props=bad), ["gradle.properties: org.gradle.dependency.verification=lenient disables verification"])
        ok = GOOD_PROPS + "# note \\\norg.gradle.dependency.verification=strict\n"
        self.assertEqual(self.check(props=ok), [])

    def test_verify_script_without_flags_and_commented_flag_pass(self):
        ok = './gradlew -q --console=plain "$@"\n# ./gradlew -F off build\nstep x python3 -F foo\n'
        self.assertEqual(c.check_verification(GOOD_META, GOOD_PROPS, ok), [])

    def test_gradle_properties_strict_is_fine_and_commented_off_ignored(self):
        self.assertEqual(self.check(props=GOOD_PROPS + "org.gradle.dependency.verification=strict\n"), [])
        self.assertEqual(self.check(props=GOOD_PROPS + "# org.gradle.dependency.verification=off\n"), [])


FIXTURE = Path("config", "licensee", "fixture")
FIXTURE_META = FIXTURE / "gradle" / "verification-metadata.xml"
BUILD_LOGIC = Path("build-logic", "settings.gradle.kts")
DEPENDABOT = Path(".github", "dependabot.yml")
CATALOG = Path("gradle", "libs.versions.toml")
COPIED = [
    "settings.gradle.kts",
    "gradle.properties",
    "build.gradle.kts",
    "scripts/verify.sh",
    "gradle/verification-metadata.xml",
    "gradle/libs.versions.toml",
    str(BUILD_LOGIC),
    str(FIXTURE / "settings.gradle.kts"),
    str(FIXTURE / "gradle.properties"),
    str(DEPENDABOT),
]


class RepoCopy(unittest.TestCase):
    """A copy of the files main() reads, to break one at a time."""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for rel in COPIED:
            (self.root / rel).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / rel, self.root / rel)
        self.write_meta()

    def write_meta(self):
        """A good fixture metadata file with the catalog's licensee version, as Gradle records a remote artifact."""
        version = re.search(r'(?m)^licensee = "([^"]+)"', (self.root / "gradle" / "libs.versions.toml").read_text(encoding="utf-8"))[1]
        parts = [
            f'<component group="app.cash.licensee" name="licensee-gradle-plugin" version="{version}">'
            f'<artifact name="licensee-gradle-plugin-{version}.jar"><sha256 value="{HASH}" origin="Generated by Gradle"/></artifact></component>'
        ]
        meta = (
            '<?xml version="1.0" encoding="UTF-8"?>\n<verification-metadata xmlns="https://schema.gradle.org/dependency-verification">'
            "<configuration><verify-metadata>true</verify-metadata><verify-signatures>false</verify-signatures></configuration>"
            f"<components>{''.join(parts)}</components></verification-metadata>\n"
        )
        (self.root / FIXTURE_META).parent.mkdir(parents=True, exist_ok=True)
        (self.root / FIXTURE_META).write_text(meta, encoding="utf-8")

    def edit(self, rel, old, new):
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text)
        path.write_text(text.replace(old, new, 1), encoding="utf-8")

    def run_main(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = c.main(self.root)
        return code, out.getvalue()

    def assert_fails(self, *needles):
        code, out = self.run_main()
        self.assertEqual(code, 1, out)
        for needle in needles:
            self.assertIn(needle, out)


class NestedBuilds(RepoCopy):
    """M1-69 (issue 217 item 4): build-logic and the licensee fixture build get the same repository and verification checks."""

    def test_copy_of_the_real_repo_passes(self):
        self.assertEqual(self.run_main(), (0, ""))

    def test_the_real_fixture_has_verification_metadata(self):
        self.assertTrue((ROOT / FIXTURE_META).is_file(), f"{FIXTURE_META} is missing")

    def test_build_logic_settings_are_checked(self):
        mirror = f'maven("{c.MIRROR}") {{ name = "MavenCentralMirror" }}'
        self.edit(BUILD_LOGIC, mirror, f"mavenCentral()\n        {mirror}")  # the first occurrence is pluginManagement's
        self.assert_fails("build-logic/settings.gradle.kts: pluginManagement: Maven Central mirror must come before mavenCentral()")

    def test_build_logic_unfiltered_google_is_flagged(self):
        text = (self.root / BUILD_LOGIC).read_text(encoding="utf-8")
        filtered = re.search(r"google \{.*?\n        \}", text, re.S)[0]
        self.edit(BUILD_LOGIC, filtered, "google()")
        self.assert_fails("build-logic/settings.gradle.kts: dependencyResolutionManagement: google() needs a content filter")

    def test_build_logic_settings_missing_is_flagged(self):
        (self.root / BUILD_LOGIC).unlink()
        self.assert_fails("build-logic/settings.gradle.kts missing")

    def test_fixture_plugin_repositories_are_checked(self):
        self.edit(FIXTURE / "settings.gradle.kts", f'        maven("{c.MIRROR}")\n', "")
        self.assert_fails("config/licensee/fixture/settings.gradle.kts: pluginManagement: Maven Central mirror")

    def test_fixture_dependency_repository_may_be_local_only(self):
        # The fixture resolves its artifacts from repo/ only; the mirror and mavenCentral() are required for pluginManagement alone.
        text = (self.root / FIXTURE / "settings.gradle.kts").read_text(encoding="utf-8")
        self.assertEqual(c.check_settings(text, blocks=("pluginManagement",)), [])
        self.assertTrue(c.check_settings(text))

    def test_fixture_properties_are_checked(self):
        self.edit(FIXTURE / "gradle.properties", f"{c.TENTATIVES}=6", f"{c.TENTATIVES}=2")
        self.assert_fails(f"config/licensee/fixture/gradle.properties: {c.TENTATIVES}=2 is below")

    def test_fixture_verification_switched_off_in_properties(self):
        path = self.root / FIXTURE / "gradle.properties"
        path.write_text(path.read_text(encoding="utf-8") + "org.gradle.dependency.verification=off\n", encoding="utf-8")
        self.assert_fails("config/licensee/fixture/gradle.properties: org.gradle.dependency.verification=off disables verification")

    def test_fixture_metadata_missing_is_flagged(self):
        (self.root / FIXTURE_META).unlink()
        self.assert_fails(f"{FIXTURE_META.as_posix()} missing")

    def test_fixture_metadata_without_sha256_is_flagged(self):
        self.edit(FIXTURE_META, '<sha256 value="', '<md5 value="')
        self.assert_fails(f"{FIXTURE_META.as_posix()}: artifact ")

    def test_fixture_metadata_with_trusted_artifacts_is_flagged(self):
        self.edit(FIXTURE_META, "</configuration>", '<trusted-artifacts><trust group="fixture"/></trusted-artifacts></configuration>')
        self.assert_fails("trusted-artifacts bypass verification")

    def test_fixture_metadata_for_another_licensee_version_is_flagged(self):
        self.edit(FIXTURE_META, 'name="licensee-gradle-plugin" version="', 'name="licensee-gradle-plugin" version="0.')
        self.assert_fails(f"{FIXTURE_META.as_posix()}: no component app.cash.licensee:licensee-gradle-plugin for licensee ")

    def test_fixture_run_must_not_switch_verification_off(self):
        self.edit("build.gradle.kts", '"-Pdeps=$deps",', '"-Pdeps=$deps",\n                        "--dependency-verification=off",')
        self.assert_fails("build.gradle.kts: the licensee gate switches Gradle dependency verification off")

    def test_fixture_run_must_not_use_the_short_flag_to_switch_verification_off(self):
        self.edit("build.gradle.kts", '"-Pdeps=$deps",', '"-Pdeps=$deps",\n                        "-F",\n                        "off",')
        self.assert_fails("build.gradle.kts: the licensee gate switches Gradle dependency verification off")

    def test_dependency_verification_named_only_in_a_comment_is_fine(self):
        self.edit("build.gradle.kts", '"-Pdeps=$deps",', '"-Pdeps=$deps",\n                        // never --dependency-verification off here')
        self.assertEqual(self.run_main(), (0, ""))

    def test_gate_runs_a_case_with_another_licensee_version(self):
        # Gradle does not verify the local repo/ artifacts, so the case proves the fixture's metadata is enforced on the remote plugin:
        # an older licensee version that is on Maven Central but not in the file must fail. The expected text is only printed when the
        # plugin cannot be resolved (strict verification); lenient mode prints the same verification warning, resolves the plugin and
        # fails later for another reason (policy.gradle does not fit licensee 1.0.0), so the verification text alone is not enough.
        build = (ROOT / "build.gradle.kts").read_text(encoding="utf-8")
        case = re.search(
            r"licenseeCase\([^)]*message =\s*\"Error resolving plugin \[id: 'app\.cash\.licensee', version: '([^']+)'\]\\n\" \+\s*"
            r'"> Dependency verification failed"[^)]*licensee = "([^"]+)"',
            build,
        )
        self.assertIsNotNone(case, "testLicenseeGate has no case with another licensee version and the strict verification error")
        self.assertEqual(case[1], case[2])
        catalog = re.search(r'(?m)^licensee = "([^"]+)"', (ROOT / "gradle" / "libs.versions.toml").read_text(encoding="utf-8"))[1]
        self.assertNotEqual(case[2], catalog)
        self.assertNotIn(f'version="{case[2]}"', (ROOT / FIXTURE_META).read_text(encoding="utf-8"))

    def test_fixture_run_must_not_use_the_attached_short_flag_to_switch_verification_off(self):
        for mode in ("lenient", "off"):
            with self.subTest(mode=mode):
                self.edit("build.gradle.kts", '"-Pdeps=$deps",', f'"-Pdeps=$deps",\n                        "-F{mode}",')
                self.assert_fails("build.gradle.kts: the licensee gate switches Gradle dependency verification off")
                self.setUp()

    def test_fixture_properties_missing_is_flagged(self):
        (self.root / FIXTURE / "gradle.properties").unlink()
        self.assert_fails(f"{FIXTURE.as_posix()}/gradle.properties missing")

    def test_catalog_without_a_licensee_version_is_flagged(self):
        self.edit("gradle/libs.versions.toml", 'licensee = "', 'licenseeX = "')
        self.assert_fails("gradle/libs.versions.toml: no licensee version")

    def test_nested_settings_problems_name_the_file_once(self):
        self.edit(FIXTURE / "settings.gradle.kts", 'rootProject.name = "licensee-fixture"', 'rootProject.name = "licensee-fixture"\ngoogle()\n')
        code, out = self.run_main()
        self.assertEqual(code, 1, out)
        self.assertIn(f"gradle-repos: {FIXTURE.as_posix()}/settings.gradle.kts: google() outside pluginManagement needs a content filter", out)

    def test_pure_function_good_and_bad_inputs(self):
        meta = (
            '<verification-metadata xmlns="https://schema.gradle.org/dependency-verification"><configuration><verify-metadata>true</verify-metadata>'
            "</configuration><components>"
            '<component group="app.cash.licensee" name="licensee-gradle-plugin" version="1.2">'
            f'<artifact name="p-1.2.jar"><sha256 value="{HASH}"/></artifact></component>'
            "</components></verification-metadata>"
        )
        self.assertEqual(c.check_fixture_metadata(meta, "1.2"), [])
        self.assertEqual(len(c.check_fixture_metadata(meta, "1.3")), 1)
        self.assertEqual(len(c.check_fixture_metadata(meta.replace(HASH, "abc"), "1.2")), 1)
        self.assertEqual(len(c.check_fixture_metadata(None, "1.2")), 1)
        self.assertEqual(len(c.check_fixture_metadata("<oops", "1.2")), 1)

    def test_a_groovy_settings_file_next_to_the_kotlin_one_is_flagged(self):
        (self.root / "settings.gradle").write_text("dependencyResolutionManagement { repositories { google(); mavenCentral() } }\n", encoding="utf-8")
        self.assert_fails("gradle-repos: settings.gradle exists: Gradle selects it instead of settings.gradle.kts")

    def test_a_groovy_settings_file_next_to_a_nested_kotlin_one_is_flagged(self):
        for rel in (BUILD_LOGIC, FIXTURE / "settings.gradle.kts"):
            with self.subTest(rel=rel.as_posix()):
                groovy = self.root / rel.with_name("settings.gradle")
                groovy.write_text("rootProject.name = 'x'\n", encoding="utf-8")
                self.addCleanup(groovy.unlink, missing_ok=True)
                self.assert_fails(f"gradle-repos: {rel.with_name('settings.gradle').as_posix()} exists: Gradle selects it instead of settings.gradle.kts")
                groovy.unlink()
                self.assertEqual(self.run_main(), (0, ""))

    def test_a_settings_gradle_directory_is_flagged_too(self):
        (self.root / "settings.gradle").mkdir()
        self.assert_fails("gradle-repos: settings.gradle exists")

    def test_apply_from_in_a_nested_settings_file_names_the_file(self):
        self.edit(BUILD_LOGIC, "pluginManagement {", 'apply(from = "repos.settings.gradle")\npluginManagement {')
        self.assert_fails("gradle-repos: build-logic/settings.gradle.kts: apply(from = ...) applies a script this check does not read")

    def test_apply_from_in_the_root_settings_fails_the_run(self):
        path = self.root / "settings.gradle.kts"
        path.write_text(path.read_text(encoding="utf-8") + 'apply(from = "repos.settings.gradle")\n', encoding="utf-8")
        self.assert_fails("gradle-repos: settings.gradle.kts: apply(from = ...) applies a script this check does not read")


GOOGLE_URL = "https://dl.google.com/dl/android/maven2/"
CENTRAL_URL = "https://repo.maven.apache.org/maven2/"


class UrlRepositories(unittest.TestCase):
    """Issue 271: Google's Maven repository declared by URL needs the same content filter as google(); Maven Central by URL counts for the order rule."""

    def dep(self, repos):
        return c.check_settings(dep_text(repos))

    def test_google_urls_without_a_filter_are_flagged(self):
        for decl in (
            f'maven("{GOOGLE_URL}")',
            'maven("https://dl.google.com/dl/android/maven2")',
            'maven("https://dl.google.com/android/maven2/")',
            'maven("https://maven.google.com")',
            'maven("https://maven.google.com/")',
            'maven("http://maven.google.com/")',
            'maven("HTTPS://MAVEN.GOOGLE.COM/")',
            f'maven(url = "{GOOGLE_URL}")',
            f'maven(uri("{GOOGLE_URL}"))',
            f'maven(url = uri("{GOOGLE_URL}"))',
            f'maven {{ url = uri("{GOOGLE_URL}") }}',
            f'maven {{ url = "{GOOGLE_URL}" }}',
            f'maven {{ url = URI("{GOOGLE_URL}") }}',
            f'maven {{ url = java.net.URI("{GOOGLE_URL}") }}',
            f'maven {{ url = URI.create("{GOOGLE_URL}") }}',
            f'maven {{ url = java.net.URI.create("{GOOGLE_URL}") }}',
            f'maven {{ setUrl(URI("{GOOGLE_URL}")) }}',
            f'maven(URI("{GOOGLE_URL}"))',
            f'maven(url = java.net.URI.create("{GOOGLE_URL}"))',
            f'`maven`("{GOOGLE_URL}")',
            f'maven {{ `url` = uri("{GOOGLE_URL}") }}',
            f'maven {{ url = `uri`("{GOOGLE_URL}") }}',
            f'`maven` {{ url = uri("{GOOGLE_URL}") }}',
            f'maven {{ `setUrl`("{GOOGLE_URL}") }}',
            f'repositories.`maven`("{GOOGLE_URL}")',
            f'`maven`(`uri`("{GOOGLE_URL}"))',
            f'maven {{ setUrl("{GOOGLE_URL}") }}',
            f'maven {{ name = "g"; setUrl(uri("{GOOGLE_URL}")) }}',
            f'maven("{GOOGLE_URL}") {{ name = "g" }}',
            f'maven("{GOOGLE_URL}") {{ content {{ excludeGroup("x") }} }}',
            f'maven("{GOOGLE_URL}") {{ content {{ }} }}',
            f'maven {{ url = uri("{GOOGLE_URL}")\n content {{ excludeGroup("x") }} }}',
            f'maven("""{GOOGLE_URL}""")',
            f'maven {{ url = uri("""{GOOGLE_URL}""") }}',
        ):
            with self.subTest(decl=decl):
                self.assertEqual(self.dep(GOOGLE + decl + "\n" + TAIL), UNFILTERED)

    def test_google_url_in_plugin_management_and_outside_the_blocks_is_flagged(self):
        plugin = settings(plugin_repos=GOOD_REPOS + f'maven("{GOOGLE_URL}")\n')
        self.assertEqual(c.check_settings(plugin), PLUGIN_UNFILTERED)
        self.assertEqual(c.check_settings(settings() + f'repositories.maven("{GOOGLE_URL}")\n'), OUTSIDE)
        self.assertEqual(c.check_settings(settings() + f'val g = maven("{GOOGLE_URL}")\n'), OUTSIDE)

    def test_google_url_with_a_content_filter_passes(self):
        for decl in (
            f'maven("{GOOGLE_URL}") {{ content {{ includeGroupAndSubgroups("androidx") }} }}',
            f'maven(url = "{GOOGLE_URL}") {{ content {{ includeGroup("com.google.android") }} }}',
            f'maven {{ url = uri("{GOOGLE_URL}")\n content {{ includeGroupByRegex("androidx.*") }} }}',
            f'maven {{ content {{ includeGroup("x") }}\n setUrl("{GOOGLE_URL}") }}',
            'maven("https://maven.google.com") { content { includeGroup("x") } }',
            f'maven {{ url = URI("{GOOGLE_URL}")\n content {{ includeGroup("x") }} }}',
            f'maven(java.net.URI.create("{GOOGLE_URL}")) {{ content {{ includeGroup("x") }} }}',
        ):
            with self.subTest(decl=decl):
                self.assertEqual(self.dep(GOOGLE + decl + "\n" + TAIL), [])

    def test_a_filter_on_another_repository_does_not_cover_the_google_url(self):
        for decl in (
            f'maven("{GOOGLE_URL}")\nmaven("https://example.org/m") {{ content {{ includeGroup("x") }} }}',
            f'maven("{GOOGLE_URL}")\nmaven {{ url = uri("https://example.org/m")\n content {{ includeGroup("x") }} }}',
            f'maven {{ url = uri("{GOOGLE_URL}") }}\nmaven {{ content {{ includeGroup("x") }} }}',
        ):
            with self.subTest(decl=decl):
                self.assertEqual(self.dep(GOOGLE + decl + "\n" + TAIL), UNFILTERED)

    def test_google_url_that_is_not_a_declaration_or_not_code_is_ignored(self):
        for text in (
            f'// maven("{GOOGLE_URL}")\n',
            f'/* maven {{ url = uri("{GOOGLE_URL}") }} */\n',
            f'val s = "maven(\\"{GOOGLE_URL}\\")"\n',
            f'val url = "{GOOGLE_URL}"\n',
            f'maven("https://example.org/{GOOGLE_URL}")\n',
            'maven("https://maven.google.com.example.org/")\n',
            f'`my maven`("{GOOGLE_URL}")\n',
            f'`maven2`("{GOOGLE_URL}")\n',
            f'maven {{ `my url` = uri("{GOOGLE_URL}") }}\n',
            f'println("{GOOGLE_URL}")\n',
        ):
            with self.subTest(text=text):
                self.assertEqual(self.dep(GOOGLE + text + TAIL), [])

    def test_central_urls_before_the_mirror_break_the_order(self):
        for decl in (
            f'maven("{CENTRAL_URL}")',
            'maven("https://repo.maven.apache.org/maven2")',
            'maven("https://repo1.maven.org/maven2/")',
            'maven("http://repo1.maven.org/maven2/")',
            f'maven(url = "{CENTRAL_URL}")',
            f'maven(uri("{CENTRAL_URL}"))',
            f'maven {{ url = uri("{CENTRAL_URL}") }}',
            f'maven {{ setUrl("{CENTRAL_URL}") }}',
            f'maven("""{CENTRAL_URL}""")',
            f'maven {{ url = URI("{CENTRAL_URL}") }}',
            f'maven {{ url = java.net.URI.create("{CENTRAL_URL}") }}',
            f'maven(URI("{CENTRAL_URL}"))',
            f'`maven`("{CENTRAL_URL}")',
            f'maven {{ `url` = `uri`("{CENTRAL_URL}") }}',
            f'`maven` {{ `setUrl`("{CENTRAL_URL}") }}',
        ):
            with self.subTest(decl=decl):
                self.assertEqual(self.dep(GOOGLE + decl + "\n" + TAIL), BEFORE)
                plugin = c.check_settings(settings(plugin_repos=GOOGLE + decl + "\n" + TAIL))
                self.assertEqual(plugin, ["pluginManagement: Maven Central mirror must come before mavenCentral()"])

    def test_central_urls_outside_the_blocks_cannot_be_ordered(self):
        for decl in (
            f'dependencyResolutionManagement.repositories.maven("{CENTRAL_URL}")',
            f'dependencyResolutionManagement.repositories.maven {{ url = uri("{CENTRAL_URL}") }}',
            f'pluginManagement.repositories.maven(url = "{CENTRAL_URL}")',
            f'val central = maven("{CENTRAL_URL}")',
            f'dependencyResolutionManagement.repositories.`maven`("{CENTRAL_URL}")',
            f'`maven` {{ `url` = uri("{CENTRAL_URL}") }}',
            f'maven {{ url = URI("{CENTRAL_URL}") }}',
            'maven("https://repo1.maven.org/maven2")',
        ):
            with self.subTest(decl=decl):
                self.assertEqual(c.check_settings(decl + "\n" + settings()), OUTSIDE_CENTRAL)
                self.assertEqual(c.check_settings(settings() + decl + "\n"), OUTSIDE_CENTRAL)

    def test_central_url_that_is_not_a_declaration_outside_the_blocks_is_ignored(self):
        for text in (f'// maven("{CENTRAL_URL}")\n', f'val s = "{CENTRAL_URL}"\n', f'println("{CENTRAL_URL}")\n', f'val s = "maven(\\"{CENTRAL_URL}\\")"\n'):
            with self.subTest(text=text):
                self.assertEqual(c.check_settings(text + settings()), [])

    def test_central_urls_after_the_mirror_or_not_declared_are_fine(self):
        for decl in (f'maven("{CENTRAL_URL}")\n', f'maven {{ url = uri("{CENTRAL_URL}") }}\n'):
            with self.subTest(decl=decl):
                self.assertEqual(self.dep(GOOGLE + TAIL + decl), [])
        for text in (f'// maven("{CENTRAL_URL}")\n', f'val s = "{CENTRAL_URL}"\n', 'maven("https://repo.maven.apache.org.example.org/maven2/")\n'):
            with self.subTest(text=text):
                self.assertEqual(self.dep(GOOGLE + text + TAIL), [])


class ScriptsNotRead(unittest.TestCase):
    """Issue 272: settings scripts the check does not read (apply(from = ...)) can add repositories, so they fail closed."""

    APPLIED = ["settings.gradle.kts: apply(from = ...) applies a script this check does not read, so its repositories cannot be checked"]

    def test_apply_from_is_flagged(self):
        for stmt in (
            'apply(from = "repos.settings.gradle")',
            'apply(from = file("repos.settings.gradle.kts"))',
            'apply (from = "repos.gradle")',
            'settings.apply(from = "repos.gradle")',
            'gradle.apply(from = "repos.gradle")',
            'apply(to = settings, from = "repos.gradle")',
            'apply(mapOf("from" to "repos.gradle"))',
            'apply { from("repos.gradle") }',
            'apply {\n    from(file("repos.gradle"))\n}',
            'apply(plugin = "x", from = "repos.gradle")',
            '`apply`(from = "repos.gradle")',
            'settings.`apply`(from = "repos.gradle")',
            '`apply` { from("repos.gradle") }',
            'apply {\n    plugin("x")\n    from("repos.gradle")\n}',
            'apply { this.from("repos.gradle") }',
            'apply { name = "y"; from("repos.gradle") }',
            'apply { run { from("repos.gradle") } }',
            'apply { `from`("repos.gradle") }',
            'apply { this.`from`(file("repos.gradle")) }',
            'apply(`from` = "repos.gradle")',
        ):
            with self.subTest(stmt=stmt):
                self.assertEqual(c.check_settings(settings() + stmt + "\n"), self.APPLIED)
                self.assertEqual(c.check_settings(f"{stmt}\n" + settings()), self.APPLIED)

    def test_apply_from_inside_a_block_is_flagged(self):
        self.assertEqual(c.check_settings(with_extra('apply(from = "repos.gradle")')), self.APPLIED)

    def test_apply_that_cannot_add_a_script_is_fine(self):
        for stmt in (
            'apply(plugin = "com.example.plugin")',
            "apply(plugin = libs.plugins.x.get().pluginId)",
            "apply<FooPlugin>()",
            'rootProject.name = "x"\nrootProject.apply { name = "y" }',
            '// apply(from = "repos.gradle")',
            '/* apply { from("repos.gradle") } */',
            'val s = "apply(from = \\"repos.gradle\\")"',
            'val s = """apply(from = "repos.gradle")"""',
            'val reapply = 1\nreapply(from = "x")',
            "val applied = from",
            'rootProject.apply {\n    name = "from"\n    val from = 1\n}',
            'apply { plugin("x") }',
            '`my apply`(from = "repos.gradle")',
            '`apply me`(from = "repos.gradle")',
            'apply { `from me`("repos.gradle") }',
            'apply { `fromage`("repos.gradle") }',
        ):
            with self.subTest(stmt=stmt):
                self.assertEqual(c.check_settings(settings() + stmt + "\n"), [])


class Repo(unittest.TestCase):
    def test_repo_config_passes(self):
        self.assertEqual(c.main(ROOT), 0)


def read(*parts):
    return ROOT.joinpath(*parts).read_text(encoding="utf-8")


def active_lines(text):
    return [ln.strip() for ln in text.splitlines() if ln.strip() and not ln.strip().startswith("#")]


def runs(text, command):
    """True if an active line is exactly the command as a verify.sh `step <name> <cmd>` or a workflow `run: <cmd>`."""
    pattern = re.compile(rf"^(?:step\s+[\w-]+\s+|(?:-\s+)?run:\s+){re.escape(command)}$")
    return any(pattern.match(ln) for ln in active_lines(text))


def job(text, name):
    m = re.search(rf"^  {re.escape(name)}:\n(.*?)(?=^  [A-Za-z][\w-]*:[ \t]*(?:#.*)?$|\Z)", text, re.S | re.M)
    return m.group(1) if m else None


def wiring_problems(verify, ci):
    """Problems with how verify.sh and ci.yml run the check and its tests (both must run in verify.sh even with --fast)."""
    problems = []
    top_level = "\n".join(ln for ln in verify.splitlines() if ln == ln.lstrip())
    for cmd in (CHECK_CMD, TEST_CMD):
        if not runs(top_level, cmd):
            problems.append(f"verify.sh does not run `{cmd}` as a top-level step")
    static = job(ci, "static")
    if static is None:
        return problems + ["ci.yml has no static job"]
    for cmd in (CHECK_CMD, TEST_CMD):
        if not runs(static, cmd):
            problems.append(f"ci.yml static job does not run `{cmd}`")
    if re.search(r"(?m)^\s*(?:-\s+)?if:", static) or "continue-on-error" in static:
        problems.append("ci.yml static job has if: or continue-on-error")
    if re.search(r"(?m)^    permissions:", static) or not re.search(r"(?m)^permissions:\n  contents: read\n(?!  )", ci):
        problems.append("ci.yml permissions must stay contents: read only, with no job-level override on static")
    return problems


GOOD_VERIFY = f"step gradle-repos {CHECK_CMD}\nstep gradle-repos-tests {TEST_CMD}\nif [ x ]; then\n  step unit-tests gradle test\nfi\n"
GOOD_CI = (
    "permissions:\n  contents: read\n\njobs:\n"
    "  static:\n    name: static\n    runs-on: ubuntu-latest\n    steps:\n"
    f"      - name: gradle repos tests\n        run: {TEST_CMD}\n"
    f"      - name: gradle repos\n        run: {CHECK_CMD}\n"
    "  python-lint:\n    name: python-lint\n    runs-on: ubuntu-latest\n    steps:\n      - run: echo hi\n"
)


class Wiring(unittest.TestCase):
    def test_real_wiring_is_complete(self):
        self.assertEqual(wiring_problems(read("scripts", "verify.sh"), read(".github", "workflows", "ci.yml")), [])

    def mutated(self, verify=(), ci=()):
        v, c = GOOD_VERIFY, GOOD_CI
        for old, new in verify:
            self.assertIn(old, v)
            v = v.replace(old, new)
        for old, new in ci:
            self.assertIn(old, c)
            c = c.replace(old, new)
        return wiring_problems(v, c)

    def test_good_synthetic_wiring_passes(self):
        self.assertEqual(wiring_problems(GOOD_VERIFY, GOOD_CI), [])

    def test_check_missing_from_ci(self):
        got = self.mutated(ci=[(f"        run: {CHECK_CMD}", "        run: echo skipped")])
        self.assertEqual(got, [f"ci.yml static job does not run `{CHECK_CMD}`"])

    def test_tests_missing_from_ci(self):
        got = self.mutated(ci=[(f"        run: {TEST_CMD}", "        run: echo skipped")])
        self.assertEqual(got, [f"ci.yml static job does not run `{TEST_CMD}`"])

    def test_check_in_the_wrong_ci_job_does_not_count(self):
        moved = [(f"        run: {CHECK_CMD}\n", ""), ("      - run: echo hi\n", f"      - run: {CHECK_CMD}\n")]
        got = self.mutated(ci=moved)
        self.assertIn(f"ci.yml static job does not run `{CHECK_CMD}`", got)

    def test_commented_out_step_in_ci_does_not_count(self):
        got = self.mutated(ci=[(f"        run: {CHECK_CMD}", f"        # run: {CHECK_CMD}")])
        self.assertIn(f"ci.yml static job does not run `{CHECK_CMD}`", got)

    def test_continue_on_error_is_flagged(self):
        got = self.mutated(ci=[("  static:\n    name: static\n", "  static:\n    name: static\n    continue-on-error: true\n")])
        self.assertIn("ci.yml static job has if: or continue-on-error", got)

    def test_or_true_after_the_check_does_not_count(self):
        got = self.mutated(ci=[(f"        run: {CHECK_CMD}", f"        run: {CHECK_CMD} || true")])
        self.assertEqual(got, [f"ci.yml static job does not run `{CHECK_CMD}`"])

    def test_step_level_if_is_flagged(self):
        got = self.mutated(ci=[(f"        run: {CHECK_CMD}", f"        if: false\n        run: {CHECK_CMD}")])
        self.assertEqual(got, ["ci.yml static job has if: or continue-on-error"])

    def test_step_starting_with_if_is_flagged(self):
        step = f"      - name: gradle repos\n        run: {CHECK_CMD}"
        got = self.mutated(ci=[(step, f"      - if: false\n        name: gradle repos\n        run: {CHECK_CMD}")])
        self.assertEqual(got, ["ci.yml static job has if: or continue-on-error"])

    def test_next_job_key_with_a_comment_still_ends_the_static_job(self):
        moved = [
            (f"      - name: gradle repos\n        run: {CHECK_CMD}\n", ""),
            ("  python-lint:\n", "  python-lint: # lint\n"),
            ("      - run: echo hi\n", f"      - run: {CHECK_CMD}\n"),
        ]
        self.assertEqual(self.mutated(ci=moved), [f"ci.yml static job does not run `{CHECK_CMD}`"])

    def test_job_level_permissions_on_static_are_flagged(self):
        got = self.mutated(ci=[("  static:\n    name: static\n", "  static:\n    name: static\n    permissions:\n      contents: write\n")])
        self.assertTrue(any("permissions" in p for p in got), got)

    def test_wider_top_level_permissions_are_flagged(self):
        got = self.mutated(ci=[("permissions:\n  contents: read\n", "permissions:\n  contents: read\n  issues: write\n")])
        self.assertTrue(any("permissions" in p for p in got), got)

    def test_check_missing_from_verify(self):
        got = self.mutated(verify=[(f"step gradle-repos {CHECK_CMD}", "")])
        self.assertEqual(got, [f"verify.sh does not run `{CHECK_CMD}` as a top-level step"])

    def test_check_moved_into_the_fast_branch_is_flagged(self):
        got = self.mutated(verify=[(f"step gradle-repos {CHECK_CMD}", f"  step gradle-repos {CHECK_CMD}")])
        self.assertEqual(got, [f"verify.sh does not run `{CHECK_CMD}` as a top-level step"])

    def test_tests_missing_from_verify(self):
        got = self.mutated(verify=[(f"step gradle-repos-tests {TEST_CMD}", "")])
        self.assertEqual(got, [f"verify.sh does not run `{TEST_CMD}` as a top-level step"])


def ignore_line(name):
    return f'      - dependency-name: "{name}"\n'


# The version-scoped PIT ignore of the real file: new entries are added below it.
PIT_IGNORE = ignore_line("org.pitest:pitest-command-line") + '        versions: [">1.22.1"]\n'
STUB = '"com.google.re2j:re2j:1.6",\n'  # a line of the 17-artifact list in the licence gate
UNLISTED = "must ignore {} (licence gate test data"
DECLARED = "ignores {}, a dependency the build declares"
STALE = "ignores {}, which is not licence gate test data"


class LicenceGateData(RepoCopy):
    """M2-179 (#1180): the coordinates in testLicenseeGate are test input, so Dependabot must ignore exactly those the build does
    not declare as dependencies (a declared one keeps its updates).

    trace: M2-179
    """

    def add_ignore(self, entry):
        self.edit(DEPENDABOT, PIT_IGNORE, PIT_IGNORE + entry)

    def test_each_false_update_of_the_issue_needs_its_ignore(self):
        real = (self.root / DEPENDABOT).read_text(encoding="utf-8")
        for name in (  # the pull requests 702, 703 and 705
            "com.google.android.play:core-common",
            "com.google.android.gms:play-services-auth",
            "com.google.android.gms:play-services-identity-credentials",
        ):
            with self.subTest(name=name):
                (self.root / DEPENDABOT).write_text(real, encoding="utf-8")
                self.edit(DEPENDABOT, ignore_line(name), "")
                self.assert_fails(UNLISTED.format(name))

    def test_new_test_data_needs_an_ignore(self):
        self.edit("build.gradle.kts", STUB, STUB + '                "com.example:new-stub:1.0-alpha01",\n')
        self.assert_fails(UNLISTED.format("com.example:new-stub"))

    def test_an_ignore_scoped_to_versions_does_not_cover_test_data(self):
        name = "com.google.re2j:re2j"
        self.edit(DEPENDABOT, ignore_line(name), ignore_line(name) + '        versions: [">1.6"]\n')
        self.assert_fails(UNLISTED.format(name))

    def test_a_stale_ignore_is_flagged(self):
        for name in ("com.example:gone", "com.google.android.gms:*"):
            with self.subTest(name=name):
                self.add_ignore(ignore_line(name))
                self.assert_fails(STALE.format(name))
                self.edit(DEPENDABOT, ignore_line(name), "")

    def test_ignoring_a_declared_test_data_name_is_flagged(self):
        name = "com.google.android.libraries.identity.googleid:googleid"  # it has its own version in the catalog
        self.add_ignore(ignore_line(name))
        self.assert_fails(DECLARED.format(name))

    def test_a_catalog_entry_without_a_version_does_not_keep_a_name_off_the_list(self):
        # firebase-auth takes its version from the BoM, so the only versions Dependabot can rewrite are the test literals.
        name = "com.google.firebase:firebase-auth"
        path = self.root / DEPENDABOT
        path.write_text(path.read_text(encoding="utf-8").replace(ignore_line(name), ""), encoding="utf-8")
        self.assert_fails(UNLISTED.format(name))

    def test_test_data_that_becomes_a_dependency_must_leave_the_list(self):
        catalog = (self.root / CATALOG).read_text(encoding="utf-8")
        for entry in (
            'module = "com.google.re2j:re2j", version = "1.6"',
            'group = "com.google.re2j", name = "re2j", version = "1.6"',
            None,  # the string form
        ):
            with self.subTest(entry=entry):
                (self.root / CATALOG).write_text(catalog, encoding="utf-8")
                value = f"{{ {entry} }}" if entry else '"com.google.re2j:re2j:1.6"'
                self.edit(CATALOG, "[libraries]\n", f"[libraries]\nre2j = {value}\n")
                self.assert_fails(DECLARED.format("com.google.re2j:re2j"))

    def test_a_coordinate_written_in_a_build_file_is_a_declared_dependency(self):
        line = 'dependencies { implementation("com.google.re2j:re2j:1.6") }\n'
        for rel in ("app/build.gradle.kts", "core/data/build.gradle", "build.gradle.kts", "build-logic/src/main/kotlin/P.kt"):
            with self.subTest(rel=rel):
                path = self.root / rel
                before = path.read_text(encoding="utf-8") if path.is_file() else None
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text((before or "") + line, encoding="utf-8")
                self.assert_fails(DECLARED.format("com.google.re2j:re2j"))
                if before is None:
                    path.unlink()
                else:
                    path.write_text(before, encoding="utf-8")

    def test_comments_and_build_output_declare_nothing(self):
        line = 'implementation("com.google.re2j:re2j:1.6")\n'
        (self.root / "app" / "build" / "generated").mkdir(parents=True)
        (self.root / "app" / "build" / "generated" / "x.gradle.kts").write_text(line, encoding="utf-8")
        (self.root / "app" / "build.gradle.kts").write_text("// " + line, encoding="utf-8")
        for rel in ("app/Sample.kt", "node_modules/x.gradle", ".claude/worktrees/build.gradle.kts"):
            (self.root / rel).parent.mkdir(parents=True, exist_ok=True)
            (self.root / rel).write_text(line, encoding="utf-8")
        self.assertEqual(self.run_main(), (0, ""))

    def test_a_gate_without_test_data_is_flagged(self):
        # Not vacuous: a renamed or moved gate must not leave the list unchecked.
        self.edit("build.gradle.kts", "val testLicenseeGate =", "val licenceCases =")
        self.assert_fails("build.gradle.kts: no licence gate test data")

    def test_a_missing_or_unreadable_dependabot_file_is_flagged(self):
        path = self.root / DEPENDABOT
        for text in (
            None,
            "updates: [",
            "version: 2\nupdates:\n  - package-ecosystem: npm\n    directory: /\n",
            "version: 2\nupdates:\n  - package-ecosystem: gradle\n    directory: /build-logic\n",
        ):
            with self.subTest(text=text):
                if text is None:
                    path.unlink()
                else:
                    path.write_text(text, encoding="utf-8")
                self.assert_fails(".github/dependabot.yml: no gradle updates for / that can be read")


if __name__ == "__main__":
    unittest.main()
