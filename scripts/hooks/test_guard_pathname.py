"""Brace, pathname and tilde expansion before the git and protected-path checks (#284, R2-11 and R3-10 of #252). The shell expands {a,b} and
{x..y}, then ~+ and ~-, then globs, after the guard has read the line, so a flag or a process file can hide in them.
Run: python3 -I -m unittest discover -s scripts/hooks"""

import os
import unittest

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)
from test_pretooluse_guard import TOOLING, repo, run


class Pathname(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.d = repo()
        for name in ("CLAUDE.md", "REVIEW.md", "notes.md", "x.md"):
            open(os.path.join(cls.d, name), "w").close()
        for name in (".claude", "agents", "docs"):
            os.makedirs(os.path.join(cls.d, name))

    def bash(self, c, env=None):
        return run("Bash", {"command": c}, self.d, env)

    def deny(self, cmds, both=True):
        for c in cmds:
            for env in (None, TOOLING) if both else (None,):
                with self.subTest(c=c, env=env):
                    self.assertEqual(self.bash(c, env), 2)

    def allow(self, cmds, env=None):
        for c in cmds:
            with self.subTest(c=c, env=env):
                self.assertEqual(self.bash(c, env), 0)

    def test_a_brace_expansion_cannot_hide_a_git_flag_or_a_branch(self):
        self.deny(["git push {--force,origin} work", "git commit -m x {--no-verify,}", "watch git push {--force,origin} work",
                   "git push --force{,-with-lease} origin work", "git push {-f,} origin work", "git push origin work{,:main}",
                   "git push origin {work,main}", "git commit {--no-verify,--amend} -m x", "git push origin {a..b}{,:main}", "xargs git push {--force,}",
                   "env git push {--force,origin} work", "nice {git,push} --force origin work"])

    def test_an_expansion_that_bash_does_not_make_stays_a_literal_word(self):
        self.allow(["echo {a,b}", "find . -exec ls {} +", "git status {}", "git push origin work", "git commit -m '{--no-verify,}'",
                    "git commit -m \"x {--no-verify,}\"", "git commit -m x '{--no-verify,}'", "git commit -m x {--no-verify}",
                    "git log {--oneline}", "git log {--oneline,--stat}", "git push origin \\{work,main\\}", "git push {origin} work",
                    "git status {a..}", "git log --{oneline,stat}"])

    def test_a_brace_expansion_cannot_hide_a_process_file(self):
        self.deny(["rm {CLAUDE,x}.md", "rm {x,REVIEW}.md", "touch .claude/{a,b}", "rm -r {agents,docs}", "touch .claude/{1..3}",
                   "cp /tmp/x {x,CLAUDE}.md", "rm CLAUDE.{md,x}"], both=False)
        self.allow(["rm {x,notes}.md", "rm {a,b}.txt", "touch docs/{1..3}", "rm '{CLAUDE,x}.md'", 'rm "{CLAUDE,x}.md"', "rm {CLAUDE}.md.x"])
        self.allow(["rm {CLAUDE,x}.md", "touch .claude/{a,b}"], TOOLING)

    def test_a_glob_cannot_hide_a_process_file(self):
        self.deny(["rm C*.md", "rm CLAUDE.m?", "rm -rf .claud[e]", "rm -rf .clau*", "rm RE[V]IEW.md", "rm -rf agen*", "rm ./C*.md", "rm -r .c?aude",
                   "rm ~+/CLAUDE.md", "rm ~+/C*.md", "rm ~-/CLAUDE.md", "mv C*.md /tmp", "cp /tmp/x CLAUDE.m[d]",
                   "sed -i s/a/b/ C*.md", "rm -- C*.md", "rm -rf .*aude",
                   "rm -rf .[^x]laude", "rm ~0/CLAUDE.md", "rm ~+0/CLAUDE.md", "rm ~1/CLAUDE.md", "rm [[:upper:]]LAUDE.md",
                   "shopt -s nocaseglob; rm claude.m?", "shopt -s dotglob; rm -rf ?claude", "GLOBIGNORE=x; rm -rf ?claude",
                   "rm -f /*/*/*/*/*/*/*/*/zz*; git push origin work"], both=False)
        self.allow(["rm notes*.md", "rm n?tes.md", "rm [nx].md", "rm docs/*.md", "rm Z*.md", "rm ~+/notes.md", "echo C*.md", "cat C*.md", "ls .claud[e]",
                    "echo ~+/CLAUDE.md", "rm 'C*.md'", 'rm "C*.md"', "rm C\\*.md", "grep -r x C*.md"])
        self.allow(["rm C*.md", "rm -rf .claud[e]", "rm ~+/CLAUDE.md"], TOOLING)

    def test_an_expansion_too_large_to_check_is_denied_quickly(self):
        self.deny(["echo {1..5000}{1..200}; git push --force origin work", "echo {1..100000000000000000000}", "echo {a,b}{a,b}{a,b}{a,b}{a,b}{a,b}"
                   "{a,b}{a,b}{a,b}{a,b}{a,b}{a,b}{a,b}{a,b}"], both=False)
        self.allow(["echo {1..100}", "echo {a,b}{a,b}{a,b}"])

    def test_a_glob_is_read_in_the_directory_the_command_runs_in(self):
        self.deny(["cd docs && rm ../C*.md"], both=False)
        self.allow(["cd docs && rm C*.md", "cd docs && rm *.md"])


if __name__ == "__main__":
    unittest.main()
