"""Checks the Gradle repository setup that keeps cold dependency downloads from failing on HTTP 429.

Maven Central (repo.maven.apache.org, behind Cloudflare) answers a share of requests from shared cloud
egress IPs with 429. Gradle disables a repository for the rest of the build once its retries for one
request run out, so a single unlucky burst fails the whole build. The setup this checks:
  * Google's Maven Central mirror is listed before mavenCentral() (mavenCentral() stays as fallback),
  * in pluginManagement, gradlePluginPortal() (where listed) comes after the mirror and before mavenCentral(): plugin markers
    such as org.gradle.kotlin.kotlin-dsl live on the portal only, a repository that answers 429 ends the search there
    (issue 870), and the portal redirects Central-hosted artifacts to Central, so the mirror is asked first,
  * google() only gets the groups it hosts, so other artifacts are not looked up there first,
    wherever it is written (a repositories { } block, repositories.google(), inside a string template), and
    Google's Maven repository declared by URL (maven("https://dl.google.com/dl/android/maven2/")) needs the same filter,
  * Maven Central declared by URL (maven("https://repo.maven.apache.org/maven2/")) counts as mavenCentral() for that order,
  * no settings script the check does not read can add repositories: a settings.gradle next to a settings.gradle.kts (Gradle
    selects it instead) and apply(from = ...) in a settings.gradle.kts are reported,
  * Gradle retries repository requests often enough, with backoff, to ride out a 429 burst.
It also checks Gradle dependency verification (gradle/verification-metadata.xml, sha256 for every artifact), so a
mirror or CDN problem cannot silently change an artifact; Gradle itself enforces it in every build.
Settings it cannot read with confidence (an unterminated string or template) are reported, never passed.
It also keeps .github/dependabot.yml in step with the licence gate (M2-179, #1180): the coordinates in testLicenseeGate are test input,
so the gradle updates ignore exactly those the build declares no version for.
Run: python3 -I scripts/check_gradle_repos.py  (exit 1 and one line per problem when the setup is off).
"""

import os
import re
import sys
import tomllib
import xml.etree.ElementTree as ET
from pathlib import Path

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent))
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

MIRROR = "https://maven-central.storage-download.googleapis.com/maven2"
BLOCKS = ("pluginManagement", "dependencyResolutionManagement")
MIN_TENTATIVES = 6
MIN_BACKOFF_MS = 1000
TENTATIVES = "systemProp.org.gradle.internal.repository.max.tentatives"
BACKOFF = "systemProp.org.gradle.internal.repository.initial.backoff"


CHAR_LITERAL = re.compile(r"'(?:[^\\'\n]|\\(?:u[0-9a-fA-F]{4}|[^\n]))'")
INCLUDE = re.compile(r"\binclude\w*\s*\(")
MIRROR_LITERAL = re.compile(r"\"+" + re.escape(MIRROR) + r"\"+")  # plain or raw string
# What may precede the mirror literal for it to declare a repository: maven("<url>"), maven(url = "<url>"), maven(uri("<url>")), or,
# inside a `maven { }` block, a statement url = [uri(]"<url>") or setUrl([uri(]"<url>"). A val or any other call holding the URL does not.
# uri( is the Gradle helper; URI(, java.net.URI( and URI.create( build the java.net.URI the url setter takes (case matters, so a `Uri` is none).
URI_CALL = r"(?:uri|(?:java\s*\.\s*net\s*\.\s*)?URI(?:\s*\.\s*create)?)\s*\(\s*"
CALL_HEAD = re.compile(r"\bmaven\s*\(\s*(?:url\s*=\s*)?(?:" + URI_CALL + r")?$")
URL_HEAD = re.compile(r"(?:^|[{;.\n])[ \t]*(?:url\s*=|setUrl\s*\()\s*(?:" + URI_CALL + r")?$")
OWN = r"(?<![\w.)\]])(?:this\s*\.\s*)?repositories"  # the enclosing block's own repositories, not another object's
ONLY_GOOGLE = re.compile(r"\s*google\s*\(\s*\)\s*;?\s*")
# Repository URLs declared as a string literal (plain or raw), https or http, host case-insensitive, trailing slash optional.
GOOGLE_URL = r"https?://(?:dl\.google\.com/(?:dl/)?android/maven2|maven\.google\.com)/?"
CENTRAL_URL = r"https?://(?:repo\.maven\.apache\.org|repo1\.maven\.org)/maven2/?"
PORTAL_URL = r"https?://plugins\.gradle\.org/m2/?"
CALL_LAMBDA = re.compile(r"\s*\)(?:\s*\))?\s*\{")  # the `) {` after maven("<url>") or maven(uri("<url>")): a trailing lambda follows
HARD_KEYWORDS = frozenset(
    {  # a backtick name of one of these stays backticked (see _strip)
        "as",
        "break",
        "class",
        "continue",
        "do",
        "else",
        "false",
        "for",
        "fun",
        "if",
        "in",
        "interface",
        "is",
        "null",
        "object",
        "package",
        "return",
        "super",
        "this",
        "throw",
        "true",
        "try",
        "typealias",
        "typeof",
        "val",
        "var",
        "when",
        "while",
    }
)
APPLY = re.compile(r"(?<!\w)`?apply`?\s*([({])")  # a backtick apply is the same function


