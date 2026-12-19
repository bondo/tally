# Handoff: m2/device-coverage-export-58 (M2-58)

State: ExportListsTest written (JSON, CSV, no uid or email, cancelled picker, offline via svc wifi/data). verify.sh --fast green; not run on an emulator here, the ui job is its first run.
Next: if the ui job fails, read its log with gh api repos/bondo/tally/actions/jobs/<id>/logs. Known flakes #1031/#1052/#1057/#1061: one ui rerun per head.
