"""Hunks of a `git diff -U0` that belong to a pure ruff-format reformat of a Python file (M1-205, PR 661; used by scripts/guards.sh).

Usage: git diff -U0 BASE HEAD | python3 -I scripts/hooks/guards_reformat.py BASE HEAD

Prints the number of every such hunk, comma-terminated on one line (`,2,5,`; `,` for none). The number counts every `@@` line of the
diff from 1, as guards.sh does. A file counts only when it is a .py file on both sides and the whole old file (BASE) and the whole
new file (HEAD) give the same Python tokens once what ruff format changes is set aside, and nothing else:
  - blank lines, the width of an indentation and the line breaks inside brackets (an indent or a dedent still counts);
  - the quote style of a string and the line breaks between adjacent string literals (a string compares by its value, adjacent
    literals as one string; an f-string compares as written, with only its quote characters made `"`);
  - the trailing comma of an exploded call, set, dict or list display, but not of a tuple, a subscript (also after a string, an
    f-string or a soft-keyword name such as `match[x]`) or the brackets after a keyword (`assert (x,)`, `match (x,)`): a comma goes
    only before a closer whose opener follows a name that is no keyword, or a closing bracket (a call), or is a list, set or dict
    display (a `[` counts as a display only after no name but a hard keyword);
  - the parentheses around string literals alone after `=`.
A comment, a statement end, a name, a number, an operator, a bracket or the text of a string that differs makes the file a real change:
none of its hunks is a reformat. Reading the whole file is what tells a multi-line string from code.

A file with other changes still has its annotation hunks (M6-05.1.2.2.2): a hunk whose old and new lines give the same Python tokens
once the parameter annotations of a `def` (`: type` after a parameter name, up to its default or the next comma), its return annotation
(`-> type`) and the trailing comma of its parameter list are dropped, and that drops at least one token, only annotated the code.
A multi-line token (a string) that crosses the edge of the hunk, a changed token and a comment that differs make it a real change.
"""

import ast
import io
import keyword
import subprocess
import sys
import tokenize
from typing import Any

Tok = tuple[int, Any]  # (token type, text; the value of a plain string after value())
SKIP = {tokenize.NL, tokenize.ENDMARKER}
FSTART = getattr(tokenize, "FSTRING_START", None)  # Python 3.12 and later split an f-string into tokens
FEND = getattr(tokenize, "FSTRING_END", None)
FSTR = -2  # a whole f-string as one token, compared as written
CLOSER = {")": "(", "]": "[", "}": "{"}
KEYWORDS = set(keyword.kwlist) | set(keyword.softkwlist)
HARD = set(keyword.kwlist)  # a soft keyword (`match`, `case`, `_`, `type`) is a name too: `match[x]` is a subscript


def fstring(rows: list[str], first: tokenize.TokenInfo, last: tokenize.TokenInfo) -> str:
    """The source of an f-string from its FSTRING_START to its FSTRING_END as written, only its quote characters made `"`."""
    (r1, c1), (r2, c2) = first.start, last.end
    src = rows[r1 - 1][c1:c2] if r1 == r2 else "\n".join([rows[r1 - 1][c1:], *rows[r1 : r2 - 1], rows[r2 - 1][:c2]])
    quote = first.string.lstrip("rRfFbBuU")
    if not quote.startswith("'") or not src.endswith(quote):
        return src
    return first.string[: -len(quote)] + '"' * len(quote) + src[len(first.string) : -len(quote)] + '"' * len(quote)


Row = tuple[Tok, int, int]  # a token with the first and the last row of its text


def scan(text: str) -> list[Row] | None:
    """The tokens of a Python source with their rows, or None when it does not tokenize."""
    out: list[Row] = []
    rows, depth, first = text.split("\n"), 0, None
    try:
        for t in tokenize.generate_tokens(io.StringIO(text).readline):
            if t.type == FSTART:
                first = first if depth and first else t
                depth += 1
            elif t.type == FEND:
                depth -= 1
                if depth == 0:
                    assert first is not None
                    out.append(((FSTR, fstring(rows, first, t)), first.start[0], t.end[0]))
            if depth or t.type in SKIP or t.type == FEND:
                continue
            if t.type == tokenize.ERRORTOKEN:
                return None
            if t.type in (tokenize.INDENT, tokenize.DEDENT):
                out.append(((t.type, ""), t.start[0], t.end[0]))  # the block structure counts, the width of the indentation does not
            else:
                out.append(((t.type, t.string.rstrip() if t.type == tokenize.COMMENT else t.string), t.start[0], t.end[0]))
    except (tokenize.TokenError, IndentationError, SyntaxError):
        return None
    return out if depth == 0 else None


