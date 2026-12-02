import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/tls_pin_status.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/tls_pin_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/tls_pin_strings.dart';

Map<String, dynamic> _st(String state, {String pinned = '', String presented = ''}) => {
      'ok': true,
      'available': true,
      'host': '192.168.1.20',
      'port': 443,
      'state': state,
      'pinnedFingerprint': pinned,
      'presentedFingerprint': presented,
    };

void main() {
  test('fromMap maps every state and hides unusable answers', () {
    expect(TlsPinStatusVm.fromMap(_st('NO_CERT_SEEN'))!.state, TlsPinState.noCertSeen);
    expect(TlsPinStatusVm.fromMap(_st('NOT_PINNED', presented: 'AA'))!.state, TlsPinState.notPinned);
    expect(TlsPinStatusVm.fromMap(_st('PINNED_MATCH', pinned: 'AA'))!.state, TlsPinState.pinnedMatch);
    expect(TlsPinStatusVm.fromMap(_st('PINNED_NOT_SEEN', pinned: 'AA'))!.state, TlsPinState.pinnedNotSeen);
    expect(TlsPinStatusVm.fromMap(_st('PINNED_CHANGED', pinned: 'AA', presented: 'BB'))!.state, TlsPinState.pinnedChanged);
    expect(TlsPinStatusVm.fromMap(_st('NO_ENDPOINT')), isNull);
    expect(TlsPinStatusVm.fromMap(_st('WHAT')), isNull);
    expect(TlsPinStatusVm.fromMap({'ok': false, 'error': 'PRINTER_NOT_FOUND'}), isNull);
    expect(TlsPinStatusVm.fromMap({'ok': true, 'available': false, 'state': 'NO_ENDPOINT'}), isNull);
    expect(TlsPinStatusVm.fromMap(null), isNull);
  });

  test('strings in both languages; raw error codes never shown', () {
    for (final k in tlsPinStringKeys) {
      expect(tlsPinText('ar', k).isNotEmpty && tlsPinText('en', k).isNotEmpty, isTrue, reason: k);
    }
    expect(tlsPinErrorText('en', 'NOT_PRESENTED_NOW'), contains('not presenting a certificate'));
    expect(tlsPinErrorText('en', 'INVALID_FINGERPRINT'), contains('not a valid SHA-256'));
    expect(tlsPinErrorText('en', 'CERT_CHANGED_SINCE_SHOWN'), contains('different certificate now'));
    expect(tlsPinErrorText('en', 'FINGERPRINT_REQUIRED'), contains('No fingerprint was selected'));
    expect(tlsPinErrorText('en', 'STORE_UNAVAILABLE'), contains('could not be saved'));
    for (final code in [
      'NOT_PRESENTED_NOW',
      'INVALID_FINGERPRINT',
      'CERT_CHANGED_SINCE_SHOWN',
      'FINGERPRINT_REQUIRED',
      'STORE_UNAVAILABLE',
      'BOOM',
    ]) {
      expect(tlsPinErrorText('en', code), isNot(contains(code)));
    }
  });

  Future<void> pump(WidgetTester tester, Map<String, dynamic>? status,
      {required List<String> calls,
      String lang = 'en',
      Map<String, dynamic> trustResult = const {'ok': true},
      Future<Map<String, dynamic>?> Function()? load}) async {
    await tester.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: SingleChildScrollView(
          child: TlsPinCard(
            load: load ?? () async => status,
            trust: (fingerprint) async {
              calls.add('trust:$fingerprint');
              return trustResult;
            },
            clear: () async {
              calls.add('clear');
              return {'ok': true};
            },
          ),
        ),
      ),
    ));
    await tester.pumpAndSettle();
  }

  testWidgets('no certificate seen: explains HTTPS attempt, no trust button', (tester) async {
    final calls = <String>[];
    await pump(tester, _st('NO_CERT_SEEN'), calls: calls);
    expect(find.textContaining('only after the app has tried an HTTPS'), findsOneWidget);
    expect(find.byKey(const ValueKey('tls-review')), findsNothing);
  });

  testWidgets('not pinned: trust only after confirming in the dialog; cancel trusts nothing', (tester) async {
    final calls = <String>[];
    await pump(tester, _st('NOT_PINNED', presented: 'AB:CD:EF'), calls: calls);
    expect(calls, isEmpty); // never auto-trusts
    await tester.tap(find.byKey(const ValueKey('tls-review')));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('tls-trust-dialog')), findsOneWidget);
    expect(find.text('AB:CD:EF'), findsWidgets);
    await tester.tap(find.byKey(const ValueKey('tls-cancel')));
    await tester.pumpAndSettle();
    expect(calls, isEmpty);
    await tester.tap(find.byKey(const ValueKey('tls-review')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('tls-trust-confirm')));
    await tester.pumpAndSettle();
    expect(calls, ['trust:AB:CD:EF']);
  });

  testWidgets('changed certificate shows a loud critical banner and both fingerprints', (tester) async {
    final calls = <String>[];
    await pump(tester, _st('PINNED_CHANGED', pinned: 'AA:AA', presented: 'BB:BB'), calls: calls);
    expect(find.byKey(const ValueKey('tls-changed-banner')), findsOneWidget);
    expect(find.text('AA:AA'), findsOneWidget);
    expect(find.text('BB:BB'), findsOneWidget);
    expect(find.text('Review the new certificate'), findsOneWidget);
    expect(calls, isEmpty);
  });

  testWidgets('pinned match: remove asks for confirmation first', (tester) async {
    final calls = <String>[];
    await pump(tester, _st('PINNED_MATCH', pinned: 'AA:AA'), calls: calls);
    expect(find.textContaining('Trusted:'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('tls-remove')));
    await tester.pumpAndSettle();
    expect(calls, isEmpty);
    await tester.tap(find.byKey(const ValueKey('tls-remove-confirm')));
    await tester.pumpAndSettle();
    expect(calls, ['clear']);
  });

  testWidgets('hidden when the host cannot report a state', (tester) async {
    await pump(tester, null, calls: <String>[]);
    expect(find.byKey(const ValueKey('tls-pin-card')), findsNothing);
  });

  testWidgets('Arabic renders', (tester) async {
    await pump(tester, _st('NO_CERT_SEEN'), calls: <String>[], lang: 'ar');
    expect(find.text('شهادة الأمان (TLS) للطابعة'), findsOneWidget);
  });

  testWidgets('a stored pin with no certificate seen is its own state, never a match', (tester) async {
    final calls = <String>[];
    await pump(tester, _st('PINNED_NOT_SEEN', pinned: 'AA:AA'), calls: calls);
    expect(find.textContaining('nothing has been checked yet'), findsOneWidget);
    expect(find.textContaining('Trusted:'), findsNothing);
    expect(find.byKey(const ValueKey('tls-review')), findsNothing);
    expect(find.text('AA:AA'), findsOneWidget);
    // Removing the stale pin is still allowed.
    expect(find.byKey(const ValueKey('tls-remove')), findsOneWidget);
    expect(calls, isEmpty);
  });

  testWidgets('the fingerprint shown in the dialog is the one trusted', (tester) async {
    final calls = <String>[];
    await pump(tester, _st('NOT_PINNED', presented: 'AA:BB:CC'), calls: calls);
    await tester.tap(find.byKey(const ValueKey('tls-review')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('tls-trust-confirm')));
    await tester.pumpAndSettle();
    expect(calls, ['trust:AA:BB:CC']);
  });

  testWidgets('certificate changed between showing and confirming: the new one is shown again',
      (tester) async {
    final calls = <String>[];
    var loads = 0;
    await pump(
      tester,
      null,
      calls: calls,
      trustResult: const {'ok': false, 'error': 'CERT_CHANGED_SINCE_SHOWN'},
      load: () async {
        loads++;
        // The first look and the refresh after the refusal see different certificates.
        return loads == 1
            ? _st('NOT_PINNED', presented: 'AA:AA')
            : _st('NOT_PINNED', presented: 'BB:BB');
      },
    );
    await tester.tap(find.byKey(const ValueKey('tls-review')));
    await tester.pumpAndSettle();
    expect(find.text('AA:AA'), findsWidgets);
    await tester.tap(find.byKey(const ValueKey('tls-trust-confirm')));
    await tester.pumpAndSettle();
    // Nothing was pinned, and the dialog came back with the new certificate.
    expect(calls, ['trust:AA:AA']);
    expect(find.byKey(const ValueKey('tls-trust-dialog')), findsOneWidget);
    expect(find.text('BB:BB'), findsWidgets);
    expect(find.textContaining('changed while you were reviewing'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('tls-cancel')));
    await tester.pumpAndSettle();
    expect(calls, ['trust:AA:AA']);
  });

  testWidgets('a failed refresh after a changed-since-shown says it could not check, not that it changed',
      (tester) async {
    final calls = <String>[];
    var loads = 0;
    await pump(
      tester,
      null,
      calls: calls,
      trustResult: const {'ok': false, 'error': 'CERT_CHANGED_SINCE_SHOWN'},
      load: () async {
        loads++;
        // The certificate was shown, then the refresh failed: no status at all.
        return loads == 1 ? _st('NOT_PINNED', presented: 'AA:AA') : null;
      },
    );
    await tester.tap(find.byKey(const ValueKey('tls-review')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('tls-trust-confirm')));
    await tester.pumpAndSettle();
    expect(calls, ['trust:AA:AA']);
    // Nothing was claimed about a change, and the stale status is gone.
    expect(find.textContaining('Could not check'), findsOneWidget);
    expect(find.textContaining('different certificate now'), findsNothing);
    expect(find.byKey(const ValueKey('tls-trust-dialog')), findsNothing);
    expect(find.byKey(const ValueKey('tls-pin-card')), findsNothing);
  });
}
