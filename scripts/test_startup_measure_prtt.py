"""Tests for scripts/startup_measure.py, part 3c-3 (M2-43.5, #713): the delaying proxy as the second way for set P-RTT (after the emulator delay, M2-43.4).

Run: python3 -I scripts/test_startup_measure_prtt.py

Same fakes as test_startup_measure.py and test_startup_measure_sets.py (fake adb, fake emulator suite on loopback); the device here also
knows `adb emu network delay` and adds the delay to Fully drawn only when the delay would reach the traffic. The delaying proxy itself
is tested over real sockets on loopback.

Part 3d (M2-43.2) adds netem on the runner's loopback as the third way: the fake `tc` runner records every command and keeps what a real
one would leave behind (the qdisc), and the fake device grows Fully drawn only when the recorded netem delay would reach the traffic.
"""

import contextlib
import io
import json
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from collections.abc import Callable, Iterable, Sequence
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from types import SimpleNamespace
from typing import Any
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import startup_measure as sm  # noqa: E402  # justified: must follow the sys.path insert above
from test_startup_measure import PKG, Clock, FakeSuite  # noqa: E402  # justified: shared fakes, after the sys.path insert
from test_startup_measure_sets import AltDevice, Env  # noqa: E402  # justified: shared fakes, after the sys.path insert

APKS = {"base": "base.apk", "head": "head.apk"}


class FakeProxyState:
    """What a FakeProxy handle shows: `delay_ms` can be changed while it is up; every value it had is kept in `delays`."""

    def __init__(self, listen_port: int, host: str, port: int, delay_ms: int) -> None:
        self.listen_port, self.host, self.port = listen_port, host, port
        self.up, self.closed, self.delays = False, 0, [delay_ms]
        self._delay_ms = delay_ms

    @property
    def delay_ms(self) -> int:
        return self._delay_ms

    @delay_ms.setter
    def delay_ms(self, value: int) -> None:
        self._delay_ms = value
        self.delays.append(value)


class FakeProxy:
    """Stands in for DelayProxy: a context manager that is `up` between start and close."""

    def __init__(self, registry: list[FakeProxyState], fail_start: bool = False) -> None:
        self.registry = registry
        self.fail_start = fail_start

    def __call__(self, listen_port: int, host: str, port: int, delay_ms: int) -> contextlib.AbstractContextManager[Any]:
        proxy = FakeProxyState(listen_port, host, port, delay_ms)
        self.registry.append(proxy)
        fail = self.fail_start

        class Handle:
            def __enter__(self_inner) -> FakeProxyState:
                if fail:
                    raise OSError("address already in use")
                proxy.up = True
                return proxy

            def __exit__(self_inner, *exc: object) -> None:
                proxy.up = False
                proxy.closed += 1

        return Handle()


class FakeTc:
    """A fake `tc` runner: records every command and keeps the state a real one would leave on `lo`.
    mode: works, missing (the binary is not there), refused (the root qdisc add fails, as when one exists or without root), late (a
    later command fails), stuck (the delete fails), ignored (accepted, the delay never reaches the traffic)."""

    def __init__(self, mode: str = "works") -> None:
        self.mode = mode
        self.commands: list[list[str]] = []
        self.active = False
        self.qdiscs: list[int] = []  # the netem delays (ms) in place
        self.added: list[int] = []  # every netem delay (ms) ever added

    def __call__(self, args: list[str]) -> tuple[int, str]:
        self.commands.append(list(args))
        if self.mode == "missing":
            return 255, "[Errno 2] No such file or directory: 'tc'"
        if args[:2] == ["qdisc", "del"]:
            if self.mode == "stuck":
                return 2, "RTNETLINK answers: Operation not permitted"
            self.active, self.qdiscs = False, []
            return 0, ""
        if args[:2] == ["qdisc", "add"] and "root" in args:
            if self.mode == "refused":
                return 2, "RTNETLINK answers: File exists"
            self.active = True
            return 0, ""
        if self.mode == "late" and args[0] == "filter":
            return 2, "RTNETLINK answers: Invalid argument"
        if "netem" in args:
            self.qdiscs.append(int(args[args.index("delay") + 1].removesuffix("ms")))
            self.added.append(self.qdiscs[-1])
        return 0, ""

    @property
    def ms(self) -> int:
        """The round trip the traffic would wait: the sum of both directions' netem delays, only while the qdisc is in place."""
        return sum(self.qdiscs) if self.active and self.mode != "ignored" else 0

    def verbs(self) -> list[str]:
        return [" ".join(c[:2]) for c in self.commands]


class PrttDevice(AltDevice):
    """`emu`: works (the delay reaches the traffic), refused (non-zero exit), ko (exit 0, `KO:` text) or ignored (accepted, no effect)."""

    def __init__(
        self,
        suite: FakeSuite | None = None,
        emu: str = "works",
        proxies: Sequence[FakeProxyState] = (),
        reads: int = 2,
        silent_when_delayed: bool = False,
        broken_when_delayed: bool = False,
        via_proxy: bool = False,
        bypasses_proxy: bool = False,
        tc: FakeTc | None = None,
        **kwargs: Any,
    ) -> None:
        super().__init__(suite, **kwargs)
        self.via_proxy = via_proxy  # the APK is built with the proxy ports: it reaches the suite only through a listening proxy
        self.bypasses_proxy = bypasses_proxy  # the APK is built with the suite's own ports: a proxy never sees its traffic
        self.silent_when_delayed = silent_when_delayed  # no Fully drawn line while delayed
        self.broken_when_delayed = broken_when_delayed  # the app loses its home screen while delayed
        self.tc = tc  # the FakeTc whose netem delay reaches the traffic
        self.emu = emu
        self.emu_ms = 0
        self.emu_calls: list[str] = []
        self.proxies = proxies  # the registry FakeProxy fills
        self.reads = reads  # sequential round trips of the fake app

    def __call__(self, args: list[str]) -> tuple[int, str]:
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
        proxy_ms = [p.delay_ms for p in self.proxies if p.up and not self.bypasses_proxy]
        delay = max([self.emu_ms if self.emu == "works" else 0, self.tc.ms if self.tc else 0, *proxy_ms])
        self.extra_ms = delay * self.reads
        if delay and self.silent_when_delayed and "logcat -d" in " ".join(args):
            return 0, ""
        if delay and self.broken_when_delayed:
            self.owner_path = False
        return super().__call__(args)

    def known_email(self) -> bool:
        return (not self.via_proxy or any(p.up for p in self.proxies)) and super().known_email()


