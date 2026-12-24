"""Test helper (M2-206): the repository's CI jobs as one ci.yml (`single`, the start of the mutation tests) or in two files (`move`)."""

import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above

CI = ".github/workflows/ci.yml"
SLOW = ".github/workflows/ci-slow.yml"
SLOW_JOBS = ("pit", "firebase", "ui-part", "ui", "screenshots", "release-smoke")  # in ci.yml's order
CALLER = "  slow:\n    name: slow\n    if: github.event_name == 'push'\n    uses: $/.github/workflows/ci-slow.yml\n"
HEAD = """name: CI slow
on:
  pull_request:
    types: [opened, synchronize, reopened, ready_for_review]
  workflow_call:
permissions:
  contents: read
concurrency:
  group: ci-slow-${{ github.ref }}
  cancel-in-progress: ${{ github.event_name == 'pull_request' }}
env:
  GRADLE_OPTS: -Dorg.gradle.daemon=false
jobs:
"""


def block(text: str, job: str) -> str:
    """The lines of one job: its key and every deeper or empty line after it; "" without the job."""
    m = re.search(rf"(?m)^  {re.escape(job)}:\n(?:(?: {{4}}.*| *)\n)*", text)
    return m.group(0) if m else ""


def listed(ci: str) -> str:
    """ci.yml with the `tasks` job's one-line script steps moved into one runner step (M2-224), at the end of the job; a ci.yml
    that already has the runner step as it is."""
    if ci_jobs.RUNNER in ci:
        return ci
    job = block(ci, "tasks")
    step = re.compile(r"(?m)^      - name: [^\n]*\n        run: (python3 -I scripts/[^\n]*)\n")
    body = "".join(f"          {line}\n" for line in (ci_jobs.RUNNER, *step.findall(job), "EOF"))
    runner = f"      - name: script tests\n        run: |\n{body}\n"
    return ci.replace(job, step.sub("", job).rstrip("\n") + "\n" + runner, 1)


def read_single(source: Path) -> str:
    """The repository's ci.yml; with a ci-slow.yml, without the call of it and with its jobs back before `tasks`."""
    ci = ci_jobs.expand((source / CI).read_text())  # M2-224: the runner step as one step per command, as the checks read it
    if not (source / SLOW).is_file():
        return ci
    jobs = (source / SLOW).read_text().split("\njobs:\n", 1)[1].rstrip("\n") + "\n\n"
    before, tasks, after = ci.replace(block(ci, "slow"), "").partition("  tasks:\n")
    return before + jobs + tasks + after


def single(source: Path, root: Path) -> None:
    (root / CI).write_text(read_single(source))
    (root / SLOW).unlink(missing_ok=True)


def move(root: Path, *jobs: str) -> None:
    """Move `jobs` (default: the slow jobs) of a `single` tree into ci-slow.yml and give ci.yml the calling job."""
    ci, slow = (root / CI).read_text(), HEAD
    for job in jobs or SLOW_JOBS:
        body = block(ci, job)
        if not body:
            raise AssertionError(f"ci.yml has no job {job}")
        ci = ci.replace(body, "", 1)
        slow += "\n" + body.rstrip("\n") + "\n"
    (root / CI).write_text(ci.rstrip("\n") + "\n\n" + CALLER)
    (root / SLOW).write_text(slow)


def copy_job(root: Path, job: str) -> None:
    ci = (root / CI).read_text()
    (root / CI).write_text(ci.rstrip("\n") + "\n\n" + block((root / SLOW).read_text(), job))
