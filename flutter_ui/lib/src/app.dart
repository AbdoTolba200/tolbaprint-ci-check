import 'package:flutter/material.dart';

import 'bridge/tolba_bridge.dart';
import '../l10n/app_localizations.dart';
import 'models/app_models.dart';
import 'navigation/app_destinations.dart';
import 'screens/about_system_screen.dart';
import 'screens/alerts_screen.dart';
import 'screens/app_shell.dart';
import 'screens/dashboard_screen.dart';
import 'screens/diagnostics_screen.dart';
import 'screens/discovery_results_screen.dart';
import 'screens/discovery_screen.dart';
import 'screens/help_support_screen.dart';
import 'screens/key_gated_assistant.dart';
import 'screens/job_history_screen.dart';
import 'screens/live_job_screen.dart';
import 'screens/manual_add_printer_screen.dart';
import 'models/first_run.dart';
import 'models/launch_request.dart';
import 'screens/quick_print_door_words.dart';
import 'screens/onboarding_screen.dart';
import 'screens/preview_screen.dart';
import 'screens/printer_details_screen.dart';
import 'screens/print_confirm_screen.dart';
import 'screens/print_setup_screen.dart';
import 'screens/print_source_screen.dart';
import 'screens/job_details_screen.dart';
import 'screens/presets_screen.dart';
import 'screens/saved_printers_screen.dart';
import 'screens/settings_screen.dart';
import 'screens/scan_center_screen.dart';
import 'models/quick_print.dart';
import 'screens/share_confirm_screen.dart';
import 'screens/splash_screen.dart';
import 'screens/web_service_screen.dart';
import 'theme/app_theme.dart';

/// Which language the app speaks, in this order and no other:
///
/// 1. a language that has been stored - by the user or by the settings screen - wins, and keeps
///    winning even if the phone's language changes later;
/// 2. nothing stored: the phone's own language, when the app speaks it;
/// 3. Arabic last, and only when the phone speaks a language this app does not have.
///
/// Arabic is the last resort, not the default. It used to be the default - the settings model
/// filled in 'ar' before anything had been stored - which meant an English phone drew Arabic until
/// the host answered, and then switched. A user on an Arabic phone must get Arabic from the first
/// frame; a user on any other phone gets their own language, or Arabic if we do not speak it.
Locale resolveAppLocale(String storedCode, Locale deviceLocale) {
  const supported = AppLocalizations.supportedLocales;
  bool speaks(String code) => supported.any((l) => l.languageCode == code);
  final stored = storedCode.trim();
  if (stored.isNotEmpty && stored != 'system' && speaks(stored)) return Locale(stored);
  if (speaks(deviceLocale.languageCode)) return Locale(deviceLocale.languageCode);
  return const Locale('ar');
}

class TolbaPrintFlutterApp extends StatefulWidget {
  const TolbaPrintFlutterApp({super.key});

  @override
  State<TolbaPrintFlutterApp> createState() => _TolbaPrintFlutterAppState();
}

class _TolbaPrintFlutterAppState extends State<TolbaPrintFlutterApp> {
  late final TolbaBridge _bridge;

  // Perf: building ThemeData is one of the heaviest operations in the app.
  // These were previously constructed TWICE inside the AnimatedBuilder builder
  // on every bridge notify — now built once (lazily) and referenced by the
  // builder. themeMode/locale still come from the bridge so toggles rebuild.
  late final ThemeData _lightTheme = buildTolbaTheme(Brightness.light);
  late final ThemeData _darkTheme = buildTolbaTheme(Brightness.dark);

  bool _ready = false;
  bool _showOnboarding = false;
  // True when the core bootstrap completed WITHOUT loading real state
  // (bridge discovery phase 'disconnected') — the splash then stays visible
  // with an honest error + retry instead of dropping into an empty shell.
  bool _bootstrapFailed = false;
  /// Owns the messenger so a share that could not be taken can say so from
  /// _takeSharedFile, which has no Scaffold of its own.
  final GlobalKey<ScaffoldMessengerState> _messengerKey =
      GlobalKey<ScaffoldMessengerState>();
  AppSection _section = AppSection.dashboard;
  /// The section a launch door asked for while onboarding was in the way. Onboarding replaces
  /// [_section] with the first-run landing when it finishes, and the intent that named the door is
  /// gone by then, so the request is kept here until onboarding ends. Null when no door is waiting.
  AppSection? _doorSection;
  /// One-shot: the next document step takes the last-document action once, because a launcher
  /// shortcut asked for it. Read and cleared by the screen that owns that action.
  bool _autoUseLastPending = false;

