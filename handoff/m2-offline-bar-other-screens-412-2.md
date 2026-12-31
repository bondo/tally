# M2-412.2: the Offline bar over the log of changes (branch m2/offline-bar-other-screens-412-2)
Split for size (orchestrator OK): Lists and Archived lists are M2-412.2.1, drafted in e86f3a6.
Code and tests are done. Open: review, goldens.

Screenshot test: `ChangeLogScreenScreenshotTest`, the `Offline` case (existing). Record:
`scripts/screenshots.sh record`; commit only the PNGs, last, and keep the commit local until the orchestrator's
golden-update note.

Expected files (6, in `app/src/test/screenshots/`): `ChangeLogOffline_{en,da}_{light,dark}`,
`ChangeLogOffline_{en_dark,da_light}_font200`. No online golden changes.
