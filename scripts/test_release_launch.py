"""Tests for scripts/release_launch.py, the release APK installed and launched on the emulator (M2-54, M2.md section 7 F7, F8).

Run: python3 -I scripts/test_release_launch.py

No device: a fake adb (a callable over the argument list, answering install, am start, pidof, uiautomator dump and logcat) and a fake
clock whose sleep advances it, so a 60 s timeout takes no time. Every way the launch can fail has its own test and must name its cause.
"""

import io
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import release_launch as rl  # noqa: E402  # justified: must follow the sys.path insert above

PKG = "dk.bjarkebjarke.tally"
TAG = "signin_email_button"
START_OK = f"Starting: Intent {{ cmp={PKG}/.MainActivity }}\nStatus: ok\nLaunchState: COLD\nActivity: {PKG}/.MainActivity\nTotalTime: 812\nComplete\n"


def screen(*tags, package=PKG):
    """A uiautomator hierarchy whose nodes carry these test tags as resource ids (testTagsAsResourceId), the way Compose writes them."""
    nodes = "".join(
        f'<node index="{i}" text="" resource-id="{t}" class="android.view.View" package="{package}" bounds="[0,{i * 100}][200,{i * 100 + 90}]" />'
        for i, t in enumerate(tags)
    )
    return f"<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\">{nodes}</hierarchy>"


def crash(package, kind="java"):
    if kind in ("native", "native-full"):
        # R1-01: bionic writes the main thread's name, which zygote cuts to the last 15 characters of a long package name
        # ('rkebjarke.tally' for this app), never the full name; "native-full" is the short-name or full-name form some builds write.
        comm = package if kind == "native-full" else package[-15:]
        return f"12-16 10:00:00.100 1000 1000 F libc    : Fatal signal 11 (SIGSEGV), code 1, fault addr 0x0 in tid 1000 (RenderThread), pid 1000 ({comm})\n"
    return (
        "12-16 10:00:00.100  1000  1000 E AndroidRuntime: FATAL EXCEPTION: main\n"
        f"12-16 10:00:00.100  1000  1000 E AndroidRuntime: Process: {package}, PID: 1000\n"
        "12-16 10:00:00.100  1000  1000 E AndroidRuntime: java.lang.IllegalStateException: boom\n"
    )


class FakeAdb:
    """`adb` as a callable over the argument list. `screens` is the sequence of dump results (a string, or None for a failed dump); the last
    one repeats. `alive` is the sequence of pidof answers, the last one repeating. `log` is the logcat text, or a list of texts, one per
    `logcat -d` call, the last one repeating (a crash that lands later)."""

    def __init__(self, screens=(), alive=(True,), log="", install=(0, "Success\n"), start=(0, START_OK)):
        self.screens, self.alive, self.log, self.install, self.start = list(screens), list(alive), log, install, start
        self.calls = []
        self.dumps = 0
        self.pidofs = 0
        self.logcats = 0

    def __call__(self, args):
        self.calls.append(list(args))
        if args[:1] == ["install"]:
            return self.install
        if args[:3] == ["shell", "am", "start"]:
            return self.start
        if args[:2] == ["shell", "pidof"]:
            i = min(self.pidofs, len(self.alive) - 1)
            self.pidofs += 1
            return (0, "1000\n") if self.alive[i] else (1, "")
        if args[:3] == ["exec-out", "uiautomator", "dump"]:
            i = min(self.dumps, len(self.screens) - 1)
            self.dumps += 1
            xml = self.screens[i]
            return (255, "ERROR: could not get idle state.\n") if xml is None else (0, xml)
        if args[:3] == ["shell", "logcat", "-d"]:
            if isinstance(self.log, str):
                return 0, self.log
            i = min(self.logcats, len(self.log) - 1)
            self.logcats += 1
            return 0, self.log[i]
        return 0, ""

    def index(self, *prefix):
        return next(i for i, c in enumerate(self.calls) if c[: len(prefix)] == list(prefix))

    def ran(self, *prefix):
        return any(c[: len(prefix)] == list(prefix) for c in self.calls)


class Clock:
    def __init__(self):
        self.now = 0.0

    def __call__(self):
        return self.now

    def sleep(self, seconds):
        self.now += seconds


def run(adb, wait=60):
    clock = Clock()
    rl.launch(adb, "app.apk", PKG, clock.sleep, clock, wait=wait)
    return clock.now  # the fake seconds the launch took


