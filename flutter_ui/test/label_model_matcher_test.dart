import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/label_model_matcher.dart';
import 'package:tolbaprint_flutter_ui/src/models/model_match.dart';
import 'package:tolbaprint_flutter_ui/src/models/screen_read.dart';

/// Same entries as the host's bundled catalog (assets/catalog/printer_catalog.json),
/// so the fixtures below are matched against what the app really carries.
const _catalog = LabelCatalog([
  CatalogModel(vendor: 'HP', name: 'HP LaserJet Pro M404dn', aliases: ['hp laserjet pro m404dn', 'laserjet m404dn', 'hp m404dn']),
  CatalogModel(vendor: 'HP', name: 'HP OfficeJet Pro 9020', aliases: ['hp officejet pro 9020', 'officejet 9020', 'hp 9020']),
  CatalogModel(vendor: 'Epson', name: 'Epson EcoTank L3250', aliases: ['epson ecotank l3250', 'epson l3250', 'ecotank l3250']),
  CatalogModel(vendor: 'Epson', name: 'Epson L3110', aliases: ['epson l3110', 'ecotank l3110']),
  CatalogModel(vendor: 'Brother', name: 'Brother MFC-L2710DW', aliases: ['brother mfc l2710dw', 'mfc-l2710dw', 'brother l2710dw']),
  CatalogModel(vendor: 'Brother', name: 'Brother HL-L2350DW', aliases: ['brother hl l2350dw', 'hl-l2350dw', 'brother l2350dw']),
  CatalogModel(vendor: 'Canon', name: 'Canon imageRUNNER 2425', aliases: ['canon imagerunner 2425', 'ir 2425', 'canon 2425']),
  CatalogModel(vendor: 'Canon', name: 'Canon PIXMA G3410', aliases: ['canon pixma g3410', 'pixma g3410', 'canon g3410']),
  CatalogModel(vendor: 'Xerox', name: 'Xerox WorkCentre 6515', aliases: ['xerox workcentre 6515', 'workcentre 6515', 'xerox 6515']),
  CatalogModel(vendor: 'Lexmark', name: 'Lexmark MS421dn', aliases: ['lexmark ms421dn', 'ms421dn', 'lexmark 421dn']),
  CatalogModel(vendor: 'Zebra', name: 'Zebra ZD420', aliases: ['zebra zd420', 'zd420', 'zebra printer zd420']),
]);

// A back-of-printer label: vendor, model number, serial number, power, origin.
const _brotherLabel = 'Brother\nMulti-Function Center\nModel: MFC-L2710DW\nS/N: U63885F9N123456\n'
    'Input: 100-240V ~ 50/60Hz 1.5A\nMade in Vietnam';

List<String> _names(ModelMatchResult r) => r.candidates.map((c) => c.modelName).toList();
List<MatchEvidenceKind> _kinds(ModelCandidate c) => c.evidence.map((e) => e.kind).toList();

