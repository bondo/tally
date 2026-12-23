"""M2-206: where a job of CI is. ci.yml holds it, or ci-slow.yml (the workflow for the jobs a draft PR skips), in exactly one of them.

ci-slow.yml need not exist. Where it does, check_ci_hardening.py holds its layout: a ready PR starts it by itself, and ci.yml calls it
(CALLER) on a push to main, so main keeps one run and one queue. The checkers of single jobs ask `find` which file to read.
Tests: scripts/test_check_ci_hardening.py, and the tests of each checker that uses it."""

from collections.abc import Mapping
from pathlib import Path

import yaml

CI = "ci.yml"
SLOW = "ci-slow.yml"
CALLER_ID = "slow"
# ci.yml's only job that calls a workflow: no required check of its own (the called jobs are), skipped on a PR.
CALLER = {"name": CALLER_ID, "if": "github.event_name == 'push'", "uses": f"./.github/workflows/{SLOW}"}


def read(root: str | Path) -> dict[str, str]:
    """{file name: text} of ci.yml and, when it exists, ci-slow.yml."""
    folder = Path(root) / ".github/workflows"
    return {name: (folder / name).read_text(encoding="utf-8") for name in (CI, SLOW) if name == CI or (folder / name).is_file()}


def job_ids(text: str) -> set[str]:
    return set((yaml.safe_load(text) or {}).get("jobs") or {})


def find(files: Mapping[str, str], job: str) -> tuple[str, str, list[str]]:
    """(name, text) of the one CI workflow in `files` that has `job`, and no problem. With none or two: ci.yml, an empty text, so the
    caller's own rules find the job missing, and the reason."""
    homes = [name for name in (CI, SLOW) if job in job_ids(files.get(name, ""))]
    if len(homes) == 1:
        return homes[0], files[homes[0]], []
    where = f"both {CI} and {SLOW}" if homes else f"neither {CI} nor {SLOW}"
    return CI, "", [f"job {job} is in {where}: it must be in exactly one"]


def duplicates(files: Mapping[str, str]) -> list[str]:
    """The job ids that both CI workflows have."""
    return sorted(job_ids(files.get(CI, "")) & job_ids(files.get(SLOW, "")))
