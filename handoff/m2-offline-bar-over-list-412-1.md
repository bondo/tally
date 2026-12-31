# Handoff: M2-412.1 (rest of the split: M2-412.5). Left: record the goldens, last.
Screenshot tests: `openlist/OpenListScreenshotTest`, cases with the bar. Record: `scripts/screenshots.sh` (record mode).
Expected: `app/src/test/screenshots/OpenList*_offline.png` and `OpenListNotOnPhone_*.png`.
Commit only the changed PNGs; push after the orchestrator adds `golden-update`.
