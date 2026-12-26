"""Tests for scripts/build_site.py (M1-170, owner decision 7301712027 on #475): builds the static site that the Pages workflow deploys to
tally.bjarkebjarke.dk: the committed site/ folder as it is (dotfiles included, so a later .well-known/assetlinks.json is served) plus
the en and da privacy pages rendered from docs/privacy/*.md (one source, no hand copies). Run: python3 -I scripts/test_build_site.py"""

import os
import re
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Callable
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import build_site as b  # noqa: E402  # justified: must follow the sys.path insert above
import trace_check  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "build_site.py"
# The words of app/src/test/.../DanishWordingTest.kt (U-07): an item is a "ting", one becomes a member ("bliv medlem").
# The verb "varer" (to last) is caught too: word such a text differently.
DECIDED_AGAINST = re.compile(r"\b(vare(n|r|rne)?s?|varenavn\w*|vareliste\w*|deltag\w*)\b", re.IGNORECASE)
EXTERNAL = re.compile(r"https?://|//[\w.-]+\.\w|<script|<link|<img|<iframe|@import|url\(|\bsrc=", re.IGNORECASE)


def danish_texts(html: str) -> list[str]:
    """The Danish parts of a page of site/: every lang="da" section."""
    return re.findall(r'<section lang="da">(.*?)</section>', html, re.DOTALL)


def tree(root: str | Path) -> list[str]:
    return sorted(str(p.relative_to(root)) for p in Path(root).rglob("*") if p.is_file())


