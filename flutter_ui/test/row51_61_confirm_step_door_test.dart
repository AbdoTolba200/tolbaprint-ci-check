import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/screens/quick_print_door_words.dart';

/// Row 51.61, the second half: the door's refusal has to hold at the confirm step, not only explain itself on the
/// screen before it. Before this, a REFUSE was a sentence a person read and then printed through.
///
/// The truth table is the whole point, so each row of it is asserted: a refusal blocks while the screen would print
/// on the printer it named, and lifts when the person moves to another one. A function that blocked on every
/// refusal would fail the third and fourth cases; one that never blocked would fail the first.
void main() {
  const offline = QuickPrintDoorRefusal(reason: 'OFFLINE', printerName: 'Office');

  test('a refusal blocks the printer it named, whether or not it is the default', () {
    expect(
      quickPrintDoorBlocksSubmit(offline, selectedPrinterName: 'Office', selectedIsDefault: true),
      isTrue,
    );
    expect(
      quickPrintDoorBlocksSubmit(offline, selectedPrinterName: 'Office', selectedIsDefault: false),
      isTrue,
    );
  });

  test('the block lifts when the person moves to a different printer', () {
    expect(
      quickPrintDoorBlocksSubmit(offline, selectedPrinterName: 'Lab', selectedIsDefault: false),
      isFalse,
    );
  });

  test('but not while the screen would still print on the default the door decided about', () {
    // The refusal names a printer; the screen is on the default. Same printer, whatever the two sides call it.
    expect(
      quickPrintDoorBlocksSubmit(
        const QuickPrintDoorRefusal(reason: 'OFFLINE', printerName: 'Office (2)'),
        selectedPrinterName: 'Office',
        selectedIsDefault: true,
      ),
      isTrue,
    );
  });

  test('a refusal about there being no printer at all does not lift by changing printer', () {
    for (final reason in const ['NO_PRINTERS', 'NO_DEFAULT_PRINTER']) {
      expect(
        quickPrintDoorBlocksSubmit(
          QuickPrintDoorRefusal(reason: reason),
          selectedPrinterName: 'Lab',
          selectedIsDefault: false,
        ),
        isTrue,
        reason: '$reason is about an absence, and no later choice fills it',
      );
    }
  });

  test('no refusal blocks nothing', () {
    expect(
      quickPrintDoorBlocksSubmit(null, selectedPrinterName: 'Office', selectedIsDefault: true),
      isFalse,
    );
  });

  test('every reason that can block also has words in both languages', () {
    // The line the confirm screen shows when it blocks comes from the same table as the source screen's, so a
    // reason that blocks but cannot be worded would leave a disabled button with nothing beside it.
    const reasons = <QuickPrintDoorRefusal>[
      QuickPrintDoorRefusal(reason: 'NO_PRINTERS'),
      QuickPrintDoorRefusal(reason: 'NO_DEFAULT_PRINTER'),
      QuickPrintDoorRefusal(reason: 'OFFLINE', printerName: 'Office'),
      QuickPrintDoorRefusal(reason: 'NEEDS_ATTENTION', printerName: 'Office', condition: 'JAMMED'),
    ];
    for (final refusal in reasons) {
      for (final lang in const ['ar', 'en']) {
        final text = quickPrintDoorRefusalText(lang, refusal);
        expect(text, isNotNull, reason: '${refusal.reason} has no $lang line');
        expect(text!.trim().isEmpty, isFalse, reason: '${refusal.reason} has an empty $lang line');
        expect(text.contains('_'), isFalse, reason: '${refusal.reason} leaks a token in $lang');
      }
    }
  });
}