  @override
  void initState() {
    super.initState();
    _bridge = TolbaBridge();
    TolbaBridge.current = _bridge;
    shareArrived.addListener(_onShareArrived);
    _bridge.sharedFileDoorbell.addListener(_takeSharedFile);
    // 50.51: a door may ask for a section, the last document, or a printer (the scan shortcut asks for the scan
    // centre; the tile, the widget and the launcher shortcuts ask for the print flow).
    _bridge.launchRequest.addListener(_takeLaunchRequest);
    _bootstrap();
  }

  /// 50.51: a door asked for something. Taken once - cleared as it is read - so a rebuild cannot yank the user
  /// back to the screen a shortcut opened ten minutes ago.
  Future<void> _takeLaunchRequest() async {
    final LaunchRequestVm? request = _bridge.launchRequest.value;
    if (request == null || !mounted) return;
    _bridge.launchRequest.value = null;
    // 51.61: the door resolves its printer from the host's store; the shell's list is the snapshot it
    // bootstrapped with. A printer saved since then is named by the launch and unknown here, and
    // deciding the landing now drops the person on the document step with nothing selected - the gate
    // then has no printer to answer for. Ask once, then decide. 51.116's parking is untouched: this
    // runs inside the listener, and the door is still parked in _doorSection while !_ready.
    if (launchNeedsPrinterRefresh(
      printerId: request.printerId,
      printerKnown: _bridge.printerById(request.printerId) != null,
    )) {
      await _bridge.refreshData();
      if (!mounted) return;
    }
    final AppSection? landing = _applyLaunch(request);
    if (landing == null) return;
    setState(() {
      _section = landing;
      // Onboarding covers the shell, so a door that arrives now would be replaced by the first-run
      // landing when onboarding finishes. Keep it until then. A door can also arrive before bootstrap
      // has decided whether onboarding runs at all, which is why !_ready counts as waiting.
      if (_showOnboarding || !_ready) _doorSection = landing;
    });
  }

  /// Applies one launch and answers where it lands, or null when it asks for nothing the shell has.
  AppSection? _applyLaunch(LaunchRequestVm request) {
    final bool printerKnown = request.printerId.isNotEmpty &&
        _bridge.printerById(request.printerId) != null;
    if (printerKnown) {
      // The host saved the printer this launch names; the flow opens on it.
      _bridge.selectPrinter(request.printerId);
    }
    if (request.printLastDocument) _autoUseLastPending = true;
    // 51.61: the quick-print door's refusal, kept for the flow's first screen. A proceed or a deferral clears it:
    // neither of them has anything to say, and a line left over from an earlier launch would be a stale claim.
    quickPrintDoorRefusal.value = request.quickPrintAnswer == kQuickPrintDoorAnswerRefuse
        ? QuickPrintDoorRefusal(
            reason: request.quickPrintReason,
            printerName: request.quickPrintPrinterName,
            condition: request.quickPrintCondition,
          )
        : null;
    return landingSectionFor(
      request: request,
      hasSource: _bridge.preview.hasSource,
      printerKnown: printerKnown,
    );
  }

  /// The document step takes the shortcut's last-document action once. Same action as its own
  /// button (`_useLast`), not a second implementation of it.
  bool _takeAutoUseLast() {
    if (!_autoUseLastPending) return false;
    _autoUseLastPending = false;
    return true;
  }

  /// 50.3: the host says a file arrived from the share sheet. The flag is
  /// taken down at once so one share opens the card once.
  /// Asks the host for the waiting shared file: on the doorbell, and once after
  /// bootstrap because a share that launched the app rings no doorbell.
  Future<void> _takeSharedFile() async {
    final file = await _bridge.takePendingSharedFile();
    if (!mounted) return;
    if (file == null) {
      // A share that cannot be taken used to disappear without a word: the app
      // landed on Home and the file was gone. Say so, with the host's reason.
      final problem = _bridge.lastSharedFileError;
      if (problem.isNotEmpty) {
        final ar = _bridge.settings.languageCode != 'en';
        // This can run before the first frame (a share that launched the app),
        // when the messenger does not exist yet, so wait for the frame.
        WidgetsBinding.instance.addPostFrameCallback((_) {
          _messengerKey.currentState?.showSnackBar(
            SnackBar(
              content: Text(ar
                  ? 'وصل ملف مشترك لكن تعذّر فتحه: $problem'
                  : 'A shared file arrived but could not be opened: $problem'),
              duration: const Duration(seconds: 15),
            ),
          );
        });
      }
      return;
    }
    pendingSharedFile.value = file;
    shareArrived.value = true;
  }

  void _onShareArrived() {
    if (!shareArrived.value) return;
    shareArrived.value = false;
    if (mounted) setState(() => _section = AppSection.shareConfirm);
  }

