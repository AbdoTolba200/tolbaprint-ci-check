import 'package:flutter/material.dart';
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
    expect(find.textContaining('لا توجد صورة موديل مطابقة موثوقة'), findsOneWidget);
    // No dot on a picture nobody confirmed.
    expect(find.byTooltip('تونر'), findsNothing);
  });

  testWidgets('an image the caller already resolved is still drawn', (tester) async {
    await pump(tester, printer(), hero: const ColoredBox(color: Color(0xFFEDF2FB)));
    await tester.pump();

    expect(find.byType(ColoredBox), findsWidgets);
    expect(find.textContaining('اضغط على أي مؤشر'), findsOneWidget);
  });
}
