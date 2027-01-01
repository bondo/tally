# M2-412.3: the waiting sign in the top bar (branch m2/waiting-icon-412-3, PR #1969)
Code and tests are done. The one announcement per wait is split off as M2-412.3.1. Open: review, goldens.

Screenshot test: `WaitingSignScreenshotTest` (its file also has the behaviour tests, `WaitingSignTest`). Record: `scripts/screenshots.sh record`; commit only the PNGs, last, and
keep the commit local until the orchestrator's golden-update note.

Expected files (18 new, no existing golden changes, in `app/src/test/screenshots/`):
`{ListsScreenWaiting,ArchivedListsWaiting,OpenListWaiting}_{en_light,en_dark,da_light,da_dark,da_light_font200,en_dark_font200}.png`
