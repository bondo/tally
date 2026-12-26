#!/usr/bin/env python3
"""Claude Code PreToolUse guard (PLAN section 5.3). Exit 2 = deny (stderr is shown to the agent).

Denies:
  * git commit/push/merge/am --no-verify (also abbreviated), hook-path and alias overrides (-c, config, GIT_CONFIG_*)
  * git push --force / -f / +refspec, and any push to main/master (also HEAD:heads/main, upstream-tracked bare pushes)
  * destructive worktree commands (reset --hard, checkout -f/--/<tree> <path>, restore, clean -f, stash, ...)
    while the working tree has uncommitted changes; reset --hard is always denied on main/master
  * writes to process files (CLAUDE.md, REVIEW.md, agents/, .claude/, scripts/guards.sh, ...) unless the session
    was started with TALLY_TASK=tooling (only that name since M1-94);
    writes to .git/config and .git/hooks/ are never allowed

How it works: the command is tokenised like a shell (quotes, heredocs, newlines, $(...), redirects, wrappers such as
timeout/sudo/env/xargs/bash -c) and each simple command is checked. Quoted text and heredoc bodies are data, not commands.
Paths are resolved against the project root (CLAUDE_PROJECT_DIR, this script's repo, the git root of the cwd and of the file),
never only the hook's cwd.

Best effort by nature (shell is expressive). CODEOWNERS and branch protection are the real control.
Fails closed: an unparseable command that mentions git or a protected path is denied.
"""

import hashlib
import json
import os
import fnmatch
import glob
import itertools
import re
import shlex
import stat
import subprocess
import sys

