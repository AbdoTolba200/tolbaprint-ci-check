import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/pump_printer_details.dart';

/// Row 52.3 reachability, pumped: the real PrinterDetailsScreen, the
/// Diagnostics tab, a tap on the entry. Fails if the entry is removed from the
/// page, and also if the page cannot render. Depends on
/// support/pump_printer_details.dart (see its header for what the page needs).
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  testWidgets('REMOVAL PROOF (pumped): Diagnostics tab of printer details opens the photo flow', (tester) async {
    final h = await pumpPrinterDetails(tester, answers: {
      'captureStillPhoto': (_) => <String, Object?>{
            'ok': true,
            'path': '/no/such/shot.jpg',
            'width': 400,
            'height': 300,
            'byteSize': 5,
          },
    });
    // Tabs: Overview, Supplies, Capabilities, Diagnostics, Jobs.
    expect(find.byType(Tab), findsNWidgets(5));
    await tester.tap(find.byType(Tab).at(3));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('diag-read-screen')), findsOneWidget);
    expect(h.calls.contains('captureStillPhoto'), isFalse, reason: 'no capture before the tap');
    await tester.tap(find.byKey(const ValueKey('diag-read-screen')));
    await tester.pumpAndSettle();
    expect(h.calls.contains('captureStillPhoto'), isTrue);
    expect(find.byKey(const Key('cropper.useArea')), findsOneWidget);
  });
}
