#!/usr/bin/env bash
# One entrypoint, same steps as CI. Quiet: one line per step, details only on failure.
# Usage: scripts/verify.sh [--fast]   (--fast skips unit tests and coverage)
set -uo pipefail
# M1-162: <git dir>/tally-verify-<pid>.running names this run while it lives, so the Stop hook (scripts/hooks/stop_verify_guard.py)
# keeps its session from ending the turn. A SIGKILL leaves a marker with a dead pid.
# Issues 486 and 489: HUP, INT and TERM are trapped first, before the `cd`, the git directory and the clock read, so no startup window
# is untrapped (an untrapped signal that lands as a foreground child exits normally counts as handled, and the run goes on). Nothing
# after the traps is a command substitution (R2-01), and every external command runs through `verify_run` or as a step: in the
# background under `wait`, which a trapped signal ends at once, also one the command never got. In the foreground, bash 5.2 acts on a
# SIGINT that landed during the child only when it reaps it, so one landing after the child's cleanup is lost (jobs.c). The trap waits
# for the marker's in-flight rename and removes the marker, sends the signal to every process below this run (one `ps` snapshot: a
# step's whole tree, no process outside the run, such as a pipeline peer in its process group), then re-raises it, so the caller sees
# the run die from it. A step that already got the signal from the group gets it once more.
VERIFY_MARKER=
LOG_DIR=
verify_mv_pid=
verify_on_signal() {
  local table pid ppid below=" $$ " grew=1 kids=()
  [ -z "$verify_mv_pid" ] || wait "$verify_mv_pid" 2>/dev/null  # an in-flight rename finishes first, so the rm below is last
  [ -z "$VERIFY_MARKER" ] || rm -f "$VERIFY_MARKER" "$VERIFY_MARKER.tmp"
  [ -z "$LOG_DIR" ] || rm -f "$LOG_DIR/git-dir.$$" "$LOG_DIR/clock.$$"
  trap - EXIT HUP INT TERM
  table=$(ps -A -o pid= -o ppid=)
  while [ "$grew" = 1 ]; do
    grew=0
    while read -r pid ppid; do
      case "$below" in *" $pid "*) ;; *" $ppid "*) below="$below$pid "; kids+=("$pid"); grew=1 ;; esac
    done <<<"$table"
  done
  [ "${#kids[@]}" = 0 ] || kill -s "$1" "${kids[@]}" 2>/dev/null
  kill -s "$1" "$$"
}
trap '[ -z "$VERIFY_MARKER" ] || rm -f "$VERIFY_MARKER" "$VERIFY_MARKER.tmp"; [ -z "$LOG_DIR" ] || rm -f "$LOG_DIR/git-dir.$$" "$LOG_DIR/clock.$$"' EXIT
trap 'verify_on_signal HUP' HUP
trap 'verify_on_signal INT' INT
trap 'verify_on_signal TERM' TERM

# An external command in the background under `wait` (see above); the subshell restores SIGINT and SIGQUIT, which an async command
# ignores. Its stdin is /dev/null (no job control): redirect at the call (`verify_run cmd >file`), do not pipe into it.
verify_run() {
  ( trap - INT QUIT; exec "$@" ) &
  wait $!
}

