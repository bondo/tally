#!/usr/bin/env python3
"""Frame-time budget for scrolling the 2,000-item list (M2-63; docs/milestones/M2.md section 7, F15; #713's job, M2-44).

Part 1 (M2-63.1), the pure parts: the `dumpsys gfxinfo <pkg> framestats` parser, whole-number percentiles, the F15 verdict and the figures
(JSON, and a table appended to the job summary's). The device parts (seeding the 2,000-item list, the scroll, the CLI) are M2-63.

Budget (F15): the run fails when the head's p90 frame time is above the ceiling, more than 20 % above the base's in the same run, or its
janky share is more than 10 points above the base's. Without a base (a push to main) only the ceiling applies. The CI emulator renders in
software, so the figures are CI-relative; M2-43.6's phone mode gives the phone figure. Whole numbers only: microseconds, shares as
cross-multiplied counts.
"""

import json
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import startup_measure as sm  # noqa: E402  # justified: must follow the sys.path insert above

MeasureError = sm.MeasureError
NOT_DRAWN = 2**63 - 1
DEFAULT_DEADLINE_NS = 16_666_667
# Provisional until one runner run: M2-63 sets it to 1.5 times the base p90 of the job's own run and states it in its PR body.
CEILING_MS = 1000
MAX_REGRESSION_PCT = 20
MAX_JANKY_POINTS = 10


@dataclass(frozen=True)
class Frame:
    vsync: int
    duration_ns: int
    janky: bool


def parse_framestats(dump: str) -> list[Frame]:
    """The finished frames of a `dumpsys gfxinfo <pkg> framestats` dump. Columns are read by name; a frame with flags set (the window layout
    changed) or one that never completed is not a measurement and is skipped; a malformed header or row is an error."""
    frames: list[Frame] = []
    for block in dump.split("---PROFILEDATA---")[1::2]:
        lines = [line.strip() for line in block.strip().splitlines() if line.strip()]
        if not lines:
            continue
        names = [name for name in lines[0].split(",") if name]
        col = {name: i for i, name in enumerate(names)}
        missing = [name for name in ("Flags", "IntendedVsync", "FrameCompleted") if name not in col]
        if missing:
            raise MeasureError("the framestats header has no column " + ", ".join(missing))
        for line in lines[1:]:
            cells = line.rstrip(",").split(",")
            if len(cells) < len(names) or not all(c.lstrip("-").isdigit() for c in cells):
                raise MeasureError("a malformed framestats row: " + line[:80])
            flags, start, done = (int(cells[col[name]]) for name in ("Flags", "IntendedVsync", "FrameCompleted"))
            if flags != 0 or done == NOT_DRAWN or done <= start:
                continue
            deadline = int(cells[col["FrameDeadline"]]) if "FrameDeadline" in col else 0
            frames.append(Frame(start, done - start, done > deadline if deadline > 0 else done - start > DEFAULT_DEADLINE_NS))
    return frames


def percentile(ordered: list[int], pct: int) -> int:
    """Nearest rank (whole numbers) over an ascending list."""
    return ordered[max(0, (pct * len(ordered) + 99) // 100 - 1)]


def frame_stats(frames: list[Frame]) -> dict[str, int]:
    if not frames:
        raise MeasureError("no frames to take figures from")
    ordered = sorted(f.duration_ns // 1000 for f in frames)
    return {
        "frames": len(frames),
        "janky": sum(f.janky for f in frames),
        "p50_us": percentile(ordered, 50),
        "p90_us": percentile(ordered, 90),
        "p95_us": percentile(ordered, 95),
    }


def _ms(us: int) -> str:
    return f"{us // 1000}.{us % 1000 // 100}"


def _share(stats: dict[str, int]) -> str:
    per_mille = stats["janky"] * 1000 // stats["frames"]
    return f"{per_mille // 10}.{per_mille % 10}"


def budget_problems(head: dict[str, int], base: dict[str, int] | None, ceiling_us: int) -> list[str]:
    """Every way the head is over the budget, as sentences; [] when it is within it. `base` is None when there is no base run."""
    problems: list[str] = []
    if head["p90_us"] > ceiling_us:
        problems.append(f"head p90 {_ms(head['p90_us'])} ms is above the ceiling {_ms(ceiling_us)} ms")
    if base:
        if head["p90_us"] * 100 > base["p90_us"] * (100 + MAX_REGRESSION_PCT):
            problems.append(f"head p90 {_ms(head['p90_us'])} ms is more than {MAX_REGRESSION_PCT} % above the base's {_ms(base['p90_us'])} ms")
        if (head["janky"] * base["frames"] - base["janky"] * head["frames"]) * 100 > MAX_JANKY_POINTS * head["frames"] * base["frames"]:
            problems.append(f"head's janky share {_share(head)} % is more than {MAX_JANKY_POINTS} points above the base's {_share(base)} %")
    return problems


def markdown_table(result: dict[str, dict[str, Any]], problems: list[str]) -> str:
    lines = [
        "### Scrolling the 2,000-item list (M2-63): frame time, ms",
        "",
        "| APK | Frames | p50 | p90 | p95 | Janky % |",
        "|---|---|---|---|---|---|",
    ]
    for label, entry in result.items():
        s = entry["stats"]
        lines.append(f"| {label} | {s['frames']} | {_ms(s['p50_us'])} | {_ms(s['p90_us'])} | {_ms(s['p95_us'])} | {_share(s)} |")
    verdict = ["", "Over the budget: " + "; ".join(problems)] if problems else ["", "Within the budget."]
    return "\n".join(lines + verdict) + "\n"


def finish(result: dict[str, dict[str, Any]], ceiling_ms: int, out: str | None, table: str | None) -> int:
    """Write the figures (the JSON `out`, and the table appended to `table`, below the startup table), then 0 within the budget or 2 over it."""
    base = result.get("base", {}).get("stats")
    problems = budget_problems(result["head"]["stats"], base, ceiling_ms * 1000)
    if out:
        Path(out).write_text(json.dumps({"ceiling_ms": ceiling_ms, "problems": problems, **result}, indent=2) + "\n")
    if table:
        with open(table, "a") as handle:
            handle.write("\n" + markdown_table(result, problems))
    for problem in problems:
        print("frame_budget: " + problem, file=sys.stderr)
    return 2 if problems else 0
