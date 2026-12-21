"""Tests for scripts/frame_budget.py (M2-63, M2.md section 7 F15): the frame-time budget for scrolling the 2,000-item list.

Run: python3 -I scripts/test_frame_budget.py

Part 1 (M2-63.1): the pure parts, over recorded-shape framestats dumps: the parser, the percentiles, the F15 budget verdict, the table and the
exit code. The budget cases are the row's negatives: a run over the ceiling, a 21 % regression, a dump with no frames (an error, never a pass).
The device parts (seeding, the scroll, the CLI) are M2-63's tests.
"""

# trace: M2-63.1

import io
import json
import random
import sys
import tempfile
import unittest
from contextlib import redirect_stderr
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import frame_budget as fb  # noqa: E402  # justified: must follow the sys.path insert above
import startup_measure as sm  # noqa: E402  # justified: must follow the sys.path insert above

HEADER = (
    "Flags,FrameTimelineVsyncId,IntendedVsync,Vsync,InputEventId,HandleInputStart,AnimationStart,PerformTraversalsStart,DrawStart,"
    "FrameDeadline,FrameInterval,FrameStartTime,SyncQueued,SyncStart,IssueDrawCommandsStart,SwapBuffers,FrameCompleted,"
    "DequeueBufferDuration,QueueBufferDuration,GpuCompleted,SwapBuffersCompleted,DisplayPresentTime,CommandSubmissionCompleted,"
)
VSYNC = 16_666_667


def row(index, duration_ns, flags=0, completed=None):
    """One framestats row in the real column order, with the columns the parser reads set and the rest zero."""
    start = 1_000_000_000 + index * VSYNC
    cells = {"Flags": flags, "IntendedVsync": start, "FrameDeadline": start + VSYNC, "FrameCompleted": start + duration_ns if completed is None else completed}
    return "".join(f"{cells.get(name, 0)}," for name in HEADER.split(",") if name)


def dump_without_deadline(durations_ns):
    """A dump of an Android without the FrameDeadline column: janky then falls back to the 60 Hz frame."""
    names = [name for name in HEADER.split(",") if name and name != "FrameDeadline"]
    rows = []
    for index, duration in enumerate(durations_ns):
        start = 1_000_000_000 + index * VSYNC
        cells = {"Flags": 0, "IntendedVsync": start, "FrameCompleted": start + duration}
        rows.append("".join(f"{cells.get(name, 0)}," for name in names))
    return "---PROFILEDATA---\n" + ",".join(names) + ",\n" + "\n".join(rows) + "\n---PROFILEDATA---\n"


def dump(rows, blocks=1):
    body = "\n".join([HEADER, *rows])
    return "Applications Graphics Acceleration Info:\n" + ("---PROFILEDATA---\n" + body + "\n---PROFILEDATA---\n\n") * blocks + "View hierarchy:\n"


class Parse(unittest.TestCase):
    def test_a_finished_frame_is_its_completion_minus_its_intended_vsync(self):
        frames = fb.parse_framestats(dump([row(0, 9_000_000), row(1, 20_000_000)]))
        self.assertEqual([(f.duration_ns, f.janky) for f in frames], [(9_000_000, False), (20_000_000, True)])

    def test_a_flagged_frame_and_an_unfinished_one_are_skipped(self):
        frames = fb.parse_framestats(dump([row(0, 9_000_000, flags=1), row(1, 0, completed=2**63 - 1), row(2, 8_000_000)]))
        self.assertEqual([f.duration_ns for f in frames], [8_000_000])

    def test_any_nonzero_flag_skips_the_frame(self):
        frames = fb.parse_framestats(dump([row(0, 9_000_000, flags=2), row(1, 9_000_000, flags=4), row(2, 9_000_000, flags=0)]))
        self.assertEqual(len(frames), 1)

    def test_a_frame_completed_at_or_before_its_start_is_skipped(self):
        frames = fb.parse_framestats(dump([row(0, 0, completed=0), row(1, 0), row(2, 5_000_000)]))
        self.assertEqual([f.duration_ns for f in frames], [5_000_000])

    def test_without_a_deadline_column_a_frame_over_the_60_hz_interval_is_janky(self):
        frames = fb.parse_framestats(dump_without_deadline([17_000_000, 16_000_000]))
        self.assertEqual([(f.duration_ns, f.janky) for f in frames], [(17_000_000, True), (16_000_000, False)])

    def test_a_non_numeric_cell_is_a_measure_error_not_a_crash(self):
        with self.assertRaises(sm.MeasureError):
            fb.parse_framestats(dump([row(0, 5_000_000).replace("0,", "abc,", 1)]))

    def test_every_window_block_counts(self):
        self.assertEqual(len(fb.parse_framestats(dump([row(0, 5_000_000), row(1, 5_000_000)], blocks=2))), 4)

    def test_a_dump_without_frames_parses_to_none(self):
        self.assertEqual(fb.parse_framestats(dump([])), [])
        self.assertEqual(fb.parse_framestats("no profile data at all"), [])

    def test_a_header_without_the_needed_columns_is_an_error(self):
        with self.assertRaises(sm.MeasureError):
            fb.parse_framestats("---PROFILEDATA---\nFlags,Foo,\n0,1,\n---PROFILEDATA---\n")

    def test_a_short_row_is_an_error_never_a_guess(self):
        with self.assertRaises(sm.MeasureError):
            fb.parse_framestats(dump(["0,1,2,"]))


