"""Runners of a command string or a program (#283, R1-10 of #252): flock -c, su -c, runuser, chroot, setpriv, nsenter and unshare run
what they are given, so the guard reads it like any other command. Each deny form has an allowed neighbour.
Run: python3 -I -m unittest discover -s scripts/hooks"""

import unittest

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)
from test_pretooluse_guard import TOOLING
from test_pretooluse_guard import repo as _repo
from test_pretooluse_guard import run as _run

PUSH = "git push --force origin work"
COMMIT = "git commit --no-verify -m x"


def repo() -> str:
    return str(_repo())


def run(tool: str, tool_input: dict[str, str], cwd: str, env: dict[str, str] | None = None) -> int:
    return int(_run(tool, tool_input, cwd, env))


class Runners(unittest.TestCase):
    d: str

    @classmethod
    def setUpClass(cls) -> None:
        cls.d = repo()

    def bash(self, c: str, env: dict[str, str] | None = None) -> int:
        return run("Bash", {"command": c}, self.d, env)

    def deny(self, cmds: list[str]) -> None:
        for c in cmds:
            for env in (None, TOOLING):
                with self.subTest(c=c, env=env):
                    self.assertEqual(self.bash(c, env), 2)

    def allow(self, cmds: list[str]) -> None:
        for c in cmds:
            with self.subTest(c=c):
                self.assertEqual(self.bash(c), 0)

    def test_a_command_string_given_to_a_runner_is_checked(self) -> None:
        self.deny(
            [
                f"flock /tmp/lk -c '{PUSH}'",
                f"flock -n /tmp/lk --command '{PUSH}'",
                f"flock /tmp/lk --command='{PUSH}'",
                f"flock -w 5 /tmp/lk -c '{COMMIT}'",
                f"flock --com '{PUSH}' /tmp/lk",
                f"flock -nc '{PUSH}' /tmp/lk",
                f"su -c '{PUSH}'",
                f"su -c '{PUSH}' bob",
                f"su bob -c '{PUSH}'",
                f"su -lc '{PUSH}' bob",
                f"su - bob --command '{PUSH}'",
                f"su -s /bin/sh -c '{COMMIT}' bob",
                f"su --session-command='{PUSH}' bob",
                f"runuser -u bob -- {PUSH}",
                f"runuser bob -c '{PUSH}'",
                f"runuser -l bob -c '{COMMIT}'",
                f"sudo su -c '{PUSH}'",
                f"timeout 5 su -c '{PUSH}'",
                "su --c 'git push --force origin work'",
                f"runuser --c '{PUSH}' bob",
                "su -ls /usr/bin/git root -- push --force origin work",
                "su -mps /usr/bin/git root -- push --force origin work",
                "runuser -ls /usr/bin/git bob -- push --force origin work",
                "su -lsX/usr/bin/git root -- push --force origin work",
                "su -s /usr/bin/git root -- push --force origin work",
                "runuser --shell=/usr/bin/git bob push --force origin work",
                "su -c 'git push origin main'",
                "flock /tmp/lk -c 'git reset --hard; git push origin main'",
            ]
        )

    def test_a_program_run_by_a_runner_is_checked(self) -> None:
        self.deny(
            [
                f"chroot / {PUSH}",
                f"chroot --userspec=bob:bob / {PUSH}",
                f"chroot --userspec bob / {PUSH}",
                f"chroot --groups a,b / {COMMIT}",
                f"setpriv --reuid 1000 {PUSH}",
                f"setpriv --reuid=1000 --regid=1000 --clear-groups {PUSH}",
                f"setpriv --no-new-privs {COMMIT}",
                f"nsenter -t 1 -m {PUSH}",
                f"nsenter --target 1 --mount {PUSH}",
                f"nsenter --target=1 --net=/run/n {PUSH}",
                f"nsenter -m/tmp/t {PUSH}",
                f"nsenter -mt {PUSH}",
                f"nsenter -S 0 -G 0 {COMMIT}",
                f"unshare -m {PUSH}",
                f"unshare --mount --pid --fork {PUSH}",
                f"unshare --map-user 1000 {PUSH}",
                f"unshare -r -- {PUSH}",
                f"unshare --propagation private {COMMIT}",
                f"unshare -mu/tmp/u {PUSH}",
                f"unshare --kill-child {PUSH}",
                "unshare -r git push origin main",
                "chroot / git push origin main",
            ]
        )

    def test_the_allowed_neighbours(self) -> None:
        self.allow(
            [
                "flock /tmp/lk -c 'git status'",
                "flock -n /tmp/lk git status",
                "flock --command='git log -1' /tmp/lk",
                "su -c 'git status' bob",
                "su -s /bin/bash -c 'git status' bob",
                "su -ls /bin/bash bob -c ls",
                "su --shell=/bin/sh bob -c ls",
                "su bob -c 'git diff'",
                "su -lc 'ls' bob",
                "runuser -u bob -- git status",
                "runuser bob -c 'git status'",
                "chroot / git status",
                "chroot --userspec=bob:bob / ls",
                "setpriv --reuid 1000 git status",
                "setpriv --no-new-privs git log",
                "nsenter -t 1 -m git status",
                "nsenter -m/tmp/t git status",
                "nsenter --target=1 --net=/run/n ls",
                "unshare -m git status",
                "unshare -r -- git log",
                "unshare --propagation private git diff",
                "unshare -mu/tmp/u git status",
                "flock /tmp/lk git commit -c HEAD",
                "echo flock -c 'git push --force'",
            ]
        )

    def test_a_runner_does_not_hide_a_process_file_write(self) -> None:
        self.assertEqual(self.bash("flock /tmp/lk -c 'rm CLAUDE.md'"), 2)
        self.assertEqual(self.bash("su -c 'rm CLAUDE.md' bob"), 2)
        self.assertEqual(self.bash("chroot / rm CLAUDE.md"), 2)
        self.assertEqual(self.bash("flock /tmp/lk -c 'rm CLAUDE.md'", TOOLING), 0)
        self.assertEqual(self.bash("flock /tmp/lk -c 'ls'"), 0)


if __name__ == "__main__":
    unittest.main()
