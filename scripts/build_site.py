"""Builds the static site served at tally.bjarkebjarke.dk (M1-170, owner decision 7301712027 on #475); the Pages workflow (M1-171) deploys it.

  * site/ is copied as it is, dotfiles included (.nojekyll, later .well-known/assetlinks.json and the invite page of M1-20); .git and
    .github are skipped and a symlink is refused (the Pages archive follows links, so one could publish a file from outside),
  * privacy/en/ and privacy/da/ are rendered from docs/privacy/privacy-en.md and privacy-da.md: one source of truth, so site/ must not
    hold a privacy/ folder of its own,
  * the markdown subset is what those files use (headings 1-3, paragraphs, quotes, one-level bullet lists, **bold**, *italic*, _italic_,
    `code`); anything else (tables, fences, numbered lists, links, nesting) fails the build instead of printing garbage on a public
    page: extend the renderer and its tests first. Raw HTML in the source is escaped,
  * the pages carry one inline stylesheet: no script, no external file, no tracking.
Standard library only. Usage: python3 -I scripts/build_site.py --out DIR  (DIR new or empty). Tests: scripts/test_build_site.py."""

import html
import re
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SITE = ROOT / "site"
PRIVACY = ROOT / "docs" / "privacy"
# lang, source file in docs/privacy, name of the language on the other page's switch link
PAGES = (("en", "privacy-en.md", "English"), ("da", "privacy-da.md", "Dansk"))
SKIP_DIRS = (".git", ".github")
CSS = (
    "body{font:1rem/1.6 system-ui,sans-serif;max-width:42rem;margin:0 auto;padding:1rem;color:#1b1b1b;background:#fff}"
    "nav{margin-bottom:1.5rem}blockquote{margin:1rem 0;padding:0 1rem;border-left:4px solid #888}code{font-size:.9em}"
    "@media(prefers-color-scheme:dark){body{color:#e8e8e8;background:#121212}a{color:#8ab4f8}}"
)
HEADING = re.compile(r"(#{1,3}) (\S.*)")
# A line that starts a construct the renderer does not know (the checks run before any other rule).
UNSUPPORTED = (
    (re.compile(r"\s*(```|~~~)"), "a code fence"),
    (re.compile(r"\s*\|"), "a table"),
    (re.compile(r"\d+[.)]\s"), "a numbered list"),
    (re.compile(r"[*+]\s"), "a * or + bullet (use -)"),
    (re.compile(r"\s*([-*_])(\s*\1){2,}\s*$"), "a horizontal rule"),
    (re.compile(r"=+$"), "a setext heading underline"),
    (re.compile(r"#{4,}|#+[^#\s]"), "a heading deeper than ### or with no space after #"),
    (re.compile(r"\s+[-*+]\s"), "a nested list"),
    (re.compile(r"\s{0,3}\[[^\]]+\]:"), "a link definition or footnote"),
    (re.compile(r"\s{1,3}#"), "an indented heading"),
)
INDENTED_NUMBER = re.compile(r"\s{1,3}(\d+)[.)]\s")  # inside a list item a wrapped `7)` is text; a `1.` would start a list
INLINE_FORBIDDEN = re.compile(r"__|<[A-Za-z][\w+.-]*:|<[^\s<>]*@|&(?:#|[A-Za-z]+;)")  # `__bold__`, autolinks, entities
TAG = re.compile(r"</?(?:strong|em)>")


class SiteError(Exception):
    """The site cannot be built; the message names why."""


def render_inline(text):
    """One paragraph's inline markup. Code spans first (their text is only escaped), then bold and italics on the escaped rest."""
    if "\x00" in text:
        raise SiteError("a NUL character in the text")
    codes = []

    def stash(m):
        codes.append(m.group(1))
        return f"\x00{len(codes) - 1}\x00"

    text = re.sub(r"`([^`]+)`", stash, text)
    if "](" in text or "![" in text or "][" in text or "[^" in text:
        raise SiteError("a link, an image or a footnote (not supported yet)")
    if INLINE_FORBIDDEN.search(text):
        raise SiteError("`__`, an autolink or an HTML entity (not supported)")
    if "\\" in text:
        raise SiteError("a backslash outside a code span (escapes are not supported)")
    text = html.escape(text, quote=True)
    text = re.sub(r"\*\*(.+?)\*\*", r"<strong>\1</strong>", text)
    text = re.sub(r"(?<![\w*])\*(?!\s)(.+?)(?<!\s)\*(?![\w*])", r"<em>\1</em>", text)
    text = re.sub(r"(?<!\w)_(?!\s)(.+?)(?<!\s)_(?!\w)", r"<em>\1</em>", text)
    stack = []
    for tag in TAG.findall(text):  # crossing or doubled emphasis (`***x***`, `**a *b** c*`) would print misnested HTML
        if not tag.startswith("</"):
            stack.append(tag[1:])
        elif not stack or stack.pop() != tag[2:]:
            raise SiteError("emphasis that does not nest")
        if len(stack) != len(set(stack)):
            raise SiteError("emphasis inside the same emphasis")
    if stack:
        raise SiteError("emphasis that does not nest")
    return re.sub(r"\x00(\d+)\x00", lambda m: f"<code>{html.escape(codes[int(m[1])])}</code>", text)


