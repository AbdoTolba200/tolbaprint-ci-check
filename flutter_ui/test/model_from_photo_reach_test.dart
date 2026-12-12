import 'dart:io';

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

/// Four scored models, so the screen has to choose: the row's sentence is the best three, each with a
/// confidence, and the fourth must not be offered at all.
class _FourCandidates extends ModelMatcher {
  const _FourCandidates();
  @override
  Future<ModelMatchResult> match(Uint8List photo) async => const ModelMatchResult(
        status: ModelMatchStatus.matched,
        candidates: [
          ModelCandidate(modelName: 'Acme X100', confidence: 0.9),
          ModelCandidate(modelName: 'Acme X200', confidence: 0.6),
          ModelCandidate(modelName: 'Acme X300', confidence: 0.4),
          ModelCandidate(modelName: 'Acme X400', confidence: 0.2),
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
  // The photo file is read with real IO, and that read only starts after the
  // channel answer has been delivered on the fake clock. So alternate: pump the
  // fake clock, give real IO a moment, repeat until the panel is no longer busy.
  for (var i = 0; i < 5; i++) {
    await tester.pump();
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 100)));
  }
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
    // 52.11: the host binds only a model the screen showed, so the candidates
    // go with the confirm. Without them the host has nothing to check against.
    final shown = (bound.single as Map)['candidates'] as List;
    expect(shown.length, 2);
    expect((shown[0] as Map)['modelId'], 'Acme X100');
    expect((shown[1] as Map)['modelId'], 'Acme X200');
    expect((shown[0] as Map)['confidence'], 0.8);
    expect(find.byKey(const Key('confirm-model-title')), findsNothing);
    expect(find.byKey(const Key('mfp-bound')), findsOneWidget);
  });

  testWidgets('REMOVAL PROOF: exactly three candidates are shown, each carrying its confidence', (tester) async {
    final path = await _photoFile(tester);
    await pumpPrinterDetails(tester, modelMatcher: const _FourCandidates(), answers: {
      'captureStillPhoto': (_) => {'ok': true, 'path': path, 'width': 4, 'height': 3, 'byteSize': 3},
      'bindPrinterModel': (_) => {'ok': true, 'boundModel': 'Acme X100'},
    });
    await _openEntry(tester);
    await _takePhoto(tester);
    // The row's sentence: the best three, and the fourth is not offered.
    expect(find.byKey(const Key('mfp-candidate-0')), findsOneWidget);
    expect(find.byKey(const Key('mfp-candidate-1')), findsOneWidget);
    expect(find.byKey(const Key('mfp-candidate-2')), findsOneWidget);
    expect(find.byKey(const Key('mfp-candidate-3')), findsNothing);
    // Each of the three carries its own confidence, in the number the user reads.
    expect(find.text('90%'), findsOneWidget);
    expect(find.text('60%'), findsOneWidget);
    expect(find.text('40%'), findsOneWidget);
    expect(find.text('20%'), findsNothing);
  });

  testWidgets('a refused bind keeps the sheet open with the reason and shows no saved model', (tester) async {
    final path = await _photoFile(tester);
    // Row 51.57: the screen is explicitly Arabic, because this test asserts an Arabic sentence. It used to assert
    // one on the test default, which is English, and that is how a host-composed Arabic sentence passed as correct.
    await pumpPrinterDetails(tester, modelMatcher: const _TwoCandidates(), locale: const Locale('ar'), answers: {
      'captureStillPhoto': (_) => {'ok': true, 'path': path, 'width': 4, 'height': 3, 'byteSize': 3},
      // The host answers with a code and no sentence: the words on screen are the app's.
      'bindPrinterModel': (_) => {'ok': false, 'error': 'MODEL_NOT_A_CANDIDATE'},
    });
    await _openEntry(tester);
    await _takePhoto(tester);
    await tester.tap(find.byKey(const Key('mfp-candidate-0')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('confirm-model-confirm')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('confirm-model-error')), findsOneWidget);
    expect(
        tester.widget<Text>(find.byKey(const Key('confirm-model-error'))).data,
        contains('ليس أحد الاقتراحات'));
    expect(find.byKey(const Key('mfp-bound')), findsNothing);
  });

  // Shipped path: no matcher injected. The screen reads the saved photo with the
  // host's text reader and matches it against the host's catalog list.
  Map<String, Object? Function(MethodCall)> shipped(String path, {Object? read, Object? catalog, List<Object?>? readArgs, List<Object?>? bound}) => {
        'captureStillPhoto': (_) => {'ok': true, 'path': path, 'width': 4, 'height': 3, 'byteSize': 3},
        'readScreenText': (c) {
          readArgs?.add(c.arguments);
          return read;
        },
        if (catalog != null) 'getCatalogModels': (_) => catalog,
        'bindPrinterModel': (c) {
          bound?.add(c.arguments);
          return {'ok': true, 'boundModel': (c.arguments as Map)['modelName']};
        },
      };

  const catalogAnswer = {
    'ok': true,
    'models': [
      {'vendor': 'Epson', 'model': 'Epson EcoTank L3250', 'aliases': ['epson ecotank l3250', 'epson l3250', 'ecotank l3250']},
      {'vendor': 'Epson', 'model': 'Epson L3110', 'aliases': ['epson l3110', 'ecotank l3110']},
      {'vendor': 'Canon', 'model': 'Canon PIXMA G3410', 'aliases': ['canon pixma g3410', 'pixma g3410', 'canon g3410']},
    ],
  };

  testWidgets('REMOVAL PROOF (pumped, shipped matcher): label text read from the saved photo gives a candidate with its evidence, confirm binds',
      (tester) async {
    final path = await _photoFile(tester);
    final readArgs = <Object?>[];
    final bound = <Object?>[];
    await pumpPrinterDetails(tester,
        answers: shipped(path,
            read: {'ok': true, 'outcome': 'read', 'text': 'EPSON\nModel: L3250\nS/N: X5L3250ABC'},
            catalog: catalogAnswer,
            readArgs: readArgs,
            bound: bound));
    await _openEntry(tester);
    await _takePhoto(tester);
    expect((readArgs.single as Map)['path'], path);
    expect(find.byKey(const Key('mfp-not-yet')), findsNothing);
    expect(find.byKey(const Key('mfp-candidate-0')), findsOneWidget);
    expect(find.text('Epson EcoTank L3250'), findsOneWidget);
    expect(find.byKey(const Key('mfp-candidate-1')), findsNothing);
    expect(tester.widget<Text>(find.byKey(const Key('mfp-evidence-0-0'))).data, contains('L3250'));
    expect(find.byKey(const Key('mfp-serial-ignored')), findsOneWidget);
    expect(find.byKey(const Key('mfp-read-text')), findsOneWidget);
    expect(bound, isEmpty);
    await tester.tap(find.byKey(const Key('mfp-candidate-0')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('confirm-model-confirm')));
    await tester.pumpAndSettle();
    expect((bound.single as Map)['modelName'], 'Epson EcoTank L3250');
    expect(((bound.single as Map)['candidates'] as List).single['modelId'], 'Epson EcoTank L3250');
    expect(find.byKey(const Key('mfp-bound')), findsOneWidget);
  });

  testWidgets('shipped matcher: a label that is not in the catalog says so, shows what was read, offers nothing', (tester) async {
    final path = await _photoFile(tester);
    final bound = <Object?>[];
    await pumpPrinterDetails(tester,
        answers: shipped(path,
            read: {'ok': true, 'outcome': 'read', 'text': 'Made in China\nInput 12V 2A'}, catalog: catalogAnswer, bound: bound));
    await _openEntry(tester);
    await _takePhoto(tester);
    expect(find.byKey(const Key('mfp-not-in-catalog')), findsOneWidget);
    expect(tester.widget<Text>(find.byKey(const Key('mfp-read-text'))).data, contains('Made in China'));
    expect(find.byKey(const Key('mfp-candidate-0')), findsNothing);
    expect(find.byKey(const Key('confirm-model-title')), findsNothing);
    expect(bound, isEmpty);
  });

  testWidgets('shipped matcher: a reader failure is not shown as "not in the catalog"', (tester) async {
    final path = await _photoFile(tester);
    await pumpPrinterDetails(tester,
        answers: shipped(path, read: {'ok': false, 'errorCode': 'ocr_model_unavailable'}, catalog: catalogAnswer));
    await _openEntry(tester);
    await _takePhoto(tester);
    expect(find.byKey(const Key('mfp-read-failed')), findsOneWidget);
    expect(tester.widget<Text>(find.byKey(const Key('mfp-read-failed'))).data, contains('ocr_model_unavailable'));
    expect(find.byKey(const Key('mfp-not-in-catalog')), findsNothing);
    expect(find.byKey(const Key('mfp-no-text')), findsNothing);
    expect(find.byKey(const Key('mfp-candidate-0')), findsNothing);
  });

  testWidgets('shipped matcher: a host with no catalog list says the list is missing, not "not in the catalog"', (tester) async {
    final path = await _photoFile(tester);
    await pumpPrinterDetails(tester,
        answers: shipped(path, read: {'ok': true, 'outcome': 'read', 'text': 'Model: L3250'}));
    await _openEntry(tester);
    await _takePhoto(tester);
    expect(find.byKey(const Key('mfp-catalog-unavailable')), findsOneWidget);
    expect(find.byKey(const Key('mfp-not-in-catalog')), findsNothing);
    expect(find.byKey(const Key('mfp-candidate-0')), findsNothing);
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
