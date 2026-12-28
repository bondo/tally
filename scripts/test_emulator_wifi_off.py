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
DATA_OFF = "svc data disable"
DATA_ON = "svc data enable"
# What the phone says about its networks, cut down: the lines that matter among many others.
STATE = (
    """2: eth0: <BROADCAST,MULTICAST,UP,LOWER_UP> mtu 1500 state UP
    inet 10.0.2.15/24 scope global eth0
default via 10.0.2.2 dev wlan0 table 1016
  mServiceState={mVoiceRegState=0(IN_SERVICE), mDataRegState=1(OUT_OF_SERVICE)}
  mDataConnectionState=0
Active default network: none
  NetworkAgentInfo{network{101}  ni{MOBILE[LTE] CONNECTING}} """
    + "x" * 1000
    + """
  mSomethingElse=1
  9: MultiInternetWifiNetworkFactory
  2026-12-28T20:38:16 - notifyDataConnectionForSubscriber: phoneId=0 subId=1  state: CONNECTED, transport: WWAN
"""
)


class Phone:
    """An adb whose route answers come one per call; the last one stays. `refuses` is how many times it does not take the Wi-Fi off.

    With `stuck`, the route answers only start once its mobile data was turned off and on again; `data_refuses` is how many times
    it does not turn it on."""

    def __init__(self, *routes: str, refuses: int = 0, call_s: float = 0, stuck: int = 0, data_refuses: int = 0, keeps_data: int = 0, lingers: int = 0) -> None:
        self.routes, self.refuses, self.call_s = list(routes), refuses, call_s
        self.stuck, self.data_refuses, self.keeps_data = stuck, data_refuses, keeps_data
        self.lingers = lingers  # route answers that are still good after the mobile data was turned off
        self.data = True
        self.calls: list[str] = []
        self.times: list[float] = []
        self.now = 0.0

    def adb(self, command: str) -> tuple[int, str]:
        self.calls.append(command)
        self.times.append(self.now)
        self.now += self.call_s
        if command == OFF:
            self.refuses -= 1
            return (1, "adb: TimeoutExpired") if self.refuses >= 0 else (0, "")
        if command == DATA_OFF:
            if self.keeps_data:
                return 1, "Killed"
            self.data = False
            return 0, ""
        if command == DATA_ON:
            self.data_refuses -= 1
            if self.data_refuses >= 0:
                return 1, "adb: TimeoutExpired"
            self.data, self.stuck = True, False
            return 0, ""
        if command == w.NETWORKS:
            return 0, STATE
        if not self.data and self.lingers:
            self.lingers -= 1
            return 0, CABLE
        if self.stuck or not self.data:
            return 0, NONE
        return 0, self.routes.pop(0) if len(self.routes) > 1 else self.routes[0]

    def sleep(self, seconds: float) -> None:
        self.now += seconds


class Run(unittest.TestCase):
    def go(self, *routes: str, **phone_is: int) -> tuple[int, Phone, str]:
        phone, out = Phone(*routes, **phone_is), io.StringIO()
        with contextlib.redirect_stdout(out):
            code = w.main(phone.adb, phone.sleep, lambda: phone.now)
        return code, phone, out.getvalue()


# trace: M2-393
class WifiOff(Run):
    def test_it_turns_the_wifi_off_and_ends_once_the_phone_uses_the_other_network(self) -> None:
        code, phone, out = self.go(WIFI, NONE, CABLE)
        self.assertEqual(code, 0)
        self.assertEqual(phone.calls[:2], [w.NETWORKS, OFF])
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
        # The wait, from the switch to its last question; the networks are asked for once before it and once after it (M2-393.2).
        waited = phone.times[-1] - phone.times[phone.calls.index(OFF)]
        self.assertLessEqual(waited, w.WAIT_S + 2 * w.ADB_S + 1)
        self.assertLessEqual(phone.now, w.WAIT_S + 4 * w.ADB_S + 1)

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


