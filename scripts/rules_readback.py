"""M1-133 (split from M1-127, whose deploy job runs it): after `firebase deploy --only firestore:rules`, read the released
Firestore ruleset back from the Firebase Rules API and compare it with the merged file, byte for byte (owner decision 7242591575
on #399). The release `cloud.firestore` (the default database) must name a ruleset of the project whose only source file is
`firestore.rules` with exactly the merged content.

Usage: RULES_ACCESS_TOKEN=<OAuth access token> python3 -I scripts/rules_readback.py --project ID --rules firebase/firestore.rules
Exit 0 and one line naming the released ruleset when it matches; exit 1 and one line per problem otherwise. Prints neither the token
nor the rules. Standard library only (no pip install in the deploy job). Tests: scripts/test_rules_readback.py."""

import argparse
import json
import os
import re
import sys
import urllib.error
import urllib.request
from collections.abc import Callable, Mapping
from pathlib import Path
from typing import Any

API = "https://firebaserules.googleapis.com/v1/"
RELEASE = "cloud.firestore"
FILE = "firestore.rules"
PROJECT = re.compile(r"[a-z][a-z0-9-]{4,28}[a-z0-9]")  # Google Cloud project id: 6 to 30 characters
TIMEOUT = 30


class ApiError(Exception):
    pass


def get_json(path: str, token: str, opener: Callable[..., Any] = urllib.request.urlopen) -> Any:
    req = urllib.request.Request(API + path, headers={"Authorization": f"Bearer {token}", "Accept": "application/json"})
    try:
        with opener(req, timeout=TIMEOUT) as resp:
            return json.load(resp)
    except urllib.error.HTTPError as e:
        e.close()
        raise ApiError(f"HTTP {e.code} on {path}") from None
    except (urllib.error.URLError, TimeoutError, OSError, ValueError) as e:
        raise ApiError(f"{type(e).__name__} on {path}") from None


def compare(project: str, local: str, get: Callable[[str], Any]) -> tuple[list[str], str | None]:
    """(problems, released ruleset name); no problems when the release serves exactly `local`."""
    try:
        release = get(f"projects/{project}/releases/{RELEASE}")
    except ApiError as e:
        return [str(e)], None
    name = release.get("rulesetName") if isinstance(release, dict) else None
    if not isinstance(name, str) or not re.fullmatch(rf"projects/{re.escape(project)}/rulesets/[A-Za-z0-9-]+", name):
        return [f"release {RELEASE} names no ruleset of project {project}: {name!r}"], None
    try:
        ruleset = get(name)
    except ApiError as e:
        return [str(e)], name
    source = ruleset.get("source") if isinstance(ruleset, dict) else None
    files = source.get("files") if isinstance(source, dict) else None
    if not isinstance(files, list) or len(files) != 1 or not isinstance(files[0], dict) or files[0].get("name") != FILE:
        found = [f.get("name") for f in files if isinstance(f, dict)] if isinstance(files, list) else files
        return [f"{name}: expected one source file {FILE}, found {found!r}"], name
    if files[0].get("content") != local:
        return [f"{name}: the released {FILE} differs from the merged file"], name
    return [], name


def main(argv: list[str] | None = None, env: Mapping[str, str] = os.environ, opener: Callable[..., Any] = urllib.request.urlopen) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--project", required=True)
    parser.add_argument("--rules", required=True)
    args = parser.parse_args(argv)
    if not PROJECT.fullmatch(args.project):
        print(f"rules_readback: not a Google Cloud project id: {args.project!r}", file=sys.stderr)
        return 1
    token = env.get("RULES_ACCESS_TOKEN")
    if not token:
        print("rules_readback: RULES_ACCESS_TOKEN is not set", file=sys.stderr)
        return 1
    try:  # no newline translation: firebase-tools uploads the file's UTF-8 text as read
        local = Path(args.rules).read_bytes().decode("utf-8")
    except (OSError, UnicodeDecodeError) as e:
        print(f"rules_readback: cannot read {args.rules}: {type(e).__name__}", file=sys.stderr)
        return 1
    problems, name = compare(args.project, local, lambda path: get_json(path, token, opener))
    for p in problems:
        print(f"rules_readback: {p}", file=sys.stderr)
    if problems:
        return 1
    print(f"rules_readback: release {RELEASE} of {args.project} serves {name}, identical to {args.rules}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
