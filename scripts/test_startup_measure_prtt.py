"""Tests for scripts/startup_measure.py, part 3c-3 (M2-43.5, #713): the delaying proxy as the second way for set P-RTT (after the emulator delay, M2-43.4).

Run: python3 -I scripts/test_startup_measure_prtt.py

Same fakes as test_startup_measure.py and test_startup_measure_sets.py (fake adb, fake emulator suite on loopback); the device here also
knows `adb emu network delay` and adds the delay to Fully drawn only when the delay would reach the traffic. The delaying proxy itself
is tested over real sockets on loopback.
"""

import contextlib
import io
import json
import socket
import sys
import tempfile
import threading
import time
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import startup_measure as sm  # noqa: E402  # justified: must follow the sys.path insert above
from test_startup_measure import PKG, Clock, FakeSuite  # noqa: E402  # justified: shared fakes, after the sys.path insert
from test_startup_measure_sets import AltDevice, Env  # noqa: E402  # justified: shared fakes, after the sys.path insert

APKS = {"base": "base.apk", "head": "head.apk"}


class FakeProxyState:
    """What a FakeProxy handle shows: `delay_ms` can be changed while it is up; every value it had is kept in `delays`."""

    def __init__(self, listen_port, host, port, delay_ms):
        self.listen_port, self.host, self.port = listen_port, host, port
        self.up, self.closed, self.delays = False, 0, [delay_ms]
        self._delay_ms = delay_ms

    @property
    def delay_ms(self):
        return self._delay_ms

    @delay_ms.setter
    def delay_ms(self, value):
        self._delay_ms = value
        self.delays.append(value)


class FakeProxy:
    """Stands in for DelayProxy: a context manager that is `up` between start and close."""

    def __init__(self, registry, fail_start=False):
        self.registry = registry
        self.fail_start = fail_start

    def __call__(self, listen_port, host, port, delay_ms):
        proxy = FakeProxyState(listen_port, host, port, delay_ms)
        self.registry.append(proxy)
        fail = self.fail_start

        class Handle:
            def __enter__(self_inner):
                if fail:
                    raise OSError("address already in use")
                proxy.up = True
                return proxy

            def __exit__(self_inner, *exc):
                proxy.up = False
                proxy.closed += 1

        return Handle()


class PrttDevice(AltDevice):
    """`emu`: works (the delay reaches the traffic), refused (non-zero exit), ko (exit 0, `KO:` text) or ignored (accepted, no effect)."""

    def __init__(
        self,
        suite=None,
        emu="works",
        proxies=(),
        reads=2,
        silent_when_delayed=False,
        broken_when_delayed=False,
        via_proxy=False,
        bypasses_proxy=False,
        **kwargs,
    ):
        super().__init__(suite, **kwargs)
        self.via_proxy = via_proxy  # the APK is built with the proxy ports: it reaches the suite only through a listening proxy
        self.bypasses_proxy = bypasses_proxy  # the APK is built with the suite's own ports: a proxy never sees its traffic
        self.silent_when_delayed = silent_when_delayed  # no Fully drawn line while delayed
        self.broken_when_delayed = broken_when_delayed  # the app loses its home screen while delayed
        self.emu = emu
        self.emu_ms = 0
        self.emu_calls = []
        self.proxies = proxies  # the registry FakeProxy fills
        self.reads = reads  # sequential round trips of the fake app

    def __call__(self, args):
        if args[:2] == ["emu", "network"]:
            self.calls.append(list(args))
            self.emu_calls.append(args[-1])
            if args[-1] == "none":
                self.emu_ms = 0
                return 0, "OK"
            if self.emu == "refused":
                return 1, "adb: no emulators found"
            if self.emu == "ko":
                return 0, "KO: unknown command"
            self.emu_ms = int(args[-1])
            return 0, "OK"
        delay = max([self.emu_ms if self.emu == "works" else 0] + [p.delay_ms for p in self.proxies if p.up and not self.bypasses_proxy])
        self.extra_ms = delay * self.reads
        if delay and self.silent_when_delayed and "logcat -d" in " ".join(args):
            return 0, ""
        if delay and self.broken_when_delayed:
            self.owner_path = False
        return super().__call__(args)

    def known_email(self):
        return (not self.via_proxy or any(p.up for p in self.proxies)) and super().known_email()


