import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_error_reader_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_model_candidates_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_scan_pages_screen.dart';

Widget _wrap(Widget w) => MaterialApp(home: w);

void main() {
  testWidgets('Row52_5 match shows raw text, explanation and next step', (t) async {
    await t.pumpWidget(_wrap(CameraErrorReaderScreen(
      view: const CameraErrorReadView(
        kind: CameraErrorReadKind.match,
        rawText: '13.20.00 Paper jam',
        explanation: 'jam',
        nextStep: 'open door',
      ),
      lang: 'en',
      onRetake: () {},
    )));
    expect(find.byKey(const Key('cameraErr.raw')), findsOneWidget);
    expect(find.byKey(const Key('cameraErr.explanation')), findsOneWidget);
    expect(find.byKey(const Key('cameraErr.nextStep')), findsOneWidget);
  });

  testWidgets('Row52_7 unknown message shows text only, no explanation', (t) async {
    await t.pumpWidget(_wrap(CameraErrorReaderScreen(
      view: const CameraErrorReadView(kind: CameraErrorReadKind.noMatch, rawText: 'zzq 77'),
      lang: 'en',
      onRetake: () {},
    )));
    expect(find.text('zzq 77'), findsOneWidget);
    expect(find.byKey(const Key('cameraErr.explanation')), findsNothing);
    expect(find.byKey(const Key('cameraErr.nextStep')), findsNothing);
  });

  testWidgets('Row52_8 unclear photo asks for another photo and shows no reading', (t) async {
    await t.pumpWidget(_wrap(CameraErrorReaderScreen(
      view: const CameraErrorReadView(kind: CameraErrorReadKind.notClear, rawText: '13.2?'),
      lang: 'en',
      onRetake: () {},
    )));
    expect(find.byKey(const Key('cameraErr.notClear')), findsOneWidget);
    expect(find.byKey(const Key('cameraErr.raw')), findsNothing);
  });

  testWidgets('Row52_6 diagnostic link only when linked', (t) async {
    String? opened;
    await t.pumpWidget(_wrap(CameraErrorReaderScreen(
      view: const CameraErrorReadView(
        kind: CameraErrorReadKind.match,
        rawText: 'x',
        explanation: 'e',
        nextStep: 's',
        linkedDiagnostic: 'PAPER_JAM',
      ),
      lang: 'en',
      onRetake: () {},
      onOpenDiagnostic: (d) => opened = d,
    )));
    await t.tap(find.byKey(const Key('cameraErr.diagnostic')));
    expect(opened, 'PAPER_JAM');
  });

  testWidgets('Row52_12/13 at most three suggestions, none confirmed before the tap', (t) async {
    String? picked;
    await t.pumpWidget(_wrap(CameraModelCandidatesScreen(
      candidates: const [
        CameraModelCandidate(modelId: 'a', name: 'A', confidence: 0.2),
        CameraModelCandidate(modelId: 'b', name: 'B', confidence: 0.9),
        CameraModelCandidate(modelId: 'c', name: 'C', confidence: 0.5),
        CameraModelCandidate(modelId: 'd', name: 'D', confidence: 0.7),
      ],
      lang: 'en',
      onConfirm: (id) => picked = id,
    )));
    expect(find.byKey(const Key('cameraModel.a')), findsNothing);
    expect(find.byKey(const Key('cameraModel.b')), findsOneWidget);
    expect(find.textContaining('Confirmed'), findsNothing);
    await t.tap(find.byKey(const Key('cameraModel.confirm.b')));
    expect(picked, 'b');
  });

  testWidgets('Row52_25 copy options not reported are not shown', (t) async {
    await t.pumpWidget(_wrap(CameraScanPagesScreen(
      pages: const [CameraScanPageView(id: '1', label: 'p1')],
      options: const CameraCopyOptions(),
      lang: 'en',
      onReorder: (a, b) {},
      onDelete: (id) {},
      onPrint: (c) {},
    )));
    expect(find.byKey(const Key('cameraPages.paper')), findsNothing);
    expect(find.byKey(const Key('cameraPages.color')), findsNothing);
    expect(find.byKey(const Key('cameraPages.duplex')), findsNothing);
    expect(find.byKey(const Key('cameraPages.unknown')), findsOneWidget);
  });

  testWidgets('Row52_27/28 delete reports the page and print hands over the choice', (t) async {
    String? deleted;
    CameraCopyChoice? choice;
    await t.pumpWidget(_wrap(CameraScanPagesScreen(
      pages: const [CameraScanPageView(id: '1', label: 'p1')],
      options: const CameraCopyOptions(duplexOffered: true, maxCopies: 3),
      lang: 'en',
      onReorder: (a, b) {},
      onDelete: (id) => deleted = id,
      onPrint: (c) => choice = c,
    )));
    await t.tap(find.byKey(const Key('cameraPages.plus')));
    await t.pump();
    await t.tap(find.byKey(const Key('cameraPages.print')));
    expect(choice!.copies, 2);
    expect(choice!.duplex, false);
    await t.tap(find.byKey(const Key('cameraPages.delete.1')));
    expect(deleted, '1');
  });
}
