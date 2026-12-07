"""The reporter's own tests: the log it reads is not one shape, and it must say which it got."""

import io
import json
import os
import tempfile
import unittest
from datetime import datetime

from tolbaprint_sim.instrumented_report import _parse_time, read_log


class ParseTimeTest(unittest.TestCase):
    def test_an_iso_string_is_read_as_iso(self):
        when, kind = _parse_time("2026-12-07T11:13:35")
        self.assertEqual(kind, "iso")
        self.assertEqual(when, datetime(2026, 12, 7, 11, 13, 35))

    def test_epoch_seconds_are_read_as_epoch_and_not_coerced_into_a_string(self):
        # The android run log carries epoch seconds as a JSON number. The first version of this
        # function called .strip() on it and the whole report died with AttributeError, which is
        # the only reason anyone knew the log had two shapes at all.
        when, kind = _parse_time(1765000000.0)
        self.assertEqual(kind, "epoch")
        self.assertEqual(when, datetime.utcfromtimestamp(1765000000.0))

    def test_an_integer_epoch_is_the_same_kind_as_a_float_one(self):
        self.assertEqual(_parse_time(1765000000), _parse_time(1765000000.0))

    def test_nothing_readable_says_nothing_rather_than_guessing(self):
        self.assertEqual(_parse_time(None), (None, None))
        self.assertEqual(_parse_time(""), (None, None))
        self.assertEqual(_parse_time("not a time"), (None, None))
        self.assertEqual(_parse_time(True), (None, None))


class ReadLogTest(unittest.TestCase):
    def test_a_log_carrying_both_shapes_is_read_and_each_line_names_its_kind(self):
        with tempfile.TemporaryDirectory() as directory:
            path = os.path.join(directory, "run.jsonl")
            with io.open(path, "w", encoding="utf-8") as handle:
                handle.write(json.dumps({"ts": "2026-12-07T11:13:35", "message": "iso"}) + "\n")
                handle.write(json.dumps({"ts": 1765000000.0, "message": "epoch"}) + "\n")
                handle.write(json.dumps({"message": "no timestamp at all"}) + "\n")
            entries = read_log(path)
        self.assertEqual([entry["kind"] for entry in entries], ["iso", "epoch", None])
        self.assertEqual([entry["at"] is None for entry in entries], [False, False, True])


if __name__ == "__main__":
    unittest.main()
