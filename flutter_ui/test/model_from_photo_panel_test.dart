import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/model_match.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/model_from_photo_panel.dart';

/// Row 52.11 tests. Fixture note: the candidates below are TEST FIXTURES fed
/// to a fake matcher to prove rendering. The shipped app has no matcher that
/// produces candidates.
class _FakeMatcher extends ModelMatcher {
  _FakeMatcher(this.candidates);
  final List<ModelCandidate> candidates;
  @override
  Future<ModelMatchResult> match(Uint8List photo) async => ModelMatchResult(
      status: ModelMatchStatus.matched, candidates: candidates);
}

class _ThrowingMatcher extends ModelMatcher {
  @override
  Future<ModelMatchResult> match(Uint8List photo) async =>
      throw StateError('boom');
}

Future<Uint8List?> _photo() async => Uint8List.fromList([1, 2, 3]);

Widget _host(ModelMatcher m, {Future<Uint8List?> Function()? cap = _photo}) =>
    MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: ModelFromPhotoPanel(matcher: m, onCapture: cap)));

Future<void> _capture(WidgetTester t) async {
  await t.tap(find.byKey(const Key('mfp-capture')));
  await t.pumpAndSettle();
}

void main() {
  testWidgets('three candidates sorted by confidence, no not-yet label',
      (t) async {
    await t.pumpWidget(_host(_FakeMatcher(const [
      ModelCandidate(modelName: 'B', confidence: 0.2),
      ModelCandidate(modelName: 'A', confidence: 0.7),
      ModelCandidate(modelName: 'C', confidence: 0.1),
    ])));
    await _capture(t);
    expect(find.byKey(const Key('mfp-not-yet')), findsNothing);
    expect(find.descendant(of: find.byKey(const Key('mfp-candidate-0')), matching: find.text('A')), findsOneWidget);
    expect(find.text('70%'), findsOneWidget);
    expect(find.byKey(const Key('mfp-candidate-2')), findsOneWidget);
  });

  testWidgets('four candidates are cut to three', (t) async {
    await t.pumpWidget(_host(_FakeMatcher(const [
      ModelCandidate(modelName: 'A', confidence: 0.4),
      ModelCandidate(modelName: 'B', confidence: 0.3),
      ModelCandidate(modelName: 'C', confidence: 0.2),
      ModelCandidate(modelName: 'D', confidence: 0.1),
    ])));
    await _capture(t);
    expect(find.byKey(const Key('mfp-candidate-3')), findsNothing);
    expect(find.text('D'), findsNothing);
  });

  testWidgets('one candidate', (t) async {
    await t.pumpWidget(_host(_FakeMatcher(
        const [ModelCandidate(modelName: 'A', confidence: 0.55)])));
    await _capture(t);
    expect(find.byKey(const Key('mfp-candidate-0')), findsOneWidget);
    expect(find.byKey(const Key('mfp-candidate-1')), findsNothing);
    expect(find.text('55%'), findsOneWidget);
  });

  testWidgets('zero candidates from a real matcher says none matched',
      (t) async {
    await t.pumpWidget(_host(_FakeMatcher(const [])));
    await _capture(t);
    expect(find.byKey(const Key('mfp-empty')), findsOneWidget);
    expect(find.byKey(const Key('mfp-list')), findsNothing);
    expect(find.byKey(const Key('mfp-not-yet')), findsNothing);
  });

  testWidgets('stub matcher: not-yet label visible before and after capture, no candidates',
      (t) async {
    await t.pumpWidget(_host(const NotYetModelMatcher()));
    expect(find.byKey(const Key('mfp-not-yet')), findsOneWidget);
    await _capture(t);
    expect(find.byKey(const Key('mfp-not-yet')), findsOneWidget);
    expect(find.byKey(const Key('mfp-photo')), findsOneWidget);
    expect(find.byKey(const Key('mfp-nothing-identified')), findsOneWidget);
    // Banner is a distinct red block carrying the arb title, in Arabic.
    final l10n = AppLocalizations.of(t.element(find.byKey(const Key('mfp-not-yet'))));
    expect(find.text(l10n.modelPhotoNotYetTitle), findsOneWidget);
    final box = t.widget<Container>(find.byKey(const Key('mfp-not-yet')));
    expect((box.decoration as BoxDecoration).color, Colors.red.shade900);
    expect(find.byKey(const Key('mfp-list')), findsNothing);
    expect(find.byKey(const Key('mfp-empty')), findsNothing);
    expect(find.textContaining('%'), findsNothing);
  });

  testWidgets('no capture source: button disabled and says why', (t) async {
    await t.pumpWidget(_host(const NotYetModelMatcher(), cap: null));
    final b = t.widget<FilledButton>(find.byKey(const Key('mfp-capture')));
    expect(b.onPressed, isNull);
    expect(find.byKey(const Key('mfp-no-camera')), findsOneWidget);
  });

  testWidgets('matcher failure shows an error, not an empty list', (t) async {
    await t.pumpWidget(_host(_ThrowingMatcher()));
    await _capture(t);
    expect(find.byKey(const Key('mfp-error')), findsOneWidget);
    expect(find.byKey(const Key('mfp-empty')), findsNothing);
  });

  testWidgets('cancelled capture changes nothing', (t) async {
    await t.pumpWidget(_host(const NotYetModelMatcher(), cap: () async => null));
    await _capture(t);
    expect(find.byKey(const Key('mfp-photo')), findsNothing);
    expect(find.byKey(const Key('mfp-error')), findsNothing);
  });
}
