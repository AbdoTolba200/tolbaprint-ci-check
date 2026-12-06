# Row 52.4: vendor fault database

The shipped table is generated from `flutter_ui/tool/error_code_db.json` by
`python3 tool/gen_error_codes.py` (run from `flutter_ui`). The generated Dart
file carries the JSON, and `PrinterErrorCode.fromRecord` reads it. There is no
second hand-written production table. The drift test compares the decoded
shipped JSON with the source file.

The database has 145 records: 49 printed-code records, 76 English display-message
records and 20 light-pattern records. Every record retains its vendor source,
model families, Arabic meaning, ordered Arabic steps and stop condition.

Known limits, intentionally not filled:

- The 20 light patterns are visual states, not fault text. Text matching excludes
  all of them, even when their English description resembles readable text.
- Arabic display variants are null on every record. Arabic fault phrases are
  not matched. Codes, including Arabic-Indic digits, and English display text
  are matched; the displayed meaning and steps are Arabic.
- Eleven repeated English display phrases have model-specific conflicting
  answers. Without a selected-model binding the matcher keeps these text-only,
  rather than selecting a vendor's steps by table order. Identical duplicate
  answers remain usable. A model-scoped flow is still needed for those eleven.

The old hand-written table contained 12 broad HP, Canon imageRUNNER and Ricoh
families. They are replaced, not merged. Unsupported old answers, including
E000-0001, SC541, 50.2 and the incomplete 13.10, now remain text-only.

New printed-code coverage includes Canon E02/E03/E04/E05/E07/E08/E09/E11/E14/E15/
E57/E60/E62, P02/P03/P05/P06/P07/P08/P09/P10/P22/P26/P27/P28/P29,
#001/#009/#010/#701/#749/#851/#852/#853/#856/#857/#858/#859/#860/#861/#862/#863/
#864/#865/#889/#919/#923/#934/#939, HP 71.A2.## and Lexmark 42.xy.
HP's supported jam templates are now the specific vendor templates in the
file, not every code beginning with 13. English display messages also add
coverage for Brother, Epson, Xerox and Zebra, subject to the ambiguity limit.

Tests retain the camera-to-panel reach checks, now using E03 because it is in
the new table. Unknown codes still have no meaning or steps. Source drift,
record counts, source URLs, all ordered steps, stop conditions, light exclusions,
Arabic output-only behavior, bounded templates, aliases, OCR repair and
multiple codes are checked.

# Catalog publish gate side task

Applied the supplied patch unchanged to catalog main base a3edc59 on new branch
`transfer/catalog-publish-gate`, commit
`21d90946768bea416dfc0e1953fdd9106e4d2fd3`.
Tests: 7 passed, 0 failed. Gate: 6002 identities, 65 makes, 6002 profiles,
65 shards. ZIP SHA256:
`1e7a97f116ad1c0f9facb3da4ef4038497cf2fb28a529115ac9128555e9efec6`.

No PR was created. The push returned this create-PR link:
https://github.com/AbdoTolba200/tolbaprint-catalog/pull/new/transfer/catalog-publish-gate

No merge and no branch-protection change. The live account reports repository
admin access, but main remains unprotected, with no rulesets. The supplied
workflow triggers on main pushes and qualifying PRs, not this branch push.
Path filters can leave unrelated required-check PRs waiting; its shrink check
uses the checkout's VERSION.json, not a separately retrieved base version.