class Launch(unittest.TestCase):
    def fails(self, adb, *words, wait=60):
        with self.assertRaises(rl.LaunchError) as raised:
            run(adb, wait)
        for word in words:
            self.assertIn(word, str(raised.exception))
        return str(raised.exception)

    def test_the_sign_in_screen_shows_and_the_process_lives(self):
        adb = FakeAdb(screens=[screen("splash"), screen(TAG)])
        run(adb)
        self.assertTrue(adb.ran("shell", "pidof", PKG))

    def test_the_commands_run_in_order_install_clear_log_start_waiting(self):
        adb = FakeAdb(screens=[screen(TAG)])
        run(adb)
        install = adb.index("install")
        self.assertEqual(adb.calls[install], ["install", "-r", "-g", "app.apk"])
        self.assertLess(install, adb.index("shell", "logcat", "-c"))
        self.assertLess(adb.index("shell", "logcat", "-c"), adb.index("shell", "am", "start"))
        self.assertEqual(adb.calls[adb.index("shell", "am", "start")], ["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"])
        self.assertLess(adb.index("shell", "am", "start"), adb.index("exec-out", "uiautomator", "dump"))

    def test_an_earlier_install_is_removed_first(self):
        adb = FakeAdb(screens=[screen(TAG)])
        run(adb)
        self.assertLess(adb.index("uninstall", PKG), adb.index("install"))

    def test_a_tag_found_late_but_within_the_time_passes(self):
        adb = FakeAdb(screens=[screen("splash")] * 30 + [screen(TAG)])
        run(adb)

    # Each failure names its cause and does not go on to the next step.
    def test_a_failed_install_is_reported_and_nothing_is_started(self):
        adb = FakeAdb(install=(1, "adb: failed to install app.apk: Failure [INSTALL_FAILED_NO_MATCHING_ABIS]\n"))
        self.fails(adb, "install", "INSTALL_FAILED_NO_MATCHING_ABIS")
        self.assertFalse(adb.ran("shell", "am", "start"))

    def test_an_install_that_prints_failure_with_exit_zero_is_reported(self):
        adb = FakeAdb(install=(0, "Performing Streamed Install\nFailure [INSTALL_PARSE_FAILED_NO_CERTIFICATES]\n"))
        self.fails(adb, "install", "INSTALL_PARSE_FAILED_NO_CERTIFICATES")

    def test_an_activity_that_does_not_start_is_reported(self):
        adb = FakeAdb(start=(0, "Error type 3\nError: Activity class {dk.bjarkebjarke.tally/dk.bjarkebjarke.tally.MainActivity} does not exist.\n"))
        self.fails(adb, "start", "does not exist")
        self.assertFalse(adb.ran("exec-out", "uiautomator", "dump"))

    def test_a_nonzero_am_start_is_reported(self):
        self.fails(FakeAdb(start=(255, "device offline\n")), "start", "device offline")

    def test_the_tag_never_appearing_is_a_timeout_naming_the_wait_and_what_showed(self):
        message = self.fails(FakeAdb(screens=[screen("loading_indicator")]), "60 s", TAG, "loading_indicator")
        self.assertIn("sign-in", message)

    def test_another_screens_tag_alone_is_not_the_sign_in_screen(self):
        self.fails(FakeAdb(screens=[screen("home", "lists_title")]), "home", TAG)

    def test_a_tag_only_in_text_or_as_a_prefix_is_not_the_node(self):
        decoy = f'<hierarchy><node text="{TAG}" resource-id="" bounds="[0,0][1,1]"/><node resource-id="{TAG}_extra" bounds="[0,0][1,1]"/></hierarchy>'
        self.fails(FakeAdb(screens=[decoy]), TAG)

    def test_the_package_qualified_resource_id_is_accepted(self):
        run(FakeAdb(screens=[screen(f"{PKG}:id/{TAG}")]))

    def test_a_dump_that_never_reads_is_reported_as_unreadable_not_as_a_missing_tag(self):
        message = self.fails(FakeAdb(screens=[None]), "uiautomator", "unreadable")
        self.assertNotIn("tags seen", message)

    def test_a_failed_dump_between_good_ones_does_not_fail_the_launch(self):
        run(FakeAdb(screens=[None, screen("splash"), None, screen(TAG)]))

    def test_a_dump_without_a_hierarchy_counts_as_unreadable(self):
        self.fails(FakeAdb(screens=["UI hierchary dumped to: /dev/tty\n"]), "unreadable")

    def test_the_process_dying_before_the_screen_shows_fails_at_once(self):
        adb = FakeAdb(screens=[screen("splash")], alive=[True, False])
        self.fails(adb, "died")
        self.assertLess(adb.dumps, 5)

    def test_the_process_gone_when_the_tag_shows_is_reported_as_right_after(self):
        self.fails(FakeAdb(screens=[screen(TAG)], alive=[True, False]), "right after", PKG)  # S2-01: the branch after the tag

    def test_the_process_gone_at_the_first_look_is_reported_as_before(self):
        self.fails(FakeAdb(screens=[screen(TAG)], alive=[False]), "before the sign-in screen showed", PKG)

    def test_a_crash_in_logcat_when_the_wait_runs_out_is_named_not_just_the_timeout(self):
        # S2-01: the process is alive at every look (restarted, or a short-lived process of the package crashed) and no sign-in screen shows
        message = self.fails(FakeAdb(screens=[screen("splash")], alive=[True], log=crash(PKG)), "FATAL EXCEPTION", "boom")
        self.assertNotIn("no node tagged", message)

    # S2-02: the screen showing is not the end of the launch; a crash a few seconds later (a server call that fails online with no backend,
    # a lazily started component) must still fail the gate.
    def test_a_crash_and_a_dead_process_two_seconds_after_the_tag_fail_the_launch(self):
        adb = FakeAdb(screens=[screen(TAG)], alive=[True, True, True, False], log=["", "", "", crash(PKG)])
        self.fails(adb, "FATAL EXCEPTION", "boom")

    def test_a_process_that_dies_quietly_after_the_tag_fails_the_launch(self):
        self.fails(FakeAdb(screens=[screen(TAG)], alive=[True, True, True, False]), "right after")

    def test_a_crash_line_alone_after_the_tag_fails_the_launch_though_the_process_lives(self):
        self.fails(FakeAdb(screens=[screen(TAG)], alive=[True], log=["", "", crash(PKG)]), "FATAL EXCEPTION")

    def test_a_healthy_launch_keeps_watching_for_the_settle_time_after_the_tag(self):
        self.assertEqual(rl.SETTLE_S, 5)
        self.assertGreaterEqual(run(FakeAdb(screens=[screen(TAG)])), rl.SETTLE_S)

    def test_the_settle_time_is_not_taken_from_the_wait_for_the_tag(self):
        adb = FakeAdb(screens=[screen("splash")] * 58 + [screen(TAG)])  # the tag shows at 58 s of 60: still a pass
        self.assertGreaterEqual(run(adb), 58 + rl.SETTLE_S)

    def test_a_crash_of_the_package_fails_even_when_the_tag_showed(self):
        self.fails(FakeAdb(screens=[screen(TAG)], log=crash(PKG)), "FATAL EXCEPTION", PKG)

    def test_a_native_crash_of_the_package_fails(self):
        log = crash(PKG, "native")
        self.assertIn("(rkebjarke.tally)", log)  # the real, truncated form
        self.fails(FakeAdb(screens=[screen(TAG)], log=log), "Fatal signal", PKG)

    def test_a_native_crash_that_names_the_full_package_fails_too(self):
        self.fails(FakeAdb(screens=[screen(TAG)], log=crash(PKG, "native-full")), "Fatal signal", PKG)

    def test_a_native_crash_of_another_package_with_a_truncated_name_does_not_fail(self):
        for other in ("com.google.android.gms", "com.android.systemui", "com.example.myapplication", PKG + ".benchmark"):
            run(FakeAdb(screens=[screen(TAG)], log=crash(other, "native")))

    def test_a_crash_of_another_package_does_not_fail(self):
        run(FakeAdb(screens=[screen(TAG)], log=crash("com.google.android.gms") + crash("com.google.android.gms", "native")))

    def test_a_crash_of_a_package_with_this_name_as_a_prefix_does_not_fail(self):
        run(FakeAdb(screens=[screen(TAG)], log=crash(PKG + ".benchmark")))

    def test_a_crash_report_is_shown_with_its_lines_but_bounded(self):
        noisy = "".join(f"12-16 10:00:00.{i:03d} 1 1 E AndroidRuntime: at frame{i}\n" for i in range(500))
        message = self.fails(FakeAdb(screens=[screen(TAG)], log=crash(PKG) + noisy), "boom")
        self.assertLessEqual(len(message.splitlines()), 40)

    def test_a_crash_while_waiting_fails_before_the_timeout(self):
        adb = FakeAdb(screens=[screen("splash")], log=crash(PKG), alive=[True, True, False])
        message = self.fails(adb, "FATAL EXCEPTION")  # the crash line is the better cause than "died"
        self.assertLess(adb.dumps, 5)
        self.assertIn("boom", message)

    def test_a_wait_of_zero_is_refused_rather_than_passing_or_failing_unlooked(self):
        with self.assertRaises(ValueError):
            run(FakeAdb(screens=[screen(TAG)]), wait=0)


