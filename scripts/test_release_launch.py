"""Tests for scripts/release_launch.py, the release APK installed and launched on the emulator (M2-54, M2.md section 7 F7, F8).

Run: python3 -I scripts/test_release_launch.py

No device: a fake adb (a callable over the argument list, answering install, am start, pidof, uiautomator dump and logcat) and a fake
clock whose sleep advances it, so a 60 s timeout takes no time. Every way the launch can fail has its own test and must name its cause.
"""

import io
import sys
import tempfile
import unittest
from collections.abc import Sequence
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import release_launch as rl  # noqa: E402  # justified: must follow the sys.path insert above

PKG = "dk.bjarkebjarke.tally"
TAG = "signin_email_button"
START_OK = f"Starting: Intent {{ cmp={PKG}/.MainActivity }}\nStatus: ok\nLaunchState: COLD\nActivity: {PKG}/.MainActivity\nTotalTime: 812\nComplete\n"


def screen(*tags: str, package: str = PKG) -> str:
    """A uiautomator hierarchy whose nodes carry these test tags as resource ids (testTagsAsResourceId), the way Compose writes them."""
    nodes = "".join(
        f'<node index="{i}" text="" resource-id="{t}" class="android.view.View" package="{package}" bounds="[0,{i * 100}][200,{i * 100 + 90}]" />'
        for i, t in enumerate(tags)
    )
    return f"<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\">{nodes}</hierarchy>"


