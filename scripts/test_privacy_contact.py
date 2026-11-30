"""Tests for the public contact address in the privacy texts (M1-150). Run: python3 -I scripts/test_privacy_contact.py"""

import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
EMAIL = "tally@bjarkebjarke.dk"
TEXTS = {
    "docs/privacy/privacy-en.md": ("Questions about your data or this text:", "[contact]"),
    "docs/privacy/privacy-da.md": ("Spørgsmål om dine data eller denne tekst:", "[kontakt]"),
}


class PrivacyContactTest(unittest.TestCase):
    def test_contact_line_has_the_public_email(self):
        for rel, (prefix, _) in TEXTS.items():
            lines = [x for x in (ROOT / rel).read_text(encoding="utf-8").splitlines() if x.startswith(prefix)]
            self.assertEqual(lines, [f"{prefix} `{EMAIL}`."], rel)

    def test_contact_placeholder_is_gone(self):
        for rel, (_, placeholder) in TEXTS.items():
            self.assertNotIn(placeholder, (ROOT / rel).read_text(encoding="utf-8"), rel)

    def test_email_appears_once_per_text(self):
        for rel in TEXTS:
            self.assertEqual((ROOT / rel).read_text(encoding="utf-8").count(EMAIL), 1, rel)


if __name__ == "__main__":
    unittest.main()