class Unparsable(Exception):
    """Kotlin source the scanner cannot read with confidence; the check reports it instead of guessing."""


def _strip(text: str, blank_strings: bool = False) -> str:
    """Kotlin source without // and (nested) /* */ comments, each block comment replaced by one space so tokens never glue.

    String and char literal contents become spaces if blank_strings, one space per character; the code inside a `${ }`
    template stays (it runs). Strings are modelled in full: escapes, raw strings (a run of quotes ends one with its last
    three), and templates, whose code can hold strings, comments and braces of its own, so the scanner recurses.
    A backtick identifier that is a plain name (`maven`, `from`) is copied as the name and two spaces, so every rule sees the
    identifier it is; any other (`a b`, or a hard keyword such as `this`, which is an identifier here, not the receiver) is copied with
    its non-word characters replaced, so a quote or brace in it is not syntax.
    Raises Unparsable on an unterminated string, raw string, template or backtick identifier, a newline in a plain string, a
    multi-dollar string ($$"...") and a backtick short template ("$`a`"). Block comments nest."""
    out: list[str] = []
    n = len(text)

    def literal(chunk: str) -> None:
        out.append(" " * len(chunk) if blank_strings else chunk)

    def template(i: int) -> int:
        """text[i:i+2] is `${`; returns the index after the matching `}`."""
        out.append("${")
        i = code(i + 2, in_template=True)
        out.append("}")
        return i + 1

    def string(i: int) -> int:
        out.append('"')
        i += 1
        while i < n:
            if text[i] == '"':
                out.append('"')
                return i + 1
            if text.startswith("${", i):
                i = template(i)
            elif text.startswith("$`", i):
                raise Unparsable("backtick in a string template")
            elif text[i] == "\\":
                literal(text[i : i + 2])
                i += 2
            elif text[i] == "\n":
                break
            else:
                literal(text[i])
                i += 1
        raise Unparsable("unterminated string")

    def raw_string(i: int) -> int:
        out.append('"""')
        i += 3
        while i < n:
            if text.startswith('"""', i):
                quotes = len(text[i:]) - len(text[i:].lstrip('"'))  # the last three of a run close the string
                literal('"' * (quotes - 3))
                out.append('"""')
                return i + quotes
            if text.startswith("${", i):
                i = template(i)
            elif text.startswith("$`", i):
                raise Unparsable("backtick in a string template")
            else:
                literal(text[i])
                i += 1
        raise Unparsable("unterminated raw string")

    def code(i: int, in_template: bool = False) -> int:
        """Scans code; inside a template it stops at the `}` that closes it and returns that index, else returns n."""
        depth = 0
        while i < n:
            if text.startswith("//", i):
                while i < n and text[i] != "\n":
                    i += 1
            elif text.startswith("/*", i):
                nesting, i = 1, i + 2
                while i < n and nesting:
                    if text.startswith("/*", i):
                        nesting, i = nesting + 1, i + 2
                    elif text.startswith("*/", i):
                        nesting, i = nesting - 1, i + 2
                    else:
                        i += 1
                out.append(" ")
            elif text[i] == "'" and (char := CHAR_LITERAL.match(text, i)) is not None:
                out.append("'")
                literal(char.group()[1:-1])
                out.append("'")
                i = char.end()
            elif text[i] == "$" and text.startswith('"', i + 1):
                raise Unparsable("multi-dollar string")  # $$"${" is plain text in Kotlin 2.2+; not modelled
            elif text[i] == "`":
                end = text.find("`", i + 1)
                if end < 0 or "\n" in text[i:end]:
                    raise Unparsable("unterminated backtick identifier")
                name = text[i + 1 : end]
                if re.fullmatch(r"[^\W\d]\w*", name) and name not in HARD_KEYWORDS:
                    out.append(f"{name}  ")  # `maven` is the identifier maven: every rule sees the plain name, same length; the space
                    # goes after it, so the character before the name (a `.` of a receiver) stays where the rules look
                else:
                    out.append("`" + re.sub(r"\W", "_", name) + "`")  # a quote or brace in the name is not syntax
                i = end + 1
            elif text.startswith('"""', i):
                i = raw_string(i)
            elif text[i] == '"':
                i = string(i)
            elif in_template and text[i] == "}" and depth == 0:
                return i
            else:
                depth += {"{": 1, "}": -1}.get(text[i], 0)
                out.append(text[i])
                i += 1
        if in_template:
            raise Unparsable("unterminated string template")
        return i

    code(0)
    return "".join(out)


