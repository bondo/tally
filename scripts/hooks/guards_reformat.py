"""Hunks of a `git diff -U0` that are a pure ruff-format reformat of Python code (M1-205, PR 661; used by scripts/guards.sh).

Reads the diff on stdin and prints the number of every such hunk, comma-terminated on one line (`,2,5,`). The number counts
every `@@` line of the diff from 1, as guards.sh does. A hunk counts only in a .py file (old and new path) and only when the
removed and the added lines give the same tokens after what ruff format changes, and nothing else:
  - indentation, blank lines and the line breaks inside brackets (NL tokens);
  - the quote style of a string (a STRING compares by its value, an f-string by its parts with the quotes made equal);
  - the trailing comma of an exploded call, set, dict or list display, but not of a tuple, a subscript or the brackets after a
    keyword (`assert (x,)` is a tuple, `x[1,]` indexes with one): a comma goes only before a closer whose opener follows a
    non-keyword name or a closing bracket (a call), or is a list or dict display;
  - the parentheses around string literals alone after `=`.
A comment, a statement end, a name, a number, an operator or a bracket that differs makes the hunk a real change.
"""

import ast
import io
import keyword
import sys
import tokenize

SKIP = {tokenize.NL, tokenize.INDENT, tokenize.DEDENT, tokenize.ENDMARKER}
FSTART = getattr(tokenize, "FSTRING_START", None)
FEND = getattr(tokenize, "FSTRING_END", None)
CLOSER = {")": "(", "]": "[", "}": "{"}


def tokens(lines):
    """The (type, text) tokens of the lines without their indentation, or None when they do not tokenize."""
    text = "\n".join(s for s in (ln.strip() for ln in lines) if s) + "\n"
    if '"""' in text or "'''" in text:
        return None  # a multi-line string keeps its indentation: leave it to the line rules
    out = []
    try:
        for t in tokenize.generate_tokens(io.StringIO(text).readline):
            if t.type in SKIP:
                continue
            if t.type == tokenize.ERRORTOKEN:
                return None
            out.append((t.type, t.string.rstrip() if t.type == tokenize.COMMENT else t.string))
    except tokenize.TokenError as e:
        if "EOF in multi-line" not in str(e):  # the hunk starts or ends inside a bracket: fine
            return None
    except (IndentationError, SyntaxError):
        return None
    return out


def value(typ, s):
    """The token as the code sees it: a string by its value, an f-string quote made equal, anything else as written."""
    if typ == tokenize.STRING:
        try:
            return typ, repr(ast.literal_eval(s))
        except (ValueError, SyntaxError):
            return typ, s
    if FSTART is not None and typ in (FSTART, FEND):
        return typ, s[:-1] + '"'
    return typ, s


def call_like(prev):
    """The `(` after this token is a call (or a definition's parameters): a name that is no keyword, or a closing bracket."""
    return prev is not None and ((prev[0] == tokenize.NAME and not keyword.iskeyword(prev[1])) or (prev[0] == tokenize.OP and prev[1] in (")", "]")))


def canon(toks):
    """The tokens with the trailing commas and the parentheses around lone string literals dropped."""
    toks = [value(*t) for t in toks]
    out, stack = [], []  # stack: (opener, a trailing comma may go)
    for i, t in enumerate(toks):
        prev = toks[i - 1] if i else None
        nxt = toks[i + 1] if i + 1 < len(toks) else None
        if t[0] == tokenize.OP and t[1] in "([{":
            index = t[1] == "[" and prev is not None and (call_like(prev) or prev[0] == tokenize.STRING)
            stack.append((t[1], (t[1] == "(" and call_like(prev)) or (t[1] == "[" and not index) or t[1] == "{"))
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


def same(removed, added):
    a, b = tokens(removed), tokens(added)
    return a is not None and b is not None and canon(a) == canon(b)


def reformat_hunks(diff):
    hunks, n, py, old, new = [], 0, False, None, None
    removed, added, todo = [], [], 0  # lines of the current hunk and the lines of it still to come
    path = [None, None]

    def close():
        if n and py and (removed or added) and same(removed, added):
            hunks.append(n)

    for line in diff.split("\n"):
        if todo > 0 and line[:1] in ("-", "+"):
            (removed if line[0] == "-" else added).append(line[1:])
            todo -= 1
            continue
        if line.startswith("\\"):
            continue
        if line.startswith("@@"):
            close()
            n += 1
            removed, added = [], []
            parts = line.split()  # @@ -a,b +c,d @@
            old = int(parts[1][1:].split(",")[1]) if "," in parts[1] else 1
            new = int(parts[2][1:].split(",")[1]) if "," in parts[2] else 1
            todo = old + new
            continue
        if line.startswith("diff --git "):
            close()
            n, removed, added, todo, py, path = n, [], [], 0, False, [None, None]
        elif line.startswith("--- "):
            path[0] = line[4:]
        elif line.startswith("+++ "):
            path[1] = line[4:]
            py = all(p is not None and p[:2] in ("a/", "b/") and p.endswith(".py") for p in path)
    close()
    return hunks


def main():
    hunks = reformat_hunks(sys.stdin.read())
    print("," + "".join(f"{h}," for h in hunks) if hunks else ",")


if __name__ == "__main__":
    main()
