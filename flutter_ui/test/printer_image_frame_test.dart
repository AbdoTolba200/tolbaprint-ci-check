import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

// The printer picture has one frame on both surfaces that show it: the printer card and the
// printer screen's panel. 4:3, the whole picture (contain), one neutral background, and the
// placeholder in exactly the same box as the picture. These drive the real PrinterCard and
// PrinterVisualPanel, so removing the frame from either one fails here by name.

PrinterSummaryVm _printer({String imageUrl = ''}) => PrinterSummaryVm.fromMap({
      'id': 'p1',
      'displayName': 'Office LaserJet',
      'vendor': 'HP',
      'model': 'LaserJet Pro M404dn',
      'imageUrl': imageUrl,
      // When this catalogue source was checked. A literal, so a reader can see the claim.
      'catalogResolvedAt': 1738368000000,
      'imageAssetKey': 'laser-office',
      'onlineState': 'ONLINE',
      'readinessState': 'READY',
      'connectionKind': 'network',
      'primaryProtocol': 'ipp',
      'ipAddress': '192.168.1.50',
    });

Map<String, dynamic> _profile({required bool hasImage}) => {
      'ok': true,
      'printerId': 'p1',
      'generatedAt': 1699000000000,
      'image': hasImage
          ? {
              'localPath': '',
              'remoteUrl': 'https://images.example/m404dn.png',
              'checkedAt': '2025-02-01',
              'source': 'official',
              'matchConfidence': 0.92,
              'isVerifiedModel': true,
              'isRepresentative': false,
              'label': 'HP LaserJet Pro M404dn',
            }
          : null,
      'modelProfile': {
        'id': 'm404dn',
        'matched': true,
        'matchMethod': 'alias',
        'layoutQuality': 'documented',
        'dataQuality': 'documented',
      },
      'components': <Map<String, dynamic>>[],
    };

Widget _card(PrinterSummaryVm p) => MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: SingleChildScrollView(child: PrinterCard(printer: p, onTap: () {}))),
    );

Widget _panel(PrinterSummaryVm p, {VisualProfileVm? profile}) => MaterialApp(
      home: Scaffold(body: ListView(children: [PrinterVisualPanel(printer: p, profile: profile)])),
    );

Finder _panelFrame() => find.descendant(of: find.byType(PrinterVisualPanel), matching: find.byKey(const Key('printer-image-frame')));

double _ratio(Rect r) => r.width / r.height;

void main() {
  const ratio = 4 / 3;

  testWidgets('the card frame is 4:3 with or without an image, and the same box', (tester) async {
    await tester.pumpWidget(_card(_printer(imageUrl: 'https://images.example/m404dn.png')));
    await tester.pump();
    final withImage = tester.getRect(find.byKey(const Key('printer-image-frame')));
    expect(_ratio(withImage), closeTo(ratio, 0.01));
    expect(find.byType(Image), findsOneWidget);
    expect(tester.widget<Image>(find.byType(Image)).fit, BoxFit.contain);

    await tester.pumpWidget(_card(_printer()));
    await tester.pump();
    final placeholder = tester.getRect(find.byKey(const Key('printer-image-frame')));
    expect(find.byType(Image), findsNothing);
    expect(placeholder, withImage);
    // The icon sits inside that same box.
    expect(placeholder.contains(tester.getCenter(find.byIcon(Icons.local_printshop_rounded))), isTrue);
  });

  testWidgets('the card frame has one neutral background, no gradient', (tester) async {
    await tester.pumpWidget(_card(_printer()));
    final deco = tester.widget<DecoratedBox>(find.byKey(const Key('printer-image-frame'))).decoration as BoxDecoration;
    expect(deco.gradient, isNull);
    expect(deco.color, isNotNull);
  });

  testWidgets('the panel frame is 4:3 on the catalog path, image or placeholder', (tester) async {
    await tester.pumpWidget(_panel(_printer(imageUrl: 'https://images.example/m404dn.png')));
    await tester.pump();
    expect(_panelFrame(), findsOneWidget);
    final withImage = tester.getRect(_panelFrame());
    expect(_ratio(withImage), closeTo(ratio, 0.01));
    await tester.pumpWidget(_panel(_printer()));
    await tester.pump();
    expect(tester.getRect(_panelFrame()), withImage);
  });

  testWidgets('the panel frame is 4:3 on the profile path, image or placeholder, contain', (tester) async {
    await tester.pumpWidget(_panel(_printer(), profile: VisualProfileVm.fromMap(_profile(hasImage: true))));
    await tester.pump();
    final withImage = tester.getRect(_panelFrame());
    expect(_ratio(withImage), closeTo(ratio, 0.01));
    for (final img in tester.widgetList<Image>(find.byType(Image))) {
      expect(img.fit, BoxFit.contain);
    }
    await tester.pumpWidget(_panel(_printer(), profile: VisualProfileVm.fromMap(_profile(hasImage: false))));
    await tester.pump();
    expect(tester.getRect(_panelFrame()), withImage);
  });

  testWidgets('both surfaces use the same ratio constant', (tester) async {
    expect(kPrinterImageAspect, ratio);
    await tester.pumpWidget(_panel(_printer()));
    expect(tester.widget<AspectRatio>(_panelFrame()).aspectRatio, kPrinterImageAspect);
  });
}