void main() {
  group('matchLabelText', () {
    test('a real label shape: model number and vendor matched, serial number set aside, evidence listed', () {
      final r = matchLabelText(_brotherLabel, _catalog);
      expect(r.status, ModelMatchStatus.matched);
      expect(_names(r), ['Brother MFC-L2710DW']);
      final c = r.candidates.single;
      expect(_kinds(c), [MatchEvidenceKind.modelNumber, MatchEvidenceKind.modelName, MatchEvidenceKind.vendorName]);
      expect(c.evidence[0].value, 'L2710DW');
      expect(c.evidence[1].value, 'MFC L2710DW');
      expect(c.evidence[2].value, 'Brother');
      expect(c.confidence, closeTo(0.8, 1e-9));
      expect(r.ignoredSerials, ['U63885F9N123456']);
      expect(r.readText, _brotherLabel);
    });

    test('a serial number that spells another model is not a model', () {
      final r = matchLabelText('EPSON\nS/N: L3250\nModel: L3110', _catalog);
      expect(_names(r), ['Epson L3110']);
      expect(r.ignoredSerials, ['L3250']);
    });

    test('a serial number on the line after its heading is set aside too', () {
      final r = matchLabelText('Serial Number\nU63885F9N123456\nModel: MFC-L2710DW\nBrother', _catalog);
      expect(_names(r), ['Brother MFC-L2710DW']);
      expect(r.ignoredSerials, ['U63885F9N123456']);
    });

    test('text that matches nothing: no candidate, what was read comes back', () {
      const text = 'Made in China\nInput 12V 2A\nS/N: ZZ99887766\nFCC ID: A1B2C3';
      final r = matchLabelText(text, _catalog);
      expect(r.status, ModelMatchStatus.notInCatalog);
      expect(r.candidates, isEmpty);
      expect(r.readText, text);
      expect(r.ignoredSerials, ['ZZ99887766']);
    });

    test('a misread character is not matched by similarity', () {
      final r = matchLabelText('Brother\nModel: MFC-L27IODW', _catalog);
      expect(r.status, ModelMatchStatus.notInCatalog);
      expect(r.candidates, isEmpty);
    });

    test('a brand or product line alone is not a model', () {
      expect(matchLabelText('HP LaserJet', _catalog).status, ModelMatchStatus.notInCatalog);
      expect(matchLabelText('Epson EcoTank', _catalog).status, ModelMatchStatus.notInCatalog);
    });

    test('a bare number needs its brand on the label', () {
      expect(_names(matchLabelText('HP\nModel 9020', _catalog)), ['HP OfficeJet Pro 9020']);
      expect(matchLabelText('Model 9020', _catalog).status, ModelMatchStatus.notInCatalog);
    });

    test('a number that belongs to one brand next to another brand is a conflict, not a candidate', () {
      final r = matchLabelText('CANON\nModel L3110', _catalog);
      expect(r.status, ModelMatchStatus.notInCatalog);
      expect(r.candidates, isEmpty);
      expect(r.conflicts, ['Epson L3110 (Canon)']);
    });

    test('several matches are all listed, the fuller name first', () {
      const two = LabelCatalog([
        CatalogModel(vendor: 'Epson', name: 'Epson L3250', aliases: ['epson l3250']),
        CatalogModel(vendor: 'Epson', name: 'Epson EcoTank L3250', aliases: ['epson ecotank l3250', 'ecotank l3250']),
      ]);
      final r = matchLabelText('EPSON ECOTANK L3250', two);
      expect(_names(r), ['Epson EcoTank L3250', 'Epson L3250']);
      expect(r.candidates[0].confidence, closeTo(0.95, 1e-9));
      expect(r.candidates[1].confidence, closeTo(0.8, 1e-9));
    });

    test('a model number without the brand is a candidate with weaker, plainly shown evidence', () {
      final r = matchLabelText('Model: MS421DN', _catalog);
      expect(_names(r), ['Lexmark MS421dn']);
      expect(_kinds(r.candidates.single), [MatchEvidenceKind.modelNumber]);
      expect(r.candidates.single.confidence, closeTo(0.5, 1e-9));
    });
  });

  group('LabelModelMatcher', () {
    final photo = Uint8List(0);
    Future<CatalogLoad> ok() async => const CatalogLoad.ok(_catalog);

    test('a reader failure is its own status with the code, never "not in the catalog"', () async {
      final m = LabelModelMatcher(readLabel: (_) async => const ScreenReadResult.failed('ocr_model_unavailable'), loadCatalog: ok);
      final r = await m.match(photo);
      expect(r.status, ModelMatchStatus.readFailed);
      expect(r.code, 'ocr_model_unavailable');
      expect(r.candidates, isEmpty);
    });

    test('no text and unclear text are their own statuses', () async {
      final none = LabelModelMatcher(readLabel: (_) async => const ScreenReadResult.noText(), loadCatalog: ok);
      final fuzzy = LabelModelMatcher(readLabel: (_) async => const ScreenReadResult.notClear(), loadCatalog: ok);
      expect((await none.match(photo)).status, ModelMatchStatus.noTextRead);
      expect((await fuzzy.match(photo)).status, ModelMatchStatus.readNotClear);
    });

    test('a catalog that cannot be loaded is not an empty catalog; the text read is kept', () async {
      final m = LabelModelMatcher(
        readLabel: (_) async => ScreenReadResult.fromHost({'ok': true, 'outcome': 'read', 'text': 'Model: MFC-L2710DW'}),
        loadCatalog: () async => const CatalogLoad.failed('catalog_unavailable'),
      );
      final r = await m.match(photo);
      expect(r.status, ModelMatchStatus.catalogUnavailable);
      expect(r.code, 'catalog_unavailable');
      expect(r.readText, 'Model: MFC-L2710DW');
      expect(r.candidates, isEmpty);
    });

    test('read text plus catalog gives candidates', () async {
      final m = LabelModelMatcher(
        readLabel: (_) async => ScreenReadResult.fromHost({'ok': true, 'outcome': 'read', 'text': _brotherLabel}),
        loadCatalog: ok,
      );
      expect(_names(await m.match(photo)), ['Brother MFC-L2710DW']);
    });
  });

  group('CatalogLoad.fromHost', () {
    test('no answer, a refusal, or no usable rows are failures with a code', () {
      expect(CatalogLoad.fromHost(null).code, 'catalog_unavailable');
      expect(CatalogLoad.fromHost({'ok': false, 'errorCode': 'catalog_read_failed'}).code, 'catalog_read_failed');
      expect(CatalogLoad.fromHost({'ok': true, 'models': []}).code, 'catalog_empty');
      expect(CatalogLoad.fromHost({'ok': true, 'models': [{'vendor': '', 'model': 'x'}, 5]}).code, 'catalog_empty');
    });

    test('rows are read, malformed ones skipped', () {
      final load = CatalogLoad.fromHost({
        'ok': true,
        'models': [
          {'vendor': 'Epson', 'model': 'Epson L3110', 'aliases': ['epson l3110', '']},
          {'vendor': 'Epson'},
        ],
      });
      expect(load.code, '');
      final models = load.catalog!.models;
      expect(models.length, 1);
      expect(models.single.aliases, ['epson l3110']);
    });
  });
}
