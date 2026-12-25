# Handoff: M3-05.2 (branch m3/undo-redo-wiring-05-2, starts at 397af95 of #1585)
Next: PR #1606 (draft, `main` merged at 8309ed7). Only the goldens are left; the push needs `golden-update`.
Goldens: `OpenListScreenshotTest`; `scripts/screenshots.sh record`; commit the PNGs alone and last, push nothing after.
Expected, 39 files in `app/src/test/screenshots/`:
33 changed (two buttons): `OpenListCollection_*` 7, `OpenListPlain_*` 7, `OpenListEmpty_*` 7, `OpenListDropped_*` 6,
`OpenListNoneHad_*` 6. 6 new: `OpenListUndone_{en,da}_{light,dark}`, `_da_light_font200`, `_en_dark_font200`.
Unchanged: `OpenListReadOnly_*`, `OpenListNotOnPhone_*`.
PR body: `verify.sh --fast` on 8309ed7 passed, 947 s wall-clock; no full local run (CI `unit`). There the
`OpenList*`, `Step*Test` and `UndoRedoScreenTest` classes passed. Self-review: 2 minors fixed (no test of its own for
an answer after the list was left). Nits kept: `said` repeats `stepText`'s null branch; `listState()` is inlined into
`uiState`; ITEM-06.7 and .8 not tagged. Delete this file once the orchestrator allows pushes again.