def _body(text: str, open_brace: int) -> str | None:
    """Body of the block whose `{` is at open_brace, or None if unbalanced."""
    depth, i = 1, open_brace + 1
    while i < len(text) and depth:
        depth += {"{": 1, "}": -1}.get(text[i], 0)
        i += 1
    return text[open_brace + 1 : i - 1] if depth == 0 else None


def _spans(text: str, name: str) -> list[tuple[int, int]]:
    """(start, end) of the body of every top-level-in-text `name { ... }` block, in order."""
    spans: list[tuple[int, int]] = []
    pos = 0
    pattern = re.compile(r"\b" + re.escape(name) + r"(\(\))?\s*\{")
    while (m := pattern.search(text, pos)) is not None:
        body = _body(text, m.end() - 1)
        if body is None:
            break
        spans.append((m.end(), m.end() + len(body)))
        pos = m.end() + len(body) + 1
    return spans


def _top_spans(text: str, name: str) -> list[tuple[int, int]]:
    """Like _spans, but only the `name { ... }` blocks that are not nested inside another block of text."""
    spans = []
    for m in re.finditer(r"\b" + re.escape(name) + r"(\(\))?\s*\{", text):
        if text.count("{", 0, m.start()) != text.count("}", 0, m.start()):
            continue
        body = _body(text, m.end() - 1)
        if body is not None:
            spans.append((m.end(), m.end() + len(body)))
    return spans


def _block(text: str, name: str) -> str | None:
    """Body of the first `name { ... }` block, or None."""
    spans = _spans(text, name)
    return text[spans[0][0] : spans[0][1]] if spans else None


def _filtered(repos: str, call: re.Match[str]) -> bool:
    """True if the google() call at match `call` has a content { include...(...) } filter."""
    brace = re.compile(r"\s*\{").match(repos, call.end())
    body = _body(repos, brace.end() - 1) if brace else None
    content = _block(body, "content") if body is not None else None
    return content is not None and INCLUDE.search(content) is not None


def _exclusive(repos: str) -> list[tuple[int, int]]:
    """Spans of forRepository { } bodies that are exactly google() in exclusiveContent blocks whose own filter { } has an
    include...() rule. Gradle applies the filter only to the repository the lambda returns, so any other repository or
    statement in the body (google(); maven(...), maven { google() }) is not covered."""
    spans = []
    for start, end in _spans(repos, "exclusiveContent"):
        body = repos[start:end]
        if any(INCLUDE.search(body[a:b]) for a, b in _top_spans(body, "filter")):
            spans += [(start + a, start + b) for a, b in _top_spans(body, "forRepository") if ONLY_GOOGLE.fullmatch(body[a:b])]
    return spans


def _enclosing_brace(text: str, pos: int) -> int | None:
    """Index of the `{` of the innermost block of text that contains pos, or None at top level."""
    depth = 0
    for i in range(pos - 1, -1, -1):
        if text[i] == "}":
            depth += 1
        elif text[i] == "{":
            if depth == 0:
                return i
            depth -= 1
    return None


def _on_own_repositories(outer: str, maven: int) -> bool:
    """True if the maven call starting at index `maven` of outer (a block's body) is a direct statement of a top-level
    `repositories { }`, `repositories() { }` or `this.repositories { }` body of that block: the form main counts too.
    A dotted call (repositories.maven(...)) never counts: whether `repositories` is the block's own handler and whether the
    statement runs depends on receivers, local names and control flow that a scanner cannot see, so it fails closed."""
    if outer[:maven].rstrip().endswith("."):
        return False
    brace = _enclosing_brace(outer, maven)
    if brace is None or _enclosing_brace(outer, brace) is not None:
        return False
    own = re.search(OWN + r"\s*(?:\(\s*\))?\s*$", outer[:brace])
    # A `.` before it, even after blanks or a line break (other. repositories, other.\nrepositories), makes it another object's.
    return own is not None and not outer[: own.start()].rstrip().endswith(".")


