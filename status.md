# Tally status detail

Milestones, their tasks, what each open task waits on, and every blocker, generated from `docs/tasks.toml` and the open PRs and issues. The picture on the front page (`status.svg`) shows the same state. Status words: **done**, **ready** (all dependencies met), **in progress** (an open PR names the task), **blocked** (unmet dependencies or a `blocked` label), **owner to-do** (needs the owner), **parked** (deferred by an owner decision, not ready).

## Overview

| Milestone | Name | Done | Open |
|---|---|---|---|
| M0 | Foundation and process | 28/28 (100%) | 0 |
| M0.5 | Product design and guardrails | 35/35 (100%) | 0 |
| M1 | Accounts and households | 353/355 (99%) | 2 |
| M2 | Inventory lists | 665/695 (95%) | 30 |
| M3 | Undo, redo and a log of changes | 102/127 (80%) | 25 |
| M4 | Packing lists and trips | 7/29 (24%) | 22 |
| M5 | Barcode scanning | not planned yet | 0 |
| M6 | Release | 83/87 (95%) | 4 |
| MO | Owner backlog | 28/38 (73%) | 10 |

## M0 Foundation and process

Gradle skeleton, CI, hooks, review loop and agent setup, proven green on a hello-world app.

**Progress:** 28/28 done (100%), 0 open.

### Tasks

