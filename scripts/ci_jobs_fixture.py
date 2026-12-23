"""Test helper (M2-206): move CI jobs of a temporary tree from ci.yml into ci-slow.yml, in the layout check_ci_hardening.py asks for.
The job blocks move byte for byte, so the frozen-job checks see the same jobs. Not a test file itself."""

import re
import shutil
from pathlib import Path

CI = ".github/workflows/ci.yml"
SLOW = ".github/workflows/ci-slow.yml"
SLOW_JOBS = ("firebase", "pit", "release-smoke", "screenshots", "ui")
CALLER = "  slow:\n    name: slow\n    if: github.event_name == 'push'\n    uses: ./.github/workflows/ci-slow.yml\n"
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


def copy_slow(source: Path, root: Path) -> None:
    """Copy the repository's ci-slow.yml into a temporary tree, when there is one."""
    if (source / SLOW).is_file():
        shutil.copy(source / SLOW, root / SLOW)


def merged(ci: str, slow: str) -> str:
    """ci.yml with the jobs of ci-slow.yml after its own, for the tests that read a job wherever it is. A job in both is there twice."""
    return ci.rstrip("\n") + "\n\n" + slow.split("\njobs:\n", 1)[1] if slow else ci


def read_merged(source: Path) -> str:
    """merged() of the repository's two workflows."""
    return merged((source / CI).read_text(), (source / SLOW).read_text() if (source / SLOW).is_file() else "")


def home(source: Path, job: str) -> str:
    """The workflow of the repository that holds `job` now, as a path: the tests mutate that one, before and after the move."""
    return SLOW if (source / SLOW).is_file() and block((source / SLOW).read_text(), job) else CI


def edit_job(path: Path, job: str, old: str, new: str) -> None:
    """Replace `old` once inside one job's lines of the workflow at `path`; it must be there."""
    text = path.read_text()
    body = block(text, job)
    if old not in body:
        raise AssertionError(f"job {job} of {path.name} has no {old!r}: update the test")
    path.write_text(text.replace(body, body.replace(old, new, 1), 1))


def move(root: Path, *jobs: str) -> None:
    """Move `jobs` (default: the slow jobs) into ci-slow.yml and give ci.yml the calling job. A job already there stays."""
    ci = (root / CI).read_text()
    slow = (root / SLOW).read_text() if (root / SLOW).is_file() else HEAD
    for job in sorted(jobs or SLOW_JOBS, key=lambda j: ci.find(f"\n  {j}:\n")):  # in ci.yml's order
        body = block(ci, job)
        if body:
            ci = ci.replace(body, "", 1)
            slow = slow.rstrip("\n") + "\n\n" + body.rstrip("\n") + "\n"
        elif not block(slow, job):
            raise AssertionError(f"job {job} is in neither workflow")
    if CALLER not in ci:
        ci = ci.rstrip("\n") + "\n\n" + CALLER
    (root / CI).write_text(ci)
    (root / SLOW).write_text(slow)


def copy_job(root: Path, job: str) -> None:
    """After move(): put `job` back into ci.yml too, so it is in both workflows."""
    ci = (root / CI).read_text()
    (root / CI).write_text(ci.rstrip("\n") + "\n\n" + block((root / SLOW).read_text(), job))
