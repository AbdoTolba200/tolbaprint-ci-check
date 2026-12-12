import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/office_note_text.dart';

/// Row 51.x: every Office note key the host can emit has words in the app's table, in both languages.
///
/// This is the drift test, and it replaces the parallel extension list in
/// app/src/test/java/com/mtolba/printerhubpro/printing/Row8_46FormatSentenceTableTest.kt as the thing that
/// catches a format or a case added on the host side without wording: that test keeps its own list of
/// extensions and cannot see a note key at all. Here the authority is the host's own set of five keys, listed
/// below with the site that emits each.
///
/// Why it matters: OfficeNoteText.forNote returns null for a key it does not know, and print_refusal.dart then
/// falls through to the family sentence - so a missing entry shows up as a vaguer sentence rather than a
/// crash, which is the kind of thing that lives for months.
///
/// Mutation that must make it fail: delete any one case from the forNote switch, or drop a template's English
/// string, and the matching assertion reds.
void main() {
  /// The five keys the host can emit, with the site that emits each:
  ///   OFFICE_NOTE_NO_EXTRACTOR        OfficePrintPlan.route, no extractor for the format
  ///   OFFICE_NOTE_POLICY_REFUSES_TEXT OfficePrintPlan.route, policy refuses the text route
  ///   OFFICE_NOTE_TEXT_NOT_APPROVED   OfficePrintPlan.prepare, text route nobody approved
  ///   OFFICE_NOTE_NO_TEXT             OfficePrintPlan.prepare, extraction failed
  ///   OFFICE_NOTE_ROUTE_CHANGED       OfficeRouteAttempts.of, the ran route is not the promised one
  const hostKeys = <String>[
    'OFFICE_NOTE_NO_EXTRACTOR',
    'OFFICE_NOTE_POLICY_REFUSES_TEXT',
    'OFFICE_NOTE_TEXT_NOT_APPROVED',
    'OFFICE_NOTE_NO_TEXT',
    'OFFICE_NOTE_ROUTE_CHANGED',
  ];

  test('51.x: every note key the host can emit is worded in Arabic and in English', () {
    // The params the host sends with each key, and the ones that key's sentence speaks. The two lists differ
    // on purpose for one key: the approval refusal is sent an extension and does not use it, because the file
    // was not refused for its type - a witness written before this test pins that wording
    // (row50_85_office_note_key_path_test.dart, "a refusal names the format the person has in front of them").
    const paramsFor = <String, Map<String, String>>{
      'OFFICE_NOTE_NO_EXTRACTOR': {'ext': 'DOC'},
      'OFFICE_NOTE_POLICY_REFUSES_TEXT': {'ext': 'DOC'},
      'OFFICE_NOTE_TEXT_NOT_APPROVED': {'ext': 'DOC'},
      'OFFICE_NOTE_NO_TEXT': {'ext': 'DOC'},
      'OFFICE_NOTE_ROUTE_CHANGED': {
        'promised': 'TEXT',
        'actual': 'NATIVE',
        'promisedProtocol': 'RAW',
        'actualProtocol': 'IPP',
      },
    };
    const spokenFor = <String, List<String>>{
      'OFFICE_NOTE_NO_EXTRACTOR': ['DOC'],
      'OFFICE_NOTE_POLICY_REFUSES_TEXT': ['DOC'],
      'OFFICE_NOTE_TEXT_NOT_APPROVED': <String>[],
      'OFFICE_NOTE_NO_TEXT': ['DOC'],
      'OFFICE_NOTE_ROUTE_CHANGED': ['TEXT', 'NATIVE', 'RAW', 'IPP'],
    };
    for (final key in hostKeys) {
      final params = paramsFor[key]!;
      final ar = OfficeNoteText.forNote('ar', key, params);
      final en = OfficeNoteText.forNote('en', key, params);
      expect(ar, isNotNull, reason: '$key has no Arabic sentence, so an Arabic screen gets the family line');
      expect(en, isNotNull, reason: '$key has no English sentence, so an English screen gets the family line');
      expect(RegExp(r'[\u0600-\u06FF]').hasMatch(en!), isFalse,
          reason: '$key words Arabic into an English sentence: $en');
      for (final value in spokenFor[key]!) {
        expect(ar!.contains(value), isTrue,
            reason: '$key dropped a value its sentence speaks ($value): $ar');
        expect(en.contains(value), isTrue,
            reason: '$key dropped a value its sentence speaks ($value): $en');
      }
      // And whatever it speaks, it never leaves a placeholder behind: a template that named a param the
      // caller does not send would show "{ext}" to a person.
      expect(ar!.contains('{'), isFalse, reason: '$key left a placeholder in the Arabic sentence: $ar');
      expect(en.contains('{'), isFalse, reason: '$key left a placeholder in the English sentence: $en');
    }
  });

  test('51.x: a key the table does not know is null, which is why the drift above matters', () {
    expect(OfficeNoteText.forNote('en', 'OFFICE_NOTE_NOT_A_REAL_KEY', const {}), isNull);
  });
}
