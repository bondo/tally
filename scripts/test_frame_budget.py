"""Tests for scripts/frame_budget.py (M2-63, M2.md section 7 F15): the frame-time budget for scrolling the 2,000-item list.

Run: python3 -I scripts/test_frame_budget.py

Part 1 (M2-63.1): the pure parts, over recorded-shape framestats dumps: the parser, the percentiles, the F15 budget verdict, the table and the
exit code. The budget cases are the row's negatives: a run over the ceiling, a 21 % regression, a dump with no frames (an error, never a pass).
M2-63: the device parts, with no device and no Firebase: a fake adb that keeps a 120-frame framestats ring buffer like the real one, and a
mocked emulator suite (seeding, the scroll, the CLI); the list not opened (its tag absent) is an error.
"""

# trace: M2-63.1
# trace: M2-63

import contextlib
import io
import json
import random
import sys
import tempfile
import unittest
from collections.abc import Callable
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from typing import Any
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import frame_budget as fb  # noqa: E402  # justified: must follow the sys.path insert above
import startup_measure as sm  # noqa: E402  # justified: must follow the sys.path insert above
from test_startup_measure import PKG, Clock  # noqa: E402  # justified: shared fake clock, after the sys.path insert

HEADER = (
    "Flags,FrameTimelineVsyncId,IntendedVsync,Vsync,InputEventId,HandleInputStart,AnimationStart,PerformTraversalsStart,DrawStart,"
    "FrameDeadline,FrameInterval,FrameStartTime,SyncQueued,SyncStart,IssueDrawCommandsStart,SwapBuffers,FrameCompleted,"
    "DequeueBufferDuration,QueueBufferDuration,GpuCompleted,SwapBuffersCompleted,DisplayPresentTime,CommandSubmissionCompleted,"
)
VSYNC = 16_666_667


def row(index: int, duration_ns: int, flags: int = 0, completed: int | None = None) -> str:
    """One framestats row in the real column order, with the columns the parser reads set and the rest zero."""
    start = 1_000_000_000 + index * VSYNC
    cells = {"Flags": flags, "IntendedVsync": start, "FrameDeadline": start + VSYNC, "FrameCompleted": start + duration_ns if completed is None else completed}
    return "".join(f"{cells.get(name, 0)}," for name in HEADER.split(",") if name)


def dump_without_deadline(durations_ns: list[int]) -> str:
    """A dump of an Android without the FrameDeadline column: janky then falls back to the 60 Hz frame."""
    names = [name for name in HEADER.split(",") if name and name != "FrameDeadline"]
    rows = []
    for index, duration in enumerate(durations_ns):
        start = 1_000_000_000 + index * VSYNC
        cells = {"Flags": 0, "IntendedVsync": start, "FrameCompleted": start + duration}
        rows.append("".join(f"{cells.get(name, 0)}," for name in names))
    return "---PROFILEDATA---\n" + ",".join(names) + ",\n" + "\n".join(rows) + "\n---PROFILEDATA---\n"


def dump(rows: list[str], blocks: int = 1) -> str:
    body = "\n".join([HEADER, *rows])
    return "Applications Graphics Acceleration Info:\n" + ("---PROFILEDATA---\n" + body + "\n---PROFILEDATA---\n\n") * blocks + "View hierarchy:\n"


