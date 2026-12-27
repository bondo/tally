# Handoff: M2-384.1 (branch m2/items-being-fetched-384-1)

## Goal
docs/tasks.toml row M2-384.1: a long list on its way says "Fetching the items…" (flow.md 8.2 text 1).

## Done
- Implementation, tests and status flip (commits up to a29d85d), main with #1761 merged.
- Self-review: its major (a saved flag skipped the second on a list opened anew) is fixed; its "text after the items
  showed" minor does not reproduce (`uiState` filters Loading and NotOnPhone once the open has shown its list).

## Next (in order)
1. Record the goldens with `scripts/screenshots.sh record`, commit only the golden files, last.
2. Expected new files: `app/src/test/screenshots/OpenListFetching_{en,da}_{light,dark}.png`,
   `OpenListFetching_da_light_font200.png`, `OpenListFetching_en_dark_font200.png` (6). No existing golden changes.
3. The push of that commit needs the orchestrator's `golden-update` label.

## Decisions made
- Screenshot tests: `OpenListScreenshotTest.fetching*`.
- The wait is held by `OpenListViewModel` per open (`FetchingWait`), the timer runs in the screen.

## Open findings
- none

## Commands to resume
```
git fetch origin m2/items-being-fetched-384-1 && git checkout m2/items-being-fetched-384-1
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- A stopped test clock does not take a screen down with `StateRestorationTester`; the test toggles it itself.

## Waiting on the owner
- none
