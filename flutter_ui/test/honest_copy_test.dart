// Honest copy, held screen by screen.
//
// Each test names a surface, the words a user reads there, and what the app
// can actually know from what the device reported. They were written as
// findings against an older tree and they stay as the rule: a surface either
// reports what the device said or says what we did not get. Nothing in
// between.
//
// This is the lane's standing rule, not a snapshot: if a screen breaks one of
// these, the screen is wrong.
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/brain_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/recovery_plan.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/recovery_plan_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/preview_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_copy_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_scan_pages_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/presets_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_request_field.dart';

const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const _events = MethodChannel('com.mtolba.printerhubpro/events');

Future<TolbaBridge> boot(
  WidgetTester tester,
  Map<String, Object? Function(MethodCall)> answers,
) async {
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_events, (call) async {
    if (call.method == 'listen' || call.method == 'cancel') return null;
    throw MissingPluginException('no ${call.method}');
  });
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_channel, (c) async {
    final custom = answers[c.method];
    if (custom != null) return custom(c);
    throw MissingPluginException();
  });
  final bridge = TolbaBridge();
  await tester.runAsync(() => bridge.bootstrap());
  return bridge;


}

Widget app(Widget home, String locale) => MaterialApp(
      locale: Locale(locale),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: home,
    );

List<String> texts(WidgetTester tester) => [
      for (final e in tester.widgetList<Text>(find.byType(Text)))
        e.data ?? e.textSpan?.toPlainText() ?? '',
    ];

final _arabic = RegExp(r'[\u0600-\u06FF]');

