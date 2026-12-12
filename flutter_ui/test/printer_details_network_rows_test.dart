import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/pump_printer_details.dart';

/// 51.106: the details screen draws the printer's network from the host's own record, in the reader's language.
///
/// The address and the protocol used to be two loose chips, and the connection a sentence built on the screen; the row
/// list the model carried was built in Dart with English labels and drawn nowhere. Now there is one section: every fact
/// the host recorded is a row, worded here, and a fact it recorded nothing for says so instead of disappearing - a
/// section that dropped the empty lines would read as a printer with no network at all.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  Future<void> pump(WidgetTester t, {Locale? locale, Map<String, Object?> printer = const {}}) async {
    t.view.physicalSize = const Size(900, 2600);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await pumpPrinterDetails(
      t,
      locale: locale,
      answers: {
        'getBootstrap': (_) => <String, Object?>{
              'printers': [
                {
                  'id': 'p1',
                  'displayName': 'Test printer',
                  'ipAddress': '192.168.1.50',
                  'connectionKind': 'network',
                  'primaryProtocol': 'IPP',
                  'lastSeenText': '1765549200000',
                  ...printer,
                }
              ],
            },
      },
    );
    await t.pumpAndSettle();
  }

  testWidgets('the network section draws the host facts in English', (t) async {
    await pump(t);
    expect(find.byKey(const Key('printer-network-section')), findsOneWidget);
    expect(find.text('Network'), findsOneWidget);
    expect(find.text('Address'), findsOneWidget);
    expect(find.text('192.168.1.50'), findsWidgets);
    expect(find.text('Protocol'), findsOneWidget);
    expect(find.text('IPP'), findsWidgets);
    expect(find.text('Connection'), findsOneWidget);
    expect(find.text('Not reported'), findsNothing);
  });

  testWidgets('the same rows are worded in Arabic on an Arabic screen', (t) async {
    await pump(t, locale: const Locale('ar'));
    expect(find.text('الشبكة'), findsOneWidget);
    expect(find.text('العنوان'), findsOneWidget);
    expect(find.text('البروتوكول'), findsOneWidget);
    // The host's values are evidence and are not translated.
    expect(find.text('192.168.1.50'), findsWidgets);
  });

  testWidgets('a fact the host did not record says so instead of vanishing', (t) async {
    await pump(t, printer: {'primaryProtocol': '', 'lastSeenText': ''});
    expect(find.byKey(const Key('printer-network-section')), findsOneWidget);
    // The line stays and says what it does not know, per field: a section that dropped the empty rows would read as a
    // printer with no network at all.
    final protocol = find.byKey(const ValueKey('printer-network-network.protocol'));
    expect(protocol, findsOneWidget);
    expect(find.descendant(of: protocol, matching: find.text('Protocol')), findsOneWidget);
    expect(find.descendant(of: protocol, matching: find.text('Not reported')), findsOneWidget);
    final lastSeen = find.byKey(const ValueKey('printer-network-network.lastSeen'));
    expect(find.descendant(of: lastSeen, matching: find.text('Not reported')), findsOneWidget);
  });
}
