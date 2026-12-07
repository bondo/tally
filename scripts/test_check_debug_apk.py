"""Tests for scripts/check_debug_apk.py, the wiring of the debug APK artifact in ci.yml (M1-63, #15 comment 7081546814).

Run: python3 -I scripts/test_check_debug_apk.py

The check runs on the real files first, then on copies with one defect each, which must each be reported. The APK upload must be one
frozen step that only a push to main runs; a pull request must never publish an APK (it may publish the unit test reports of a failing
run, M1-164: one frozen failure-only step, no secret), and the workflow keeps `contents: read`. M1-153: on a push to main only, the
APK is rebuilt with the real google-services.json and signed with the stable test key; the three secrets are named in those frozen
steps only, each behind a step-level push-to-main `if:`, and an always() step (also push to main only) deletes the files.
"""

import hashlib
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_debug_apk as c  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
CI = ".github/workflows/ci.yml"
VERIFY = "scripts/verify.sh"
README = "README.md"
PUSH_MAIN = "github.event_name == 'push' && github.ref == 'refs/heads/main'"
PINNED_UPLOAD = "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9"
SECRET_NAMES = {"TALLY_TEST_KEYSTORE_B64", "TALLY_TEST_KEYSTORE_PASSWORD", "GOOGLE_SERVICES_JSON"}
CLEANUP_IF = f"always() && {PUSH_MAIN}"
# `apksigner verify --print-certs` output, recorded on 2026-12-02 against a throwaway PKCS12 key (incident 7329212465 on #490): build
# tools 36.0.0 and 36.1.0 print "Signer #1 certificate", 37.0.0 prints one "V<n> Signer:" block per signature scheme.
BUILD_TOOLS_36 = "Signer #1 certificate DN: CN=tally test\nSigner #1 certificate SHA-256 digest: {}\nSigner #1 certificate SHA-1 digest: 58844"
BUILD_TOOLS_37 = "V2 Signer: certificate DN: CN=tally test\nV2 Signer: certificate SHA-256 digest: {}\nV2 Signer: certificate SHA-1 digest: 58844"
BUILD_TOOLS_37_V3 = BUILD_TOOLS_37 + "\nV3 Signer: certificate DN: CN=tally test\nV3 Signer: certificate SHA-256 digest: {}"


def named_secrets(node):
    """The secret names a workflow node's text names (`secrets.NAME`), as a set."""
    return set(re.findall(r"\bsecrets\.([A-Za-z_][A-Za-z0-9_]*)", yaml.safe_dump(node, width=10000)))


def is_upload(step):
    return str(step.get("uses", "")).startswith("actions/upload-artifact@")


