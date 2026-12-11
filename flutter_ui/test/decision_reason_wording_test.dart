// Row 50.97: the decision engine's five reasons used to arrive under keys built by interpolation, which
// no table on this side can hold. These witnesses drive the code the engine now sends, with its values,
// through the wording the panel actually uses, and fail if the table entry is missing or the fallback
// starts speaking for a code the app knows.
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_decision.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_decision_panel.dart';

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
    expect(ar, contains('Office'));
    expect(ar, contains('لا ورق'));
    expect(en, contains('no paper'));
    expect(en, isNot('host sentence'));
  });

  test('a blocking state is worded with the state the engine reported', () {
    final en = decisionReasonText('en', _r('STATE_BLOCKS_PRINTING', {'state': 'media-jam'}));
    expect(en, contains('media-jam'));
    expect(en, contains('stops printing now'));
    expect(en, isNot('host sentence'));
  });

  test('capability confidence names its source and keeps the note', () {
    final en = decisionReasonText('en', _r('CAPABILITY_TRUST', {'source': 'SNMP', 'noteAr': 'ملاحظة', 'noteEn': 'reported by the printer'}));
    expect(en, contains('SNMP'));
    expect(en, contains('reported by the printer'));
    final noNote = decisionReasonText('en', _r('CAPABILITY_TRUST', {'source': 'SNMP', 'noteAr': 'ملاحظة'}));
    expect(noNote, contains('SNMP'));
    expect(noNote, isNot(contains(';')));
  });

  test('supply reasons carry the channel, and low supply carries the level', () {
    final unknown = decisionReasonText('en', _r('SUPPLY_UNKNOWN', {'channel': 'C'}));
    expect(unknown, contains('C'));
    expect(unknown, contains('not declared'));
    final low = decisionReasonText('en', _r('SUPPLY_LOW', {'channel': 'K', 'level': '4'}));
    expect(low, contains('K'));
    expect(low, contains('4%'));
    expect(low, isNot('host sentence'));
  });

  test('a code this build does not know still shows the host sentence', () {
    final en = decisionReasonText('en', _r('SOMETHING_NEW', const {}));
    expect(en, 'host sentence');
  });
}