class NoButtonWhenDelayed(PrttDevice):
    """While a delay is on, the screen shows no tags."""

    def __call__(self, args: list[str]) -> tuple[int, str]:
        delayed = self.emu_ms or any(p.delay_ms for p in self.proxies)
        if delayed and "uiautomator dump" in " ".join(args):
            return 0, "<?xml version='1.0'?><hierarchy></hierarchy>"
        return super().__call__(args)


class EmuDelay(unittest.TestCase):
    def test_the_delay_is_set_for_the_body_and_reset_to_none_after(self) -> None:
        device = PrttDevice()
        with sm.emu_delay(sm.Adb(device), 100):
            self.assertEqual(device.emu_ms, 100)
        self.assertEqual(device.emu_calls, ["100", "none"])
        self.assertEqual(device.calls[0], ["emu", "network", "delay", "100"])

    def test_the_delay_is_reset_when_the_body_fails(self) -> None:
        device = PrttDevice()
        with self.assertRaises(sm.SetFailed), sm.emu_delay(sm.Adb(device), 100):
            raise sm.SetFailed("owner path")
        self.assertEqual(device.emu_calls, ["100", "none"])
        self.assertEqual(device.emu_ms, 0)

    def test_a_refused_command_is_unavailable_and_the_body_never_runs(self) -> None:
        device = PrttDevice(emu="refused")
        ran = []
        with self.assertRaises(sm.DelayUnavailable) as ctx, sm.emu_delay(sm.Adb(device), 100):
            ran.append(1)
        self.assertEqual(ran, [])
        self.assertIn("no emulators", str(ctx.exception))
        self.assertEqual(device.emu_calls[-1], "none")  # still put back

    def test_a_ko_answer_with_exit_0_is_unavailable_too(self) -> None:
        with self.assertRaises(sm.DelayUnavailable) as ctx, sm.emu_delay(sm.Adb(PrttDevice(emu="ko")), 100):
            pass
        self.assertIn("KO", str(ctx.exception))


class NetemDelay(unittest.TestCase):
    def run_netem(self, tc: FakeTc, ports: tuple[int, ...] = (9099, 8080), ms: int = 100, body: Callable[[], object] = lambda: None) -> None:
        with sm.netem_delay(tc, list(ports), ms):
            body()

    def test_a_root_prio_qdisc_with_a_netem_per_direction_and_filters_for_every_port_both_ways(self) -> None:
        tc = FakeTc()
        self.run_netem(tc)
        add, *rest = tc.commands
        self.assertEqual(add[:7], ["qdisc", "add", "dev", "lo", "root", "handle", "1:"])
        self.assertIn("prio", add)
        self.assertEqual(sorted(tc.added), [50, 50])
        filters = [" ".join(c) for c in rest if c[0] == "filter"]
        for port in (9099, 8080):
            self.assertEqual(sum(f"dport {port} 0xffff" in f for f in filters), 1)
            self.assertEqual(sum(f"sport {port} 0xffff" in f for f in filters), 1)
        self.assertEqual(len(filters), 4)  # nothing but the suite ports is matched
        self.assertTrue(all("dev lo" in f for f in filters))

    def test_everything_unfiltered_stays_in_a_band_without_delay(self) -> None:
        tc = FakeTc()
        self.run_netem(tc)
        self.assertIn("priomap " + " ".join(["0"] * 16), " ".join(tc.commands[0]))  # whatever no filter matches goes to band 1:1, a plain fifo
        self.assertTrue(all("netem" not in " ".join(c) or ("parent 1:2" in " ".join(c) or "parent 1:3" in " ".join(c)) for c in tc.commands))

    def test_the_two_directions_add_up_to_the_delay_also_when_odd(self) -> None:
        for ms in (1, 99, 100, 101):
            tc = FakeTc()
            self.run_netem(tc, ms=ms)
            self.assertEqual(sum(tc.added), ms)

    def test_the_qdisc_is_in_place_for_the_body_and_removed_after(self) -> None:
        tc = FakeTc()
        seen = []
        self.run_netem(tc, body=lambda: seen.append(tc.ms))
        self.assertEqual(seen, [100])
        self.assertFalse(tc.active)
        self.assertEqual(tc.commands[-1], ["qdisc", "del", "dev", "lo", "root"])

    def test_the_qdisc_is_removed_when_the_body_fails(self) -> None:
        tc = FakeTc()
        with self.assertRaises(sm.SetFailed):
            self.run_netem(tc, body=lambda: (_ for _ in ()).throw(sm.SetFailed("owner path")))
        self.assertFalse(tc.active)
        self.assertEqual(tc.verbs()[-1], "qdisc del")

    def test_a_missing_tc_is_unavailable_and_the_body_never_runs(self) -> None:
        tc = FakeTc("missing")
        ran = []
        with self.assertRaises(sm.DelayUnavailable) as ctx:
            self.run_netem(tc, body=lambda: ran.append(1))
        self.assertEqual(ran, [])
        self.assertIn("No such file", str(ctx.exception))
        self.assertEqual(tc.verbs(), ["qdisc add"])  # nothing was added, so nothing is removed

    def test_a_refused_root_qdisc_is_unavailable_and_a_qdisc_that_is_not_ours_is_never_deleted(self) -> None:
        tc = FakeTc("refused")
        with self.assertRaises(sm.DelayUnavailable) as ctx:
            self.run_netem(tc)
        self.assertIn("File exists", str(ctx.exception))
        self.assertNotIn("qdisc del", tc.verbs())

    def test_a_later_command_that_fails_removes_what_was_added_and_is_unavailable(self) -> None:
        tc = FakeTc("late")
        ran = []
        with self.assertRaises(sm.DelayUnavailable) as ctx:
            self.run_netem(tc, body=lambda: ran.append(1))
        self.assertEqual(ran, [])
        self.assertIn("Invalid argument", str(ctx.exception))
        self.assertFalse(tc.active)
        self.assertEqual(tc.verbs()[-1], "qdisc del")

    def test_no_ports_is_unavailable_before_any_command(self) -> None:
        tc = FakeTc()
        with self.assertRaises(sm.DelayUnavailable):
            self.run_netem(tc, ports=())
        self.assertEqual(tc.commands, [])

    def test_a_qdisc_that_cannot_be_removed_fails_the_run_loudly(self) -> None:
        tc = FakeTc("stuck")
        with self.assertRaises(sm.MeasureError) as ctx:
            self.run_netem(tc)
        self.assertNotIsInstance(ctx.exception, sm.DelayUnavailable)  # not a way that failed: the loopback stays delayed
        self.assertIn("lo", str(ctx.exception))
        self.assertIn("Operation not permitted", str(ctx.exception))

    def test_the_tc_runner_runs_the_command_and_a_missing_binary_is_255(self) -> None:
        rc, out = sm.tc_runner(["definitely-not-a-binary-xyz"])(["qdisc"])
        self.assertEqual(rc, 255)
        self.assertTrue(out)
        with mock.patch.object(subprocess, "run", return_value=SimpleNamespace(returncode=0, stdout="ok", stderr="")) as run:
            self.assertEqual(sm.tc_runner(["sudo", "-n", "tc"])(["qdisc", "show"]), (0, "ok"))
        self.assertEqual(run.call_args.args[0], ["sudo", "-n", "tc", "qdisc", "show"])


