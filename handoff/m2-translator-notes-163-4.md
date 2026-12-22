# Handoff: M2-163.4 (branch m2/translator-notes-163-4)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Translator notes on the default `strings.xml` (docs/tasks.toml M2-163.4, docs/ANDROID-BEST-PRACTICES.md section 10).

## Done
- Gate test `StringResourceMarkupTest`, the markup and comments, checklist row and task status; self-review fixed (371d6af2).

## Next (in order)
1. Once #1309 has landed: merge `main` (merge commit) and mark up its new strings. The test fails on a bare `Tally`
   there; wrap it in `<xliff:g id="app_name">`, and add context comments where name and text do not say where a string shows.
2. Delete this file.

## Decisions made
- `values-da/` is not marked up: the task's test and the checklist deviation concern the default file (implementer).

## Commands to resume
```
git fetch origin m2/translator-notes-163-4 && git checkout m2/translator-notes-163-4
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- `verify.sh --fast` takes 15 to 20 minutes here: run it in the background. A push that touches app code runs the unit tests in pre-push.
