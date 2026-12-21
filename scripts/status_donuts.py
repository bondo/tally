#!/usr/bin/env python3
"""Render the test-coverage donuts (status-tests.svg) from scripts/coverage_model.py's dict (task M2-74, docs/TESTING.md section 8).

Three groups: (a) one donut per milestone with acceptance lines (traced, charter-only, untraced), (b) one per risk class (done rows
covered at their required levels, not covered), (c) the story areas with and without a system-level test, and the stories traced at
system level, only below it, or not at all. Every slice has its count and name in a text label, so no meaning rests on colour alone;
a donut without data is a grey ring that says "no data". Static SVG: no script, no external reference, no web font. Light and dark by
prefers-color-scheme, as status.svg. Deterministic: the same model gives the same bytes. Milestone titles come from docs/tasks.toml
(untrusted text): clipped and escaped. Standard library only; scripts/status_visual.py render writes the file next to status.svg.
"""

import math
import sys
from pathlib import Path
from typing import Any
from xml.sax.saxutils import escape

sys.path.insert(0, str(Path(__file__).resolve().parent))
import status_visual  # noqa: E402  # justified: must follow the sys.path insert above

WIDTH, PAD, CELL = 880, 24, 208
RADIUS, RING = 44, 20
ROW_GAP = 16
LEGEND_LINE = 16
TITLE = "Test coverage"
MILESTONE_SLICES = (("traced", "traced", "s0"), ("charter_only", "charter-only", "s1"), ("untraced", "untraced", "s2"))
CLASS_SLICES = (("covered", "covered", "s0"), ("not_covered", "not covered", "s2"))
CSS = (
    ".bg{fill:#fff}.fg{fill:#1f2328}.muted{fill:#59636e}.rule{stroke:#d1d9e0}.empty{fill:none;stroke:#d1d9e0;stroke-width:20}"
    ".s0{fill:none;stroke:#1a7f37;stroke-width:20}.s1{fill:none;stroke:#0969da;stroke-width:20}.s2{fill:none;stroke:#cf222e;stroke-width:20}"
    ".k0{fill:#1a7f37}.k1{fill:#0969da}.k2{fill:#cf222e}"
    "text{font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Helvetica,Arial,sans-serif;font-size:12px}"
    ".h{font-size:15px;font-weight:600}.t{font-size:20px;font-weight:600}.c{font-size:16px;font-weight:600}"
    "@media (prefers-color-scheme: dark){.bg{fill:#0d1117}.fg{fill:#e6edf3}.muted{fill:#9198a1}.rule{stroke:#30363d}.empty{stroke:#30363d}"
    ".s0{stroke:#3fb950}.s1{stroke:#4493f8}.s2{stroke:#f85149}.k0{fill:#3fb950}.k1{fill:#4493f8}.k2{fill:#f85149}}"
)


Slice = tuple[str, int, str]  # name, count, css class
Donut = tuple[str, str, list[Slice]]  # id, title, slices


def _label(text: str, n: int) -> str:
    return str(status_visual.label(text, n))  # type: ignore[no-untyped-call]  # justified: status_visual is not typed yet