  Future<void> _bootstrap() async {
    if (mounted) setState(() => _bootstrapFailed = false);
    await _bridge.bootstrap();
    final uiPrefs = await _bridge.getUiPrefs();
    final hasSeenOnboarding = uiPrefs['hasSeenOnboarding'] == true;
    final simpleMode = uiPrefs['simpleMode'];
    if (simpleMode is bool && simpleMode != _bridge.settings.simpleMode) {
      _bridge.updateSimpleMode(simpleMode);
    }
    // Persisted language preference (host apps that added languageCode to
    // uiPrefsSnapshot return it here; older hosts fall back to 'ar').
    final languageCode = uiPrefs['languageCode']?.toString() ?? '';
    // A blank value means no language was ever chosen; that and 'system' follow
    // the device locale, which is what a fresh install has to do.
    final normalizedLanguage =
        (languageCode == 'en' || languageCode == 'ar') ? languageCode : 'system';
    if (normalizedLanguage != _bridge.settings.languageCode) {
      _bridge.updateLanguageCode(normalizedLanguage);
    }

    if (!mounted) return;
    // Take a share that launched the app BEFORE the section is chosen, so the
    // bootstrap cannot overwrite the card with Home.
    await _takeSharedFile();
    if (!mounted) return;
    // A door that launched the app is read here as well as on the event: the host may have delivered it before
    // this shell subscribed, and the launch must not be lost because of a race it cannot see.
    final LaunchRequestVm? launched = _bridge.launchRequest.value;
    _bridge.launchRequest.value = null;
    final AppSection? launchedSection =
        launched == null ? null : _applyLaunch(launched);
    setState(() {
      // A share pre-empts first-run, always. Someone who shares a document to this app has chosen
      // it, with a file, and is waiting: a permission dialog and then onboarding in front of that
      // is the worst first impression the app can make, at the exact moment a new user decides
      // whether it works. The preview wins; onboarding waits for a session that is not a share,
      // and hasSeenOnboarding is left alone so it still runs next time.
      _showOnboarding = !hasSeenOnboarding && pendingSharedFile.value == null;
      // The scan shortcut's cold start: a door delivered while this bootstrap was still awaiting is taken by the
      // listener, which parks it in _doorSection because !_ready (:121). Clearing it here is what dropped that
      // door - the extra was read all the way through the activity and the bridge, honoured for one frame, and
      // then overwritten by the default landing. So when onboarding is off the parked door is left alone and the
      // landing below prefers it; only a door this bootstrap read itself is copied in here.
      if (_showOnboarding && launchedSection != null) {
        _doorSection = launchedSection;
      }
      _ready = true;
      // A document shared from another Android app is already prepared by
      // the native bridge; land directly in the real preview step after the
      // shell becomes available instead of making the user find it again.
      // 50.51: a door that launched the app outranks the default landing, and a shared file outranks both - the
      // file is the thing the user was doing, the door is where they wanted to be when nothing else arrived.
      _section = pendingSharedFile.value != null
          ? AppSection.shareConfirm
          // A parked door outranks the default landing for the same reason a door read here does: the user asked
          // for that screen before the shell was ready. It is only ever non-null when a door arrived during this
          // bootstrap - it starts null on a fresh AppState and is set nowhere else before this line.
          : (_doorSection ??
              launchedSection ??
              (_bridge.preview.hasSource
                  ? AppSection.preview
                  : AppSection.dashboard));
      // Real failure signal: the bridge only lands here when hydration failed.
      _bootstrapFailed = _bridge.discovery.phase == 'disconnected';
    });
  }

  Locale? _resolveLocale(String languageCode) =>
      resolveAppLocale(languageCode, WidgetsBinding.instance.platformDispatcher.locale);

  Future<void> _completeOnboarding() async {
    await _bridge.setUiPrefs(hasSeenOnboarding: true);
    if (!mounted) return;
    setState(() {
      _showOnboarding = false;
      // A door that was waiting outranks the first-run landing: the user asked for that screen before
      // onboarding appeared, and 50.51 already ranks a door above the default landing everywhere else.
      final AppSection? door = _doorSection;
      _doorSection = null;
      _section = door ??
          sectionAfterOnboarding(
            hasSource: _bridge.preview.hasSource,
            hasPrinter: _bridge.printers.isNotEmpty,
          );
    });
  }

  void _reopenOnboarding() {
    setState(() => _showOnboarding = true);
  }

