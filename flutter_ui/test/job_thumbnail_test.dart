// 50.65 history thumbnail. Written, and run by CI's flutter-test job (run 47797090795, green: 1931 passed, 1 skipped), which was its first answer.
import 'dart:convert';
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/job_thumbnail.dart';

// A 4x4 red RGB PNG built with zlib and per-chunk CRCs, and decoded back with
// PIL to (4, 4) RGB pixel (200, 30, 30) before it was pasted here.
final Uint8List _png = base64Decode(
    'iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAIAAAAmkwkpAAAAEElEQVR4nGM4IScHRwzEcQCxYxBBO0tjggAAAABJRU5ErkJggg==');

JobVm _job(String id, Map<String, dynamic> extra) => JobVm.fromMap({
      'id': id,
      'documentName': 'Doc $id',
      'printerName': 'Printer $id',
      'status': 'completed',
      ...extra,
    });

Widget _row(JobVm j) => MaterialApp(
      home: Scaffold(
        body: Row(children: [
          JobThumbnail(
            thumbnail: j.thumbnail,
            unreadable: j.thumbnailUnreadable,
            notLoaded: j.thumbnailNotLoaded,
            localeName: 'en',
          ),
          Text(j.documentName),
          Text(j.printerName),
        ]),
      ),
    );

void main() {
  test('fromMap tells none, saved and unreadable apart', () {
    expect(_job('a', {}).thumbnail, isNull);
    expect(_job('a', {}).thumbnailUnreadable, isFalse);
    expect(_job('b', {'thumbnail': base64Encode(_png)}).thumbnail, _png);
    final bad = _job('c', {'thumbnail': '%%%not base64%%%'});
    expect(bad.thumbnail, isNull);
    expect(bad.thumbnailUnreadable, isTrue);
    expect(_job('d', {'thumbnail': 42}).thumbnailUnreadable, isTrue);
    // The host's own "could not keep it" marker is failed, not none.
    final hostFailed = _job('e', {'thumbnailError': 'SAVE_FAILED: x'});
    expect(hostFailed.thumbnail, isNull);
    expect(hostFailed.thumbnailUnreadable, isTrue);
    expect(_job('f', {'thumbnailError': ''}).thumbnailUnreadable, isFalse);
    expect(_job('g', {'thumbnailNotLoaded': true}).thumbnailNotLoaded, isTrue);
    expect(_job('g', {}).thumbnailNotLoaded, isFalse);
  });

  testWidgets('job with a thumbnail shows the image, not a note',
      (tester) async {
    await tester.pumpWidget(_row(_job('1', {'thumbnail': base64Encode(_png)})));
    await tester.pump();
    expect(find.byKey(const Key('job-thumb-image')), findsOneWidget);
    expect(find.byKey(const Key('job-thumb-none')), findsNothing);
    expect(find.byKey(const Key('job-thumb-failed')), findsNothing);
    expect(find.text('Doc 1'), findsOneWidget);
    expect(find.text('Printer 1'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('job with none says so and draws no image', (tester) async {
    await tester.pumpWidget(_row(_job('2', {})));
    expect(find.byKey(const Key('job-thumb-none')), findsOneWidget);
    expect(find.text('No preview saved'), findsOneWidget);
    expect(find.byType(Image), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('a row past the host window says not loaded, not none',
      (tester) async {
    await tester.pumpWidget(_row(_job('6', {'thumbnailNotLoaded': true})));
    expect(find.byKey(const Key('job-thumb-notloaded')), findsOneWidget);
    expect(find.text('Preview not loaded yet'), findsOneWidget);
    expect(find.byKey(const Key('job-thumb-none')), findsNothing);
    expect(find.byKey(const Key('job-thumb-failed')), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('unreadable thumbnail says the preview failed', (tester) async {
    await tester.pumpWidget(_row(_job('3', {'thumbnail': '%%%'})));
    expect(find.byKey(const Key('job-thumb-failed')), findsOneWidget);
    expect(find.text("Couldn't load preview"), findsOneWidget);
    expect(find.byKey(const Key('job-thumb-none')), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('bytes that are not an image fall to the failed note',
      (tester) async {
    final j = _job('4', {'thumbnail': base64Encode(utf8.encode('not a png'))});
    await tester.pumpWidget(_row(j));
    // Decode is async; give the codec real time. Uncertain under the test
    // binding: if CI flakes here, this is the case to look at first.
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 300)));
    await tester.pump();
    expect(find.byKey(const Key('job-thumb-failed')), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
