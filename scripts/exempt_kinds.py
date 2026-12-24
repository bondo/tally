"""The kinds of commit that need no failing test first (ORCHESTRATION §2.0, M2-219), proven from a diff; approve_facts.py calls it.
It fails closed: what it cannot prove raises Unproven, and an approver may then apply the rule by hand.
Here: kind 1, only version, lock, checksum and licence-list values differ. Kinds 3 and 4 come with M2-219.1, kind 2 with M2-219.2.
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
NPM_MANIFEST, NPM_LOCK = "firebase/package.json", "firebase/package-lock.json"
WIRING = ("scripts/verify.sh", ".github/workflows/")  # they run the checks, so no document beside an exempt commit
CHECKSUM_RE = re.compile(
    r'\s*(?:<component [^<>]*[^/<>]>|<artifact name="[^"<>]*">|<sha(?:256|512) value="[0-9a-f]+" origin="[^"<>]*"/>|</(?:artifact|component)>)?\s*'
)
LICENCE_RE = re.compile(r"\s*(?:[\w.-]+:[\w.-]+:[\w.+-]+\s*)?(?:#.*)?")
VERSION_RE = re.compile(r"(?!.*\.[xX]\b)\d[\w.-]*(?:\+[\w.-]+)?")  # one version: no `1.+`, no `1.x`
NPM_VERSION_RE = re.compile(r"[\^~]?" + VERSION_RE.pattern)
NPM_SECTIONS = ("dependencies", "devDependencies", "peerDependencies", "optionalDependencies", "overrides")

class Unproven(Exception):
    """The script cannot prove that the commit is one of the kinds."""


def changed_lines(f: File) -> tuple[list[str], list[str]]:
    """(removed, added) of a file's patch. A patch the API left out, or a line with a character that ends a line elsewhere, is not proven."""
    patch = f.get("patch")
    if not patch:
        raise Unproven(f"the API gives no patch for {f['filename']}")
    lines = patch.split("\n")
    out = [x[1:] for x in lines if x.startswith("-")], [x[1:] for x in lines if x.startswith("+")]
    if [len(x) for x in out] != [f.get("deletions"), f.get("additions")]:
        raise Unproven(f"the patch of {f['filename']} is not the whole change")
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


def from_registry(before: str, after: str) -> None:
    """Every package an npm lock gains or changes comes from the registry, under the name it is installed as, with its checksum (the same while the version is)."""
    old = json.loads(before)["packages"]
    for key, entry in json.loads(after)["packages"].items():
        name = old.get(key, {}).get("name") or key.rsplit("node_modules/", 1)[-1]  # an alias keeps the name it had
        swapped = key in old and old[key].get("version") == entry.get("version") and old[key].get("integrity") != entry.get("integrity")
        version = "" if swapped else str(entry.get("version"))  # checked, or it could be a path to another package's tarball
        url = re.escape(f"https://registry.npmjs.org/{name}/-/{name.rsplit('/', 1)[-1]}-{version}.tgz") if VERSION_RE.fullmatch(version) else "(?!)"
        if key and entry != old.get(key) and not (re.fullmatch(url, str(entry.get("resolved"))) and str(entry.get("integrity")).startswith("sha512-")):
            raise Unproven(f"{NPM_LOCK}: {key} is not the registry's own package")


def prove_file(f: File, read: Read) -> None:
    """The change of one file is a change of versions, locks, checksums or licence lines only."""
    path = f["filename"]
    if f.get("status") != "modified":
        raise Unproven(f"{path} is {f.get('status') or 'of no known status'}, not modified")
    if path not in (CATALOG, METADATA, LICENCES, NPM_MANIFEST, NPM_LOCK):
        raise Unproven(f"{path} is no version, lock, checksum or licence-list file")
    if path in (CATALOG, NPM_MANIFEST, NPM_LOCK):
        try:
            if path == NPM_LOCK:
                return from_registry(read(path, False), read(path, True))
            before, after = (json.dumps(without_versions(path, read(path, side)), sort_keys=True, default=str) for side in (False, True))
        except (ValueError, KeyError, TypeError, AttributeError) as e:
            raise Unproven(f"{path} cannot be parsed ({type(e).__name__})") from e
        if before != after:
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
        if f["filename"].startswith(WIRING):
            raise Unproven(f"{f['filename']} runs the checks")
        if f.get("status") == "renamed":
            raise Unproven(f"{f['filename']} is renamed")
        if kind_of(f["filename"]) != "doc":
            prove_file(f, read)
    dropped = any(f["filename"] == METADATA and any("<sha" in x for x in changed_lines(f)[0]) for f in files)
    if dropped and tomllib.loads(read(CATALOG, False)) == tomllib.loads(read(CATALOG, True)):
        raise Unproven(f"{METADATA} replaces or drops a checksum and no version changes")
    return "kind 1 (dependency update)"
