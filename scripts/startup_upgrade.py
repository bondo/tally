#!/usr/bin/env python3
"""Install over the previous version (M2-61, #772 F14; docs/milestones/M2.md section 7): the signed-in user stays signed in.

On M2-44's emulator suite: installs the base APK (the merge base, or the parent commit of a push to main), seeds and signs in through
startup_measure.py's route, reaches the home, then `adb install -r` the head over it and starts it. Passes when, within 30 s, the home's
tag is on screen with no sign-in, the household name is shown and logcat has no FATAL EXCEPTION for the package.
Exit 0 pass, 1 the upgrade failed, 2 a setup error (base not signed in, head install refused, version code not above the base's): never a
pass. Base and head the same commit runs and is reported as such. Standard library only.
"""

import argparse
import contextlib
import json
import re
import sys
import time
from collections.abc import Callable
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import startup_measure as sm  # noqa: E402  # justified: must follow the sys.path insert above

UPGRADE_WAIT_S = 30
LOCAL_STATE_WAIT_S = 3  # the home's first values reach the household-name copy and the last-opened store before the app is stopped
HOUSEHOLD_ICON = ("Household", "Husstand")  # the home's icon (home_household, values and values-da); it opens the household screen
RESULT_BEGIN = "===== upgrade result begin ====="  # fixed, to grep the result out of the job log (M2-126)
RESULT_END = "===== upgrade result end ====="
SIGN_IN_TAGS = (sm.EMAIL_BUTTON_TAG, sm.EMAIL_FIELD_TAG)
HOUSEHOLD_NAME = "Benchmark home"  # what startup_measure's seed gives the household


class SetupError(sm.MeasureError):
    """Nothing was tested: the base was not signed in, or the head's install was refused."""


class UpgradeFailed(sm.MeasureError):
    """The head did not keep the user in: the upgrade is broken, not the setup."""


def find_attr(xml: str, attr: str, values: tuple[str, ...]) -> tuple[int, int] | None:
    """The centre of the first node whose `attr` is one of `values`, or None."""
    for match in re.finditer(r"<node\b[^>]*>", xml):
        attrs = dict(re.findall(r'([\w-]+)="([^"]*)"', match.group(0)))
        bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", attrs.get("bounds", ""))
        if attrs.get(attr) in values and bounds:
            x1, y1, x2, y2 = (int(g) for g in bounds.groups())
            return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def version_code(adb: sm.Adb, package: str) -> int:
    _, out = adb.shell("dumpsys", "package", package)  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
    match = re.search(r"versionCode=(\d+)", out)
    if not match:
        raise SetupError(f"no version code for {package} in dumpsys package")
    return int(match.group(1))


def crashed(adb: sm.Adb, package: str) -> bool:
    """A FATAL EXCEPTION of this package in logcat (the line after it names the process)."""
    # the crash buffer alone, so no other line lands between the two
    _, log = adb.shell("logcat", "-d", "-b", "crash")  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
    return re.search(rf"FATAL EXCEPTION[^\n]*\n[^\n]*Process: {re.escape(package)}[,:\s]", log) is not None


def _await_home(adb: sm.Adb, package: str, sleep: Callable[[float], object], clock: Callable[[], float]) -> str:
    """The head's first screen: the home (its tag) within 30 s; the sign-in screen or a crash fails at once."""
    deadline = clock() + UPGRADE_WAIT_S
    while True:
        if crashed(adb, package):
            raise UpgradeFailed("FATAL EXCEPTION for the package after the upgrade")
        xml: str | None = sm.dump_screen(adb)  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
        if xml is not None:
            if any(sm.find_in(xml, tag) for tag in SIGN_IN_TAGS):  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
                raise UpgradeFailed("the head landed on the sign-in screen: the session did not survive the install")
            if sm.find_in(xml, sm.HOME_TAG):  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
                return xml
        if clock() >= deadline:
            raise UpgradeFailed(f"no home tag on screen within {UPGRADE_WAIT_S} s after the upgrade")
        sleep(1)


def _household_name_shown(adb: sm.Adb, home_xml: str, name: str, sleep: Callable[[float], object], clock: Callable[[], float]) -> None:
    icon = find_attr(home_xml, "content-desc", HOUSEHOLD_ICON)
    if icon is None:
        raise UpgradeFailed("the home has no household icon, so the household name cannot be checked")
    adb.shell("input", "tap", str(icon[0]), str(icon[1]))  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
    deadline = clock() + UPGRADE_WAIT_S
    while True:
        xml = sm.dump_screen(adb)  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
        if xml is not None and find_attr(xml, "text", (name,)):
            return
        if clock() >= deadline:
            raise UpgradeFailed(f"the household name {name!r} is not shown within {UPGRADE_WAIT_S} s after the upgrade")
        sleep(1)


