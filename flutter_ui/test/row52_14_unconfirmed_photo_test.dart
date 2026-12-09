import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_image_policy.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

/// Row 52.14: an unconfirmed picture never fills the slot.
///
/// The rule the app now keeps is the owner's decision of 2026-12-09: the picture
/// slot holds a photograph the app can back, or it says what it did not get. A
/// brand wordmark, a plain-http URL, and a catalog source without the host's
/// vouch are each refused, and the refusal is visible on the card rather than
/// only in the model.
///
/// What must turn these red: deleting the wordmark check in
/// showablePrinterPhotoUrl; deleting the scheme check; dropping the host-vouch
/// requirement for catalog sources; or letting PrinterVisual draw a URL the
/// rules refused.
const String _wordmark = 'https://images.icecat.biz/img/brand/zebra-logo.png';
const String _catalogPhoto = 'https://images.icecat.biz/img/gallery/zd420.png';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('the slot refuses what it cannot back', () {
    test('a brand wordmark is not a picture of this printer', () {
      expect(isBrandWordmarkAsset(_wordmark), isTrue);
      expect(
        showablePrinterPhotoUrl(url: _wordmark, source: 'official', hostVouches: true),
        isNull,
      );
      expect(
        decidePrinterPhoto(localPath: null, remoteUrl: _wordmark, source: 'official', hostVouches: true),
        isA<PrinterPhoto>().having((p) => p.remoteUrl, 'remoteUrl', isNull),
      );
    });

    test('a plain-http url is refused even when the host vouches for it', () {
      expect(
        showablePrinterPhotoUrl(
          url: 'http://images.icecat.biz/img/gallery/zd420.png',
          source: 'official',
          hostVouches: true,
        ),
        isNull,
      );
    });

    test('a catalog source needs the host vouch, and the device or the owner do not', () {
      for (final source in ['official', 'representative', 'trusted']) {
        expect(showablePrinterPhotoUrl(url: _catalogPhoto, source: source, hostVouches: false), isNull,
            reason: '$source without a vouch');
        expect(showablePrinterPhotoUrl(url: _catalogPhoto, source: source, hostVouches: true), _catalogPhoto,
            reason: '$source with a vouch');
      }
      for (final source in ['device', 'user']) {
        expect(showablePrinterPhotoUrl(url: _catalogPhoto, source: source, hostVouches: false), _catalogPhoto,
            reason: '$source is the app\'s own evidence');
      }
      expect(showablePrinterPhotoUrl(url: _catalogPhoto, source: 'none', hostVouches: true), isNull);
    });

    test('no url is no photo, not a guess', () {
      for (final url in [null, '', '   ']) {
        expect(showablePrinterPhotoUrl(url: url, source: 'official', hostVouches: true), isNull, reason: '$url');
        expect(decidePrinterPhoto(localPath: null, remoteUrl: url, source: 'official', hostVouches: true).localPath,
            isNull);
      }
    });
  });

  group('the card draws the refusal, not a picture', () {
    Widget card(String url) => MaterialApp(
          theme: buildTolbaTheme(Brightness.light),
          home: Scaffold(
            body: PrinterVisual(
              printer: PrinterSummaryVm.fromMap({'id': 'p1', 'displayName': 'Zebra ZD420', 'imageUrl': url}),
            ),
          ),
        );

    testWidgets('a wordmark url leaves the slot with its own icon and no network image', (t) async {
      await t.pumpWidget(card(_wordmark));
      await t.pump();
      expect(find.byType(Image), findsNothing, reason: 'a wordmark is not this printer');
      expect(find.byIcon(Icons.receipt_long_rounded), findsNothing);
      expect(find.byType(Icon), findsWidgets, reason: 'the slot still shows a printer icon');
      expect(find.byKey(const Key('printer-image-frame')), findsOneWidget);
    });

    testWidgets('a vouched https catalog photo is drawn, so the refusal above is a rule and not a blank slot', (t) async {
      await t.pumpWidget(card(_catalogPhoto));
      await t.pump();
      final provider = t.widget<Image>(find.byType(Image)).image;
      final inner = provider is ResizeImage ? provider.imageProvider : provider;
      expect((inner as NetworkImage).url, _catalogPhoto);
    });
  });
}
