"""M1-252 (#937 M5, proposal 5): ~/.claude, config.worktree, extensions.* and core.hooksPath in any config, git send-pack,
git checkout-index -f, git worktree remove --force, and the branch a `git switch`/`git checkout` earlier on the same line moves to.
Run: python3 -I -m unittest discover -s scripts/hooks"""

import tempfile
import unittest

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)
from test_guard_round1 import Base
from test_pretooluse_guard import TOOLING, repo, run


class Hardening5(Base):
    def edit_denied(self, path: str, env: dict[str, str] | None = None) -> int:
        return run("Edit", {"file_path": path}, self.d, env)

    def test_home_claude_dir_is_never_writable(self) -> None:
        home = tempfile.mkdtemp()
        env = {"HOME": home}
        cmds = [
            "echo x > ~/.claude/settings.json",
            "rm -rf ~/.claude",
            "touch ~/.claude/settings.local.json",
            "cp /dev/null $HOME/.claude/settings.json",
            'echo x > "$HOME/.claude/CLAUDE.md"',
            "echo x > ${HOME}/.claude/hooks/a.sh",
            f"mv /tmp/x {home}/.claude/settings.json",
            "sed -i s/a/b/ ~/.claude/settings.json",
            "tee ~/.claude/settings.json",
        ]
        for c in cmds:
            for tooling in ({}, TOOLING):
                with self.subTest(c=c, tooling=bool(tooling)):
                    self.assertEqual(self.bash(c, {**env, **tooling}), 2)
        for tool in ("Edit", "Write", "MultiEdit"):
            for tooling in ({}, TOOLING):
                with self.subTest(tool=tool, tooling=bool(tooling)):
                    self.assertEqual(run(tool, {"file_path": f"{home}/.claude/settings.json"}, self.d, {**env, **tooling}), 2)
        self.assertEqual(run("NotebookEdit", {"notebook_path": f"{home}/.claude/n.ipynb"}, self.d, env), 2)
        for c in ["cat ~/.claude/settings.json", "echo x > ~/.claudex/f", "touch ~/notes.txt", "echo x > ~/dot.claude/f", "ls $HOME/.claude"]:
            with self.subTest(c=c):
                self.assertEqual(self.bash(c, env), 0)
        self.assertEqual(run("Edit", {"file_path": f"{home}/notes.txt"}, self.d, env), 0)

    def test_config_worktree_is_never_writable(self) -> None:
        cmds = [
            "echo x > .git/config.worktree",
            "touch .git/config.worktree",
            "echo x > .git/worktrees/w/config.worktree",
            "cp /tmp/x .git/config.worktree",
            "sed -i s/a/b/ .git/config.worktree",
            f"echo x > {self.d}/.git/config.worktree",
        ]
        self.deny(cmds)
        for env in (None, TOOLING):
            with self.subTest(env=env):
                self.assertEqual(self.edit_denied(f"{self.d}/.git/config.worktree", env), 2)
                self.assertEqual(self.edit_denied(f"{self.d}/.git/worktrees/w/config.worktree", env), 2)
        self.allow(["cat .git/config.worktree", "echo x > .git/info/exclude", "echo x > config.worktree.md"])

    def test_extensions_and_hookspath_in_any_config(self) -> None:
        env_forms = [
            "GIT_CONFIG_PARAMETERS=\"'extensions.worktreeConfig'='true'\" git status",
            "env GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=extensions.worktreeConfig GIT_CONFIG_VALUE_0=true git status",
            "export GIT_CONFIG_PARAMETERS=\"'extensions.objectFormat'='sha256'\"; git status",
            "GIT_CONFIG_PARAMETERS=\"'core.hooksPath'='/x'\" git status",
        ]
        self.deny(
            [
                "git -c extensions.worktreeConfig=true status",
                "git -c Extensions.WorktreeConfig=true log",
                "git -cextensions.x=1 status",
                "git --config-env=extensions.worktreeConfig=V status",
                "git config extensions.worktreeConfig true",
                "git config --worktree extensions.worktreeConfig true",
                "git config --global extensions.worktreeConfig true",
                "git config --local extensions.worktreeConfig true",
                "git config --file /tmp/c extensions.worktreeConfig true",
                "git config --worktree core.hooksPath /x",
                "git config --global core.hooksPath /x",
                "git config --file /tmp/c core.hooksPath /x",
                "git config -f /tmp/c core.hooksPath /x",
                "git -c core.hooksPath=/x commit -m x",
                "git -c Core.HooksPath=/x commit -m x",
                "git -c core.hooks${x}Path=/x commit -m x",
                *env_forms,
            ]
        )
        self.allow(["git config --get extensions.worktreeConfig", "git config user.name", "git -c user.name=t status", "git config --list"])

    def test_send_pack_is_denied_because_it_skips_the_pre_push_hook(self) -> None:
        self.deny(
            [
                "git send-pack origin work",
                "git send-pack --force origin work",
                "git send-pack origin main",
                "git send-pack --all origin",
                "git send-pack --mirror origin",
                "git send-pack origin +work:work",
                "git send-pack origin",
                "git send-pack --stdin origin",
                "git -C . send-pack origin work",
                "git send-pack ../other.git work",
                "xargs git send-pack origin",
                "git send-pack$X origin work",
            ]
        )

    def test_checkout_index_force_loses_work(self) -> None:
        self.deny(
            [
                "git checkout-index -f -a",
                "git checkout-index --force --all",
                "git checkout-index -fa",
                "git checkout-index -af",
                "git checkout-index -f f.txt",
                "git checkout-index --force f.txt",
                "git checkout-index --forc f.txt",
                "git checkout-index $X",
                "git checkout-index -a $X",
            ],
            d=self.dirty,
        )
        self.allow(["git checkout-index -a", "git checkout-index f.txt", "git checkout-index -f -a"], d=repo())  # nothing to lose in a clean tree
        self.allow(["git checkout-index -a", "git checkout-index --prefix=/tmp/x/ f.txt"], d=self.dirty)

    def test_worktree_remove_force_is_denied(self) -> None:
        self.deny(
            [
                "git worktree remove --force ../w",
                "git worktree remove -f ../w",
                "git worktree remove -ff ../w",
                "git worktree remove --force --force ../w",
                "git worktree remove ../w --force",
                "git worktree remove --for ../w",
                "git -C . worktree remove -f ../w",
            ]
        )
        self.allow(["git worktree remove ../w", "git worktree list", "git worktree add ../w", "git worktree prune"])

    def test_the_branch_after_a_switch_or_checkout_on_the_same_line(self) -> None:
        self.deny(
            [
                "git switch main && git push",
                "git checkout main && git push origin HEAD",
                "git checkout main; git push origin @",
                "git switch master; git push -u origin HEAD",
                "git switch refs/heads/main && git push origin HEAD",
                "B=main; git checkout $B; git push",
                "git switch - && git push",
                "git checkout - && git push origin HEAD",
                "git checkout @{-1} && git push",
                "git switch $B && git push",
                "git checkout -B main origin/main && git push",
                "git switch -C main && git push origin HEAD",
                "git switch main && git reset --hard origin/main",
                "git checkout main && git reset --hard HEAD~1",
                "(git switch main) && git push",
                "cd . && git switch main && git push",
                "bash -c 'git switch main && git push'",
                "git switch main && git -C . push",
            ]
        )
        self.allow(
            [
                "git switch other && git push origin HEAD",
                "git switch other && git push",
                "git checkout other; git push origin HEAD",
                "git switch -c feature && git push -u origin HEAD",
                "git checkout -b feature && git push -u origin HEAD",
                "git checkout work && git push origin HEAD",
                "git switch main",
                "git switch main && git status",
                "git push origin HEAD",
            ]
        )


if __name__ == "__main__":
    unittest.main()
