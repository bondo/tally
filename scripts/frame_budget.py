#!/usr/bin/env python3
"""Frame-time budget for scrolling the 2,000-item list (M2-63; docs/milestones/M2.md section 7, F15; #713's job, M2-44).

Seeds the same 2,000-item list for the benchmark build's owner (startup_measure's seeding and sign-in), opens it, resets
`dumpsys gfxinfo <pkg> framestats` and scrolls top to bottom with fixed `input swipe` steps, reading the frames after every step (the
framestats ring buffer holds 120 frames, so a read per step with frames dropped in between is an error, never a guess). Base and head
alternate run by run on one emulator (M2.md S4); the first run of each is the warm-up and is discarded, the others are pooled.

Budget (F15): the run fails when the head's p90 frame time is above the ceiling, more than 20 % above the base's in the same run, or its
janky share is more than 10 points above the base's. Without a base (a push to main) only the ceiling applies. The CI emulator renders in
software, so the figures are CI-relative; M2-43.6's phone mode gives the phone figure. Whole numbers only: microseconds, shares as
cross-multiplied counts.

Usage: scripts/frame_budget.py --apk head.apk [--base-apk base.apk] --proxy-auth-port P --proxy-firestore-port Q [--out frames.json] [--table table.md]
Exit: 0 within the budget, 1 the measurement failed (no figures), 2 over the budget (figures written first).
"""

import argparse
import json
import re
import secrets
import sys
import time
from dataclasses import dataclass
from pathlib import Path
from collections.abc import Callable
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import startup_measure as sm  # noqa: E402  # justified: must follow the sys.path insert above

MeasureError = sm.MeasureError
# startup_measure.py is not under strict typing yet, so its untyped helpers are reached through Any; the arguments and results here are typed.
_sm: Any = sm  # justified: startup_measure has no annotations yet (M6-05 types it in its own step)
Sleep = Callable[[float], None]
Clock = Callable[[], float]
LIST_NAME = "Big collection"
ITEMS = 2000
LAST_ITEM = f"Item {ITEMS - 1:04d}"  # no years, so L12's order is the name order and this is the last row
ITEMS_TAG = "open_list_items"  # OPEN_LIST_ITEMS_TAG in OpenListScreen.kt
COMMIT_BATCH = 400
RUNS = 4
SWIPES = 300  # at most; the scroll stops at the check that shows the last item
CHECK_EVERY = 10
SWIPE_MS = 150
RING = 120  # frames the framestats ring buffer keeps
NOT_DRAWN = 2**63 - 1
DEFAULT_DEADLINE_NS = 16_666_667
# 1.5 times the base p90 (26.3 ms) of the first runner run of the job (M2-63, PR body), rounded up to whole ms. CI-relative: software rendering.
CEILING_MS = 40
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


def _field(value: str) -> dict[str, str]:
    return {"stringValue": value}


def seed_list(emulators: Any, seed: Any, count: int = ITEMS) -> str:
    """The collection list of `count` items for the seeded owner (the item cap, M2-62's shape), by admin batch commits; its id."""
    list_id = "li" + secrets.token_hex(6)
    stamp: dict[str, Any] = {"timestampValue": "2026-01-01T00:00:00Z"}
    root = f"projects/{emulators.project}/databases/(default)/documents/lists/{list_id}"
    have = [i % 3 == 0 for i in range(count)]
    list_doc: dict[str, Any] = {
        "kind": _field("COLLECTION"),
        "name": _field(LIST_NAME),
        "createdBy": _field(seed.uid),
        "sharedWith": _field(seed.household_id),
        "schemaVersion": {"integerValue": "1"},
        "createdAt": stamp,
        "updatedAt": stamp,
        "itemCount": {"integerValue": str(count)},
        "haveCount": {"integerValue": str(sum(have))},
    }
    writes: list[dict[str, Any]] = [{"update": {"name": root, "fields": list_doc}}]
    for i in range(count):
        fields: dict[str, Any] = {
            "name": _field(f"Item {i:04d}"),
            "have": {"booleanValue": have[i]},
            "createdBy": _field(seed.uid),
            "updatedBy": _field(seed.uid),
            "createdAt": stamp,
            "updatedAt": stamp,
        }
        writes.append({"update": {"name": f"{root}/items/it{i:04d}", "fields": fields}})
    for start in range(0, len(writes), COMMIT_BATCH):
        commit = f"{emulators.firestore_url}/v1/projects/{emulators.project}/databases/(default)/documents:commit"
        emulators._call("POST", commit, {"writes": writes[start : start + COMMIT_BATCH]})
    return list_id


