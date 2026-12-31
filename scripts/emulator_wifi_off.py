"""Turns the phone emulator's Wi-Fi off, so that its tests reach the host's Firebase emulators over the other network (M2-393).

Measured on 27 December 2026 (repeat-tests run 52179793914, four runners): through the emulator's virtual Wi-Fi a new connection to
10.0.2.2 takes about 515 ms, through eth0, its mobile network, 11 to 23 ms. Almost every :core:data test opens a few. The emulator did not
always join the Wi-Fi, so some runs were much faster by chance. No test turns the device's network on or off
(NoDeviceNetworkCutInAppTestsTest); this does it once, before the first one.

After the switch the phone has no default network for a moment, and tests that start in it fail at once. So this waits until the kernel
routes to the host through the default network eth0 (`dev eth0 table ...`), STEADY times in a row. It reads the route only: whether the
emulators answer is for the tests to find out.

With --or-wifi, a phone without that route BACK_S seconds after its Wi-Fi went off gets the Wi-Fi turned on again, and the tests run over
it, slower (M2-393.3, #1843). Only a route over wlan0 counts from then on: a mobile network that came up late would be left for the Wi-Fi
in the middle of the tests. In the one job that told its networks (30 December 2026) eth0 was down and without data before the switch
already, so the script took the only network away, and turning the mobile data off and on (M2-393.2) did not bring eth0 up. In 120 other
ui and repeat jobs of 27 and 28 December 2026 the route was there 2 to 14 s after the start of this script. startup.yml runs it without
--or-wifi: its figures say that the Wi-Fi was off. When there is no route, and on a failure, this prints what the phone says about its
networks, from before the switch too.

Usage, inside the emulator runner: python3 -I scripts/emulator_wifi_off.py [--or-wifi]
Exits 0 once the route is steady (with a ::warning:: when that is over the Wi-Fi), 1 when that takes over WAIT_S seconds,
2 for a usage error. Standard library only (ci_scope.EMULATOR_READS)."""

import re
import subprocess
import sys
import time
from collections.abc import Callable, Sequence

OFF = "svc wifi disable"
ROUTE = "ip route get 10.0.2.2"
OTHER_NETWORK = re.compile(r"^10\.0\.2\.2 .*\bdev eth0 table \d+.*", re.MULTILINE)
ON = "svc wifi enable"
WIFI_NETWORK = re.compile(r"^10\.0\.2\.2 .*\bdev wlan0 table \d+.*", re.MULTILINE)
NETWORKS = (  # the quick ones first: what was printed before a command that hangs is kept
    "ip addr; ip rule; ip route show table all; echo mobile_data=$(settings get global mobile_data); dumpsys connectivity; dumpsys telephony.registry"
)
# The lines of NETWORKS that say which network is up: the rest is thousands of lines.
TELLS = re.compile(
    r"notifyDataConnectionForSubscriber|^\d+:\s+(?:from |\S+: <)|\binet |^default |10\.0\.2\.|^mobile_data="
    r"|mServiceState=|mDataConnectionState=|Active default network|NetworkAgentInfo\{"
)
LINES, WIDTH = 120, 300
STEADY = 3
BACK_S = 20
WAIT_S = 60
ADB_S = 10  # per call: one that hangs is asked again


def shell(command: str, adb: Sequence[str] = ("adb", "shell"), timeout: float = ADB_S) -> tuple[int, str]:
    """The exit code of `command` on the phone and what it printed, errors included; 1 for an adb that hangs or does not start."""
    try:
        done = subprocess.run([*adb, command], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout, check=False)
    except OSError as e:
        return 1, f"adb: {type(e).__name__}"
    except subprocess.TimeoutExpired as e:
        printed = (e.stdout or b"").decode(errors="replace")
        cut = "\n" if printed and not printed.endswith("\n") else ""  # the hang keeps a line of its own
        return 1, f"{printed}{cut}adb: {type(e).__name__}"
    return done.returncode, done.stdout.decode(errors="replace")


def kept(said: str) -> list[str]:
    """The lines of NETWORKS worth printing, cut to size; all there is when none is, as of an adb that hangs."""
    lines = [line.strip() for line in said.splitlines()]
    told = [line[:WIDTH] for line in [x for x in lines if TELLS.search(x) or x == "adb: TimeoutExpired"] or lines]
    return told if len(told) <= LINES else [*told[:LINES], f"({len(told) - LINES} more lines not shown)"]


def show(when: str, lines: list[str]) -> None:
    print(f"emulator_wifi_off: the phone's networks {when}:", *lines, sep="\n  ")


def main(
    or_wifi: bool = False,
    adb: Callable[[str], tuple[int, str]] = shell,
    sleep: Callable[[float], None] = time.sleep,
    clock: Callable[[], float] = time.monotonic,
) -> int:
    before = kept(adb(NETWORKS)[1])
    end = clock() + WAIT_S
    back_at = 0.0
    off, said, steady = False, "", 0
    back, on = False, False  # `back`: the Wi-Fi is wanted on again; `on`: the phone took that
    while True:
        if not off:
            code, said = adb(OFF)
            off = code == 0
            back_at = clock() + BACK_S
        if back and not on:
            code, said_on = adb(ON)
            on = code == 0
            print(f"emulator_wifi_off: {ON}: exit {code} {said_on.strip()[:WIDTH]!r}")
        answer = adb(ROUTE)[1].strip()
        route = (WIFI_NETWORK if back else OTHER_NETWORK).search(answer)
        steady = steady + 1 if off and route and (on or not back) else 0
        if route and steady == STEADY:
            if back:
                print(
                    f"::warning::emulator_wifi_off: no route over eth0 {BACK_S} s after the Wi-Fi went off, so it is on again "
                    f"and the tests run over it, slower (#1843): {route[0].strip()}"
                )
            else:
                print(f"emulator_wifi_off: the phone reaches the host without Wi-Fi: {route[0].strip()}")
            return 0
        if clock() >= end:
            break
        if or_wifi and off and not back and not route and clock() >= back_at:
            print(f"emulator_wifi_off: no route {BACK_S} s after the Wi-Fi went off ({answer!r}); turning the Wi-Fi on again")
            show("before the Wi-Fi was turned off", before)
            show("before its Wi-Fi was turned on again", kept(adb(NETWORKS)[1]))
            back, steady = True, 0
        sleep(1)
    state = "was turned off" if off else f"was not turned off ({said.strip()!r})"
    if back:
        state += " and on again" if on else " and was not turned on again"
    over = "wlan0" if back else "eth0"
    print(f"emulator_wifi_off: after {WAIT_S} s the phone has no steady route to the host over {over}; its Wi-Fi {state}, the route: {answer!r}")
    if not back:
        show("before the Wi-Fi was turned off", before)
    show("at the end", kept(adb(NETWORKS)[1]))
    return 1


if __name__ == "__main__":
    if sys.argv[1:] not in ([], ["--or-wifi"]):
        print("usage: emulator_wifi_off.py [--or-wifi]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main(or_wifi=bool(sys.argv[1:])))
