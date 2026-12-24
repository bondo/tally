"""The kinds of commit that need no failing test first (ORCHESTRATION §2.0, M2-219), proven from a diff; approve_facts.py calls it.
It fails closed: what it cannot prove raises Unproven, and an approver may then apply the rule by hand.
Here: kind 1, only version, lock, checksum and licence-list values differ. Kind 2 is in approve_facts.py; 3 and 4: M2-219.1.
"""

from __future__ import annotations

import json
import re
import tomllib
from collections.abc import Callable, Mapping, Sequence
from typing import Any

File = Mapping[str, Any]  # one entry of the commits or PR files API
Read = Callable[[str, bool], str]  # (path, after) -> the file's text before or after the change

FILE_LIMIT = 300  # one page of a commit's files; a list this long may be cut off
CATALOG, METADATA = "gradle/libs.versions.toml", "gradle/verification-metadata.xml"
LICENCES = "config/licensee/google-sdk-terms.txt"
CHECKSUM_RE = re.compile(
    r'\s*(?:<component [^<>]*[^/<>]>|<artifact name="[^"<>]*">|<sha(?:256|512) value="[0-9a-f]+" origin="[^"<>]*"/>|</(?:artifact|component)>)?\s*'
)
LICENCE_RE = re.compile(r"\s*(?:[\w.-]+:[\w.-]+:[\w.+-]+\s*)?(?:#.*)?")
VERSION_RE = re.compile(r"\d[\w.+-]*")
NPM_VERSION_RE = re.compile(r"[\^~]?\d[\w.+-]*")
NPM_SECTIONS = ("dependencies", "devDependencies", "peerDependencies", "optionalDependencies", "overrides")
class Unproven(Exception):
    """The script cannot prove that the commit is one of the kinds."""


def base_name(path: str) -> str:
    return path.rsplit("/", 1)[-1]


def is_dependency_path(path: str) -> bool:
    name = base_name(path)
    return path in (CATALOG, METADATA, LICENCES) or name in ("package.json", "package-lock.json")


def changed_lines(f: File) -> tuple[list[str], list[str]]:
    """(removed, added) of a file's patch. A patch the API left out, or a line with a character that ends a line elsewhere, is not proven."""
    patch = f.get("patch")
    if not patch:
        raise Unproven(f"the API gives no patch for {f['filename']}")
    lines = patch.split("\n")
    out = [x[1:] for x in lines if x.startswith("-")], [x[1:] for x in lines if x.startswith("+")]
    if not all(x.replace("\t", " ").isprintable() for side in out for x in side):
        raise Unproven(f"{f['filename']} has an unprintable character in a changed line")
    return out


def without_versions(path: str, text: str) -> Any:
    """The version catalog or package.json with every version replaced, so that two that differ only in versions compare equal."""

    def blank(value: Any, pattern: re.Pattern[str]) -> Any:
        return "VERSION" if isinstance(value, str) and pattern.fullmatch(value) else value

    if path == CATALOG:
        data: dict[str, Any] = tomllib.loads(text)
        data["versions"] = {k: blank(v, VERSION_RE) for k, v in data.get("versions", {}).items()}
        for section in ("libraries", "plugins"):
            data[section] = {
                k: {x: blank(y, VERSION_RE) if x == "version" else y for x, y in v.items()} if isinstance(v, dict) else v
                for k, v in data.get(section, {}).items()
            }
        return data
    data = json.loads(text)
    for section in NPM_SECTIONS:
        if isinstance(data.get(section), dict):
            data[section] = {k: blank(v, NPM_VERSION_RE) for k, v in data[section].items()}
    return data


def dependency_update(f: File, read: Read) -> None:
    path, name = f["filename"], base_name(f["filename"])
    if name == "package-lock.json":
        return  # a lock file: every change is a lock change
    if path == CATALOG or name == "package.json":
        try:
            same = without_versions(path, read(path, False)) == without_versions(path, read(path, True))
        except (ValueError, AttributeError) as e:
            raise Unproven(f"{path} cannot be parsed ({type(e).__name__})") from e
        if not same:
            raise Unproven(f"{path} changes more than versions")
        return
    removed, added = changed_lines(f)
    pattern = CHECKSUM_RE if path == METADATA else LICENCE_RE
    if bad := [x for x in removed + added if not pattern.fullmatch(x)]:
        raise Unproven(f"{path} changes more than {'checksums' if path == METADATA else 'the licence list'}: {bad[0].strip()[:60]}")


def prove(files: Sequence[File], kind_of: Callable[[str], str], read: Read) -> str:
    """The kind a commit with these files is, as text; Unproven when it cannot be told. `files` hold the docs too."""
    if len(files) >= FILE_LIMIT:
        raise Unproven(f"{len(files)} files: the list may be cut off")
    for f in files:
        if f.get("status") == "renamed" and kind_of(f.get("previous_filename") or "") != "doc":
            raise Unproven(f"{f['filename']} is renamed")
    for f in files:
        if kind_of(f["filename"]) == "doc":
            continue
        if f.get("status") != "modified":
            raise Unproven(f"{f['filename']} is {f.get('status') or 'of no known status'}, not modified")
        if not is_dependency_path(f["filename"]):
            raise Unproven(f"{f['filename']} is no version, lock, checksum or licence-list file")
        dependency_update(f, read)
    return "kind 1 (dependency update)"
