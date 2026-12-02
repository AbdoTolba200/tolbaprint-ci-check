import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/loading_pane.dart';

Widget _h(String lang) => MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: const Scaffold(
        body: LoadingPane(arLabel: 'جارٍ التحميل', enLabel: 'Loading'),
      ),
    );

void main() {
  testWidgets('shows spinner and English sentence', (t) async {
    await t.pumpWidget(_h('en'));
    expect(find.byType(CircularProgressIndicator), findsOneWidget);
    expect(find.text('Loading'), findsOneWidget);
  });

  testWidgets('shows the Arabic sentence and announces it', (t) async {
    final h = t.ensureSemantics();
    await t.pumpWidget(_h('ar'));
    expect(find.text('جارٍ التحميل'), findsOneWidget);
    expect(find.bySemanticsLabel('جارٍ التحميل'), findsOneWidget);
    h.dispose();
  });
}