PROTECTED = (
    "CLAUDE.md",
    "REVIEW.md",
    "agents/",
    ".claude/",
    ".github/",
    ".githooks/",
    "scripts/guards.sh",
    "scripts/pr_size.py",  # guards.sh takes the PR size from it (M2-144.1)
    "scripts/test_pr_size.py",
    "scripts/install-hooks.sh",
    "scripts/merge_ready.py",  # the merge agent runs it
    "scripts/test_merge_ready.py",
    "scripts/repo_slug.py",  # merge_ready.py imports it (M1-85)
    "scripts/test_repo_slug.py",
    "scripts/test_process_docs.py",  # the document checks that left scripts/hooks/ (M2-207)
    "scripts/mark-ready.sh",  # the project allow rules approve these paths; see PINNED_WRAPPERS below
    "scripts/update-branch.sh",
    "scripts/hooks/",
    ".tools/",  # linter binaries that the allow rules in .claude/settings.json run
    "scripts/install_linters.sh",
    "scripts/linters.pins",
)
# The allow rules `Bash(scripts/mark-ready.sh *)` and `Bash(scripts/update-branch.sh *)` approve any command that starts with that text. So: a
# file with such a name is a process file in every directory, and a command that runs one is allowed only as exactly `scripts/<name> <arguments>`
# from the project root (the arguments are fixed per wrapper, see PINNED_WRAPPERS).
# Writes to the file cannot all be caught by name (sed -i scripts/*.sh, cp -t scripts, tar, git apply), so its content is checked when it runs:
# the wrapper must be a regular file, not a symlink, with exactly its SHA-256. A legitimate edit of a wrapper updates its line in guard.pins in the
# same reviewed tooling PR (test_guard_pins.py fails until it does).
# M2-244 (#1343): the pins are data in guard.pins beside this file, not code here, so that a merge conflict on a pin line cannot break the guard.
PIN_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "guard.pins")
PIN_LINE = re.compile(r"([0-9a-f]{64})  (\S+)")  # the sha256sum form
MARK_READY = "mark-ready.sh"
PR_NUMBER = re.compile(r"[1-9][0-9]{0,5}")
HEX40 = re.compile(r"[0-9a-f]{40}")
# wrapper file name -> the argument patterns; the exact call is `scripts/<name> <arg> <arg>...`
PINNED_WRAPPERS = {MARK_READY: (PR_NUMBER,), "update-branch.sh": (PR_NUMBER, HEX40)}
# R5-02: a word that names a wrapper, also after unquoting (`scripts/mark-ready.sh\\ 1` is one word): a path component that is exactly
# a wrapper name, then whitespace, a slash or the end. Names such as mark-ready.sh.md or xmark-ready.sh do not match.
WRAPPER_WORD = re.compile(r"(^|/)(" + "|".join(map(re.escape, PINNED_WRAPPERS)) + r")(\s|/|$)")
# R2-01 of #237: a program is routed to the exact-call check by the START of its name (no boundary), because quotes and a line continuation make bash
# run `scripts/mark-ready.sh12` for `scripts/mark-ready.sh""<backslash-newline>12`, a file the boundary form above does not recognise.
WRAPPER_PREFIX = re.compile(r"(^|/)(" + "|".join(map(re.escape, PINNED_WRAPPERS)) + r")")
# Owner request, 2026-11-24: the allow rule `Bash(python3 -I scripts/merge_ready.py *)` approves any command that starts with that text. So a
# command that runs a merge_ready.py is allowed only as the whole command, exactly MERGE_READY_WHOLE, from the project root, while
# scripts/merge_ready.py and scripts/repo_slug.py (which it imports) are regular files with their SHA-256 pins and nothing in scripts/ can be imported
# in place of a standard library module or repo_slug.py (merge_ready.py puts scripts/ first on sys.path; see merge_ready_shadow). A legitimate edit
# of either file updates its line in guard.pins in the same reviewed tooling PR (test_guard_merge_ready.py fails until it does). Owner decision
# 7412178313 item 1 on #545: the orchestrator runs the call itself, so the checkout must also be a clean one of origin/main (merge_ready_checkout_problem).
MERGE_READY_FILES = ("merge_ready.py", "repo_slug.py")
PINNED_PATHS = tuple("scripts/" + n for n in (*PINNED_WRAPPERS, *MERGE_READY_FILES))  # guard.pins holds one line for each, and no other
MERGE_KINDS = ("working-draft-docs", "tasks-sync", "dependabot", "general")  # merge_ready.KINDS without owner-batch, which takes --approval
MERGE_READY_WHOLE = re.compile(
    r"python3 -I scripts/merge_ready\.py(?: --wait)?(?: --approval [1-9][0-9]{0,19} "
    + PR_NUMBER.pattern
    + " "
    + HEX40.pattern
    + r" owner-batch| "
    + PR_NUMBER.pattern
    + " "
    + HEX40.pattern
    + " (?:"
    + "|".join(MERGE_KINDS)
    + "))"
)
MERGE_READY_NAME = re.compile(r"(^|/)merge_ready\.py")  # the start of the name, as WRAPPER_PREFIX: `merge_ready.py""<backslash-newline>12` runs too
# R1-01 of #387: what Python could import as repo_slug from scripts/ (a package, an extension, a cache file) is a process file to write; the run
# check (merge_ready_shadow) is the real control, because writes cannot all be caught by name.
REPO_SLUG_SHADOW = re.compile(r"(^|/)scripts/(__pycache__/)?repo_slug(\.|/|$)")
ALWAYS = (".git/config", ".git/config.worktree", ".git/hooks/")  # no session may write these (config.worktree: M1-252, extensions.worktreeConfig)
WORKTREE_CONFIG = re.compile(r"(^|/)\.git/worktrees/[^/]+/config\.worktree$")  # a linked worktree has its own config.worktree
# The PreToolUse matcher in .claude/settings.json names exactly these tools; test_settings_hooks.py pins it (a tool missing there is never checked).
GUARDED_TOOLS = ("Bash", "Edit", "Write", "MultiEdit", "NotebookEdit")
SHARED = {"main", "master"}
SCRIPT_ROOT = os.path.realpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
ASSIGN = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*\+?=")  # NAME=value and NAME+=value (bash appends)
MAIN_ASSIGN = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*=")  # the floor pass reads assignments as main did: this rule, at every position
GIT_CONFIG_NAME = re.compile(r"^(GIT_CONFIG(_GLOBAL|_SYSTEM|_PARAMETERS)?|GIT_CONFIG_KEY_[0-9]+)$")
ASSIGN_PARTS = re.compile(r"^([A-Za-z_][A-Za-z0-9_]*)(\+?)=(.*)$", re.S)
INDEXED = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*\[")  # bash never applies NAME[k]=v in front of a command, but still runs the command
SHELLS = {"bash", "sh", "zsh", "dash", "ksh", "ash"}
INTERPRETERS = re.compile(r"^(python[0-9.]*|node|nodejs|ruby|perl|php|deno|bun)$")
RESERVED = {"if", "then", "else", "elif", "fi", "do", "done", "while", "until", "for", "in", "case", "esac", "!", "{", "}", "function", "select", "coproc"}
# name -> (options that take a value, number of leading positional arguments to skip)
WRAPPERS = {
    "env": ({"-u", "-C", "--unset", "--chdir", "-S", "--split-string"}, 0),
    "sudo": (
        {
            "-u",
            "-g",
            "-h",
            "-p",
            "-C",
            "-U",
            "-r",
            "-t",
            "-D",
            "-R",
            "-T",
            "--user",
            "--group",
            "--host",
            "--close-from",
            "--chdir",
            "--prompt",
            "--chroot",
            "--role",
            "--type",
            "--other-user",
            "--command-timeout",
        },
        0,
    ),
    "doas": ({"-u", "-C"}, 0),
    "nice": ({"-n", "--adjustment"}, 0),
    "ionice": ({"-c", "-n", "-p", "-P", "-u", "--class", "--classdata", "--pid", "--pgid", "--uid"}, 0),  # -t (ignore) takes no value
    "timeout": ({"-s", "-k", "--signal", "--kill-after"}, 1),
    "nohup": (set(), 0),
    "coproc": (set(), 0),
    "command": (set(), 0),
    "exec": ({"-a"}, 0),
    "builtin": (set(), 0),
    "setsid": (set(), 0),
    "stdbuf": ({"-i", "-o", "-e", "--input", "--output", "--error"}, 0),
    "noglob": (set(), 0),  # zsh's precommand modifier, which Claude Code strips before matching Bash rules (R3-01 of #237)
    "unbuffer": (set(), 0),
    "busybox": (set(), 0),
    "watch": ({"-n", "-q", "--interval", "--equexit"}, 0),  # -d takes no separate value; without -x the words run with sh -c (unwrap)
    "flock": ({"-w", "-E", "--timeout", "--conflict-exit-code"}, 1),
    "xargs": (
        {
            "-I",
            "-n",
            "-P",
            "-d",
            "-E",
            "-L",
            "-s",
            "-a",
            "-R",
            "-S",
            "--arg-file",
            "--max-args",
            "--max-procs",
            "--max-chars",
            "--delimiter",
            "--process-slot-var",
        },
        0,
    ),
    "time": ({"-f", "-o", "--format", "--output"}, 0),
    "strace": ({"-o", "-e", "-p", "-s", "-u", "-E", "-a", "-b", "-I", "-P", "-X", "-O", "-S"}, 0),
    "ltrace": ({"-o", "-e", "-p", "-s", "-u", "-a", "-n", "-l"}, 0),
    "chrt": (set(), 1),
    "taskset": ({"-c", "--cpu-list"}, 1),  # the mask is a positional unless -c/--cpu-list is used
    "caffeinate": ({"-t", "-w"}, 0),
    # #283: runners that exec a program (-c/--command strings are read by command_strings)
    "su": ({"-g", "-G", "-s", "-w", "-c", "--group", "--supp-group", "--shell", "--whitelist-environment", "--command", "--session-command"}, 0),
    "runuser": (
        {"-u", "-g", "-G", "-s", "-w", "-c", "--user", "--group", "--supp-group", "--shell", "--whitelist-environment", "--command", "--session-command"},
        0,
    ),
    "chroot": ({"--userspec", "--groups"}, 1),
    "setpriv": (
        {
            "--reuid",
            "--regid",
            "--groups",
            "--ruid",
            "--euid",
            "--rgid",
            "--egid",
            "--inh-caps",
            "--bounding-set",
            "--ambient-caps",
            "--securebits",
            "--pdeathsig",
            "--selinux-label",
            "--apparmor-profile",
            "--landlock-access",
            "--landlock-rule",
            "--ptracer",
        },
        0,
    ),
    "nsenter": ({"-t", "-S", "-G", "--target", "--setuid", "--setgid"}, 0),
    "unshare": (
        {
            "-S",
            "-G",
            "-R",
            "-w",
            "--setuid",
            "--setgid",
            "--root",
            "--wd",
            "--propagation",
            "--setgroups",
            "--map-user",
            "--map-group",
            "--map-users",
            "--map-groups",
            "--monotonic",
            "--boottime",
        },
        0,
    ),
}
# short options of a wrapper whose value is optional and attached (nsenter -m/tmp/t): the rest of the cluster is the value, the next word is the program
OPT_ARG = {"nsenter": "muinpCTUrw", "unshare": "muinpUCT"}
# runners that take a command string the shell runs (flock -c, su -c, runuser -c)
COMMAND_STRING = {"flock", "su", "runuser"}
MAIN_OPTS = {  # R5-03: main's option tables where this PR changed them; the floor pass parses wrapper options as main did
    "sudo": {"-u", "-g", "-h", "-p", "-C", "-U", "-r", "-t", "-D", "-R", "--user", "--group", "--host"},
    "ionice": {"-c", "-n", "-p", "-t"},
    "watch": {"-n", "-d"},
    "xargs": {"-I", "-n", "-P", "-d", "-E", "-L", "-s", "-a", "-R", "-S", "--arg-file"},
}
GIT_COMMON = {
    "send-pack",
    "checkout-index",
    "status",
    "log",
    "diff",
    "add",
    "commit",
    "push",
    "fetch",
    "pull",
    "branch",
    "checkout",
    "switch",
    "restore",
    "reset",
    "show",
    "merge",
    "rebase",
    "stash",
    "clean",
    "rm",
    "mv",
    "config",
    "remote",
    "tag",
    "cherry-pick",
    "am",
    "apply",
    "blame",
    "grep",
    "ls-files",
    "rev-parse",
    "init",
    "clone",
    "describe",
    "worktree",
    "update-ref",
    "read-tree",
    "symbolic-ref",
    "ls-remote",
    "reflog",
    "shortlog",
    "bisect",
    "archive",
    "show-ref",
    "for-each-ref",
    "cat-file",
    "merge-base",
    "rev-list",
    "notes",
}
RISKY_CONFIG = re.compile(r"(?i)^(core\.hookspath|extensions\.|alias\.|include(if\..*)?\.path|remote\..*\.(push|mirror)|push\.default)")
RISKY_CONFIG_ANY = re.compile(r"(?i)(core\.hookspath|extensions\.|alias\.|include(if\..*)?\.path|remote\..*\.(push|mirror)|push\.default)")  # in a value
CONFIG_FILE_VARS = {"GIT_CONFIG", "GIT_CONFIG_GLOBAL", "GIT_CONFIG_SYSTEM"}
HOME_GIT = re.compile(r"(^|/)\.gitconfig$|(^|/)\.config/git(/|$)")
ALL_ARGS_MUTATORS = {"rm", "rmdir", "unlink", "touch", "truncate", "chmod", "chown", "chgrp", "tee", "patch", "shred", "mv", "mkdir"}
DEST_LAST_MUTATORS = {"cp", "ln", "install", "rsync"}
CODE_WRITES = re.compile(
    r"open\s*\([^,)]+,\s*(?:mode\s*=\s*)?['\"][rwxabt+]*[wax+][rwxabt+]*['\"]|write_text|write_bytes|writeFile|File\.write"
    r"|(?<!stdout)(?<!stderr)\.write\s*\(|\bFileUtils\."
)
PROCESS_CALLS = re.compile(r"subprocess|os\.system|os\.popen|popen|execSync|execFileSync|child_process|spawn|\bsystem\s*\(|\bexec\s*\(|%x")
SENSITIVE_SUBS = {"send-pack", "checkout-index", "worktree", "reset", "push", "checkout", "restore", "clean", "stash", "commit", "config", "switch", "rm"}
# M1-94: TALLY_TASK only; the old name from before M1-91 no longer makes a session a tooling one.
TOOLING = os.environ.get("TALLY_TASK") == "tooling"


def deny(msg):
    print(f"BLOCKED by scripts/hooks/pretooluse_guard.py: {msg}", file=sys.stderr)
    sys.exit(2)


# ---------------------------------------------------------------- git helpers


def git_out(cwd, *args):
    try:
        r = subprocess.run(["git", *args], cwd=cwd, capture_output=True, text=True, timeout=15)
        return r.stdout.strip() if r.returncode == 0 else None
    except (OSError, subprocess.SubprocessError):
        return None


def dirty(cwd):
    out = git_out(cwd, "status", "--porcelain")
    return out is None or out != ""  # unknown state counts as dirty


def branch(cwd):
    return git_out(cwd, "branch", "--show-current") or ""


# ---------------------------------------------------------------- protected paths


def project_roots(cwd, extra=()):
    roots = []
    for p in (os.environ.get("CLAUDE_PROJECT_DIR"), SCRIPT_ROOT, git_out(cwd, "rev-parse", "--show-toplevel"), *extra):
        if p:
            r = os.path.realpath(p)
            if r not in roots:
                roots.append(r)
    return roots


def _kind(rel):
    if WORKTREE_CONFIG.search(rel):
        return "always"
    for pat in ALWAYS:
        if rel == pat.rstrip("/") or (pat.endswith("/") and rel.startswith(pat)):
            return "always"
    for pat in PROTECTED:
        if rel == pat.rstrip("/") or (pat.endswith("/") and rel.startswith(pat)):
            return "process"
    return None


def _suffix_kind(path):
    if HOME_GIT.search(path) or WORKTREE_CONFIG.search(path):
        return "always"
    for pats, kind in ((ALWAYS, "always"), (PROTECTED, "process")):
        for pat in pats:
            core = re.escape(pat.rstrip("/"))
            if re.search(r"(^|/)" + core + (r"(/|$)" if pat.endswith("/") else "$"), path):
                return kind
    return None


TILDE_DIR = re.compile(r"~([+-]?)(\d*)(?=/|$)")  # ~+ and ~0 are $PWD, ~- and ~N are other directories of the stack (#284)


GLOBSTAR = {"on": False}  # set by shopt -s globstar; without it ** is * (R2-02)


def glob_hits(path, cwd):
    """#284: the files that bash makes of a word with an unquoted * ? [ after the guard has read the line (no match: the word itself, judged as it is)."""
    if not re.search(r"[*?\[]", path) or "$" in path or "`" in path:
        return []
    if "[:" in path or sum(bool(re.search(r"[*?\[]", seg)) for seg in path.split("/")) > 3:  # POSIX classes differ; a deep walk could outlast the hook
        deny("a glob with a [:class:] or more than three wildcard path parts cannot be checked; write the path out")
    if GLOBSTAR["on"] and path.count("**") > 1:  # a second ** adds no match and makes the walk cubic
        deny("a glob with more than one ** cannot be checked; write the path out")
    path = path.replace("[^", "[!")  # bash reads [^x] as [!x]
    try:
        if GLOBSTAR["on"] and "**" in path.split("/"):  # after shopt -s globstar ** may match no directory, so it is read recursively
            hits = globstar_hits(path, cwd)
        else:
            hits = list(itertools.islice(glob.iglob(path, root_dir=cwd), BRACE_LIMIT + 1))
    except (OSError, ValueError):
        return []
    if len(hits) > BRACE_LIMIT:
        deny("a glob that matches thousands of files cannot be checked; narrow it")
    return sorted(hits)


GLOB_WALK = 20000  # R3-01: directory entries a ** walk may visit; the walk is bounded by its work, not by its matches


def segments_match(pats, comps):
    """R3-01: bash's match of path parts: ** is any run of parts that are not hidden, any other part is one fnmatch part (a leading . only by a .)."""
    if not pats:
        return not comps
    if pats[0] == "**":
        return any(segments_match(pats[1:], comps[j:]) for j in range(len(comps) + 1) if not any(c.startswith(".") for c in comps[:j]))
    return (
        bool(comps)
        and (not comps[0].startswith(".") or pats[0].startswith("."))
        and fnmatch.fnmatchcase(comps[0], pats[0])
        and segments_match(pats[1:], comps[1:])
    )


def globstar_hits(path, cwd):
    """R3-01: the files ** names under globstar. Like bash it does not descend into a symlinked directory (Python's recursive glob does, and two
    self-links branch without end) nor into a hidden one unless a dot part before the last names it (**/.claude/x; ** and * never do); more
    than GLOB_WALK entries is denied."""
    pats = [p for p in path.split("/") if p]
    k = next(i for i, p in enumerate(pats) if re.search(r"[*?\[]", p))
    lead = ("/" if path.startswith("/") else "") + "/".join(pats[:k])
    base, rest, hits, seen = os.path.join(cwd, lead) if lead else cwd, pats[k:], [], 0
    for top, dirs, files in os.walk(base):  # followlinks is False
        rel = os.path.relpath(top, base)
        comps = [] if rel == "." else rel.split(os.sep)
        seen += len(dirs) + len(files)
        if seen > GLOB_WALK:
            deny("a ** glob over that many files cannot be checked; narrow it")
        hits += [os.path.join(lead, *comps, e) for e in dirs + files if segments_match(rest, [*comps, e])]
        dirs[:] = [e for e in dirs if not e.startswith(".") or any(p.startswith(".") and fnmatch.fnmatchcase(e, p) for p in rest[:-1])]  # R4-01
    return hits


def protection(path, cwd):
    """'always' (git internals), 'process' (process files) or None."""
    if not path:
        return None
    globbed = getattr(path, "glob", False)
    if WRAPPER_WORD.search(path) or REPO_SLUG_SHADOW.search(path):
        return "process"
    proj = os.environ.get("CLAUDE_PROJECT_DIR")
    if proj:
        path = path.replace("${CLAUDE_PROJECT_DIR}", proj).replace("$CLAUDE_PROJECT_DIR", proj)
    path = path.replace("${PWD}", cwd).replace("$PWD", cwd)
    home = os.path.expanduser("~")
    path = path.replace("${HOME}", home).replace("$HOME", home)
    if (m := TILDE_DIR.match(path)) and m.end() > 1:  # expanduser does not know ~+ and ~-; any other directory is unknown, so it reads as an expansion
        path = (cwd if m.group(1) != "-" and int(m.group(2) or 0) == 0 else "$OLDPWD") + path[m.end() :]
    if path.startswith("~"):
        path = os.path.expanduser(path)
    if globbed:
        kinds = {protection(hit, cwd) for hit in glob_hits(path, cwd)}
        if kinds - {None}:
            return "always" if "always" in kinds else "process"
    if "$" in path or "`" in path:  # unknown expansion: judge by the tail of the path, conservatively
        bare = path  # R1-04: an unset variable is empty; R2-05: innermost first
        while (nb := re.sub(r"\$\{[^{}]*\}|\$\([^()]*\)|`[^`]*`", "", bare)) != bare:
            bare = nb
        bare = re.sub(r"\$[A-Za-z_][A-Za-z0-9_]*|\$[0-9@*#?$!-]", "", bare)  # R3-05: special parameters are empty in the Bash tool's shell
        # R1-04, R2-04 of #767: ${x}C*.md, ~-/C*.md, $(pwd)/C*.md ($D/* alone stays allowed)
        if globbed and re.search(r"[*?\[]", bare) and bare.lstrip("/") != "*":
            bases = [cwd] if not bare.startswith("/") else [cwd, *project_roots(cwd)]
            kinds = {protection(os.path.join(b, h), cwd) for b in bases for h in glob_hits(bare.lstrip("/"), b)}
            if kinds - {None}:
                return "always" if "always" in kinds else "process"
        loose = re.sub(r"\$\{[^}]*\}|\$\([^)]*\)", "", bare)  # R4-07: ${x#{} and $(: '(') hold a { or (, so the loop above leaves them
        kinds = {
            _suffix_kind(path),
            _suffix_kind(bare),
            _suffix_kind(loose),
            _suffix_kind(re.split(r"[)}'\"\\`]", path)[-1]),
            "process" if re.search(r"\$[({]", bare) else None,
        }  # an expansion the guard cannot strip may split any protected name
        return "always" if "always" in kinds else "process" if "process" in kinds else None
    abs_ = os.path.normpath(os.path.join(cwd, path))
    if HOME_GIT.search(os.path.realpath(abs_)):
        return "always"
    home_claude = os.path.realpath(os.path.join(home, ".claude"))  # M1-252: the user's own Claude settings, hooks and memory
    if (os.path.realpath(abs_) + os.sep).startswith(home_claude + os.sep):
        return "always"
    real_dir = os.path.realpath(abs_)  # R1-03 of #942: cp -r x/.claude ~/ , tar -C ~ and unzip -d ~ put files into ~/.claude from its parent
    if os.path.isdir(real_dir) and real_dir != home_claude and (home_claude + os.sep).startswith(real_dir.rstrip(os.sep) + os.sep):
        return "always"
    d = abs_
    while d and not os.path.isdir(d) and d != os.path.dirname(d):
        d = os.path.dirname(d)
    real = os.path.realpath(abs_)
    for root in project_roots(cwd, [git_out(d, "rev-parse", "--show-toplevel")] if os.path.isdir(d) else []):
        rel = os.path.relpath(real, root)
        if rel == ".." or rel.startswith(".." + os.sep):
            continue
        k = _kind(rel.replace(os.sep, "/"))
        if k:
            return k
    return None


def guard_path(path, cwd, what="write to"):
    k = protection(path, cwd)
    if k == "always":
        deny(f"{what} {path}: git config and hooks must not be edited (hooks are installed by scripts/install-hooks.sh)")
    if k == "process" and not TOOLING:
        deny(
            f"{what} {path}: it is a process file (CLAUDE.md, REVIEW.md, agents/, .claude/, .github/, hooks). "
            "Only sessions started with TALLY_TASK=tooling may edit it; ask the owner."
        )


# ---------------------------------------------------------------- shell tokeniser


class Cmd:
    def __init__(self):
        self.words, self.writes, self.subs, self.heredocs = [], [], [], []  # heredocs also holds here-strings
        self.group = None  # "open"/"close" marker for ( ) groups: a subshell's cd must not leak
        self.piped = None  # the command whose output feeds this one through a pipe
        self.gettext = False  # a word starts with $"...", which bash translates when it parses the line
        self.maybe = False  # #282: may not run, or runs in a subshell (after && || or &, in a pipeline): its assignments do not hold
        self.scoped = False  # #282: maybe, or inside an if, loop, case or { } body (set by check_command_string)
        self.prog_first = False  # the first word is a program, never an assignment (find -exec, a command name from a variable)

    def empty(self):
        return not (self.words or self.writes or self.subs or self.heredocs or self.group)


BRANCH_SUBS = ("$(git branch --show-current)", "$(git rev-parse --abbrev-ref HEAD)")
WORD = re.compile(r"[A-Za-z_][A-Za-z0-9_]*")
HEREDOC_START = re.compile(r"<<-?[ \t]*(['\"]?)\\?([A-Za-z_][A-Za-z0-9_]*)\1")


def find_backtick(src, i):
    n = len(src)
    while i < n:
        if src[i] == "\\":
            i += 2
            continue
        if src[i] == "`":
            return i
        i += 1
    raise ValueError("unterminated backtick")


def find_close(src, i):
    """Index of the ')' that closes a '$(' whose body starts at i. Aware of quotes and heredocs."""
    depth, n = 1, len(src)
    at_cmd, in_case, after_time = True, False, False  # `case` only starts a statement in command position; quotes and heredoc bodies are skipped below
    while i < n:
        c = src[i]
        if c in " \t":
            i += 1
            continue
        was_cmd = at_cmd
        at_cmd = c in ";&|(\n{!"  # '!' negates a pipeline: the next word is still in command position
        if c == "-" and after_time:  # time -p
            while i < n and src[i] not in " \t\n":
                i += 1
            at_cmd = True
            continue
        after_time = False
        if c.isalpha() or c == "_":
            w = WORD.match(src, i).group(0)
            if was_cmd and w == "case":
                in_case = True
            elif in_case and w == "in":
                raise ValueError("case statement inside $(")  # its patterns' ')' would end the $( early
            at_cmd = w in ("then", "do", "else", "elif", "if", "while", "until") or (was_cmd and w == "time")
            after_time = was_cmd and w == "time"
            i += len(w)
            continue
        if c == "\\":
            i += 2
            continue
        if c == "'":
            j = src.find("'", i + 1)
            if j < 0:
                raise ValueError("unterminated quote")
            i = j + 1
            continue
        if c == '"':
            i += 1
            while i < n and src[i] != '"':
                i += 2 if src[i] == "\\" else 1
            if i >= n:
                raise ValueError("unterminated quote")
            i += 1
            continue
        if c == "<" and src.startswith("<<", i) and not src.startswith("<<<", i):
            m = HEREDOC_START.match(src, i)
            if m:
                nl = src.find("\n", m.end())
                pos = n if nl < 0 else nl + 1
                while pos < n:
                    e = src.find("\n", pos)
                    line = src[pos:] if e < 0 else src[pos:e]
                    pos = n if e < 0 else e + 1
                    if line.rstrip("\r").lstrip("\t" if "-" in m.group(0)[:3] else "") == m.group(2):
                        break
                i = pos
                continue
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return i
        i += 1
    raise ValueError("unterminated $(")


def extract_subs(text):
    subs, i = [], 0
    while i < len(text):
        if text[i] == "\\":
            i += 2
        elif text.startswith("$(", i):
            j = find_close(text, i + 2)
            subs.append(text[i + 2 : j])
            i = j + 1
        elif text[i] == "`":
            j = find_backtick(text, i + 1)
            subs.append(text[i + 1 : j])
            i = j + 1
        else:
            i += 1
    return subs


def ansi_c(s, strict=False):
    def rep(m):
        t = m.group(1)
        simple = {
            "n": "\n",
            "t": "\t",
            "r": "\r",
            "\\": "\\",
            "'": "'",
            '"': '"',
            "e": "\x1b",
            "E": "\x1b",
            "a": "\a",
            "b": "\b",
            "f": "\f",
            "v": "\v",
            "?": "?",
        }
        if t in simple:
            return simple[t]
        if t[0] == "c" and len(t) == 2:
            return chr(ord(t[1]) & 0x1F)
        if len(t) == 1 and t not in "01234567":
            return "\\" + t  # an unknown escape keeps its backslash, as in bash
        if t[0] == "x":
            return chr(int(t[1:], 16))
        if t[0] in "uU":
            try:
                return chr(int(t[1:], 16))
            except ValueError:
                if strict:  # R5-03: main could not parse such a line, and its fallback denied it; the floor pass keeps that
                    raise
                return m.group(0)  # out of range: bash keeps the text, and the lexer must not fail where bash does not
        return chr(int(t, 8) & 0xFF)

    return re.sub(r"\\(x[0-9a-fA-F]{1,2}|u[0-9a-fA-F]{1,4}|U[0-9a-fA-F]{1,8}|[0-7]{1,3}|c.|.)", rep, s)


class Word(str):
    glob = False  # the word has an unquoted { } * ? [ ~ @ + ! that the shell expands after the guard has read it
    asg = None  # the text up to its first = is unquoted, so bash takes the word as an assignment (None: not from lex)
    ud = False  # the word has an unquoted $, so bash splits what it expands to on blanks
    us = True  # #282: the word has an unquoted $, $( or backtick (default: assume so); a value with one may split into flags
    qd: frozenset[int] = frozenset()  # offsets of the $ that sit in quoted or escaped text


def lex(src, floor=False):
    """Split a shell command string into simple commands. Raises ValueError when it cannot be parsed. floor: main's reading (R5-03)."""
    cmds, cur = [], Cmd()
    word, in_word, quoted, pending, ug = [], False, False, None, False
    qs, ud = None, False  # where the first quoted character sits in the word; an unquoted $ was seen
    uq = False  # an unquoted $, $( or backtick was seen
    qd: set[int] = set()  # offsets of the $ in quoted text
    heredocs = []
    i, n = 0, len(src)

    def end_cmd():
        nonlocal cur, pending
        pending = None
        if not cur.empty():
            cmds.append(cur)
        cur = Cmd()

    def put(text):  # quoted text: a $ in it is never an expansion that bash splits (R3-07)
        qd.update(sum(map(len, word)) + k for k, ch in enumerate(text) if ch == "$")
        word.append(text)

    def bound():
        tail = "".join(word)
        m = re.search(r"\$([A-Za-z_][A-Za-z0-9_]*)$", tail)
        if m and not floor:  # R1-08, R2-04: $A"ce" and "$A"ce are $A followed by ce, not a variable named Ace (main read $Ace)
            word[:] = [tail[: m.start()] + "${" + m.group(1) + "}"]

    def qmark():
        nonlocal qs
        bound()
        if qs is None:
            qs = sum(map(len, word))

    def flush():
        nonlocal word, in_word, quoted, pending, ug, qs, ud, uq
        if not in_word:
            return
        text, q, g, u, qset, uqv = "".join(word), quoted, ug, ud, frozenset(qd), uq
        qd.clear()
        asg = "=" in text and (qs is None or text.index("=") < qs)
        word, in_word, quoted, ug, qs, ud, uq = [], False, False, False, None, False, False
        if pending:
            kind, pending = pending, None
            if kind == "write":
                if not re.fullmatch(r"\d+-?|-", text):
                    cur.writes.append(text)
            elif kind == "herestring":
                cur.heredocs.append(text)
            elif kind[0] == "heredoc":
                heredocs.append((text, q, kind[1], cur))
            return
        cur.words.append(Word(text))
        cur.words[-1].glob, cur.words[-1].asg, cur.words[-1].ud, cur.words[-1].qd = g, asg, u, qset
        cur.words[-1].us = uqv

    while i < n:
        c = src[i]
        if c == "\\":
            if i + 1 < n:
                if src[i + 1] != "\n":
                    qmark()
                    put(src[i + 1])
                    in_word = quoted = True
                i += 2
            else:
                i += 1
        elif c == "'":
            j = src.find("'", i + 1)
            if j < 0:
                raise ValueError("unterminated quote")
            qmark()
            put(src[i + 1 : j])
            in_word = quoted = True
            i = j + 1
        elif c == '"':
            qmark()
            i += 1
            while True:
                if i >= n:
                    raise ValueError("unterminated quote")
                c = src[i]
                if c == '"':
                    i += 1
                    break
                if c == "\\":
                    if i + 1 < n and src[i + 1] in '$`"\\\n':
                        if src[i + 1] != "\n":
                            put(src[i + 1])
                        i += 2
                    else:
                        word.append(c)
                        i += 1
                elif src.startswith("$(", i):
                    j = find_close(src, i + 2)
                    cur.subs.append(src[i + 2 : j])
                    put(src[i : j + 1])
                    i = j + 1
                elif c == "`":
                    j = find_backtick(src, i + 1)
                    cur.subs.append(src[i + 1 : j])
                    put(src[i : j + 1])
                    i = j + 1
                else:
                    put(c)
                    i += 1
            bound()
            in_word = quoted = True
        elif src.startswith("$'", i):
            j = i + 2
            while j < n and src[j] != "'":
                j += 2 if src[j] == "\\" else 1
            if j >= n:
                raise ValueError("unterminated quote")
            qmark()
            put(ansi_c(src[i + 2 : j], floor))
            in_word = quoted = True
            i = j + 1
        elif src.startswith("$(", i):
            j = find_close(src, i + 2)
            cur.subs.append(src[i + 2 : j])
            word.append(src[i : j + 1])
            in_word = uq = True
            i = j + 1
        elif c == "`":
            j = find_backtick(src, i + 1)
            cur.subs.append(src[i + 1 : j])
            word.append(src[i : j + 1])
            in_word = uq = True
            i = j + 1
        elif src.startswith("${", i):
            j = src.find("}", i)
            if j < 0:
                raise ValueError("unterminated ${")
            word.append(src[i : j + 1])
            cur.subs.extend(extract_subs(src[i : j + 1]))
            in_word = ud = uq = True
            i = j + 1
        elif c in " \t\r":
            flush()
            i += 1
        elif c == "\n":
            flush()
            carry = cur.empty() and cur.maybe  # `a &&<newline>b`: b still may not run
            end_cmd()
            cur.maybe = carry
            i += 1
            for delim, literal, strip, owner in heredocs:
                lines = []
                while i < n:
                    e = src.find("\n", i)
                    line = src[i:] if e < 0 else src[i:e]
                    i = n if e < 0 else e + 1
                    if (line.rstrip("\r").lstrip("\t") if strip else line.rstrip("\r")) == delim:
                        break
                    lines.append(line)
                body = "\n".join(lines)
                owner.heredocs.append(body)
                if not literal:
                    owner.subs.extend(extract_subs(body))
            heredocs = []
        elif c == "#" and not in_word:
            while i < n and src[i] != "\n":
                i += 1
        elif c in ";|" or (c == "&" and not src.startswith("&>", i)) or c in "()":
            flush()
            ended = cur if not cur.empty() else None
            end_cmd()
            is_pipe = c == "|" and not src.startswith("||", i)
            dbl = c in "&|" and src.startswith(c * 2, i)
            if ended is not None and c in "&|" and not dbl:  # the left side of | and the command before & run in a subshell
                ended.maybe = True
            cur.maybe = dbl  # the right side of && and || may not run; set below for a pipe
            if c in "()":
                marker = Cmd()
                marker.group = "open" if c == "(" else "close"
                cmds.append(marker)
            i += 1
            while i < n and src[i] in ";&|":
                i += 1
            if is_pipe:
                cur.maybe = True
            if is_pipe and ended is not None:
                cur.piped = ended
        elif c in "<>&":
            if c != "&" and src.startswith("(", i + 1):  # process substitution: the '(' separates commands
                flush()
                i += 1
                continue
            if in_word and not quoted and "".join(word).isdigit():
                word, in_word = [], False  # fd prefix such as the 2 in 2>&1
            else:
                flush()
            m = re.compile(r"&>>|&>|<<<|<<-|<<|<>|<&|<|>>|>&|>\||>").match(src, i)
            op = m.group(0)
            i += len(op)
            if op in ("<<", "<<-"):
                pending = ("heredoc", op == "<<-")
            elif op == "<<<":
                pending = "herestring"
            elif op in ("<", "<&"):
                pending = "read"
            else:
                pending = "write"
        else:
            if src.startswith('$"', i):  # R1-11: the second $ of $$ is the PID, not a $"..." opener (only judged before any quote in the word)
                tail = "".join(word)
                if qs is not None or (len(tail) - len(tail.rstrip("$"))) % 2 == 0:
                    cur.gettext = True
            word.append(c)
            in_word = True
            ug = ug or c in "{}*?[~@+!"
            ud = ud or c == "$"
            uq = uq or c in "$`"
            i += 1
    flush()
    end_cmd()
    return cmds


# ---------------------------------------------------------------- option helpers


def opt(arg, name, minlen=4):
    """True if arg is the long option `name` or an abbreviation of it (git accepts unambiguous prefixes)."""
    if not arg.startswith("--"):
        return False
    key = arg.split("=", 1)[0]
    return len(key) >= minlen and name.startswith(key)


def split_args(args):
    """(flags, positionals); everything after -- is positional."""
    flags, pos = [], []
    for k, a in enumerate(args):
        if a == "--":
            pos.extend(args[k + 1 :])
            break
        (flags if a.startswith("-") and len(a) > 1 else pos).append(a)
    return flags, pos


def has_short(args, letter, takes_value):
    """True if a short-option cluster contains `letter` before any option that takes a value."""
    k = 0
    while k < len(args):
        a = args[k]
        if a == "--":
            return False
        if a.startswith("-") and not a.startswith("--") and len(a) > 1:
            for idx, ch in enumerate(a[1:]):
                if ch == letter:
                    return True
                if ch in takes_value:
                    if idx == len(a) - 2:
                        k += 1
                    break
        k += 1
    return False


def push_positionals(args):
    """Positionals of git push, skipping the values of options that take one (-o ci.skip must not become the remote)."""
    out, k = [], 0
    while k < len(args):
        a = args[k]
        if a == "--":
            out.extend(args[k + 1 :])
            break
        if a in ("-o", "--push-option", "--repo", "--receive-pack", "--exec"):
            k += 1
        elif not a.startswith("-"):
            out.append(a)
        k += 1
    return out


# #282: git subcommand -> (short options that take a value, long options that take one, long options with an optional =value)
GIT_VALUE_OPTS = {
    "push": ("o", ("--push-option", "--repo", "--receive-pack", "--exec"), ("--force-with-lease", "--recurse-submodules", "--signed")),
    "commit": (
        "mFcCt",
        (
            "--message",
            "--file",
            "--author",
            "--date",
            "--reuse-message",
            "--reedit-message",
            "--fixup",
            "--squash",
            "--template",
            "--trailer",
            "--cleanup",
            "--pathspec-from-file",
        ),
        ("--untracked-files", "--gpg-sign"),
    ),
    "merge": ("mFsX", ("--message", "--file", "--strategy", "--strategy-option", "--into-name"), ("--gpg-sign",)),
    "am": ("p", ("--directory", "--exclude", "--include", "--whitespace", "--patch-format", "--resolvemsg", "--empty"), ("--gpg-sign",)),
    "cherry-pick": ("m", ("--mainline", "--strategy", "--strategy-option"), ("--gpg-sign",)),
    "rebase": ("sX", ("--strategy", "--strategy-option", "--onto", "--whitespace"), ("--gpg-sign", "--rebase-merges")),
}


def unexpanded_word(sub, args):
    """#282: the first word of args that holds a $ or backtick the guard could not expand, unless it is the value of an option that takes one (-m
    "$MSG", --message=$M, -am "$M") or follows -- (then it is a path, never an option). Such a word may be a flag for bash."""
    short, long_, optional = GIT_VALUE_OPTS[sub]
    takes_next = False
    for a in args:
        if a == "--":
            return None
        if takes_next:
            takes_next = False
            if getattr(a, "us", True) and re.search(r"[$`]", a):  # an unquoted value splits into words, and one may be a flag
                return a
            continue
        dollar = re.search(r"[$`]", a)
        quoted_value = not getattr(a, "us", True)
        if not a.startswith("-") or a == "-":
            if dollar and a not in BRANCH_SUBS:
                return a
        elif a.startswith("--"):
            key, eq, _ = a.partition("=")
            ok = long_value_option(key, set(long_) | (set(optional) if eq else set()))
            if dollar and not (eq and a.index("=") < dollar.start() and ok and quoted_value):
                return a
            takes_next = not dollar and not eq and long_value_option(key, set(long_))
        else:
            at = next((k for k, ch in enumerate(a) if k and ch in short), None)
            if dollar and (at is None or dollar.start() < at or not quoted_value):
                return a
            takes_next = at is not None and at == len(a) - 1
    return None


def git_globbed(args, gcwd):
    """R2-06, R3-03: git gets the files an unquoted glob matches, so the checks read those (*force is --force, wor* is work:main); no match: the word."""
    out = []
    for a in args:
        hits = glob_hits(a, gcwd) if getattr(a, "glob", False) and re.search(r"[*?\[]", a) else []
        out += [Word(h) for h in hits] or [a]
    return out


def norm_ref(ref):
    return re.sub(r"^(refs/)?(heads/)?", "", ref)


# ---------------------------------------------------------------- git checks


def check_git(words, state, assigns_dirty=False):
    cwd = state["cwd"]
    i, gcwd, cfg, custom = 1, cwd, [], assigns_dirty
    while i < len(words) and words[i].startswith("-"):
        o = words[i]
        if o == "-C" and i + 1 < len(words):
            gcwd = os.path.normpath(os.path.join(gcwd, words[i + 1]))
            i += 1
        elif o == "-c" and i + 1 < len(words):
            cfg.append(words[i + 1])
            i += 1
        elif o.startswith("-c") and len(o) > 2 and not o.startswith("--"):
            cfg.append(o[2:])
        elif o.startswith("--config-env"):
            if "=" in o:
                cfg.append(o.split("=", 1)[1])
            elif i + 1 < len(words):
                cfg.append(words[i + 1])
                i += 1
        elif o in ("--git-dir", "--work-tree", "--namespace", "--super-prefix", "--attr-source"):
            custom = custom or o != "--namespace"
            i += 1
        elif o.startswith(("--git-dir=", "--work-tree=")):
            custom = True
        i += 1
    for c in cfg:
        if re.search(r"[$`]", c.split("=", 1)[0]):  # R1-07: core.hooks${x}Path
            deny("a git -c key built from a variable or substitution cannot be checked; write the key out")
        if RISKY_CONFIG.match(c):
            deny("this -c override can bypass the git hooks, hide a blocked command in an alias, or change what push targets")
    if i >= len(words):
        return
    sub, args = words[i], words[i + 1 :]
    if "$" in sub or "`" in sub:
        deny("the git subcommand is built from a variable or substitution; write it out")
    if any(getattr(w, "glob", False) and re.search(r"[*?\[]", w) for w in words[1 : i + 1]):  # R4-03: git pu* is git push with a file named push
        deny("a glob in git's options or subcommand can expand into another word (a file named push or core.hooksPath=x); write it out")
    if any(a.startswith("-") and getattr(a, "glob", False) and re.search(r"[*?\[]", a) for a in args):  # R1-06: -* may be --force when a file is named so
        deny(f"git {sub} has an option with an unquoted glob (*, ?, [), which can expand into a flag; write the option out")
    args = git_globbed(args, gcwd)
    flags, pos = split_args(args)
    raw, flags = flags, [re.split(r"[$`]", f, maxsplit=1)[0] for f in flags]  # R1-03: --force$Q is --force followed by whatever $Q holds; R2-01: only to deny
    curs = state.get("curs")  # M1-252: the branch a git switch or checkout earlier on this line moves to, per directory (the disk still holds the old one)
    key = repo_key(gcwd)  # R1-02 of #942: the whole repository, so cd sub and git -C sub see the move too
    cur = curs[key] if curs is not None and key in curs else branch(gcwd)
    if sub in GIT_VALUE_OPTS and not state.get("floor") and (bad := unexpanded_word(sub, args)):
        deny(
            f"git {sub} {bad}: a variable or substitution the guard cannot expand may be a flag; write it out (the value of an option such as -m may hold one)"
        )
    if sub == "send-pack":
        deny("git send-pack pushes without running the pre-push hook (the checks of scripts/verify.sh); use git push")
    if sub == "worktree" and args and args[0] == "remove" and any(re.fullmatch(r"-[a-zA-Z]*f[a-zA-Z]*", f) or opt(f, "--force", 4) for f in flags):
        deny("git worktree remove --force deletes a worktree with uncommitted or locked work; commit first and remove it without --force")
    if state.get("xargs") and sub in SENSITIVE_SUBS:
        deny(f"git {sub} gets its arguments from xargs, which cannot be checked; write the arguments out")
    if sub not in GIT_COMMON:
        alias = git_out(gcwd, "config", "--get", f"alias.{sub}")
        if alias:
            if state.get("alias_depth", 0) >= 3:
                deny("git alias nesting is too deep to check")
            st = dict(state, alias_depth=state.get("alias_depth", 0) + 1, vars=dict(state["vars"]))
            if alias.startswith("!"):
                check_command_string(alias[1:] + " " + " ".join(shlex.quote(a) for a in args), st, state.get("depth", 0) + 1)
            else:
                try:
                    check_git(["git", *shlex.split(alias), *args], st)
                except ValueError:
                    deny("could not parse this git alias; write the command out")
            return

    if sub in ("commit", "push", "merge", "am", "cherry-pick", "rebase") and (
        any(opt(f, "--no-verify", 6) for f in flags) or (sub in ("commit", "am") and has_short(args, "n", "mFCctS"))
    ):
        deny(f"git {sub} --no-verify skips the hooks; fix what the hook reports instead")
    if sub == "config":
        read_only = any(opt(f, n, 4) for f in raw for n in ("--get", "--get-all", "--get-regexp", "--list", "--get-urlmatch")) or "-l" in raw
        read_only = read_only or (len(pos) <= 1 and not any(f in ("--add", "--replace-all") or opt(f, "--replace-all", 4) for f in flags))
        if any(re.match(r"(?i)core\.hookspath", a) for a in args):
            deny("changing or querying core.hooksPath is not allowed (hooks are installed by scripts/install-hooks.sh)")
        if not read_only and any(RISKY_CONFIG.match(a) for a in pos):
            deny(
                "changing core.hooksPath, aliases, include.path or push targets in git config can disable the hooks or hide a blocked "
                "command (hooks are installed by scripts/install-hooks.sh)"
            )
    if sub == "push":
        if any(opt(f, "--force", 4) or opt(f, "--mirror", 4) or re.fullmatch(r"-[a-zA-Z]*f[a-zA-Z]*", f) for f in flags):
            deny("git push --force is not allowed (use --force-with-lease on your own branch if you must)")
        if any(opt(f, "--all", 4) for f in flags):
            deny("push --all/--mirror can touch main; push your branch explicitly")
        ppos = push_positionals(args)
        refspecs = ppos[1:]  # first positional is the remote
        if any(a.startswith("+") for a in refspecs):
            deny("forced refspec (+ref) is not allowed")
        for r in refspecs:
            if r == ":":
                deny("the matching refspec ':' pushes every branch that exists on both sides, main included")
            if "$" in r or "`" in r:
                deny("the push refspec is built from a variable or substitution; write the branch out")
            dst = norm_ref(r.split(":")[-1])
            if dst in ("HEAD", "@"):
                dst = cur
                if dst == UNKNOWN_BRANCH:
                    deny("an earlier git switch or checkout on this line moves to a branch the guard cannot read, so HEAD may be main; write the branch out")
            raw = r.split(":")[-1]  # globs match full ref names: refs/h* reaches refs/heads/main although norm_ref shortens it
            glob = re.search(r"[*?\[]", raw) and any(fnmatch.fnmatch(full, pat) for sh in SHARED for full in (sh, "refs/heads/" + sh) for pat in (raw, dst))
            if dst in SHARED or dst == "*" or glob:
                deny("pushing to main/master is not allowed; open a PR from your branch")
        if not refspecs:
            up = norm_ref(git_out(gcwd, "config", "--get", f"branch.{cur}.merge") or "") if cur and cur != UNKNOWN_BRANCH else ""
            if cur in SHARED or up in SHARED or cur == UNKNOWN_BRANCH:
                deny("pushing main/master is not allowed; work on a branch")

    destructive = False
    if sub == "reset" and any(opt(f, "--hard", 4) for f in flags):
        if cur in SHARED or cur == UNKNOWN_BRANCH:
            deny("git reset --hard on main/master is not allowed (or the branch an earlier switch or checkout on this line moves to cannot be read)")
        destructive = True
    elif sub == "checkout":
        creating = any(f in ("-b", "-B") or opt(f, "--orphan", 4) for f in raw)
        if not creating:
            _, cpos = split_args(args)
            if (
                any(
                    f == "-f"
                    or opt(f, "--force", 4)
                    or f == "-p"
                    or opt(f, "--patch", 4)
                    or opt(f, "--ours", 4)
                    or opt(f, "--theirs", 4)
                    or opt(f, "--pathspec-from-file", 4)
                    for f in flags
                )
                or "--" in args
                or len(cpos) >= 2
            ):
                destructive = True
            elif len(cpos) == 1:
                t = cpos[0]
                is_ref = git_out(gcwd, "rev-parse", "--verify", "-q", t + "^{commit}") is not None
                if t == "." or re.search(r"[*?\[]", t) or (not is_ref and os.path.exists(os.path.join(gcwd, t))):
                    destructive = True
    elif sub == "checkout-index" and any(re.fullmatch(r"-[a-zA-Z]*f[a-zA-Z]*", f) or opt(f, "--force", 4) for f in flags):
        destructive = True  # -f overwrites the files of the working tree with the index
    elif sub == "switch" and any(f == "-f" or opt(f, "--force", 4) or opt(f, "--discard-changes", 4) for f in flags):
        destructive = True
    elif sub == "restore":
        staged = any(f in ("-S",) or opt(f, "--staged", 4) for f in raw)
        worktree = any(f == "-W" or opt(f, "--worktree", 4) for f in flags)
        if not staged or worktree:
            destructive = True
    elif (sub == "clean" and any(re.fullmatch(r"-[a-zA-Z]*[fx][a-zA-Z]*", f) or opt(f, "--force", 4) for f in flags)) or (
        sub == "rm" and any(f == "-f" or opt(f, "--force", 4) for f in flags)
    ):
        destructive = True
    elif sub == "stash" and not (args and args[0] in ("list", "show", "apply", "branch")):
        if args and args[0] in ("drop", "clear"):
            deny("git stash drop/clear destroys work")
        destructive = True
    elif (sub == "update-ref" and "-d" in args) or (sub == "read-tree" and any(opt(f, "--reset", 4) for f in flags)):
        destructive = True
    if (
        not destructive
        and sub in ("reset", "checkout", "restore", "clean", "stash", "switch", "rm", "checkout-index")
        and any(a.startswith(("$", "`")) for a in args)
    ):
        destructive = True  # an option may hide in the expansion (git reset $(echo --hard)); only matters when there is work to lose
    if destructive and (custom or dirty(gcwd)):
        deny(f"git {sub} with uncommitted changes can lose work (a previous session did). Commit first (a WIP commit is fine), then retry.")

    if sub in ("checkout", "restore", "rm", "mv", "switch", "clean", "clone", "worktree"):
        for a in args:
            if not a.startswith("-"):
                target = Word(a if os.path.isabs(a) or a.startswith(("~", "$")) else os.path.join(os.path.relpath(gcwd, cwd) if gcwd != cwd else ".", a))
                target.glob = getattr(a, "glob", False)
                if sub in ("clone", "worktree"):  # R2-07 of #942: a worktree under .claude/worktrees is fine; only ~/.claude and git internals are not
                    if protection(target, cwd) == "always":
                        guard_path(target, cwd, f"git {sub} would overwrite")
                else:
                    guard_path(target, cwd, f"git {sub} would overwrite")
    if curs is not None and (moved := moved_by(sub, args, gcwd)) is not None:
        curs[key] = moved


UNKNOWN_BRANCH = "?"  # a branch name no git ref can have


def repo_key(gcwd):
    return git_out(gcwd, "rev-parse", "--show-toplevel") or gcwd


def moved_by(sub, args, gcwd):
    """The branch HEAD names after `git <sub> <args>` (see moved_to; also branch -m/-M and symbolic-ref HEAD), or None when it stays."""
    flags, pos = split_args(args)
    if sub in ("checkout", "switch"):
        return moved_to(sub, args, gcwd)
    if sub == "branch" and pos and any(re.fullmatch(r"-[a-zA-Z]*[mM][a-zA-Z]*", f) or opt(f, "--move", 4) for f in flags):
        target = pos[-1]  # `branch -m new` renames the current branch, `branch -m old new` may
    elif sub == "symbolic-ref" and len(pos) >= 2 and pos[0] == "HEAD":
        target = pos[1]
    else:
        return None
    return UNKNOWN_BRANCH if re.search(r"[$`*?\[~^@:]", target) or target.startswith("-") else norm_ref(target)


def moved_to(sub, args, gcwd):
    """M1-252: the branch HEAD names after `git switch` or `git checkout` runs with args, a ref when it can be told ('' when detached,
    UNKNOWN_BRANCH when it cannot), or None when the command only restores paths and the branch stays."""
    flags, pos = split_args(args)
    target = None
    for k, a in enumerate(args):
        if a == "--":
            break
        if a.startswith(("--orphan=", "--create=", "--force-create=")):
            target = a.split("=", 1)[1]
            break
        short = re.fullmatch(r"-([A-Za-z]*?)([bBcC])(.*)", a) if not a.startswith("--") else None  # -b x, -fBx, -fc x
        if short or opt(a, "--orphan", 4) or a in ("--create", "--force-create"):
            target = (short.group(3) if short and short.group(3) else None) or (args[k + 1] if k + 1 < len(args) else UNKNOWN_BRANCH)
            break
    if target is None:
        if any(f == "-d" or opt(f, "--detach", 3) for f in flags):
            return ""
        if sub == "checkout" and ("--" in args or len(pos) != 1 or any(f in ("-p", "--patch") for f in flags)):
            return None  # checkout <tree> <path>... and checkout -- <path> restore files
        if not pos:
            return None
        target = pos[0]
        if (
            sub == "checkout"
            and not re.search(r"[$`*?\[~^@:-]", target)
            and git_out(gcwd, "rev-parse", "--verify", "-q", target + "^{commit}") is None
            and os.path.exists(os.path.join(gcwd, target))
        ):
            return None  # not a ref but an existing path
    if re.search(r"[$`*?\[~^@:]", target) or target == "-" or target.startswith("-"):
        return UNKNOWN_BRANCH
    return norm_ref(target)


# ---------------------------------------------------------------- command checks


def is_assign(w, mode):
    """mode "shell": the shell takes a word as an assignment only when its name and the = are unquoted ("FOO=x" and FOO\\=x are command
    names). mode "env" (right after env or sudo): the program takes every word with an = as one, whatever its name or quotes. mode "prog"
    (after nice, timeout, xargs, find -exec ...): the word is the program, bash runs it as a file name (R1-01). mode "floor": main's rule."""
    if mode == "floor":
        return bool(MAIN_ASSIGN.match(w))
    if mode == "env":
        return "=" in w
    return mode == "shell" and bool(ASSIGN.match(w)) and getattr(w, "asg", None) is not False


def long_value_option(o, opts):
    """R4-03: an option that takes a value, also written as an unambiguous prefix of its long name (getopt_long: --out for --output)."""
    return o in opts or (o.startswith("--") and "=" not in o and any(k.startswith(o) for k in opts if k.startswith("--")))


def watch_exec(opts):
    """True when watch execs its words (-x, --exec, also --ex): -d takes an attached value and -n and -q the rest of their cluster (R3-03)."""
    for o in opts:
        if o.startswith("--"):
            if len(o) > 3 and "--exec".startswith(o.split("=")[0]):
                return True
        elif o.startswith("-"):
            for ch in o[1:]:
                if ch == "x":
                    return True
                if ch in "dnq":
                    break
    return False


def command_strings(args):
    """#283: the values of -c, --command and --session-command (also abbreviated, in a cluster such as -lc, or attached) among args; every word is
    scanned, because su and flock take them after the user or the file."""
    out = []
    for k, a in enumerate(args):
        nxt = args[k + 1] if k + 1 < len(args) else None
        if opt(a, "--command", 3) or opt(a, "--session-command", 4):
            out.append(a.split("=", 1)[1] if "=" in a else nxt)
        elif a.startswith("-") and not a.startswith("--") and "c" in a[1:]:
            rest = a[a.index("c", 1) + 1 :]
            out.append(rest or nxt)
    return [c for c in out if c is not None]


def shell_values(args):
    """#283: the values of -s and --shell among args (su and runuser run that program with the arguments after the user)."""
    out = []
    for k, a in enumerate(args):
        nxt = args[k + 1] if k + 1 < len(args) else ""
        if opt(a, "--shell", 4):
            out.append(a.split("=", 1)[1] if "=" in a else nxt)
        elif a.startswith("-") and not a.startswith("--"):
            for idx, ch in enumerate(a[1:], 2):  # a cluster such as -ls X: the first letter that takes a value ends it (R1-02)
                if ch == "s":
                    out.append(a[idx:] or nxt)
                if ch in "sgGwc":
                    break
    return out


GLOB_OPTS = {"extglob", "nocaseglob", "dotglob"}  # shopt options that change what a pattern expands to in ways the guard does not model
GLOB_VARS = {"GLOBIGNORE", "BASHOPTS", "SHELLOPTS"}  # variables that do the same (BASHOPTS and SHELLOPTS set shopt and set -o options)


def shell_string(args):
    """R3-02: the command string of sh -c: the first word after the options (bash -c -O globstar 'cmd' runs cmd), or None without -c. Reads -O as
    shopt -s: extglob, nocaseglob, dotglob and a name built by an expansion or glob are denied, and globstar is set; a startup file is denied."""
    k, has_c = 0, False
    while k < len(args) and args[k][:1] in ("-", "+") and args[k] not in ("-", "--", "+"):
        a = args[k]
        if a in ("--rcfile", "--init-file"):
            deny("bash --rcfile and --init-file run a file the guard cannot read; write the commands out")
        if a.startswith("--"):
            k += 1
            continue
        has_c = has_c or (a[0] == "-" and "c" in a[1:])
        values = [ch for ch in a[1:] if ch in "oO"]  # each o or O in a cluster takes the next word
        for j, ch in enumerate(values, 1):
            val = args[k + j] if k + j < len(args) else ""
            if ch == "O" and a[0] == "-" and (val in GLOB_OPTS or re.search(r"[$`*?\[]", val)):
                deny(
                    "bash -O extglob, nocaseglob and dotglob change how patterns expand in ways the guard cannot see (nor can it read an option "
                    "name built from an expansion)"
                )
            if ch == "O" and a[0] == "-" and val == "globstar":
                GLOBSTAR["on"] = True
        k += 1 + len(values)
    k += k < len(args) and args[k] in ("-", "--", "+")  # R4-02: bash and dash end the options at each of them
    return args[k] if has_c and k < len(args) else None


def unwrap(words, mode="shell"):
    """Strip env assignments, reserved words and wrapper commands.
    Returns (assignments, rest, nested command strings, wrapper names)."""
    assigns, nested, i, seen = [], [], 0, set()
    while i < len(words):
        w = words[i]
        if is_assign(w, mode):
            assigns.append(w)
            i += 1
            continue
        if w in RESERVED:
            i += 1
            if w in ("function", "coproc") and i + 1 < len(words) and (w == "function" or words[i + 1] in ("{", "(")):
                i += 1  # `function NAME {` and `coproc NAME {`: the name is not the command (R5-01)
            continue
        base = os.path.basename(w)
        if base == "script":  # script -qc 'cmd' /dev/null runs cmd
            for k in range(i + 1, len(words)):
                a = words[k]
                if a.startswith("--command="):
                    nested.append(a.split("=", 1)[1])
                elif (a == "--command" or (a.startswith("-") and not a.startswith("--") and "c" in a[1:])) and k + 1 < len(words):
                    nested.append(words[k + 1])
            return assigns, [], nested, seen
        if base in WRAPPERS:
            opts, npos = WRAPPERS[base]
            seen.add(base)
            mode = mode if mode == "floor" else "shell" if base == "time" else "env" if base in ("env", "sudo", "doas") else "prog"
            i += 1
            first_opt = i
            if base in COMMAND_STRING:
                nested += command_strings(words[i:])
            if base in ("su", "runuser") and any(os.path.basename(v) not in SHELLS for v in shell_values(words[i:])):
                deny("su -s and runuser -s run that program with the words after the user; use a shell or write the command out")
            while mode == "floor" and i < len(words) and words[i].startswith("-") and words[i] != "--":  # R5-03: main's option loop
                o = words[i]
                i += 1
                if o in MAIN_OPTS.get(base, opts) and i < len(words):
                    if base == "env" and o in ("-S", "--split-string"):
                        nested.append(words[i])
                    if base == "taskset":
                        npos = 0
                    i += 1
            while mode != "floor" and i < len(words) and words[i].startswith("-") and words[i] != "--":
                o = words[i]
                i += 1
                val, split = None, False  # R1-06: the value of this option, from the word itself or the next word
                if o.startswith("--"):
                    key, eq, attached = o.partition("=")
                    if long_value_option(key, opts):
                        val = attached if eq else words[i] if i < len(words) else None
                        i += 0 if eq or val is None else 1
                        split = base == "env" and "--split-string".startswith(key)
                else:
                    for k, ch in enumerate(o[1:], 2):  # a cluster such as -vu FOO: the first letter that takes a value ends it
                        if ch in OPT_ARG.get(base, ""):
                            break  # -m/tmp/t: the rest of the cluster is the optional value
                        if "-" + ch in opts:
                            val = o[k:] if o[k:] else words[i] if i < len(words) else None
                            i += 0 if o[k:] or val is None else 1
                            split = base == "env" and ch == "S"
                            break
                if val is not None:
                    if split:  # R2-06: env puts the split words where -S was and reads the result again, -i and all
                        sval = val.replace("\\_", " ")
                        if re.search(r"\\|[$`\v\f]|(^|\s)#", sval):  # env expands ${VAR}, drops a #comment and splits on VT and FF too
                            deny("env -S with an escape, an expansion or a comment cannot be checked; write the words out")
                        try:
                            words = words[:i] + shlex.split(sval) + words[i:]
                        except ValueError:
                            deny("env -S with an unbalanced quote cannot be checked; write the words out")
                    if base == "taskset":
                        npos = 0
            if base == "watch" and mode != "floor" and not watch_exec(words[first_opt:i]):  # R2-03: without -x watch runs its words, joined, with sh -c
                i += 1 if i < len(words) and words[i] == "--" else 0
                if any(re.search(r"[$`]", w) for w in words[i:]):
                    deny("watch runs its words with sh -c after expanding them, so an expansion in them cannot be checked; write them out")
                nested.append(" ".join(words[i:]))
                return assigns, [], nested, seen
            if i < len(words) and words[i] == "--":
                i += 1
            if base != "env":
                i += npos
            continue
        break
    return assigns, words[i:], nested, seen


LINTER_FLAGS = {  # flags that run a program (actionlint), rewrite files (zizmor --fix) or create directories
    "actionlint": re.compile(r"^--?(shellcheck|pyflakes|init-config)(=|$)"),
    "zizmor": re.compile(r"^--?(fix|cache-dir|lsp)(=|$)"),
}


def check_linter(prog, args):
    """The allow rules would approve these flags, and shell syntax that expands into them after the guard has looked."""
    for a in args:
        if LINTER_FLAGS[prog].match(a):
            deny(f"{prog} {a.split('=')[0]} runs programs, rewrites files or creates directories the allow rule does not cover")
        if "$" in a or "`" in a or (getattr(a, "glob", False) and not re.match(r"[A-Za-z0-9._/]", a)):
            deny(f"{prog} arguments built from $, backticks, ~, braces, globs or extglob cannot be checked; write them out")


def check_assign(a):
    name, plus, val = ASSIGN_PARTS.match(a).groups()
    if name in GLOB_VARS:
        deny(f"{name} changes how patterns expand in ways the guard cannot see")
    if name in CONFIG_FILE_VARS:
        deny(f"{name} swaps git's config file, which can disable the hooks or hide aliases")
    if name.startswith("GIT_CONFIG") and plus:  # R4-06: bash joins X=a X+=b, and += may append to a value the guard cannot see
        deny("GIT_CONFIG_* built with += cannot be checked; assign the whole value with =")
    if (name == "GIT_CONFIG_PARAMETERS" or name.startswith("GIT_CONFIG_KEY_")) and re.search(r"[$`]", val):  # R1-07
        deny("GIT_CONFIG_* keys built from a variable or substitution cannot be checked; write them out")
    if name.startswith("GIT_CONFIG") and RISKY_CONFIG_ANY.search(val):
        deny("GIT_CONFIG_* must not override core.hooksPath, include.path, push targets or define aliases")


def dest_dirs(args, names):
    """The values of the directory options in names: -C DIR, -CDIR, --directory DIR, --directory=DIR (and -d DIR for unzip)."""
    out = []
    for k, a in enumerate(args):
        if a in names and k + 1 < len(args):
            out.append(args[k + 1])
        elif a.startswith("--") and "=" in a and a.split("=", 1)[0] in names:
            out.append(a.split("=", 1)[1])
        elif not a.startswith("--") and any(len(n) == 2 and a.startswith(n) and len(a) > 2 for n in names):
            out.append(a[2:])
    return out


def write_targets(prog, args):
    flags, pos = split_args(args)
    if prog in ALL_ARGS_MUTATORS:
        return pos
    if prog in DEST_LAST_MUTATORS:
        for k, a in enumerate(args):
            if a in ("-t", "--target-directory") and k + 1 < len(args):
                return [args[k + 1]]
            if a.startswith("--target-directory="):
                return [a.split("=", 1)[1]]
        return pos[-1:] if len(pos) >= 2 else []
    if prog == "dd":
        return [a[3:] for a in args if a.startswith("of=")]
    if prog == "tar" and (
        any(a in ("--extract", "--get") or re.fullmatch(r"-[A-Za-z]*x[A-Za-z]*", a) for a in args) or (args and re.fullmatch(r"[A-Za-z]*x[A-Za-z]*", args[0]))
    ):
        return dest_dirs(args, ("-C", "--directory")) or ["."]  # extracts into -C DIR, else the current directory
    if prog == "unzip" and not any(re.fullmatch(r"-[A-Za-z]*[lptvZ][A-Za-z]*", a) for a in args):
        return dest_dirs(args, ("-d",)) or ["."]
    inplace = {
        "sed": lambda a: re.fullmatch(r"-[A-Za-z]*i[A-Za-z0-9.~_-]*", a) or opt(a, "--in-place", 4),
        "gsed": lambda a: re.fullmatch(r"-[A-Za-z]*i[A-Za-z0-9.~_-]*", a) or opt(a, "--in-place", 4),
        "perl": lambda a: re.fullmatch(r"-[A-Za-z]*i[A-Za-z0-9.~_-]*", a),
        "ruby": lambda a: re.fullmatch(r"-[A-Za-z]*i[A-Za-z0-9.~_-]*", a),
        "awk": lambda a: a == "inplace",
        "gawk": lambda a: a == "inplace",
    }
    if prog in inplace and any(inplace[prog](a) for a in args if a not in ("--",)):
        return pos
    return []


def child(state, **extra):
    return dict(state, vars=dict(state["vars"]), **extra)


def expand(w, state):
    """Substitute variables assigned earlier in the same command line (H=--hard; git reset $H) and a few known values."""

    def rep(m):
        name = m.group(1) or m.group(2)
        if name in state["vars"]:
            return state["vars"][name]
        if name == "PWD":
            return state["cwd"]
        if name == "CLAUDE_PROJECT_DIR" and os.environ.get("CLAUDE_PROJECT_DIR"):
            return os.environ["CLAUDE_PROJECT_DIR"]
        return m.group(0)

    for q in BRANCH_SUBS:
        if q in w:
            w = w.replace(q, branch(state["cwd"]) or q)
    out = Word(re.sub(r"\$\{(\w+)\}|\$(\w+)", rep, w))
    out.glob = getattr(w, "glob", False)
    out.us = getattr(w, "us", True)
    return out


def check_command_string(command, state, depth=0):
    if depth > 8:
        deny("command nesting is too deep to check")
    try:
        cmds = lex(command, bool(state.get("floor")))
    except ValueError:
        flat = re.sub(r"\\\r?\n|['\"\\$]", "", command)  # quotes and continuations hide a name from the raw text (R3-03 of #237)
        if (
            "$" in command
            or "`" in command
            or re.search(  # R4-05: an expansion or $'\xHH' can spell any name
                r"\bgit\b|CLAUDE\.md|REVIEW\.md|\.claude|\.github|\.githooks|agents/|scripts/|\.git/|mark-ready|update-branch", command + " " + flat
            )
        ):
            deny("could not parse this command (unbalanced quote or substitution); simplify it")
        return
    stack, case, floor = [], any("case" in c.words for c in cmds), state.get("floor")  # R3-02, R4-12: a case pattern's ) pops a subshell's entry
    for k, cmd in enumerate(cmds):
        if cmd.group == "open":  # (( is arithmetic, not two subshells: what it assigns stays (R4-14)
            twin = any(0 <= j < len(cmds) and cmds[j].group == "open" for j in (k - 1, k + 1))
            stack.append((state["cwd"], state["known"], dict(state["vars"]), state.get("ifs"), state.get("ifs_unknown"), case or twin, twin))
            continue
        if cmd.group == "close":
            if stack:
                cwd, known, saved, ifs, unknown, loose, _ = stack.pop()
                if not floor:  # the floor keeps main's scope: a ) restores only the directory, the model also restores variables and IFS
                    moved = (state.get("ifs"), state.get("ifs_unknown")) != (ifs, unknown)
                    state["vars"], state["ifs"], state["ifs_unknown"] = saved, ifs, unknown or (loose and moved)
                state["cwd"], state["known"] = cwd, known and not (loose and state["cwd"] != cwd)
            continue
        if not floor and stack and stack[-1][6] and any(re.search(r"\bIFS\b", w) for w in cmd.words):  # (( IFS = 1 )), ((IFS++)) (R4-14)
            state["ifs_unknown"] = state["ifs_taint"] = True
        for s in cmd.subs:
            if not floor and s.startswith("(") and re.search(r"\bIFS\b", s):  # $((IFS=1)) assigns in this shell (R4-14)
                state["ifs_unknown"] = state["ifs_taint"] = True
            check_command_string(s, child(state), depth + 1)
        if not floor:
            if LOOPS & set(lead_words(cmd)):  # R1-02, R1-04 of #768: the body runs again, so what it assigns may hold before any command of it
                for name in loop_names(cmds, k):
                    forget(name, state)
            update_scope(cmd, state, k > 0 and cmds[k - 1].group == "open" or cmd.piped is not None)
            for name in re.findall(r"\$\{([A-Za-z_]\w*)(?:\[[^]]*\])?:?=", " ".join([*cmd.words, *cmd.writes, *cmd.heredocs])):  # ${F:=x} assigns F (R1-04)
                forget(name, state)
            if "}" in state["scope"]:  # R1-03 of #768: a function body runs again at each call, so what it assigns is never known after it
                state["volatile"] = state.get("volatile", frozenset()) | assigned_names(cmd)
        check_simple(cmd, state, depth)


SCOPE = {"if": "fi", "while": "done", "until": "done", "for": "done", "select": "done", "case": "esac", "{": "}"}  # opener -> its closer
LOOPS = {"while", "until", "for", "select"}


def lead_words(cmd):
    """The leading reserved words of cmd (with time -p, and a function's name)."""
    k = 0
    while k < len(cmd.words) and (cmd.words[k] in RESERVED or cmd.words[k] in ("time", "-p")):
        k += 2 if cmd.words[k] == "function" else 1
    return cmd.words[:k]


def assigned_names(cmd):
    """R1-02, R1-03 of #768: every name cmd may assign, generously: NAME=, NAME+=, NAME[, -vNAME and every word that could be a name (read F,
    for F in, export F); forgetting a name too many only makes the guard stricter."""
    names = set()
    for w in cmd.words:
        if m := re.match(r"(?:-v)?([A-Za-z_]\w*)(?:\+?=|\[|$)", w):
            names.add(m.group(1))
        if m := re.fullmatch(r"[A-Za-z_]\w*=([A-Za-z_]\w*)", w):  # R2-02 of #768: R=F may be a nameref, which assigns F
            names.add(m.group(1))
    return frozenset(names)


def loop_names(cmds, k):
    """R1-02 of #768: the names that the loop opened by cmds[k] may assign, up to its done (the condition and the loop variable included)."""
    names, depth = set(), 0
    for c in cmds[k:]:
        names |= assigned_names(c)
        for w in lead_words(c):
            depth += w in LOOPS
            depth -= w == "done"
        if depth <= 0:
            break
    return names


def forget(name, state):
    state["vars"].pop(name, None)
    if name == "IFS":
        state["ifs_unknown"] = state["ifs_taint"] = True


def update_scope(cmd, state, pattern=False):
    """#282: count the if, loop, case and { } bodies that the leading reserved words of cmd open and close; an assignment inside one may not run.
    pattern: cmd follows a ( or a |, where an esac is a case pattern, not the closer (R1-01 of #768)."""
    stack = state.get("scope", ())
    for k, w in enumerate(lead_words(cmd)):
        if w in SCOPE:
            stack += (SCOPE[w],)
        elif stack and w == stack[-1] and not (k == 0 and pattern and w == "esac"):  # only the innermost body's own closer ends it (fi, done)
            stack = stack[:-1]
    state["scope"] = stack
    cmd.scoped = cmd.maybe or bool(stack) or "coproc" in lead_words(cmd)  # coproc runs its command asynchronously, in a subshell (R1-05)


def stdin_texts(cmd):
    """Text this command reads on stdin: here-strings, heredocs and what echo/printf/cat pipe into it."""
    out = list(cmd.heredocs)
    p, hops = cmd.piped, 0
    while p is not None and hops < 4 and p.words:
        base = os.path.basename(p.words[0])
        if base in ("echo", "printf"):
            out.append(" ".join(p.words[1:]).replace("\\n", "\n"))
            break
        if base != "cat":
            break
        out.extend(p.heredocs)
        p, hops = p.piped, hops + 1
    return out


def check_literals(code, state, depth):
    """String literals in interpreter code that run a git command (subprocess.run(['git', 'push', '--force']))."""
    lits = [a or b for a, b in re.findall(r"'([^']*)'|\"([^\"]*)\"", code)]
    cands = [lit for lit in lits if re.search(r"\bgit\b", lit)]
    cands += [" ".join(lits[k:]) for k, lit in enumerate(lits) if lit == "git"]
    for c in cands:
        try:
            lex(c)
        except ValueError:
            continue
        check_command_string(c, child(state), depth + 1)


def read_pins() -> dict[str, str] | None:
    """{path: SHA-256} from guard.pins, or None when the file cannot be trusted: missing, unreadable, not a regular file, or anything in it but
    comments, blank lines and exactly one line for each pinned path (conflict markers included). Only the calls that need a pin read it, so a
    broken pin file refuses those and nothing else (M2-244)."""
    try:
        if not stat.S_ISREG(os.lstat(PIN_FILE).st_mode):  # a symlink or a FIFO (opening one blocks) is never opened
            return None
        with open(PIN_FILE, "rb") as f:
            text = f.read().decode("utf-8")
    except (OSError, UnicodeDecodeError):
        return None
    pins: dict[str, str] = {}
    for line in text.split("\n"):
        if not line or line.startswith("#"):
            continue
        m = PIN_LINE.fullmatch(line)
        if not m or m.group(2) not in PINNED_PATHS or m.group(2) in pins:
            return None
        pins[m.group(2)] = m.group(1)
    return pins if len(pins) == len(PINNED_PATHS) else None


def require_pins():
    pins = read_pins()
    if pins is None:
        deny(
            "scripts/hooks/guard.pins is missing, unreadable or malformed (merge conflict markers?), so no call it pins can run; it must hold "
            "one `<sha256>  <path>` line for each pinned file, and only a tooling session may change it"
        )
    return pins


def wrapper_is_pinned(root, pins, name=MARK_READY):
    """R3-01: scripts/ is not a symlink, the wrapper is a regular file (not a symlink), and its SHA-256 is the pinned one."""
    scripts = os.path.join(root, "scripts")
    path = os.path.join(scripts, name)
    try:
        if os.path.islink(scripts) or not stat.S_ISREG(os.lstat(path).st_mode):
            return False
        with open(path, "rb") as f:
            return hashlib.sha256(f.read()).hexdigest() == pins["scripts/" + name]
    except OSError:
        return False


def check_mark_ready(cmd, assigns, words, wrappers, state):
    """R2-01/R2-02/R3-01/R4-01: the exact call only, as the whole command, of the pinned wrapper. Raw words are judged, so $(...), backticks,
    $VAR, globs and braces never pass the argument checks. Runs when the command's first word is a wrapper name (mark-ready.sh or
    update-branch.sh); `bash scripts/mark-ready.sh N` is not matched by the allow rule."""
    here = os.path.realpath(state["cwd"])
    name = WRAPPER_PREFIX.search(words[0]).group(2)
    arg_patterns = PINNED_WRAPPERS[name]
    call = "scripts/" + name
    shape = f"`{call} " + ("<PR number> <40-hex sha>" if len(arg_patterns) == 2 else "<PR number>") + "`"
    # R4-01: the hash below is taken before anything else in the line runs
    whole = re.compile(re.escape(call) + "".join(" " + p.pattern for p in arg_patterns))
    if whole.fullmatch(state.get("whole", "").strip(" \t\n")) is None:
        deny(
            f"run the wrapper only as the whole command, exactly {shape}: nothing before, after or beside it "
            "(no ; && || | & newline, group, subshell, wrapper or nesting), because the guard checks the script before the rest of the line runs"
        )
    exact = (
        words[0] == call
        and len(words) == len(arg_patterns) + 1
        and all(p.fullmatch(w) for p, w in zip(arg_patterns, words[1:], strict=True))
        and not assigns
        and not wrappers
        and not (cmd.writes or cmd.heredocs or cmd.subs)
        and state["known"]
        and here in project_roots(state["cwd"])
    )
    if not exact:
        deny(
            f"run the wrapper only as exactly {shape} from the project root: no other path, no cd or env prefix, "
            "no wrapper, redirect or substitution (the project allow rule approves that text, so the guard narrows it)"
        )
    if not wrapper_is_pinned(here, require_pins(), name):
        deny(
            f"{call} is missing, a symlink, or not the pinned version (SHA-256 in scripts/hooks/guard.pins); "
            "only a tooling session may change the wrapper, together with the pin"
        )


def runs_merge_ready(words):
    """True when the command runs a file whose name starts with merge_ready.py: directly, or as the script operand of an interpreter (the first
    argument that is not an option; -c and -m run something else)."""
    if MERGE_READY_NAME.search(words[0]):
        return True
    if not INTERPRETERS.match(os.path.basename(words[0])):
        return False
    args = iter(words[1:])
    for a in args:
        if a in ("-W", "-X", "--check-hash-based-pycs"):
            next(args, None)
        elif a.startswith("-") and not a.startswith("--") and re.search("[cm]", a[1:]):
            return False
        elif not a.startswith("-") or a == "-":
            return bool(MERGE_READY_NAME.search(a))
    return False


SAME_CODE = (
    "import importlib.util, marshal, sys\n"  # run in a child process, so a malformed cache file that crashes marshal cannot crash the guard
    "src, data = open(sys.argv[1], 'rb').read(), open(sys.argv[2], 'rb').read()\n"
    "same = data[:4] == importlib.util.MAGIC_NUMBER and marshal.loads(data[16:]) == compile(src, sys.argv[1], 'exec', dont_inherit=True)\n"
    "print('same' if same else 'different')\n"
)


def cached_is_pinned_source(source, cached):
    """True when the cache file `cached` holds exactly the code compiled from `source` (code objects compare their bytecode, constants and names,
    not the header, so the invalidation mode does not matter)."""
    try:
        if not stat.S_ISREG(os.lstat(cached).st_mode):
            return False
        r = subprocess.run([sys.executable, "-I", "-c", SAME_CODE, source, cached], capture_output=True, text=True, timeout=30)
    except (OSError, subprocess.SubprocessError):
        return False
    return r.returncode == 0 and r.stdout.strip() == "same"


def merge_ready_shadow(root):
    """The first entry Python could load in place of what merge_ready.py imports (it puts scripts/ first on sys.path), or None: a standard library
    module name in scripts/ (pathlib.py, json/, _strptime.pyc, x.cpython-313-....so); anything named repo_slug.* or repo_slug/ but the regular file
    repo_slug.py (a package or an extension module wins over it, R1-01 of #387); and in scripts/__pycache__ any repo_slug.* other than this
    interpreter's cache file holding the code of repo_slug.py (a forged cache file runs instead of the source). merge_ready.py itself runs as a
    script, so Python never reads a cache file for it. Run after the pin check, so repo_slug.py is the pinned source."""
    scripts = os.path.join(root, "scripts")
    try:
        names = sorted(os.listdir(scripts))
    except OSError:
        return None  # the pin check denies a missing directory
    for n in names:
        if n.split(".")[0] in sys.stdlib_module_names or (n.split(".")[0] == "repo_slug" and n != "repo_slug.py"):
            return n
    try:
        cached = sorted(n for n in os.listdir(os.path.join(scripts, "__pycache__")) if n.split(".")[0] == "repo_slug")
    except (FileNotFoundError, NotADirectoryError):
        return None  # no cache directory: nothing is read from it
    except OSError:
        return "__pycache__"
    own = f"repo_slug.{sys.implementation.cache_tag}.pyc"
    source = os.path.join(scripts, "repo_slug.py")
    return next(("__pycache__/" + n for n in cached if n != own or not cached_is_pinned_source(source, os.path.join(scripts, "__pycache__", n))), None)


def merge_ready_is_pinned(root, pins):
    """scripts/ is not a symlink, merge_ready.py and repo_slug.py are regular files (not symlinks) with their pinned SHA-256."""
    scripts = os.path.join(root, "scripts")
    try:
        if os.path.islink(scripts):
            return False
        for name in MERGE_READY_FILES:
            path = os.path.join(scripts, name)
            if not stat.S_ISREG(os.lstat(path).st_mode):
                return False
            with open(path, "rb") as f:
                if hashlib.sha256(f.read()).hexdigest() != pins["scripts/" + name]:
                    return False
    except OSError:
        return False
    return True


def merge_ready_checkout_problem(root):
    """Why root is not a clean checkout of origin/main, or None (owner decision 7412178313 item 1 on #545: the orchestrator runs merge_ready.py
    itself, from a clean checkout of origin/main): HEAD is the commit of refs/remotes/origin/main (a branch or a detached HEAD) and
    `git status --porcelain` is empty, untracked files included. Whether the ref is fresh is the caller's `git fetch origin main`."""
    main = git_out(root, "rev-parse", "--verify", "-q", "refs/remotes/origin/main^{commit}")
    if not main or git_out(root, "rev-parse", "--verify", "-q", "HEAD^{commit}") != main:
        return (
            "HEAD is not the commit of refs/remotes/origin/main; run `git fetch origin main`, then `git checkout -q --detach origin/main` "
            "(as their own commands)"
        )
    if dirty(root):
        return "the checkout is not clean (`git status --porcelain` is not empty); keep files such as comment bodies outside it"
    return None


def check_merge_ready(cmd, assigns, words, wrappers, state):
    """The exact merge agent call only (owner request, 2026-11-24), as the whole command, from the project root, with the pinned files. Raw words
    are judged, so $(...), backticks, $VAR, globs and braces never match."""
    here = os.path.realpath(state["cwd"])
    shape = (
        "`python3 -I scripts/merge_ready.py [--wait] [--approval <comment id>] <PR number> <40-hex sha> <kind>` "
        "(--approval with kind owner-batch and only with it)"
    )
    if MERGE_READY_WHOLE.fullmatch(state.get("whole", "").strip(" \t\n")) is None:
        deny(
            f"run merge_ready.py only as the whole command, exactly {shape}: nothing before, after or beside it "
            "(no ; && || | & newline, group, subshell, wrapper, env prefix, redirect or nesting), because the guard checks the files before the rest "
            "of the line runs"
        )
    exact = (
        MERGE_READY_WHOLE.fullmatch(" ".join(words)) is not None
        and not any(re.search(r"\s", w) for w in words)
        and not assigns
        and not wrappers
        and not (cmd.writes or cmd.heredocs or cmd.subs)
        and state["known"]
        and here in project_roots(state["cwd"])
    )
    if not exact:
        deny(
            f"run merge_ready.py only as exactly {shape} from the project root: no other path or interpreter, no cd or env prefix, "
            "no wrapper, redirect or substitution (the project allow rule approves that text, so the guard narrows it)"
        )
    if not merge_ready_is_pinned(here, require_pins()):
        deny(
            "scripts/merge_ready.py or scripts/repo_slug.py is missing, a symlink, or not the pinned version (SHA-256 in scripts/hooks/guard.pins); "
            "only a tooling session may change them, together with the pins"
        )
    shadow = merge_ready_shadow(here)
    if shadow:
        deny(
            f"scripts/{shadow} could be imported in place of a standard library module or the pinned repo_slug.py (merge_ready.py puts scripts/ "
            "first on sys.path); remove it (a stale cache file: remove scripts/__pycache__)"
        )
    problem = merge_ready_checkout_problem(here)
    if problem:
        deny(f"run merge_ready.py only from a clean checkout of origin/main (owner decision 7412178313 item 1): {problem}")


def split_value(v, ifs):
    """Bash's field splitting of the value v of an unquoted expansion: (fields, lead, trail). IFS blanks collapse and are trimmed, every other IFS
    character ends a field (so a leading or doubled one leaves an empty field); lead says that leading blanks end the text before the value, trail
    that a delimiter touches its end."""
    ifs = " \t\n" if ifs is None else ifs
    if not v or not ifs:
        return ([v] if v else []), False, False
    w, o = "".join(c for c in ifs if c in " \t\n"), "".join(c for c in ifs if c not in " \t\n")
    wc, oc = ("[" + re.escape(w) + "]") if w else "(?!)", ("[" + re.escape(o) + "]") if o else "(?!)"
    delim = re.compile(f"{wc}*{oc}{wc}*|{wc}+")
    fields, pos, ms = [], 0, list(delim.finditer(v))
    for m in ms:
        fields.append(v[pos : m.start()])
        pos = m.end()
    fields.append(v[pos:])
    lead = bool(ms) and ms[0].start() == 0 and not re.search(oc, ms[0].group())  # R4-11: after a leading IFS character the empty field joins the text before
    trail = bool(ms) and ms[-1].end() == len(v)
    if lead:
        fields.pop(0)  # leading blanks leave no empty field
    if trail:
        fields.pop()  # nor does a trailing delimiter
    return fields, lead, trail


def expand_fields(w, state):
    """The words bash makes of w: only the text an unquoted expansion produced is split on IFS, the literal text next to it joins the first and last
    field (R3-07). Unknown variables stay as text."""
    for q in BRANCH_SUBS:
        if q in w:
            w = Word(w.replace(q, branch(state["cwd"]) or q))
    out, cur, open_, pos = [], "", False, 0

    def flush():
        nonlocal cur, open_
        if open_:
            out.append(cur)
        cur, open_ = "", False

    for m in re.finditer(r"\$\{(\w+)\}|\$(\w+)", w):
        name = m.group(1) or m.group(2)
        val = state["vars"].get(name, state["cwd"] if name == "PWD" else os.environ.get("CLAUDE_PROJECT_DIR") if name == "CLAUDE_PROJECT_DIR" else None)
        lit = w[pos : m.start()]
        cur, open_, pos = cur + lit, open_ or bool(lit), m.end()
        if val is None:
            cur, open_ = cur + m.group(0), True
        elif m.start() in getattr(w, "qd", ()):
            cur, open_ = cur + val, True
        else:
            if state.get("ifs_unknown"):
                deny("IFS is set to a value the guard cannot read, so it cannot tell how an unquoted expansion splits; write the value out")
            fields, lead, trail = split_value(val, state.get("ifs"))
            if lead:
                flush()
            for k, f in enumerate(fields):
                if k:
                    flush()
                cur, open_ = cur + f, True
            if trail:
                flush()
    cur, open_ = cur + w[pos:], open_ or pos < len(w)
    flush()
    return [Word(f) for f in out]


def track_ifs(a, state):
    """R1-08, R2-07: a literal IFS changes how an unquoted expansion splits; a computed one cannot be read; IFS+= appends to the current value."""
    name, plus, val = ASSIGN_PARTS.match(a).groups()
    if name == "IFS":
        val = expand(Word(val), state)
        if plus:
            val = (" \t\n" if state.get("ifs") is None else state["ifs"]) + val
        state["ifs"], state["ifs_unknown"] = val, bool(re.search(r"[$`]", val)) or bool(state.get("ifs_taint"))


def nameref(prog, args):
    return prog in ("declare", "typeset", "local") and any(re.fullmatch(r"-[a-zA-Z]*n[a-zA-Z]*", a) for a in args)


def sets_ifs(cmd, prog, args):
    """R3-06, R4-14, R4-15: how a statement other than IFS=v changes IFS. "default" for unset IFS; "unknown" for read, printf -v, a nameref, a for
    loop, eval, let, ${IFS:=v} and a name built from an expansion; None when IFS is no name argument (a message that mentions IFS) or the verb
    never changes how bash splits (export, readonly, mapfile)."""
    k = 0
    while k < len(cmd.words) and (cmd.words[k] in RESERVED - {"for", "select"} or cmd.words[k] in ("time", "-p")):
        k += 2 if cmd.words[k] == "function" else 1  # time -p and function NAME come before the loop too (R4-14)
    if cmd.words[k : k + 2] in (["for", "IFS"], ["select", "IFS"]) or any(re.search(r"\$\{IFS:?=", w) for w in cmd.words):
        return "unknown"
    if prog in ("eval", "let"):
        return "unknown" if re.search(r"\bIFS\b", " ".join(args)) else None
    if prog == "printf":
        names = [a[2:] or b for a, b in zip(args, args[1:] + [""], strict=True) if a.startswith("-v")]
    elif prog in ("unset", "read", "declare", "typeset", "local"):
        names = [a for a in args if not a.startswith("-") and "=" not in a]
        names += [a.split("=", 1)[1] for a in args if "=" in a and not a.startswith("-") and nameref(prog, args)]
    else:
        return None
    if any(re.search(r"[$`]", a) for a in names):
        return "unknown"
    if "IFS" not in names:
        return None
    return "default" if prog == "unset" and all(a == "-v" or not a.startswith("-") for a in args) else "unknown"


def record_var(a, state, scoped=False):
    """Remember the value of NAME=v, NAME+=v (also by export and declare, R3-09) and the IFS it may set. scoped (#282): the assignment may not
    run or runs in a subshell, so the variable is unknown from here on (and so is IFS)."""
    name, plus, val = ASSIGN_PARTS.match(a).groups()
    if (scoped or name in state.get("volatile", ()) or state.get("untracked")) and not state.get("floor"):  # R1-03, R1-05 of #768
        forget(name, state)
        return
    if not state.get("floor"):  # main tracked no IFS
        track_ifs(a, state)
    if plus:  # NAME+=v appends to a value we know (R1-03: also text that still holds an expansion); an unknown one is forgotten
        old = state["vars"].get(name)
        if old is None:
            state["vars"].pop(name, None)
        else:
            state["vars"][name] = old + expand(Word(val), state)
    elif val in BRANCH_SUBS:
        state["vars"][name] = branch(state["cwd"]) or val
    elif val in ("$IFS", "${IFS}") and not state.get("floor") and not state.get("ifs_unknown"):  # OLDIFS=$IFS copies the value (R4-15)
        state["vars"][name] = " \t\n" if state.get("ifs") is None else state["ifs"]
    elif "$" in val or "`" in val:
        state["vars"].pop(name, None)
    else:
        state["vars"][name] = val


BRACE_LIMIT = 5000
BRACE_CHARS = 2_000_000  # R2-01: the work, not only the words: each expansion step scans and copies its string
BRACE_SEQ = re.compile(r"(-?\d+)\.\.(-?\d+)(?:\.\.(-?\d+))?|([A-Za-z])\.\.([A-Za-z])(?:\.\.(-?\d+))?")


def brace_sequence(body):
    """The items of {x..y[..incr]} (numbers, also zero padded, or letters), or None when body is no sequence."""
    m = BRACE_SEQ.fullmatch(body)
    if not m:
        return None
    if m.group(1) is not None:
        a, b, step = m.group(1), m.group(2), int(m.group(3) or 1) or 1
        width = max(len(a), len(b)) if re.match(r"-?0\d", a) or re.match(r"-?0\d", b) else 0
        lo, hi = int(a), int(b)
        if abs(hi - lo) // abs(step) >= BRACE_LIMIT:
            raise ValueError("brace sequence too large")
        nums = range(lo, hi + 1, abs(step)) if lo <= hi else range(lo, hi - 1, -abs(step))
        return [str(n).zfill(width) for n in nums]
    lo, hi, step = ord(m.group(4)), ord(m.group(5)), abs(int(m.group(6) or 1)) or 1
    return [chr(c) for c in (range(lo, hi + 1, step) if lo <= hi else range(lo, hi - 1, -step))]


def brace_pairs(s):
    """R1-01: one pass over s: {index of an opening brace: (index of its closing brace, the commas at its own depth)}; ${...} is skipped and an
    unmatched { has no entry."""
    stack, pairs, i = [], {}, 0
    while i < len(s):
        if s.startswith("${", i):
            i = s.find("}", i) + 1 or len(s)
            continue
        if s[i] == "{":
            stack.append((i, []))
        elif s[i] == "}" and stack:
            start, commas = stack.pop()
            pairs[start] = (i, commas)
        elif s[i] == "," and stack:
            stack[-1][1].append(i)
        i += 1
    return pairs


def brace_expand(s, left=None):
    """#284: bash's brace expansion of s ({a,b}, {x..y}, nested and in sequence; ${...} and a body with no comma or sequence stay literal). Raises
    ValueError when it makes more than BRACE_LIMIT words (counted while it expands, so a huge product stops early)."""
    left = [BRACE_LIMIT, BRACE_CHARS] if left is None else left
    left[1] -= len(s)
    if left[1] < 0:
        raise ValueError("brace expansion too much work")
    pairs = brace_pairs(s)
    for i in sorted(pairs):
        close, commas = pairs[i]
        if not commas and close - i > 64:  # a sequence such as {1..5000} is short; do not slice a long body that cannot be one
            continue
        cuts = [i] + commas + [close]
        items = [s[a + 1 : b] for a, b in zip(cuts, cuts[1:], strict=False)] if commas else brace_sequence(s[i + 1 : close])
        if items is not None:
            return [r for it in items for r in brace_expand(s[:i] + it + s[close + 1 :], left)]
    left[0] -= 1
    if left[0] < 0:
        raise ValueError("brace expansion too large")
    return [s]


def brace_words(words):
    """#284: cmd.words after brace expansion, which bash does before every other expansion (an empty result is dropped; the assignments in front of
    the command name are not expanded)."""
    out, lead = [], True
    for w in words:
        lead = lead and is_assign(w, "shell")
        if lead or not getattr(w, "glob", False) or "{" not in w:
            out.append(w)
            continue
        try:
            parts = brace_expand(str(w))
        except ValueError:
            deny("a brace expansion that large cannot be checked; write the words out")
        for p in parts:
            if p or len(parts) == 1:
                nw = Word(p)
                nw.glob, nw.asg, nw.ud, nw.us = w.glob, getattr(w, "asg", None), w.ud, getattr(w, "us", True)
                out.append(nw)
    return out


def check_simple(cmd, state, depth):
    if depth > 8:
        deny("command nesting is too deep to check")
    cmd.words = brace_words(cmd.words)
    if cmd.gettext:  # R5-01: bash looks $"..." up in a message catalog when it parses the line, so its value cannot be known here
        deny('a $"..." word is translated by bash when it parses the line, so the guard cannot read it; write "..." without the $')
    for t in cmd.writes:
        tw = Word(t)
        tw.glob = True
        for w in brace_words([tw]) if "{" in t else [tw]:  # R1-07: > {,CLAUDE.md} and > CLAUDE.m? write the process file
            w.glob = bool(re.search(r"[*?\[]", w))
            guard_target(expand(w, state), state, "redirect to")
    floor = state.get("floor")  # the floor pass judges the line with main's semantics, and check_bash denies if either pass does
    assigns, words, nested, wrappers = unwrap(cmd.words, "floor" if floor else "prog" if cmd.prog_first else "shell")
    for a in assigns:
        if ASSIGN.match(a):  # after env or sudo every word with an = is one (A.B=1), but only NAME=v can be read
            check_assign(a if floor else expand(a, state))  # R5-03: main checked the raw word
    for s in nested:
        check_command_string(s, child(state), depth + 1)
    if words and WRAPPER_PREFIX.search(words[0]):
        check_mark_ready(cmd, assigns, words, wrappers, state)
        return
    if words and runs_merge_ready(words):
        check_merge_ready(cmd, assigns, words, wrappers, state)
        return
    if len(words) > 1 and INDEXED.match(words[0]):  # R4-04: FOO[a[1]]=1 git push ... runs git; the subscript cannot be parsed reliably
        deny("an indexed assignment such as NAME[k]=v in front of a command is not an assignment in bash, but the command still runs; remove it")
    if not words:
        for a in assigns:  # a plain assignment statement: remember literal values (R2-09: env and sudo set nothing in this shell)
            if wrappers - {"time"} and not floor:  # main recorded these too
                continue
            record_var(a, state, cmd.scoped)
        return
    if any(cmd.words[k] in ("for", "select") and cmd.words[k + 1] in GLOB_VARS for k in range(len(cmd.words) - 1)):
        deny("GLOBIGNORE, BASHOPTS and SHELLOPTS change how patterns expand in ways the guard cannot see")
    how = None if floor else sets_ifs(cmd, os.path.basename(words[0]), words[1:])
    if how == "default":
        state["ifs"], state["ifs_unknown"] = None, bool(state.get("ifs_taint"))
    elif how:
        state["ifs_unknown"] = state["ifs_taint"] = True
    if floor:  # main expanded without splitting, and never the command name
        rest, first = [expand(w, state) for w in words[1:]], [words[0]]
    else:
        rest = []
        for w in words[1:]:
            fs = expand_fields(w, state) if getattr(w, "ud", False) else [expand(w, state)]
            for f in fs:
                f.glob = f.glob or getattr(w, "glob", False)
                f.us = getattr(w, "us", True)
            rest += fs
        first = expand_fields(words[0], state) if getattr(words[0], "ud", False) else [expand(words[0], state)]
    if first != [words[0]]:  # R1-08, R2-08: X="git push"; $X --force origin work, also as "$X"; only an unquoted $X splits
        sub = Cmd()
        sub.words, sub.heredocs, sub.piped, sub.prog_first = first + rest, cmd.heredocs, cmd.piped, True
        if sub.words:
            check_simple(sub, state, depth + 1)
        return
    words = [words[0]] + rest
    prog, args = os.path.basename(words[0]), words[1:]
    if "$" in words[0] or "`" in words[0]:
        if any(a in SENSITIVE_SUBS for a in args[:3]):  # R3-09: main's check, in both passes (only the model reads A+=x or env A.B=1 as assignments)
            deny("the command name is built from a variable or substitution; write it out")
        return
    if prog in LINTER_FLAGS:
        check_linter(prog, args)
    if prog == "shopt" and "globstar" in args:
        GLOBSTAR["on"] = True
    expands = any(re.search(r"[$`]", a) or (getattr(a, "glob", False) and re.search(r"[*?\[]", a)) for a in args)  # shopt dotglo? names dotglob
    if prog == "shopt" and ({"extglob", "nocaseglob", "dotglob"} & set(args) or expands):
        deny(
            "shopt extglob, nocaseglob and dotglob change how patterns expand in ways the guard cannot see (nor can it read a shopt word built "
            "from an expansion)"
        )
    if prog in ("cd", "pushd"):
        tgt = [a for a in args if not a.startswith("-")]
        t = tgt[-1] if tgt else "~"
        if t == "$(git rev-parse --show-toplevel)":
            state["cwd"] = git_out(state["cwd"], "rev-parse", "--show-toplevel") or state["cwd"]
        elif "$" in t or "`" in t:
            state["known"] = False
        else:
            state["cwd"] = os.path.normpath(os.path.join(state["cwd"], os.path.expanduser(t)))
        return
    if prog == "git":
        if state.get("ifs_unknown"):
            deny("IFS is set to a value the guard cannot read, so it cannot tell how git's arguments split; write the value out")
        check_git([words[0]] + args, child(state, xargs="xargs" in wrappers, depth=depth))
        return
    if prog in ("export", "declare", "typeset", "readonly", "local"):
        for a in args:
            if "=" in a and re.search(r"[$`]", a.split("=", 1)[0]):  # R4-10: export $T=v, export GIT_CONFIG_PARAMETERS$X=v
                deny("an assignment whose name is built from a variable or substitution cannot be checked; write the name out")
            if ASSIGN.match(a):
                check_assign(a)
                if not floor:  # R4-09: main kept the old value, because the statement may not run in this shell
                    record_var(a, state, cmd.scoped)
    if prog in ("export", "declare", "typeset", "readonly", "local", "read", "mapfile", "readarray", "printf"):  # R2-13: set without NAME=v
        pairs = zip(args, args[1:] + [""], strict=True)
        names = args if prog != "printf" else [a[2:] if len(a) > 2 else b for a, b in pairs if a.startswith("-v")]
        if nameref(prog, args):  # R=GIT_CONFIG_X; R4-13: declare -n R; R=X sets the target later, out of sight
            if any(not a.startswith("-") and ("=" not in a or re.search(r"[$`]", a.split("=", 1)[1])) for a in args):
                deny("a nameref without a literal target cannot be followed; write declare -n NAME=TARGET")
            names += [a.split("=", 1)[1] for a in args if "=" in a and not a.startswith("-")]
            if not state.get("floor"):  # R1-05 of #768: R=v assigns the target out of sight, so neither name is known from here on
                pairs = {n for a in args if "=" in a and not a.startswith("-") for n in a.split("=", 1)}
                state["volatile"] = state.get("volatile", frozenset()) | pairs
                for n in pairs:
                    forget(n, state)
        if any(GIT_CONFIG_NAME.match(a) or a in GLOB_VARS for a in names):
            deny(
                "a GIT_CONFIG_* variable, GLOBIGNORE, BASHOPTS or SHELLOPTS set this way (read, printf -v, export without a value) cannot be checked; "
                "assign it with NAME=value"
            )
    if prog in ("export", "declare", "typeset", "readonly", "local"):
        return
    texts = stdin_texts(cmd)
    if prog in SHELLS:
        ran_c = False
        if (string := shell_string(args)) is not None:  # a new shell starts with the default IFS
            check_command_string(string, child(state, ifs=None, ifs_unknown=bool(state.get("ifs_taint"))), depth + 1)
            ran_c = True
        for body in cmd.heredocs if ran_c else texts:
            check_command_string(body, child(state), depth + 1)
        return
    if prog == "eval":  # R2-01 of #768: eval runs in this shell, so what it assigns, traps and namerefs holds after it (the floor kept main's child)
        scope = state.get("scope", ())  # R3-01 of #768: bash parses eval's string on its own, so a closer in it ends no outer body
        check_command_string(" ".join(args), child(state) if floor else state, depth + 1)
        state["scope"] = scope
        return
    if prog == "trap":  # the first non-option argument is a command string the shell runs later (R5-01)
        if not floor and any(a.upper() in ("DEBUG", "RETURN", "ERR") for a in args):  # R1-05 of #768: it may run before any later command
            state["untracked"] = True
            for name in list(state["vars"]):
                forget(name, state)
            if any("IFS" in a for a in args):
                state["ifs_unknown"] = state["ifs_taint"] = True
        for body in [a for a in args if not a.startswith("-")][:1]:
            check_command_string(body, child(state), depth + 1)
        return
    if prog == "find":
        j = 0
        while j < len(args):
            if args[j] in ("-exec", "-execdir", "-ok", "-okdir"):
                k, inner = j + 1, []
                while k < len(args) and args[k] not in (";", "+"):
                    inner.append(args[k])
                    k += 1
                sub = Cmd()
                sub.words, sub.prog_first = inner, True
                check_simple(sub, child(state), depth + 1)
                j = k
            j += 1
        if "-delete" in args:
            for a in args:
                if a.startswith(("-", "(", "!")):
                    break
                guard_target(a, state, "find -delete under")
        return
    if INTERPRETERS.match(prog):
        code = " ".join(args + texts)
        if CODE_WRITES.search(code):
            for pat in PROTECTED + ALWAYS:
                hit = re.search(r"(^|[\s'\"=/])" + re.escape(pat.rstrip("/")) + (r"(/|\b)" if pat.endswith("/") else r"\b"), code)
                if hit and (pat in ALWAYS or not TOOLING):
                    deny(f"inline code looks like it writes to the protected path {pat}")
        if PROCESS_CALLS.search(code):
            check_literals(code, state, depth)
    for t in write_targets(prog, args):
        guard_target(t, state)


def guard_target(path, state, what="write to"):
    """guard_path, but after a cd whose target could not be resolved a relative path cannot be judged: deny it."""
    if not state["known"] and path and not os.path.isabs(path) and not path.startswith(("~", "$")):
        deny(
            f"{what} {path}: an earlier cd target is built from a variable or substitution, or a ) on a line with a case may end the wrong "
            "subshell; write the directory out"
        )
    guard_path(path, state["cwd"], what)


def check_bash(command, cwd):
    if re.search("(" + "|".join(map(re.escape, PINNED_WRAPPERS)) + r")\\\r?\n", command):  # R5-02: `mark-ready.sh\<newline>1` joins to a different word
        deny("a line continuation right after a wrapper name is not allowed; write the exact call, e.g. `scripts/mark-ready.sh <PR number>`")
    for floor in (True, False):  # main's verdict is a floor: the line is denied if main's semantics or the model deny it (escalation of #252)
        check_command_string(command, {"cwd": cwd, "known": True, "vars": {}, "ifs": None, "ifs_unknown": False, "whole": command, "floor": floor, "curs": {}})


def main():
    try:
        data = json.load(sys.stdin)
    except ValueError:
        deny("unreadable hook input")
    tool = data.get("tool_name", "")
    inp = data.get("tool_input") or {}
    cwd = data.get("cwd") or os.getcwd()
    if tool == "Bash":
        check_bash(inp.get("command", ""), cwd)
    elif tool in GUARDED_TOOLS:
        guard_path(inp.get("file_path") or inp.get("notebook_path") or "", cwd, "edit of")
    sys.exit(0)


def run_guarded():
    try:
        main()
    except SystemExit:
        raise
    except Exception as e:  # fail closed: a crashing guard must not look like an allow (exit 1 would not block)
        deny(f"internal error ({type(e).__name__}: {e}); report this to the owner")


if __name__ == "__main__":
    run_guarded()
