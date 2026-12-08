import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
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

  // Row 50.34: printer-sim run 42 caught the card saying "Page count not known yet" for a PDF it
  // had just been handed. The page line has three sentences because there are three facts, and the
  // card leads with Edit until the preview has been seen.
  testWidgets('row 50.34: an unreadable page count says so instead of "not known yet"', (t) async {
    await t.pumpWidget(h(
        const ShareConfirm(
            fileName: 'a.pdf',
            pages: null,
            printerName: 'HP',
            settingsSummary: '',
            pagesState: 'UNREADABLE'),
        () {},
        () {}));
    expect(find.text('تعذّرت قراءة عدد صفحات هذا الملف.'), findsOneWidget);
    expect(find.text('عدد الصفحات غير معروف بعد'), findsNothing);
  });

  testWidgets('row 50.34: a deferred page count says when the number arrives', (t) async {
    await t.pumpWidget(h(
        const ShareConfirm(
            fileName: 'a.docx',
            pages: null,
            printerName: 'HP',
            settingsSummary: '',
            pagesState: 'DEFERRED'),
        () {},
        () {}));
    expect(find.text('يُقرأ عدد الصفحات عند فتح المستند.'), findsOneWidget);
    expect(find.text('عدد الصفحات غير معروف بعد'), findsNothing);
  });

  testWidgets('row 50.34: Edit leads the card until the preview has been seen', (t) async {
    var printed = 0, edited = 0;
    await t.pumpWidget(h(
        const ShareConfirm(fileName: 'a.pdf', pages: 4, printerName: 'HP', settingsSummary: ''),
        () => printed++,
        () => edited++));
    expect(t.widget<FilledButton>(find.byKey(const Key('share-edit'))), isA<FilledButton>());
    expect(find.text('طباعة 4 صفحات'), findsOneWidget);
    await t.tap(find.byKey(const Key('share-edit')));
    expect(edited, 1);
    expect(printed, 0);
  });

  testWidgets('row 50.34: once the preview has been seen Print leads again', (t) async {
    await t.pumpWidget(h(
        const ShareConfirm(
            fileName: 'a.pdf',
            pages: 4,
            printerName: 'HP',
            settingsSummary: '',
            previewSeen: true),
        () {},
        () {}));
    expect(t.widget<OutlinedButton>(find.byKey(const Key('share-edit'))), isA<OutlinedButton>());
    expect(t.widget<FilledButton>(find.byKey(const Key('share-print'))), isA<FilledButton>());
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

  // Row 50.31: the photo and the note have to be on the confirm step itself,
  // before the job is sent - not only on the printer card the user left.
  PrinterSummaryVm vm(String photo, String note) => PrinterSummaryVm(
        id: 'p1',
        displayName: 'HP LaserJet 400',
        vendor: 'HP',
        model: 'LaserJet 400',
        family: 'laser',
        imageUrl: '',
        imageAssetKey: photo,
        onlineState: 'ONLINE',
        readinessState: 'READY',
        confidenceLabel: 'مؤكد',
        confidenceScore: 1,
        connectionKind: 'network',
        primaryProtocol: 'ipp',
        ipAddress: '192.168.1.20',
        lastSeenText: 'الآن',
        hasConsumables: false,
        hasTrayData: false,
        hasLiveStatus: true,
        catalogMatchType: '',
        catalogMatchConfidence: 0,
        catalogDisplayLabel: '',
        visualRepresentative: false,
        notes: note,
      );

  testWidgets('row 31: the confirm step shows the printer photo and note',
      (t) async {
    await t.pumpWidget(h(
        ShareConfirm(
            fileName: 'a.pdf',
            pages: 10,
            printerName: 'HP LaserJet 400',
            settingsSummary: 'A4',
            printer: vm('photo-pixma', 'غرفة 204، الدور الثاني')),
        () {},
        () {}));
    expect(find.byKey(const Key('printer-image-frame')), findsOneWidget);
    expect(find.byIcon(Icons.photo_camera_front_rounded), findsOneWidget);
    expect(find.byKey(const Key('printer-note-line')), findsOneWidget);
    expect(find.textContaining('غرفة 204'), findsOneWidget);

    await t.pumpWidget(h(
        const ShareConfirm(
            fileName: 'a.pdf',
            pages: 10,
            printerName: 'HP LaserJet 400',
            settingsSummary: ''),
        () {},
        () {}));
    expect(find.byKey(const Key('printer-image-frame')), findsNothing);
    expect(find.byKey(const Key('printer-note-line')), findsNothing);
  });

  // Row 50.7, the timing half. This measures the DART path only: the second tap
  // on the confirm card, then the two bridge calls the screen makes for it, on a
  // host that answers immediately. It does not measure the five seconds the row
  // is really about - opening a 10-page PDF and building the job on a device -
  // and it must never be read as if it did. What it does catch is a path that
  // starts waiting on itself: an added poll, a fixed delay, a timeout on the way.
  testWidgets('row 7: a 10-page PDF reaches submitPrintPlan inside five seconds',
      (t) async {
    const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
    final calls = <String>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      switch (call.method) {
        case 'confirmSharedFile':
          return {
            'hasSource': true,
            'fileName': 'report.pdf',
            'totalPages': 10,
            'pageRange': 'All',
          };
        case 'submitPrintPlan':
          return {'ok': true, 'jobId': 'j1'};
      }
      return null;
    });
    addTearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    });

    final bridge = TolbaBridge();
    var printed = 0;
    final watch = Stopwatch()..start();

    await t.pumpWidget(h(
        const ShareConfirm(
            fileName: 'report.pdf',
            pages: 10,
            printerName: 'HP LaserJet 400',
            settingsSummary: 'A4'),
        () => printed++,
        () {}));
    await t.tap(find.byKey(const Key('share-print')));
    await t.pump();
    expect(printed, 1, reason: 'step two is one tap, and it is the tap');

    final opened = await bridge.confirmSharedFile();
    expect(opened.ok, isTrue);
    final result = await bridge.submitPrintPlan(
      printerId: 'p1',
      copies: 1,
      protocol: 'ipp',
      orientation: 'portrait',
      paperSize: 'A4',
      paperSource: 'tray1',
      colorMode: 'mono',
      duplexMode: 'simplex',
      scalingMode: 'fit',
      mediaType: 'plain',
      pageRange: '1-10',
    );
    watch.stop();

    expect(result['ok'], isTrue);
    expect(calls, containsAllInOrder(['confirmSharedFile', 'submitPrintPlan']));
    expect(watch.elapsed, lessThan(const Duration(seconds: 5)),
        reason: 'Dart path only: ${watch.elapsedMilliseconds} ms on a fake host');
  });
}
