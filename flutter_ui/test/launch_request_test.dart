import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/launch_request.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';

/// Spec 50.51 / row 50.56: every door the app publishes opens the app's one print flow.
///
/// The host reads the launch intent and sends one request; these tests drive the request each door
/// produces - the same payloads the host builds - and assert where the shell lands. What they are
/// guarding is that no door lands on a second screen: every print door has to arrive at the print
/// flow's own steps, and a name the shell does not have has to open nothing rather than a default.
void main() {
  /// What the host sends for each door, by its contract (FlutterUiBridgeContract / LaunchRequest.kt).
  LaunchRequestVm door(String name) {
    switch (name) {
      // App icon, share sheet, open-file: no request at all; the file or the shell's own landing decides.
      case 'icon':
        return LaunchRequestVm.fromMap(const <String, dynamic>{});
      // The Quick Settings tile, the home-screen widget and the "Quick Print" launcher shortcut all
      // send the one QUICK_PRINT action, which the host reads as the print flow's first step.
      case 'quickPrint':
        return LaunchRequestVm.fromMap(const <String, dynamic>{
          'section': 'printSource',
        });
      case 'printLastDocument':
        return LaunchRequestVm.fromMap(const <String, dynamic>{
          'section': 'printSource',
          'printLastDocument': true,
        });
      case 'scanShortcut':
        return LaunchRequestVm.fromMap(const <String, dynamic>{
          'section': 'scanCenter',
        });
      // tolbaprint://printer and an NFC tag: the host saves the printer and sends its id.
      case 'printerLink':
        return LaunchRequestVm.fromMap(const <String, dynamic>{
          'section': 'printSource',
          'printerId': 'printer-1',
        });
      default:
        throw ArgumentError('unknown door $name');
    }
  }

  test('every print door lands in the print flow, not on another screen', () {
    for (final String name in <String>[
      'quickPrint',
      'printLastDocument',
      'printerLink'
    ]) {
      for (final bool hasSource in <bool>[false, true]) {
        final AppSection? landing = landingSectionFor(
          request: door(name),
          hasSource: hasSource,
          printerKnown: true,
        );
        expect(
          landing,
          anyOf(AppSection.printSource, AppSection.printSetup),
          reason: '$name with hasSource=$hasSource must open the print flow',
        );
      }
    }
  });

  test('the tile, the widget and the quick-print shortcut ask for the flow\'s first step', () {
    final AppSection? landing = landingSectionFor(
      request: door('quickPrint'),
      hasSource: false,
      printerKnown: false,
    );
    expect(landing, AppSection.printSource);
  });

  test('print the last document opens the document step and asks for the action once', () {
    final LaunchRequestVm request = door('printLastDocument');
    expect(request.printLastDocument, isTrue);
    expect(
      landingSectionFor(
        request: request,
        hasSource: true,
        printerKnown: false,
      ),
      // The document step is where the last-document action lives; it is the same button the screen
      // shows, so a document that cannot be reopened reports its own failure there.
      AppSection.printSource,
    );
  });

  test('a printer the host saved opens the flow on that printer', () {
    final LaunchRequestVm request = door('printerLink');
    expect(request.printerId, 'printer-1');
    expect(
      landingSectionFor(
          request: request, hasSource: true, printerKnown: true),
      AppSection.printSetup,
    );
    expect(
      landingSectionFor(
          request: request, hasSource: false, printerKnown: true),
      AppSection.printSource,
    );
  });

  test('a printer the shell has not read yet still opens the flow', () {
    // The host saved it; the printer list catches up on the next tick. Landing nowhere would lose
    // the launch, and landing on the setup step would show a printer the shell cannot name.
    expect(
      landingSectionFor(
          request: door('printerLink'), hasSource: true, printerKnown: false),
      AppSection.printSource,
    );
  });

  test('the scan shortcut opens the scan centre', () {
    expect(
      landingSectionFor(
          request: door('scanShortcut'), hasSource: false, printerKnown: false),
      AppSection.scanCenter,
    );
  });

  test('a name the shell does not have opens nothing', () {
    expect(appSectionFromName('PRINT_SETUP'), isNull);
    expect(appSectionFromName('SCAN'), isNull);
    final LaunchRequestVm unknown = LaunchRequestVm.fromMap(
        const <String, dynamic>{'section': 'PRINT_SETUP'});
    expect(unknown.section, isNull);
    expect(unknown.asksForNothing, isTrue);
    expect(
      landingSectionFor(
          request: unknown, hasSource: false, printerKnown: false),
      isNull,
    );
  });

  test('an ordinary launch asks for nothing', () {
    expect(door('icon').asksForNothing, isTrue);
    expect(
      landingSectionFor(
          request: door('icon'), hasSource: false, printerKnown: false),
      isNull,
    );
  });

  // 51.61: the rule the shell asks before it decides a landing. A launch that names a printer the shell
  // has never read has to be answered by the host first; one that names nothing, or names a printer the
  // shell already holds, asks nothing.
  test('51.61: a launch refreshes only for a printer the shell has not read', () {
    expect(
      launchNeedsPrinterRefresh(printerId: 'p1', printerKnown: false),
      isTrue,
      reason: 'the quick-print door resolves its printer from the host store, so a printer saved since '
          'the shell bootstrapped is named by the launch and unknown here',
    );
    expect(
      launchNeedsPrinterRefresh(printerId: 'p1', printerKnown: true),
      isFalse,
      reason: 'a printer the shell already holds needs no round trip',
    );
    expect(
      launchNeedsPrinterRefresh(printerId: '', printerKnown: false),
      isFalse,
      reason: 'a door that names no printer has nothing to ask for',
    );
  });

  test('51.61: an unread printer must not land the launch on a screen the gate cannot answer for', () {
    // What the landing rule does with the snapshot, which is why the refresh has to come first: with the
    // printer unknown the flow opens on the document step, and nothing there can say which printer is
    // about to print. The refresh turns printerKnown true, and the same launch lands on the setup.
    final LaunchRequestVm door = LaunchRequestVm.fromMap(
        const <String, dynamic>{'section': 'printSource', 'printerId': 'p1'});
    expect(
      landingSectionFor(request: door, hasSource: true, printerKnown: false),
      AppSection.printSource,
    );
    expect(
      landingSectionFor(request: door, hasSource: true, printerKnown: true),
      AppSection.printSetup,
    );
  });
}
