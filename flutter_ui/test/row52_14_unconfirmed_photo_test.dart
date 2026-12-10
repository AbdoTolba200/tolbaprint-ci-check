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
/// The date the host checked the catalogue entry behind [_catalogPhoto]. A catalogue picture needs a
/// source and this date; either one alone is refused.
const int _checkedAt = 1700000000000;

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('the slot refuses what it cannot back', () {
    test('a brand wordmark is not a picture of this printer', () {
      expect(isBrandWordmarkAsset(_wordmark), isTrue);
      expect(
        showablePrinterPhotoUrl(url: _wordmark, source: 'official', hostVouches: true, checkedAtMs: _checkedAt),
        isNull,
      );
      expect(
        decidePrinterPhoto(localPath: null, remoteUrl: _wordmark, source: 'official', hostVouches: true, checkedAtMs: _checkedAt),
        isA<PrinterPhoto>().having((p) => p.remoteUrl, 'remoteUrl', isNull),
      );
    });

    test('a plain-http url is refused even when the host vouches for it', () {
      expect(
        showablePrinterPhotoUrl(
          url: 'http://images.icecat.biz/img/gallery/zd420.png',
          source: 'official',
          hostVouches: true,
          checkedAtMs: _checkedAt,
        ),
        isNull,
      );
    });

    test('a catalog source needs the host vouch, and the device or the owner do not', () {
      for (final source in ['official', 'representative', 'trusted']) {
        expect(showablePrinterPhotoUrl(url: _catalogPhoto, source: source, hostVouches: false, checkedAtMs: _checkedAt), isNull,
            reason: '$source without a vouch');
        expect(showablePrinterPhotoUrl(url: _catalogPhoto, source: source, hostVouches: true, checkedAtMs: _checkedAt), _catalogPhoto,
            reason: '$source with a vouch');
      }
      for (final source in ['device', 'user']) {
        expect(showablePrinterPhotoUrl(url: _catalogPhoto, source: source, hostVouches: false, checkedAtMs: _checkedAt), _catalogPhoto,
            reason: '$source is the app\'s own evidence');
      }
      expect(showablePrinterPhotoUrl(url: _catalogPhoto, source: 'none', hostVouches: true, checkedAtMs: _checkedAt), isNull);
    });

    test('a source with no checked date refuses to render', () {
      // Half one of the provenance rule: the host named where the picture came from but never
      // recorded when it checked the entry. A source alone is not provenance.
      expect(
        showablePrinterPhotoUrl(
            url: _catalogPhoto, source: 'official', hostVouches: true, checkedAtMs: 0),
        isNull,
      );
      expect(
        decidePrinterPhoto(
                localPath: null,
                remoteUrl: _catalogPhoto,
                source: 'official',
                hostVouches: true,
                checkedAtMs: 0)
            .remoteUrl,
        isNull,
      );
    });

    test('a checked date with no source refuses to render', () {
      // Half two: a date with nothing saying where the picture came from. Both are required, and
      // the refusal holds even with the host vouching for it.
      expect(
        showablePrinterPhotoUrl(
            url: _catalogPhoto, source: '', hostVouches: true, checkedAtMs: _checkedAt),
        isNull,
      );
      expect(
        showablePrinterPhotoUrl(
            url: _catalogPhoto, source: 'none', hostVouches: true, checkedAtMs: _checkedAt),
        isNull,
      );
    });

    test('no url is no photo, not a guess', () {
      for (final url in [null, '', '   ']) {
        expect(showablePrinterPhotoUrl(url: url, source: 'official', hostVouches: true, checkedAtMs: _checkedAt), isNull, reason: '$url');
        expect(decidePrinterPhoto(localPath: null, remoteUrl: url, source: 'official', hostVouches: true, checkedAtMs: _checkedAt).localPath,
            isNull);
      }
    });
  });

  group('the card draws the refusal, not a picture', () {
    // The date is a parameter so the draw test can hand the card a checked entry and the refusal
    // tests can hand it one that is missing a half.
    Widget card(String url, {int checkedAtMs = _checkedAt}) => MaterialApp(
          theme: buildTolbaTheme(Brightness.light),
          home: Scaffold(
            body: PrinterVisual(
              printer: PrinterSummaryVm.fromMap({
                'id': 'p1',
                'displayName': 'Zebra ZD420',
                'imageUrl': url,
                'catalogResolvedAt': checkedAtMs,
              }),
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

    testWidgets('a catalog photo with no checked date is not drawn on the card', (t) async {
      await t.pumpWidget(card(_catalogPhoto, checkedAtMs: 0));
      await t.pump();
      expect(find.byType(Image), findsNothing, reason: 'no check date, no picture');
      expect(find.byKey(const Key('printer-image-frame')), findsOneWidget);
    });
  });
}
