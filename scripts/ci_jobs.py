"""M2-206: a job of CI is in ci.yml or in ci-slow.yml (the jobs a draft PR skips), in exactly one. The checkers of single jobs ask `find`.
check_ci_hardening.py holds the layout of ci-slow.yml. Tests: scripts/test_check_ci_hardening.py."""

import sys
from collections.abc import Mapping
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

CI = "ci.yml"
SLOW = "ci-slow.yml"
CALLER_ID = "slow"
PARTS = ("ui-part",)  # M2-260: skipped on a draft, but no check of its own to require: the required `ui` job waits for it
# ci.yml's only job that calls a workflow: no required check of its own (the called jobs are), skipped on a PR. `$/` is this repository at the
# running commit; zizmor refuses `./` here.
CALLER = {"name": CALLER_ID, "if": "github.event_name == 'push'", "uses": f"$/.github/workflows/{SLOW}"}


def read(root: str | Path) -> dict[str, str]:
    """{file name: text} of ci.yml and, when it exists, ci-slow.yml."""
    folder = Path(root) / ".github/workflows"
    return {name: (folder / name).read_text(encoding="utf-8") for name in (CI, SLOW) if name == CI or (folder / name).is_file()}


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
