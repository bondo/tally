#!/usr/bin/env python3
"""Install over the previous version (M2-61, #772 F14; docs/milestones/M2.md section 7): the signed-in user stays signed in.

On the emulator suite and one emulator (M2-44's startup.yml job, the benchmark APKs built on the proxy ports): installs the base APK (the
merge base of a pull request, the parent commit of a push to main), seeds the household owner and signs in through M2-43's route
(startup_measure.py), reaches the home and leaves the app's local state, then `adb install -r` the head over it and starts it. Passes when,
within 30 s, the home's tag is on screen with no sign-in, the household name is shown (the household screen behind the home's icon) and
logcat has no FATAL EXCEPTION for the package.

Exit 0 pass, 1 the upgrade failed (the head lands on sign-in, crashes, shows no home or no name), 2 a setup error: the base was not signed in,
or the install of the head was refused (a version code not above the base's), which is never a pass. The base and the head being the same
commit runs and is reported as such. Python standard library only.

Usage: scripts/startup_upgrade.py --apk head.apk --base-apk base.apk --base-rev SHA --head-rev SHA [--proxy-auth-port 19099
       --proxy-firestore-port 18080] [--out upgrade.json] [--table upgrade.md]
"""

import argparse
import contextlib
import json
import re
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import startup_measure as sm  # noqa: E402  # justified: must follow the sys.path insert above

UPGRADE_WAIT_S = 30
LOCAL_STATE_WAIT_S = 3  # the home's first values reach the household-name copy and the last-opened store before the app is stopped
HOUSEHOLD_ICON = ("Household", "Husstand")  # the home's icon (home_household, values and values-da); it opens the household screen
SIGN_IN_TAGS = (sm.EMAIL_BUTTON_TAG, sm.EMAIL_FIELD_TAG)
HOUSEHOLD_NAME = "Benchmark home"  # what startup_measure's seed gives the household


class SetupError(sm.MeasureError):
    """Nothing was tested: the base was not signed in, or the head's install was refused."""


class UpgradeFailed(sm.MeasureError):
    """The head did not keep the user in: the upgrade is broken, not the setup."""


def _attrs(xml):
    for match in re.finditer(r"<node\b[^>]*>", xml):
        yield dict(re.findall(r'([\w-]+)="([^"]*)"', match.group(0)))


def find_attr(xml, attr, values):
    """The centre of the first node whose `attr` is one of `values`, or None."""
    for attrs in _attrs(xml):
        bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", attrs.get("bounds", ""))
        if attrs.get(attr) in values and bounds:
            x1, y1, x2, y2 = (int(g) for g in bounds.groups())
            return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def version_code(adb, package):
    _, out = adb.shell("dumpsys", "package", package)
    match = re.search(r"versionCode=(\d+)", out)
    if not match:
        raise SetupError(f"no version code for {package} in dumpsys package")
    return int(match.group(1))


def crashed(adb, package):
    """A FATAL EXCEPTION of this package in logcat (the line after it names the process)."""
    _, log = adb.shell("logcat", "-d")
    return re.search(rf"FATAL EXCEPTION[^\n]*\n[^\n]*Process: {re.escape(package)}\b", log) is not None


def _await_home(adb, package, sleep, clock):
    """The head's first screen: the home (its tag) within 30 s; the sign-in screen or a crash fails at once."""
    deadline = clock() + UPGRADE_WAIT_S
    while True:
        if crashed(adb, package):
            raise UpgradeFailed("FATAL EXCEPTION for the package after the upgrade")
        xml = sm.dump_screen(adb)
        if xml is not None:
            if any(sm.find_in(xml, tag) for tag in SIGN_IN_TAGS):
                raise UpgradeFailed("the head landed on the sign-in screen: the session did not survive the install")
            if sm.find_in(xml, sm.HOME_TAG):
                return xml
        if clock() >= deadline:
            raise UpgradeFailed(f"no home tag on screen within {UPGRADE_WAIT_S} s after the upgrade")
        sleep(1)


def _household_name_shown(adb, home_xml, name, sleep, clock):
    icon = find_attr(home_xml, "content-desc", HOUSEHOLD_ICON)
    if icon is None:
        raise UpgradeFailed("the home has no household icon, so the household name cannot be checked")
    adb.shell("input", "tap", str(icon[0]), str(icon[1]))
    deadline = clock() + UPGRADE_WAIT_S
    while True:
        xml = sm.dump_screen(adb)
        if xml is not None and find_attr(xml, "text", (name,)):
            return
        if clock() >= deadline:
            raise UpgradeFailed(f"the household name {name!r} is not shown within {UPGRADE_WAIT_S} s after the upgrade")
        sleep(1)