class Stats(unittest.TestCase):
    def test_nearest_rank_percentiles(self):
        values = list(range(1, 101))
        self.assertEqual([fb.percentile(values, p) for p in (50, 90, 95, 100)], [50, 90, 95, 100])
        self.assertEqual(fb.percentile([7], 90), 7)

    def test_percentiles_are_members_in_order_for_any_list(self):  # property test, fixed seed
        rng = random.Random(63)
        for _ in range(200):
            values = sorted(rng.randrange(1, 10**9) for _ in range(rng.randrange(1, 300)))
            p50, p90, p95 = (fb.percentile(values, p) for p in (50, 90, 95))
            self.assertTrue(p50 <= p90 <= p95 <= values[-1] and {p50, p90, p95} <= set(values))

    def test_figures_are_whole_microseconds_and_count_the_janky_frames(self):
        frames = fb.parse_framestats(dump([row(i, (i + 1) * 1_000_000) for i in range(100)]))
        stats = fb.frame_stats(frames)
        self.assertEqual((stats["frames"], stats["p50_us"], stats["p90_us"], stats["p95_us"]), (100, 50_000, 90_000, 95_000))
        self.assertEqual(stats["janky"], 100 - 16)  # frames of 17 ms and up miss the 16.67 ms deadline

    def test_no_frames_is_an_error(self):
        with self.assertRaises(sm.MeasureError):
            fb.frame_stats([])


def stats(p90_ms, frames=1000, janky=0):
    return {"frames": frames, "janky": janky, "p50_us": 1000, "p90_us": p90_ms * 1000, "p95_us": p90_ms * 1000}


class Budget(unittest.TestCase):
    def problems(self, head, base=None, ceiling_ms=100):
        return fb.budget_problems(head, base, ceiling_ms * 1000)

    def test_within_the_budget_passes(self):
        self.assertEqual(self.problems(stats(40, janky=50), stats(40, janky=50)), [])

    def test_a_head_over_the_ceiling_fails_even_with_no_regression(self):
        self.assertTrue(any("ceiling" in p for p in self.problems(stats(101), stats(101))))
        self.assertEqual(self.problems(stats(100), stats(100)), [])  # at the ceiling is within it

    def test_a_21_percent_regression_fails_and_20_passes(self):
        self.assertTrue(any("20 %" in p for p in self.problems(stats(121), stats(100), ceiling_ms=500)))
        self.assertEqual(self.problems(stats(120), stats(100), ceiling_ms=500), [])

    def test_more_than_10_points_of_extra_janky_frames_fails(self):
        base = stats(40, frames=1000, janky=100)
        self.assertTrue(any("points" in p for p in self.problems(stats(40, frames=1000, janky=201), base)))
        self.assertEqual(self.problems(stats(40, frames=1000, janky=200), base), [])

    def test_the_janky_share_compares_shares_not_counts(self):
        self.assertEqual(self.problems(stats(40, frames=4000, janky=800), stats(40, frames=1000, janky=100)), [])  # 20 % against 10 %

    def test_without_a_base_only_the_ceiling_applies(self):
        self.assertEqual(self.problems(stats(99, janky=900)), [])
        self.assertTrue(self.problems(stats(101)))

    def test_every_problem_is_reported_not_only_the_first(self):
        self.assertEqual(len(self.problems(stats(300, janky=900), stats(100), ceiling_ms=200)), 3)


class Report(unittest.TestCase):
    def result(self, head, base=None):
        return {"base": {"stats": base}, "head": {"stats": head}} if base else {"head": {"stats": head}}

    def test_the_table_has_a_row_per_apk_and_the_verdict(self):
        table = fb.markdown_table(self.result(stats(40, janky=50), stats(30)), [])
        self.assertIn("| base | 1000 | 1.0 | 30.0 | 30.0 | 0.0 |", table)
        self.assertIn("| head | 1000 | 1.0 | 40.0 | 40.0 | 5.0 |", table)
        self.assertIn("Within the budget", table)
        self.assertIn("Over the budget: the ceiling", fb.markdown_table(self.result(stats(40)), ["the ceiling"]))

    def test_the_exit_code_is_2_over_the_budget_with_the_figures_written_first(self):
        with tempfile.TemporaryDirectory() as tmp:
            out, table = Path(tmp, "frames.json"), Path(tmp, "table.md")
            table.write_text("startup table\n")
            with redirect_stderr(io.StringIO()) as err:
                code = fb.finish(self.result(stats(1500), stats(1400)), fb.CEILING_MS, out, table)
            self.assertEqual(code, 2)
            self.assertIn("ceiling", err.getvalue())
            self.assertEqual(json.loads(out.read_text())["problems"][0][:4], "head")
            self.assertTrue(table.read_text().startswith("startup table\n"))  # appended below the startup figures
            self.assertIn("Over the budget", table.read_text())
            self.assertEqual(fb.finish(self.result(stats(40), stats(40)), fb.CEILING_MS, out, table), 0)

    def test_the_ceiling_is_a_positive_constant_stated_in_the_script(self):
        self.assertGreater(fb.CEILING_MS, 0)


if __name__ == "__main__":
    unittest.main()
