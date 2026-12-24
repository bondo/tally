"""Issue #494: every `uses: owner/repo[/path]@<40 hex> # vX.Y` in .github/workflows is the commit of tag vX.Y in owner/repo.

check_ci_hardening.py only checks the FORMAT of a pin. GitHub resolves a commit that exists only in a fork through the parent repository
(an impostor commit), so a "bumped" pin to such a sha keeps the format check green and runs the fork's code, in the pages deploy job with
`id-token: write`. This check asks the action's own repository (`git ls-remote --tags`; an annotated tag counts by the commit it points to)
and fails when the sha is not that tag's commit, when the tag is missing, or when the repository cannot be read (fail closed). It needs
the network, so CI runs it in the workflow-lint job; verify.sh runs only its offline tests. The sha is not frozen here: a Dependabot bump
changes the sha and the tag comment together and passes. A tag that upstream moves turns this red on any PR until the pin is bumped (fail closed, on purpose).
Run: python3 -I scripts/check_action_pins.py (exit 1 and one line per problem)."""

import os
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BASE = "https://github.com/"
USES = re.compile(r"^\s*(?:-\s+)?uses:\s*(?P<repo>[\w.-]+/[\w.-]+)(?:/[\w./-]*)?@(?P<sha>[0-9a-f]{40})[ \t]+#[ \t]*(?P<tag>v\d+(?:\.\d+)+)(?![\w.-])")
ANY_USES = re.compile(r"^\s*(?:-\s+)?uses:\s*(?P<ref>\S+)")
TIMEOUT = 60


def pins(root: str | Path) -> list[tuple[str, str, str, str]]:
    """(workflow file name, owner/repo, sha, tag) of every pinned remote `uses:` line, in file and line order."""
    found = []
    for path in sorted((Path(root) / ".github/workflows").glob("*.y*ml")):
        for line in path.read_text().splitlines():
            if m := USES.match(line):
                found.append((path.name, m["repo"], m["sha"], m["tag"]))
    return found


def _ls_remote(url: str, tag: str, retries: int) -> str | None:
    """The commit of `tag` in the repository at url, or None when it has no such tag; raises OSError when the repository cannot be read."""
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")} | {"GIT_TERMINAL_PROMPT": "0"}
    refs = [f"refs/tags/{tag}", f"refs/tags/{tag}^{{}}"]
    error = ""
    for attempt in range(retries):
        try:
            done = subprocess.run(["git", "ls-remote", "--tags", url, *refs], capture_output=True, text=True, timeout=TIMEOUT, env=env, check=False)
        except (OSError, subprocess.TimeoutExpired) as e:
            error = str(e)
        else:
            if done.returncode == 0:
                commits = {ref: sha for sha, ref in (ln.split("\t", 1) for ln in done.stdout.splitlines() if "\t" in ln)}
                return commits.get(refs[1]) or commits.get(refs[0])
            error = done.stderr.strip().splitlines()[-1] if done.stderr.strip() else f"exit {done.returncode}"
        if attempt + 1 < retries:
            time.sleep(2 ** (attempt + 1))
    raise OSError(error)


def unreadable(root: str | Path) -> list[str]:
    """Remote `uses:` lines that pins() cannot read (tag comment `# v1.2.3-rc1`, none, a ref that is no sha): skipped, they would go unchecked."""
    found = []
    for path in sorted((Path(root) / ".github/workflows").glob("*.y*ml")):
        for line in path.read_text().splitlines():
            if (m := ANY_USES.match(line)) and not m["ref"].startswith(("./", "$/")) and not USES.match(line):
                found.append(f"{path.name}: `{line.strip()}` is not `owner/repo@<40 hex> # vX.Y`, so its pin cannot be checked against the tag")
    return found


def problems(root: str | Path = ROOT, base: str = BASE, retries: int = 3) -> list[str]:
    found = pins(root)
    if not found:
        return ["no pinned `uses: owner/repo@<sha> # vX.Y` line found in .github/workflows: the pin check read nothing"]
    out = unreadable(root)
    commits: dict[tuple[str, str], str | OSError | None] = {}
    for file, repo, sha, tag in found:
        if (repo, tag) not in commits:
            try:
                commits[repo, tag] = _ls_remote(f"{base}{repo}", tag, retries)
            except OSError as e:
                commits[repo, tag] = e
        actual = commits[repo, tag]
        if isinstance(actual, OSError):
            out.append(f"{file}: {repo} cannot be read to check {tag} ({actual})")
        elif actual is None:
            out.append(f"{file}: {repo} has no tag {tag}, so {sha[:12]} is unverified (a wrong version comment, or a commit that is not a release)")
        elif actual != sha:
            out.append(f"{file}: {repo}@{sha[:12]} is not the commit of tag {tag} ({actual[:12]}): an impostor commit from a fork, or a wrong version comment")
    return list(dict.fromkeys(out))


if __name__ == "__main__":
    bad = problems()
    for p in bad:
        print(f"check_action_pins: {p}")
    sys.exit(1 if bad else 0)
