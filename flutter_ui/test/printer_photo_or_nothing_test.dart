import 'dart:convert';
import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/foundation.dart';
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
        // The date this catalogue source was checked. A literal, so a reader can see the claim.
        'catalogResolvedAt': 1738368000000,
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

  /// A real photograph on disk, decoded into the image cache at the exact width the panel asks for, so the frame
  /// really paints it. A widget test has no file IO on the fake clock, and the record line only appears under a
  /// photograph that painted, so the tests that check the record need the picture to land.
  const onePixelPng =
      'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==';

  Future<String> primePhoto(WidgetTester tester, int widthPx) async {
    final file = File('${Directory.systemTemp.path}/tolba_panel_$widthPx.png')
      ..writeAsBytesSync(base64Decode(onePixelPng));
    await tester.runAsync(() async {
      final codec = await ui.instantiateImageCodec(file.readAsBytesSync(), targetWidth: widthPx);
      final decoded = await codec.getNextFrame();
      final provider = ResizeImage(FileImage(file), width: widthPx);
      final key = await provider.obtainKey(ImageConfiguration.empty);
      PaintingBinding.instance.imageCache.putIfAbsent(
        key,
        () => OneFrameImageStreamCompleter(
          SynchronousFuture(ImageInfo(image: decoded.image, scale: 1.0)),
        ),
      );
    });
    return file.path;
  }

  Finder frame() => find.byKey(const Key('printer-image-frame'));
  Finder drawsInsideFrame() => find.descendant(of: frame(), matching: find.byType(CustomPaint));

  testWidgets('with no photograph the slot says so and draws nothing', (tester) async {
    await tester.pumpWidget(panel(printer(), profile: profileWith(null)));
    await tester.pump();

    expect(find.byType(Image), findsNothing);
    // The drawing is gone: nothing inside the frame paints a printer.
    expect(drawsInsideFrame(), findsNothing);
    // The absence is stated in words, and the glyph means "no picture" rather than showing one. With no answer from
    // the host the words say we have no answer, not that there is no photo.
    expect(find.textContaining('لم يصلنا جواب عن صورة'), findsOneWidget);
    expect(find.byIcon(Icons.image_not_supported_outlined), findsOneWidget);
  });

  testWidgets('a brand wordmark is not a picture of the printer', (tester) async {
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'localPath': '',
        'remoteUrl': 'https://images.icecat.biz/img/brand/high/30_a1add69f66f34abba91b236beab13ff1.jpg',
        'source': 'official',
        'checkedAt': '2025-02-01',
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
        'checkedAt': '2025-02-01',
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
        'checkedAt': '2025-02-01',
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
        'checkedAt': '2025-02-01',
        'showImage': true,
      }),
    ));
    await tester.pump();
    expect(tester.getRect(frame()), empty);
  });

  testWidgets('a photograph carries its own record under it', (tester) async {
    final path = await primePhoto(tester, 1200);
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'localPath': path,
        'source': 'official',
        'checkedAt': '2025-02-01',
        'showImage': true,
        'sourceTitle': 'Icecat open catalogue',
        'tiedBy': 'DCP-L2530DW',
        'checkedAt': '2026-12-09',
        'licenceName': 'Open Content License 1.4',
      }),
    ));
    await tester.pump();
    await tester.pump();

    final facts = tester
        .widgetList<Text>(find.descendant(
          of: find.byKey(const Key('printer-photo-provenance')),
          matching: find.byType(Text),
        ))
        .map((t) => t.data ?? '')
        .toList();
    expect(facts, hasLength(4));
    expect(facts.any((f) => f.contains('Icecat open catalogue')), isTrue);
    expect(facts.any((f) => f.contains('DCP-L2530DW')), isTrue);
    expect(facts.any((f) => f.contains('2026-12-09')), isTrue);
    expect(facts.any((f) => f.contains('Open Content License 1.4')), isTrue);
  });

  testWidgets('the date keeps its own order inside the Arabic line', (tester) async {
    // The first render of this line painted the host's 2026-12-09 as 09-12-2026: an RTL paragraph reorders a date.
    // The fact is painted through BidiText, so the numeric run is isolated and keeps the order the host sent.
    final path = await primePhoto(tester, 1200);
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'localPath': path,
        'source': 'official',
        'checkedAt': '2025-02-01',
        'showImage': true,
        'checkedAt': '2026-12-09',
      }),
    ));
    await tester.pump();
    await tester.pump();

    final painted = tester
        .widgetList<Text>(find.descendant(
          of: find.byKey(const Key('printer-photo-provenance')),
          matching: find.byType(Text),
        ))
        .map((t) => t.data ?? '')
        .firstWhere((d) => d.contains('2026-12-09'));
    expect(painted, contains('\u2068'));
    expect(painted.indexOf('2026-12-09'), greaterThan(painted.indexOf('\u2068')));
  });

  testWidgets('a fact is never split across the line break', (tester) async {
    // The same render broke "Open Icecat" into "Open" at the end of one line and "Icecat" at the start of the next.
    // Each fact is one Text in a Wrap, so a break can only fall between two facts.
    final path = await primePhoto(tester, 1200);
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'localPath': path,
        'source': 'official',
        'checkedAt': '2025-02-01',
        'showImage': true,
        'sourceTitle': 'Open Icecat',
        'licenceName': 'Open Content License 1.4',
      }),
    ));
    await tester.pump();
    await tester.pump();

    final source = find.descendant(
      of: find.byKey(const Key('printer-photo-provenance')),
      matching: find.text('Open Icecat'),
    );
    expect(source, findsOneWidget);
    expect(tester.getRect(source).height, lessThan(40));
  });

  testWidgets('an old record says it is old and keeps its own date', (tester) async {
    final path = await primePhoto(tester, 1200);
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'localPath': path,
        'source': 'official',
        'checkedAt': '2025-02-01',
        'showImage': true,
        'checkedAt': '2026-01-04',
        'recordOld': true,
      }),
    ));
    await tester.pump();
    await tester.pump();

    final facts = tester
        .widgetList<Text>(find.descendant(
          of: find.byKey(const Key('printer-photo-provenance')),
          matching: find.byType(Text),
        ))
        .map((t) => t.data ?? '')
        .toList();
    // The date is the record's own, not today's, and the age is one plain fact among the others.
    expect(facts.any((f) => f.contains('2026-01-04')), isTrue);
    expect(facts.any((f) => f.contains('سجل قديم')), isTrue);
  });

  testWidgets('a record with a missing field says less, not something invented', (tester) async {
    final path = await primePhoto(tester, 1200);
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'localPath': path,
        'source': 'official',
        'checkedAt': '2025-02-01',
        'showImage': true,
        'sourceTitle': 'Icecat open catalogue',
      }),
    ));
    await tester.pump();
    await tester.pump();

    final facts = tester
        .widgetList<Text>(find.descendant(
          of: find.byKey(const Key('printer-photo-provenance')),
          matching: find.byType(Text),
        ))
        .map((t) => t.data ?? '')
        .toList();
    expect(facts, ['Icecat open catalogue']);
  });

  testWidgets('no record sits under a frame with no photograph in it', (tester) async {
    // The details page proved this: the host sent a photograph the test could not decode, the frame held nothing, and
    // the record line under it read "Open Icecat, checked 2026-12-09". A record describes a picture; with no picture
    // it is a claim about something nobody can see.
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'remoteUrl': 'https://images.icecat.biz/img/gallery/x.jpg',
        'source': 'official',
        'checkedAt': '2025-02-01',
        'showImage': true,
        'sourceTitle': 'Icecat open catalogue',
        'checkedAt': '2026-12-09',
      }),
    ));
    await tester.pump();
    await tester.pump();

    expect(find.byKey(const Key('printer-photo-provenance')), findsNothing);
    expect(find.textContaining('Icecat open catalogue'), findsNothing);
  });

  testWidgets('a host that said nothing gets no absence asserted for it', (tester) async {
    // The details page proved this: with no image object and no placeholder id the frame said "no verified photo of
    // this model" while the host had sent no answer about a photograph at all. An absence the app never learned is
    // the same lie as a photograph of a stranger's printer.
    await tester.pumpWidget(panel(printer(), profile: profileWith(null)));
    await tester.pump();
    expect(find.textContaining('لم يصلنا جواب عن صورة'), findsOneWidget);
    expect(find.textContaining('لا توجد صورة موثّقة'), findsNothing);
  });

  testWidgets('a channel with no reported level still says the level is unknown', (tester) async {
    // The printer answered that the channel is present and gave no number. A dash alone in the bar is ambiguous -
    // it could mean "not applicable" - so the card carries the word, under the bar where it has room rather than in
    // the 46px value column that used to cut it to "غير مع…".
    await tester.pumpWidget(panel(
      printer(),
      profile: VisualProfileVm.fromMap({
        'ok': true,
        'printerId': 'p1',
        'image': {'remoteUrl': 'https://images.example/x.png', 'source': 'official',
        'checkedAt': '2025-02-01', 'showImage': false},
        'components': [
          {
            'id': 'toner-black',
            'type': 'toner',
            'name': 'Black Toner',
            'colorChannel': 'black',
            'colorHex': '#141414',
            'dataQuality': 'documented',
            'hotspot': {'x': 0.5, 'y': 0.42},
            'live': {'status': 'OK', 'source': 'SNMP', 'lastUpdated': 1699000000000},
          },
        ],
      }),
    ));
    await tester.pump();

    expect(
      find.descendant(of: find.byType(PviChannelCard), matching: find.text('غير معروف')),
      findsOneWidget,
    );
    expect(find.text('0%'), findsNothing);
    expect(find.text('100%'), findsNothing);
  });

  testWidgets('a picture that never arrives stops being waited for', (tester) async {
    // The exit the frame did not have: a file that is not there, a fetch that returns something that is not an image,
    // a decoder that refuses it. Before the bound the frame waits in silence; after it, the frame says the picture
    // arrived and could not be shown, which is a different fact from every other absence on this panel.
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'localPath': '/nonexistent/never-decodes.png',
        'source': 'official',
        'checkedAt': '2025-02-01',
        'showImage': true,
        'sourceTitle': 'Open Icecat',
      }),
    ));
    await tester.pump();
    // Still inside the bound: the frame waits, and it claims nothing.
    expect(find.textContaining('لم يستطع عرضها'), findsNothing);

    // Past the bound, measured in frames the engine actually drew.
    await tester.pump(const Duration(seconds: 7));
    await tester.pump();
    expect(find.textContaining('لم يستطع عرضها'), findsOneWidget);
    // The record described a picture nobody can see, so it is gone with it.
    expect(find.byKey(const Key('printer-photo-provenance')), findsNothing);
  });

  testWidgets('a picture that does arrive is never called unshowable', (tester) async {
    final path = await primePhoto(tester, 1200);
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'localPath': path,
        'source': 'official',
        'checkedAt': '2025-02-01',
        'showImage': true,
        'sourceTitle': 'Open Icecat',
      }),
    ));
    await tester.pump();
    await tester.pump(const Duration(seconds: 7));
    await tester.pump();
    expect(find.textContaining('لم يستطع عرضها'), findsNothing);
    expect(find.byKey(const Key('printer-photo-provenance')), findsOneWidget);
  });

  testWidgets('the two absences are two sentences, not one', (tester) async {
    // The catalogue answered and has nothing for this model.
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({'showImage': false, 'placeholder': 'no_catalogue_answer'}),
    ));
    await tester.pump();
    expect(find.textContaining('بحثنا في الكتالوج'), findsOneWidget);
    expect(find.textContaining('تعذّر الوصول'), findsNothing);

    // The catalogue could not be reached at all: a different fact, a different sentence.
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({'showImage': false, 'placeholder': 'catalogue_unreachable'}),
    ));
    await tester.pump();
    expect(find.textContaining('تعذّر الوصول'), findsOneWidget);
    expect(find.textContaining('بحثنا في الكتالوج'), findsNothing);
  });

  testWidgets('a host label that contradicts its own id does not win', (tester) async {
    // The id is the machine fact: we never reached the catalogue. The label is generic copy that would say we looked.
    // When the two disagree the id decides, because the other way round the screen tells the owner we searched and
    // found nothing on a run where we never searched at all.
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'showImage': false,
        'placeholder': 'catalogue_unreachable',
        'placeholderLabelEn': 'No verified photo of this model',
      }),
    ));
    await tester.pump();
    expect(find.textContaining('تعذّر الوصول'), findsOneWidget);
    expect(find.text('No verified photo of this model'), findsNothing);
  });

  testWidgets('an id the app does not know keeps the host\'s own words', (tester) async {
    await tester.pumpWidget(panel(
      printer(),
      profile: profileWith({
        'showImage': false,
        'placeholder': 'silhouette_pending',
        'placeholderLabelEn': 'Drawing the outline of this printer',
      }),
    ));
    await tester.pump();
    expect(find.text('Drawing the outline of this printer'), findsOneWidget);
  });
}
