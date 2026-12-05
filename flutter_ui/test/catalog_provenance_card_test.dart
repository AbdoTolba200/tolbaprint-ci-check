import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/catalog_info.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/catalog_provenance_card.dart';

/// The catalog provenance card: which catalog is answering, how many models it
/// holds, whether the last update failed, and when the app tries again.
///
/// Two halves, because the claims are different. The decision half feeds
/// payloads to `catalogProvenanceOf` and reads the keys it asks for, so a count
/// taken from the wrong field or a line shown without its placeholders fails
/// here. The render half mounts the widget against a mocked bridge channel and
/// reads the sentence that is actually painted, in both languages, including
/// the case where the host cannot answer at all.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  // 2025-12-06T12:00:00Z, far enough from midnight that no timezone in use
  // moves it to another day.
  const fetchedAt = '2025-12-06T12:00:00Z';
  final fetchedLocal = DateTime.parse(fetchedAt).toLocal();

  Map<String, dynamic> installedPayload({
    Object? attempt = const {'at': '2025-12-07T09:00:00Z', 'outcome': 'ok', 'retryInDays': null},
    int? identities = 6002,
    int? bundledIdentities = 6002,
  }) =>
      <String, dynamic>{
        'inUse': 'installed',
        'identities': identities,
        'bundledIdentities': bundledIdentities,
        'zipSha256': '1e7a97f116ad1c0f9facb3da4ef4038497cf2fb28a529115ac9128555e9efec6',
        'sha256Short': '1e7a97f1',
        'fetchedAt': fetchedAt,
        'lastAttempt': attempt,
      };

  Map<String, dynamic> bundledPayload({
    Object? attempt,
    int? bundledIdentities = 6002,
    int? identities = 6002,
  }) =>
      <String, dynamic>{
        'inUse': 'bundled',
        'identities': identities,
        'bundledIdentities': bundledIdentities,
        'zipSha256': null,
        'sha256Short': null,
        'fetchedAt': null,
        'lastAttempt': attempt,
      };

  Map<String, dynamic> failedPayload({int? retryInDays = 2}) => <String, dynamic>{
        'at': '2025-12-07T09:00:00Z',
        'outcome': 'failed',
        'retryInDays': retryInDays,
      };

  group('which lines the payload calls for', () {
    test('installed with no attempt: the provenance line only', () {
      final p = catalogProvenanceOf(
        CatalogInfoVm.fromMap(installedPayload(attempt: null)),
        now: DateTime(2025, 12, 7, 8),
      );
      expect(p.provenanceKey, kCatalogProvenanceInstalled);
      expect(p.failureKey, '');
      expect(p.retryKey, '');
      expect(p.count, 6002);
      expect(p.installedAt, fetchedLocal);
    });

    test('installed after a successful check: still no failure, no retry', () {
      final p = catalogProvenanceOf(
        CatalogInfoVm.fromMap(installedPayload()),
        now: DateTime(2025, 12, 7, 8),
      );
      expect(p.provenanceKey, kCatalogProvenanceInstalled);
      expect(p.failureKey, '');
      expect(p.retryKey, '');
    });

    test('installed after a failed check: failure sentence then a retry date', () {
      final p = catalogProvenanceOf(
        CatalogInfoVm.fromMap(installedPayload(attempt: failedPayload(retryInDays: 2))),
        now: DateTime(2025, 12, 7, 8),
      );
      expect(p.provenanceKey, kCatalogProvenanceInstalled);
      expect(p.failureKey, kCatalogUpdateFailedInstalled);
      expect(p.retryKey, kCatalogRetryOnDate);
      // Today plus the days the host reported.
      expect(p.retryDate, DateTime(2025, 12, 9));
    });

    test('bundled with no attempt: names only, no failure', () {
      final p = catalogProvenanceOf(
        CatalogInfoVm.fromMap(bundledPayload()),
        now: DateTime(2025, 12, 7, 8),
      );
      expect(p.provenanceKey, kCatalogProvenanceBundled);
      expect(p.failureKey, '');
      expect(p.retryKey, '');
      expect(p.count, 6002);
      expect(p.installedAt, isNull);
    });

    test('bundled after a failed download: the names-only failure sentence and tomorrow', () {
      final p = catalogProvenanceOf(
        CatalogInfoVm.fromMap(bundledPayload(attempt: failedPayload(retryInDays: 1))),
        now: DateTime(2025, 12, 7, 8),
      );
      expect(p.provenanceKey, kCatalogProvenanceBundled);
      expect(p.failureKey, kCatalogUpdateFailedBundled);
      expect(p.retryKey, kCatalogRetryTomorrow);
      expect(p.retryDate, isNull);
    });

    test('inUse none says nothing at all', () {
      final p = catalogProvenanceOf(
        const CatalogInfoVm(inUse: CatalogInUse.none),
        now: DateTime(2025, 12, 7, 8),
      );
      expect(p.isEmpty, isTrue);
      expect(p.failureKey, '');
      expect(p.retryKey, '');
    });

    test('an inUse this build does not know says nothing', () {
      final p = catalogProvenanceOf(
        CatalogInfoVm.fromMap(const <String, dynamic>{'inUse': 'archived', 'identities': 9}),
        now: DateTime(2025, 12, 7, 8),
      );
      expect(p.isEmpty, isTrue);
    });

    test('a count the host did not send is never invented', () {
      final bundled = catalogProvenanceOf(
        CatalogInfoVm.fromMap(bundledPayload(bundledIdentities: null)),
        now: DateTime(2025, 12, 7, 8),
      );
      expect(bundled.isEmpty, isTrue,
          reason: 'bundled with no bundledIdentities has no count to state');
      final installed = catalogProvenanceOf(
        CatalogInfoVm.fromMap(installedPayload(identities: null)),
        now: DateTime(2025, 12, 7, 8),
      );
      expect(installed.isEmpty, isTrue);
    });

    test('an installed copy with no fetchedAt has no date to name, so no line', () {
      final map = installedPayload()..['fetchedAt'] = null;
      final p = catalogProvenanceOf(CatalogInfoVm.fromMap(map), now: DateTime(2025, 12, 7, 8));
      expect(p.isEmpty, isTrue);
    });

    test('the count comes from the field for the catalog in use, not from the other one', () {
      // The two counts differ on purpose: swapping the source changes the answer.
      final installed = catalogProvenanceOf(
        CatalogInfoVm.fromMap(installedPayload(identities: 6002, bundledIdentities: 42)),
        now: DateTime(2025, 12, 7, 8),
      );
      expect(installed.count, 6002);
      // A payload with the two counts disagreeing, which the host would not
      // normally send: it exists to prove which field the card reads.
      final bundled = catalogProvenanceOf(
        CatalogInfoVm.fromMap(
            bundledPayload(identities: 6002, bundledIdentities: 42)),
        now: DateTime(2025, 12, 7, 8),
      );
      expect(bundled.count, 42);
    });

    test('a failed check with no retryInDays keeps the failure and drops the retry', () {
      final p = catalogProvenanceOf(
        CatalogInfoVm.fromMap(bundledPayload(attempt: failedPayload(retryInDays: null))),
        now: DateTime(2025, 12, 7, 8),
      );
      expect(p.failureKey, kCatalogUpdateFailedBundled);
      expect(p.retryKey, '');
    });

    test('a retryInDays of zero or less is not a promise this card makes', () {
      for (final days in <int>[0, -1]) {
        final p = catalogProvenanceOf(
          CatalogInfoVm.fromMap(bundledPayload(attempt: failedPayload(retryInDays: days))),
          now: DateTime(2025, 12, 7, 8),
        );
        expect(p.retryKey, '', reason: 'retryInDays $days');
      }
    });

    test('seven days is still a date, not a number of days', () {
      final p = catalogProvenanceOf(
        CatalogInfoVm.fromMap(bundledPayload(attempt: failedPayload(retryInDays: 7))),
        now: DateTime(2025, 12, 7, 23, 30),
      );
      expect(p.retryKey, kCatalogRetryOnDate);
      expect(p.retryDate, DateTime(2025, 12, 14));
    });

    test('the retry date is computed from now, so a night passing moves it', () {
      final info = CatalogInfoVm.fromMap(bundledPayload(attempt: failedPayload(retryInDays: 2)));
      expect(catalogProvenanceOf(info, now: DateTime(2025, 12, 7, 23, 59)).retryDate,
          DateTime(2025, 12, 9));
      expect(catalogProvenanceOf(info, now: DateTime(2025, 12, 8, 0, 1)).retryDate,
          DateTime(2025, 12, 10),
          reason: 'an app left open past midnight must not keep saying yesterday');
    });
  });

  group('the words the payload is turned into', () {
    test('counts are grouped and stay Western in both languages', () {
      expect(formatCatalogCount(6002), '6,002');
      expect(formatCatalogCount(999), '999');
      expect(formatCatalogCount(0), '0');
    });

    test('dates read 6 Dec 2025 and 6 ديسمبر 2025', () {
      expect(formatCatalogDate(DateTime(2025, 12, 6), arabic: false), '6 Dec 2025');
      expect(formatCatalogDate(DateTime(2025, 12, 6), arabic: true), '6 ديسمبر 2025');
    });

    test('a UTC instant is read in local time', () {
      final vm = CatalogInfoVm.fromMap(installedPayload());
      expect(vm.fetchedAt!.isUtc, isTrue);
      final p = catalogProvenanceOf(vm, now: DateTime(2025, 12, 7, 8));
      expect(p.installedAt, DateTime.parse(fetchedAt).toLocal());
    });
  });

  group('the card on screen', () {
    Widget host(Widget child, Locale locale) => MaterialApp(
          locale: locale,
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          home: Scaffold(body: child),
        );

    Future<TolbaBridge> pumpCard(
      WidgetTester tester,
      Object? Function() payload, {
      Locale locale = const Locale('en'),
      bool throwing = false,
    }) async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getCatalogInfo') {
          if (throwing) throw PlatformException(code: 'BOOM');
          return payload();
        }
        return null;
      });
      final bridge = TolbaBridge();
      await tester.pumpWidget(host(CatalogProvenanceCard(bridge: bridge), locale));
      await tester.pumpAndSettle();
      return bridge;
    }

    testWidgets('installed: one sentence with the count and the day it landed',
        (tester) async {
      await pumpCard(tester, () => installedPayload());
      expect(
        find.text('Catalog: 6,002 models, downloaded '
            '${formatCatalogDate(fetchedLocal, arabic: false)}'),
        findsOneWidget,
      );
      expect(find.byKey(const Key('catalog-failure-line')), findsNothing);
      expect(find.byKey(const Key('catalog-retry-line')), findsNothing);
    });

    testWidgets('a failed download on the bundled copy: three lines, in order',
        (tester) async {
      await pumpCard(tester,
          () => bundledPayload(attempt: failedPayload(retryInDays: 1)));
      expect(find.text('Catalog: 6,002 models that came with the app, names only'),
          findsOneWidget);
      expect(
        find.text('Could not download the catalog. This phone is using the copy '
            'that came with the app: 6,002 models, names only, no specifications.'),
        findsOneWidget,
      );
      expect(find.text('The app will try again tomorrow.'), findsOneWidget);

      final y = <String, double>{};
      for (final key in <String>[
        'catalog-provenance-line',
        'catalog-failure-line',
        'catalog-retry-line',
      ]) {
        y[key] = tester.getTopLeft(find.byKey(Key(key))).dy;
      }
      expect(y['catalog-provenance-line']! < y['catalog-failure-line']!, isTrue,
          reason: 'the sentence about what he has comes first');
      expect(y['catalog-failure-line']! < y['catalog-retry-line']!, isTrue,
          reason: 'the promise about a retry comes last');
    });

    testWidgets('a retry further out names the day, not a number of days',
        (tester) async {
      final before = DateTime.now();
      await pumpCard(tester, () => bundledPayload(attempt: failedPayload(retryInDays: 3)));
      final expectedDay = DateTime(before.year, before.month, before.day + 3);
      expect(
        find.text('The app will try again on '
            '${formatCatalogDate(expectedDay, arabic: false)}.'),
        findsOneWidget,
      );
    });

    testWidgets('inUse none renders nothing, not a sentence with a blank count',
        (tester) async {
      await pumpCard(tester, () => const <String, dynamic>{'inUse': 'none'});
      expect(find.byKey(const Key('catalog-provenance')), findsNothing);
    });

    testWidgets('a host that cannot answer renders nothing and throws nothing',
        (tester) async {
      await pumpCard(tester, () => null);
      expect(find.byKey(const Key('catalog-provenance')), findsNothing);
      expect(tester.takeException(), isNull);
    });

    testWidgets('a host that throws renders nothing and throws nothing',
        (tester) async {
      await pumpCard(tester, () => null, throwing: true);
      expect(find.byKey(const Key('catalog-provenance')), findsNothing);
      expect(tester.takeException(), isNull);
    });

    testWidgets('Arabic: the sentence comes from the Arabic arb, with Western digits',
        (tester) async {
      final ar = await AppLocalizations.delegate.load(const Locale('ar'));
      await pumpCard(tester, () => bundledPayload(), locale: const Locale('ar'));
      expect(
        find.text(ar.catalogProvenanceBundled(
          '6,002',
        )),
        findsOneWidget,
      );
      // The bundled sentence takes no date, so the only number on screen is the count.
      expect(find.textContaining('6,002'), findsOneWidget);
    });

    testWidgets('a catalog_refresh event re-reads the facts instead of trusting it',
        (tester) async {
      var current = bundledPayload();
      final bridge = await pumpCard(tester, () => current);
      expect(find.text('Catalog: 6,002 models that came with the app, names only'),
          findsOneWidget);

      // The event itself carries no numbers; the host now answers differently.
      current = installedPayload();
      bridge.catalogRefreshTick.value++;
      await tester.pumpAndSettle();

      expect(
        find.text('Catalog: 6,002 models, downloaded '
            '${formatCatalogDate(fetchedLocal, arabic: false)}'),
        findsOneWidget,
      );
      expect(find.text('Catalog: 6,002 models that came with the app, names only'),
          findsNothing,
          reason: 'the old sentence must not survive the refresh');
    });

    testWidgets('a refresh that fails to read clears the old numbers rather than keeping them',
        (tester) async {
      Map<String, dynamic>? current = bundledPayload();
      final bridge = await pumpCard(tester, () => current);
      expect(find.byKey(const Key('catalog-provenance')), findsOneWidget);

      current = null;
      bridge.catalogRefreshTick.value++;
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('catalog-provenance')), findsNothing);
    });
  });
}