def run_upgrade(adb, emulators, base_apk, head_apk, package, base_rev, head_rev, sleep, clock):
    same = base_rev == head_rev
    adb.run("uninstall", package)
    sm._install(adb, base_apk)  # noqa: SLF001  # justified: the measurement's own install, one place for its failure text
    base_code = version_code(adb, package)
    seed = emulators.seed_owner()
    try:
        sm.sign_in(adb, seed, package, sleep, clock)
        sm.wait_for(adb, sm.HOME_TAG, sleep, clock)
    except sm.MeasureError as error:
        raise SetupError(f"the base was not signed in on the home: {error}") from error
    sleep(LOCAL_STATE_WAIT_S)
    adb.shell("am", "force-stop", package)
    rc, out = adb.run("install", "-r", "-g", head_apk)
    if rc != 0:
        raise SetupError("the install of the head over the base was refused: " + out.strip()[:200])
    head_code = version_code(adb, package)
    if head_code < base_code or (head_code == base_code and not same):
        raise SetupError(f"the head's version code {head_code} is not above the base's {base_code}")
    adb.shell("logcat", "-c")
    adb.shell("am", "start", "-n", f"{package}/{sm.ACTIVITY}")
    started = clock()
    home = _await_home(adb, package, sleep, clock)
    _household_name_shown(adb, home, HOUSEHOLD_NAME, sleep, clock)
    if crashed(adb, package):
        raise UpgradeFailed("FATAL EXCEPTION for the package after the upgrade")
    return {"status": "pass", "same_commit": same, "base_rev": base_rev, "head_rev": head_rev, "base_version_code": base_code,
            "head_version_code": head_code, "home_within_s": int(clock() - started)}


def markdown(result):
    lines = [f"Upgrade over the previous version: {result['status']} (base {result['base_rev']}, head {result['head_rev']})"]
    if result.get("same_commit"):
        lines.append("Base and head are the same commit: the install was a reinstall of the same code, nothing was upgraded.")
    if result.get("error"):
        lines.append(result["error"])
    return "\n\n".join(lines) + "\n"


def parse_args(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--apk", required=True, help="the head benchmark APK, installed over the base")
    parser.add_argument("--base-apk", required=True, help="the previous version's APK, with a lower version code")
    parser.add_argument("--base-rev", required=True, help="the base's commit (equal to --head-rev: reported as the same commit)")
    parser.add_argument("--head-rev", required=True)
    parser.add_argument("--proxy-auth-port", type=int, default=None, help="pass-through proxy for the APKs built with M2-42's port properties")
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
        upstreams = [sm._suite_port(parser, "--auth-url", args.auth_url), sm._suite_port(parser, "--firestore-url", args.firestore_url)]  # noqa: SLF001  # justified: same port rules as the measurement
        if not all(0 < port < 65536 for port in ports) or ports[0] == ports[1] or {p for _, p in upstreams} & set(ports):
            parser.error("the proxy ports must be valid, differ from each other and differ from the suite's own ports")
        args.proxies = [(port, host, upstream) for port, (host, upstream) in zip(ports, upstreams, strict=True)]
    return args


def _write(path, text):
    if path:
        Path(path).write_text(text)


def main(argv=None, adb=None, clock=None):
    args = parse_args(sys.argv[1:] if argv is None else argv)
    adb = adb or sm.Adb(sm.subprocess_runner(args.adb, args.serial))
    sleep, now = (clock.sleep, clock.time) if clock else (time.sleep, time.monotonic)
    emulators = sm.Emulators(args.auth_url, args.firestore_url, args.project)
    result = {"status": "error", "same_commit": args.base_rev == args.head_rev, "base_rev": args.base_rev, "head_rev": args.head_rev}
    code = 0
    try:
        with sm.passthrough_proxies(sm.Delay(0, proxies=args.proxies)) if args.proxies else contextlib.nullcontext():
            result = run_upgrade(adb, emulators, args.base_apk, args.apk, args.package, args.base_rev, args.head_rev, sleep, now)
    except UpgradeFailed as error:
        result.update(status="fail", error=str(error))
        code = 1
    except sm.MeasureError as error:  # a setup error: no figure and no pass
        result.update(status="error", error=str(error))
        code = 2
    if code:
        print("startup_upgrade: " + result["error"], file=sys.stderr)
    _write(args.table, markdown(result))
    text = json.dumps(result, indent=2) + "\n"
    if args.out:
        _write(args.out, text)
    else:
        sys.stdout.write(text)
    return code


if __name__ == "__main__":
    sys.exit(main())
