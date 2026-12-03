import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/tls_pin_status.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/tls_pin_card.dart';

/// The assertion this file exists for: the card that sits under a Print-Job
/// refusal either shows the fingerprint it is talking about, or it shows nothing
/// at all. It must never render as a half card with no fingerprint under a
/// sentence that talks about one, and it must never offer to trust a certificate
/// the printer has not presented.

Future<Map<String, dynamic>?> _loadNothing() async => null;

Future<Map<String, dynamic>?> _trustNothing(String fingerprint) async => null;

Widget _host(Widget child) => MaterialApp(
      home: Scaffold(
        body: SingleChildScrollView(child: child),
      ),
    );

void main() {
  testWidgets('a presented fingerprint is shown with the trust control',
      (tester) async {
    await tester.pumpWidget(_host(TlsPinCard(
      load: _loadNothing,
      trust: _trustNothing,
      clear: _loadNothing,
      initialStatus: const TlsPinStatusVm(
        state: TlsPinState.notPinned,
        host: '10.0.0.5',
        port: 631,
        presentedFingerprint: 'AA:BB:CC:DD',
      ),
    )));
    await tester.pumpAndSettle();

    // The fingerprint the refusal is about, on the same screen as the refusal.
    expect(find.text('AA:BB:CC:DD'), findsOneWidget);
    expect(find.byKey(const ValueKey('tls-review')), findsOneWidget);
    // Nothing is trusted yet, so nothing offers to remove a trust.
    expect(find.byKey(const ValueKey('tls-remove')), findsNothing);
  });

  testWidgets('no status means no card at all, never an empty one',
      (tester) async {
    await tester.pumpWidget(_host(TlsPinCard(
      load: _loadNothing,
      trust: _trustNothing,
      clear: _loadNothing,
    )));
    await tester.pumpAndSettle();

    expect(find.byType(Card), findsNothing);
  });

  testWidgets('a stored pin with no handshake since is not a match',
      (tester) async {
    await tester.pumpWidget(_host(TlsPinCard(
      load: _loadNothing,
      trust: _trustNothing,
      clear: _loadNothing,
      initialStatus: const TlsPinStatusVm(
        state: TlsPinState.pinnedNotSeen,
        pinnedFingerprint: 'AA:BB:CC:DD',
      ),
    )));
    await tester.pumpAndSettle();

    // No certificate has been seen, so there is nothing to review and the
    // stored pin is the only thing on offer - and only to remove.
    expect(find.byKey(const ValueKey('tls-review')), findsNothing);
    expect(find.byKey(const ValueKey('tls-remove')), findsOneWidget);
  });
}