def run_upgrade(
    adb: sm.Adb,
    emulators: sm.Emulators,
    base_apk: str,
    head_apk: str,
    package: str,
    base_rev: str,
    head_rev: str,
    sleep: Callable[[float], object],
    clock: Callable[[], float],
) -> dict[str, Any]:
    same = base_rev == head_rev
    adb.run("uninstall", package)  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
    sm._install(adb, base_apk)  # type: ignore[no-untyped-call]  # noqa: SLF001  # justified: startup_measure is not typed yet; its own install, one place for the failure text
    base_code = version_code(adb, package)
    seed = emulators.seed_owner()  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
    try:
        sm.sign_in(adb, seed, package, sleep, clock)  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
        sm.wait_for(adb, sm.HOME_TAG, sleep, clock)  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
    except sm.MeasureError as error:
        raise SetupError(f"the base was not signed in on the home: {error}") from error
    sleep(LOCAL_STATE_WAIT_S)
    adb.shell("am", "force-stop", package)  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
    rc, out = adb.run("install", "-r", "-g", head_apk)  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
    if rc != 0:
        raise SetupError("the install of the head over the base was refused: " + out.strip()[:200])
    head_code = version_code(adb, package)
    if head_code < base_code or (head_code == base_code and not same):
        raise SetupError(f"the head's version code {head_code} is not above the base's {base_code}")
    adb.shell("logcat", "-c")  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
    adb.shell("am", "start", "-n", f"{package}/{sm.ACTIVITY}")  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
    home = _await_home(adb, package, sleep, clock)
    _household_name_shown(adb, home, HOUSEHOLD_NAME, sleep, clock)
    if crashed(adb, package):
        raise UpgradeFailed("FATAL EXCEPTION for the package after the upgrade")
    return {"status": "pass", "same_commit": same, "base_rev": base_rev, "head_rev": head_rev, "base_version_code": base_code, "head_version_code": head_code}


def markdown(result: dict[str, Any]) -> str:
    lines = [f"Upgrade over the previous version: {result['status']} (base {result['base_rev']}, head {result['head_rev']})"]
    lines += ["Base and head are the same commit: a reinstall of the same code, nothing was upgraded."] * bool(result.get("same_commit"))
    lines += [result.get("error", "")] * bool(result.get("error"))
    return "\n\n".join(lines) + "\n"


def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--apk", required=True, help="the head benchmark APK, installed over the base")
    parser.add_argument("--base-apk", required=True, help="the previous version's APK, with a lower version code")
    parser.add_argument("--base-rev", required=True, help="equal to --head-rev: reported as the same commit")
    parser.add_argument("--head-rev", required=True)
    parser.add_argument("--proxy-auth-port", type=int, default=None, help="pass-through proxies, as startup_measure.py (both or neither)")
    parser.add_argument("--proxy-firestore-port", type=int, default=None)
    parser.add_argument("--package", default=sm.PACKAGE)
    parser.add_argument("--project", default="demo-tally")
    parser.add_argument("--auth-url", default="http://127.0.0.1:9099")
    parser.add_argument("--firestore-url", default="http://127.0.0.1:8080")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", default=None)
    parser.add_argument("--out", default=None)
    parser.add_argument("--table", default=None)
    args = parser.parse_args(argv)
    ports = (args.proxy_auth_port, args.proxy_firestore_port)
    if (ports[0] is None) != (ports[1] is None):
        parser.error("--proxy-auth-port and --proxy-firestore-port go together")
    args.proxies = []
    if ports[0] is not None:
        upstreams = [sm._suite_port(parser, "--auth-url", args.auth_url), sm._suite_port(parser, "--firestore-url", args.firestore_url)]  # type: ignore[no-untyped-call]  # noqa: SLF001  # justified: startup_measure is not typed yet; same port rules as the measurement
        if not all(0 < port < 65536 for port in ports) or ports[0] == ports[1] or {p for _, p in upstreams} & set(ports):
            parser.error("the proxy ports must be valid, differ from each other and differ from the suite's own ports")
        args.proxies = [(port, host, upstream) for port, (host, upstream) in zip(ports, upstreams, strict=True)]
    return args


def main(argv: list[str] | None = None, adb: sm.Adb | None = None, clock: Any = None) -> int:
    args = parse_args(sys.argv[1:] if argv is None else argv)
    adb = adb or sm.Adb(sm.subprocess_runner(args.adb, args.serial))  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
    sleep, now = (clock.sleep, clock.time) if clock else (time.sleep, time.monotonic)
    emulators = sm.Emulators(args.auth_url, args.firestore_url, args.project)  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
    result = {"status": "error", "same_commit": args.base_rev == args.head_rev, "base_rev": args.base_rev, "head_rev": args.head_rev}
    code = 0
    try:
        with sm.passthrough_proxies(sm.Delay(0, proxies=args.proxies)) if args.proxies else contextlib.nullcontext():  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
            result = run_upgrade(adb, emulators, args.base_apk, args.apk, args.package, args.base_rev, args.head_rev, sleep, now)
    except UpgradeFailed as error:
        result.update(status="fail", error=str(error))
        code = 1
    except sm.MeasureError as error:  # a setup error: no figure and no pass
        result.update(status="error", error=str(error))
        code = 2
    if code:
        print("startup_upgrade: " + result["error"], file=sys.stderr)
    if args.table:
        Path(args.table).write_text(markdown(result))
    text = json.dumps(result, indent=2) + "\n"
    if args.out:
        Path(args.out).write_text(text)
        if not code:  # a failure is on stderr already; without --out, stdout is the JSON
            print(f"{RESULT_BEGIN}\n{markdown(result)}{RESULT_END}", flush=True)
    else:
        sys.stdout.write(text)
    return code


if __name__ == "__main__":
    sys.exit(main())
