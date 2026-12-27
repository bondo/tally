"""Turns the phone emulator's Wi-Fi off, so that its tests reach the host's Firebase emulators over the other network (M2-393).

Measured on 27 December 2026 on four runners: through the emulator's virtual Wi-Fi every new connection to 10.0.2.2 takes about 515 ms,
through eth0 (its mobile network) 11 to 23 ms. Almost every :core:data test opens a few, so half of their time was that wait. Before,
Wi-Fi was off by chance in about one run of fourteen, whose tests were so much faster. No test turns a network on or off.

After the switch the phone has no network for a moment, and tests that start in it fail at once. So this waits until the kernel routes to
the host through the default network eth0 (`dev eth0 table ...`), STEADY times in a row.

Usage, inside the emulator runner: python3 -I scripts/emulator_wifi_off.py
Exits 0 then, 1 when that takes over WAIT_S seconds, 2 for a usage error. Standard library only (ci_scope.EMULATOR_READS)."""

import re
import subprocess
import sys
import time
from collections.abc import Callable, Sequence

ROUTE = "ip route get 10.0.2.2"
OTHER_NETWORK = re.compile(r"\bdev eth0 table \d+")
STEADY = 3
WAIT_S = 60


def shell(command: str, adb: Sequence[str] = ("adb", "shell"), timeout: float = 20) -> str:
    """What the phone answers, errors included; an adb that fails or hangs gives no route, so it is asked again."""
    try:
        done = subprocess.run([*adb, command], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout, check=False)
    except (OSError, subprocess.TimeoutExpired) as e:
        return f"adb: {type(e).__name__}"
    return done.stdout.decode(errors="replace")


def main(adb: Callable[[str], str] = shell, sleep: Callable[[float], None] = time.sleep) -> int:
    adb("svc wifi disable")
    steady, answer = 0, ""
    for _ in range(WAIT_S):
        answer = adb(ROUTE).strip().split("\n")[0].strip()
        steady = steady + 1 if OTHER_NETWORK.search(answer) else 0
        if steady == STEADY:
            print(f"emulator_wifi_off: the phone reaches the host without Wi-Fi: {answer}")
            return 0
        sleep(1)
    print(f"emulator_wifi_off: Wi-Fi is off, but after {WAIT_S} s the phone has no steady route to the host over eth0: {answer!r}")
    return 1


if __name__ == "__main__":
    if len(sys.argv) != 1:
        print("usage: emulator_wifi_off.py", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