class Markdown(unittest.TestCase):
    def test_headings_paragraphs_and_quotes(self) -> None:
        html = b.render_markdown("# Title\n\nfirst line\nsecond line\n\n## Part\n\n> quoted\n> text\n")
        self.assertEqual(html, "<h1>Title</h1>\n<p>first line second line</p>\n<h2>Part</h2>\n<blockquote><p>quoted text</p></blockquote>\n")

    def test_bullet_lists_with_continuation_lines(self) -> None:
        html = b.render_markdown("- one\n  more of one\n- two\n\nafter\n")
        self.assertEqual(html, "<ul>\n<li>one more of one</li>\n<li>two</li>\n</ul>\n<p>after</p>\n")

    def test_inline_styles_and_code(self) -> None:
        self.assertEqual(b.render_inline("**bold** and *it* and _it2_"), "<strong>bold</strong> and <em>it</em> and <em>it2</em>")
        self.assertEqual(b.render_inline("`a*b*c` and `x_y_z`"), "<code>a*b*c</code> and <code>x_y_z</code>")
        self.assertEqual(b.render_inline("_Draft of `[date]`._"), "<em>Draft of <code>[date]</code>.</em>")
        self.assertEqual(b.render_inline('say "it" now'), "say &quot;it&quot; now")

    def test_a_wrapped_line_that_starts_like_a_numbered_item_is_text(self) -> None:
        self.assertEqual(b.render_markdown("- see section\n  7) are pages\n"), "<ul>\n<li>see section 7) are pages</li>\n</ul>\n")

    def test_a_code_span_may_wrap_lines(self) -> None:
        html = b.render_markdown("- `[To confirm: one\n  two]` end\n")
        self.assertEqual(html, "<ul>\n<li><code>[To confirm: one two]</code> end</li>\n</ul>\n")

    def test_html_and_entities_in_the_source_are_refused_outside_code_spans(self) -> None:
        for text in ("<script>alert(1)</script>", "**<img src=x onerror=y>**", "- <i>x</i>", "> <u>", "a & b", "R&D"):
            with self.subTest(text), self.assertRaises(b.SiteError):
                b.render_markdown(text + "\n")
        self.assertEqual(b.render_markdown("`<b>` and `a & b`\n"), "<p><code>&lt;b&gt;</code> and <code>a &amp; b</code></p>\n")

    def test_syntax_the_renderer_does_not_know_fails_the_build(self) -> None:
        # Silent garbage on a public privacy page is worse than a red check: extend the renderer (and these tests) first.
        for text in (
            "| a | b |\n|---|---|\n",
            "```\ncode\n```\n",
            "1. one\n",
            "* one\n",
            "+ one\n",
            "---\n",
            "![x](y)\n",
            "see [x](https://e.org)\n",
            "#### deep\n",
            "#no space\n",
            "- a\n  - nested\n",
            "\tindented\n",
            "    code block\n",
            "title\n=====\n",
            "- a\nlazy line\n",
            "a\x00b\n",
            # R1-01 (round 1 of #488): reference links, footnotes, quote contents, crossing emphasis, indents of 1 to 3 spaces,
            # backslash escapes and closing hashes must fail too
            "see [the policy][1]\n\n[1]: https://e.example\n",
            "[1]: https://e.example\n",
            "   [x]: y\n",
            "Text[^1]\n",
            "[^1]: note\n",
            "> > nested\n",
            "> # head\n",
            "> - item\n",
            "> 1. one\n",
            "> ```\n",
            "> | a |\n",
            "***x***\n",
            "**a *b** c*\n",
            "*a _b* c_\n",
            "  1. indented numbered\n",
            "   2) indented numbered\n",
            " # spaced heading\n",
            "   ## spaced\n",
            "- a\n  1. one\n",
            "a \\*literal\\* star\n",
            "a\\\nb\n",
            "## Title ##\n",
            "## Title #\n",
            # R2-01 (round 2 of #488): a block marker on a continuation line, leading spaces outside a list item, a lazy quote line,
            # `__`, autolinks and entities
            "- a\n  > q\n",
            "- a\n    1. x\n",
            "- a\n    # h\n",
            "- a\n  ===\n",
            "- a\n  ```\n",
            "- a\n  - b\n",
            "- a\n  + b\n",
            "   > quoted\n",
            "title\n  ===\n",
            " one leading space\n",
            "para\n continued\n",
            "> a quote\nthat wraps\n",
            ">     code\n",
            "__bold__\n",
            "a __b__ c\n",
            "Contact <privacy@example.org>\n",
            "<https://e.org>\n",
            "<mailto:x@y.z>\n",
            "&amp;\n",
            "&copy;\n",
            "&#169;\n",
            "&#x41;\n",
            # R3-01 (round 3 of #488): the first line of a list item, setext dashes, empty headings and quote lines, a hard break,
            # spaced or leftover markers, a double backtick and other line separators
            "- > q\n",
            "- # h\n",
            "- - b\n",
            "- 1. x\n",
            "-     code\n",
            "- ***\n",
            "- ```\n",
            "-\n",
            "- \n",
            "title\n--\n",
            "title\n-\n",
            "> a\n> --\n",
            "- a\n  --\n",
            "#\n",
            "##\n",
            "# #\n",
            ">\n",
            "> a\n>\n> b\n",
            "a  \nb\n",
            "- a  \n  b\n",
            "2 ** 3 and 4 ** 5\n",
            "** a **\n",
            "``a`b``\n",
            "a*b*c\n",
            "snake_case_name\n",
            "a `b\n",
            "a\u2028# b\n",
            "a\x0c# b\n",
            "a\x85b\n",
            "a\rb\n",
            # R4-01 and R4-02 (round 4 of #488, narrowed by the escalation ruling 7312883074): a bare number marker, spaced rules, closing
            # hashes before trailing spaces, a pipe or a tilde outside a code span, double-backtick code spans
            "1.\n",
            "2)\n",
            "1. \n",
            "- 1.\n",
            "- 2026.\n",
            "> 1.\n",
            "-- -\n",
            "--- -\n",
            "-- --\n",
            "title\n-- -\n",
            "> a\n> -- -\n",
            "- a\n  -- -\n",
            "## Title ## \n",
            "# Title # \n",
            "a | b\n--- | ---\nc | d\n",
            "~~gone~~\n",
            "a ~ b\n",
            "`a``b`\n",
        ):
            with self.subTest(text), self.assertRaises(b.SiteError):
                b.render_markdown(text)

    def test_the_status_line_and_placeholders_are_kept_as_text(self) -> None:
        html = b.render_markdown("Status: working draft; not owner-approved (see issue #15)\n\nText in `[square brackets]` is a placeholder.\n")
        self.assertIn("Status: working draft; not owner-approved (see issue #15)", html)
        self.assertIn("<code>[square brackets]</code>", html)