class Parse(unittest.TestCase):
    def test_a_finished_frame_is_its_completion_minus_its_intended_vsync(self) -> None:
        frames = fb.parse_framestats(dump([row(0, 9_000_000), row(1, 20_000_000)]))
        self.assertEqual([(f.duration_ns, f.janky) for f in frames], [(9_000_000, False), (20_000_000, True)])

    def test_a_flagged_frame_and_an_unfinished_one_are_skipped(self) -> None:
        frames = fb.parse_framestats(dump([row(0, 9_000_000, flags=1), row(1, 0, completed=2**63 - 1), row(2, 8_000_000)]))
        self.assertEqual([f.duration_ns for f in frames], [8_000_000])

    def test_any_nonzero_flag_skips_the_frame(self) -> None:
        frames = fb.parse_framestats(dump([row(0, 9_000_000, flags=2), row(1, 9_000_000, flags=4), row(2, 9_000_000, flags=0)]))
        self.assertEqual(len(frames), 1)

    def test_a_frame_completed_at_or_before_its_start_is_skipped(self) -> None:
        frames = fb.parse_framestats(dump([row(0, 0, completed=0), row(1, 0), row(2, 5_000_000)]))
        self.assertEqual([f.duration_ns for f in frames], [5_000_000])

    def test_without_a_deadline_column_a_frame_over_the_60_hz_interval_is_janky(self) -> None:
        frames = fb.parse_framestats(dump_without_deadline([17_000_000, 16_000_000]))
        self.assertEqual([(f.duration_ns, f.janky) for f in frames], [(17_000_000, True), (16_000_000, False)])

    def test_a_non_numeric_cell_is_a_measure_error_not_a_crash(self) -> None:
        with self.assertRaises(sm.MeasureError):
            fb.parse_framestats(dump([row(0, 5_000_000).replace("0,", "abc,", 1)]))

    def test_every_window_block_counts(self) -> None:
        self.assertEqual(len(fb.parse_framestats(dump([row(0, 5_000_000), row(1, 5_000_000)], blocks=2))), 4)

    def test_a_dump_without_frames_parses_to_none(self) -> None:
        self.assertEqual(fb.parse_framestats(dump([])), [])
        self.assertEqual(fb.parse_framestats("no profile data at all"), [])

    def test_a_header_without_the_needed_columns_is_an_error(self) -> None:
        with self.assertRaises(sm.MeasureError):
            fb.parse_framestats("---PROFILEDATA---\nFlags,Foo,\n0,1,\n---PROFILEDATA---\n")

    def test_a_short_row_is_an_error_never_a_guess(self) -> None:
        with self.assertRaises(sm.MeasureError):
            fb.parse_framestats(dump(["0,1,2,"]))


class Stats(unittest.TestCase):
    def test_nearest_rank_percentiles(self) -> None:
        values = list(range(1, 101))
        self.assertEqual([fb.percentile(values, p) for p in (50, 90, 95, 100)], [50, 90, 95, 100])
        self.assertEqual(fb.percentile([7], 90), 7)

    def test_percentiles_are_members_in_order_for_any_list(self) -> None:  # property test, fixed seed
        rng = random.Random(63)
        for _ in range(200):
            values = sorted(rng.randrange(1, 10**9) for _ in range(rng.randrange(1, 300)))
            p50, p90, p95 = (fb.percentile(values, p) for p in (50, 90, 95))
            self.assertTrue(p50 <= p90 <= p95 <= values[-1] and {p50, p90, p95} <= set(values))

    def test_figures_are_whole_microseconds_and_count_the_janky_frames(self) -> None:
        frames = fb.parse_framestats(dump([row(i, (i + 1) * 1_000_000) for i in range(100)]))
        stats = fb.frame_stats(frames)
        self.assertEqual((stats["frames"], stats["p50_us"], stats["p90_us"], stats["p95_us"]), (100, 50_000, 90_000, 95_000))
        self.assertEqual(stats["janky"], 100 - 16)  # frames of 17 ms and up miss the 16.67 ms deadline

    def test_no_frames_is_an_error(self) -> None:
        with self.assertRaises(sm.MeasureError):
            fb.frame_stats([])


def stats(p90_ms: int, frames: int = 1000, janky: int = 0) -> dict[str, int]:
    return {"frames": frames, "janky": janky, "p50_us": 1000, "p90_us": p90_ms * 1000, "p95_us": p90_ms * 1000}


