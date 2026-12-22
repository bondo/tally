"""M6-02 (owner decision 7436548042, part 2 of 4 of the Play workflow): upload an AAB to the Play internal track through the Play
Developer API. Opens an edit for dk.bjarkebjarke.tally, uploads the bundle, sets the internal track to that bundle's version code
with status completed and commits the edit. A version code that is not above every one already on the track is refused (M2-137: a
re-run of an older run must not replace a newer build), and so is a track that cannot be read. On any failure it deletes the edit and
exits 1 with the HTTP status and Google's error message.

The short-lived OAuth access token (androidpublisher scope) comes from the environment variable PLAY_ACCESS_TOKEN only: never an
argument, never printed (any echo of it in a message is replaced by ***). Redirects are not followed, so the token reaches
androidpublisher.googleapis.com only. Standard library only, so the upload job installs nothing.

Usage: PLAY_ACCESS_TOKEN=<token> python3 -I scripts/play_upload.py --aab app/build/outputs/bundle/release/app-release.aab
Tests (fake API on 127.0.0.1): scripts/test_play_upload.py."""

import argparse
import http.client
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from collections.abc import Callable, Mapping
from pathlib import Path
from typing import IO, Any, NoReturn

API = "https://androidpublisher.googleapis.com/androidpublisher/v3/"
UPLOAD = "https://androidpublisher.googleapis.com/upload/androidpublisher/v3/"
PACKAGE = "dk.bjarkebjarke.tally"
TRACK = "internal"
TOKEN_ENV = "PLAY_ACCESS_TOKEN"
MAX_VERSION_CODE = 2100000000  # Play's largest version code (M6-01)
TIMEOUT = 60
UPLOAD_TIMEOUT = 600  # per socket operation; one simple (uploadType=media) upload of a bundle of tens of MB, no resumable session
EDIT_ID = re.compile(r"[A-Za-z0-9_-]{1,128}")
TOKEN = re.compile(r"[\x21-\x7e]+")  # printable ASCII without spaces: safe in a header, nothing to escape
MESSAGE_MAX = 500
DRAFT_HINT = (
    " (the app is still a draft app in Play Console: the API accepts draft releases only until the first manual release on"
    " the internal track has rolled out, M6-O7; turn the upload on after that, M6-O8)"
)


class ApiError(Exception):
    def __init__(self, message: str, status: int | None = None) -> None:
        super().__init__(message)
        self.status = status  # the HTTP status Google answered with; None when no complete answer came


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req: urllib.request.Request, fp: IO[bytes], code: int, msg: str, headers: http.client.HTTPMessage, newurl: str) -> None:
        return None  # the 3xx surfaces as an HTTPError


def opener(*handlers: urllib.request.BaseHandler) -> Callable[..., Any]:
    """An open(req, timeout) that follows no redirect."""
    return urllib.request.build_opener(NoRedirect(), *handlers).open


def one_line(text: object, token: str) -> str:
    text = " ".join(str(text).replace(token, "***").split()) if token else " ".join(str(text).split())
    return text if len(text) <= MESSAGE_MAX else text[:MESSAGE_MAX] + "..."


def google_message(body: bytes) -> str | None:
    """Google's error.message from a JSON error body, or None."""
    try:
        message = json.loads(body.decode("utf-8"))["error"]["message"]
    except (ValueError, UnicodeDecodeError, KeyError, TypeError):
        return None
    return message if isinstance(message, str) else None


