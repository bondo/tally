# M2-412.2.1: the Offline bar over Lists and Archived lists (branch m2/offline-bar-lists-412-2-1)
Code and tests are done (from draft e86f3a6, plus side-inset and focus tests). Open: review, goldens.

Screenshot tests (existing, no new ones): `ListsScreenScreenshotTest`, `ListsNotOnPhoneScreenshotTest`,
`ArchivedListsScreenshotTest`.
Record: `scripts/screenshots.sh record`; commit only the PNGs, last, and keep the commit local until the
orchestrator's golden-update note.

Expected files (12, in `app/src/test/screenshots/`, offline cases only):
- `ListsScreen_{da_light_offline,en_dark_font200_offline}`
- `ListsNotOnPhone_{en,da}_{light,dark}`, `ListsNotOnPhone_{en_dark,da_light}_font200`
- `ArchivedLists_` and `ArchivedListsFiltered_`: `{da_light_offline,en_dark_font200_offline}`
