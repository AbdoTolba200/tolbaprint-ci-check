import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_scan_pages_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_strings.dart';

/// A control is drawn only when the printer reported that field, and every field it did not report
/// is named in the note under the copy form.
///
/// The note used to hang on one `reported` flag for all five fields, so a printer that reported
/// colour and nothing else silenced it for paper: the form showed a colour control, no paper
/// control, and said nothing, and the user read "paper is not offered" as "paper is not supported".
/// The first assertion in each test passes today and must keep passing; the second fails today.
Widget _wrap(Widget child) => MaterialApp(home: Scaffold(body: child));

Widget _screen(CameraCopyOptions options, String lang) => _wrap(CameraScanPagesScreen(
      pages: const [CameraScanPageView(id: '1', label: 'p1')],
      options: options,
      lang: lang,
      onReorder: (a, b) {},
      onDelete: (id) {},
      onPrint: (c) {},
    ));

String _note(WidgetTester t) =>
    t.widget<Text>(find.byKey(const Key('cameraPages.unknown'))).data ?? '';

void main() {
  testWidgets('colour reported, paper not: no paper control, and the note names paper', (t) async {
    await t.pumpWidget(_screen(const CameraCopyOptions(colorModes: ['MONO', 'COLOUR']), 'en'));

    expect(find.byKey(const Key('cameraPages.paper')), findsNothing);
    expect(find.byKey(const Key('cameraPages.color')), findsOneWidget);
    expect(_note(t), contains(cameraText('en', 'paper')));
    expect(_note(t), isNot(contains(cameraText('en', 'color')))); // colour was reported
  });

  testWidgets('paper reported, colour not: the note names colour and not paper', (t) async {
    await t.pumpWidget(_screen(const CameraCopyOptions(paperSizes: ['A4']), 'en'));

    expect(find.byKey(const Key('cameraPages.color')), findsNothing);
    expect(find.byKey(const Key('cameraPages.paper')), findsOneWidget);
    expect(_note(t), contains(cameraText('en', 'color')));
    expect(_note(t), isNot(contains(cameraText('en', 'paper'))));
  });

  testWidgets('paper type and quality are named when they were not reported', (t) async {
    await t.pumpWidget(_screen(
      const CameraCopyOptions(paperSizes: ['A4'], colorModes: ['MONO'], duplexOffered: true),
      'en',
    ));

    expect(find.byKey(const Key('cameraPages.mediaType')), findsNothing);
    expect(find.byKey(const Key('cameraPages.quality')), findsNothing);
    expect(_note(t), contains(cameraText('en', 'copyMediaType')));
    expect(_note(t), contains(cameraText('en', 'copyQuality')));
  });

  testWidgets('everything reported means no note at all', (t) async {
    await t.pumpWidget(_screen(
      const CameraCopyOptions(
        paperSizes: ['A4'],
        colorModes: ['MONO'],
        duplexOffered: true,
        mediaTypes: ['Plain'],
        qualities: ['HIGH'],
      ),
      'en',
    ));

    expect(find.byKey(const Key('cameraPages.unknown')), findsNothing);
  });

  testWidgets('the Arabic note names the field in Arabic', (t) async {
    await t.pumpWidget(_screen(const CameraCopyOptions(colorModes: ['MONO']), 'ar'));

    expect(_note(t), contains(cameraText('ar', 'paper')));
    expect(_note(t), contains('، ')); // Arabic list separator, not a comma between Latin words
  });
}