class Client:
    def __init__(self, token: str, open_: Callable[..., Any], api: str = API, upload: str = UPLOAD) -> None:
        self.token, self.open, self.api, self.upload = token, open_, api, upload

    def call(self, what: str, method: str, url: str, data: bytes | None = None, content_type: str | None = None, timeout: int = TIMEOUT) -> object:
        req = urllib.request.Request(url, data=data, method=method, headers={"Accept": "application/json"})
        req.add_unredirected_header("Authorization", f"Bearer {self.token}")
        if content_type:
            req.add_header("Content-Type", content_type)
        try:
            with self.open(req, timeout=timeout) as resp:
                body = resp.read()
        except urllib.error.HTTPError as e:
            try:
                raw = e.read()
            except (OSError, http.client.HTTPException):
                raw = b""
            finally:
                e.close()
            message = google_message(raw) or e.reason or "no error message"
            hint = DRAFT_HINT if "draft app" in str(message).lower() else ""
            raise ApiError(one_line(f"HTTP {e.code} on {what}: {message}", self.token) + hint, e.code) from None
        except (urllib.error.URLError, http.client.HTTPException, TimeoutError, OSError) as e:
            raise ApiError(one_line(f"{type(e).__name__} on {what}: {getattr(e, 'reason', e)}", self.token)) from None
        if not body.strip():
            return {}
        try:
            return json.loads(body.decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            raise ApiError(f"{what}: the answer is not JSON") from None

    def edits(self, base: str) -> str:
        return f"{base}applications/{PACKAGE}/edits"


def highest_code(track: object) -> int:
    """The highest version code in an answer to a read of the track, 0 when it holds none. ApiError when the answer is not such a track."""
    releases = track.get("releases", []) if isinstance(track, dict) and track.get("track") == TRACK else None
    if not isinstance(releases, list) or not all(isinstance(r, dict) and isinstance(r.get("versionCodes", []), list) for r in releases):
        raise ApiError(f"read the {TRACK} track: the answer is not that track with its releases")
    codes = [c for r in releases for c in r.get("versionCodes", [])]
    if not all(isinstance(c, str) and re.fullmatch(r"[0-9]{1,10}", c) for c in codes):
        raise ApiError(f"read the {TRACK} track: a version code is not a whole number in text")
    return max(map(int, codes), default=0)


def upload_bundle(client: Client, aab: bytes | None) -> tuple[int | None, list[str]]:
    """Run the edit; returns (version code, problems). Deletes the edit when a step after insert fails."""
    edits = client.edits(client.api)
    try:
        edit = client.call("open edit", "POST", edits, b"{}", "application/json")
    except ApiError as e:
        return None, [str(e)]
    edit_id = edit.get("id") if isinstance(edit, dict) else None
    if not isinstance(edit_id, str) or not EDIT_ID.fullmatch(edit_id):
        return None, [f"open edit: no usable edit id in the answer: {one_line(repr(edit_id), client.token)}"]
    quoted = urllib.parse.quote(edit_id, safe="")
    committing = False
    try:
        bundle = client.call(
            "upload bundle", "POST", f"{client.edits(client.upload)}/{quoted}/bundles?uploadType=media", aab, "application/octet-stream", UPLOAD_TIMEOUT
        )
        code = bundle.get("versionCode") if isinstance(bundle, dict) else None
        if type(code) is not int or not 1 <= code <= MAX_VERSION_CODE:
            raise ApiError(f"upload bundle: no usable versionCode in the answer: {one_line(repr(code), client.token)}")
        highest = highest_code(client.call(f"read the {TRACK} track", "GET", f"{edits}/{quoted}/tracks/{TRACK}"))
        if code <= highest:
            raise ApiError(f"version code {code} is not above {highest}, which the {TRACK} track already holds: an upload never goes backwards")
        track = {"track": TRACK, "releases": [{"versionCodes": [str(code)], "status": "completed"}]}
        client.call(f"set the {TRACK} track", "PUT", f"{edits}/{quoted}/tracks/{TRACK}", json.dumps(track).encode(), "application/json")
        committing = True
        client.call("commit edit", "POST", f"{edits}/{quoted}:commit")
    except ApiError as e:
        problems = [str(e)]
        try:
            client.call("delete edit", "DELETE", f"{edits}/{quoted}")
            problems.append(f"edit {edit_id} deleted, nothing was released")
        except ApiError as d:
            unknown = committing and (e.status is None or e.status >= 500)  # a lost answer or a front-end 5xx: it may have landed
            problems.append(
                f"{d} (edit {edit_id} not deleted; "
                + (
                    f"the commit may have gone through: check Play Console for version code {code} on the {TRACK} track)"
                    if unknown
                    else "Play drops an uncommitted edit when it expires)"
                )
            )
        return None, problems
    return code, []


def read_bundle(path: Path) -> tuple[bytes, None] | tuple[None, str]:
    """(bytes, None) or (None, problem): a non-empty .aab file that starts like a zip."""
    if path.suffix != ".aab":
        return None, f"{path}: not an .aab file"
    try:
        data = path.read_bytes()
    except OSError as e:
        return None, f"{path}: cannot read it ({type(e).__name__})"
    if not data.startswith(b"PK\x03\x04"):
        return None, f"{path}: empty or not a zip archive, so not an Android App Bundle"
    return data, None


class Parser(argparse.ArgumentParser):
    def error(self, message: str) -> NoReturn:
        """argparse's own message repeats unknown arguments, which could be a token passed by mistake: say nothing of their values."""
        self.exit(2, f"play_upload: usage: play_upload.py --aab PATH (the token comes from {TOKEN_ENV} only, never an argument)\n")


def main(
    argv: list[str] | None = None, env: Mapping[str, str] = os.environ, open_: Callable[..., Any] | None = None, api: str = API, upload: str = UPLOAD
) -> int:
    parser = Parser(description=__doc__.splitlines()[0], epilog=f"The access token is read from the environment variable {TOKEN_ENV} only.")
    parser.add_argument("--aab", required=True, help="the signed Android App Bundle to upload")
    args = parser.parse_args(argv)
    token = env.get(TOKEN_ENV, "")
    if not TOKEN.fullmatch(token):
        print(f"play_upload: {TOKEN_ENV} is not set, or is not a single printable ASCII word", file=sys.stderr)
        return 1
    data, problem = read_bundle(Path(args.aab))
    if problem:
        print(f"play_upload: {one_line(problem, token)}", file=sys.stderr)
        return 1
    code, problems = upload_bundle(Client(token, open_ or opener(), api, upload), data)
    for line in problems:
        print(f"play_upload: {line}", file=sys.stderr)
    if problems:
        return 1
    print(f"play_upload: version code {code} of {PACKAGE} is on the {TRACK} track (status completed, edit committed)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