class EmuDelay(unittest.TestCase):
    def test_the_delay_is_set_for_the_body_and_reset_to_none_after(self):
        device = PrttDevice()
        with sm.emu_delay(sm.Adb(device), 100):
            self.assertEqual(device.emu_ms, 100)
        self.assertEqual(device.emu_calls, ["100", "none"])
        self.assertEqual(device.calls[0], ["emu", "network", "delay", "100"])

    def test_the_delay_is_reset_when_the_body_fails(self):
        device = PrttDevice()
        with self.assertRaises(sm.SetFailed), sm.emu_delay(sm.Adb(device), 100):
            raise sm.SetFailed("owner path")
        self.assertEqual(device.emu_calls, ["100", "none"])
        self.assertEqual(device.emu_ms, 0)

    def test_a_refused_command_is_unavailable_and_the_body_never_runs(self):
        device = PrttDevice(emu="refused")
        ran = []
        with self.assertRaises(sm.DelayUnavailable) as ctx, sm.emu_delay(sm.Adb(device), 100):
            ran.append(1)
        self.assertEqual(ran, [])
        self.assertIn("no emulators", str(ctx.exception))
        self.assertEqual(device.emu_calls[-1], "none")  # still put back

    def test_a_ko_answer_with_exit_0_is_unavailable_too(self):
        with self.assertRaises(sm.DelayUnavailable) as ctx, sm.emu_delay(sm.Adb(PrttDevice(emu="ko")), 100):
            pass
        self.assertIn("KO", str(ctx.exception))


def figures(base, head):
    def entry(median):
        stats = None if median is None else {"median": median, "min": median, "max": median}
        return {"apk": "x", "runs": [], "summary": {"counted_runs": 9, "failed_runs": 0, "total_time_ms": stats, "fully_drawn_ms": stats}}

    return {"apks": {"base": entry(base), "head": entry(head)}}


class DelayCheck(unittest.TestCase):
    def test_growth_of_exactly_the_delay_times_the_reads_is_enough(self):
        ok, _ = sm.delay_took_effect(figures(800, 600), figures(1000, 800), 100, 2)
        self.assertTrue(ok)

    def test_one_millisecond_short_is_not_enough(self):
        ok, why = sm.delay_took_effect(figures(800, 600), figures(1000, 799), 100, 2)
        self.assertFalse(ok)
        self.assertIn("head", why)

    def test_every_apk_must_grow(self):
        ok, why = sm.delay_took_effect(figures(800, 600), figures(2000, 600), 100, 2)
        self.assertFalse(ok)
        self.assertIn("head", why)

    def test_no_growth_is_not_enough(self):
        self.assertFalse(sm.delay_took_effect(figures(800, 600), figures(800, 600), 100, 1)[0])

    def test_a_set_without_figures_is_no_proof(self):
        ok, why = sm.delay_took_effect(figures(800, 600), figures(None, None), 100, 1)
        self.assertFalse(ok)
        self.assertIn("no figures", why)
        self.assertFalse(sm.delay_took_effect(figures(None, 600), figures(2000, 2000), 100, 1)[0])

    def test_an_apk_missing_from_the_delayed_set_is_no_proof(self):
        delayed = figures(2000, 2000)
        del delayed["apks"]["head"]
        self.assertFalse(sm.delay_took_effect(figures(800, 600), delayed, 100, 1)[0])


def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


