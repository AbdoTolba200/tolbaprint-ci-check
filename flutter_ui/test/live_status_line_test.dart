import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/live_status_line.dart';

Widget _h(Widget c, String lang) => MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: c),
    );

void main() {
  test('describe: idle without a check yet states only the interval', () {
    expect(
      LiveStatusLine.describe(ar: false, checking: false, intervalSeconds: 30),
      'Auto-refresh every 30 s',
    );
  });

  test('describe: shows the last check time, zero padded', () {
    final t = DateTime(2026, 12, 1, 9, 5, 7);
    expect(
      LiveStatusLine.describe(
          ar: false, checking: false, intervalSeconds: 30, lastCheckedAt: t),
      'Auto-refresh every 30 s • last check 09:05:07',
    );
    expect(
      LiveStatusLine.describe(
          ar: true, checking: false, intervalSeconds: 30, lastCheckedAt: t),
      contains('09:05:07'),
    );
  });

  test('describe: checking wins over everything', () {
    expect(
      LiveStatusLine.describe(
          ar: false, checking: true, intervalSeconds: 30, lastCheckedAt: DateTime(2026)),
      'Checking the printer…',
    );
  });

  testWidgets('renders a spinner only while checking', (t) async {
    await t.pumpWidget(_h(
        const LiveStatusLine(checking: true, intervalSeconds: 30), 'en'));
    expect(find.byType(CircularProgressIndicator), findsOneWidget);
    await t.pumpWidget(_h(
        const LiveStatusLine(checking: false, intervalSeconds: 30), 'en'));
    expect(find.byType(CircularProgressIndicator), findsNothing);
  });

  testWidgets('semantics label carries the same text in Arabic', (t) async {
    final h = t.ensureSemantics();
    await t.pumpWidget(_h(
        const LiveStatusLine(checking: false, intervalSeconds: 30), 'ar'));
    expect(find.bySemanticsLabel('تحديث تلقائي كل 30 ثانية'), findsOneWidget);
    h.dispose();
  });
}
