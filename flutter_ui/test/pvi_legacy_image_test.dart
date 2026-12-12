import 'package:flutter/material.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

/// 46.1 on the degraded path: with no profile to vouch for an image, the panel must not draw the catalog's
/// candidate URL. FlutterUiBridgeMapper fills imageUrl from printer.catalogImageUrl, so drawing it here was an
/// unconfirmed model photo on the screen, which is exactly what 46.1 keeps off it.
void main() {
  PrinterSummaryVm printer({String imageUrl = 'https://catalog.example/m404.png'}) =>
      PrinterSummaryVm.fromMap({
        'id': 'p1',
        'displayName': 'Office LaserJet',
        'vendor': 'HP',
        'model': 'LaserJet Pro M404dn',
        'imageUrl': imageUrl,
        'hotspots': [
          {'id': 'toner', 'component': 'toner', 'label': 'تونر', 'dataKey': 'ink:K', 'x': 0.5, 'y': 0.5},
        ],
      });

  Future<void> pump(WidgetTester tester, PrinterSummaryVm p, {Widget? hero}) => tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: ListView(children: [PrinterVisualPanel(printer: p, heroImageOverride: hero)]),
          ),
        ),
      );

  testWidgets('a catalog candidate photo is not drawn when nothing vouches for it', (tester) async {
    await pump(tester, printer());
    await tester.pump();

    expect(find.byType(Image), findsNothing);
    // Worded from the panel's own table: this host is English, so the note is English. The Arabic wording is
    // asserted in the Arabic case at the end of this file.
    expect(find.textContaining('No verified model image'), findsOneWidget);
    // No dot on a picture nobody confirmed.
    expect(find.byTooltip('تونر'), findsNothing);
  });

  testWidgets('an image the caller already resolved is still drawn', (tester) async {
    await pump(tester, printer(), hero: const ColoredBox(color: Color(0xFFEDF2FB)));
    await tester.pump();

    expect(find.byType(ColoredBox), findsWidgets);
    expect(find.textContaining('Tap any marker'), findsOneWidget);
  });

  testWidgets('the same notes in Arabic, on an Arabic screen', (tester) async {
    tester.view.physicalSize = const Size(900, 2200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final p = PrinterSummaryVm.fromMap(const {
      'id': 'p1',
      'displayName': 'Office HP',
      'vendor': 'HP',
      'model': 'M404',
      'onlineState': 'ONLINE',
      'readinessState': 'READY',
      'connectionKind': 'network',
    });
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: ListView(children: [PrinterVisualPanel(printer: p)])),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    // The legacy path draws no picture, so it carries the note that says so and no marker hint.
    expect(find.textContaining('لا توجد صورة موديل مطابقة موثوقة'), findsOneWidget);
    expect(find.textContaining('اضغط على أي مؤشر'), findsNothing);
  });
}
