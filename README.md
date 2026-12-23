# Tally

Shared household lists for Android. See docs/PLAN.md for the plan. Run `scripts/verify.sh` to check your changes.

## Status

![Project status: milestone progress, current tasks, owner queue and blockers](https://raw.githubusercontent.com/bondo/tally/status/status.svg)

![Open tasks and their dependencies: one band per milestone, an arrow from each dependency to the task that waits on it, coloured by state](https://raw.githubusercontent.com/bondo/tally/status/status-graph.svg)

Each milestone is a card with its name (like "M0.5 Product design and guardrails"), a progress bar and its open tasks,
with what each one waits on; blockers and the owner queue are at the bottom. The full detail (every task with its
dependencies, owner and PR, plus a dependency graph per milestone) is on [the status detail page](https://github.com/bondo/tally/blob/status/status.md). Updated by a workflow every 30 minutes and
when issues change or `main` is pushed; how it works and what the markers mean: docs/STATUS.md.

The second picture is the dependency graph of the tasks that are not done: arrows run from a dependency to the task
that waits on it, transitive arrows are left out, and each milestone band says how many of its tasks are done.

## Unit test reports

When the unit test step of the `unit` job fails (pull request or push), CI keeps its unit test reports (the JUnit XML, with the failing class's output) as the artifact `unit-test-reports-<attempt>` for 7 days; a passing run uploads nothing (M1-164).

## Play internal track

Each merge to `main` runs the `play-internal` workflow (M6-03): it waits until the `CI` and `Guards` runs on that commit are both green (M2-137, M2-165), then builds `:app:bundleRelease` with the real `google-services.json`, signs it with the Play upload key and uploads it to the internal testing track of Google Play; the version code is the workflow's run number.
It handles one merge at a time. When several land close together, the newest one waiting replaces the older ones waiting, and each build is of the commit whose two runs passed, never of a newer untested one.
`CI` and `Guards` also test `main` one run at a time (M2-193): a commit whose run a newer one replaced is skipped, its `play-internal` run ends green with a notice and nothing built, and the newer commit's run takes over. A run cancelled after it got its turn (by hand, or a job timeout) counts as red, as does a cancelled one with nothing newer on `main`. When either run is red, the `green` job fails and nothing is built or uploaded: the next green merge brings the change to testers, or, when a re-run turned the red one green, "Re-run failed jobs" on the `play-internal` run. Re-run only when no newer `play-internal` run is running or waiting: a re-run cancels the one waiting, and the newer run brings the change anyway. An upload whose version code is not above the one on the track is refused.
It stays off, and each run ends green with a notice that names what is missing, until the owner's setup exists:
M6-O5 (Play developer account), MO-O10 (the upload key and the `play-internal` environment with its two secrets; the first run creates that environment with no rules, so set its deployment branches to `main` only before adding the secrets), MO-O11 (the app in Play Console and the first upload by hand),
MO-O12 (the upload service account through Workload Identity Federation; first, by owner decision 7452274390, change M1-O19's binding of the Firebase rules service account from the repository-wide principalSet to the single subject `repo:bondo@815615/tally@1452924413:environment:firebase-prod` (GitHub's immutable OIDC subject format; the repository's `sub` claim is not `repo:bondo/tally:...`), so the upload job's token cannot reach it; it turns the upload on), MO-O13 (the app signing key's fingerprints in Firebase) and MO-O14 (the Play Console declarations).
For MO-O11, run the workflow by hand (Actions, `play-internal`, Run workflow on `main`): a manual run uploads nothing to Play and keeps the signed AAB as the artifact `tally-play-<run number>-<attempt>` for one day; download it from the run's Artifacts. If the run says the commit was replaced, run it again.
A re-run keeps its run number, which Play refuses as a duplicate version code; the next merge to `main` uploads again. After a failed upload, "Re-run failed jobs" within the day uploads the same AAB again.

Google sign-in on a Play install needs the SHA-1 of the certificate Play signs it with registered in Firebase as a fingerprint of the Android app, which creates the matching Android OAuth client (MO-05, #695); sign-in needs only the SHA-1. Its SHA-256 is for App Check's Play Integrity provider (MO-O8, #695 comment 7520834547) and for App Links (`site/.well-known/assetlinks.json`).
The app signing key is quantum-ready, and its "Download certificates" zip in Play Console holds three certificates (#695 comment 7520780779); keep all three registered, the two hybrid ones included:
`deployment_cert.der` (SHA-1 `10:81:0D:F1:EB:36:CA:2F:07:2A:BD:B1:40:A0:D2:FF:8D:4D:FA:C7`, SHA-256 `77:03:3F:78:86:5B:7D:28:18:2D:A1:64:6F:8A:6F:BC:0D:DA:6C:1D:0C:E0:5D:35:59:70:4C:F9:43:DE:85:0F`) is the one Play signs installs with, and the App signing page shows it only in the Digital Asset Links JSON;
`hybrid_classical_cert.der` (SHA-1 `DB:42:6C:11:42:71:36:14:2C:BE:8F:EB:5F:10:D6:10:05:30:16:B3`, the page's "Classical key") and `hybrid_pqc_cert.der` (SHA-1 `04:29:8E:64:70:DD:99:1A:A5:22:9A:CE:D3:58:31:1A:4A:33:3E:F9`, "Post-quantum cryptography key") are the two the page offers as buttons.
After a new or changed app signing key, register every certificate in that zip (at least `deployment_cert.der`), not only the two page buttons; `sha1sum` and `sha256sum` of a `.der` file give the fingerprints.
To confirm which certificate an install carries: `adb shell pm path dk.bjarkebjarke.tally`, `adb pull` the `base.apk` it names, then `apksigner verify --print-certs -v base.apk` (the signer's SHA-1; the source stamp is Google's, not an app key).
If it is not registered, the account picker closes and the app stays on sign-in with no message (the library reports Google's refusal as a cancel), and `adb logcat` shows `[status=UNREGISTERED_ON_API_CONSOLE]` from `Auth.Api.Credentials`.
