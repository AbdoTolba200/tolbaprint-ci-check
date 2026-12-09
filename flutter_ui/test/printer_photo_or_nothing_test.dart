import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

/// The picture slot holds a photograph of the model, or it says what we did not get. Never a drawing.
///
/// The owner rejected drawn printers on 2026-12-09 ("he is not to see another drawing"), and the same day's probes added
/// the two pictures that must never reach the frame either: a brand wordmark served from /img/brand/, and a photograph
/// of a different machine. These drive the real panel and the real card, so removing the rule from either one fails
/// here by name.
void main() {
  PrinterSummaryVm printer({String imageUrl = ''}) => PrinterSummaryVm.fromMap({
        'id': 'p1',
        'displayName': 'Office LaserJet',
        'vendor': 'HP',
        'model': 'LaserJet Pro M404dn',
        'imageUrl': imageUrl,
        'imageAssetKey': 'laser-office',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
      });

  VisualProfileVm profileWith(Map<String, dynamic>? image) => VisualProfileVm.fromMap({
        'ok': true,
        'printerId': 'p1',
        'image': image,
        'components': const [],
      });

  Widget panel(PrinterSummaryVm p, {VisualProfileVm? profile}) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: ListView(children: [PrinterVisualPanel(printer: p, profile: profile)])),
      );

  Widget card(PrinterSummaryVm p) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: SingleChildScrollView(child: PrinterCard(printer: p, onTap: () {}))),
      );

  Finder frame() => find.byKey(const Key('printer-image-frame'));
  Finder drawsInsideFrame() => find.descendant(of: frame(), matching: find.byType(CustomPaint));

  testWidgets('with no photograph the slot says so and draws nothing', (tester) async {
    await tester.pumpWidget(panel(printer(), profile: profileWith(null)));
    await tester.pump();

    expect(find.byType(Image), findsNothing);
    // The drawing is gone: nothing inside the frame paints a printer.
    expect(drawsInsideFrame(), findsNothing);
    // The absence is stated in words, and the glyph means "no picture" rather than showing one.
    expect(find.textContaining('لا توجد صورة موثّقة'), findsOneWidget);
    expect(find.byIcon(Icons.image_not_supported_outlined), findsOneWidget);
  });

  testWidgets('a brand wordmark is not a picture of the printer', (tester) async {
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'localPath': '',
        'remoteUrl': 'https://images.icecat.biz/img/brand/high/30_a1add69f66f34abba91b236beab13ff1.jpg',
        'source': 'official',
        'showImage': true,
        'placeholderLabelAr': 'لا توجد صورة موثّقة لهذا الطراز',
      }),
    ));
    await tester.pump();

    expect(find.byType(Image), findsNothing);
    expect(drawsInsideFrame(), findsNothing);
    expect(find.textContaining('لا توجد صورة موثّقة'), findsOneWidget);
  });

  testWidgets('the host saying yes with a real https photograph fills the frame', (tester) async {
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'localPath': '',
        'remoteUrl': 'https://images.icecat.biz/img/gallery/fe58ffa39e4ecadfa24b061adcce57d47d50a3ba.jpg',
        'source': 'official',
        'showImage': true,
      }),
    ));
    await tester.pump();

    // The frame hands the photograph to an Image and paints nothing of its own. (A widget test has no network, so the
    // fetch fails and the error path shows the no-photo slot; the real photograph is proved by the screen capture.)
    final image = tester.widget<Image>(find.byType(Image));
    expect(image.fit, BoxFit.contain);
    expect(drawsInsideFrame(), findsNothing);
  });

  testWidgets('the host saying no keeps the picture off the screen', (tester) async {
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'localPath': '/tmp/model.png',
        'remoteUrl': 'https://images.example/m404dn.png',
        'source': 'official',
        'showImage': false,
        'placeholderLabelEn': 'No verified photo of this model',
      }),
    ));
    await tester.pump();

    expect(find.byType(Image), findsNothing);
    expect(find.text('No verified photo of this model'), findsOneWidget);
  });

  testWidgets('the card refuses a wordmark too, and keeps its icon instead', (tester) async {
    await tester.pumpWidget(card(printer(
      imageUrl: 'https://images.icecat.biz/img/brand/high/1535_f3f4242c91124902a871d91e77b32fed.jpg',
    )));
    await tester.pump();

    expect(find.byType(Image), findsNothing);
    expect(find.byIcon(Icons.local_printshop_rounded), findsOneWidget);
  });

  testWidgets('the card shows a real https photograph', (tester) async {
    await tester.pumpWidget(card(printer(
      imageUrl: 'https://images.icecat.biz/img/gallery/0a5ef75b2609ba053be583c4910ea7975ae40248.jpg',
    )));
    await tester.pump();

    expect(find.byType(Image), findsOneWidget);
  });

  testWidgets('the empty frame keeps the same box a photograph would fill', (tester) async {
    await tester.pumpWidget(panel(printer(), profile: profileWith(null)));
    await tester.pump();
    final empty = tester.getRect(frame());
    expect(empty.width / empty.height, closeTo(4 / 3, 0.01));

    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'remoteUrl': 'https://images.example/m404dn.png',
        'source': 'official',
        'showImage': true,
      }),
    ));
    await tester.pump();
    expect(tester.getRect(frame()), empty);
  });
}
