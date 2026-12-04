import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/quick_print.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/share_confirm_card.dart';

FinishedPrint f(String p, String k, bool ok, int at, [Map<String, String> s = const {}]) =>
    FinishedPrint(printerId: p, docKind: k, succeeded: ok, settings: s, at: at);

void main() {
  test('row 4: last successful print of the same kind on the same printer', () {
    final h = [
      f('p1', 'text', true, 1, {'duplex': 'off'}),
      f('p1', 'text', true, 5, {'duplex': 'long'}),
      f('p1', 'text', false, 9, {'duplex': 'x'}),
      f('p2', 'text', true, 8, {'duplex': 'y'}),
      f('p1', 'photo', true, 7, {'duplex': 'z'}),
    ];
    expect(pickRepeatSettings(h, printerId: 'p1', docKind: 'text')!.settings['duplex'], 'long');
    expect(pickRepeatSettings(h, printerId: 'p3', docKind: 'text'), isNull);
  });

  test('row 7: share to sent job is two steps when everything is known', () {
    expect(stepsFromShare(canPrint: true), kMaxStepsFromShare);
    expect(stepsFromShare(canPrint: false), greaterThan(kMaxStepsFromShare));
  });

  test('row 3: Print needs a file, a printer and a page count', () {
    expect(const ShareConfirm(fileName: 'a.pdf', pages: 10, printerName: 'P', settingsSummary: '').canPrint, isTrue);
    expect(const ShareConfirm(fileName: 'a.pdf', pages: 10, printerName: '', settingsSummary: '').canPrint, isFalse);
    expect(const ShareConfirm(fileName: 'a.pdf', pages: null, printerName: 'P', settingsSummary: '').canPrint, isFalse);
  });

  Widget h(ShareConfirm d, VoidCallback p, VoidCallback e) => MaterialApp(
      home: Scaffold(
          body: ShareConfirmCard(data: d, localeName: 'ar', onPrint: p, onEdit: e)));

  testWidgets('row 3/7: one tap on Print, Edit opens the full path', (t) async {
    var printed = 0, edited = 0;
    await t.pumpWidget(h(
        const ShareConfirm(fileName: 'a.pdf', pages: 10, printerName: 'HP', settingsSummary: 'A4'),
        () => printed++,
        () => edited++));
    expect(find.text('10 صفحة'), findsOneWidget);
    await t.tap(find.byKey(const Key('share-edit')));
    await t.tap(find.byKey(const Key('share-print')));
    expect(printed, 1);
    expect(edited, 1);
  });

  testWidgets('row 3: no default printer disables Print and says why', (t) async {
    var printed = 0;
    await t.pumpWidget(h(
        const ShareConfirm(fileName: 'a.pdf', pages: 3, printerName: '', settingsSummary: ''),
        () => printed++,
        () {}));
    await t.tap(find.byKey(const Key('share-print')), warnIfMissed: false);
    expect(printed, 0);
    expect(find.text('لا توجد طابعة افتراضية، اختر طابعة أولًا'), findsOneWidget);
  });
}