def figures(base: int | None, head: int | None) -> dict[str, Any]:
    def entry(median: int | None) -> dict[str, Any]:
        stats = None if median is None else {"median": median, "min": median, "max": median}
        return {"apk": "x", "runs": [], "summary": {"counted_runs": 9, "failed_runs": 0, "total_time_ms": stats, "fully_drawn_ms": stats}}

    return {"apks": {"base": entry(base), "head": entry(head)}}


class DelayCheck(unittest.TestCase):
    def test_growth_of_exactly_the_delay_times_the_reads_is_enough(self) -> None:
        ok, _ = sm.delay_took_effect(figures(800, 600), figures(1000, 800), 100, 2)
        self.assertTrue(ok)

    def test_one_millisecond_short_is_not_enough(self) -> None:
        ok, why = sm.delay_took_effect(figures(800, 600), figures(1000, 799), 100, 2)
        self.assertFalse(ok)
        self.assertIn("head", why)

    def test_every_apk_must_grow(self) -> None:
        ok, why = sm.delay_took_effect(figures(800, 600), figures(2000, 600), 100, 2)
        self.assertFalse(ok)
        self.assertIn("head", why)

    def test_no_growth_is_not_enough(self) -> None:
        self.assertFalse(sm.delay_took_effect(figures(800, 600), figures(800, 600), 100, 1)[0])

    def test_a_set_without_figures_is_no_proof(self) -> None:
        ok, why = sm.delay_took_effect(figures(800, 600), figures(None, None), 100, 1)
        self.assertFalse(ok)
        self.assertIn("no figures", why)
        self.assertFalse(sm.delay_took_effect(figures(None, 600), figures(2000, 2000), 100, 1)[0])

    def test_an_apk_missing_from_the_delayed_set_is_no_proof(self) -> None:
        delayed = figures(2000, 2000)
        del delayed["apks"]["head"]
        self.assertFalse(sm.delay_took_effect(figures(800, 600), delayed, 100, 1)[0])


def free_port() -> int:
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port: int = sock.getsockname()[1]
        return port


class Upstream:
    """A loopback server that records when each chunk arrived and answers every chunk with the same bytes."""

    def __init__(self) -> None:
        self.sock = socket.socket()
        self.sock.bind(("127.0.0.1", 0))
        self.sock.listen()
        self.port = self.sock.getsockname()[1]
        self.arrivals: list[float] = []
        threading.Thread(target=self._serve, daemon=True).start()

    def _serve(self) -> None:
        while True:
            try:
                conn, _ = self.sock.accept()
            except OSError:
                return
            threading.Thread(target=self._echo, args=(conn,), daemon=True).start()

    def _echo(self, conn: socket.socket) -> None:
        with conn:
            while True:
                data = conn.recv(4096)
                if not data:
                    return
                self.arrivals.append(time.monotonic())
                conn.sendall(data)

    def close(self) -> None:
        self.sock.close()


