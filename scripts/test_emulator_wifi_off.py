"""Tests for scripts/emulator_wifi_off.py (M2-393): the emulator tests start only once the phone reaches the host without its Wi-Fi.

Its place in the ui-part and repeat jobs is frozen in check_ui_emulators.py and check_repeat_workflow.py.
Run: python3 -I scripts/test_emulator_wifi_off.py"""

import contextlib
import io
import subprocess
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import emulator_wifi_off as w  # noqa: E402  # justified: must follow the sys.path insert above

# As `ip route get 10.0.2.2` printed them on the runners' emulators.
WIFI = "10.0.2.2 dev wlan0 table 1016 src 10.0.2.16 uid 2000 \n    cache \n"
CABLE = "10.0.2.2 dev eth0 table 1015 src 10.0.2.15 uid 2000 \n    cache \n"
NONE = "RTNETLINK answers: Network is unreachable\n"
# No default network, though the interface has its address: apps cannot connect (seen as two tests failing in half a second).
NO_DEFAULT = "10.0.2.2 dev eth0 src 10.0.2.15 uid 2000 \n    cache \n"


class Phone:
    """An adb whose route answers come one per call; the last one stays."""

    def __init__(self, *routes: str) -> None:
        self.routes = list(routes)
        self.calls: list[str] = []
        self.slept = 0.0

    def adb(self, command: str) -> str:
        self.calls.append(command)
        if command != "ip route get 10.0.2.2":
            return ""
        return self.routes.pop(0) if len(self.routes) > 1 else self.routes[0]

    def sleep(self, seconds: float) -> None:
        self.slept += seconds


# trace: M2-393
class WifiOff(unittest.TestCase):
    def go(self, *routes: str) -> tuple[int, Phone, str]:
        phone, out = Phone(*routes), io.StringIO()
        with contextlib.redirect_stdout(out):
            code = w.main(phone.adb, phone.sleep)
        return code, phone, out.getvalue()

    def test_it_turns_the_wifi_off_and_ends_once_the_phone_uses_the_other_network(self) -> None:
        code, phone, out = self.go(WIFI, NONE, CABLE)
        self.assertEqual(code, 0)
        self.assertEqual(phone.calls[0], "svc wifi disable")
        self.assertEqual(phone.calls[1:], ["ip route get 10.0.2.2"] * (2 + w.STEADY))
        self.assertIn("eth0", out)

    def test_a_route_that_goes_away_again_is_not_enough(self) -> None:
        code, phone, _ = self.go(CABLE, NONE, CABLE)
        self.assertEqual(code, 0)
        self.assertEqual(len(phone.calls) - 1, 2 + w.STEADY)

    def test_no_steady_route_fails_and_says_what_the_phone_answered(self) -> None:
        for name, route in (("the Wi-Fi stays", WIFI), ("no network", NONE), ("no default network", NO_DEFAULT), ("no answer", "")):
            with self.subTest(name):
                code, phone, out = self.go(route)
                self.assertEqual(code, 1)
                self.assertGreaterEqual(phone.slept, w.WAIT_S - 1)
                self.assertIn(repr(route.split("\n")[0].strip()), out)

    def test_an_adb_that_fails_or_hangs_is_no_answer(self) -> None:
        for command in (["false"], ["sleep", "5"], ["no-such-adb-393"]):
            with self.subTest(command[0]):
                self.assertNotIn("dev eth0 table", w.shell("ip route get 10.0.2.2", adb=command, timeout=0.2))

    def test_the_answer_of_adb_is_read_with_its_errors(self) -> None:
        self.assertEqual(w.shell("x", adb=["sh", "-c", "echo out; echo err >&2", "sh"], timeout=10).split(), ["out", "err"])

    def test_an_argument_is_a_usage_error(self) -> None:
        done = subprocess.run([sys.executable, "-I", w.__file__, "x"], capture_output=True, text=True, check=False)
        self.assertEqual((done.returncode, done.stdout), (2, ""))


if __name__ == "__main__":
    unittest.main()
