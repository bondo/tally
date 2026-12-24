#!/usr/bin/env bash
# Roborazzi screenshot goldens of :app (M1-03). Exact match, no tolerance (the options live in the test helper).
# Usage: scripts/screenshots.sh verify   fail on any pixel difference from the goldens in app/src/test/screenshots
#        scripts/screenshots.sh record   rewrite the goldens (a PR that changes them needs the golden-update label)
set -euo pipefail
cd "$(dirname "$0")/.."

DIFFS=app/build/outputs/roborazzi

case "${1:-} ${2:-}" in
  "verify ")
    rm -rf "$DIFFS"
    # M2-209: only the screenshot tests; the unit job runs every app test. verifyRoborazziDebug takes no --tests, so the test task
    # runs in verify mode. A class that compares a golden must match a filter (scripts/check_screenshots.py).
    if ! ./gradlew -q --console=plain :app:testDebugUnitTest -Proborazzi.test.verify=true --tests '*ScreenshotTest' --tests '*.LauncherIconRenderTest'; then
      echo "screenshots: verify failed; actual and compare images are in $DIFFS (CI uploads them as screenshot-diffs)"
      # M1-137, see #436: name the failing tests (class.method) in the log and, in CI, the job summary.
      python3 -I scripts/failing_tests.py ${GITHUB_STEP_SUMMARY:+--summary "$GITHUB_STEP_SUMMARY"} app/build/test-results || true
      exit 1
    fi
    ;;
  "record ")
    ./gradlew -q --console=plain :app:recordRoborazziDebug
    ;;
  *)
    echo "Usage: scripts/screenshots.sh verify|record" >&2
    exit 2
    ;;
esac
