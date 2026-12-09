import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_identity.dart';

/// The derivation the generic photo resolver depends on: a make-and-model string nobody wrote for us becomes a brand
/// and an ordered list of codes worth asking a catalogue about.
///
/// Every expectation here is backed by a live Icecat probe run on 2026-12-09 (tool/icecat_probe.dart). The two that
/// matter most: "G3410 series" misses while "G3410" hits, and "L2350DW" misses while "HL-L2350DW" hits. So stripping a
/// trailing "series" and joining a short letter prefix to the code are load-bearing, not cosmetic.
void main() {
  group('brand', () {
    test('reads the vendor out of an ordinary make-and-model string', () {
      expect(derivePrinterIdentity(model: 'HP LaserJet Pro M404dn').brand, 'HP');
      expect(derivePrinterIdentity(model: 'Brother HL-L2350DW series').brand, 'Brother');
      expect(derivePrinterIdentity(model: 'Epson EcoTank L3250 Series').brand, 'Epson');
      expect(derivePrinterIdentity(model: 'Canon PIXMA G3410').brand, 'Canon');
      expect(derivePrinterIdentity(model: 'Xerox WorkCentre 6515').brand, 'Xerox');
    });

    test('keeps a two-word vendor whole', () {
      expect(derivePrinterIdentity(model: 'Konica Minolta bizhub C360i').brand, 'Konica Minolta');
    });

    test('takes the IEEE 1284 manufacturer field when the device exposes it', () {
      final identity = derivePrinterIdentity(
        model: 'HL-L2350DW series',
        mfg: 'Brother',
        mdl: 'HL-L2350DW series',
      );
      expect(identity.brand, 'Brother');
      expect(identity.codeCandidates, contains('HL-L2350DW'));
    });

    test('a placeholder manufacturer is not a brand', () {
      expect(derivePrinterIdentity(model: 'Generic Network Printer', mfg: 'Generic').brand, isNull);
      expect(derivePrinterIdentity(model: 'Network Printer', mfg: 'OEM').brand, isNull);
    });

    test('a string with no brand yields no lookup at all', () {
      for (final string in ['Generic Network Printer', 'Office Printer', 'Printer', '']) {
        final identity = derivePrinterIdentity(model: string);
        expect(identity.brand, isNull, reason: string);
        expect(identity.canLookUp, isFalse, reason: string);
      }
    });
  });

  group('code candidates', () {
    test('the model token is first', () {
      expect(derivePrinterIdentity(model: 'HP LaserJet Pro M404dn').codeCandidates.first, 'M404dn');
      expect(derivePrinterIdentity(model: 'Epson EcoTank L3250 Series').codeCandidates.first, 'L3250');
      expect(derivePrinterIdentity(model: 'Canon PIXMA G3410').codeCandidates.first, 'G3410');
      expect(derivePrinterIdentity(model: 'Xerox WorkCentre 6515').codeCandidates.first, '6515');
      expect(derivePrinterIdentity(model: 'Brother HL-L2350DW series').codeCandidates.first, 'HL-L2350DW');
      expect(derivePrinterIdentity(model: 'Brother MFC-L2710DW').codeCandidates.first, 'MFC-L2710DW');
    });

    test('a trailing "series" is stripped before anything is asked', () {
      // Probed: "G3410 series" is not in Icecat, "G3410" is.
      expect(derivePrinterIdentity(model: 'Canon PIXMA G3410 series').codeCandidates, contains('G3410'));
      expect(derivePrinterIdentity(model: 'Canon PIXMA G3410 series').codeCandidates, isNot(contains('G3410series')));
    });

    test('the hyphenated form is offered when a short letter prefix precedes the code', () {
      // Probed: "L2350DW" misses, "HL-L2350DW" hits; "L2710DW" misses, "MFC-L2710DW" hits.
      final hl = derivePrinterIdentity(model: 'HL L2350DW');
      expect(hl.codeCandidates, contains('HL-L2350DW'));
      final mfc = derivePrinterIdentity(model: 'Brother MFC L2710DW');
      expect(mfc.codeCandidates, contains('MFC-L2710DW'));
    });

    test('the family word is joined to the code as a later candidate', () {
      final identity = derivePrinterIdentity(model: 'Epson EcoTank L3250');
      expect(identity.codeCandidates, contains('EcoTankL3250'));
      expect(identity.codeCandidates.first, 'L3250');
    });

    test('nothing that is not code-shaped is offered', () {
      final identity = derivePrinterIdentity(model: 'HP LaserJet Pro M404dn');
      expect(identity.codeCandidates, isNot(contains('Pro')));
      expect(identity.codeCandidates, isNot(contains('LaserJet')));
    });

    test('the device string is kept exactly as reported, because it is the cache key', () {
      expect(
        derivePrinterIdentity(model: 'Brother HL-L2350DW series').deviceModel,
        'Brother HL-L2350DW series',
      );
    });
  });
}