class Property(unittest.TestCase):
    def test_a_special_character_in_any_position_renders_known_markup_or_fails(self) -> None:
        # Never literal markup in the output: whatever is not a generated tag or a code span holds none of * _ ` [ ] \\ < >.
        generated = re.compile(r"<code>.*?</code>|</?(?:p|h[1-3]|ul|li|blockquote|strong|em)>|&(?:quot|#x27);")
        positions = (
            "{c}x",
            "x{c}",
            "x{c}y",
            "x {c} y",
            "{c}{c}x{c}{c}",
            "**{c}**",
            "*{c}*",
            "_{c}_",
            "`{c}`",
            "**x{c}**",
            "*x {c}*",
            "- {c}x",
            "- x{c}",
            "- x\n  {c}y",
            "- x\n  y{c}",
            "> {c}x",
            "> x{c}",
            "> x\n> {c}y",
            "## {c}x",
            "## x{c}",
            "x\n{c}y",
            "x\ny{c}",
            "x\n\n{c}x",
        )
        for c in "*_`[]<>&#\\|~-+=!:.()\"' \t\x0c\x85\u2028":
            for pos in positions:
                src = pos.replace("{c}", c) + "\n"
                try:
                    out = b.render_markdown(src)
                except b.SiteError:
                    continue
                self.assertNotRegex(generated.sub("", out), r"[*_`\[\]\\<>&]", (src, out))


