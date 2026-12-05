import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/device_action.dart';

/// Spec 51.23: «إجراء واحد لكل حالة: طباعة للمؤكدة، تحقق للمرشحة، تجاهل لغير المعروفة،
/// دون أزرار شكلية» - one action per state, and no decorative buttons.
///
/// What each test asserts, in the row's own terms:
///  - a confirmed printer offers print;
///  - a candidate offers verify;
///  - an unknown device, and a device the user already corrected, offer ignore;
///  - the control on the row is exactly one button, labelled for its state and wired.
///
/// Remove the candidate branch from [devicePrimaryActionFor] and the second test fails
/// by name; make the row render two buttons and the last test fails.
void main() {
  test('a confirmed printer offers print', () {
    expect(
      devicePrimaryActionFor(confidenceBand: kBandConfirmedPrinter),
      DevicePrimaryAction.print,
    );
  });

  test('a candidate offers verify', () {
    expect(
      devicePrimaryActionFor(confidenceBand: kBandPrinterCandidate),
      DevicePrimaryAction.verify,
    );
  });

  test('an unknown device offers ignore, and so does one the user corrected', () {
    expect(
      devicePrimaryActionFor(confidenceBand: 'UNKNOWN_DEVICE'),
      DevicePrimaryAction.ignore,
    );
    // No band recorded is not a default: it is the unknown state.
    expect(devicePrimaryActionFor(confidenceBand: ''), DevicePrimaryAction.ignore);
    expect(
      devicePrimaryActionFor(confidenceBand: kBandConfirmedPrinter, markedNotAPrinter: true),
      DevicePrimaryAction.ignore,
    );
  });

  test('each state has its own label, in both languages', () {
    final Set<String> ar = DevicePrimaryAction.values
        .map((a) => devicePrimaryActionLabel(a, 'ar'))
        .toSet();
    final Set<String> en = DevicePrimaryAction.values
        .map((a) => devicePrimaryActionLabel(a, 'en'))
        .toSet();
    expect(ar.length, DevicePrimaryAction.values.length);
    expect(en.length, DevicePrimaryAction.values.length);
  });

  testWidgets('the row renders exactly one control, wired to its action', (tester) async {
    var pressed = 0;
    for (final action in DevicePrimaryAction.values) {
      await tester.pumpWidget(MaterialApp(
        home: Scaffold(
          body: DevicePrimaryActionButton(
            printerId: 'prn-1',
            action: action,
            localeName: 'ar',
            onPressed: () async => pressed++,
          ),
        ),
      ));
      expect(find.byType(FilledButton), findsOneWidget);
      expect(find.text(devicePrimaryActionLabel(action, 'ar')), findsOneWidget);
      await tester.tap(find.byType(FilledButton));
      await tester.pump();
    }
    expect(pressed, DevicePrimaryAction.values.length);
  });
}