class Upstream:
    """A loopback server that records when each chunk arrived and answers every chunk with the same bytes."""

    def __init__(self):
        self.sock = socket.socket()
        self.sock.bind(("127.0.0.1", 0))
        self.sock.listen()
        self.port = self.sock.getsockname()[1]
        self.arrivals = []
        threading.Thread(target=self._serve, daemon=True).start()

    def _serve(self):
        while True:
            try:
                conn, _ = self.sock.accept()
            except OSError:
                return
            threading.Thread(target=self._echo, args=(conn,), daemon=True).start()

    def _echo(self, conn):
        with conn:
            while True:
                data = conn.recv(4096)
                if not data:
                    return
                self.arrivals.append(time.monotonic())
                conn.sendall(data)

    def close(self):
        self.sock.close()


class Proxy(unittest.TestCase):
    def setUp(self):
        self.upstream = Upstream()
        self.addCleanup(self.upstream.close)

    def proxy(self, delay_ms=200, port=None):
        proxy = sm.DelayProxy(0, "127.0.0.1", self.upstream.port if port is None else port, delay_ms)
        self.addCleanup(proxy.close)
        proxy.start()
        return proxy

    def connect(self, proxy):
        sock = socket.create_connection(("127.0.0.1", proxy.port), timeout=5)
        self.addCleanup(sock.close)
        return sock

    def test_bytes_go_both_ways_and_a_round_trip_waits_the_delay(self):
        sock = self.connect(self.proxy(200))
        started = time.monotonic()
        sock.sendall(b"ping")
        self.assertEqual(sock.recv(4), b"ping")
        self.assertGreaterEqual(time.monotonic() - started, 0.2 - 0.02)

    def test_each_direction_waits_half_the_delay(self):
        sock = self.connect(self.proxy(400))
        started = time.monotonic()
        sock.sendall(b"ping")
        sock.recv(4)
        arrival = self.upstream.arrivals[0] - started
        self.assertGreaterEqual(arrival, 0.2 - 0.02)  # the way there took half
        self.assertLess(arrival, 0.4)  # not the whole delay

    def test_chunks_are_delayed_together_not_one_after_another(self):
        sock = self.connect(self.proxy(200))
        started = time.monotonic()
        for _ in range(10):
            sock.sendall(b"x")
            time.sleep(0.01)
        received = b""
        while len(received) < 10:
            received += sock.recv(10)
        self.assertLess(time.monotonic() - started, 0.7)  # waiting 100 ms per chunk and direction in turn would take over 2 s

    def test_an_unreachable_upstream_closes_the_client(self):
        sock = self.connect(self.proxy(100, port=free_port()))
        with contextlib.suppress(OSError):
            sock.sendall(b"ping")
        with contextlib.suppress(ConnectionResetError):
            self.assertEqual(sock.recv(4), b"")

    def test_closing_stops_accepting_and_ends_open_connections(self):
        proxy = self.proxy(50)
        sock = self.connect(proxy)
        proxy.close()
        with self.assertRaises(OSError):
            socket.create_connection(("127.0.0.1", proxy.port), timeout=1)
        with contextlib.suppress(ConnectionResetError):
            self.assertEqual(sock.recv(4), b"")

    def test_the_delay_can_be_changed_while_it_runs(self):
        proxy = self.proxy(0)
        sock = self.connect(proxy)

        def round_trip():
            started = time.monotonic()
            sock.sendall(b"ping")
            sock.recv(4)
            return time.monotonic() - started

        self.assertLess(round_trip(), 0.1)  # a pass-through at 0 ms
        proxy.delay_ms = 300
        self.assertGreaterEqual(round_trip(), 0.3 - 0.02)
        proxy.delay_ms = 0
        self.assertLess(round_trip(), 0.1)

    def test_a_failed_bind_closes_the_listening_socket(self):
        taken = self.proxy(0)
        second = sm.DelayProxy(taken.port, "127.0.0.1", self.upstream.port, 0)
        with self.assertRaises(OSError):
            second.start()
        self.assertEqual(second.server.fileno(), -1)

    def test_it_is_a_context_manager_that_closes(self):
        with sm.DelayProxy(0, "127.0.0.1", self.upstream.port, 50) as proxy:
            port = proxy.port
            socket.create_connection(("127.0.0.1", port), timeout=1).close()
        with self.assertRaises(OSError):
            socket.create_connection(("127.0.0.1", port), timeout=1)


