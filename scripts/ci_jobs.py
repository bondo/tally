"""M2-206: a job of CI is in ci.yml or in ci-slow.yml (the jobs a draft PR skips), in exactly one. The checkers of single jobs ask `find`.
check_ci_hardening.py holds the layout of ci-slow.yml. Tests: scripts/test_check_ci_hardening.py."""

import re
import sys
from collections.abc import Mapping
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

CI = "ci.yml"
SLOW = "ci-slow.yml"
CALLER_ID = "slow"
PARTS = ("pit-part", "ui-part")  # M2-260, M2-309: skipped on a draft, but no check of their own: the required `pit` and `ui` wait for them
# ci.yml's only job that calls a workflow: no required check of its own (the called jobs are), skipped on a PR. `$/` is this repository at the
# running commit; zizmor refuses `./` here.
CALLER = {"name": CALLER_ID, "if": "github.event_name == 'push'", "uses": f"$/.github/workflows/{SLOW}"}

# M2-224: the first line of the one step that lists commands for scripts/hooks/run_parallel.py, which runs every one and fails on any.
RUNNER = "exec python3 -I scripts/hooks/run_parallel.py --jobs 4 --timeout 600 <<'EOF'"
# A list line: blank, a comment, or one of our scripts with plain arguments. Any other line could be read by a check as another
# command than the runner runs (`#` or `: ` after a command), or would look done before the lines under it though they run side by
# side (an install). The line that ends the list early (`EOF`, after which bash runs the rest on its own) is no list line either.
# What `expand` drops, the list's comments and the step's name, holds no `${{`: GitHub fills an expression in there too (a secret,
# say), so such a step is left as it is and the checks read it whole.
DROPPED = r"(?:(?!\$\{\{)[^\n])*"
LISTED = r"(?:          (?:#" + DROPPED + r"|python3 -I scripts/[\w./-]+\.py(?: [\w./=-]+)*)\n| *\n)"
# Exactly that step: a name, unquoted (a quoted one reads escapes, so `${{` can be spelled unseen, and may run on over the lines
# below), `run: |`, the line above, the list and EOF. `exec` hands the step's signals to the runner. The
# lookahead refuses any further key of the step (`if:`, `continue-on-error`, `shell:`, `env:`, also after blank or comment lines)
# and any further command in the block.
RUNNER_STEP = re.compile(
    r"^      - name: [A-Za-z]" + DROPPED + r"\n        run: \|\n          " + re.escape(RUNNER) + r"\n(" + LISTED + r"*)          EOF\n"
    r"(?=(?:[ \t]*(?:#[^\n]*)?\n)*(?:      - | {0,5}[^ \t#\n]|\Z))",
    re.M,
)

# PyYAML also ends a line at these, so a further key of the step could hide behind one from the pattern above.
YAML_BREAKS = re.compile("[\x85\u2028\u2029]")


def expand(text: str) -> str:
    """A workflow with each runner step read as one `run:` step per listed command, which is what the checks of a job's commands
    ask for. Any other form of the step is left as it is, so those checks then find none of its commands."""

    def steps(match: re.Match[str]) -> str:
        commands = (line.strip() for line in match.group(1).splitlines())
        # The name leaves out "python3 -I ", so the command stands in the text once, on its `run:` line.
        return "".join(
            f"      - name: listed {command.removeprefix('python3 -I ')}\n        run: {command}\n"
            for command in commands
            if command and not command.startswith("#")
        )

    return text if YAML_BREAKS.search(text) else RUNNER_STEP.sub(steps, text)


def read(root: str | Path) -> dict[str, str]:
    """{file name: text} of ci.yml and, when it exists, ci-slow.yml, each through `expand`."""
    folder = Path(root) / ".github/workflows"
    return {name: expand((folder / name).read_text(encoding="utf-8")) for name in (CI, SLOW) if name == CI or (folder / name).is_file()}


def job_ids(text: str) -> set[str]:
    return set((yaml_load.safe_load(text) or {}).get("jobs") or {})


def find(files: Mapping[str, str], job: str) -> tuple[str, str, list[str]]:
    """(name, text, []) of the one file that has `job`; else ci.yml with no text, so the caller's rules find no job, and the reason."""
    homes = [name for name in (CI, SLOW) if job in job_ids(files.get(name, ""))]
    if len(homes) == 1:
        return homes[0], files[homes[0]], []
    where = f"both {CI} and {SLOW}" if homes else f"neither {CI} nor {SLOW}"
    return CI, "", [f"job {job} is in {where}: it must be in exactly one"]


def duplicates(files: Mapping[str, str]) -> list[str]:
    return sorted(job_ids(files.get(CI, "")) & job_ids(files.get(SLOW, "")))
