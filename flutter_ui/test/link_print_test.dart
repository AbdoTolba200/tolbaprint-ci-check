import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/link_cache.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/link_print_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/link_print_strings.dart';

void main() {
  test('strings in both languages', () {
    for (final k in linkPrintStringKeys) {
      expect(linkPrintText('ar', k).isNotEmpty && linkPrintText('en', k).isNotEmpty, isTrue, reason: k);
    }
  });

  test('every engine reason maps to its own message; unknown is generic and never echoed', () {
    const reasons = {
      'URL_INVALID': 'rInvalid', 'URL_SCHEME_NOT_ALLOWED': 'rScheme', 'URL_HAS_CREDENTIALS': 'rCreds',
      'URL_HOST_NOT_ALLOWED': 'rHost', 'HTTP_404': 'rHttp', 'FILE_TOO_LARGE': 'rTooLarge',
      'UNSUPPORTED_FILE_TYPE': 'rType', 'REDIRECT_DOWNGRADES_TO_HTTP': 'rDowngrade',
      'TOO_MANY_REDIRECTS': 'rRedirects', 'EMPTY_DOCUMENT': 'rEmpty', 'STORE_FAILED': 'rStore',
      'UNKNOWNHOSTEXCEPTION': 'rNetwork', 'NO_RESPONSE': 'rNetwork',
    };
    reasons.forEach((r, k) => expect(linkReasonKey(r), k, reason: r));
    expect(linkReasonKey('SOMETHINGODD'), 'rGeneric');
    expect(linkReasonKey(null), 'rGeneric');
    expect(linkPrintText('en', 'rGeneric'), isNot(contains('SOMETHINGODD')));
    expect(linkHttpStatus('HTTP_404'), '404');
    expect(linkHttpStatus('HTTP_x'), isNull);
  });

  test('linkLocalProblem catches obvious mistakes only', () {
    expect(linkLocalProblem('https://example.com/a.pdf'), isNull);
    expect(linkLocalProblem('http://192.168.1.2/a.jpg'), isNull);
    expect(linkLocalProblem(''), 'URL_INVALID');
    expect(linkLocalProblem('example.com/a.pdf'), 'URL_INVALID');
    expect(linkLocalProblem('has space.com'), 'URL_INVALID');
    expect(linkLocalProblem('file:///sdcard/a.pdf'), 'URL_SCHEME_NOT_ALLOWED');
    expect(linkLocalProblem('javascript:alert(1)'), 'URL_SCHEME_NOT_ALLOWED');
    expect(linkLocalProblem('https://user:pw@example.com/a.pdf'), 'URL_HAS_CREDENTIALS');
    expect(linkLocalProblem('https://'), 'URL_INVALID');
  });

  Future<List<String>> pump(
    WidgetTester tester, {
    required Map<String, dynamic> fetchResult,
    Map<String, dynamic>? useResult = const {'fileName': 'a.pdf'},
    String lang = 'en',
    required List<String> events,
    LinkDiscard? discard,
  }) async {
    await tester.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: SingleChildScrollView(
          child: LinkPrintCard(
            fetch: (url) async {
              events.add('fetch:$url');
              return fetchResult;
            },
            useFile: (path) async {
              events.add('use:$path');
              return useResult;
            },
            onReady: () => events.add('ready'),
            discard: discard,
          ),
        ),
      ),
    ));
    return events;
  }

  testWidgets('bad link: shown locally, nothing fetched', (tester) async {
    final ev = <String>[];
    await pump(tester, fetchResult: const {'ok': true}, events: ev);
    await tester.enterText(find.byKey(const ValueKey('link-field')), 'ftp://x.com/a.pdf');
    await tester.tap(find.byKey(const ValueKey('link-download')));
    await tester.pumpAndSettle();
    expect(find.text('Only links that start with http or https are accepted.'), findsOneWidget);
    expect(ev, isEmpty);
  });

  testWidgets('https success goes straight to the print flow', (tester) async {
    final ev = <String>[];
    await pump(tester,
        fetchResult: const {'ok': true, 'outputPath': '/cache/link_1.pdf', 'insecure': false}, events: ev);
    await tester.enterText(find.byKey(const ValueKey('link-field')), 'https://example.com/a.pdf');
    await tester.tap(find.byKey(const ValueKey('link-download')));
    await tester.pumpAndSettle();
    expect(ev, ['fetch:https://example.com/a.pdf', 'use:/cache/link_1.pdf', 'ready']);
  });

  testWidgets('plain http: warning first; cancel never uses the file; confirm does', (tester) async {
    final ev = <String>[];
    await pump(tester,
        fetchResult: const {'ok': true, 'outputPath': '/cache/link_2.pdf', 'insecure': true}, events: ev);
    await tester.enterText(find.byKey(const ValueKey('link-field')), 'http://example.com/a.pdf');
    await tester.tap(find.byKey(const ValueKey('link-download')));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('link-insecure-dialog')), findsOneWidget);
    // This half must keep naming the site: here it is the link the user typed and
    // it is the one that is http.
    expect(find.byKey(const ValueKey('link-insecure-host')), findsOneWidget);
    expect(find.text('example.com'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('link-insecure-cancel')));
    await tester.pumpAndSettle();
    // The warning comes before the fetch now: cancelling downloads nothing at all.
    expect(ev, isEmpty);
    await tester.tap(find.byKey(const ValueKey('link-download')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('link-insecure-use')));
    await tester.pumpAndSettle();
    expect(ev, ['fetch:http://example.com/a.pdf', 'use:/cache/link_2.pdf', 'ready']);
  });

  testWidgets('https link redirected to http: names the host it came from, and discard uses nothing',
      (tester) async {
    final ev = <String>[];
    // A real file in the temp directory, so the discard is actually exercised.
    // Sync IO only: inside testWidgets real dart:io runs in a fake-async zone and
    // can hang, so the delete is injected and done synchronously here.
    final dir = Directory.systemTemp.createTempSync('link_print_test');
    addTearDown(() => dir.deleteSync(recursive: true));
    final cached = File('${dir.path}/link_3.pdf')..writeAsStringSync('pdf bytes');
    await pump(
        tester,
        fetchResult: {
          'ok': true,
          'outputPath': cached.path,
          'insecure': true,
          'finalUrl': 'http://mirror.example.org/files/a.pdf',
        },
        events: ev,
        discard: (path) async {
          final f = File(path);
          final existed = f.existsSync();
          if (existed) f.deleteSync();
          return existed;
        });
    await tester.enterText(find.byKey(const ValueKey('link-field')), 'https://example.com/a.pdf');
    await tester.tap(find.byKey(const ValueKey('link-download')));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('link-insecure-dialog')), findsOneWidget);
    // A redirect chain can be unencrypted on a host the result never shows, so no
    // site is named: neither the typed host nor the final one.
    expect(find.byKey(const ValueKey('link-insecure-host')), findsNothing);
    expect(find.text('mirror.example.org'), findsNothing);
    expect(find.text('example.com'), findsNothing);
    // The title is about the download, not about the user's https link.
    expect(find.text('The download was redirected to an unencrypted connection (http)'), findsOneWidget);
    expect(find.text('Discard file'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('link-insecure-cancel')));
    await tester.pumpAndSettle();
    expect(ev, ['fetch:https://example.com/a.pdf']);
    expect(find.textContaining('was discarded'), findsOneWidget);
    expect(cached.existsSync(), isFalse);
  });

  testWidgets('discard that cannot delete says so instead of claiming the file is gone', (tester) async {
    final ev = <String>[];
    await pump(
        tester,
        fetchResult: const {
          'ok': true,
          'outputPath': '/cache/link_5.pdf',
          'insecure': true,
          'finalUrl': 'http://mirror.example.org/files/a.pdf',
        },
        events: ev,
        // The platform refused the delete; the message must follow the result.
        discard: (path) async => false);
    await tester.enterText(find.byKey(const ValueKey('link-field')), 'https://example.com/a.pdf');
    await tester.tap(find.byKey(const ValueKey('link-download')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('link-insecure-cancel')));
    await tester.pumpAndSettle();
    expect(find.textContaining('could not be removed'), findsOneWidget);
    expect(find.textContaining('was discarded'), findsNothing);
    expect(ev, ['fetch:https://example.com/a.pdf']);
  });

  test('discardCachedFile deletes a real temp file and refuses anything else', () async {
    final dir = await Directory.systemTemp.createTemp('link_cache_test');
    addTearDown(() => dir.delete(recursive: true));
    final inside = File('${dir.path}/a.pdf')..writeAsStringSync('x');
    expect(await discardCachedFile(inside.path), isTrue);
    expect(inside.existsSync(), isFalse);
    expect(await discardCachedFile(inside.path), isFalse); // already gone
    expect(await discardCachedFile(''), isFalse);
    expect(await discardCachedFile('/definitely/not/here/a.pdf'), isFalse);
    // A directory is never deleted as if it were a cached file.
    expect(await discardCachedFile(dir.path), isFalse);
    expect(dir.existsSync(), isTrue);
  });

  test('discardCachedFile refuses a file outside the temp directory', () async {
    final root = await Directory.systemTemp.resolveSymbolicLinks();
    final here = await Directory.current.resolveSymbolicLinks();
    final rootPrefix = root.endsWith(Platform.pathSeparator) ? root : '$root${Platform.pathSeparator}';
    if (here == root || here.startsWith(rootPrefix)) {
      // On a checkout that lives under the temp root there is no writable path
      // guaranteed to be outside it. Skipped explicitly, so it reads as skipped
      // rather than as a passing test that asserted nothing.
      markTestSkipped('the checkout lives under the temp root; no path outside it to test with');
      return;
    }
    final other = File('$here/.link_cache_outside.txt')..writeAsStringSync('x');
    addTearDown(() {
      if (other.existsSync()) other.deleteSync();
    });
    expect(await discardCachedFile(other.path), isFalse);
    expect(other.existsSync(), isTrue);
  });

  test('discardCachedFile refuses a symlink that points out of the temp directory', () async {
    final dir = await Directory.systemTemp.createTemp('link_cache_link');
    addTearDown(() => dir.delete(recursive: true));
    final target = File('/etc/hosts');
    if (!target.existsSync()) {
      markTestSkipped('/etc/hosts is not there to link to');
      return;
    }
    final link = Link('${dir.path}/escape')..createSync(target.path);
    expect(await discardCachedFile(link.path), isFalse);
    expect(target.existsSync(), isTrue);
  });

  testWidgets('redirect with no final url: the site line is dropped, not guessed', (tester) async {
    final ev = <String>[];
    await pump(tester,
        fetchResult: const {'ok': true, 'outputPath': '/cache/link_4.pdf', 'insecure': true}, events: ev);
    await tester.enterText(find.byKey(const ValueKey('link-field')), 'https://example.com/a.pdf');
    await tester.tap(find.byKey(const ValueKey('link-download')));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('link-insecure-dialog')), findsOneWidget);
    expect(find.byKey(const ValueKey('link-insecure-host')), findsNothing);
    await tester.tap(find.byKey(const ValueKey('link-insecure-use')));
    await tester.pumpAndSettle();
    expect(ev, ['fetch:https://example.com/a.pdf', 'use:/cache/link_4.pdf', 'ready']);
  });

  testWidgets('engine failure shows a localized reason, never the raw code', (tester) async {
    final ev = <String>[];
    await pump(tester, fetchResult: const {'ok': false, 'reason': 'FILE_TOO_LARGE'}, events: ev);
    await tester.enterText(find.byKey(const ValueKey('link-field')), 'https://example.com/big.pdf');
    await tester.tap(find.byKey(const ValueKey('link-download')));
    await tester.pumpAndSettle();
    expect(find.text('The file is larger than 25 MB.'), findsOneWidget);
    expect(find.textContaining('FILE_TOO_LARGE'), findsNothing);
    expect(ev.any((e) => e.startsWith('use:')), isFalse);
  });

  testWidgets('file that cannot be opened is reported, flow not entered', (tester) async {
    final ev = <String>[];
    await pump(tester,
        fetchResult: const {'ok': true, 'outputPath': '/cache/x.pdf', 'insecure': false},
        useResult: null,
        events: ev);
    await tester.enterText(find.byKey(const ValueKey('link-field')), 'https://example.com/a.pdf');
    await tester.tap(find.byKey(const ValueKey('link-download')));
    await tester.pumpAndSettle();
    expect(find.textContaining('could not be opened'), findsOneWidget);
    expect(ev.contains('ready'), isFalse);
  });

  testWidgets('Arabic renders', (tester) async {
    await pump(tester, fetchResult: const {'ok': true}, events: <String>[], lang: 'ar');
    expect(find.text('الطباعة من رابط'), findsOneWidget);
  });
}
