"""Negative controls for the offline auditor. These do not start Android."""
from hashlib import sha256
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from audit import manifest, rows, stage_ledger


class EvidenceControls(unittest.TestCase):
    def test_only_failed_cases_can_recur(self):
        self.assertEqual({"one": 1, "two": 2}, stage_ledger({1: ["PASS one", "FAIL two"], 2: ["PASS two"]}))
        with self.assertRaises(ValueError):
            stage_ledger({1: ["PASS one"], 2: ["FAIL one"]})

    def test_hash_content_and_path(self):
        with TemporaryDirectory() as tmp:
            root = Path(tmp)
            path = root / "data"
            path.write_bytes(b"abc")
            index = root / "hashes"
            line = sha256(b"abc").hexdigest() + "  data\n"
            index.write_text(line)
            self.assertEqual({path.resolve()}, manifest(index))
            index.write_text(line * 2)
            with self.assertRaises(ValueError):
                manifest(index)
            index.write_text(line.replace("data", "../data"))
            with self.assertRaises(ValueError):
                manifest(index)
            index.write_text(line)
            path.write_bytes(b"ab")
            with self.assertRaises(ValueError):
                manifest(index)

    def test_missing_or_duplicate_ids(self):
        with TemporaryDirectory() as tmp:
            p = Path(tmp) / "partial.csv"
            p.write_text("ID,Record\n" + "D-03,complete\n" * 46)
            with self.assertRaises(ValueError):
                rows(p)


if __name__ == "__main__":
    unittest.main()
