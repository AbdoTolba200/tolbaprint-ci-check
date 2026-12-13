import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/release_words.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/secure_print_strings.dart';

/// Row 51.87, the Dart half: the host now says the hold with ONE field - `hold`: waiting, needsDecision or
/// refused, absent when the job is not held - and carries the cause in `message`. This pins what the confirm
/// screen does with each of the four answers, through the real screen, the real bridge and a mocked host.
///
/// What each state must look like, and what the screen must offer:
/// - no hold (the key is absent): the job prints once the send is accepted, the sentence says that, and Print
///   sends. Nothing is claimed about the printer that the host did not say.
/// - waiting: the sentence says the job waits at the printer, and the hold keyword the host listed travels with
///   the send (`holdUntil`), so what the card promises is what the job asks the printer for.
/// - needsDecision: the sentence names the field the job still needs, in the screen's language, and the screen
///   does not treat a missing field as a refusal - a job that needs a field has not been refused by anyone.
/// - refused: with a PIN typed, Print sends NOTHING - no secure-print call, no submit - and the screen says why.
///   This is the half the retired `secureRefused` boolean used to carry, and until now nothing in Dart asserted
///   it, so a refusal could have been ported to the new field as a no-op without a red test.
/// - needsDecision: the field is named, and Print still sends nothing while a PIN is typed - a job the host says
///   is not ready to be held must not print now unheld. The screen does not call that a refusal.
/// - unrecognized: a hold value this build cannot name is not "no hold". Print sends nothing and the screen says
///   it cannot verify the hold, without claiming the printer refused anything.
/// - waiting with a failed secure-print setup: nothing is submitted behind it, so no ordinary send goes out
///   after the hold the card promised failed to be set up.
/// - the hold request itself: every secure-print call carries holdRequested, so the host records the intent
///   against the trace it will judge and a hold it cannot honour is refused there, not only remembered here.
/// - a refused hold setup, including a code this build cannot name (the host rejects a new hold when its
///   registry is full): nothing is submitted behind it, and the raw token is never shown;
/// - a secure-print call that throws: same fact, nothing submitted;
/// - the trace: the job is submitted on the id the hold was registered on, so a hold only continues on the
///   trace it was set up for;
/// - an ordinary send after a refusal: it takes the person clearing the PIN - the app never switches a held
///   job to an ordinary one by itself - and then the host's not-held answer is what the screen shows.
/// - no release description at all with a PIN typed: the screen has no hold state to read, and it still does
///   not submit on its own authority - the submit follows a clean setSecurePrint on the same trace id, which
///   is where the host keeps the declared intent, and a refused setup submits nothing.
///
/// Mutation that turns it red: parse `hold` from the old `secureRefused` boolean (the refusal case then sends),
/// or read an unknown word as absent (the unrecognized case then sends), or let needsDecision fall through to
/// send, or drop `holdUntil` from the secure-print call, or word the sentence with a fixed key instead of the
/// host's message.
///
/// What it does NOT cover: the host's own classification of a printer into these three states - that is the
/// Kotlin half, pinned by the Rust boundary lane's Row51_87 test - and the print itself, which is the engine's.
/// A host that answers no release description at all (null) still sends: that is an older or unavailable host,
/// not a hold this build misread, and the engine's own refusal is what stops a send it will not accept.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  var submits = 0;
  var secureCalls = <Map<dynamic, dynamic>>[];
  var submitCalls = <Map<dynamic, dynamic>>[];
  var releaseCalls = <bool>[];
  var releaseAnswer = <String, dynamic>{};
  var secureAnswer = <String, dynamic>{'ok': true};
  var secureThrows = false;
  var releaseAnswersNothing = false;

  setUp(() {
    submits = 0;
    secureCalls = [];
    submitCalls = [];
    releaseCalls = [];
    releaseAnswer = <String, dynamic>{'ok': true};
    secureAnswer = <String, dynamic>{'ok': true};
    secureThrows = false;
    releaseAnswersNothing = false;
  });

  Map<String, dynamic> release({String? hold, List<String> missing = const [], required String message}) =>
      <String, dynamic>{
        'ok': true,
        if (hold != null) 'hold': hold,
        'missing': missing,
        'message': message,
        'declaredByPrinter': true,
      };

  Future<TolbaBridge> pumpScreen(WidgetTester tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null));
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getPrinters':
          return <dynamic>[
            <String, dynamic>{
              'id': 'p1',
              'displayName': 'Office HP',
              'vendor': 'HP',
              'model': 'M404',
              'family': 'laser',
              'imageUrl': '',
              'imageAssetKey': 'generic',
              'onlineState': 'online',
              'readinessState': 'ready',
              'confidenceLabel': '',
              'confidenceScore': 1.0,
              'connectionKind': 'lan',
              'primaryProtocol': 'IPP',
              'ipAddress': '10.0.0.5',
              'lastSeenText': '',
              'hasConsumables': false,
              'hasTrayData': false,
              'hasLiveStatus': false,
              'catalogMatchType': 'generic_fallback',
              'catalogMatchConfidence': 0.0,
              'catalogDisplayLabel': 'Printer',
              'visualRepresentative': false,
            }
          ];
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'pickPrintSource':
          return <String, dynamic>{
            'hasSource': true,
            'previewKind': 'pdf',
            'fileName': 'doc.pdf',
            'mimeType': 'application/pdf',
            'sizeBytes': 1024,
            'pageSelectionSupported': true,
            'totalPages': 2,
            'selectedPages': <int>[],
            'pageRange': 'All',
            'canSubmit': true,
            'previewAvailable': true,
            'userMessage': '',
            'technicalMessage': '',
          };
        case 'getPrintSetupState':
          return <String, dynamic>{
            'fileName': 'doc.pdf',
            'mimeType': 'application/pdf',
            'pageCount': 2,
            'pageRange': 'All',
            'canSubmit': true,
            'defaults': <String, dynamic>{'protocol': 'IPP'},
          };
        case 'describeRelease':
          releaseCalls.add((call.arguments as Map)['holdForRelease'] == true);
          if (releaseAnswersNothing) throw MissingPluginException('no describeRelease');
          return releaseAnswer;
        case 'setSecurePrint':
          if (secureThrows) throw PlatformException(code: 'BRIDGE_GONE', message: 'channel closed');
          secureCalls.add(call.arguments as Map);
          return secureAnswer;
        case 'submitPrintPlan':
          submits++;
          submitCalls.add(call.arguments as Map);
          return <String, dynamic>{'ok': true, 'submitted': true};
        case 'getEngineFlags':
          return <String, dynamic>{
            'ok': true,
            'flags': <String, dynamic>{'securePrintPin': true},
          };
        case 'takeDroppedUndoHolds':
          return <dynamic>[];
        default:
          throw MissingPluginException('no mock for ${call.method}');
      }
    });
    await bridge.refreshData();
    bridge.selectPrinter('p1');
    await bridge.pickPrintSource();
    expect(bridge.preview.fileName, 'doc.pdf', reason: 'the test needs a document');
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    return bridge;
  }

  Future<void> enterPin(WidgetTester tester) async {
    expect(find.byKey(const ValueKey('secure-print-pin')), findsOneWidget,
        reason: 'IPP is the protocol here, so the PIN field exists');
    await tester.enterText(find.byKey(const ValueKey('secure-print-pin')), '1234');
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
  }

  Future<void> tapPrint(WidgetTester tester) async {
    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
  }

  String sentence(String key, {List<String> fields = const []}) =>
      releaseText('en', key, fields: fields);

  testWidgets('Row51_87NoHoldIsNotAHeldJobAndPrintStillSends', (tester) async {
    releaseAnswer = release(message: 'RELEASE_NOT_HELD');
    await pumpScreen(tester);
    // The screen asks once at load, without a PIN: the job is not held.
    expect(releaseCalls, [false]);
    expect(find.text(sentence('RELEASE_NOT_HELD')), findsOneWidget);
    expect(find.text(sentence('RELEASE_WILL_HOLD')), findsNothing,
        reason: 'a job with no hold is not promised as waiting');
    await tapPrint(tester);
    expect(submits, 1, reason: 'nothing refused this send');
    expect(secureCalls, isEmpty, reason: 'no PIN typed, so no secure job was set up');
  });

  testWidgets('Row51_87AWaitingHoldSaysItWaitsAndCarriesTheHoldKeyword', (tester) async {
    releaseAnswer = release(hold: 'waiting', message: 'RELEASE_WILL_HOLD')
      ..['holdUntil'] = 'indefinite';
    await pumpScreen(tester);
    await enterPin(tester);
    // The PIN changes the question, so the host is asked again with holdForRelease true.
    expect(releaseCalls, [false, true]);
    expect(find.text(sentence('RELEASE_WILL_HOLD')), findsOneWidget);
    await tapPrint(tester);
    expect(secureCalls, hasLength(1));
    expect(secureCalls.single['holdUntil'], 'indefinite',
        reason: 'the keyword the card promises is the one the job sends');
    expect(secureCalls.single['holdRequested'], true,
        reason: 'the host records the intent, so a hold it cannot honour cannot be submitted as ordinary');
    expect(submits, 1, reason: 'a waiting job is a job that can be sent');
  });

  testWidgets('Row51_87AJobMissingAFieldNamesItAndIsNotARefusal', (tester) async {
    releaseAnswer = release(hold: 'needsDecision', missing: ['ACCOUNT_ID'], message: 'RELEASE_NEEDS_FIELDS');
    await pumpScreen(tester);
    await enterPin(tester);
    // Worded in the screen's language, with the host's own field name.
    expect(find.text(sentence('RELEASE_NEEDS_FIELDS', fields: ['ACCOUNT_ID'])), findsOneWidget);
    expect(find.text('Needs: Account ID'), findsOneWidget);
    // A missing field is not a refusal: nothing here says the printer refused anything.
    expect(find.text(securePrintText('en', 'errNoHold')), findsNothing);
    // ...and it does not print now unheld: the send waits for the field the host named.
    await tapPrint(tester);
    expect(secureCalls, isEmpty, reason: 'a job the host says is not ready to be held is not set up as one');
    expect(submits, 0, reason: 'needsDecision is not an ordinary send');
    expect(find.text(securePrintText('en', 'errNeedsDecision')), findsOneWidget);
    expect(find.text(securePrintText('en', 'errNoHold')), findsNothing,
        reason: 'the app does not word a missing field as the printer refusing');
  });

  testWidgets('Row51_87ARefusedHoldSendsNothingAndSaysWhy', (tester) async {
    releaseAnswer = release(hold: 'refused', message: 'RELEASE_PRINTER_SAYS_NO_HOLD');
    await pumpScreen(tester);
    await enterPin(tester);
    expect(find.text(sentence('RELEASE_PRINTER_SAYS_NO_HOLD')), findsOneWidget);
    await tapPrint(tester);
    expect(secureCalls, isEmpty, reason: 'a refused hold is never set up as a secure job');
    expect(submits, 0, reason: 'a refusal is not presented as an ordinary send');
    // And the person is told, in words, on the screen they pressed the button on.
    expect(find.text(securePrintText('en', 'errNoHold')), findsOneWidget);
  });

  testWidgets('Row51_87AHoldWordThisBuildCannotNameStopsTheSendWithoutClaimingARefusal', (tester) async {
    // A newer host's fourth word: the app cannot say what it means. It is neither a refusal (which the app may
    // not put in the printer's mouth) nor "no hold" (which would send the job the host may have meant to hold).
    expect(holdStateFrom('queued'), HoldState.unrecognized);
    expect(holdStateFrom('  waiting '), HoldState.waiting);
    expect(holdStateFrom(null), isNull);
    expect(holdStateFrom(''), isNull, reason: 'an empty value describes no hold at all');
    expect(holdStateFrom('refused'), HoldState.refused);
    releaseAnswer = release(hold: 'queued', message: 'RELEASE_WILL_HOLD');
    await pumpScreen(tester);
    await enterPin(tester);
    await tapPrint(tester);
    expect(secureCalls, isEmpty);
    expect(submits, 0, reason: 'a hold value the app cannot read is not an ordinary send');
    expect(find.text(securePrintText('en', 'errHoldUnreadable')), findsOneWidget);
    expect(find.text(securePrintText('en', 'errNoHold')), findsNothing,
        reason: 'the printer refused nothing, so the app does not say it did');
  });

  testWidgets('Row51_87AWaitingHoldWhoseSetupFailsSubmitsNothingBehindIt', (tester) async {
    // The card promised a hold; if the secure-print setup is refused, no ordinary send may follow it.
    releaseAnswer = release(hold: 'waiting', message: 'RELEASE_WILL_HOLD')..['holdUntil'] = 'indefinite';
    await pumpScreen(tester);
    await enterPin(tester);
    secureAnswer = <String, dynamic>{'ok': false, 'error': 'SECURE_PRINT_REQUIRES_IPPS'};
    await tapPrint(tester);
    expect(secureCalls, hasLength(1), reason: 'the hold was attempted with the keyword the host listed');
    expect(secureCalls.single['holdUntil'], 'indefinite');
    expect(submits, 0, reason: 'nothing is submitted after the hold setup was refused');
    expect(find.text(securePrintErrorText('en', 'SECURE_PRINT_REQUIRES_IPPS')), findsOneWidget);
  });

  testWidgets('Row51_87AHoldThatIsAbsentWithAPinTypedStillDeclaresTheIntent', (tester) async {
    // The person typed a PIN and the release answer on hand says the job is not held - which is also what a
    // stale answer looks like, because the re-ask for a PIN is in flight. The screen sends the intent with
    // the trace id, so the host - not this screen's memory - decides whether that job may print unheld.
    releaseAnswer = release(message: 'RELEASE_NOT_HELD');
    await pumpScreen(tester);
    await enterPin(tester);
    await tapPrint(tester);
    expect(secureCalls, hasLength(1));
    expect(secureCalls.single['holdRequested'], true,
        reason: 'a typed PIN is a hold request, and the host needs it on the trace it will judge');
    expect(submits, 1, reason: 'the mocked host accepted it; the host is what refuses when it cannot hold');
    expect(find.text(securePrintText('en', 'errNoHold')), findsNothing);
    expect(find.text(securePrintText('en', 'errHoldUnreadable')), findsNothing);
  });

  testWidgets('Row51_87ARefusedHoldSetupNeverCallsSubmitEvenForACodeThisBuildCannotName', (tester) async {
    // The host can refuse a new hold registration when its registry is full. Any non-null code from
    // setSecurePrint is a refusal of the setup: nothing is submitted behind it, and a code the app has no
    // words for reads as the generic sentence rather than as the raw token or as a success.
    releaseAnswer = release(hold: 'waiting', message: 'RELEASE_WILL_HOLD')..['holdUntil'] = 'indefinite';
    await pumpScreen(tester);
    await enterPin(tester);
    // The production code the host answers with when its registry is full (PrinterRepository.kt:1071).
    const registryFull = 'SECURE_PRINT_REGISTRY_FULL';
    expect(securePrintErrorText('en', registryFull), securePrintText('en', 'errGeneric'),
        reason: 'a full registry keeps the generic setup-failure wording, not a new sentence');
    secureAnswer = <String, dynamic>{'ok': false, 'error': registryFull};
    await tapPrint(tester);
    expect(secureCalls, hasLength(1));
    expect(submitCalls, isEmpty, reason: 'a refused hold setup submits nothing');
    expect(find.text(securePrintText('en', 'errGeneric')), findsOneWidget);
    expect(find.text(registryFull), findsNothing, reason: 'a raw token is never shown');
  });

  testWidgets('Row51_87AThrownSecurePrintCallSubmitsNothing', (tester) async {
    // The call itself failing is the same fact as a refusal: no confirmed setup, so no submit.
    releaseAnswer = release(hold: 'waiting', message: 'RELEASE_WILL_HOLD')..['holdUntil'] = 'indefinite';
    await pumpScreen(tester);
    await enterPin(tester);
    secureThrows = true;
    await tapPrint(tester);
    expect(secureCalls, isEmpty, reason: 'the mock threw before recording');
    expect(submitCalls, isEmpty, reason: 'a thrown secure-print call submits nothing');
    expect(find.text(securePrintErrorText('en', 'UNAVAILABLE')), findsOneWidget);
  });

  testWidgets('Row51_87TheSubmitCarriesTheSameTraceTheHoldWasSetUpOn', (tester) async {
    // A hold only continues on the trace it was registered on: the id the hold was set up with is the id
    // the job is submitted with, and the submit happens only after that setup came back clean.
    releaseAnswer = release(hold: 'waiting', message: 'RELEASE_WILL_HOLD')..['holdUntil'] = 'indefinite';
    await pumpScreen(tester);
    await enterPin(tester);
    await tapPrint(tester);
    expect(secureCalls, hasLength(1));
    expect(submitCalls, hasLength(1));
    final holdTrace = secureCalls.single['requestTraceId'];
    expect(holdTrace, isNotNull);
    expect(submitCalls.single['requestTraceId'], holdTrace,
        reason: 'the job is submitted on the trace the hold was registered on');
  });

  testWidgets('Row51_87NoDescriptionWithASecureIntentSubmitsOnlyAfterASameTraceSetup', (tester) async {
    // The host did not answer describeRelease at all, so the screen has no hold state to read and no keyword
    // to send. It still may not submit on its own authority: with a PIN typed the job is submitted only after
    // setSecurePrint came back clean, on the id the submission carries, so the host - which now keeps the
    // declared intent against that id - is what refuses a hold it cannot honour.
    releaseAnswersNothing = true;
    await pumpScreen(tester);
    await enterPin(tester);
    expect(releaseCalls, [false, true], reason: 'the screen asked and got no description');
    await tapPrint(tester);
    expect(secureCalls, hasLength(1));
    expect(submitCalls, hasLength(1));
    expect(submitCalls.single['requestTraceId'], secureCalls.single['requestTraceId'],
        reason: 'the submit rides the trace the intent was declared on');
    expect(secureCalls.single['holdRequested'], true);
    expect(secureCalls.single.containsKey('holdUntil'), isFalse,
        reason: 'with no description there is no keyword, and none is invented');
  });

  testWidgets('Row51_87NoDescriptionWithASecureIntentSubmitsNothingWhenTheSetupIsRefused', (tester) async {
    releaseAnswersNothing = true;
    await pumpScreen(tester);
    await enterPin(tester);
    secureAnswer = <String, dynamic>{'ok': false, 'error': 'SECURE_PRINT_REGISTRY_FULL'};
    await tapPrint(tester);
    expect(secureCalls, hasLength(1));
    expect(submitCalls, isEmpty, reason: 'no positive setup, no submit - even with no description to read');
    expect(find.text(securePrintText('en', 'errGeneric')), findsOneWidget);
  });

  testWidgets('Row51_87AnOrdinarySendAfterARefusalTakesTheUserClearingThePin', (tester) async {
    // The other half of "do not send a held job as ordinary": the app never switches by itself. The only way
    // to an ordinary send is the person clearing the PIN, and then the screen asks the host again with no
    // hold requested, gets the not-held answer, and sends that.
    releaseAnswer = release(hold: 'refused', message: 'RELEASE_PRINTER_SAYS_NO_HOLD');
    await pumpScreen(tester);
    await enterPin(tester);
    await tapPrint(tester);
    expect(submits, 0, reason: 'a refusal sends nothing');
    expect(secureCalls, isEmpty);

    // The explicit choice: the person removes the PIN.
    releaseAnswer = release(message: 'RELEASE_NOT_HELD');
    await tester.enterText(find.byKey(const ValueKey('secure-print-pin')), '');
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    expect(find.text(sentence('RELEASE_NOT_HELD')), findsOneWidget,
        reason: 'with no PIN the screen asks again and says the job is not held');
    await tapPrint(tester);
    expect(secureCalls, isEmpty, reason: 'no PIN means no secure job to set up');
    expect(submits, 1, reason: 'the ordinary send the person chose');
  });
}