class Budget(unittest.TestCase):
    def problems(self, head: dict[str, int], base: dict[str, int] | None = None, ceiling_ms: int = 100) -> list[str]:
        return fb.budget_problems(head, base, ceiling_ms * 1000)

    def test_within_the_budget_passes(self) -> None:
        self.assertEqual(self.problems(stats(40, janky=50), stats(40, janky=50)), [])

    def test_a_head_over_the_ceiling_fails_even_with_no_regression(self) -> None:
        self.assertTrue(any("ceiling" in p for p in self.problems(stats(101), stats(101))))
        self.assertEqual(self.problems(stats(100), stats(100)), [])  # at the ceiling is within it

    def test_a_21_percent_regression_fails_and_20_passes(self) -> None:
        self.assertTrue(any("20 %" in p for p in self.problems(stats(121), stats(100), ceiling_ms=500)))
        self.assertEqual(self.problems(stats(120), stats(100), ceiling_ms=500), [])

    def test_more_than_10_points_of_extra_janky_frames_fails(self) -> None:
        base = stats(40, frames=1000, janky=100)
        self.assertTrue(any("points" in p for p in self.problems(stats(40, frames=1000, janky=201), base)))
        self.assertEqual(self.problems(stats(40, frames=1000, janky=200), base), [])

    def test_the_janky_share_compares_shares_not_counts(self) -> None:
        self.assertEqual(self.problems(stats(40, frames=4000, janky=800), stats(40, frames=1000, janky=100)), [])  # 20 % against 10 %

    def test_without_a_base_only_the_ceiling_applies(self) -> None:
        self.assertEqual(self.problems(stats(99, janky=900)), [])
        self.assertTrue(self.problems(stats(101)))

    def test_every_problem_is_reported_not_only_the_first(self) -> None:
        self.assertEqual(len(self.problems(stats(300, janky=900), stats(100), ceiling_ms=200)), 3)