class Proxy(unittest.TestCase):
    def setUp(self) -> None:
        self.upstream = Upstream()
        self.addCleanup(self.upstream.close)

    def proxy(self, delay_ms: int = 200, port: int | None = None) -> sm.DelayProxy:
        proxy = sm.DelayProxy(0, "127.0.0.1", self.upstream.port if port is None else port, delay_ms)
        self.addCleanup(proxy.close)
        proxy.start()
        return proxy

    def connect(self, proxy: sm.DelayProxy) -> socket.socket:
        sock = socket.create_connection(("127.0.0.1", proxy.port), timeout=5)
        self.addCleanup(sock.close)
        return sock

    def test_bytes_go_both_ways_and_a_round_trip_waits_the_delay(self) -> None:
        sock = self.connect(self.proxy(200))
        started = time.monotonic()
        sock.sendall(b"ping")
        self.assertEqual(sock.recv(4), b"ping")
        self.assertGreaterEqual(time.monotonic() - started, 0.2 - 0.02)

    def test_each_direction_waits_half_the_delay(self) -> None:
        sock = self.connect(self.proxy(400))
        started = time.monotonic()
        sock.sendall(b"ping")
        sock.recv(4)
        arrival = self.upstream.arrivals[0] - started
        self.assertGreaterEqual(arrival, 0.2 - 0.02)  # the way there took half
        self.assertLess(arrival, 0.4)  # not the whole delay

    def test_chunks_are_delayed_together_not_one_after_another(self) -> None:
        sock = self.connect(self.proxy(200))
        started = time.monotonic()
        for _ in range(10):
            sock.sendall(b"x")
            time.sleep(0.01)
        received = b""
        while len(received) < 10:
            received += sock.recv(10)
        self.assertLess(time.monotonic() - started, 0.7)  # waiting 100 ms per chunk and direction in turn would take over 2 s

    def test_an_unreachable_upstream_closes_the_client(self) -> None:
        sock = self.connect(self.proxy(100, port=free_port()))
        with contextlib.suppress(OSError):
            sock.sendall(b"ping")
        with contextlib.suppress(ConnectionResetError):
            self.assertEqual(sock.recv(4), b"")

    def test_closing_stops_accepting_and_ends_open_connections(self) -> None:
        proxy = self.proxy(50)
        sock = self.connect(proxy)
        proxy.close()
        with self.assertRaises(OSError):
            socket.create_connection(("127.0.0.1", proxy.port), timeout=1)
        with contextlib.suppress(ConnectionResetError):
            self.assertEqual(sock.recv(4), b"")

    def test_the_delay_can_be_changed_while_it_runs(self) -> None:
        proxy = self.proxy(0)
        sock = self.connect(proxy)

        def round_trip() -> float:
            started = time.monotonic()
            sock.sendall(b"ping")
            sock.recv(4)
            return time.monotonic() - started

        self.assertLess(round_trip(), 0.1)  # a pass-through at 0 ms
        proxy.delay_ms = 300
        self.assertGreaterEqual(round_trip(), 0.3 - 0.02)
        proxy.delay_ms = 0
        self.assertLess(round_trip(), 0.1)

    def test_a_failed_bind_closes_the_listening_socket(self) -> None:
        taken = self.proxy(0)
        second = sm.DelayProxy(taken.port, "127.0.0.1", self.upstream.port, 0)
        with self.assertRaises(OSError):
            second.start()
        assert second.server is not None
        self.assertEqual(second.server.fileno(), -1)

    def test_it_is_a_context_manager_that_closes(self) -> None:
        with sm.DelayProxy(0, "127.0.0.1", self.upstream.port, 50) as proxy:
            port = proxy.port
            socket.create_connection(("127.0.0.1", port), timeout=1).close()
        with self.assertRaises(OSError):
            socket.create_connection(("127.0.0.1", port), timeout=1)


