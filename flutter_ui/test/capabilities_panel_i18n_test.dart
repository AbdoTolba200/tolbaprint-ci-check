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

  testWidgets('other core statuses stay as received (uppercased)', (t) async {
    await t.pumpWidget(_h('ar', _caps));
    expect(find.text('CONFIRMED'), findsOneWidget);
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
