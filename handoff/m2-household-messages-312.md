# Handoff: M2-312, PR #1621 (branch m2/household-messages-312)
Done: A-02, A-03, A-06 (household field), A-07, A-08 and the self-review fixes. 489 counted lines before this file.
Next: record the goldens with `scripts/screenshots.sh record`, commit only the six `app/src/test/screenshots/HouseholdMembersInviteFailed_*.png` last.
The push is refused without the golden-update label: report blocked; the orchestrator adds it.
Screenshot test: `HouseholdScreenScreenshotTest` (state MembersInviteFailed; the error is now a snackbar).
If KSP fails with "files in snapshots differs": `./gradlew --stop; rm -rf app/build/kspCaches`.