def _mirror_start(outer: str, outer_kept: str) -> int:
    """Index of the first mirror URL that declares a repository of the block (outer is its code, outer_kept the same with strings), or -1."""
    for lit in MIRROR_LITERAL.finditer(outer_kept):
        before = outer[: lit.start()]
        head = CALL_HEAD.search(before)
        if head is None and URL_HEAD.search(before) is not None:
            brace = _enclosing_brace(outer, lit.start())
            head = re.search(r"\bmaven\s*$", outer[:brace]) if brace is not None else None
        if head is not None and _on_own_repositories(outer, head.start()):
            return lit.start()
    return -1


def _repositories(blanked: str, kept: str, name: str) -> tuple[str | None, str | None]:
    """Every repositories { } body inside every `name { }` block, joined in order (Gradle adds them all up).

    blanked and kept are the same code with string contents blanked or kept (same length); returns both joined texts."""
    parts = []
    for o_start, o_end in _spans(blanked, name):
        for r_start, r_end in _spans(blanked[o_start:o_end], "repositories"):
            parts.append((o_start + r_start, o_start + r_end))
    if not parts:
        return None, None
    return "\n".join(blanked[a:b] for a, b in parts), "\n".join(kept[a:b] for a, b in parts)


def _declared_urls(blanked: str, kept: str, url: str) -> list[tuple[int, int, int | None]]:
    """(start, end, brace) of every string literal matching the url pattern that declares a repository: maven("<url>"),
    maven(url = "<url>"), maven(uri("<url>")) (brace None), or a url = / setUrl( statement in a maven { } block (brace is that
    block's `{`). blanked and kept are the same code with string contents blanked or kept. Unlike the mirror, a declaration counts
    wherever it is written, so a URL in repositories.maven(...) or a stray block cannot hide: this is for what must not be missed."""
    found: list[tuple[int, int, int | None]] = []
    for lit in re.finditer(r"\"+" + url + r"\"+", kept, re.I):
        before = blanked[: lit.start()]
        if CALL_HEAD.search(before) is not None:
            found.append((lit.start(), lit.end(), None))
        elif URL_HEAD.search(before) is not None:
            brace = _enclosing_brace(blanked, lit.start())
            if brace is not None and re.search(r"\bmaven\s*$", blanked[:brace]) is not None:
                found.append((lit.start(), lit.end(), brace))
    return found


def _url_filtered(blanked: str, end: int, brace: int | None) -> bool:
    """True if the maven repository of a URL declaration (see _declared_urls) has a content { include...(...) } filter."""
    if brace is None:
        lam = CALL_LAMBDA.match(blanked, end)
        body = _body(blanked, lam.end() - 1) if lam else None
    else:
        body = _body(blanked, brace)
    content = _block(body, "content") if body is not None else None
    return content is not None and INCLUDE.search(content) is not None


def _unfiltered_google(blanked: str, kept: str, blocks: tuple[str, ...] = BLOCKS) -> set[str | None]:
    """Names of the blocks (BLOCKS by default) whose text holds a google() without a content filter, plus None if one sits outside all of them.

    The whole file is searched, not only braced repositories { } bodies, so repositories.google(), with(repositories) { google() }
    and pluginManagement.repositories.google() need the same filter. Strings are blanked, so a URL in a string never matches google.
    Google's Maven URL declared as a repository (maven("https://dl.google.com/dl/android/maven2/"), maven { url = uri(...) }) needs the filter in its own
    maven block."""
    exclusive = _exclusive(blanked)
    owners = [(name, a, b) for name in blocks for a, b in _spans(blanked, name)]
    bad: set[str | None] = set()
    # A qualified call (this.google(), foo.google()) counts too, and so does any other use of the name (google as a value).
    for call in re.finditer(r"(?<!\w)google\b`?\s*(\(\s*\))?", blanked):  # `google` in backticks is the same name
        if _filtered(blanked, call) or any(a <= call.start() < b for a, b in exclusive):
            continue
        bad.add(next((name for name, a, b in owners if a <= call.start() < b), None))
    for start, end, brace in _declared_urls(blanked, kept, GOOGLE_URL):
        if not _url_filtered(blanked, end, brace):
            bad.add(next((name for name, a, b in owners if a <= start < b), None))
    return bad


