#!/usr/bin/env python3
"""Row 52.4: put the vendor error-code database into the app.

tool/error_code_db.json is the source (schema tolbaprint.error_code_db/v1,
generated 2026-12-05, 145 records, every one vendor_doc with a source URL).
This script writes lib/src/models/printer_error_codes_data.dart, which carries
that JSON verbatim as one raw string. The table is then data: no row is typed
by hand, and lib/src/models/printer_error_code.dart parses it on first use.

Run from flutter_ui/:

    python3 tool/gen_error_codes.py

Re-run it whenever tool/error_code_db.json changes; the drift test in
test/printer_error_match_test.dart fails if the two ever disagree.
"""
import json
import pathlib

SRC = pathlib.Path('tool/error_code_db.json')
OUT = pathlib.Path('lib/src/models/printer_error_codes_data.dart')

HEADER = '''/// GENERATED FILE - do not edit by hand.
///
/// The app's fault table, carried verbatim from tool/error_code_db.json
/// (schema {schema}, generated {generated}, {count} records).
///
/// Regenerate with `python3 tool/gen_error_codes.py` after changing the JSON.
/// test/printer_error_match_test.dart fails if this file and the JSON drift
/// apart, so a hand edit here is caught rather than shipped.
library;
'''


def main() -> None:
    db = json.loads(SRC.read_text(encoding='utf-8'))
    payload = json.dumps(db, ensure_ascii=False, separators=(',', ':'))
    # The payload goes inside a raw triple-quoted Dart string, so it must not
    # contain the delimiter. JSON never escapes with backslashes here, which is
    # why a raw string is safe for it.
    if "'''" in payload:
        raise SystemExit("payload contains the Dart string delimiter")
    header = HEADER.format(
        schema=db.get('schema', ''),
        generated=db.get('generated', ''),
        count=len(db.get('records', [])),
    )
    OUT.write_text(
        header + "\n/// The database exactly as the vendor table ships it.\n"
        "const String kErrorCodeDbJson = r'''" + payload + "''';\n",
        encoding='utf-8',
    )
    print('wrote', OUT, len(payload), 'bytes', len(db.get('records', [])), 'records')


if __name__ == '__main__':
    main()
