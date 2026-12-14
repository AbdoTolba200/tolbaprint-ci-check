import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_scan_pages_screen.dart';

/// Row 52.26.a: the printer's own copy ceiling is visible where a person sets the count, and the count
/// cannot pass it.
///
/// The ceiling is the printer's number, not the screen's: when it reported none the label is absent and
/// nothing caps the count here, because an unreported ceiling is not a ceiling of zero. The two tests
/// below drive the control the way a person does - tapping the plus button, past the ceiling - and check
/// what the screen shows and what it hands on when Print is pressed.
void main() {
  CameraScanPageView page() => const CameraScanPageView(id: 'p1', label: 'Page 1', path: '/tmp/p1.jpg');

  Widget screen({
    required String lang,
    required int? maxCopies,
    required List<CameraCopyChoice> submitted,
  }) {
    return MaterialApp(
      home: CameraScanPagesScreen(
        lang: lang,
        pages: [page()],
        options: CameraCopyOptions(
          paperSizes: const ['A4'],
          colorModes: const ['MONO'],
          duplexOffered: false,
          maxCopies: maxCopies,
        ),
        onReorder: (_, __) {},
        onDelete: (_) {},
        onPrint: submitted.add,
      ),
    );
  }

  testWidgets('the count stops at the ceiling, the ceiling is on screen, and Print gets the ceiling',
      (t) async {
    final submitted = <CameraCopyChoice>[];
    await t.pumpWidget(screen(lang: 'en', maxCopies: 99, submitted: submitted));

    expect(find.text('Max 99'), findsOneWidget, reason: 'the printer reported 99 and the screen says so');

    final plus = find.byKey(const Key('cameraPages.plus'));
    // A person's taps arrive one per frame, so each tap is followed by a pump: without it the button
    // is never rebuilt and the next tap lands on a stale widget.
    for (var i = 0; i < 120; i++) {
      await t.tap(plus, warnIfMissed: false);
      await t.pump();
    }

    expect(find.text('99'), findsOneWidget, reason: '120 taps stop at the reported ceiling');
    expect(find.text('100'), findsNothing);
    expect(find.text('500'), findsNothing);

    await t.tap(find.byKey(const Key('cameraPages.print')));
    await t.pump();

    expect(submitted.length, 1);
    expect(submitted.single.copies, 99, reason: 'the count that was set is the count that is sent');
  });

  testWidgets('the ceiling reads in Arabic, and a printer that reported none shows no ceiling at all',
      (t) async {
    final submitted = <CameraCopyChoice>[];
    await t.pumpWidget(screen(lang: 'ar', maxCopies: 99, submitted: submitted));
    expect(find.text('الحد الأقصى: 99'), findsOneWidget);

    await t.pumpWidget(screen(lang: 'en', maxCopies: null, submitted: submitted));
    await t.pump();
    expect(find.byKey(const Key('cameraPages.copies.ceiling')), findsNothing,
        reason: 'an unreported ceiling is not a ceiling, and the screen never invents one');
    expect(find.textContaining('Max'), findsNothing);
  });

  testWidgets('with no reported ceiling the count still moves and is sent as set', (t) async {
    final submitted = <CameraCopyChoice>[];
    await t.pumpWidget(screen(lang: 'en', maxCopies: null, submitted: submitted));

    final plus = find.byKey(const Key('cameraPages.plus'));
    await t.tap(plus);
    await t.tap(plus);
    await t.pump();
    expect(find.text('3'), findsOneWidget);

    await t.tap(find.byKey(const Key('cameraPages.print')));
    await t.pump();
    expect(submitted.single.copies, 3);
  });
}
