# Handoff: M2-197 (branch m2/pin-lists-197)

## Goal
Pin a list so it always comes first. STOPPED by the orchestrator: the owner decided that pins are kept on the server,
and archiving lists is added, so the feature is planned first (data model and rules). No PR was opened.

## Done (WIP, device-only design)
- Tests first (6bf2c47), then code (e585080); stories LIST-01.9 to 13, OQ-41 and the task row in the last commit.
- Spotless and detekt passed. The full verify.sh was stopped before it finished: unit tests are NOT verified.
- No goldens recorded. The stories and OQ-41 still say "on this device only", which the new decision overrides.

## Reusable by a server version
- Sorting: `pinnedFirst` in ListRows.kt (stable, both sort orders) with PinnedListsTest.
- Row mark: `ListRow.pinned`, ic_push_pin, HomeScreen mark with its TalkBack label, PinnedListRowTest.
- Menu: Pin/Unpin entry in OpenListScreen (also on a read-only list; a server write may change that), PinListMenuTest.
- Strings: lists_pinned, open_list_pin, open_list_unpin (English and Danish).
- ViewModel tests for pin order and toggle. Device storage in DataStoreLastOpenedStore would be replaced.

## Open self-review findings (all minor or nit)
- Privacy docs do not mention pins; no golden shows a pinned state; `pinned()` error branches are untested.
- Missing M2-197 trace tag on ReadOnlyOpenListScreenTest; PinnedListsTest tags LIST-01.10 and 13 it does not test.
- The counted size was at the 500-line limit.
