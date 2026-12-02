import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/shared_link_intake.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/shared_link_sheet.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/shared_link_strings.dart';

void main() {
  test('strings exist in both languages', () {
    for (final k in sharedLinkStringKeys) {
      expect(sharedLinkText('ar', k).trim().isNotEmpty, isTrue, reason: k);
      expect(sharedLinkText('en', k).trim().isNotEmpty, isTrue, reason: k);
    }
  });

  test('host is shown as typed when it cannot be parsed', () {
    expect(sharedLinkHost('https://files.example.com/a/b.pdf'), 'files.example.com');
    expect(sharedLinkHost('http://10.0.0.2:8080/x.pdf'), '10.0.0.2');
    expect(sharedLinkHost('not a link'), 'not a link');
  });

  test('only https counts as encrypted', () {
    expect(sharedLinkIsEncrypted('https://x.com/a.pdf'), isTrue);
    expect(sharedLinkIsEncrypted('http://x.com/a.pdf'), isFalse);
    expect(sharedLinkIsEncrypted('ftp://x.com/a.pdf'), isFalse);
  });

  test('local network addresses are recognised', () {
    expect(sharedLinkIsLocalHost('http://192.168.1.5/a.pdf'), isTrue);
    expect(sharedLinkIsLocalHost('http://10.1.2.3/a.pdf'), isTrue);
    expect(sharedLinkIsLocalHost('http://172.20.0.9/a.pdf'), isTrue);
    expect(sharedLinkIsLocalHost('http://localhost:8080/a.pdf'), isTrue);
    expect(sharedLinkIsLocalHost('https://printer.local/a.pdf'), isTrue);
    expect(sharedLinkIsLocalHost('https://files.example.com/a.pdf'), isFalse);
    expect(sharedLinkIsLocalHost('http://172.40.0.9/a.pdf'), isFalse);
  });

  Future<bool?> open(WidgetTester tester, String url) async {
    bool? answer;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Builder(
        builder: (ctx) => Scaffold(
          body: TextButton(
            onPressed: () async {
              answer = await showSharedLinkSheet(ctx, url: url);
            },
            child: const Text('open'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    return answer;
  }

  testWidgets('https link: full host shown, no insecure warning, Print confirms', (tester) async {
    await open(tester, 'https://files.example.com/docs/report.pdf');
    expect(find.byKey(const ValueKey('shared-link-sheet')), findsOneWidget);
    expect(find.text('files.example.com'), findsOneWidget);
    expect(find.text('https://files.example.com/docs/report.pdf'), findsOneWidget);
    expect(find.byKey(const ValueKey('shared-link-insecure')), findsNothing);
    expect(find.byIcon(Icons.lock_open_rounded), findsNothing);
    await tester.tap(find.byKey(const ValueKey('shared-link-print')));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('shared-link-sheet')), findsNothing);
  });

  testWidgets('http link: icon plus words, every time, LAN or not', (tester) async {
    await open(tester, 'http://files.example.com/a.pdf');
    expect(find.byKey(const ValueKey('shared-link-insecure')), findsOneWidget);
    expect(find.byIcon(Icons.lock_open_rounded), findsOneWidget);
    expect(find.textContaining('not encrypted'), findsOneWidget);
    expect(find.byKey(const ValueKey('shared-link-local')), findsNothing);
    await tester.tap(find.byKey(const ValueKey('shared-link-cancel')));
    await tester.pumpAndSettle();

    await open(tester, 'http://192.168.1.5/a.pdf');
    expect(find.byKey(const ValueKey('shared-link-insecure')), findsOneWidget);
    expect(find.byKey(const ValueKey('shared-link-local')), findsOneWidget);
  });

  testWidgets('Cancel closes the sheet without confirming', (tester) async {
    await open(tester, 'https://x.com/a.pdf');
    await tester.tap(find.byKey(const ValueKey('shared-link-cancel')));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('shared-link-sheet')), findsNothing);
  });

  test('a failure reason is localized, never shown as a raw code', () {
    final text = linkReasonText('en', 'HTTP_404');
    expect(text.contains('HTTP_404'), isFalse);
    expect(text.trim().isNotEmpty, isTrue);
  });

  test('an empty answer with a pending retry keeps draining instead of dropping the link', () async {
    final answers = ['', 'https://x.com/a.pdf'];
    var retry = true;
    final offered = <String>[];
    await drainPendingLinks(
      take: () async => answers.isEmpty ? '' : answers.removeAt(0),
      retryRequested: () {
        final r = retry;
        retry = false;
        return r;
      },
      offer: (u) async => offered.add(u),
    );
    expect(offered, ['https://x.com/a.pdf']);
  });

  test('a plain empty answer ends the drain and offers nothing', () async {
    final offered = <String>[];
    await drainPendingLinks(
      take: () async => '',
      retryRequested: () => false,
      offer: (u) async => offered.add(u),
    );
    expect(offered, isEmpty);
  });

  group('takeUnlessSubmitting', () {
    test('does not take while a submit is in flight, and leaves the link pending', () async {
      var takes = 0;
      var pending = false;
      final url = await takeUnlessSubmitting(
        inFlight: () => true,
        active: () => true,
        take: () async {
          takes++;
          return 'https://x.com/a.pdf';
        },
        setPending: (p) => pending = p,
      );
      expect(url, '');
      expect(takes, 0, reason: 'the one-shot take must not be consumed');
      expect(pending, isTrue, reason: 'the settle listener has to come back for it');
    });

    test('takes when no submit is in flight and clears the pending marker', () async {
      var pending = true;
      final url = await takeUnlessSubmitting(
        inFlight: () => false,
        active: () => true,
        take: () async => 'https://x.com/a.pdf',
        setPending: (p) => pending = p,
      );
      expect(url, 'https://x.com/a.pdf');
      expect(pending, isFalse);
    });

    test('does not take when the widget is gone', () async {
      var takes = 0;
      final url = await takeUnlessSubmitting(
        inFlight: () => false,
        active: () => false,
        take: () async {
          takes++;
          return 'https://x.com/a.pdf';
        },
        setPending: (_) {},
      );
      expect(url, '');
      expect(takes, 0);
    });
  });

  group('retryUnlessSubmitting', () {
    test('never retries into a submit', () {
      expect(
        retryUnlessSubmitting(pending: () => true, active: () => true, inFlight: () => true),
        isFalse,
      );
      expect(
        retryUnlessSubmitting(pending: () => true, active: () => true, inFlight: () => false),
        isTrue,
      );
      expect(
        retryUnlessSubmitting(pending: () => false, active: () => true, inFlight: () => false),
        isFalse,
      );
      expect(
        retryUnlessSubmitting(pending: () => true, active: () => false, inFlight: () => false),
        isFalse,
      );
    });
  });

  test('a submit in flight stops the drain in one round, then the link is offered', () async {
    // The queue stands for the native side, and both callbacks are the real ones
    // the intake uses, so removing the in-flight check inside them fails this.
    final pending = <String>['https://x.com/a.pdf'];
    var submits = 1;
    var again = false;
    var takes = 0;
    final offered = <String>[];
    Future<void> drain() => drainPendingLinks(
          take: () => takeUnlessSubmitting(
            inFlight: () => submits > 0,
            active: () => true,
            take: () async {
              takes++;
              return pending.isEmpty ? '' : pending.removeAt(0);
            },
            setPending: (p) => again = p,
          ),
          retryRequested: () => retryUnlessSubmitting(
            pending: () => again,
            active: () => true,
            inFlight: () => submits > 0,
          ),
          offer: (u) async => offered.add(u),
        );

    await drain();
    expect(offered, isEmpty);
    expect(takes, 0, reason: 'nothing was taken while a submit was in flight');
    expect(again, isTrue, reason: 'the link is still pending and must be picked up');
    expect(pending, ['https://x.com/a.pdf']);

    submits = 0;
    await drain();
    expect(offered, ['https://x.com/a.pdf']);
    expect(pending, isEmpty);
  });

  testWidgets('a draft in progress is called out before Download', (tester) async {
    bool? answer;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Builder(
        builder: (ctx) => Scaffold(
          body: TextButton(
            onPressed: () async {
              answer = await showSharedLinkSheet(
                ctx,
                url: 'https://x.com/a.pdf',
                replacesDraft: true,
              );
            },
            child: const Text('open'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('shared-link-replaces')), findsOneWidget);
    expect(find.textContaining('replace the document'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('shared-link-print')));
    await tester.pumpAndSettle();
    expect(answer, isTrue);
  });

  testWidgets('a submit in flight: no take, no sheet; when it settles, one take and one sheet',
      (tester) async {
    TestWidgetsFlutterBinding.ensureInitialized();
    const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
    final takes = <String>[];
    final pending = <String>['https://x.com/a.pdf'];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'takePendingSharedLink') {
        takes.add('take');
        return pending.isEmpty ? '' : pending.removeAt(0);
      }
      return null;
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null));

    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    // A submit is in flight before the intake even mounts.
    bridge.beginSubmit();

    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: SharedLinkIntake(
        bridge: bridge,
        onReady: () {},
        child: const Scaffold(body: SizedBox.shrink()),
      ),
    ));
    await tester.pumpAndSettle();

    // The bootstrap take refused, and the doorbell did not take it either.
    bridge.sharedLinkDoorbell.value++;
    await tester.pumpAndSettle();
    expect(takes, isEmpty);
    expect(find.byKey(const ValueKey('shared-link-sheet')), findsNothing);
    expect(pending, ['https://x.com/a.pdf']);

    // The submit settles: the pending link is taken once and offered once.
    bridge.endSubmit();
    await tester.pumpAndSettle();
    expect(takes, ['take']);
    expect(find.byKey(const ValueKey('shared-link-sheet')), findsOneWidget);
    expect(pending, isEmpty);
  });
}
