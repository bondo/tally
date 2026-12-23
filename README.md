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

The `play-internal` workflow (M6-03) builds each commit of `main` that passed its checks: `:app:bundleRelease` with the real `google-services.json`, signed with the Play upload key and uploaded to the internal testing track of Google Play; the version code is the workflow's run number.
No runner waits for the checks (M2-208). `CI` and `Guards` each end with the job `play-wake`, which starts `play-internal` for that commit; its `green` job checks whether every run on the commit is green (M2-137, M2-165). If one still goes on, it ends green with nothing built, and that run wakes it again. The build is of that commit, never of a newer untested one, and a commit is taken once: a commit that was taken, or is older than one that was, is not built again. One run of `play-internal` waits at a time: a newer start, a re-run or a manual run replaces the waiting one, and the next green commit brings its change. If a green commit was not picked up, run `play-internal` by hand on `main` with the commit's full sha in the field `commit`: the `green` job checks it like any other. Do not re-run `play-wake` for it: that joins the queue of `CI` or `Guards` on `main` and cancels the run waiting there.
`CI` and `Guards` test `main` one run at a time (M2-193): a commit whose run a newer one replaced is skipped with a notice. A run cancelled after it got its turn (by hand, or a job timeout) counts as red, as does a cancelled one with nothing newer on `main`. A red run builds nothing: the next green merge brings the change to testers, or "Re-run failed jobs" on the red run, which starts the upload itself when it turns green (only when no run of that workflow is waiting on `main`: the re-run cancels it). An upload whose version code is not above the one on the track is refused.
It stays off, and each run ends green with a notice that names what is missing, until the owner's setup exists:
M6-O5 (Play developer account), MO-O10 (the upload key and the `play-internal` environment with its two secrets; the first run creates that environment with no rules, so set its deployment branches to `main` only before adding the secrets), MO-O11 (the app in Play Console and the first upload by hand),
MO-O12 (the upload service account through Workload Identity Federation; first, by owner decision 7452274390, change M1-O19's binding of the Firebase rules service account from the repository-wide principalSet to the single subject `repo:bondo@815615/tally@1452924413:environment:firebase-prod` (GitHub's immutable OIDC subject format; the repository's `sub` claim is not `repo:bondo/tally:...`), so the upload job's token cannot reach it; it turns the upload on), MO-O13 (the app signing key's fingerprints in Firebase) and MO-O14 (the Play Console declarations).
For MO-O11, run the workflow by hand (Actions, `play-internal`, Run workflow on `main`, commit left empty): a manual run builds `main`'s head, uploads nothing to Play and keeps the signed AAB as the artifact `tally-play-<run number>-<attempt>` for one day; download it from the run's Artifacts. If the run says that not every run has finished, run it again when they have.
A re-run keeps its run number, which Play refuses as a duplicate version code; the next green commit uploads again. After a failed build or upload, use "Re-run failed jobs" on the `play-internal` run (within the day it uploads the same AAB), not "Re-run all jobs": the commit is already taken (also while the setup is off), so that builds nothing.

Google sign-in on a Play install needs the SHA-1 of the certificate Play signs it with registered in Firebase as a fingerprint of the Android app, which creates the matching Android OAuth client (MO-05, #695); sign-in needs only the SHA-1. Its SHA-256 is for App Check's Play Integrity provider (MO-O8, #695 comment 7520834547) and for App Links (`site/.well-known/assetlinks.json`).
The app signing key is quantum-ready, and its "Download certificates" zip in Play Console holds three certificates (#695 comment 7520780779); keep all three registered, the two hybrid ones included:
`deployment_cert.der` (SHA-1 `10:81:0D:F1:EB:36:CA:2F:07:2A:BD:B1:40:A0:D2:FF:8D:4D:FA:C7`, SHA-256 `77:03:3F:78:86:5B:7D:28:18:2D:A1:64:6F:8A:6F:BC:0D:DA:6C:1D:0C:E0:5D:35:59:70:4C:F9:43:DE:85:0F`) is the one Play signs installs with, and the App signing page shows it only in the Digital Asset Links JSON;
`hybrid_classical_cert.der` (SHA-1 `DB:42:6C:11:42:71:36:14:2C:BE:8F:EB:5F:10:D6:10:05:30:16:B3`, the page's "Classical key") and `hybrid_pqc_cert.der` (SHA-1 `04:29:8E:64:70:DD:99:1A:A5:22:9A:CE:D3:58:31:1A:4A:33:3E:F9`, "Post-quantum cryptography key") are the two the page offers as buttons.
After a new or changed app signing key, register every certificate in that zip (at least `deployment_cert.der`), not only the two page buttons; `sha1sum` and `sha256sum` of a `.der` file give the fingerprints.
To confirm which certificate an install carries: `adb shell pm path dk.bjarkebjarke.tally`, `adb pull` the `base.apk` it names, then `apksigner verify --print-certs -v base.apk` (the signer's SHA-1; the source stamp is Google's, not an app key).
If it is not registered, the account picker closes and the app stays on sign-in with no message (the library reports Google's refusal as a cancel), and `adb logcat` shows `[status=UNREGISTERED_ON_API_CONSOLE]` from `Auth.Api.Credentials`.