def find_text(xml: str, text: str) -> tuple[int, int] | None:
    """The centre of the node whose text is `text`, or None."""
    for match in re.finditer(r"<node\b[^>]*>", xml):
        attrs = dict(re.findall(r'([\w-]+)="([^"]*)"', match.group(0)))
        bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", attrs.get("bounds", ""))
        if attrs.get("text") == text and bounds:
            x1, y1, x2, y2 = (int(g) for g in bounds.groups())
            return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def last_item_seen(xml: str) -> str | None:
    """The highest seeded item name on the screen, or None (it says how far a scroll that fell short got)."""
    names = re.findall(r'text="(Item \d{4})"', xml)
    return max(names) if names else None


def _wait_text(adb: Any, text: str, sleep: Sleep, clock: Clock) -> tuple[int, int]:
    deadline = clock() + sm.SCREEN_WAIT_S
    while True:
        xml = _sm.dump_screen(adb)
        found = find_text(xml, text) if xml else None
        if found:
            return found
        if clock() >= deadline:
            raise MeasureError(f"no node with the text {text!r} within {sm.SCREEN_WAIT_S} s (the seeded list is not on the home)")
        sleep(1)


class FrameLog:
    """The frames of one scroll, read once each: a dump is the ring buffer, so a frame is counted by its vsync the first time it shows."""

    def __init__(self) -> None:
        self.seen: dict[int, Frame] = {}

    def add(self, dump: str) -> None:
        frames = parse_framestats(dump)
        if self.seen and frames and not any(f.vsync in self.seen for f in frames):
            raise MeasureError(f"framestats frames were lost between two reads (more than the ring's {RING} frames in one step)")
        for frame in frames:
            self.seen.setdefault(frame.vsync, frame)

    def frames(self) -> list[Frame]:
        return list(self.seen.values())


def _screen_size(adb: Any) -> tuple[int, int]:
    _, out = adb.shell("wm", "size")
    sizes = re.findall(r"(\d+)x(\d+)", out)
    if not sizes:
        raise MeasureError("wm size gave no screen size: " + out.strip()[:100])
    return int(sizes[-1][0]), int(sizes[-1][1])


def scroll_once(adb: Any, package: str, swipes: int, sleep: Sleep, clock: Clock) -> list[Frame]:
    """One cold start, the list opened, then fixed swipes from 80 % to 20 % of the screen height with the frames read after each, until the
    last item is on screen (checked every CHECK_EVERY swipes, after the fling settled) or `swipes` is spent (an error). The frames."""
    adb.shell("am", "force-stop", package)
    adb.shell("am", "start", "-n", f"{package}/{sm.ACTIVITY}")
    _sm.wait_for(adb, sm.HOME_TAG, sleep, clock)
    x, y = _wait_text(adb, LIST_NAME, sleep, clock)
    adb.shell("input", "tap", str(x), str(y))
    try:
        _sm.wait_for(adb, ITEMS_TAG, sleep, clock)
    except MeasureError as error:
        raise MeasureError(f"the list was not opened: {error}") from error
    width, height = _screen_size(adb)
    swipe = f"input swipe {width // 2} {height * 8 // 10} {width // 2} {height * 2 // 10} {SWIPE_MS}"
    read = f"dumpsys gfxinfo {package} framestats"
    adb.shell("dumpsys", "gfxinfo", package, "reset")
    log = FrameLog()
    seen = None
    for step in range(1, swipes + 1):
        log.add(adb.shell(f"{swipe}; {read}")[1])
        if step % CHECK_EVERY == 0 or step == swipes:
            sleep(2)  # the fling settles; its last frames are read before the screen dump costs any
            log.add(adb.shell(read)[1])
            xml = _sm.dump_screen(adb)
            seen = (xml and last_item_seen(xml)) or seen
            if xml and LAST_ITEM in xml:
                break
    else:
        raise MeasureError(
            f"the scroll did not reach the last item ({LAST_ITEM}) in {swipes} swipes: the last item seen was {seen or 'none'} (screen {width}x{height})"
        )
    frames = log.frames()
    if not frames:
        raise MeasureError("the framestats of the whole scroll held no frames")
    return frames