if [[ $0 == */* ]]; then cd -P "${0%/*}/.." || exit 1; else cd -P .. || exit 1; fi
LOG_DIR="${TMPDIR:-/tmp}/tally-verify"
verify_run mkdir -p "$LOG_DIR"
if verify_run git rev-parse --absolute-git-dir >"$LOG_DIR/git-dir.$$" 2>/dev/null && read -r verify_git_dir <"$LOG_DIR/git-dir.$$"; then
  verify_run rm -f "$LOG_DIR/git-dir.$$"
  # The clock is read like the git directory, and with `date +%s`, not printf's `%(%s)T` (bash 4.2; macOS has 3.2): R1-06. 0 if it fails.
  verify_started=0
  verify_run date +%s >"$LOG_DIR/clock.$$" 2>/dev/null && read -r verify_started <"$LOG_DIR/clock.$$"
  verify_run rm -f "$LOG_DIR/clock.$$"
  VERIFY_MARKER="$verify_git_dir/tally-verify-$$.running"
  printf 'pid=%s\nsession=%s\nroot=%s\nstarted=%s\n' "$$" "${CLAUDE_CODE_SESSION_ID:-}" "$PWD" "$verify_started" >"$VERIFY_MARKER.tmp" &&
    {
      ( trap - INT QUIT; exec mv -f "$VERIFY_MARKER.tmp" "$VERIFY_MARKER" ) &
      verify_mv_pid=$!
      wait "$verify_mv_pid"
      verify_mv_pid=
    }
else
  verify_run rm -f "$LOG_DIR/git-dir.$$"
fi

FAST=0
SKIPPED=0
[ "${1:-}" = "--fast" ] && FAST=1
fail=0
slow_skip=" "

# step-runner:begin
# M1-167: a step is launched (in the background; its log and its own duration go to files) and joined (its one line, the details of a
# failure, `fail`) as two calls; `step` is both at once. The slow steps that touch neither Gradle nor the working tree are launched
# early, run beside the foreground steps, and are joined just before the summary, in one fixed order. No command substitution (R2-01).
step_launch() {
  local name="$1"; shift
  case "$slow_skip" in *" $name "*) return 0 ;; esac  # M1-173: a scoped-out slow step; the slow-scope block below says so once
  local log="$LOG_DIR/${name// /_}.log"
  local start=$SECONDS
  : >"$log.time"  # no status yet (an empty file reads as a FAIL, as a missing one does)
  # In the background so a trapped signal need not wait for it (see issue 486 above); an async command would ignore SIGINT and
  # SIGQUIT, so the subshell restores them, and Ctrl-C reaches the step as it would in the foreground. Its stdin is /dev/null.
  ( trap - INT QUIT; "$@"; st=$?; echo "$st $((SECONDS - start))" >"$log.time"; exit "$st" ) >"$log" 2>&1 &
  printf -v "step_pid_${name//[^A-Za-z0-9]/_}" %s "$!"
}

step_join() {
  local name="$1"
  local log="$LOG_DIR/${name// /_}.log"
  local pid="step_pid_${name//[^A-Za-z0-9]/_}"
  local st='' secs=0 verdict=ok
  [ -n "${!pid:-}" ] || return 0  # never launched: skipped by the scope, or not a step
  # The verdict is the step's own status, recorded by its subshell: after minutes, `wait <pid>` can return the status of a later child
  # that got the same pid (R1-01). `wait` only reaps; a missing or unreadable status file (a step killed before it wrote one) is a FAIL.
  wait "${!pid}" 2>/dev/null
  read -r st secs <"$log.time" 2>/dev/null
  secs=${secs:-0}
  [ "$st" = 0 ] || verdict=FAIL
  printf '%-5s %-22s %3ss\n' "$verdict" "$name" "$secs"
  if [ "$verdict" = FAIL ]; then
    verify_run grep -v '^Picked up' "$log" >"$log.f"
    verify_run grep -E '^guard|FAILED|Error|error:|warning:|Violation|\* What went wrong|^e: |^> ' "$log.f" >"$log.g" || verify_run tail -25 "$log.f" >"$log.g"
    verify_run head -25 "$log.g"
    echo "      full log: $log"
    fail=1
  fi
  printf -v "$pid" %s ""
}

step() { step_launch "$@"; step_join "$1"; }
# step-runner:end

gradle() { ./gradlew -q --console=plain "$@"; }

# M1-173 (owner decision 7337055374): the slow hook-tests and firebase-rules steps run only when the change since the
# merge base with origin/main touches one of their inputs (scripts/ci_scope.py local-steps prints `skip <steps>` or `run`); anything but a
# clean `skip` runs both. CI never goes through verify.sh: main runs every step, and a PR skips the hook tests by the same list (M2-207.1).
slow_scope=
verify_run python3 -I scripts/ci_scope.py local-steps >"$LOG_DIR/ci-steps.out" 2>/dev/null && read -r slow_scope <"$LOG_DIR/ci-steps.out"
slow_names=
case "$slow_scope" in
  "skip "*)
    for slow_name in hook-tests firebase-rules; do
      case " ${slow_scope#skip} " in *" $slow_name "*) slow_skip="$slow_skip$slow_name "; slow_names="${slow_names:+$slow_names, }$slow_name" ;; esac
    done ;;
esac
if [ -n "$slow_names" ]; then
  echo "skip  $slow_names (nothing they read changed since the merge base with origin/main; scripts/ci_scope.py)"; SKIPPED=1
fi
step guards ./scripts/guards.sh
# M1-167: hook-tests runs beside everything below; firebase-rules too, once the firebase steps are through. They
# take no Gradle lock and read nothing Gradle writes (hook-tests: the hook scripts; firebase-rules: the Firestore emulator and jest,
# node only). Both are joined just before the summary, in this order.
step_launch hook-tests python3 -I scripts/hooks/run_hook_tests.py --jobs 4
# The steps that install into, or write files in, firebase/ (npm ci, also inside the live Nix shell hook; the fixtures of firebase-ts-tests)
# cannot overlap firebase-rules, whose jest reads node_modules and every file in firebase/. They run first, in the foreground.
step firebase-install bash -c 'cd firebase && npm ci --ignore-scripts --silent'
step firebase-typecheck bash -c 'cd firebase && npm run typecheck --silent'
step firebase-lint bash -c 'cd firebase && npm run lint --silent'
step firebase-format bash -c 'cd firebase && npm run format:check --silent'
step firebase-ts-tests python3 -I scripts/test_firebase_ts.py
# M1-96: the live Nix check needs nix; the CI firebase-tooling job always runs it, so a workstation without nix says so instead of failing.
if command -v nix >/dev/null 2>&1; then
  step nix-shell-live python3 -I scripts/check_nix_shell.py --live
else
  echo "skip  nix-shell-live (nix is not installed; the CI firebase-tooling job runs it)"; SKIPPED=1
fi
if [ "${SKIP_FIREBASE:-0}" = 1 ]; then
  echo "skip  firebase-rules (SKIP_FIREBASE=1)"; SKIPPED=1
else
  step_launch firebase-rules bash -c 'cd firebase && npm test --silent'
fi
step ci-scope-tests python3 -I scripts/test_ci_scope.py
step verify-steps-tests python3 -I scripts/test_verify_steps.py
# Issue 216 (owner decision 7003898899): the slow Gradle gate self-tests run only when one of their inputs changed since the
# merge base with origin/main; anything but a clean `skip` from scripts/ci_scope.py runs them. CI on main always runs them.
gate_exclude=()
gate_scope=
verify_run python3 -I scripts/ci_scope.py local-scope >"$LOG_DIR/ci-scope.out" 2>/dev/null && IFS= read -r -d '' gate_scope <"$LOG_DIR/ci-scope.out"
if [ "${gate_scope%$'\n'}" = skip ]; then
  echo "skip  warnings-gate-tests, jdk-release-gate-tests, java-api-level-gate-tests, google-services-release-gate-tests, test-settings-gate-tests, spotless-gate-tests, release-build-gate-tests, testLicenseeGate (no gate input changed since the merge base with origin/main; scripts/ci_scope.py)"
  SKIPPED=1
  gate_exclude=(-x testLicenseeGate)
else
  step warnings-gate-tests python3 -I scripts/test_warnings_gate.py
  step jdk-release-gate-tests python3 -I scripts/test_jdk_release_gate.py
  step java-api-level-gate-tests python3 -I scripts/test_java_api_level_gate.py
  step google-services-release-gate-tests python3 -I scripts/test_google_services_release_gate.py
  step test-settings-gate-tests python3 -I scripts/test_test_settings_gate.py
  step spotless-gate-tests python3 -I scripts/test_spotless_gate.py
  step release-build-gate-tests python3 -I scripts/test_release_build_gate.py
fi
step java-api-level-tests python3 -I scripts/test_check_java_api_level.py
step pit-config-tests python3 -I scripts/test_check_pit_config.py
step pit-config python3 -I scripts/check_pit_config.py
step yaml-load-tests python3 -I scripts/test_yaml_load.py
step tasks-tests python3 -I scripts/test_tasks.py
step state-body-tests python3 -I scripts/test_state_body.py
step usage-gate-tests python3 -I scripts/test_usage_gate.py
step issue-forms-tests python3 -I scripts/test_issue_forms.py
step issue-forms python3 -I scripts/issue_forms.py
step collab-inbox-tests python3 -I scripts/test_collab_inbox.py
step orch-wake-tests python3 -I scripts/test_orch_wake.py
step accident-check-tests python3 -I scripts/test_accident_check.py
step spawn-msg-tests python3 -I scripts/test_spawn_msg.py
step round-rows-tests python3 -I scripts/test_round_rows.py
step handover-check-tests python3 -I scripts/test_handover_check.py
step findings-tests python3 -I scripts/test_findings.py
step defer-tests python3 -I scripts/test_defer.py
step gh-pages-tests python3 -I scripts/test_gh_pages.py
step pipeline-e2e-tests python3 -I scripts/test_pipeline_e2e.py
step approve-facts-tests python3 -I scripts/test_approve_facts.py
step exempt-kinds-tests python3 -I scripts/test_exempt_kinds.py
step format-same-tree-tests python3 -I scripts/test_format_same_tree.py
step approver-rules-tests python3 -I scripts/test_approver_rules.py
step pr-size-tests python3 -I scripts/test_pr_size.py
step pr-next-tests python3 -I scripts/test_pr_next.py
step pr-overlap-tests python3 -I scripts/test_pr_overlap.py
step review-block-tests python3 -I scripts/test_review_block.py
step session-sweep-tests python3 -I scripts/test_session_sweep.py
step session-sweep-script-tests python3 -I scripts/test_session_sweep_script.py
step session-sweep-post-tests python3 -I scripts/test_session_sweep_post.py
step session-sweep-plan-tests python3 -I scripts/test_session_sweep_plan.py
step session-sweep-collect-tests python3 -I scripts/test_session_sweep_collect.py
step orch-delegation-tests python3 -I scripts/test_orch_delegation.py
step agent-definition-tests python3 -I scripts/test_agent_definitions.py
step orchestrator-skill-tests python3 -I scripts/test_orchestrator_skill.py
step orchestrator-skill python3 -I scripts/orchestrator_skill.py
step repo-slug-tests python3 -I scripts/test_repo_slug.py
step merge-ready-tests python3 -I scripts/test_merge_ready.py
step status-visual-tests python3 -I scripts/test_status_visual.py
step status-page-tests python3 -I scripts/test_status_page.py
step status-publish-tests python3 -I scripts/test_status_publish.py
step status-graph-tests python3 -I scripts/test_status_graph.py
step status-workflow-tests python3 -I scripts/test_status_workflow.py
step rules-readback-tests python3 -I scripts/test_rules_readback.py
step min-version-check-tests python3 -I scripts/test_min_version_check.py
step play-upload-tests python3 -I scripts/test_play_upload.py
step rules-deploy-tests python3 -I scripts/test_rules_deploy.py
step rules-deploy python3 -I scripts/check_rules_deploy.py
step play-gate-tests python3 -I scripts/test_play_gate.py
step play-ci-green-tests python3 -I scripts/test_play_ci_green.py
step play-internal-tests python3 -I scripts/test_check_play_internal.py
step play-internal python3 -I scripts/check_play_internal.py
step build-site-tests python3 -I scripts/test_build_site.py
step pages-deploy-tests python3 -I scripts/test_pages_deploy.py
step pages-deploy python3 -I scripts/check_pages_deploy.py
step prompt-labels-tests python3 -I scripts/test_check_prompt_labels.py
step prompt-labels python3 -I scripts/check_prompt_labels.py
step tasks-validate python3 -I scripts/tasks.py validate
# M2-303.1: a passing step hides the warning that docs/tasks.toml is near the size guard, so show it (a failing validate prints only its errors).
tasks_status=
read -r tasks_status _ <"$LOG_DIR/tasks-validate.log.time"
if [ "$tasks_status" = 0 ] && verify_run grep '^warning: ' "$LOG_DIR/tasks-validate.log" >"$LOG_DIR/tasks-warnings.out"; then
  while IFS= read -r tasks_warning; do echo "      $tasks_warning"; done <"$LOG_DIR/tasks-warnings.out"
fi
step process-docs-tests python3 -I scripts/test_process_docs.py
step moved-rows-tests python3 -I scripts/test_moved_rows.py
step metrics-tests python3 -I scripts/test_agent_metrics.py
step metrics-check python3 -I scripts/agent_metrics.py --check
step docs-check-tests python3 -I scripts/test_docs_check.py
step docs-check python3 -I scripts/docs_check.py
step trace-tests python3 -I scripts/test_trace_check.py
step trace python3 -I scripts/trace_check.py check
step coverage-model-tests python3 -I scripts/test_coverage_model.py
step coverage-model python3 -I scripts/coverage_model.py
step design-tokens-tests python3 -I scripts/test_design_tokens.py
step design-tokens python3 -I scripts/design_tokens.py
step wireframes-safety-tests python3 -I scripts/test_wireframes_safety.py
step wireframes-safety python3 -I scripts/wireframes_safety.py
step gradle-repos-tests python3 -I scripts/test_check_gradle_repos.py
step gradle-repos python3 -I scripts/check_gradle_repos.py
step test-results-gate-tests python3 -I scripts/test_check_test_results.py
step coverage-impact-tests python3 -I scripts/test_coverage_impact.py
step failing-tests-tests python3 -I scripts/test_failing_tests.py
step emulator-retries-tests python3 -I scripts/test_emulator_retries.py
step screenshots-tests python3 -I scripts/test_screenshots.py
step screenshots-wiring python3 -I scripts/check_screenshots.py
step ui-emulators-tests python3 -I scripts/test_check_ui_emulators.py
step ui-emulators python3 -I scripts/check_ui_emulators.py
step ui-halves-tests python3 -I scripts/test_ui_halves.py
step emulator-wifi-tests python3 -I scripts/test_emulator_wifi_off.py
step emulator-jdk-tests python3 -I scripts/test_check_emulator_jdk.py
step emulator-jdk python3 -I scripts/check_emulator_jdk.py
step startup-measure-tests python3 -I scripts/test_startup_measure.py
step startup-measure-sets-tests python3 -I scripts/test_startup_measure_sets.py
step startup-measure-prtt-tests python3 -I scripts/test_startup_measure_prtt.py
step startup-measure-phone-tests python3 -I scripts/test_startup_measure_phone.py
step startup-upgrade-tests python3 -I scripts/test_startup_upgrade.py
step frame-budget-tests python3 -I scripts/test_frame_budget.py
step startup-workflow-tests python3 -I scripts/test_check_startup_workflow.py
step startup-workflow python3 -I scripts/check_startup_workflow.py
step repeat-tests-tests python3 -I scripts/test_repeat_tests.py
step repeat-workflow-tests python3 -I scripts/test_check_repeat_workflow.py
step repeat-workflow python3 -I scripts/check_repeat_workflow.py
step release-launch-tests python3 -I scripts/test_release_launch.py
step release-smoke-tests python3 -I scripts/test_check_release_smoke.py
step release-smoke python3 -I scripts/check_release_smoke.py
step gitignore-secrets-tests python3 -I scripts/test_gitignore_secrets.py
step wrapper-checksum-tests python3 -I scripts/test_check_gradle_wrapper.py
step wrapper-checksum python3 -I scripts/check_gradle_wrapper.py
step dependency-floors-tests python3 -I scripts/test_dependency_floors.py
step dependency-floors python3 -I scripts/dependency_floors.py
step ci-hardening-tests python3 -I scripts/test_check_ci_hardening.py
step ci-hardening python3 -I scripts/check_ci_hardening.py
step dependency-submission-tests python3 -I scripts/test_check_dependency_submission.py
step dependency-submission python3 -I scripts/check_dependency_submission.py
step nix-shell-tests python3 -I scripts/test_check_nix_shell.py
step nix-shell python3 -I scripts/check_nix_shell.py
step build-guards-tests python3 -I scripts/test_check_build_guards.py
step build-guards python3 -I scripts/check_build_guards.py
step python-lint-tests python3 -I scripts/test_lint_python.py
step ruff-format-tests python3 -I scripts/test_ruff_format.py
step python-lint ./scripts/lint_python.sh
step workflow-lint-tests python3 -I scripts/test_lint_workflows.py
# the online pin check, scripts/check_action_pins.py (needs the network), runs in CI only
step action-pins-tests python3 -I scripts/test_check_action_pins.py
step workflow-lint ./scripts/lint_workflows.sh
step spotless gradle spotlessCheck
step detekt gradle detekt :core:domain:detektMain :core:domain:detektTest :core:testing:detektMain :core:testing:detektTest ${gate_exclude[@]+"${gate_exclude[@]}"}
step lint gradle :app:lintDebug
step java-api-level gradle checkJavaApiLevel
if [ "$FAST" = 0 ]; then
  step unit-tests gradle testDebugUnitTest :core:domain:test
  step coverage gradle koverVerify -x :core:domain:pitest
  step coverage-xml gradle koverXmlReport
  step coverage-impact python3 -I scripts/coverage_impact.py --xml build/reports/kover/report.xml --base origin/main
  # M1-07: the step passes with uncovered changed lines (koverVerify is the gate); show them, and the files with no coverage data (an exception to "details only on failure").
  if verify_run grep -qE 'uncovered changed lines|no coverage data' "$LOG_DIR/coverage-impact.log" 2>/dev/null; then
    cov_n=0
    while IFS= read -r cov_line; do
      cov_n=$((cov_n + 1))
      [ "$cov_n" -le 12 ] || { echo "      ... more in $LOG_DIR/coverage-impact.log"; break; }
      echo "      $cov_line"
    done <"$LOG_DIR/coverage-impact.log"
  fi
  step pit-task-tests python3 -I scripts/test_pit_task.py
  step mutation gradle :core:domain:pitest
  step screenshots ./scripts/screenshots.sh verify
else
  echo "skip  unit-tests, coverage, coverage-impact, mutation, screenshots (--fast)"; SKIPPED=1
fi
step build gradle :app:assembleDebug :app:assembleDebugAndroidTest :core:data:assembleDebugAndroidTest :processdeath:assembleBenchmark
rules_ran="${step_pid_firebase_rules:-}"  # empty when skipped; step_join clears it. A skipped step leaves an earlier run's log.
# M1-167: the steps launched after guards report here, in the order they were launched.
step_join hook-tests
step_join firebase-rules
# M2-183.1: a passing step hides the fuzz mutants' case numbers that are out of date (time only; firebase/test/fuzz-known.ts), so
# show them. The three mutant files print a report each: one head line, at most 12 numbers of them all, one renew command.
if [ -n "$rules_ran" ] && verify_run grep -q "^These mutants' numbers " "$LOG_DIR/firebase-rules.log" 2>/dev/null; then
  stale_in=0 stale_n=0 stale_renew=
  while IFS= read -r stale_line; do
    case "$stale_line" in
      "These mutants' numbers "*) [ "$stale_n" != 0 ] || echo "      $stale_line"; stale_in=1 ;;
      "Renew them with: "*) stale_renew="$stale_line"; stale_in=0 ;;
      "  "*)
        if [ "$stale_in" = 1 ]; then
          stale_n=$((stale_n + 1))
          [ "$stale_n" -gt 12 ] || echo "      $stale_line"
        fi ;;
      *) stale_in=0 ;;
    esac
  done <"$LOG_DIR/firebase-rules.log"
  [ "$stale_n" -le 12 ] || echo "        ... $((stale_n - 12)) more in $LOG_DIR/firebase-rules.log"
  [ -z "$stale_renew" ] || echo "      $stale_renew"
fi

summary="verify: all steps passed"
[ "$SKIPPED" = 1 ] && summary="$summary (some skipped)"
[ "$fail" = 0 ] && echo "$summary" || echo "verify: FAILED"
exit "$fail"
