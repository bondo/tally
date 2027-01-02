"""M2-78 (owner decision 7577984652 items 1 and 2, docs/TESTING.md section 10, step 5 of the rollout recipe): the rules deploy refuses
while the live `config/app.minVersionCode` is below the supported floor. A rules change that drops an old write shape would otherwise
lock out every install that still sends it; the owner raises `minVersionCode` in the console first (step 3).

Reads config/app of the real project over the Firestore REST API and the floor file (firebase/test/compat/floor.json: `shapeSet` and
`versionCode`, null until MO-O21 records it). The read carries the deploy's own OAuth token (M2-78.1): the document is world-readable,
but once App Check is enforced on Firestore a read without a service account's token is refused.

Usage: RULES_ACCESS_TOKEN=<OAuth access token> python3 -I scripts/min_version_check.py --project ID --floor firebase/test/compat/floor.json
Exit 0 and one line when the live code is at or above the floor's version code, or when the floor has none yet (nothing is read then).
Exit 1 and one line on stderr when it is below, the token is not set (also when the floor has no version code), the document or the field
is missing, the field is not an integer, the floor file cannot be trusted or the read fails. Never prints the token or a response body.
Standard library only (no pip install in the deploy job).
Tests: scripts/test_min_version_check.py."""

import argparse
import http.client
import json
import os
import re
import sys
import urllib.error
import urllib.request
from collections.abc import Callable, Mapping
from pathlib import Path
from typing import Any

API = "https://firestore.googleapis.com/v1/"
FIELD = "minVersionCode"
PROJECT = re.compile(r"[a-z][a-z0-9-]{4,28}[a-z0-9]")  # Google Cloud project id: 6 to 30 characters
INTEGER = re.compile(r"-?[0-9]+")  # the REST API sends an int64 as a decimal string
TIMEOUT = 30


class Refused(Exception):
    """A reason the deploy must not go ahead; its text is printed, so it never holds the token or anything read from the response."""


def floor_code(path: str) -> int | None:
    """The floor file's version code (None until MO-O21 records it); anything but null or a positive whole number refuses."""
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        raise Refused(f"cannot read the floor file {path}: {type(e).__name__}") from None
    ok = isinstance(data, dict) and isinstance(data.get("shapeSet"), str) and data["shapeSet"] != "" and "versionCode" in data
    code = data["versionCode"] if ok else None
    if not ok or (code is not None and (type(code) is not int or code < 1)):
        raise Refused(f'{path}: want {{"shapeSet": "compat-N", "versionCode": null or a positive integer}}')
    return code


def live_code(project: str, token: str, opener: Callable[..., Any]) -> int:
    """config/app.minVersionCode of the project, read with the token; refuses on any answer that is not exactly an integer."""
    where = "config/app"
    req = urllib.request.Request(f"{API}projects/{project}/databases/(default)/documents/{where}", headers={"Accept": "application/json"})
    req.add_unredirected_header("Authorization", f"Bearer {token}")  # urllib would carry a plain header along to a redirect's host
    try:
        with opener(req, timeout=TIMEOUT) as resp:
            document = json.load(resp)
    except urllib.error.HTTPError as e:
        e.close()
        raise Refused(f"HTTP {e.code} reading {where}" + (" (no such document)" if e.code == 404 else "")) from None
    except (urllib.error.URLError, OSError, ValueError, http.client.HTTPException) as e:  # a timeout is an OSError, malformed JSON a ValueError
        raise Refused(f"{type(e).__name__} reading {where}") from None
    fields = document.get("fields") if isinstance(document, dict) else None
    if not isinstance(fields, dict) or FIELD not in fields:
        raise Refused(f"{where} has no {FIELD} field")
    value = fields[FIELD]
    text = value.get("integerValue") if isinstance(value, dict) and set(value) == {"integerValue"} else None
    if not isinstance(text, str) or not INTEGER.fullmatch(text):
        raise Refused(f"{where} {FIELD} is not an integer")
    return int(text)


def main(argv: list[str] | None = None, env: Mapping[str, str] = os.environ, opener: Callable[..., Any] = urllib.request.urlopen) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--project", required=True)
    parser.add_argument("--floor", required=True)
    args = parser.parse_args(argv)
    try:
        if not PROJECT.fullmatch(args.project):
            raise Refused(f"not a Google Cloud project id: {args.project!r}")
        token = env.get("RULES_ACCESS_TOKEN")
        if not token:
            raise Refused("RULES_ACCESS_TOKEN is not set")
        floor = floor_code(args.floor)
        if floor is None:
            print(f"min_version_check: the floor has no version code yet (MO-O21), so {FIELD} of {args.project} is not compared")
            return 0
        live = live_code(args.project, token, opener)
        if live < floor:
            raise Refused(f"{FIELD} of {args.project} is {live}, below the floor's version code {floor}: the owner raises it first (TESTING.md section 10)")
    except Refused as e:
        print(f"min_version_check: {e}", file=sys.stderr)
        return 1
    print(f"min_version_check: {FIELD} of {args.project} is {live}, at or above the floor's version code {floor}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
