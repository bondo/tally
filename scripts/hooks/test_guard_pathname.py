"""Brace, pathname and tilde expansion before the git and protected-path checks (#284, R2-11 and R3-10 of #252). The shell expands {a,b} and
{x..y}, then ~+ and ~-, then globs, after the guard has read the line, so a flag or a process file can hide in them.
Run: python3 -I -m unittest discover -s scripts/hooks"""

import json
import os
import subprocess
import sys
import time
import unittest

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)
from test_pretooluse_guard import GUARD, TOOLING, clean_env, repo, run


def bounded(c: str, d: str) -> int | str:
    """The guard's exit code for c in d, or "timeout" when it takes more than 10 s (a hook that hangs loses its verdict)."""
    try:
        return subprocess.run(
            [sys.executable, "-I", GUARD],
            input=json.dumps({"tool_name": "Bash", "tool_input": {"command": c}, "cwd": d}),
            capture_output=True,
            text=True,
            env=clean_env(None),
            timeout=10,
        ).returncode
    except subprocess.TimeoutExpired:
        return "timeout"


class Pathname(unittest.TestCase):
    d: str

    @classmethod
    def setUpClass(cls) -> None:
        cls.d = repo()
        for name in ("CLAUDE.md", "REVIEW.md", "notes.md", "x.md"):
            open(os.path.join(cls.d, name), "w").close()
        for name in (".claude", "agents", "docs"):
            os.makedirs(os.path.join(cls.d, name))

    def bash(self, c: str, env: dict[str, str] | None = None) -> int:
        return run("Bash", {"command": c}, self.d, env)

    def deny(self, cmds: list[str], both: bool = True) -> None:
        for c in cmds:
            for env in (None, TOOLING) if both else (None,):
                with self.subTest(c=c, env=env):
                    self.assertEqual(self.bash(c, env), 2)

    def allow(self, cmds: list[str], env: dict[str, str] | None = None) -> None:
        for c in cmds:
            with self.subTest(c=c, env=env):
                self.assertEqual(self.bash(c, env), 0)

    def test_a_brace_expansion_cannot_hide_a_git_flag_or_a_branch(self) -> None:
        self.deny(
            [
                "git push {--force,origin} work",
                "git commit -m x {--no-verify,}",
                "watch git push {--force,origin} work",
                "git push --force{,-with-lease} origin work",
                "git push {-f,} origin work",
                "git push origin work{,:main}",
                "git push origin {work,main}",
                "git commit {--no-verify,--amend} -m x",
                "git push origin {a..b}{,:main}",
                "xargs git push {--force,}",
                "env git push {--force,origin} work",
                "nice {git,push} --force origin work",
            ]
        )

    def test_an_expansion_that_bash_does_not_make_stays_a_literal_word(self) -> None:
        self.allow(
            [
                "echo {a,b}",
                "find . -exec ls {} +",
                "git status {}",
                "git push origin work",
                "git commit -m '{--no-verify,}'",
                'git commit -m "x {--no-verify,}"',
                "git commit -m x '{--no-verify,}'",
                "git commit -m x {--no-verify}",
                "git log {--oneline}",
                "git log {--oneline,--stat}",
                "git push origin \\{work,main\\}",
                "git push {origin} work",
                "git status {a..}",
                "git log --{oneline,stat}",
            ]
        )

    def test_a_glob_in_a_git_option_is_denied(self) -> None:  # R1-06: with a file named --force in the directory, -* is --force
        open(os.path.join(self.d, "--force"), "w").close()  # R2-06: *force is --force when a file is named so
        self.deny(["git push origin *force HEAD:work", "git push origin ??force HEAD:work", "git push origin [-][-]force HEAD:work"])
        self.allow(["git push origin *nothing HEAD:work", "git diff -- *.py"])
        self.deny(["git push -* origin work", "git push --f* origin work", "git commit -m x --no-v*", "git push --forc[e] origin work"])
        self.allow(["git push origin work", "git log --format=x", "git commit -m 'x -*'", "git push origin 'work*'", "git diff -- *.py"])

    def test_a_brace_expansion_cannot_hide_a_process_file(self) -> None:
        self.deny(
            [
                "rm {CLAUDE,x}.md",
                "rm {x,REVIEW}.md",
                "touch .claude/{a,b}",
                "rm -r {agents,docs}",
                "touch .claude/{1..3}",
                "cp /tmp/x {x,CLAUDE}.md",
                "rm CLAUDE.{md,x}",
            ],
            both=False,
        )
        self.allow(["rm {x,notes}.md", "rm {a,b}.txt", "touch docs/{1..3}", "rm '{CLAUDE,x}.md'", 'rm "{CLAUDE,x}.md"', "rm {CLAUDE}.md.x"])
        self.allow(["rm {CLAUDE,x}.md", "touch .claude/{a,b}"], TOOLING)

    def test_a_glob_cannot_hide_a_process_file(self) -> None:
        self.deny(
            [
                "rm C*.md",
                "rm CLAUDE.m?",
                "rm -rf .claud[e]",
                "rm -rf .clau*",
                "rm RE[V]IEW.md",
                "rm -rf agen*",
                "rm ./C*.md",
                "rm -r .c?aude",
                "rm ~+/CLAUDE.md",
                "rm ~+/C*.md",
                "rm ~-/CLAUDE.md",
                "mv C*.md /tmp",
                "cp /tmp/x CLAUDE.m[d]",
                "sed -i s/a/b/ C*.md",
                "rm -- C*.md",
                "rm -rf .*aude",
                "rm -rf .[^x]laude",
                "rm ~0/CLAUDE.md",
                "rm ~+0/CLAUDE.md",
                "rm ~1/CLAUDE.md",
                "rm [[:upper:]]LAUDE.md",
                "shopt -s nocaseglob; rm claude.m?",
                "shopt -s dotglob; rm -rf ?claude",
                "GLOBIGNORE=x; rm -rf ?claude",
                "rm -f /*/*/*/*/*/*/*/*/zz*; git push origin work",
            ],
            both=False,
        )
        self.allow(
            [
                "rm notes*.md",
                "rm n?tes.md",
                "rm [nx].md",
                "rm docs/*.md",
                "rm Z*.md",
                "rm ~+/notes.md",
                "echo C*.md",
                "cat C*.md",
                "ls .claud[e]",
                "echo ~+/CLAUDE.md",
                "rm 'C*.md'",
                'rm "C*.md"',
                "rm C\\*.md",
                "grep -r x C*.md",
            ]
        )
        self.allow(["rm C*.md", "rm -rf .claud[e]", "rm ~+/CLAUDE.md"], TOOLING)

    def test_an_expansion_too_large_to_check_is_denied_quickly(self) -> None:
        self.deny(
            [
                "echo {1..5000}{1..200}; git push --force origin work",
                "echo {1..100000000000000000000}",
                "echo {a,b}{a,b}{a,b}{a,b}{a,b}{a,b}{a,b}{a,b}{a,b}{a,b}{a,b}{a,b}{a,b}{a,b}",
            ],
            both=False,
        )
        self.allow(["echo {1..100}", "echo {a,b}{a,b}{a,b}"])

    def test_a_glob_after_an_unknown_expansion_and_a_redirection_target_are_read(self) -> None:  # R1-04, R1-07
        self.deny(
            [
                "rm ${x}C*.md",
                "rm $(echo)C*.md",
                "rm $(pwd)/C*.md",
                'rm "$(pwd)"/C*.md',
                "D=$(pwd); rm $D/C*.md",
                "cd docs && rm ~-/C*.md",
                "cd docs && rm $OLDPWD/C*.md",
                "echo x > {,CLAUDE.md}",
                "echo x > CLAUDE.m?",
                "echo x >> C*.md",
                "echo x > {a,CLAUDE.md}",
            ],
            both=False,
        )
        self.allow(["rm ${x}notes*.md", "rm $BUILD/*", "rm $BUILD/*.log", "echo x > out{1,2}.txt", "echo x > /tmp/o?t", "echo x 2>&1"])

    def test_the_shell_options_that_change_globbing_are_denied_however_they_are_set(self) -> None:  # R1-03
        self.deny(
            [
                "read GLOBIGNORE <<< x; rm -rf ?claude",
                "printf -v GLOBIGNORE %s x; rm -rf ?claude",
                "shopt -s $(echo dotglob); rm -rf ?claude",
                "shopt -s globstar; rm -rf **/.claud[e]",
                "declare GLOBIGNORE=x; rm -rf ?claude",
                "for GLOBIGNORE in x; do rm -rf ?claude; done",
                "select GLOBIGNORE in x; do rm -rf ?claude; done",
                "shopt -s dotglo?; rm -rf ?claude",
                "shopt -s dotglo[b]; rm -rf ?claude",
            ],
            both=False,
        )
        self.allow(["shopt -s nullglob", "shopt -s globstar", "rm **/notes.md", "shopt -q globstar_not_a_thing || true"])

    def test_an_unmatched_brace_does_not_keep_the_hook_busy(self) -> None:  # R1-01: bash answers in a blink, and the hook has a deadline
        for c in (
            "echo a" + "{" * 32000 + "; git push --force origin work",
            "echo " + "{" * 16000 + "}" * 16000 + "; git push --force origin work",
            "echo " + "{a" * 8000 + "; git push --force origin work",
        ):
            started = time.monotonic()
            self.assertEqual(self.bash(c), 2)
            self.assertLess(time.monotonic() - started, 10)
        for tail in ("a" * 30000, "{" * 30000):  # R2-01: a brace product on a long word is bounded work
            c = "echo " + "{,}" * 12 + tail + "; git push --force origin work"
            started = time.monotonic()
            self.assertEqual(self.bash(c), 2)
            self.assertLess(time.monotonic() - started, 10)
        self.allow(["echo {a,{b,c}}", "echo a{b"])

    def test_a_recursive_glob_has_bounded_work(self) -> None:  # R2-02: more than one ** is redundant under globstar, and ** is * without it
        d = repo()
        deep = os.path.join(d, *["a"] * 150)
        os.makedirs(deep)
        for c in ("shopt -s globstar; rm **/**/**/x", "shopt -s globstar; rm -f **/**/x; git push --force origin work"):
            started = time.monotonic()
            self.assertEqual(run("Bash", {"command": c}, d), 2, c)
            self.assertLess(time.monotonic() - started, 10)
        for c in ("rm **/**/**/x", "shopt -s globstar; rm **/x"):
            started = time.monotonic()
            self.assertEqual(run("Bash", {"command": c}, d), 0, c)
            self.assertLess(time.monotonic() - started, 10)
        self.assertEqual(self.bash("shopt -s globstar; rm **/.claud[e]"), 2)

    def test_a_recursive_glob_does_not_follow_symlinked_directories(self) -> None:  # R3-01: bash's ** does not, and two self-links branch without end
        d = repo()
        for name in ("l1", "l2"):
            os.symlink(".", os.path.join(d, name))
        open(os.path.join(d, "CLAUDE.md"), "w").close()
        for c, want in (
            ("shopt -s globstar; rm -f **/x; git push --force origin work", 2),
            ("shopt -s globstar; rm **/x", 0),
            ("shopt -s globstar; rm **/CLAUDE.m?", 2),
            ("shopt -s globstar; ls **/l1", 0),
        ):
            self.assertEqual(bounded(c, d), want, c)

    def test_a_recursive_glob_over_too_many_entries_is_denied(self) -> None:  # R3-01: the walk is bounded by entries, not by matches
        d = repo()
        for k in range(20001):
            open(os.path.join(d, f"f{k}"), "w").close()
        self.assertEqual(bounded("shopt -s globstar; rm **/x", d), 2)
        self.assertEqual(run("Bash", {"command": "rm *x"}, d), 0)

    def test_a_recursive_glob_enters_a_hidden_directory_only_when_a_dot_part_names_it(self) -> None:  # R4-01: as bash does
        d = repo()
        os.makedirs(os.path.join(d, ".claude"))
        open(os.path.join(d, ".claude", "settings.json"), "w").close()
        os.makedirs(os.path.join(d, ".big"))
        for k in range(20001):
            open(os.path.join(d, ".big", f"f{k}"), "w").close()
        for c in (
            "shopt -s globstar; rm -f **/.claude/settings.json",
            "shopt -s globstar; rm -f **/.c*/settings.json",
            "shopt -s globstar; rm -f **/.claude/*",
            "shopt -s globstar; echo x > **/.claude/settings.json",
            "bash -O globstar -c 'rm -f **/.claude/settings.json'",
        ):
            self.assertEqual(bounded(c, d), 2, c)
        for c in ("shopt -s globstar; rm **/notes.md", "shopt -s globstar; rm -f **/.DS_Store"):  # ** and * never enter .big
            self.assertEqual(bounded(c, d), 0, c)

    def test_a_shell_started_with_a_glob_option_is_read_like_shopt(self) -> None:  # R3-02
        self.deny(
            [
                "bash -O dotglob -c 'rm -rf ?claude'",
                "env BASHOPTS=dotglob bash -c 'rm -rf ?claude'",
                "bash -O extglob -c 'git push origin @(-)-force HEAD:work'",
                "bash -O nocaseglob -c 'rm claude.m?'",
                "bash -O globstar -c 'rm -rf **/.claud[e]'",
                "bash -c -O dotglob 'rm -rf ?claude'",
                "bash -cO dotglob 'rm -rf ?claude'",
                "bash -O $(echo dotglob) -c 'rm -rf ?claude'",
                "bash -O dotglo? -c 'rm -rf ?claude'",
                "export BASHOPTS=dotglob; bash -c 'rm -rf ?claude'",
                "SHELLOPTS=x bash -c ls",
                "read BASHOPTS <<< dotglob",
                "bash --rcfile x -i -c ls",
                "bash --init-file x -i -c ls",
                "bash -c -O globstar 'git push --force origin work'",
                "bash -o pipefail -c 'git push --force origin work'",
                "bash -c - 'git push --force origin work'",
                "bash -c + 'git push --force origin work'",
                "sh -c - 'git push --force origin work'",
            ],
            both=False,
        )  # R4-02: - and + end the options
        self.allow(
            [
                "bash -c - 'git status'",
                "bash -c 'ls'",
                "bash -O nullglob -c ls",
                "bash -o pipefail -c ls",
                "bash +O dotglob -c ls",
                "bash -lc 'ls'",
                "sh -ec 'ls'",
            ]
        )

    def test_a_glob_in_a_git_word_is_read_as_the_files_it_matches(self) -> None:  # R3-03: bash passes git the names, so wor* is work:main
        d = repo()
        for name in ("work:main", "--force", "a.py", "push", "core.hooksPath=x"):
            open(os.path.join(d, name), "w").close()
        for c in (
            "git push origin wor*",
            "git push origin *:main",
            "git push origin wor[k]:main",
            "git push *force origin work",
            "git pu* --force origin work",
            "git p[u]sh --force origin work",
            "env git pu* --force origin work",
            "git -c core.hooksPat?=x commit -m y",
        ):  # R4-03: a glob in git's options or subcommand is denied
            with self.subTest(c=c):
                self.assertEqual(run("Bash", {"command": c}, d), 2)
        for c in (
            "git diff -- *.py",
            "git add *.py",
            "git push origin wo*k",
            "git push origin work",
            "git -C . status",
            "git -C ~ status",
            "git -c user.name=t commit -m y",
        ):
            with self.subTest(c=c):
                self.assertEqual(run("Bash", {"command": c}, d), 0)

    def test_a_glob_is_read_in_the_directory_the_command_runs_in(self) -> None:
        self.deny(["cd docs && rm ../C*.md"], both=False)
        self.allow(["cd docs && rm C*.md", "cd docs && rm *.md"])


if __name__ == "__main__":
    unittest.main()