class PRtt(Env):
    def setUp(self):
        super().setUp()
        self.proxies = []

    def delay(self, ms=100, reads=1, proxies=((9199, "127.0.0.1", 9099),), fail_start=False):
        return sm.Delay(ms, reads, list(proxies), proxy_factory=FakeProxy(self.proxies, fail_start))

    def run_sets(self, device, delay, sets=("P", "P-RTT")):
        return sm.run_sets(sm.Adb(device), self.emu, APKS, PKG, list(sets), 3, self.clock.sleep, self.clock.time, delay=delay)

    def entry(self, result, name):
        return next(s for s in result["sets"] if s["set"] == name)

    def test_the_emulator_delay_is_tried_first_and_named(self):
        device = PrttDevice(self.suite, proxies=self.proxies)
        result = self.run_sets(device, self.delay())
        rtt = self.entry(result, "P-RTT")
        self.assertEqual(rtt["delay_method"], "emu")
        self.assertEqual(rtt["delay_ms"], 100)
        self.assertEqual(rtt["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 600 + 200)
        self.assertEqual(result["dropped"], [])
        self.assertEqual([p.delays for p in self.proxies], [[0]])  # the proxy ran as a pass-through, never delaying
        json.dumps(result)

    def test_the_delay_is_reset_after_the_set(self):
        device = PrttDevice(self.suite, proxies=self.proxies)
        self.run_sets(device, self.delay())
        self.assertEqual(device.emu_calls, ["100", "none"])

    def test_the_delay_is_reset_when_the_set_fails(self):
        device = PrttDevice(self.suite, proxies=self.proxies, broken_when_delayed=True)
        with self.assertRaises(sm.SetFailed):
            self.run_sets(device, self.delay())
        self.assertEqual(device.emu_ms, 0)
        self.assertEqual(device.emu_calls[-1], "none")

    def test_p_is_measured_without_a_delay(self):
        device = PrttDevice(self.suite, proxies=self.proxies)
        result = self.run_sets(device, self.delay(), sets=("P-RTT", "P"))
        self.assertEqual(self.entry(result, "P")["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 600)
        self.assertEqual([s["set"] for s in result["sets"]], ["P", "P-RTT"])  # P-RTT after the sets it is checked against

    def test_a_refused_emulator_command_falls_to_the_proxy(self):
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies)
        result = self.run_sets(device, self.delay())
        rtt = self.entry(result, "P-RTT")
        self.assertEqual(rtt["delay_method"], "proxy")
        self.assertEqual(rtt["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 800)
        self.assertEqual(result["dropped"], [])

    def test_an_emulator_delay_that_does_not_reach_the_traffic_falls_to_the_proxy(self):
        device = PrttDevice(self.suite, emu="ignored", proxies=self.proxies)
        result = self.run_sets(device, self.delay())
        self.assertEqual(self.entry(result, "P-RTT")["delay_method"], "proxy")
        self.assertEqual(device.emu_calls, ["100", "none"])  # tried, then put back before the proxy

    def test_the_proxy_is_pointed_at_the_suite_and_closed_after(self):
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies)
        self.run_sets(device, self.delay(proxies=((9199, "127.0.0.1", 9099), (9180, "127.0.0.1", 8080))))
        self.assertEqual([(p.listen_port, p.host, p.port) for p in self.proxies], [(9199, "127.0.0.1", 9099), (9180, "127.0.0.1", 8080)])
        self.assertTrue(all(not p.up and p.closed == 1 and p.delay_ms == 0 for p in self.proxies))

    def test_an_apk_built_with_the_proxy_ports_passes_p_and_p_rtt_goes_through_the_proxy(self):
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies, via_proxy=True)
        result = self.run_sets(device, self.delay())
        self.assertEqual(self.entry(result, "P")["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 600)  # through the pass-through proxy
        rtt = self.entry(result, "P-RTT")
        self.assertEqual(rtt["delay_method"], "proxy")
        self.assertEqual(rtt["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 800)
        self.assertEqual([p.delays for p in self.proxies], [[0, 100, 0]])  # pass-through, delayed for the proxy way only, put back

    def test_the_proxies_run_for_the_whole_run_and_start_once(self):
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies, via_proxy=True)
        result = self.run_sets(device, self.delay(), sets=("P", "O", "P-RTT"))
        self.assertEqual([s["set"] for s in result["sets"]], ["P", "O", "P-RTT"])
        self.assertEqual(len(self.proxies), 1)
        self.assertTrue(all(not p.up and p.closed == 1 for p in self.proxies))

    def test_with_the_emulator_delay_the_proxies_stay_pass_through(self):
        device = PrttDevice(self.suite, proxies=self.proxies, via_proxy=True)
        result = self.run_sets(device, self.delay())
        self.assertEqual(self.entry(result, "P-RTT")["delay_method"], "emu")
        self.assertEqual([p.delays for p in self.proxies], [[0]])

    def test_an_apk_with_the_suite_ports_is_not_delayed_by_the_proxy_and_p_rtt_is_dropped(self):
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies, bypasses_proxy=True)
        result = self.run_sets(device, self.delay())
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertIn("proxy: the delay did not reach the traffic", result["dropped"][0]["reason"])

    def test_the_proxy_is_closed_when_the_set_fails(self):
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies, broken_when_delayed=True)
        with self.assertRaises(sm.SetFailed):
            self.run_sets(device, self.delay())
        self.assertTrue(self.proxies)
        self.assertTrue(all(not p.up and p.closed == 1 and p.delay_ms == 0 for p in self.proxies))

    def test_a_proxy_that_cannot_listen_fails_the_run_at_once_naming_the_reason(self):
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies, via_proxy=True)  # the APK reaches the suite only through the proxies
        with self.assertRaises(sm.MeasureError) as ctx:
            self.run_sets(device, self.delay(fail_start=True))
        self.assertIn("the proxies could not listen", str(ctx.exception))
        self.assertIn("address already in use", str(ctx.exception))
        self.assertEqual(device.installs, [])  # nothing was measured, so no sign-in failure hides the reason
        self.assertTrue(all(not p.up for p in self.proxies))

    def test_neither_method_reaching_the_traffic_drops_p_rtt_with_both_reasons(self):
        device = PrttDevice(self.suite, emu="ignored", proxies=self.proxies, reads=0)
        result = self.run_sets(device, self.delay())
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])  # never kept
        dropped = result["dropped"]
        self.assertEqual([d["set"] for d in dropped], ["P-RTT"])
        self.assertIn("emu", dropped[0]["reason"])
        self.assertIn("proxy", dropped[0]["reason"])
        self.assertTrue(all(not p.up for p in self.proxies))
        self.assertEqual(device.emu_calls[-1], "none")

    def test_without_proxy_ports_a_failing_emulator_delay_drops_p_rtt(self):
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies)
        result = self.run_sets(device, self.delay(proxies=()))
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertIn("no proxy ports", result["dropped"][0]["reason"])

    def test_more_sequential_reads_need_more_growth(self):
        device = PrttDevice(self.suite, proxies=self.proxies, reads=2)  # grows by 200
        result = self.run_sets(device, self.delay(ms=100, reads=3, proxies=()))
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertIn("base", result["dropped"][0]["reason"])
        self.assertIn("head", result["dropped"][0]["reason"])

    def test_a_set_without_figures_under_the_delay_is_dropped(self):
        device = PrttDevice(self.suite, proxies=self.proxies, silent_when_delayed=True)
        result = self.run_sets(device, self.delay(proxies=()))
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertIn("no figures", result["dropped"][0]["reason"])

    def test_p_rtt_needs_p(self):
        with self.assertRaises(sm.MeasureError) as ctx:
            self.run_sets(PrttDevice(self.suite, proxies=self.proxies), self.delay(), sets=("P-RTT",))
        self.assertIn("P-RTT needs set P", str(ctx.exception))

    def test_no_delay_given_is_refused(self):
        with self.assertRaises(sm.MeasureError):
            self.run_sets(PrttDevice(self.suite, proxies=self.proxies), None)

    def test_other_sets_need_no_delay(self):
        result = self.run_sets(PrttDevice(self.suite, proxies=self.proxies), None, sets=("P", "O"))
        self.assertEqual(result["dropped"], [])