def crash(package: str, kind: str = "java") -> str:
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
    `logcat -d` call, the last one repeating (a crash that lands later). `exit_info` answers `dumpsys activity exit-info`."""

    def __init__(
        self,
        screens: Sequence[str | None] = (),
        alive: Sequence[bool] = (True,),
        log: str | list[str] = "",
        install: tuple[int, str] = (0, "Success\n"),
        start: tuple[int, str] = (0, START_OK),
        exit_info: tuple[int, str] = (0, ""),
        pidof: tuple[int, str] | None = None,
        logcat_rc: int = 0,
    ) -> None:
        self.exit_info, self.pidof, self.logcat_rc = exit_info, pidof, logcat_rc
        self.screens, self.alive, self.log, self.install, self.start = list(screens), list(alive), log, install, start
        self.calls: list[list[str]] = []
        self.dumps = 0
        self.pidofs = 0
        self.logcats = 0

    def __call__(self, args: list[str]) -> tuple[int, str]:
        self.calls.append(list(args))
        if args[:1] == ["install"]:
            return self.install
        if args[:3] == ["shell", "am", "start"]:
            return self.start
        if args[:2] == ["shell", "pidof"]:
            if self.pidof:
                return self.pidof
            i = min(self.pidofs, len(self.alive) - 1)
            self.pidofs += 1
            return (0, "1000\n") if self.alive[i] else (1, "")
        if args[:3] == ["exec-out", "uiautomator", "dump"]:
            i = min(self.dumps, len(self.screens) - 1)
            self.dumps += 1
            xml = self.screens[i]
            return (255, "ERROR: could not get idle state.\n") if xml is None else (0, xml)
        if args[:4] == ["shell", "dumpsys", "activity", "exit-info"]:
            return self.exit_info
        if args[:3] == ["shell", "logcat", "-d"]:
            if self.logcat_rc:
                return self.logcat_rc, "error: device offline\n"
            if isinstance(self.log, str):
                return 0, self.log
            i = min(self.logcats, len(self.log) - 1)
            self.logcats += 1
            return 0, self.log[i]
        return 0, ""

    def index(self, *prefix: str) -> int:
        return next(i for i, c in enumerate(self.calls) if c[: len(prefix)] == list(prefix))

    def ran(self, *prefix: str) -> bool:
        return any(c[: len(prefix)] == list(prefix) for c in self.calls)


class Clock:
    def __init__(self) -> None:
        self.now = 0.0

    def __call__(self) -> float:
        return self.now

    def sleep(self, seconds: float) -> None:
        self.now += seconds


def run(adb: FakeAdb, wait: int = 60) -> float:
    clock = Clock()
    rl.launch(adb, "app.apk", PKG, clock.sleep, clock, wait=wait)
    return clock.now  # the fake seconds the launch took


class Launch(unittest.TestCase):
    def fails(self, adb: FakeAdb, *words: str, wait: int = 60) -> str:
        with self.assertRaises(rl.LaunchError) as raised:
            run(adb, wait)
        for word in words:
            self.assertIn(word, str(raised.exception))
        return str(raised.exception)

    def test_the_sign_in_screen_shows_and_the_process_lives(self) -> None:
        adb = FakeAdb(screens=[screen("splash"), screen(TAG)])
        run(adb)
        self.assertTrue(adb.ran("shell", "pidof", PKG))

    def test_the_commands_run_in_order_install_clear_log_start_waiting(self) -> None:
        adb = FakeAdb(screens=[screen(TAG)])
        run(adb)
        install = adb.index("install")
        self.assertEqual(adb.calls[install], ["install", "-r", "-g", "app.apk"])
        self.assertLess(install, adb.index("shell", "logcat", "-c"))
        self.assertLess(adb.index("shell", "logcat", "-c"), adb.index("shell", "am", "start"))
        self.assertEqual(adb.calls[adb.index("shell", "am", "start")], ["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"])
        self.assertLess(adb.index("shell", "am", "start"), adb.index("exec-out", "uiautomator", "dump"))

    def test_an_earlier_install_is_removed_first(self) -> None:
        adb = FakeAdb(screens=[screen(TAG)])
        run(adb)
        self.assertLess(adb.index("uninstall", PKG), adb.index("install"))

    def test_a_tag_found_late_but_within_the_time_passes(self) -> None:
        adb = FakeAdb(screens=[screen("splash")] * 30 + [screen(TAG)])
        run(adb)

    # Each failure names its cause and does not go on to the next step.
    def test_a_failed_install_is_reported_and_nothing_is_started(self) -> None:
        adb = FakeAdb(install=(1, "adb: failed to install app.apk: Failure [INSTALL_FAILED_NO_MATCHING_ABIS]\n"))
        self.fails(adb, "install", "INSTALL_FAILED_NO_MATCHING_ABIS")
        self.assertFalse(adb.ran("shell", "am", "start"))

    def test_an_install_that_prints_failure_with_exit_zero_is_reported(self) -> None:
        adb = FakeAdb(install=(0, "Performing Streamed Install\nFailure [INSTALL_PARSE_FAILED_NO_CERTIFICATES]\n"))
        self.fails(adb, "install", "INSTALL_PARSE_FAILED_NO_CERTIFICATES")

    def test_an_activity_that_does_not_start_is_reported(self) -> None:
        adb = FakeAdb(start=(0, "Error type 3\nError: Activity class {dk.bjarkebjarke.tally/dk.bjarkebjarke.tally.MainActivity} does not exist.\n"))
        self.fails(adb, "start", "does not exist")
        self.assertFalse(adb.ran("exec-out", "uiautomator", "dump"))

    def test_a_nonzero_am_start_is_reported(self) -> None:
        self.fails(FakeAdb(start=(255, "device offline\n")), "start", "device offline")

    def test_the_tag_never_appearing_is_a_timeout_naming_the_wait_and_what_showed(self) -> None:
        message = self.fails(FakeAdb(screens=[screen("loading_indicator")]), "60 s", TAG, "loading_indicator")
        self.assertIn("sign-in", message)

    def test_another_screens_tag_alone_is_not_the_sign_in_screen(self) -> None:
        self.fails(FakeAdb(screens=[screen("home", "lists_title")]), "home", TAG)

    def test_a_tag_only_in_text_or_as_a_prefix_is_not_the_node(self) -> None:
        decoy = f'<hierarchy><node text="{TAG}" resource-id="" bounds="[0,0][1,1]"/><node resource-id="{TAG}_extra" bounds="[0,0][1,1]"/></hierarchy>'
        self.fails(FakeAdb(screens=[decoy]), TAG)

    def test_the_package_qualified_resource_id_is_accepted(self) -> None:
        run(FakeAdb(screens=[screen(f"{PKG}:id/{TAG}")]))

    def test_a_dump_that_never_reads_is_reported_as_unreadable_not_as_a_missing_tag(self) -> None:
        message = self.fails(FakeAdb(screens=[None]), "uiautomator", "unreadable")
        self.assertNotIn("tags seen", message)

    def test_a_failed_dump_between_good_ones_does_not_fail_the_launch(self) -> None:
        run(FakeAdb(screens=[None, screen("splash"), None, screen(TAG)]))

    def test_a_dump_without_a_hierarchy_counts_as_unreadable(self) -> None:
        self.fails(FakeAdb(screens=["UI hierchary dumped to: /dev/tty\n"]), "unreadable")

    def test_the_process_dying_before_the_screen_shows_fails_at_once(self) -> None:
        adb = FakeAdb(screens=[screen("splash")], alive=[True, False])
        self.fails(adb, "died")
        self.assertLess(adb.dumps, 5)

    def test_the_process_gone_when_the_tag_shows_is_reported_as_right_after(self) -> None:
        self.fails(FakeAdb(screens=[screen(TAG)], alive=[True, False]), "right after", PKG)  # S2-01: the branch after the tag

    def test_the_process_gone_at_the_first_look_is_reported_as_before(self) -> None:
        self.fails(FakeAdb(screens=[screen(TAG)], alive=[False]), "before the sign-in screen showed", PKG)

    def test_a_crash_in_logcat_when_the_wait_runs_out_is_named_not_just_the_timeout(self) -> None:
        # S2-01: the process is alive at every look (restarted, or a short-lived process of the package crashed) and no sign-in screen shows
        message = self.fails(FakeAdb(screens=[screen("splash")], alive=[True], log=crash(PKG)), "FATAL EXCEPTION", "boom")
        self.assertNotIn("no node tagged", message)

    # S2-02: the screen showing is not the end of the launch; a crash a few seconds later (a server call that fails online with no backend,
    # a lazily started component) must still fail the gate.
    def test_a_crash_and_a_dead_process_two_seconds_after_the_tag_fail_the_launch(self) -> None:
        adb = FakeAdb(screens=[screen(TAG)], alive=[True, True, True, False], log=["", "", crash(PKG)])
        self.fails(adb, "FATAL EXCEPTION", "boom")

    def test_a_process_that_dies_quietly_after_the_tag_fails_the_launch(self) -> None:
        self.fails(FakeAdb(screens=[screen(TAG)], alive=[True, True, True, False]), "right after")

    def test_a_crash_line_alone_after_the_tag_fails_the_launch_though_the_process_lives(self) -> None:
        self.fails(FakeAdb(screens=[screen(TAG)], alive=[True], log=["", "", crash(PKG)]), "FATAL EXCEPTION")

    def test_a_healthy_launch_keeps_watching_for_the_settle_time_after_the_tag(self) -> None:
        self.assertEqual(rl.SETTLE_S, 5)
        self.assertGreaterEqual(run(FakeAdb(screens=[screen(TAG)])), rl.SETTLE_S)

    def test_the_settle_time_is_not_taken_from_the_wait_for_the_tag(self) -> None:
        adb = FakeAdb(screens=[screen("splash")] * 58 + [screen(TAG)])  # the tag shows at 58 s of 60: still a pass
        self.assertGreaterEqual(run(adb), 58 + rl.SETTLE_S)

    def test_a_crash_of_the_package_fails_even_when_the_tag_showed(self) -> None:
        self.fails(FakeAdb(screens=[screen(TAG)], log=crash(PKG)), "FATAL EXCEPTION", PKG)

    def test_a_native_crash_of_the_package_fails(self) -> None:
        log = crash(PKG, "native")
        self.assertIn("(rkebjarke.tally)", log)  # the real, truncated form
        self.fails(FakeAdb(screens=[screen(TAG)], log=log), "Fatal signal", PKG)

    def test_a_native_crash_that_names_the_full_package_fails_too(self) -> None:
        self.fails(FakeAdb(screens=[screen(TAG)], log=crash(PKG, "native-full")), "Fatal signal", PKG)

    def test_a_native_crash_of_another_package_with_a_truncated_name_does_not_fail(self) -> None:
        for other in ("com.google.android.gms", "com.android.systemui", "com.example.myapplication", PKG + ".benchmark"):
            run(FakeAdb(screens=[screen(TAG)], log=crash(other, "native")))

    def test_a_crash_of_another_package_does_not_fail(self) -> None:
        run(FakeAdb(screens=[screen(TAG)], log=crash("com.google.android.gms") + crash("com.google.android.gms", "native")))

    def test_a_crash_of_a_package_with_this_name_as_a_prefix_does_not_fail(self) -> None:
        run(FakeAdb(screens=[screen(TAG)], log=crash(PKG + ".benchmark")))

    def test_a_crash_report_is_shown_with_its_lines_but_bounded(self) -> None:
        noisy = "".join(f"12-16 10:00:00.{i:03d} 1 1 E AndroidRuntime: at frame{i}\n" for i in range(500))
        message = self.fails(FakeAdb(screens=[screen(TAG)], log=crash(PKG) + noisy), "boom")
        self.assertLessEqual(len(message.splitlines()), 40)

    def test_a_crash_while_waiting_fails_before_the_timeout(self) -> None:
        adb = FakeAdb(screens=[screen("splash")], log=crash(PKG), alive=[True, True, False])
        message = self.fails(adb, "FATAL EXCEPTION")  # the crash line is the better cause than "died"
        self.assertLess(adb.dumps, 5)
        self.assertIn("boom", message)

    def test_a_wait_of_zero_is_refused_rather_than_passing_or_failing_unlooked(self) -> None:
        with self.assertRaises(ValueError):
            run(FakeAdb(screens=[screen(TAG)]), wait=0)


# M2-281 (#1481): the process gone with no crash in logcat. The line shapes are Android 14's (API 34, the job's emulator), written here by
# hand: ActivityManager and Zygote name the process or its pid, lmkd logs as lowmemorykiller.
DEATH_LOG = (
    f"12-24 16:09:40.000   500   520 I ActivityManager: Start proc 4321:{PKG}/u0a190 for next-top-activity {{{PKG}/{PKG}.MainActivity}}\n"
    "12-24 16:09:40.100   500   520 I ActivityManager: Start proc 999:com.android.other/u0a9 for service {com.android.other/.S}\n"
    f"12-24 16:09:40.500   500   900 I ActivityManager: Killing 4321:{PKG}/u0a190 (adj 0): stop {PKG} due to installPackageLI\n"
    f"12-24 16:09:40.510   300   300 I lowmemorykiller: Kill '{PKG}' (4321), uid 10190, oom_score_adj 0 to free 1000kB\n"
    "12-24 16:09:40.520   310   310 I Zygote  : Process 4321 exited due to signal 9 (Killed)\n"
    "12-24 16:09:40.530   310   310 I Zygote  : Process 43210 exited due to signal 11 (Segmentation fault)\n"
    f"12-24 16:09:40.540   500   900 I ActivityManager: Process {PKG} (pid 4321) has died: fg  TOP\n"
    f"12-24 16:09:40.550  4321  4321 D Tally   : {PKG} chatter\n"
)
EXIT_INFO = f"""ACTIVITY MANAGER PROCESS EXIT INFO (dumpsys activity exit-info)
Last Timestamp of Persistence Into Persistent Storage: 2026-12-24 16:09:30.000
  package: {PKG}
    Historical Process Exit for uid=10190
        ApplicationExitInfo #0:
          timestamp=2026-12-24 16:09:40.540 pid=4321 realUid=10190 packageUid=10190 definingUid=10190 user=0
          process={PKG} reason=10 (USER REQUESTED) subreason=0 (UNKNOWN) status=0
          importance=100 pss=0.00 rss=0.00 description=installPackageLI state=empty trace=null