def _outer(blanked: str, kept: str, name: str) -> tuple[str, str, list[tuple[int, int]]]:
    """The `name { }` bodies joined in order (blanked, kept), and the (start, end) spans of those bodies in the whole text."""
    spans = _spans(blanked, name)
    return "\n".join(blanked[a:b] for a, b in spans), "\n".join(kept[a:b] for a, b in spans), spans


def check_settings(text: str, blocks: tuple[str, ...] = BLOCKS) -> list[str]:
    """Problems with a settings.gradle.kts. blocks are the outer blocks that must list the mirror and mavenCentral():
    both for the root and build-logic, pluginManagement alone for the licensee fixture, which resolves its artifacts from repo/."""
    try:
        blanked, kept = _strip(text, blank_strings=True), _strip(text)
    except Unparsable as e:
        return [f"settings.gradle.kts: cannot parse ({e}), so the repositories cannot be checked"]
    unfiltered = _unfiltered_google(blanked, kept, blocks)
    problems: list[str] = []
    inside: list[tuple[int, int]] = []
    for name in blocks:
        repos, _ = _repositories(blanked, kept, name)
        outer, outer_kept, spans = _outer(blanked, kept, name)
        inside += spans
        if repos is None:
            problems.append(f"{name}: no repositories block")
        else:
            # The mirror and the first mention of mavenCentral are looked for in the whole block, not only in braced
            # repositories { } bodies, so repositories.mavenCentral() before the block cannot hide behind them.
            mirror = _mirror_start(outer, outer_kept)
            central = re.search(r"\bmavenCentral\s*(?:\(\s*\)|\{\s*\})", repos)  # mavenCentral() or an empty mavenCentral { }
            # Maven Central declared by URL is Maven Central too, however it is written.
            first_central = min(
                [m.start() for m in re.finditer(r"(?<!\w)mavenCentral\b", outer)][:1] + [s for s, _, _ in _declared_urls(outer, outer_kept, CENTRAL_URL)],
                default=None,
            )
            if mirror < 0:
                problems.append(f"{name}: Maven Central mirror {MIRROR} missing")
            elif central is None:
                problems.append(f"{name}: mavenCentral() fallback missing")
            elif first_central is not None and mirror > first_central:
                problems.append(f"{name}: Maven Central mirror must come before mavenCentral()")
            # The portal as a call (a bare mention declares nothing) or by its URL, whichever comes first.
            portal = min(
                [m.start() for m in re.finditer(r"(?<!\w)gradlePluginPortal\s*(?:\(|\{)", outer)]
                + [s for s, _, _ in _declared_urls(outer, outer_kept, PORTAL_URL)],
                default=None,
            )
            if name == "pluginManagement" and portal is not None and first_central is not None and portal > first_central:
                problems.append(f"{name}: gradlePluginPortal() must come before mavenCentral()")
            if name == "pluginManagement" and portal is not None and mirror > portal:
                problems.append(f"{name}: Maven Central mirror must come before gradlePluginPortal()")
        if name in unfiltered:
            problems.append(f"{name}: google() needs a content filter")
    for a, b in _spans(blanked, "pluginManagement"):  # it runs first, so what it adds to the dependency repositories comes before the mirror
        if re.search(r"(?<!\w)(?:get)?[dD]ependencyResolutionManagement\b", blanked[a:b]):
            problems.append("pluginManagement: refers to dependencyResolutionManagement, so repositories added there come before its own mirror")
            break
    where = " and ".join(blocks)
    if None in unfiltered:
        problems.append(f"settings.gradle.kts: google() outside {where} needs a content filter")
    every_central = [m.start() for m in re.finditer(r"(?<!\w)mavenCentral\b", blanked)] + [s for s, _, _ in _declared_urls(blanked, kept, CENTRAL_URL)]
    if any(not any(a <= s < b for a, b in inside) for s in every_central):
        problems.append(f"settings.gradle.kts: mavenCentral() outside {where} cannot be ordered after the mirror")
    if _applies_script(blanked):
        problems.append("settings.gradle.kts: apply(from = ...) applies a script this check does not read, so its repositories cannot be checked")
    return problems