| Task | Title | Status | Depends on | Who | PR |
|---|---|---|---|---|---|
| M0-11 | Tooling session B&#58; align REVIEW.md, CLAUDE.md, agents/prompts, handoff template with ORCHESTR… | done | M0-04, M0-05, M0-10, M0-12 | implementer | [#80](https://github.com/bondo/tally/issues/80) |
| M0-13 | Process and tooling review (#20)&#58; written review in docs/, prioritised proposals with effort an… | done | none | process | [#33](https://github.com/bondo/tally/issues/33) |
| M0-14 | Turn the proposals the owner adopts (M0-O11) into PR-sized tasks with dependencies; open follow… | done | M0-13, M0-O11 | planner | [#37](https://github.com/bondo/tally/issues/37) |
| M0-FU | Follow-up burn-down for M0 (close or re-defer each open follow-up targeting M0) | done | M0-11, M0-13, M0-14, M0-01, M0-02, M0-03, M0-04, M0-05, M0-06, M0-07, M0-08, M0-09, M0-10, M0-12, M0-15, M0-16 | implementer |  |
| M0-01 | Implementation plan (docs/PLAN.md), 4 review rounds | done | none | planner | [#1](https://github.com/bondo/tally/issues/1) |
| M0-02 | Gradle skeleton, version catalog, spotless/detekt/lint/Kover | done | M0-01 | implementer | [#1](https://github.com/bondo/tally/issues/1) |
| M0-03 | Batch 1&#58; verify/guards/hooks, Firebase emulator + deny tests, CI, Dependabot, PR template, CODEO… | done | M0-02 | implementer | [#1](https://github.com/bondo/tally/issues/1) |
| M0-04 | REVIEW.md and CLAUDE.md | done | M0-03 | implementer | [#1](https://github.com/bondo/tally/issues/1) |
| M0-05 | Agent setup&#58; roles.yaml, prompts, .claude settings and hooks, status line, handoff template, me… | done | M0-03 | implementer | [#1](https://github.com/bondo/tally/issues/1) |
| M0-06 | detekt 2.x vs 1.23 ADR, Kover on &#58;app, dark theme | done | M0-03 | implementer | [#1](https://github.com/bondo/tally/issues/1) |
| M0-07 | Prove the gates&#58; CI green on GitHub, a deliberately broken commit fails CI, then revert | done | M0-04, M0-05, M0-06, M0-O1 | implementer | [#1](https://github.com/bondo/tally/issues/1) |
| M0-08 | Branch-protection guide for the owner | done | M0-03 | implementer | [#34](https://github.com/bondo/tally/issues/34) |
| M0-09 | Orchestration process&#58; docs/ORCHESTRATION.md, state template, task graph + scripts/tasks.py | done | none | process | [#16](https://github.com/bondo/tally/issues/16) |
| M0-10 | Tooling session A&#58; run tasks.py and its tests in CI and verify.sh; CODEOWNERS for the process docs | done | none | implementer | [#35](https://github.com/bondo/tally/issues/35) |
| M0-12 | Follow-ups process&#58; docs/FOLLOW-UPS.md, tasks.py follow-up counts and burn-down checks | done | none | process | [#16](https://github.com/bondo/tally/issues/16) |
| M0-15 | Lower the big-pr diff cap in ci.yml from 6000 to 1500 (D2) | done | M0-O11 | implementer | [#36](https://github.com/bondo/tally/issues/36) |
| M0-16 | Close follow-ups #21-#26 as by-design once branch protection is confirmed on (D1) | done | M0-O6 | process |  |
| M0-O1 | Add the big-pr label to PR #1 | done | none | owner |  |
| M0-O2 | Set the default branch to main | done | none | owner |  |
| M0-O3 | Make the repository public | done | none | owner |  |
| M0-O4 | Confirm the CODEOWNERS handle | done | M0-03 | owner |  |
| M0-O5 | Decide how the orchestration branch lands (merge into the PR #1 branch or a separate PR) | done | none | owner |  |
| M0-O6 | Turn on branch protection for main using the guide | done | M0-08, M0-O2 | owner |  |
| M0-O10 | Create the follow-up labels (follow-up, severity&#58;*, target&#58;*, area&#58;*, owner-ok) | done | none | owner |  |
| M0-O7 | Squash-merge PR #1 (M0) | done | M0-04, M0-05, M0-06, M0-07, M0-08, M0-O1, M0-O4, M0-O5 | owner | [#1](https://github.com/bondo/tally/issues/1) |
| M0-O8 | Retarget PR #16 to main after #1 merges, then squash-merge it | done | M0-O7, M0-09, M0-10, M0-11, M0-12, M0-FU | owner | [#16](https://github.com/bondo/tally/issues/16) |
| M0-O11 | Decide which proposals from the #20 process and tooling review to adopt | done | M0-13 | owner |  |
| M0-O9 | Create the GitHub labels orchestrator-state and owner-todo | done | none | owner |  |

### Open tasks and what blocks them

Nothing open.

## M0.5 Product design and guardrails

User stories, app flow, design tokens and the test, lint and review guardrails, signed off by the owner.

**Progress:** 35/35 done (100%), 0 open.

### Tasks

| Task | Title | Status | Depends on | Who | PR |
|---|---|---|---|---|---|
| M0.5-28 | R6 retro of M0.5&#58; compare the Agent Usage Redesign pilot with its baseline and propose at most … | done | M0.5-01, M0.5-02, M0.5-03, M0.5-04, M0.5-05, M0.5-06, M0.5-07, M0.5-08, M0.5-09, M0.5-10, M0.5-11, M0.5-12, M0.5-13, M0.5-14, M0.5-15, M0.5-27, M0.5-16, M0.5-17, M0.5-18, M0.5-19, M0.5-20, M0.5-21, M0.5-22, M0.5-23, M0.5-24, M0.5-25, M0.5-26, M0.5-29 | retro | [#137](https://github.com/bondo/tally/issues/137) |
| M0.5-03 | Screen wireframes and design tokens (colors, type, spacing, dark mode) as an artifact | done | M0.5-01, M0.5-16 | planner | [#113](https://github.com/bondo/tally/issues/113) |
| M0.5-25 | Orchestrator prompt&#58; R3 weekly digest step, ledger row after each review, R10 owner-todo per … | done | M0.5-19, M0.5-21, M0.5-23 | implementer | [#74](https://github.com/bondo/tally/issues/74) |
| M0.5-15 | Prompts&#58; design-reviewer role and checklist, PR-body refresh, delta review, environment pick (P… | done | M0-11, M0.5-14, M0.5-23 | implementer | [#83](https://github.com/bondo/tally/issues/83) |
| M0.5-01 | User stories with acceptance criteria (docs/product/stories.md) | done | all of M0 | planner | [#94](https://github.com/bondo/tally/issues/94) |
| M0.5-02 | App-flow diagram (docs/product/flow.md, Mermaid) | done | M0.5-01 | planner | [#103](https://github.com/bondo/tally/issues/103) |
| M0.5-04 | App and repo name shortlist (#17)&#58; 5-8 candidates with Play Store, GitHub and domain availabilit… | done | all of M0 | planner | [#77](https://github.com/bondo/tally/issues/77) |
| M0.5-05 | guards.sh&#58; suppressions of new linters (noqa, type&#58; ignore, eslint-disable, &#64;ts-*, coverage, for… | done | M0-O11 | implementer | [#43](https://github.com/bondo/tally/issues/43) |
| M0.5-06 | CI&#58; shellcheck, actionlint, zizmor; SHA-pin actions; persist-credentials false (P2) | done | M0.5-05 | implementer | [#102](https://github.com/bondo/tally/issues/102) |
| M0.5-07 | ruff check (E,F,W,B,UP,SIM) and mypy (default) for scripts/, in verify.sh and CI (P3) | done | M0.5-05, M0-10 | implementer | [#79](https://github.com/bondo/tally/issues/79) |
| M0.5-08 | Firebase rules tests to strict TypeScript, ESLint strictTypeChecked and Prettier (P4, P5) | done | M0.5-05 | implementer | [#96](https://github.com/bondo/tally/issues/96) |
| M0.5-09 | Kotlin allWarningsAsErrors in all modules (P6) | done | M0-O11 | implementer | [#47](https://github.com/bondo/tally/issues/47) |
| M0.5-10 | licensee with the owner's allowlist (P8, D3)&#58; Apache-2.0, MIT, BSD-2-Clause, BSD-3-Clause; Goog… | done | M0.5-09 | implementer | [#84](https://github.com/bondo/tally/issues/84) |
| M0.5-11 | Konsist&#58; no floating point in core/domain, no raw colors/dp in UI; network-blocking JUnit extens… | done | M0-O11 | implementer | [#59](https://github.com/bondo/tally/issues/59) |
| M0.5-12 | Docs check&#58; relative links and backticked repo paths exist, planned paths allowlisted (P12) | done | M0.5-05, M0-11 | implementer | [#78](https://github.com/bondo/tally/issues/78) |
| M0.5-13 | Metrics&#58; orchestrator CSV comments per ORCHESTRATION 6 and scripts/agent_metrics.py to docs/age… | done | M0-O11 | implementer | [#58](https://github.com/bondo/tally/issues/58) |
| M0.5-14 | ORCHESTRATION.md retro changes&#58; delta review, one batch per PR, env pick, default deferral, early… | done | M0-O11 | process | [#41](https://github.com/bondo/tally/issues/41) |
| M0.5-FU | Follow-up burn-down for M0.5 | done | M0.5-28, M0.5-03, M0.5-25, M0.5-15, M0.5-01, M0.5-02, M0.5-04, M0.5-05, M0.5-06, M0.5-07, M0.5-08, M0.5-09, M0.5-10, M0.5-11, M0.5-12, M0.5-13, M0.5-14, M0.5-27, M0.5-16, M0.5-17, M0.5-18, M0.5-19, M0.5-20, M0.5-21, M0.5-22, M0.5-23, M0.5-24, M0.5-26, M0.5-29 | implementer |  |
| M0.5-27 | Status picture on the README&#58; scripts render docs/tasks.toml plus PR and issue state to an SVG, a… | done | none | implementer | [#71](https://github.com/bondo/tally/issues/71) |
| M0.5-O1 | Approve stories, flow and design | done | M0.5-01, M0.5-02, M0.5-03 | owner |  |
| M0.5-O2 | Pick the app and repo name from the shortlist | done | M0.5-04 | owner | [#77](https://github.com/bondo/tally/issues/77) |
| M0.5-O3 | Log collaborator decisions D1-D7, create the five labels, check Actions settings (C5) | done | none | owner |  |
| M0.5-16 | COLLABORATING.md plus ORCHESTRATION, PLAN and orchestrator-state changes for the collaborator | done | M0.5-O3 | process | [#55](https://github.com/bondo/tally/issues/55) |
| M0.5-17 | Issue forms for feedback, ideas and questions, with a test that parses them | done | M0.5-O3 | implementer | [#56](https://github.com/bondo/tally/issues/56) |
| M0.5-18 | scripts/collab_inbox.py&#58; digest of trusted collaborator activity since a time, from saved API JSON | done | M0.5-17 | implementer | [#64](https://github.com/bondo/tally/issues/64) |
| M0.5-19 | Orchestrator and worker prompts&#58; inbox and accident-check wake steps, tiers, fenced text, label … | done | M0.5-16, M0.5-18 | implementer | [#67](https://github.com/bondo/tally/issues/67) |
| M0.5-20 | docs/ANDROID-BEST-PRACTICES.md&#58; checklist from Google's Android guidance, enforced vs reviewer-c… | done | none | process | [#62](https://github.com/bondo/tally/issues/62) |
| M0.5-21 | Usage-limit handling&#58; ORCHESTRATION pause protocol, early warning, limit failures are not stalls… | done | M0.5-13 | process | [#63](https://github.com/bondo/tally/issues/63) |
| M0.5-22 | CLAUDE.md&#58; allow one reviewer session to review several small docs-only PRs (the pending bulle… | done | M0.5-21 | implementer | [#93](https://github.com/bondo/tally/issues/93) |
| M0.5-23 | docs/reviews/README.md&#58; review catalogue R1-R12, procedures, visual-quality rubric, meta-revie… | done | M0.5-21 | implementer | [#72](https://github.com/bondo/tally/issues/72) |
| M0.5-24 | scripts/agent_metrics.py&#58; &#96;review&#96; row type (ledger of docs/reviews/README.md section 5), fai… | done | M0.5-23 | implementer | [#73](https://github.com/bondo/tally/issues/73) |
| M0.5-26 | REVIEW.md&#58; R9 visual-rubric item (agent score below 3 is a minor finding) and R7 rules allow/… | done | M0.5-03, M0.5-15, M0.5-23 | implementer | [#133](https://github.com/bondo/tally/issues/133) |
| M0.5-O4 | Collaborator invite sent and accepted | done | M0.5-19, M0.5-O3 | owner |  |
| M0.5-O5 | Confirm the collaborator's 2FA and run the live test | done | M0.5-O4 | owner |  |
| M0.5-29 | File-size guard in scripts/guards.sh&#58; an added or changed file over 1 MB, or a PNG over 300 KB out… | done | none | implementer | [#141](https://github.com/bondo/tally/issues/141) |

### Open tasks and what blocks them

Nothing open.

## M1 Accounts and households

Google and email sign-in, households, invite links, members and ownership, with rules tests.

**Progress:** 353/355 done (99%), 2 open.

### Tasks

| Task | Title | Status | Depends on | Who | PR |
|---|---|---|---|---|---|
| M1-121 | Auth data&#58; email and password over Firebase in &#58;core&#58;data (Auth emulator tests for each case), H… | done | M1-15 | implementer | [#423](https://github.com/bondo/tally/issues/423) |
| M1-164 | Tooling&#58; CI keeps the unit test reports of a failing run (JUnit XML and the failing class's stdout… | done | M1-137 | implementer | [#465](https://github.com/bondo/tally/issues/465) |
| M1-154 | Google sign-in on in v1&#58; turn M1-86's switch on, so the Google button and the Google hint show | done | M3-O1, M3-O2, M1-130 | implementer |  |
| M1-156 | Tooling&#58; scripts/orch_wake.py part 1&#58; one wake digest of the ready query, the state validation an… | done | M1-152 | implementer |  |
| M1-169 | Tooling&#58; scripts/orch_wake.py part 1b&#58; fetch the wake inputs with gh and git (REST only), and po… | done | M1-156 | implementer |  |
| M1-157 | Tooling&#58; orch_wake.py part 2&#58; the 7.6 item 2 accident check and the open PRs' draft, CI and merg… | done | M1-156, M1-169, M1-177 | implementer |  |
| M1-179 | Tooling&#58; scripts/spawn_msg.py part 2&#58; the reviewer spawn message from PR data | done | M1-161 | implementer |  |
| M1-186 | Household notices wiring&#58; the household-name copy's deletion in the sign-out (step 3), the self-h… | done | M1-102, M1-187 | implementer |  |
| M1-187 | Household data 1e&#58; the self-heal's Firestore reads and clear, FirestoreHouseholdStart (emulator) | done | M1-102 | implementer |  |
| M1-170 | Tooling&#58; static site builder for tally.bjarkebjarke.dk&#58; site/ placeholder index, en/da privacy page… | done | none | implementer |  |
| M1-172 | Tooling&#58; fix the main-push signer check of the M1-153 debug APK step (apksigner 37's output form… | done | M1-153 | implementer |  |
| M1-79 | State issue part C&#58; ORCHESTRATION.md 2, 3, 4.3, 5 and orchestrator-state.md for the JSON block, r… | done | M1-77, M1-78, M1-80 | process | [#365](https://github.com/bondo/tally/issues/365) |
| M1-222 | Guard burn-down&#58; runners of a command string or program, brace/glob/tilde expansion (#283, #284) | done | none | implementer |  |
| M1-O6 | Deploy firestore.rules to the real project after each merged rules PR and before each tester build | done | M1-O1, M1-11, M1-O19, M1-127 | owner |  |
| M1-130 | Google cases over Firebase (split from M1-121)&#58; the non-Gmail collision message and the OQ-34(b… | done | M1-121 | implementer | [#495](https://github.com/bondo/tally/issues/495) |
| M1-91 | Tooling&#58; hooks and status line read TALLY_* env names; TALLY_TASK=tooling accepted next to LISTICL… | done | none | implementer | [#389](https://github.com/bondo/tally/issues/389) |
| M1-92 | Tooling&#58; process docs, prompts and status output say Tally; new sessions get tally&#58;* tags | done | none | implementer | [#388](https://github.com/bondo/tally/issues/388) |
| M1-124 | Mutation testing without gradle-pitest-plugin&#58; a build-logic PIT task that works with isolated … | done | M1-05 | implementer |  |
| M1-O19 | Owner&#58; set up the keyless rules deploy (service account, Workload Identity Federation, firebase-p… | done | M1-O1 | owner |  |
| M1-127 | Tooling&#58; CI workflow that deploys firestore.rules from main after a merge that changes it, key… | done | M1-O19, M1-133 | implementer |  |
| M1-182 | Tooling&#58; merge_ready.py&#58; the owner-decided CodeQL case refuses when the CodeQL check runs on the… | done | none | implementer | [#524](https://github.com/bondo/tally/issues/524) |
| M1-240 | Tooling&#58; agent_metrics.py digest and ledger for the R3 weekly digest and the review ledger | done | M1-234, M1-235, M1-236 | implementer |  |
| M1-220 | Process&#58; merge_ready.py refuses a merge when main changed a file the PR also changes since the … | done | none | implementer |  |
| M1-271 | Tooling&#58; close follow-ups on merge (merge_ready.py), drift line for the ones a merge missed (o… | done | none | implementer |  |
| M1-252 | Tooling&#58; guard hardening&#58; protect ~/.claude, config.worktree, extensions.* and core.hooksPath; den… | done | none | implementer |  |
| M1-243 | Process&#58; the orchestrator's low-risk record is gated by approve_facts.py --low-risk; the approver… | done | M1-233 | implementer | [#894](https://github.com/bondo/tally/issues/894) |
| M1-204 | Cost rules (owner decision 7457791636)&#58; fewer orchestrator wakes, Sonnet-first implementers, S… | done | none | implementer |  |
| M1-254 | Tooling&#58; pipeline end-to-end test of the review and merge scripts against a fake gh (#937 proposa… | done | M1-249, M1-251 | implementer |  |
| M1-235 | Tooling&#58; orch_wake.py --me SESSION prints the lock verdict (5.3 arbitration and presumed-dead ag… | done | M1-231, M1-232, M1-233, M1-234 | implementer |  |
| M1-205 | Tooling&#58; guards.sh does not read a formatter's rewrap of a check setting as removed | done | none | implementer | [#661](https://github.com/bondo/tally/issues/661) |
| M1-255 | Tooling&#58; the orchestrator delegates read-heavy lookups to cheap subagents (CI triage, split and fin… | done | none | implementer | [#991](https://github.com/bondo/tally/issues/991) |
| M1-228 | Tooling&#58; accident_check.py (c) accepts a golden-update note whose SHA differs from the head only … | done | none | implementer |  |
| M1-198 | Tooling&#58; the Gradle gate self-tests get their own CI job (selftests), so the static job's 30 minu… | done | none | implementer |  |
| M1-208 | Tooling&#58; script the mechanical orchestrator steps (agent_metrics.py pacing line over state issues… | done | M1-191, M1-201 | implementer | [#672](https://github.com/bondo/tally/issues/672) |
| M1-239 | Tooling&#58; scripts/usage_gate.py prints the 7.7.1 decision (Usage line, throttle stage, action, remi… | done | M1-234, M1-235, M1-236 | implementer |  |
| M1-189 | Process&#58; move the D5 collaborator-side merge texts (ORCHESTRATION §1.1 collaborator paragraph and… | done | M1-188 | implementer |  |
| M1-82 | Firestore source for the minimum app version&#58; config/app.minVersionCode bound in GateModule | done | M1-27, M1-88 | implementer | [#391](https://github.com/bondo/tally/issues/391) |
| M1-66 | Auth wiring 1&#58; Credential Manager wrapper (Sign in with Google button flow) in &#58;core&#58;data, &#58;ap… | done | M1-67, M1-O14 | implementer | [#368](https://github.com/bondo/tally/issues/368) |
| M1-99 | Sign-in UI part 2 (split from M1-16)&#58; wireframe 01 look (mark, icons, grouped buttons), inset … | done | M1-16 | implementer |  |
| M1-139 | Email UI part 1b&#58; email sign-in screen 24/25 UI, entry route, show/hide password | done | M1-134 | implementer |  |
| M1-152 | Tooling&#58; orchestrator bootstrap card (about 150 lines&#58; wake routine, hard rules, section pointers)… | done | M1-151 | implementer | [#464](https://github.com/bondo/tally/issues/464) |
| M1-165 | Tooling&#58; measure which steps of scripts/verify.sh --fast are slow in the cloud containers (40-60… | done | none | implementer | [#467](https://github.com/bondo/tally/issues/467) |
| M1-168 | Process&#58; write down two owner decisions&#58; the orchestrator's lineage depth is the platform valu… | done | none | implementer |  |
| M1-180 | Tooling&#58; scripts/spawn_msg.py part 3&#58; the approver message (ORCHESTRATION 8.7), the gh fetch, an… | done | M1-179 | implementer |  |
| M1-175 | Tooling&#58; merge_ready.py accepts &#96;unstable&#96; when the only non-green check is the queued github-adv… | done | none | implementer |  |
| M1-48 | R8 milestone quality review for M1 (issue 65 review catalogue) | done | M1-02, M1-03, M1-04, M1-05, M1-06, M1-07, M1-08, M1-09, M1-10, M1-11, M1-12, M1-13, M1-14, M1-15, M1-16, M1-17, M1-18, M1-19, M1-20, M1-21, M1-22, M1-24, M1-25, M1-122, M1-123, M1-125, M1-26, M1-27, M1-28, M1-29, M1-30, M1-60, M1-62, M1-31, M1-32, M1-33, M1-35, M1-36, M1-37, M1-38, M1-39, M1-40, M1-41, M1-42, M1-43, M1-44, M1-45, M1-46, M1-47, M1-49, M1-50, M1-51, M1-52, M1-53, M1-54, M1-68, M1-69, M1-82, M1-34, M2-66, M2-67, M2-68, M2-69 | process | [#871](https://github.com/bondo/tally/issues/871) |
| M1-48.1 | Trace gap&#58; the Leave, Remove and Delete household confirmations say what happens to the lists (H… | done | none | implementer |  |
| M1-48.2 | Trace gap&#58; members see each other's name and never the email, with no fallback to the email (… | done | none | implementer |  |
| M1-48.3 | Trace gap&#58; signing in again the way the account was created reaches the same account; no add-me… | done | none | implementer |  |
| M1-80 | State issue part A2&#58; state_body.py render (short summary above the block), tasks.py --state reads… | done | M1-77 | implementer |  |
| M1-86 | Google sign-in switch in &#58;app (off in v1)&#58; hide the Google button and the Google hint while off | done | M1-66, M1-16 | implementer |  |
| M1-133 | Tooling&#58; scripts/rules_readback.py reads the released Firestore ruleset back from the Firebase Rul… | done | none | implementer |  |
| M1-261 | Tooling&#58; session_sweep.py reads a list_sessions reply with text after the other-session wrapper;… | done | none | implementer |  |
| M1-263 | Tooling&#58; scripts/pr_next.py&#58; the NEXT step of an open PR from its facts (reviewer, recheck-revie… | done | none | implementer |  |
| M1-263.1 | Tooling&#58; orch_wake.py prints a &#96;## PR next&#96; section, one NEXT line per open PR from pr_next.py (… | done | M1-263 | implementer |  |
| M1-263.1.1 | Tooling&#58; orch_wake.py &#96;## PR next&#96; reads the batch round of a multi-batch PR (batch_round, M1-26… | done | M1-263.1 | implementer |  |
| M1-263.2 | Tooling&#58; pr_next.py refusal handler for merge_ready.py refusals (update-branch or the writer, hea… | done | M1-263, M1-263.1 | implementer |  |
| M1-203 | Tooling&#58; guards.sh accepts removing detekt.yml build maxIssues&#58; 0 only with the detekt 2 config… | done | none | implementer | [#638](https://github.com/bondo/tally/issues/638) |
| M1-193 | Process&#58; the orchestrator merges with merge_ready.py itself and approves low-risk owner-only P… | done | none | implementer | [#579](https://github.com/bondo/tally/issues/579) |
| M1-193.1 | Process&#58; remove the retired merge agent session's text and pins (rotation, row, tag, 7085221356 … | done | M1-193 | implementer | [#586](https://github.com/bondo/tally/issues/586) |
| M1-256 | Tooling&#58; the ready query orders M1-FU batches oldest and most severe first and says when two ru… | done | none | implementer |  |
| M1-256.1 | Process&#58; the review rules and reviewer prompts tell the reviewer to write the goldens verdict … | done | M1-256 | implementer |  |
| M1-207 | Process&#58; the orchestrator sweeps sessions through a cheap subagent; routine worker results send n… | done | none | implementer |  |
| M1-67 | Auth data 2&#58; Firebase session state, Google ID-token sign-in, per-session Firestore holder in &#58;core… | done | M1-14 | implementer | [#348](https://github.com/bondo/tally/issues/348) |
| M1-88 | Auth wiring 2&#58; Hilt bindings for session, sign-in and sign-out (replace the M1-60 stand-in Sessio… | done | M1-66 | implementer | [#381](https://github.com/bondo/tally/issues/381) |
| M1-158 | Tooling&#58; state_body.py apply&#58; fetch the state body, edit the JSON block, render, validate, write | done | M1-152 | implementer |  |
| M1-19 | Household UI&#58; create, members, invite share sheet, revoke (HH-01, HH-02, HH-04) | done | M1-101, M1-132, M1-19.3 | implementer |  |
| M1-19.1 | Household UI part 1&#58; CurrentMembership interface, household fakes, HouseholdViewModel (HH-01, H… | done | M1-101, M1-132 | implementer | [#534](https://github.com/bondo/tally/issues/534) |
| M1-19.2 | Household UI screen part 1&#58; HouseholdScreen frame, HH-01 create form, messages, HouseholdRoute (… | done | M1-19.1 | implementer |  |
| M1-19.3 | Household UI wiring&#58; Firestore CurrentMembership, bindings for Households and HouseholdDetails, … | done | M1-19.1, M1-19.2, M1-19.4 | implementer | [#559](https://github.com/bondo/tally/issues/559) |
| M1-19.4 | Household UI screen part 2&#58; HH-04 members, HH-02 open invites and revoke, share sheet, retry for … | done | M1-19.2 | implementer |  |
| M1-32 | Account&#58; delete account (AUTH-04) with recent sign-in, resumable | done | M1-22, M1-21, M1-32.1, M1-32.2, M1-32.3, M1-32.4, M1-32.5, M1-32.5.1, M1-32.6, M1-32.6.1, M1-32.6.2, M1-32.7, M1-32.8, M1-32.8.1 | implementer |  |
| M1-32.1 | Delete account&#58; the recent sign-in before the first write (password or Google) | done | M1-22.1 | implementer | [#635](https://github.com/bondo/tally/issues/635) |
| M1-32.2 | Delete account&#58; the deletion order in the domain, resumable by running it again | done | M1-32.1, M1-31 | implementer | [#641](https://github.com/bondo/tally/issues/641) |
| M1-32.3 | Delete account&#58; the Firebase calls and the emulator tests | done | M1-32.2 | implementer | [#647](https://github.com/bondo/tally/issues/647) |
| M1-32.4 | Delete account&#58; resume at the next start | done | M1-32.3 | implementer | [#666](https://github.com/bondo/tally/issues/666) |
| M1-32.5 | Delete account view model | done | M1-32.2, M1-32.3, M1-32.7 | implementer | [#671](https://github.com/bondo/tally/issues/671) |
| M1-32.5.1 | Delete account view model&#58; the other results and the next-start message | done | M1-32.5, M1-32.4 | implementer |  |
| M1-32.6 | Delete account row on Account and the Account route's Go to household link (wireframe 18) | done | M1-32.5, M1-32.5.1, M1-32.4 | implementer |  |
| M1-32.6.2 | Delete account dialogs and strings (wireframes 19, 38 and the password prompt) | done | M1-32.6 | implementer |  |
| M1-32.6.1 | Delete account dialogs&#58; goldens (wireframes 19 and 38, the password prompt) | done | M1-32.6.2 | implementer |  |
| M1-32.7 | Delete account&#58; check() before the confirm (transfer first, wireframe 38) | done | M1-32.2 | implementer |  |
| M1-32.8 | Delete account&#58; finish at the start (the resume before the start gates) | done | M1-32.4, M1-32.5, M1-32.6, M1-32.6.2 | implementer |  |
| M1-32.8.1 | Delete account&#58; the start's wiring of the resume (StartViewModel, TallyApp) | done | M1-32.8 | implementer |  |
| M1-44 | CI hardening nits&#58; job timeouts, pinned python and node, gitleaks download, npm install scripts … | done | M1-01 | implementer | [#331](https://github.com/bondo/tally/issues/331) |
| M1-44.1 | M1-FU batch&#58; CI hardening&#58; wireframes checker end-tag regex, ui job name, Gradle-python rule, d… | done | none | implementer |  |
| M1-74 | Hash-locked pip requirements for the lint tools (issue 189 item 5) | done | M1-44 | implementer | [#355](https://github.com/bondo/tally/issues/355) |
| M1-84 | Isolated projects&#58; module build files read the root through isolated.rootProject, check 4 denies o… | done | M1-68 | implementer | [#384](https://github.com/bondo/tally/issues/384) |
| M1-84.1 | M1-FU batch&#58; Gradle and Kover check gaps (#217, #386, #400) | done | none | implementer | [#998](https://github.com/bondo/tally/issues/998) |
| M1-223 | Guard burn-down&#58; unevaluated expansions and stale values (#282) | done | none | implementer |  |
| M1-129 | Email-verified start gate over Firebase (split from M1-121)&#58; EmailVerification from the ID tok… | done | M1-121 | implementer | [#450](https://github.com/bondo/tally/issues/450) |
| M1-178 | Orchestration&#58; ORCHESTRATION 7.6 item 2(e) and accident_check.py judge foreign commits on every … | done | M1-157 | implementer |  |
| M1-210 | Orchestrator handover metrics&#58; context % at startup and at handover, check-in turns | done | M1-209 | implementer |  |
| M1-201 | Tooling&#58; spawn_msg.py&#58; the implementer message for a new branch without a PR (--branch) | done | none | implementer |  |
| M1-192 | Tooling&#58; context_guard re-arms its reminders after a compaction, and the 1M hard stage fires be… | done | none | implementer | [#560](https://github.com/bondo/tally/issues/560) |
| M1-242 | Tooling&#58; the orchestrator card step 4 says the wake digest's Drift section carries drift (no hand … | done | M1-229 | implementer |  |
| M1-185 | Process&#58; the orchestrator posts the owner's batch approvals given in its session, accepted by the … | done | none | implementer | [#531](https://github.com/bondo/tally/issues/531) |
| M1-216 | The Update screen opens Tally on Google Play (market&#58;// link, https Play URL as fallback), not Git… | done | M1-27 | implementer |  |
| M1-217 | Tooling&#58; drop the debug APK from CI (test-key signing, the tally-debug artifact, check_debug_apk.p… | done | M1-217.1 | implementer |  |
| M1-217.1 | Tooling&#58; carry the ci.yml secret ban and surface rules of check_debug_apk.py into check_ci_hardeni… | done | none | implementer |  |
| M1-02 | Create &#58;core&#58;data with an emulator smoke test; Auth and Firestore emulators in CI (firebase.jso… | done | M1-29 | implementer | [#294](https://github.com/bondo/tally/issues/294) |
| M1-95 | Rules&#58; household soft delete and cleanup (tombstone, P6, owner's cleanup of members, markers a… | done | M1-54, M1-53 | implementer | [#390](https://github.com/bondo/tally/issues/390) |
| M1-14 | Auth data 1&#58; Google sign-in and sign-out steps (OQ-13) in core/domain, with fakes for every step | done | M1-60, M1-13, M1-02, M1-50 | implementer | [#319](https://github.com/bondo/tally/issues/319) |
| M1-17 | Email UI part 4 (AUTH-05..08, AUTH-10)&#58; check your email (screen 27) replacing the VerifyEmail p… | done | M1-15, M1-121, M1-16, M1-62, M1-134, M1-139, M1-135, M1-142, M1-136, M1-143 | implementer |  |
| M1-159 | Tooling&#58; agent_metrics.py pacing&#58; recompute the daily pacing cap from the state issue's commen… | done | none | implementer |  |
| M1-163 | Tooling&#58; tasks.py --state warns, instead of failing, on a state id that exists only on a PR branch | done | none | implementer |  |
| M1-31 | Household data 2&#58; leave, remove (marker, resumable), transfer, delete with cleanup resume (em… | done | M1-11, M1-102, M1-187, M1-31.1, M1-31.2, M1-31.3, M1-31.3.1, M1-31.4, M1-31.5, M1-31.5.1 | implementer |  |
| M1-31.1 | Household data 2a&#58; P6, a plain member's self-heal under a tombstone deletes their own member … | done | M1-102, M1-187 | implementer | [#549](https://github.com/bondo/tally/issues/549) |
| M1-31.2 | Household data 2b&#58; Leave (the leaver's invites, the users-doc clear, the household-name copy's del… | done | M1-11, M1-187 | implementer | [#556](https://github.com/bondo/tally/issues/556) |
| M1-31.3 | Household data 2c&#58; Remove member (the marker in the batch, the owner's marker delete right af… | done | M1-11, M1-187 | implementer | [#571](https://github.com/bondo/tally/issues/571) |
| M1-31.3.1 | Household data 2c-b&#58; the owner's start deletes a left removed marker (emulator) | done | M1-31.3 | implementer |  |
| M1-31.4 | Household data 2d&#58; Transfer ownership, one batch&#58; ownerUid and both members' roles (emulator) | done | M1-11, M1-187 | implementer | [#575](https://github.com/bondo/tally/issues/575) |
| M1-31.5 | Household data 2e&#58; Delete household&#58; the soft delete, the cleanup in pages, the owner's clear and … | done | M1-31.1, M1-31.2, M1-31.3, M1-31.4 | implementer | [#576](https://github.com/bondo/tally/issues/576) |
| M1-31.5.1 | Household data 2e-b&#58; the tombstone owner's next start resumes the Delete household cleanup, then… | done | M1-31.5 | implementer | [#577](https://github.com/bondo/tally/issues/577) |
| M1-31.6 | M1-FU batch&#58; shared HouseholdsEmulatorFixture (#572) | done | none | implementer |  |
| M1-O11 | Add the screenshots check to the main ruleset required list (M1-03 added the job; docs list it as… | done | M1-03 | owner |  |
| M1-97 | Tooling&#58; handover messages between orchestrators (ack and release) | done | none | implementer | [#393](https://github.com/bondo/tally/issues/393) |
| M1-126 | Tooling&#58; pre-push guard honours the PR's golden-update label, as CI does | done | none | implementer | [#420](https://github.com/bondo/tally/issues/420) |
| M1-137 | Tooling&#58; CI shows the failing unit or screenshot test names (or uploads the JUnit reports) | done | none | implementer |  |
| M1-183 | Process&#58; write down batch approvals, one approver session per wake for all READY owner-only PRs… | done | none | implementer |  |
| M1-190 | Process&#58; /orchestrator skill that starts an orchestrator with the ORCHESTRATION 8.1 bootstrap, so … | done | none | implementer |  |
| M1-260 | Tooling&#58; review round 1 reports the counted PR size (approve_facts item 3), so a PR above 500 cou… | done | M1-245 | implementer |  |
| M1-212 | Process&#58; implementers on UI and docs tasks run verify.sh --fast instead of the full run (owner d… | done | none | implementer |  |
| M1-262 | Tooling&#58; session_sweep.py plan and post&#58; the sweep's archive list, flags and comment in code (t… | done | M1-261, M1-262.1, M1-262.2 | implementer |  |
| M1-262.1 | Tooling&#58; session_sweep.py state drops the archived sessions' state rows (calls state_body.py arch… | done | M1-264 | implementer |  |
| M1-262.2 | Tooling&#58; session_sweep.py plan --state BODY works out the ids, role, env and round itself | done | M1-261 | implementer |  |
| M1-262.3 | Tooling&#58; session_sweep.py round_records ends a metrics&#58;round block at the block's end, so plan --… | done | M1-262.2 | implementer |  |
| M1-184 | Tooling&#58; parallel PRs stop conflicting on docs/tasks.toml and picking the same id (per-digit slot… | done | none | implementer |  |
| M1-214 | Issue 724&#58; the household shows 'no longer available' right after the user's own create | done | none | implementer |  |
| M1-244 | Process&#58; drop the no-closing-keyword rule (merge_ready.py, approve_facts.py, approver item 6, pr… | done | none | implementer |  |
| M1-265 | Tooling&#58; scripts/spawn_msg.py recheck and fixround messages and a reviewer --profile (model an… | done | none | implementer |  |
| M1-15 | Auth data&#58; email and password steps in core/domain (sign-up, sign-in, verification, reset, error… | done | M1-88, M1-62 | implementer | [#396](https://github.com/bondo/tally/issues/396) |
| M1-132 | Household-name copy&#58; the app-private store (SharedPreferences) behind M1-101's HouseholdNameStore | done | M1-101 | implementer |  |
| M1-161 | Tooling&#58; scripts/spawn_msg.py part 1&#58; the implementer spawn message from PR data | done | M1-152 | implementer | [#522](https://github.com/bondo/tally/issues/522) |
| M1-162 | Tooling&#58; a Stop hook keeps an implementer from ending its turn while scripts/verify.sh runs | done | none | implementer |  |
| M1-20 | Invite link and join screen (HH-03), incl. signed-out routing through sign-in | done | M1-19, M1-17, M1-171, M1-20.1, M1-20.2, M1-20.3, M1-20.4 | implementer |  |
| M1-20.1 | Invite link and join, part 1&#58; InviteLink format and reader, PendingInvite, the https intent filter… | done | M1-19, M1-17 | implementer | [#578](https://github.com/bondo/tally/issues/578) |
| M1-20.2 | Invite link and join, part 2&#58; JoinViewModel (HH-03 read, join, already in a household, offline, r… | done | M1-20.1 | implementer |  |
| M1-20.3 | Invite link and join, part 3&#58; JoinScreen en/da, the join entry over the home in TallyApp, MainAct… | done | M1-20.2 | implementer |  |
| M1-20.4 | Invite page and deletion page under site/ (en/da); assetlinks.json is MO-02 | done | M1-20.1, M1-171 | implementer |  |
| M1-39 | Your name (AUTH-12)&#58; users/{uid}.name, name step at first Google sign-in and at start, edit in A… | done | M1-08, M1-10, M1-18, M1-17, M1-25, M1-125, M1-123, M1-62, M1-39.1, M1-39.2, M1-39.3, M1-39.4 | implementer |  |
| M1-39.1 | Your name 1&#58; users/{uid}.name over Firestore, saveName (queued, never throws) and the name gat… | done | M1-08, M1-136, M1-62 | implementer | [#594](https://github.com/bondo/tally/issues/594) |
| M1-39.2 | Your name 2&#58; the name step (wireframe 42) at start and at the first Google sign-in, prefilled f… | done | M1-39.1, M1-62, M1-17 | implementer | [#619](https://github.com/bondo/tally/issues/619) |
| M1-39.3 | Your name 3&#58; the rename batch, users/{uid}.name with the own member doc's displayName (need… | done | M1-39.1, M1-10, M1-18 | implementer | [#603](https://github.com/bondo/tally/issues/603) |
| M1-39.4 | Your name 4&#58; Edit your name in Account (wireframe 43) | done | M1-39.3, M1-25, M1-123 | implementer | [#617](https://github.com/bondo/tally/issues/617) |
| M1-39.5 | M1-FU batch&#58; profile rename race and offline first start (#604, #609) | done | none | implementer |  |
| M1-40 | Process docs wording&#58; owner-merge exceptions next to the merge-agent rule (issue 147), dispatch… | done | M1-01 | implementer | [#293](https://github.com/bondo/tally/issues/293) |
| M1-40.1 | M1-FU batch&#58; owner-merge and approval wording in process docs (#563, #564, #567, #568) | done | none | implementer |  |
| M1-40.2 | M1-FU batch&#58; process text&#58; pacing, wake rule, protected-path lists, check-in (#442, #561, #562, #… | done | M1-40.1 | implementer |  |
| M1-40.3 | M1-FU&#58; process text&#58; implementer handoff at 30 percent and the fix-round implementer (#565) | done | M1-40.1 | implementer |  |
| M1-90 | Blank names&#58; one definition for the rules (trim strips code points up to U+0020) and the app (Kot… | done | M1-06 | implementer | [#402](https://github.com/bondo/tally/issues/402) |
| M1-122 | Crashlytics opt-in (split from M1-25)&#58; Send crash reports switch, manifest flag off, no Analyti… | done | M1-25, M1-125 | implementer |  |
| M1-122.1 | M1-FU batch&#58; Crashlytics mapping upload or build id (#540) | done | none | implementer |  |
| M1-123 | Account navigation (part B of M1-25)&#58; home top-bar avatar opens Account over the home, wiring i… | done | M1-25, M1-125 | implementer |  |
| M1-275 | M1-FU batch&#58; a cheaper session sweep (#1010, #1020, #1160) | done | none | implementer |  |
| M1-O25 | Add the new Nix check job to the main ruleset required list (M1-213.6 added it; docs list it as … | done | M1-213.6 | owner |  |
| M1-246 | Tooling&#58; round_rows.py credits the primary reviewer, not the first-posted comment | done | none | implementer |  |
| M1-247 | approve_facts.py&#58; apply the compile-stub rule, read big-pr outside --low-risk, match deferrals t… | done | none | implementer |  |
| M1-188 | Process&#58; the approver takes every owner-only PR merge (owner decision 7379631488 on #520) | done | none | implementer |  |
| M1-268 | Tooling&#58; a re-archived session's later cumulative metrics&#58;session row replaces the earlier one (… | done | M1-224, M1-226 | implementer |  |
| M1-268.1 | Tooling&#58; the archive sweep flags a re-archived session (check-archive --posted, session-sweep.md… | done | M1-268, M1-261 | implementer |  |
| M1-269 | Tooling&#58; what an implementer does when the golden guard refuses (#1162) | done | M1-126 | implementer |  |
| M1-89 | Clear the local data on every change to signed out, also when Firebase signs the user out itself (… | done | M1-88 | implementer | [#398](https://github.com/bondo/tally/issues/398) |
| M1-89.1 | M1-FU batch 2&#58; sign-out and clear retries (#405, #407, #542) | done | none | implementer | [#637](https://github.com/bondo/tally/issues/637) |
| M1-134 | Email UI part 1a&#58; email sign-in view model, sign-in flow slots and test bindings (AUTH-07) | done | M1-15, M1-121, M1-16, M1-62, M1-86 | implementer |  |
| M1-101 | Household data 1c&#58; household and member reads with the household-name copy, revoke, expired-inv… | done | M1-100 | implementer |  |
| M1-151 | Process&#58; orchestrator handover at about 50 % of a 1M window (ORCHESTRATION 5 and 8.1, orchestrat… | done | none | implementer | [#463](https://github.com/bondo/tally/issues/463) |
| M1-176 | Docs&#58; ORCHESTRATION 6.1 names agent_metrics.py session-row as the way to write the metrics&#58;se… | done | M1-160 | implementer |  |
| M1-25 | Account view model and profile wiring (AUTH-03 over the M1-14 sign-out); the screen is M1-125,… | done | M1-60, M1-88 | implementer | [#419](https://github.com/bondo/tally/issues/419) |
| M1-61 | Java API level check&#58; also look up classes named only in descriptors, Signature attributes, throw… | done | M1-56 | implementer | [#438](https://github.com/bondo/tally/issues/438) |
| M1-36 | Product docs&#58; start-up gates, M1 home, AUTH-06 wording, design status (owner answers Q1 A, Q2 … | done | M1-O7 | planner |  |
| M1-36.1 | M1-FU batch&#58; docs consistency nits (#198, #254, #258, #260, #569, #570, #598) | done | M1-35.2, M1-40.2 | implementer |  |
| M1-42 | guards check 2c&#58; actionlint flags and ruff --fix/--target-version, deferred nits (issues 164, 174) | done | M1-01 | implementer | [#321](https://github.com/bondo/tally/issues/321) |
| M1-42.1 | M1-FU batch&#58; guards check 2c&#58; actionlint and ruff flag gaps (#164, #174) | done | none | implementer | [#989](https://github.com/bondo/tally/issues/989) |
| M1-73 | Advanced CodeQL workflow&#58; java-kotlin with a Gradle build, plus actions, javascript-typescript a… | done | M1-01 | implementer |  |
| M1-78 | State issue part B&#58; rotation (milestone end, ~250 comments or ~15 KB body), merge_ready.py --ap… | done | M1-77 | implementer |  |
| M1-O1 | Create the Firebase project (Spark), Firestore in eur3, email sign-in, google-services.json secret | done | all of M0, M0.5-O2, M1-29, M1-O10 | owner |  |
| M1-O14 | Decide the licences of the 17 artifacts &#58;app needs for Firebase Auth and Credential Manager (list … | done | none | owner |  |
| M1-96 | Tooling&#58; Nix dev shell with the pinned firebase-tools for the rules deploy (M1-O6) | done | none | implementer | [#394](https://github.com/bondo/tally/issues/394) |
| M1-211 | Analysis&#58; re-run the orchestrator handover-point analysis over about 10 sessions with the handover… | done | M1-210 | implementer |  |
| M1-O24 | Add the new PIT job to the main ruleset required list (M1-213.5 added it; docs list it as requir… | done | M1-213.5 | owner |  |
| M1-245 | Process&#58; reviewers check their findings block with scripts/review_block.py before posting; a re-… | done | none | implementer |  |
| M1-206 | Tooling&#58; verify.sh and lint_python.sh run the pinned ruff and mypy from requirements-lint.txt, … | done | none | implementer | [#662](https://github.com/bondo/tally/issues/662) |
| M1-258 | Decisions-only PR&#58; write the pending standing owner decisions into docs/DECISIONS.md | done | none | implementer |  |
| M1-259 | Tooling&#58; the ready query prints each task's downstream dependency-chain length | done | none | implementer |  |
| M1-01 | Plan M1&#58; docs/milestones/M1.md and PR-sized tasks in this file | done | all of M0.5 | planner | [#124](https://github.com/bondo/tally/issues/124) |
| M1-03 | Roborazzi screenshots (light/dark x en/da), scripts/screenshots.sh, CI diff artifact, ATF and enabl… | done | M1-01 | implementer |  |
| M1-04 | Design tokens&#58; Theme.kt parity test against design/tokens.json and WCAG AA contrast test (P22) | done | M0.5-03, M1-03 | implementer | [#295](https://github.com/bondo/tally/issues/295) |
| M1-05 | PIT plus kotest-pitest on core/domain, mutationThreshold 80 (P16) | done | M1-01 | implementer |  |
| M1-06 | Rules fuzzing&#58; fast-check against a TS reference model of PLAN 3.1 (P17) | done | M1-01, M0.5-08, M1-10 | implementer | [#372](https://github.com/bondo/tally/issues/372) |
| M1-07 | Test-impact summary&#58; uncovered changed lines to the step summary and verify.sh (P19) | done | M1-01 | implementer | [#298](https://github.com/bondo/tally/issues/298) |
| M1-29 | Rename to Tally&#58; applicationId and namespace dk.bjarkebjarke.tally, packages, app label en/da | done | M1-01 | implementer | [#268](https://github.com/bondo/tally/issues/268) |
| M1-08 | Rules base&#58; signedIn() with email_verified, users/{uid} householdId set/clear and name, tombsto… | done | M1-52 | implementer | [#314](https://github.com/bondo/tally/issues/314) |
| M1-09 | Rules spike&#58; PLAN 3.1 items a-e in the emulator, ADR 0002 with the results | done | M1-08 | implementer | [#333](https://github.com/bondo/tally/issues/333) |
| M1-10 | Rules&#58; create household and member display name, allow and deny tests (transfer is M1-53) | done | M1-09 | implementer | [#352](https://github.com/bondo/tally/issues/352) |
| M1-11 | Rules&#58; leave and remove member (removed marker), allow and deny tests | done | M1-54, M1-53, M1-95 | implementer | [#401](https://github.com/bondo/tally/issues/401) |
| M1-12 | Rules&#58; invites (create, get, list, revoke, cleanup), incl. unverified get denied (join is M1-54) | done | M1-10, M1-O12 | implementer | [#371](https://github.com/bondo/tally/issues/371) |
| M1-30 | App skeleton&#58; Hilt with KSP, Google Services plugin + generated stand-in config, Connectivity help… | done | M1-29, M1-02, M1-36, M1-49 | implementer | [#304](https://github.com/bondo/tally/issues/304) |
| M1-60 | Start-up root&#58; Navigation 3, M1 home (#194, Q1 A), signed-in/out routing (P10 steps 2 and 6), sig… | done | M1-30, M1-36, M1-49 | implementer | [#311](https://github.com/bondo/tally/issues/311) |
| M1-62 | Start-up gates (b2 of M1-60)&#58; update (START-01), email verified (#195, Q2 A), name saved (AUTH-1… | done | M1-60 | implementer | [#323](https://github.com/bondo/tally/issues/323) |
| M1-64 | guards check 2c&#58; YAML folded and multi-line values as one line, in addition to the per-line check… | done | M1-42 | implementer | [#325](https://github.com/bondo/tally/issues/325) |
| M1-65 | guards check 2c&#58; npm &#96;--&#96; tail resolved through package.json scripts, fail closed by construction … | done | M1-42 | implementer | [#330](https://github.com/bondo/tally/issues/330) |
| M1-71 | guards check 1&#58; test-runner options that skip or rewrite tests on command lines (jest, vitest, … | done | M1-65 | implementer | [#339](https://github.com/bondo/tally/issues/339) |
| M1-81 | guards check 1&#58; playwright and cypress test-runner options on command lines | done | M1-71 | implementer | [#358](https://github.com/bondo/tally/issues/358) |
| M1-13 | Domain&#58; email, password and name validation (12+ code points, name 1-50), property tests | done | M1-37 | implementer | [#303](https://github.com/bondo/tally/issues/303) |
| M1-16 | Sign-in UI part 1&#58; SignInViewModel, its wiring and a plain sign-in screen with the Google butto… | done | M1-88, M1-03, M1-49 | implementer | [#397](https://github.com/bondo/tally/issues/397) |
| M1-131 | Launcher icon and in-app mark&#58; icon 04-4 (adaptive, monochrome, sign-in mark), goldens | done | M1-99 | implementer |  |
| M1-140 | EmailSignInScreen goldens (screens 24/25, en/da) | done | M1-139 | implementer |  |
| M1-141 | EmailSignInScreen&#58; create-account row wraps mid-word at 200 % da | done | M1-140 | implementer |  |
| M1-135 | Email UI part 2a&#58; reset password view model (AUTH-08, AUTH-10) | done | M1-134, M1-139 | implementer |  |
| M1-142 | Email UI part 2b&#58; reset-password screen 28 UI and flow wiring | done | M1-135 | implementer |  |
| M1-136 | Email UI part 3a&#58; create-account view model (AUTH-05) and the ProfileRepository interface | done | M1-134, M1-139 | implementer | [#452](https://github.com/bondo/tally/issues/452) |
| M1-143 | Email UI part 3b&#58; create-account screen 26 (UI, strings, wiring) | done | M1-136 | implementer | [#459](https://github.com/bondo/tally/issues/459) |
| M1-143.1 | M1-FU batch&#58; screenshot goldens&#58; create-account and household screens (#461, #551) | done | none | implementer |  |
| M1-24 | LocaleConfig&#58; generateLocaleConfig and resources.properties (LANG-02) | done | M1-29 | implementer | [#287](https://github.com/bondo/tally/issues/287) |
| M1-18 | Household data 1&#58; create household, create invite (emulator) | done | M1-54, M1-88, M1-60, M1-62, M1-02, M1-83 | implementer | [#395](https://github.com/bondo/tally/issues/395) |
| M1-100 | Household data 1b&#58; invite lookup and join (HH-03) (emulator) | done | M1-18 | implementer |  |
| M1-150 | Privacy text&#58; Tally's public contact email in section 9 (en and da) | done | M1-28 | implementer | [#460](https://github.com/bondo/tally/issues/460) |
| M1-166 | Tooling&#58; ci_scope.py local-scope ignores shallow cuts that no tip reaches, so the slow Gradle gat… | done | M1-165 | implementer |  |
| M1-167 | Tooling&#58; verify.sh runs its independent slow steps concurrently (firebase-rules, hook-tests, prom… | done | M1-166, M1-173 | implementer | [#509](https://github.com/bondo/tally/issues/509) |
| M1-153 | Tooling&#58; main-push debug APK signed with the stable test key and built with the real google-serv… | done | M1-63, M1-164 | implementer |  |
| M1-160 | Tooling&#58; agent_metrics.py turns a get_session usage reply into a metrics&#58;session row | done | M1-159 | implementer |  |
| M1-102 | Household data 1d&#58; start-up self-heal (removed, tombstone), HH-06 and removal notices with the … | done | M1-101, M1-132 | implementer |  |
| M1-171 | Tooling&#58; pages.yml main-only GitHub Pages deploy of site/, its frozen checker, the id-token excep… | done | M1-170, M1-O21 | implementer |  |
| M1-173 | Tooling&#58; local verify.sh skips firebase-rules, hook-tests and prompt-rules-tests when their input… | done | M1-166 | implementer | [#502](https://github.com/bondo/tally/issues/502) |
| M1-O21 | Owner&#58; enable GitHub Pages for bondo/tally (source GitHub Actions), set the custom domain tally.… | done | none | owner |  |
| M1-21 | Leave, remove, transfer and delete household UI, household-deleted dialog (HH-05, HH-06) | done | M1-19, M1-31, M1-186, M1-21.1, M1-21.2, M1-21.3 | implementer |  |
| M1-21.1 | Household notice dialogs&#58; removed and household-deleted dialogs to acknowledge (HH-06, P8) | done | M1-19, M1-186 | implementer | [#581](https://github.com/bondo/tally/issues/581) |
| M1-21.2 | Household member menu&#58; make owner and remove a member, with confirmations (HH-04, HH-06) | done | M1-21.1, M1-31 | implementer |  |
| M1-21.3 | Household leave and delete household, with confirmations (HH-05, HH-06) | done | M1-21.2 | implementer |  |
| M1-22 | Account&#58; change password with recent sign-in (AUTH-11) | done | M1-17, M1-25, M1-125, M1-123, M1-22.1, M1-22.2, M1-22.4, M1-22.5, M1-22.3 | implementer |  |
| M1-22.1 | Change password&#58; re-auth and update in domain and Firebase | done | M1-17, M1-25 | implementer | [#595](https://github.com/bondo/tally/issues/595) |
| M1-22.2 | Change password view model (wireframe 32) | done | M1-22.1 | implementer | [#608](https://github.com/bondo/tally/issues/608) |
| M1-22.4 | Change password screen and route (wireframe 32) | done | M1-22.2 | implementer | [#618](https://github.com/bondo/tally/issues/618) |
| M1-22.5 | Change password screen&#58; field errors and the error under the form (wireframe 32) | done | M1-22.4 | implementer | [#620](https://github.com/bondo/tally/issues/620) |
| M1-22.3 | Account&#58; Change password row and its navigation | done | M1-22.2, M1-22.4, M1-22.5, M1-123 | implementer | [#624](https://github.com/bondo/tally/issues/624) |
| M1-22.6 | M1-FU batch&#58; change-password nits (#599, #612) | done | none | implementer |  |
| M1-23 | Optional TOTP two-step verification (AUTH-09) | dropped | M1-32, M1-O3 | implementer |  |
| M1-26 | App Check&#58; Play Integrity in release, debug provider in debug builds (not enforced) | done | M1-30 | implementer |  |
| M1-27 | Minimum app version&#58; config/app.minVersionCode, schemaVersion, update screen | done | M1-08, M1-60, M1-62 | implementer | [#343](https://github.com/bondo/tally/issues/343) |
| M1-27.1 | M1-FU batch&#58; update screen&#58; DataStore and wireframe 41 art (#344, #345) | done | none | implementer |  |
| M1-28 | Privacy text draft in English and Danish (OQ-30) | done | M1-01 | planner | [#286](https://github.com/bondo/tally/issues/286) |
| M1-33 | Release smoke build with R8 in CI (best-practices checklist follow-up 7) | done | M1-30 | implementer |  |
| M1-52 | Rules test harness&#58; default-deny paths from PLAN section 3, list and collection-group queries, unv… | done | M1-35 | implementer | [#301](https://github.com/bondo/tally/issues/301) |
| M1-53 | Rules&#58; transfer ownership, allow and deny tests (partial transfers, plain member, non-member) | done | M1-10 | implementer | [#364](https://github.com/bondo/tally/issues/364) |
| M1-54 | Rules&#58; the join batch with the one-household check, allow and deny tests | done | M1-12 | implementer | [#382](https://github.com/bondo/tally/issues/382) |
| M1-83 | Rules&#58; members read the household doc and its members (PLAN 3.1 Reads), allow and deny tests | done | M1-10 | implementer | [#366](https://github.com/bondo/tally/issues/366) |
| M1-55 | Tooling&#58; move the androidTest ListiclesAppTest into the tally package as TallyAppTest and update t… | done | M1-29 | implementer |  |
| M1-49 | detekt LongParameterList&#58; ignoreAnnotated &#91;Composable&#93; for that rule only (issue 217 item 5) | done | M1-01 | implementer | [#236](https://github.com/bondo/tally/issues/236) |
| M1-56 | Java API level check&#58; also look up classes used only as class literals, annotations, checkcast, ins… | done | M1-37 | implementer | [#305](https://github.com/bondo/tally/issues/305) |
| M1-63 | Debug APK as a CI artifact on every push to main | done | M1-30 | implementer |  |
| M1-70 | Status&#58; dependency graph of the open tasks under the README status picture (status-graph.svg) | done | none | implementer | [#326](https://github.com/bondo/tally/issues/326) |
| M1-75 | Status graph layout&#58; fewer crossings, arrows routed between rows and columns | done | M1-70 | implementer | [#338](https://github.com/bondo/tally/issues/338) |
| M1-75.1 | M1-FU batch&#58; status graph ports, verify.sh SIGINT, golden capture check (#341, #489, #506) | done | none | implementer |  |
| M1-76 | Status graph styling&#58; a colour-blind-safe colour per source task, thicker critical path | done | M1-75 | implementer |  |
| M1-50 | Konsist&#58; no data source in composables or ViewModels, no GlobalScope (checklist proposed follow… | done | M1-01 | implementer | [#290](https://github.com/bondo/tally/issues/290) |
| M1-57 | Konsist&#58; no Context, Activity or AndroidViewModel in ViewModels, no Dispatchers outside the DI … | done | M1-50 | implementer | [#307](https://github.com/bondo/tally/issues/307) |
| M1-51 | Build guards&#58; scripts/check_build_guards.py with the targetSdk floor (checklist follow-up 4; foll… | done | M1-01 | implementer | [#296](https://github.com/bondo/tally/issues/296) |
| M1-58 | Build guard&#58; manifest cleartext and backup (checklist follow-up 5), in scripts/check_build_guards… | done | M1-51 | implementer | [#308](https://github.com/bondo/tally/issues/308) |
| M1-59 | Build guard&#58; catalog-only coordinates (checklist follow-up 3), in scripts/check_build_guards.py | done | M1-51 | implementer | [#310](https://github.com/bondo/tally/issues/310) |
| M1-35 | PLAN amendments from the follow-up triage (P1-P9 rules and users name, quota risk, PIT 80, ui … | done | M1-01 | planner | [#265](https://github.com/bondo/tally/issues/265) |
| M1-35.1 | M1-FU batch&#58; rules&#58; field allowlists, quotas, member doc id (#203, #204, #206, #210) | done | none | implementer |  |
| M1-35.2 | M1-FU batch&#58; rules&#58; household name on join, tombstone leftovers, invite name copies (#200, #242… | done | M1-35.1 | implementer |  |
| M1-35.2.1 | Household data&#58; a plain member's self-heal under a tombstone deletes their own invites before t… | done | M1-35.2 | implementer |  |
| M1-37 | JVM modules&#58; check Java API use against minSdk 26 with api-versions.xml (issue 228) | done | M1-01 | implementer | [#288](https://github.com/bondo/tally/issues/288) |
| M1-38 | Run the licensee and warnings gate self-tests only when their inputs change; licensee version as … | done | M1-01 | implementer |  |
| M1-195 | Home avatar letter from the saved name (AUTH-12) instead of the sign-in's displayName | done | M1-39.4, M1-123 | implementer |  |
| M1-41 | check_gradle_repos.py&#58; dotted repositories.google(), raw strings and nested templates (issues 226… | done | M1-01 | implementer |  |
| M1-41.1 | Follow-up batch&#58; check_gradle_repos.py gaps (#226, #227, #271, #272) | done | none | implementer | [#633](https://github.com/bondo/tally/issues/633) |
| M1-43 | prompt_rules.py&#58; sentence-level negation for the resolve-thread rule (issue 153) | done | M1-01 | implementer |  |
| M1-45 | merge_ready.py nits still open after PRs 248 and 245 (issue 148) | done | M1-01 | implementer | [#292](https://github.com/bondo/tally/issues/292) |
| M1-45.1 | M1-FU batch&#58; merge_ready.py allowlist and tasks-sync gaps (#273, #274, #275, #276) | done | M1-40.1 | implementer |  |
| M1-46 | build-logic convention plugins; no allprojects or subprojects configuration (issue 217 items 1-3) | done | M1-02 | implementer |  |
| M1-68 | Root check tasks without cross-project reads&#58; checkWarningsAsErrors, checkJdkRelease, checkJavaAp… | done | M1-46 | implementer | [#359](https://github.com/bondo/tally/issues/359) |
| M1-69 | Nested builds&#58; dependency verification for the licensee fixture build (issue 217 item 4), check_gr… | done | M1-46 | implementer | [#328](https://github.com/bondo/tally/issues/328) |
| M1-47 | R12 screens vs wireframes for M1 (issue 65 review catalogue) | done | M1-16, M1-17, M1-19, M1-20, M1-21, M1-22, M1-25, M1-122, M1-123, M1-125, M1-27, M1-32, M1-39, M1-03, M1-04 | process |  |
| M1-34 | guards.sh&#58; compare line length per tool across all style files, with ruff and flake8 defaults (is… | done | none | implementer |  |
| M1-77 | State issue part A&#58; one JSON block in the body, typed schema, scripts/state_body.py validate | done | none | implementer | [#340](https://github.com/bondo/tally/issues/340) |
| M1-FU | Follow-up burn-down for M1 | done | M1-121, M1-164, M1-154, M1-156, M1-169, M1-157, M1-179, M1-186, M1-187, M1-170, M1-172, M1-79, M1-222, M1-130, M1-91, M1-92, M1-124, M1-127, M1-182, M1-240, M1-220, M1-271, M1-252, M1-243, M1-204, M1-254, M1-235, M1-205, M1-255, M1-228, M1-198, M1-208, M1-239, M1-189, M1-82, M1-66, M1-99, M1-139, M1-152, M1-165, M1-168, M1-180, M1-175, M1-48, M1-48.1, M1-48.2, M1-48.3, M1-80, M1-86, M1-133, M1-261, M1-263, M1-263.1, M1-263.1.1, M1-263.2, M1-203, M1-193, M1-193.1, M1-256, M1-256.1, M1-207, M1-67, M1-88, M1-158, M1-19, M1-19.1, M1-19.2, M1-19.3, M1-19.4, M1-32, M1-32.1, M1-32.2, M1-32.3, M1-32.4, M1-32.5, M1-32.5.1, M1-32.6, M1-32.6.2, M1-32.6.1, M1-32.7, M1-32.8, M1-32.8.1, M1-44, M1-44.1, M1-74, M1-84, M1-84.1, M1-223, M1-129, M1-178, M1-210, M1-201, M1-192, M1-242, M1-185, M1-216, M1-217, M1-217.1, M1-02, M1-95, M1-14, M1-17, M1-159, M1-163, M1-31, M1-31.1, M1-31.2, M1-31.3, M1-31.3.1, M1-31.4, M1-31.5, M1-31.5.1, M1-31.6, M1-97, M1-126, M1-137, M1-183, M1-190, M1-260, M1-212, M1-262, M1-262.1, M1-262.2, M1-262.3, M1-184, M1-214, M1-244, M1-265, M1-15, M1-132, M1-161, M1-162, M1-20, M1-20.1, M1-20.2, M1-20.3, M1-20.4, M1-39, M1-39.1, M1-39.2, M1-39.3, M1-39.4, M1-39.5, M1-40, M1-40.1, M1-40.2, M1-40.3, M1-90, M1-122, M1-122.1, M1-123, M1-275, M1-246, M1-247, M1-188, M1-268, M1-268.1, M1-269, M1-89, M1-89.1, M1-134, M1-101, M1-151, M1-176, M1-25, M1-61, M1-36, M1-36.1, M1-42, M1-42.1, M1-73, M1-78, M1-96, M1-211, M1-245, M1-206, M1-258, M1-259, M1-01, M1-03, M1-04, M1-05, M1-06, M1-07, M1-29, M1-08, M1-09, M1-10, M1-11, M1-12, M1-30, M1-60, M1-62, M1-64, M1-65, M1-71, M1-81, M1-13, M1-16, M1-131, M1-140, M1-141, M1-135, M1-142, M1-136, M1-143, M1-143.1, M1-24, M1-18, M1-100, M1-150, M1-166, M1-167, M1-153, M1-160, M1-102, M1-171, M1-173, M1-21, M1-2… | implementer |  |
| M1-O2 | Register the SHA-1 and SHA-256 fingerprints of the debug key in Firebase (Google sign-in) | dropped | M1-O1, M1-O16 | owner |  |
| M1-O3 | Check the Identity Platform upgrade needs no billing (OQ-25); if so, upgrade and enable TOTP via R… | done | M1-O1 | owner |  |
| M1-O7 | Answer the M1 planning questions Q1-Q7 (docs/milestones/M1.md section 6.1) | done | none | owner |  |
| M1-O8 | Turn on secret scanning non-provider patterns and validity checks (repo settings) | dropped | none | owner |  |
| M1-O9 | Turn off CodeQL default setup when the advanced workflow of M1-73 merges | done | M1-73 | owner |  |
| M1-O10 | Ask the owner about the repo rename to Tally (right before M1-O1) | done | M1-29 | owner |  |
| M1-O12 | Decide #280 (who may list invites) before M1-12 starts | done | none | owner |  |
| M1-O13 | Add the release-smoke check to the main ruleset required list (M1-33 added the job; docs list it… | done | M1-33 | owner |  |
| M1-O15 | Check once with a real Google sign-in which fields the Firebase Auth record keeps (privacy Q5) | dropped | M1-O1, M1-O2, M1-O16, M1-66, M1-16, M1-86 | owner |  |
| M1-O16 | Enable Google sign-in in Firebase (needs a public support email for Tally) | dropped | M1-O1 | owner |  |
| M1-85 | Repo name and checkout path from one place, so the scripts work before and after the repo rename | done | none | implementer |  |
| M1-87 | Repo rename follow-up&#58; the old repo name and checkout path in process files, docs, README and a… | done | none | implementer |  |
| M1-120 | Tooling&#58; leaner orchestrator state body at the same 15000-byte rotation limit | done | none | implementer | [#412](https://github.com/bondo/tally/issues/412) |
| M1-93 | Build names&#58; rootProject.name tally, convention plugin ids tally.*, catalog aliases, tallyChecks … | done | M1-68 | implementer | [#414](https://github.com/bondo/tally/issues/414) |
| M1-94 | Tooling&#58; drop LISTICLES_TASK and the dev/listicles package root; docs name TALLY_TASK=tooling | done | M1-O17, M1-91, M1-92 | implementer | [#413](https://github.com/bondo/tally/issues/413) |
| M1-98 | Isolated projects in the build&#58; try org.gradle.unsafe.isolated-projects=true and enable it once the… | done | M1-84, M1-124 | implementer |  |
| M1-O17 | Owner&#58; add TALLY_TASK=tooling to the Tally tooling environment (keep LISTICLES_TASK for now) | done | M1-91 | owner |  |
| M1-O18 | Owner&#58; remove LISTICLES_TASK from the Tally tooling environment; drop the listicles2 path in th… | done | M1-94 | owner |  |
| M1-125 | Account screen UI (part of M1-25)&#58; AccountScreen with the sign-out question (wireframes 18, 39,… | done | M1-25 | implementer |  |
| M1-138 | Java API level check&#58; also look up classes named only in annotations on record components (follo… | parked | M1-61 | implementer |  |
| M1-174 | Tooling&#58; the CI workflow runs scripts/test_verify_steps.py (the verify.sh step runner tests, M1-… | done | M1-167 | implementer |  |
| M1-177 | Tooling&#58; accident_check.py judges the 7.6 item 2 accident cases (a) to (e) and the open PRs' state… | done | M1-156, M1-169 | implementer |  |
| M1-181 | Tooling&#58; test_verify_steps.py treats a pid reaped between the /proc exists check and the stat read… | done | M1-174 | implementer |  |
| M1-250 | Tooling&#58; state_body.py apply keeps existing claims&#58; a list edit that drops items is refused unles… | done | none | implementer |  |
| M1-230 | Tooling&#58; tasks.py drift checks owner-task issues&#58; one open &#91;owner&#93; &lt;id&gt;&#58; issue with owner-todo … | done | M1-229 | implementer |  |
| M1-200 | Migrate detekt to 2.x so the compose-rules bump can land | done | none | implementer |  |
| M1-270 | Tooling&#58; session_sweep.py plan carries a predecessor orchestrator's handover-metrics into its ses… | done | none | implementer |  |
| M1-291 | M1-FU batch&#58; golden-update and big-pr notes on the PR they label (#1027, #886) | done | none | implementer |  |
| M1-231 | Tooling&#58; scripts/round_rows.py writes the metrics&#58;round rows and the PR review table from the… | done | M1-228, M1-229, M1-230 | implementer |  |
| M1-241 | Tooling&#58; merge_ready.py&#58; a main change since the merge base that touched only docs/tasks.toml, … | done | M1-228, M1-229, M1-230 | implementer |  |
| M1-191 | Tooling&#58; the daily pacing target is 1.00 within 24 h of the weekly reset (was 0.95; 0.90 before … | done | none | implementer |  |
| M1-221 | Decisions&#58; fixed weekly budget B = $1,600 replaces PC2 recalibration (owner decision 7566120962) | done | none | implementer |  |
| M1-251 | Round blocks count only from reviewer roles; one WORKER-RESULT parser and session-id regex in fi… | done | none | implementer |  |
| M1-292 | M1-FU batch&#58; merge_ready.py --wait ends before the foreground limit, and a replaced CI run hide… | done | none | implementer |  |
| M1-232 | Tooling&#58; scripts/defer.py applies the FOLLOW-UPS section 2 gate, files the follow-up issue with … | done | M1-228, M1-229, M1-230, M1-231 | implementer |  |
| M1-202 | Fix the type-resolved detekt findings in &#58;app and &#58;core&#58;data before the detekt 2 migration (M1-20… | done | none | implementer |  |
| M1-233 | Tooling&#58; scripts/approve_facts.py reports approver items 1, 3, 5, 6 and 7 and the deferral records… | done | M1-228, M1-229, M1-230, M1-231 | implementer |  |
| M1-213 | Analysis&#58; measure where check time goes (rules tests, prompt rule tests, hook tests, Gradle) an… | done | none | implementer |  |
| M1-213.1 | Tooling&#58; a warm Gradle daemon in the six gate self-test scripts, test_pit_task.py and testLicens… | done | none | implementer |  |
| M1-213.2 | Tooling&#58; the rules tests run in three jest workers, one emulator project id each (check-speed ite… | done | none | implementer | [#740](https://github.com/bondo/tally/issues/740) |
| M1-213.3 | Tooling&#58; test_prompt_rules.py runs sharded over processes, as the hook tests are (check-speed ite… | done | none | implementer |  |
| M1-213.4 | Tooling&#58; PIT incremental history from main on PRs; main keeps the full run, threshold stays 80 … | done | none | implementer |  |
| M1-213.5 | Tooling&#58; PIT in its own CI job beside unit, a new required check (check-speed item 5) | done | M1-213.1, M1-213.2, M1-213.3, M1-213.4 | implementer | [#760](https://github.com/bondo/tally/issues/760) |
| M1-213.6 | Tooling&#58; the Nix check in its own CI job and the firebase job's setup beside its rules tests (chec… | done | M1-213.2 | implementer |  |
| M1-O23 | TalkBack on a device&#58; what is heard after Change password ends in a field error (M1-22.5) | parked | M1-22.3, M1-22.5, M1-153 | owner |  |
| M1-253 | scripts/gh_pages.py&#58; one page loop with count checks, failing closed; approve_facts, agent_metric… | done | none | implementer |  |
| M1-253.1 | M1-FU batch&#58; orchestration script paging and approval facts (#858, #917, #948, #949) | done | none | implementer |  |
| M1-253.2 | M1-FU batch&#58; state-issue comment reads and rotation limit (#1015, #1025) | done | none | implementer |  |
| M1-274 | Tooling&#58; Sonnet review trial&#58; ordinary full review rounds run on Sonnet, with an Opus check on t… | done | none | implementer |  |
| M1-234 | Tooling&#58; orch_wake.py prints one results line per open PR (newest WORKER-RESULT, findings verdic… | done | M1-231, M1-232, M1-233 | implementer |  |
| M1-224 | Tooling&#58; agent_metrics.py pacing follows the state-issue chain over the 7-day window and accept… | done | none | implementer |  |
| M1-194 | Task schema&#58; a &#96;parked&#96; status (deferred, not ready) in docs/tasks.toml; M1-138 moves to it | done | none | implementer |  |
| M1-264 | Tooling&#58; scripts/state_body.py intent verbs (claim, spawned, archived, merged, trigger add/drop)… | done | none | implementer |  |
| M1-225 | Tooling&#58; owner usage readings as rows, and an agent_metrics.py &#96;calibrate&#96; command that fits B… | done | M1-224 | implementer |  |
| M1-215 | Household screen&#58; Open invites follow joins (#726) | done | none | implementer |  |
| M1-236 | Tooling&#58; scripts/handover_check.py prints the incoming mismatches (5.2 step 2) and the outgoing … | done | M1-231, M1-232, M1-233, M1-235 | implementer |  |
| M1-226 | Tooling&#58; one cost ledger that is never rotated (session rows leave the state issues) | done | M1-224 | implementer |  |
| M1-196 | Process&#58; the orchestrator may prune superseded decisions from the state block; rotation stays for… | done | none | implementer | [#622](https://github.com/bondo/tally/issues/622) |
| M1-266 | Tooling&#58; state body rotation limit 15000 -&gt; 25000 bytes (owner decision 7862088239) | done | none | implementer |  |
| M1-276 | Tooling&#58; the round's final primary comment names the round row, and the batch round follows t… | done | none | implementer |  |
| M1-287 | M1-FU batch&#58; the usage read and the session sweep start cheaper (#1016, #1019) | done | none | implementer |  |
| M1-267 | Decisions&#58; the orchestrator or its delegate may make exceptions to the test-first rule (owner de… | done | none | implementer |  |
| M1-257 | Process&#58; the instructions say the goal is to hit the weekly usage limit at the reset | done | none | implementer |  |
| M1-237 | Tooling&#58; scripts/pr_size.py prints the counted size with the guard's pathspec, and pre-push runs t… | done | M1-234, M1-235, M1-236 | implementer |  |
| M1-227 | Tooling&#58; agent_metrics.py &#96;unrowed&#96; lists idle sessions with no cost row, and the session-swee… | done | M1-224 | implementer |  |
| M1-197 | Field error semantics on CreateAccount, EmailSignIn and ResetPassword (TalkBack says 'Invalid in… | done | M1-139, M1-142, M1-143 | implementer |  |
| M1-277 | Tooling&#58; shorter process reads for the approver (#1022) and the orchestrator bootstrap (#1017) | done | none | implementer |  |
| M1-248 | Tooling&#58; state_body.py renders a slim summary (counts, no per-session or per-branch lines) and a… | done | none | implementer |  |
| M1-238 | Tooling&#58; spawn_msg.py oneoff and design, and a --profile line (model, effort, environment, tags) | done | M1-234, M1-235, M1-236 | implementer |  |
| M1-218 | Join has the race of #724&#58; listen again to household, members and invites when the join is done | done | M1-214 | implementer |  |
| M1-249 | Tooling&#58; findings.open_above_nit()&#58; open and disputed findings block approve_facts (incl. --low-ri… | done | none | implementer |  |
| M1-229 | Tooling&#58; tasks.py followups reports unlabelled follow-ups when the total and the severity sum d… | done | none | implementer |  |
| M1-219 | Process&#58; align the process docs with docs/DECISIONS.md (50 % handover, pacing ceil and 100 %, dec… | done | none | implementer |  |
| M1-209 | Analysis&#58; orchestrator cost per hour against the handover point | done | M1-207 | implementer |  |
| M1-199 | Regenerate gradle/verification-metadata.xml and drop stale entries | done | none | implementer |  |
| M1-289 | M1-FU batch&#58; metrics rows on their own issue, not the state issue (#1026) | done | none | implementer |  |

### Open tasks and what blocks them

An arrow points from what a task waits on to the task. Dashed grey boxes are outside this milestone.

```mermaid
flowchart LR
    n0["M1-138 Java API level check: also look up clas… (parked)"]:::parked
    n1["M1-O23 TalkBack on a device: what is heard af… (parked)"]:::parked
    classDef ready fill:#dafbe1,stroke:#1a7f37,color:#1f2328
    classDef progress fill:#ddf4ff,stroke:#0969da,color:#1f2328
    classDef blocked fill:#fff8c5,stroke:#9a6700,color:#1f2328
    classDef owner fill:#ffebe9,stroke:#cf222e,color:#1f2328,stroke-dasharray:4 3
    classDef parked fill:#f6f8fa,stroke:#59636e,color:#1f2328,stroke-dasharray:1 3
    classDef ext fill:#eaeef2,stroke:#59636e,color:#1f2328,stroke-dasharray:2 2
```

## M2 Inventory lists

Private and shared lists, plain and collection items, real-time sync and offline use, in English and Danish.

**Progress:** 665/695 done (95%), 30 open.

### Tasks

| Task | Title | Status | Depends on | Who | PR |
|---|---|---|---|---|---|
| M2-01 | Plan M2&#58; docs/milestones/M2.md and PR-sized tasks in this file | done | M2-02 | planner | [#645](https://github.com/bondo/tally/issues/645) |
| M2-10 | Rules&#58; counted item writes and the 2,000-item cap (itemCount, haveCount, countedItem) | done | M2-09 | implementer |  |
| M2-19 | Data&#58; items 1, the open list's listeners and the counted add (part 1 of M2-19) | done | M2-18.1, M2-06, M2-10 | implementer |  |
| M2-19.1 | Data&#58; items 1, the edit&#58; a Save as an update() of the changed fields and the flip as a counted bat… | done | M2-19 | implementer |  |
| M2-19.1.1 | Data&#58; items 1, FakeItems in &#58;core&#58;testing with the Items contract tests (part 3 of M2-19) | done | M2-19.1 | implementer |  |
| M2-24 | Account deletion&#58; the AUTH-04 list steps in DeleteAccount's order, bound in the app graph, with th… | done | M2-40, M2-22 | implementer |  |
| M2-55 | Device coverage 1&#58; account and start screens on the emulator (reset password, change password, e… | done | M2-51, M2-50.4 | implementer |  |
| M2-56 | Device coverage 2&#58; household management on the emulator (remove member and its notice, leave,… | done | M2-51 | implementer |  |
| M2-61 | Old data 2&#58; install over the previous version on the emulator&#58; the signed-in user stays signed in … | done | M2-44 | implementer |  |
| M2-62 | 2,000 items 1&#58; a list at the item cap opens, scrolls to its last item and stays correct on the e… | done | M2-50.3, M2-50.4, M2-20, M2-32 | implementer |  |
| M2-64 | Process death and rotation 1&#58; a device test module that kills the app's process for real; sign-up … | done | M2-50, M2-50.4, M2-50.2 | implementer |  |
| M2-45 | Update gate emits the stored minimum first, then the fetched one, so the first frame does not … | done | M2-44, M2-O3 | implementer |  |
| M2-68 | Trace 3&#58; trace tags on the existing tests of START-01 and the AUTH stories (M1 lines) | done | M2-67 | implementer |  |
| M2-75 | Pairwise golden set&#58; English dark at 200 % on every screen, Danish light offline on screens with … | done | M2-35 | implementer |  |
| M2-150 | The compat suite also sends the writes in the other forms installed apps send (#1210) | done | M2-77.3 | implementer |  |
| M2-90 | LIST-01.5 in the stories&#58; a tap on a list opens it, and Back returns to the Lists screen (bug #945)… | done | none | implementer |  |
| M2-81 | Rules tests&#58; the beforeAll initializeTestEnvironment of a suite times out at Jest's 5,000 ms hoo… | done | none | implementer |  |
| M2-102 | Fix the flaky processdeath Recents return for good&#58; CreateAccountSurvivalTest (#1052, #1057, #1061) | done | M2-100 | implementer |  |
| M2-102.1 | Fix the processdeath Recents return flake that recurred after M2-102 (#1061) | done | M2-102 | implementer |  |
| M2-92 | No re-order shows while the open-list transition runs&#58; the Lists screen and the open list (bug #9… | done | none | implementer |  |
| M2-156 | A removal notice left open on a second device no longer takes the lists out of sharing after a rej… | done | M2-117 | implementer |  |
| M2-156.1 | The self-heal's unshare cannot land late, after a rejoin&#58; no page left in the offline queue | done | M2-156 | implementer |  |
| M2-156.1.1 | The unshare of Delete household and of the Leave cannot land late, after a new share on another de… | done | M2-156.1 | implementer |  |
| M2-86 | Tooling&#58; session_sweep.py and agent_metrics.py session-row read a get_session reply wrapped in … | done | none | implementer |  |
| M2-96 | Lists order choice, part 1&#58; domain ordering, device preference and view model (no UI) | done | M2-29 | implementer |  |
| M2-96.2 | Lists screen&#58; the sort menu in the top bar (Last opened, Name), strings en and da, Compose tests… | done | M2-96 | implementer |  |
| M2-02 | Brainstorm AI features Tally could add, possibly only for whitelisted or paying users&#58; a proposal… | done | none | planner | [#634](https://github.com/bondo/tally/issues/634) |
| M2-O3 | Decide the #713 startup fixes from the CI before figures&#58; gate semantics for fixes 2a and 2b, and… | done | M2-44 | owner |  |
| M2-08 | Rules&#58; share, stop sharing, members' access and the sharedWith query (lists 2; spike d) | done | M2-07 | implementer |  |
| M2-11 | Rules&#58; two-phase list delete (deleting flag; #208) | done | M2-10 | implementer |  |
| M2-32 | Add and edit item (ITEM-01, ITEM-02; wireframes 07, 08, 23) | done | M2-31, M2-19.1, M2-19.1.1, M2-32.1, M2-32.2, M2-32.3, M2-32.4 | implementer |  |
| M2-32.1 | Add and edit item 1, domain&#58; the sheet's draft check, per-field name and year errors from the t… | done | M2-04, M2-19 | implementer |  |
| M2-32.2 | Add and edit item 2&#58; the item sheet view model, add with the input left open, the edit's Save,… | done | M2-32.1, M2-19.1.1 | implementer |  |
| M2-32.3 | Add and edit item 3&#58; the add sheet of wireframes 07 and 23 and the shared name and year fields … | done | M2-32.1 | implementer |  |
| M2-32.4 | Add and edit item 4&#58; the edit sheet of wireframe 08 with I have it, Cancel and Save, without R… | done | M2-32.3 | implementer |  |
| M2-32.5 | Add and edit item 5&#58; goldens of the add sheets and the edit sheet over the open list (part 5 of M… | done | M2-32.3, M2-32.4 | implementer |  |
| M2-50 | Flow tests 1&#58; &#58;core&#58;testing-android, the Firebase emulator REST helpers shared by both androidTes… | done | none | implementer |  |
| M2-50.4 | Flow tests 1e&#58; an admin seeding write in &#58;core&#58;testing-android, a Firestore document written p… | done | M2-50 | implementer |  |
| M2-50.2 | Flow tests 1a&#58; cleartext to 10.0.2.2 for the debug app, the build guard's exception and the releas… | done | none | implementer |  |
| M2-50.3 | Flow tests 1c&#58; the Hilt androidTest harness that runs the real app against the emulator suite, an… | done | M2-50, M2-50.2 | implementer |  |
| M2-50.1 | Flow tests 1d&#58; sign-up smoke through the real UI against the Auth emulator | done | M2-50.3 | implementer |  |
| M2-53 | Tooling&#58; the ui job prints the &#58;app androidTest result XML on failure, as it does for &#58;core&#58;data | done | none | implementer |  |
| M2-57 | Device coverage 3&#58; list screens beyond the journey on the emulator (rename, delete, remove with… | done | M2-52, M2-30.3, M2-33, M2-35 | implementer |  |
| M2-57.1 | Find why a second item added to one list hangs on the add sheet's Done in the ui job (found by M… | done | M2-57 | implementer |  |
| M2-48 | Optional&#58; create the account view models only on the Account screen, and apply the stored crash-r… | dropped | M2-44, M2-O3 | implementer |  |
| M2-70 | risk_class on task rows&#58; A, B or C, validated by scripts/tasks.py | done | none | implementer |  |
| M2-77 | Compat 2a&#58; a supported floor in the repository, and the refusal to lower it | done | M2-76 | implementer |  |
| M2-77.2 | Compat 2b&#58; the write parser, the seeded world and the scenarios of every write-shape fixture | done | M2-77 | implementer |  |
| M2-77.3 | Compat 2c&#58; every supported write-shape fixture runs against the current rules | done | M2-77.2 | implementer |  |
| M2-77.1 | The firebase CI job fetches main, so the floor-lowering test of M2-77 runs there | done | M2-77 | implementer |  |
| M2-79 | Queued offline writes rejected after a rules change&#58; an emulator test and what the user sees | done | M2-20.2, M2-33 | implementer |  |
| M2-79.1 | Data&#58; a queued write the live rules reject is resent once, dropped and told of; the emulator test… | done | M2-20.2, M2-33 | implementer |  |
| M2-79.2 | App&#58; the open list tells of dropped changes in one plural message and the update gate reads config… | done | M2-79.1 | implementer |  |
| M2-101 | Bug #1051&#58; a second household invite shows invite failed although the invite was written | done | M2-15, M2-56 | implementer |  |
| M2-182 | Rules compat suite&#58; the rarer forms and writes at a limit (#1281, #1282) | done | M2-150 | implementer |  |
| M2-103 | Fix the flaky AccountFlowTest Firestore internal-error crash (#1074) | done | none | implementer |  |
| M2-94 | Plan&#58; testing animations and transitions (docs/proposals/animation-testing.md and rows M2-94.1… | done | none | planner | [#961](https://github.com/bondo/tally/issues/961) |
| M2-94.1 | Shared frame-stepped Compose test helper with self-tests, and a docs/TESTING.md paragraph | done | none | implementer |  |
| M2-94.2 | OrderHold&#58; a pure state machine that holds a list order during a transition, with property tests … | done | none | implementer |  |
| M2-94.3 | Lists screen holds its order through the open transition by OrderHold, with a frame-stepped #956 … | done | M2-94.1, M2-94.2 | implementer |  |
| M2-94.4 | Add item sheet&#58; frame-stepped test of focus and sheet timing on the helper; SheetLift state mac… | done | M2-94.1, M2-93 | implementer | [#988](https://github.com/bondo/tally/issues/988) |
| M2-94.5 | Emulator frame-capture test&#58; the Add item sheet rises once with the keyboard and is never cover… | done | M2-94.4 | implementer |  |
| M2-94.6 | Open list holds its order through the open transition by OrderHold, with a frame-stepped #956 tes… | done | M2-94.3 | implementer |  |
| M2-95 | Add item&#58; the I have it box on the add sheet (ITEM-01.10) | done | M2-32.3, M2-32.2, M2-32 | implementer |  |
| M2-139 | Report more when an Auth emulator request is dropped (diagnostics for the flake of #1209) | done | none | implementer |  |
| M2-06 | Domain&#58; counted item writes and the multi-replica sync simulation (#207, #39) | done | M2-04 | implementer |  |
| M2-07 | Rules&#58; create list, the creator's read, query and rename (lists 1) | done | M2-03 | implementer |  |
| M2-09 | Rules&#58; items, fields and access (lists/{lid}/items/{iid}; counters come in M2-10) | done | M2-08 | implementer |  |
| M2-14 | Rules&#58; list parts of HH-05, HH-06 and AUTH-04 (owner's unshare in Remove, each batch order) | done | M2-08, M2-11 | implementer |  |
| M2-65 | Process death and rotation 2&#58; create list and the item edit sheet survive rotation and process dea… | done | M2-64, M2-30.1, M2-32 | implementer |  |
| M2-43 | Startup measurement 3a&#58; scripts/startup_measure.py, seed the owner through the emulator REST A… | done | M2-41, M2-42 | implementer |  |
| M2-43.3 | Startup measurement 3b&#58; scripts/startup_measure.py, adb, sign in, the owner-path checks, one co… | done | M2-43 | implementer |  |
| M2-43.1 | Startup measurement 3c&#58; scripts/startup_measure.py part 2, the offline set, base and head altern… | done | M2-43, M2-43.3 | implementer |  |
| M2-43.4 | Startup measurement 3c-2&#58; set P-RTT with the emulator delay, and the delay check | done | M2-43.1 | implementer |  |
| M2-43.5 | Startup measurement 3c-3&#58; the delaying proxy as the second way for set P-RTT | done | M2-43.4 | implementer |  |
| M2-43.6 | Startup measurement 3c-4&#58; phone mode for scripts/startup_measure.py | done | M2-43.4 | implementer |  |
| M2-43.2 | Startup measurement 3d&#58; netem on the runner's loopback as the last fallback for the P-RTT delay | done | M2-43.5 | implementer |  |
| M2-47 | Optional&#58; SplashScreen over the Loading state, with a ceiling (#713 fix 3) | done | M2-44, M2-O3, M2-46 | implementer |  |
| M2-290 | Tooling&#58; session_sweep.py takes the get_session replies from the transcript, nobody retypes them | done | none | implementer |  |
| M2-110 | Fix the flaky QueuedWritesRulesEmulatorTest rename-with-tick classification (#1200) | done | none | implementer |  |
| M2-294 | Tooling&#58; format the remaining Python files in about ten mechanical PRs, then check it in CI (iss… | done | none | implementer |  |
| M2-294.1 | ruff format, PR 1 of 9 (issue 40) | done | M2-294 | implementer |  |
| M2-294.2 | ruff format, PR 2 of 9 (issue 40) | done | M2-294 | implementer |  |
| M2-294.3 | ruff format, PR 3 of 9 (issue 40) | done | M2-294 | implementer |  |
| M2-294.4 | ruff format, PR 4 of 9 (issue 40) | done | M2-294 | implementer |  |
| M2-294.5 | ruff format, PR 5 of 9 (issue 40) | done | M2-294 | implementer |  |
| M2-294.6 | ruff format, PR 6 of 9 (issue 40) | done | M2-294 | implementer |  |
| M2-294.7 | ruff format, PR 7 of 9 (issue 40) | done | M2-294 | implementer |  |
| M2-294.8 | ruff format, PR 8 of 9 (issue 40) | done | M2-294.7 | implementer |  |
| M2-294.9 | ruff format, PR 9 of 9 (issue 40) | done | M2-294 | implementer |  |
| M2-294.10 | Check ruff format on the whole tree in CI (issue 40) | done | M2-294.1, M2-294.2, M2-294.3, M2-294.4, M2-294.5, M2-294.6, M2-294.7, M2-294.8, M2-294.9 | implementer | [#1677](https://github.com/bondo/tally/issues/1677) |
| M2-366 | A confirmed email is remembered on the phone, also when Continue was never tapped | done | none | implementer |  |
| M2-287 | Tooling&#58; sessions start without the tools that no Tally role uses | done | none | implementer |  |
| M2-137 | Testers get a build only after main is green (review T-06) | done | none | implementer |  |
| M2-208 | Tooling&#58; the Play upload waits for main's tests without holding a runner (CI speed review, prop… | done | M2-193 | implementer |  |
| M2-369 | Update the app comes before the dialog of an unfinished account deletion | done | none | implementer |  |
| M2-289 | Tooling&#58; the orchestrator helpers get agent definitions with only the tools they need | done | none | implementer |  |
| M2-20 | Data&#58; items 2, the counted tick, untick and delete (part 1 of M2-20) | done | M2-19, M2-19.1, M2-12 | implementer |  |
| M2-20.3 | Data&#58; items 2, the Undo of a delete as a counted create with its adder and createdAt (part 2 of … | done | M2-20 | implementer |  |
| M2-20.1 | Data&#58; items 2, two phones racing counted writes offline, each followed by a recount (part 3 of … | done | M2-20.3 | implementer |  |
| M2-20.2 | Data&#58; items 2, after a denied item write 1&#58; the server read-back, the classification and the res… | done | M2-20.1 | implementer |  |
| M2-20.2.1 | Data&#58; items 2, after a denied item write 1b&#58; the messages, ItemRemoved, ListFull and AccessLo… | done | M2-20.2 | implementer |  |
| M2-20.4 | Data&#58; items 2, after a denied item write 2&#58; the replay of later changes once a denied create's i… | done | M2-20.2, M2-20.2.1 | implementer |  |
| M2-20.4.1 | Data&#58; items 2, after a denied item write 3&#58; ItemCommits holds a denied create's later ticks a… | done | M2-20.4 | implementer |  |
| M2-20.4.2 | Data&#58; items 2, after a denied item write 4&#58; a denied create found Benign gives back its held tic… | done | M2-20.4.1 | implementer |  |
| M2-21 | Data&#58; share, stop sharing and the two-phase list delete's pass (part 1 of M2-21) | done | M2-20, M2-11 | implementer |  |
| M2-21.1 | Data&#58; the list delete's resume at an app start and the two-client tests (part 2 of M2-21) | done | M2-21 | implementer |  |
| M2-21.1.1 | Domain&#58; count the list delete's pass and its start-time resume in ReadEstimate (part 4 of M2-2… | done | M2-21, M2-21.1 | implementer |  |
| M2-21.2 | App&#58; run the list delete's resume at each signed-in start (part 3 of M2-21) | done | M2-21.1 | implementer |  |
| M2-23 | Data&#58; list part of Remove member, at removal and at the owner's start (#574) | done | M2-22, M2-44 | implementer |  |
| M2-25 | Data&#58; anonymise former members on an open list (M2.md L6, Q1 A), part 1&#58; the planner and Fire… | done | M2-19, M2-13 | implementer |  |
| M2-25.1 | Data&#58; the lazy anonymise of former members reads again and retries after a benign page failure … | done | M2-25 | implementer |  |
| M2-25.2 | Data&#58; the open list runs the lazy anonymise of former members once per open (part 3 of M2-25) | done | M2-25.1 | implementer |  |
| M2-31 | Open list&#58; sorted items, progress, show only missing, I have it (ITEM-04, ITEM-05; wireframe… | done | M2-29, M2-20, M2-19.1.1, M2-31.1, M2-31.2, M2-31.2.1, M2-31.3 | implementer |  |
| M2-31.1 | Open list 1&#58; the view model with the ITEM-05 order, progress, the filter, the tick and the last… | done | M2-29, M2-20, M2-19.1.1 | implementer |  |
| M2-31.2 | Open list 2&#58; the screen of wireframes 05 and 22&#58; summary line, rows with I have it, Add item… | done | M2-31.1 | implementer |  |
| M2-31.2.1 | Open list 2.1&#58; Show only missing chip and the years of a collection row (part 2 of M2-31, split… | done | M2-31.2 | implementer |  |
| M2-31.3 | Open list 3&#58; the empty state of wireframe 13, the nothing-missing line and the goldens of the o… | done | M2-31.2, M2-31.2.1 | implementer |  |
| M2-71 | Risk classes on every open implementer row, and the field required on open implementer rows f… | done | M2-70 | implementer |  |
| M2-252 | Flaky startup job&#58; every uiautomator dump fails at P-RTT's sign-in (#1204) | done | M2-124 | implementer |  |
| M2-163 | Checklist&#58; correct the lines stale against ADR 0001 and the code, and give each R8-08 deviation a r… | done | none | implementer |  |
| M2-163.1 | Adaptive layouts&#58; screens follow the window size class (#869, checklist section 10) | done | none | implementer |  |
| M2-163.2 | Previews for the household, account, join, home, second-factor and shared components (#869) | done | none | implementer |  |
| M2-163.3 | Previews for the open-list components and the missing font-scale previews (#869) | done | M2-163.2 | implementer |  |
| M2-163.4 | Translator notes&#58; context comments and xliff&#58;g on the string resources (#869) | done | none | implementer |  |
| M2-163.5 | Sign-in and second-factor code screens become NavDisplay entries (#869, checklist section 3) | done | none | implementer |  |
| M2-163.5.1 | Second-factor code screen over its hosts becomes a NavDisplay entry (#869, checklist section 3) | done | M2-163.5 | implementer |  |
| M2-93 | Fix&#58; the add item sheet and the keyboard rise together in one movement (bug #958) | done | M2-93.1 | implementer | [#963](https://github.com/bondo/tally/issues/963) |
| M2-93.1 | One shared custom item sheet (imePadding, plain slide, own drag-to-dismiss) for the add and ed… | done | none | implementer |  |
| M2-113 | Declare app/src/main as an input of &#58;core&#58;domain&#58;test so CI cannot cache-mask architecture failu… | done | none | implementer |  |
| M2-124 | Flaky startup job&#58; signin_email_button not found within 30 s (#1204) | done | none | implementer |  |
| M2-288 | Tooling&#58; from review round 2 on, the first reviewer of a sync-merge or security-rules PR runs a… | done | none | implementer |  |
| M2-138 | Find the state issue by its label; the read-only tools use it (review C-04, part 1) | done | none | implementer |  |
| M2-138.1 | merge_ready.py and the veto check read the state issue by label; remove the pointer (review C-04… | done | M2-138, M2-143 | implementer |  |
| M2-13 | Rules&#58; anonymise former members (M2.md L6, Q1 A) and its PLAN 3.1 and 3.2 rows | done | M2-12, M2-O1, M2-17 | implementer |  |
| M2-18 | Data&#58; lists 1, the Lists contract, the overview merge, unsent changes and FakeLists (part 1 of 2;… | done | M2-04, M2-08 | implementer |  |
| M2-18.1 | Data&#58; lists 1, Firestore create, rename, the overview listeners, unsent changes wiring and the r… | done | M2-18 | implementer |  |
| M2-69 | Trace 4&#58; trace tags on the existing tests of HH, LANG and SYNC-03 (M1 lines) and of the M2 rows … | done | M2-67 | implementer |  |
| M2-380 | Tooling&#58; repeat_tests.py runs the pair once as a warm-up that is not counted | done | none | implementer |  |
| M2-291 | Tooling&#58; merge_ready.py waits out mergeable_state unknown | done | none | implementer |  |
| M2-121 | Tooling&#58; the &#96;ui&#96; job skips the emulator on a PR that cannot affect it (review T-04) | done | none | implementer |  |
| M2-91 | Fix&#58; CountedRacesEmulatorTest AccessLost assertion is flaky in the ui job (#928) | done | none | implementer | [#952](https://github.com/bondo/tally/issues/952) |
| M2-342 | A start with an expired sign-in token shows the lists at once | done | M2-366 | implementer |  |
| M2-142 | Tests for the queued-writes wait, the delete resume with a pending write, and the export sourc… | done | none | implementer |  |
| M2-173 | The start-time list delete runs again after an offline start (#874) | done | M2-21.2 | implementer |  |
| M2-173.1 | The start-time list delete no longer fails the self-heal's unshare (#873) | done | M2-173, M2-22, M2-147, M2-156.1 | implementer |  |
| M2-323 | Sign-out waits for refused changes that are still being followed, and asks before it drops them | done | M2-128.4.1, M2-213 | implementer |  |
| M2-194 | Tooling&#58; the check scripts and their tests read YAML with the C parser (CI speed review, proposa… | done | none | implementer |  |
| M2-365 | A tapped invite link opens in the Tally that is already open | done | none | implementer |  |
| M2-85 | Fix&#58; ItemsEmulatorTest.anOfflineEditAndTickOfAnItemAnotherPhoneDeletedDoNotBringItBack times ou… | done | none | implementer |  |
| M2-346 | Rules&#58; handing over a household may also empty createdBy | done | M2-270.3, M2-324, M3-08.1 | implementer |  |
| M2-O6 | Approve the new texts of code review 4 (en, da), or say what to change | done | none | owner |  |
| M2-206 | Tooling&#58; the CI checkers find a job in ci.yml or ci-slow.yml (CI speed review, proposal 4, part… | done | M2-165, M2-193 | implementer |  |
| M2-206.1 | Tooling&#58; marking a PR ready starts only the slow CI jobs (CI speed review, proposal 4, part 2) | done | M2-206, M2-211 | implementer |  |
| M2-206.1.1 | Check the call of ci-slow.yml on main and on a ready PR, once M2-206.1 is merged | done | M2-206.1 | implementer |  |
| M2-367 | The sign-in forms stay as they are until the app leaves them | done | none | implementer | [#1681](https://github.com/bondo/tally/issues/1681) |
| M2-367.1 | The typed email goes along to Reset password and back | done | M2-367 | implementer |  |
| M2-348 | Rules tests&#58; a tick or a choice of order that also sets schemaVersion is denied | done | M2-270.3 | implementer |  |
| M2-198 | Plan&#58; pinned and archived lists, and a type filter (docs) | done | none | planner |  |
| M2-198.1 | The Lists screen can show one type of list&#58; domain, device store and view model | done | none | implementer |  |
| M2-198.2 | UI&#58; the type filter in the sort menu, its chip, and the empty result | done | M2-198.1 | implementer |  |
| M2-299 | Data&#58; the check when the app comes to the front no longer repeats a false removal (#1306) | done | M2-156 | implementer |  |
| M2-149 | Kover figures per module are recorded, and &#58;core&#58;data is measured (issue 865) | done | none | implementer |  |
| M2-149.1 | &#58;core&#58;data coverage counts its emulator tests and has a floor | done | M2-149 | implementer |  |
| M2-149.2 | Why the core&#58;data JVM coverage figure fell from 376 to 209 lines (docs) | done | M2-149 | implementer |  |
| M2-22 | Data&#58; list parts of Leave and the self-heal (unshare own lists before the batch or the clear) | done | M2-21, M2-14 | implementer |  |
| M2-40 | Data&#58; the AUTH-04 list calls over Firebase with emulator tests, not yet called by the account del… | done | M2-12, M2-21, M1-32 | implementer |  |
| M2-35 | Offline banner (SYNC-01, OQ-14; wireframe 06) | done | M2-31 | implementer |  |
| M2-35.1 | Offline banner 2&#58; keep the bar until the waiting changes are sent (SYNC-01, OQ-14; wireframe 06) | done | M2-35 | implementer |  |
| M2-35.2 | Offline banner 3&#58; the open-list banner through MainActivity (SYNC-01) | done | M2-35 | implementer |  |
| M2-35.3 | Fix main red&#58; release-gate selftest expects the firestoreSession graph call from before the appli… | done | M2-35.1 | implementer |  |
| M2-58 | Device coverage 4&#58; export lists to JSON and CSV on the emulator | done | M2-52, M2-28 | implementer |  |
| M2-36 | Done-when&#58; two-client sync UI test (SYNC-02) | done | M2-31, M2-50.3 | implementer |  |
| M2-117 | A member removed, or whose household is deleted, while the app is in memory is told and can … | done | M2-23 | implementer |  |
| M2-260 | Tooling&#58; the &#96;ui&#96; job runs as three parallel jobs behind a final &#96;ui&#96; job | done | M2-206.1, M2-260.2, M2-260.3 | implementer |  |
| M2-260.3 | Tooling&#58; the &#96;data&#96; part of the &#96;ui&#96; job runs as two parallel halves | done | M2-260.2 | implementer |  |
| M2-260.2 | Tooling&#58; prove that the two halves of the &#58;core&#58;data tests run every test, and wait for a &#96;ui&#96; be… | done | M2-206.1 | implementer |  |
| M2-260.1 | Tooling&#58; time each &#58;core&#58;data emulator test and shorten the slow ones without losing a check | done | M2-260 | implementer |  |
| M2-260.1.1 | Tooling&#58; shorten the slow tests of the app part of the &#96;ui&#96; job without losing a check | done | M2-260.1 | implementer |  |
| M2-260.1.2 | Tooling&#58; the app part of &#96;ui&#96; names its slowest tests (building its APKs before the emulator boo… | done | M2-260.1.1 | implementer |  |
| M2-210 | Flaky test&#58; processdeath's return through Recents fails again (#1061) | done | M2-102.1 | implementer |  |
| M2-210.1 | Remove the Recents return helpers that no test calls since M2-210 | done | M2-210 | implementer |  |
| M2-343 | The user's name and the household are listened to only while a screen shows them | done | M2-312 | implementer |  |
| M2-183 | Rules tests&#58; try each mutant's known case first | done | none | implementer |  |
| M2-183.1 | Tooling&#58; verify.sh shows the mutants' case numbers that are out of date | done | M2-183 | implementer |  |
| M2-193 | Tooling&#58; main is tested one CI run at a time, newest commit next (CI speed review, proposal 1) | done | M2-137, M2-165 | implementer |  |
| M2-214 | One Firestore listener helper&#58; when a sign-out closes the connection the Lists overview no longer… | done | M2-128, M2-176.1 | implementer |  |
| M2-214.1 | One paged unshare&#58; unshareListsOf and unshareRemovedMembersLists share their query and write (r… | done | M2-156.1, M2-214 | implementer |  |
| M2-214.2 | The last-opened prune's listeners use the one helper too (the fifth copy, after review C-08) | done | M2-214 | implementer |  |
| M2-225 | Data&#58; an open list ends at AccessLost when the member is removed or the household is deleted, a… | done | M2-176 | implementer |  |
| M2-115 | Export&#58; replacing an older file leaves no old text behind, items keep the app's order, and the CSV… | done | none | implementer |  |
| M2-O5 | Approve My order&#58; the wireframes, the texts in English and Danish, the stories and the privacy l… | done | M2-270.1 | owner |  |
| M2-326 | Stories&#58; what code review 3 changes for the person using the app (docs) | done | none | implementer |  |
| M2-106 | Fix the flaky ui failure 'No compose hierarchies found in the app' (#1135) | done | none | implementer |  |
| M2-347 | Data&#58; handing over a household empties createdBy | done | M2-346 | implementer |  |
| M2-337 | Line breaks in a pasted name become spaces | done | M2-312 | implementer |  |
| M2-147 | Data&#58; a changed list no longer ends the owner's unshare (#1191), and a Leave unshares once more a… | done | M2-22, M2-23 | implementer |  |
| M2-378 | A refused invite checks whether the app is too old | done | none | implementer |  |
| M2-178 | Crash reports of the release build name the app's own classes and methods (#540) | done | none | implementer |  |
| M2-108 | Fix the flaky ItemCapListTest seed&#58; HTTP 499 from the Firestore emulator (#1147) | done | none | implementer |  |
| M2-209 | Tooling&#58; the screenshots job runs only the screenshot tests (CI speed review, proposal 14) | done | M1-03 | implementer |  |
| M2-O1 | Answer the M2 planning questions Q1-Q3 (docs/milestones/M2.md section 3) | done | none | owner |  |
| M2-O2 | R10 device notes for M2 (docs/reviews/README.md 3.5) | owner to-do | M2-29, M2-30.1, M2-30.2, M2-30.3, M2-30.4, M2-31, M2-32, M2-33, M2-34, M2-35, M2-28 | owner |  |
| M2-03 | PLAN amendments from the M2 plan&#58; lists data model, names, counters, caps, two-phase delete,… | done | none | implementer | [#646](https://github.com/bondo/tally/issues/646) |
| M2-04 | Domain&#58; list and item models and validation (list name 1-80, item name 1-200, years 1900 to c… | done | none | implementer |  |
| M2-05 | Domain&#58; item order per type, show only missing, progress, duplicate-name hint, overview order | done | M2-04 | implementer |  |
| M2-12 | Rules&#58; Undo create with the original adder, and the own-uid anonymise | done | M2-10 | implementer |  |
| M2-15 | Rules and data&#58; invite cap of 20 per household per 24-hour window (Create invite batch) | done | M2-03 | implementer |  |
| M2-15.1 | Rules&#58; the invite create requires the household's invite-cap update (getAfter, countedInvite == the… | done | M2-15 | implementer |  |
| M2-15.2 | App&#58; the invite limit message (both window shapes denied, 20 in a live window) | done | M2-15 | implementer |  |
| M2-16 | Rules and data&#58; the household soft delete also nulls createdBy (M2.md L7, Q1 A) | done | M2-O1, M2-03 | implementer |  |
| M2-17 | Rules fuzzing&#58; extend the M1-06 reference model and fuzzer to lists and items | done | M2-11, M2-12, M2-14 | implementer |  |
| M2-26 | Last-opened store (OQ-35, privacy Q13) | done | M2-05 | implementer |  |
| M2-27 | Export domain&#58; JSON and CSV of every list I can see (OQ-38) | done | M2-04 | implementer |  |
| M2-28 | Export data and UI&#58; Account row, JSON or CSV choice, the system file picker | done | M2-27, M2-19 | implementer |  |
| M2-29 | Lists screen (LIST-01; wireframes 02, 03), replacing the M1 home | done | M2-18.1, M2-26 | implementer |  |
| M2-30 | Create, rename and delete list (LIST-02..04; wireframes 04, 11) | dropped | M2-31, M2-21 | implementer |  |
| M2-30.1 | Create-list dialog&#58; view model, name, type chosen once, field error (LIST-02; wireframe 04) | done | M2-29, M2-18.1 | implementer |  |
| M2-30.4 | Create list entry on the Lists screen&#58; open the dialog, open the new list's route, dialog goldens … | done | M2-29, M2-30.1 | implementer |  |
| M2-30.2 | Rename list from the open list's menu (LIST-03; wireframes 04 (name only), 10) | done | M2-31, M2-30.1 | implementer |  |
| M2-30.3 | Delete list (LIST-04; wireframe 11; confirm with name and item count as &lt;plurals&gt;, #198 item… | done | M2-30.2, M2-21.2 | implementer |  |
| M2-33 | Remove with Undo and the SYNC-02 messages (ITEM-03; wireframe 09) | done | M2-32, M2-32.5, M2-20.2, M2-20.2.1 | implementer |  |
| M2-34 | Share and stop sharing (VIS-02, VIS-04; wireframes 10, 12, 33) | done | M2-30.2, M2-34.1 | implementer |  |
| M2-34.1 | Share and stop sharing&#58; view model and the open list's household and creator state (VIS-02, VIS-0… | done | M2-30.2 | implementer |  |
| M2-51 | Flow tests 2&#58; end-to-end journey, two users through the real UI&#58; sign-up and verification, name,… | done | M2-50.3, M2-50.1 | implementer |  |
| M2-52 | Flow tests 3&#58; the journey goes on&#58; a shared and a private list, an item, the second user sees the… | done | M2-51, M2-30.1, M2-32, M2-34 | implementer |  |
| M2-84 | Tooling&#58; CI names every failing androidTest testcase (scripts/failing_tests.py) for the &#58;core&#58;data… | done | none | implementer |  |
| M2-54 | Tooling&#58; release smoke installs and launches the R8-minified release APK on the emulator and rea… | done | none | implementer |  |
| M2-59 | Device coverage 5&#58; a JVM check that every screen of the app is opened by at least one emulator te… | done | M2-36, M2-51, M2-52, M2-55, M2-56, M2-57, M2-58, M2-64, M2-65 | implementer |  |
| M2-59.1 | Device coverage 6&#58; the name step and the private dialog roots of the screen coverage list | done | M2-59 | implementer |  |
| M2-60 | Old data 1&#58; older Firestore document shapes are read by today's app and accept today's first writ… | done | none | implementer |  |
| M2-63 | 2,000 items 2&#58; frame-time budget for scrolling the 2,000-item list, measured on the runner em… | done | M2-44, M2-31, M2-63.1 | implementer |  |
| M2-63.1 | 2,000 items 2a&#58; frame-time statistics and the F15 budget verdict (framestats parser, percentile… | done | M2-44, M2-31 | implementer |  |
| M2-37 | Privacy text en/da and the stories wording after the M2 decisions (docs) | done | M2-O1, M2-24, M2-25, M2-25.1, M2-25.2, M2-26, M2-28 | implementer |  |
| M2-41 | Startup measurement 1&#58; report fully drawn when the start root is Ready, and trace sections for … | done | none | implementer |  |
| M2-42 | Startup measurement 2&#58; a benchmark build type (release-like, debug-signed) on the Firebase emul… | done | none | implementer |  |
| M2-44 | Startup measurement 4&#58; CI workflow that measures the cold start on a GitHub runner emulator a… | done | M2-43.1, M2-43.4, M2-43.5, M2-43.6, M2-43.2 | implementer |  |
| M2-46 | Self-heal off the first frame&#58; pending() emits no notice first and runs its server reads in the b… | done | M2-44, M2-O3, M2-45, M2-23, M2-117, M2-156 | implementer |  |
| M2-66 | Trace 1&#58; acceptance-line ids in the stories file and the trace check's id rules, run by verify.sh a… | done | none | implementer |  |
| M2-67 | Trace 2&#58; trace tags in test files, the untraced-line check for closed milestones and --milestone,… | done | M2-66 | implementer |  |
| M2-72 | Process&#58; REVIEW.md test-strategy item, a CLAUDE.md line and the role prompts (risk class, tech… | done | M2-66, M2-70 | implementer |  |
| M2-73 | Coverage model&#58; story, risk-class and system-level coverage computed from repository data | done | M2-67, M2-70 | implementer |  |
| M2-73.1 | CI steps for the coverage model tests and script | done | M2-73 | implementer |  |
| M2-74 | Status page&#58; donut graphs of story, risk-class and system-level coverage (static SVG, light and da… | done | M2-73 | implementer |  |
| M2-76 | Compat 1&#58; the app's Firestore write shapes as a checked-in fixture, and a test that fails when t… | done | M2-20.4.1 | implementer |  |
| M2-76.1 | Compat 1, part 1a&#58; users and households write payloads as pure builders | done | M2-20.4.1 | implementer |  |
| M2-76.2 | Compat 1, part 1b&#58; list and item write payloads as pure builders | done | M2-76.1 | implementer |  |
| M2-76.3 | Compat 1, part 2a&#58; the write-shape fixture reader, diff and renderer | done | M2-76.2 | implementer |  |
| M2-76.4 | Compat 1, part 2b&#58; the write-shape catalog and compat-1 for users and households | done | M2-76.3 | implementer |  |
| M2-76.5 | Compat 1, part 2c&#58; member removal, ownership transfer, household delete and cleanup write sha… | done | M2-76.4 | implementer |  |
| M2-76.6 | Compat 1, part 2d&#58; list and item write shapes in compat-1 and the scan of every call site | done | M2-76.5 | implementer |  |
| M2-78 | Compat 3&#58; the rules deploy refuses while the live minVersionCode is below the supported floor | done | M2-77 | implementer |  |
| M2-78.1 | Compat 3 follow-up&#58; min_version_check.py reads config/app with the deploy's own identity, befo… | ready | M2-78, MO-O8, MO-O22 | implementer |  |
| M2-80 | Read-only lists&#58; a list whose schemaVersion is newer than the app knows opens read-only with a… | done | M2-30.2, M2-30.3, M2-31, M2-32, M2-33, M2-34, M2-80.1, M2-80.2, M2-80.3, M2-80.4 | implementer |  |
| M2-80.1 | Read-only lists, step 2&#58; list write refusals (rename, share, stop sharing, delete) and reading sc… | done | M2-30.2, M2-30.3, M2-31, M2-32, M2-33, M2-34 | implementer |  |
| M2-80.2 | Read-only lists, step 3&#58; item write refusals (add, edit, remove, check, undo) | done | M2-80.1 | implementer |  |
| M2-80.3 | Read-only lists, step 4&#58; open-list and Lists screens (controls hidden, update prompt, read-only m… | done | M2-80.2 | implementer |  |
| M2-80.4 | Read-only lists, step 5&#58; emulator test for the item writes, and closing M2-80 | done | M2-80.3 | implementer |  |
| M2-49 | Optional TOTP two-step verification (AUTH-09) | blocked | M1-32, M1-O3, M2-49.1, M2-49.2, M2-49.3, M2-49.4, M2-49.5, M2-O4 | implementer |  |
| M2-49.1 | TOTP domain model&#58; TotpCode, TotpSecret, otpauth URI, TotpAnswer | done | M1-32 | implementer |  |
| M2-49.2 | TOTP Firebase adapter&#58; enrol, finish, turn off, with the enrollment refusal as its own answer | done | M2-49.1 | implementer |  |
| M2-49.3 | Second factor at sign-in and at re-auth (wireframe 31 view model) | done | M2-49.2, M1-22.1, M2-49.3.1, M2-49.3.2, M2-49.3.3, M2-49.3.4 | implementer |  |
| M2-49.3.1 | Second factor domain&#58; SecondFactorRequired, SecondFactorResolver, SecondFactor.submit | done | M2-49.2 | implementer |  |
| M2-49.3.2 | Second factor at sign-in&#58; Firebase resolver and PasswordSignInResult.SecondFactorNeeded | done | M2-49.3.1 | implementer |  |
| M2-49.3.3 | Second factor at re-auth and the code screen's view model (wireframe 31) | done | M2-49.3.2, M1-32.1 | implementer |  |
| M2-49.3.4 | Go on with the change of password and the deletion after the code | done | M2-49.3.3 | implementer |  |
| M2-49.4 | TOTP enrol and turn-off view models (wireframes 29 and 30) | done | M2-49.2, M2-49.3, M2-49.4.1, M2-49.4.2 | implementer |  |
| M2-49.4.1 | TOTP enrol view model (wireframes 29 and 30) | done | M2-49.2, M2-49.3 | implementer |  |
| M2-49.4.2 | TOTP turn-off view model (wireframe 29) | done | M2-49.4.1 | implementer |  |
| M2-49.5 | TOTP screens, routes, QR code with ZXing core, strings en and da | done | M2-49.4, M2-49.5.1, M2-49.5.2, M2-49.5.3, M2-49.5.4, M2-49.5.5, M2-49.5.6, M2-49.5.6.1 | implementer |  |
| M2-49.5.1 | QR code&#58; ZXing core dependency, QrMatrix, QrCodeImage | done | M2-49.4 | implementer |  |
| M2-49.5.2 | TOTP enrol&#58; route and screens (wireframes 29 and 30), ScreenCoverage and device test | done | M2-49.5.1 | implementer |  |
| M2-49.5.5 | TOTP enrol&#58; Account entry, navigation route, screenshot goldens | done | M2-49.5.2 | implementer |  |
| M2-49.5.3 | TOTP turn-off and the sign-in-again answer (wireframe 29 hosts) | done | M2-49.5.2, M2-49.5.5 | implementer |  |
| M2-49.5.4 | TOTP code screen (wireframe 31), hosted by sign-in | done | M2-49.5.1 | implementer |  |
| M2-49.5.6 | TOTP code screen&#58; SecondFactorHost and the start's finish of a deletion | done | M2-49.5.4 | implementer |  |
| M2-49.5.6.1 | TOTP code screen&#58; hosts change password and Delete account | done | M2-49.5.6 | implementer |  |
| M2-O4 | Owner try-out of TOTP on a device with the real project, before release | owner to-do | M2-49.5 | owner |  |
| M2-38 | R12 screens vs wireframes for M2 (issue 65 review catalogue) | blocked | M2-29, M2-30.1, M2-30.2, M2-30.3, M2-30.4, M2-31, M2-32, M2-33, M2-34, M2-35, M2-28, M2-49 | process |  |
| M2-39 | R8 milestone quality review for M2 (issue 65 review catalogue) | blocked | M2-03, M2-04, M2-05, M2-06, M2-07, M2-08, M2-09, M2-10, M2-11, M2-12, M2-13, M2-14, M2-15, M2-15.1, M2-15.2, M2-16, M2-17, M2-18, M2-18.1, M2-19, M2-19.1, M2-19.1.1, M2-20, M2-20.1, M2-20.2, M2-20.3, M2-20.4, M2-20.4.1, M2-21, M2-21.1, M2-21.1.1, M2-21.2, M2-22, M2-23, M2-24, M2-25, M2-25.1, M2-25.2, M2-26, M2-27, M2-28, M2-29, M2-30.1, M2-30.2, M2-30.3, M2-30.4, M2-31, M2-32, M2-33, M2-34, M2-35, M2-36, M2-37, M2-38, M2-40, M2-01, M2-02, M2-41, M2-42, M2-43, M2-43.3, M2-43.1, M2-43.4, M2-43.2, M2-44, M2-45, M2-46, M2-47, M2-48, M2-49, M2-50, M2-50.1, M2-50.2, M2-50.3, M2-50.4, M2-51, M2-52, M2-53, M2-54, M2-55, M2-56, M2-57, M2-58, M2-59, M2-60, M2-61, M2-62, M2-63, M2-64, M2-65, M2-66, M2-67, M2-68, M2-69, M2-70, M2-71, M2-72, M2-73, M2-74, M2-75, M2-76, M2-77, M2-78, M2-79, M2-80 | process |  |
| M2-FU | Follow-up burn-down for M2 | blocked | M2-01, M2-10, M2-19, M2-19.1, M2-19.1.1, M2-24, M2-55, M2-56, M2-61, M2-62, M2-64, M2-45, M2-68, M2-75, M2-150, M2-90, M2-81, M2-102, M2-102.1, M2-92, M2-156, M2-156.1, M2-156.1.1, M2-86, M2-96, M2-96.2, M2-02, M2-08, M2-11, M2-32, M2-32.1, M2-32.2, M2-32.3, M2-32.4, M2-32.5, M2-50, M2-50.4, M2-50.2, M2-50.3, M2-50.1, M2-53, M2-57, M2-57.1, M2-48, M2-70, M2-77, M2-77.2, M2-77.3, M2-77.1, M2-79, M2-79.1, M2-79.2, M2-101, M2-182, M2-103, M2-94, M2-94.1, M2-94.2, M2-94.3, M2-94.4, M2-94.5, M2-94.6, M2-95, M2-139, M2-06, M2-07, M2-09, M2-14, M2-65, M2-43, M2-43.3, M2-43.1, M2-43.4, M2-43.5, M2-43.6, M2-43.2, M2-47, M2-290, M2-110, M2-294, M2-294.1, M2-294.2, M2-294.3, M2-294.4, M2-294.5, M2-294.6, M2-294.7, M2-294.8, M2-294.9, M2-294.10, M2-366, M2-287, M2-137, M2-208, M2-369, M2-289, M2-20, M2-20.3, M2-20.1, M2-20.2, M2-20.2.1, M2-20.4, M2-20.4.1, M2-20.4.2, M2-21, M2-21.1, M2-21.1.1, M2-21.2, M2-23, M2-25, M2-25.1, M2-25.2, M2-31, M2-31.1, M2-31.2, M2-31.2.1, M2-31.3, M2-71, M2-252, M2-163, M2-163.1, M2-163.2, M2-163.3, M2-163.4, M2-163.5, M2-163.5.1, M2-93, M2-93.1, M2-113, M2-124, M2-288, M2-138, M2-138.1, M2-13, M2-18, M2-18.1, M2-69, M2-380, M2-291, M2-121, M2-91, M2-342, M2-142, M2-173, M2-173.1, M2-323, M2-194, M2-365, M2-85, M2-346, M2-206, M2-206.1, M2-206.1.1, M2-367, M2-367.1, M2-348, M2-198, M2-198.1, M2-198.2, M2-299, M2-149, M2-149.1, M2-149.2, M2-22, M2-40, M2-35, M2-35.1, M2-35.2, M2-35.3, M2-58, M2-36, M2-117, M2-260, M2-260.3, M2-260.2, M2-260.1, M2-260.1.1, M2-260.1.2, M2-210, M2-210.1, M2-343, M2-183, M2-183.1, M2-193, M2-214, M2-214.1, M2-214.2, M2-225, M2-115, M2-326, M2-106, M2-347, M2-337, M2-147, M2-378, M2-178, M2-108, M2-209, M2-03, M2-04, M2-05, M2-12, M2-15, M2-15.1, M2-15.2, M2-16, M2-17, M2-26, M2-27, M2-28, M2-29, M2-30, M2-30.… | implementer |  |
| M2-O10 | Choose the words when a full phone refuses a change of the household or the rename of the own n… | done | none | owner |  |
| M2-400 | Flaky test&#58; the answer of a confirmed email comes twice after a token refresh (#1883) | done | M2-366 | implementer |  |
| M2-390 | Tooling&#58; every pit part stays well under its 30-minute limit | done | none | implementer |  |
| M2-390.1 | Tooling&#58; the pit parts stay well under 30 minutes again, also with the random-history tests | done | M2-390 | implementer |  |
| M2-390.2 | Tooling&#58; no pit part comes near its 30-minute limit | done | M2-390.1 | implementer |  |
| M2-390.3 | Tooling&#58; a mutant of the slowest classes costs less, so no pit part nears its 30-minute limit | done | M2-390.2 | implementer |  |
| M2-330 | Deleting a shared list needs a connection; a private list can still be deleted offline | done | M2-326, M2-324, M2-270.5 | implementer |  |
| M2-330.1 | The delete of a shared list is not queued when the connection drops as it is sent | done | M2-330 | implementer |  |
| M2-330.1.1 | The home says that a delete of a shared list needed a connection when the list was left while i… | done | M2-330.1 | implementer |  |
| M2-340 | Fetching the lists for an export can be cancelled | done | M2-339 | implementer |  |
| M2-220 | Flaky test&#58; sharing a new list no longer races its own create in the list emulator tests (#1434) | done | none | implementer |  |
| M2-170 | Missing and Have, part 1&#58; wireframes, docs, the filter and its per-list store | done | M2-169 | implementer |  |
| M2-170.1 | Missing and Have, part 2&#58; the two chips on the open list, remembered per list | done | M2-170 | implementer |  |
| M2-200 | Tooling&#58; guards.sh accepts a production .only( call | done | none | implementer |  |
| M2-190 | Fix the cause of the flaky Auth emulator request that ends with 'unexpected end of stream' (#120… | done | M2-139, M2-190.1 | implementer |  |
| M2-190.1 | Tooling&#58; the ui job loads the keep-alive preload into the emulators (#1209) | done | M2-139 | implementer |  |
| M2-160 | A test that the real rememberConfigurationChange is true in a configuration change (#896) | done | none | implementer |  |
| M2-180 | Decide and record the lifetime of the view models (#863, part 1) (docs) | done | none | implementer |  |
| M2-180.1 | The household screen drops its old messages when it is opened again (#863, part 2) | done | M2-157 | implementer |  |
| M2-180.2 | The sign-in forms drop old errors and passwords when they are opened again (#863, part 2) | done | M2-141 | implementer |  |
| M2-180.3 | An export that ends after a sign-out is dropped (#863, part 2) | done | none | implementer |  |
| M2-180.4 | A list dialog or share message ends with its list (#863, part 2) | done | M2-141 | implementer |  |
| M2-180.5 | Nothing left open or typed reaches the next account after a sign-out (#863, part 2) | done | M2-191 | implementer |  |
| M2-180.6 | An answer that comes after Back opens no old dialog and is not lost (#863, part 2) | done | M2-191 | implementer |  |
| M2-180.7 | The start's deletion prompt and its typed password do not outlive a sign-out (#863, part 2) | done | M2-180.5 | implementer |  |
| M2-140 | Goldens for the screens and dialogs that have none (#788, #1195) | done | none | implementer |  |
| M2-100 | Fix the flaky CreateAccountSurvivalTest StaleObjectException in returnThroughRecents (#1052) | done | M2-64 | implementer |  |
| M2-120 | Emulator tests retry a connection that could not be opened, in one shared place (review T-03) | done | none | implementer |  |
| M2-120.1 | Tooling&#58; the ui job reaches the Firebase emulators through adb reverse, if that lowers its failur… | parked | M2-120, M2-120.2, M2-120.3 | implementer |  |
| M2-120.2 | Tooling&#58; the ui job shows the emulator connect retries of every run (review T-03) | done | M2-120 | implementer |  |
| M2-120.3 | Move the five copies of the emulator REST code to the shared helpers (review T-03) | done | M2-120 | implementer |  |
| M2-130 | The empty Lists screen, sign-in and update screens scroll at large text (review U-05) | done | none | implementer |  |
| M2-270 | Plan&#58; reorder the items of a list by hand, "My order" (docs) | done | none | planner |  |
| M2-270.1 | Design&#58; My order on the open list, with the handle, its menu and dragging (docs) | done | M2-270 | planner |  |
| M2-270.2 | Rules&#58; the start of a list's order document, and the list's sort | done | M2-O5 | implementer |  |
| M2-270.2.1 | Rules&#58; moves in a list's order document | done | M2-270.2 | implementer |  |
| M2-270.3 | Rules&#58; the fuzz model knows a list's order, and older write shapes pass on a list in My order | done | M2-270.2.1 | implementer |  |
| M2-270.4 | Domain&#58; places, My order and moves | done | M2-270.1, M2-270.4.1 | implementer |  |
| M2-270.4.1 | Domain&#58; places and the order of My order | done | M2-270.1 | implementer |  |
| M2-270.5 | Data&#58; a list's sort, its order document's parser and unconfirmed adds | done | M2-270.2.1, M2-270.4 | implementer |  |
| M2-270.5.1 | Data&#58; follow a list's order document | done | M2-270.5 | implementer |  |
| M2-270.6 | Data&#58; the write shapes of a list's order | done | M2-270.3 | implementer |  |
| M2-270.6.1 | Data&#58; choose My order or today's order, also offline | done | M2-270.5.1, M2-270.6 | implementer |  |
| M2-270.6.2 | Data&#58; move an item, also offline and on two phones | done | M2-270.6.1 | implementer |  |
| M2-270.7 | Data&#58; a deleted list takes its order along | done | M2-270.5 | implementer |  |
| M2-270.7.1 | Data&#58; the export follows My order | done | M2-270.7 | implementer |  |
| M2-270.8 | UI&#58; choose My order, and the open list shown in it | dropped | none | implementer |  |
| M2-270.8.1 | UI&#58; the open list shown in My order | done | M2-270.6.1, M2-270.7, M2-270.7.1, M3-05.2, M3-24.6 | implementer |  |
| M2-270.8.2 | UI&#58; choose My order or today's order | done | M2-270.8.1 | implementer |  |
| M2-270.8.3 | UI&#58; the Sort order title stays one word, its goldens and the approved marks | done | M2-270.8.2 | implementer |  |
| M2-270.9 | UI&#58; move an item without dragging, the view model side | done | M2-270.6.2, M2-270.8.2 | implementer |  |
| M2-270.9.1 | UI&#58; the handle with its menu to move an item without dragging | done | M2-270.9 | implementer |  |
| M2-270.9.1.1 | UI&#58; screenshot tests and goldens of the handle and its menu | done | M2-270.9.1 | implementer |  |
| M2-270.9.2 | UI&#58; the moves as TalkBack and switch actions, and the new number is said | done | M2-270.9.1 | implementer |  |
| M2-270.10 | UI&#58; drag an item by its handle, the view model side | done | M2-270.9.2 | implementer |  |
| M2-270.10.1 | UI&#58; drag an item by its handle, on the screen | done | M2-270.10 | implementer |  |
| M2-270.10.1.1 | UI&#58; fixes of dragging a row | done | M2-270.10.1 | implementer |  |
| M2-270.10.1.2 | UI&#58; screenshots of dragging a row | done | M2-270.10.1.1 | implementer |  |
| M2-270.10.2 | UI&#58; the list scrolls near an edge while a row is dragged | done | M2-270.10.1.1 | implementer |  |
| M2-300 | Tooling&#58; a golden renamed out of the screenshots folder needs the golden-update label (#899) | done | none | implementer |  |
| M2-310 | Process&#58; the orchestrator asks the owner about a merge only after a refusal, or for one that stay… | done | none | implementer | [#1614](https://github.com/bondo/tally/issues/1614) |
| M2-310.1 | Process&#58; CLAUDE.md states the merge rule, so the auto-mode check can read it (docs) | done | M2-310 | implementer | [#1720](https://github.com/bondo/tally/issues/1720) |
| M2-310.2 | Process&#58; CLAUDE.md says plainly who writes which merge record (docs) | done | M2-310.1 | implementer | [#1850](https://github.com/bondo/tally/issues/1850) |
| M2-360 | Flaky ListWaitReportTest (#1651)&#58; a timed-out end of a flow test says what was stuck | done | none | implementer | [#1665](https://github.com/bondo/tally/issues/1665) |
| M2-360.1 | Fix the cause of the flaky ListWaitReportTest timeout (#1651) from the stuck report | done | M2-360 | implementer |  |
| M2-360.2 | Find why Firestore's connect goes unanswered after a network change (#1651) | done | M2-360.1 | implementer |  |
| M2-360.3 | &#58;processdeath's network cut can leave a later connect on that emulator unanswered (#1651) | done | M2-360.2 | implementer |  |
| M2-370 | The Lists screen names three removed items of a list and counts the rest (#1494) | done | M2-266 | implementer |  |
| M2-410 | Tooling&#58; at least 10 hours between uploads to Play | done | M2-208 | implementer |  |
| M2-O11 | Approve the sketch of the waiting icon and the place of the Offline bar (wireframes 115 to 127) | done | M2-412 | owner |  |
| M2-411 | The bar that says changes wait counts the oldest unsent change, not a run of quick ones | done | M2-35.1 | implementer |  |
| M2-391 | Tests&#58; the data emulator tests retire their Firestore sessions at tear-down | done | none | implementer |  |
| M2-381 | When a connect hangs, sign-out stays on Account for about a minute&#58; find out whether the app can… | done | none | implementer |  |
| M2-381.1 | Account says that signing out is still going on, when it takes long | done | M2-381, M2-O7 | implementer |  |
| M2-381.2 | A new Account made while a sign-out still runs offers Sign out, and a tap asks about unsent chan… | done | M2-381.1 | implementer |  |
| M2-381.2.1 | Decide what the start shows while a sign-out still runs (SignOut.running) | done | M2-381.2 | implementer |  |
| M2-321 | Undo waits while a refused change is being checked | done | M3-04.2 | implementer |  |
| M2-321.1 | Undo waits while a refused tick or edit is held behind its item's refused add | done | M2-321 | implementer |  |
| M2-321.1.1 | An Undo that waits takes back a change made just before the tap | done | M2-321.1 | implementer |  |
| M2-341 | The CSV export has a row for a list without items | done | none | implementer |  |
| M2-361 | Numbers in names sort as numbers&#58; Bind 2 before Bind 10 | done | M2-326 | implementer |  |
| M2-311 | Fix the flaky JourneyTest wait for the invite button from the next failure's create log (#1453) | parked | M2-228 | implementer |  |
| M2-371 | A refused delete of a whole list is checked again when the connection drops during its check | done | M2-322, M2-324 | implementer |  |
| M2-301 | Tooling&#58; the Claude Docs connector stays switched off under its new name | done | M2-287 | implementer |  |
| M2-251 | Flaky test&#58; the app journey tests wait for a new list to reach the server before sharing it (#143… | done | none | implementer |  |
| M2-281 | release-smoke says why the app process is gone (#1481) | done | none | implementer |  |
| M2-281.1 | release_launch.py says which app a "not responding" dialog names, with the log's ANR lines (#148… | done | none | implementer |  |
| M2-281.2 | Fix the cause of the flaky release-smoke launch check from its report (#1481) | parked | M2-281 | implementer |  |
| M2-221 | M2-FU batch&#58; the crash-report switch stores its choice off the main thread (#867) | done | none | implementer |  |
| M2-211 | Tooling&#58; guards.sh lets a check setting move from ci.yml to ci-slow.yml unchanged | done | none | implementer |  |
| M2-201 | The Recents picture never holds the two-step setup's QR code and key (#1312) | done | none | implementer |  |
| M2-141 | Typed text survives process death on the sign-in, reset, your-name and rename screens (#866) | done | none | implementer |  |
| M2-161 | End the Opus check of the Sonnet review trial (OPUS_CHECK = False, ORCHESTRATION 7.2.4 End) | done | none | implementer |  |
| M2-181 | Account screen follows wireframe 18&#58; icons, chevrons, grouping, version line (#785) | done | none | implementer |  |
| M2-181.1 | Account's Household row (wireframe 18, #785) | done | M2-181 | implementer |  |
| M2-151 | CI follow-ups&#58; benchmark compile on app changes (#762), submit-gradle and the kotlin-dsl plugin… | done | none | implementer |  |
| M2-131 | The join screen follows wireframes 16 and 17 and says bliv medlem in Danish (review U-07, #78… | done | none | implementer |  |
| M2-131.1 | The invite web page says bliv medlem in Danish, not deltage (site/) | done | none | implementer |  |
| M2-131.2 | The Danish export text says ting, and a test holds the decided Danish words (U-07) | done | M2-131 | implementer |  |
| M2-111 | Fix the flaky ExportListsTest add-item timeout (#1196) | done | none | implementer |  |
| M2-171 | Tooling&#58; the guard no longer takes a Kotlin error argument in app code for a check setting (#1310) | done | none | implementer |  |
| M2-191 | One state holder finishes an account deletion, on Account and at the start of the app (review C-09) | done | none | implementer |  |
| M2-401 | Bug #1879&#58; the handle colour test of MoveRowsTest fails when it is run alone | done | M2-270.9.2 | implementer |  |
| M2-402 | Flaky test&#58; the helper that lists the screen's labels does not throw while there is no current pa… | done | none | implementer |  |
| M2-392 | Tests&#58; the compat-1 run of the rules tests stays well under its time limit | done | none | implementer |  |
| M2-372 | Data&#58; a change of an item is not handed to Firestore when the phone has too little space left, so… | done | M2-128.4.2.2.1, M2-379 | implementer |  |
| M2-372.2 | Data&#58; a new list, a rename and a list's delete on a full phone leave Tally open too | done | M2-372 | implementer |  |
| M2-372.1 | Data&#58; pin, archive, order and sharing on a full phone leave Tally open too | done | M2-372, M2-375 | implementer |  |
| M2-372.1.1 | The name saved at the name step on a full phone leaves Tally open and says why (en, da) | ready | M2-372.1 | implementer |  |
| M2-372.1.2 | Data&#58; an invite, its revoke, a removal, a transfer and a household's delete on a full phone leave … | done | M2-372.1, M2-O10 | implementer |  |
| M2-372.1.2.1 | Data&#58; making, joining or leaving a household and the rename of the own name on a full phone lea… | done | M2-372.1.2 | implementer |  |
| M2-372.1.2.1.1 | Data&#58; opening an invite link on a full phone leaves Tally open | ready | M2-372.1.2.1 | implementer |  |
| M2-372.3 | Data&#58; opening or leaving a list on a full phone leaves Tally open | done | M2-372 | implementer |  |
| M2-372.3.1 | Data&#58; coming back to Tally on a full phone leaves it open | ready | M2-372.3 | implementer |  |
| M2-372.4 | Data&#58; deleting an account, or a list's delete that goes on, on a full phone leaves Tally open | done | M2-372.2 | implementer |  |
| M2-302 | A failed processdeath launch names what was in front (#1567) | done | none | implementer |  |
| M2-302.1 | Fix the cause of the flaky processdeath launch from the next failure's message (#1567) | done | M2-302 | implementer |  |
| M2-302.1.1 | The app aborts in ART while it loads a class of the gRPC connection after a restart (class_linker.… | ready | none | implementer |  |
| M2-292 | Tooling&#58; the wake digest knows the last review round of every open PR | done | none | implementer |  |
| M2-242 | Flaky ui crash in the sign-out cleanup&#58; find the cause; the flow harness joins the test's applicat… | done | none | implementer |  |
| M2-242.1 | Tooling&#58; the ui job uploads the per-test logcat of a failed run (#1466) | done | M2-260 | implementer |  |
| M2-222 | M2-FU batch&#58; the lowered-threshold check compares every number of a line, not the first one onl… | done | none | implementer |  |
| M2-192 | A give-back sends nothing to a list that became read-only (#1326, #1327) | done | M2-177 | implementer |  |
| M2-202 | CI&#58; CodeQL runs on a PR only when it changes a script, web or workflow file | done | none | implementer |  |
| M2-172 | Screenshot goldens for check your email, reset password, the sign-out question and the sign-in m… | done | none | implementer |  |
| M2-162 | Delete account dialogs&#58; no unseen cut-off text at 200 % font in Danish (#787) | done | none | implementer |  |
| M2-112 | Fix main&#58; make the three no-op callback defaults from #1189 required (#1202) | done | none | implementer |  |
| M2-82 | Tooling&#58; scripts/session_sweep.py formats the session-sweep lines from saved list_sessions and … | done | none | implementer |  |
| M2-122 | Privacy text matches what crash reporting sends, and email requests are answered through the ac… | done | none | implementer |  |
| M2-152 | A refused lists read says so with a retry, not "no lists yet" (#862) | done | none | implementer |  |
| M2-132 | The crash-report choice ends at sign-out and account deletion (review P-02) | done | none | implementer |  |
| M2-132.1 | Privacy text says the crash-report choice ends when you are signed out (docs) | done | M2-132 | implementer |  |
| M2-312 | Household&#58; errors in sight, full dialogs at 200 % text, and invites that can be told apart | done | none | implementer |  |
| M2-322 | A refused change is checked again when the connection drops during its check, and told of when it… | done | M2-213 | implementer |  |
| M2-382 | CI warnings&#58; triage them all, and fix the Java and emulator-cache warnings of the Firebase emu… | done | none | implementer |  |
| M2-382.1 | CI&#58; answer the Android emulator's metrics question before it becomes a blocking prompt | done | M2-382 | implementer |  |
| M2-382.2 | Build&#58; clear the Gradle deprecations that Gradle 10 will reject | done | none | implementer |  |
| M2-382.3 | Lint also analyzes &#58;core&#58;domain | done | none | implementer |  |
| M2-382.4 | Rules tests&#58; the log no longer prints every denial that a deny test expects | done | none | implementer |  |
| M2-382.5 | Tooling&#58; test_session_sweep_script.py removes its temporary directories | done | none | implementer |  |
| M2-382.6 | Rules tests&#58; emulator-keepalive.test.ts passes when npm test runs in a terminal | done | none | implementer |  |
| M2-382.7 | Build&#58; rename org.gradle.unsafe.isolated-projects to org.gradle.isolated-projects | done | M2-382.2 | implementer |  |
| M2-382.8 | Build&#58; the Gradle 10 deprecation that Kover still raises | ready | M2-382.2 | implementer |  |
| M2-382.8.1 | Lint&#58; remove the unused imports and braces that newer detekt reports | done | M2-382.2 | implementer |  |
| M2-382.8.2 | Lint&#58; convert the strings that StringShouldBeRawString reports | ready | M2-382.8.1 | implementer |  |
| M2-382.8.3 | Build&#58; detekt alpha.7, which ends its Gradle 10 deprecation | blocked | M2-382.8.2 | implementer |  |
| M2-382.9 | Build&#58; Kover's Configuration.setVisible deprecation (Gradle 11) | blocked | M2-382.8 | implementer |  |
| M2-412 | Design&#58; a small sign that changes wait to be sent, and an Offline bar that does not move the ro… | done | none | implementer | [#1943](https://github.com/bondo/tally/issues/1943) |
| M2-412.1 | UI&#58; the Offline bar lies over the bottom of the open list, and no row moves | done | M2-412, M2-O11 | implementer |  |
| M2-412.2 | UI&#58; the Offline bar lies over the bottom of the log of changes | done | M2-412.1, M2-412.5 | implementer |  |
| M2-412.2.1 | UI&#58; the Offline bar lies over the bottom of Lists and Archived lists | done | M2-412.2 | implementer |  |
| M2-412.3 | UI&#58; the waiting icon in the top bar, in place of the bar while online | done | M2-412.2, M2-412.2.1, M2-411 | implementer |  |
| M2-412.3.1 | UI&#58; TalkBack says the waiting icon once per wait | done | M2-412.3 | implementer |  |
| M2-412.4 | The waiting icon and the Offline bar are approved and built&#58; their proposed marks go (docs) | in progress | M2-412.3, M2-412.3.1, M2-412.5 | implementer | [#1976](https://github.com/bondo/tally/issues/1976) |
| M2-412.5 | UI&#58; on the open list, a row that is focused or dragged is not left under the Offline bar | done | M2-412.1 | implementer |  |
| M2-403 | UI&#58; a tap anywhere at the end of a row opens the menu of the move handle | done | M2-270.9.2 | implementer |  |
| M2-383 | The keyboard's Done key on New list closes the keyboard and makes no list | done | none | implementer |  |
| M2-333 | Sharing and Stop sharing are not queued when the connection drops | done | M2-330.1 | implementer |  |
| M2-363 | An Undo of a refused removal brings the item back though someone else removed it too | done | M2-213.4, M2-321, M2-128.4.2.2.1 | implementer |  |
| M2-373 | Signing in says so (en, da) | done | M2-O6, M2-367, M2-368 | implementer |  |
| M2-373.1 | Check your email says when the email could not be sent (en, da) | done | M2-O6, M2-367, M2-368, M2-373 | implementer |  |
| M2-303 | docs/tasks.toml back under the 1 MB guard&#58; long notes of done rows become one line (docs) | done | none | implementer | [#1576](https://github.com/bondo/tally/issues/1576) |
| M2-303.1 | Tooling&#58; docs/tasks.toml stops growing towards the 1 MB guard (finished rows move out, or an … | done | M2-303 | implementer | [#1592](https://github.com/bondo/tally/issues/1592) |
| M2-303.1.1 | Tooling&#58; tasks.py reads finished rows from docs/tasks-done/ too (moves nothing) | done | M2-303.1 | implementer |  |
| M2-303.1.1.1 | Tooling&#58; &#96;tasks.py archive&#96; moves finished rows to docs/tasks-done/ (moves nothing yet) | done | M2-303.1.1 | implementer |  |
| M2-303.1.2 | Tooling&#58; every other reader of the task file sees the moved rows | done | M2-303.1.1 | implementer |  |
| M2-303.1.3 | docs/tasks.toml&#58; the first finished rows move to docs/tasks-done/ (data only) | done | M2-303.1.2, M2-303.1.1.1 | implementer |  |
| M2-303.1.3.1 | docs/tasks.toml&#58; the rest of the finished rows move to docs/tasks-done/ (data only) | ready | M2-303.1.3 | implementer |  |
| M2-293 | Tooling&#58; one command shows which ready PRs share files with main and with each other | done | none | implementer |  |
| M2-293.2 | Tooling&#58; pr_overlap.py prints the merge order with the fewest updates, and the orchestrator card… | done | M2-293 | implementer |  |
| M2-233 | The lists show without a tap after a new email account is verified | done | none | implementer |  |
| M2-213 | One general message at the next start when changes were refused after a restart (review D-03) | done | M2-128, M2-213.1, M2-213.2, M2-213.3, MO-O25 | implementer |  |
| M2-213.1 | Domain half of M2-213&#58; keep what the server has not answered, and tell at the next start what … | done | M2-128 | implementer |  |
| M2-213.2 | Data layer of M2-213&#58; note each queued write on the record, and read back what landed | done | M2-213.1 | implementer |  |
| M2-213.3 | Stories line SYNC-02.7 and the privacy text for the record of unsettled changes, part of M2-213 (d… | done | M2-213.2 | implementer |  |
| M2-213.4 | A refused change stays on the record until its message was shown, so one never shown is told at… | done | M2-213, M2-128.4.2, M2-213.4.1, M2-213.4.2, MO-O36 | implementer |  |
| M2-213.4.1 | Domain and app half of M2-213.4&#58; a denial carries what forgets it, run once its message was sh… | done | M2-213, M2-128.4.2 | implementer |  |
| M2-213.4.2 | Privacy text&#58; the record also keeps a refused change until its message was shown (docs) | done | M2-213.4.1 | implementer |  |
| M2-203 | CI&#58; the Gradle dependency list is submitted on main only, when build files change | done | none | implementer |  |
| M2-153 | Inject the startup trace sections' tracer and test each section (#759, follow-up of M2-41) | done | M2-41 | implementer |  |
| M2-123 | Dependency updates&#58; npm tar and org.jsoup&#58;jsoup to patched versions, by the policy in docs/SECURIT… | done | none | implementer |  |
| M2-83 | Process&#58; orchestrator handover at 400k tokens or 80% of the window, whichever first, or the hook… | done | none | implementer |  |
| M2-143 | The /orchestrator skill finds the state issue by its label (review C-04, before M2-138) | done | none | implementer |  |
| M2-133 | Sign-out says so when an account deletion is unfinished, and offers to finish it (review P-03) | done | none | implementer |  |
| M2-223 | Tooling&#58; the hook tests get one combined isolation run instead of two (CI speed review, proposal… | done | none | implementer |  |
| M2-243 | Tests&#58; the parts of the record of queued writes that nothing fails without (follow-up #1432) | done | M2-213.2 | implementer |  |
| M2-313 | Item sheets&#58; focus after an add and a rotation, and the added item read out | done | none | implementer |  |
| M2-313.1 | Open list&#58; the filtered-empty message is read out, and a read-only list gives its items room | done | M2-313 | implementer |  |
| M2-393 | Tooling&#58; the emulator tests of the ui job take less time (CI speed) | done | M2-260 | implementer |  |
| M2-393.1 | Tooling&#58; the startup measurement does not depend on the phone emulator's Wi-Fi | done | M2-393 | implementer |  |
| M2-393.2 | Tooling&#58; an emulator phone without a route to the host gets one again, instead of a red ui-part | done | M2-393.1 | implementer |  |
| M2-393.3 | Tooling&#58; a phone emulator that has no network after its Wi-Fi went off gets one again, or the j… | done | M2-393.2 | implementer |  |
| M2-413 | Flaky test&#58; a startup job (MG8)&#58; the email field holds only a part of the typed text | done | none | implementer |  |
| M2-414 | The waiting bar also counts a pin or an archive that is not sent | ready | M2-411 | implementer |  |
| M2-394 | UI&#58; the Archived row and screen follow the type filter | done | M2-199.3.3.1 | implementer |  |
| M2-384 | An open list shows its name at once, also while its items are on their way | done | M3-05.2 | implementer |  |
| M2-384.1 | A long list on its way says that its items are being fetched (en, da) | done | M2-384, M2-O8 | implementer |  |
| M2-364 | A removal taken back with Undo while it is checked is not told of at the next start | done | M2-213.4, M2-363 | implementer |  |
| M2-374 | The sign-in screen says that the session ended, and that unsent changes are lost (en, da) | done | M2-O6, M2-374.1, MO-O37 | implementer |  |
| M2-374.1 | Domain half of M2-374&#58; the signed-out cleanup notes a session that nobody ended on this phone | done | M2-O6 | implementer |  |
| M2-374.2 | Privacy text&#58; the phone notes that a session ended by itself, and whether unsent changes were los… | done | M2-374.1 | implementer |  |
| M2-374.3 | SignedOutCleanup requires its SessionEnds | done | M2-374 | implementer |  |
| M2-344 | A tick reads, sorts and redraws an open list less often | done | M3-05.2, M2-361 | implementer |  |
| M2-324 | A refused delete of a whole list is sent once more, and told of when it is not saved | done | M2-128.2 | implementer |  |
| M2-314 | Sign-in says why the code step ended after a restart, and forms read out their real error | done | none | implementer |  |
| M2-244 | M2-FU&#58; a merge conflict on a pin line no longer locks the session that merges (#1343) | done | none | implementer |  |
| M2-164 | Tooling&#58; write into the process docs that ordinary full review rounds stay on Sonnet (the trial h… | done | none | implementer |  |
| M2-164.1 | Tooling&#58; remove the unused Sonnet review trial code and lines | done | M2-161, M2-164 | implementer |  |
| M2-174 | Tooling&#58; approve_facts.py accepts a compile stub and a test-only dependency in the failing-test co… | done | none | implementer |  |
| M2-154 | Tooling&#58; approve_facts.py reads only a real golden note (#983) and more veto forms (#888); #1021 | done | none | implementer |  |
| M2-154.1 | Tooling&#58; pr_next.py and ORCHESTRATION 1.1 give the golden note form approve_facts.py reads | done | M2-154 | implementer |  |
| M2-144 | Tooling&#58; the size count and the removed-check-setting guard leave out the whole-file deletion of … | done | none | implementer |  |
| M2-144.1 | Tooling&#58; scripts/pr_size.py is a protected process file | done | M2-144 | implementer |  |
| M2-144.1.1 | firebase/ dev dependencies&#58; bump minimatch to 11.0.10 and glob 13 to 14.0.6 (alerts #54 and #25) | done | none | implementer |  |
| M2-104 | Fix main ui&#58; HouseholdManagementTest, a removed member stays in members (#1077) | done | M2-101 | implementer |  |
| M2-134 | Continue with Google asks for the code when two-step verification is on (review P-04) | done | M2-49.5 | implementer |  |
| M2-224 | Tooling&#58; the &#96;tasks&#96; CI job runs its script tests four at a time (CI speed review, proposal 6) | done | M2-224.1, M2-224.2 | implementer |  |
| M2-224.1 | Tooling&#58; scripts/hooks/run_parallel.py runs a list of commands side by side and fails when one d… | done | none | implementer |  |
| M2-224.2 | Tooling&#58; the CI checks read the parallel runner's command list as one step per command | done | M2-224.1 | implementer |  |
| M2-224.3 | Tooling&#58; a test of scripts/test_merge_ready.py runs a real &#96;git fetch&#96; in the checkout | done | M2-224 | implementer |  |
| M2-224.4 | Tooling&#58; run_parallel.py acts on a cancel at once, also when the signal lands just before it start… | done | M2-224.1 | implementer |  |
| M2-304 | Lists rows&#58; no dot left at the end of a wrapped line at 200 % font (#769) | done | none | implementer | [#1598](https://github.com/bondo/tally/issues/1598) |
| M2-404 | Flaky test&#58; a time that is not the request time is never the request time (rules tests) | done | none | implementer |  |
| M2-415 | Tooling&#58; the spawn messages and the next-step line name the right finished task and approver | done | none | implementer |  |
| M2-405 | Flaky test&#58; a share stalled at its transaction's read ends once the phone is connected again | done | M2-335 | implementer |  |
| M2-405.1 | Data&#58; an instance ended while a transaction reads keeps one of the library's five transaction thre… | ready | M2-405 | implementer |  |
| M2-385 | Data&#58; a former member's account id keeps being taken off the items after the list is left | done | none | implementer |  |
| M2-335 | Data&#58; sharing on a slow connection&#58; a second try that finds it done is no failure | done | M2-333 | implementer |  |
| M2-335.1 | Sharing on a slow connection&#58; the menu shows that it runs, and a failure outlives the list's scr… | done | M2-335, M2-330.1.1, M3-05.2 | implementer |  |
| M2-335.1.1 | The home says that Share or Stop sharing failed when the list was left while it was sent | ready | M2-335.1 | implementer |  |
| M2-345 | The read estimate counts a list I made and share twice | done | M2-324, M2-270.5 | implementer |  |
| M2-375 | A change that a full phone could not keep says why (en, da) | done | M2-O6, M2-372, M2-372.2 | implementer |  |
| M2-325 | Rules&#58; the owner's transfer and soft delete keep the household's invite count a whole number | done | M2-15 | implementer |  |
| M2-315 | A join or create whose answer was lost says that it worked | done | none | implementer |  |
| M2-315.1 | A second phone cannot bring a deleted account back | done | M2-315 | implementer |  |
| M2-305 | Tooling&#58; startup_measure.py taps Sign in only when the button has stopped moving | done | none | implementer |  |
| M2-285 | Tooling review 1&#58; fewer tokens, more reliability (docs) | done | none | process |  |
| M2-295 | Tooling&#58; spawn_msg.py prints the three messages the orchestrator still writes by hand | done | none | implementer |  |
| M2-295.1 | Tooling&#58; pr_next.py names the recheck for a head that only took main | done | M2-295 | implementer |  |
| M2-295.2 | Tooling&#58; pr_next.py keeps a batch approval that stands after update-branch merges | done | M2-295.1 | implementer |  |
| M2-215 | Rules tests&#58; the three states the app can leave a list or an item in that no compatibility row s… | done | M2-182 | implementer |  |
| M2-195 | Tooling&#58; the startup measurement and orch_wake tests stop waiting and starting Python | done | none | implementer |  |
| M2-165 | CI&#58; the slow jobs run once a PR is ready; a label change re-runs only guards | done | none | implementer |  |
| M2-155 | Tests&#58; the Undo-after-delete resend race (#1237); the no-members-read branch is covered (#849) | done | none | implementer |  |
| M2-145 | Fix the flaky ListResumeEmulatorTest add on another phone after the delete flag (#1258) | done | none | implementer |  |
| M2-125 | Fix the flaky ListScreensTest list-id wait (#1228) | done | none | implementer |  |
| M2-135 | Delete the prompt-wording checker (review C-01) | done | none | implementer |  |
| M2-135.1 | Cut agents/prompts/orchestrator.md to what the card and ORCHESTRATION do not say (review C-01, … | done | M2-135 | implementer |  |
| M2-135.2 | Delete the shard runner that only the prompt rule tests used | done | M2-135 | implementer |  |
| M2-135.3 | Tooling&#58; remove the deletion exemption for the two prompt-wording checker files | done | M2-135, M2-135.4 | implementer |  |
| M2-135.4 | Tooling&#58; guards.sh accepts the removal of the three test lines of the removed deletion exemption | done | M2-135 | implementer |  |
| M2-135.5 | Tooling&#58; take the exemption for the three removed test lines out of guards.sh | done | M2-135.3 | implementer |  |
| M2-105 | Fix the flaky CreateListSurvivalTest.theNameAndTypeSurviveRotation (#1101) | done | none | implementer |  |
| M2-175 | Things nothing uses&#58; last-opened times of lists you cannot see are dropped (review C-10, app part) | done | none | implementer |  |
| M2-175.1 | Test-only code leaves the shipped modules and two dead functions go (review C-10, app part) | done | M2-175 | implementer |  |
| M2-175.2 | Tooling&#58; the SessionEnd metrics hook and its test go (review C-10, dead tooling) | done | none | implementer |  |
| M2-175.3 | The handoff files of branches that no longer exist go (review C-10) (docs) | done | none | implementer |  |
| M2-205 | Tooling&#58; merge_ready.py merges without an update when only documents overlap with newer main | done | none | implementer |  |
| M2-395 | Turning on two-step verification never ends the app | done | M2-49.5 | implementer |  |
| M2-406 | Flaky test&#58; the app survived am kill in the process-death tests | done | none | implementer |  |
| M2-396 | Data&#58; the clean-up of former members looks at the free space before each page | done | M2-372 | implementer |  |
| M2-386 | A list that filled up while I was offline says how many of my items were not added (en, da) | done | M2-O8, M3-05.2 | implementer |  |
| M2-336 | A phone that has not read any lists yet does not say that there are none | done | M2-326, M2-312, M2-324, M2-270.5 | implementer |  |
| M2-376 | A refused invite points to the date and time of the phone (en, da) | done | M2-O6, M2-378 | implementer |  |
| M2-296 | Tooling&#58; session_sweep.py plan accepts an approver of several PRs | done | none | implementer |  |
| M2-266 | The messages on the Lists screen name the item and the list (#1341) | done | M2-128.1 | implementer |  |
| M2-216 | Tooling&#58; a class A row whose code is in app/ can have an integration-level test (#1367) | done | M2-180.4 | implementer |  |
| M2-196 | PLAN records the accepted shared-quota risk and the last counted invite code (#204, #706) (docs) | done | none | implementer |  |
| M2-176 | A list opened right after it is created no longer stays empty (#1264, #790) | done | none | implementer |  |
| M2-176.1 | A list closed or refused before the server answered both its listeners opens the next time (from… | done | M2-176 | implementer |  |
| M2-136 | A closed owner to-do no longer turns every PR red (review C-02) | done | none | implementer |  |
| M2-136.1 | Tooling&#58; remove tasks.py drift --check, which lost its only caller with the owner drift gate | done | M2-136 | implementer |  |
| M2-116 | Open list&#58; keeps its place after the background, and says why it is empty offline (review U-01, … | done | none | implementer |  |
| M2-146 | Rules follow-ups&#58; Create item takes only an auto-id (#996); the fuzz of the Undo adders and the a… | done | M2-17 | implementer |  |
| M2-126 | The startup job prints its figures table in the job log | done | none | implementer |  |
| M2-166 | Fix the cause of the flaky ReregisteredUntilFirstTest (#1293) | done | none | implementer |  |
| M2-306 | Flaky AddItemSheetKeyboardTest warm-up (#1587)&#58; report the keyboard state at the next failure | done | none | implementer |  |
| M2-306.1 | Fix the cause of the flaky AddItemSheetKeyboardTest warm-up (#1587) from its report | done | M2-306 | implementer |  |
| M2-316 | The link of my own household, invites after a new owner, and a running account deletion say wh… | done | none | implementer |  |
| M2-407 | Data&#58; the Undo of a removal is not lost when its check answers just before the Undo is noted | done | none | implementer |  |
| M2-397 | Sign-in with a two-step code, a wrong code and turning two-step off are tested over the real SDK | done | M2-395 | implementer |  |
| M2-387 | Privacy text&#58; when an account id goes, who can read an invite, and what the phone and a deleted … | done | M2-O8, M2-385 | implementer |  |
| M2-O7 | Approve the text that says signing out is still going on (M2-381.1) | done | M2-381 | owner |  |
| M2-377 | Opening a list that is read-only for this version writes nothing to it | done | none | implementer |  |
| M2-327 | A list that is at its top stays there when its first row changes (Lists screen and open list) | done | M3-05.2, M2-313.1 | implementer |  |
| M2-327.1 | The Archived lists screen at its top stays there when its first row changes | done | M2-327 | implementer |  |
| M2-297 | M2-FU batch&#58; merge_ready.py re-checks the task-row, round and golden-note facts of a low-risk r… | done | none | implementer |  |
| M2-237 | Tooling&#58; the orchestrator's context fills more slowly | done | M2-237.1, M2-237.2 | implementer |  |
| M2-237.1 | Tooling&#58; worker spawn prompts of a few lines | done | none | implementer |  |
| M2-237.2 | Tooling&#58; a one-page start-up summary for a new orchestrator | done | M2-237.1 | implementer |  |
| M2-207 | Tooling&#58; the checks that read tasks.toml, PLAN and ORCHESTRATION move out of the hook suite (CI s… | done | M2-193 | implementer |  |
| M2-207.1 | Tooling&#58; a PR skips &#96;pit&#96; and the hook tests when it changes nothing they read (CI speed review, … | done | M2-207 | implementer |  |
| M2-207.2 | Tooling&#58; spawn_msg.py picks the tooling environment for every PROTECTED path | done | M2-207 | implementer |  |
| M2-207.3 | Tooling&#58; a PR that changes only mypy.ini or ruff.toml besides the safe places skips the emulator… | done | M2-207.1 | implementer |  |
| M2-207.4 | Tooling&#58; a PR that changes only mypy.ini or ruff.toml besides the safe places skips the Gradle ga… | done | M2-207.3 | implementer |  |
| M2-197 | Rules&#58; my pinned lists, as list ids in my own users doc | done | M2-197.2 | implementer |  |
| M2-197.1 | Data&#58; pin and unpin a list; pinned lists come first in both orders | done | M2-197, M2-197.1.1, M2-197.1.2, M2-197.1.3 | implementer |  |
| M2-197.1.1 | Domain&#58; pinned lists come first in both orders | done | M2-197 | implementer |  |
| M2-197.1.2 | Data&#58; the pins in my users doc, read and written | done | M2-197.1.1 | implementer |  |
| M2-197.1.3 | Data&#58; the Lists screen's order from my pins, and a pin does not reload the lists | done | M2-197.1.2 | implementer |  |
| M2-197.2 | Stories, flow, wireframes and privacy text for pinned lists (docs) | done | none | implementer |  |
| M2-197.3 | UI&#58; the open list's view model pins and unpins, with the messages | done | M2-197.1, M2-197.2, MO-O24 | implementer |  |
| M2-197.4 | UI&#58; the pin on a pinned list's row | done | M2-197.1, M2-197.2, MO-O24 | implementer |  |
| M2-197.5 | UI&#58; Pin and Unpin in the open list's menu, with PinListTest | done | M2-197.3, M2-197.4, MO-O24 | implementer |  |
| M2-167 | An app test leaves a real Firestore open, whose failure hits a random later test (#1295) | done | none | implementer |  |
| M2-177 | A resent or given-back item write respects a list that is read-only for this app version (#1137) | done | M2-80 | implementer |  |
| M2-127 | Weekly grouped dependency bumps (Dependabot #1229 to #1236) | done | none | implementer |  |
| M2-127.1 | Dependency bump left out of M2-127&#58; Kotlin 2.5.0 | in progress | none | implementer | [#1381](https://github.com/bondo/tally/issues/1381) |
| M2-127.2 | Dependency bump left out of M2-127&#58; Compose BOM 2026.12.00 | done | M2-127.2.1 | implementer |  |
| M2-127.2.1 | Password fields move to OutlinedSecureTextField before the Compose 1.13 bump | done | none | implementer |  |
| M2-127.3 | Dependency bump left out of M2-127&#58; Firebase BoM 35.3.0 | done | none | implementer |  |
| M2-127.4 | Dependency bump left out of M2-127&#58; compose-rules detekt 0.7.0 with a matching detekt | blocked | M2-127.1, M2-382.8.3 | implementer |  |
| M2-127.5 | Dependency bump left out of M2-127&#58; Hilt 2.61 | done | none | implementer |  |
| M2-127.6 | Weekly grouped dependency bumps (Dependabot #1869 to #1877) | done | none | implementer |  |
| M2-127.7 | Dependency bump left out of M2-127.6&#58; fast-check 5.0.1 | done | none | implementer |  |
| M2-127.8 | Dependency bump left out of M2-127.6&#58; mypy 2.5.0 | done | none | implementer |  |
| M2-127.9 | Dependency bump left out of M2-127.6&#58; firebase-tools 16.0.1 | blocked | M2-O9 | implementer |  |
| M2-107 | Diagnostics&#58; a timed-out step wait names the wait and the screen it saw (#1141) | done | none | implementer |  |
| M2-107.1 | Fix the cause of the flaky StopSharingTest sign-in timeout (#1141) from the next occurrence's scr… | done | M2-107 | implementer |  |
| M2-97 | Accessibility-check failures in the ui job show the failing node and bounds first, and the connect… | done | none | implementer |  |
| M2-87 | Fix&#58; ItemFields.kt year-field width uses the Spacing token, not a raw .dp (bug #932) | done | none | implementer |  |
| M2-157 | The name typed on the create-household form survives process death (#1266) | done | none | implementer |  |
| M2-217 | Tooling&#58; CI runs the release-gate self-test on a PR that changes the Hilt graph (#1004) | done | none | implementer |  |
| M2-217.1 | Tooling&#58; CI runs the release-gate self-test on a change of a manifest that release or benchmark … | done | M2-217 | implementer |  |
| M2-307 | Tooling&#58; a hand-started workflow that repeats a pair of emulator tests | done | M2-302 | implementer |  |
| M2-408 | Tooling&#58; a Startup measurement whose app is gone prints why the process ended | done | none | implementer |  |
| M2-408.1 | Tooling&#58; a Startup measurement is not ended by the uninstall before it | done | M2-408 | implementer |  |
| M2-398 | Every call to an outside library succeeds once in a test with the real library&#58; the rule, and a li… | done | none | implementer |  |
| M2-398.1 | Google sign-in&#58; creating the Credential Manager and clearing the credential state succeed with th… | done | M2-398 | implementer |  |
| M2-398.2 | App start&#58; Crashlytics and the App Check installation succeed with the real library | done | M2-398 | implementer |  |
| M2-398.3 | Tooling&#58; the implementer and reviewer prompts carry the rule about calls to outside libraries | done | M2-398 | implementer |  |
| M2-O8 | Approve the new texts of code review 5 (en, da), the privacy words among them, or say what to… | done | none | owner |  |
| M2-388 | The message about a removed item with a long name takes at most three lines | done | M3-05.2 | implementer |  |
| M2-328 | With Missing or Have on, a ticked row stays in its place until 2 seconds after the last tap | done | M2-326, M3-05.2, M2-324 | implementer |  |
| M2-368 | Create account with the right password of my own account signs me in, and an email that never… | done | M2-367 | implementer |  |
| M2-338 | What is typed while an item is being added is kept | done | none | implementer |  |
| M2-308 | Rules&#58; the anonymise shape checks that an item's years stay whole numbers | done | M2-13 | implementer |  |
| M2-298 | Tooling&#58; retire the empty cost ledger | done | none | implementer |  |
| M2-278 | Tooling&#58; a PR that changes only documents skips &#96;screenshots&#96; and &#96;release-smoke&#96; (CI speed revie… | done | M2-206.1 | implementer |  |
| M2-228 | Fix the cause of the flaky JourneyTest wait for the invite button after Create household (#1453) | done | none | implementer |  |
| M2-168 | Turn on two-step verification with the authenticator app on the same phone | done | M2-49.5 | implementer |  |
| M2-158 | A slow round in ListDeleteEmulatorTest names its step and the SDK's connection (#1279) | done | none | implementer |  |
| M2-88 | Fix&#58; a tap on a list in the Lists screen opens it (bug #945) | done | none | implementer |  |
| M2-98 | Fix the flaky ListDeleteEmulatorTest 60 s timeout in the ui job | done | none | implementer |  |
| M2-128 | Say so when a change is lost&#58; an edit to a removed item, a refused new list or rename (review… | done | M2-79, M2-33, M2-128.1, M2-128.2, M2-128.3 | implementer |  |
| M2-128.1 | App&#58; a change lost on a list that is not open is told of on the Lists screen (part of M2-128&#58; #964… | done | M2-79, M2-33 | implementer |  |
| M2-128.2 | Data&#58; a refused new list or rename is sent once more, then dropped and told of (part 2 of M2-12… | done | M2-128.1 | implementer |  |
| M2-128.2.1 | Tests for when a denied list change is followed (S1-02 and R1-03 of PR 1344) | done | M2-128.2 | implementer |  |
| M2-128.3 | A Save of an item no longer there is told of as a lost change (part of M2-128&#58; U-03) | done | M2-79, M2-33 | implementer |  |
| M2-128.4 | Domain&#58; what is denied behind a refused new list is held and given back once the list is there (… | done | M2-128.2 | implementer |  |
| M2-128.4.1 | Data&#58; the items of a new list refused once are sent again once the list lands (part 2 of the foll… | done | M2-128.4, M2-176.1, M2-192 | implementer |  |
| M2-128.4.2 | Data&#58; a new list that is open stays open while it is sent again after a refusal (part 3 of the fo… | done | M2-128.4.1 | implementer |  |
| M2-128.4.2.1 | Tests&#58; the app's own screens leave a new list refused for good with one message that counts it … | done | M2-128.4.2 | implementer |  |
| M2-128.4.2.2 | Domain&#58; what an open list shows of a refused new list and its items, with the user's changes,… | done | M2-128.4.2 | implementer |  |
| M2-128.4.2.2.4 | Tests&#58; a property test of what is shown of a refused new list, on a simulated phone and server … | done | M2-128.4.2.2 | implementer |  |
| M2-128.4.2.2.1 | Data&#58; what is kept of a refused new list is told of every state, change and end (part 6 of the fo… | done | M2-128.4.2.2.4, M3-04.2 | implementer |  |
| M2-128.4.2.2.5 | Data&#58; an item added to a refused new list, or a Save of one of its items, is kept and sent once … | done | M2-128.4.2.2.1, M2-379 | implementer |  |
| M2-128.4.2.2.6 | Data&#58; an untick of an item whose tick is held is not lost, nor is one held here behind an older t… | done | M2-128.4.2.2.5 | implementer |  |
| M2-128.4.2.2.7 | Data&#58; an Undo that finds its item on a refused new list sends the tick, name and years that the … | done | M2-128.4.2.2.6 | implementer |  |
| M2-128.4.2.2.9 | Data&#58; what is kept of a refused new list says which of its items the server has not confirmed … | done | M2-128.4.2.2.7 | implementer |  |
| M2-128.4.2.2.2 | Data&#58; the items of a refused new list stay on the open list, and can be ticked, removed and brou… | ready | M2-128.4.2.2.9 | implementer |  |
| M2-128.4.2.2.8 | Data&#58; a refused new list opened again shows what is kept at once, and its rename shows at once… | blocked | M2-128.4.2.2.2 | implementer |  |
| M2-128.4.2.2.3 | Data&#58; a refused new list can be renamed, and also deleted once it was found on the server (part … | done | M2-128.4.2.2.5 | implementer |  |
| M2-118 | Forms&#58; the keyboard's Done key does what the main button does (review U-06) | done | none | implementer |  |
| M2-148 | Device coverage follow-ups&#58; the avatar wiring test alone, and the three dialogs no emulator test… | done | M2-59.1 | implementer |  |
| M2-218 | Too many attempts looks and behaves the same on sign-in and Change password (#786, first half) | done | none | implementer |  |
| M2-218.1 | One presentation for This needs a connection in forms (#786, second half) | done | M2-218 | implementer |  |
| M2-218.1.1 | Too-many-attempts card on the code step, create account, reset password and two-step setup | done | M2-218 | implementer |  |
| M2-218.1.2 | Sign-in shows This needs a connection as the inline line, not a snackbar | done | M2-218.1 | implementer |  |
| M2-379 | Data&#58; the Undo of a removal that landed but was answered as denied brings the item back | done | M2-321.1, M2-377, M3-26 | implementer |  |
| M2-379.1 | Data&#58; the Undo button does not pass over a removal that landed but was answered as denied | done | M2-379, M3-26 | implementer |  |
| M2-329 | An item added while the filter hides it turns the filter off | done | M2-326, M2-328 | implementer |  |
| M2-339 | An export that cannot be saved says so instead of closing the app | done | none | implementer |  |
| M2-269 | Story, wireframe and texts&#58; a notice when some lists could not be loaded (docs) | done | none | implementer |  |
| M2-269.1 | Data&#58; the Lists overview says that one read failed, and when the membership check ended (#1284) | done | M2-269, MO-O26 | implementer |  |
| M2-269.1.2 | UI state&#58; when the notice that some lists could not be loaded shows, and how a retry ends (#128… | done | M2-269.1, M3-24.6, M2-197.1.3 | implementer |  |
| M2-269.1.1 | UI&#58; the notice that some lists could not be loaded, with Try again (#1284) | done | M2-269.1, M3-24.6, M2-197.1.3, M2-269.1.2 | implementer |  |
| M2-279 | Tooling&#58; actions/cache 6 in the workflows, with the pin the tests hold (#1181) | done | none | implementer |  |
| M2-199 | Rules&#58; my archived lists, as list ids in my own users doc | done | M2-197, M2-199.2 | implementer |  |
| M2-199.1 | Data&#58; archive a list and bring it back | done | M2-199, M2-197.1, M2-199.1.1, M2-199.1.2, M2-199.1.2.1, M2-199.1.2.2, M2-199.1.3 | implementer |  |
| M2-199.1.1 | Domain&#58; archived lists are a part of their own | done | M2-199 | implementer |  |
| M2-199.1.2 | Data&#58; the archive marks in my users doc, read and written | done | M2-199.1.1, M2-199.1.2.1, M2-199.1.2.2 | implementer |  |
| M2-199.1.2.1 | Data&#58; the write shapes for archive and bring back | done | M2-199.1.1 | implementer |  |
| M2-199.1.2.2 | Data&#58; the archive repository over my users doc | done | M2-199.1.2.1 | implementer |  |
| M2-199.1.3 | Data&#58; the Lists screen's rows leave out my archived lists | done | M2-199.1.2.2 | implementer |  |
| M2-199.2 | Stories, flow, wireframes and privacy text for archived lists (docs) | done | M2-197.2 | implementer |  |
| M2-199.3 | UI&#58; Archive, the Archived row with its screen, and Bring back | done | M2-199.1, M2-199.2, M2-197.5, MO-O35, M2-199.3.1, M2-199.3.2.1, M2-199.3.2, M2-199.3.3, M2-199.3.3.1 | implementer |  |
| M2-199.3.1 | UI&#58; the Archived row on the Lists screen | done | M2-199.1, M2-199.2, M2-197.5, MO-O35 | implementer |  |
| M2-199.3.2 | UI&#58; the Archived screen, opened by the Archived row | done | M2-199.3.1, M2-199.3.2.1 | implementer |  |
| M2-199.3.2.1 | UI&#58; TallyApp refactor before the Archived screen, with GateEntries | done | M2-199.3.1 | implementer |  |
| M2-199.3.3 | UI&#58; Archive and Bring back, the view model and their messages | done | M2-199.3.2 | implementer |  |
| M2-199.3.3.1 | UI&#58; Archive and Bring back in the list's menu | done | M2-199.3.3 | implementer |  |
| M2-159 | Tooling&#58; tasks.py validate refuses a new top-level row above the slot lines; next-id answers wi… | done | M1-184 | implementer |  |
| M2-179 | Tooling&#58; Dependabot no longer updates the licence gate's test data (#1180) | done | none | implementer |  |
| M2-129 | Sort long lists off the main thread (review U-04) | done | none | implementer |  |
| M2-109 | Fix the flaky CreateListSurvivalTest Auth emulator connect timeout (#1165) | done | none | implementer |  |
| M2-99 | Flaky SignUpSmokeTest same-account timeout (#1031)&#58; guard test and failure diagnostics | done | none | implementer |  |
| M2-99.1 | Fix the cause of the flaky SignUpSmokeTest same-account timeout (#1031) from the androidTests r… | parked | M2-99, M2-97 | implementer |  |
| M2-89 | Screen callbacks without no-op defaults, and an architecture test that rejects &#96;on...&#58; () -&gt; Unit … | done | M2-88 | implementer |  |
| M2-89.1 | Screen action bundles without no-op defaults&#58; AccountActions, ExportActions, ManageActions and th… | done | M2-89 | implementer |  |
| M2-119 | Two tests that JUnit silently skipped now run, and the build fails on the next one (review T-02) | done | none | implementer |  |
| M2-169 | An open list shows its type&#58; icon and word first in the summary line | done | none | implementer |  |
| M2-219 | Tooling&#58; four kinds of commit need no test-first exception | done | none | implementer |  |
| M2-219.1 | Tooling&#58; approve_facts.py proves test-first kind 4 | done | M2-219 | implementer |  |
| M2-219.1.1 | Tooling&#58; approve_facts.py proves test-first kind 3 for deleted code files | done | M2-219.1 | implementer |  |
| M2-219.1.2 | Tooling&#58; approve_facts.py proves test-first kind 3 with the deleted tests | done | M2-219.1.1 | implementer |  |
| M2-219.1.3 | Tooling&#58; approve_facts.py follows helpers and private fakes in a deleted test | dropped | M2-219.1.2 | implementer |  |
| M2-219.2 | Tooling&#58; approve_facts.py proves test-first kind 2 | done | M2-219.1.1 | implementer |  |
| M2-219.2.1 | Tooling&#58; approve_facts.py closes the gaps of test-first kind 1 | done | M2-219.2 | implementer |  |
| M2-309 | Tooling&#58; the pit job stays well under its 30-minute limit | done | none | implementer |  |
| M2-389 | Data&#58; after a Deny, the items shown of a refused new list are not those the user made (property… | done | M2-379 | implementer |  |
| M2-399 | Orchestrator rules&#58; a merge is tried before the owner is asked, and one refusal holds back only i… | done | M2-310 | implementer |  |
| M2-O9 | Put JDK 25 on PATH in the setup script of the agent environments | owner to-do | none | owner |  |
| M2-409 | Flaky test&#58; UndoneRemovalRecordEmulatorTest hears of the delete on the server before its own | done | M2-364 | implementer |  |

### Open tasks and what blocks them

An arrow points from what a task waits on to the task. Dashed grey boxes are outside this milestone.

```mermaid
flowchart LR
    n0["M2-O2 R10 device notes for M2 (docs/reviews… (owner to-do)"]:::owner
    n1["M2-78.1 Compat 3 follow-up: min_version_chec… (ready)"]:::ready
    n2["M2-49 Optional TOTP two-step verification (A… (blocked)"]:::blocked
    n3["M2-O4 Owner try-out of TOTP on a device wit… (owner to-do)"]:::owner
    n4["M2-38 R12 screens vs wireframes for M2 (is… (blocked)"]:::blocked
    n5["M2-39 R8 milestone quality review for M2 (… (blocked)"]:::blocked
    n6["M2-FU Follow-up burn-down for M2 (blocked)"]:::blocked
    n7["M2-120.1 Tooling: the ui job reaches the Firebas… (parked)"]:::parked
    n8["M2-311 Fix the flaky JourneyTest wait for the… (parked)"]:::parked
    n9["M2-281.2 Fix the cause of the flaky release-smo… (parked)"]:::parked
    n10["M2-372.1.1 The name saved at the name step on a … (ready)"]:::ready
    n11["M2-372.1.2.1.1 Data: opening an invite link on a full … (ready)"]:::ready
    n12["M2-372.3.1 Data: coming back to Tally on a full p… (ready)"]:::ready
    n13["M2-302.1.1 The app aborts in ART while it loads a… (ready)"]:::ready
    n14["M2-382.8 Build: the Gradle 10 deprecation that K… (ready)"]:::ready
    n15["M2-382.8.2 Lint: convert the strings that StringSh… (ready)"]:::ready
    n16["M2-382.8.3 Build: detekt alpha.7, which ends its … (blocked)"]:::blocked
    n17["M2-382.9 Build: Kover's Configuration.setVisible… (blocked)"]:::blocked
    n18["M2-412.4 The waiting icon and the Offline bar a… (in progress)"]:::progress
    n19["M2-303.1.3.1 docs/tasks.toml: the rest of the finis… (ready)"]:::ready
    n20["M2-414 The waiting bar also counts a pin or a… (ready)"]:::ready
    n21["M2-405.1 Data: an instance ended while a transa… (ready)"]:::ready
    n22["M2-335.1.1 The home says that Share or Stop shari… (ready)"]:::ready
    n23["M2-127.1 Dependency bump left out of M2-127: K… (in progress)"]:::progress
    n24["M2-127.4 Dependency bump left out of M2-127: c… (blocked)"]:::blocked
    n25["M2-127.9 Dependency bump left out of M2-127.6:… (blocked)"]:::blocked
    n26["M2-128.4.2.2.2 Data: the items of a refused new list… (ready)"]:::ready
    n27["M2-128.4.2.2.8 Data: a refused new list opened again … (blocked)"]:::blocked
    n28["M2-99.1 Fix the cause of the flaky SignUpSmoke… (parked)"]:::parked
    n29["M2-O9 Put JDK 25 on PATH in the setup script … (owner to-do)"]:::owner
    n3 --> n2
    n2 --> n4
    n4 --> n5
    n2 --> n5
    n1 --> n6
    n2 --> n6
    n4 --> n6
    n5 --> n6
    n10 --> n6
    n11 --> n6
    n12 --> n6
    n13 --> n6
    n14 --> n6
    n15 --> n6
    n16 --> n6
    n17 --> n6
    n18 --> n6
    n19 --> n6
    n20 --> n6
    n21 --> n6
    n22 --> n6
    n23 --> n6
    n24 --> n6
    n25 --> n6
    n26 --> n6
    n27 --> n6
    n15 --> n16
    n14 --> n17
    n23 --> n24
    n16 --> n24
    n29 --> n25
    n26 --> n27
    classDef ready fill:#dafbe1,stroke:#1a7f37,color:#1f2328
    classDef progress fill:#ddf4ff,stroke:#0969da,color:#1f2328
    classDef blocked fill:#fff8c5,stroke:#9a6700,color:#1f2328
    classDef owner fill:#ffebe9,stroke:#cf222e,color:#1f2328,stroke-dasharray:4 3
    classDef parked fill:#f6f8fa,stroke:#59636e,color:#1f2328,stroke-dasharray:1 3
    classDef ext fill:#eaeef2,stroke:#59636e,color:#1f2328,stroke-dasharray:2 2
```

## M3 Undo, redo and a log of changes

Undo and redo of my own changes in each list, also after a conflict, and a log of who changed what.

**Progress:** 102/127 done (80%), 25 open.

### Tasks

| Task | Title | Status | Depends on | Who | PR |
|---|---|---|---|---|---|
| M3-07 | PLAN amendments from the M3 plan&#58; history data model, rules rows, sync rules, read cost (docs) | done | M3-O3, M3-O8 | implementer |  |
| M3-06 | Spike&#58; history logs in the rules, the call counts and the offline queue; ADR 0006 | done | none | implementer |  |
| M3-06.1 | Spike, part 2&#58; the rules file and the script for the try on a real project | done | M3-06 | implementer |  |
| M3-27 | Domain&#58; how much of my own log the next Undo needs (KDoc and tests) | done | none | implementer |  |
| M3-02 | Domain&#58; history entries, their order, and the Undo and Redo stacks | done | none | implementer |  |
| M3-02.1 | Domain&#58; what the next Undo or Redo may write, and when it is left alone | done | M3-02 | implementer |  |
| M3-26 | Data&#58; an Undo or Redo that the server refuses does not delete an item that someone else has ticked | done | M3-04.2, M2-321 | implementer |  |
| M3-O13 | Approve the message for the changes that one tap on Undo or Redo skips (en, da), or say what to c… | done | none | owner |  |
| M3-03 | Wireframes and flow for undo, redo and the conflict message (docs) | done | M3-O3, M2-170, M2-170.1 | planner |  |
| M3-04 | Domain, step 1&#58; my changes and what others wrote while a list is open, noted in memory | done | M3-O3, M3-02.1, M2-128 | implementer |  |
| M3-04.1 | Domain, step 1&#58; a history per open list, told of denied and resent writes | done | M3-04 | implementer |  |
| M3-04.1.1 | Domain, step 1&#58; another person's removal that a later snapshot hides, and the random test that … | done | M3-04.1 | implementer |  |
| M3-04.3 | Domain and fake, step 1&#58; the ItemSteps port, FakeItems and its contract tests | done | M3-04.1 | implementer |  |
| M3-04.4 | Data, step 1&#58; undo and redo of my own changes since the list was opened | done | M3-04.3 | implementer |  |
| M3-04.2 | Data, step 1&#58; refused writes and the snackbar's Undo in the undo history | done | M3-04.4, M3-04.1.1 | implementer |  |
| M3-04.2.1 | Emulator tests, step 1&#58; undo and redo with a second phone, and across a share | done | M3-04.2 | implementer |  |
| M3-O1 | Enable Google sign-in in Firebase (needs a public support email for Tally) | done | M1-O1 | owner |  |
| M3-O2 | Register the SHA-1 and SHA-256 fingerprints of the debug key in Firebase (Google sign-in) | done | M1-O1, M3-O1 | owner |  |
| M3-01 | Plan M3&#58; docs/milestones/M3.md and PR-sized tasks in this file | done | none | planner |  |
| M3-O3 | Answer the M3 planning questions (docs/milestones/M3.md section 4) | done | none | owner |  |
| M3-O4 | Approve the undo and redo wireframes (M3-03) and the draft stories ITEM-06, ITEM-07, SYNC-04 a… | done | M3-03 | owner |  |
| M3-O5 | One console setting&#58; stop indexing the history fields Tally never searches | owner to-do | M3-08.1.1 | owner |  |
| M3-O6 | Raise the minimum app version to the build that can share and delete lists with a history | owner to-do | M3-12.1.2, M3-12.1.2.2, M3-13, M3-13.1, M3-13.2, M3-13.3, M3-13.3.1, M3-13.4, M2-369 | owner |  |
| M3-O7 | R10 device notes for M3 (docs/reviews/README.md 3.5) | owner to-do | M3-18, M3-19.1, M3-24.7 | owner |  |
| M3-O8 | A throwaway Firebase project to try the history query for real | done | M3-06.1, M3-24.9 | owner |  |
| M3-05 | UI, step 1&#58; androidTest of Undo and Redo | done | M3-05.2 | implementer |  |
| M3-05.1 | UI, step 1&#58; the texts and buttons of Undo and Redo | done | M3-04.2, M3-O4, M2-170, M2-170.1 | implementer |  |
| M3-05.2 | UI, step 1&#58; Undo and Redo on the open list | done | M3-05.1, M3-26 | implementer |  |
| M3-08 | Rules 1&#58; a list starts a history, a person's log, and who finds the logs | done | M3-07 | implementer |  |
| M3-08.1 | Rules 1b&#58; who reads the entries of a log | done | M3-08 | implementer |  |
| M3-08.1.1 | Rules 1c&#58; write an entry of a log with its change | done | M3-08.1 | implementer |  |
| M3-08.1.1.1 | Rules 1d&#58; the entry of an Undo or Redo | done | M3-08.1.1 | implementer |  |
| M3-08.1.2 | Rules 1e&#58; the step of an Undo of a late Undo or Redo | done | M3-19 | implementer |  |
| M3-09 | Rules 2&#58; the logs when a list is shared and when someone goes | done | M3-08.1.1.1 | implementer |  |
| M3-09.1 | Rules 2a&#58; the logs when a list is deleted | done | M3-09 | implementer |  |
| M3-09.2 | Rules&#58; the test-only rules of the history spike go | done | M3-09.1 | implementer |  |
| M3-10 | Rules 3&#58; random histories of a list, the model against the rules | done | M3-09.1 | implementer |  |
| M3-10.1 | Rules 3a&#58; compat-1 runs on a list with a history | done | M3-10 | implementer |  |
| M3-11 | Domain&#58; the other side of a conflict | done | M3-02.1 | implementer |  |
| M3-11.1 | Domain&#58; the two steps of Undo and Redo through a conflict of an edit | done | M3-11 | implementer |  |
| M3-11.1.2 | Domain&#58; Undo and Redo taken before the other version was seen, and a later name without an entry | done | M3-11.1 | implementer |  |
| M3-11.1.1 | Domain&#58; a removal through a conflict | done | M3-11.1.2 | implementer |  |
| M3-11.1.1.1 | Domain&#58; an other version that an Undo of an edit showed only in part, and an Undo or Redo of one … | done | M3-11.1.1 | implementer |  |
| M3-11.1.1.2 | Domain&#58; an other version that an Undo of a removal showed only in part | done | M3-11.1.1.1 | implementer |  |
| M3-11.1.3 | Domain&#58; a late Undo and a late Redo through a conflict | done | M3-11.1.1.2 | implementer |  |
| M3-11.1.3.1 | Domain&#58; Undo and Redo of an item that both my phones changed | done | M3-11.1.3 | implementer |  |
| M3-11.1.3.1.1 | Domain&#58; an add of mine undone late, and an item that both my phones removed | done | M3-11.1.3.1 | implementer |  |
| M3-11.1.3.1.2 | Domain&#58; the edits of two phones&#58; equal values, her writes in between, a tick beside a removal | ready | M3-11.1.3.1.1 | implementer |  |
| M3-11.1.3.2 | Domain&#58; who wrote what an Undo or Redo step shows, and when | blocked | M3-11.1.3.1.2 | implementer |  |
| M3-11.2 | Domain&#58; the several-phones simulation with undo and redo | blocked | M3-11.1.3.2 | implementer |  |
| M3-12 | Data&#58; sharing a list with a history hides its earlier changes from the others | done | M3-09.1 | implementer |  |
| M3-12.1 | Data&#58; the write shapes of deleting a list's history | done | M3-12 | implementer |  |
| M3-12.1.1 | Data&#58; one pass of a list's delete at a time on a phone | done | M3-12.1 | implementer |  |
| M3-12.1.3 | Data&#58; deleting a list clears its logs | done | M3-12.1.1 | implementer |  |
| M3-12.1.3.1 | Data&#58; a list that goes just before its history is said to be gone, and two passes on one log | done | M3-12.1.3 | implementer |  |
| M3-12.1.2 | Data&#58; deleting the logs of a list keeps to a daily budget and goes on the next day | done | M3-12.1.2.1 | implementer |  |
| M3-12.1.2.2 | Data and app&#58; a list delete that waits for the next day's budget starts again on that day, not bef… | done | M3-12.1.2 | implementer |  |
| M3-12.1.2.1 | Data&#58; the count of the history entries that one phone deletes a day | done | M3-12.1.3.1 | implementer |  |
| M3-13 | Data&#58; an account deletion closes the person's own logs | ready | M3-12.1.2, M3-O4, M2-377, M2-385, M3-13.2, M3-13.3 | implementer |  |
| M3-13.1 | Data&#58; the open list takes a person who left or was removed out of their changes | blocked | M3-13, M3-13.4 | implementer |  |
| M3-13.2 | Data&#58; the write shape that closes a log, with its compat fixture | done | M3-09, M3-15.3 | implementer |  |
| M3-13.3 | Data&#58; an account deletion whose history takes days ends as NextDay, and each start goes on | done | M3-12.1.2, M3-O4 | implementer |  |
| M3-13.3.1 | App&#58; the dialog of an account deletion whose history takes days | ready | M3-13.3 | implementer |  |
| M3-13.4 | Data&#58; the write shape that closes another person's log, with its compat fixture | ready | M3-13.2 | implementer |  |
| M3-14 | Privacy text en and da&#58; the history says who changed what, who can see it and when it goes (doc… | done | M3-07 | implementer |  |
| M3-14.1 | Privacy text&#58; once the history words are approved, date header and footer and remove the awaitin… | done | M3-14, M3-O10 | implementer |  |
| M3-15 | Data&#58; the builders of the history&#58; its start, a log and its entries | done | M3-10, M3-10.1, M3-12, M3-08.1.2 | implementer |  |
| M3-15.2 | Domain&#58; which entry an Undo or Redo names | done | M3-15 | implementer |  |
| M3-15.3 | Data&#58; the write shapes of the history entries, with their compat fixture | done | M3-15.3.1 | implementer |  |
| M3-15.3.1 | Data&#58; a write-shape fixture says the fields inside a map | done | M3-15 | implementer |  |
| M3-15.3.2 | Data&#58; the other forms of the history's writes, and a list from before it | done | M3-15.3 | implementer |  |
| M3-15.1 | Data&#58; every item change writes its entry | blocked | M3-04.2, M3-13, M3-13.1, M3-13.2, M3-13.3, M3-13.3.1, M3-13.4, M3-14, M3-14.1, M3-15.2, M3-15.3, M3-15.3.2, M3-O6 | implementer |  |
| M3-16 | Data&#58; the open list reads my log, older entries in pages, and the other side | blocked | M3-11.2, M3-15.1, M3-27, M3-30 | implementer |  |
| M3-17 | Data&#58; Undo and Redo act on my log | blocked | M3-05.2, M3-16, M3-28.1 | implementer |  |
| M3-17.1 | Data&#58; Undo and Redo through a conflict, and the snackbar's Undo in the history | blocked | M3-17 | implementer |  |
| M3-18 | UI&#58; Undo shows the other side of a conflict | blocked | M3-17.1 | implementer |  |
| M3-19 | Rules&#58; the list's name in the history | done | M3-10 | implementer |  |
| M3-19.1 | Data&#58; undo and redo of a list's rename, with its message | blocked | M3-15.1, M3-17, M3-17.1, M3-19 | implementer |  |
| M3-20 | Done-when&#58; two phones, one conflict, Undo shows the other side | blocked | M3-18 | implementer |  |
| M3-21 | R12 screens vs wireframes for M3 (issue 65 review catalogue) | blocked | M3-05, M3-18, M3-24.7 | process |  |
| M3-22 | R8 milestone quality review for M3 (issue 65 review catalogue) | blocked | M3-14, M3-19.1, M3-20, M3-21, M3-23, M3-24.7, M2-270.10.2, M3-25.2 | process |  |
| M3-23 | A monthly look at the stored size (docs) | blocked | M3-15.1 | process |  |
| M3-O9 | Approve the wireframes and texts of the log of changes (M3-24.1) and the draft story LIST-08 | done | M3-24.1 | owner |  |
| M3-24 | Plan&#58; a screen with the log of changes of a list (docs) | done | M3-01 | planner |  |
| M3-24.1 | Wireframes, flow and texts for the log of changes (docs) | done | M3-24.8 | planner |  |
| M3-24.2 | Domain&#58; a logged change, and what a viewer reads and names in the log | done | M3-24.8 | implementer |  |
| M3-24.2.1 | Domain&#58; the changes of several people in one order | done | M3-24.2 | implementer |  |
| M3-24.2.2 | Domain&#58; the log of changes a page at a time | done | M3-24.2.1 | implementer |  |
| M3-24.3 | Domain&#58; the lines of the log&#58; kinds, days, where it starts | done | M3-24.2.2, M3-O9 | implementer |  |
| M3-24.3.1 | Domain&#58; the lines of the log&#58; many checks in a row | done | M3-24.3 | implementer |  |
| M3-24.4 | Domain and fake&#58; the port of the log of changes, with its contract tests | done | M3-24.3.1, M3-24.4.2 | implementer |  |
| M3-24.4.2 | Domain and data&#58; a household member comes with their joinedAt | done | M3-24.2 | implementer |  |
| M3-24.4.4 | Domain and fake&#58; the log of changes after a stop, a leave and a come-back | done | M3-24.4 | implementer |  |
| M3-24.4.3 | Domain and fake&#58; the log of changes a page at a time, offline and when a read fails | done | M3-24.4.4 | implementer |  |
| M3-24.4.1 | Data&#58; read the log of changes from Firestore | blocked | M3-16, M3-24.4.3 | implementer |  |
| M3-24.5 | UI&#58; the view model of the log of changes | done | M3-24.4.3, M3-O9 | implementer |  |
| M3-24.5.1 | UI&#58; the texts of a line of the log of changes | done | M3-24.5 | implementer |  |
| M3-24.5.3 | UI&#58; the texts of many in a row of the log of changes | done | M3-24.5.1 | implementer |  |
| M3-24.5.5 | UI&#58; the times of many in a row, its unfolded items and the day headings of the log of changes | done | M3-24.5.3 | implementer |  |
| M3-24.5.4 | UI&#58; the other texts of the screen of the log of changes | done | M3-24.5.5 | implementer |  |
| M3-24.5.2 | UI&#58; the lines of the log of changes | done | M3-24.5.4 | implementer |  |
| M3-24.5.6 | UI&#58; many in a row and the end of the log of changes on the screen | done | M3-24.5.2 | implementer |  |
| M3-24.5.7 | UI&#58; the screen of the log of changes and its states without lines | done | M3-24.5.6 | implementer |  |
| M3-24.5.10 | UI&#58; the lines, the notice and the messages of Show older on the screen of the log of changes | done | M3-24.5.7 | implementer |  |
| M3-24.5.11 | UI&#58; the first new line of Show older on the log of changes, its focus and the dot at a wrapped f… | done | M3-24.5.10 | implementer |  |
| M3-24.5.12 | UI&#58; the route of the log of changes | done | M3-24.5.11 | implementer |  |
| M3-24.5.8 | UI&#58; the goldens of the log of changes | done | M3-24.5.12 | implementer |  |
| M3-24.5.9 | UI&#58; remove the draft marks of the log of changes and render its pictures again (docs) | done | M3-24.5.8 | implementer |  |
| M3-24.6 | UI&#58; the Lists screen stops listening while a list is open | done | M3-24 | implementer |  |
| M3-24.7 | UI&#58; open the log of changes from a list, with a test on two phones | blocked | M3-17.1, M3-19.1, M3-24.4.1, M3-24.5.8, M3-24.6 | implementer |  |
| M3-24.8 | Plan&#58; when someone leaves, their changes stay in the log without a name (docs) | done | M3-24 | planner |  |
| M3-24.9 | Spike, part 3&#58; logs under a random id that one write closes, in the rules block and the script | done | M3-06.1, M3-24.8 | implementer |  |
| M3-28 | One tap on Undo or Redo passes over all changes with nothing left to take back, with one message | done | M3-05.2, M3-26, M3-O13 | implementer |  |
| M3-28.1 | Data&#58; one tap on Undo or Redo passes over all changes with nothing left to take back | done | M3-05, M3-28 | implementer |  |
| M3-28.2 | The words for changes that one tap skips are approved (docs) | done | M3-28.1 | implementer |  |
| M3-FU | Follow-up burn-down for M3 | blocked | M3-07, M3-06, M3-06.1, M3-27, M3-02, M3-02.1, M3-26, M3-03, M3-04, M3-04.1, M3-04.1.1, M3-04.3, M3-04.4, M3-04.2, M3-04.2.1, M3-01, M3-05, M3-05.1, M3-05.2, M3-08, M3-08.1, M3-08.1.1, M3-08.1.1.1, M3-08.1.2, M3-09, M3-09.1, M3-09.2, M3-10, M3-10.1, M3-11, M3-11.1, M3-11.1.2, M3-11.1.1, M3-11.1.1.1, M3-11.1.1.2, M3-11.1.3, M3-11.1.3.1, M3-11.1.3.1.1, M3-11.1.3.1.2, M3-11.1.3.2, M3-11.2, M3-12, M3-12.1, M3-12.1.1, M3-12.1.3, M3-12.1.3.1, M3-12.1.2, M3-12.1.2.2, M3-12.1.2.1, M3-13, M3-13.1, M3-13.2, M3-13.3, M3-13.3.1, M3-13.4, M3-14, M3-14.1, M3-15, M3-15.2, M3-15.3, M3-15.3.1, M3-15.3.2, M3-15.1, M3-16, M3-17, M3-17.1, M3-18, M3-19, M3-19.1, M3-20, M3-21, M3-22, M3-23, M3-24, M3-24.1, M3-24.2, M3-24.2.1, M3-24.2.2, M3-24.3, M3-24.3.1, M3-24.4, M3-24.4.2, M3-24.4.4, M3-24.4.3, M3-24.4.1, M3-24.5, M3-24.5.1, M3-24.5.3, M3-24.5.5, M3-24.5.4, M3-24.5.2, M3-24.5.6, M3-24.5.7, M3-24.5.10, M3-24.5.11, M3-24.5.12, M3-24.5.8, M3-24.5.9, M3-24.6, M3-24.7, M3-24.8, M3-24.9, M3-28, M3-28.1, M3-28.2, M3-30, M3-25, M3-25.3, M3-25.4, M3-25.5, M3-25.6, M3-25.1, M3-25.2, M3-29, M3-29.1 | implementer |  |
| M3-30 | Domain&#58; Undo and Redo always run out, also after late Undos of two phones | done | M3-29 | implementer |  |
| M3-O10 | Approve the words on the history of a list in the privacy text (M3-14), or say what to change | done | M3-14 | owner |  |
| M3-25 | Undo and Redo of a move while the list is open | done | M2-270.9.2, M3-04.2 | implementer |  |
| M3-25.3 | Undo of a move whose place has changed since says so | done | M3-25 | implementer |  |
| M3-25.4 | Data&#58; Undo and Redo of a move while the list is open | done | M3-25.3 | implementer |  |
| M3-25.5 | A tap on a move waits while the refused add of its item is checked, and passes over one in an o… | done | M3-25.4 | implementer |  |
| M3-25.6 | UI&#58; a message keeps enough of the item's name to tell which it is, also with large text | done | M3-25.3 | implementer |  |
| M3-25.1 | Rules&#58; a move in the stored history | done | M3-25, M3-19 | implementer |  |
| M3-25.2 | Data&#58; Undo takes back moves from the stored history | blocked | M3-25.1, M3-25.5, M3-17.1 | implementer |  |
| M3-29 | Bug #1868&#58; Undo keeps a value that was on the list when I made my change | done | M3-11.1.3.1, M3-27 | implementer |  |
| M3-29.1 | Domain&#58; what an Undo of mine showed as someone else's is not taken for my own undone value | ready | M3-29, M3-11.1.3.1.1 | implementer |  |

### Open tasks and what blocks them

An arrow points from what a task waits on to the task. Dashed grey boxes are outside this milestone.

```mermaid
flowchart LR
    n0["M3-O5 One console setting: stop indexing the … (owner to-do)"]:::owner
    n1["M3-O6 Raise the minimum app version to the… (owner to-do)"]:::owner
    n2["M3-O7 R10 device notes for M3 (docs/reviews… (owner to-do)"]:::owner
    n3["M3-11.1.3.1.2 Domain: the edits of two phones: equa… (ready)"]:::ready
    n4["M3-11.1.3.2 Domain: who wrote what an Undo or R… (blocked)"]:::blocked
    n5["M3-11.2 Domain: the several-phones simulation… (blocked)"]:::blocked
    n6["M3-13 Data: an account deletion closes the pe… (ready)"]:::ready
    n7["M3-13.1 Data: the open list takes a person who… (blocked)"]:::blocked
    n8["M3-13.3.1 App: the dialog of an account deletion … (ready)"]:::ready
    n9["M3-13.4 Data: the write shape that closes anot… (ready)"]:::ready
    n10["M3-15.1 Data: every item change writes its en… (blocked)"]:::blocked
    n11["M3-16 Data: the open list reads my log, olde… (blocked)"]:::blocked
    n12["M3-17 Data: Undo and Redo act on my log (blocked)"]:::blocked
    n13["M3-17.1 Data: Undo and Redo through a conflict,… (blocked)"]:::blocked
    n14["M3-18 UI: Undo shows the other side of a con… (blocked)"]:::blocked
    n15["M3-19.1 Data: undo and redo of a list's rename… (blocked)"]:::blocked
    n16["M3-20 Done-when: two phones, one conflict, … (blocked)"]:::blocked
    n17["M3-21 R12 screens vs wireframes for M3 (is… (blocked)"]:::blocked
    n18["M3-22 R8 milestone quality review for M3 (… (blocked)"]:::blocked
    n19["M3-23 A monthly look at the stored size (doc… (blocked)"]:::blocked
    n20["M3-24.4.1 Data: read the log of changes from Fir… (blocked)"]:::blocked
    n21["M3-24.7 UI: open the log of changes from a lis… (blocked)"]:::blocked
    n22["M3-FU Follow-up burn-down for M3 (blocked)"]:::blocked
    n23["M3-25.2 Data: Undo takes back moves from the … (blocked)"]:::blocked
    n24["M3-29.1 Domain: what an Undo of mine showed… (ready)"]:::ready
    n6 --> n1
    n7 --> n1
    n8 --> n1
    n9 --> n1
    n14 --> n2
    n15 --> n2
    n21 --> n2
    n3 --> n4
    n4 --> n5
    n6 --> n7
    n9 --> n7
    n6 --> n10
    n7 --> n10
    n8 --> n10
    n9 --> n10
    n1 --> n10
    n5 --> n11
    n10 --> n11
    n11 --> n12
    n12 --> n13
    n13 --> n14
    n10 --> n15
    n12 --> n15
    n13 --> n15
    n14 --> n16
    n14 --> n17
    n21 --> n17
    n15 --> n18
    n16 --> n18
    n17 --> n18
    n19 --> n18
    n21 --> n18
    n23 --> n18
    n10 --> n19
    n11 --> n20
    n13 --> n21
    n15 --> n21
    n20 --> n21
    n3 --> n22
    n4 --> n22
    n5 --> n22
    n6 --> n22
    n7 --> n22
    n8 --> n22
    n9 --> n22
    n10 --> n22
    n11 --> n22
    n12 --> n22
    n13 --> n22
    n14 --> n22
    n15 --> n22
    n16 --> n22
    n17 --> n22
    n18 --> n22
    n19 --> n22
    n20 --> n22
    n21 --> n22
    n23 --> n22
    n24 --> n22
    n13 --> n23
    classDef ready fill:#dafbe1,stroke:#1a7f37,color:#1f2328
    classDef progress fill:#ddf4ff,stroke:#0969da,color:#1f2328
    classDef blocked fill:#fff8c5,stroke:#9a6700,color:#1f2328
    classDef owner fill:#ffebe9,stroke:#cf222e,color:#1f2328,stroke-dasharray:4 3
    classDef parked fill:#f6f8fa,stroke:#59636e,color:#1f2328,stroke-dasharray:1 3
    classDef ext fill:#eaeef2,stroke:#59636e,color:#1f2328,stroke-dasharray:2 2
```

## M4 Packing lists and trips

(After M3.) Packing lists, and trips made from one, with the numbers worked out by nights and people.

**Progress:** 7/29 done (24%), 22 open.

### Tasks

| Task | Title | Status | Depends on | Who | PR |
|---|---|---|---|---|---|
| M4-03 | Wireframes and flow for packing lists and trips (docs) | done | M4-O1 | planner |  |
| M4-01 | Plan M4&#58; docs/milestones/M4.md and PR-sized tasks in this file | done | none | planner |  |
| M4-O1 | Answer the M4 planning questions (docs/milestones/M4.md section 5) | done | none | owner |  |
| M4-02 | Start gate&#58; M3 is done and the review of the M4 plan is clean | blocked | M4-01, all of M3 | process |  |
| M4-O2 | Approve the packing and trip wireframes (M4-03), their Danish words, the stories PACK-01, TRIP-… | done | M4-03, M4-04 | owner |  |
| M4-04 | PLAN and stories follow the M4 plan and the answers&#58; data model, rules rows, sync, cost, stori… | done | M4-O1 | implementer |  |
| M4-04.1 | The M4 plan, PLAN and the stories follow what M3 really built, with the measured reads (docs) | blocked | M4-02, M4-04 | implementer |  |
| M4-05 | Test&#58; a list of a type this app does not know harms nothing | done | none | implementer |  |
| M4-05.1 | Domain&#58; how many of each thing a trip needs | done | M4-04 | implementer |  |
| M4-05.2 | Test&#58; the history of a list of a type this app does not know harms nothing | blocked | M4-02, M4-05 | implementer |  |
| M4-06 | Rules 1&#58; the items of packing lists and trips, with their number fields | blocked | M4-04.1, M4-05 | implementer |  |
| M4-06.1 | Rules 2&#58; creating a packing list and a trip | blocked | M4-05.2, M4-06 | implementer |  |
| M4-07 | Rules 3&#58; the number fields in the history | blocked | M4-06.1 | implementer |  |
| M4-08 | Data 1&#58; packing lists, trips and their numbers in the domain, and reading them | blocked | M4-04.1, M4-05 | implementer |  |
| M4-08.1 | Data 2&#58; the write shapes of packing lists, trips and their numbers; a new write fixture | blocked | M4-07, M4-08 | implementer |  |
| M4-08.2 | Data 3&#58; create a packing list, and add, edit and tick with numbers | blocked | M4-08.1 | implementer |  |
| M4-09 | Data&#58; undo and redo of a number | blocked | M4-08.2 | implementer |  |
| M4-10 | Data&#58; start a trip from a packing list | blocked | M4-05.1, M4-08.2 | implementer |  |
| M4-11 | UI&#58; a packing list on the open list and the Lists screen | blocked | M4-09, M4-O2 | implementer |  |
| M4-12 | UI&#58; a trip on the open list and the Lists screen | blocked | M4-11 | implementer |  |
| M4-13 | UI&#58; start a trip, and offer both types | blocked | M4-10, M4-12, M4-14, M4-15 | implementer |  |
| M4-14 | Export&#58; packing lists and trips with their numbers | blocked | M4-08 | implementer |  |
| M4-15 | Privacy text en and da&#58; packing lists and trips (docs) | blocked | M4-04.1 | implementer |  |
| M4-16 | Done-when&#58; from a packing list to a packed trip on two phones | blocked | M4-13 | implementer |  |
| M4-O3 | R10 device notes for M4 (docs/reviews/README.md 3.5) | owner to-do | M4-13 | owner |  |
| M4-17 | R12 screens vs wireframes for M4 (issue 65 review catalogue) | blocked | M4-13 | process |  |
| M4-18 | R8 milestone quality review for M4 (issue 65 review catalogue) | blocked | M4-14, M4-16, M4-17 | process |  |
| M4-FU | Follow-up burn-down for M4 | blocked | M4-03, M4-01, M4-02, M4-04, M4-04.1, M4-05, M4-05.1, M4-05.2, M4-06, M4-06.1, M4-07, M4-08, M4-08.1, M4-08.2, M4-09, M4-10, M4-11, M4-12, M4-13, M4-14, M4-15, M4-16, M4-17, M4-18, M4-27 | implementer |  |
| M4-27 | Tooling&#58; drop the actionlint ignore for the call of ci-slow.yml once a release reads $/ | blocked | all of M3 | implementer |  |

### Open tasks and what blocks them

An arrow points from what a task waits on to the task. Dashed grey boxes are outside this milestone.

```mermaid
flowchart LR
    n0["M4-02 Start gate: M3 is done and the review… (blocked)"]:::blocked
    n1["M4-04.1 The M4 plan, PLAN and the stories foll… (blocked)"]:::blocked
    n2["M4-05.2 Test: the history of a list of a type t… (blocked)"]:::blocked
    n3["M4-06 Rules 1: the items of packing lists an… (blocked)"]:::blocked
    n4["M4-06.1 Rules 2: creating a packing list and a … (blocked)"]:::blocked
    n5["M4-07 Rules 3: the number fields in the hist… (blocked)"]:::blocked
    n6["M4-08 Data 1: packing lists, trips and their … (blocked)"]:::blocked
    n7["M4-08.1 Data 2: the write shapes of packing li… (blocked)"]:::blocked
    n8["M4-08.2 Data 3: create a packing list, and add,… (blocked)"]:::blocked
    n9["M4-09 Data: undo and redo of a number (blocked)"]:::blocked
    n10["M4-10 Data: start a trip from a packing list (blocked)"]:::blocked
    n11["M4-11 UI: a packing list on the open list and… (blocked)"]:::blocked
    n12["M4-12 UI: a trip on the open list and the Lis… (blocked)"]:::blocked
    n13["M4-13 UI: start a trip, and offer both types (blocked)"]:::blocked
    n14["M4-14 Export: packing lists and trips with t… (blocked)"]:::blocked
    n15["M4-15 Privacy text en and da: packing lists a… (blocked)"]:::blocked
    n16["M4-16 Done-when: from a packing list to a p… (blocked)"]:::blocked
    n17["M4-O3 R10 device notes for M4 (docs/reviews… (owner to-do)"]:::owner
    n18["M4-17 R12 screens vs wireframes for M4 (is… (blocked)"]:::blocked
    n19["M4-18 R8 milestone quality review for M4 (… (blocked)"]:::blocked
    n20["M4-FU Follow-up burn-down for M4 (blocked)"]:::blocked
    n21["M4-27 Tooling: drop the actionlint ignore for… (blocked)"]:::blocked
    n22["all of M3"]:::ext
    n22 --> n0
    n0 --> n1
    n0 --> n2
    n1 --> n3
    n2 --> n4
    n3 --> n4
    n4 --> n5
    n1 --> n6
    n5 --> n7
    n6 --> n7
    n7 --> n8
    n8 --> n9
    n8 --> n10
    n9 --> n11
    n11 --> n12
    n10 --> n13
    n12 --> n13
    n14 --> n13
    n15 --> n13
    n6 --> n14
    n1 --> n15
    n13 --> n16
    n13 --> n17
    n13 --> n18
    n14 --> n19
    n16 --> n19
    n18 --> n19
    n0 --> n20
    n1 --> n20
    n2 --> n20
    n3 --> n20
    n4 --> n20
    n5 --> n20
    n6 --> n20
    n7 --> n20
    n8 --> n20
    n9 --> n20
    n10 --> n20
    n11 --> n20
    n12 --> n20
    n13 --> n20
    n14 --> n20
    n15 --> n20
    n16 --> n20
    n18 --> n20
    n19 --> n20
    n21 --> n20
    n22 --> n21
    classDef ready fill:#dafbe1,stroke:#1a7f37,color:#1f2328
    classDef progress fill:#ddf4ff,stroke:#0969da,color:#1f2328
    classDef blocked fill:#fff8c5,stroke:#9a6700,color:#1f2328
    classDef owner fill:#ffebe9,stroke:#cf222e,color:#1f2328,stroke-dasharray:4 3
    classDef parked fill:#f6f8fa,stroke:#59636e,color:#1f2328,stroke-dasharray:1 3
    classDef ext fill:#eaeef2,stroke:#59636e,color:#1f2328,stroke-dasharray:2 2
```

## M5 Barcode scanning

(After v1.) Camera scanning, product lookup with a fallback to manual entry, duplicate warning.

Not planned yet.

## M6 Release

Play internal track from main once CI is green; App Check enforcement after the monitoring period.

**Progress:** 83/87 done (95%), 4 open.

### Tasks

| Task | Title | Status | Depends on | Who | PR |
|---|---|---|---|---|---|
| M6-01 | Release build&#58; version code from -Ptally.versionCode and optional upload-key signing from the env… | done | none | implementer |  |
| M6-02 | scripts/play_upload.py&#58; upload an AAB to the Play internal track through the Play Developer API | done | none | implementer |  |
| M6-06 | Version name shows the Play build number | done | M6-01 | implementer |  |
| M6-O5 | Register a standard Google Play developer account now (does not wait for #120) | done | none | owner |  |
| M6-05 | scripts/play_gate.py&#58; the Play workflow's off switch (build and upload decisions, the notice na… | done | none | implementer |  |
| M6-05.1 | M6-FU batch 1&#58; follow-ups #611 (play_gate.py unopenable runner file), #614 (static job headroom,… | done | none | implementer | [#644](https://github.com/bondo/tally/issues/644) |
| M6-05.1.1 | ruff format, chunk 1&#58; the 16 small files in scripts/hooks (issue 40; about 370 changed lines) | done | none | implementer |  |
| M6-05.1.1.1 | ruff format, chunk 2&#58; the 33 smallest unformatted files in scripts (issue 40; 415 changed lines) | done | M6-05.1.1 | implementer |  |
| M6-05.1.1.1.1 | ruff format, chunk 3&#58; 9 of the 10 next-smallest unformatted files in scripts (issue 40; 318 chan… | done | M6-05.1.1.1 | implementer |  |
| M6-05.1.1.1.1.1 | ruff format, chunk 4&#58; the 10 next-smallest unformatted files in scripts (issue 40; 365 changed l… | done | M6-05.1.1.1.1 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 5&#58; the next-smallest unformatted files in scripts (issue 40; about 359 change… | done | M6-05.1.1.1.1.1 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 6&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issue… | done | M6-05.1.1.1.1.1.1 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 7&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issue… | done | M6-05.1.1.1.1.1.1.1 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 8&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issue… | done | M6-05.1.1.1.1.1.1.1.1 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 9&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issue… | done | M6-05.1.1.1.1.1.1.1.1.2 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 10&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issu… | done | M6-05.1.1.1.1.1.1.1.1.2.1 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 11&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issu… | done | M6-05.1.1.1.1.1.1.1.1.2.1.1 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 12&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issu… | done | M6-05.1.1.1.1.1.1.1.1.2.1.1.1 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 13&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issu… | done | M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 14&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issu… | done | M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 15&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issu… | done | M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 16&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issu… | done | M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1.1 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 17&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issu… | done | M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1.1.1 | implementer |  |
| M6-05.1.1.1.1.… | ruff format, chunk 18&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issu… | done | M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1.1.1.1 | implementer |  |
| M6-05.1.1.1.1.… | Run scripts/test_ruff_format_chunk6.py in CI (issue 40; tooling env, owner merge) | done | M6-05.1.1.1.1.1.1.1 | implementer |  |
| M6-05.1.1.3 | ruff format scripts/play_upload.py together with its PLAY_SCRIPT_SHA256 pin (issue 40; 24 changed… | done | M6-05.1.1 | implementer |  |
| M6-05.1.1.4 | ruff format scripts/repo_slug.py together with its REPO_SLUG_SHA256 pin (issue 40; 30 changed lin… | done | M6-05.1.1 | implementer |  |
| M6-05.1.1.4.1 | ruff format scripts/test_repo_slug.py (a process file, issue 40; about 75 changed lines) | done | M6-05.1.1.4 | implementer |  |
| M6-05.1.1.5 | ruff format scripts/test_check_pit_config.py once guards.sh accepts its reflowed lines (issue 40;… | parked | M6-05.1.1 | implementer |  |
| M6-05.1.1.6 | ruff format scripts/test_check_build_guards.py once the pre-push guard accepts its reflowed fixtu… | parked | M6-05.1.1 | implementer |  |
| M6-05.1.1.2 | ruff format scripts/hooks/test_guards_mentions.py once guards.sh accepts its reflowed fixture li… | done | M6-05.1.1, M1-205 | implementer |  |
| M6-05.1.2 | mypy --strict, step 1&#58; the twelve modules with the fewest errors, one per-module section each… | done | none | implementer |  |
| M6-05.1.2.1 | mypy --strict, step 2a&#58; the next six modules with the fewest errors, one per-module section ea… | done | M6-05.1.2 | implementer |  |
| M6-05.1.2.2 | mypy --strict, step 2b&#58; the next six modules, one per-module section each (issue 40; about 105 e… | done | M6-05.1.2.1 | implementer |  |
| M6-05.1.2.2.1 | mypy --strict, step 2c&#58; the next six modules, one per-module section each (issue 40; about 130 e… | done | M6-05.1.2.2 | implementer |  |
| M6-05.1.2.2.1.1 | mypy --strict, step 2d&#58; the next six modules, one per-module section each (issue 40; about 45 er… | done | M6-05.1.2.2.1 | implementer |  |
| M6-05.1.2.2.1.… | mypy --strict, step 2e&#58; the next six modules, one per-module section each (issue 40; about 132 e… | done | M6-05.1.2.2.1.1 | implementer |  |
| M6-05.1.2.2.1.… | mypy --strict, step 2f&#58; the next six modules, one per-module section each (issue 40; about 167 e… | done | M6-05.1.2.2.1.1.1 | implementer |  |
| M6-05.1.2.2.1.… | mypy --strict, step 2g&#58; the next six modules, one per-module section each (issue 40; about 204 e… | done | M6-05.1.2.2.1.1.1.1 | implementer |  |
| M6-05.1.2.2.1.… | mypy --strict, step 2h&#58; the next six modules, one per-module section each (issue 40; about 224 e… | done | M6-05.1.2.2.1.1.1.1.1 | implementer |  |
| M6-05.1.2.2.1.… | mypy --strict, step 2i&#58; the next six modules, one per-module section each (issue 40; about 145 e… | done | M6-05.1.2.2.1.1.1.1.1.1 | implementer |  |
| M6-05.1.2.2.1.… | mypy --strict, step 2j&#58; the next six modules, one per-module section each (issue 40; about 255 e… | done | M6-05.1.2.2.1.1.1.1.1.1.1 | implementer |  |
| M6-05.1.2.2.1.… | mypy --strict, step 2k&#58; the next six modules, one per-module section each (issue 40; about 275 e… | done | M6-05.1.2.2.1.1.1.1.1.1.1.1 | implementer |  |
| M6-05.1.2.2.1.… | mypy --strict, step 2l&#58; the next six modules, one per-module section each (issue 40; about 310 e… | done | M6-05.1.2.2.1.1.1.1.1.1.1.1.1 | implementer |  |
| M6-05.1.2.2.1.… | mypy --strict, step 2m&#58; the next six modules, one per-module section each (issue 40; about 385 … | done | M6-05.1.2.2.1.1.1.1.1.1.1.1.1.1 | implementer |  |
| M6-05.1.2.2.2 | guards.sh&#58; a line whose only change is added type annotations is not a removed check setting | done | M6-05.1.2.2 | implementer |  |
| M6-05.1.2.2.3 | mypy --strict&#58; test_pit_task.py | done | M6-05.1.2.2, M6-05.1.2.2.2 | implementer |  |
| M6-05.1.2.2.4 | mypy --strict&#58; play_upload.py together with its PLAY_SCRIPT_SHA256 pin (issue 40; about 27 errors) | done | M6-05.1.2.2, M6-05.1.1.3 | implementer |  |
| M6-05.1.3 | mypy --strict, step 2n&#58; the next five modules, one per-module section each (issue 40; about 366 … | done | M6-05.1.2.2.1.1.1.1.1.1.1.1.1.1.1 | implementer |  |
| M6-05.1.4 | mypy --strict, step 2o&#58; the next five modules, one per-module section each (issue 40; about 366 … | done | M6-05.1.3 | implementer |  |
| M6-05.1.5 | mypy --strict, step 2p&#58; the next five modules, one per-module section each (issue 40; about 410 … | done | M6-05.1.4 | implementer |  |
| M6-05.1.6 | mypy --strict, step 2q&#58; four modules, one per-module section each (issue 40; about 344 errors) | done | M6-05.1.5 | implementer |  |
| M6-05.1.7 | mypy --strict, step 2r&#58; the next three modules, one per-module section each (issue 40; about 275… | done | M6-05.1.6 | implementer |  |
| M6-05.1.8 | mypy --strict, step 2s&#58; test_guard_pins plus the next three modules, one per-module section each… | done | M6-05.1.7 | implementer |  |
| M6-05.1.9 | mypy --strict, step 2t&#58; the next three modules, one per-module section each (issue 40; about 290… | done | M6-05.1.8 | implementer |  |
| M6-05.1.10 | mypy --strict, step 2u&#58; the next three modules, one per-module section each (issue 40; about 300… | done | M6-05.1.9 | implementer |  |
| M6-05.1.11 | mypy --strict, step 2v&#58; the next three modules, one per-module section each (issue 40; about 300… | done | M6-05.1.10 | implementer |  |
| M6-05.1.12 | mypy --strict, step 2w&#58; the next three modules, one per-module section each (issue 40; about 33… | done | M6-05.1.11 | implementer |  |
| M6-05.1.13 | mypy --strict, step 2x&#58; the next three modules, one per-module section each (issue 40; about 340… | done | M6-05.1.12 | implementer |  |
| M6-05.1.14 | mypy --strict, step 2y&#58; the next three modules, one per-module section each (issue 40; about 360… | done | M6-05.1.13 | implementer |  |
| M6-05.1.15 | mypy --strict, step 2z&#58; the next three modules, one per-module section each (issue 40; about 390… | done | M6-05.1.14 | implementer |  |
| M6-05.1.16 | mypy --strict, step 2za&#58; the next three modules, one per-module section each (issue 40; about 41… | done | M6-05.1.15 | implementer |  |
| M6-05.1.17 | mypy --strict, step 2zb&#58; the next three modules, one per-module section each (issue 40; about 43… | done | M6-05.1.16 | implementer |  |
| M6-05.1.18 | mypy --strict, step 2zc&#58; the next three modules, one per-module section each (issue 40; about 30… | done | M6-05.1.17 | implementer |  |
| M6-05.1.19 | mypy --strict, step 2zd&#58; the next three modules, one per-module section each (issue 40; about 47… | done | M6-05.1.18 | implementer |  |
| M6-05.1.20 | mypy --strict, step 2ze&#58; the next three modules, one per-module section each (issue 40; about 49… | done | M6-05.1.19 | implementer |  |
| M6-05.1.21 | mypy --strict, step 2zf&#58; the next three modules, one per-module section each (issue 40; about 51… | done | M6-05.1.20 | implementer |  |
| M6-05.1.22 | mypy --strict, step 2zg&#58; the next three modules, one per-module section each (issue 40; about 57… | done | M6-05.1.21 | implementer |  |
| M6-05.1.23 | mypy --strict, step 2zh&#58; startup_measure (issue 40; 194 errors) | done | M6-05.1.22 | implementer |  |
| M6-05.1.24 | mypy --strict, step 2zi&#58; test_check_play_internal and test_coverage_impact, one per-module secti… | done | M6-05.1.23 | implementer |  |
| M6-05.1.25 | mypy --strict, step 2zj&#58; test_play_ci_green and check_java_api_level, one per-module section each… | done | M6-05.1.24 | implementer |  |
| M6-05.1.26 | mypy --strict, step 2zk&#58; agent_metrics and test_prepush_scope, one per-module section each (issu… | done | M6-05.1.25 | implementer |  |
| M6-05.1.27 | mypy --strict, step 2zl&#58; check_build_guards and orch_wake, one per-module section each (issue 40… | done | M6-05.1.26 | implementer |  |
| M6-05.1.28 | mypy --strict, step 2zm&#58; test_screenshots and hooks/test_stop_verify_guard, one per-module secti… | done | M6-05.1.27 | implementer |  |
| M6-05.1.29 | mypy --strict, step 2zn&#58; test_check_java_api_level and test_release_launch, one per-module sectio… | done | M6-05.1.28 | implementer |  |
| M6-05.1.30 | mypy --strict, step 2zo&#58; test_session_sweep_post and test_handover_check, one per-module section… | done | M6-05.1.29 | implementer |  |
| M6-05.1.31 | mypy --strict, step 2zp&#58; test_session_sweep_post and test_firebase_ts, one per-module section ea… | done | M6-05.1.30 | implementer |  |
| M6-05.1.32 | mypy --strict, step 2zq&#58; test_startup_measure and test_session_sweep_script, one per-module sec… | done | M6-05.1.31 | implementer |  |
| M6-05.1.33 | mypy --strict, step 2zr&#58; test_session_sweep_script and test_pr_next, one per-module section each… | done | M6-05.1.32 | implementer |  |
| M6-05.1.34 | mypy --strict, step 2zs&#58; test_pr_next, its own per-module section (issue 40; about 330 errors) | done | M6-05.1.33 | implementer |  |
| M6-05.1.35 | mypy --strict, step 2zt&#58; test_collab_inbox, its own per-module section (issue 40; about 340 erro… | ready | M6-05.1.34 | implementer |  |
| M6-05.19 | ruff format, chunk 19&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issu… | done | M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1.1.1.1.1 | implementer |  |
| M6-05.20 | ruff format, chunk 20&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issu… | done | M6-05.19 | implementer |  |
| M6-05.21 | ruff format, chunk 21&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issu… | done | M6-05.20 | implementer |  |
| M6-05.22 | ruff format, chunk 22&#58; the smallest still-unformatted files by a fresh whole-tree ranking (issu… | dropped | M6-05.21 | implementer |  |
| M6-03 | Play internal workflow&#58; each merge to main uploads an upload-key-signed AAB (version code = run… | done | M6-01, M6-02, M6-05 | implementer |  |
| M6-FU | Follow-up burn-down for M6 | blocked | M6-01, M6-02, M6-06, M6-05, M6-05.1, M6-05.1.1, M6-05.1.1.1, M6-05.1.1.1.1, M6-05.1.1.1.1.1, M6-05.1.1.1.1.1.1, M6-05.1.1.1.1.1.1.1, M6-05.1.1.1.1.1.1.1.1, M6-05.1.1.1.1.1.1.1.1.2, M6-05.1.1.1.1.1.1.1.1.2.1, M6-05.1.1.1.1.1.1.1.1.2.1.1, M6-05.1.1.1.1.1.1.1.1.2.1.1.1, M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1, M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1, M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1, M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1.1, M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1.1.1, M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1.1.1.1, M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1.1.1.1.1, M6-05.1.1.1.1.1.1.1.1.1, M6-05.1.1.3, M6-05.1.1.4, M6-05.1.1.4.1, M6-05.1.1.5, M6-05.1.1.6, M6-05.1.1.2, M6-05.1.2, M6-05.1.2.1, M6-05.1.2.2, M6-05.1.2.2.1, M6-05.1.2.2.1.1, M6-05.1.2.2.1.1.1, M6-05.1.2.2.1.1.1.1, M6-05.1.2.2.1.1.1.1.1, M6-05.1.2.2.1.1.1.1.1.1, M6-05.1.2.2.1.1.1.1.1.1.1, M6-05.1.2.2.1.1.1.1.1.1.1.1, M6-05.1.2.2.1.1.1.1.1.1.1.1.1, M6-05.1.2.2.1.1.1.1.1.1.1.1.1.1, M6-05.1.2.2.1.1.1.1.1.1.1.1.1.1.1, M6-05.1.2.2.2, M6-05.1.2.2.3, M6-05.1.2.2.4, M6-05.1.3, M6-05.1.4, M6-05.1.5, M6-05.1.6, M6-05.1.7, M6-05.1.8, M6-05.1.9, M6-05.1.10, M6-05.1.11, M6-05.1.12, M6-05.1.13, M6-05.1.14, M6-05.1.15, M6-05.1.16, M6-05.1.17, M6-05.1.18, M6-05.1.19, M6-05.1.20, M6-05.1.21, M6-05.1.22, M6-05.1.23, M6-05.1.24, M6-05.1.25, M6-05.1.26, M6-05.1.27, M6-05.1.28, M6-05.1.29, M6-05.1.30, M6-05.1.31, M6-05.1.32, M6-05.1.33, M6-05.1.34, M6-05.1.35, M6-05.19, M6-05.20, M6-05.21, M6-05.22, M6-03 | implementer |  |

### Open tasks and what blocks them

An arrow points from what a task waits on to the task. Dashed grey boxes are outside this milestone.

```mermaid
flowchart LR
    n0["M6-05.1.1.5 ruff format scripts/test_check_pit_con… (parked)"]:::parked
    n1["M6-05.1.1.6 ruff format scripts/test_check_build_g… (parked)"]:::parked
    n2["M6-05.1.35 mypy --strict, step 2zt: test_collab_i… (ready)"]:::ready
    n3["M6-FU Follow-up burn-down for M6 (blocked)"]:::blocked
    n2 --> n3
    classDef ready fill:#dafbe1,stroke:#1a7f37,color:#1f2328
    classDef progress fill:#ddf4ff,stroke:#0969da,color:#1f2328
    classDef blocked fill:#fff8c5,stroke:#9a6700,color:#1f2328
    classDef owner fill:#ffebe9,stroke:#cf222e,color:#1f2328,stroke-dasharray:4 3
    classDef parked fill:#f6f8fa,stroke:#59636e,color:#1f2328,stroke-dasharray:1 3
    classDef ext fill:#eaeef2,stroke:#59636e,color:#1f2328,stroke-dasharray:2 2
```

## MO Owner backlog

Owner to-dos and the agent tasks waiting on them, kept out of the feature milestones so those can finish.

**Progress:** 28/38 done (73%), 10 open.

### Tasks

| Task | Title | Status | Depends on | Who | PR |
|---|---|---|---|---|---|
| MO-O10 | Create the Play upload key (owner-held, never committed) and add it to the play-internal environ… | done | none | owner |  |
| MO-O12 | Play upload service account with testing-track release rights only, reached from CI by Workload … | done | MO-O11, MO-O14, M1-O19 | owner |  |
| MO-O13 | Register the Play app signing key's SHA-1/SHA-256 in Firebase and App Check; post the SHA-256 for a… | done | MO-O11 | owner |  |
| MO-O17 | API keys, step 1&#58; record both Firebase keys' settings and 30-day traffic per API, and which key th… | done | MO-O11 | owner |  |
| MO-O19 | API keys, step 3&#58; restrict the Android key to dk.bjarkebjarke.tally and the three Play signing SHA-… | dropped | MO-O18, M1-217 | owner |  |
| MO-05 | Release build&#58; Google sign-in returns no session in the Play build | done | MO-O16 | implementer |  |
| MO-O11 | Create the app in Play Console with Play App Signing on; upload the first AAB by hand to the inter… | done | M6-O5, MO-O10, M6-03 | owner |  |
| MO-O14 | Play Console declarations for an internal release&#58; privacy policy link, data safety, content rating… | done | MO-O11 | owner |  |
| MO-O16 | Read why Google sign-in stops on the Play build&#58; logcat status and the installed APK's signing cer… | done | none | owner |  |
| MO-02 | assetlinks.json under site/.well-known/ with the Play app signing key's SHA-256, replacing the a… | done | M1-20.4, MO-O13 | implementer |  |
| MO-O1 | Enable the Play Integrity API for the Firebase project in the Google Cloud console | done | M1-O1, M1-26 | owner |  |
| MO-O2 | Approve the privacy text (OQ-30) before anyone but the owner installs the app | done | M1-28, M1-150, MO-01, M2-37 | owner |  |
| MO-O3 | Check once in the real project what the email and password emulator tests recorded (M1-121) | owner to-do | M1-O1, M1-121, M1-129, M1-17 | owner |  |
| MO-O4 | Check once in the real project, with Google sign-in on, what the Google emulator tests recorded … | owner to-do | M3-O1, M3-O2, M1-153, M1-154, M1-130 | owner |  |
| MO-O5 | Check once with a real Google sign-in which fields the Firebase Auth record keeps (privacy Q5) | owner to-do | M1-O1, M3-O2, M3-O1, M1-66, M1-16, M1-153, M1-154 | owner |  |
| MO-O6 | Create the GitHub release key; register its SHA-1/SHA-256 in Firebase, App Check and assetlinks.json | dropped | M1-O1 | owner |  |
| MO-O7 | Register a free limited-distribution Android developer account when available in Denmark | dropped | none | owner |  |
| MO-O8 | Register App Check (Play Integrity, device integrity only) with the first release key; watch met… | done | MO-O13, MO-O1 | owner |  |
| MO-O9 | Adopt Git LFS for screenshot goldens (deferred&#58; only when the revisit trigger fires) | owner to-do | none | owner |  |
| MO-01 | Privacy text&#58; replace the MO-O5 to-confirm marker in section 2 (en and da) with what the real … | blocked | MO-O5 | implementer |  |
| MO-03 | assetlinks.json also lists the GitHub release key's SHA-256 | dropped | MO-02 | implementer |  |
| MO-04 | Privacy text&#58; a section for users aged 13 to 17 (Play target age 13+) | done | none | implementer |  |
| MO-04.1 | Privacy text&#58; section 10 says Tally is for adults (18+), approved words, header and footer (en and… | done | MO-04, MO-O15 | implementer |  |
| MO-O18 | API keys, step 2&#58; trim the Android key's API restrictions to the nine APIs the app uses plus any … | owner to-do | MO-O17 | owner |  |
| MO-O20 | API keys, step 4&#58; restrict the Browser key to the Auth action pages by HTTP referrer and to Identi… | owner to-do | MO-O17 | owner |  |
| MO-07 | Docs&#58; record the hardened API key settings in M1.md R8 (final API lists, restrictions, skipped st… | blocked | MO-O18, MO-O19, MO-O20 | implementer |  |
| MO-FU | Follow-up burn-down for MO | blocked | MO-05, MO-02, MO-01, MO-03, MO-04, MO-04.1, MO-07, MO-06 | implementer |  |
| MO-O21 | Record in floor.json the version code of the first Play build that writes compat-1 | owner to-do | M2-77 | owner |  |
| MO-O22 | Grant the rules deploy's service account read on Firestore documents, for the minVersionCode chec… | done | M2-78 | owner |  |
| MO-O24 | Approve the pinned-list line of the privacy text (en, da) | done | M2-197.2 | owner |  |
| MO-O25 | Approve the privacy text on the record of unsettled changes (en, da) | done | M2-213.3 | owner |  |
| MO-O35 | Approve the archived-list words of the privacy text (en, da) | done | M2-199.2 | owner |  |
| MO-O15 | Approve section 10 of the privacy text (Tally is for adults, 18+) | done | MO-04 | owner |  |
| MO-O36 | Approve the privacy text on refused changes the phone keeps until they are told of (en, da) | done | M2-213.4.2 | owner |  |
| MO-O26 | Approve the screen and texts of the notice that some lists could not be loaded (M2-269) | done | M2-269 | owner |  |
| MO-06 | Docs&#58; the immutable OIDC subject in MO-O12, M1-O19 and the README | done | MO-O12 | implementer |  |
| MO-O37 | Approve the privacy text on the note of a session that ended by itself (en, da) | done | M2-374.2 | owner |  |
| MO-O38 | Play Console&#58; set the target age to 18 and over | done | MO-04.1 | owner |  |

### Open tasks and what blocks them

An arrow points from what a task waits on to the task. Dashed grey boxes are outside this milestone.

```mermaid
flowchart LR
    n0["MO-O3 Check once in the real project what th… (owner to-do)"]:::owner
    n1["MO-O4 Check once in the real project, with G… (owner to-do)"]:::owner
    n2["MO-O5 Check once with a real Google sign-in … (owner to-do)"]:::owner
    n3["MO-O9 Adopt Git LFS for screenshot goldens (d… (owner to-do)"]:::owner
    n4["MO-01 Privacy text: replace the MO-O5 to-con… (blocked)"]:::blocked
    n5["MO-O18 API keys, step 2: trim the Android key… (owner to-do)"]:::owner
    n6["MO-O20 API keys, step 4: restrict the Browser… (owner to-do)"]:::owner
    n7["MO-07 Docs: record the hardened API key setti… (blocked)"]:::blocked
    n8["MO-FU Follow-up burn-down for MO (blocked)"]:::blocked
    n9["MO-O21 Record in floor.json the version code o… (owner to-do)"]:::owner
    n2 --> n4
    n5 --> n7
    n6 --> n7
    n4 --> n8
    n7 --> n8
    classDef ready fill:#dafbe1,stroke:#1a7f37,color:#1f2328
    classDef progress fill:#ddf4ff,stroke:#0969da,color:#1f2328
    classDef blocked fill:#fff8c5,stroke:#9a6700,color:#1f2328
    classDef owner fill:#ffebe9,stroke:#cf222e,color:#1f2328,stroke-dasharray:4 3
    classDef parked fill:#f6f8fa,stroke:#59636e,color:#1f2328,stroke-dasharray:1 3
    classDef ext fill:#eaeef2,stroke:#59636e,color:#1f2328,stroke-dasharray:2 2
```

## Test coverage

![Test coverage donuts: acceptance lines per milestone, done rows per risk class, system-level coverage](status-tests.svg)

### Acceptance lines by milestone

| Milestone | Traced | Charter-only | Untraced | Name |
|---|---|---|---|---|
| M1 | 73 | 6 | 0 | Accounts and households |
| M2 | 140 | 0 | 10 | Inventory lists |
| M3 | 37 | 0 | 0 | Undo, redo and a log of changes |
| M4 | 2 | 0 | 20 | Packing lists and trips |

### Done rows by risk class

| Class | Covered | Not covered |
|---|---|---|
| Class A | 190 | 39 |
| Class B | 160 | 17 |
| Class C | 120 | 156 |

Apart, in no slice: 474 done rows without a class, 25 docs-only rows.

### System level

| Story area | System test | Stories |
|---|---|---|
| START | yes | 1 |
| AUTH | yes | 12 |
| HH | no | 6 |
| LIST | yes | 8 |
| ITEM | yes | 8 |
| VIS | yes | 4 |
| SYNC | yes | 4 |
| LANG | no | 2 |

| Stories | System level | Only below | Untraced |
|---|---|---|---|
| Stories | 20 | 25 | 3 |

## Blockers

- **owner to-do** [#688](https://github.com/bondo/tally/issues/688): &#91;owner&#93; MO-O5&#58; Check once with a real Google sign-in which fields the Firebase Auth record keep…
- **owner to-do** [#689](https://github.com/bondo/tally/issues/689): &#91;owner&#93; MO-O3&#58; Check once in the real project what the email and password emulator tests reco…
- **owner to-do** [#690](https://github.com/bondo/tally/issues/690): &#91;owner&#93; MO-O4&#58; Check once in the real project, with Google sign-in on, what the Google emulato…
- **owner to-do** [#845](https://github.com/bondo/tally/issues/845): &#91;owner&#93; MO-O18&#58; trim the Android API key's API restrictions
- **owner to-do** [#846](https://github.com/bondo/tally/issues/846): &#91;owner&#93; MO-O20&#58; restrict the Browser API key by referrer and to Identity Toolkit
- **owner to-do** [#1140](https://github.com/bondo/tally/issues/1140): &#91;owner&#93; MO-O21&#58; Record the version code of the first Play build that writes compat-1 in floor.j…
- **owner to-do** [#1183](https://github.com/bondo/tally/issues/1183): &#91;owner&#93; M2-O2&#58; Write the R10 device notes for M2
- **owner to-do** [#1211](https://github.com/bondo/tally/issues/1211): &#91;owner&#93; M2-O4&#58; Try two-step verification on your phone with the real app
- **owner to-do** [#1907](https://github.com/bondo/tally/issues/1907): &#91;owner&#93; M2-O9&#58; Put JDK 25 on PATH in the setup script of the agent environments
- **PR to merge** [#1976](https://github.com/bondo/tally/issues/1976): M2-412.4&#58; the proposed marks of the waiting icon and the Offline bar go (docs)
- **task** M2-49: waits on M2-O4
- **task** M2-38: waits on M2-49
- **task** M2-39: waits on M2-38, M2-49
- **task** M2-FU: waits on M2-78.1, M2-49, M2-38 +19
- **task** M2-382.8.3: waits on M2-382.8.2
- **task** M2-382.9: waits on M2-382.8
- **task** M2-127.4: waits on M2-127.1, M2-382.8.3
- **task** M2-127.9: waits on M2-O9
- **task** M2-128.4.2.2.8: waits on M2-128.4.2.2.2