class Table(unittest.TestCase):
    def result(self, dropped=()):
        return {
            "sets": [
                dict(figures(1000, 800), set="P"),
                dict(figures(1200, 1000), set="P-RTT", delay_method="proxy", delay_ms=100),
                dict(figures(1200, 1000), set="P-RTT", delay_method="emu", delay_ms=250),
            ],
            "dropped": list(dropped),
        }

    def test_the_row_names_the_delay_method_and_the_delay(self):
        lines = sm.markdown_table(self.result()).splitlines()
        self.assertTrue(any(line.startswith("| P-RTT (proxy delay 100 ms) | base |") for line in lines))
        self.assertTrue(any(line.startswith("| P-RTT (emu delay 250 ms) | head |") for line in lines))
        self.assertTrue(any(line.startswith("| P | base |") for line in lines))

    def test_a_dropped_set_is_named_with_its_reason_under_the_table(self):
        text = sm.markdown_table(self.result([{"set": "P-RTT", "reason": "emu: refused; proxy: no proxy ports"}]))
        last = text.rstrip("\n").splitlines()[-1]
        self.assertEqual(last, "P-RTT dropped: emu: refused; proxy: no proxy ports")

    def test_nothing_dropped_adds_no_line(self):
        self.assertNotIn("dropped", sm.markdown_table(self.result()))