def _applies_script(blanked: str) -> bool:
    """True if the code may apply another script: apply(from = ...), apply(mapOf("from" to ...)), apply { ...from(...)... }.
    Only apply(plugin = ...) without a `from` is let through; an unbalanced call counts, so this fails closed."""
    for m in APPLY.finditer(blanked):
        if m.group(1) == "{":
            body = _body(blanked, m.end() - 1)  # any from(...) in the block, not only the first statement (this.from, inside run { })
            if body is None or re.search(r"\bfrom\s*\(", body) is not None:
                return True
            continue
        depth, i = 1, m.end()
        while i < len(blanked) and depth:
            depth += {"(": 1, ")": -1}.get(blanked[i], 0)
            i += 1
        args = blanked[m.end() : i - 1]
        if depth or re.match(r"\s*plugin\s*=", args) is None or re.search(r"\bfrom\b", args) is not None:
            return True
    return False


def check_properties(text: str, name: str = "gradle.properties") -> list[str]:
    props: dict[str, str] = {}
    for line in text.splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            props[key.strip()] = value.strip()
    problems = []
    for key, minimum in ((TENTATIVES, MIN_TENTATIVES), (BACKOFF, MIN_BACKOFF_MS)):
        found = props.get(key)
        if found is None or not found.isdigit():
            problems.append(f"{name}: {key} missing or not a number")
        elif int(found) < minimum:
            problems.append(f"{name}: {key}={found} is below {minimum}")
    return problems


VERIFICATION_PROP = "org.gradle.dependency.verification"
META = "verification-metadata.xml"


def check_verification(meta: str | None, props_text: str, verify_text: str = "") -> list[str]:
    """Problems with the dependency verification metadata (text, or None if the file is missing) and gradle.properties."""
    problems = []
    # Gradle reads gradle.properties with java.util.Properties (key ends at =, : or whitespace) and the mode case-insensitively.
    prop = re.compile(r"\s*" + re.escape(VERIFICATION_PROP) + r"(?:\s*[=:]\s*|\s+)(\S+)")
    lines: list[str] = []
    joined = ""
    for raw in props_text.splitlines():  # a non-comment line ending in an odd number of backslashes continues on the next line
        line = joined + (raw.lstrip() if joined else raw)
        cont = not line.lstrip().startswith(("#", "!")) and (len(line) - len(line.rstrip("\\"))) % 2 == 1
        joined = line[:-1] if cont else ""
        if not cont:
            lines.append(line)
    for line in lines:
        m = None if line.lstrip().startswith(("#", "!")) else prop.fullmatch(line.rstrip()) or prop.match(line)
        if m and m.group(1).lower() in ("off", "lenient"):
            problems.append(f"gradle.properties: {VERIFICATION_PROP}={m.group(1).lower()} disables verification")
    flags = re.compile(r"(?:--dependency-verification|\s-F|-D" + re.escape(VERIFICATION_PROP) + r")(?:\s*=\s*|\s+|(?<=-F))[\"']?(?:off|lenient)\b", re.I)
    if any(flags.search(ln) for ln in verify_text.splitlines() if not ln.lstrip().startswith("#")):
        problems.append("scripts/verify.sh: switches Gradle dependency verification off")
    if meta is None:
        return [f"{META} missing"] + problems
    try:
        root = ET.fromstring(meta)
    except ET.ParseError:
        return [f"{META} is not well-formed XML"] + problems

    def tag(el: ET.Element) -> str:
        return el.tag.rsplit("}", 1)[-1]

    elements = list(root.iter())
    flag = [e for e in elements if tag(e) == "verify-metadata"]
    if not flag or any((e.text or "").strip() != "true" for e in flag):
        problems.append(f"{META}: verify-metadata must be true")
    if any(tag(e) == "trusted-artifacts" for e in elements):
        problems.append(f"{META}: trusted-artifacts bypass verification")
    components = [e for e in elements if tag(e) == "component"]
    if not components:
        problems.append(f"{META}: no components")
    for comp in components:
        if comp.get("group") == "com.android.tools.build" and comp.get("name") == "aapt2":
            names = [a.get("name", "") for a in comp if tag(a) == "artifact"]
            gone = [o for o in ("linux", "osx", "windows") if not any(n.endswith(f"-{o}.jar") for n in names)]
            if gone:
                what = ", ".join(gone) + (" jars" if len(gone) > 1 else " jar")
                problems.append(f"{META}: aapt2 {comp.get('version')} lacks {what} (see docs/ANDROID-BEST-PRACTICES.md section 11)")
        for art in (e for e in comp if tag(e) == "artifact"):
            hashes = [e.get("value", "") for e in art if tag(e) == "sha256"]
            if not any(re.fullmatch(r"[0-9a-f]{64}", h) for h in hashes):
                gav = f"{comp.get('group')}:{comp.get('name')}:{comp.get('version')}"
                problems.append(f"{META}: artifact {art.get('name')} of {gav} has no sha256")
    return problems


