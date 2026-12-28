# Handoff: M2-270.8.2 / #1832 (branch m2/choose-order-270-8-2)
Code, tests and self-review are done; only the goldens are left (status is already "done").
Screenshot test: `ListMenuScreenshotTest`. Expected goldens: `app/src/test/screenshots/ListMenu*.png` (the new Sort order entry).
Record: `./gradlew :app:recordRoborazziDebug --tests '*ListMenuScreenshotTest'`, commit the pictures alone, last.
Then push nothing until the orchestrator has re-noted (the pre-push guard wants the golden-update label).