def measure_frames(
    adb: Any, emulators: Any, apks: dict[str, str], package: str, runs: int, swipes: int, sleep: Sleep, clock: Clock
) -> dict[str, dict[str, Any]]:
    """{label: {"runs": per-run stats, "stats": the pooled stats of every run after the first}} for base and head alternating."""
    labels = list(apks)
    seed = _sm._prepare(adb, emulators, apks[labels[0]], package, sleep, clock)
    seed_list(emulators, seed)
    runs_of: dict[str, list[dict[str, int]]] = {label: [] for label in labels}
    pooled: dict[str, list[Frame]] = {label: [] for label in labels}
    for index in range(runs):
        for label in labels:
            if not (index == 0 and label == labels[0]):  # the first APK is still installed from the prepare
                _sm._install(adb, apks[label])
            frames = scroll_once(adb, package, swipes, sleep, clock)
            runs_of[label].append(frame_stats(frames))
            if index > 0:
                pooled[label] += frames
    return {label: {"runs": runs_of[label], "stats": frame_stats(pooled[label])} for label in labels}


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
    print(markdown_table(result, problems))  # the log carries the figures too: the summary and the artifact need a browser
    if table:
        with open(table, "a") as handle:
            handle.write("\n" + markdown_table(result, problems))
    for problem in problems:
        print("frame_budget: " + problem, file=sys.stderr)
    return 2 if problems else 0


def _positive(parser: argparse.ArgumentParser, args: argparse.Namespace, *names: str) -> None:
    for name in names:
        if getattr(args, name) < 1:
            parser.error(f"--{name.replace('_', '-')} must be positive")


def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--apk", required=True, help="the head benchmark APK (M2-42), built on the proxy ports")
    parser.add_argument("--base-apk", default=None, help="the merge base's APK: base and head runs then alternate")
    parser.add_argument("--proxy-auth-port", type=int, required=True, help="the pass-through proxy the APK's Auth traffic goes through")
    parser.add_argument("--proxy-firestore-port", type=int, required=True, help="and its Firestore traffic")
    parser.add_argument("--ceiling-ms", type=int, default=CEILING_MS, help="the absolute p90 ceiling (F15)")
    parser.add_argument("--runs", type=int, default=RUNS, help="runs per APK, the first discarded (at least 2)")
    parser.add_argument("--swipes", type=int, default=SWIPES, help="the most swipes of one scroll")
    parser.add_argument("--package", default=sm.PACKAGE)
    parser.add_argument("--project", default="demo-tally")
    parser.add_argument("--auth-url", default="http://127.0.0.1:9099")
    parser.add_argument("--firestore-url", default="http://127.0.0.1:8080")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", default=None)
    parser.add_argument("--out", default=None, help="write the JSON here")
    parser.add_argument("--table", default=None, help="append the markdown table here (the job summary)")
    args = parser.parse_args(argv)
    _positive(parser, args, "ceiling_ms", "swipes")
    if args.runs < 2:
        parser.error("--runs must be at least 2 (the first run is discarded)")
    upstreams = [_sm._suite_port(parser, flag, url) for flag, url in (("--auth-url", args.auth_url), ("--firestore-url", args.firestore_url))]
    ports = [args.proxy_auth_port, args.proxy_firestore_port]
    if not all(0 < port < 65536 for port in ports) or ports[0] == ports[1] or {p for _, p in upstreams} & set(ports):
        parser.error("the proxy ports must be valid, differ from each other and differ from the suite's own ports")
    args.proxies = [(port, host, upstream_port) for port, (host, upstream_port) in zip(ports, upstreams, strict=True)]
    return args


def main(argv: list[str] | None = None) -> int:
    args = parse_args(sys.argv[1:] if argv is None else argv)
    adb = _sm.Adb(_sm.subprocess_runner(args.adb, args.serial))
    try:
        emulators = _sm.Emulators(args.auth_url, args.firestore_url, args.project)
        apks = ({"base": args.base_apk} if args.base_apk else {}) | {"head": args.apk}
        with _sm.passthrough_proxies(_sm.Delay(0, 1, args.proxies)):  # the APK reaches the suite only through its proxies
            result = measure_frames(adb, emulators, apks, args.package, args.runs, args.swipes, time.sleep, time.monotonic)
    except MeasureError as error:
        print("frame_budget: " + str(error), file=sys.stderr)
        return 1
    return finish(result, args.ceiling_ms, args.out, args.table)


if __name__ == "__main__":
    sys.exit(main())