FIXTURE = "config/licensee/fixture"
LICENSEE = ("app.cash.licensee", "licensee-gradle-plugin")
# Any way to tell Gradle to skip verification in the testLicenseeGate command: --dependency-verification, -F, -Dorg.gradle.dependency.verification.
GATE_OFF = re.compile(r"dependency[-.]verification|\"-F")  # "-F" alone or attached ("-Flenient")


def _relabel(problems: list[str], old: str, new: str) -> list[str]:
    return [new + p[len(old) :] if p.startswith(old) else p for p in problems]


def check_fixture_metadata(meta: str | None, licensee_version: str) -> list[str]:
    """Problems with the licensee fixture build's verification metadata (text, or None if missing).

    The fixture is a separate build run by testLicenseeGate, so the root metadata does not cover it. The file must pass the same
    checks as the root one and hold the licensee plugin version of the catalog (a bump needs it regenerated; this says so before
    the gate does). Gradle verifies remote artifacts only, so the fixture's own repo/ POMs need no entries."""
    where = f"{FIXTURE}/gradle/{META}"
    problems = _relabel(check_verification(meta, ""), META, where)
    try:
        root = ET.fromstring(meta or "")
    except ET.ParseError:
        return problems  # missing or not XML, already reported
    components = [e.attrib for e in root.iter() if e.tag.rsplit("}", 1)[-1] == "component"]
    if not any((c.get("group"), c.get("name"), c.get("version")) == (*LICENSEE, licensee_version) for c in components):
        problems.append(f"{where}: no component {LICENSEE[0]}:{LICENSEE[1]} for licensee {licensee_version}")
    return problems


def check_gate_command(build_text: str) -> list[str]:
    """The root build.gradle.kts starts the fixture builds (testLicenseeGate); none of its code may switch verification off."""
    code = (ln for ln in build_text.splitlines() if not ln.lstrip().startswith("//"))
    if any(GATE_OFF.search(ln) for ln in code):
        return ["build.gradle.kts: the licensee gate switches Gradle dependency verification off"]
    return []


DEPENDABOT = ".github/dependabot.yml"
# `val testLicenseeGate =` and the indented or blank lines below it, up to the next top-level line.
GATE_BLOCK = re.compile(r"(?m)^val testLicenseeGate =.*\n(?:(?:[ \t].*)?\n)*")
COORDINATE = re.compile(r"(?<![\w.-])([A-Za-z][\w.-]*:[A-Za-z][\w.-]*):\d[\w.+-]*")  # group:artifact:version


def _coordinates(code: str) -> set[str]:
    """The group:artifact of every versioned coordinate outside whole-line comments."""
    return {name for ln in code.splitlines() if not ln.lstrip().startswith("//") for name in COORDINATE.findall(ln)}


def declared_dependencies(root: Path) -> set[str]:
    """The group:artifact names Dependabot has a real version update for: catalog libraries with a version (not those a BoM
    versions, which Dependabot skips) and versioned coordinates written into a build script outside the licence gate."""
    names: set[str] = set()
    for entry in tomllib.loads(_read(root / "gradle" / "libs.versions.toml") or "").get("libraries", {}).values():
        if isinstance(entry, str):
            names.add(":".join(entry.split(":")[:2]))
        elif "version" in entry:  # also version.ref
            names.add(entry.get("module") or f"{entry.get('group')}:{entry.get('name')}")
    for folder, subfolders, files in os.walk(root):
        subfolders[:] = [d for d in subfolders if d != "build" and d != "node_modules" and not d.startswith(".")]
        plugin_code = Path(folder).relative_to(root).parts[:1] == ("build-logic",)
        for name in files:
            if name.endswith((".gradle", ".gradle.kts")) or (plugin_code and name.endswith(".kt")):
                names |= _coordinates(GATE_BLOCK.sub("", (Path(folder) / name).read_text(encoding="utf-8")))
    return names


