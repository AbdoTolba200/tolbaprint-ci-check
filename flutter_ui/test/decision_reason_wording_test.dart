// Row 50.97: the decision engine's five reasons used to arrive under keys built by interpolation, which
// no table on this side can hold. These witnesses drive the code the engine now sends, with its values,
// through the wording the panel actually uses, and fail if the table entry is missing or the fallback
// starts speaking for a code the app knows.
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_decision.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_decision_panel.dart';

/// 50.97: every number and every Latin value in these sentences is wrapped in U+2068/U+2069, the
/// first-strong isolates, because a bare number inside an RTL line reorders and this app's Arabic has
/// to read correctly. The comparisons below strip those two characters on both sides so an assertion
/// is about the words and the values rather than about invisible punctuation - and the last test in
/// this file asserts the isolates are there, so they are proved on purpose instead of by accident.
String _plain(String s) => s.replaceAll('\u2068', '').replaceAll('\u2069', '');

DecisionReason _r(String code, Map<String, String> params) => DecisionReason(
      code: code,
      text: 'نص المضيف',
      textEn: 'host sentence',
      params: params,
    );

void main() {
  test('a ruled-out printer is worded from the table, in both languages', () {
    final ar = decisionReasonText('ar', _r('PRINTER_REJECTED', {'printer': 'Office', 'reasonsAr': 'لا ورق', 'reasonsEn': 'no paper'}));
    final en = decisionReasonText('en', _r('PRINTER_REJECTED', {'printer': 'Office', 'reasonsAr': 'لا ورق', 'reasonsEn': 'no paper'}));
    expect(_plain(ar), contains('Office'));
    expect(_plain(ar), contains('لا ورق'));
    expect(_plain(en), contains('no paper'));
    expect(en, isNot('host sentence'));
  });

  test('a blocking state is worded with the state the engine reported', () {
    final en = decisionReasonText('en', _r('STATE_BLOCKS_PRINTING', {'state': 'media-jam'}));
    expect(_plain(en), contains('media-jam'));
    expect(_plain(en), contains('stops printing now'));
    expect(en, isNot('host sentence'));
  });

  test('capability confidence names its source and keeps the note', () {
    final en = decisionReasonText('en', _r('CAPABILITY_TRUST', {'source': 'SNMP', 'noteAr': 'ملاحظة', 'noteEn': 'reported by the printer'}));
    expect(_plain(en), contains('SNMP'));
    expect(_plain(en), contains('reported by the printer'));
    final noNote = decisionReasonText('en', _r('CAPABILITY_TRUST', {'source': 'SNMP', 'noteAr': 'ملاحظة'}));
    expect(_plain(noNote), contains('SNMP'));
    expect(noNote, isNot(contains(';')));
  });

  test('supply reasons carry the channel, and low supply carries the level', () {
    final unknown = decisionReasonText('en', _r('SUPPLY_UNKNOWN', {'channel': 'C'}));
    expect(_plain(unknown), contains('C'));
    expect(_plain(unknown), contains('not declared'));
    final low = decisionReasonText('en', _r('SUPPLY_LOW', {'channel': 'K', 'level': '4'}));
    expect(_plain(low), contains('K'));
    expect(_plain(low), contains('4%'));
    expect(low, isNot('host sentence'));
  });

  test('a code this build does not know still shows the host sentence', () {
    final en = decisionReasonText('en', _r('SOMETHING_NEW', const {}));
    expect(en, 'host sentence');
  });
  test('the values a sentence carries are isolated, so an RTL line cannot reorder them', () {
    final low = decisionReasonText('en', _r('SUPPLY_LOW', {'channel': 'K', 'level': '4'}));
    expect(low, contains('\u2068K\u2069'),
        reason: 'the channel is wrapped in first-strong isolates, which is what keeps a Latin value '
            'from jumping to the wrong end of an Arabic sentence');
    expect(low, contains('\u20684\u2069'),
        reason: 'the level is wrapped the same way: a bare 4 in an RTL line is the defect 50.97 fixed');
  });
}
