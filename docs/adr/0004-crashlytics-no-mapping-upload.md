# ADR 0004: Release crash traces stay obfuscated (no Crashlytics mapping upload)

Status: accepted (M1-122.1, issue 540). Re-evaluate before the first external tester (M2) or when release crash reports
start to be read.

## Context
Release builds are minified (`isMinifyEnabled = true`). Crashlytics refuses to start without a build ID, and only its Gradle
plugin generates one (and uploads the R8 mapping). The plugin is not applied, so `app/src/main/res/values/crashlytics.xml`
fixes the ID `tally-no-mapping-upload`. Every release report is obfuscated and reports cannot be told apart by build.
Collection is off until the user opts in (privacy Q3), so the volume of reports is small.

## Decision
Accept the residual for now. Applying the plugin is not a change an agent session can finish:
* the mapping upload runs in the release build, whose workflow (`.github/workflows/play-internal.yml`) is a process file
  that only a `TALLY_TASK=tooling` session or the owner edits;
* the plugin classpath needs a regenerated `gradle/verification-metadata.xml`, which ADR 0003 leaves to the owner's merge;
* the upload needs the real `google-services.json` (M1-O1, already a workflow secret) and may need a further credential,
  which is the owner's to grant.

## Consequences
* Release stack traces are obfuscated. Debug and local reproduction are unaffected; the R8 `mapping.txt` of a release build
  can be kept from the build and used to retrace a report by hand (`retrace`).
* The fix, when taken: apply the Crashlytics Gradle plugin, delete `crashlytics.xml` and its `tools:keep`, upload the
  mapping from the release workflow, keep `firebase_crashlytics_collection_enabled=false` and the debug build not
  uploading.