def check_gate_data_ignores(dependabot_text: str | None, build_text: str, declared: set[str]) -> list[str]:
    """Dependabot reads the licence gate's test coordinates as declarations and proposes false updates of them (#702, #703, #705).
    An ignore with a name only is the one that covers them. A declared (versioned) dependency must never have one (it would stop every
    update, security updates too); limit such an ignore by `versions` or `update-types`, as the PIT one is."""
    block = GATE_BLOCK.search(build_text)
    data = {n for n in _coordinates(block.group() if block else "") if not n.startswith("fixture:")}
    if not data:
        return ["build.gradle.kts: no licence gate test data found in testLicenseeGate, so Dependabot's ignore list cannot be checked"]
    try:
        updates = yaml_load.safe_load(dependabot_text or "")["updates"]
        gradle = next(u for u in updates if u["package-ecosystem"] == "gradle" and u["directory"] == "/")
        whole = {e["dependency-name"] for e in gradle.get("ignore", []) if set(e) == {"dependency-name"}}
    except (yaml.YAMLError, KeyError, TypeError, StopIteration):
        return [f"{DEPENDABOT}: no gradle updates for / that can be read"]
    problems = [
        f"{DEPENDABOT}: the gradle updates must ignore {n} (licence gate test data in build.gradle.kts, with no declared version to update)"
        for n in sorted(data - declared - whole)
    ]
    problems += [f"{DEPENDABOT}: ignores {n}, a dependency the build declares with a version: its real updates would stop" for n in sorted(whole & declared)]
    problems += [
        f"{DEPENDABOT}: ignores {n}, which is not licence gate test data in build.gradle.kts: remove the stale entry" for n in sorted(whole - data - declared)
    ]
    return problems


def _read(path: Path) -> str | None:
    return path.read_text(encoding="utf-8") if path.is_file() else None


def _nested_settings(root: Path, rel: str, blocks: tuple[str, ...]) -> list[str]:
    text = _read(root / rel)
    if text is None:
        return [f"{rel} missing"]
    return [f"{rel}: {p.removeprefix('settings.gradle.kts: ')}" for p in check_settings(text, blocks)]


def _other_settings(root: Path, rel: str) -> list[str]:
    """Gradle selects settings.gradle over settings.gradle.kts in the same directory, so one beside the checked file means the check
    reads a file Gradle ignores (os.path.lexists: a directory or a broken symlink of that name counts too)."""
    rel = f"{rel}settings.gradle"
    if os.path.lexists(root / rel):
        return [f"{rel} exists: Gradle selects it instead of settings.gradle.kts, the only settings file this check reads"]
    return []


def main(root: str | Path) -> int:
    root = Path(root)
    problems = check_settings((root / "settings.gradle.kts").read_text(encoding="utf-8"))
    for rel in ("", "build-logic/", f"{FIXTURE}/"):
        problems += _other_settings(root, rel)
    problems += check_properties((root / "gradle.properties").read_text(encoding="utf-8"))
    meta = root / "gradle" / META
    problems += check_verification(
        meta.read_text(encoding="utf-8") if meta.is_file() else None,
        (root / "gradle.properties").read_text(encoding="utf-8"),
        (root / "scripts" / "verify.sh").read_text(encoding="utf-8"),
    )
    # M1-69 (issue 217 item 4): the nested builds. build-logic is an included build, so the root metadata covers its artifacts and the
    # root gradle.properties applies, but its settings file has its own repositories. The fixture is a separate build with its own.
    problems += _nested_settings(root, "build-logic/settings.gradle.kts", BLOCKS)
    problems += _nested_settings(root, f"{FIXTURE}/settings.gradle.kts", BLOCKS[:1])
    fixture_props = _read(root / FIXTURE / "gradle.properties")
    if fixture_props is None:
        problems.append(f"{FIXTURE}/gradle.properties missing")
    else:
        problems += check_properties(fixture_props, f"{FIXTURE}/gradle.properties")
        off = [p for p in check_verification(None, fixture_props) if p.startswith("gradle.properties")]
        problems += _relabel(off, "gradle.properties", f"{FIXTURE}/gradle.properties")
    catalog = re.search(r'(?m)^licensee\s*=\s*"([^"]+)"', _read(root / "gradle" / "libs.versions.toml") or "")
    if catalog is None:
        problems.append("gradle/libs.versions.toml: no licensee version")
    else:
        problems += check_fixture_metadata(_read(root / FIXTURE / "gradle" / META), catalog[1])
    build_text = (root / "build.gradle.kts").read_text(encoding="utf-8")
    problems += check_gate_command(build_text)
    problems += check_gate_data_ignores(_read(root / DEPENDABOT), build_text, declared_dependencies(root))
    for p in problems:
        print(f"gradle-repos: {p}")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else Path(__file__).resolve().parent.parent))
