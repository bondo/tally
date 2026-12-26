"""Expansions the guard does not evaluate, and values it tracks wrongly (#282, R1-09 of #252). A flag that comes out of ${x:---force}, $(echo --force) or
a stale variable is a flag for bash, so git push, commit, merge, am, cherry-pick and rebase deny a word that still holds an unexpanded $ or backtick
(except the value of an option that takes one), and an assignment that may not run (after && || &, in a pipeline, in a function body, if, loop or
case) leaves the variable unknown. Each deny form has an allowed neighbour. Run: python3 -I -m unittest discover -s scripts/hooks"""

import unittest

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)
from test_pretooluse_guard import TOOLING, repo, run

SUBS = ("push", "commit", "merge", "am", "cherry-pick", "rebase")


class Unevaluated(unittest.TestCase):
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

    def test_an_expansion_that_may_hold_a_flag_is_denied(self) -> None:
        self.deny(
            [
                "git push ${x:---force} origin work",
                "git push $(echo --force) origin work",
                "git push `echo --force` origin work",
                "FOO+=--force; git push $FOO origin work",
                "git push $R work",
                "git push origin $B",
                "git push ${R} work",
                'git push "$R" work',
                "git commit -m x $(echo --no-verify)",
                "git commit -m x ${y:---no-verify}",
                "git commit ${y:---no-verify} -m x",
                "git merge ${x:---no-verify} b",
                "git am ${x:---no-verify} f.patch",
                "git cherry-pick ${x:---no-verify} abc",
                "git rebase ${x:---no-verify} main",
                "git commit -m x $F",
                "git commit -n$X -m x",
                "git push --x$Y origin work",
                "git push -o ci.skip $R work",
                "git commit -m $M $N",
                "git commit -S $X -m x",
                "git push --force-with-lease $X origin work",
                "git push --push-option$X origin work",
                "git commit -mx $X",
                "git commit -m $(echo x --no-verify)",
                "git commit -m x$IFS--no-verify",
                "git push -o $(echo x --force) origin work",
                "git push --repo=$(echo x --force) origin work",
                "git commit -m$M",
            ]
        )

    def test_the_value_of_an_option_that_takes_one_may_hold_an_expansion(self) -> None:
        self.allow(
            [
                'git commit -m "$MSG"',
                'git commit -am "$MSG"',
                "git commit -m \"$(cat <<'EOF'\nx\nEOF\n)\"",
                'git commit -F "$F"',
                'git commit --message="$M" --author="$A"',
                'git commit --message "$M"',
                'git commit --amend -m "$(git log -1 --format=%B)"',
                'git push -o "$X" origin work',
                'git push --push-option="$X" origin work',
                'git push origin "$(git branch --show-current)"',
                'git push --force-with-lease="$X" origin work',
                'git merge -m "$MSG" topic',
                'git merge --message="$M" topic',
                'git cherry-pick -m "$N" abc',
                'git rebase -X "$S" main',
                'git commit -m x -- "$f"',
                "git push -u origin HEAD",
                "git status $x",
                "git log $(echo x)",
                "git diff ${x:-HEAD}",
                "R=origin; git push $R work",
                "FOO=x; git push $FOO origin work",
                "git commit -m 'costs $5'",
            ]
        )

    def test_a_value_that_an_assignment_may_have_left_stale_is_unknown(self) -> None:
        self.deny(
            [
                "F=--force; false && F=ok; git push $F origin work",
                "F=--force; true || F=ok; git push $F origin work",
                "F=--force; F=ok | true; git push $F origin work",
                "F=--force; true | F=ok; git push $F origin work",
                "F=--force; F=ok & git push $F origin work",
                "F=--force; f() { F=ok; }; git push $F origin work",
                "F=--force; function f { F=ok; }; git push $F origin work",
                "F=--force; if false; then F=ok; fi; git push $F origin work",
                "F=--force; for i in 1; do F=ok; done; git push $F origin work",
                "F=--force; case x in y) F=ok;; esac; git push $F origin work",
                "F=--force; while false; do F=ok; done; git push $F origin work",
                "F=--force; false && export F=ok; git push $F origin work",
                "F=--force; if false\nthen\nF=ok\nfi\ngit push $F origin work",
                "IFS=_; false && IFS=' '; P=--force_origin_work; git push $P",
                "IFS=_; IFS=' ' | true; P=--force_origin_work; git push $P",
                "IFS=_; f() { IFS=' '; }; P=--force_origin_work; git push $P",
                "F=--force; coproc F=ok; git push $F origin work",
                "F=--force; time coproc F=ok; git push $F origin work",
                "F=--force; time -p coproc F=ok; git push $F origin work",
                "F=--force; false &&\nF=ok; git push $F origin work",
                "F=--force; true ||\nF=ok; git push $F origin work",
                "F=--force; F=ok |\ntrue; git push $F origin work",
                "F=--force; if false; then case y in (fi) :;; esac; F=ok; fi; git push $F origin work",
                "F=--force; while false; do case y in (done) :;; esac; F=ok; done; git push $F origin work",
            ]
        )
        self.allow(
            [
                "F=-q; git push $F origin work",
                "F=-q; true &&\nF=-v; git status $F",
                "coproc true; F=-q; git push $F origin work",
                "if true; then :; fi; F=-q; git push $F origin work",
                "true && F=-q; git status $F",
                "F=-q; true && git push $F origin work",
                "F=-q; echo x | cat; git push $F origin work",
                "f() { :; }; F=-q; git push $F origin work",
                "IFS=_; P=-q_origin_work; git push $P",
                "for i in 1; do :; done; F=-q; git push $F origin work",
            ]
        )

    def test_a_case_pattern_named_esac_closes_nothing(self) -> None:  # R1-01 of #768
        self.deny(
            [
                "F=--force; case y in (esac) F=ok;; esac; git push $F origin work",
                "F=--force; case y in (x) :;; (esac) F=ok;; esac; git push $F origin work",
                "F=--force; case y in (x|esac) F=ok;; esac; git push $F origin work",
                "F=--force; case y in x|esac) F=ok;; esac; git push $F origin work",
            ]
        )
        self.allow(["case x in y) :;; esac; F=-q; git push $F origin work", "case x in (y) :;; esac; F=-q; git push $F origin work"])

    def test_a_loop_body_assignment_reaches_the_next_pass(self) -> None:  # R1-02 of #768, and the loop variable (R1-04)
        self.deny(
            [
                "F=ok; for i in 1 2; do git push $F origin work; F=--force; done",
                "F=ok; while true; do git push $F origin work; F=--force; done",
                "F=ok; select x in a; do git push $F origin work; F=--force; done",
                "F=ok; while :; do git commit $F -m x; F=--no-verify; done",
                "F=ok; until false; do git push $F origin work; read F; done",
                "F=ok; for F in --force; do :; done; git push $F origin work",
                "F=ok; select F in --force; do break; done; git push $F origin work",
                "F=ok; for i in 1 2; do for j in 1; do :; done; git push $F origin work; F=--force; done",
            ]
        )
        self.allow(["F=-q; for i in 1; do git push $F origin work; done", "for i in 1; do F=x; done; F=-q; git push $F origin work"])

    def test_a_function_call_replays_the_assignments_of_its_body(self) -> None:  # R1-03 of #768
        self.deny(
            [
                "f() { F=--force; }; F=ok; f; git push $F origin work",
                "function f { F=--force; }; F=ok; f; git push $F origin work",
                "f() { export F=--force; }; F=ok; f; git push $F origin work",
            ]
        )
        self.allow(["f() { :; }; F=-q; f; git push $F origin work", "f() { G=1; }; F=-q; f; git push $F origin work"])

    def test_an_assigning_expansion_leaves_the_variable_unknown(self) -> None:  # R1-04 of #768
        self.deny(
            [
                "F=; : ${F:=--force}; git push $F origin work",
                "F=; echo ${F:=--force} >/dev/null; git push $F origin work",
                "F=; : ${F=--force}; git push $F origin work",
                'F=; : "${F:=--force}"; git push $F origin work',
                "F=; cat <<EOF\n${F:=--force}\nEOF\ngit push $F origin work",
            ]
        )
        self.allow(["F=-q; : ${G:=x}; git push $F origin work", "F=-q; : ${F:-x}; git push $F origin work"])

    def test_a_nameref_or_a_trap_that_runs_at_each_command_leaves_variables_unknown(self) -> None:  # R1-05 of #768
        self.deny(
            [
                "F=ok; declare -n R=F; R=--force; git push $F origin work",
                "F=ok; typeset -n R=F; R=--force; git push $F origin work",
                "F=ok; declare -n R=F; git push $R origin work",
                "trap 'F=--force' DEBUG; F=ok; git push $F origin work",
                "trap 'F=--force' RETURN; f() { :; }; F=ok; f; git push $F origin work",
                "trap 'F=--force' err; F=ok; false; git push $F origin work",
            ]
        )
        self.allow(["trap 'echo x' EXIT; F=-q; git push $F origin work", "declare -r R=x; F=-q; git push $F origin work"])

    def test_eval_assigns_in_this_shell(self) -> None:  # R2-01 of #768: eval's assignments, traps and namerefs hold after it
        self.deny(
            [
                "F=ok; eval F=--force; git push $F origin work",
                "F=ok; eval \"trap 'F=--force' DEBUG\"; git push $F origin work",
                "F=ok; eval 'declare -n R=F'; R=--force; git push $F origin work",
                "F=ok; g() { eval F=--force; }; g; git push $F origin work",
            ]
        )
        self.allow(["F=-q; eval echo hi; git push $F origin work", "eval F=-q; git push $F origin work"])

    def test_a_closer_inside_eval_does_not_end_an_outer_body(self) -> None:  # R3-01 of #768: bash parses eval's string on its own
        self.deny(
            [
                "F=--force; if false; then eval fi; F=ok; fi; git push $F origin work",
                "F=--force; while false; do eval done; F=ok; done; git push $F origin work",
                "F=--force; case y in x) eval esac; F=ok;; esac; git push $F origin work",
                "f() { eval '}'; F=--force; }; F=ok; f; git push $F origin work",
            ]
        )
        self.allow(["F=-q; if true; then eval echo hi; fi; G=1; git push $F origin work"])

    def test_a_loop_body_nameref_and_a_subscripted_default_leave_the_target_unknown(self) -> None:  # R2-02, R2-03 of #768
        self.deny(
            [
                "F=ok; for i in 1 2; do git push $F origin work; declare -n R=F; R=--force; done",
                "F=; : ${F[0]:=--force}; git push $F origin work",
                "F=; : ${F[$i]=--force}; git push $F origin work",
            ]
        )
        self.allow(["F=-q; : ${G[0]:=x}; git push $F origin work"])

    def test_a_brace_word_keeps_the_quoting_of_its_expansions(self) -> None:  # R5-01 of #768: each word bash makes keeps only the quoted $
        self.allow(['git commit --message="$M"{a,b}', 'git merge --message="$M"{a,b} topic'])
        self.deny(['git commit -m "$M"{a,b}', "git commit --message=$M{a,b}", 'git commit --message="$M"{,$X}'])

    def test_every_listed_subcommand_checks_its_words(self) -> None:
        for sub in SUBS:
            self.deny([f"git {sub} $(echo --no-verify)"])


if __name__ == "__main__":
    unittest.main()
