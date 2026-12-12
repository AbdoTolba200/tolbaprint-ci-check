import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/history_query.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/queue_and_security.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/history_tiles.dart';

/// Where the line actually lands, on the screens that render both scripts.
///
/// A direction property is not the claim. The claim is order: in a mixed line, the Arabic words read right to left,
/// the Latin run inside them reads left to right, and the number stays with the words it belongs to instead of
/// travelling to the other end of the line. These tests mount the real screens under an English interface (ambient
/// LTR, the worst case for an Arabic line) and read the x of each token from the laid-out paragraph.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  // Arabic words, a Latin model name, and a number in the middle.
  const doc = 'تقرير HP LaserJet 400 صفحة';
  const printer = 'طابعة المكتب HP LaserJet';

  Widget english(Widget child) => MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: child),
      );

  /// The same surface with the interface in Arabic: the mirror case, where a Latin value has to keep its own order
  /// inside a right-to-left line instead of taking the paragraph's.
  Widget arabic(Widget child) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: child),
      );

  void tall(WidgetTester t) {
    t.view.physicalSize = const Size(1400, 3000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
  }

  /// The string the screen actually paints for [raw]: the isolated one when the line goes through BidiText, the raw
  /// one when it does not. Measuring whichever is painted is what makes these tests fail on order, not on routing.
  String painted(WidgetTester t, String raw) {
    final isolated = isolateBidiRuns(raw);
    if (find.text(isolated).evaluate().isNotEmpty) return isolated;
    expect(find.text(raw), findsWidgets, reason: 'a line shows "$raw", isolated or not');
    return raw;
  }

  /// The x of [token] inside the line that shows [raw]. Tokens are searched in the string the widget paints.
  double xOf(WidgetTester t, String raw, String token) {
    final shown = painted(t, raw);
    final rp = t.renderObject<RenderParagraph>(find.text(shown).first);
    final i = shown.indexOf(token);
    expect(i, greaterThanOrEqualTo(0), reason: token);
    return rp
        .getBoxesForSelection(TextSelection(baseOffset: i, extentOffset: i + token.length))
        .first
        .left;
  }

  Future<TolbaBridge> boot() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [
            {
              'id': 'p1',
              'displayName': printer,
              'model': 'HP LaserJet',
              'onlineState': 'ONLINE',
              'readinessState': 'READY',
              'isDefault': true,
              'ipAddress': '192.168.1.50',
            }
          ],
          'jobs': [
            {
              'id': 'j1',
              'traceId': 't1',
              'documentName': doc,
              'printerName': printer,
              'status': 'printing',
              'protocol': 'IPP',
              'createdAtText': '2026-12-05 10:00:00',
              'fileType': 'pdf',
              'pagesPrinted': 1,
              'totalPages': 5,
              'progress': 0.2,
              'explanation': '',
              'failureReason': '',
              'canRetry': false,
              'canCancel': true,
            }
          ],
          'settings': const {},
        };
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  testWidgets('live job: the document line reads in the right order', (t) async {
    tall(t);
    final b = await boot();
    b.selectJob('j1');
    await t.pumpWidget(english(LiveJobScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();

    final report = xOf(t, doc, 'تقرير');
    final hp = xOf(t, doc, 'HP');
    final laser = xOf(t, doc, 'LaserJet');
    final number = xOf(t, doc, '400');
    final page = xOf(t, doc, 'صفحة');

    // The Latin run and the number read left to right, in the order they were written.
    expect(hp, lessThan(laser), reason: 'HP is left of LaserJet');
    expect(laser, lessThan(number), reason: 'LaserJet is left of 400');
    // The Arabic words read right to left around it: the first Arabic word is to the right of the run, the last to
    // its left. This is the order a plain Text loses in an English interface.
    expect(report, greaterThan(number), reason: 'the first Arabic word sits right of the run');
    expect(page, lessThan(hp), reason: 'the last Arabic word sits left of the run');

    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('live job: the printer line reads in the right order', (t) async {
    tall(t);
    final b = await boot();
    b.selectJob('j1');
    await t.pumpWidget(english(LiveJobScreen(bridge: b, setSection: (_) {})));
    await t.pumpAndSettle();

    final office = xOf(t, printer, 'طابعة المكتب');
    final hp = xOf(t, printer, 'HP');
    final laser = xOf(t, printer, 'LaserJet');
    expect(hp, lessThan(laser), reason: 'the model reads left to right inside the Arabic line');
    expect(office, greaterThan(laser), reason: 'the Arabic words sit right of the model');

    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('history tile: the printer line reads in the right order', (t) async {
    tall(t);
    final entry = HistoryEntry(
      id: 'h1',
      documentName: doc,
      printerName: printer,
      docType: 'pdf',
      result: HistoryResult.confirmed,
      at: DateTime(2026, 12, 5, 10),
    );
    await t.pumpWidget(english(SingleChildScrollView(
      child: HistoryGroupTile(
        group: HistoryGroup([entry]),
        localeName: 'en',
        recheck: (_) async => const PrinterNow(exists: true, online: true, supportsDocType: true),
        onReprint: (_) {},
      ),
    )));
    await t.pumpAndSettle();

    final hp = xOf(t, doc, 'HP');
    final number = xOf(t, doc, '400');
    expect(hp, lessThan(number), reason: 'the document line keeps its Latin run and number in order');
    final arabic = xOf(t, doc, 'تقرير');
    expect(arabic, greaterThan(number), reason: 'the Arabic word stays to the right of the run');
  });

  testWidgets('queue row: a raw priority, a date and a Latin hold reason read in order', (t) async {
    tall(t);
    // The three values a queue row can carry in another script than its own label: a priority this build has no
    // word for (the host's token, as sent), a creation date and clock reading, and the host's reason for a hold.
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getQueueRows') {
        return {
          'rows': [
            {
              'jobId': 'q1',
              'printerId': 'p1',
              'printerName': 'Office',
              'state': 'QUEUED',
              'estimateConfidence': 'UNKNOWN',
              'priority': 'HIGH_LEGACY',
              'createdAtMs': DateTime(2026, 11, 30, 16, 20).millisecondsSinceEpoch,
              'holdKind': 'FROZEN',
              'holdReason': 'Printer is offline',
            },
          ],
        };
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    await t.pumpWidget(arabic(SingleChildScrollView(child: QueuePanel(bridge: b, lang: 'ar'))));
    await t.pumpAndSettle();

    // The priority line: the app's own label, then the host's token isolated and reading left to right.
    final priorityLine = find.byKey(const ValueKey('queue-priority-q1'));
    expect(priorityLine, findsOneWidget);
    final priority = t.widget<BidiText>(priorityLine);
    expect(priority.text, contains('HIGH_LEGACY'));
    expect(isolateBidiRuns(priority.text), isNot(priority.text),
        reason: 'an Arabic line with a Latin token has a run to isolate');
    final rp = t.renderObject<RenderParagraph>(find.descendant(of: priorityLine, matching: find.byType(RichText)));
    expect(rp.textDirection, TextDirection.rtl, reason: 'the line declares its own direction');
    final shown = isolateBidiRuns(priority.text);
    final label = shown.indexOf('الأولوية');
    final token = shown.indexOf('HIGH_LEGACY');
    expect(label, greaterThanOrEqualTo(0));
    expect(token, greaterThanOrEqualTo(0));
    final labelX = rp.getBoxesForSelection(TextSelection(baseOffset: label, extentOffset: label + 'الأولوية'.length)).first.left;
    final tokenX = rp.getBoxesForSelection(TextSelection(baseOffset: token, extentOffset: token + 'HIGH_LEGACY'.length)).first.left;
    expect(labelX, greaterThan(tokenX), reason: 'the Arabic label sits to the right of the value');

    // The creation line: date and clock reading, left to right in the order they were written.
    final createdLine = find.byKey(const ValueKey('queue-created-q1'));
    final created = t.widget<BidiText>(createdLine);
    final createdShown = isolateBidiRuns(created.text);
    final crp = t.renderObject<RenderParagraph>(find.descendant(of: createdLine, matching: find.byType(RichText)));
    expect(crp.textDirection, TextDirection.rtl);
    final dateAt = createdShown.indexOf('30/11');
    final timeAt = createdShown.indexOf('16:20');
    expect(dateAt, greaterThanOrEqualTo(0), reason: createdShown);
    expect(timeAt, greaterThanOrEqualTo(0), reason: createdShown);
    final dateX = crp.getBoxesForSelection(TextSelection(baseOffset: dateAt, extentOffset: dateAt + '30/11'.length)).first.left;
    final timeX = crp.getBoxesForSelection(TextSelection(baseOffset: timeAt, extentOffset: timeAt + '16:20'.length)).first.left;
    expect(dateX, lessThan(timeX), reason: 'the date reads left of the clock reading, as written');

    // The frozen line is not exercised here. 0134 (merged as b6b3d34e, proved by run 49002979022) words that
    // line in the reader's language, so the host's reason - the mixed-direction run this file exists to
    // isolate - is no longer on it. That line is pinned by 0134's own cases in row50_36_queue_hold_line_test.dart
    // and row33_42_queue_security_test.dart, which is where its wording belongs. The two lines below still carry
    // foreign runs and still declare their own direction.

    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
}