class Report(unittest.TestCase):
    def result(self, head: dict[str, int], base: dict[str, int] | None = None) -> dict[str, dict[str, Any]]:
        return {"base": {"stats": base}, "head": {"stats": head}} if base else {"head": {"stats": head}}

    def test_the_table_has_a_row_per_apk_and_the_verdict(self) -> None:
        table = fb.markdown_table(self.result(stats(40, janky=50), stats(30)), [])
        self.assertIn("| base | 1000 | 1.0 | 30.0 | 30.0 | 0.0 |", table)
        self.assertIn("| head | 1000 | 1.0 | 40.0 | 40.0 | 5.0 |", table)
        self.assertIn("Within the budget", table)
        self.assertIn("Over the budget: the ceiling", fb.markdown_table(self.result(stats(40)), ["the ceiling"]))

    def test_the_exit_code_is_2_over_the_budget_with_the_figures_written_first(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out, table = Path(tmp, "frames.json"), Path(tmp, "table.md")
            table.write_text("startup table\n")
            with redirect_stderr(io.StringIO()) as err:
                code = fb.finish(self.result(stats(1500), stats(1400)), fb.CEILING_MS, str(out), str(table))
            self.assertEqual(code, 2)
            self.assertIn("ceiling", err.getvalue())
            self.assertEqual(json.loads(out.read_text())["problems"][0][:4], "head")
            self.assertTrue(table.read_text().startswith("startup table\n"))  # appended below the startup figures
            self.assertIn("Over the budget", table.read_text())
            self.assertEqual(fb.finish(self.result(stats(40), stats(40)), fb.CEILING_MS, str(out), str(table)), 0)

    def test_the_table_is_printed_to_the_log_too_so_the_figures_can_be_read_without_the_artifact(self) -> None:
        with redirect_stdout(io.StringIO()) as out:
            fb.finish(self.result(stats(40), stats(30)), fb.CEILING_MS, None, None)
        self.assertIn("| head | 1000 | 1.0 | 40.0 | 40.0 | 0.0 |", out.getvalue())

    def test_the_ceiling_is_a_positive_constant_stated_in_the_script(self) -> None:
        self.assertGreater(fb.CEILING_MS, 0)


class Seeding(unittest.TestCase):
    def test_the_list_and_2000_items_are_written_in_batches_with_counters_that_match(self) -> None:
        calls: list[tuple[str, str, Any]] = []

        def commit(method: str, url: str, body: Any = None, **kw: object) -> tuple[int, dict[str, object]]:
            calls.append((method, url, body))
            return 200, {}

        emulators = mock.Mock(spec=sm.Emulators, firestore_url="http://x", project="demo-tally")
        emulators._call.side_effect = commit
        list_id = fb.seed_list(emulators, sm.Seed("u1", "e", "p", "hh1", "m1"))  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
        writes = [w["update"] for _, _, body in calls for w in body["writes"]]
        self.assertTrue(all(url.endswith("/documents:commit") for _, url, _ in calls))
        self.assertLessEqual(max(len(body["writes"]) for _, _, body in calls), 500)  # Firestore's limit
        head, items = writes[0], writes[1:]
        self.assertTrue(head["name"].endswith(f"/documents/lists/{list_id}"))
        fields = head["fields"]
        shown = (fields["itemCount"]["integerValue"], fields["kind"]["stringValue"], fields["sharedWith"]["stringValue"])
        self.assertEqual(shown, ("2000", "COLLECTION", "hh1"))
        self.assertEqual(len(items), 2000)
        self.assertEqual(fields["haveCount"]["integerValue"], str(sum(i["fields"]["have"]["booleanValue"] for i in items)))
        names = [i["fields"]["name"]["stringValue"] for i in items]
        self.assertEqual((names[0], names[-1], names == sorted(names)), ("Item 0000", fb.LAST_ITEM, True))


FIRST_SCREEN = "home"


class ScrollDevice:
    """adb for the scroll: the home with the list's row, the open list with its tag, `wm size`, and a framestats ring buffer of 120 frames
    that each swipe-and-dump call fills with `per_step` frames of `frame_ns` (a function of the frame's number)."""

    def __init__(
        self, per_step: int = 30, frame_ns: Callable[[int], int] = lambda n: 8_000_000, end_after: int = 4, opens: bool = True, empty: bool = False
    ) -> None:
        self.calls: list[list[str]] = []
        self.ring: list[str] = []
        self.screen, self.swipes, self.swipes_here, self.frames = "home", 0, 0, 0
        self.per_step, self.frame_ns, self.end_after, self.opens, self.empty = per_step, frame_ns, end_after, opens, empty
        self.installs: list[str] = []

    def __call__(self, args: list[str]) -> tuple[int, str]:
        self.calls.append(list(args))
        joined = " ".join(args)
        if args[0] == "install":
            self.installs.append(args[-1])
        if args[:2] == ["shell", "wm"]:
            return 0, "Physical size: 1080x2400\n"
        if "am start" in joined:
            self.screen = "home"
            return 0, ""
        if "uiautomator dump" in joined:
            return 0, f"<hierarchy>{self.nodes()}</hierarchy>"
        if "input tap" in joined:
            self.screen, self.swipes_here = "list" if self.opens else "home", 0
            return 0, ""
        if "gfxinfo" in joined and joined.endswith("reset"):
            self.ring = []
            return 0, ""
        if "input swipe" in joined or joined.endswith("framestats"):
            self.swipes += "input swipe" in joined
            self.swipes_here += "input swipe" in joined
            if not self.empty:
                for _ in range(self.per_step if "input swipe" in joined else 0):
                    self.ring.append(row(self.frames, self.frame_ns(self.frames)))
                    self.frames += 1
                self.ring = self.ring[-120:]
            return 0, dump(self.ring)
        return 0, ""

    def nodes(self) -> str:
        if self.screen == "list":
            last = f'<node text="{fb.LAST_ITEM}" bounds="[0,1900][1080,2000]" />' if self.swipes_here >= self.end_after else ""
            seen = f'<node text="Item {min(1998, self.swipes_here * 50):04d}" bounds="[0,300][1080,400]" />'  # 50 items per swipe
            return f'<node resource-id="{fb.ITEMS_TAG}" bounds="[0,100][1080,2300]" />' + seen + last
        return f'<node resource-id="{sm.HOME_TAG}" bounds="[0,0][1080,100]" /><node text="{fb.LIST_NAME}" bounds="[0,300][1080,400]" />'


class Scrolling(unittest.TestCase):
    def measure(self, devices: dict[str, ScrollDevice], runs: int = 3, swipes: int = 20) -> tuple[dict[str, dict[str, Any]], list[str]]:
        """devices: label -> ScrollDevice; one adb, whose behaviour follows the installed APK."""
        current: dict[str, ScrollDevice] = {}
        adb_log: list[str] = []

        def adb(args: list[str]) -> tuple[int, str]:
            if args[0] == "install":
                current["device"] = devices[Path(args[-1]).stem]
                adb_log.append(Path(args[-1]).stem)
            return current["device"](args)

        clock = Clock()  # type: ignore[no-untyped-call]  # justified: test_startup_measure is not typed yet
        apks = {label: f"/tmp/{label}.apk" for label in devices}
        current["device"] = devices[next(iter(devices))]
        seed = sm.Seed("u1", "e", "p", "hh1", "m1")  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
        with mock.patch.object(sm, "_prepare", return_value=seed), mock.patch.object(fb, "seed_list"):
            device = sm.Adb(adb)  # type: ignore[no-untyped-call]  # justified: startup_measure is not typed yet
            result = fb.measure_frames(device, mock.Mock(), apks, PKG, runs, swipes, clock.sleep, clock.time)
        return result, adb_log

    def test_base_and_head_alternate_and_the_first_run_of_each_is_the_warm_up(self) -> None:
        result, installs = self.measure({"base": ScrollDevice(), "head": ScrollDevice()})
        self.assertEqual(installs, ["head", "base", "head", "base", "head"])  # base is installed by the prepare, then head, base, ...
        for label in ("base", "head"):
            self.assertEqual(len(result[label]["runs"]), 3)
            self.assertEqual(result[label]["stats"]["frames"], sum(r["frames"] for r in result[label]["runs"][1:]))
            self.assertEqual(result[label]["stats"]["p90_us"], 8_000)
        json.dumps(result)

    def test_the_scroll_stops_when_the_last_item_is_on_screen(self) -> None:
        device = ScrollDevice(end_after=12)
        self.measure({"head": device}, runs=2, swipes=100)
        self.assertEqual(device.swipes // 2, 20)  # reached at the check after the 20th swipe (every 10), per run

    def test_a_scroll_that_never_reaches_the_end_is_an_error(self) -> None:
        with self.assertRaisesRegex(sm.MeasureError, "last item"):
            self.measure({"head": ScrollDevice(end_after=10**6)}, runs=2, swipes=30)

    def test_the_error_of_a_scroll_that_fell_short_says_how_far_it_got_and_on_what_screen(self) -> None:
        with self.assertRaisesRegex(sm.MeasureError, r"last item seen was Item 1500 .*1080x2400"):
            self.measure({"head": ScrollDevice(end_after=10**6)}, runs=2, swipes=30)

    def test_the_highest_item_on_screen_is_the_one_reported(self) -> None:
        xml = '<node text="Item 0012" /><node text="Item 0014" /><node text="Item 0013" /><node text="Big collection" />'
        self.assertEqual(fb.last_item_seen(xml), "Item 0014")
        self.assertIsNone(fb.last_item_seen('<node text="Big collection" />'))

    def test_a_dump_with_no_frames_is_an_error_never_a_pass(self) -> None:
        with self.assertRaisesRegex(sm.MeasureError, "no frames"):
            self.measure({"head": ScrollDevice(empty=True)}, runs=2)

    def test_a_list_that_was_not_opened_is_an_error_naming_its_tag(self) -> None:
        with self.assertRaisesRegex(sm.MeasureError, fb.ITEMS_TAG):
            self.measure({"head": ScrollDevice(opens=False)}, runs=2)

    def test_more_frames_between_two_dumps_than_the_ring_holds_is_an_error(self) -> None:
        with self.assertRaisesRegex(sm.MeasureError, "lost"):
            self.measure({"head": ScrollDevice(per_step=150)}, runs=2)

    def test_the_stats_come_from_the_pooled_counted_frames(self) -> None:
        slow = ScrollDevice(frame_ns=lambda n: 30_000_000)
        result, _ = self.measure({"base": ScrollDevice(), "head": slow})
        self.assertEqual(result["head"]["stats"]["p90_us"], 30_000)
        self.assertEqual(result["head"]["stats"]["janky"], result["head"]["stats"]["frames"])
        self.assertEqual(result["base"]["stats"]["janky"], 0)


class Args(unittest.TestCase):
    BASE = ["--apk", "h.apk", "--proxy-auth-port", "19099", "--proxy-firestore-port", "18080"]

    def refused(self, *extra: str, base: list[str] = BASE) -> None:
        with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
            fb.parse_args([*base, *extra])

    def test_the_defaults_parse(self) -> None:
        args = fb.parse_args(self.BASE)
        self.assertEqual((args.ceiling_ms, args.base_apk, args.runs), (fb.CEILING_MS, None, fb.RUNS))
        self.assertEqual(args.proxies, [(19099, "127.0.0.1", 9099), (18080, "127.0.0.1", 8080)])

    def test_bad_arguments_are_refused(self) -> None:
        self.refused(base=["--proxy-auth-port", "19099", "--proxy-firestore-port", "18080"])  # no --apk
        self.refused(base=["--apk", "h.apk"])  # the APK reaches the suite only through the proxies
        self.refused(base=["--apk", "h.apk", "--proxy-auth-port", "19099", "--proxy-firestore-port", "19099"])
        self.refused(base=["--apk", "h.apk", "--proxy-auth-port", "9099", "--proxy-firestore-port", "18080"])  # the suite's own port
        self.refused("--ceiling-ms", "0")
        self.refused("--runs", "1")
        self.refused("--swipes", "0")


class Main(unittest.TestCase):
    """main() with the device, the suite and the proxies patched out: what it hands to measure_frames and how it maps the outcome to an exit code."""

    ARGS = ["--apk", "h.apk", "--proxy-auth-port", "19099", "--proxy-firestore-port", "18080"]

    def run_main(
        self, argv: list[str], outcome: dict[str, dict[str, Any]] | Exception
    ) -> tuple[int, str, mock.MagicMock, dict[str, mock.MagicMock]]:
        """(exit code, stderr, the mocks); `outcome` is the result dict measure_frames returns, or the exception it raises."""
        mocks = {}
        with contextlib.ExitStack() as stack:
            for name in ("Adb", "subprocess_runner", "Emulators", "Delay", "passthrough_proxies"):
                mocks[name] = stack.enter_context(mock.patch.object(sm, name))
            effect: dict[str, Any] = {"side_effect" if isinstance(outcome, Exception) else "return_value": outcome}
            measure = stack.enter_context(mock.patch.object(fb, "measure_frames", **effect))
            with redirect_stderr(io.StringIO()) as err, redirect_stdout(io.StringIO()):
                code = fb.main(argv)
        return code, err.getvalue(), measure, mocks

    def test_the_base_apk_comes_first_then_the_head(self) -> None:
        _, _, measure, _ = self.run_main([*self.ARGS, "--base-apk", "b.apk"], {"head": {"stats": stats(20)}})
        apks = measure.call_args.args[2]
        self.assertEqual(list(apks.items()), [("base", "b.apk"), ("head", "h.apk")])  # the base is installed first and is the first warm-up

    def test_without_a_base_apk_only_the_head_is_measured(self) -> None:
        _, _, measure, _ = self.run_main(self.ARGS, {"head": {"stats": stats(20)}})
        self.assertEqual(list(measure.call_args.args[2].items()), [("head", "h.apk")])

    def test_the_proxies_wrap_the_measurement_on_the_given_ports(self) -> None:
        _, _, _, mocks = self.run_main(self.ARGS, {"head": {"stats": stats(20)}})
        mocks["Delay"].assert_called_once_with(0, 1, [(19099, "127.0.0.1", 9099), (18080, "127.0.0.1", 8080)])
        mocks["passthrough_proxies"].assert_called_once_with(mocks["Delay"].return_value)

    def test_a_measurement_error_is_exit_1_with_a_message_and_no_figures(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp, "frames.json")
            code, err, _, _ = self.run_main([*self.ARGS, "--out", str(out)], sm.MeasureError("adb install failed"))
            self.assertEqual((code, err), (1, "frame_budget: adb install failed\n"))
            self.assertFalse(out.exists())

    def test_a_head_over_the_ceiling_is_exit_2_and_within_it_exit_0(self) -> None:
        self.assertEqual(self.run_main(self.ARGS, {"head": {"stats": stats(fb.CEILING_MS + 1)}})[0], 2)
        self.assertEqual(self.run_main(self.ARGS, {"head": {"stats": stats(fb.CEILING_MS)}})[0], 0)


if __name__ == "__main__":
    unittest.main()
