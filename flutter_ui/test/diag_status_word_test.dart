import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/diagnostic_row.dart';

/// The status chip says what the host's word is about. `confirmed` on a row whose value reads
/// `unresolved` looked like the screen contradicting itself; the host means the value was confirmed.
/// Anything the map does not know is printed exactly as the host wrote it.
void main() {
  DiagnosticVm item(String status, String value) => DiagnosticVm(
        title: 'Visual match',
        summary: 'Catalog matching strategy',
        technicalValue: value,
        status: status,
        titleKey: '',
        summaryKey: '',
        technicalValueKey: '',
      );

  Future<void> mount(WidgetTester t, DiagnosticVm vm, String lang) async {
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: DiagnosticRow(item: vm)),
    ));
  }

  testWidgets('confirmed names its subject, in both languages', (t) async {
    await mount(t, item('confirmed', 'unresolved'), 'en');
    expect(find.text('Value confirmed'), findsOneWidget);
    expect(find.text('confirmed'), findsNothing,
        reason: 'the bare word is what read as a claim about the match');
    await mount(t, item('confirmed', 'unresolved'), 'ar');
    expect(find.text('القيمة مؤكدة'), findsOneWidget);
  });

  testWidgets('a status the map does not know is printed verbatim', (t) async {
    await mount(t, item('needs_attention', 'paper low'), 'en');
    expect(find.text('needs_attention'), findsOneWidget,
        reason: 'the app never renames a state it was told');
  });
}
