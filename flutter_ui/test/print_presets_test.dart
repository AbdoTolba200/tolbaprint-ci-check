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

/// The option ids the printer listed for one draft key, as the preset sees them.
List<String> _listed(PrintSetupVm setup, String key) => switch (key) {
      'quality' => setup.qualities.map((o) => o.id).toList(),
      'colorMode' => setup.colorModes.map((o) => o.id).toList(),
      'duplexMode' => setup.duplexModes.map((o) => o.id).toList(),
      _ => const <String>[],
    };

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

  // ---- Spec 7.4: the six named presets. Five are one-tap chips; the sixth,
  // Custom Preset, is the saved-per-printer path in saved_presets_bar.dart. ----

  test('7.4: the named presets are the five one-tap chips plus the saved path', () {
    expect(PrintPreset.values, hasLength(5));
    expect(
      PrintPreset.values.map((p) => p.name),
      containsAll(<String>['standard', 'economy', 'highQuality', 'photo', 'twoSided']),
    );
  });

  test('7.4: normal documents asks for normal quality, auto colour and one-sided', () {
    final result = PrintPresets.resolve(
      _setup(duplex: ['SIMPLEX']),
      PrintPreset.standard,
    );
    expect(result.values, {'quality': 'NORMAL', 'colorMode': 'AUTO', 'duplexMode': 'SIMPLEX'});
    expect(result.skipped, isEmpty);
  });

  test('7.4: high quality asks for HIGH and keeps the colour the printer lists', () {
    final mono = PrintPresets.resolve(
      _setup(colors: ['MONO'], quality: ['HIGH', 'NORMAL'], duplex: ['SIMPLEX']),
      PrintPreset.highQuality,
    );
    expect(mono.values['quality'], 'HIGH');
    expect(mono.values['colorMode'], 'MONO');
    expect(mono.values['duplexMode'], 'SIMPLEX');
    expect(mono.skipped, isEmpty);

    final colour = PrintPresets.resolve(
      _setup(colors: ['COLOR'], quality: ['HIGH'], duplex: ['SIMPLEX']),
      PrintPreset.highQuality,
    );
    expect(colour.values['colorMode'], 'COLOR');
  });

  test('7.4: no preset ever returns an option the printer did not list', () {
    final setup = _setup(colors: ['MONO'], duplex: ['SIMPLEX'], quality: ['NORMAL']);
    for (final preset in PrintPreset.values) {
      final result = PrintPresets.resolve(setup, preset);
      result.values.forEach((key, id) {
        expect(_listed(setup, key), contains(id),
            reason: '$preset proposed $id for $key, which this printer does not list');
      });
    }
  });

  test('7.4: a printer that lists nothing leaves every preset unusable', () {
    final setup = _setup(colors: [], duplex: [], quality: []);
    for (final preset in PrintPreset.values) {
      expect(PrintPresets.resolve(setup, preset).values, isEmpty,
          reason: '$preset must not apply on a printer that reported nothing');
    }
  });

  test('7.4: every preset carries an Arabic and an English label and hint', () {
    for (final preset in PrintPreset.values) {
      final arLabel = PrintPresets.label(preset, 'ar');
      final enLabel = PrintPresets.label(preset, 'en');
      final arHint = PrintPresets.hint(preset, 'ar');
      final enHint = PrintPresets.hint(preset, 'en');
      expect(arLabel, isNotEmpty);
      expect(enLabel, isNotEmpty);
      expect(arHint, isNotEmpty);
      expect(enHint, isNotEmpty);
      expect(arLabel, isNot(enLabel), reason: '$preset is not translated');
      expect(arHint, isNot(enHint), reason: '$preset hint is not translated');
    }
  });
}
