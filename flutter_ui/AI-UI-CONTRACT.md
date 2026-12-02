# AI surface: what the Flutter UI reads from the host

The UI never writes the words the user reads from anything the model produces.
The model outputs settings only. Every question and every explanation on screen
comes from the app's own string table (`lib/src/screens/brain_strings.dart`,
with Alexandrian and Saidi overrides in `lib/src/dialect/brain_dialects.dart`).

## `interpretRequest`

The UI reads these fields. All are optional; a missing or wrongly typed field is
ignored and the surface stays quiet.

| field | shape | the UI does |
| --- | --- | --- |
| `ok` | bool | nothing is taken unless true |
| `values` | `{paperSize, colorMode, duplexMode, quality, paperSource, copies}` | applies a value only when this printer offers it |
| `docKind` | one of `photo document spreadsheet slides form receipt id_card other` | shows "Looks like …" |
| `reason` | `history` \| `printer` | unused by this surface |
| `refusals` (alias `narrowed`) | `[{key, requested?, applied?, reason?}]` | one line per setting saying why it stayed as it was |
| `clarify` (aliases `clarification`, `ask`) | `{key, options?}` or just `"key"` | one short question, answered with this printer's own values |

`key` in both lists must be one of the six settings. Anything else is dropped,
so a new key needs a UI change before it can appear.

### Refusal reasons

`NOT_SUPPORTED`, `CAPABILITY_UNKNOWN`, `GATE_REJECTED`, `CONFLICT`. Any other
code, or none, gets the plain wording. A refusal with no `values` entry is still
shown: that is how a setting the gate rejected outright is explained.

### Rules the UI enforces

- A value this printer does not offer is never swapped in, and never dropped in
  silence: the screen keeps what it had and shows a refusal line for it. If the
  host names no reason, the line says the printer cannot do that setting that
  way (`NOT_SUPPORTED`).
- A question is only shown when this printer offers at least one of the values
  the host allows. Otherwise the field says nothing rather than asking something
  the user cannot answer.
- Words sent by the host are ignored, including any `question`/`text` field. The
  host names a setting; the app supplies the sentence.

## Arabic wording

Cairene is the default and the fallback. The base `ar` text in
`brain_strings.dart` is Cairene; Alexandrian and Saidi override only the keys
they list, so a missing override shows the Cairene line rather than a
half-translated one. Both dialect maps are flagged for native review
(`kBrainDialectsNeedNativeReview`), as are the base strings
(`kBrainStringsNeedNativeReview`). Consent, delete and reset wording never takes
a dialect override (`kBrainNoDialect`).

The user's choice is `DialectState.pref` (Auto / Cairene / Alexandrian / Saidi);
Auto learns only from Arabic text the user types in the request field, on the
device, and nothing is stored or sent. Widgets that show this wording mix in
`DialectRebuild` so a change rewrites the text in place.
