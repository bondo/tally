# M3-13: an account deletion closes the person's own logs, and says when it takes days (branch m3/own-logs-closed-13)
Delete this file in the PR's final commit. PR #1971. Code, tests, docs and task rows are done.

## Open
1. Size: 2,036 counted lines, 1,093 of them the generated `compat-10.json`. The orchestrator decides: `big-pr`, or the
   split by topic: (a) the own logs with `compat-10`; (b) `OwnLists`/`NextDay` and the dialog of wireframe 52.
2. Review rounds.
3. Goldens, last, in one commit of PNGs only, after the orchestrator's golden-update note.
   Tests: `DeleteAccountRequiredDialogsScreenshotTest` (the six `nextDay...` cases). Record: `scripts/screenshots.sh record`.
   Six new files in `app/src/test/screenshots/`, no other may change:
   `DeleteAccountNextDay_{en,da}_{light,dark}.png`, `DeleteAccountNextDay_{da_light,en_dark}_font200.png`.
4. Texts (en, da) go to the owner before the merge; they are word for word those of wireframe 52.

## Facts that save time
- No Android emulator here (no KVM): `OwnLogsEmulatorTest` and the changed emulator tests run only in CI's `ui` job.
- The rules tests run here: `cd firebase && npm ci && npx firebase emulators:exec --only firestore --project demo-tally "npx jest compat-run"`.
- `FirestoreAccountLists` is at detekt's limit of 11 functions, `DeleteAccountViewModelTest` at its class size limit.
