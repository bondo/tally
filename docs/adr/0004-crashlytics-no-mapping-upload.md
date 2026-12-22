# ADR 0004: Release crash traces name the app's classes and methods (no Crashlytics mapping upload)

Status: accepted (M1-122.1, issue 540); changed by M2-178 (2026-12, issue 540): names are no longer obfuscated. Take the later
step below when a crash report with class and method names is not enough to find the fault.

## Context
Release builds are minified (`isMinifyEnabled = true`). Crashlytics refuses to start without a build ID, and only its Gradle
plugin generates one (and uploads the R8 mapping). The plugin is not applied, so `app/src/main/res/values/crashlytics.xml`
fixes the ID `tally-no-mapping-upload`. Until M2-178 every release report was therefore obfuscated: of the 844
app classes left in the APK, 2 had their own name. Collection is off until the user opts in (privacy Q3), so the volume of reports is small.

## Decision
1. **R8 keeps the names** (`-dontobfuscate` in `app/proguard-rules.pro`, M2-178). The repository is public, so hiding names
   protects nothing. Shrinking and optimization stay on. The release gate (`scripts/test_google_services_release_gate.py`)
   checks the names in the release build.
2. **No mapping upload for now.** Applying the plugin is not a change an agent session can finish:
   * the mapping upload runs in the release build, whose workflow (`.github/workflows/play-internal.yml`) is a process file
     that only a `TALLY_TASK=tooling` session or the owner edits;
   * the plugin classpath needs a regenerated `gradle/verification-metadata.xml`, which ADR 0003 leaves to the owner's merge;
   * the upload needs the real `google-services.json` (M1-O1, already a workflow secret) and may need a further credential,
     which is the owner's to grant.

## Consequences
* Every app class in the release APK, and every method in it, has its source name. The APK grows from 3.83 MB to 3.90 MB (the unsigned
  `:app:assembleRelease` with the stand-in config, the same machine and the same source but for this rule).
* What names alone do not give:
  * **exact line numbers**: a frame's number is R8's own, not the source's, and a method R8 inlined shows as its caller;
  * **the class, where R8 merged or moved code**: optimization puts code of about 500 app classes (three in four are lambdas and
    other nested classes) into another class, for some of them a library's. A moved function keeps its own name (`OpenListScreen`
    shows in `HaveBoxKt`), but a merged lambda's frame is in the other class, as plain `invoke`
    or as `invoke$<original class>`.
* Nearly every frame carries the build's mapping ID (`r8-map-id-...`, `pg_map_id` in `mapping.txt`) and each Play build has its own version
  code, so reports can be told apart by build, and a report can be retraced by hand (`retrace`) with the mapping of that build:
  the AAB uploaded to Play carries it in its bundle metadata (`proguard.map`); CI keeps no copy.
* The later step, for exact lines and classes: apply the Crashlytics Gradle plugin, delete `crashlytics.xml` and its `tools:keep`,
  upload the mapping from the release workflow, keep `firebase_crashlytics_collection_enabled=false` and the debug build not
  uploading.
* A middle step, measured and not taken in M2-178: `-keep,allowshrinking,allowobfuscation,allowaccessmodification class
  dk.bjarkebjarke.tally.**` stops R8 merging the app's classes, so functions stay in their own class (3.93 MB). It turns an
  optimization off for every app class, its effect on start-up is not measured, and a moved function can be found by its name.
