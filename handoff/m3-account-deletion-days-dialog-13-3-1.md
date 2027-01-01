# Handoff: M3-13.3.1 (branch m3/account-deletion-days-dialog-13-3-1)

**Done:** the dialog of wireframe 52, `CloseWhenLeft`, the flags before the first page, tests, docs, task row `done`.

**Next:** review round 1, without the goldens: the `screenshots` check is red till then. After the orchestrator has added
`golden-update` with its note: delete this file, record, and commit the goldens last, in one commit of golden files only.

**Goldens:** `DeleteAccountRequiredDialogsScreenshotTest`, its six `nextDay...` cases. Record with `scripts/screenshots.sh record`.
Six new files in `app/src/test/screenshots/`, no other may change: `DeleteAccountNextDay_` with `en_light`, `en_dark`, `da_light`,
`da_dark`, `da_light_font200`, `en_dark_font200`, each `.png`.

**Decisions (implementer):** a run that ends as "takes days" in the background closes the app then, so the next opening is a new
start (fix 1 of the row). On a day that was over before the deletion began no list is flagged, as the row says; words unchanged.

**Facts:** no Android emulator here, so the emulator tests are only compiled; CI runs them. `scripts/verify.sh --help` starts a full run.

**Open findings, waiting on the owner:** none.
