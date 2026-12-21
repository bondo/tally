"""Builds the static site served at tally.bjarkebjarke.dk (M1-170, owner decision 7301712027 on #475); the Pages workflow (M1-171) deploys it.

  * site/ is copied as it is, dotfiles included (.nojekyll, later .well-known/assetlinks.json and the invite page of M1-20); .git and
    .github are skipped and a symlink is refused (the Pages archive follows links, so one could publish a file from outside),
  * privacy/en/ and privacy/da/ are rendered from docs/privacy/privacy-en.md and privacy-da.md: one source of truth, so site/ must not
    hold a privacy/ folder of its own,
  * the markdown subset is a grammar, not a deny-list: every source line must match exactly one of a few anchored patterns (blank,
    `# `..`### ` heading, `> ` quote, `- ` item, two-space continuation of an item, paragraph) and its text must not start like another
    block; inline text may hold only `**x**`, `*x*`, `_x_` and `code` spans, and any marker, `<`, `>`, `&`, `\\`, `[`, `]`, `|` or `~` left over
    fails the build instead of printing garbage on a public page: extend the renderer and its tests first,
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
BLOCK_START = re.compile(r"[#>|]|```|~~~|[-*+](?:\s|$)|[-=]+$|(?:-\s*){3,}$")  # a text segment must not start like another block
NUMBERED = re.compile(r"\d+[.)](?:\s|$)")
ONE = re.compile(r"1[.)]\s")
CONTROL = re.compile(r"[\x00-\x08\x0a-\x1f\x7f\x85\u2028\u2029]")  # lines break on \n only; a tab or another separator is refused
TAG = re.compile(r"</?(?:strong|em)>")


class SiteError(Exception):
    """The site cannot be built; the message names why."""


def render_inline(text: str) -> str:
    """One paragraph's inline markup: code spans, **bold**, *italic*, _italic_. Anything else special left over is an error."""
    codes: list[str] = []

    def stash(m: re.Match[str]) -> str:
        codes.append(m.group(1))
        return f"\x00{len(codes) - 1}\x00"

    text = re.sub(r"(?<!`)`([^`]+)`(?!`)", stash, text)
    if re.search(r"[<>&\\\[\]|~]", text):
        raise SiteError("one of < > & \\ [ ] | ~ outside a code span (HTML, entities, links, escapes, tables and strikethrough are not supported)")
    text = html.escape(text, quote=True)
    text = re.sub(r"\*\*(?=\S)(.+?)(?<=\S)\*\*", r"<strong>\1</strong>", text)
    text = re.sub(r"(?<![\w*])\*(?=\S)(.+?)(?<=\S)\*(?![\w*])", r"<em>\1</em>", text)
    text = re.sub(r"(?<!\w)_(?=\S)(.+?)(?<=\S)_(?!\w)", r"<em>\1</em>", text)
    if re.search(r"[*_`]", text):  # a marker the renderer did not understand: `** a **`, `a*b*c`, `snake_case`, a lone backtick
        raise SiteError("a left-over *, _ or ` (emphasis needs no space inside its markers and a word boundary outside)")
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


def segment(text: str, first: bool, where: str) -> str:
    """The text of a paragraph line, item line or quote line: it must not start like a block (a wrapped `7)` is text, not a `1.`)."""
    if BLOCK_START.match(text) or (NUMBERED if first else ONE).match(text):
        raise SiteError(f"{where}: {text[:20]!r} starts like a block (heading, quote, list, rule, fence, table or setext underline)")
    return text


