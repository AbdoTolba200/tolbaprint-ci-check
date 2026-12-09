import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_identity.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_photo_resolver.dart';

/// The rules that decide whether a catalogue answer may stand for this printer.
///
/// Two of these come from live probes on 2026-12-09 and are the reason the resolver exists in this shape: a guessed HP
/// code returned the LaserJet Enterprise M507dn when we asked about an M404dn, and Icecat serves a brand wordmark from
/// /img/brand/ when it holds no product photo. Either one reaching the frame is a lie in the picture slot.
class _FakeLookup implements PrinterPhotoLookup {
  _FakeLookup(this.answers);

  /// Keyed by the code asked about, so a test can answer differently per candidate.
  final Map<String, PrinterPhotoCandidate?> answers;
  final List<String> asked = <String>[];

  @override
  Future<PrinterPhotoCandidate?> byBrandAndCode({required String brand, required String code}) async {
    asked.add('$brand|$code');
    return answers[code];
  }
}

PrinterPhotoCandidate _hit({
  required String title,
  String url = 'https://images.icecat.biz/img/gallery/photo.jpg',
  String? partCode,
  String? licence = 'Icecat open catalogue, Open Content License Agreement',
}) =>
    PrinterPhotoCandidate(url: url, title: title, partCode: partCode, licence: licence);

void main() {
  final brother = derivePrinterIdentity(model: 'Brother HL-L2350DW series');

  test('an answer whose title carries the code we asked about is accepted', () async {
    final lookup = _FakeLookup({
      'HL-L2350DW': _hit(
        title: 'Brother HL-L2350DW laser printer 2400 x 600 DPI A4 Wi-Fi',
        partCode: 'HL-L2350DW',
      ),
    });
    final result = await resolvePrinterPhoto(identity: brother, lookup: lookup);

    expect(result.found, isTrue);
    expect(result.url, 'https://images.icecat.biz/img/gallery/photo.jpg');
    expect(result.source, 'Icecat open catalogue');
    expect(result.licence, isNotNull);
    expect(result.tiedBy, 'HL-L2350DW');
    expect(result.modelKey, 'Brother HL-L2350DW series');
  });

  test('a different machine with a different code is refused, however close the code looks', () async {
    // The real one: HP ProductCode 1PV87A answered "HP LaserJet Enterprise M507dn" for an M404dn enquiry.
    final hp = derivePrinterIdentity(model: 'HP LaserJet Pro M404dn');
    final lookup = _FakeLookup({
      'M404dn': _hit(title: 'HP LaserJet Enterprise M507dn Black and white Printer', partCode: '1PV87A'),
    });
    final result = await resolvePrinterPhoto(identity: hp, lookup: lookup);

    expect(result.found, isFalse);
    expect(result.refused, contains('title does not carry'));
  });

  test('a brand wordmark is refused even when the title ties', () async {
    final xerox = derivePrinterIdentity(model: 'Xerox WorkCentre 6515');
    final lookup = _FakeLookup({
      '6515': _hit(
        title: 'Xerox 6515 multifunction printer',
        url: 'https://images.icecat.biz/img/brand/high/30_a1add69f66f34abba91b236beab13ff1.jpg',
      ),
    });
    final result = await resolvePrinterPhoto(identity: xerox, lookup: lookup);

    expect(result.found, isFalse);
    expect(result.refused, contains('wordmark'));
  });

  test('a plain-http picture is refused', () async {
    final lookup = _FakeLookup({
      'HL-L2350DW': _hit(title: 'Brother HL-L2350DW', url: 'http://images.example/hl-l2350dw.jpg'),
    });
    final result = await resolvePrinterPhoto(identity: brother, lookup: lookup);
    expect(result.found, isFalse);
  });

  test('codes are asked in the derived order, and a later candidate can still win', () async {
    final identity = derivePrinterIdentity(model: 'HP LaserJet Pro M404dn');
    final lookup = _FakeLookup({
      'Pro-M404dn': _hit(title: 'HP LaserJet Pro M404dn', partCode: 'Pro-M404dn'),
    });
    final result = await resolvePrinterPhoto(identity: identity, lookup: lookup);

    expect(lookup.asked, [
      'HP|M404dn',
      'HP|Pro-M404dn',
    ]);
    expect(result.found, isTrue);
  });

  test('a device string with no brand asks nothing at all', () async {
    final lookup = _FakeLookup({});
    for (final string in ['Generic Network Printer', 'Office Printer']) {
      final result = await resolvePrinterPhoto(identity: derivePrinterIdentity(model: string), lookup: lookup);
      expect(result.found, isFalse);
      expect(result.url, isNull);
    }
    expect(lookup.asked, isEmpty);
  });

  test('an answer checked by hand is used before any lookup', () async {
    final lookup = _FakeLookup({
      'HL-L2350DW': _hit(title: 'Brother HL-L2350DW', partCode: 'HL-L2350DW'),
    });
    final result = await resolvePrinterPhoto(
      identity: brother,
      lookup: lookup,
      checkedByHand: const PrinterPhotoResult(
        url: 'https://images.icecat.biz/img/gallery/checked.jpg',
        source: 'catalog',
        licence: 'Icecat open catalogue, Open Content License Agreement',
        tiedBy: 'HL-L2350DW',
        checkedAt: '2026-12-09',
      ),
    );

    expect(result.url, 'https://images.icecat.biz/img/gallery/checked.jpg');
    expect(result.source, 'catalog');
    expect(lookup.asked, isEmpty);
  });

  test('a checked-by-hand entry that is only a wordmark is not used', () async {
    final lookup = _FakeLookup({});
    final result = await resolvePrinterPhoto(
      identity: brother,
      lookup: lookup,
      checkedByHand: const PrinterPhotoResult(
        url: 'https://images.icecat.biz/img/brand/high/1535_x.jpg',
        source: 'catalog',
      ),
    );
    expect(result.found, isFalse);
  });

  test('the tie also accepts the device string itself', () {
    final identity = derivePrinterIdentity(model: 'Brother HL-L2350DW series');
    expect(
      answerTiesToDevice(
        _hit(title: 'Brother HL-L2350DW series laser printer', partCode: null),
        identity,
        'something-else',
      ),
      isTrue,
    );
  });
}
