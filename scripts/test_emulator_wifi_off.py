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


OFF = "svc wifi disable"
ROUTE = "ip route get 10.0.2.2"


class Phone:
    """An adb whose route answers come one per call; the last one stays. `refuses` is how many times it does not take the Wi-Fi off."""

    def __init__(self, *routes: str, refuses: int = 0, call_s: float = 0) -> None:
        self.routes, self.refuses, self.call_s = list(routes), refuses, call_s
        self.calls: list[str] = []
        self.now = 0.0

    def adb(self, command: str) -> tuple[int, str]:
        self.calls.append(command)
        self.now += self.call_s
        if command == OFF:
            self.refuses -= 1
            return (1, "adb: TimeoutExpired") if self.refuses >= 0 else (0, "")
        return 0, self.routes.pop(0) if len(self.routes) > 1 else self.routes[0]

    def sleep(self, seconds: float) -> None:
        self.now += seconds


# trace: M2-393
class WifiOff(unittest.TestCase):
    def go(self, *routes: str, refuses: int = 0, call_s: float = 0) -> tuple[int, Phone, str]:
        phone, out = Phone(*routes, refuses=refuses, call_s=call_s), io.StringIO()
        with contextlib.redirect_stdout(out):
            code = w.main(phone.adb, phone.sleep, lambda: phone.now)
        return code, phone, out.getvalue()

    def test_it_turns_the_wifi_off_and_ends_once_the_phone_uses_the_other_network(self) -> None:
        code, phone, out = self.go(WIFI, NONE, CABLE)
        self.assertEqual(code, 0)
        self.assertEqual(phone.calls[0], OFF)
        self.assertEqual(phone.calls.count(ROUTE), 2 + w.STEADY)
        self.assertIn("eth0", out)

    def test_a_route_that_goes_away_again_is_not_enough(self) -> None:
        code, phone, _ = self.go(CABLE, NONE, CABLE)
        self.assertEqual((code, phone.calls.count(ROUTE)), (0, 2 + w.STEADY))

    def test_a_wifi_that_was_not_turned_off_is_asked_again(self) -> None:
        # Also when the phone is not on the Wi-Fi yet: it could join it during the tests.
        for route in (WIFI, CABLE):
            with self.subTest(route):
                code, phone, _ = self.go(route, CABLE, refuses=2)
                self.assertEqual((code, phone.calls.count(OFF), phone.calls.count(ROUTE)), (0, 3, 2 + w.STEADY))

    def test_a_wifi_that_is_never_turned_off_fails(self) -> None:
        code, _, out = self.go(CABLE, refuses=10_000)
        self.assertEqual(code, 1)
        self.assertIn("adb: TimeoutExpired", out)

    def test_a_line_before_the_route_is_no_harm(self) -> None:
        self.assertEqual(self.go("* daemon started successfully\n" + CABLE)[0], 0)

    def test_no_steady_route_fails_and_says_what_the_phone_answered(self) -> None:
        for name, route in (("the Wi-Fi stays", WIFI), ("no network", NONE), ("no default network", NO_DEFAULT), ("no answer", "")):
            with self.subTest(name):
                code, phone, out = self.go(route)
                self.assertEqual(code, 1)
                self.assertGreaterEqual(phone.now, w.WAIT_S)
                self.assertIn(repr(route.strip()), out)

    def test_the_limit_is_in_seconds_also_when_adb_is_slow(self) -> None:
        code, phone, _ = self.go(WIFI, call_s=w.ADB_S)
        self.assertEqual(code, 1)
        self.assertLessEqual(phone.now, w.WAIT_S + 2 * w.ADB_S + 1)

    def test_an_adb_that_fails_hangs_or_is_missing_is_no_success(self) -> None:
        for name, command, answer in (
            ("fails", ["false"], ""),
            ("hangs", ["sh", "-c", "sleep 5", "sh"], "adb: TimeoutExpired"),
            ("is missing", ["no-such-adb-393"], "adb: FileNotFoundError"),
        ):
            with self.subTest(name):
                code, text = w.shell(ROUTE, adb=command, timeout=0.3)
                self.assertNotEqual(code, 0)
                self.assertEqual(text, answer)

    def test_the_answer_of_adb_is_read_with_its_errors(self) -> None:
        self.assertEqual(w.shell("x", adb=["sh", "-c", "echo out; echo err >&2", "sh"], timeout=10), (0, "out\nerr\n"))

    def test_an_argument_is_a_usage_error(self) -> None:
        done = subprocess.run([sys.executable, "-I", w.__file__, "x"], capture_output=True, text=True, check=False)
        self.assertEqual((done.returncode, done.stdout), (2, ""))


if __name__ == "__main__":
    unittest.main()