def tokens(text: str) -> list[Tok] | None:
    """The (type, text) tokens of a Python source, or None when it does not tokenize."""
    rows = scan(text)
    return None if rows is None else [t for t, _, _ in rows]


RAW = -1  # a string token that is no plain literal: compared as written, never joined
STRINGS = (tokenize.STRING, RAW, FSTR)  # a `[` after any of these is a subscript


def value(typ: int, s: str) -> Tok:
    """The token as the code sees it: a plain string by its value, anything else (an f-string too) as written."""
    if typ == tokenize.STRING:
        try:
            return typ, ast.literal_eval(s)
        except (ValueError, SyntaxError):
            return RAW, s
    return typ, s


def join_strings(toks: list[Tok]) -> list[Tok]:
    """Adjacent string literals are one string to Python (`"a " "b"` is `"a b"`), and ruff format joins them when they fit."""
    out: list[Tok] = []
    for t in toks:
        if out and t[0] == tokenize.STRING and out[-1][0] == tokenize.STRING and type(t[1]) is type(out[-1][1]):
            out[-1] = (tokenize.STRING, out[-1][1] + t[1])
        else:
            out.append(t)
    return out


def call_like(prev: Tok | None, words: set[str] = KEYWORDS) -> bool:
    """What follows is the arguments of a call or a subscript: a name that is no keyword (in `words`), or a closing bracket."""
    return prev is not None and ((prev[0] == tokenize.NAME and prev[1] not in words) or (prev[0] == tokenize.OP and prev[1] in (")", "]", "}")))


def canon(toks: list[Tok]) -> list[Tok]:
    """The tokens with the trailing commas and the parentheses around lone string literals dropped."""
    toks = join_strings([value(*t) for t in toks])
    out: list[Tok] = []
    stack: list[tuple[str, bool]] = []  # (opener, a trailing comma may go)
    for i, t in enumerate(toks):
        prev = toks[i - 1] if i else None
        nxt = toks[i + 1] if i + 1 < len(toks) else None
        if t[0] == tokenize.OP and t[1] in ("(", "[", "{"):
            if t[1] == "(":
                droppable = call_like(prev)
            elif t[1] == "[":
                droppable = not (call_like(prev, HARD) or (prev is not None and prev[0] in STRINGS))
            else:
                droppable = True
            stack.append((t[1], droppable))
        elif t[0] == tokenize.OP and t[1] in CLOSER and stack and stack[-1][0] == CLOSER[t[1]]:
            stack.pop()
        elif t == (tokenize.OP, ",") and nxt and nxt[0] == tokenize.OP and nxt[1] in CLOSER and stack and stack[-1][1] and stack[-1][0] == CLOSER[nxt[1]]:
            continue
        out.append(t)
    i = 0
    while i < len(out):  # `= ( "a" "b" )` is `= "a" "b"`
        if out[i] == (tokenize.OP, "=") and i + 1 < len(out) and out[i + 1] == (tokenize.OP, "("):
            j = i + 2
            while j < len(out) and out[j][0] == tokenize.STRING:
                j += 1
            if j > i + 2 and j < len(out) and out[j] == (tokenize.OP, ")"):
                del out[j]
                del out[i + 1]
        i += 1
    return out


def show(rev: str, path: str) -> str | None:
    r = subprocess.run(["git", "show", f"{rev}:{path}"], capture_output=True, check=False)
    return r.stdout.decode("utf-8") if r.returncode == 0 else None


OPEN, SHUT = {"(", "[", "{"}, {")", "]", "}"}


def op(rows: list[Row], i: int) -> str | None:
    """The text of the operator token i, or None for any other token or none."""
    return rows[i][0][1] if 0 <= i < len(rows) and rows[i][0][0] == tokenize.OP else None


def header_end(rows: list[Row], i: int) -> int | None:
    """The index of the `(` of the parameter list of the `def` whose keyword is token i (a `[T]` type parameter list is stepped over)."""
    j = i + 2  # `def`, the name
    if op(rows, j) == "[":
        depth = 0
        while j < len(rows):
            depth += (op(rows, j) in OPEN) - (op(rows, j) in SHUT)
            j += 1
            if depth == 0:
                break
    return j if op(rows, j) == "(" else None