class Wiring(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for name in (CI, VERIFY, README):
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, self.root / name)

    def edit_ci(self, change):
        """Load the copied ci.yml, apply `change(workflow)`, write it back, and report the problems."""
        path = self.root / CI
        workflow = yaml.safe_load(path.read_text())
        change(workflow)
        path.write_text(yaml.safe_dump(workflow, sort_keys=False, width=10000))
        return c.problems(self.root)

    def edit_text(self, name, old, new, count=1):
        path = self.root / name
        text = path.read_text()
        self.assertIn(old, text, f"{name} no longer contains {old!r}: update the test")
        path.write_text(text.replace(old, new, count))
        return c.problems(self.root)

    def steps(self, workflow, job="unit"):
        return workflow["jobs"][job]["steps"]

    def upload(self, workflow):
        """The debug APK upload step (the unit job has a second upload, of the test reports of a failing run: see report())."""
        return next(s for s in self.steps(workflow) if is_upload(s) and s["with"]["name"].startswith("tally-debug-"))

    def report(self, workflow):
        return next(s for s in self.steps(workflow) if is_upload(s) and not s["with"]["name"].startswith("tally-debug-"))

    def test_the_repository_wiring_is_complete(self):
        self.assertEqual(c.problems(ROOT), [])

    def test_the_upload_step_is_what_the_owner_asked_for(self):
        # The positive reading of the request: unit job, push to main only, name tally-debug-<short sha>, 30 days, error when no file.
        ci = yaml.safe_load((ROOT / CI).read_text())
        step = self.upload(ci)
        self.assertEqual(step["if"], PUSH_MAIN)
        self.assertEqual(step["uses"], PINNED_UPLOAD)
        self.assertEqual(step["with"]["name"], "tally-debug-${{ steps.sha.outputs.short }}")
        self.assertEqual(step["with"]["retention-days"], 30)
        self.assertEqual(step["with"]["if-no-files-found"], "error")
        self.assertEqual(step["with"]["path"], "app/build/outputs/apk/debug/*.apk")
        self.assertNotIn("pull_request", step["if"])

    def test_the_upload_step_is_one_frozen_mapping(self):
        def drop_if(w):
            del self.upload(w)["if"]

        def set_key(key, value):
            def change(w):
                self.upload(w)[key] = value

            return change

        def set_with(key, value):
            def change(w):
                self.upload(w)["with"][key] = value

            return change

        def drop_with(key):
            def change(w):
                del self.upload(w)["with"][key]

            return change

        def remove(w):
            self.steps(w).remove(self.upload(w))

        def twice(w):
            self.steps(w).append(dict(self.upload(w)))

        mutations = {
            "no if (runs on pull requests too)": drop_if,
            "pull_request only": set_key("if", "github.event_name == 'pull_request'"),
            "any push": set_key("if", "github.event_name == 'push'"),
            "main ref only": set_key("if", "github.ref == 'refs/heads/main'"),
            "push or main": set_key("if", "github.event_name == 'push' || github.ref == 'refs/heads/main'"),
            "always": set_key("if", "always()"),
            "failure": set_key("if", "failure()"),
            "negated pull_request": set_key("if", "github.event_name != 'pull_request'"),
            "another branch": set_key("if", "github.event_name == 'push' && github.ref == 'refs/heads/dev'"),
            "continue-on-error": set_key("continue-on-error", True),
            "unpinned action": set_key("uses", "actions/upload-artifact@v7"),
            "another sha": set_key("uses", "actions/upload-artifact@" + "0" * 40),
            "another action": set_key("uses", "actions/cache@043fb46d1a93c77aae656e7c1c64a875d1fc6a0a"),
            "name without the sha": set_with("name", "tally-debug"),
            "name latest": set_with("name", "tally-debug-latest"),
            "name with the full sha": set_with("name", "tally-debug-${{ github.sha }}"),
            "name renamed": set_with("name", "tally-${{ steps.sha.outputs.short }}"),
            "retention 90": set_with("retention-days", 90),
            "retention 31": set_with("retention-days", 31),
            "retention as text": set_with("retention-days", "30"),
            "no retention (the 90 day default)": drop_with("retention-days"),
            "missing files only warn": set_with("if-no-files-found", "warn"),
            "missing files ignored": set_with("if-no-files-found", "ignore"),
            "no if-no-files-found (warns)": drop_with("if-no-files-found"),
            "path is the whole build dir": set_with("path", "app/build"),
            "path is every apk": set_with("path", "app/build/outputs/apk/**/*.apk"),
            "path is the release apk": set_with("path", "app/build/outputs/apk/release/*.apk"),
            "hidden files included": set_with("include-hidden-files", True),
            "overwrite": set_with("overwrite", True),
            "step removed": remove,
            "two upload steps": twice,
        }
        for name, change in mutations.items():
            with self.subTest(name):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(self.edit_ci(change), [c.UPLOAD_PROBLEM])

    def secret_step(self, workflow, name):
        return next(s for s in self.steps(workflow) if name in named_secrets(s))

    def keys(self, workflow):
        return self.secret_step(workflow, "TALLY_TEST_KEYSTORE_B64")

    def signed(self, workflow):
        return self.secret_step(workflow, "TALLY_TEST_KEYSTORE_PASSWORD")

    def cleanup(self, workflow):
        return next(s for s in self.steps(workflow) if s.get("if") == CLEANUP_IF)

    def test_the_main_push_signing_is_what_the_owner_asked_for(self):
        # M1-153: exactly the three secrets, each named only in a unit step that runs on a push to main; the alias is a literal.
        ci = yaml.safe_load((ROOT / CI).read_text())
        self.assertEqual(named_secrets(ci), SECRET_NAMES)
        steps = [s for s in self.steps(ci) if named_secrets(s)]
        self.assertEqual(len(steps), 2)
        self.assertTrue(all(s["if"] == PUSH_MAIN for s in steps))
        for job, body in ci["jobs"].items():
            if job != "unit":
                self.assertEqual(named_secrets(body), set(), job)
        keys, signed = self.keys(ci), self.signed(ci)
        self.assertEqual(named_secrets(keys), {"TALLY_TEST_KEYSTORE_B64", "GOOGLE_SERVICES_JSON"})
        self.assertIn('base64 -d > "$RUNNER_TEMP/tally-test.p12"', keys["run"])  # outside the checkout
        self.assertIn("> app/google-services.json", keys["run"])
        self.assertEqual(named_secrets(signed), {"TALLY_TEST_KEYSTORE_PASSWORD"})
        for prop in ("store.password", "key.password"):
            self.assertIn(f'-Pandroid.injected.signing.{prop}="$TALLY_TEST_KEYSTORE_PASSWORD"', signed["run"])
        self.assertIn("-Pandroid.injected.signing.key.alias=tally-test ", signed["run"])
        self.assertIn(":app:assembleDebug", signed["run"].split())
        # S1-02 on #470: setup-gradle saves the build cache from main and pull request runs restore it, so the outputs made from the
        # real google-services.json must not enter it.
        self.assertIn("--no-build-cache", signed["run"].split())
        cleanup = self.cleanup(ci)
        self.assertEqual(cleanup["run"], 'rm -f "$RUNNER_TEMP/tally-test.p12" "$RUNNER_TEMP/tally-test.cer" app/google-services.json')
        for step in (keys, signed, cleanup):
            self.assertNotIn('echo "$TALLY', step["run"])
            self.assertNotIn("set -x", step["run"])
        self.assertEqual(c.problems(ROOT), [])

    def test_the_keys_step_writes_both_files_privately_and_prints_nothing(self):
        ci = yaml.safe_load((ROOT / CI).read_text())
        run, cleanup = self.keys(ci)["run"], self.cleanup(ci)["run"]
        with tempfile.TemporaryDirectory() as tmp:
            work, temp = Path(tmp, "checkout"), Path(tmp, "runner-temp")
            (work / "app").mkdir(parents=True)
            temp.mkdir()
            env = {"PATH": os.environ["PATH"], "RUNNER_TEMP": str(temp), "TALLY_TEST_KEYSTORE_B64": "a2V5c3RvcmU=", "GOOGLE_SERVICES_JSON": "{}"}
            done = subprocess.run(["bash", "-e", "-c", run], cwd=work, env=env, capture_output=True, text=True)  # as CI runs it
            self.assertEqual((done.returncode, done.stdout, done.stderr), (0, "", ""))
            self.assertEqual((temp / "tally-test.p12").read_bytes(), b"keystore")
            self.assertEqual((work / "app/google-services.json").read_text(), "{}")
            self.assertEqual((temp / "tally-test.p12").stat().st_mode & 0o077, 0)
            (temp / "tally-test.cer").write_bytes(b"cert")  # the signed step exports the key's certificate there (M1-172)
            subprocess.run(["bash", "-e", "-c", cleanup], cwd=work, env=env, check=True)
            self.assertEqual([p.name for p in temp.iterdir()] + [p.name for p in (work / "app").iterdir()], [])
            # The cleanup also runs when the keys step never did (an earlier step failed): nothing to delete is fine.
            subprocess.run(["bash", "-e", "-c", cleanup], cwd=work, env=env, check=True)
            for empty in ("TALLY_TEST_KEYSTORE_B64", "GOOGLE_SERVICES_JSON"):
                with self.subTest(f"{empty} empty (a wrong secret name reads as empty)"):
                    done = subprocess.run(["bash", "-e", "-c", run], cwd=work, env={**env, empty: ""}, capture_output=True, text=True)
                    self.assertNotEqual(done.returncode, 0)
                    self.assertIn(empty, done.stderr)

    def test_the_signer_check_fails_closed(self):
        # R1-01 on #470: GitHub runs a step without `shell:` as `bash -e {0}` (no pipefail), so the check must fail on its own when
        # keytool fails, apksigner is missing or fails, or the signer differs. Incident 7329212465 on #490 (M1-172): apksigner 37
        # prints another digest line, and keytool prints its errors on stdout, so a check that pipes them into sed failed with no
        # output at all; each failure now prints what it compared (digests and apksigner's output, never the password).
        run = self.signed(yaml.safe_load((ROOT / CI).read_text()))["run"]
        want = hashlib.sha256(b"tally-test-cert").hexdigest()
        other = "cd" * 32
        password = "pw-must-never-print"
        keytool_ok = 'while [ $# -gt 0 ]; do if [ "$1" = -file ]; then printf tally-test-cert > "$2"; fi; shift; done'

        def apksigner(text, code=0, stream=""):
            return f"printf '%s\\n' '{text}'{stream}\nexit {code}"

        signer_ok = apksigner(BUILD_TOOLS_36.format(want))

        def check(keytool=keytool_ok, signer=signer_ok, pw=password):
            with tempfile.TemporaryDirectory() as tmp:
                root, stubs = Path(tmp), Path(tmp, "stubs")
                tools = root / "sdk/build-tools/36.0.0"
                for d in (stubs, tools, root / "work", root / "temp"):
                    d.mkdir(parents=True)
                scripts = {stubs / "keytool": keytool, root / "work/gradlew": "exit 0"}
                if signer is not None:
                    scripts[tools / "apksigner"] = signer
                for path, body in scripts.items():
                    path.write_text(f"#!/bin/sh\n{body}\n")
                    path.chmod(0o755)
                summary = root / "summary"
                env = {
                    "PATH": f"{stubs}:{os.environ['PATH']}",
                    "ANDROID_HOME": str(root / "sdk"),
                    "RUNNER_TEMP": str(root / "temp"),
                    "GITHUB_STEP_SUMMARY": str(summary),
                    "TALLY_TEST_KEYSTORE_PASSWORD": pw,
                }
                done = subprocess.run(["bash", "-e", "-c", run], cwd=root / "work", env=env, capture_output=True, text=True)
                self.assertNotIn(password, done.stdout + done.stderr)
                return done.returncode, summary.read_text() if summary.exists() else "", done.stdout + done.stderr

        for name, output in {
            "build-tools 36 (Signer #1)": BUILD_TOOLS_36.format(want),
            "build-tools 37 (V2 Signer:), the format that broke main": BUILD_TOOLS_37.format(want),
            "build-tools 37, a v2 and a v3 signer with the same key": BUILD_TOOLS_37_V3.format(want, want),
        }.items():
            with self.subTest(name):
                code, summary, _ = check(signer=apksigner(output))
                self.assertEqual(code, 0)
                self.assertIn(want, summary)
        for name, (args, shown) in {
            "keytool fails (its error is on stdout)": (
                {"keytool": "echo 'keytool error: java.lang.Exception: Alias <tally-test> does not exist'; exit 1"},
                ["Alias <tally-test>"],
            ),
            "keytool writes no certificate": ({"keytool": "exit 0"}, []),
            "apksigner missing": ({"signer": None}, []),
            "apksigner fails (its error is on stderr)": (
                {"signer": apksigner("DOES NOT VERIFY\nERROR: Missing META-INF/MANIFEST.MF", 1, " >&2")},
                ["DOES NOT VERIFY", "apksigner ("],
            ),
            "apksigner fails though it names the key": ({"signer": apksigner(BUILD_TOOLS_37.format(want), 1)}, ["apksigner ("]),
            "keytool writes no certificate and apksigner names no digest (pipefail)": (
                {"keytool": "exit 0", "signer": apksigner("Signer certificate: none")},
                [],
            ),
            "another signer": ({"signer": apksigner(BUILD_TOOLS_37.format(other))}, [want, other]),
            "a second signer with another key": ({"signer": apksigner(BUILD_TOOLS_37_V3.format(want, other))}, [want, other]),
            "a format with no SHA-256 line": ({"signer": apksigner("Signer certificate: " + want)}, [want, "none", "Signer certificate"]),
            "empty password": ({"pw": ""}, ["TALLY_TEST_KEYSTORE_PASSWORD"]),
        }.items():
            with self.subTest(name):
                code, summary, output = check(**args)
                self.assertNotEqual(code, 0)
                self.assertEqual(summary, "")
                for text in shown:
                    self.assertIn(text, output)

    def test_each_main_push_step_is_one_frozen_mapping(self):
        def set_key(pick, key, value):
            def change(w):
                pick(w)[key] = value

            return change

        def drop(pick, key):
            def change(w):
                del pick(w)[key]

            return change

        def edit(pick, key, old, new):
            def change(w):
                self.assertIn(old, pick(w)[key])
                pick(w)[key] = pick(w)[key].replace(old, new)

            return change

        def add_env(pick, name, value):
            def change(w):
                pick(w)["env"][name] = value

            return change

        def remove(pick):
            def change(w):
                self.steps(w).remove(pick(w))

            return change

        keys, signed, cleanup = self.keys, self.signed, self.cleanup
        mutations = {
            "keys: no if (a same-repo pull request gets the secrets)": (drop(keys, "if"), c.KEYS_PROBLEM),
            "keys: pull_request": (set_key(keys, "if", "github.event_name == 'pull_request'"), c.KEYS_PROBLEM),
            "keys: not a pull_request": (set_key(keys, "if", "github.event_name != 'pull_request'"), c.KEYS_PROBLEM),
            "keys: any push": (set_key(keys, "if", "github.event_name == 'push'"), c.KEYS_PROBLEM),
            "keys: push to main or a pull request": (set_key(keys, "if", f"{PUSH_MAIN} || github.event_name == 'pull_request'"), c.KEYS_PROBLEM),
            "keys: always": (set_key(keys, "if", "always()"), c.KEYS_PROBLEM),
            "keys: a fourth secret": (add_env(keys, "EXTRA", "${{ secrets.EXTRA }}"), c.KEYS_PROBLEM),
            "keys: a renamed secret": (add_env(keys, "GOOGLE_SERVICES_JSON", "${{ secrets.GOOGLE_SERVICES }}"), c.KEYS_PROBLEM),
            "keys: the keystore inside the checkout": (edit(keys, "run", '"$RUNNER_TEMP/tally-test.p12"', "app/tally-test.p12"), c.KEYS_PROBLEM),
            "keys: a secret echoed": (edit(keys, "run", "umask 077", 'umask 077\necho "$GOOGLE_SERVICES_JSON"'), c.KEYS_PROBLEM),
            "keys: continue-on-error": (set_key(keys, "continue-on-error", True), c.KEYS_PROBLEM),
            "keys: removed": (remove(keys), c.KEYS_PROBLEM),
            "signed: no if": (drop(signed, "if"), c.SIGNED_PROBLEM),
            "signed: pull_request": (set_key(signed, "if", "github.event_name == 'pull_request'"), c.SIGNED_PROBLEM),
            "signed: the alias as a secret": (edit(signed, "run", "key.alias=tally-test ", "key.alias=${{ secrets.ALIAS }} "), c.SIGNED_PROBLEM),
            "signed: another alias": (edit(signed, "run", "key.alias=tally-test ", "key.alias=tally "), c.SIGNED_PROBLEM),
            "signed: another key password": (add_env(signed, "KEY_PASSWORD", "${{ secrets.KEY_PASSWORD }}"), c.SIGNED_PROBLEM),
            "signed: the password as an expression in run": (
                edit(signed, "run", '"$TALLY_TEST_KEYSTORE_PASSWORD"', '"${{ secrets.TALLY_TEST_KEYSTORE_PASSWORD }}"'),
                c.SIGNED_PROBLEM,
            ),
            "signed: the build cache on (pull requests restore it)": (edit(signed, "run", " --no-build-cache", ""), c.SIGNED_PROBLEM),
            "signed: continue-on-error": (set_key(signed, "continue-on-error", True), c.SIGNED_PROBLEM),
            "signed: removed": (remove(signed), c.SIGNED_PROBLEM),
            "cleanup: always() alone (it runs on pull requests)": (set_key(cleanup, "if", "always()"), c.CLEANUP_PROBLEM),
            "cleanup: only after success": (set_key(cleanup, "if", PUSH_MAIN), c.CLEANUP_PROBLEM),
            "cleanup: keeps the keystore": (set_key(cleanup, "run", "rm -f app/google-services.json"), c.CLEANUP_PROBLEM),
            "cleanup: a secret": (set_key(cleanup, "env", {"X": "${{ secrets.TALLY_TEST_KEYSTORE_PASSWORD }}"}), c.CLEANUP_PROBLEM),
            "cleanup: removed": (remove(cleanup), c.CLEANUP_PROBLEM),
        }
        for name, (change, problem) in mutations.items():
            with self.subTest(name):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(self.edit_ci(change), [problem])

    def test_a_secret_anywhere_else_is_flagged(self):
        def env_on(job, index):
            def change(w):
                self.steps(w, job)[index].setdefault("env", {})["X"] = "${{ secrets.GOOGLE_SERVICES_JSON }}"

            return change

        def tests_step(w):
            step = next(s for s in self.steps(w) if "testDebugUnitTest" in str(s.get("run", "")))
            step["env"] = {"X": "${{ secrets.TALLY_TEST_KEYSTORE_PASSWORD }}"}

        def top(where, value):
            def change(w):
                (w if where == "workflow" else w["jobs"][where])["env"] = {"X": value}

            return change

        def inherit(w):
            w["jobs"]["tasks"]["secrets"] = "inherit"

        mutations = {
            "the unit test step (runs on pull requests)": tests_step,
            "a tasks job step": env_on("tasks", -1),
            "a screenshots job step": env_on("screenshots", 0),
            "the unit job env": top("unit", "${{ secrets.GOOGLE_SERVICES_JSON }}"),
            "the workflow env": top("workflow", "${{ secrets.TALLY_TEST_KEYSTORE_B64 }}"),
            "every secret as JSON": top("unit", "${{ toJSON(secrets) }}"),
            "upper case context": top("guards", "${{ SECRETS.X }}"),
            "index syntax": top("guards", "${{ secrets['X'] }}"),
            "secrets: inherit": inherit,
        }
        for name, change in mutations.items():
            with self.subTest(name):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(self.edit_ci(change), [c.SECRET_PROBLEM])

    def test_another_workflow_file_may_not_name_the_three_secrets(self):
        # S1-04 on #470: a second workflow (on pull_request, say) could read the secrets, so every file under .github/workflows is read.
        workflows = self.root / ".github/workflows"

        def flagged(name, env, extra=None):
            for f in workflows.glob("*"):
                if f.name != "ci.yml":
                    f.unlink()
            job = {"runs-on": "ubuntu-latest", "steps": [{"run": "true", "env": env}], **(extra or {})}
            (workflows / name).write_text(yaml.safe_dump({"name": "x", "on": {"pull_request": None}, "jobs": {"x": job}}))
            return c.problems(self.root)

        for secret in SECRET_NAMES:
            with self.subTest(secret):
                self.assertEqual(flagged("apk.yml", {"X": f"${{{{ secrets.{secret} }}}}"}), [c.workflow_problem("apk.yml")])
        for name, env, extra in (
            ("lower case name", {"X": "${{ secrets.google_services_json }}"}, None),
            ("index syntax", {"X": "${{ secrets['TALLY_TEST_KEYSTORE_PASSWORD'] }}"}, None),
            ("a computed index", {"X": "${{ secrets[format('{0}', 'X')] }}"}, None),
            ("every secret as JSON", {"X": "${{ toJSON(secrets) }}"}, None),
            ("secrets: inherit", {}, {"secrets": "inherit"}),
        ):
            with self.subTest(name):
                self.assertEqual(flagged("apk.yml", env, extra), [c.workflow_problem("apk.yml")])
        with self.subTest("a .yaml file"):
            self.assertEqual(flagged("apk.yaml", {"X": "${{ secrets.TALLY_TEST_KEYSTORE_B64 }}"}), [c.workflow_problem("apk.yaml")])
        with self.subTest("another secret, as status.yml has, is not this check's concern"):
            self.assertEqual(flagged("status.yml", {"GH_TOKEN": "${{ secrets.GITHUB_TOKEN }}"}), [])
        with self.subTest("play-internal.yml may name GOOGLE_SERVICES_JSON (M6-03; check_play_internal.py freezes where)"):
            self.assertEqual(flagged("play-internal.yml", {"X": "${{ secrets.GOOGLE_SERVICES_JSON != '' }}"}), [])
        for name, env, extra in (
            ("the test keystore", {"X": "${{ secrets.TALLY_TEST_KEYSTORE_B64 }}"}, None),
            ("the test key's password", {"X": "${{ secrets['TALLY_TEST_KEYSTORE_PASSWORD'] }}"}, None),
            ("every secret as JSON", {"X": "${{ toJSON(secrets) }}"}, None),
            ("secrets: inherit", {}, {"secrets": "inherit"}),
        ):
            with self.subTest(f"play-internal.yml: {name}"):
                self.assertEqual(flagged("play-internal.yml", env, extra), [c.workflow_problem("play-internal.yml")])
        for leftover in workflows.glob("*"):  # the synthetic files above (play-internal.yml with secrets: inherit is flagged)
            if leftover.name != "ci.yml":
                leftover.unlink()
        for real in sorted((ROOT / ".github/workflows").iterdir()):  # sorted: the outcome must not hang on directory order
            with self.subTest(f"the real {real.name}"):
                shutil.copy(real, workflows / real.name)
                self.assertEqual(c.problems(self.root), [])

    def test_the_main_push_steps_come_in_order(self):
        # The unit tests and the PR-like build run with the stand-in first; then the files, the signed build, the upload, the cleanup.
        def move(pick, to):
            def change(w):
                step = pick(w)
                self.steps(w).remove(step)
                self.steps(w).insert(to(w), step)

            return change

        def index_of(pick):
            return lambda w: self.steps(w).index(pick(w))

        mutations = {
            "keys before the unit tests": move(self.keys, lambda w: 0),
            "signed build before the keys": move(self.signed, index_of(self.keys)),
            "signed build after the upload": move(self.signed, lambda w: index_of(self.upload)(w) + 1),
            "cleanup before the upload": move(self.cleanup, index_of(self.upload)),
            "cleanup before the keys": move(self.cleanup, index_of(self.keys)),
        }
        for name, change in mutations.items():
            with self.subTest(name):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(self.edit_ci(change), [c.SIGN_ORDER_PROBLEM])

    def test_the_allowed_unit_conditions_are_exactly_the_frozen_steps(self):
        # The allowlist test_ci_scope.py and test_coverage_impact.py share (M1-153): every unit step with an if, continue-on-error or
        # a secret is one of the frozen steps, each once.
        ci = yaml.safe_load((ROOT / CI).read_text())
        conditional = [s for s in self.steps(ci) if "if" in s or named_secrets(s)]
        self.assertEqual(conditional, [self.report(ci), self.keys(ci), self.signed(ci), self.upload(ci), self.cleanup(ci)])
        self.assertTrue(c.unit_conditions_ok((ROOT / CI).read_text()))
        bad = {
            "a secret step with no if": lambda w: self.steps(w).append({"name": "x", "env": {"X": "${{ secrets.GOOGLE_SERVICES_JSON }}"}, "run": "true"}),
            "a frozen step twice": lambda w: self.steps(w).append(dict(self.signed(w))),
            "a push-to-main run step": lambda w: self.steps(w).append({"name": "x", "if": PUSH_MAIN, "run": "true"}),
            "continue-on-error": lambda w: self.steps(w)[-1].update({"continue-on-error": True}),
            "job-level continue-on-error": lambda w: w["jobs"]["unit"].update({"continue-on-error": True}),
            "job-level if (R1-02 on #470)": lambda w: w["jobs"]["unit"].update({"if": False}),
            "job-level push-to-main if": lambda w: w["jobs"]["unit"].update({"if": PUSH_MAIN}),
        }
        for name, change in bad.items():
            with self.subTest(name):
                w = yaml.safe_load((ROOT / CI).read_text())
                change(w)
                self.assertFalse(c.unit_conditions_ok(yaml.safe_dump(w, sort_keys=False, width=10000)))

    def test_the_report_upload_is_what_the_task_asked_for(self):
        # M1-164, follow-up 448: a failing unit job keeps the JUnit XML (whose system-out holds the failing class's Robolectric output).
        ci = yaml.safe_load((ROOT / CI).read_text())
        step = self.report(ci)
        self.assertEqual(step["if"], "failure()")
        self.assertEqual(step["uses"], PINNED_UPLOAD)
        self.assertEqual(step["with"]["path"].split(), ["app/build/test-results", "core/*/build/test-results"])
        self.assertEqual(step["with"]["if-no-files-found"], "ignore")
        self.assertLessEqual(step["with"]["retention-days"], 7)
        self.assertEqual(set(step), {"name", "if", "uses", "with"})
        self.assertEqual(step["with"]["name"], "unit-test-reports-${{ github.run_attempt }}")
        self.assertNotIn("debug", step["with"]["path"])
        self.assertNotIn("apk", step["with"]["path"])

    def test_the_report_upload_reads_no_secret_and_no_token(self):
        ci = yaml.safe_load((ROOT / CI).read_text())
        text = yaml.safe_dump(self.report(ci))
        for word in ("secrets", "GITHUB_TOKEN", "github.token"):
            self.assertNotIn(word, text)
        self.assertNotIn("env", self.report(ci))

    def test_the_report_upload_is_one_frozen_mapping(self):
        def set_key(key, value):
            def change(w):
                self.report(w)[key] = value

            return change

        def set_with(key, value):
            def change(w):
                self.report(w)["with"][key] = value

            return change

        def drop_with(key):
            def change(w):
                del self.report(w)["with"][key]

            return change

        def drop_if(w):
            del self.report(w)["if"]

        def remove(w):
            self.steps(w).remove(self.report(w))

        def twice(w):
            self.steps(w).append(dict(self.report(w)))

        mutations = {
            "no if (a passing run uploads too)": drop_if,
            "always (a passing run uploads too)": set_key("if", "always()"),
            "success": set_key("if", "success()"),
            "cancelled": set_key("if", "cancelled()"),
            "failure or always": set_key("if", "failure() || always()"),
            "failure on a push only": set_key("if", f"failure() && {PUSH_MAIN}"),
            "pull request only": set_key("if", "failure() && github.event_name == 'pull_request'"),
            "continue-on-error": set_key("continue-on-error", True),
            "unpinned action": set_key("uses", "actions/upload-artifact@v7"),
            "another sha": set_key("uses", "actions/upload-artifact@" + "0" * 40),
            "another action": set_key("uses", "actions/cache@043fb46d1a93c77aae656e7c1c64a875d1fc6a0a"),
            "a secret in env": set_key("env", {"X": "${{ secrets.GOOGLE_SERVICES_JSON }}"}),
            "a token in with": set_with("token", "${{ secrets.PAT }}"),
            "a secret in the name": set_with("name", "unit-${{ secrets.X }}"),
            "name without the attempt": set_with("name", "unit-test-reports"),
            "retention 90": set_with("retention-days", 90),
            "no retention (the 90 day default)": drop_with("retention-days"),
            "retention as text": set_with("retention-days", "7"),
            "missing files fail the job": set_with("if-no-files-found", "error"),
            "missing files only warn": set_with("if-no-files-found", "warn"),
            "no if-no-files-found (warns)": drop_with("if-no-files-found"),
            "path is the whole build dir": set_with("path", "app/build"),
            "path loses the core modules": set_with("path", "app/build/test-results\n"),
            "path adds the apk": set_with("path", "app/build/test-results\ncore/*/build/test-results\napp/build/outputs/apk/debug/*.apk\n"),
            "path is the repository": set_with("path", "."),
            "hidden files included": set_with("include-hidden-files", True),
            "overwrite": set_with("overwrite", True),
            "step removed": remove,
            "two report uploads": twice,
        }
        for name, change in mutations.items():
            with self.subTest(name):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(self.edit_ci(change), [c.REPORT_PROBLEM])

    def test_the_report_upload_comes_after_the_unit_tests_so_failure_sees_them(self):
        def report_first(w):
            steps = self.steps(w)
            up = self.report(w)
            steps.remove(up)
            steps.insert(0, up)

        def tests_after(w):
            steps = self.steps(w)
            tests = next(s for s in steps if "testDebugUnitTest" in str(s.get("run", "")))
            steps.remove(tests)
            steps.append(tests)

        def no_tests(w):
            for s in self.steps(w):
                if "testDebugUnitTest" in str(s.get("run", "")):
                    s["run"] = s["run"].replace("testDebugUnitTest", "assembleDebug")

        # The tests share one step with :app:assembleDebug, so moving that step to the end also breaks the APK upload order.
        for name, change, want in (
            ("report before everything", report_first, [c.REPORT_ORDER_PROBLEM]),
            ("tests after the report", tests_after, [c.ORDER_PROBLEM, c.REPORT_ORDER_PROBLEM, c.SIGN_ORDER_PROBLEM]),
            ("no unit tests step", no_tests, [c.REPORT_ORDER_PROBLEM, c.SIGN_ORDER_PROBLEM]),
        ):
            with self.subTest(name):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(self.edit_ci(change), want)

    def test_an_upload_action_spelled_in_another_case_still_counts_as_an_upload(self):
        # R1-01: GitHub resolves owner/repo case-insensitively, so `Actions/Upload-Artifact@<sha>` uploads like the lowercase spelling.
        sha = PINNED_UPLOAD.split("@")[1]

        def adding(job, spelling):
            def change(w):
                apk = {"uses": f"{spelling}@{sha}", "with": {"name": "x", "path": "app/build/outputs/apk/debug/*.apk"}}
                self.steps(w, job).append(apk)

            return change

        for spelling in ("Actions/Upload-Artifact", "ACTIONS/UPLOAD-ARTIFACT", "actions/Upload-artifact"):
            with self.subTest(f"{spelling} in the unit job"):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(self.edit_ci(adding("unit", spelling)), [c.UPLOAD_PROBLEM])
            for job in ("static", "guards", "tasks", "firebase"):
                with self.subTest(f"{spelling} in {job}"):
                    shutil.copy(ROOT / CI, self.root / CI)
                    self.assertEqual(self.edit_ci(adding(job, spelling)), [c.ELSEWHERE_PROBLEM])
            with self.subTest(f"{spelling} as a second upload in the screenshots job"):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertIn(c.ELSEWHERE_PROBLEM, self.edit_ci(adding("screenshots", spelling)))

    def test_a_stray_third_upload_in_the_unit_job_is_flagged(self):
        def extra(w):
            self.steps(w).append({"if": "failure()", "uses": PINNED_UPLOAD, "with": {"name": "x", "path": "app/build"}})

        self.assertEqual(self.edit_ci(extra), [c.UPLOAD_PROBLEM])

    def test_a_stray_upload_next_to_a_mutated_frozen_upload_is_still_flagged(self):
        # A mutated frozen step explains one missing expected upload; a further upload is stray and is reported on top of it.
        def stray(w):
            self.steps(w).append({"if": "failure()", "uses": PINNED_UPLOAD, "with": {"name": "x", "path": "app/build"}})

        def mutate_report(w):
            self.report(w)["with"]["retention-days"] = 90

        def mutate_apk(w):
            self.upload(w)["with"]["retention-days"] = 90

        def drop_report(w):
            self.steps(w).remove(self.report(w))

        cases = {
            "mutated report and a stray upload": ([mutate_report, stray], [c.UPLOAD_PROBLEM, c.REPORT_PROBLEM]),
            "mutated APK upload and a stray upload": ([mutate_apk, stray], [c.UPLOAD_PROBLEM]),
            "report removed and another upload added": ([drop_report, stray], [c.REPORT_PROBLEM]),
        }
        for name, (changes, want) in cases.items():
            with self.subTest(name):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(sorted(self.edit_ci(lambda w, changes=changes: [f(w) for f in changes])), sorted(want))

    def test_the_apk_upload_and_the_report_upload_do_not_stand_in_for_each_other(self):
        def swap_conditions(w):
            self.upload(w)["if"], self.report(w)["if"] = self.report(w)["if"], self.upload(w)["if"]

        got = self.edit_ci(swap_conditions)
        self.assertEqual(sorted(got), sorted([c.UPLOAD_PROBLEM, c.REPORT_PROBLEM]))

    def test_the_report_upload_may_run_on_a_pull_request_but_never_publishes_an_apk(self):
        ci = yaml.safe_load((ROOT / CI).read_text())
        self.assertNotIn("push", self.report(ci)["if"])
        self.assertIn("push", self.upload(ci)["if"])
        self.assertEqual(c.problems(ROOT), [])

    def test_no_other_job_may_upload_test_reports_either(self):
        def add_to(job):
            def change(w):
                self.steps(w, job).append(dict(self.report(w)))

            return change

        for job in ("static", "guards", "tasks", "firebase"):
            with self.subTest(job):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(self.edit_ci(add_to(job)), [c.ELSEWHERE_PROBLEM])

    def test_the_upload_comes_after_the_build_and_the_sha_step(self):
        def upload_first(w):
            steps = self.steps(w)
            up = self.upload(w)
            steps.remove(up)
            steps.insert(0, up)

        def build_after(w):
            steps = self.steps(w)
            build = next(s for s in steps if ":app:assembleDebug" in str(s.get("run", "")))
            steps.remove(build)
            steps.append(build)

        # The unit tests and :app:assembleDebug run in one step, so moving the build after the uploads also moves the tests after the report.
        for name, change, want in (
            ("upload before everything", upload_first, [c.ORDER_PROBLEM, c.SIGN_ORDER_PROBLEM]),
            ("build after the upload", build_after, [c.ORDER_PROBLEM, c.REPORT_ORDER_PROBLEM, c.SIGN_ORDER_PROBLEM]),
        ):
            with self.subTest(name):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(self.edit_ci(change), want)

    def test_the_apk_is_built_by_the_unit_job_step_that_runs_assembleDebug(self):
        def no_build(w):
            for s in self.steps(w):
                if ":app:assembleDebug" in str(s.get("run", "")) and "testDebugUnitTest" in s["run"]:
                    s["run"] = s["run"].replace(":app:assembleDebug", ":app:assembleRelease")

        self.assertEqual(self.edit_ci(no_build), [c.ORDER_PROBLEM])

    def test_the_short_sha_step_is_frozen(self):
        def sha(w):
            return next(s for s in self.steps(w) if s.get("id") == "sha")

        def remove(w):
            self.steps(w).remove(sha(w))

        def set_key(key, value):
            def change(w):
                sha(w)[key] = value

            return change

        mutations = {
            "removed": remove,
            "no id": set_key("id", "other"),
            "full sha": set_key("run", 'echo "short=${GITHUB_SHA}" >> "$GITHUB_OUTPUT"'),
            "inline expression": set_key("run", 'echo "short=${{ github.sha }}" >> "$GITHUB_OUTPUT"'),
            "wrong output name": set_key("run", 'echo "sha=${GITHUB_SHA::7}" >> "$GITHUB_OUTPUT"'),
            "gated": set_key("if", PUSH_MAIN),
            "continue-on-error": set_key("continue-on-error", True),
            "env": set_key("env", {"GITHUB_SHA": "abcdef1234"}),
        }
        for name, change in mutations.items():
            with self.subTest(name):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(self.edit_ci(change), [c.SHA_PROBLEM])

    def test_the_short_sha_step_makes_seven_characters_and_nothing_else(self):
        ci = yaml.safe_load((ROOT / CI).read_text())
        step = next(s for s in self.steps(ci) if s.get("id") == "sha")
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp, "output")
            sha = "0123456789abcdef0123456789abcdef01234567"
            env = {"PATH": os.environ["PATH"], "GITHUB_SHA": sha, "GITHUB_OUTPUT": str(out)}
            subprocess.run(["bash", "-e", "-c", step["run"]], env=env, check=True, capture_output=True)
            self.assertEqual(out.read_text(), "short=0123456\n")

    def test_no_other_job_publishes_an_artifact(self):
        # An upload in any job other than unit (the APK) or the screenshots job (diffs when a step failed) would run on pull requests.
        def add_to(job):
            def change(w):
                self.steps(w, job).append({"uses": PINNED_UPLOAD, "with": {"name": "x", "path": "app/build"}})

            return change

        for job in ("static", "guards", "tasks", "firebase"):
            with self.subTest(job):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(self.edit_ci(add_to(job)), [c.ELSEWHERE_PROBLEM])

    def test_a_second_upload_in_the_screenshots_job_is_flagged(self):
        def change(w):
            self.steps(w, "screenshots").append({"uses": PINNED_UPLOAD, "with": {"name": "x", "path": "app/build"}})

        self.assertIn(c.ELSEWHERE_PROBLEM, self.edit_ci(change))

    def test_the_screenshots_job_upload_may_stay_as_it_is(self):
        ci = yaml.safe_load((ROOT / CI).read_text())
        uploads = [s for s in self.steps(ci, "screenshots") if is_upload(s)]
        self.assertEqual(len(uploads), 1)
        self.assertEqual(uploads[0]["if"], "failure()")
        self.assertEqual(c.problems(ROOT), [])

    def test_the_workflow_keeps_read_only_permissions(self):
        def workflow_write(w):
            w["permissions"] = {"contents": "write"}

        def workflow_more(w):
            w["permissions"]["actions"] = "write"

        def workflow_none(w):
            del w["permissions"]

        def workflow_all(w):
            w["permissions"] = "write-all"

        def unit_job(w):
            w["jobs"]["unit"]["permissions"] = {"contents": "write"}

        def unit_job_read(w):
            w["jobs"]["unit"]["permissions"] = {"contents": "read"}

        mutations = {
            "contents write": workflow_write,
            "extra scope": workflow_more,
            "no permissions block": workflow_none,
            "write-all": workflow_all,
            "unit job override": unit_job,
            "unit job override even for read": unit_job_read,
        }
        for name, change in mutations.items():
            with self.subTest(name):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(self.edit_ci(change), [c.PERMISSIONS_PROBLEM])

    def test_the_workflow_runs_on_pushes_to_main_and_never_on_pull_request_target(self):
        def triggers(w):
            return w.get("on", w.get(True))

        def other_branches(w):
            triggers(w)["push"]["branches"] = ["**"]

        def no_push(w):
            del triggers(w)["push"]

        def target(w):
            triggers(w)["pull_request_target"] = {"types": ["opened"]}

        def release(w):
            triggers(w)["release"] = {"types": ["published"]}

        for name, change in {"all branches": other_branches, "no push": no_push, "pull_request_target": target, "release": release}.items():
            with self.subTest(name):
                shutil.copy(ROOT / CI, self.root / CI)
                self.assertEqual(self.edit_ci(change), [c.TRIGGER_PROBLEM])

    def test_pull_request_stays_a_trigger_so_the_build_is_still_checked(self):
        def no_pr(w):
            del w.get("on", w.get(True))["pull_request"]

        self.assertEqual(self.edit_ci(no_pr), [c.TRIGGER_PROBLEM])

    def test_verify_sh_must_run_the_check_and_its_tests(self):
        got = self.edit_text(VERIFY, "step debug-apk python3 -I scripts/check_debug_apk.py\n", "")
        self.assertEqual(got, ["verify.sh has no active step: step debug-apk python3 -I scripts/check_debug_apk.py"])
        shutil.copy(ROOT / VERIFY, self.root / VERIFY)
        got = self.edit_text(VERIFY, "step debug-apk-tests", "# step debug-apk-tests")
        self.assertEqual(got, ["verify.sh has no active step: step debug-apk-tests python3 -I scripts/test_check_debug_apk.py"])

    def test_the_tasks_job_must_run_the_check_and_its_tests(self):
        for cmd in (c.TESTS_CMD, c.CHECK_CMD):
            with self.subTest(cmd):
                shutil.copy(ROOT / CI, self.root / CI)
                got = self.edit_text(CI, f"run: {cmd}", "run: true")
                self.assertEqual(got, [f"ci.yml tasks job has no step running: {cmd}"])

    def test_the_readme_tells_the_owner_where_to_download_it_and_what_it_is(self):
        for phrase in c.DOC_PHRASES:
            with self.subTest(phrase):
                shutil.copy(ROOT / README, self.root / README)
                text = (self.root / README).read_text()
                head, _, rest = text.partition("## Debug APK")
                section, sep, tail = rest.partition("\n## ")
                self.assertIn(phrase, section)
                (self.root / README).write_text(head + "## Debug APK" + section.replace(phrase, "x") + sep + tail)
                self.assertEqual(c.problems(self.root), [f"README.md section 'Debug APK' does not mention {phrase!r}"])

    def test_the_readme_says_the_main_push_apk_is_the_real_project_and_the_test_key(self):
        # M1-153: the section names what the APK now carries and what that means before MO-O2; the stand-in claim is gone.
        for phrase in ("real Firebase project", "stable test key", "own device", "MO-O2", "M3-O2"):
            self.assertIn(phrase, c.DOC_PHRASES)
        got = self.edit_text(README, "Install it on your own device only", "It cannot reach the real Firebase project. Install it on your own device only")
        self.assertEqual(got, ["README.md section 'Debug APK' still says 'cannot reach the real Firebase project'"])

    def test_the_readme_says_the_main_push_apk_is_a_public_artifact(self):
        # S1-03 on #470, owner decision 7301488046 on #475: the repository is public, so any signed-in GitHub user can download the
        # artifact; the Firebase config in it is not a secret by design. The section must not suggest that a login gates it.
        for phrase in ("public artifact", "not a secret"):
            self.assertIn(phrase, c.DOC_PHRASES)
        self.assertIn("a GitHub login is needed", c.DOC_STALE)
        got = self.edit_text(README, "Install it on your own device only.", "Install it on your own device only (a GitHub login is needed).")
        self.assertEqual(got, ["README.md section 'Debug APK' still says 'a GitHub login is needed'"])

    def test_a_phrase_outside_the_section_does_not_count(self):
        text = (self.root / README).read_text().replace("## Debug APK", "## Something else")
        (self.root / README).write_text(text + "\n" + " ".join(c.DOC_PHRASES) + "\n")
        self.assertEqual(c.problems(self.root), ["README.md has no 'Debug APK' section"])


if __name__ == "__main__":
    unittest.main()