class Build(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        t = Path(self.tmp.name)
        self.site, self.privacy, self.out = t / "site", t / "privacy", t / "out"
        (self.site / ".well-known").mkdir(parents=True)
        (self.site / "index.html").write_text("<!doctype html><title>x</title>\n")
        (self.site / ".nojekyll").write_text("")
        (self.site / ".well-known" / "assetlinks.json").write_text('[{"k": 1}]\n')
        self.privacy.mkdir()
        (self.privacy / "privacy-en.md").write_text("# Privacy in Tally\n\n## 1. Who\n\nText.\n")
        (self.privacy / "privacy-da.md").write_text("# Privatliv i Tally\n\n## 1. Hvem\n\nTekst.\n")

    def build(self) -> list[str]:
        return b.build(self.out, self.site, self.privacy)

    def test_the_site_folder_is_copied_dotfiles_and_well_known_included(self) -> None:
        self.build()
        self.assertEqual(tree(self.out), [".nojekyll", ".well-known/assetlinks.json", "index.html", "privacy/da/index.html", "privacy/en/index.html"])
        self.assertEqual((self.out / ".well-known" / "assetlinks.json").read_bytes(), (self.site / ".well-known" / "assetlinks.json").read_bytes())

    def test_the_privacy_pages_come_from_the_markdown_with_the_right_language(self) -> None:
        self.build()
        en, da = (self.out / "privacy" / lang / "index.html" for lang in ("en", "da"))
        self.assertIn('<html lang="en">', en.read_text())
        self.assertIn("<title>Privacy in Tally</title>", en.read_text())
        self.assertIn("<h2>1. Who</h2>", en.read_text())
        self.assertIn('<html lang="da">', da.read_text())
        self.assertIn("<title>Privatliv i Tally</title>", da.read_text())
        self.assertIn("<h2>1. Hvem</h2>", da.read_text())

    def test_each_privacy_page_links_to_the_other_language_and_home(self) -> None:
        self.build()
        self.assertIn('href="../da/"', (self.out / "privacy" / "en" / "index.html").read_text())
        self.assertIn('href="../en/"', (self.out / "privacy" / "da" / "index.html").read_text())
        for lang in ("en", "da"):
            self.assertIn('href="../../"', (self.out / "privacy" / lang / "index.html").read_text())

    def test_a_committed_privacy_page_in_the_site_folder_is_refused(self) -> None:
        # One source of truth: a hand copy would silently shadow or fork the rendered text.
        (self.site / "privacy" / "en").mkdir(parents=True)
        (self.site / "privacy" / "en" / "index.html").write_text("copy")
        with self.assertRaisesRegex(b.SiteError, "privacy"):
            self.build()

    def test_a_missing_or_empty_privacy_source_fails(self) -> None:
        (self.privacy / "privacy-da.md").unlink()
        with self.assertRaises(b.SiteError):
            self.build()
        (self.privacy / "privacy-da.md").write_text("\n")
        with self.assertRaises(b.SiteError):
            self.build()
        self.assertFalse(self.out.exists() and any(self.out.iterdir()), "a failed build leaves no half-written site")

    def test_a_missing_index_fails(self) -> None:
        (self.site / "index.html").unlink()
        with self.assertRaisesRegex(b.SiteError, "index.html"):
            self.build()

    def test_the_output_folder_must_be_new_or_empty_and_outside_the_sources(self) -> None:
        self.out.mkdir()
        (self.out / "old.txt").write_text("x")
        with self.assertRaisesRegex(b.SiteError, "not empty"):
            self.build()
        for bad in (self.site, self.site / "sub", self.privacy):
            with self.subTest(bad), self.assertRaisesRegex(b.SiteError, "inside"):
                b.build(bad, self.site, self.privacy)

    def test_a_symlink_in_the_site_folder_is_refused(self) -> None:
        # The Pages archive dereferences links: one to a file outside the folder would publish that file.
        makes: tuple[Callable[[], None], ...] = (
            lambda: os.symlink("/etc/hostname", self.site / "leak.txt"),
            lambda: os.symlink("/etc", self.site / "d"),
        )
        for make in makes:
            make()
            with self.subTest(tree(self.site)), self.assertRaisesRegex(b.SiteError, "symlink"):
                self.build()
            (self.site / "leak.txt").unlink(missing_ok=True)
            (self.site / "d").unlink(missing_ok=True)

    def test_the_git_folders_are_never_published(self) -> None:
        (self.site / ".git").mkdir()
        (self.site / ".git" / "config").write_text("x")
        self.build()
        self.assertNotIn(".git/config", tree(self.out))


class RealSite(unittest.TestCase):
    tmp: tempfile.TemporaryDirectory[str]
    out: Path

    @classmethod
    def setUpClass(cls) -> None:
        cls.tmp = tempfile.TemporaryDirectory()
        cls.out = Path(cls.tmp.name) / "site"
        b.build(cls.out)

    @classmethod
    def tearDownClass(cls) -> None:
        cls.tmp.cleanup()

    def page(self, *parts: str) -> str:
        return (self.out.joinpath(*parts)).read_text(encoding="utf-8")

    def test_the_site_serves_the_index_the_privacy_pages_and_no_jekyll(self) -> None:
        files = tree(self.out)
        for want in ("index.html", ".nojekyll", "privacy/en/index.html", "privacy/da/index.html"):
            self.assertIn(want, files)
        self.assertFalse([f for f in files if f.endswith(".md")], "no markdown source is published")

    def test_the_site_folder_holds_no_hand_copy_of_the_privacy_text(self) -> None:
        self.assertFalse((ROOT / "site" / "privacy").exists())
        for p in (ROOT / "site").rglob("*"):
            self.assertNotIn("privacy-", p.name)

    def test_the_index_is_a_bilingual_placeholder_with_links_to_both_privacy_pages(self) -> None:
        index = self.page("index.html")
        self.assertIn('lang="en"', index)
        self.assertIn('lang="da"', index)
        self.assertIn('href="privacy/en/"', index)
        self.assertIn('href="privacy/da/"', index)
        self.assertIn("Tally", index)

    def test_no_page_loads_anything_external_or_runs_a_script(self) -> None:
        for p in self.out.rglob("*.html"):
            with self.subTest(p.relative_to(self.out)):
                self.assertIsNone(EXTERNAL.search(p.read_text(encoding="utf-8")), EXTERNAL.search(p.read_text(encoding="utf-8")))

    def test_every_page_is_valid_enough_to_render(self) -> None:
        for p in self.out.rglob("*.html"):
            text = p.read_text(encoding="utf-8")
            with self.subTest(p.relative_to(self.out)):
                self.assertTrue(text.startswith("<!doctype html>"))
                self.assertRegex(text, r'<html lang="(en|da)">')
                self.assertIn('<meta charset="utf-8">', text)
                self.assertIn('name="viewport"', text)
                self.assertRegex(text, r"<title>[^<]+</title>")

    def test_the_two_privacy_pages_have_the_same_sections_as_their_sources(self) -> None:
        counts = {}
        for lang in ("en", "da"):
            source = (ROOT / "docs" / "privacy" / f"privacy-{lang}.md").read_text(encoding="utf-8")
            html = self.page("privacy", lang, "index.html")
            counts[lang] = html.count("<h2>")
            self.assertEqual(counts[lang], len(re.findall(r"^## ", source, re.MULTILINE)))
            self.assertEqual(html.count("<h1>"), 1)
        self.assertEqual(counts["en"], counts["da"], "the English and Danish texts keep the same sections")

    def test_the_approved_note_reaches_the_page_and_no_draft_wording_is_left(self) -> None:
        # The text is published exactly as written; nothing is dropped or reworded.
        en = self.page("privacy", "en", "index.html")
        da = self.page("privacy", "da", "index.html")
        self.assertIn("Approved by the owner", en)
        self.assertIn("Godkendt af ejeren", da)
        for text, phrases in (
            (en, ("Draft for the owner to approve", "Draft of", "[host, once decided]")),
            (da, ("Udkast, som ejeren skal godkende", "Udkast pr.", "[udbyder, når den er valgt]")),
        ):
            for phrase in phrases:
                self.assertNotIn(phrase, text)

    def test_the_privacy_pages_name_the_host_and_list_themselves_among_its_pages(self) -> None:
        en_pattern = r"<strong>GitHub Pages</strong>[\s\S]*?invite links, the deletion page and this privacy text"
        da_pattern = r"<strong>GitHub Pages</strong>[\s\S]*?invitationslinks, siden til sletning og denne privatlivstekst"
        self.assertRegex(self.page("privacy", "en", "index.html"), en_pattern)
        self.assertRegex(self.page("privacy", "da", "index.html"), da_pattern)


class InviteAndDeletionPages(unittest.TestCase):
    """M1-20.4: /invite/<code> must resolve on GitHub Pages (no wildcard paths), so the 404 page carries the invite text."""

    tmp: tempfile.TemporaryDirectory[str]
    out: Path

    @classmethod
    def setUpClass(cls) -> None:
        cls.tmp = tempfile.TemporaryDirectory()
        cls.out = Path(cls.tmp.name) / "site"
        b.build(cls.out)

    @classmethod
    def tearDownClass(cls) -> None:
        cls.tmp.cleanup()

    def page(self, *parts: str) -> str:
        return self.out.joinpath(*parts).read_text(encoding="utf-8")

    def both_languages(self, text: str) -> None:
        self.assertIn('lang="en"', text)
        self.assertIn('lang="da"', text)

    def test_the_invite_page_and_the_404_fallback_are_published_in_both_languages(self) -> None:
        files = tree(self.out)
        for want in ("invite/index.html", "404.html", "delete-account/index.html"):
            self.assertIn(want, files)
        for name in (("invite", "index.html"), ("404.html",)):
            with self.subTest(name):
                text = self.page(*name)
                self.both_languages(text)
                self.assertIn("install Tally", text)
                self.assertIn("installere Tally", text)

    def test_the_404_fallback_uses_root_relative_links_only(self) -> None:
        # /invite/<code> is served by 404.html at any depth, so a relative link would break there.
        text = self.page("404.html")
        hrefs = re.findall(r'href="([^"]*)"', text)
        self.assertTrue(hrefs)
        for h in hrefs:
            self.assertTrue(h.startswith("/") or h.startswith("mailto:"), h)
        self.assertNotRegex(text, r'href="\.')

    def test_the_404_fallback_also_says_a_wrong_address_was_opened(self) -> None:
        text = self.page("404.html")
        self.assertIn("not found", text.lower())
        self.assertIn("ikke fundet", text.lower())

    def test_the_invite_page_does_not_claim_to_know_the_household(self) -> None:
        # The page is one static file (no script, so it cannot read the code) and must not claim to know the household's name.
        for name in (("invite", "index.html"), ("404.html",)):
            self.assertNotIn("household name", self.page(*name).lower())

    def test_the_deletion_page_explains_the_app_route_and_the_email_route_in_both_languages(self) -> None:
        text = self.page("delete-account", "index.html")
        self.both_languages(text)
        self.assertIn("Delete account", text)
        self.assertIn("Slet konto", text)
        self.assertIn("mailto:tally@bjarkebjarke.dk", text)
        self.assertIn('href="../privacy/en/"', text)
        self.assertIn('href="../privacy/da/"', text)

    @staticmethod
    def names_email_code(page: str, lang: str) -> bool:
        """True when the page's `lang` section says an email request waits for a code sent to the account's address."""
        section = re.search(rf'<section lang="{lang}">(.*?)</section>', page, re.DOTALL)
        assert section, lang
        return {"en": "one-time code", "da": "engangskode"}[lang] in section[1]

    # trace: M2-122
    def test_the_deletion_page_says_an_email_request_waits_for_the_one_time_code(self) -> None:
        text = self.page("delete-account", "index.html")
        for lang in ("en", "da"):
            with self.subTest(lang):
                self.assertTrue(self.names_email_code(text, lang))

    def test_the_one_time_code_check_fails_for_a_section_without_it(self) -> None:
        page = '<section lang="en"><p>write to us</p></section><section lang="da"><p>skriv til os</p></section>'
        self.assertFalse(self.names_email_code(page, "en"))
        self.assertFalse(self.names_email_code(page, "da"))

    def account_title(self, lang: str) -> str:
        folder = "values" if lang == "en" else "values-da"
        text = (ROOT / "app" / "src" / "main" / "res" / folder / "strings.xml").read_text(encoding="utf-8")
        found = re.search(r'<string name="account_title">([^<]+)</string>', text)
        assert found, folder
        return found[1]

    @staticmethod
    def names_account(page: str, lang: str, label: str) -> bool:
        """True when the page's `lang` section tells the reader to open **label** (the Account screen's title)."""
        section = re.search(rf'<section lang="{lang}">(.*?)</section>', page, re.DOTALL)
        assert section, lang
        return f"<strong>{label}</strong>" in section[1]

    def test_the_deletion_page_names_the_account_screen_as_the_app_does(self) -> None:
        # M1-32 (the in-app delete button) is not built yet; its own label must be tied to the page the same way when it is.
        text = self.page("delete-account", "index.html")
        for lang in ("en", "da"):
            with self.subTest(lang):
                self.assertTrue(self.names_account(text, lang, self.account_title(lang)))

    def delete_label(self, lang: str) -> str | None:
        folder = "values" if lang == "en" else "values-da"
        text = (ROOT / "app" / "src" / "main" / "res" / folder / "strings.xml").read_text(encoding="utf-8")
        found = re.search(r'<string name="account_delete">([^<]+)</string>', text)
        return found[1] if found else None

    def test_the_deletion_page_names_the_delete_button_as_the_app_does(self) -> None:
        # M1-32.6 (M1-20.4 R1-03): the page's button label is the app's, so the page and the screen cannot drift apart.
        text = self.page("delete-account", "index.html")
        for lang in ("en", "da"):
            with self.subTest(lang):
                label = self.delete_label(lang)
                self.assertIsNotNone(label)
                assert label is not None  # narrows the type for mypy
                self.assertTrue(self.names_account(text, lang, label))

    def test_the_account_label_check_fails_for_a_different_label(self) -> None:
        text = self.page("delete-account", "index.html")
        self.assertFalse(self.names_account(text, "en", "Profile"))
        self.assertFalse(self.names_account(text, "da", "Profil"))

    def test_the_deletion_address_is_the_one_the_privacy_text_names(self) -> None:
        for lang in ("en", "da"):
            with self.subTest(lang):
                source = (ROOT / "docs" / "privacy" / f"privacy-{lang}.md").read_text(encoding="utf-8")
                self.assertIn("tally.bjarkebjarke.dk/delete-account/", source)
                self.assertNotIn("address of the page, once decided", source)
                self.assertNotIn("sidens adresse, når den er besluttet", " ".join(source.split()))
                self.assertNotIn("deletion page is decided", " ".join(source.split()))
                self.assertNotIn("siden til sletning er besluttet", " ".join(source.split()))

    def test_the_no_assetlinks_test_names_the_row_that_replaces_it(self) -> None:
        # R1-01: the absence test must be replaced by the row that adds the file; the row id keeps that from being lost.
        tasks = trace_check.task_text(ROOT)
        self.assertIn('id = "MO-02"', tasks)
        self.assertRegex(tasks, r'(?s)id = "MO-02"(?:(?!\[\[task\]\]).)*depends_on = \[[^\]]*"MO-O13"')

    def test_the_index_links_to_the_deletion_page(self) -> None:
        index = self.page("index.html")
        self.assertIn('href="delete-account/"', index)

    def test_assetlinks_lists_the_play_app_signing_keys(self) -> None:
        # MO-02, PLAN decision B: the Play app signing key (classical and post-quantum, #683) is the first release key.
        # MO-05 R1-02: Play signs installs with the key's deployment certificate (deployment_cert.der, #695 7520780779), which
        # App Links verification must find; the two hybrid certificates stay listed (keep all three, #695 7520780779).
        import json

        path = ROOT / "site" / ".well-known" / "assetlinks.json"
        self.assertTrue(path.exists())
        data = json.loads(path.read_text(encoding="utf-8"))
        self.assertEqual(len(data), 1)
        self.assertEqual(data[0]["relation"], ["delegate_permission/common.handle_all_urls"])
        target = data[0]["target"]
        self.assertEqual(target["namespace"], "android_app")
        self.assertEqual(target["package_name"], "dk.bjarkebjarke.tally")
        fingerprints = target["sha256_cert_fingerprints"]
        self.assertEqual(
            fingerprints,
            [
                "77:03:3F:78:86:5B:7D:28:18:2D:A1:64:6F:8A:6F:BC:0D:DA:6C:1D:0C:E0:5D:35:59:70:4C:F9:43:DE:85:0F",
                "CB:65:0A:EB:01:BC:34:C0:E2:2C:6C:25:64:BB:04:F5:97:EC:19:40:B1:B6:6A:EB:3D:B6:49:95:41:3B:B1:0D",
                "5F:81:B6:E1:55:4E:37:64:5F:B9:33:8A:32:42:DF:73:39:52:04:C0:FC:CB:07:FB:51:46:83:18:FA:D8:80:3D",
            ],
        )
        for fp in fingerprints:
            self.assertRegex(fp, r"^([0-9A-F]{2}:){31}[0-9A-F]{2}$")
        self.assertEqual(len(set(fingerprints)), len(fingerprints))

    def test_assetlinks_is_served_by_the_build(self) -> None:
        out = Path(self.tmp.name) / "real-out"
        b.build(out, ROOT / "site", ROOT / "docs" / "privacy")
        self.assertEqual((out / ".well-known" / "assetlinks.json").read_bytes(), (ROOT / "site" / ".well-known" / "assetlinks.json").read_bytes())

    def test_the_pages_are_script_free_and_external_free(self) -> None:
        for rel in ("invite/index.html", "404.html", "delete-account/index.html"):
            text = self.page(*rel.split("/"))
            with self.subTest(rel):
                self.assertIsNone(EXTERNAL.search(text), EXTERNAL.search(text))


class Command(unittest.TestCase):
    def run_cli(self, *args: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run([sys.executable, "-I", str(SCRIPT), *args], capture_output=True, text=True, cwd=tempfile.gettempdir(), check=False)

    def test_the_command_writes_the_site_and_says_so_in_one_line(self) -> None:
        with tempfile.TemporaryDirectory() as d:
            r = self.run_cli("--out", str(Path(d) / "site"))
            self.assertEqual(r.returncode, 0, r.stderr)
            self.assertEqual(len(r.stdout.strip().splitlines()), 1)
            self.assertTrue((Path(d) / "site" / "privacy" / "da" / "index.html").is_file())

    def test_a_failed_build_exits_1_with_one_line_on_stderr(self) -> None:
        with tempfile.TemporaryDirectory() as d:
            (Path(d) / "x").write_text("x")
            r = self.run_cli("--out", d)
            self.assertEqual(r.returncode, 1)
            self.assertTrue(r.stderr.startswith("build_site: "), r.stderr)
            self.assertEqual(r.stdout, "")

    def test_bad_arguments_exit_2(self) -> None:
        for args in ((), ("--out",), ("--out", "a", "b"), ("--other", "x")):
            with self.subTest(args):
                self.assertEqual(self.run_cli(*args).returncode, 2)


class DanishWording(unittest.TestCase):
    # trace: M2-131.1
    def test_no_danish_text_under_site_uses_a_word_that_was_decided_against(self) -> None:
        texts = {str(p.relative_to(ROOT)): danish_texts(p.read_text(encoding="utf-8")) for p in sorted((ROOT / "site").rglob("*.html"))}
        for name, found in texts.items():
            # every Danish part is a section this test reads, so none is skipped silently
            self.assertEqual((ROOT / name).read_text(encoding="utf-8").count('lang="da"'), len(found), name)
        self.assertGreaterEqual(len([t for found in texts.values() for t in found]), 4)
        self.assertEqual([], [name for name, found in texts.items() if any(map(DECIDED_AGAINST.search, found))])

    def test_the_rule_catches_the_old_wording_in_danish_sections_only(self) -> None:
        for text in ("For at deltage skal du installere Tally", "Gem dine varer", "Deltag i en husstand", "Varens navn", "Vareliste"):
            self.assertRegex(text, DECIDED_AGAINST)
        for text in ("For at blive medlem", "Din konto og dine ting", "Det kan være svært", "Varighed"):
            self.assertNotRegex(text, DECIDED_AGAINST)
        self.assertEqual(["<p>to</p>"], danish_texts('<section lang="en">deltag</section><section lang="da"><p>to</p></section>'))


if __name__ == "__main__":
    unittest.main()