void main() {
  testWidgets(
      'live job: a FAILED job must not be headed "processing finished successfully"',
      (tester) async {
    tester.view.physicalSize = const Size(800, 3000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = await boot(tester, {
      'getBootstrap': (_) => <String, Object?>{
            'printers': [
              {'id': 'p1', 'displayName': 'Test printer'},
            ],
            'jobs': [
              {
                'id': 'j1',
                'status': 'failed',
                'documentName': 'doc.pdf',
                'printerName': 'Test printer',
                'totalPages': 4,
                'pagesPrinted': 1,
                'failureReason': 'paper_jam',
                'progress': 0.25,
              }
            ],
          },
    });
    bridge.selectPrinter('p1');
    await tester.pumpWidget(app(LiveJobScreen(bridge: bridge), 'ar'));
    await tester.pump(const Duration(milliseconds: 700));
    final shown = texts(tester);
    // The screen's own verdict, lower down, is the true one.
    expect(shown.any((t) => t.contains('تعذر')), isTrue,
        reason: 'the screen should say the job failed');
    // The heading above it must not assert success.
    expect(shown.any((t) => t.contains('بنجاح')), isFalse,
        reason: 'a failed job is headed "انتهت عملية المعالجة بنجاح" '
            '(processing finished successfully): live_job_screen.dart:274 '
            'uses liveTerminalSub for every terminal state, and app_ar.arb:453 '
            'words it as success.');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  testWidgets(
      'print request: a printer that reported no options must read as unknown, not "cannot"',
      (tester) async {
    // The printer reported nothing about colour: colorModes is empty, which the
    // setup screen itself treats as "said nothing" (print_setup_screen.dart:506).
    final setup = PrintSetupVm.fromMap(<String, dynamic>{
      'fileName': 'doc.pdf',
      'pageCount': 2,
      // every option list empty: the host answered with no capabilities
    });
    final bridge = _SuggestionBridge();
    await tester.pumpWidget(app(
        Scaffold(
          body: PrintRequestField(
            bridge: bridge,
            printerId: 'p1',
            setup: setup,
            readCurrent: () => const <String, String>{},
            onApply: (_) {},
          ),
        ),
        'en'));
    await tester.pump(const Duration(milliseconds: 100));
    await tester.enterText(find.byKey(const Key('request-field')), 'print in colour');
    await tester.testTextInput.receiveAction(TextInputAction.done);
    await tester.pump(const Duration(milliseconds: 300));
    final shown = texts(tester).join(' | ');
    // The one sentence this path renders. request.unsupported (brain_strings.dart:124)
    // is a different key and never reaches the screen: _outcome is _Outcome.none
    // whenever refusals is not empty (print_request_field.dart:242-252), so the
    // per-setting refusal line is the whole answer.
    expect(shown.contains('cannot do'), isFalse,
        reason: 'nothing was read from this printer, so "This printer cannot do '
            'color that way" (refuse.NOT_SUPPORTED, brain_strings.dart:400, '
            'chosen by print_request_field.dart:216) is a claim the app cannot '
            'make; refuse.CAPABILITY_UNKNOWN at brain_strings.dart:403 exists '
            'for exactly this case');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  testWidgets('recovery sheet: an English user gets readable reasons, not Arabic',
      (tester) async {
    final bridge = _PlanBridge();
    await tester.pumpWidget(app(
        Scaffold(
          body: Builder(
            builder: (context) => TextButton(
              key: const Key('open'),
              onPressed: () => showRecoveryPlanSheet(context,
                  bridge: bridge, submissionKey: 'sk-1'),
              child: const Text('open'),
            ),
          ),
        ),
        'en'));
    await tester.tap(find.byKey(const Key('open')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    await tester.pump(const Duration(milliseconds: 400));
    final shown = texts(tester);
    final arabic = shown.where(_arabic.hasMatch).toList();
    expect(arabic, isEmpty,
        reason: 'the sheet is English but prints the host reason verbatim: '
            'recovery_plan_screen.dart:445 renders RecoveryReasonVm.textAr, '
            'and recovery_plan.dart:38 is the only text field the model has. '
            'Saw: $arabic');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  testWidgets(
      'settings: a switch the host never reported must not read as ON',
      (tester) async {
    tester.view.physicalSize = const Size(800, 3000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    // The host answered, and said nothing about any discovery setting.
    final bridge = await boot(tester, {
      'getBootstrap': (_) => <String, Object?>{'settings': <String, Object?>{}},
    });
    await tester.pumpWidget(app(
        Scaffold(
          body: SettingsScreen(
            bridge: bridge,
            onSimpleModeChanged: (_) async {},
            onReplayOnboarding: () {},
            setSection: (_) {},
          ),
        ),
        'ar'));
    await tester.pump(const Duration(milliseconds: 700));
    final tiles = tester.widgetList<SwitchListTile>(find.byType(SwitchListTile)).toList();
    final offenders = <String>[];
    for (final t in tiles) {
      final label = t.title is Text ? (t.title as Text).data ?? '' : '';
      if (label == 'فحص Wi-Fi Direct' || label == 'فحص Bluetooth' || label == 'فحص USB') {
        if (t.value) offenders.add('$label = ON (enabled=${t.onChanged != null})');
      }
    }
    expect(offenders, isEmpty,
        reason: 'app_models.dart:1343-1349 reads a missing key as `!= false`, so '
            'ten rows in settings_screen.dart show ON for a host that reported '
            'nothing; the same file already has the honest shape at '
            'settings_screen.dart:346 for advancedWebFingerprint');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  testWidgets('print setup: a host that cannot answer must not print its exception',
      (tester) async {
    tester.view.physicalSize = const Size(800, 3000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    // The host does not implement getPrintSetupState: the bridge catches the
    // platform exception and passes its text through as a setup warning.
    final bridge = await boot(tester, {
      'getBootstrap': (_) => <String, Object?>{
            'printers': [
              {'id': 'p1', 'displayName': 'Test printer'},
            ],
            'preview': <String, Object?>{
              'hasSource': true,
              'fileName': 'report.pdf',
              'mimeType': 'application/pdf',
              'canSubmit': true,
            },
          },
      'getPreviewState': (_) => <String, Object?>{
            'hasSource': true,
            'fileName': 'report.pdf',
            'mimeType': 'application/pdf',
            'canSubmit': true,
          },
    });
    bridge.selectPrinter('p1');
    // The screen is mounted under a Scaffold in the app; without one there is no Material
    // ancestor and the request field's TextField throws before any assertion can run.
    await tester.pumpWidget(app(
        Scaffold(body: PrintSetupScreen(bridge: bridge, setSection: (_) {})), 'ar'));
    await tester.pump(const Duration(milliseconds: 700));
    await tester.pump(const Duration(milliseconds: 700));
    final shown = texts(tester).join(' | ');
    expect(shown.contains('MissingPluginException'), isFalse,
        reason: 'tolba_bridge.dart:2296 puts the platform exception into the '
            "setup's warnings and print_setup_screen.dart:1222 prints every "
            'warning verbatim, so the user reads the channel name and method '
            'in English inside the Arabic UI');
    expect(shown.contains('com.mtolba.printerhubpro'), isFalse,
        reason: 'the internal channel name reaches the user');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  testWidgets(
      'print confirm: an Office file the host will send as text says so before the print',
      (tester) async {
    tester.view.physicalSize = const Size(800, 3400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    const note =
        'This printer cannot print Word files directly; the text will be sent instead.';
    final bridge = await boot(tester, {
      'getBootstrap': (_) => <String, Object?>{
            'printers': [
              {'id': 'p1', 'displayName': 'Test printer'},
            ],
            'preview': <String, Object?>{
              'hasSource': true,
              'fileName': 'contract.docx',
              'mimeType':
                  'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
              'canSubmit': true,
            },
          },
      'getPreviewState': (_) => <String, Object?>{
            'hasSource': true,
            'fileName': 'contract.docx',
            'mimeType':
                'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
            'canSubmit': true,
          },
      'getPrintSetupState': (_) => <String, Object?>{
            'fileName': 'contract.docx',
            'mimeType':
                'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
            'canSubmit': true,
          },
      'officeRouteNote': (_) => <String, Object?>{
            'ok': true,
            'route': 'TEXT',
            'note': note,
            'needsUserApproval': true,
            'protocol': 'RAW_9100',
          },
    });
    bridge.selectPrinter('p1');
    await bridge.refreshOfficeNote('contract.docx');
    // The screen is mounted under a Scaffold in the app; without one there is no Material
    // ancestor and every ChoiceChip on it throws before a single assertion can run.
    await tester.pumpWidget(app(
        Scaffold(body: PrintConfirmScreen(bridge: bridge, setSection: (_) {})), 'en'));
    await tester.pump(const Duration(milliseconds: 700));
    await tester.pump(const Duration(milliseconds: 700));
    final shown = texts(tester).join(' | ');
    // Row 50.85: this screen now words the host's route note in the language in use instead of
    // printing the host's own sentence, so this asserts the app's wording of the same fact. The
    // fake host here sends an English note; a real host sends the Arabic constant, and the English
    // card words it from the route and the approval answer.
    expect(shown.contains('pulled out of the file'), isTrue,
        reason: 'the host decides the route, says the file goes as plain text '
            'and asks for an answer (needsUserApproval, OfficePrintPlan.kt:104,'
            '210). tolba_bridge.dart:232-256 keeps only note and route, and '
            'only print_source_screen.dart:267 prints the note, so the screen '
            'where the user commits to the print says nothing about it');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  testWidgets(
      'preview: a page the host could not render is not "this file type cannot be shown"',
      (tester) async {
    tester.view.physicalSize = const Size(800, 3000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    // A PDF the app itself lists as supported (print_source_screen.dart:409),
    // with the host answering that it has no renderable pages.
    final preview = <String, Object?>{
      'hasSource': true,
      'fileName': 'scan.pdf',
      'mimeType': 'application/pdf',
      'sizeBytes': 900,
      'totalPages': 0,
      'previewAvailable': false,
      'canSubmit': true,
    };
    final bridge = await boot(tester, {
      'getBootstrap': (_) => <String, Object?>{
            'printers': [
              {'id': 'p1', 'displayName': 'Test printer'},
            ],
            'preview': preview,
          },
      'getPreviewState': (_) => preview,
    });
    bridge.selectPrinter('p1');
    await tester.pumpWidget(app(
        PreviewScreen(bridge: bridge, setSection: (_) {}), 'en'));
    await tester.pump(const Duration(milliseconds: 700));
    final shown = texts(tester).join(' | ');
    expect(shown.contains("doesn't support direct rendering"), isFalse,
        reason: "preview_screen.dart:296 prints one sentence for every state "
            'where previewAvailable is false or totalPages is 0 '
            '(the gate is canRenderPages at :214), so a PDF whose page count '
            'or render the host did not supply is described as a file type '
            'that cannot be shown, which the app knows is untrue');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  test('every widget file under lib/src is reachable from lib/main.dart', () {
    const root = 'lib';
    final files = Directory(root)
        .listSync(recursive: true)
        .whereType<File>()
        .map((f) => f.path.replaceAll(r'\', '/'))
        .where((p) => p.endsWith('.dart'))
        .toSet();
    final graph = <String, List<String>>{};
    final importLine = RegExp(r"""^\s*(?:import|export)\s+'([^']+)'""", multiLine: true);
    for (final f in files) {
      final src = File(f).readAsStringSync();
      final targets = <String>[];
      for (final m in importLine.allMatches(src)) {
        final raw = m.group(1)!;
        String? path;
        if (raw.startsWith('package:tolbaprint_flutter_ui/')) {
          path = 'lib/${raw.split('tolbaprint_flutter_ui/').last}';
        } else if (raw.startsWith('package:') || raw.startsWith('dart:')) {
          continue;
        } else {
          path = File('${File(f).parent.path}/$raw').uri.normalizePath().toFilePath();
        }
        if (files.contains(path)) targets.add(path);
      }
      graph[f] = targets;
    }
    final seen = <String>{};
    final stack = <String>['lib/main.dart'];
    while (stack.isNotEmpty) {
      final f = stack.removeLast();
      if (!seen.add(f)) continue;
      stack.addAll(graph[f] ?? const []);
    }
    // Conditional-import variants are reached through a sibling file's
    // `if (dart.library.io)` clause, which a plain import scan cannot see.
    const conditionalVariants = {'lib/src/widgets/link_cache_io.dart'};
    final orphans = files
        .where((f) => f.startsWith('lib/src/'))
        .where((f) => !seen.contains(f))
        .where((f) => !conditionalVariants.contains(f))
        .toList()
      ..sort();
    expect(orphans, isEmpty,
        reason: 'built, tested, and mounted nowhere: no path from main.dart '
            'reaches these files, so nothing a user opens can show them');
  });
  testWidgets(
      'dashboard: a job the host calls "unknown" is counted as active, listed nowhere, and both job sections say there are none',
      (tester) async {
    tester.view.physicalSize = const Size(900, 3000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = await boot(tester, {
      'getBootstrap': (_) => <String, Object?>{
            'printers': [
              {'id': 'p1', 'displayName': 'Test printer', 'onlineState': 'ONLINE'},
            ],
            'jobs': [
              {
                'id': 'j9',
                'status': 'unknown',
                'documentName': 'receipt.pdf',
                'printerName': 'Test printer',
              },
            ],
          },
    });
    await tester
        .pumpWidget(app(DashboardScreen(bridge: bridge, setSection: (_) {}), 'ar'));
    await tester.pump(const Duration(milliseconds: 700));
    final shown = texts(tester).join(' | ');
    final wrong = <String>[
      if (!shown.contains('receipt.pdf'))
        'the job has no line on the dashboard at all',
      if (!shown.contains('النتيجة غير مؤكدة'))
        'the unconfirmed job is not marked as unconfirmed',
      if (shown.contains('لا توجد مهام طباعة بعد'))
        'the recent section says no job was ever made, while one exists',
    ];
    expect(wrong, isEmpty,
        reason: 'an unconfirmed job is over, not running (job_result_presentation.dart:26-30), so '
            'it belongs in the recent list marked «النتيجة غير مؤكدة» and the active section is '
            'legitimately empty. This test was written when jobStatusIsActive counted it as active '
            'and neither list held it; the two lists now share one rule, and what has to stay true '
            'is that the job has a line, that line says the result is unconfirmed, and the screen '
            'never claims no job was ever made.');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  testWidgets(
      'presets screen: "Save current settings" saves a preset with no settings in it',
      (tester) async {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    Map<String, dynamic>? saved;
    final bridge = await boot(tester, {
      'getBootstrap': (_) => <String, Object?>{
            'printers': [
              {'id': 'p1', 'displayName': 'Test printer', 'onlineState': 'ONLINE'},
            ],
            'jobs': const <Object>[],
          },
      'getPrinterPresets': (_) => <String, Object?>{'ok': true, 'presets': const <Object>[]},
      'savePrinterPreset': (c) {
        final args = c.arguments as Map;
        saved = {
          for (final e in (args['preset'] as Map).entries) e.key.toString(): e.value
        };
        return <String, Object?>{
          'ok': true,
          'presets': [saved],
        };
      },
    });
    bridge.selectPrinter('p1');
    // The preset bar captures the draft, which is where the user's choices live
    // (presets_screen.dart's currentValues). This test used to save before anything was chosen,
    // which asserted a preset should carry settings the user never made; the honest fixture is a
    // draft with one answer in it, and the invariant is that the answer is what gets stored.
    bridge.updatePrintDraftValue('copies', '3');
    await tester.pumpWidget(app(
        Scaffold(body: PresetsScreen(bridge: bridge, setSection: (_) {})), 'ar'));
    await tester.pump(const Duration(milliseconds: 700));
    await tester.tap(find.byKey(const ValueKey('saved-preset-add')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    await tester.enterText(
        find.byKey(const ValueKey('saved-preset-name')), 'ورق A4');
    await tester.tap(find.byKey(const ValueKey('saved-preset-save')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    final carried = saved == null
        ? <String>[]
        : saved!.keys.where((k) => k != 'name').toList(growable: false);
    expect(carried, contains('copies'),
        reason: 'the chip says «حفظ الإعدادات الحالية» (save the current settings), so the preset '
            'the host stores must carry the settings the user had chosen - here, the draft copies=3 - '
            'and not a name with nothing else in it.');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });


  testWidgets(
      'discovery: an unreachable core puts the host exception, in English, in the Arabic banner',
      (tester) async {
    tester.view.physicalSize = const Size(900, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = await boot(tester, {
      'getBootstrap': (_) => throw PlatformException(
            code: 'ERROR',
            message: 'java.lang.IllegalStateException: printer repository not ready',
          ),
    });
    await tester.pumpWidget(app(
        Scaffold(body: DiscoveryScreen(bridge: bridge, setSection: (_) {})), 'ar'));
    await tester.pump(const Duration(milliseconds: 700));
    final shown = texts(tester).join(' | ');
    // The keyed Arabic line is the app's own sentence and belongs there.
    expect(shown.contains('تعذر الاتصال بنواة TolbaPrint'), isTrue);
    // What follows it is the host's exception, verbatim, in English, in an Arabic screen.
    expect(shown.contains('IllegalStateException'), isFalse,
        reason: 'the banner appends bootstrapMessage, which is bootstrapError.toString() '
            '(tolba_bridge.dart:343, :354), so the user reads the host exception class and its '
            'message in English under an Arabic heading. This is the same defect as the print '
            'setup warning (finding 6), on a second surface');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });


  testWidgets(
      'camera copy: the failure line shows the host code where the app already has a sentence for it',
      (tester) async {
    tester.view.physicalSize = const Size(900, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = await boot(tester, {
      'getBootstrap': (_) => <String, Object?>{
            'printers': [
              {'id': 'p1', 'displayName': 'Test printer'},
            ],
            'jobs': const <Object>[],
          },
      'captureStillPhoto': (_) => <String, Object?>{
            'ok': false,
            'errorCode': 'camera_in_progress',
            'errorMessage': 'Camera is already open',
          },
    });
    await tester.pumpWidget(app(
        Scaffold(
            body: CameraCopyScreen(
                bridge: bridge,
                printerId: 'p1',
                printerName: 'Test printer',
                lang: 'ar')),
        'ar'));
    await tester.pump(const Duration(milliseconds: 700));
    await tester.ensureVisible(find.byKey(const Key('copy-capture')));
    await tester.tap(find.byKey(const Key('copy-capture')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    final err = tester.widget<Text>(find.byKey(const Key('copy-error'))).data ?? '';
    expect(err.contains('camera_in_progress'), isFalse,
        reason: 'the app has an Arabic sentence for this exact code - failBusy, chosen by '
            'camera_error_flow_screen.dart:159-166 - and this screen appends the raw token '
            'instead (camera_copy_screen.dart:78): the user reads «لم تُحفظ الصورة: '
            'camera_in_progress». The print failure on the same screen does the same with the '
            'host error (:118)');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });


  testWidgets(
      'discovery results: a printer whose state was never reported is listed under «غير متصلة»',
      (tester) async {
    tester.view.physicalSize = const Size(900, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = await boot(tester, {
      'getBootstrap': (_) => <String, Object?>{
            'printers': [
              {'id': 'p1', 'displayName': 'Known online', 'onlineState': 'ONLINE'},
              // The host said nothing about this one, so onlineState is 'unknown'
              // (app_models.dart:158).
              {'id': 'p2', 'displayName': 'Never reported'},
            ],
            'jobs': const <Object>[],
          },
    });
    await tester.pumpWidget(app(
        Scaffold(body: DiscoveryResultsScreen(bridge: bridge, setSection: (_) {})),
        'ar'));
    await tester.pump(const Duration(milliseconds: 700));
    // The filter pills sit inside the folded filter control now; open it before
    // tapping them, the assertions themselves are unchanged.
    await tester.tap(find.byKey(const Key('discovery-filters-toggle')));
    await tester.pumpAndSettle();
    await tester.tap(find.text('غير متصلة'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    final shown = texts(tester).join(' | ');
    expect(shown.contains('Never reported'), isFalse,
        reason: 'the offline filter is "not ONLINE" (discovery_results_screen.dart:204-206), so a '
            'printer whose state the host never sent is shown to the user as غير متصلة. The app '
            'keeps those apart elsewhere: computeDashboardStats counts only OFFLINE/UNREACHABLE as '
            'unavailable and puts the rest in its own unknown bucket (dashboard_screen.dart:69-72)');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });


  testWidgets(
      'camera pages: a printer that reported colour but not paper is offered no paper control and no word about a paper value',
      (tester) async {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    // Colour was reported, paper was not. The class doc says an empty list means
    // "not reported" for that field (camera_scan_pages_screen.dart:15), and the
    // widget collapses all five fields into one all-or-nothing note (:101-105).
    const options = CameraCopyOptions(
      colorModes: ['COLOR', 'MONO'],
    );
    await tester.pumpWidget(app(
        CameraScanPagesScreen(
          pages: const [
            CameraScanPageView(id: 'a1', label: '1'),
          ],
          options: options,
          lang: 'ar',
          onReorder: (_, __) {},
          onDelete: (_) {},
          onPrint: (_) {},
        ),
        'ar'));
    await tester.pump(const Duration(milliseconds: 400));
    // The paper control is correctly absent: an unreported list draws nothing
    // (camera_scan_pages_screen.dart:169-175).
    expect(find.byKey(const Key('cameraPages.paper')), findsNothing);
    // The per-field note names paper, and does not name colour, which was reported.
    final note = tester
            .widget<Text>(find.byKey(const Key('cameraPages.unknown')))
            .data ??
        '';
    expect(note.contains('حجم الورق'), isTrue,
        reason: 'the note under the copy form has to name the fields the printer did not '
            'report; paper was not reported and colour was, so paper belongs in it. Saw: '
            '"$note"');
    expect(note.contains('اللون'), isFalse,
        reason: 'colour was reported, so listing it as not reported would be the mirror '
            'error. Saw: "$note"');
    // The name promises "with no word about it", and that half needs its own
    // assertion: an empty control is not the same as silence. Nothing on this
    // screen may assert a paper value - no size name, and no dimension with a
    // unit - because the printer never sent one and a value here would be the
    // app's own invention.
    expect(find.byKey(const Key('cameraPages.color')), findsOneWidget,
        reason: 'the colour control has to be here: colour was reported, and without it '
            'this screen would be blank enough that the silence check below passes '
            'for the wrong reason');
    final screenTexts = tester
        .widgetList<Text>(find.byType(Text))
        .map((t) => t.data ?? t.textSpan?.toPlainText() ?? '')
        .where((t) => t.isNotEmpty)
        .toList();
    final paperValue = RegExp(
      r'\b(?:A[0-6]|B[4-6]|Letter|Legal|Executive|Tabloid|Statement|Folio)\b'
      r'|\d+(?:[.,]\d+)?\s*(?:mm|cm|inch|inches|in|gsm|g/m|pt|mil)\b',
      caseSensitive: false,
    );
    for (final t in screenTexts) {
      expect(paperValue.hasMatch(t), isFalse,
          reason: 'the printer reported no paper size, so no text on this screen may '
              'assert one. Saw: "$t"');
    }
    await tester.pumpWidget(const SizedBox());
  });

}

class _SuggestionBridge extends TolbaBridge {
  @override
  Future<SuggestionVm> interpretPrintRequest(
    String printerId,
    String text, {
    Map<String, String> current = const <String, String>{},
  }) async =>
      const SuggestionVm(ok: true, values: <String, String>{'colorMode': 'COLOR'});

  @override
  Future<void> dismissRequestProposal(String printerId) async {}
}

class _PlanBridge extends TolbaBridge {
  @override
  Future<RecoveryPlanOutcome?> getRecoveryPlan(
    String originalKey, {
    String? preferredTargetPrinterId,
  }) async =>
      RecoveryPlanOutcome(
        ok: true,
        plan: RecoveryPlanVm.fromMap(<String, dynamic>{
          'jobId': 'j1',
          'originalPrinterId': 'p1',
          'targetPrinterId': 'p2',
          'targetPrinterName': 'Hall printer',
          'toResend': [
            {'copyIndex': 0, 'pageIndex': 2, 'sequenceIndex': 2, 'side': 0, 'stableKey': 'u3'}
          ],
          'confirmed': [
            {'copyIndex': 0, 'pageIndex': 0, 'sequenceIndex': 0, 'side': 0, 'stableKey': 'u1'}
          ],
          'unknown': const <Object>[],
          'reasons': [
            {'code': 'PAPER', 'textAr': 'الورق المطلوب غير متوفر على الطابعة البديلة'}
          ],
          'evidenceLevel': 'PAGE',
        }),
        error: '',
        evidenceGaps: const <String>[],
      );
}