class Cli(unittest.TestCase):
    def refused(self, *argv):
        with self.assertRaises(SystemExit), redirect_stderr(io.StringIO()):
            sm.parse_args(list(argv))

    def test_p_rtt_defaults(self):
        args = sm.parse_args(["--apk", "h", "--sets", "P,P-RTT"])
        self.assertEqual(args.sets, ["P", "P-RTT"])
        self.assertGreater(args.delay_ms, 0)
        self.assertEqual(args.sequential_reads, 1)
        self.assertEqual(args.proxies, [])

    def test_p_rtt_needs_p(self):
        self.refused("--apk", "h", "--sets", "P-RTT")
        self.refused("--apk", "h", "--sets", "O,P-RTT")

    def test_the_delay_must_be_positive(self):
        self.refused("--apk", "h", "--delay-ms", "0")
        self.refused("--apk", "h", "--delay-ms", "-5")

    def test_the_sequential_reads_must_be_positive(self):
        self.refused("--apk", "h", "--sequential-reads", "0")

    def test_proxy_ports_come_as_a_pair(self):
        self.refused("--apk", "h", "--proxy-auth-port", "9199")
        self.refused("--apk", "h", "--proxy-firestore-port", "9180")

    def test_proxy_ports_must_be_valid_and_distinct_from_each_other_and_the_suite(self):
        self.refused("--apk", "h", "--proxy-auth-port", "0", "--proxy-firestore-port", "9180")
        self.refused("--apk", "h", "--proxy-auth-port", "70000", "--proxy-firestore-port", "9180")
        self.refused("--apk", "h", "--proxy-auth-port", "9199", "--proxy-firestore-port", "9199")
        self.refused("--apk", "h", "--proxy-auth-port", "9099", "--proxy-firestore-port", "9180")  # the suite's own Auth port
        self.refused("--apk", "h", "--proxy-auth-port", "9199", "--proxy-firestore-port", "8080")  # the suite's own Firestore port

    def test_a_suite_url_without_a_port_or_with_a_port_out_of_range_is_refused_with_the_proxy_ports(self):
        ports = ["--proxy-auth-port", "9199", "--proxy-firestore-port", "9180"]
        self.refused("--apk", "h", "--auth-url", "http://127.0.0.1", *ports)
        self.refused("--apk", "h", "--firestore-url", "http://127.0.0.1", *ports)
        self.refused("--apk", "h", "--auth-url", "http://127.0.0.1:99999", *ports)

    def test_a_proxy_pair_points_at_the_suite_urls(self):
        urls = ["--auth-url", "http://127.0.0.1:9000", "--firestore-url", "http://localhost:8000"]
        args = sm.parse_args(["--apk", "h", *urls, "--proxy-auth-port", "9199", "--proxy-firestore-port", "9180"])
        self.assertEqual(args.proxies, [(9199, "127.0.0.1", 9000), (9180, "localhost", 8000)])

    def test_an_apk_is_required(self):
        self.refused("--sets", "P")


