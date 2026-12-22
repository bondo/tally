"""Tests for scripts/approver_rules.py (M1-277). Run: python3 -I scripts/test_approver_rules.py"""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import approver_rules  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
DOC = (ROOT / "docs" / "ORCHESTRATION.md").read_text(encoding="utf-8")

SYNTHETIC = """# x

### 1.1 Autonomy

first line of a left-out rule,
second line of it.

* a kept bullet
  with a continuation
* another bullet

## 2. Next
"""
LEFT = "first line of a left-out rule,\nsecond line of it."


def run(*args):
    return subprocess.run([sys.executable, "-I", str(ROOT / "scripts" / "approver_rules.py"), *args], capture_output=True, text=True, check=False)


class SyntheticTests(unittest.TestCase):
    def excerpt(self, doc):
        return approver_rules.excerpt(doc, "1.1", {approver_rules.digest(LEFT)})

    def test_a_pinned_block_is_left_out_and_named(self):
        out = self.excerpt(SYNTHETIC)
        self.assertNotIn("second line of it", out)
        self.assertIn("[left out: first line of a left-out rule,", out)
        self.assertIn("* a kept bullet\n  with a continuation", out)
        self.assertNotIn("## 2. Next", out)

    def test_a_changed_block_is_printed(self):
        out = self.excerpt(SYNTHETIC.replace("second line of it.", "second line of it, and the approver refuses x."))
        self.assertIn("the approver refuses x", out)
        self.assertNotIn("[left out:", out)

    def test_text_appended_to_a_pinned_block_is_printed(self):
        out = self.excerpt(SYNTHETIC.replace(LEFT, LEFT + "\nA new rule."))
        self.assertIn("second line of it", out)
        self.assertIn("A new rule.", out)

    def test_a_new_block_is_printed(self):
        self.assertIn("* a new rule", self.excerpt(SYNTHETIC.replace("* another bullet", "* another bullet\n* a new rule")))

    def test_a_missing_section_is_an_error(self):
        with self.assertRaises(ValueError):
            approver_rules.excerpt(SYNTHETIC, "7.5", set())


class RealDocTests(unittest.TestCase):
    def test_every_block_is_printed_or_named_as_left_out(self):
        for section in approver_rules.SECTIONS:
            out = approver_rules.excerpt(DOC, section, approver_rules.LEFT_OUT[section])
            at = 0
            for block in approver_rules.blocks(DOC, section):
                if approver_rules.digest(block) in approver_rules.LEFT_OUT[section]:
                    shown = f"[left out: {approver_rules.lead(block)}"
                else:
                    shown = block
                at = out.index(shown, at) + len(shown)

    def test_something_is_left_out_of_each_section(self):
        for section in approver_rules.SECTIONS:
            self.assertIn("[left out:", approver_rules.excerpt(DOC, section, approver_rules.LEFT_OUT[section]))

    def test_the_blocks_the_approver_applies_are_printed(self):
        wanted = {
            "1.1": ("Delegated decisions (", "Approver scope, widened (", "Approver scope, widened again (", "Standing acceptance of",
                    "Approver scope, goldens (", "Approver model (", "Approver scope, all owner-only merges (", "Stays with the owner (",
                    "Orchestrator merges and low-risk approvals (", "Low-risk records gated by", "**Approvals are given directly.**",
                    "**Labels:**", "**It must stop and ask the owner**"),
            "7.5": ("* **PR convention:**", "* **Before the merge request**", "* **Who merges what:**", "* **Approver ("),
        }
        for section, leads in wanted.items():
            out = approver_rules.excerpt(DOC, section, approver_rules.LEFT_OUT[section])
            for start in leads:
                found = [b for b in approver_rules.blocks(DOC, section) if b.startswith(start)]
                self.assertTrue(found, start)
                for block in found:
                    self.assertIn(block, out, start)


class CliTests(unittest.TestCase):
    def test_each_section_prints(self):
        for section in ("1.1", "7.5"):
            result = run(section)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn(f"### {section} ", result.stdout)

    def test_bad_usage_exits_2(self):
        for args in ((), ("9.9",), ("1.1", "7.5")):
            self.assertEqual(run(*args).returncode, 2, args)

    def test_a_doc_without_the_section_exits_1_and_says_to_read_the_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            doc = Path(tmp) / "doc.md"
            doc.write_text("# nothing\n", encoding="utf-8")
            result = run("1.1", "--doc", str(doc))
        self.assertEqual(result.returncode, 1)
        self.assertIn("read", result.stderr)
        self.assertEqual(result.stdout, "")


if __name__ == "__main__":
    unittest.main()
