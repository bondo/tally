"""M2-303.1.2: the tests that read real task rows also see the rows moved to docs/tasks-done/.

A copy of this checkout with every finished family moved (as `tasks.py archive` will do), in which each of those tests runs.
Run: python3 -I scripts/test_moved_rows.py
"""

# trace: M2-303.1.2

import re
import shutil
import subprocess
import sys
import tempfile
import tomllib
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
COPIED = ("docs", "scripts")  # real copies: a script finds its root from its own resolved path; the rest are links
# Per test file, the classes or tests that read real rows. A new test of real rows belongs here.
READERS = {
    "test_agent_metrics.py": (),  # () is the whole file
    "test_build_site.py": (),
    "test_merge_ready.py": ("WiringTests",),
    "test_orch_delegation.py": (),
    "test_play_gate.py": (),
    "test_session_sweep.py": (),
    "test_process_docs.py": (),
    "test_tasks.py": (),
}
ROW_END = re.compile(r"(?m)^(?=\[\[|# slot \d$)")


def field(block: str, name: str) -> str:
    found = re.search(rf'(?m)^{name} = "(.+)"$', block)
    assert found, (name, block[:200])
    return found[1]


def family(block: str) -> str:
    """The id of the row's family: M1-184.1.2 and M1-184 are of M1-184."""
    tid = field(block, "id")
    dot = tid.find(".", tid.index("-"))
    return tid if dot < 0 else tid[:dot]


def move(text: str) -> tuple[str, dict[str, str]]:
    """(the task file, the moved files by milestone) with every family of finished rows moved."""
    blocks = ROW_END.split(text)
    rows = [b for b in blocks if b.startswith("[[task]]")]
    open_ = {family(b) for b in rows if not re.search(r'(?m)^status = "(done|dropped)"$', b)}
    moved: dict[str, str] = {}
    keep = []
    for b in blocks:
        if b.startswith("[[task]]") and family(b) not in open_:
            milestone = field(b, "milestone")
            moved[milestone] = moved.get(milestone, "") + b.rstrip("\n") + "\n\n"
        else:
            keep.append(b)
    return "".join(keep), moved


class MovedRows(unittest.TestCase):
    root: Path

    @classmethod
    def setUpClass(cls) -> None:
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name)
        for entry in ROOT.iterdir():
            if entry.name in COPIED:
                shutil.copytree(entry, cls.root / entry.name)
            else:
                (cls.root / entry.name).symlink_to(entry)
        text = (ROOT / "docs" / "tasks.toml").read_text(encoding="utf-8")
        live, moved = move(text)
        (cls.root / "docs" / "tasks.toml").write_text(live, encoding="utf-8")
        (cls.root / "docs" / "tasks-done").mkdir(exist_ok=True)
        for milestone, rows in moved.items():
            with (cls.root / "docs" / "tasks-done" / f"{milestone}.toml").open("a", encoding="utf-8") as f:
                f.write("\n" + rows)

    def run_in_copy(self, *args: str) -> None:
        r = subprocess.run([sys.executable, "-I", *args], cwd=self.root, capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stdout[-2000:] + r.stderr[-4000:])

    def test_the_copy_has_moved_rows_and_validates(self) -> None:
        done = (self.root / "docs" / "tasks-done").glob("*.toml")
        self.assertGreater(sum(len(tomllib.loads(p.read_text(encoding="utf-8"))["task"]) for p in done), 100)
        self.run_in_copy("scripts/tasks.py", "validate", "--file", "docs/tasks.toml")

    def test_the_tests_of_real_rows_pass(self) -> None:
        for name, tests in READERS.items():
            with self.subTest(name):
                self.run_in_copy(f"scripts/{name}", *tests)


if __name__ == "__main__":
    unittest.main()
