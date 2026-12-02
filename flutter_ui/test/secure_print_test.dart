import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/engine_flags.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/secure_print_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/secure_print_strings.dart';

void main() {
  test('EngineFlags defaults to everything off, also on failure', () {
    expect(EngineFlags.fromMap(null).securePrintPin, isFalse);
    expect(EngineFlags.fromMap({'ok': false, 'error': 'X'}).securePrintPin, isFalse);
    expect(EngineFlags.fromMap({'ok': true}).securePrintPin, isFalse);
    final f = EngineFlags.fromMap({
      'ok': true,
      'flags': {'securePrintPin': true, 'interruptedSendChoice': true, 'pagesPrintedKnown': false},
    });
    expect(f.securePrintPin, isTrue);
    expect(f.interruptedSendChoice, isTrue);
    expect(f.pagesPrintedKnown, isFalse);
  });

  test('PIN field only when supported AND protocol is IPP', () {
    const on = EngineFlags(securePrintPin: true);
    expect(securePrintFieldAvailable(flags: on, protocol: 'IPP'), isTrue);
    expect(securePrintFieldAvailable(flags: on, protocol: 'ipp'), isTrue);
    expect(securePrintFieldAvailable(flags: on, protocol: 'AUTO'), isFalse);
    expect(securePrintFieldAvailable(flags: on, protocol: 'RAW'), isFalse);
    expect(securePrintFieldAvailable(flags: const EngineFlags(), protocol: 'IPP'), isFalse);
  });

  test('strings: both languages, known error codes mapped, unknown is generic', () {
    for (final k in securePrintStringKeys) {
      expect(securePrintText('ar', k).isNotEmpty && securePrintText('en', k).isNotEmpty, isTrue, reason: k);
    }
    expect(securePrintErrorText('en', 'SECURE_PRINT_REQUIRES_IPP'), contains('IPP'));
    expect(securePrintErrorText('en', 'INVALID_PIN_OR_HOLD'), contains('not valid'));
    expect(securePrintErrorText('en', 'SOMETHING_ELSE'), contains('Could not prepare'));
    expect(securePrintErrorText('en', 'SOMETHING_ELSE'), isNot(contains('SOMETHING_ELSE')));
  });

  testWidgets('PIN field is obscured by default and the eye toggles it', (tester) async {
    final c = TextEditingController();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(body: SecurePrintCard(controller: c)),
    ));
    TextField field() => tester.widget<TextField>(find.byKey(const ValueKey('secure-print-pin')));
    expect(field().obscureText, isTrue);
    expect(field().enableSuggestions, isFalse);
    await tester.enterText(find.byKey(const ValueKey('secure-print-pin')), '1234');
    expect(c.text, '1234');
    await tester.tap(find.byKey(const ValueKey('secure-print-toggle')));
    await tester.pump();
    expect(field().obscureText, isFalse);
    expect(find.text('Secure print (PIN)'), findsOneWidget);
  });

  testWidgets('needs-IPP note renders', (tester) async {
    await tester.pumpWidget(const MaterialApp(
      locale: Locale('en'),
      home: Scaffold(body: SecurePrintNeedsIppNote()),
    ));
    expect(find.byKey(const ValueKey('secure-print-needs-ipp')), findsOneWidget);
  });
}