class PRtt(Env):
    def setUp(self) -> None:
        super().setUp()
        self.proxies: list[FakeProxyState] = []

    def delay(self, ms: int = 100, reads: int = 1, proxies: tuple[sm.Upstream, ...] = ((9199, "127.0.0.1", 9099),), fail_start: bool = False) -> sm.Delay:
        return sm.Delay(ms, reads, list(proxies), proxy_factory=FakeProxy(self.proxies, fail_start))

    def run_sets(self, device: PrttDevice, delay: sm.Delay | None, sets: tuple[str, ...] = ("P", "P-RTT")) -> dict[str, Any]:
        return sm.run_sets(sm.Adb(device), self.emu, APKS, PKG, list(sets), 3, self.clock.sleep, self.clock.time, delay=delay)

    def entry(self, result: dict[str, Any], name: str) -> dict[str, Any]:
        found: dict[str, Any] = next(s for s in result["sets"] if s["set"] == name)
        return found

    def test_the_emulator_delay_is_tried_first_and_named(self) -> None:
        device = PrttDevice(self.suite, proxies=self.proxies)
        result = self.run_sets(device, self.delay())
        rtt = self.entry(result, "P-RTT")
        self.assertEqual(rtt["delay_method"], "emu")
        self.assertEqual(rtt["delay_ms"], 100)
        self.assertEqual(rtt["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 600 + 200)
        self.assertEqual(result["dropped"], [])
        self.assertEqual([p.delays for p in self.proxies], [[0]])  # the proxy ran as a pass-through, never delaying
        json.dumps(result)

    def test_the_delay_is_reset_after_the_set(self) -> None:
        device = PrttDevice(self.suite, proxies=self.proxies)
        self.run_sets(device, self.delay())
        self.assertEqual(device.emu_calls, ["100", "none"])

    def test_the_delay_is_reset_when_the_set_fails(self) -> None:
        device = PrttDevice(self.suite, proxies=self.proxies, broken_when_delayed=True)
        with self.assertRaises(sm.SetFailed):
            self.run_sets(device, self.delay())
        self.assertEqual(device.emu_ms, 0)
        self.assertEqual(device.emu_calls[-1], "none")

    def test_p_is_measured_without_a_delay(self) -> None:
        device = PrttDevice(self.suite, proxies=self.proxies)
        result = self.run_sets(device, self.delay(), sets=("P-RTT", "P"))
        self.assertEqual(self.entry(result, "P")["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 600)
        self.assertEqual([s["set"] for s in result["sets"]], ["P", "P-RTT"])  # P-RTT after the sets it is checked against

    # trace: M2-124
    def test_a_failure_while_delayed_names_the_way_of_the_delay(self) -> None:
        for emu, way in (("works", "emu"), ("refused", "proxy")):
            with self.subTest(way=way):
                self.proxies.clear()
                with self.assertRaises(sm.MeasureError) as ctx:
                    self.run_sets(NoButtonWhenDelayed(self.suite, emu=emu, proxies=self.proxies), self.delay())
                expected = f"set P-RTT ({way} delay 100 ms), base APK (base.apk): no node tagged 'signin_email_button'"
                self.assertTrue(str(ctx.exception).startswith(expected), str(ctx.exception))

    def test_a_refused_emulator_command_falls_to_the_proxy(self) -> None:
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies)
        result = self.run_sets(device, self.delay())
        rtt = self.entry(result, "P-RTT")
        self.assertEqual(rtt["delay_method"], "proxy")
        self.assertEqual(rtt["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 800)
        self.assertEqual(result["dropped"], [])

    def test_an_emulator_delay_that_does_not_reach_the_traffic_falls_to_the_proxy(self) -> None:
        device = PrttDevice(self.suite, emu="ignored", proxies=self.proxies)
        result = self.run_sets(device, self.delay())
        self.assertEqual(self.entry(result, "P-RTT")["delay_method"], "proxy")
        self.assertEqual(device.emu_calls, ["100", "none"])  # tried, then put back before the proxy

    def test_the_proxy_is_pointed_at_the_suite_and_closed_after(self) -> None:
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies)
        self.run_sets(device, self.delay(proxies=((9199, "127.0.0.1", 9099), (9180, "127.0.0.1", 8080))))
        self.assertEqual([(p.listen_port, p.host, p.port) for p in self.proxies], [(9199, "127.0.0.1", 9099), (9180, "127.0.0.1", 8080)])
        self.assertTrue(all(not p.up and p.closed == 1 and p.delay_ms == 0 for p in self.proxies))

    def test_an_apk_built_with_the_proxy_ports_passes_p_and_p_rtt_goes_through_the_proxy(self) -> None:
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies, via_proxy=True)
        result = self.run_sets(device, self.delay())
        self.assertEqual(self.entry(result, "P")["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 600)  # through the pass-through proxy
        rtt = self.entry(result, "P-RTT")
        self.assertEqual(rtt["delay_method"], "proxy")
        self.assertEqual(rtt["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 800)
        self.assertEqual([p.delays for p in self.proxies], [[0, 100, 0]])  # pass-through, delayed for the proxy way only, put back

    def test_the_proxies_run_for_the_whole_run_and_start_once(self) -> None:
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies, via_proxy=True)
        result = self.run_sets(device, self.delay(), sets=("P", "O", "P-RTT"))
        self.assertEqual([s["set"] for s in result["sets"]], ["P", "O", "P-RTT"])
        self.assertEqual(len(self.proxies), 1)
        self.assertTrue(all(not p.up and p.closed == 1 for p in self.proxies))

    def test_with_the_emulator_delay_the_proxies_stay_pass_through(self) -> None:
        device = PrttDevice(self.suite, proxies=self.proxies, via_proxy=True)
        result = self.run_sets(device, self.delay())
        self.assertEqual(self.entry(result, "P-RTT")["delay_method"], "emu")
        self.assertEqual([p.delays for p in self.proxies], [[0]])

    def test_an_apk_with_the_suite_ports_is_not_delayed_by_the_proxy_and_p_rtt_is_dropped(self) -> None:
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies, bypasses_proxy=True)
        result = self.run_sets(device, self.delay())
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertIn("proxy: the delay did not reach the traffic", result["dropped"][0]["reason"])

    def test_the_proxy_is_closed_when_the_set_fails(self) -> None:
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies, broken_when_delayed=True)
        with self.assertRaises(sm.SetFailed):
            self.run_sets(device, self.delay())
        self.assertTrue(self.proxies)
        self.assertTrue(all(not p.up and p.closed == 1 and p.delay_ms == 0 for p in self.proxies))

    def test_a_proxy_that_cannot_listen_fails_the_run_at_once_naming_the_reason(self) -> None:
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies, via_proxy=True)  # the APK reaches the suite only through the proxies
        with self.assertRaises(sm.MeasureError) as ctx:
            self.run_sets(device, self.delay(fail_start=True))
        self.assertIn("the proxies could not listen", str(ctx.exception))
        self.assertIn("address already in use", str(ctx.exception))
        self.assertEqual(device.installs, [])  # nothing was measured, so no sign-in failure hides the reason
        self.assertTrue(all(not p.up for p in self.proxies))

    def test_neither_method_reaching_the_traffic_drops_p_rtt_with_both_reasons(self) -> None:
        device = PrttDevice(self.suite, emu="ignored", proxies=self.proxies, reads=0)
        result = self.run_sets(device, self.delay())
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])  # never kept
        dropped = result["dropped"]
        self.assertEqual([d["set"] for d in dropped], ["P-RTT"])
        self.assertIn("emu", dropped[0]["reason"])
        self.assertIn("proxy", dropped[0]["reason"])
        self.assertTrue(all(not p.up for p in self.proxies))
        self.assertEqual(device.emu_calls[-1], "none")

    def test_without_proxy_ports_a_failing_emulator_delay_drops_p_rtt(self) -> None:
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies)
        result = self.run_sets(device, self.delay(proxies=()))
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertIn("no proxy ports", result["dropped"][0]["reason"])

    def test_more_sequential_reads_need_more_growth(self) -> None:
        device = PrttDevice(self.suite, proxies=self.proxies, reads=2)  # grows by 200
        result = self.run_sets(device, self.delay(ms=100, reads=3, proxies=()))
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertIn("base", result["dropped"][0]["reason"])
        self.assertIn("head", result["dropped"][0]["reason"])

    def test_a_set_without_figures_under_the_delay_is_dropped(self) -> None:
        device = PrttDevice(self.suite, proxies=self.proxies, silent_when_delayed=True)
        result = self.run_sets(device, self.delay(proxies=()))
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertIn("no figures", result["dropped"][0]["reason"])

    def netem_delay(self, tc: FakeTc, ms: int = 100, reads: int = 1, proxies: tuple[sm.Upstream, ...] = (), ports: tuple[int, ...] = (9099, 8080)) -> sm.Delay:
        delay = self.delay(ms, reads, proxies)
        delay.tc, delay.netem_ports = tc, list(ports)
        return delay

    def test_netem_is_the_third_way_after_the_emulator_delay_and_the_proxy(self) -> None:
        tc = FakeTc()
        device = PrttDevice(self.suite, emu="refused", proxies=self.proxies, bypasses_proxy=True, tc=tc)
        result = self.run_sets(device, self.netem_delay(tc, proxies=((9199, "127.0.0.1", 9099),)))
        rtt = self.entry(result, "P-RTT")
        self.assertEqual(rtt["delay_method"], "netem")
        self.assertEqual(rtt["delay_ms"], 100)
        self.assertEqual(rtt["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 800)
        self.assertEqual(result["dropped"], [])
        self.assertFalse(tc.active)
        self.assertEqual(device.emu_calls, ["100", "none"])  # the first way was tried and put back before the third
        json.dumps(result)

    def test_netem_alone_is_enough_without_proxy_ports(self) -> None:
        tc = FakeTc()
        device = PrttDevice(self.suite, emu="refused", tc=tc)
        result = self.run_sets(device, self.netem_delay(tc))
        self.assertEqual(self.entry(result, "P-RTT")["delay_method"], "netem")

    def test_netem_is_not_tried_when_an_earlier_way_reaches_the_traffic(self) -> None:
        tc = FakeTc()
        result = self.run_sets(PrttDevice(self.suite, tc=tc), self.netem_delay(tc))
        self.assertEqual(self.entry(result, "P-RTT")["delay_method"], "emu")
        self.assertEqual(tc.commands, [])

    def test_netem_shapes_the_given_ports_only_and_p_is_measured_without_it(self) -> None:
        tc = FakeTc()
        device = PrttDevice(self.suite, emu="refused", tc=tc)
        result = self.run_sets(device, self.netem_delay(tc, ports=(9199, 9180)), sets=("P-RTT", "P"))
        self.assertEqual(self.entry(result, "P")["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 600)
        text = " ".join(" ".join(c) for c in tc.commands if c[0] == "filter")
        self.assertIn("dport 9199", text)
        self.assertIn("sport 9180", text)
        self.assertNotIn("9099", text)

    def test_the_qdisc_is_removed_when_the_set_fails_and_the_failure_propagates(self) -> None:
        tc = FakeTc()
        device = PrttDevice(self.suite, emu="refused", tc=tc, broken_when_delayed=True)
        with self.assertRaises(sm.SetFailed):
            self.run_sets(device, self.netem_delay(tc))
        self.assertFalse(tc.active)
        self.assertEqual(tc.verbs()[-1], "qdisc del")

    def test_a_missing_tc_drops_p_rtt_with_every_reason(self) -> None:
        tc = FakeTc("missing")
        result = self.run_sets(PrttDevice(self.suite, emu="refused", tc=tc), self.netem_delay(tc))
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        reason = result["dropped"][0]["reason"]
        self.assertIn("emu:", reason)
        self.assertIn("netem: tc", reason)
        self.assertIn("No such file", reason)

    def test_a_refused_tc_drops_p_rtt_and_deletes_nothing(self) -> None:
        tc = FakeTc("refused")
        result = self.run_sets(PrttDevice(self.suite, emu="refused", tc=tc), self.netem_delay(tc))
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertIn("File exists", result["dropped"][0]["reason"])
        self.assertNotIn("qdisc del", tc.verbs())

    def test_a_netem_delay_that_does_not_reach_the_traffic_is_dropped_never_kept_and_removed(self) -> None:
        tc = FakeTc("ignored")
        result = self.run_sets(PrttDevice(self.suite, emu="refused", tc=tc), self.netem_delay(tc))
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertIn("netem: the delay did not reach the traffic", result["dropped"][0]["reason"])
        self.assertFalse(tc.active)

    def test_all_three_failing_name_all_three_reasons(self) -> None:
        tc = FakeTc("ignored")
        device = PrttDevice(self.suite, emu="ignored", proxies=self.proxies, bypasses_proxy=True, tc=tc)
        result = self.run_sets(device, self.netem_delay(tc, proxies=((9199, "127.0.0.1", 9099),)))
        reason = result["dropped"][0]["reason"]
        for way in ("emu:", "proxy:", "netem:"):
            self.assertIn(way, reason)

    def test_without_a_tc_command_netem_is_not_tried_and_the_reason_says_so(self) -> None:
        result = self.run_sets(PrttDevice(self.suite, emu="refused"), self.delay(proxies=()))
        self.assertIn("netem: not tried", result["dropped"][0]["reason"])

    def test_p_rtt_needs_p(self) -> None:
        with self.assertRaises(sm.MeasureError) as ctx:
            self.run_sets(PrttDevice(self.suite, proxies=self.proxies), self.delay(), sets=("P-RTT",))
        self.assertIn("P-RTT needs set P", str(ctx.exception))

    def test_no_delay_given_is_refused(self) -> None:
        with self.assertRaises(sm.MeasureError):
            self.run_sets(PrttDevice(self.suite, proxies=self.proxies), None)

    def test_other_sets_need_no_delay(self) -> None:
        result = self.run_sets(PrttDevice(self.suite, proxies=self.proxies), None, sets=("P", "O"))
        self.assertEqual(result["dropped"], [])


class Table(unittest.TestCase):
    def result(self, dropped: Iterable[dict[str, str]] = ()) -> dict[str, Any]:
        return {
            "sets": [
                dict(figures(1000, 800), set="P"),
                dict(figures(1200, 1000), set="P-RTT", delay_method="proxy", delay_ms=100),
                dict(figures(1200, 1000), set="P-RTT", delay_method="emu", delay_ms=250),
            ],
            "dropped": list(dropped),
        }

    def test_the_row_names_the_delay_method_and_the_delay(self) -> None:
        lines = sm.markdown_table(self.result()).splitlines()
        self.assertTrue(any(line.startswith("| P-RTT (proxy delay 100 ms) | base |") for line in lines))
        self.assertTrue(any(line.startswith("| P-RTT (emu delay 250 ms) | head |") for line in lines))
        self.assertTrue(any(line.startswith("| P | base |") for line in lines))

    def test_a_dropped_set_is_named_with_its_reason_under_the_table(self) -> None:
        text = sm.markdown_table(self.result([{"set": "P-RTT", "reason": "emu: refused; proxy: no proxy ports"}]))
        last = text.rstrip("\n").splitlines()[-1]
        self.assertEqual(last, "P-RTT dropped: emu: refused; proxy: no proxy ports")

    def test_nothing_dropped_adds_no_line(self) -> None:
        self.assertNotIn("dropped", sm.markdown_table(self.result()))


class Cli(unittest.TestCase):
    def refused(self, *argv: str) -> None:
        with self.assertRaises(SystemExit), redirect_stderr(io.StringIO()):
            sm.parse_args(list(argv))

    def test_p_rtt_defaults(self) -> None:
        args = sm.parse_args(["--apk", "h", "--sets", "P,P-RTT"])
        self.assertEqual(args.sets, ["P", "P-RTT"])
        self.assertGreater(args.delay_ms, 0)
        self.assertEqual(args.sequential_reads, 1)
        self.assertEqual(args.proxies, [])

    def test_p_rtt_needs_p(self) -> None:
        self.refused("--apk", "h", "--sets", "P-RTT")
        self.refused("--apk", "h", "--sets", "O,P-RTT")

    def test_the_delay_must_be_positive(self) -> None:
        self.refused("--apk", "h", "--delay-ms", "0")
        self.refused("--apk", "h", "--delay-ms", "-5")

    def test_the_sequential_reads_must_be_positive(self) -> None:
        self.refused("--apk", "h", "--sequential-reads", "0")

    def test_proxy_ports_come_as_a_pair(self) -> None:
        self.refused("--apk", "h", "--proxy-auth-port", "9199")
        self.refused("--apk", "h", "--proxy-firestore-port", "9180")

    def test_proxy_ports_must_be_valid_and_distinct_from_each_other_and_the_suite(self) -> None:
        self.refused("--apk", "h", "--proxy-auth-port", "0", "--proxy-firestore-port", "9180")
        self.refused("--apk", "h", "--proxy-auth-port", "70000", "--proxy-firestore-port", "9180")
        self.refused("--apk", "h", "--proxy-auth-port", "9199", "--proxy-firestore-port", "9199")
        self.refused("--apk", "h", "--proxy-auth-port", "9099", "--proxy-firestore-port", "9180")  # the suite's own Auth port
        self.refused("--apk", "h", "--proxy-auth-port", "9199", "--proxy-firestore-port", "8080")  # the suite's own Firestore port

    def test_a_suite_url_without_a_port_or_with_a_port_out_of_range_is_refused_with_the_proxy_ports(self) -> None:
        ports = ["--proxy-auth-port", "9199", "--proxy-firestore-port", "9180"]
        self.refused("--apk", "h", "--auth-url", "http://127.0.0.1", *ports)
        self.refused("--apk", "h", "--firestore-url", "http://127.0.0.1", *ports)
        self.refused("--apk", "h", "--auth-url", "http://127.0.0.1:99999", *ports)

    def test_a_proxy_pair_points_at_the_suite_urls(self) -> None:
        urls = ["--auth-url", "http://127.0.0.1:9000", "--firestore-url", "http://localhost:8000"]
        args = sm.parse_args(["--apk", "h", *urls, "--proxy-auth-port", "9199", "--proxy-firestore-port", "9180"])
        self.assertEqual(args.proxies, [(9199, "127.0.0.1", 9000), (9180, "localhost", 8000)])

    def test_netem_defaults_to_tc_on_the_suite_ports(self) -> None:
        args = sm.parse_args(["--apk", "h", "--auth-url", "http://127.0.0.1:9000", "--firestore-url", "http://127.0.0.1:8000"])
        self.assertEqual(args.tc_command, ["tc"])
        self.assertEqual(args.netem_ports, [9000, 8000])

    def test_netem_shapes_the_proxy_ports_when_the_apk_is_pointed_at_them(self) -> None:
        args = sm.parse_args(["--apk", "h", "--proxy-auth-port", "9199", "--proxy-firestore-port", "9180"])
        self.assertEqual(args.netem_ports, [9199, 9180])

    def test_tc_takes_a_command_with_arguments_and_no_netem_turns_it_off(self) -> None:
        self.assertEqual(sm.parse_args(["--apk", "h", "--tc", "sudo -n tc"]).tc_command, ["sudo", "-n", "tc"])
        self.assertEqual(sm.parse_args(["--apk", "h", "--no-netem"]).tc_command, [])

    def test_an_empty_tc_command_or_tc_with_no_netem_is_refused(self) -> None:
        self.refused("--apk", "h", "--tc", "")
        self.refused("--apk", "h", "--tc", "sudo", "--no-netem")

    def test_netem_is_refused_with_phone(self) -> None:
        self.refused("--phone", "--tc", "sudo tc")

    def test_a_suite_url_without_a_port_gives_no_netem_ports_without_refusing(self) -> None:
        self.assertEqual(sm.parse_args(["--apk", "h", "--auth-url", "http://127.0.0.1", "--firestore-url", "http://127.0.0.1"]).netem_ports, [])

    def test_an_apk_is_required(self) -> None:
        self.refused("--sets", "P")


class Entry(unittest.TestCase):
    def setUp(self) -> None:
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.clock = Clock()
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.proxies: list[FakeProxyState] = []

    def main(self, device: PrttDevice, *argv: str) -> tuple[int, str]:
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

    def paths(self) -> tuple[Path, Path]:
        return Path(self.tmp.name) / "figures.json", Path(self.tmp.name) / "table.md"

    def test_p_and_p_rtt_with_the_table_naming_the_method(self) -> None:
        out, table = self.paths()
        argv = ["--apk", "head.apk", "--base-apk", "base.apk", "--sets", "P,P-RTT", "--runs", "3", "--delay-ms", "100"]
        argv += ["--out", str(out), "--table", str(table)]
        code, _ = self.main(PrttDevice(self.suite, proxies=self.proxies), *argv)
        self.assertEqual(code, 0)
        data = json.loads(out.read_text())
        self.assertEqual([s["set"] for s in data["sets"]], ["P", "P-RTT"])
        self.assertEqual(data["sets"][1]["delay_method"], "emu")
        self.assertIn("| P-RTT (emu delay 100 ms) | base |", table.read_text())

    def test_a_dropped_p_rtt_still_exits_0_with_the_reason_in_both_outputs(self) -> None:
        out, table = self.paths()
        argv = ["--apk", "head.apk", "--sets", "P,P-RTT", "--runs", "3", "--out", str(out), "--table", str(table)]
        code, _ = self.main(PrttDevice(self.suite, emu="refused", proxies=self.proxies), *argv)
        self.assertEqual(code, 0)
        data = json.loads(out.read_text())
        self.assertEqual([s["set"] for s in data["sets"]], ["P"])
        self.assertEqual(data["dropped"][0]["set"], "P-RTT")
        self.assertIn("P-RTT dropped: ", table.read_text())

    def test_the_proxy_ports_reach_the_proxy(self) -> None:
        argv = ["--apk", "head.apk", "--sets", "P,P-RTT", "--runs", "3", "--proxy-auth-port", "9199", "--proxy-firestore-port", "9180"]
        self.main(PrttDevice(self.suite, emu="refused", proxies=self.proxies), *argv)
        self.assertEqual([p.listen_port for p in self.proxies], [9199, 9180])

    def test_netem_runs_through_the_tc_runner_with_the_given_command(self) -> None:
        tc = FakeTc()
        seen = []

        def runner(command: list[str]) -> FakeTc:
            seen.append(command)
            return tc

        with mock.patch.object(sm, "tc_runner", runner):
            out, _ = self.paths()
            argv = ["--apk", "head.apk", "--sets", "P,P-RTT", "--runs", "3", "--tc", "sudo -n tc", "--out", str(out)]
            code, _ = self.main(PrttDevice(self.suite, emu="refused", tc=tc), *argv)
        self.assertEqual(code, 0)
        self.assertEqual(seen, [["sudo", "-n", "tc"]])
        self.assertEqual(json.loads(out.read_text())["sets"][1]["delay_method"], "netem")
        self.assertFalse(tc.active)

    def test_no_netem_never_calls_tc(self) -> None:
        with mock.patch.object(sm, "tc_runner", side_effect=AssertionError("tc must not be touched")):
            out, _ = self.paths()
            argv = ["--apk", "head.apk", "--sets", "P,P-RTT", "--runs", "3", "--no-netem", "--out", str(out)]
            code, _ = self.main(PrttDevice(self.suite, emu="refused"), *argv)
        self.assertEqual(code, 0)
        self.assertIn("netem: not tried", json.loads(out.read_text())["dropped"][0]["reason"])

    def test_a_failed_set_exits_1_and_writes_no_figures(self) -> None:
        out, table = self.paths()
        argv = ["--apk", "head.apk", "--sets", "P,P-RTT", "--runs", "3", "--out", str(out), "--table", str(table)]
        code, err = self.main(PrttDevice(self.suite, proxies=self.proxies, fast_apks=("head.apk",)), *argv)
        self.assertEqual(code, 1)
        self.assertIn("owner path", err)
        self.assertFalse(out.exists())
        self.assertFalse(table.exists())


if __name__ == "__main__":
    unittest.main()