def slice_degrees(counts: list[int]) -> list[int]:
    """Whole degrees per slice: the cut points are 360 * running total // total, so they sum to 360 and 2 of 3 is 240."""
    total = sum(counts)
    if not total:
        return [0] * len(counts)
    cuts, run = [0], 0
    for n in counts:
        run += n
        cuts.append(360 * run // total)
    return [b - a for a, b in zip(cuts, cuts[1:], strict=False)]


def _point(cx: int, cy: int, deg: int) -> str:
    rad = math.radians(deg - 90)  # 0 degrees is twelve o'clock
    return f"{cx + RADIUS * math.cos(rad):.2f} {cy + RADIUS * math.sin(rad):.2f}"


def _donut(did: str, title: str, slices: list[Slice], x: int, y: int) -> tuple[list[str], int]:
    """One donut in a cell whose top-left is (x, y); returns (svg lines, height used). slices: [(name, count, class)]."""
    cx, cy = x + CELL // 2, y + 22 + RADIUS + RING // 2
    counts = [n for _, n, _ in slices]
    total = sum(counts)
    out = [f'<g data-donut="{escape(did)}">', f'<text x="{cx}" y="{y + 14}" class="fg h" text-anchor="middle">{_label(title, 24)}</text>']
    if not total:
        out.append(f'<circle cx="{cx}" cy="{cy}" r="{RADIUS}" class="empty"/>')
        out.append(f'<text x="{cx}" y="{cy + 4}" class="muted" text-anchor="middle">no data</text>')
    elif 360 in slice_degrees(counts):  # one slice fills the ring, also when another is too small to reach a whole degree
        cls = next(c for (_, _, c), deg in zip(slices, slice_degrees(counts), strict=True) if deg == 360)
        out.append(f'<circle cx="{cx}" cy="{cy}" r="{RADIUS}" class="{cls}"/>')
    else:
        start = 0
        for (_, n, cls), deg in zip(slices, slice_degrees(counts), strict=True):
            if n:
                end = start + deg
                out.append(f'<path d="M {_point(cx, cy, start)} A {RADIUS} {RADIUS} 0 {1 if deg > 180 else 0} 1 {_point(cx, cy, end)}" class="{cls}"/>')
                start = end
    if total:
        out.append(f'<text x="{cx}" y="{cy + 6}" class="fg c" text-anchor="middle">{total}</text>')
    ly = cy + RADIUS + RING // 2 + 18
    for name, n, cls in slices:
        out.append(f'<rect x="{x + 28}" y="{ly - 9}" width="10" height="10" class="k{cls[1]}"/>')
        out.append(f'<text x="{x + 44}" y="{ly}" class="fg">{n} {escape(name)}</text>')
        ly += LEGEND_LINE
    out.append("</g>")
    return out, ly - y


def _group(heading: str, donuts: list[Donut], y: int) -> tuple[list[str], int]:
    out = [
        f'<text x="{PAD}" y="{y + 20}" class="fg h">{escape(heading)}</text>',
        f'<line x1="{PAD}" y1="{y + 28}" x2="{WIDTH - PAD}" y2="{y + 28}" class="rule"/>',
    ]
    y += 40
    per_row = (WIDTH - 2 * PAD) // CELL
    for i in range(0, len(donuts), per_row):
        row_h = 0
        for j, (did, title, slices) in enumerate(donuts[i : i + per_row]):
            lines, h = _donut(did, title, slices, PAD + j * CELL, y)
            out += lines
            row_h = max(row_h, h)
        y += row_h + ROW_GAP
    return out, y


def groups(cov: dict[str, Any], model: dict[str, Any]) -> list[tuple[str, list[Donut]]]:
    """The three donut groups as (heading, [(id, title, [(name, count, class)])]); shared with the page table."""
    titles = {m["id"]: m["title"] for m in model["milestones"]}
    ms = [(f"milestone-{k}", f"{k} {titles.get(k, '')}".strip(), [(n, v[key], c) for key, n, c in MILESTONE_SLICES]) for k, v in cov["milestones"].items()]
    cl = [(f"class-{k}", f"Class {k}", [(n, v[key], c) for key, n, c in CLASS_SLICES]) for k, v in cov["classes"].items()]
    with_sys = sum(1 for a in cov["areas"].values() if a["system"])
    areas = ("areas", "Story areas", [("with a system test", with_sys, "s0"), ("without", len(cov["areas"]) - with_sys, "s2")])
    s = cov["stories"]
    stories = ("stories", "Stories", [("system level", len(s["system"]), "s0"), ("only below", len(s["below"]), "s1"), ("untraced", len(s["untraced"]), "s2")])
    return [("Acceptance lines by milestone", ms), ("Done rows by risk class", cl), ("System level", [areas, stories])]


def render_tests_svg(cov: dict[str, Any], model: dict[str, Any]) -> str:
    out, y = [f'<text x="{PAD}" y="36" class="fg t">{TITLE}</text>'], 36
    for heading, donuts in groups(cov, model):
        lines, y = _group(heading, donuts, y + 8)
        out += lines
    height = y + 8
    summary = "; ".join(f"{did}: " + ", ".join(f"{n} {name}" for name, n, _ in sl) for _, ds in groups(cov, model) for did, _, sl in ds)
    head = (
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{WIDTH}" height="{height}" viewBox="0 0 {WIDTH} {height}" role="img" '
        f'aria-labelledby="ti de"><title id="ti">{TITLE}</title><desc id="de">{_label(summary, 1500)}</desc><style>{CSS}</style>'
        f'<rect width="{WIDTH}" height="{height}" class="bg"/>'
    )
    return head + "\n" + "\n".join(out) + "\n</svg>\n"
