import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_presets.dart';

PrintSetupVm _setup({
  List<String> colors = const ['AUTO', 'MONO', 'COLOR'],
  List<String> duplex = const ['SIMPLEX', 'DUPLEX_LONG'],
  List<String> quality = const ['DRAFT', 'NORMAL', 'HIGH'],
  Map<String, String> support = const {},
}) {
  List<Map<String, String>> opts(List<String> ids) =>
      ids.map((e) => {'id': e, 'label': e}).toList();
  return PrintSetupVm.fromMap({
    'colorModes': opts(colors),
    'duplexModes': opts(duplex),
    'qualities': opts(quality),
    'support': support,
  });
}

void main() {
  test('economy picks draft, mono and duplex when supported', () {
    final result = PrintPresets.resolve(_setup(), PrintPreset.economy);
    expect(result.values['quality'], 'DRAFT');
    expect(result.values['colorMode'], 'MONO');
    expect(result.values['duplexMode'], 'DUPLEX_LONG');
    expect(result.skipped, isEmpty);
  });

  test('mono-only printer: photo preset skips color honestly', () {
    final result = PrintPresets.resolve(_setup(colors: ['MONO']), PrintPreset.photo);
    expect(result.values.containsKey('colorMode'), isFalse);
    expect(result.skipped, contains('colorMode'));
    expect(result.values['quality'], 'HIGH');
  });

  test('unsupported duplex is skipped even if listed', () {
    final result = PrintPresets.resolve(
      _setup(support: {'duplex': 'unsupported'}),
      PrintPreset.twoSided,
    );
    expect(result.skipped, contains('duplexMode'));
    expect(result.values.containsKey('duplexMode'), isFalse);
  });

  test('empty option lists produce an empty preset', () {
    final result = PrintPresets.resolve(
      _setup(colors: [], duplex: [], quality: []),
      PrintPreset.standard,
    );
    expect(result.values, isEmpty);
    expect(result.skipped.length, 3);
  });
}