def annotation_marks(rows: list[Row]) -> set[int]:
    """The indexes of the tokens that are only annotations in the parameter lists and the return types of the `def`s of the file:
    `: type` up to the default or the next comma, the trailing comma before the `)`, and `-> type` up to the colon of the header."""
    gone: set[int] = set()
    for i, ((typ, text), _, _) in enumerate(rows):
        start = header_end(rows, i) if (typ, text) == (tokenize.NAME, "def") and i + 2 < len(rows) else None
        if start is None:
            continue
        depth, prev, default, lambdas, j = 0, "(", False, 0, start  # lambdas: the `lambda`s of the default whose `:` has not come yet
        while j < len(rows):
            o = op(rows, j)
            depth += (o in OPEN) - (o in SHUT)
            if depth == 0:
                break
            if depth == 1 and j > start:
                if default and rows[j][0] == (tokenize.NAME, "lambda"):
                    lambdas += 1  # the commas up to its `:` separate its own parameters, not those of the def
                elif default and o == ":" and lambdas:
                    lambdas -= 1
                elif default and o == "," and not lambdas:
                    default = False
                elif o == "=":
                    default = True
                elif not default and rows[j][0][0] == tokenize.NAME and prev in ("(", ",", "*", "**") and op(rows, j + 1) == ":":
                    k, deep = j + 1, 0
                    while k < len(rows):
                        ok = op(rows, k)
                        deep += (ok in OPEN) - (ok in SHUT)
                        if deep < 0 or (deep == 0 and ok in (",", "=")):
                            break
                        if rows[k][0][0] != tokenize.COMMENT:  # a comment is never an annotation: it is compared
                            gone.add(k)
                        k += 1
                    j = k - 1
            prev = op(rows, j) or "name"
            j += 1
        if j >= len(rows):
            continue
        last = j - 1
        while last in gone:
            last -= 1
        if last > start and op(rows, last) == ",":
            gone.add(last)
        if op(rows, j + 1) == "->":
            k, deep = j + 1, 0
            while k < len(rows):
                ok = op(rows, k)
                deep += (ok in OPEN) - (ok in SHUT)
                if deep == 0 and ok == ":" and k > j + 1:
                    break
                if rows[k][0][0] != tokenize.COMMENT:
                    gone.add(k)
                k += 1
    return gone


def hunk_tokens(rows: list[Row], gone: set[int], lo: int, hi: int) -> tuple[list[Tok], bool] | None:
    """The kept tokens of the rows lo..hi, and whether any was dropped; None when a token crosses the edge of the range."""
    out: list[Tok] = []
    dropped = False
    for i, (t, first, last) in enumerate(rows):
        if last < lo or first > hi:
            continue
        if first < lo or last > hi:
            return None
        if i in gone:
            dropped = True
        else:
            out.append(t)
    return out, dropped


def annotation_hunks(old: str, new: str, hunks: list[tuple[int, int, int, int, int]]) -> list[int]:
    """The hunks (number, old start, old count, new start, new count) of a file that only add or drop annotations."""
    ra, rb = scan(old), scan(new)
    if ra is None or rb is None:
        return []
    ga, gb = annotation_marks(ra), annotation_marks(rb)
    out = []
    for n, a, b, c, d in hunks:
        x = hunk_tokens(ra, ga, a, a + b - 1)
        y = hunk_tokens(rb, gb, c, c + d - 1)
        if x is not None and y is not None and x[0] == y[0] and (x[1] or y[1]):
            out.append(n)
    return out


def reformat_hunks(diff: str, base: str, head: str) -> list[int]:
    files: list[list[Any]] = []  # [old path, new path, (number, old start, old count, new start, new count) of every hunk]
    n, todo = 0, 0
    for line in diff.split("\n"):
        if todo > 0 and line[:1] in ("-", "+"):
            todo -= 1
        elif line.startswith("\\"):
            continue
        elif line.startswith("@@"):
            n += 1
            parts = line.split()  # @@ -a,b +c,d @@
            span = [(int(p[1:].split(",")[0]), int(p[1:].split(",")[1]) if "," in p else 1) for p in parts[1:3]]
            todo = span[0][1] + span[1][1]
            if files:
                files[-1][2].append((n, span[0][0], span[0][1], span[1][0], span[1][1]))
        elif line.startswith("diff --git "):
            todo = 0
            files.append([None, None, []])
        elif line.startswith("--- ") and files:
            files[-1][0] = line[4:]
        elif line.startswith("+++ ") and files:
            files[-1][1] = line[4:]
    out = []
    for old, new, hunks in files:
        if not hunks or not (old and new and old.startswith("a/") and new.startswith("b/") and old.endswith(".py") and new.endswith(".py")):
            continue
        a, b = show(base, old[2:]), show(head, new[2:])
        if a is None or b is None:
            continue
        ta, tb = tokens(a), tokens(b)
        if ta is not None and tb is not None and canon(ta) == canon(tb):
            out += [h[0] for h in hunks]
        else:
            out += annotation_hunks(a, b, hunks)
    return sorted(out)


def main() -> None:
    args = sys.argv[1:]
    if len(args) != 2:
        print(",")
        return
    hunks = reformat_hunks(sys.stdin.read(), args[0], args[1])
    print("," + "".join(f"{h}," for h in hunks) if hunks else ",")


if __name__ == "__main__":
    main()
