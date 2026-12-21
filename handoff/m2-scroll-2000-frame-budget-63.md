# Handoff: M2-63 scroll frame-time budget (branch m2/scroll-2000-frame-budget-63)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-63 (docs/milestones/M2.md section 7, F15): `scripts/frame_budget.py` measures `dumpsys gfxinfo framestats` while the 2,000-item list scrolls, base and head alternately, in M2-44's `startup.yml` job; the budget fails the job. No PR is open: the branch is 690 counted lines (`scripts/pr_size.py`), above the 500 that must be split before the first review round (ORCHESTRATION 7.1).

## Done (all pushed, `scripts/verify.sh --fast` green on 5d654c7d: 122 ok steps, 25m42s real)
- 7a4083a test first: `scripts/test_frame_budget.py` failing (module missing), wired in verify.sh and ci.yml.
- 209f9d4 `scripts/frame_budget.py` (336 lines) and its tests pass (30 tests).
- de8d871 `startup.yml`: the emulator step's second line runs frame_budget.py on the same proxy ports, frames.json joins the artifact; `check_startup_workflow.py` and its tests follow (4 new negative cases plus the two-line wrapper count).
- 5d654c7 `docs/tasks.toml` M2-63 status done (belongs to the LAST part if the row is split).

## Next (in order)
1. Split (proposal, about 330 + 360 counted lines):
   - **Part 1 (new row M2-63.1, normal env except the ci.yml line, owner merge):** from `frame_budget.py` the pure parts `Frame`, `parse_framestats`, `percentile`, `frame_stats`, `budget_problems`, `_ms`, `_share`, `markdown_table`, `finish`, constants; from the tests the classes Parse, Stats, Budget and Report; the verify.sh and ci.yml lines.
   - **Part 2 (M2-63 itself, depends_on M2-63.1, tooling env):** `seed_list`, `find_text`, `FrameLog`, `scroll_once`, `measure_frames`, `parse_args`, `main`, the tests Seeding, Scrolling and Args, the startup.yml line, the check changes, M2-63's `done`.
2. Part 2 then needs the ceiling (below), which only a runner can give.
3. Run the job on the draft PR of part 2 (label `measure:startup`, or workflow_dispatch on the branch), read the base p90 from the job summary, set `CEILING_MS` to 1.5 times it (whole ms), state it in the PR body. `CEILING_MS = 1000` is provisional.

## Decisions made
- Ceiling is a constant of `frame_budget.py`, not a workflow value, so the frozen workflow check needs no edit when it is set (me).
- The scroll stops when the last item ("Item 1999") shows in the uiautomator dump, checked every 10 swipes after the fling settles, at most 150 swipes; frames are read after every swipe (the framestats ring holds 120 frames); a read with no overlap with the frames seen is "lost frames", an error (me).
- The table is appended below startup's table in table.md, so the job summary step is unchanged (me).

## Open findings
- none (no review round yet).

## Commands to resume
```
git fetch origin m2/scroll-2000-frame-budget-63 && git checkout m2/scroll-2000-frame-budget-63
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- `scripts/verify.sh --fast` takes about 26 minutes here; run it in the background with a 2 h timeout and write its output to a file (a 30 minute background limit killed the first run). The pre-push hook adds minutes.
- Untested on a device: the swipe geometry (80 % to 20 % of the height), the 150 swipe cap, the uiautomator text match of the list row ("Big collection") and the `dumpsys gfxinfo ... framestats` column names are from memory of API 34. The first runner run is the check; a failure names the step.
- The runs default is 4 (3 counted), to keep the emulator step well inside the job's 60 minutes.

## Waiting on the owner
- none