class FindTags(unittest.TestCase):
    def test_tags_seen_lists_every_resource_id_once_without_the_package(self):
        xml = screen("a", f"{PKG}:id/b", "a")
        self.assertEqual(rl.tags_in(xml), ["a", "b"])

    def test_a_hierarchy_with_no_tags_has_none(self):
        self.assertEqual(rl.tags_in("<hierarchy></hierarchy>"), [])


class Cli(unittest.TestCase):
    def main(self, argv, adb):
        out, err = io.StringIO(), io.StringIO()
        clock = Clock()
        with redirect_stdout(out), redirect_stderr(err):
            code = rl.main(argv, runner=adb, sleep=clock.sleep, clock=clock)
        return code, out.getvalue(), err.getvalue()

    def apk(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        path = Path(tmp.name) / "release.apk"
        path.write_bytes(b"PK")
        return str(path)

    def test_success_is_exit_zero_and_one_line(self):
        code, out, err = self.main(["--apk", self.apk()], FakeAdb(screens=[screen(TAG)]))
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(len(out.strip().splitlines()), 1)
        self.assertIn("sign-in screen", out)

    def test_a_failed_launch_is_exit_one_with_the_cause_on_stderr(self):
        code, out, err = self.main(["--apk", self.apk()], FakeAdb(install=(1, "Failure [INSTALL_FAILED_OLDER_SDK]")))
        self.assertEqual((code, out), (1, ""))
        self.assertIn("INSTALL_FAILED_OLDER_SDK", err)

    def test_a_missing_apk_file_is_exit_one_and_adb_is_not_called(self):
        adb = FakeAdb()
        code, _, err = self.main(["--apk", "/nonexistent/release.apk"], adb)
        self.assertEqual(code, 1)
        self.assertIn("/nonexistent/release.apk", err)
        self.assertEqual(adb.calls, [])

    def test_no_apk_argument_is_a_usage_error(self):
        with self.assertRaises(SystemExit) as raised, redirect_stderr(io.StringIO()):
            rl.main([], runner=FakeAdb())
        self.assertEqual(raised.exception.code, 2)

    def test_a_wait_below_one_second_is_a_usage_error(self):
        with self.assertRaises(SystemExit) as raised, redirect_stderr(io.StringIO()):
            rl.main(["--apk", self.apk(), "--wait", "0"], runner=FakeAdb())
        self.assertEqual(raised.exception.code, 2)

    def test_the_wait_can_be_set_and_the_default_is_sixty_seconds(self):
        self.assertEqual(rl.WAIT_S, 60)
        code, _, err = self.main(["--apk", self.apk(), "--wait", "5"], FakeAdb(screens=[screen("splash")]))
        self.assertEqual(code, 1)
        self.assertIn("5 s", err)


class RealRunner(unittest.TestCase):
    def test_an_adb_that_is_not_installed_is_a_failed_call_not_a_traceback(self):
        rc, out = rl.subprocess_runner(adb="/nonexistent/adb")(["devices"])
        self.assertNotEqual(rc, 0)
        self.assertIn("/nonexistent/adb", out)

    def test_the_serial_is_passed_to_adb(self):
        with tempfile.TemporaryDirectory() as tmp:
            fake = Path(tmp) / "adb"
            fake.write_text('#!/bin/sh\necho "$@"\n')
            fake.chmod(0o755)
            rc, out = rl.subprocess_runner(adb=str(fake), serial="emulator-5554")(["devices"])
        self.assertEqual((rc, out.strip()), (0, "-s emulator-5554 devices"))


if __name__ == "__main__":
    unittest.main()
