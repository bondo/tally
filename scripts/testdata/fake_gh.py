#!/usr/bin/env python3
"""A fake `gh api` for scripts/test_pipeline_e2e.py (M1-254): serves one fixture PR world from the JSON file named by FAKE_GH_WORLD, the way GitHub's
REST API answers (query strings, `-f` fields, pages of `per_page`, `--paginate --slurp`), and applies the writes the pipeline makes (issue create and
patch, the merge PUT). Every call is appended to world["log"]; a path the world does not serve answers `gh: Not Found (HTTP 404)` and exits 1.
World keys: pr, commits, files, comments (the PR's), issue_comments {issue: [..]}, comment_by_id {id: ..}, issues {n: ..}, next_issue, labels_dropped,
compare, check_runs, rules, statuses, commit_files {sha: [..]}, tasks_toml {ref: text}."""

import base64
import fcntl
import json
import os
import sys
from typing import Any, NoReturn
from urllib.parse import parse_qs, urlsplit

WORLD = os.environ["FAKE_GH_WORLD"]


def fail(msg: str, code: int = 1) -> NoReturn:
    print(msg, file=sys.stderr)
    sys.exit(code)


def parse(argv: list[str]) -> tuple[str, dict[str, str], str | None, bool, str | None]:
    if not argv or argv[0] != "api":
        fail(f"fake gh: only `gh api` is served, got {argv[:1]}")
    method, fields, path, paginate, input_file, it = "GET", {}, None, False, None, iter(argv[1:])
    for a in it:
        if a == "-X":
            method = next(it)
        elif a in ("-f", "-F"):
            k, _, v = next(it).partition("=")
            fields[k] = v
        elif a == "--input":
            input_file = next(it)
        elif a in ("--paginate", "--slurp"):
            paginate = True
        else:
            path = a
    return method, fields, path, paginate, input_file


def page_of(items: list[Any], query: dict[str, list[str]], fields: dict[str, str], paginate: bool) -> list[Any]:
    per = int(fields.get("per_page") or query.get("per_page", ["30"])[0])
    page = int(fields.get("page") or query.get("page", ["1"])[0])
    return [items] if paginate else items[(page - 1) * per : page * per]


def serve(w: dict[str, Any], method: str, fields: dict[str, str], path: str, paginate: bool, payload: str | None) -> Any:
    url = urlsplit(path)
    query, parts = parse_qs(url.query), url.path.strip("/").split("/")
    if parts[:1] != ["repos"] or len(parts) < 4:
        return None
    rest, n = parts[3:], str(w["pr"]["number"])
    if method == "GET":
        if rest == ["pulls", n]:
            return {**w["pr"], "comments": len(w["comments"])}
        if rest == ["pulls", n, "commits"]:
            return page_of(w["commits"], query, fields, paginate)
        if rest == ["pulls", n, "files"]:
            return page_of(w["files"], query, fields, paginate)
        if rest[0] == "pulls" and len(rest) == 2:
            return {"number": int(rest[1]), "merged": True}
        if rest == ["issues", n, "comments"]:
            return page_of(w["comments"], query, fields, paginate)
        if rest[0] == "issues" and rest[-1] == "comments" and rest[1] in w["issue_comments"]:
            return page_of(w["issue_comments"][rest[1]], query, fields, paginate)
        if rest[:2] == ["issues", "comments"]:
            return w["comment_by_id"].get(rest[2])
        if rest == ["issues"]:
            wanted = query.get("labels", [""])[0]  # GitHub filters the list by label (approve_facts finds the state issues so)
            found = [i for i in w["issues"].values() if not wanted or wanted in [x["name"] for x in i["labels"]]]
            return page_of(found, query, fields, paginate)
        if rest[0] == "issues" and len(rest) == 2:
            issue = w["issues"].get(rest[1])
            count = {"comments": len(w["issue_comments"][rest[1]])} if rest[1] in w["issue_comments"] else {}
            return {**(issue or {}), **count} or None
        if rest[0] == "compare":
            a, _, b = rest[1].partition("...")
            if a == b:
                return {"files": [], "status": "ahead"}  # main since the PR's merge base: nothing changed
            return w["compare"]
        if rest[0] == "rules":
            return page_of(w["rules"], query, fields, paginate)
        if rest[0] == "commits" and rest[2:] == ["check-runs"]:
            return [{"total_count": len(w["check_runs"]), "check_runs": w["check_runs"]}] if paginate else {"check_runs": w["check_runs"]}
        if rest[0] == "commits" and rest[2:] == ["status"]:
            return [{"statuses": w["statuses"]}] if paginate else {"statuses": w["statuses"]}
        if rest[0] == "commits" and len(rest) == 2:
            return {"files": [{"filename": f} for f in w["commit_files"].get(rest[1], [])]}
        if rest[0] == "contents":
            text = w["tasks_toml"].get(query.get("ref", [""])[0], w["tasks_toml"].get("*"))
            if rest[1:] == ["docs", "tasks.toml"] and text is not None:
                return {"content": base64.b64encode(text.encode()).decode()}
    if method == "POST" and rest == ["issues"]:
        if payload is None:
            fail("fake gh: creating an issue needs --input <file>")
        with open(payload, encoding="utf-8") as fh:
            data = json.load(fh)
        num = w["next_issue"]
        w["next_issue"] = num + 1
        keep = [x for x in data["labels"] if x not in w.get("labels_dropped", [])]
        w["issues"][str(num)] = {
            "number": num,
            "title": data["title"],
            "body": data["body"],
            "state": "open",
            "author_association": "OWNER",
            "labels": [{"name": x} for x in keep],
        }
        return {"number": num}
    if method == "PATCH" and rest[0] == "issues":
        w["issues"][rest[1]].update(state=fields.get("state", "open"), state_reason=fields.get("state_reason"))
        return w["issues"][rest[1]]
    if method == "PUT" and rest == ["pulls", n, "merge"]:
        if fields.get("sha") != w["pr"]["head"]["sha"]:
            fail("gh: Head branch was modified (HTTP 409)")
        w["pr"]["merged"] = True
        w["merged_with"] = fields
        return {"merged": True, "sha": "f" * 40}
    return None


def main() -> None:
    method, fields, path, paginate, payload = parse(sys.argv[1:])
    if path is None:
        fail("fake gh: no API path given")
    with open(WORLD + ".lock", "w", encoding="utf-8") as lock:  # R1-01 of #1193: calls may overlap (approve_facts reads the commits side by side)
        fcntl.flock(lock, fcntl.LOCK_EX)  # one read-modify-write at a time, released when the lock file closes
        with open(WORLD, encoding="utf-8") as fh:
            w = json.load(fh)
        answer = serve(w, method, fields, path, paginate, payload)
        w.setdefault("log", []).append([method, path, fields])
        tmp = f"{WORLD}.{os.getpid()}.tmp"
        with open(tmp, "w", encoding="utf-8") as fh:
            json.dump(w, fh)
        os.replace(tmp, WORLD)
    if answer is None:
        fail(f"gh: Not Found (HTTP 404) [{method} {path}]")
    print(json.dumps(answer))


if __name__ == "__main__":
    main()