class Entry(unittest.TestCase):
    def setUp(self):
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.clock = Clock()
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.proxies = []

    def main(self, device, *argv):
        emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")
        fake_time = SimpleNamespace(sleep=self.clock.sleep, monotonic=self.clock.time)
        err = io.StringIO()
        with (
            mock.patch.object(sm, "subprocess_runner", lambda adb, serial: device),
            redirect_stdout(io.StringIO()),
            mock.patch.object(sm, "Emulators", lambda *a, **k: emu),
            mock.patch.object(sm, "DelayProxy", FakeProxy(self.proxies)),
            mock.patch.object(sm, "time", fake_time),
            redirect_stderr(err),
        ):
            code = sm.main(list(argv))
        return code, err.getvalue()

    def paths(self):
        return Path(self.tmp.name) / "figures.json", Path(self.tmp.name) / "table.md"

    def test_p_and_p_rtt_with_the_table_naming_the_method(self):
        out, table = self.paths()
        argv = ["--apk", "head.apk", "--base-apk", "base.apk", "--sets", "P,P-RTT", "--runs", "3", "--delay-ms", "100"]
        argv += ["--out", str(out), "--table", str(table)]
        code, _ = self.main(PrttDevice(self.suite, proxies=self.proxies), *argv)
        self.assertEqual(code, 0)
        data = json.loads(out.read_text())
        self.assertEqual([s["set"] for s in data["sets"]], ["P", "P-RTT"])
        self.assertEqual(data["sets"][1]["delay_method"], "emu")
        self.assertIn("| P-RTT (emu delay 100 ms) | base |", table.read_text())

    def test_a_dropped_p_rtt_still_exits_0_with_the_reason_in_both_outputs(self):
        out, table = self.paths()
        argv = ["--apk", "head.apk", "--sets", "P,P-RTT", "--runs", "3", "--out", str(out), "--table", str(table)]
        code, _ = self.main(PrttDevice(self.suite, emu="refused", proxies=self.proxies), *argv)
        self.assertEqual(code, 0)
        data = json.loads(out.read_text())
        self.assertEqual([s["set"] for s in data["sets"]], ["P"])
        self.assertEqual(data["dropped"][0]["set"], "P-RTT")
        self.assertIn("P-RTT dropped: ", table.read_text())

    def test_the_proxy_ports_reach_the_proxy(self):
        argv = ["--apk", "head.apk", "--sets", "P,P-RTT", "--runs", "3", "--proxy-auth-port", "9199", "--proxy-firestore-port", "9180"]
        self.main(PrttDevice(self.suite, emu="refused", proxies=self.proxies), *argv)
        self.assertEqual([p.listen_port for p in self.proxies], [9199, 9180])

    def test_a_failed_set_exits_1_and_writes_no_figures(self):
        out, table = self.paths()
        argv = ["--apk", "head.apk", "--sets", "P,P-RTT", "--runs", "3", "--out", str(out), "--table", str(table)]
        code, err = self.main(PrttDevice(self.suite, proxies=self.proxies, fast_apks=("head.apk",)), *argv)
        self.assertEqual(code, 1)
        self.assertIn("owner path", err)
        self.assertFalse(out.exists())
        self.assertFalse(table.exists())


if __name__ == "__main__":
    unittest.main()
