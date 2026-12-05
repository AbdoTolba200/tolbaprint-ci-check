import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/model_match.dart';

import 'support/pump_printer_details.dart';

/// Rows 52.11/52.12 reach, pumped: the REAL PrinterDetailsScreen (Overview tab)
/// opens the model-from-photo screen; the panel and ConfirmModelSheet are
/// reached from it, never constructed here. Nothing in this file builds
/// ModelFromPhotoPanel, ModelFromPhotoScreen or ConfirmModelSheet directly.
class _TwoCandidates extends ModelMatcher {
  const _TwoCandidates();
  @override
  Future<ModelMatchResult> match(Uint8List photo) async => const ModelMatchResult(
        status: ModelMatchStatus.matched,
        candidates: [
          ModelCandidate(modelName: 'Acme X100', confidence: 0.8),
          ModelCandidate(modelName: 'Acme X200', confidence: 0.4),
        ],
      );
}

const _entry = ValueKey('overview-model-from-photo');

Future<void> _openEntry(WidgetTester tester) async {
  await tester.scrollUntilVisible(
    find.byKey(_entry),
    200,
    scrollable: find.descendant(of: find.byType(ListView).first, matching: find.byType(Scrollable)).first,
  );
  await tester.tap(find.byKey(_entry));
  await tester.pumpAndSettle();
}

Future<String> _photoFile(WidgetTester tester) async => (await tester.runAsync(() async {
      final d = await Directory.systemTemp.createTemp('mfp');
      final f = File('${d.path}/p.jpg');
      await f.writeAsBytes([1, 2, 3]);
      return f.path;
    }))!;

Future<void> _takePhoto(WidgetTester tester) async {
  await tester.tap(find.byKey(const Key('mfp-capture')));
  // The photo file is read with real IO.
  await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 200)));
  await tester.pumpAndSettle();
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  testWidgets('REMOVAL PROOF (pumped): printer details opens the panel, a candidate opens the sheet, confirm binds',
      (tester) async {
    final path = await _photoFile(tester);
    final bound = <Object?>[];
    await pumpPrinterDetails(tester, modelMatcher: const _TwoCandidates(), answers: {
      'captureStillPhoto': (_) => {'ok': true, 'path': path, 'width': 4, 'height': 3, 'byteSize': 3},
      'bindPrinterModel': (c) {
        bound.add(c.arguments);
        return {'ok': true, 'boundModel': 'Acme X100'};
      },
    });
    await _openEntry(tester);
    expect(find.byKey(const Key('mfp-capture')), findsOneWidget);
    await _takePhoto(tester);
    expect(find.byKey(const Key('mfp-candidate-0')), findsOneWidget);
    expect(find.text('Acme X100'), findsOneWidget);
    expect(bound, isEmpty, reason: 'a candidate on screen is not adopted');
    await tester.tap(find.byKey(const Key('mfp-candidate-0')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('confirm-model-title')), findsOneWidget);
    expect(bound, isEmpty, reason: 'the sheet alone saves nothing');
    await tester.tap(find.byKey(const Key('confirm-model-confirm')));
    await tester.pumpAndSettle();
    expect(bound.length, 1);
    expect((bound.single as Map)['printerId'], 'p1');
    expect((bound.single as Map)['modelName'], 'Acme X100');
    expect(find.byKey(const Key('confirm-model-title')), findsNothing);
    expect(find.byKey(const Key('mfp-bound')), findsOneWidget);
  });

  testWidgets('a refused bind keeps the sheet open with the reason and shows no saved model', (tester) async {
    final path = await _photoFile(tester);
    await pumpPrinterDetails(tester, modelMatcher: const _TwoCandidates(), answers: {
      'captureStillPhoto': (_) => {'ok': true, 'path': path, 'width': 4, 'height': 3, 'byteSize': 3},
      'bindPrinterModel': (_) => {'ok': false, 'error': 'NOT_FOUND', 'message': 'No such printer'},
    });
    await _openEntry(tester);
    await _takePhoto(tester);
    await tester.tap(find.byKey(const Key('mfp-candidate-0')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('confirm-model-confirm')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('confirm-model-error')), findsOneWidget);
    expect(find.byKey(const Key('mfp-bound')), findsNothing);
  });

  testWidgets('the shipped matcher identifies nothing: banner, no candidates, no sheet', (tester) async {
    final path = await _photoFile(tester);
    await pumpPrinterDetails(tester, answers: {
      'captureStillPhoto': (_) => {'ok': true, 'path': path, 'width': 4, 'height': 3, 'byteSize': 3},
    });
    await _openEntry(tester);
    await _takePhoto(tester);
    expect(find.byKey(const Key('mfp-not-yet')), findsOneWidget);
    expect(find.byKey(const Key('mfp-nothing-identified')), findsOneWidget);
    expect(find.byKey(const Key('mfp-candidate-0')), findsNothing);
    expect(find.byKey(const Key('confirm-model-title')), findsNothing);
  });

  testWidgets('a refused camera permission is shown, not swallowed', (tester) async {
    await pumpPrinterDetails(tester, modelMatcher: const _TwoCandidates(), answers: {
      'captureStillPhoto': (_) => throw PlatformException(code: 'camera_permission_denied'),
    });
    await _openEntry(tester);
    await _takePhoto(tester);
    expect(find.byKey(const Key('mfp-error')), findsOneWidget);
    expect(tester.widget<Text>(find.byKey(const Key('mfp-error'))).data, contains('camera_permission_denied'));
    expect(find.byKey(const Key('mfp-candidate-0')), findsNothing);
  });
}
