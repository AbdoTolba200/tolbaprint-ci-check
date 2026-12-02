import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_flow_shared.dart';

Widget _h(String lang, PrintFlowStep step) => MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrintFlowStepper(current: step)),
    );

void main() {
  testWidgets('stepper reads as one phrase in English', (t) async {
    final h = t.ensureSemantics();
    await t.pumpWidget(_h('en', PrintFlowStep.setup));
    expect(find.bySemanticsLabel('Step 3 of 5: Setup'), findsOneWidget);
    h.dispose();
  });

  testWidgets('stepper reads as one phrase in Arabic', (t) async {
    final h = t.ensureSemantics();
    await t.pumpWidget(_h('ar', PrintFlowStep.confirm));
    expect(find.bySemanticsLabel('الخطوة 4 من 5: التأكيد'), findsOneWidget);
    h.dispose();
  });

  testWidgets('stepper still renders visually at 1.6x text in RTL', (t) async {
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      builder: (c, child) => MediaQuery(
        data: MediaQuery.of(c).copyWith(textScaler: const TextScaler.linear(1.6)),
        child: child!,
      ),
      home: const Scaffold(body: PrintFlowStepper(current: PrintFlowStep.live)),
    ));
    expect(t.takeException(), isNull);
  });
}
