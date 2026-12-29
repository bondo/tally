"""Turns the phone emulator's Wi-Fi off, so that its tests reach the host's Firebase emulators over the other network (M2-393).

Measured on 27 December 2026 (repeat-tests run 52179793914, four runners): through the emulator's virtual Wi-Fi a new connection to
10.0.2.2 takes about 515 ms, through eth0, its mobile network, 11 to 23 ms. Almost every :core:data test opens a few. The emulator did not
always join the Wi-Fi, so some runs were much faster by chance. No test turns the device's network on or off
(NoDeviceNetworkCutInAppTestsTest); this does it once, before the first one.

After the switch the phone has no default network for a moment, and tests that start in it fail at once. So this waits until the kernel
routes to the host through the default network eth0 (`dev eth0 table ...`), STEADY times in a row. It reads the route only: whether the
emulators answer is for the tests to find out.

A phone without that route NUDGE_S seconds after its Wi-Fi went off gets its mobile data turned off for DOWN_S seconds and on again,
once (M2-393.2, #1843: two jobs whose phones had no network at all 60 s after the switch). In 120 other ui and repeat jobs of 27 and
28 December 2026 the route was there 2 to 14 s after the start of this script. Why those phones had none is not known, so then, and on a
failure, this prints what the phone says about its networks, from before the switch too.

Usage, inside the emulator runner: python3 -I scripts/emulator_wifi_off.py
Exits 0 once the route is steady, 1 when that takes over WAIT_S seconds, 2 for a usage error. Standard library only (ci_scope.EMULATOR_READS)."""

import re
import subprocess
import sys
import time
from collections.abc import Callable, Sequence

OFF = "svc wifi disable"
ROUTE = "ip route get 10.0.2.2"
OTHER_NETWORK = re.compile(r"^10\.0\.2\.2 .*\bdev eth0 table \d+.*", re.MULTILINE)
DATA_OFF = "svc data disable"
DATA_ON = "svc data enable"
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
NUDGE_S = 20
DOWN_S = 3  # between off and on, so that the phone acts on the first before the second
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


def switch(adb: Callable[[str], tuple[int, str]], command: str) -> bool:
    """Runs `command` on the phone, prints how it answered and says whether it took."""
    code, said = adb(command)
    print(f"emulator_wifi_off: {command}: exit {code} {said.strip()[:WIDTH]!r}")
    return code == 0


def main(
    adb: Callable[[str], tuple[int, str]] = shell,
    sleep: Callable[[float], None] = time.sleep,
    clock: Callable[[], float] = time.monotonic,
) -> int:
    before = kept(adb(NETWORKS)[1])
    end = clock() + WAIT_S
    nudge_at = on_at = 0.0
    off, said, steady = False, "", 0
    nudged, data_off = False, False
    while True:
        if not off:
            code, said = adb(OFF)
            off = code == 0
            nudge_at = clock() + NUDGE_S
        answer = adb(ROUTE)[1].strip()
        route = OTHER_NETWORK.search(answer)
        steady = steady + 1 if off and route and not data_off else 0  # a route may outlive the data for a moment
        if route and steady == STEADY:
            print(f"emulator_wifi_off: the phone reaches the host without Wi-Fi: {route[0].strip()}")
            return 0
        if clock() >= end:
            break
        if off and not route and not nudged and clock() >= nudge_at:
            print(f"emulator_wifi_off: no route {NUDGE_S} s after the Wi-Fi went off ({answer!r}); turning the phone's mobile data off and on")
            show("before the Wi-Fi was turned off", before)
            show("before its mobile data was turned off", kept(adb(NETWORKS)[1]))
            switch(adb, DATA_OFF)
            nudged, data_off, on_at = True, True, clock() + DOWN_S
        if data_off and clock() >= on_at:
            data_off = not switch(adb, DATA_ON)
        sleep(1)
    state = "was turned off" if off else f"was not turned off ({said.strip()!r})"
    print(f"emulator_wifi_off: after {WAIT_S} s the phone has no steady route to the host over eth0; its Wi-Fi {state}, the route: {answer!r}")
    if not nudged:
        show("before the Wi-Fi was turned off", before)
    show("at the end", kept(adb(NETWORKS)[1]))
    return 1


if __name__ == "__main__":
    if len(sys.argv) != 1:
        print("usage: emulator_wifi_off.py", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
