"""Fix round 1 of #942 (M1-252): R1-02 (the branch a switch, checkout, branch -M or symbolic-ref moves to, seen from every directory of the
repository) and R1-03 (~/.claude written through its parent directory, and git clone into it). Run: python3 -I -m unittest discover -s scripts/hooks"""

import os
import tempfile
import unittest

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)
from test_guard_round1 import Base
from test_pretooluse_guard import TOOLING
from test_pretooluse_guard import run as _run


def run(tool: str, tool_input: dict[str, str], cwd: str, env: dict[str, str] | None = None) -> int:
    return int(_run(tool, tool_input, cwd, env))  # type: ignore[no-untyped-call]  # justified: test_pretooluse_guard is not typed yet


class Round1Fixes(Base):
    d: str

    @classmethod
    def setUpClass(cls) -> None:
        super().setUpClass()  # type: ignore[no-untyped-call]  # justified: test_guard_round1 is not typed yet
        os.makedirs(os.path.join(cls.d, "sub"), exist_ok=True)

    def bash(self, c: str, env: dict[str, str] | None = None, d: str | None = None) -> int:
        return int(super().bash(c, env, d))  # type: ignore[no-untyped-call]  # justified: test_guard_round1 is not typed yet

    def deny(self, cmds: list[str], both: bool = True, d: str | None = None) -> None:
        super().deny(cmds, both, d)  # type: ignore[no-untyped-call]  # justified: test_guard_round1 is not typed yet

    def allow(self, cmds: list[str], d: str | None = None) -> None:
        super().allow(cmds, d)  # type: ignore[no-untyped-call]  # justified: test_guard_round1 is not typed yet

    def test_r1_02_the_branch_moves_the_guard_could_not_follow(self) -> None:
        self.deny(
            [
                "git switch main && cd sub && git push origin HEAD",
                "git switch main && git -C sub push origin HEAD",
                "git switch main && (cd sub; git push)",
                "git switch --force-create=main && git push origin HEAD",
                "git switch --create=main && git push origin HEAD",
                "git checkout -fBmain && git push origin HEAD",
                "git checkout -fbmain && git push origin HEAD",
                "git switch -fc main && git push origin HEAD",
                "git branch -M main && git push origin HEAD",
                "git branch -m main && git push origin HEAD",
                "git branch --move main && git push",
                "git branch -m work main && git push origin HEAD",
                "git symbolic-ref HEAD refs/heads/main && git push origin HEAD",
                "git symbolic-ref HEAD refs/heads/main; git reset --hard origin/main",
                "git symbolic-ref HEAD $B && git push",
            ]
        )
        self.allow(
            [
                "git switch other && cd sub && git push origin HEAD",
                "git switch --create=feature && git push -u origin HEAD",
                "git checkout -fBfeature && git push origin HEAD",
                "git branch -m renamed && git push origin HEAD",
                "git branch -M renamed && git push origin HEAD",
                "git symbolic-ref HEAD refs/heads/other && git push origin HEAD",
                "git symbolic-ref HEAD",
                "git branch -m",
            ]
        )

    def test_r1_03_home_claude_through_its_parent_and_git_clone(self) -> None:
        home = tempfile.mkdtemp()
        os.makedirs(os.path.join(home, "notes"))
        env = {"HOME": home}
        out = tempfile.mkdtemp()  # a sibling of the home directory, not its parent (a temp HOME sits under /tmp, which would then be an ancestor)
        deny = [
            "cp -r /tmp/s/.claude ~/",
            "cp -r /tmp/s/.claude ~",
            f"cp -r /tmp/s/.claude {home}",
            "mv /tmp/s/.claude ~/",
            "rsync -a /tmp/s/ ~/",
            "cp -t ~ /tmp/s/x",
            "tar xf /tmp/a.tar -C ~",
            "tar -xf /tmp/a.tar --directory=$HOME",
            "tar --extract -f /tmp/a.tar -C ~/",
            "unzip -o /tmp/a.zip -d ~",
            "git clone -q /tmp/r ~/.claude/skills/x",
            "git clone /tmp/r $HOME/.claude",
            "install -m 600 /tmp/s ~/",
        ]
        for c in deny:
            for tooling in ({}, TOOLING):
                with self.subTest(c=c, tooling=bool(tooling)):
                    self.assertEqual(self.bash(c, {**env, **tooling}), 2)
        for c in ["cp x ~/notes/", f"cp -r d {out}/", f"tar xf /tmp/a.tar -C {out}", f"unzip -o /tmp/a.zip -d {out}", "tar czf /tmp/a.tgz ~/notes",
                  f"git clone /tmp/r {out}/r2", "git clone /tmp/r ~/notes/r", "unzip -l /tmp/a.zip", "ls ~", "cat ~/.claude/settings.json"]:
            with self.subTest(c=c):
                self.assertEqual(self.bash(c, env), 0)
        self.assertEqual(run("Edit", {"file_path": f"{home}/notes/a.txt"}, self.d, env), 0)

    def test_r2_07_worktrees_under_dot_claude_are_allowed_in_a_normal_session(self) -> None:
        """R2-07 of #942: clone and worktree targets are judged against ~/.claude and git internals only, not the repo process files."""
        for c in ["git worktree add .claude/worktrees/r2 HEAD", "git worktree remove .claude/worktrees/w",
                  f"git worktree add {self.d}/.claude/worktrees/w HEAD", f"git worktree remove {self.d}/.claude/worktrees/w",
                  "git clone /tmp/r .claude/worktrees/c"]:
            for env in (None, TOOLING):
                with self.subTest(c=c, env=env):
                    self.assertEqual(self.bash(c, env), 0)
        self.deny(["git worktree add .git/hooks/w HEAD", "git clone /tmp/r .git/hooks/x"])


if __name__ == "__main__":
    unittest.main()