# trace: M2-393.2
class NoRoute(Run):
    def test_a_route_that_comes_in_time_leaves_the_mobile_data_alone_and_prints_one_line(self) -> None:
        # The slowest of 120 jobs had its route 14 s after the start.
        code, phone, out = self.go(*[NONE] * 14, CABLE)
        self.assertEqual(code, 0)
        self.assertNotIn(DATA_OFF, phone.calls)
        self.assertNotIn(DATA_ON, phone.calls)
        self.assertEqual(len(out.splitlines()), 1)

    def test_a_phone_without_a_route_gets_its_mobile_data_turned_off_and_on_once(self) -> None:
        code, phone, out = self.go(CABLE, stuck=1)
        self.assertEqual(code, 0)
        self.assertEqual([c for c in phone.calls if c in (DATA_OFF, DATA_ON)], [DATA_OFF, DATA_ON])
        self.assertGreaterEqual(phone.times[phone.calls.index(DATA_OFF)], w.NUDGE_S)
        self.assertLess(phone.now, w.WAIT_S)
        self.assertIn("mobile data", out)

    def test_a_route_that_outlives_the_switch_off_does_not_end_the_wait_with_the_data_off(self) -> None:
        for lingers in (4, 5, 30):
            with self.subTest(lingers=lingers):
                code, phone, _ = self.go(CABLE, stuck=1, lingers=lingers)
                self.assertEqual((code, phone.data, phone.calls.count(DATA_ON)), (0, True, 1))

    def test_a_route_that_is_there_but_not_yet_steady_is_left_alone(self) -> None:
        # The first good answer comes just before NUDGE_S, the third after it.
        code, phone, _ = self.go(*[NONE] * 19, CABLE)
        self.assertEqual(code, 0)
        self.assertNotIn(DATA_OFF, phone.calls)

    def test_a_mobile_data_that_was_not_turned_on_is_asked_again(self) -> None:
        code, phone, _ = self.go(CABLE, stuck=1, data_refuses=2)
        self.assertEqual((code, phone.calls.count(DATA_OFF), phone.calls.count(DATA_ON), phone.data), (0, 1, 3, True))

    def test_a_wifi_that_is_never_turned_off_leaves_the_mobile_data_alone(self) -> None:
        phone = self.go(NONE, refuses=10_000)[1]
        self.assertNotIn(DATA_OFF, phone.calls)

    def test_a_stuck_phone_shows_its_networks_from_before_and_from_then(self) -> None:
        for name, route, code_wanted in (("recovers", CABLE, 0), ("stays stuck", NONE, 1)):
            with self.subTest(name):
                code, _, out = self.go(route, stuck=1)
                self.assertEqual(code, code_wanted)
                for when in ("before the Wi-Fi was turned off", "before its mobile data was turned off"):
                    self.assertIn(when, out)
                for line in ("inet 10.0.2.15/24", "table 1016", "mDataRegState=1", "mDataConnectionState=0", "CONNECTING"):
                    self.assertIn(line, out)
                self.assertNotIn("mSomethingElse", out)
                self.assertNotIn("NetworkFactory", out)
                self.assertIn("state: CONNECTED, transport: WWAN", out)
                self.assertLess(max(map(len, out.splitlines())), 400)

    def test_a_failure_shows_the_networks_at_the_end(self) -> None:
        self.assertIn("at the end", self.go(NONE)[2])

    def test_a_phone_that_does_not_tell_its_networks_says_why(self) -> None:
        self.assertEqual(w.kept("adb: TimeoutExpired"), ["adb: TimeoutExpired"])

    def test_the_mobile_data_stays_off_for_a_moment(self) -> None:
        phone = self.go(CABLE, stuck=1)[1]
        off, on = (phone.times[phone.calls.index(c)] for c in (DATA_OFF, DATA_ON))
        self.assertGreaterEqual(on - off, w.DOWN_S)

    def test_the_time_to_the_restart_counts_from_the_switch_of_the_wifi(self) -> None:
        phone = self.go(CABLE, stuck=1, refuses=2, call_s=4)[1]
        switched = [t for c, t in zip(phone.calls, phone.times, strict=True) if c == OFF][-1]
        self.assertGreaterEqual(phone.times[phone.calls.index(DATA_OFF)] - switched, w.NUDGE_S)

    def test_it_says_what_the_phone_answered_to_the_restart(self) -> None:
        out = self.go(NONE, stuck=1, keeps_data=1)[2]
        self.assertIn("svc data disable: exit 1 'Killed'", out)
        self.assertIn("svc data enable: exit 0", out)

    def test_the_routing_rules_are_shown(self) -> None:
        self.assertIn("ip rule", w.NETWORKS)
        rule = "10000:\tfrom all fwmark 0xc0000/0xd0000 lookup 99"
        self.assertEqual(w.kept(rule + "\nsomething else"), [rule])

    def test_lines_that_are_not_shown_are_counted(self) -> None:
        kept = w.kept("\n".join(f"mDataConnectionState={i}" for i in range(w.LINES + 7)))
        self.assertEqual((len(kept), kept[-1]), (w.LINES + 1, "(7 more lines not shown)"))

    def test_a_command_that_hangs_keeps_what_it_printed(self) -> None:
        code, text = w.shell("x", adb=["sh", "-c", "echo inet 10.0.2.15; exec sleep 5", "sh"], timeout=0.3)
        self.assertEqual((code, text), (1, "inet 10.0.2.15\nadb: TimeoutExpired"))

    def test_a_command_that_hangs_in_the_middle_of_a_line_is_still_said_to_have_hung(self) -> None:
        text = w.shell("x", adb=["sh", "-c", "printf 'inet 10.0.2.15\\n  mDataConn'; exec sleep 5", "sh"], timeout=0.3)[1]
        self.assertEqual(text, "inet 10.0.2.15\n  mDataConn\nadb: TimeoutExpired")
        self.assertEqual(w.kept(text), ["inet 10.0.2.15", "adb: TimeoutExpired"])


if __name__ == "__main__":
    unittest.main()
