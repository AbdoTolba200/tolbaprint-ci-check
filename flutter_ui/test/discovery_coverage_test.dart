import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/discovery_coverage.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';

/// Discovery empty states: a swept network, a partial sweep, no attempt and a
/// refused range are four different facts, and the screen must not present any
/// of them as a clean "no printers on your network". Every number and range
/// comes from the host's `coverage`; nothing is computed or reformatted here.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  DiscoveryCoverageVm? cov(Map<String, dynamic> m) => DiscoveryCoverageVm.fromMap(m);

  group('the coverage map', () {
    test('absent, malformed or unknown kinds claim nothing', () {
      expect(DiscoveryCoverageVm.fromMap(null), isNull);
      expect(DiscoveryCoverageVm.fromMap('full'), isNull);
      expect(cov({'kind': 'sideways'}), isNull);
      expect(cov({}), isNull);
    });

    test('fields are kept as the host sent them', () {
      final c = cov({
        'kind': 'partial',
        'sweptPrefix': '10.0.2.1-254',
        'sweptHosts': 254,
        'networkPrefixLength': 16,
        'source': 'derived',
        'truncated': false,
      })!;
      expect(c.sweptPrefix, '10.0.2.1-254');
      expect(c.sweptHosts, 254);
      expect(c.networkPrefixLength, 16);
      expect(c.source, 'derived');
    });

    test('treatment: the host kind and family decide', () {
      expect(cov({'kind': 'full'})!.treatment, DiscoveryEmptyTreatment.swept);
      expect(cov({'kind': 'partial'})!.treatment, DiscoveryEmptyTreatment.partial);
      expect(cov({'kind': 'full', 'truncated': true})!.treatment, DiscoveryEmptyTreatment.partial);
      expect(cov({'kind': 'none', 'reasonFamily': 'unavailable'})!.treatment,
          DiscoveryEmptyTreatment.unavailable);
      expect(cov({'kind': 'none', 'reasonFamily': 'refused', 'reason': 'whatever'})!.treatment,
          DiscoveryEmptyTreatment.refused);
    });

    test('none with no or unknown family is "no attempt was made", never an empty result', () {
      expect(cov({'kind': 'none'})!.treatment, DiscoveryEmptyTreatment.unavailable);
      expect(cov({'kind': 'none', 'reasonFamily': 'new-family', 'reason': 'x'})!.treatment,
          DiscoveryEmptyTreatment.unavailable);
    });

    test('the reason code never decides the family', () {
      expect(cov({'kind': 'none', 'reasonFamily': 'unavailable', 'reason': 'range_inverted'})!.treatment,
          DiscoveryEmptyTreatment.unavailable);
    });
  });

  group('the wording (read through the generated lookup)', () {
    final ar = lookupAppLocalizations(const Locale('ar'));
    final en = lookupAppLocalizations(const Locale('en'));
    DiscoveryCoverageText say(AppLocalizations l, Map<String, dynamic> m) =>
        DiscoveryCoverageText.of(l, cov(m)!);
    String all(DiscoveryCoverageText t) => '${t.title} | ${t.message} | ${t.source ?? ''}';
    final digits = RegExp(r'[0-9٠-٩]');

    test('full: says what was searched, with the host range and count, and nothing else', () {
      final t = say(ar, {'kind': 'full', 'sweptPrefix': '10.0.2.1-254', 'sweptHosts': 254});
      expect(t.title, ar.discoveryCovSweptTitle);
      expect(t.message, ar.discoveryCovSweptBody(
          '${ar.discoveryCovHosts('254')}${ar.discoveryCovJoin}${ar.discoveryCovRange(isolateValue('10.0.2.1-254'))}'));
    });

    test('full without numbers does not invent any', () {
      final t = say(ar, {'kind': 'full'});
      expect(t.message, ar.discoveryCovSweptBodyBare);
      expect(digits.hasMatch(all(t)), isFalse);
    });

    test('partial: count and range from the host, prefix length only when sent', () {
      final covered =
          '${en.discoveryCovHosts('254')}${en.discoveryCovJoin}${en.discoveryCovRange(isolateValue('10.0.2.1-254'))}';
      final withLen = say(en, {
        'kind': 'partial', 'sweptPrefix': '10.0.2.1-254', 'sweptHosts': 254, 'networkPrefixLength': 16});
      expect(withLen.message, startsWith(en.discoveryCovPartialOnlyOf(covered, '16')));
      expect(withLen.message, endsWith(en.discoveryCovPartialRest));
      final without = say(en, {'kind': 'partial', 'sweptPrefix': '10.0.2.1-254', 'sweptHosts': 254});
      expect(without.message, startsWith(en.discoveryCovPartialOnly(covered)));
      expect(without.message, isNot(contains('/16')));
    });

    test('partial with no numbers says it was not reported', () {
      final t = say(ar, {'kind': 'partial'});
      expect(t.message, startsWith(ar.discoveryCovPartialUnreported));
      expect(digits.hasMatch(all(t)), isFalse);
    });

    test('truncated is partial even when the kind is full, and says the time ran out', () {
      final t = say(en, {'kind': 'full', 'truncated': true, 'sweptHosts': 120, 'sweptPrefix': '10.0.2.1-254'});
      expect(t.title, en.discoveryCovPartialTitle);
      expect(t.message, contains(en.discoveryCovPartialTimeout));
      expect(t.message, contains('120'));
    });

    test('the source line follows the host source, and is absent when not sent', () {
      expect(say(ar, {'kind': 'full', 'source': 'override'}).source, ar.discoveryCovSrcOverride);
      expect(say(ar, {'kind': 'full', 'source': 'stored'}).source, ar.discoveryCovSrcStored);
      expect(say(ar, {'kind': 'full', 'source': 'derived'}).source, ar.discoveryCovSrcDerived);
      expect(say(ar, {'kind': 'full'}).source, isNull);
    });

    test('the two none families read differently', () {
      final u = say(ar, {'kind': 'none', 'reasonFamily': 'unavailable'});
      final r = say(ar, {'kind': 'none', 'reasonFamily': 'refused', 'sweptPrefix': '10.0.2.1-900'});
      expect(u.title, ar.discoveryCovUnavailTitle);
      expect(r.title, ar.discoveryCovRefusedTitle);
      expect(r.message, ar.discoveryCovRefusedBody(isolateValue('10.0.2.1-900')));
      expect(u.title, isNot(r.title));
      for (final t in [u, r]) {
        expect(t.title, isNot(ar.discoveryCovSweptTitle));
      }
    });

    test('the four treatments have four different titles and icons', () {
      final titles = {
        ar.discoveryCovSweptTitle, ar.discoveryCovPartialTitle,
        ar.discoveryCovUnavailTitle, ar.discoveryCovRefusedTitle};
      expect(titles.length, 4);
      expect(DiscoveryEmptyTreatment.values.map(discoveryTreatmentIcon).toSet().length, 4);
    });

    test('no arb value carries a literal digit', () {
      for (final l in [ar, en]) {
        for (final v in [
          l.discoveryCovSweptTitle, l.discoveryCovSweptBodyBare, l.discoveryCovPartialTitle,
          l.discoveryCovPartialUnreported, l.discoveryCovPartialTimeout, l.discoveryCovPartialRest,
          l.discoveryCovUnavailBody, l.discoveryCovRefusedBodyBare]) {
          expect(digits.hasMatch(v), isFalse, reason: v);
        }
      }
    });
  });

  Future<TolbaBridge> boot(Map<String, dynamic>? coverage) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': const [],
          'jobs': const [],
          'settings': const {},
          'discovery': {'phase': 'idle', if (coverage != null) 'coverage': coverage},
        };
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  /// The bridge owns a periodic polling timer (started by bootstrap and by startDiscovery). It is stopped here,
  /// inside the test body, after the screen is unmounted. addTearDown is not enough: Flutter 3.47.7 (CI) checks
  /// for pending timers BEFORE it runs addTearDown callbacks, Flutter 3.50.1 (a newer sandbox) after, so a test that
  /// only disposes in addTearDown passes on one and fails on the other. Disposing here is what the other bridge
  /// tests in this folder do. A timer that outlives dispose() would still fail the test.
  Future<void> withBridge(WidgetTester t, Map<String, dynamic>? coverage,
      Future<void> Function(TolbaBridge b) body) async {
    final b = await boot(coverage);
    try {
      await body(b);
    } finally {
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  }

  final arL = lookupAppLocalizations(const Locale('ar'));

  Future<void> show(WidgetTester t, TolbaBridge b) async {
    t.view.physicalSize = const Size(800, 2400);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: DiscoveryResultsScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();
  }

  testWidgets('no coverage from the host: the old wording stays', (t) => withBridge(t, null, (b) async {
    expect(b.discovery.coverage, isNull);
    await show(t, b);
    expect(find.byKey(const Key('discovery-empty')), findsOneWidget);
    expect(find.byKey(const Key('discovery-coverage-partial')), findsNothing);
    expect(find.byKey(const Key('discovery-coverage-unavailable')), findsNothing);
    expect(find.text(arL.discoveryCovPartialTitle), findsNothing);
  }));

  testWidgets('partial: a warning banner with the count, not a clean "none found"', (t) => withBridge(t, {'kind': 'partial', 'sweptPrefix': '10.0.2.1-254', 'sweptHosts': 254, 'networkPrefixLength': 16}, (b) async {
    await show(t, b);
    expect(find.byKey(const Key('discovery-coverage-partial')), findsOneWidget);
    expect(find.text(arL.discoveryCovPartialTitle), findsOneWidget);
    expect(find.textContaining('10.0.2.1-254'), findsOneWidget);
    expect(find.text(arL.discoveryCovSweptTitle), findsNothing);
  }));

  testWidgets('no attempt: its own title and banner, no "no printers" line', (t) => withBridge(t, {'kind': 'none', 'reasonFamily': 'unavailable'}, (b) async {
    await show(t, b);
    expect(find.byKey(const Key('discovery-coverage-unavailable')), findsOneWidget);
    expect(find.text(arL.discoveryCovUnavailTitle), findsOneWidget);
  }));

  testWidgets('refused range: its own critical banner', (t) => withBridge(t, {'kind': 'none', 'reasonFamily': 'refused', 'sweptPrefix': '10.0.2.1-900', 'source': 'stored'}, (b) async {
    await show(t, b);
    expect(find.byKey(const Key('discovery-coverage-refused')), findsOneWidget);
    expect(find.byKey(const Key('discovery-coverage-source')), findsOneWidget);
    expect(find.text(arL.discoveryCovRefusedTitle), findsOneWidget);
  }));

  testWidgets('full: says what was searched, with no banner', (t) => withBridge(t, {'kind': 'full', 'sweptPrefix': '10.0.2.1-254', 'sweptHosts': 254}, (b) async {
    await show(t, b);
    expect(find.text(arL.discoveryCovSweptTitle), findsOneWidget);
    expect(find.byKey(const Key('discovery-coverage-swept')), findsNothing);
    expect(find.textContaining('10.0.2.1-254'), findsOneWidget);
  }));

  // The data path: the app does not read bootstrap once. A scan replaces the
  // view model with a "scanning" one (no coverage), then startDiscovery ends
  // with a refresh that reads getDiscoveryState. The coverage must survive that
  // round trip and reach the screen.
  testWidgets('scan then refresh: coverage from getDiscoveryState reaches the screen', (t) async {
    final calls = <String>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      switch (call.method) {
        case 'getPrinters':
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return {
            'phase': 'idle',
            'coverage': {
              'kind': 'partial',
              'sweptPrefix': '10.0.2.1-254',
              'sweptHosts': 254,
              'networkPrefixLength': 16,
            },
          };
        default:
          return null;
      }
    });
    final b = TolbaBridge();
    try {
      expect(b.discovery.coverage, isNull);
      await b.startDiscovery();
      expect(calls, contains('startDiscovery'));
      expect(calls, contains('getDiscoveryState'));
      expect(b.discovery.coverage, isNotNull);
      expect(b.discovery.coverage!.sweptHosts, 254);
      await show(t, b);
      expect(find.byKey(const Key('discovery-coverage-partial')), findsOneWidget);
      expect(find.textContaining('10.0.2.1-254'), findsOneWidget);
    } finally {
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  });
}
