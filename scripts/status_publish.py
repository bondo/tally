#!/usr/bin/env python3
"""Publish status.svg and status.json to the `status` branch with a plain push (git plumbing, no working tree).

Usage: python3 -I scripts/status_publish.py --svg status.svg --json status.json [--md status.md] [--graph status-graph.svg]
                                            [--tests status-tests.svg]
                                            [--repo .] [--remote origin] [--branch status]

The detail page status.md is published too when --md is given, or when a file named status.md sits next to the SVG; the
open-task graph status-graph.svg the same way (--graph, or a file of that name next to the SVG); the coverage donuts
status-tests.svg the same way (--tests). Neither has a stamp, so they are compared byte for byte.

Creates the orphan branch when the remote has none; builds a new commit on the remote tip otherwise; makes no
commit when the SVG is unchanged apart from its generated stamp and the page, the graph and the donuts are unchanged.
Never force-pushes: a rejected push is retried once
on the fresh tip, then fails. Prints created, updated or unchanged. Exit 2 on any error.
"""

import argparse
import re
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import status_visual  # noqa: E402  # justified: must follow the sys.path insert above

IDENTITY = ("-c", "user.name=github-actions[bot]", "-c", "user.email=41898282+github-actions[bot]@users.noreply.github.com")
BRANCH = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]*")
PROTECTED = ("main", "master")


class PublishError(Exception):
    pass


def git(repo: str, *args: str, stdin: str | None = None, ok: tuple[int, ...] = (0,)) -> subprocess.CompletedProcess[str]:
    res = subprocess.run(["git", "-C", repo, *args], input=stdin, capture_output=True, text=True)
    if res.returncode not in ok:
        raise PublishError(f"git {args[0]} failed: {res.stderr.strip()[:200]}")
    return res


def _read(path: str | Path) -> str:
    try:
        return Path(path).read_text(encoding="utf-8")
    except OSError as e:
        raise PublishError(f"{path}: cannot read ({e.strerror})") from None


def _attempt(
    repo: str, svg: str, js: str, remote: str, branch: str, md: str | None = None, graph: str | None = None, tests: str | None = None
) -> str:
    ref = f"refs/heads/{branch}"
    found = git(repo, "ls-remote", "--exit-code", "--heads", remote, ref, ok=(0, 2))
    parent, outcome = None, "created"
    if found.returncode == 0:
        git(repo, "fetch", "--quiet", remote, ref)
        parent = git(repo, "rev-parse", "FETCH_HEAD").stdout.strip()
        old = git(repo, "show", f"{parent}:status.svg", ok=(0, 128))
        if (
            old.returncode == 0
            and status_visual.same_ignoring_stamp(old.stdout, svg)  # type: ignore[no-untyped-call]  # justified: status_visual is not typed yet
            and all(_same(repo, parent, name, content) for name, content in (("status.md", md), ("status-graph.svg", graph), ("status-tests.svg", tests)))
        ):
            return "unchanged"
        outcome = "updated"
    if parent:  # no page, graph or donuts this time: keep the one already on the branch rather than delete it
        md = md if md is not None else _old(repo, parent, "status.md")
        graph = graph if graph is not None else _old(repo, parent, "status-graph.svg")
        tests = tests if tests is not None else _old(repo, parent, "status-tests.svg")
    extra = [("status-graph.svg", graph), ("status-tests.svg", tests), ("status.md", md)]
    files = sorted([("status.json", js), ("status.svg", svg), *[(n, c) for n, c in extra if c is not None]])
    entries = "".join(f"100644 blob {git(repo, 'hash-object', '-w', '--stdin', stdin=content).stdout.strip()}\t{name}\n" for name, content in files)
    tree = git(repo, "mktree", stdin=entries).stdout.strip()
    parents = ("-p", parent) if parent else ()
    commit = git(repo, *IDENTITY, "commit-tree", tree, *parents, "-m", "status: update").stdout.strip()
    push = git(repo, "push", "--quiet", remote, f"{commit}:{ref}", ok=(0, 1))
    if push.returncode != 0:
        raise _Rejected(push.stderr.strip()[:200])
    return outcome


def _old(repo: str, parent: str, name: str) -> str | None:
    res = git(repo, "show", f"{parent}:{name}", ok=(0, 128))
    return res.stdout if res.returncode == 0 else None


def _same(repo: str, parent: str, name: str, content: str | None) -> bool:
    """True when nothing is offered for this file, or the branch already has exactly this content."""
    return content is None or _old(repo, parent, name) == content


class _Rejected(PublishError):
    pass


def publish(
    repo: str,
    svg_path: str,
    json_path: str,
    remote: str = "origin",
    branch: str = "status",
    md_path: str | None = None,
    graph_path: str | None = None,
    tests_path: str | None = None,
) -> str:
    if branch in PROTECTED or not BRANCH.fullmatch(branch) or not re.fullmatch(r"[A-Za-z0-9._/-]+", remote):
        raise PublishError(f"refusing to publish to branch {branch!r}")
    svg, js = _read(svg_path), _read(json_path)
    if md_path is None and Path(svg_path).with_name("status.md").is_file():
        md_path = str(Path(svg_path).with_name("status.md"))
    md = _read(md_path) if md_path is not None else None
    if graph_path is None and Path(svg_path).with_name("status-graph.svg").is_file():
        graph_path = str(Path(svg_path).with_name("status-graph.svg"))
    graph = _read(graph_path) if graph_path is not None else None
    if tests_path is None and Path(svg_path).with_name("status-tests.svg").is_file():
        tests_path = str(Path(svg_path).with_name("status-tests.svg"))
    tests = _read(tests_path) if tests_path is not None else None
    try:
        return _attempt(repo, svg, js, remote, branch, md, graph, tests)
    except _Rejected:
        return _attempt(repo, svg, js, remote, branch, md, graph, tests)  # the tip moved: rebuild on it, still a plain push


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="Publish the status image to the status branch.")
    ap.add_argument("--svg", required=True)
    ap.add_argument("--json", required=True)
    ap.add_argument("--md", help="detail page (default: status.md next to the SVG, when it exists)")
    ap.add_argument("--graph", help="open-task graph (default: status-graph.svg next to the SVG, when it exists)")
    ap.add_argument("--tests", help="coverage donuts (default: status-tests.svg next to the SVG, when it exists)")
    ap.add_argument("--repo", default=".")
    ap.add_argument("--remote", default="origin")
    ap.add_argument("--branch", default="status")
    args = ap.parse_args(argv)
    try:
        print(publish(args.repo, args.svg, args.json, args.remote, args.branch, args.md, args.graph, args.tests))
    except PublishError as e:
        print(f"error: {e}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