  /// Help screen "getting started" CTA: clears the persisted flag through the
  /// real setUiPrefs channel, then replays the onboarding flow.
  Future<void> _replayOnboardingFromHelp() async {
    await _bridge.setUiPrefs(hasSeenOnboarding: false);
    if (!mounted) return;
    setState(() => _showOnboarding = true);
  }

  Future<void> _setSimpleMode(bool value) async {
    _bridge.updateSimpleMode(value);
    await _bridge.setUiPrefs(simpleMode: value);
  }

  @override
  void dispose() {
    shareArrived.removeListener(_onShareArrived);
    _bridge.sharedFileDoorbell.removeListener(_takeSharedFile);
    _bridge.launchRequest.removeListener(_takeLaunchRequest);
    _bridge.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: _bridge,
      builder: (context, _) {
        return MaterialApp(
          debugShowCheckedModeBanner: false,
          scaffoldMessengerKey: _messengerKey,
          title: 'TolbaPrint',
          theme: _lightTheme,
          darkTheme: _darkTheme,
          themeMode: _bridge.settings.themeMode,
          locale: _resolveLocale(_bridge.settings.languageCode),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          home: !_ready || _bootstrapFailed
              ? TolbaSplashScreen(
                  statusText: _bridge.bootstrapMessage,
                  failed: _ready && _bootstrapFailed,
                  onRetry: _bootstrap,
                )
              : _showOnboarding
                  ? TolbaOnboardingScreen(
                      pages: onboardingPages,
                      onDone: _completeOnboarding,
                    )
                  : TolbaAppShell(
                      bridge: _bridge,
                      destinations: AppDestination.defaultSet,
                      activeSection: _section,
                      pageBuilder: _buildPage,
                      setSection: (section) => setState(() => _section = section),
                    ),
        );
      },
    );
  }

  Widget _buildPage(BuildContext context, AppSection section) {
    void setSection(AppSection s) => setState(() => _section = s);
    switch (section) {
      case AppSection.dashboard:
        return DashboardScreen(bridge: _bridge, setSection: setSection);
      case AppSection.discovery:
        return DiscoveryScreen(bridge: _bridge, setSection: setSection);
      case AppSection.discoveryResults:
        return DiscoveryResultsScreen(bridge: _bridge, setSection: setSection);
      case AppSection.printerDetails:
        return PrinterDetailsScreen(bridge: _bridge);
      case AppSection.printSource:
        return PrintSourceScreen(
          bridge: _bridge,
          setSection: setSection,
          takeAutoUseLast: _takeAutoUseLast,
        );
      case AppSection.printSetup:
        return PrintSetupScreen(bridge: _bridge, setSection: setSection);
      case AppSection.presets:
        return PresetsScreen(bridge: _bridge, setSection: setSection);
      case AppSection.preview:
        return PreviewScreen(bridge: _bridge, setSection: setSection);
      case AppSection.printConfirm:
        return PrintConfirmScreen(bridge: _bridge, setSection: setSection);
      case AppSection.liveJob:
        return LiveJobScreen(bridge: _bridge);
      case AppSection.jobDetails:
        return JobDetailsScreen(bridge: _bridge, setSection: setSection);
      case AppSection.jobHistory:
        return JobHistoryScreen(bridge: _bridge, setSection: setSection);
      case AppSection.alerts:
        return AlertsScreen(bridge: _bridge, setSection: setSection);
      case AppSection.diagnostics:
        return DiagnosticsScreen(bridge: _bridge);
      case AppSection.scanCenter:
        return ScanCenterScreen(bridge: _bridge, setSection: setSection);
      case AppSection.savedPrinters:
        return SavedPrintersScreen(bridge: _bridge);
      case AppSection.manualAdd:
        // The shell's own section setter has to go in: the screen's success
        // path calls setSection to open the saved printer, so without it a
        // successful add had nowhere to send the user.
        return ManualAddPrinterScreen(bridge: _bridge, setSection: setSection);
      case AppSection.settings:
        return SettingsScreen(
          bridge: _bridge,
          onSimpleModeChanged: _setSimpleMode,
          onReplayOnboarding: _reopenOnboarding,
          setSection: setSection,
        );
      case AppSection.webService:
        return WebServiceScreen(bridge: _bridge);
      case AppSection.aiAssistant:
        return KeyGatedAssistant(bridge: _bridge, setSection: setSection);
      case AppSection.help:
        return HelpSupportScreen(
          bridge: _bridge,
          setSection: setSection,
          onReplayOnboarding: _replayOnboardingFromHelp,
        );
      case AppSection.about:
        return AboutSystemScreen(bridge: _bridge, setSection: setSection);
      case AppSection.shareConfirm:
        return ShareConfirmScreen(bridge: _bridge, setSection: setSection);
    }
  }
}