"""


class Died(unittest.TestCase):
    def message(self, **kwargs: Any) -> str:
        kwargs.setdefault("screens", [screen("splash")])
        kwargs.setdefault("alive", [False])
        with self.assertRaises(rl.LaunchError) as raised:
            run(FakeAdb(**kwargs))
        return str(raised.exception)

    def test_the_log_lines_of_the_system_about_the_process_are_in_the_message(self) -> None:
        message = self.message(log=DEATH_LOG)
        for words in ("died before", "Start proc 4321", "Killing 4321", "lowmemorykiller: Kill", "Process 4321 exited due to signal 9", "has died: fg"):
            self.assertIn(words, message)

    def test_lines_about_other_processes_and_from_other_tags_are_left_out(self) -> None:
        message = self.message(log=DEATH_LOG)
        for words in ("com.android.other", "Process 43210", "chatter"):
            self.assertNotIn(words, message)

    def test_the_exit_reason_is_read_for_the_package_and_shown(self) -> None:
        adb = FakeAdb(screens=[screen("splash")], alive=[False], exit_info=(0, EXIT_INFO))
        with self.assertRaises(rl.LaunchError) as raised:
            run(adb)
        self.assertTrue(adb.ran("shell", "dumpsys", "activity", "exit-info", PKG))
        self.assertIn("reason=10 (USER REQUESTED)", str(raised.exception))
        self.assertIn("description=installPackageLI", str(raised.exception))

    def test_the_answer_of_pidof_and_of_am_start_are_shown(self) -> None:
        message = self.message()
        self.assertIn("pidof: exit 1, no output", message)
        self.assertIn("LaunchState: COLD", message)

    def test_a_pidof_that_answers_again_is_said_and_the_launch_still_fails(self) -> None:
        adb = FakeAdb(screens=[screen(TAG)], alive=[False, True])
        with self.assertRaises(rl.LaunchError) as raised:
            run(adb)
        self.assertIn("died before", str(raised.exception))
        self.assertIn("pidof again 1 s later: exit 0, 1000", str(raised.exception))
        self.assertEqual(adb.dumps, 0)  # no second chance: the wait for the screen does not go on

    def test_a_process_still_gone_is_said_to_be(self) -> None:
        self.assertIn("pidof again 1 s later: exit 1, no output", self.message())

    def test_a_death_after_the_tag_is_explained_too(self) -> None:
        message = self.message(screens=[screen(TAG)], alive=[True, False], log=DEATH_LOG)
        self.assertIn("right after", message)
        self.assertIn("Killing 4321", message)

    def test_a_crash_that_lands_after_the_first_read_of_the_log_is_still_the_cause(self) -> None:
        message = self.message(log=["", crash(PKG)])
        self.assertIn("FATAL EXCEPTION", message)
        self.assertIn("crashed at launch", message)

    def test_nothing_found_is_said_rather_than_left_blank(self) -> None:
        message = self.message()
        self.assertIn("system log: no lines", message)
        self.assertIn("exit-info: no record", message)

    def test_a_command_that_fails_is_said_with_its_output(self) -> None:
        message = self.message(exit_info=(255, "error: device offline\n"))
        self.assertIn("exit-info: failed (exit 255: error: device offline)", message)

    def test_the_message_is_bounded(self) -> None:
        noisy = "".join(f"12-24 16:09:40.{i:03d} 1 1 I ActivityManager: Killing {i}:{PKG}/u0a1 {'x' * 1000}\n" for i in range(500))
        records = "".join(f"          process={PKG} reason={i} (OTHER)\n" for i in range(500))
        message = self.message(log=noisy, exit_info=(0, records))
        self.assertLessEqual(len(message.splitlines()), 45)
        self.assertLessEqual(max(map(len, message.splitlines())), 320)
        self.assertIn("Killing 499:", message)  # the latest of the log
        self.assertIn("reason=0 (", message)  # exit-info lists the newest first

    def test_a_log_that_cannot_be_read_is_said_to_be_not_empty(self) -> None:
        message = self.message(logcat_rc=255)
        self.assertIn("system log: failed (exit 255: error: device offline)", message)
        self.assertNotIn("no lines", message)

    def test_a_pidof_that_fails_is_not_called_a_death_and_still_fails(self) -> None:
        message = self.message(pidof=(255, "error: device offline\n"))
        self.assertIn("could not be checked before the sign-in screen showed", message)
        self.assertNotIn("died", message)

    # Each way a line can name the process, without the `Start proc` line that would give the pid away.
    def test_each_line_that_gives_a_pid_is_enough_to_find_the_lines_that_name_only_it(self) -> None:
        for giver in (f"ActivityManager: Killing 77:{PKG}/u0a1 (adj 0): x", f"ActivityManager: Process {PKG} (pid 77) has died"):
            log = f"12-24 1 1 I {giver}\n12-24 1 1 I Zygote  : Process 77 exited\n12-24 1 1 I lmkd    : Reaped (77)\n"
            self.assertEqual(rl.system_lines(log, PKG), log.splitlines(), giver)

    def test_a_longer_package_name_is_not_this_package(self) -> None:
        log = f"1 I ActivityManager: Start proc 5:{PKG}.dev/u0a1 for x\n1 I ActivityManager: Killing 6:x.{PKG}/u0a1\n1 I Zygote: Process 5 exited\n"
        self.assertEqual(rl.system_lines(log, PKG), [])

    def test_the_activity_task_manager_is_read_too(self) -> None:
        line = f"1 W ActivityTaskManager: Force removing ActivityRecord{{1 u0 {PKG}/.MainActivity}}: app died, no saved state"
        self.assertEqual(rl.system_lines(line, PKG), [line])

    def test_the_log_is_read_again_only_after_a_second(self) -> None:
        clock = Clock()
        with self.assertRaises(rl.LaunchError):
            rl.launch(FakeAdb(alive=[False]), "app.apk", PKG, clock.sleep, clock)
        self.assertEqual(clock.now, 1)

    def test_a_healthy_launch_reads_no_exit_info(self) -> None:
        adb = FakeAdb(screens=[screen(TAG)])
        run(adb)
        self.assertFalse(adb.ran("shell", "dumpsys"))


class FindTags(unittest.TestCase):
    def test_tags_seen_lists_every_resource_id_once_without_the_package(self) -> None:
        xml = screen("a", f"{PKG}:id/b", "a")
        self.assertEqual(rl.tags_in(xml), ["a", "b"])

    def test_a_hierarchy_with_no_tags_has_none(self) -> None:
        self.assertEqual(rl.tags_in("<hierarchy></hierarchy>"), [])


class Cli(unittest.TestCase):
    def main(self, argv: list[str], adb: FakeAdb) -> tuple[int, str, str]:
        out, err = io.StringIO(), io.StringIO()
        clock = Clock()
        with redirect_stdout(out), redirect_stderr(err):
            code = rl.main(argv, runner=adb, sleep=clock.sleep, clock=clock)
        return code, out.getvalue(), err.getvalue()

    def apk(self) -> str:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        path = Path(tmp.name) / "release.apk"
        path.write_bytes(b"PK")
        return str(path)

    def test_success_is_exit_zero_and_one_line(self) -> None:
        code, out, err = self.main(["--apk", self.apk()], FakeAdb(screens=[screen(TAG)]))
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(len(out.strip().splitlines()), 1)
        self.assertIn("sign-in screen", out)

    def test_a_failed_launch_is_exit_one_with_the_cause_on_stderr(self) -> None:
        code, out, err = self.main(["--apk", self.apk()], FakeAdb(install=(1, "Failure [INSTALL_FAILED_OLDER_SDK]")))
        self.assertEqual((code, out), (1, ""))
        self.assertIn("INSTALL_FAILED_OLDER_SDK", err)

    def test_a_missing_apk_file_is_exit_one_and_adb_is_not_called(self) -> None:
        adb = FakeAdb()
        code, _, err = self.main(["--apk", "/nonexistent/release.apk"], adb)
        self.assertEqual(code, 1)
        self.assertIn("/nonexistent/release.apk", err)
        self.assertEqual(adb.calls, [])

    def test_no_apk_argument_is_a_usage_error(self) -> None:
        with self.assertRaises(SystemExit) as raised, redirect_stderr(io.StringIO()):
            rl.main([], runner=FakeAdb())
        self.assertEqual(raised.exception.code, 2)

    def test_a_wait_below_one_second_is_a_usage_error(self) -> None:
        with self.assertRaises(SystemExit) as raised, redirect_stderr(io.StringIO()):
            rl.main(["--apk", self.apk(), "--wait", "0"], runner=FakeAdb())
        self.assertEqual(raised.exception.code, 2)

    def test_the_wait_can_be_set_and_the_default_is_sixty_seconds(self) -> None:
        self.assertEqual(rl.WAIT_S, 60)
        code, _, err = self.main(["--apk", self.apk(), "--wait", "5"], FakeAdb(screens=[screen("splash")]))
        self.assertEqual(code, 1)
        self.assertIn("5 s", err)


class RealRunner(unittest.TestCase):
    def test_an_adb_that_is_not_installed_is_a_failed_call_not_a_traceback(self) -> None:
        rc, out = rl.subprocess_runner(adb="/nonexistent/adb")(["devices"])
        self.assertNotEqual(rc, 0)
        self.assertIn("/nonexistent/adb", out)

    def test_the_serial_is_passed_to_adb(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            fake = Path(tmp) / "adb"
            fake.write_text('#!/bin/sh\necho "$@"\n')
            fake.chmod(0o755)
            rc, out = rl.subprocess_runner(adb=str(fake), serial="emulator-5554")(["devices"])
        self.assertEqual((rc, out.strip()), (0, "-s emulator-5554 devices"))


# trace: M2-281.1
# The wait that ends on Android's "not responding" dialog (#1481's study, section 4): the tags alone do not say which app did not respond.
# The dialog's title id and the log line are Android's, written here by hand.
ANR_LINE = f"ANR in {PKG} ({PKG}/.MainActivity)"
ANR_LOG = (
    f"12-24 13:49:00.000   500   520 E ActivityManager: {ANR_LINE}\n"
    "12-24 13:49:00.001   500   520 E ActivityManager: PID: 4321\n"
    f"12-24 13:49:00.002  4321  4321 D Tally   : saw ANR in chatter\n"
)


def dialog(title: str) -> str:
    return (
        '<hierarchy rotation="0">'
        f'<node text="{title}" resource-id="android:id/alertTitle" package="android" />'
        '<node text="Close app" resource-id="android:id/aerr_close" package="android" />'
        '<node text="Wait" resource-id="android:id/aerr_wait" package="android" /></hierarchy>'
    )


class Decoding(unittest.TestCase):
    def test_output_cut_inside_a_character_is_read_not_raised(self) -> None:
        # logcat can cut a long line in the middle of a character: a strict decode would lose the whole failure message
        run = rl.subprocess_runner(sys.executable)
        rc, out = run(["-I", "-c", "import sys; sys.stdout.buffer.write(b'ANR in x \\xe2\\x82')"])
        self.assertEqual(rc, 0)
        self.assertTrue(out.startswith("ANR in x "), out)


class NotResponding(unittest.TestCase):
    def message(self, **kwargs: Any) -> str:
        with self.assertRaises(rl.LaunchError) as raised:  # it must still fail
            run(FakeAdb(**kwargs), wait=5)
        return str(raised.exception)

    def test_the_dialog_title_and_the_anr_line_of_the_log_are_in_the_failure(self) -> None:
        message = self.message(screens=[dialog("Pixel Launcher isn&apos;t responding")], log=ANR_LOG)
        for words in ("no sign-in screen within 5 s", "aerr_wait", 'dialog title: "Pixel Launcher isn\'t responding"', ANR_LINE):
            self.assertIn(words, message)
        for words in ("chatter", "PID: 4321", "Close app"):
            self.assertNotIn(words, message)

    def test_a_dialog_then_unreadable_dumps_keeps_the_title(self) -> None:
        message = self.message(screens=[dialog("Tally keeps stopping"), None])
        self.assertIn('dialog title: "Tally keeps stopping"', message)

    def test_a_dialog_gone_from_the_last_readable_screen_is_not_named(self) -> None:
        self.assertNotIn("dialog title", self.message(screens=[dialog("Tally keeps stopping"), screen("splash")]))

    def test_the_title_is_put_on_one_line(self) -> None:
        message = self.message(screens=[dialog("Pixel Launcher&#10;   isn&apos;t responding")])
        self.assertIn('dialog title: "Pixel Launcher isn\'t responding"', message)

    def test_an_empty_title_names_nothing(self) -> None:
        self.assertNotIn("dialog title", self.message(screens=[dialog("")]))

    def test_dumps_that_never_read_still_give_the_anr_line(self) -> None:
        message = self.message(screens=[None], log=ANR_LOG)
        self.assertIn("unreadable", message)
        self.assertIn(ANR_LINE, message)

    def test_no_dialog_and_no_anr_say_no_more_than_that(self) -> None:
        message = self.message(screens=[screen("splash")])
        self.assertNotIn("dialog title", message)
        self.assertIn("ANR lines: none since the log was cleared, just before the start", message)

    def test_a_log_that_cannot_be_read_is_said_not_taken_for_no_anr(self) -> None:
        message = self.message(screens=[screen("splash")], logcat_rc=1)
        self.assertIn("ANR lines: failed (exit 1: error: device offline)", message)

    def test_the_title_and_the_lines_are_bounded(self) -> None:
        many = "".join(f"12-24 13:49:{i:02d}.000 500 520 E ActivityManager: ANR in com.example.app{i}\n" for i in range(40))
        message = self.message(screens=[dialog("x" * 5000)], log=many)
        self.assertIn("com.example.app39", message)
        self.assertNotIn("com.example.app0\n", message)
        self.assertLessEqual(max(len(line) for line in message.splitlines()), 600)


if __name__ == "__main__":
    unittest.main()
