# M2-412.2: the Offline bar over Lists, Archived lists and the log (branch m2/offline-bar-other-screens-412-2)
Code and tests are done and pushed. Open: goldens, then review.

Screenshot tests (all existing, no new ones): `ListsScreenScreenshotTest`, `ListsNotOnPhoneScreenshotTest`,
`ArchivedListsScreenshotTest`, `ChangeLogScreenScreenshotTest` (the `Offline` case).
Record: `scripts/screenshots.sh record`; commit only the PNGs, last, and keep the commit local until the
orchestrator's golden-update note.

Expected files (18, in `app/src/test/screenshots/`, all offline cases; no online golden changes):
- `ListsScreen_{da_light_offline,en_dark_font200_offline}`
- `ListsNotOnPhone_{en,da}_{light,dark}`, `ListsNotOnPhone_{en_dark,da_light}_font200`
- `ArchivedLists_` and `ArchivedListsFiltered_`: `{da_light_offline,en_dark_font200_offline}`
- `ChangeLogOffline_{en,da}_{light,dark}`, `ChangeLogOffline_{en_dark,da_light}_font200`