def render_markdown(text):
    out, para, quote, items = [], [], [], []

    def flush():
        if para:
            out.append(f"<p>{render_inline(' '.join(para))}</p>")
        if quote:
            out.append(f"<blockquote><p>{render_inline(' '.join(quote))}</p></blockquote>")
        if items:
            out.append("<ul>\n" + "\n".join(f"<li>{render_inline(' '.join(i))}</li>" for i in items) + "\n</ul>")
        para.clear(), quote.clear(), items.clear()

    for n, raw in enumerate(text.splitlines(), 1):
        line = raw.rstrip()
        where = f"line {n}"
        if "\t" in line:
            raise SiteError(f"{where}: a tab")
        if not line:
            flush()
            continue
        for rule, what in UNSUPPORTED:
            if rule.match(line):
                raise SiteError(f"{where}: {what} is not supported")
        if line.startswith(" ") and not items:
            raise SiteError(f"{where}: leading spaces outside a list item are not supported")
        if (m := INDENTED_NUMBER.match(line)) and m[1] == "1":
            raise SiteError(f"{where}: an indented numbered list is not supported")
        if line.startswith(">"):
            if para or items:
                flush()
            inner = line[1:].strip()
            if line[1:].startswith("  ") or inner.startswith((">", "- ")) or HEADING.match(inner) or any(rule.match(inner) for rule, _ in UNSUPPORTED):
                raise SiteError(f"{where}: only plain text is supported inside a quote")
            quote.append(inner)
        elif (m := HEADING.fullmatch(line)):
            if re.search(r"\s#+\s*$", m[2]):
                raise SiteError(f"{where}: closing hashes on a heading are not supported")
            flush()
            out.append(f"<h{len(m[1])}>{render_inline(m[2].strip())}</h{len(m[1])}>")
        elif line.startswith("- "):
            if para or quote:
                flush()
            items.append([line[2:].strip()])
        elif line.startswith("  ") and items:
            cont = line.strip()  # a continuation line is text: whatever would start a block there is refused (a wrapped `7)` is not one)
            if cont.startswith((">", "#", "- ")) or re.match(r"1[.)]\s", cont) or any(r.match(cont) for r, w in UNSUPPORTED if w != "a numbered list"):
                raise SiteError(f"{where}: a block marker on a list item's continuation line is not supported")
            items[-1].append(cont)
        elif items:
            raise SiteError(f"{where}: an unindented line right after a list item (put a blank line before it)")
        else:
            if quote:
                raise SiteError(f"{where}: a line right after a quote must start with > (lazy continuation is not supported)")
            para.append(line.strip())
    flush()
    return "\n".join(out) + "\n"


def page(lang, title, body, other_lang, other_name):
    nav = f'<nav><a href="../../">Tally</a> · <a href="../{other_lang}/" hreflang="{other_lang}" lang="{other_lang}">{other_name}</a></nav>'
    return (
        f'<!doctype html>\n<html lang="{lang}">\n<head>\n<meta charset="utf-8">\n'
        '<meta name="viewport" content="width=device-width, initial-scale=1">\n'
        f"<title>{html.escape(title)}</title>\n<style>{CSS}</style>\n</head>\n<body>\n{nav}\n<main>\n{body}</main>\n</body>\n</html>\n"
    )


def render_privacy(privacy_dir):
    """{relative path: html} of the privacy pages."""
    pages = {}
    for lang, name, _ in PAGES:
        try:
            source = (privacy_dir / name).read_text(encoding="utf-8")
        except (OSError, UnicodeDecodeError) as e:
            raise SiteError(f"cannot read {privacy_dir / name}: {type(e).__name__}") from e
        try:
            body = render_markdown(source)
        except SiteError as e:
            raise SiteError(f"{name}: {e}") from e
        title = re.search(r"^# (.+)$", source, re.MULTILINE)
        if not title:
            raise SiteError(f"{name} has no `# title` line")
        other_lang, other_name = next((lg, nm) for lg, _, nm in PAGES if lg != lang)
        pages[f"privacy/{lang}/index.html"] = page(lang, title[1].strip(), body, other_lang, other_name)
    return pages


def site_files(site):
    """The files of the site folder to publish, relative; refuses a symlink anywhere in it (also under .git)."""
    if not (site / "index.html").is_file():
        raise SiteError(f"{site}/index.html is missing")
    if (site / "privacy").exists():
        raise SiteError("site/ must not hold a privacy folder: the privacy pages are rendered from docs/privacy (one source of truth)")
    files = []
    for p in sorted(site.rglob("*")):
        rel = p.relative_to(site)
        if p.is_symlink():
            raise SiteError(f"{rel} is a symlink (the Pages archive follows links)")
        if p.is_file() and not any(part in SKIP_DIRS for part in rel.parts):
            files.append(rel)
    return files


def build(out, site=SITE, privacy=PRIVACY):
    """Writes the site to `out` (new or empty) and returns the relative paths written, sorted."""
    out, site, privacy = Path(out).resolve(), Path(site).resolve(), Path(privacy).resolve()
    for src in (site, privacy):
        if out == src or src in out.parents or out in src.parents:
            raise SiteError(f"the output folder {out} is inside, or contains, the source folder {src}")
    if out.exists() and (not out.is_dir() or any(out.iterdir())):
        raise SiteError(f"the output folder {out} is not empty")
    files = site_files(site)
    pages = render_privacy(privacy)  # everything is read and rendered before the first write
    for rel in files:
        if rel.as_posix() in pages:
            raise SiteError(f"{rel} collides with a rendered page")
    for rel in files:
        target = out / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(site / rel, target)
    for rel, text in pages.items():
        target = out / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding="utf-8")
    return sorted([rel.as_posix() for rel in files] + list(pages))


def main(argv):
    if len(argv) != 3 or argv[1] != "--out":
        print("usage: build_site.py --out DIR", file=sys.stderr)
        return 2
    try:
        written = build(argv[2])
    except (SiteError, OSError) as e:
        print(f"build_site: {e}", file=sys.stderr)
        return 1
    print(f"build_site: wrote {len(written)} files to {argv[2]}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
