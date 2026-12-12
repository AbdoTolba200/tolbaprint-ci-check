import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/capabilities_screen.dart';

Widget _h(String lang, Map<String, dynamic>? caps) => MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: CapabilitiesPanel(capabilities: caps, legacyRows: const []),
      ),
    );

const _caps = {
  'attributes': [
    {'name': 'Duplex', 'status': 'supported'},
    {'name': 'Staple', 'status': 'unsupported'},
    {'name': 'Color', 'status': 'confirmed'},
  ],
};

void main() {
  testWidgets('plain status words are localized in Arabic', (t) async {
    await t.pumpWidget(_h('ar', _caps));
    expect(find.text('SUPPORTED'), findsNothing);
    expect(find.text('مدعوم'), findsWidgets);
    expect(find.text('غير مدعوم'), findsWidgets);
  });

  testWidgets('a status the screen knows still gets the screen\'s own word', (t) async {
    await t.pumpWidget(_h('ar', const {
      'attributes': [
        {'name': 'Duplex', 'status': 'supported'},
        {'name': 'Staple', 'status': 'unsupported'},
        {'name': 'Color', 'status': 'available'},
        {'name': 'Media', 'status': 'limited'},
        {'name': 'Resolution', 'status': 'not_reported'},
      ],
    }));
    // supported and available are the same claim about a printer, so both read as the same word.
    expect(find.text('مدعوم'), findsWidgets);
    expect(find.text('غير مدعوم'), findsWidgets);
    expect(find.text('محدود'), findsOneWidget);
    expect(find.text('لم تُبلَّغ'), findsOneWidget);
    // The core's token never stands in for a word this build already has.
    expect(find.text('available'), findsNothing);
    expect(find.text('AVAILABLE'), findsNothing);
    expect(find.text('not_reported'), findsNothing);
  });

  testWidgets('a status this build does not know is drawn exactly as the core sent it', (t) async {
    await t.pumpWidget(_h('ar', _caps));
    // 'confirmed' is not one of the states this screen words, so the chip carries the core's token unchanged, in the
    // case the core used. It used to be upper-cased, which turned a machine token into something that looks like a
    // label: the state was never observed as "CONFIRMED", it was observed as "confirmed".
    expect(find.text('confirmed'), findsOneWidget);
    expect(find.text('CONFIRMED'), findsNothing);
  });

  testWidgets('an unknown status keeps its own case, mixed case included', (t) async {
    await t.pumpWidget(_h('en', const {
      'attributes': [
        {'name': 'Color', 'status': 'PartiallySupported'},
      ],
    }));
    expect(find.text('PartiallySupported'), findsOneWidget);
    expect(find.text('PARTIALLYSUPPORTED'), findsNothing);
    expect(find.text('partiallysupported'), findsNothing);
  });

  testWidgets('English keeps the same words', (t) async {
    await t.pumpWidget(_h('en', _caps));
    expect(find.text('Supported'), findsWidgets);
    expect(find.text('Unsupported'), findsWidgets);
  });

  testWidgets('empty payload does not show the developer method name', (t) async {
    await t.pumpWidget(_h('en', null));
    expect(find.text('getPrinterCapabilities'), findsNothing);
  });
}
