#!/usr/bin/env python3
"""Fetch what scripts/status_visual.py needs from the GitHub REST API into one JSON file (via `gh api`, read-only).

Usage: python3 -I scripts/status_fetch.py --repo OWNER/NAME --out input.json   (GH_TOKEN or GITHUB_TOKEN in the environment)

Only issues and PRs by OWNER, MEMBER or COLLABORATOR authors are kept (outsiders' needs-owner questions are only counted).
Fetches open PRs (draft flag, behind main, CI state from check runs of the head commit) and issues labelled
owner-todo (open and closed), needs-owner, blocked and follow-up (open). Arguments reach `gh` as a list, never a shell.
Exit 2 on any API or usage error: a failed fetch must not render an empty status.
"""

import argparse
import json
import re
import subprocess
import sys
import time
from collections.abc import Callable
from datetime import datetime, UTC
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import gh_pages  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above

REPO = re.compile(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
ISSUE_LABELS = (("owner-todo", "all"), ("needs-owner", "open"), ("blocked", "open"), ("follow-up", "open"))
TRUSTED = ("OWNER", "MEMBER", "COLLABORATOR")
OWN_CHECK = "publish"  # the status workflow's own job: it must not decide a PR's CI state
FAILED = ("failure", "timed_out", "cancelled", "action_required", "startup_failure", "stale")


class FetchError(Exception):
    pass


def _gh(args: list[str]) -> str:
    res = subprocess.run(["gh", "api", *args], capture_output=True, text=True)
    if res.returncode != 0:
        raise FetchError(f"gh api {args[-1]}: {res.stderr.strip()[:200] or 'failed'}")
    return res.stdout


def gh_api(path: str) -> Any:
    """GET a REST path with gh. A path with per_page is a list read through the shared page loop (every page, counted, failing closed;
    check-runs come back as {"check_runs": [...]}); any other path is one object."""
    try:
        if "per_page=" not in path:
            return json.loads(_gh(["-X", "GET", path]))
        base = re.sub(r"([?&])per_page=\d+&?", r"\1", path).rstrip("?&")
        key = "check_runs" if "/check-runs" in base else None
        items = gh_pages.fetch(_gh, base, key=key)
        return {"check_runs": items} if key else items
    except (json.JSONDecodeError, gh_pages.PageError) as e:
        raise FetchError(f"gh api {path}: {e}") from None


def ci_state(runs: list[dict[str, Any]]) -> str:
    runs = [r for r in merge_ready.latest_runs(runs) if r.get("name") != OWN_CHECK]
    if not runs:
        return "none"
    if any(r.get("conclusion") in FAILED for r in runs):
        return "failing"
    if any(r.get("status") != "completed" for r in runs):
        return "pending"
    return "passing"


def trusted(pr: dict[str, Any], repo: str) -> bool:
    """Same-repository PRs, or PRs whose author has Write-or-better: an outsider's fork PR never reaches the README."""
    head = (pr.get("head") or {}).get("repo") or {}
    return str(head.get("full_name", "")).lower() == repo.lower() or pr.get("author_association") in TRUSTED


def fetch(api: Callable[[str], Any], repo: str, sleep: Callable[[float], None] = time.sleep) -> dict[str, Any]:
    if not isinstance(repo, str) or not REPO.fullmatch(repo) or ".." in repo:
        raise FetchError("--repo must look like OWNER/NAME")
    prs = []
    for p in (p for p in api(f"repos/{repo}/pulls?state=open&per_page=100") if trusted(p, repo)):
        n, sha = int(p["number"]), p["head"]["sha"]
        detail = api(f"repos/{repo}/pulls/{n}")
        if detail.get("mergeable_state") == "unknown":  # GitHub computes it lazily: ask once more
            sleep(2)
            detail = api(f"repos/{repo}/pulls/{n}")
        runs = api(f"repos/{repo}/commits/{sha}/check-runs?per_page=100").get("check_runs", [])
        prs.append(
            {
                "number": n,
                "title": p.get("title", ""),
                "draft": p.get("draft") is True,
                "behind": detail.get("mergeable_state") == "behind",
                "merge_unknown": detail.get("mergeable_state") == "unknown",
                # 7956734919: a ready PR whose slow jobs have not run (the draft's skips, or not reported yet) has not passed
                "ci": "pending" if (state := ci_state(runs)) == "passing" and not p.get("draft") and merge_ready.slow_unrun(runs) else state,
                "labels": [x["name"] if isinstance(x, dict) else x for x in p.get("labels", [])],
            }
        )
    issues, outside = {}, set()
    for label, state in ISSUE_LABELS:
        for i in api(f"repos/{repo}/issues?state={state}&labels={label}&per_page=100"):
            if "pull_request" in i:
                continue
            if i.get("author_association") not in TRUSTED:
                # The question issue form labels every outsider's issue needs-owner: count those, never show or use them.
                if label == "needs-owner" and i.get("state", "open") == "open":
                    outside.add(int(i["number"]))
            else:
                issues[int(i["number"])] = {
                    "number": int(i["number"]),
                    "title": i.get("title", ""),
                    "state": i.get("state", "open"),
                    "state_reason": i.get("state_reason"),
                    "created_at": i.get("created_at"),
                    "labels": [x["name"] if isinstance(x, dict) else x for x in i.get("labels", [])],
                }
    return {
        "fetched_at": datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "prs": prs,
        "outside_questions": len(outside),
        "issues": [issues[k] for k in sorted(issues)],
    }


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="Fetch status inputs from the GitHub REST API.")
    ap.add_argument("--repo", required=True)
    ap.add_argument("--out", required=True)
    args = ap.parse_args(argv)
    try:
        data = fetch(gh_api, args.repo)
        with open(args.out, "w", encoding="utf-8") as fh:
            json.dump(data, fh, indent=1)
    except (FetchError, OSError, KeyError, TypeError, ValueError) as e:
        print(f"error: {e}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
