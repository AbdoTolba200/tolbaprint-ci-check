import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_visual_panel.dart';

/// Row 51.67: every absence id the host can send is one the panel can speak.
///
/// The panel matched its own words - "unreachable", "could_not", "not_found" - against ids the host never
/// sends, so two of the app's own sentences could not reach a person while the host's label stood in for
/// them. The ids here are READ OUT OF THE HOST SOURCE, not typed into this file: a test that types the id
/// it expects stays green against a host that never sends it, which is the defect this row is about.
///
/// What is asserted, and why each one:
///  - lookup_incomplete renders the app's "could not reach the catalogue" sentence: a look-up that did not
///    complete is exactly that fact, in the app's own words.
///  - no_photo_in_catalog renders the app's "we searched and there is none" sentence.
///  - photo_not_licensed does NOT render the app's third sentence, because that one says the picture
///    arrived and for a withheld photo it did not; the host's own label stands there instead.
///  - an id the host adds later cannot fall through silently: every id in the host enum must produce a
///    sentence, so a new one shows up here as a failure rather than as an empty box.
///  - the app's own synthetic id, photo_unshowable, still reaches the app's third sentence.
void main() {
  final hostFile = File(
      '../app/src/main/java/com/mtolba/printerhubpro/flutter/PrinterImagePlaceholder.kt');

  /// The ids the host's Absence enum can put on a slot, read from the host source.
  List<String> hostAbsenceIds() {
    final text = hostFile.readAsStringSync();
    final ids = <String>[];
    final entry = RegExp(r'"([a-z][a-z0-9_]+)",\s*\n\s*"(generic|retry|withheld)"');
    for (final match in entry.allMatches(text)) {
      ids.add(match.group(1)!);
    }
    return ids;
  }

  PrinterSummaryVm printer() => PrinterSummaryVm.fromMap({
        'id': 'p1',
        'displayName': 'Office LaserJet',
        'vendor': 'HP',
        'model': 'LaserJet Pro M404dn',
        'imageUrl': '',
        'imageAssetKey': 'laser-office',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        'primaryProtocol': 'ipp',
        'ipAddress': '192.168.1.50',
      });

  VisualProfileVm profile(String id, {String label = ''}) => VisualProfileVm.fromMap({
        'ok': true,
        'printerId': 'p1',
        'generatedAt': 1699000000000,
        'image': {
          'localPath': '',
          'remoteUrl': '',
          'checkedAt': '',
          'source': '',
          'matchConfidence': 0.0,
          'isVerifiedModel': false,
          'isRepresentative': false,
          'placeholder': id,
          'placeholderKind': 'generic',
          'placeholderLabelAr': label,
          'placeholderLabelEn': label,
        },
        'modelProfile': {
          'id': 'm404dn',
          'matched': true,
          'matchMethod': 'alias',
          'layoutQuality': 'documented',
          'dataQuality': 'documented',
        },
        'components': <Map<String, dynamic>>[],
      });

  Widget panel(String id, {String label = ''}) => MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: ListView(children: [PrinterVisualPanel(printer: printer(), profile: profile(id, label: label))]),
        ),
      );

  /// Every string the panel actually draws, so an assertion cannot pass on a sentence that is off screen.
  Future<List<String>> drawnText(WidgetTester tester, String id, {String label = ''}) async {
    await tester.pumpWidget(panel(id, label: label));
    await tester.pumpAndSettle();
    return tester
        .widgetList<Text>(find.descendant(of: find.byType(PrinterVisualPanel), matching: find.byType(Text)))
        .map((t) => t.data ?? '')
        .toList();
  }

  test('the host file is readable and names its absences', () {
    expect(hostFile.existsSync(), isTrue, reason: 'read the ids from the host, not from this test');
    final ids = hostAbsenceIds();
    expect(ids.length, greaterThanOrEqualTo(4), reason: 'the enum has at least four absences: $ids');
    expect(ids, containsAll(<String>['lookup_incomplete', 'no_photo_in_catalog', 'photo_not_licensed']));
  });

  testWidgets('a look-up that did not complete is the app\'s "could not reach" sentence', (tester) async {
    final text = await drawnText(tester, 'lookup_incomplete');
    expect(text.any((t) => t.contains('could not reach the catalogue')), isTrue,
        reason: 'drawn: $text');
  });

  testWidgets('a look-up that completed empty is the app\'s "searched and there is none" sentence',
      (tester) async {
    final text = await drawnText(tester, 'no_photo_in_catalog');
    expect(text.any((t) => t.contains('no photo of this model')), isTrue, reason: 'drawn: $text');
  });

  testWidgets('a withheld photo keeps the host\'s sentence, not the one that says it arrived',
      (tester) async {
    const hostLabel = 'A photo of this model exists but is not cleared for display';
    final text = await drawnText(tester, 'photo_not_licensed', label: hostLabel);
    expect(text, contains(hostLabel));
    expect(text.any((t) => t.contains('The picture arrived')), isFalse,
        reason: 'the app\'s third sentence would claim the photo arrived: $text');
  });

  testWidgets('every id the host can send produces a sentence', (tester) async {
    for (final id in hostAbsenceIds()) {
      final text = await drawnText(tester, id);
      final sentence = text.where((t) => t.trim().length > 12).toList();
      expect(sentence, isNotEmpty, reason: 'the host id "$id" drew nothing a person could read: $text');
    }
  });

  testWidgets('the app\'s own synthetic id still reaches the app\'s third sentence', (tester) async {
    final text = await drawnText(tester, 'photo_unshowable');
    expect(text.any((t) => t.contains('The picture arrived')), isTrue, reason: 'drawn: $text');
  });
}
