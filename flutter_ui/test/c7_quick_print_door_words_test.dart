import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/screens/quick_print_door_words.dart' as door;

/// Row 51.61: the three refusals the quick-print door can make, worded in both languages.
///
/// The defect this guards: a refusal that exists in one language only. The screen speaks whichever language it is
/// showing, so every line here must exist in both, name no token, and say what to do.
void main() {
  const reasons = ['NO_PRINTERS', 'NO_DEFAULT_PRINTER', 'OFFLINE', 'NEEDS_ATTENTION'];
  const conditions = ['JAMMED', 'PAPER_EMPTY', 'ERROR'];

  test('every refusal exists in both languages and names no token', () {
    for (final reason in reasons) {
      for (final lang in const ['ar', 'en']) {
        final text = door.quickPrintDoorRefusalText(
          lang,
          door.QuickPrintDoorRefusal(reason: reason, printerName: 'Office'),
        );
        expect(text, isNotNull, reason: '$reason has no $lang line');
        expect(text!.trim(), isNotEmpty, reason: '$reason is blank in $lang');
        expect(text.contains(reason), isFalse, reason: '$reason leaks its token in $lang');
        expect(text.contains('_'), isFalse, reason: '$reason leaks a token in $lang');
      }
    }
  });

  test('every condition the printer can report is worded in both languages and names the printer', () {
    // 50.53: the condition is the fact the app was told and never used. Each one must exist in both languages,
    // must not leak its token, and must name the printer the widget named.
    for (final condition in conditions) {
      for (final lang in const ['ar', 'en']) {
        final text = door.quickPrintDoorRefusalText(
          lang,
          door.QuickPrintDoorRefusal(reason: 'NEEDS_ATTENTION', printerName: 'Office', condition: condition),
        );
        expect(text, isNotNull, reason: '$condition has no $lang line');
        expect(text!.contains('Office'), isTrue, reason: '$condition must name the printer in $lang');
        expect(text.contains(condition), isFalse, reason: '$condition leaks its token in $lang');
        expect(text.contains('_'), isFalse, reason: '$condition leaks a token in $lang');
      }
    }
    // And the three conditions do not read the same: a jam is not "out of paper".
    final jam = door.quickPrintDoorRefusalText(
      'en',
      const door.QuickPrintDoorRefusal(reason: 'NEEDS_ATTENTION', condition: 'JAMMED'),
    );
    final empty = door.quickPrintDoorRefusalText(
      'en',
      const door.QuickPrintDoorRefusal(reason: 'NEEDS_ATTENTION', condition: 'PAPER_EMPTY'),
    );
    expect(jam, isNot(empty));
  });

  test('the offline line names the printer the widget named', () {
    const refusal = door.QuickPrintDoorRefusal(reason: 'OFFLINE', printerName: 'Office');
    expect(door.quickPrintDoorRefusalText('en', refusal), contains('Office'));
    expect(door.quickPrintDoorRefusalText('ar', refusal), contains('Office'));
    // And with nothing to name it still says the whole thing rather than trailing a separator.
    const unnamed = door.QuickPrintDoorRefusal(reason: 'OFFLINE');
    expect(door.quickPrintDoorRefusalText('en', unnamed), isNot(contains('  ')));
    expect(door.quickPrintDoorRefusalText('en', unnamed), isNot(startsWith(' is')));
  });

  test('a proceed, a deferral and an unknown reason say nothing rather than something wrong', () {
    expect(door.quickPrintDoorRefusalText('en', null), isNull);
    // An unknown reason is worded by the generic line, never shown as the token it is.
    final unknown = door.quickPrintDoorRefusalText(
      'en',
      const door.QuickPrintDoorRefusal(reason: 'A_REASON_THIS_BUILD_NEVER_SENDS'),
    );
    expect(unknown, isNotNull);
    expect(unknown!.contains('A_REASON_THIS_BUILD_NEVER_SENDS'), isFalse);
  });
}