def render_markdown(text: str) -> str:
    """Every line must fully match one of the line shapes below; the text of it is checked by `segment`, then `render_inline`."""
    out: list[str] = []
    para: list[str] = []
    quote: list[str] = []
    items: list[list[str]] = []

    def flush() -> None:
        if para:
            out.append(f"<p>{render_inline(' '.join(para))}</p>")
        if quote:
            out.append(f"<blockquote><p>{render_inline(' '.join(quote))}</p></blockquote>")
        if items:
            out.append("<ul>\n" + "\n".join(f"<li>{render_inline(' '.join(i))}</li>" for i in items) + "\n</ul>")
        para.clear()
        quote.clear()
        items.clear()

    for n, raw in enumerate(text.split("\n"), 1):
        line, where = raw.removesuffix("\r"), f"line {n}"
        if CONTROL.search(line) or "\t" in line:
            raise SiteError(f"{where}: a tab or a control or line-separator character")
        if not line.strip():
            flush()
        elif line.endswith("  "):
            raise SiteError(f"{where}: two trailing spaces (a hard line break) are not supported")
        elif (m := HEADING.fullmatch(line)) and not m[2].startswith("#") and not re.search(r"\s#+\s*$", m[2]):
            flush()
            out.append(f"<h{len(m[1])}>{render_inline(m[2].strip())}</h{len(m[1])}>")
        elif m := re.fullmatch(r"> (\S.*)", line):
            if para or items:
                flush()
            quote.append(segment(m[1].rstrip(), not quote, where))
        elif m := re.fullmatch(r"- (\S.*)", line):
            if para or quote:
                flush()
            items.append([segment(m[1].rstrip(), True, where)])
        elif items and (m := re.fullmatch(r"  (\S.*)", line)):
            items[-1].append(segment(m[1].rstrip(), False, where))
        elif items or quote:
            raise SiteError(f"{where}: after a list item or a quote only its own lines, a blank line, a heading or a new item may follow")
        elif line[0].isspace():
            raise SiteError(f"{where}: leading spaces outside a list item are not supported")
        else:
            para.append(segment(line.rstrip(), not para, where))
    flush()
    return "\n".join(out) + "\n"


def page(lang: str, title: str, body: str, other_lang: str, other_name: str) -> str:
    nav = f'<nav><a href="../../">Tally</a> · <a href="../{other_lang}/" hreflang="{other_lang}" lang="{other_lang}">{other_name}</a></nav>'
    return (
        f'<!doctype html>\n<html lang="{lang}">\n<head>\n<meta charset="utf-8">\n'
        '<meta name="viewport" content="width=device-width, initial-scale=1">\n'
        f"<title>{html.escape(title)}</title>\n<style>{CSS}</style>\n</head>\n<body>\n{nav}\n<main>\n{body}</main>\n</body>\n</html>\n"
    )


def render_privacy(privacy_dir: Path) -> dict[str, str]:
    """{relative path: html} of the privacy pages."""
    pages: dict[str, str] = {}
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


def site_files(site: Path) -> list[Path]:
    """The files of the site folder to publish, relative; refuses a symlink anywhere in it (also under .git)."""
    if not (site / "index.html").is_file():
        raise SiteError(f"{site}/index.html is missing")
    if (site / "privacy").exists():
        raise SiteError("site/ must not hold a privacy folder: the privacy pages are rendered from docs/privacy (one source of truth)")
    files: list[Path] = []
    for p in sorted(site.rglob("*")):
        rel = p.relative_to(site)
        if p.is_symlink():
            raise SiteError(f"{rel} is a symlink (the Pages archive follows links)")
        if p.is_file() and not any(part in SKIP_DIRS for part in rel.parts):
            files.append(rel)
    return files


def build(out: str | Path, site: str | Path = SITE, privacy: str | Path = PRIVACY) -> list[str]:
    """Writes the site to `out` (new or empty) and returns the relative paths written, sorted."""
    dest, site_dir, privacy_dir = Path(out).resolve(), Path(site).resolve(), Path(privacy).resolve()
    for src in (site_dir, privacy_dir):
        if dest == src or src in dest.parents or dest in src.parents:
            raise SiteError(f"the output folder {dest} is inside, or contains, the source folder {src}")
    if dest.exists() and (not dest.is_dir() or any(dest.iterdir())):
        raise SiteError(f"the output folder {dest} is not empty")
    files = site_files(site_dir)
    pages = render_privacy(privacy_dir)  # everything is read and rendered before the first write
    for rel in files:
        if rel.as_posix() in pages:
            raise SiteError(f"{rel} collides with a rendered page")
    for rel in files:
        target = dest / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(site_dir / rel, target)
    for name, text in pages.items():
        target = dest / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding="utf-8")
    return sorted([rel.as_posix() for rel in files] + list(pages))


def main(argv: list[str]) -> int:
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
