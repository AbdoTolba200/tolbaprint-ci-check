import 'dart:async';
import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:http/http.dart' as http;

import '../models/app_models.dart';
import '../models/print_preflight.dart';
import '../models/arrival_hold.dart';
import '../models/job_group_status.dart';
import '../models/brain_models.dart';
import '../models/fault_next_fix_vm.dart';
import '../models/catalog_match_type.dart';
import '../models/catalog_profile_vm.dart';
import '../models/diagnostic_test.dart';
import '../models/engine_flags.dart';
import '../models/interrupted_send.dart';
import '../models/lost_waiting_jobs.dart';
import '../models/network_trust.dart';
import '../models/preview_summary.dart';
import '../models/printer_location.dart';
import '../models/reader_layout.dart';
import '../models/last_document.dart';
import '../models/launch_request.dart';
import '../models/margin_policy.dart';
import '../models/numeral_style.dart';
import '../models/model_match.dart';
import '../models/screen_read.dart';
import '../models/still_photo.dart';
import '../models/recovery_plan.dart';
import '../models/replacement_links.dart';
import '../models/reprint.dart';
import '../models/print_plan_record.dart';
import '../models/waste_check.dart';
import '../models/device_classification.dart';
import '../models/print_presets.dart';
import '../models/professional_options.dart';
import '../widgets/derived_identity_card.dart' show DerivedIdentityVm;
import '../models/print_service_nfc.dart';
import '../models/queue_health.dart';
import '../models/queue_rows.dart';
import '../models/quick_print.dart' show FinishedPrint, SharedFileVm;
import '../models/print_decision.dart';
import '../models/scan_outcome.dart';
import '../models/undo_hold.dart';

/// The Dart side of the app's one channel to the host.
///
/// **Tests: a test that calls [bootstrap] or [trackHeldJob] disposes the bridge in its own body, not
/// in a teardown.** The test binding checks for pending timers at the end of the body, before
/// teardowns run, so a bridge released in `addTearDown` is still holding its ticker when that check
/// fires and the failure names a timer instead of the thing under test. [dispose] cancels the ticker,
/// the hold ticker and the event subscription, so one call is the whole release. See
/// `test/NOTES_widget_pumping.md`.
class TolbaBridge extends ChangeNotifier with WidgetsBindingObserver {
  static const _channel =
      MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  // Contract: FlutterUiBridgeContract.EVENT_CHANNEL — Kotlin pushes
  // {"type": "jobs_update", "data": {"jobs": [...]}} and
  // {"type": "monitoring_snapshot", "data": {"printersChecked", "jobsUpdated", "summary"}}.
  // Not every event nests, though: url_fetch_progress and undo_hold_failed carry their keys at the
  // top of the map, so a handler reads the map that has them rather than assuming `data`.
  static const _eventsChannel = EventChannel('com.mtolba.printerhubpro/events');
  static const _eventJobsUpdate = 'jobs_update';
  static const _eventMonitoringSnapshot = 'monitoring_snapshot';
  static const _eventSharedLink = 'shared_link';
  static const _eventUndoHoldFailed = 'undo_hold_failed';
  static const _eventNfcTag = 'nfc_tag';
  static const _eventSharedFile = 'shared_file';
  // One launch, from any of the app's doors: the section the door named, whether it asked for the
  // last document, and the printer the host saved for a tag or a link. See LaunchRequestVm.
  static const _eventLaunchRequest = 'launch_request';
  static const _eventCatalogRefresh = 'catalog_refresh';
  // 52f: a link download's progress. This one arrives flat - type, token, bytes and total at the top
  // of the map - not wrapped in 'data' like the others, so it is read from raw and not from data.
  // A listener that looked under 'data' would hear the event and see nothing.
  static const _eventUrlFetchProgress = 'url_fetch_progress';
  // 50.32-50.37: a hold's signal and its state. These arrive flat as well - the hold id, the kind and
  // the name are at the top of the map - so they are read from raw, never from data.
  static const _eventHoldSignal = 'hold_signal';
  static const _eventHoldState = 'hold_state';

  /// Spec 42.4/H9: what the last `startDiscovery` sweep did. Null until a scan
  /// asked, and cleared at the start of every scan so a stale truncation can
  /// never be shown for a sweep that has not run yet.
  ScanOutcomeVm? _lastScanOutcome;
  ScanOutcomeVm? get lastScanOutcome => _lastScanOutcome;

  /// Doorbell for a shared link: the event carries no URL, so the UI takes the
  /// pending link itself (`takePendingSharedLink`). Incremented once per event.
  final ValueNotifier<int> sharedLinkDoorbell = ValueNotifier<int>(0);

  /// Doorbell for a shared file (50.3): no data in the event, the UI takes the
  /// pending file itself (`takePendingSharedFile`).
  final ValueNotifier<int> sharedFileDoorbell = ValueNotifier<int>(0);

  /// 50.51: the launch the host read - a shortcut, the tile, the widget, a tag or a link. Null means no request,
  /// never a default screen. The shell takes it (reads and clears it), so one door opens one screen once.
  final ValueNotifier<LaunchRequestVm?> launchRequest =
      ValueNotifier<LaunchRequestVm?>(null);

  /// Doorbell for a catalog check (50.4/50.5 provenance): the event says only
  /// that a check landed or failed, so the card re-reads `getCatalogInfo`
  /// itself. Incremented once per event.
  final ValueNotifier<int> catalogRefreshTick = ValueNotifier<int>(0);

  /// 50.18: bumped when the printer facts may have changed under the capability
  /// summary cards (a discovery sweep finished). The card reads its sentence
  /// again on this, so a rescan cannot leave the previous capabilities on
  /// screen for the user to act on.
  final ValueNotifier<int> capabilityTick = ValueNotifier<int>(0);

  /// The last `undo_hold_failed` event: {holdId, failureCode}. A hold that fails
  /// while dispatching announces itself here; the card refreshes on it instead of
  /// waiting for its next poll.
  final ValueNotifier<Map<String, dynamic>?> undoHoldFailure = ValueNotifier(null);

  /// The last NFC tag read while listening (row 3.1). Null until a tag is tapped.
  final ValueNotifier<NfcTagVm?> nfcTag = ValueNotifier<NfcTagVm?>(null);

  /// 52f: the last progress line of a link download: {token, bytes, total}. [total] is null when the
  /// server did not say - never 0, because "0 of 0" reads as a finished download and a server that
  /// sends no length is not that. Null here means no download has reported yet.
  final ValueNotifier<Map<String, dynamic>?> urlFetchProgress = ValueNotifier(null);

  /// True while a print submit is in flight. The shared-link intake reads it so
  /// it never opens a sheet on top of a submit; the confirm screen is the only
  /// writer, so there is no second source of truth.
  final ValueNotifier<bool> submitInFlight = ValueNotifier<bool>(false);

  /// How many submits are in flight. A resend from inside a submit must not clear
  /// the flag while the outer submit is still finishing, so the depth is counted
  /// and [submitInFlight] only turns false at zero.
  int _submitDepth = 0;

  /// Marks a submit as started. Always paired with [endSubmit] in a `finally`, so
  /// a return or a throw cannot leave the flag stuck at true.
  void beginSubmit() {
    _submitDepth++;
    if (!submitInFlight.value) submitInFlight.value = true;
  }

  void endSubmit() {
    if (_submitDepth > 0) _submitDepth--;
    if (_submitDepth == 0 && submitInFlight.value) submitInFlight.value = false;
  }

  /// The app's one bridge instance, for callers that are not widgets (row 52.23's article fetch).
  /// Null in tests and before the app starts; a caller that finds it null reports a failure.
  static TolbaBridge? current;

  TolbaBridge() {
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    final resumed = state == AppLifecycleState.resumed;
    if (resumed == _appInForeground) return;
    _appInForeground = resumed;
    if (resumed) {
      // Refresh immediately on return to foreground so printers/jobs are not stale.
      _tick();
    }
  }

  final bool _useMockData = false;
  bool _appInForeground = true;

  /// Spec 8.48-8.52: the multi-document job as the core reports it (documents in order, job totals,
  /// warnings). Empty until a document is added; nothing here is invented when the core says unknown.
  Map<String, dynamic> _printJob = const <String, dynamic>{};
  Map<String, dynamic> get printJob => _printJob;
  String _appVersion = '';
  String bootstrapMessage = 'Connecting to the core.';

  /// The last exception the bridge caught, kept for diagnostics only. It is never rendered: an
  /// exception's toString() is a class name and a channel name, not a sentence a person can read,
  /// and the screens show their own keyed line instead (see bootstrapMessage and the
  /// 'setup_unavailable' warning in print_setup_screen.dart).
  String lastBridgeError = '';
  DiscoveryProgressVm _progress = const DiscoveryProgressVm(
    phase: 'bootstrap',
    scannedCount: 0,
    candidateCount: 0,
    confirmedCount: 0,
    currentTarget: '',
    message: '',
  );
  List<PrinterSummaryVm> _printers = const [];
  List<JobVm> _jobs = const [];
  List<AlertVm> _alerts = const [];
  String? _selectedPrinterId;
  String? _selectedJobId;
  String? _selectedPrintSource;
  final Map<String, dynamic> _printDraft = <String, dynamic>{};
  PreviewStateVm _preview = const PreviewStateVm(
    hasSource: false,
    previewKind: 'none',
    fileName: '',
    mimeType: '',
    sizeBytes: -1,
    pageSelectionSupported: false,
    totalPages: 0,
    selectedPages: [],
    pageRange: 'All',
    canSubmit: false,
    previewAvailable: false,
    // Nothing is known before the first bootstrap, so this carries no copy at all. The words for
    // "not checked yet" and for "no document" both belong to the screens, through l10n.
    userMessage: '',
    technicalMessage: '',
  );
  AppSettingsVm _settings = const AppSettingsVm(
    themeMode: ThemeMode.dark,
    simpleMode: true,
    // 'system' follows the device locale until the user picks a language.
    languageCode: 'system',
    discoveryProfile: 'balanced',
    preferredProtocol: 'auto',
    aiProvider: '',
  );
  WebServiceVm _webService = const WebServiceVm(
    running: false,
    url: 'http://127.0.0.1:18737',
    pairingRequired: true,
    connectedClients: 0,
    lastInboundFile: '',
  );

  Timer? _ticker;
  StreamSubscription<dynamic>? _eventsSub;
  // True once the EventChannel delivered at least one live event. Polling
  // stays at 15s until then and drops back if the stream errors.
  bool _eventsHealthy = false;
  String lastMonitorSummary = '';

  List<PrinterSummaryVm> get printers => _printers;

  /// False until the core has answered about the print source at least once.
  bool get previewKnown => _preview.known;
  List<JobVm> get jobs => _jobs;
  List<AlertVm> get alerts => _alerts;
  AppSettingsVm get settings => _settings;
  DiscoveryProgressVm get discovery => _progress;
  WebServiceVm get webService => _webService;
  bool get useMockData => _useMockData;
  String get appVersion => _appVersion;
  String? get selectedPrinterId => _selectedPrinterId;
  String? get selectedJobId => _selectedJobId;
  String? get selectedPrintSource => _selectedPrintSource;
  PreviewStateVm get preview => _preview;

  /// 8.30: the host's own Office route note for the file on screen, printed verbatim by the screen.
  /// Empty when the file is not an Office file, when no printer is selected, or when the host could
  /// not answer - the screen then keeps its own message and this class invents nothing.
  String _officeNote = '';
  String _officeRoute = '';
  /// 38.21: whether the host's own policy still wants the user's answer before the file is replaced
  /// by its text. Null when the host did not say - an older host, or the recorded-outcome answer for
  /// a job that already ran - and then the screen falls back to asking on any TEXT route, which is
  /// the side that cannot print something the user did not agree to.
  bool? _officeNeedsApproval;
  /// 50.85: the name of the sentence the host wants shown, and the values that sentence speaks. The host
  /// decides the route; this class words nothing and derives no key from the route name it was given.
  /// Empty when the host sent no key - an older host - and the screen then words the route it named, or
  /// shows the host's own sentence.
  String _officeNoteKey = '';
  Map<String, String> _officeNoteParams = const <String, String>{};
  String get officeNote => _officeNote;
  String get officeRoute => _officeRoute;
  bool? get officeNeedsApproval => _officeNeedsApproval;
  String get officeNoteKey => _officeNoteKey;
  Map<String, String> get officeNoteParams => _officeNoteParams;

  /// 8.30: ask the host for the Office route note of [fileName] on the selected printer. The host
  /// makes the decision (the same one the send makes); this class never derives a sentence from an
  /// extension list of its own.
  Future<void> refreshOfficeNote(String fileName) async {
    final printerId = _selectedPrinterId ?? '';
    var note = '';
    var route = '';
    var noteKey = '';
    var noteParams = const <String, String>{};
    bool? needsApproval;
    if (fileName.isNotEmpty && printerId.isNotEmpty && !kIsWeb) {
      try {
        final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
          'officeRouteNote',
          {'fileName': fileName, 'printerId': printerId},
        );
        if (raw != null && raw['ok'] == true) {
          note = (raw['note'] as String?) ?? '';
          route = (raw['route'] as String?) ?? '';
          // 38.21: the host's own answer to "does this still need the user's yes", sent beside the
          // route and the note so the screen asks the question that decision produced. Absent stays
          // absent: this class never turns "the host did not say" into a policy of its own.
          needsApproval = raw['needsUserApproval'] as bool?;
          // 50.85: the host names the sentence and sends the values it speaks; absent stays absent, so a
          // host that words its own sentence still reaches the screen verbatim.
          noteKey = (raw['noteKey'] as String?) ?? '';
          final rawParams = raw['noteParams'];
          if (rawParams is Map) {
            noteParams = <String, String>{
              for (final entry in rawParams.entries)
                if (entry.value != null) '${entry.key}': '${entry.value}',
            };
          }
        }
      } catch (_) {
        note = '';
        route = '';
        noteKey = '';
        noteParams = const <String, String>{};
        needsApproval = null;
      }
    }
    if (note == _officeNote &&
        route == _officeRoute &&
        needsApproval == _officeNeedsApproval &&
        noteKey == _officeNoteKey &&
        mapEquals(noteParams, _officeNoteParams)) {
      return;
    }
    _officeNote = note;
    _officeRoute = route;
    _officeNeedsApproval = needsApproval;
    _officeNoteKey = noteKey;
    _officeNoteParams = noteParams;
    _scheduleNotify();
  }

  Map<String, dynamic> get printDraft => Map<String, dynamic>.from(_printDraft);

  Uri _apiUri(String path) {
    if (kIsWeb) {
      return Uri.base.resolve(path.startsWith('/') ? path.substring(1) : path);
    }
    return Uri.parse(
        'http://127.0.0.1:18737${path.startsWith('/') ? path : '/$path'}');
  }

  // ---- Notify coalescing (perf) --------------------------------------------
  // Every notification rebuilds the whole MaterialApp (app.dart's root
  // AnimatedBuilder listens on this bridge). Bursts — a poll tick landing in
  // the same turn as an event or a user action — previously fired several
  // full-app rebuilds back to back. All internal call sites go through
  // [_scheduleNotify]: the first call schedules ONE microtask, later calls in
  // the same turn are absorbed, and listeners get a single fresh notification
  // once the synchronous work settles. Parsing/event/polling logic, the
  // public API (notifyListeners stays available via ChangeNotifier) and
  // message strings are untouched.
  bool _notifyPending = false;
  bool _disposed = false;

  void _scheduleNotify() {
    if (_notifyPending || _disposed) return;
    _notifyPending = true;
    scheduleMicrotask(() {
      _notifyPending = false;
      if (!_disposed) notifyListeners();
    });
  }

  Future<Map<String, dynamic>?> _getJson(String path) async {
    final response = await http
        .get(_apiUri(path), headers: const {'Accept': 'application/json'});
    if (response.statusCode < 200 || response.statusCode >= 300) {
      throw Exception('HTTP ${response.statusCode} for $path');
    }
    final body = jsonDecode(response.body);
    return body is Map<String, dynamic> ? body : null;
  }

  Future<List<dynamic>> _getJsonListFromEnvelope(
      String path, String key) async {
    final json = await _getJson(path);
    if (json == null) return const [];
    final list = json[key];
    return list is List ? list : const [];
  }

  Future<void> bootstrap() async {
    bootstrapMessage = 'Loading the real printer and job state.';
    _scheduleNotify();

    bool hydrated = false;
    Object? bootstrapError;

    if (kIsWeb) {
      try {
        await _hydrateFromHttp();
        hydrated = true;
      } catch (e) {
        bootstrapError = e;
      }
    }

    if (!hydrated && !kIsWeb) {
      try {
        // Before getBootstrap: otherwise the old path takes a shared file first
        // and the card never sees it.
        await setQuickPrintCardAvailable(true);
        final result =
            await _channel.invokeMethod<Map<dynamic, dynamic>>('getBootstrap');
        if (result != null) {
          _hydrateBootstrap(result);
          hydrated = true;
          unawaited(loadNumeralStyle());
        }
      } catch (e) {
        bootstrapError = e;
      }
    }

    if (hydrated) {
      bootstrapMessage = 'Loaded real data from the core.';
    } else {
      // The banner carries the app's own keyed sentence; the host's exception text is a
      // PlatformException dump, so it goes to diagnostics and not into anything drawn.
      bootstrapMessage = '';
      if (bootstrapError != null) lastBridgeError = bootstrapError.toString();
      _progress = DiscoveryProgressVm(
        phase: 'disconnected',
        scannedCount: _printers.length,
        candidateCount: _printers.length,
        confirmedCount: _printers
            .where((p) => p.onlineState.toUpperCase() == 'ONLINE')
            .length,
        currentTarget: '',
        message: '',
        messageKey: 'disconnected',
        // Not the bridge's own progress sentence: the banner carries the app's keyed line, and a
        // second, self-written status string beside it is a developer note on a user surface.
        messageDetail: null,
        timeline: const [
          'No mock fallback was used.',
          'Connect app core to load truthful runtime state.'
        ],
      );
    }

    await refreshPreviewState(silent: true);
    _alerts = _deriveAlertsFromLiveState();
    _openEventChannel();
    _startPolling();
    unawaited(_loadArrivalHoldsOnStart());
    _scheduleNotify();
  }

  /// Live events from the Kotlin monitor service. Polling remains as a
  /// reconciliation fallback: 30s while events flow, 15s when the stream is
  /// missing/erroring so a dead channel never freezes the UI. Safe to call
  /// again (splash retry re-runs bootstrap) — the old subscription is closed
  /// first so listeners never double up.
  void _openEventChannel() {
    if (kIsWeb) return;
    _eventsSub?.cancel();
    _eventsSub = null;
    try {
      _eventsSub = _eventsChannel.receiveBroadcastStream().listen(
            _handleBridgeEvent,
            onError: (Object _) => _setEventsHealth(false),
            cancelOnError: false,
          );
    } catch (_) {
      _setEventsHealth(false);
    }
  }

  void _setEventsHealth(bool healthy) {
    if (_eventsHealthy == healthy) return;
    _eventsHealthy = healthy;
    _startPolling();
  }

  void _startPolling() {
    // A disposed bridge must not arm a timer. dispose() cancels _ticker once, but anything that
    // arrives afterwards - an event, a tick already in flight - goes through _setEventsHealth and
    // back here, which re-armed a 15-second poll on a dead object. Every other re-arming path in
    // this class already checks _disposed (trackHeldJob :3129, _onHoldFailure :3147); this one did
    // not, and it is the only one that did not.
    if (_disposed) return;
    _ticker?.cancel();
    _ticker = Timer.periodic(
      Duration(seconds: _eventsHealthy ? 30 : 15),
      (_) => _tick(),
    );
  }

  void _handleBridgeEvent(Object? raw) {
    try {
      if (raw is! Map) return;
      final type = raw['type']?.toString();
      final data = raw['data'];
      switch (type) {
        case _eventJobsUpdate:
          final jobMaps = data is Map ? data['jobs'] as List? : null;
          if (jobMaps != null) {
            _jobs = jobMaps
                .whereType<Map>()
                .map((e) => JobVm.fromMap(e))
                .toList(growable: false);
            _alerts = _deriveAlertsFromLiveState();
          }
          _setEventsHealth(true);
          break;
        case _eventUndoHoldFailed:
          // 62c/62d: this event is sent FLAT - type, holdId and failureCode at the top of the map
          // (FlutterFrontendActivity.kt:5089-5096) - the way url_fetch_progress above is. Reading
          // only `data` dropped every one of them, so this listener never fired and a hold that
          // failed during dispatch was never noticed. Read the map that carries the id, and keep
          // the nested shape working for any sender that wraps it.
          final holdMap = (data is Map && data['holdId'] != null) ? data : raw;
          final failedHoldId = '${holdMap['holdId'] ?? ''}';
          // No hold id is not a failure of any hold: it must not wake the watcher to poll for one.
          if (failedHoldId.isNotEmpty) {
            undoHoldFailure.value = {
              'holdId': failedHoldId,
              'failureCode': '${holdMap['failureCode'] ?? ''}',
            };
          }
          _setEventsHealth(true);
          break;
        case _eventNfcTag:
          if (data is Map) nfcTag.value = NfcTagVm.fromMap(data);
          _setEventsHealth(true);
          break;
        case _eventLaunchRequest:
          // 50.51: a door asked for something. A section name the shell does not have opens nothing, rather than
          // the wrong screen - AppSection.scanCenter is a document scan, and nothing here may fall back to a
          // default. A request that asks for nothing at all is dropped rather than opening a screen.
          final LaunchRequestVm request = LaunchRequestVm.fromMap(
              data is Map ? data : const <dynamic, dynamic>{});
          if (!request.asksForNothing) launchRequest.value = request;
          _setEventsHealth(true);
          break;
        case _eventSharedFile:
          sharedFileDoorbell.value++;
          _setEventsHealth(true);
          break;
        case _eventSharedLink:
          // Doorbell only: no URL in the payload. The intake takes the link.
          sharedLinkDoorbell.value++;
          _setEventsHealth(true);
          break;
        case _eventCatalogRefresh:
          // The event carries no counts, no hash and no date: it only says a
          // check landed or failed. The card re-reads the facts.
          catalogRefreshTick.value++;
          _setEventsHealth(true);
          break;
        case _eventUrlFetchProgress:
          // Flat payload (see the constant): the token, bytes and total are at the top of the map.
          urlFetchProgress.value = <String, dynamic>{
            'token': raw['token']?.toString() ?? '',
            'bytes': raw['bytes'],
            'total': raw['total'],
          };
          _setEventsHealth(true);
          break;
        case _eventMonitoringSnapshot:
          if (data is Map) {
            lastMonitorSummary = data['summary']?.toString() ?? '';
          }
          _setEventsHealth(true);
          break;
        case _eventHoldSignal:
          _onArrivalHoldSignal(raw);
          _setEventsHealth(true);
          break;
        case _eventHoldState:
          _onArrivalHoldState(raw);
          _setEventsHealth(true);
          break;
        default:
          // Unknown event type — ignore, never crash.
          break;
      }
      _scheduleNotify();
    } catch (_) {
      // A malformed event payload must never take the UI down.
    }
  }

  Future<void> _hydrateFromHttp() async {
    final overview = await _getJson('/api/overview');
    final printersRaw =
        await _getJsonListFromEnvelope('/api/printers', 'printers');
    final jobsRaw = await _getJsonListFromEnvelope('/api/jobs', 'jobs');
    final webState = await _getJson('/api/web/state');

    _printers = printersRaw
        .map((e) => _printerFromWebMap(Map<String, dynamic>.from(e as Map)))
        .toList(growable: false);
    _jobs = jobsRaw
        .map((e) => _jobFromWebMap(Map<String, dynamic>.from(e as Map)))
        .toList(growable: false);

    _progress = DiscoveryProgressVm(
      phase: 'live-monitor',
      scannedCount:
          (overview?['printersTotal'] as num?)?.toInt() ?? _printers.length,
      candidateCount: _printers.length,
      confirmedCount: (overview?['printersOnline'] as num?)?.toInt() ??
          _printers
              .where((p) => p.onlineState.toUpperCase() == 'ONLINE')
              .length,
      currentTarget: _printers.isNotEmpty
          ? (_printers.first.ipAddress.isNotEmpty
              ? _printers.first.ipAddress
              : _printers.first.displayName)
          : '',
      message: '',
      messageKey: 'connected',
      timeline: const [
        'Loaded live printers list.',
        'Loaded live jobs history.',
        'No synthetic fallback data.',
      ],
    );

    _webService = WebServiceVm(
      enabled: (webState?['enabled'] ?? webState?['running']) == true,
      running: webState?['running'] == true,
      url: Uri.base.origin,
      port: (webState?['port'] as num?)?.toInt(),
      pairingRequired: webState?['pairingRequired'] == true,
      connectedClients: (webState?['connectedClients'] as num?)?.toInt() ?? 0,
      lastInboundFile: webState?['lastInboundFile']?.toString() ?? '',
    );
  }

  void _hydrateBootstrap(Map<dynamic, dynamic> raw) {
    final printerMaps = (raw['printers'] as List?) ?? const [];
    _printers = printerMaps
        .map((e) => PrinterSummaryVm.fromMap(e as Map))
        .toList(growable: false);

    final progressRaw = raw['discovery'];
    if (progressRaw is Map) {
      _progress = DiscoveryProgressVm.fromMap(progressRaw);
    } else {
      _progress = DiscoveryProgressVm(
        phase: _printers.isEmpty ? 'idle' : 'connected',
        scannedCount: _printers.length,
        candidateCount: _printers.length,
        confirmedCount: _printers
            .where((p) => p.onlineState.toUpperCase() == 'ONLINE')
            .length,
        currentTarget: _printers.isNotEmpty ? _printers.first.ipAddress : '',
        message: 'Bridge loaded Android bootstrap data.',
      );
    }

    final jobMaps = (raw['jobs'] as List?) ?? const [];
    _jobs = jobMaps.map((e) => JobVm.fromMap(e as Map)).toList(growable: false);

    final previewRaw = raw['preview'];
    if (previewRaw is Map) {
      _preview = PreviewStateVm.fromMap(previewRaw);
      _selectedPrintSource = _preview.fileName.isNotEmpty
          ? _preview.fileName
          : _selectedPrintSource;
    }

    final settingsRaw = raw['settings'];
    if (settingsRaw is Map) {
      // previous: keep the last languageCode/webService when the snapshot
      // omits those keys (M1 — never reset language to 'ar').
      _settings = AppSettingsVm.fromMap(settingsRaw, previous: _settings);
      // M6: hydrate the web service card from the bootstrap/settings payload
      // in native mode too (absent key keeps the last known state).
      final webFromSettings = _settings.webService;
      if (webFromSettings != null) {
        _webService = webFromSettings;
      }
    }

    _appVersion = raw['appVersion']?.toString() ?? '';
  }

  PrinterSummaryVm _printerFromWebMap(Map<String, dynamic> map) {
    final onlineTruth = map['onlineTruth']?.toString() ?? 'UNKNOWN';
    final imageUrl =
        (map['catalogImageUrl'] ?? map['imageUrl'] ?? '').toString();
    // The date the host checked the catalogue entry behind that picture. Absent or zero means the
    // entry has no recorded provenance, and the policy refuses to render it.
    final imageCheckedAtMs =
        int.tryParse((map['catalogResolvedAt'] ?? '0').toString()) ?? 0;
    final catalogModel = (map['catalogModelName'] ?? '').toString();
    final model = catalogModel.isNotEmpty
        ? catalogModel
        : (map['model']?.toString() ?? '');
    final recommendation =
        (map['recommendedAction'] ?? map['smartRecommendation'] ?? '')
            .toString();
    final catalogMatchType = catalogMatchTypeOf((map['catalogSource'] ?? '').toString());
    final imageAssetKey = _fallbackImageAssetKey(map);

    return PrinterSummaryVm(
      id: map['id']?.toString() ?? '',
      displayName: (map['name'] ?? map['displayName'] ?? 'Printer').toString(),
      vendor: ((map['vendorProfile'] ?? '').toString().isNotEmpty)
          ? map['vendorProfile'].toString()
          : (map['vendor']?.toString() ?? ''),
      model: model,
      family: map['modelProfileKey']?.toString() ?? '',
      imageUrl: imageUrl,
      imageAssetKey: imageAssetKey,
      imageCheckedAtMs: imageCheckedAtMs,
      onlineState: onlineTruth,
      readinessState: ((map['statusSummary'] ?? map['readinessState'] ?? '')
              .toString()
              .isNotEmpty)
          ? (map['statusSummary'] ?? map['readinessState']).toString()
          : (map['status']?.toString() ?? 'UNKNOWN'),
      // §51.21: the label is the core band's, read from the bridge. The Dart side used to
      // recompute it from reachability alone, so a device that was merely online read
      // "Confirmed" whatever its evidence said.
      confidenceLabel: (map['confidenceLabel'] ?? '').toString(),
      confidenceBand: (map['confidenceBand'] ?? '').toString(),
      // Missing compatibility evidence is unknown, not an inferred 92/65%.
      confidenceScore:
          ((map['compatibilityScore'] as num?)?.toDouble() ?? 0) / 100.0,
      connectionKind:
          ((map['endpointClassification'] ?? '').toString().isNotEmpty)
              ? map['endpointClassification'].toString()
              : ((map['connectionType'] ?? '').toString().isNotEmpty
                  ? map['connectionType'].toString()
                  : 'network'),
      primaryProtocol: _inferProtocol(map),
      ipAddress: _ipWithPort(map),
      lastSeenText:
          map['lastSeen']?.toString() ?? map['lastSeenText']?.toString() ?? '',
      hasConsumables: (map['tonerStatus'] ?? '').toString().isNotEmpty,
      hasTrayData: (map['trayStatusJson'] ?? '').toString().isNotEmpty,
      hasLiveStatus: (map['statusSummary'] ?? map['lastStatusDetails'] ?? '')
          .toString()
          .isNotEmpty,
      catalogMatchType: catalogMatchType,
      catalogMatchConfidence: ((map['catalogMatchConfidence'] as num?)
                  ?.toDouble() ??
              (((map['compatibilityScore'] as num?)?.toDouble() ?? 0) / 100.0))
          .clamp(0.0, 1.0)
          .toDouble(),
      catalogDisplayLabel: model.isNotEmpty
          ? model
          : ((map['vendorProfile'] ?? map['brandHint'] ?? 'Generic Printer')
              .toString()),
      visualRepresentative: catalogMatchType != 'exact_model',
      statusHint: map['statusSummary']?.toString() ??
          map['endpointReason']?.toString() ??
          '',
      tonerSummary: map['tonerStatus']?.toString() ?? '',
      paperSummary: map['paperStatus']?.toString() ?? '',
      liveMessage: map['statusSummary']?.toString() ??
          map['lastStatusDetails']?.toString() ??
          '',
      // V2 mapper parity: these keys flow through when the web backend sends
      // them (absent → honest empty/false defaults, never fabricated).
      recommendedAction: recommendation,
      isDefault: map['isDefault'] == true,
      isFavorite: map['isFavorite'] == true,
      inkLevelsJson: (map['inkLevelsJson'] ?? '').toString(),
      trayStatusJson: (map['trayStatusJson'] ?? '').toString(),
      printerCategory: (map['printerCategory'] ?? '').toString(),
    );
  }

  String _fallbackImageAssetKey(Map<String, dynamic> map) {
    final explicit =
        (map['deviceImageHint'] ?? map['imageAssetKey'] ?? '').toString();
    if (explicit.isNotEmpty) return explicit;
    final text = [
      map['catalogModelName'],
      map['model'],
      map['vendorProfile'],
      map['brandHint'],
      map['deviceKind']
    ].whereType<String>().join(' ').toLowerCase();

    if (text.contains('laser') || text.contains('laserjet'))
      return 'laser-office';
    if (text.contains('ecotank') ||
        text.contains('officejet') ||
        text.contains('ink')) return 'inktank';
    if (text.contains('pixma') || text.contains('photo')) return 'photo-pixma';
    if (text.contains('mfp') ||
        text.contains('multifunction') ||
        text.contains('imagerunner')) return 'mfp-enterprise';
    if (text.contains('label') ||
        text.contains('zebra') ||
        text.contains('thermal')) return 'label-thermal';
    return 'generic';
  }

  String _inferProtocol(Map<String, dynamic> map) {
    final explicit =
        (map['defaultProtocol'] ?? map['primaryProtocol'] ?? '').toString();
    if (explicit.isNotEmpty && explicit.toUpperCase() != 'AUTO')
      return explicit;
    final endpoint = (map['endpointPath'] ?? '').toString().toLowerCase();
    final classification =
        (map['endpointClassification'] ?? map['classification'] ?? '')
            .toString()
            .toLowerCase();
    final detectedProtocols = (map['detectedProtocols'] as List?)
            ?.map((e) => e.toString().toUpperCase())
            .toList(growable: false) ??
        const <String>[];
    if (detectedProtocols.any((p) => p.contains('IPP'))) return 'IPP';
    if (detectedProtocols
        .any((p) => p.contains('RAW') || p.contains('JETDIRECT'))) return 'RAW';
    if (detectedProtocols.any((p) => p.contains('LPD'))) return 'LPD';
    if (classification.contains('ipp')) return 'IPP';
    if (classification.contains('raw') || classification.contains('jetdirect'))
      return 'RAW';
    if (classification.contains('lpd')) return 'LPD';
    final port = (map['endpointPort'] as num?)?.toInt() ?? 0;
    if (endpoint.contains('ipp') && port == 631) {
      return 'IPP';
    }
    if (const [9100, 9101, 9102, 9103, 9104, 9105, 19100].contains(port))
      return 'RAW';
    if (const [515, 1515, 20515].contains(port)) return 'LPD';
    return 'AUTO';
  }

  String _ipWithPort(Map<String, dynamic> map) {
    final host = (map['ip'] ?? map['endpointHost'] ?? '').toString();
    final port = (map['endpointPort'] as num?)?.toInt() ?? 0;
    if (host.isEmpty) return '';
    return port > 0 && !host.contains(':') ? '$host:$port' : host;
  }

  JobVm _jobFromWebMap(Map<String, dynamic> map) {
    final totalPages =
        ((map['pageCount'] as num?)?.toInt() ?? 1).clamp(1, 9999);
    final progress =
        jobProgressFromMap(map, key: 'progressPercent', scale: 100);
    final pagesPrinted = progress == null
        ? 0
        : (totalPages * progress).round().clamp(0, totalPages);
    final lifecycle = (map['lifecycleState']?.toString() ??
            map['status']?.toString() ??
            'queued')
        .toLowerCase();
    final normalized = lifecycle == 'spooling' ? 'processing' : lifecycle;
    final backendCanRetry =
        map.containsKey('canRetry') ? map['canRetry'] == true : null;
    final backendCanCancel =
        map.containsKey('canCancel') ? map['canCancel'] == true : null;
    return JobVm(
      id: map['id']?.toString() ?? '',
      traceId: map['traceId']?.toString() ?? '',
      submissionKey: map['submissionKey']?.toString() ?? '',
      documentName: map['documentName']?.toString() ?? 'Document',
      printerName: map['printerName']?.toString() ?? 'Printer',
      status: normalized,
      protocol: map['protocolUsed']?.toString() ??
          map['protocol']?.toString() ??
          'AUTO',
      createdAtText: map['createdAt']?.toString() ??
          map['createdAtText']?.toString() ??
          '',
      fileType: map['fileType']?.toString() ?? '',
      pagesPrinted: pagesPrinted,
      totalPages: totalPages,
      progress: progress,
      explanation:
          map['message']?.toString() ?? map['explanation']?.toString() ?? '',
      failureReason: normalized == 'failed'
          ? (map['message']?.toString() ??
              map['failureReason']?.toString() ??
              '')
          : '',
      canRetry: backendCanRetry ?? normalized == 'failed',
      canCancel: backendCanCancel ??
          const ['queued', 'submitted', 'processing', 'printing']
              .contains(normalized),
    );
  }

  /// One alert per printer with a non-empty [PrinterSummaryVm.recommendedAction]
  /// — no cap, no synthesized conditions (V2 §4). Empty recommendedAction
  /// means the backend found nothing actionable and NO alert is emitted.
  List<AlertVm> _deriveAlertsFromLiveState() {
    final alerts = <AlertVm>[];
    for (final p in _printers) {
      if (p.recommendedAction.isEmpty) continue;
      alerts.add(
        AlertVm(
          id: 'alert_${p.id}',
          title: p.displayName,
          summary: p.recommendedAction,
          severity: _alertSeverityFor(p),
          technicalDetails:
              'Protocol=${p.primaryProtocol} | IP=${p.ipAddress} | Match=${p.catalogMatchType}',
          actions: const ['Open details', 'Run diagnostics'],
          targetSection: 'printerDetails',
        ),
      );
    }
    return alerts;
  }

  /// Severity follows the printer's truth state, not the free-text action:
  /// confirmed-dead/unreachable printers escalate to critical, confirmed
  /// online ones stay informational, everything else warns.
  String _alertSeverityFor(PrinterSummaryVm p) {
    final state = p.onlineState.toUpperCase();
    final readiness = p.readinessState.toUpperCase();
    if (state == 'OFFLINE' ||
        state == 'UNREACHABLE' ||
        readiness == 'FAILED' ||
        readiness == 'ERROR') {
      return 'critical';
    }
    if (state == 'ONLINE') return 'info';
    return 'warning';
  }

  /// Light refresh of live data (printers, jobs, discovery) without a network scan.
  Future<void> refreshData() => _tick();

  Future<void> _tick() async {
    if (!_appInForeground) return;
    try {
      if (kIsWeb) {
        await _hydrateFromHttp();
      } else {
        final printersRaw =
            await _channel.invokeMethod<List<dynamic>>('getPrinters');
        if (printersRaw != null) {
          _printers = printersRaw
              .map((e) => PrinterSummaryVm.fromMap(e as Map))
              .toList(growable: false);
        }
        final jobsRaw = await _channel.invokeMethod<List<dynamic>>('getJobs');
        if (jobsRaw != null) {
          _jobs = jobsRaw
              .map((e) => JobVm.fromMap(e as Map))
              .toList(growable: false);
        }

        final discoveryRaw = await _channel
            .invokeMethod<Map<dynamic, dynamic>>('getDiscoveryState');
        if (discoveryRaw != null) {
          _progress = DiscoveryProgressVm.fromMap(discoveryRaw);
        }
      }
      _alerts = _deriveAlertsFromLiveState();
    } catch (e) {
      bootstrapMessage = 'Could not refresh live state: $e';
    }
    _tickArrivalHolds();
    _scheduleNotify();
  }

  Future<void> startDiscovery() async {
    _progress = DiscoveryProgressVm(
      phase: 'scanning',
      scannedCount: _progress.scannedCount,
      candidateCount: _progress.candidateCount,
      confirmedCount: _progress.confirmedCount,
      currentTarget: _progress.currentTarget,
      message: '',
      timeline: const ['Scan requested from core'],
    );
    _scheduleNotify();

    _lastScanOutcome = null;
    if (!kIsWeb) {
      try {
        final reply = await _channel.invokeMethod<Object?>('startDiscovery');
        _lastScanOutcome = ScanOutcomeVm.fromMap(reply);
        _scheduleNotify();
      } catch (e) {
        bootstrapMessage = 'Could not start discovery: $e';
      }
    }

    // 50.18: a sweep is exactly when capabilities can change, so the summary
    // cards are told to regenerate instead of keeping the old sentence.
    capabilityTick.value++;
    await _tick();
  }

  /// Marks [printerId] as the printer shown by detail/print screens. Selection
  /// is a pure UI state change — it MUST NOT inject a synthetic "Selected X"
  /// alert (V2 §4); alerts stay exclusively backend-derived.
  void selectPrinter(String printerId) {
    // A draft is valid only for the printer whose capabilities produced it.
    // Retaining it across a selection change could submit a paper size, tray,
    // or duplex setting from the previous device even though the setup screen
    // has visually clamped its controls for the newly selected printer.
    if (_selectedPrinterId != printerId) {
      _printDraft.clear();
    }
    _selectedPrinterId = printerId;
    _scheduleNotify();
    // 8.30: the Office route note is the selected printer's, so a selection change asks again
    // instead of leaving the previous printer's sentence on screen.
    final officeFile = _preview.fileName;
    if (officeFile.isNotEmpty) {
      unawaited(refreshOfficeNote(officeFile));
    }
  }

  /// Exact-id lookup. Unknown/empty ids return null — callers must handle the
  /// null case explicitly instead of silently printing against
  /// `printers.first` (V2 §4).
  PrinterSummaryVm? printerById(String id) {
    for (final printer in _printers) {
      if (printer.id == id) return printer;
    }
    return null;
  }

  /// Marks [jobId] as the job shown by the live-job screen. Job cards call
  /// this before switching to AppSection.liveJob.
  void selectJob(String jobId) {
    _selectedJobId = jobId;
    _scheduleNotify();
  }

  /// Why the last [pickPrintSource] could not open the picker, or empty when it opened.
  ///
  /// The host answers a picker that will not open with a real reason (picker_unavailable,
  /// picker_failed, pick_in_progress) and this used to be dropped on the floor: the screen showed a
  /// tap that did nothing. Cancelling is not a failure and leaves this empty.
  String _lastPickFailure = '';
  String get lastPickFailure => _lastPickFailure;

  Future<bool> pickPrintSource() async {
    _lastPickFailure = '';
    if (kIsWeb) {
      bootstrapMessage =
          'Document picker is available only in Android host mode.';
      _lastPickFailure = bootstrapMessage;
      _scheduleNotify();
      return false;
    }
    try {
      final raw =
          await _channel.invokeMethod<Map<dynamic, dynamic>>('pickPrintSource');
      if (raw == null) return false;
      _preview = PreviewStateVm.fromMap(raw);
      _selectedPrintSource =
          _preview.fileName.isNotEmpty ? _preview.fileName : null;
      _printDraft.clear();
      _scheduleNotify();
      return _preview.hasSource;
    } catch (e) {
      bootstrapMessage = 'Could not select the file: $e';
      // The host's own sentence is the useful half: it says which of the three failures happened.
      _lastPickFailure = e is PlatformException && (e.message ?? '').trim().isNotEmpty
          ? e.message!.trim()
          : bootstrapMessage;
      _scheduleNotify();
      return false;
    }
  }

  /// Spec 8.48: adds another document to the job. The single-source preview is left untouched.
  Future<bool> pickPrintSourceAppend() async {
    if (kIsWeb) return false;
    try {
      final raw = await _channel
          .invokeMethod<Map<dynamic, dynamic>>('pickPrintSourceAppend');
      if (raw == null) return false;
      _applyPrintJobState(raw);
      return true;
    } catch (e) {
      bootstrapMessage = 'Could not add the file to the job: $e';
      _scheduleNotify();
      return false;
    }
  }

  /// Spec 8.48-8.52: re-reads the job (documents in order, totals, warnings).
  Future<void> refreshPrintJobState() async {
    if (kIsWeb) return;
    try {
      final raw =
          await _channel.invokeMethod<Map<dynamic, dynamic>>('getPrintJobState');
      if (raw != null) _applyPrintJobState(raw);
    } catch (e) {
      bootstrapMessage = 'Could not load the print job: $e';
      _scheduleNotify();
    }
  }

  /// Spec 8.48: removes one document from the job; the core answers with the new job state.
  Future<bool> removePrintSource(int index) async =>
      _jobCommand('removePrintSource', <String, dynamic>{'index': index});

  /// Spec 8.49: moves a document, keeping its own options with it.
  Future<bool> movePrintSource(int fromIndex, int toIndex) async =>
      _jobCommand('movePrintSource', <String, dynamic>{
        'fromIndex': fromIndex,
        'toIndex': toIndex,
      });

  /// Spec 8.52: this document's own options. A null argument keeps the job's value.
  Future<bool> setDocumentOptions(
    int index, {
    int? copies,
    bool? duplex,
    String? colorMode,
    String? paperSize,
    int? pagesPerSheet,
    String? pageRange,
  }) async {
    final args = <String, dynamic>{'index': index};
    if (copies != null) args['copies'] = copies;
    if (duplex != null) args['duplex'] = duplex;
    if (colorMode != null) args['colorMode'] = colorMode;
    if (paperSize != null) args['paperSize'] = paperSize;
    if (pagesPerSheet != null) args['pagesPerSheet'] = pagesPerSheet;
    // Spec 8.52: this document's own pages. The host answers with the range inside the document's
    // options when it stores one; a host that does not is never offered the control that sets it.
    if (pageRange != null && pageRange.trim().isNotEmpty) {
      args['pageRange'] = pageRange.trim();
    }
    return _jobCommand('setDocumentOptions', args);
  }

  /// Spec 8.52: the job-wide options every document without an override takes. Without this the
  /// core could only know its own defaults, so the per-document numbers this screen shows would not
  /// be the numbers that print. A null argument keeps the job's current value.
  Future<bool> setPrintJobOptions({
    int? copies,
    bool? duplex,
    String? colorMode,
    String? paperSize,
    int? pagesPerSheet,
  }) async {
    final args = <String, dynamic>{};
    if (copies != null) args['copies'] = copies;
    if (duplex != null) args['duplex'] = duplex;
    if (colorMode != null) args['colorMode'] = colorMode;
    if (paperSize != null) args['paperSize'] = paperSize;
    if (pagesPerSheet != null) args['pagesPerSheet'] = pagesPerSheet;
    return _jobCommand('setPrintJobOptions', args);
  }

  /// Spec 34.26: the job's margin, and the only way to clear it.
  ///
  /// The key is always present with null when the user asked for no margin: the host reads an absent
  /// key as "keep the job's current value", so a clear needs the key present and null. It is its own
  /// call rather than an extra parameter on [setPrintJobOptions] because clearing is a value here,
  /// not an omission, and a caller that never touches margins must not silently reset one.
  Future<bool> setJobMargin(int? marginMm) =>
      _jobCommand('setPrintJobOptions', withMarginArg(<String, dynamic>{}, marginMm));

  /// Spec 34.26: what a margin on this printer and path can honestly be.
  ///
  /// The note and the clamp in the answer come from the host's own MarginPolicy, so the sentence the
  /// screen shows and the clamp that will be applied cannot disagree. Null means the host did not
  /// answer, which the screen treats as "nothing is known yet" rather than as "no limit".
  Future<MarginFactsVm?> resolveMargin({
    required String printerId,
    String? protocol,
    int? requestedMm,
  }) async {
    if (kIsWeb) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('resolveMargin', {
        'printerId': printerId,
        // The job's own protocol token, so the host resolves the path exactly as the submit will.
        if (protocol != null && protocol.trim().isNotEmpty) 'protocol': protocol.trim(),
        // Absent means "facts only": there is no number to resolve yet, and 0 is a real number.
        if (requestedMm != null) 'requestedMm': requestedMm,
      });
      if (raw == null) return null;
      return MarginFactsVm.fromMap(raw);
    } catch (_) {
      return null;
    }
  }

  /// Spec 8.48/8.51: sends the job's documents one after another, in order. The core stops at the
  /// first document that does not print and answers with what was printed and what was not; the
  /// failure is rethrown so the caller can say which document it was.
  Future<Map<String, dynamic>?> submitPrintJob(Map<String, dynamic> args) async {
    if (kIsWeb) return null;
    try {
      final raw =
          await _channel.invokeMethod<Map<dynamic, dynamic>>('submitPrintJob', args);
      if (raw == null) return null;
      _applyPrintJobState(raw);
      return Map<String, dynamic>.from(raw);
    } catch (e) {
      bootstrapMessage = 'Could not send the print job: $e';
      _scheduleNotify();
      rethrow;
    }
  }

  Future<bool> _jobCommand(String method, Map<String, dynamic> args) async {
    if (kIsWeb) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(method, args);
      if (raw == null) return false;
      _applyPrintJobState(raw);
      return true;
    } catch (e) {
      bootstrapMessage = 'Could not change the print job: $e';
      _scheduleNotify();
      return false;
    }
  }

  void _applyPrintJobState(Map<dynamic, dynamic> raw) {
    _printJob = Map<String, dynamic>.from(raw);
    _scheduleNotify();
  }

  Future<void> refreshPreviewState({bool silent = false}) async {
    if (kIsWeb) return;
    try {
      final raw =
          await _channel.invokeMethod<Map<dynamic, dynamic>>('getPreviewState');
      if (raw != null) {
        _preview = PreviewStateVm.fromMap(raw);
        _selectedPrintSource = _preview.fileName.isNotEmpty
            ? _preview.fileName
            : _selectedPrintSource;
      }
    } catch (e) {
      if (!silent) {
        bootstrapMessage = 'Could not load the preview state: $e';
      }
    }
    _scheduleNotify();
  }

  /// `getPreviewSummary` (row 51.99): the host's own summary of the job's source,
  /// the same answer it composes for the preview step: the page count, the count
  /// the selection covers, the size, and the pages its blank-page scan found.
  ///
  /// Null when the host does not answer at all (an older build, no plugin, a
  /// platform error). The screen then draws no summary instead of an empty one.
  /// Nothing here is computed from the preview state: the host's numbers are the
  /// only numbers that reach the screen.
  Future<PreviewSummaryVm?> getPreviewSummary() async {
    if (kIsWeb) return null;
    final outcome = await _invokeOp('getPreviewSummary');
    if (!outcome.available || outcome.error.isNotEmpty) return null;
    return PreviewSummaryVm.fromHost(outcome.payload);
  }

  Future<void> setPreviewPageRange(String rangeText) async {
    if (kIsWeb) return;
    final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'setPageRange',
      {'pageRange': rangeText},
    );
    if (raw != null) {
      _preview = PreviewStateVm.fromMap(raw);
      _scheduleNotify();
    }
  }

  /// Asks the engine which pages of the current document look blank
  /// (spec 50.20). Any failure means "nothing to offer", never an error shown.
  Future<WasteCheckVm> detectBlankPages() async {
    if (kIsWeb) return WasteCheckVm.none;
    try {
      final raw = await _channel
          .invokeMethod<Map<dynamic, dynamic>>('detectBlankPages');
      return WasteCheckVm.fromMap(raw);
    } catch (_) {
      return WasteCheckVm.none;
    }
  }

  /// 50.25: the saved print plans (decision trail), newest first. Any
  /// failure is an empty list: history never blocks on this.
  Future<List<PrintPlanRecordVm>> printDecisionHistory({int limit = 20}) async {
    if (kIsWeb) return const [];
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
          'printDecisionHistory', {'limit': limit});
      return PrintPlanRecordVm.listFromReply(raw);
    } catch (_) {
      return const [];
    }
  }

  Future<void> togglePreviewPage(int page) async {
    if (kIsWeb) return;
    final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'togglePage',
      {'page': page},
    );
    if (raw != null) {
      _preview = PreviewStateVm.fromMap(raw);
      _scheduleNotify();
    }
  }

  /// Spec 9.1: the turn the preview shows is the turn the job carries. [degrees] is a
  /// whole quarter turn clockwise (0/90/180/270); the core keeps it on the print-source
  /// session and sends it with the plan. A value the core refuses leaves the last good
  /// state in place, exactly like the page-selection calls.
  Future<void> setPreviewRotation(int degrees) async {
    if (kIsWeb) return;
    final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'setPreviewRotation',
      {'rotationDegrees': degrees},
    );
    if (raw != null) {
      _preview = PreviewStateVm.fromMap(raw);
      _scheduleNotify();
    }
  }

  /// Same call as [previewPageImage], but a failure keeps its reason: `error`
  /// is set when the host refused or the call threw, and null `bytes` with a
  /// null `error` means the host answered with no image. Callers that must tell
  /// "nothing there" from "could not fetch" use this one.
  Future<({Uint8List? bytes, String? error})> previewPageImageResult(int page,
      {int maxWidth = 1024}) async {
    if (kIsWeb) return (bytes: null, error: 'WEB_UNSUPPORTED');
    try {
      final bytes = await _channel.invokeMethod<Uint8List>(
        'getPreviewPageImage',
        {'page': page, 'maxWidth': maxWidth},
      );
      return (bytes: bytes, error: null);
    } on PlatformException catch (e) {
      return (bytes: null, error: '${e.code}: ${e.message ?? ''}');
    } catch (e) {
      return (bytes: null, error: 'CHANNEL_FAILED: $e');
    }
  }

  /// Callers that only need the image. Null still means "no image" for any
  /// reason; use [previewPageImageResult] when the reason matters.
  Future<Uint8List?> previewPageImage(int page, {int maxWidth = 1024}) async =>
      (await previewPageImageResult(page, maxWidth: maxWidth)).bytes;

  Future<Map<String, dynamic>?> getPrinterCapabilities(String printerId) async {
    if (printerId.isEmpty || kIsWeb) return null;
    try {
      final result = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'getPrinterCapabilities',
        {'printerId': printerId},
      );
      return result?.cast<String, dynamic>();
    } catch (_) {
      return null;
    }
  }

  Future<Map<String, dynamic>?> getPrinterDiagnostics(String printerId) async {
    if (printerId.isEmpty || kIsWeb) return null;
    try {
      final result = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'getPrinterDiagnostics',
        {'printerId': printerId},
      );
      return result?.cast<String, dynamic>();
    } catch (_) {
      return null;
    }
  }

  /// Returns scanner capabilities only when the native host received a real
  /// eSCL/AirScan capabilities response. `_uscan` discovery hints alone never
  /// become an available scanner here.
  Future<Map<String, dynamic>?> getScannerCapabilities(String printerId) async {
    if (printerId.isEmpty || kIsWeb) return null;
    try {
      final result = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'getScannerCapabilities',
        {'printerId': printerId},
      );
      return result?.cast<String, dynamic>();
    } catch (_) {
      return null;
    }
  }

  Future<Map<String, dynamic>> scanOnePage(
    String printerId, {
    int resolutionDpi = 300,
    // Null means the scanner never advertised one: the request then carries no
    // value at all and the engine applies its own default.
    String? colorMode,
    String? paperSize,
    bool useAdf = false,
    bool duplex = false,
  }) async {
    if (printerId.isEmpty || kIsWeb) {
      return const {
        'available': false,
        'ok': false,
        'reason': 'ANDROID_HOST_REQUIRED'
      };
    }
    try {
      final result = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'scanOnePage',
        {
          'printerId': printerId,
          'resolutionDpi': resolutionDpi,
          // Absent, not blank: an omitted key writes no scan attribute, so we
          // have claimed nothing the scanner did not report.
          if (colorMode != null && colorMode.trim().isNotEmpty)
            'colorMode': colorMode.trim(),
          if (paperSize != null && paperSize.trim().isNotEmpty)
            'paperSize': paperSize.trim(),
          'useAdf': useAdf,
          // Engine 16a: refuses with DUPLEX_NOT_ADVERTISED when unsupported.
          if (duplex) 'duplex': true,
        },
      );
      return result?.cast<String, dynamic>() ??
          const {'available': false, 'ok': false, 'reason': 'NO_RESPONSE'};
    } catch (e) {
      return {'available': true, 'ok': false, 'reason': e.toString()};
    }
  }

  /// Spec 52: downloads one http(s) PDF/JPEG/PNG into the app cache. Keys: ok,
  /// reason (DOWNLOADED | URL_* | HTTP_* | FILE_TOO_LARGE | UNSUPPORTED_FILE_TYPE
  /// | REDIRECT_DOWNGRADES_TO_HTTP | CANCELLED ...), outputPath, bytes, finalUrl, insecure
  /// (true = plain http; warn the user). Then pass outputPath to useScannedFile.
  ///
  /// 52f: [token] is what makes a long download visible and stoppable. Without one the host answers
  /// exactly as before - no progress events, nothing to cancel - which is why every caller that can
  /// run for minutes passes one. The host polls its cancel flag while the bytes arrive and answers
  /// reason CANCELLED when it trips, so a cancelled fetch is a fetch with no outputPath.
  Future<Map<String, dynamic>> fetchUrlForPrint(String url, {String? token}) async {
    if (url.trim().isEmpty || kIsWeb) {
      return const {'ok': false, 'reason': 'URL_INVALID'};
    }
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'fetchUrlForPrint',
        <String, dynamic>{
          'url': url.trim(),
          if (token != null && token.isNotEmpty) 'token': token,
        },
      );
      return raw?.cast<String, dynamic>() ?? const {'ok': false, 'reason': 'NO_RESPONSE'};
    } catch (e) {
      return {'ok': false, 'reason': e.toString()};
    }
  }

  /// 52f: stop the download started with [token]. True when the host still held that token, which
  /// is the only answer that means the flag was set; false means the download had already finished
  /// (or never started), and the caller must not report a cancel that did not happen.
  Future<bool> cancelUrlFetch(String token) async {
    if (kIsWeb || token.isEmpty) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'cancelUrlFetch',
        <String, dynamic>{'token': token},
      );
      return raw?['found'] == true;
    } catch (_) {
      return false;
    }
  }

  /// Row 52.23: turns extracted article text into a PDF on the host (Android
  /// text layout, so Arabic shapes correctly). Returns `{ok: true, outputPath,
  /// pages}`. `pages` is the page count of the PDF the host laid out; it is not
  /// a printed page count. A failure is `{ok: false, reason}`, never null.
  ///
  /// 52.19b: [layout] is the page the host lays the file out on. It is sent on
  /// this call because without it the host always printed A4: the width the
  /// person chose reached the estimate and never the file, so the card could
  /// promise one page count and the PDF be another.
  Future<Map<String, dynamic>> renderArticlePdf(
    String title,
    List<String> paragraphs, {
    ReaderLayout layout = const ReaderLayout(),
  }) async {
    if (kIsWeb || paragraphs.isEmpty) return const {'ok': false, 'reason': 'NO_TEXT'};
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'renderArticleToPdf',
        {'title': title, 'paragraphs': paragraphs, ...layout.toArgs()},
      );
      return raw?.cast<String, dynamic>() ?? const {'ok': false, 'reason': 'NO_RESPONSE'};
    } catch (_) {
      return const {'ok': false, 'reason': 'RENDER_FAILED'};
    }
  }

  /// Row 52.20: the engine's page estimate for an article, before anything is
  /// rendered. The number is always the host's: nothing here computes one, so a
  /// host that cannot answer returns null and the card says nothing rather than
  /// guessing. `estimated` travels with the number because the engine can only
  /// approximate it, and the card must label it as an estimate.
  ///
  /// The op and its argument names are agreed with the host side:
  /// `estimateArticlePages` takes {text, marginMm, fontPt, pageWidthMm,
  /// imagesIncluded} and answers {ok, pages, estimated, reason}.
  ///
  /// 52.19b: [layout] carries those three numbers, and it is the same value
  /// [renderArticlePdf] takes, so the estimate and the file cannot be asked
  /// about two different pages.
  Future<ArticlePageEstimate?> estimateArticlePages({
    required String text,
    ReaderLayout layout = const ReaderLayout(),
    bool imagesIncluded = true,
  }) async {
    if (kIsWeb || text.trim().isEmpty) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('estimateArticlePages', {
        'text': text,
        ...layout.toArgs(),
        'imagesIncluded': imagesIncluded,
      });
      if (raw == null) return null;
      return ArticlePageEstimate.fromHost(raw);
    } catch (_) {
      // An older host has no such op, and no estimate is the honest answer.
      return null;
    }
  }

  /// Spec 52b: the http(s) link the user shared to the app (or opened a document
  /// URL with it), once. Empty string when none. This is the ONLY source of the
  /// link: the event channel sends `shared_link` as a doorbell with no URL, so on
  /// that event (and once at bootstrap) call this and show one sheet for a
  /// non-empty answer. Then call [fetchUrlForPrint].
  Future<String> takePendingSharedLink() async {
    if (kIsWeb) return '';
    try {
      return (await _channel.invokeMethod<String>('takePendingSharedLink')) ?? '';
    } catch (_) {
      return '';
    }
  }

  /// Rows 42.3/42.4: the host's decision for the current network. Unavailable (never blocking) when
  /// the host has no such method.
  Future<NetworkTrustVm> getNetworkTrust() async {
    if (kIsWeb) return NetworkTrustVm.unavailable;
    try {
      return NetworkTrustVm.fromMap(await _channel.invokeMethod<Map<dynamic, dynamic>>('getNetworkTrust'));
    } catch (_) {
      return NetworkTrustVm.unavailable;
    }
  }

  /// True only when the host reports ok. The UI never assumes a confirmation was saved.
  Future<bool> confirmTrustedNetwork(String networkId) async {
    if (kIsWeb || networkId.isEmpty) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'confirmTrustedNetwork',
        {'networkId': networkId},
      );
      return raw?['ok'] == true;
    } catch (_) {
      return false;
    }
  }

  /// Row 42.4: records that the user was shown the scan notice and continued. The host refuses a sweep
  /// without it, so this is called only after the notice dialog is accepted, never at bootstrap.
  Future<void> acknowledgeScanNotice() async {
    if (kIsWeb) return;
    try {
      await _channel.invokeMethod<void>('acknowledgeScanNotice');
    } catch (_) {
      // A host without the method keeps its own rule; nothing here can pretend the notice was shown.
    }
  }

  /// Per-printer "send unencrypted anyway" choice (the Rust PLAINTEXT_DOCUMENT_BLOCKED rule).
  Future<PlaintextAllowanceVm> getPrinterPlaintextAllowance(String printerId) async {
    if (kIsWeb || printerId.isEmpty) return PlaintextAllowanceVm.unavailable;
    try {
      return PlaintextAllowanceVm.fromMap(await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'getPrinterPlaintextAllowance',
        {'printerId': printerId},
      ));
    } catch (_) {
      return PlaintextAllowanceVm.unavailable;
    }
  }

  Future<PlaintextAllowanceVm> setPrinterPlaintextAllowance(String printerId, bool allow) async {
    if (kIsWeb || printerId.isEmpty) return PlaintextAllowanceVm.unavailable;
    try {
      return PlaintextAllowanceVm.fromMap(await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'setPrinterPlaintextAllowance',
        {'printerId': printerId, 'allowUnencryptedPrinting': allow},
      ));
    } catch (_) {
      return PlaintextAllowanceVm.unavailable;
    }
  }

  /// Row 51.15: classified devices. Empty when the host cannot answer, which says nothing about the network.
  Future<List<DeviceClassificationVm>> getDeviceClassifications() async {
    if (kIsWeb) return const [];
    try {
      final raw = await _channel.invokeMethod<Object?>('getDeviceClassifications');
      final list = raw is Map ? raw['devices'] : raw;
      if (list is! List) return const [];
      return [for (final e in list) if (e is Map) DeviceClassificationVm.fromMap(e)];
    } catch (_) {
      return const [];
    }
  }

  /// Row 51.24: the labels the host will accept for a correction, in the order it lists them.
  ///
  /// The host is the authority on which labels it accepts: a label it does not know is refused. An
  /// empty list means the host did not send them at all (an older host), which is not the same as
  /// "no label is valid", so the caller falls back to its built-in list rather than offering nothing.
  Future<List<String>> getCorrectionLabels() async {
    if (kIsWeb) return const [];
    try {
      final raw = await _channel.invokeMethod<Object?>('getDeviceClassifications');
      if (raw is! Map) return const [];
      final labels = raw['validLabels'];
      if (labels is! List) return const [];
      return [
        for (final e in labels)
          if (e != null && e.toString().trim().isNotEmpty) e.toString().trim()
      ];
    } catch (_) {
      return const [];
    }
  }

  /// Row 51.63: the same four choices as KEYS (CONFIRMED_PRINTER, PRINTER_CANDIDATE, UNKNOWN_DEVICE,
  /// NOT_A_PRINTER), so the picker can word them in the screen's language. Empty for an older host, which is why
  /// the caller falls back to its own key list rather than offering nothing.
  Future<List<String>> getCorrectionKeys() async {
    if (kIsWeb) return const [];
    try {
      final raw = await _channel.invokeMethod<Object?>('getDeviceClassifications');
      if (raw is! Map) return const [];
      final keys = raw['validKeys'];
      if (keys is! List) return const [];
      return [
        for (final e in keys)
          if (e != null && e.toString().trim().isNotEmpty) e.toString().trim()
      ];
    } catch (_) {
      return const [];
    }
  }

  /// Row 51.22: the evidence behind one classification. Null when the host has none.
  Future<ClassificationExplanationVm?> getClassificationExplanation(String printerId) async {
    if (kIsWeb || printerId.isEmpty) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('getClassificationExplanation', {'printerId': printerId});
      return raw == null ? null : ClassificationExplanationVm.fromMap(raw);
    } catch (_) {
      return null;
    }
  }

  /// Row 51.24: the user's correction. True only when the host says accepted.
  Future<bool> setDeviceCorrection(String printerId, String kindLabel) async {
    if (kIsWeb || printerId.isEmpty) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
          'setDeviceCorrection', {'printerId': printerId, 'kindLabel': kindLabel});
      return raw?['accepted'] == true;
    } catch (_) {
      return false;
    }
  }

  /// Row 51.24: a model the user typed by hand for one device. Saved on this phone only, nothing is shared.
  /// True only when the host says accepted. A blank model is never sent.
  Future<bool> setDeviceManualModel(String printerId, String model) async {
    final m = model.trim();
    if (kIsWeb || printerId.isEmpty || m.isEmpty) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
          'setDeviceManualModel', {'printerId': printerId, 'model': m});
      return raw?['accepted'] == true;
    } catch (_) {
      return false;
    }
  }

  /// Rows 7.3/7.4: the fixed presets and the printer's stored presets. Null when the host cannot answer.
  Future<PrintPresetsVm?> getPrintPresets(String printerId) async {
    if (kIsWeb || printerId.isEmpty) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('getPrintPresets', {'printerId': printerId});
      return raw == null ? null : PrintPresetsVm.fromMap(raw);
    } catch (_) {
      return null;
    }
  }

  /// Row 7.3: the host's check of the settings before a send. Null when the host cannot answer, which allows nothing.
  Future<SettingsValidationVm?> validatePrintSettings(String printerId, {int? copies, int? pagesPerSheet, bool? collate}) async {
    if (kIsWeb || printerId.isEmpty) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('validatePrintSettings', {
        'printerId': printerId,
        if (copies != null) 'copies': copies,
        if (pagesPerSheet != null) 'pagesPerSheet': pagesPerSheet,
        if (collate != null) 'collate': collate,
      });
      return raw == null ? null : SettingsValidationVm.fromMap(raw);
    } catch (_) {
      return null;
    }
  }

  /// Row 7.4: what the host adjusted for one job. Null when the host cannot answer; recorded=false means not recorded.
  Future<JobAdjustmentsVm?> getPresetAdjustmentsForJob(String jobId) async {
    if (kIsWeb || jobId.isEmpty) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('getPresetAdjustmentsForJob', {'jobId': jobId});
      return raw == null ? null : JobAdjustmentsVm.fromMap(raw);
    } catch (_) {
      return null;
    }
  }

  /// Rows 51.23/51.29: ignore or un-ignore a device. True only when the host echoes the same value.
  Future<bool> setDeviceIgnored(String printerId, bool ignored) async {
    if (kIsWeb || printerId.isEmpty) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
          'setDeviceIgnored', {'printerId': printerId, 'ignored': ignored});
      return raw?['ignored'] == ignored;
    } catch (_) {
      return false;
    }
  }

  /// Row 51.15: active verification of one candidate. NOT part of B7's pinned shapes: the method name
  /// `verifyDevice` is mine. Null means the host cannot do it; the UI says so and changes nothing.
  Future<bool?> verifyDevice(String printerId) async {
    if (kIsWeb || printerId.isEmpty) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('verifyDevice', {'printerId': printerId});
      if (raw == null) return null;
      // `ok` only says the check ran. Only `proven` says something answered as a printer.
      return raw['ok'] == true && raw['proven'] == true;
    } catch (_) {
      return null;
    }
  }

  /// Spec 42.5: the saved TLS trust decisions as text, oldest first. Null when the host cannot answer.
  Future<String?> exportTlsDecisions() async {
    if (kIsWeb) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('exportTlsDecisions');
      return raw?['ok'] == true ? '${raw?['text'] ?? ''}' : null;
    } catch (_) {
      return null;
    }
  }

  /// Number of credentials the host had to store unencrypted. Null when unknown (no warning, no all-clear).
  Future<int?> getPlaintextCredentialCount() async {
    if (kIsWeb) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('getSecuritySummary');
      final n = raw?['plaintextFallbackCount'];
      return n is num ? n.toInt() : null;
    } catch (_) {
      return null;
    }
  }

  /// Row 33.1. Null when the host cannot answer, which is not the same as an empty queue.
  Future<List<QueueRowVm>?> getQueueRows() async => (await getQueueSnapshot())?.rows;

  /// Row 33.1 and 33.3: the queue rows together with the operations the queue refuses as unsupported, each with the
  /// code and reason the host sent. Null when the host cannot answer, as for [getQueueRows].
  Future<QueueSnapshotVm?> getQueueSnapshot() async {
    if (kIsWeb) return null;
    try {
      final raw = await _channel.invokeMethod<Object?>('getQueueRows');
      return QueueSnapshotVm.fromPayload(raw);
    } catch (_) {
      return null;
    }
  }

  /// Row 33.5: what the host's last queue health pass said. Null means the host could not be asked, which is not
  /// the same as a healthy queue; an answer with ok=false means no pass has run yet.
  Future<QueueHealthVm?> getQueueHealth() async {
    if (kIsWeb) return null;
    final outcome = await _invokeOp('getQueueHealth');
    final payload = outcome.payload;
    if (!outcome.available || payload == null) return null;
    return QueueHealthVm.fromMap(payload);
  }

  /// Row 33.4: which printer the host would send each waiting job to. A suggestion: nothing is moved. Null means
  /// the host could not be asked.
  Future<QueueDistributionVm?> getQueueDistribution() async {
    if (kIsWeb) return null;
    final outcome = await _invokeOp('getQueueDistribution');
    final payload = outcome.payload;
    if (!outcome.available || payload == null || payload['ok'] != true) return null;
    return QueueDistributionVm.fromMap(payload);
  }

  /// Row 34: the recovery plan the host builds for a job that stopped. [originalKey] is the
  /// submission key `getInterruptedSends` reports, not a job row id.
  ///
  /// Row 50.45: [preferredTargetPrinterId] is the printer the user picked on the reroute card. It is
  /// sent only when he picked one, so a request he did not narrow is exactly the request it was
  /// before. The host narrows the plan to that printer and to nothing else, and its answer carries
  /// `preferredTargetUsed` or `preferredTargetRefused`, so the card can say which happened instead of
  /// naming a printer he did not choose.
  ///
  /// Null means the host could not be asked at all. A host that answers "no plan" returns an
  /// outcome with ok=false and its reason, which is a different answer and must not be shown as an
  /// empty plan.
  Future<RecoveryPlanOutcome?> getRecoveryPlan(
    String originalKey, {
    String? preferredTargetPrinterId,
  }) async {
    if (kIsWeb || originalKey.isEmpty) return null;
    final preferred = preferredTargetPrinterId?.trim() ?? '';
    final outcome = await _invokeOp('getRecoveryPlan', <String, dynamic>{
      'originalKey': originalKey,
      if (preferred.isNotEmpty) 'preferredTargetPrinterId': preferred,
    });
    final payload = outcome.payload;
    if (!outcome.available || payload == null) return null;
    return RecoveryPlanOutcome.fromMap(payload);
  }

  /// Row 36.4: the recorded parts of a job that was split across printers.
  ///
  /// [submissionKey] is the job's own journal key, the same one `getRecoveryPlan` takes. Null is the
  /// only answer for a job the host does not record as split: a job that was not split, a host that
  /// cannot be asked, and a record holding a single part all come back null, because one part is not
  /// a split and must never be shown as one.
  Future<JobGroupStatusVm?> getJobGroupStatus(String submissionKey) async {
    if (kIsWeb || submissionKey.isEmpty) return null;
    final outcome = await _invokeOp('getJobGroupStatus', <String, dynamic>{
      'submissionKey': submissionKey,
    });
    final payload = outcome.payload;
    if (!outcome.available || payload == null || payload['ok'] != true) return null;
    final status = JobGroupStatusVm.fromMap(payload);
    return status.isSplit ? status : null;
  }

  /// Row 34.25: the user's answer to the plan the screen showed. [expectedTargetPrinterId] is the
  /// printer that plan named, so the host can refuse with PLAN_CHANGED instead of acting on a plan
  /// that has moved. An approval continues the safe remainder; a decline records the answer and
  /// sends nothing.
  Future<RecoveryAnswerOutcome> answerRecoveryPlan({
    required String originalKey,
    required bool approved,
    String? expectedTargetPrinterId,
  }) async {
    if (kIsWeb || originalKey.isEmpty) {
      return const RecoveryAnswerOutcome(ok: false, code: 'UNAVAILABLE', message: '');
    }
    final outcome = await _invokeOp('answerRecoveryPlan', <String, dynamic>{
      'originalKey': originalKey,
      'approved': approved,
      if (expectedTargetPrinterId != null && expectedTargetPrinterId.isNotEmpty)
        'expectedTargetPrinterId': expectedTargetPrinterId,
    });
    final payload = outcome.payload;
    if (!outcome.available || payload == null) {
      return RecoveryAnswerOutcome(
        ok: false,
        code: outcome.error.isEmpty ? 'UNAVAILABLE' : outcome.error,
        message: outcome.message,
      );
    }
    return RecoveryAnswerOutcome.fromMap(payload);
  }

  /// Row 50.45: resend exactly the pages the printer never confirmed.
  ///
  /// Reachable only after a second, explicit confirmation, and the flag below is that answer: the host refuses anything
  /// that is not literally `explicit: true`, so this call cannot send by being reached. Nothing here decides which
  /// units go - the host builds the part from the plan's unconfirmed units alone.
  Future<RecoveryAnswerOutcome> resendUncertainUnits({
    required String originalKey,
    String? expectedTargetPrinterId,
  }) async {
    if (kIsWeb || originalKey.isEmpty) {
      return const RecoveryAnswerOutcome(ok: false, code: 'UNAVAILABLE', message: '');
    }
    final outcome = await _invokeOp('resendUncertainUnits', <String, dynamic>{
      'originalKey': originalKey,
      'explicit': true,
      if (expectedTargetPrinterId != null && expectedTargetPrinterId.isNotEmpty)
        'expectedTargetPrinterId': expectedTargetPrinterId,
    });
    final payload = outcome.payload;
    if (!outcome.available || payload == null) {
      return RecoveryAnswerOutcome(
        ok: false,
        code: outcome.error.isEmpty ? 'UNAVAILABLE' : outcome.error,
        message: outcome.message,
      );
    }
    return RecoveryAnswerOutcome.fromMap(payload);
  }

  /// Row 34 send half: the replacement jobs linked to [originalJobId], a job row id (not a submission key).
  ///
  /// An answer with ok=false is "could not be read", never an empty list.
  Future<ReplacementLinksOutcome> replacementJobsFor(String originalJobId) async {
    if (kIsWeb || originalJobId.isEmpty) {
      return const ReplacementLinksOutcome(ok: false, code: 'UNAVAILABLE');
    }
    final outcome = await _invokeOp('replacementJobsFor', <String, dynamic>{
      'originalJobId': originalJobId,
    });
    return _linksFrom(outcome);
  }

  /// Row 34 send half: record that [replacementJobId] stands in for [originalJobId], moving from one printer
  /// to another. The host records it and answers with the links it now holds; ok=false means not recorded.
  Future<ReplacementLinksOutcome> linkReplacementJob({
    required String originalJobId,
    required String replacementJobId,
    required String fromPrinterId,
    required String toPrinterId,
  }) async {
    if (kIsWeb ||
        originalJobId.isEmpty ||
        replacementJobId.isEmpty ||
        fromPrinterId.isEmpty ||
        toPrinterId.isEmpty) {
      return const ReplacementLinksOutcome(ok: false, code: 'UNAVAILABLE');
    }
    final outcome = await _invokeOp('linkReplacementJob', <String, dynamic>{
      'originalJobId': originalJobId,
      'replacementJobId': replacementJobId,
      'fromPrinterId': fromPrinterId,
      'toPrinterId': toPrinterId,
    });
    return _linksFrom(outcome);
  }

  ReplacementLinksOutcome _linksFrom(_OpOutcome outcome) {
    final payload = outcome.payload;
    if (!outcome.available || payload == null) {
      return ReplacementLinksOutcome(
        ok: false,
        code: outcome.error.isEmpty ? 'UNAVAILABLE' : outcome.error,
        message: outcome.message,
      );
    }
    return ReplacementLinksOutcome.fromMap(payload);
  }

  /// Row 11.2: every detail line of one job, with a flag for the lines the host never recorded.
  Future<List<JobDetailLineVm>> getJobDetails(String jobId) async {
    if (kIsWeb || jobId.isEmpty) return const [];
    try {
      return jobDetailLinesFrom(await _channel.invokeMethod<Object?>('getJobDetails', {'jobId': jobId}));
    } catch (_) {
      return const [];
    }
  }

  /// 11.1: the per-copy progress lines from the same job-details response. Empty when the job has no
  /// journal record, which the screen draws as nothing at all.
  Future<List<JobDetailLineVm>> getJobCopyProgress(String jobId) async {
    if (kIsWeb || jobId.isEmpty) return const [];
    try {
      return jobCopyProgressLinesFrom(await _channel.invokeMethod<Object?>('getJobDetails', {'jobId': jobId}));
    } catch (_) {
      return const [];
    }
  }

  /// Row 19.14: the professional print options this printer reported, as
  /// `[{key, label, values[], reported}]`. Null when the host cannot answer. Only `reported: true` entries are kept.
  Future<List<ProfessionalOptionVm>?> getProfessionalPrintOptions(String printerId) async {
    if (kIsWeb || printerId.isEmpty) return null;
    try {
      final raw = await _channel.invokeMethod<Object?>('getProfessionalPrintOptions', {'printerId': printerId});
      return raw == null ? null : professionalOptionsFrom(raw);
    } catch (_) {
      return null;
    }
  }

  /// Row 4.2: the derived identity of one printer. Null when the host cannot answer.
  Future<DerivedIdentityVm?> getDerivedIdentity(String printerId) async {
    if (kIsWeb || printerId.isEmpty) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('getDerivedIdentity', {'printerId': printerId});
      return raw == null ? null : DerivedIdentityVm.fromMap(raw);
    } catch (_) {
      return null;
    }
  }

  /// What the model catalog says about one printer, always as catalog data. Null when the host cannot answer.
  Future<CatalogProfileVm?> getCatalogProfile(String printerId) async {
    if (kIsWeb || printerId.isEmpty) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('getCatalogProfile', {'printerId': printerId});
      return raw == null ? null : CatalogProfileVm.fromMap(raw);
    } catch (_) {
      return null;
    }
  }

  /// Which catalog this phone is matching against. Facts only; the words live
  /// in the arb files. Null when the host cannot answer, which the card shows
  /// as nothing rather than as a catalog with no models.
  Future<Map<String, dynamic>?> getCatalogInfo() async {
    if (kIsWeb) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('getCatalogInfo');
      return raw == null ? null : Map<String, dynamic>.from(raw);
    } catch (_) {
      return null;
    }
  }

  /// The models of the catalog this app carries (the host's bundled printer
  /// catalog), as {ok, models:[{vendor, model, aliases}]}, or {ok:false,
  /// errorCode}. A host without the method answers catalog_unavailable: the
  /// caller must say the list is missing, never treat it as an empty catalog.
  Future<Map<String, dynamic>> getCatalogModels() async {
    if (kIsWeb) return const {'ok': false, 'errorCode': 'catalog_unavailable'};
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('getCatalogModels');
      return raw == null ? const {'ok': false, 'errorCode': 'catalog_unavailable'} : Map<String, dynamic>.from(raw);
    } on MissingPluginException {
      return const {'ok': false, 'errorCode': 'catalog_unavailable'};
    } on PlatformException catch (e) {
      return {'ok': false, 'errorCode': e.code.isEmpty ? 'catalog_unavailable' : e.code};
    } catch (_) {
      return const {'ok': false, 'errorCode': 'catalog_unavailable'};
    }
  }

  // ---- Printer places and the device location (spec 50.26-50.31). Host: getPrinterPlaces,
  // setPrinterPlace, clearPrinterPlace, requestLocationPermission, getDeviceLocation.

  /// Every place the user has set, one per printer. Empty when the host has none or cannot answer,
  /// which the distance card reads as "no place yet" rather than as a measurement.
  Future<List<DevicePlace>> getPrinterPlaces() async {
    if (kIsWeb) return const <DevicePlace>[];
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('getPrinterPlaces');
      if (raw == null || raw['ok'] != true) return const <DevicePlace>[];
      final places = raw['places'];
      if (places is! List) return const <DevicePlace>[];
      return places
          .whereType<Map>()
          .map((m) => DevicePlace.fromMap(Map<String, dynamic>.from(m)))
          .where((p) => p.isValid)
          .toList(growable: false);
    } on MissingPluginException {
      return const <DevicePlace>[];
    } on PlatformException {
      return const <DevicePlace>[];
    } catch (_) {
      return const <DevicePlace>[];
    }
  }

  /// Saves the place for one printer. True only when the host stored it: a coordinate it refused is
  /// never reported as saved.
  Future<bool> setPrinterPlace({
    required String printerId,
    required double lat,
    required double lon,
    String? label,
  }) async {
    if (kIsWeb || printerId.isEmpty) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('setPrinterPlace', {
        'printerId': printerId,
        'lat': lat,
        'lon': lon,
        if (label != null && label.trim().isNotEmpty) 'placeLabel': label.trim(),
      });
      return raw != null && raw['ok'] == true;
    } on MissingPluginException {
      return false;
    } on PlatformException {
      return false;
    } catch (_) {
      return false;
    }
  }

  /// Spec 33.1: holds one waiting job until the user releases it. True only when the queue took the
  /// hold; a job that is already running refuses rather than reporting a hold it did not take.
  Future<bool> holdPrintJob(String jobId, String reason) async {
    if (kIsWeb || jobId.isEmpty) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('holdPrintJob', {
        'jobId': jobId,
        'holdReason': reason,
      });
      return raw != null && raw['ok'] == true;
    } on MissingPluginException {
      return false;
    } on PlatformException {
      return false;
    } catch (_) {
      return false;
    }
  }

  /// Spec 33.1: releases a job the user held, so it waits its turn again. True only when it was held.
  Future<bool> releasePrintJob(String jobId) async {
    if (kIsWeb || jobId.isEmpty) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'releasePrintJob',
        {'jobId': jobId},
      );
      return raw != null && raw['ok'] == true;
    } on MissingPluginException {
      return false;
    } on PlatformException {
      return false;
    } catch (_) {
      return false;
    }
  }

  /// 50.32-50.37: the holds this process is driving, by hold id. The host holds the queue job and
  /// re-checks every claim; this side keeps the decision, so a signal the host reports is only a
  /// signal until it matches the condition the user stated.
  final Map<String, ArrivalHold> _arrivalHolds = <String, ArrivalHold>{};

  /// The live hold on a job, by job id. One job, one hold: the host refuses a second.
  final Map<String, String> _arrivalHoldByJob = <String, String>{};

  /// The host's code when a held network's name cannot be read, by hold id. Empty when it can.
  final Map<String, String> _arrivalHoldNetworkProblem = <String, String>{};

  /// Holds a dead process left behind, as the host reported them. Shown once, never sent.
  List<Map<String, dynamic>> _droppedArrivalHolds = const <Map<String, dynamic>>[];

  /// The hold this process is driving on [jobId], or null. The screen words its own line from this.
  ArrivalHold? arrivalHoldOn(String jobId) {
    final id = _arrivalHoldByJob[jobId];
    return id == null ? null : _arrivalHolds[id];
  }

  /// 50.93: every hold this process knows about, oldest first, so a screen can show what is held.
  /// It is what the host reported plus the holds this side took, and nothing else: a hold that is not
  /// in this list is one nothing knows about, not one that was dropped for looking wrong.
  List<ArrivalHold> get arrivalHolds {
    final holds = _arrivalHolds.values.toList()
      ..sort((a, b) => a.createdAt.compareTo(b.createdAt));
    return List<ArrivalHold>.unmodifiable(holds);
  }

  /// The host's code when the held network's name cannot be read, or '' when it can be read. A hold
  /// that cannot read the name can never match, so the screen says so instead of looking armed.
  String arrivalHoldNetworkProblem(String jobId) {
    final id = _arrivalHoldByJob[jobId];
    return id == null ? '' : (_arrivalHoldNetworkProblem[id] ?? '');
  }

  /// Holds a previous process left behind. Each carries printed=false: nothing was sent.
  List<Map<String, dynamic>> get droppedArrivalHolds =>
      List<Map<String, dynamic>>.unmodifiable(_droppedArrivalHolds);

  /// The user has seen the dropped holds, so they are not shown again.
  void acknowledgeDroppedArrivalHolds() {
    if (_droppedArrivalHolds.isEmpty) return;
    _droppedArrivalHolds = const <Map<String, dynamic>>[];
    _scheduleNotify();
  }

  /// Spec 50.32: asks the host to hold one job until the condition the user
  /// stated. The host reports the signals it sees; the app decides and claims
  /// the send, so a held job never moves on a guess. Returns the hold id the
  /// host took, or null when it took none - a missing hold is never reported as
  /// a hold.
  Future<String?> holdJobUntilCondition({
    required String jobId,
    required HoldCondition condition,
    Duration timeout = const Duration(hours: 2),
    String reason = '',
  }) async {
    if (kIsWeb || jobId.isEmpty || !condition.isExplicit) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'holdJobUntilCondition',
        <String, dynamic>{
          'jobId': jobId,
          'holdKind': condition.kind.name,
          if (condition.value.isNotEmpty) 'holdValue': condition.value,
          if (condition.at != null)
            'holdAt': condition.at!.toUtc().toIso8601String(),
          'holdTimeoutMinutes': timeout.inMinutes,
          // The line the queue row shows while the job is held, in the user's own language. The host
          // falls back to its own wording only when this is empty.
          if (reason.trim().isNotEmpty) 'holdReason': reason.trim(),
        },
      );
      final id = raw?['holdId']?.toString() ?? '';
      if (id.isEmpty) return null;
      // The hold the host took is the hold this side drives. It is built from what the user stated,
      // never from the answer: the answer carries an id and nothing to decide with.
      _arrivalHolds[id] = ArrivalHold(
        id: id,
        condition: condition,
        createdAt: DateTime.now().toUtc(),
        timeout: timeout,
      );
      _arrivalHoldByJob[jobId] = id;
      _scheduleNotify();
      return id;
    } on MissingPluginException {
      return null;
    } on PlatformException {
      return null;
    } catch (_) {
      return null;
    }
  }

  /// Spec 50.37: the app claims the send for a hold whose condition was met.
  /// True only when the host accepted the claim, so a release that was refused
  /// is never counted as a send.
  ///
  /// The name carries "Print" because this class already has a
  /// [releaseHeldJob] that releases the undo-hold store by trace id and returns
  /// that id. Two different releases must not answer to one name: the compiler
  /// refuses it, and a reader who found only one of them would think they were
  /// the same thing.
  Future<bool> releaseHeldPrintJob(String holdId,
      {required String holdMode}) async {
    if (kIsWeb || holdId.isEmpty) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'releaseHeldJob',
        <String, dynamic>{
          'holdId': holdId,
          // Required, never defaulted: the host refuses a release that does not say whether the
          // condition was met or the user chose to send now, and this signature means one cannot be
          // written without saying it.
          'holdMode': holdMode,
        },
      );
      return raw != null && raw['ok'] == true;
    } on MissingPluginException {
      return false;
    } on PlatformException {
      return false;
    } catch (_) {
      return false;
    }
  }

  /// Spec 50.35: the user cancelled a held job. True only when the host dropped
  /// the hold, so the app does not show a cancel the queue still holds.
  Future<bool> cancelHeldPrintJob(String holdId) async {
    if (kIsWeb || holdId.isEmpty) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'cancelHeldJob',
        {'holdId': holdId},
      );
      return raw != null && raw['ok'] == true;
    } on MissingPluginException {
      return false;
    } on PlatformException {
      return false;
    } catch (_) {
      return false;
    }
  }

  /// The user chose "send now" after the time limit (50.35). True only when the host released the
  /// job, so a refusal is never shown as a send.
  Future<bool> sendNowArrivalHold(String holdId) async {
    final hold = _arrivalHolds[holdId];
    if (hold == null) return false;
    if (!hold.sendNow(DateTime.now().toUtc())) return false;
    return claimArrivalHold(hold, 'send_now');
  }

  /// The user cancelled a held job (50.35). The host cancels the queue job, so nothing is sent.
  Future<bool> cancelArrivalHold(String holdId) async {
    final hold = _arrivalHolds[holdId];
    if (hold == null) return false;
    if (!hold.cancel(DateTime.now().toUtc())) return false;
    final ok = await cancelHeldPrintJob(holdId);
    _forgetArrivalHold(holdId);
    _scheduleNotify();
    return ok;
  }

  /// 50.93: the holds the host still has, read after a restart so a hold taken before it is not
  /// invisible on the screen that shows the job. A record this model cannot describe is skipped: a
  /// hold rebuilt from a guess would release on the first signal.
  Future<void> refreshArrivalHolds() async {
    if (kIsWeb) return;
    try {
      final raw = await _channel.invokeMethod<List<dynamic>>('getArrivalHolds');
      if (raw == null) return;
      for (final row in raw) {
        if (row is! Map) continue;
        final map = Map<String, dynamic>.from(row);
        final hold = ArrivalHold.fromHost(map);
        if (hold == null || _arrivalHolds.containsKey(hold.id)) continue;
        _arrivalHolds[hold.id] = hold;
        final jobId = '${map['jobId'] ?? ''}';
        if (jobId.isNotEmpty) _arrivalHoldByJob[jobId] = hold.id;
        final problem = '${map['ssidProblem'] ?? ''}';
        if (problem.isNotEmpty) _arrivalHoldNetworkProblem[hold.id] = problem;
      }
      _scheduleNotify();
    } catch (_) {
      // The host did not answer: no hold is invented from silence.
    }
  }

  /// Asks the host to release a hold, and reports whether anything was sent. The host re-checks the
  /// condition and the deadline, so its yes is the only thing that counts as a send.
  ///
  /// Public, not private, because the refusal is the case that must never read as a send and the only
  /// way to prove it is to answer the host with a no. No annotation: the symbol would then depend on
  /// which meta export a future Flutter ships, and this is one method whose name says what it does.
  Future<bool> claimArrivalHold(ArrivalHold hold, String mode) async {
    final ok = await releaseHeldPrintJob(hold.id, holdMode: mode);
    if (ok) {
      hold.markSent(DateTime.now().toUtc());
      _forgetArrivalHold(hold.id);
    } else {
      // Nothing was sent. The hold is KEPT and re-armed: a refused claim is a deferral, not a deletion, and
      // deleting it here is what left a transient refusal with nothing to retry. The bridge answers one boolean
      // for both "not yet" and "no", so the two cannot be told apart here - the reason is kept with the hold and
      // the card shows it is still waiting.
      hold.claimRefused(DateTime.now().toUtc());
      hold.rearm(DateTime.now().toUtc());
      lastBridgeError =
          'The printer host did not release hold ${hold.id}. Nothing was sent; the hold is still waiting.';
      _arrivalHoldNetworkProblem[hold.id] = lastBridgeError;
    }
    _scheduleNotify();
    return ok;
  }

  void _forgetArrivalHold(String holdId) {
    _arrivalHolds.remove(holdId);
    _arrivalHoldNetworkProblem.remove(holdId);
    _arrivalHoldByJob.removeWhere((_, id) => id == holdId);
  }

  /// 50.32: the host saw a signal. It is only a signal until the stated condition matches, and a
  /// match is a claim the host can still refuse.
  void _onArrivalHoldSignal(Map<dynamic, dynamic> raw) {
    final hold = _arrivalHolds['${raw['holdId'] ?? ''}'];
    if (hold == null) return;
    final HoldSignal signal;
    switch ('${raw['holdKind'] ?? ''}') {
      case 'network':
        signal = HoldSignal.network('${raw['name'] ?? ''}');
        break;
      case 'time':
        signal = const HoldSignal.time();
        break;
      default:
        // A place signal has no host source yet, and an unknown kind is not a condition.
        return;
    }
    if (hold.onSignal(signal, DateTime.now().toUtc())) {
      unawaited(claimArrivalHold(hold, 'condition_met'));
    }
  }

  /// 50.35: the hold changed state on the host. A name that cannot be read is a visible fact, the
  /// deadline passing asks the user, and a released or dropped hold is over - neither sends from here.
  void _onArrivalHoldState(Map<dynamic, dynamic> raw) {
    final holdId = '${raw['holdId'] ?? ''}';
    final status = '${raw['status'] ?? ''}';
    if (status == 'released' || status == 'dropped') {
      _forgetArrivalHold(holdId);
      _scheduleNotify();
      return;
    }
    final problem = '${raw['ssidProblem'] ?? ''}';
    if (problem.isEmpty) {
      _arrivalHoldNetworkProblem.remove(holdId);
    } else {
      _arrivalHoldNetworkProblem[holdId] = problem;
    }
    final hold = _arrivalHolds[holdId];
    if (hold != null && status == 'needsDecision') {
      // The host's deadline is the same one this side computes, so the model makes the same move.
      hold.tick(DateTime.now().toUtc());
    }
    _scheduleNotify();
  }

  /// 50.35: time passes for a hold too. The model releases a hold whose own time arrived; the host
  /// may have released it already, and a refused claim then means it did.
  void _tickArrivalHolds() {
    if (_arrivalHolds.isEmpty) return;
    final now = DateTime.now().toUtc();
    for (final hold in _arrivalHolds.values.toList(growable: false)) {
      if (hold.tick(now)) unawaited(claimArrivalHold(hold, 'condition_met'));
    }
  }

  /// 50.93: what the host still holds, and what a dead process lost, read once at start.
  Future<void> _loadArrivalHoldsOnStart() async {
    await refreshArrivalHolds();
    if (kIsWeb) return;
    try {
      final raw =
          await _channel.invokeMethod<List<dynamic>>('takeDroppedArrivalHolds');
      if (raw == null || raw.isEmpty) return;
      _droppedArrivalHolds = raw
          .whereType<Map>()
          .map((e) => Map<String, dynamic>.from(e))
          .toList(growable: false);
      _scheduleNotify();
    } catch (_) {
      // No answer, no notice: a hold is not invented from silence.
    }
  }

  /// Forgets the place for one printer. True when the host removed one.
  Future<bool> clearPrinterPlace(String printerId) async {
    if (kIsWeb || printerId.isEmpty) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'clearPrinterPlace',
        {'printerId': printerId},
      );
      return raw != null && raw['ok'] == true;
    } on MissingPluginException {
      return false;
    } on PlatformException {
      return false;
    } catch (_) {
      return false;
    }
  }

  /// Spec 50.30: opens the system prompt. Call it only after the reason was shown, and true means
  /// the OS granted access.
  Future<bool> requestLocationPermission() async {
    if (kIsWeb) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('requestLocationPermission');
      return raw != null && raw['granted'] == true;
    } on MissingPluginException {
      return false;
    } on PlatformException {
      return false;
    } catch (_) {
      return false;
    }
  }

  /// Spec 50.28: the phone's last known fix, or null when there is none or access is off. The accuracy
  /// travels with it so the UI can say how rough the estimate is.
  Future<DeviceLocation?> getDeviceLocation() async {
    if (kIsWeb) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('getDeviceLocation');
      if (raw == null || raw['ok'] != true) return null;
      final loc = DeviceLocation.fromMap(Map<String, dynamic>.from(raw));
      return loc.isValid ? loc : null;
    } on MissingPluginException {
      return null;
    } on PlatformException {
      return null;
    } catch (_) {
      return null;
    }
  }

  /// Lifts the "sends paused" state of one printer. True only when the host says ok.
  Future<bool> unfreezePrinterSends(String printerId) async {
    if (kIsWeb || printerId.isEmpty) return false;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'unfreezePrinterSends',
        {'printerId': printerId},
      );
      return raw?['ok'] == true;
    } catch (_) {
      return false;
    }
  }

  /// Row 3.1: print services installed on the phone. Empty when the bridge is missing or the call
  /// fails; an empty list is "none seen", not a statement about the phone.
  Future<List<PrintServiceVm>> listPrintServices() async {
    if (kIsWeb) return const [];
    try {
      final raw = await _channel.invokeMethod<List<dynamic>>('listPrintServices');
      return (raw ?? const [])
          .whereType<Map>()
          .map(PrintServiceVm.fromMap)
          .toList(growable: false);
    } catch (_) {
      return const [];
    }
  }

  /// Row 3.1: opens the service's own add-printers screen. Android offers no way to list a
  /// service's printers, so this is the only route. `opened` is true only when the screen started.
  Future<PrintServiceOpenResult> openPrintServiceAddPrinters(String packageName) async {
    if (kIsWeb || packageName.trim().isEmpty) {
      return const PrintServiceOpenResult(opened: false, reason: 'BRIDGE_UNAVAILABLE');
    }
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'openPrintServiceAddPrinters',
        {'packageName': packageName},
      );
      return PrintServiceOpenResult.fromMap(raw);
    } catch (_) {
      return const PrintServiceOpenResult(opened: false, reason: 'BRIDGE_UNAVAILABLE');
    }
  }

  /// Row 3.1: start reading NFC tags (foreground only). Tags arrive on [nfcTag].
  Future<NfcListenStatus> startNfcTagListening() async {
    if (kIsWeb) return NfcListenStatus.unavailable;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('startNfcTagListening');
      return nfcListenStatusFromCode(raw?['status']?.toString());
    } catch (_) {
      return NfcListenStatus.unavailable;
    }
  }

  Future<void> stopNfcTagListening() async {
    if (kIsWeb) return;
    try {
      await _channel.invokeMethod<void>('stopNfcTagListening');
    } catch (_) {}
  }

  Future<Map<String, dynamic>?> useScannedFile(String outputPath) async {
    if (outputPath.trim().isEmpty || kIsWeb) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'useScannedFile',
        {'outputPath': outputPath},
      );
      return raw?.cast<String, dynamic>();
    } catch (_) {
      return null;
    }
  }

  /// Returns the captured photo's map on success. A failure comes back as
  /// `{ok: false, errorCode: ..., errorMessage: ...}` so the caller can tell a
  /// permission denial from a missing camera app or a cancelled capture. The
  /// host already answers with distinct codes; swallowing every error here was
  /// what turned all of them into the same generic message.
  Future<Map<String, dynamic>?> captureCameraScan() async {
    if (kIsWeb) return null;
    try {
      final raw = await _channel
          .invokeMethod<Map<dynamic, dynamic>>('captureCameraScan');
      return raw?.cast<String, dynamic>();
    } on PlatformException catch (e) {
      return <String, dynamic>{
        'ok': false,
        'errorCode': e.code,
        'errorMessage': e.message,
      };
    } on MissingPluginException {
      return <String, dynamic>{
        'ok': false,
        'errorCode': 'camera_unavailable',
        'errorMessage': 'Camera capture is available only in Android host mode.',
      };
    } catch (e) {
      return <String, dynamic>{
        'ok': false,
        'errorCode': 'camera_failed',
        'errorMessage': '$e',
      };
    }
  }

  /// Whether the host can open the platform document scanner (multi-page, edge
  /// detection and clean-up by Google's scanner). False means the entry point is
  /// hidden, which is what the host documents for a phone without Google Play
  /// services. A missing host (web, tests with no handler) is also false.
  Future<bool> isDocumentScannerAvailable() async {
    if (kIsWeb) return false;
    try {
      return await _channel.invokeMethod<bool>('isDocumentScannerAvailable') ?? false;
    } on PlatformException {
      return false;
    } on MissingPluginException {
      return false;
    }
  }

  /// Opens the platform document scanner and answers its map as the host sends
  /// it: `ok` with `fileName`/`pageCount`/`outputPath` (one PDF, already prepared
  /// as the print source), or `ok: false` with `reason` SCAN_IN_PROGRESS,
  /// SCANNER_UNAVAILABLE, SCAN_CANCELLED or SCAN_FAILED. A transport failure
  /// is reported as its own reason, never as a cancel. When the host also sends
  /// `pages` (the scanner's per-page JPEG files, in scanned order), the delete
  /// step has something real to work with; without it the PDF is the only copy.
  Future<Map<String, dynamic>> scanDocumentWithCamera() async {
    if (kIsWeb) return <String, dynamic>{'ok': false, 'reason': 'SCANNER_UNAVAILABLE'};
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('scanDocumentWithCamera');
      if (raw == null) return <String, dynamic>{'ok': false, 'reason': 'SCAN_FAILED'};
      return raw.cast<String, dynamic>();
    } on MissingPluginException {
      return <String, dynamic>{'ok': false, 'reason': 'SCANNER_UNAVAILABLE'};
    } on PlatformException catch (e) {
      return <String, dynamic>{'ok': false, 'reason': 'SCAN_FAILED', 'errorMessage': e.message};
    } catch (e) {
      return <String, dynamic>{'ok': false, 'reason': 'SCAN_FAILED', 'errorMessage': '$e'};
    }
  }

  /// Rebuilds the print source from the pages the person kept (row 52.26).
  /// [fileNames] are the scanner's own page files, in the order they are to be
  /// printed; the host composes them into one PDF and prepares it as the print
  /// source, so the confirm screen and the copies stepper are the same ones.
  /// Answers `ok` with `fileName`/`pageCount`/`outputPath`, or `ok: false` with
  /// reason REBUILD_INVALID (nothing to build), REBUILD_UNAVAILABLE (this host
  /// has no such method) or REBUILD_FAILED. The original scanned PDF is left
  /// untouched by all three, so a failure is reported as a failure and never as
  /// a silent hand-off of a file the person did not choose.
  Future<Map<String, dynamic>> rebuildScanPdfFromPages(List<String> fileNames) async {
    if (kIsWeb) return <String, dynamic>{'ok': false, 'reason': 'REBUILD_UNAVAILABLE'};
    if (fileNames.isEmpty) return <String, dynamic>{'ok': false, 'reason': 'REBUILD_INVALID'};
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
          'rebuildScanPdfFromPages', <String, dynamic>{'fileNames': fileNames});
      if (raw == null) return <String, dynamic>{'ok': false, 'reason': 'REBUILD_FAILED'};
      return raw.cast<String, dynamic>();
    } on MissingPluginException {
      return <String, dynamic>{'ok': false, 'reason': 'REBUILD_UNAVAILABLE'};
    } on PlatformException catch (e) {
      return <String, dynamic>{'ok': false, 'reason': 'REBUILD_FAILED', 'errorMessage': e.message};
    } catch (e) {
      return <String, dynamic>{'ok': false, 'reason': 'REBUILD_FAILED', 'errorMessage': '$e'};
    }
  }

  /// Asks the host to delete the scanner's page files once nothing can need them
  /// any more: after a rebuild, or when the delete card goes away without one.
  /// Silent on purpose - they are cache files under the app's own scans folder,
  /// and a delete that fails costs nothing a person has to fix. The names are
  /// sent one by one, never a directory, so the host removes only files it wrote.
  Future<void> discardScanPageFiles(List<String> fileNames) async {
    if (kIsWeb || fileNames.isEmpty) return;
    try {
      await _channel.invokeMethod<void>('discardScanPages', <String, dynamic>{'fileNames': fileNames});
    } catch (_) {
      // A host without this method keeps the files until the cache is evicted.
    }
  }

  /// THE capture path for camera features: asks the host for one photo and
  /// answers [StillPhotoResult] (saved file, cancelled, or a failure code).
  /// The host asks for the camera permission on this call, so a refusal comes
  /// back as `camera_permission_denied[_permanently]`, never as silence.
  /// Unlike [captureCameraScan] it does not start a print session.
  Future<StillPhotoResult> captureStillPhoto() async {
    if (kIsWeb) {
      return const StillPhotoResult.failed(
          'camera_unavailable', 'Camera capture is available only in Android host mode.');
    }
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('captureStillPhoto');
      return StillPhotoResult.fromHost(raw?.cast<String, dynamic>());
    } on PlatformException catch (e) {
      return StillPhotoResult.fromHost(<String, dynamic>{
        'ok': false,
        'errorCode': e.code,
        'errorMessage': e.message,
      });
    } on MissingPluginException {
      return const StillPhotoResult.failed(
          'camera_unavailable', 'Camera capture is available only in Android host mode.');
    } catch (e) {
      return StillPhotoResult.failed('camera_failed', '$e');
    }
  }

  /// Reads text from a saved screen crop (the `path` of a [CroppedStill]) with the
  /// on-device reader. Answers [ScreenReadResult]: read, noText, notClear or
  /// failed(code). A failure is never reported as noText.
  Future<ScreenReadResult> readScreenText(String path) async {
    if (kIsWeb) return const ScreenReadResult.failed('ocr_unavailable');
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('readScreenText', {'path': path});
      return ScreenReadResult.fromHost(raw?.cast<String, dynamic>());
    } on MissingPluginException {
      return const ScreenReadResult.failed('ocr_unavailable');
    } on PlatformException catch (e) {
      return ScreenReadResult.failed(e.code.isEmpty ? 'ocr_failed' : e.code);
    } catch (_) {
      return const ScreenReadResult.failed('ocr_failed');
    }
  }

  /// Rows 32.5/32.7: host-generated sheet and compatibility findings for the live draft.
  Future<Map<String, dynamic>?> documentPlanReview() async {
    if (kIsWeb || _selectedPrinterId == null) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('getDocumentPlanReview', {
        ...printDraft,
        'printerId': _selectedPrinterId,
      });
      return raw?.map((k, v) => MapEntry(k.toString(), v));
    } catch (_) {
      return null;
    }
  }

  Future<PrintSetupVm> currentPrintSetup() async {
    // A setup request must always be tied to the printer the user explicitly
    // chose.  Falling back to the first discovered printer made a missing
    // selection look valid and could configure a job for the wrong device.
    final printerId = _selectedPrinterId;
    if (printerId == null || printerId.isEmpty) {
      return _emptySetup('No printer selected.');
    }

    if (kIsWeb) {
      return _emptySetup(
          'Print setup bridge is available in Android host mode.');
    }

    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'getPrintSetupState',
        {'printerId': printerId},
      );
      if (raw == null) {
        return _emptySetup(
            'Print setup state was not returned by the native bridge.');
      }
      final setup = PrintSetupVm.fromMap(raw);
      if (setup.fileName.isNotEmpty) {
        _selectedPrintSource = setup.fileName;
      }
      return setup;
    } catch (e) {
      lastBridgeError = e.toString();
      return _emptySetup('setup_unavailable');
    }
  }

  PrintSetupVm _emptySetup(String warning) {
    return PrintSetupVm(
      fileName: _preview.fileName,
      mimeType: _preview.mimeType,
      pageCount: _preview.totalPages,
      pageRange: _preview.pageRange,
      selectedPages: _preview.selectedPages,
      supportsPageSelection: _preview.pageSelectionSupported,
      protocolOptions: const [],
      paperSizes: const [],
      colorModes: const [],
      pageDeliveryOptions: const [],
      duplexModes: const [],
      qualities: const [],
      inputTrays: const [],
      orientations: const [],
      mediaTypes: const [],
      support: const {
        'copies': 'limited',
        'paperSize': 'unknown',
        'tray': 'unknown',
        'duplex': 'unknown',
        'color': 'unknown',
        'quality': 'unknown',
        'scaling': 'unknown',
        'margins': 'unsupported',
        'pageRange': 'unknown',
      },
      defaults: const {
        'protocol': '',
        'copies': 1,
        'orientation': '',
        'paperSize': '',
        'paperSource': '',
        'quality': '',
        'colorMode': '',
        'duplexMode': '',
        'scalingMode': '',
        'mediaType': '',
      },
      warnings: [warning],
      canSubmit: false,
      // A setup that could not be built matched nothing: it is not a fallback match of some kind.
      catalogMatchType: 'unresolved',
      catalogDisplayLabel: 'Generic printer representation',
      catalogImageAssetKey: 'generic',
      catalogImageUrl: '',
      capabilityTruth: 'UNKNOWN',
      capabilitySource: '',
    );
  }

  /// Optional, honest cost estimation. The native model returns `available:
  /// false` when neither user prices nor measured consumption were supplied;
  /// callers must not turn that state into a currency value.
  /// Spec 38.4: the busy-printer notice for the job being confirmed. The host answers with either an
  /// alternative to offer or the reason it offers none; both are absent when the printer is not busy.
  Future<Map<String, dynamic>> getBusyNotice({
    required String printerId,
    int? pages,
    int copies = 1,
    bool? colorContent,
    bool wantsDuplex = false,
    String? mediaSize,
    String? mediaType,
  }) async {
    if (kIsWeb || printerId.trim().isEmpty) {
      return const {'ok': false};
    }
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'getBusyNotice',
        {
          'printerId': printerId.trim(),
          if (pages != null) 'pages': pages,
          'copies': copies,
          if (colorContent != null) 'colorContent': colorContent,
          'wantsDuplex': wantsDuplex,
          if (mediaSize != null && mediaSize.trim().isNotEmpty)
            'mediaSize': mediaSize.trim(),
          if (mediaType != null && mediaType.trim().isNotEmpty)
            'mediaType': mediaType.trim(),
        },
      );
      return raw?.cast<String, dynamic>() ?? const {'ok': false};
    } catch (_) {
      // An older host does not answer this at all. The screen then shows no notice, which is the truth:
      // nothing was reported, and nothing is invented in its place.
      return const {'ok': false};
    }
  }

  Future<Map<String, dynamic>> estimatePrintCost({
    required int pages,
    required int copies,
    int colorPages = 0,
    String? paperType,
    Map<String, double>? paperCostByType,
    double? paperCostPerSheet,
    double? pageCost,
    double? colorSurchargePerPage,
    double? tonerCostPerPercent,
    double? measuredTonerPercentPerPage,
    bool actualConsumptionMeasured = false,
    String currency = '',
  }) async {
    if (kIsWeb) {
      return const {'available': false, 'reason': 'ANDROID_HOST_REQUIRED'};
    }
    final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'estimatePrintCost',
      {
        'pages': pages,
        'copies': copies,
        'colorPages': colorPages,
        if (paperType != null && paperType.trim().isNotEmpty)
          'paperType': paperType.trim(),
        if (paperCostByType != null && paperCostByType.isNotEmpty)
          'paperCostByType': paperCostByType,
        if (paperCostPerSheet != null) 'paperCostPerSheet': paperCostPerSheet,
        if (pageCost != null) 'pageCost': pageCost,
        if (colorSurchargePerPage != null)
          'colorSurchargePerPage': colorSurchargePerPage,
        if (tonerCostPerPercent != null)
          'tonerCostPerPercent': tonerCostPerPercent,
        if (measuredTonerPercentPerPage != null)
          'measuredTonerPercentPerPage': measuredTonerPercentPerPage,
        'actualConsumptionMeasured': actualConsumptionMeasured,
        'currency': currency,
      },
    );
    return raw?.cast<String, dynamic>() ??
        const {'available': false, 'reason': 'NO_RESPONSE'};
  }

  Future<Map<String, dynamic>> submitPrintPlan({
    required String printerId,
    required int copies,
    required String protocol,
    required String orientation,
    String? paperSize,
    required String paperSource,
    String? quality,
    required String colorMode,
    required String duplexMode,
    /// 34.11: the finishing the person chose, in the app's own vocabulary. Null or empty is
    /// "nobody chose one", and the host then sends no finishings attribute at all.
    String? finishing,
    required String scalingMode,
    required String mediaType,
    required String pageRange,
    String? requestTraceId,
    String? decisionId,
    int holdSeconds = 0,
    int? marginMm,
    int? pagesPerSheet,
    // 30.2 stage B: the user's answer to this plan, and whether the decision he was shown said it
    // needed one. The host puts them on the plan and the engine refuses a plan that needed
    // confirmation and carries none.
    bool planConfirmed = false,
    bool? planNeedsConfirmation,
    // 38.21: the screen's answer to the office text-route question. Null leaves the
    // key off, which the engine reads as "no answer of its own" and resolves to the
    // plan's confirmation, so every existing caller keeps the behaviour it has. The
    // confirm screen always sends a real true or false: an absent answer there is
    // the defect the row removes.
    bool? officeTextApproved,
  }) async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'submitPrintPlan',
      {
        // Same id that was given to setSecurePrint; the engine joins on it.
        if (requestTraceId != null && requestTraceId.isNotEmpty) 'requestTraceId': requestTraceId,
        // The recorded decision this print belongs to (7f9). Optional: a host
        // that could not write a record submits without one.
        if (decisionId != null && decisionId.isNotEmpty) 'decisionId': decisionId,
        // 30.2 stage B: only ever sent as true. A false would be a claim that nobody confirmed, which
        // is what an absent key already means.
        if (planConfirmed) 'planConfirmed': true,
        if (planNeedsConfirmation != null) 'planNeedsConfirmation': planNeedsConfirmation,
        // 38.21: sent only when the caller has an answer, so a host that was never
        // asked keeps the engine's fallback instead of receiving a made-up false.
        if (officeTextApproved != null) 'officeTextApproved': officeTextApproved,
        // 0 keeps the immediate dispatch. The engine clamps to 0..30.
        if (holdSeconds > 0) 'holdSeconds': holdSeconds,
        'printerId': printerId,
        'copies': copies,
        'protocol': protocol,
        'orientation': orientation,
        // Absent, not blank, when the printer reported no media size: the
        // engine then writes no media attribute and the printer uses its own.
        if (paperSize != null && paperSize.trim().isNotEmpty)
          'paperSize': paperSize.trim(),
        'paperSource': paperSource,
        if (quality != null && quality.trim().isNotEmpty)
          'quality': quality.trim(),
        'colorMode': colorMode,
        'duplexMode': duplexMode,
        // 34.11: absent when nothing was chosen, so the engine can tell "no finishing asked for"
        // from "a finishing was named" - an empty string would be the second fact said badly.
        if (finishing != null && finishing.trim().isNotEmpty) 'finishing': finishing.trim(),
        'scalingMode': scalingMode,
        'mediaType': mediaType,
        'pageRange': pageRange,
        // Spec 34.26: always present, null when the user asked for no margin. Never 0 unless the
        // user typed 0: absent is not zero, and a real zero asks for edge-to-edge. The key names the
        // unit because the host's own field is hundredths of a millimetre.
        'marginMillimetres': marginMm,
        // Spec 6.19: the pages-per-side the job asks for, always present and null when the user asked
        // for nothing. Sent here as well as on setPrintJobOptions, so the value does not depend on the
        // order the screens happen to call the host in.
        'pagesPerSheet': pagesPerSheet,
      },
    );
    await _tick();
    return (result?.cast<String, dynamic>() ??
        {'submitted': false, 'error': 'No response'});
  }

  // ---- Numeral style (spec 50.72). Host: getNumeralStyle / setNumeralStyle.
  // The host says "western" or "arabicIndic" (or null when never chosen); the
  // model says western or hindi. Null keeps the western default and is not
  // written back.

  /// The saved choice. Every screen that shows a date or a count reads it.
  late final NumeralPreference numerals =
      NumeralPreference(save: _saveNumeralStyle)..addListener(_scheduleNotify);

  /// [text] with its digits in the saved style, for screens that show numbers.
  String numeralText(String text) => applyNumerals(text, numerals.value);

  static NumeralStyle? _numeralFromHost(Object? v) => switch (v) {
        'western' => NumeralStyle.western,
        'arabicIndic' => NumeralStyle.hindi,
        _ => null,
      };

  /// Reads the saved choice. A host that cannot answer leaves the default.
  Future<void> loadNumeralStyle() async {
    if (kIsWeb || _disposed) return;
    try {
      final raw =
          await _channel.invokeMethod<Map<dynamic, dynamic>>('getNumeralStyle');
      if (raw == null || raw['ok'] != true || _disposed) return;
      final style = _numeralFromHost(raw['numeralStyle']);
      if (style != null) numerals.value = style;
    } catch (_) {}
  }

  Future<void> _saveNumeralStyle(NumeralStyle style) async {
    if (kIsWeb) throw StateError('numeral style needs the host');
    final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'setNumeralStyle',
      {'numeralStyle': style == NumeralStyle.hindi ? 'arabicIndic' : 'western'},
    );
    // Only an ok reply that echoes the choice counts as saved.
    if (raw == null ||
        raw['ok'] != true ||
        _numeralFromHost(raw['numeralStyle']) != style) {
      throw StateError('numeral style not saved');
    }
  }

  /// `getReprintDecision` (spec 50.67): may this job be reprinted, and must the
  /// user confirm a possible duplicate. Null when the host gives no usable ok
  /// answer: that is never "allowed".
  Future<ReprintDecision?> getReprintDecision(String jobId) async {
    if (jobId.trim().isEmpty || kIsWeb) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'getReprintDecision',
        {'jobId': jobId},
      );
      if (raw == null) return null;
      return ReprintDecision.fromMap(
          {for (final e in raw.entries) e.key.toString(): e.value});
    } catch (_) {
      return null;
    }
  }

  /// `reprintJob`: the host re-checks the printer live and sends only to a
  /// printer it confirmed available. [confirmed] is the user's explicit yes to a
  /// possible duplicate. Any failure to get an answer is a not-sent outcome.
  Future<ReprintOutcome> reprintJob(String jobId, {bool confirmed = false}) async {
    if (jobId.trim().isEmpty || kIsWeb) return ReprintOutcome.noAnswer;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'reprintJob',
        {'jobId': jobId, 'confirmed': confirmed},
      );
      if (raw == null) return ReprintOutcome.noAnswer;
      final out = ReprintOutcome.fromMap(
          {for (final e in raw.entries) e.key.toString(): e.value});
      if (out.sent) await refreshData();
      return out;
    } catch (_) {
      return ReprintOutcome.noAnswer;
    }
  }

  /// `getUndoHoldState` — the state of one undo hold. Keys: state, remainingMs,
  /// label, printerName, failureCode, failureKey, undoPossible. Null when the host
  /// cannot answer; an unknown state is the caller's to treat as unknown.
  Future<Map<String, dynamic>?> getUndoHoldState(String holdId) async {
    if (holdId.trim().isEmpty || kIsWeb) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'getUndoHoldState',
        {'holdId': holdId},
      );
      if (raw == null) return null;
      return {for (final e in raw.entries) e.key.toString(): e.value};
    } catch (_) {
      return null;
    }
  }

  /// `undoPrintHold` — asks the engine to cancel a held job. Keys: outcome (an
  /// engine outcome name) and hold (the state map after the attempt). Null when
  /// the host cannot answer, which is not a success.
  Future<Map<String, dynamic>?> undoPrintHold(String holdId) async {
    if (holdId.trim().isEmpty || kIsWeb) return null;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'undoPrintHold',
        {'holdId': holdId},
      );
      if (raw == null) return null;
      return {for (final e in raw.entries) e.key.toString(): e.value};
    } catch (_) {
      return null;
    }
  }

  /// `takeDroppedUndoHolds` — holds the app lost, for example after a process
  /// death. Taking them clears them on the engine side, so the result is shown
  /// once. Empty on an older host or a failure.
  Future<List<Map<String, dynamic>>> takeDroppedUndoHolds() async {
    if (kIsWeb) return const [];
    try {
      final raw = await _channel.invokeMethod<List<dynamic>>('takeDroppedUndoHolds');
      if (raw == null) return const [];
      final holds = <Map<String, dynamic>>[];
      for (final item in raw) {
        if (item is Map) {
          holds.add({for (final e in item.entries) e.key.toString(): e.value});
        }
      }
      return holds;
    } catch (_) {
      return const [];
    }
  }

  // ---------------------------------------------------------------------
  // Held jobs and the secure-print store behind them.
  //
  // The engine reads the PIN at dispatch, not at submit, so the store has to
  // outlive the screen that started it: a user who leaves the confirm screen
  // while the job is held still has a PIN waiting on the engine, and a disposed
  // State cannot be the thing that clears it. So the bridge watches the hold
  // itself and releases the store when the engine reports a final state. The
  // card only displays; nothing about the store depends on it being on screen.
  //
  // The engine is not relied on to expire the store: it has not been confirmed
  // to do so.
  // ---------------------------------------------------------------------
  static const Duration _holdPollEvery = Duration(seconds: 2);

  /// 90 rounds at two seconds: a 30s hold plus a dispatch, with room to spare.
  static const int _holdPollMaxRounds = 90;

  final Map<String, _HeldJobWatch> _heldJobs = <String, _HeldJobWatch>{};
  Timer? _holdTicker;

  /// Starts watching a held job. Both ids are needed, so a held answer with no
  /// hold id is not tracked: nothing could ever report its end.
  void trackHeldJob(String holdId, String? requestTraceId) {
    final id = holdId.trim();
    final trace = (requestTraceId ?? '').trim();
    if (id.isEmpty || trace.isEmpty || _disposed) return;
    _heldJobs[id] = _HeldJobWatch(id, trace);
    // One listener, however many holds are watched: addListener does not dedupe.
    if (!_holdListenerOn) {
      undoHoldFailure.addListener(_onHoldFailure);
      _holdListenerOn = true;
    }
    _holdTicker ??= Timer.periodic(_holdPollEvery, (_) {
      // Skipped, not queued: a slow getUndoHoldState must not make the ticker
      // hammer the poll and burn the rounds. A skipped tick is the next tick's
      // work.
      if (!_polling) _pollHeldJobs();
    });
    // One immediate look: a hold can already be over by the time this runs.
    _pollHeldJobs();
  }

  void _onHoldFailure() {
    if (_disposed) return;
    // The engine announced a failure: look now, and give an exhausted watch
    // another chance. Nothing else about a hold is announced. The ticker may
    // have been stopped when every watch was exhausted, so it is restarted here.
    for (final watch in _heldJobs.values) {
      watch.exhausted = false;
      watch.rounds = 0;
    }
    _holdTicker ??= Timer.periodic(_holdPollEvery, (_) {
      if (!_polling) _pollHeldJobs();
    });
    // The listener's own call is the one that may queue behind a running poll.
    _pollHeldJobs();
  }

  /// One poll at a time. The ticker and an undo_hold_failed event can ask for a
  /// poll in the same moment; without this, the second pass would count rounds
  /// against the same hold twice and reach the cap early.
  bool _polling = false;

  /// A call that arrived while a poll was running. Only trackHeldJob and the
  /// failure listener can set it, because the ticker skips instead of queueing:
  /// the running poll then goes round again, so an event that lands mid-poll
  /// still gets its look in.
  bool _pollAgain = false;

  /// Whether _onHoldFailure is attached, so a second hold does not attach it
  /// twice.
  bool _holdListenerOn = false;

  Future<void> _pollHeldJobs() async {
    if (_disposed) return;
    if (_polling) {
      _pollAgain = true;
      return;
    }
    _polling = true;
    try {
      do {
        _pollAgain = false;
        await _pollOnce();
      } while (_pollAgain && !_disposed);
    } finally {
      _polling = false;
      _stopHoldTickerIfIdle();
    }
  }

  Future<void> _pollOnce() async {
    for (final watch in _heldJobs.values.toList(growable: false)) {
      if (watch.finished || watch.exhausted) continue;
      watch.rounds++;
      final vm = UndoHoldVm.fromMap(await getUndoHoldState(watch.holdId));
      if (_disposed) return;
      if (vm != null && holdEndEffects(vm.kind).isFinal) {
        await _releaseWatch(watch);
        continue;
      }
      if (watch.rounds >= _holdPollMaxRounds) {
        // Bounded. A hold the engine will not describe is not cleared here: the
        // job may still be held, and the engine reads the PIN at dispatch, so a
        // blind clear could break a send that is still coming. The watch stays
        // in the map (trace ids only, never a PIN), stops polling, and a later
        // undo_hold_failed event or an explicit release can still end it.
        watch.exhausted = true;
      }
    }
  }

  /// Stops what no longer has anything to do. Two different questions:
  ///  - is anything left to poll? An exhausted watch is not polled, so the
  ///    ticker can stop while such a watch is still in the map;
  ///  - is anything left at all? Only when every watch is finished is the
  ///    listener removed, so an exhausted watch can still be revived by an
  ///    undo_hold_failed event.
  void _stopHoldTickerIfIdle() {
    // A disposed ChangeNotifier must not be listened to, unlistened or ticked.
    if (_disposed) return;
    final anyUnfinished = _heldJobs.values.any((w) => !w.finished);
    if (!anyUnfinished) {
      _holdTicker?.cancel();
      _holdTicker = null;
      if (_holdListenerOn) {
        undoHoldFailure.removeListener(_onHoldFailure);
        _holdListenerOn = false;
      }
      return;
    }
    final anyPollable = _heldJobs.values.any((w) => !w.finished && !w.exhausted);
    if (!anyPollable) {
      _holdTicker?.cancel();
      _holdTicker = null;
    }
  }

  /// Releases the store for [holdId] now, whatever the poll thinks. Returns the
  /// trace id it cleared, or null when nothing was cleared.
  Future<String?> releaseHeldJob(String holdId) async {
    final watch = _heldJobs[holdId.trim()];
    if (watch == null) return null;
    return _releaseWatch(watch);
  }

  /// Clears the store and forgets the hold, in that order: the entry is removed
  /// only after the clear went through, so a failed clear leaves the hold
  /// tracked and a later answer can try again.
  Future<String?> _releaseWatch(_HeldJobWatch watch) async {
    if (watch.finished) return null;
    watch.finished = true;
    var cleared = false;
    try {
      final outcome = await _invokeOp('clearSecurePrint', <String, dynamic>{
        'requestTraceId': watch.traceId,
      });
      cleared = outcome.available &&
          outcome.error.isEmpty &&
          outcome.payload?['ok'] != false;
    } catch (_) {
      cleared = false;
    }
    if (!cleared) {
      watch.finished = false;
      return null;
    }
    _heldJobs.remove(watch.holdId);
    _stopHoldTickerIfIdle();
    return watch.traceId;
  }

  /// Holds the app lost, for example after a process death, kept at app level.
  ///
  /// `takeDroppedUndoHolds` clears them on the engine side, so they are taken
  /// once per app session: a second visit to the print screen must not report
  /// them again, and dismissing the notice must stick. Empty until loaded.
  final ValueNotifier<List<Map<String, dynamic>>> droppedUndoHolds =
      ValueNotifier<List<Map<String, dynamic>>>(const []);
  bool _droppedUndoHoldsLoaded = false;

  /// Takes the dropped holds once, at app level. Safe to call from any build:
  /// only the first call reaches the host.
  Future<void> ensureDroppedUndoHoldsLoaded() async {
    if (_droppedUndoHoldsLoaded) return;
    _droppedUndoHoldsLoaded = true;
    final holds = await takeDroppedUndoHolds();
    if (_disposed || holds.isEmpty) return;
    droppedUndoHolds.value = holds;
  }

  /// Puts the dropped-holds notice away. The engine side was already cleared by
  /// the take, so nothing is lost by dismissing it.
  void dismissDroppedUndoHolds() {
    droppedUndoHolds.value = const [];
  }

  /// `getEngineFlags` — capability flags; all false on older hosts or failure.
  Future<EngineFlags> getEngineFlags() async {
    if (kIsWeb) return const EngineFlags();
    final outcome = await _invokeOp('getEngineFlags');
    if (!outcome.available) return const EngineFlags();
    return EngineFlags.fromMap(outcome.payload);
  }

  /// `setSecurePrint` — holds the PIN in engine memory for [requestTraceId].
  /// Returns null on success, or the engine's error code. The PIN is never
  /// logged or stored on the Flutter side.
  Future<String?> setSecurePrint({
    required String requestTraceId,
    required String pin,
    String? holdUntil,
    required String protocol,
    /// 51.87: the job was asked to be held. The host records the intent against this trace id before it
    /// judges the values, so a hold whose credentials are missing or refused cannot be submitted as an
    /// ordinary job - the intent is on the record, not only in this screen's memory.
    bool holdRequested = false,
  }) async {
    final outcome = await _invokeOp('setSecurePrint', <String, dynamic>{
      'requestTraceId': requestTraceId,
      'pin': pin,
      if (holdUntil != null && holdUntil.isNotEmpty) 'holdUntil': holdUntil,
      if (holdRequested) 'holdRequested': true,
      'protocol': protocol,
    });
    if (!outcome.available) return 'UNAVAILABLE';
    if (outcome.error.isNotEmpty) return outcome.error;
    final payload = outcome.payload;
    if (payload != null && payload['ok'] == true) return null;
    return payload?['error']?.toString() ?? 'UNKNOWN';
  }

  /// `clearSecurePrint` — best effort; the engine also expires it after 10 min.
  Future<void> clearSecurePrint(String requestTraceId) async {
    if (kIsWeb) return;
    await _invokeOp('clearSecurePrint', <String, dynamic>{'requestTraceId': requestTraceId});
  }

  /// `getLostWaitingJobs` — prints that were waiting and never sent; empty on any failure.
  Future<List<LostWaitingJobVm>> getLostWaitingJobs() async {
    if (kIsWeb) return const [];
    final outcome = await _invokeOp('getLostWaitingJobs');
    if (!outcome.available) return const [];
    return LostWaitingJobVm.listFromMap(outcome.payload);
  }

  /// `dismissLostWaitingJobs` — best effort; the notice is already hidden.
  Future<void> dismissLostWaitingJobs() async {
    if (kIsWeb) return;
    await _invokeOp('dismissLostWaitingJobs');
  }

  /// `setQuickPrintCardAvailable` — tells the host the UI has the share card, so
  /// a shared file waits for it instead of the old path. Call before bootstrap.
  Future<void> setQuickPrintCardAvailable(bool enabled) async {
    if (kIsWeb) return;
    await _invokeOp('setQuickPrintCardAvailable', <String, dynamic>{'enabled': enabled});
  }

  /// Why the last [takePendingSharedFile] produced nothing even though a share
  /// was waiting: the channel error, or the host's note when it could not read
  /// the file. Empty when there was simply no share to take. The shell reads it
  /// so a dropped share is visible on screen instead of landing on Home.
  String lastSharedFileError = '';

  /// `takePendingSharedFile` — the waiting shared file, or null when none (or on
  /// any failure, with the reason kept in [lastSharedFileError]).
  Future<SharedFileVm?> takePendingSharedFile() async {
    if (kIsWeb) return null;
    lastSharedFileError = '';
    final outcome = await _invokeOp('takePendingSharedFile');
    final payload = outcome.payload;
    if (!outcome.available) {
      lastSharedFileError = outcome.message;
      return null;
    }
    if (outcome.error.isNotEmpty) {
      lastSharedFileError =
          outcome.message.isEmpty ? outcome.error : '${outcome.error}: ${outcome.message}';
      return null;
    }
    if (payload == null) return null;
    final vm = SharedFileVm.fromMap(payload);
    if (!vm.hasFile) {
      // count > 0 means a share is waiting but the host could not hand it over.
      if (vm.count > 0) {
        lastSharedFileError = vm.note.isEmpty ? 'SHARED_FILE_UNREADABLE' : vm.note;
      }
      return null;
    }
    return vm;
  }

  /// `confirmSharedFile` — builds the print session from the first shared file.
  /// The reply is the same map as `getPreviewState`; there is no ok key. Success
  /// is: the call did not throw AND the reply says hasSource. A thrown error is
  /// a failure and its message is returned for the screen to show. The host may
  /// keep the pending file after a failure, so the caller keeps it for a retry.
  Future<({bool ok, String message})> confirmSharedFile() async {
    if (kIsWeb) return (ok: false, message: '');
    final outcome = await _invokeOp('confirmSharedFile');
    if (!outcome.available) return (ok: false, message: '');
    if (outcome.error.isNotEmpty) return (ok: false, message: outcome.message);
    final payload = outcome.payload;
    if (payload == null) return (ok: false, message: '');
    final vm = PreviewStateVm.fromMap(payload);
    if (!vm.hasSource) return (ok: false, message: '${payload['error'] ?? ''}');
    _preview = vm;
    _selectedPrintSource = vm.fileName.isNotEmpty ? vm.fileName : null;
    _printDraft.clear();
    _scheduleNotify();
    return (ok: true, message: '');
  }

  /// `useLastDocument` (spec 50.2): the host reopens the last document. Success
  /// is an ok:true reply that describes a real source; every other reply, error
  /// or missing answer is a failure the screen words, and the current document
  /// is left as it was.
  Future<({bool ok, LastDocumentFailure? failure})> useLastDocument() async {
    if (kIsWeb) return (ok: false, failure: LastDocumentFailure.unknown);
    final outcome = await _invokeOp('useLastDocument');
    final payload = outcome.payload;
    if (!outcome.available || outcome.error.isNotEmpty || payload == null) {
      return (ok: false, failure: LastDocumentFailure.unknown);
    }
    if (payload['ok'] != true) {
      return (ok: false, failure: lastDocumentFailure(payload['code']));
    }
    final vm = PreviewStateVm.fromMap(payload);
    if (!vm.hasSource) {
      return (ok: false, failure: LastDocumentFailure.unknown);
    }
    _preview = vm;
    _selectedPrintSource = vm.fileName.isNotEmpty ? vm.fileName : null;
    _printDraft.clear();
    _scheduleNotify();
    return (ok: true, failure: null);
  }

  /// `getLastSuccessfulSettings` (spec 50.4): the settings of the last print of
  /// this file type on this printer that the printer confirmed. Null when the
  /// host has none or cannot answer: the setup then keeps the host defaults.
  Future<FinishedPrint?> getLastSuccessfulSettings(
      String printerId, String fileType) async {
    if (kIsWeb || printerId.isEmpty || fileType.isEmpty) return null;
    final outcome = await _invokeOp('getLastSuccessfulSettings',
        <String, dynamic>{'printerId': printerId, 'fileType': fileType});
    final payload = outcome.payload;
    if (!outcome.available ||
        outcome.error.isNotEmpty ||
        payload == null ||
        payload['ok'] != true ||
        payload['found'] != true) {
      return null;
    }
    final entry = payload['print'];
    return FinishedPrint.fromHostMap(entry is Map ? entry : null);
  }

  /// `dismissSharedFile` — drops the waiting shared file. Never throws.
  Future<void> dismissSharedFile() async {
    if (kIsWeb) return;
    await _invokeOp('dismissSharedFile');
  }

  /// `setInterruptedSendDialogAvailable` — tells the engine the UI can show the
  /// interrupted-send choice, which switches off the legacy "press twice" path.
  Future<void> setInterruptedSendDialogAvailable(bool enabled) async {
    if (kIsWeb) return;
    await _invokeOp('setInterruptedSendDialogAvailable', <String, dynamic>{'enabled': enabled});
  }

  /// `getInterruptedSends` — pending uncertain sends; empty on any failure.
  Future<List<InterruptedSendVm>> getInterruptedSends() async {
    if (kIsWeb) return const [];
    final outcome = await _invokeOp('getInterruptedSends');
    if (!outcome.available) return const [];
    return InterruptedSendVm.listFromMap(outcome.payload);
  }

  /// `planResume` — what a resume would send (PDF only).
  ///
  /// With [pageSelection] the engine parses and validates the typed selection
  /// (Arabic digits and the Arabic comma are accepted) and answers with a
  /// `pageSelection` plan, or `invalidSelection` with a reason to show as
  /// received. Without it the `startPage` behaviour is unchanged.
  Future<ResumePlanVm> planResume({
    String originalRange = '',
    int? totalPages,
    int? startPage,
    required bool isPdf,
    String? pageSelection,
  }) async {
    final selection = pageSelection?.trim() ?? '';
    final outcome = await _invokeOp('planResume', <String, dynamic>{
      if (originalRange.isNotEmpty) 'originalRange': originalRange,
      if (totalPages != null && totalPages > 0) 'totalPages': totalPages,
      if (startPage != null) 'startPage': startPage,
      'isPdf': isPdf,
      if (selection.isNotEmpty) 'pageSelection': selection,
    });
    if (!outcome.available) return const ResumePlanVm(canContinue: false);
    return ResumePlanVm.fromMap(outcome.payload);
  }

  /// `resolveInterruptedSend` — records the user's pick. True when the engine said ok.
  /// [choice] is `resendAll`, `continueFromPage` or `pageSelection`.
  Future<bool> resolveInterruptedSend({
    required String submissionKey,
    required String choice,
    int? page,
    String? pageSelection,
    String? originalRange,
    int? totalPages,
  }) async {
    final selection = pageSelection?.trim() ?? '';
    final outcome = await _invokeOp('resolveInterruptedSend', <String, dynamic>{
      'submissionKey': submissionKey,
      'choice': choice,
      if (page != null) 'page': page,
      if (selection.isNotEmpty) 'pageSelection': selection,
      if (originalRange != null && originalRange.isNotEmpty) 'originalRange': originalRange,
      if (totalPages != null && totalPages > 0) 'totalPages': totalPages,
    });
    return outcome.available && outcome.error.isEmpty && outcome.payload?['ok'] == true;
  }

  /// `explainPrintDecision` — read-only: which printer and tray the engine
  /// would use for this job, why, and what it ruled out. It never switches
  /// anything. Null when the host cannot answer, so the UI hides the panel
  /// instead of inventing a plan.
  Future<PrintDecisionVm?> explainPrintDecision({
    String? pages,
    int? copies,
    bool? colorContent,
    bool? wantsDuplex,
    String? mediaSize,
    String? mediaType,
    String? quality,
    String? finishing,
    List<String>? printerIds,
  }) async {
    if (kIsWeb) return null;
    final outcome = await _invokeOp('explainPrintDecision', <String, dynamic>{
      if (pages != null && pages.trim().isNotEmpty) 'pages': pages.trim(),
      if (copies != null && copies > 0) 'copies': copies,
      if (colorContent != null) 'colorContent': colorContent,
      if (wantsDuplex != null) 'wantsDuplex': wantsDuplex,
      if (mediaSize != null && mediaSize.isNotEmpty) 'mediaSize': mediaSize,
      if (mediaType != null && mediaType.isNotEmpty) 'mediaType': mediaType,
      if (quality != null && quality.isNotEmpty) 'quality': quality,
      // 34.11: the finishing the job asks for, on the same rule submitPrintPlan uses. Absent is
      // nobody asked; it is never "no finishing allowed". Without it the engine cannot see that the
      // job asks for a finishing at all, so its refusal for a printer that listed other finishings
      // can never fire on the screen that sends the job.
      if (finishing != null && finishing.trim().isNotEmpty) 'finishing': finishing.trim(),
      if (printerIds != null && printerIds.isNotEmpty) 'printerIds': printerIds,
    });
    if (!outcome.available) return null;
    return PrintDecisionVm.fromMap(outcome.payload);
  }

  /// Rows 44.1/44.2: the thermal file route. [sourceId] is the id the host already sends with the
  /// preview state; the host resolves it to the print source, the source to its bytes, and refuses a
  /// file that is not raw ZPL or EPL by name (NOT_ZPL_OR_EPL) instead of converting it into something
  /// the person did not ask for. Nothing here knows what a path or a content:// URI is.
  Future<Map<String, dynamic>> printThermalFile({
    required String printerId,
    required String sourceId,
  }) async {
    if (kIsWeb) {
      return const <String, dynamic>{'ok': false, 'error': 'UNAVAILABLE'};
    }
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'printThermalFile',
        <String, dynamic>{'printerId': printerId, 'sourceId': sourceId},
      );
      if (raw == null) return const <String, dynamic>{'ok': false, 'error': 'NO_ANSWER'};
      return Map<String, dynamic>.from(raw);
    } on MissingPluginException {
      return const <String, dynamic>{'ok': false, 'error': 'UNAVAILABLE'};
    } on PlatformException catch (e) {
      return <String, dynamic>{'ok': false, 'error': e.code};
    }
  }

  /// `revalidatePrintDecision` — the same read-only plan, checked again right
  /// before sending. [duplex] and [color] are passed back exactly as the plan
  /// reported them. `valid == true` means go ahead; `mustReaskUser` means the
  /// UI shows [PrintDecisionVm.changes] and the user confirms again.
  Future<PrintDecisionVm?> revalidatePrintDecision({
    required String printerId,
    String? trayId,
    String? trayName,
    Object? duplex,
    Object? color,
    String? pages,
    int? copies,
    bool? colorContent,
    bool? wantsDuplex,
    String? mediaSize,
    String? mediaType,
    String? quality,
    String? finishing,
    List<Map<String, String>>? shownWarnings,
    bool? previouslyNeedsConfirmation,
  }) async {
    if (kIsWeb) return null;
    final outcome = await _invokeOp('revalidatePrintDecision', <String, dynamic>{
      'printerId': printerId,
      if (trayId != null && trayId.isNotEmpty) 'trayId': trayId,
      if (trayName != null && trayName.isNotEmpty) 'trayName': trayName,
      if (duplex != null) 'duplex': duplex,
      if (color != null) 'color': color,
      if (pages != null && pages.trim().isNotEmpty) 'pages': pages.trim(),
      if (copies != null && copies > 0) 'copies': copies,
      if (colorContent != null) 'colorContent': colorContent,
      if (wantsDuplex != null) 'wantsDuplex': wantsDuplex,
      if (mediaSize != null && mediaSize.isNotEmpty) 'mediaSize': mediaSize,
      if (mediaType != null && mediaType.isNotEmpty) 'mediaType': mediaType,
      if (quality != null && quality.isNotEmpty) 'quality': quality,
      // 34.11: the same finishing the plan was shown with, so the re-check judges the same job.
      if (finishing != null && finishing.trim().isNotEmpty) 'finishing': finishing.trim(),
      // The engine's own parameter names: already-seen warnings, each carrying the
      // printer it was shown for, and whether the plan needed confirmation when
      // the user saw it.
      if (shownWarnings != null && shownWarnings.isNotEmpty)
        'shownWarnings': shownWarnings,
      if (previouslyNeedsConfirmation != null)
        'previouslyNeedsConfirmation': previouslyNeedsConfirmation,
    });
    if (!outcome.available) return null;
    return PrintDecisionVm.fromMap(outcome.payload);
  }

  /// `recordPrintDecision` — the engine's write-once decision trail (spec §29,
  /// 7f9). Returns the id of the record it wrote, or null when this host cannot
  /// write one.
  ///
  /// Optional by design: the id is passed on `submitPrintPlan` when it exists,
  /// and a print is never blocked, or repeated, because the trail could not be
  /// written. The arguments are the engine's own, as its handler reads them:
  /// a page count (kept only above 0), copies (clamped 1..999), the content and
  /// duplex facts, the media/quality strings (blank = absent), the candidate
  /// printer ids (absent = every printer) and the submission key when there is
  /// one. It reads no single `printerId` and no tray.
  Future<String?> recordPrintDecision({
    int? pages,
    int? selectedPages,
    int? copies,
    bool? colorContent,
    bool? wantsDuplex,
    String? mediaSize,
    String? mediaType,
    String? quality,
    List<String>? printerIds,
    String? submissionKey,
  }) async {
    if (kIsWeb) return null;
    final outcome = await _invokeOp('recordPrintDecision', <String, dynamic>{
      if (pages != null && pages > 0) 'pages': pages,
      if (selectedPages != null && selectedPages > 0) 'selectedPages': selectedPages,
      if (copies != null) 'copies': copies.clamp(1, 999),
      if (colorContent != null) 'colorContent': colorContent,
      if (wantsDuplex != null) 'wantsDuplex': wantsDuplex,
      if (mediaSize != null && mediaSize.trim().isNotEmpty)
        'mediaSize': mediaSize.trim(),
      if (mediaType != null && mediaType.trim().isNotEmpty)
        'mediaType': mediaType.trim(),
      if (quality != null && quality.trim().isNotEmpty) 'quality': quality.trim(),
      if (printerIds != null && printerIds.isNotEmpty) 'printerIds': printerIds,
      if (submissionKey != null && submissionKey.trim().isNotEmpty)
        'submissionKey': submissionKey.trim(),
    });
    // No answer (older host) or an explicit refusal: no id. Never a guess.
    if (!outcome.available) return null;
    final payload = outcome.payload;
    if (payload == null || payload['ok'] == false) return null;
    final id = '${payload['id'] ?? ''}'.trim();
    return id.isEmpty ? null : id;
  }

  Future<bool> cancelJob(String jobId) async {
    if (kIsWeb) return false;
    try {
      final result = await _channel
          .invokeMethod<Map<dynamic, dynamic>>('cancelJob', {'jobId': jobId});
      await _tick();
      // Honor the core's {ok:false} rejections — only an explicit false fails;
      // absent key (older hosts) keeps the historical success semantics.
      final ok = result?['ok'];
      return ok is bool ? ok : true;
    } catch (_) {
      return false;
    }
  }

  Future<bool> retryJob(String jobId) async => (await retryJobOutcome(jobId)).ok;

  /// `retryJob` with the engine's reason kept. When the original send may already have printed the
  /// engine sends nothing and answers `error: INTERRUPTED_SEND_DECISION_REQUIRED` plus the
  /// submissionKey; that is carried in [RetryOutcome.interruptedSubmissionKey] so the UI can open
  /// the interrupted-send dialog instead of showing a generic failure.
  Future<RetryOutcome> retryJobOutcome(String jobId) async {
    if (kIsWeb) return const RetryOutcome(ok: false);
    try {
      final result = await _channel
          .invokeMethod<Map<dynamic, dynamic>>('retryJob', {'jobId': jobId});
      await _tick();
      return RetryOutcome.fromMap(result);
    } catch (_) {
      return const RetryOutcome(ok: false);
    }
  }

  // -------------------------------------------------------------------------
  // V2 bridge methods (BRIDGE_CONTRACT_V2.md §2). Every call degrades to a
  // structured result — never an exception across the UI boundary:
  //  * MissingPluginException (older host / web) → available:false + honest
  //    Arabic message, mirroring the probeHostAddress idiom.
  //  * Backend `{ok:false, error:"CODE"}` → available:true, ok:false with the
  //    stable English error code surfaced for the UI.
  //  * PlatformException → available:true, ok:false, error:e.code.
  // List-mutating ops re-tick afterwards so printers/jobs stay truthful.
  // -------------------------------------------------------------------------

  /// Shared invocation outcome for the V2 methods.
  Future<_OpOutcome> _invokeOp(String method,
      [Map<String, dynamic>? args]) async {
    try {
      final raw =
          await _channel.invokeMethod<Map<dynamic, dynamic>>(method, args);
      return _OpOutcome(available: true, payload: raw);
    } on MissingPluginException {
      return const _OpOutcome(
        available: false,
        error: 'UNAVAILABLE',
        message: 'هذه الميزة غير متاحة في نسخة التطبيق المثبتة حالياً.',
      );
    } on PlatformException catch (e) {
      return _OpOutcome(
          available: true, error: e.code, message: e.message ?? '');
    } catch (e) {
      return _OpOutcome(
          available: true, error: 'BRIDGE_ERROR', message: e.toString());
    }
  }

  /// `saveManualPrinter` — adds a user-typed printer through the real
  /// repository path so identity/profile enrichment runs on it.
  /// Row 50.27: [roomOrRole] and [placePhotoPath] are the two things the printer's own profile holds
  /// that have no column on the printers row - where the printer stands, in the person's words, and a
  /// photo of the spot. Both travel with the save so a printer is never stored without them and a
  /// second call cannot fail after the printer exists. Empty means the person left it out, and the key
  /// is then absent rather than an empty string, so the host stores null instead of "".
  ///
  /// [notes] keeps travelling as it always did, and the host writes it to both printers.notes and the
  /// profile note. That is transitional and deliberately so: the profile is the source of truth for the
  /// note from 50.27 on, and printers.notes stays because the printer card still reads it. A note in one
  /// place only would be a half-stored row.
  Future<PrinterMutationResult> saveManualPrinter({
    required String name,
    required String host,
    int? port,
    String? protocol,
    String? notes,
    String? roomOrRole,
    String? placePhotoPath,
  }) async {
    final outcome = await _invokeOp('saveManualPrinter', <String, dynamic>{
      'name': name,
      'host': host,
      if (port != null && port > 0) 'port': port,
      if (protocol != null && protocol.isNotEmpty) 'protocol': protocol,
      if (notes != null && notes.isNotEmpty) 'notes': notes,
      if (roomOrRole != null && roomOrRole.isNotEmpty) 'roomOrRole': roomOrRole,
      if (placePhotoPath != null && placePhotoPath.isNotEmpty) 'placePhotoPath': placePhotoPath,
    });
    if (!outcome.available) {
      return PrinterMutationResult(
        available: false,
        ok: false,
        error: outcome.error,
        message: outcome.message,
      );
    }
    final result = PrinterMutationResult.fromMap(outcome.payload);
    if (result.ok) {
      // The host's answer is the save's truth. The saved printer the host
      // returned goes into the list first so the details screen can find it
      // immediately; the refresh is bounded, because three more channel reads
      // must not hold the answer hostage. Unbounded, a slow read pushed the
      // manual-add screen past its own 20s budget, so a stored printer showed
      // no confirmation at all.
      final saved = result.printer;
      if (saved != null && saved.id.isNotEmpty && printerById(saved.id) == null) {
        _printers = [..._printers, saved];
      }
      try {
        await _tick().timeout(const Duration(seconds: 6));
      } catch (_) {
        // The periodic tick catches the list up; the save is already stored.
      }
    }
    return result;
  }

  /// `savePrinterCredentials` — saves (or with [clear] removes) the printer
  /// login used for HTTP auth at IPP submit time. The password is stored
  /// encrypted natively and is never sent back to Dart.
  Future<PrinterMutationResult> savePrinterCredentials({
    required String printerId,
    String user = '',
    String password = '',
    bool clear = false,
  }) async {
    final outcome = await _invokeOp('savePrinterCredentials', <String, dynamic>{
      'printerId': printerId,
      'authUser': user,
      'authPassword': password,
      'clear': clear,
    });
    if (!outcome.available) {
      return PrinterMutationResult(
        available: false,
        ok: false,
        error: outcome.error,
        message: outcome.message,
      );
    }
    final result = PrinterMutationResult.fromMap(outcome.payload);
    if (result.ok) await _tick();
    return result;
  }

  /// Row 43.1: the printer's saved accounting defaults. Null when the host has not answered; a VM
  /// with hasDefaults false when it answered and has nothing saved. Never a secret.
  Future<PrinterAccountingVm?> loadPrinterAccounting(String printerId) async {
    final outcome = await _invokeOp('getPrinterAccountingDefaults', <String, dynamic>{
      'printerId': printerId,
    });
    if (!outcome.available || outcome.payload == null) return null;
    return PrinterAccountingVm.fromMap(outcome.payload!);
  }

  /// Row 43.1: saves the printer's accounting defaults. Returns null on success, or the host's code:
  /// ACCOUNT_ID_INVALID, ACCOUNTING_USER_ID_INVALID, PRINTER_ID_BLANK or STORE_UNAVAILABLE.
  Future<String?> savePrinterAccounting({
    required String printerId,
    required String accountId,
    required String accountingUserId,
  }) async {
    final outcome = await _invokeOp('setPrinterAccountingDefaults', <String, dynamic>{
      'printerId': printerId,
      'accountId': accountId,
      'accountingUserId': accountingUserId,
    });
    if (!outcome.available) return 'UNAVAILABLE';
    final payload = outcome.payload;
    if (payload != null && payload['ok'] == true) return null;
    return payload?['error']?.toString() ?? 'UNKNOWN';
  }

  /// Row 43.1: what the printer itself declared about held release and job accounting. The host
  /// asks the printer and answers from that reply, so this is the printer's statement, not the
  /// screen's. Null when the host has not answered or the printer is not saved; the caller shows
  /// nothing rather than a guessed description.
  Future<ReleaseDescriptionVm?> describeRelease({
    required String printerId,
    required bool holdForRelease,
    required bool accountingRequired,
    String pin = '',
    String accountId = '',
    String accountingUserId = '',
  }) async {
    final outcome = await _invokeOp('describeRelease', <String, dynamic>{
      'printerId': printerId,
      'holdForRelease': holdForRelease,
      'accountingRequired': accountingRequired,
      'pin': pin,
      'accountId': accountId,
      'accountingUserId': accountingUserId,
    });
    if (!outcome.available || outcome.payload == null) return null;
    final payload = outcome.payload!;
    if (payload['ok'] != true) return null;
    return ReleaseDescriptionVm.fromMap(payload);
  }

  /// `printerHeldJobs` — the jobs the printer itself is holding, asked fresh on every call so the
  /// list cannot claim a quiet queue while something waits. Null means the host could not be asked
  /// at all, which the card shows as "could not ask" and never as an empty list.
  Future<HeldJobsVm?> printerHeldJobs(String printerId) async {
    if (kIsWeb) return null;
    final outcome = await _invokeOp('printerHeldJobs', <String, dynamic>{'printerId': printerId});
    final payload = outcome.payload;
    if (!outcome.available || payload == null || payload['ok'] != true) return null;
    return HeldJobsVm.fromMap(payload);
  }

  /// `releasePrinterHeldJob` — release one job from the printer's own queue. Null when the printer
  /// accepted it; otherwise the engine's own reason (a plain ipp:// connection and an untrusted
  /// certificate are refused there, and the reason is what the user is shown).
  Future<String?> releasePrinterHeldJob({
    required String printerId,
    required int ippJobId,
    String pin = '',
  }) async {
    if (kIsWeb) return 'UNAVAILABLE';
    final outcome = await _invokeOp('releasePrinterHeldJob', <String, dynamic>{
      'printerId': printerId,
      'ippJobId': ippJobId,
      'pin': pin,
    });
    if (!outcome.available) return 'UNAVAILABLE';
    final payload = outcome.payload;
    if (payload == null) return outcome.error.isNotEmpty ? outcome.error : 'UNKNOWN';
    if (payload['ok'] == true) return null;
    final reason = payload['reason']?.toString() ?? '';
    return reason.isNotEmpty ? reason : (payload['error']?.toString() ?? 'UNKNOWN');
  }

  /// `pickPrinterImage` — opens the system photo picker and stores the chosen
  /// image as this printer's photo (spec §5.1). Returns `ok`, `cancelled`, or an
  /// error code (IMAGE_TOO_LARGE, NOT_AN_IMAGE, ...).
  Future<({bool ok, bool cancelled, String? error})> pickPrinterImage(
      String printerId) async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'pickPrinterImage',
        {'printerId': printerId},
      );
      final ok = raw?['ok'] == true;
      return (
        ok: ok,
        cancelled: raw?['cancelled'] == true,
        error: raw?['error']?.toString(),
      );
    } on MissingPluginException {
      return (ok: false, cancelled: false, error: 'UNAVAILABLE');
    } on PlatformException catch (e) {
      return (ok: false, cancelled: false, error: e.code);
    } catch (e) {
      return (ok: false, cancelled: false, error: e.toString());
    }
  }

  /// `clearPrinterImage` — removes the user's photo; the automatic image returns.
  Future<bool> clearPrinterImage(String printerId) async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'clearPrinterImage',
        {'printerId': printerId},
      );
      return raw?['ok'] == true;
    } catch (_) {
      return false;
    }
  }

  /// `deletePrinter` — removes the printer and its history from the core.
  Future<BridgeOpResult> deletePrinter(String printerId) async {
    final outcome = await _invokeOp('deletePrinter', {'printerId': printerId});
    if (!outcome.available) {
      return BridgeOpResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = BridgeOpResult.fromMap(outcome.payload);
    if (result.ok) await _tick();
    return result;
  }

  /// `toggleFavorite` — flips the Room favorite flag; returns the NEW state.
  Future<ToggleFavoriteResult> toggleFavorite(String printerId) async {
    final outcome = await _invokeOp('toggleFavorite', {'printerId': printerId});
    if (!outcome.available) {
      return ToggleFavoriteResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = ToggleFavoriteResult.fromMap(outcome.payload);
    if (result.ok) await _tick();
    return result;
  }

  /// `submitCopyPages` (row 52.26) — the camera pages the user arranged, sent as one print job.
  ///
  /// [pagePaths] are the photos, in the order the user left them. The capability arguments are what the
  /// printer reported; anything left null is unknown here, and the host then refuses a choice it cannot
  /// check instead of the app offering one and the printer ignoring it.
  Future<CopyPagesResult> submitCopyPages(
    String printerId,
    List<String> pagePaths, {
    int copies = 1,
    String? paperSize,
    String? colorMode,
    bool duplex = false,
    List<String>? paperSizes,
    List<String>? colorModes,
    bool? duplexSupported,
    int? maxCopies,
    String? mediaType,
    String? quality,
  }) async {
    final outcome = await _invokeOp('submitCopyPages', {
      'printerId': printerId,
      'pagePaths': pagePaths,
      'copies': copies,
      'duplex': duplex,
      if (paperSize != null && paperSize.isNotEmpty) 'paperSize': paperSize,
      if (colorMode != null && colorMode.isNotEmpty) 'colorMode': colorMode,
      if (paperSizes != null) 'paperSizes': paperSizes,
      if (colorModes != null) 'colorModes': colorModes,
      if (duplexSupported != null) 'duplexSupported': duplexSupported,
      if (maxCopies != null) 'maxCopies': maxCopies,
      if (mediaType != null && mediaType.isNotEmpty) 'mediaType': mediaType,
      if (quality != null && quality.isNotEmpty) 'quality': quality,
    });
    if (!outcome.available) {
      return CopyPagesResult.unavailable(outcome.error);
    }
    return CopyPagesResult.fromMap(outcome.payload);
  }

  /// `bindPrinterModel` (rows 52.11/52.12) — binds a user-confirmed model to
  /// one printer. [candidates] is the list the photo screen displayed: the host
  /// refuses a model that is not among them, so the sheet cannot save a model
  /// nobody was shown. ok:true only when the host read the row back and it
  /// matched; this side re-checks the echoed model too.
  Future<BridgeOpResult> bindPrinterModel(String printerId, String modelName,
      {String modelProfileKey = '', List<ModelCandidate> candidates = const []}) async {
    final outcome = await _invokeOp('bindPrinterModel', {
      'printerId': printerId,
      'modelName': modelName,
      'modelProfileKey': modelProfileKey,
      'candidates': [
        for (final c in candidates)
          {
            'modelId': c.modelName,
            'name': c.modelName,
            'confidence': c.confidence,
          }
      ],
    });
    if (!outcome.available) {
      return BridgeOpResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = BridgeOpResult.fromMap(outcome.payload);
    if (!result.ok) {
      return BridgeOpResult(
          available: true,
          ok: false,
          error: result.error.isNotEmpty ? result.error : outcome.error,
          message: result.message.isNotEmpty ? result.message : outcome.message);
    }
    if (outcome.payload?['boundModel']?.toString() != modelName.trim()) {
      return const BridgeOpResult(
          available: true,
          ok: false,
          error: 'READBACK_MISMATCH',
          message: 'The host did not confirm the chosen model.');
    }
    await _tick();
    return result;
  }

  /// `setDefaultPrinter` — persists the default printer flag.
  Future<BridgeOpResult> setDefaultPrinter(String printerId) async {
    final outcome =
        await _invokeOp('setDefaultPrinter', {'printerId': printerId});
    if (!outcome.available) {
      return BridgeOpResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = BridgeOpResult.fromMap(outcome.payload);
    if (result.ok) await _tick();
    return result;
  }

  /// `rescanPrinter` — re-probes one printer and returns the refreshed
  /// summary (truth data only; unknown ids → ok:false / PRINTER_NOT_FOUND).
  Future<PrinterMutationResult> rescanPrinter(String printerId) async {
    final outcome = await _invokeOp('rescanPrinter', {'printerId': printerId});
    if (!outcome.available) {
      return PrinterMutationResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = PrinterMutationResult.fromMap(outcome.payload);
    if (result.ok) await _tick();
    return result;
  }

  /// `renamePrinter` — sets the user's own display name for a printer.
  Future<PrinterMutationResult> renamePrinter(
      String printerId, String newName) async {
    final outcome = await _invokeOp(
        'renamePrinter', {'printerId': printerId, 'newName': newName});
    if (!outcome.available) {
      return PrinterMutationResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = PrinterMutationResult.fromMap(outcome.payload);
    if (result.ok) await _tick();
    return result;
  }

  List<Map<String, dynamic>>? _presetList(Map<dynamic, dynamic>? raw) {
    if (raw?['ok'] != true) return null;
    final list = raw?['presets'];
    if (list is! List) return null;
    return [
      for (final item in list)
        if (item is Map) {for (final e in item.entries) e.key.toString(): e.value},
    ];
  }

  /// `getPrinterPresets` — the user's saved presets for one printer, or null if unavailable.
  /// Spec §3: recorded discovery events, newest first. Returns an empty list
  /// on any channel failure — the caller renders the honest empty state
  /// instead of an error banner for a secondary panel.
  Future<List<DiscoveryRecordVm>> getDiscoveryHistory({int limit = 50}) async {
    try {
      final raw = await _channel.invokeMethod<List<dynamic>>(
        'getDiscoveryHistory',
        {'limit': limit},
      );
      if (raw == null) return const [];
      return raw
          .map((e) => DiscoveryRecordVm.fromMap(e as Map))
          .toList(growable: false);
    } catch (_) {
      return const [];
    }
  }

  /// Spec 22/42: TLS pin state for a printer. Map keys: ok, available, host,
  /// port, state (NO_ENDPOINT | NO_CERT_SEEN | NOT_PINNED | PINNED_NOT_SEEN |
  /// PINNED_MATCH | PINNED_CHANGED), pinnedFingerprint, presentedFingerprint.
  /// Null on failure.
  ///
  /// This is also the read behind the Print-Job gate: when the engine refuses a
  /// document with TLS_PIN_REQUIRED_FOR_PRINT it sends nothing, and the
  /// fingerprint the user is asked to trust comes from here.
  Future<Map<String, dynamic>?> getTlsPinStatus(String printerId) =>
      _tlsPinCall('getTlsPinStatus', printerId);

  /// Pins the certificate the printer last presented. Call ONLY after the user
  /// confirmed the fingerprint shown in a dialog, and pass that fingerprint: the
  /// host refuses a blank one with FINGERPRINT_REQUIRED, pins only what the
  /// printer presents at that moment, and answers CERT_CHANGED_SINCE_SHOWN when
  /// it moved on after the dialog was drawn.
  ///
  /// [fingerprint] is required on purpose. It was dropped by every call site once
  /// - the channel was sent the printer id alone - so the host answered
  /// FINGERPRINT_REQUIRED to every tap and no self-signed printer could be pinned
  /// at all. A required argument makes forgetting it a compile error instead of a
  /// button that lies. ok=false + error NOT_PRESENTED_NOW when no handshake has
  /// recorded a fingerprint for this printer yet. (An earlier version of this
  /// comment named the code NO_CERTIFICATE_SEEN, which the engine does not use.)
  Future<Map<String, dynamic>?> trustPrinterTlsCertificate(
          String printerId, String fingerprint) =>
      _tlsPinCall('trustPrinterTlsCertificate', printerId,
          fingerprint: fingerprint);

  Future<Map<String, dynamic>?> clearPrinterTlsPin(String printerId) =>
      _tlsPinCall('clearPrinterTlsPin', printerId);

  /// [fingerprint] is sent only by the trust call. The status and clear ops take
  /// the printer id alone: handing them a value the host does not read is the
  /// shape of defect this file keeps finding.
  Future<Map<String, dynamic>?> _tlsPinCall(String method, String printerId,
      {String? fingerprint}) async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        method,
        {
          'printerId': printerId,
          if (fingerprint != null) 'fingerprint': fingerprint,
        },
      );
      if (raw == null) return null;
      return {for (final e in raw.entries) e.key.toString(): e.value};
    } catch (_) {
      return null;
    }
  }

  Future<List<Map<String, dynamic>>?> getPrinterPresets(String printerId) async {
    try {
      return _presetList(await _channel.invokeMethod<Map<dynamic, dynamic>>(
          'getPrinterPresets', {'printerId': printerId}));
    } catch (_) {
      return null;
    }
  }

  /// `savePrinterPreset` — saves (or overwrites by name) a preset.
  ///
  /// `presets` is the updated list, and null whenever the host did not answer or refused, so a caller
  /// still cannot read a refusal as an empty list. `refusal` is the host's own reason: a key such as
  /// PRESET_NAME_EMPTY, or the sentence a host that predates keys sends. The screen words it in the
  /// language on screen; this method never decides what a person reads.
  Future<({List<Map<String, dynamic>>? presets, String? refusal})> savePrinterPreset(
      String printerId, Map<String, dynamic> preset) async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
          'savePrinterPreset', {'printerId': printerId, 'preset': preset});
      final list = _presetList(raw);
      if (list != null) return (presets: list, refusal: null);
      final error = raw?['error'];
      final reason = error is String ? error.trim() : '';
      return (presets: null, refusal: reason.isEmpty ? null : reason);
    } catch (_) {
      return (presets: null, refusal: null);
    }
  }

  /// `deletePrinterPreset` — removes a preset by name.
  ///
  /// Same shape as [savePrinterPreset], for the same reason: `presets` is null whenever the host did
  /// not answer or refused, and `refusal` carries the host's own reason so the screen can word it.
  Future<({List<Map<String, dynamic>>? presets, String? refusal})> deletePrinterPreset(
      String printerId, String presetName) async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
          'deletePrinterPreset',
          {'printerId': printerId, 'presetName': presetName});
      final list = _presetList(raw);
      if (list != null) return (presets: list, refusal: null);
      final error = raw?['error'];
      final reason = error is String ? error.trim() : '';
      return (presets: null, refusal: reason.isEmpty ? null : reason);
    } catch (_) {
      return (presets: null, refusal: null);
    }
  }

  /// `printTestPage` — submits the built-in test page job.
  Future<TestPageResult> printTestPage(String printerId) async {
    final outcome = await _invokeOp('printTestPage', {'printerId': printerId});
    if (!outcome.available) {
      return TestPageResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = TestPageResult.fromMap(outcome.payload);
    if (result.ok) await _tick();
    return result;
  }

  // ---- Branded Test Page (TolbaPrint Intelligent Printer Test & Diagnostic
  // Report) — additive V2 methods. The native side generates a REAL PDF
  // (android.graphics.pdf.PdfDocument, A4 @150dpi) and rasterizes page 1 via
  // PdfRenderer; [variant] ∈ short|full|color|mono|connectivity. ----------

  /// `generateTestPagePreview` — returns the rasterized page-1 PNG bytes plus
  /// truth keys (pageCount / filePath / isColor / imageSource / variant).
  /// `imageSource ∈ official|trusted|user|representative|device|none` is
  /// surfaced so the UI can badge the preview honestly (no near-model image,
  /// ever). `device` = the printer's own icon, never the verified model.
  Future<TestPagePreviewVm> generateTestPagePreview(
      String printerId, String variant) async {
    final outcome = await _invokeOp('generateTestPagePreview', {
      'printerId': printerId,
      'variant': variant,
    });
    if (!outcome.available) {
      return TestPagePreviewVm(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    return TestPagePreviewVm.fromMap(outcome.payload);
  }

  /// `printBrandedTestPage` — submits the generated PDF through the SAME
  /// canonical pipeline as normal documents (submission guard + job tracking +
  /// truthful states). On success the newest job row for this printer is the
  /// returned [BrandedTestPageResult.jobId] — never a fabricated id.
  Future<BrandedTestPageResult> printBrandedTestPage(
    String printerId,
    String variant, {
    int copies = 1,
  }) async {
    final outcome = await _invokeOp('printBrandedTestPage', {
      'printerId': printerId,
      'variant': variant,
      'copies': copies,
    });
    if (!outcome.available) {
      return BrandedTestPageResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = BrandedTestPageResult.fromMap(outcome.payload);
    if (result.ok) await _tick();
    return result;
  }

  /// `deleteJob` — removes one history entry.
  Future<BridgeOpResult> deleteJob(String jobId) async {
    final outcome = await _invokeOp('deleteJob', {'jobId': jobId});
    if (!outcome.available) {
      return BridgeOpResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = BridgeOpResult.fromMap(outcome.payload);
    if (result.ok) await _tick();
    return result;
  }

  /// `clearJobs` — wipes the job history; [ClearJobsResult.deleted] reports
  /// the real row count the core removed.
  Future<ClearJobsResult> clearJobs() async {
    final outcome = await _invokeOp('clearJobs');
    if (!outcome.available) {
      return ClearJobsResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = ClearJobsResult.fromMap(outcome.payload);
    if (result.ok) await _tick();
    return result;
  }

  /// `exportData` — [kind] ∈ printersJson | jobsCsv | jobsJson | jobsHtml |
  /// backup. Returns the file path written under the app's exports dir.
  Future<FileTransferResult> exportData(String kind) async {
    const knownKinds = {
      'printersJson',
      'jobsCsv',
      'jobsJson',
      'jobsHtml',
      'backup',
      'settingsJson',
      'profilesJson'
    };
    if (!knownKinds.contains(kind)) {
      return const FileTransferResult(
          available: true, ok: false, error: 'UNSUPPORTED_KIND');
    }
    final outcome = await _invokeOp('exportData', {'kind': kind});
    if (!outcome.available) {
      return FileTransferResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    // A host refusal (for example an export that would carry a secret) arrives as an error with no
    // payload. It is passed on as the refusal it is, not read as an empty success or a generic failure.
    if (outcome.error.isNotEmpty) {
      return FileTransferResult(
          available: true,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    return FileTransferResult.fromMap(outcome.payload);
  }

  /// `importData` — [kind] ∈ printersJson | backup. The native side opens the
  /// SAF document picker and reports the real import counts.
  Future<FileTransferResult> importData(String kind) async {
    const knownKinds = {'printersJson', 'backup', 'settingsJson'};
    if (!knownKinds.contains(kind)) {
      return const FileTransferResult(
          available: true, ok: false, error: 'UNSUPPORTED_KIND');
    }
    final outcome = await _invokeOp('importData', {'kind': kind});
    if (!outcome.available) {
      return FileTransferResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    // A host refusal arrives as an error with no payload; pass it on as the refusal it is.
    if (outcome.error.isNotEmpty) {
      return FileTransferResult(
          available: true,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = FileTransferResult.fromMap(outcome.payload);
    if (result.ok) await _tick();
    return result;
  }

  /// `saveAiApiKey` — persists the key in the core (never leaves the device).
  Future<BridgeOpResult> saveAiApiKey(String apiKey) async {
    final outcome = await _invokeOp('saveAiApiKey', {'apiKey': apiKey});
    if (!outcome.available) {
      return BridgeOpResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    return BridgeOpResult.fromMap(outcome.payload);
  }

  /// `clearAiApiKey` — wipes the stored key.
  Future<BridgeOpResult> clearAiApiKey() async {
    final outcome = await _invokeOp('clearAiApiKey');
    if (!outcome.available) {
      return BridgeOpResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    return BridgeOpResult.fromMap(outcome.payload);
  }

  /// `getAiKeyStatus` — hasKey + masked preview + provider; the raw key is
  /// never returned by the core.
  Future<AiKeyStatusResult> getAiKeyStatus() async {
    final outcome = await _invokeOp('getAiKeyStatus');
    if (!outcome.available) {
      return AiKeyStatusResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    return AiKeyStatusResult.fromMap(outcome.payload);
  }

  /// `setWebServiceEnabled` — flips the local web service toggle and
  /// start/stops the backend; hydrates [webService] from the response.
  Future<WebServiceOpResult> setWebServiceEnabled(bool enabled) async {
    final outcome =
        await _invokeOp('setWebServiceEnabled', {'enabled': enabled});
    if (!outcome.available) {
      return WebServiceOpResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = WebServiceOpResult.fromMap(outcome.payload);
    if (result.ok && result.webService != null) {
      _webService = result.webService!;
      _scheduleNotify();
    }
    return result;
  }

  /// `getWebServiceState` — reads the live backend state; hydrates
  /// [webService] so the settings screen shows truth even pre-V2 payloads.
  Future<WebServiceOpResult> getWebServiceState() async {
    final outcome = await _invokeOp('getWebServiceState');
    if (!outcome.available) {
      return WebServiceOpResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = WebServiceOpResult.fromMap(outcome.payload);
    if (result.ok && result.webService != null) {
      _webService = result.webService!;
      _scheduleNotify();
    }
    return result;
  }

  /// `stopDiscovery` — asks the core to cancel the running scan; the next
  /// tick pulls the settled discovery state (V2 §2: Dart now actually calls
  /// this to reset UI state).
  Future<BridgeOpResult> stopDiscovery() async {
    final outcome = await _invokeOp('stopDiscovery');
    if (!outcome.available) {
      return BridgeOpResult(
          available: false,
          ok: false,
          error: outcome.error,
          message: outcome.message);
    }
    final result = BridgeOpResult.fromMap(outcome.payload);
    await _tick();
    return result;
  }

  /// `getPrinterVisualProfile` — fused PVI payload (PVI_DESIGN.md §2). Never
  /// throws: unavailable/failing hosts return
  /// `VisualProfileVm.unavailable(printerId, errorCode)` so the details screen
  /// can degrade to the telemetry-only supplies path.
  Future<VisualProfileVm> getPrinterVisualProfile(String printerId) async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'getPrinterVisualProfile',
        {'printerId': printerId},
      );
      return VisualProfileVm.fromMap(raw ??
          <dynamic, dynamic>{
            'ok': false,
            'printerId': printerId,
            'error': 'EMPTY_RESPONSE',
          });
    } on MissingPluginException {
      return VisualProfileVm.unavailable(printerId, 'UNAVAILABLE');
    } on PlatformException catch (e) {
      return VisualProfileVm.unavailable(printerId, e.code);
    } catch (e) {
      return VisualProfileVm.unavailable(printerId, e.toString());
    }
  }

  /// `getNotificationPrefs` — per-event notification switches (offline, paper
  /// out, toner low, job completed). Null when the host does not provide them.
  Future<Map<String, bool>?> getNotificationPrefs() async {
    try {
      final raw = await _channel
          .invokeMethod<Map<dynamic, dynamic>>('getNotificationPrefs');
      final prefs = raw?['prefs'];
      if (raw?['ok'] != true || prefs is! Map) return null;
      return {for (final e in prefs.entries) e.key.toString(): e.value == true};
    } catch (_) {
      return null;
    }
  }

  /// `setNotificationPrefs` — changes one per-event switch. Returns the saved
  /// prefs, or null on failure.
  Future<Map<String, bool>?> setNotificationPref(String key, bool value) async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'setNotificationPrefs',
        {key: value},
      );
      final prefs = raw?['prefs'];
      if (raw?['ok'] != true || prefs is! Map) return null;
      return {for (final e in prefs.entries) e.key.toString(): e.value == true};
    } catch (_) {
      return null;
    }
  }

  Future<PrinterDetailsVm> detailsFor(String id) async {
    final printer = printerById(id);
    if (printer == null) {
      throw StateError('Printer was not found in runtime state for id=$id');
    }
    final capabilities = await getPrinterCapabilities(printer.id);
    final diagnostics = await getPrinterDiagnostics(printer.id);

    List<DiagnosticVm> capabilityRows =
        _buildCapabilitiesFromMap(capabilities ?? const {});
    // Every line here is a key rather than an English sentence: the row words it in the language on screen.
    final diagnosticRows = <DiagnosticVm>[
      DiagnosticVm(
        title: 'Protocol',
        titleKey: 'diagnostics.rowProtocol',
        summary: 'Primary protocol selected by runtime',
        summaryKey: 'diagnostics.summaryProtocol',
        technicalValue: printer.primaryProtocol,
        status: 'confirmed',
      ),
      DiagnosticVm(
        title: 'Visual match',
        titleKey: 'diagnostics.rowVisualMatch',
        summary: 'Catalog matching strategy',
        summaryKey: 'diagnostics.summaryVisualMatch',
        technicalValue: catalogVisualMatchText(
            printer.catalogMatchType, printer.catalogMatchConfidence),
        status: printer.visualRepresentative ? 'inferred' : 'confirmed',
      ),
    ];

    if (diagnostics != null) {
      final userMessage = diagnostics['userMessage']?.toString() ?? '';
      if (userMessage.isNotEmpty) {
        // The message and the cause are worded from their keys; a cause the printer never gave is the app's own
        // sentence ("the printer did not report a cause") instead of the word "Unknown" standing where a fact goes.
        final cause = diagnostics['likelyCause']?.toString().trim() ?? '';
        diagnosticRows.add(
          DiagnosticVm(
            title: 'User diagnostics',
            titleKey: 'diagnostics.rowUserDiagnostics',
            summary: userMessage,
            summaryKey: diagnostics['userMessageKey']?.toString() ?? '',
            technicalValue: cause,
            technicalValueKey: cause.isEmpty ? 'diagnostics.causeUnknown' : '',
            status: 'info',
          ),
        );
      }
      // Row 51.45: why the printer's identity check failed, in the engine's own words. The engine writes
      // the sentence in both languages, so the row picks one and does not re-word, translate or join it.
      // Both fields are empty unless the stored code is an identity failure, and then there is no row at
      // all: a title with nothing under it would read as an identity check that had nothing to say.
      final identityEn = diagnostics['identitySentence']?.toString().trim() ?? '';
      final identityAr = diagnostics['identitySentenceAr']?.toString().trim() ?? '';
      if (identityEn.isNotEmpty || identityAr.isNotEmpty) {
        diagnosticRows.add(
          DiagnosticVm(
            title: 'Identity check',
            titleKey: 'diagnostics.rowIdentityCheck',
            summary: identityEn.isNotEmpty ? identityEn : identityAr,
            summaryAr: identityAr,
            technicalValue: '',
            // No status: the chip names the provenance of a value, and this row is a sentence about a
            // failure rather than a value read from the printer.
            status: '',
          ),
        );
      }
      final steps = (diagnostics['suggestedSteps'] as List?)
              ?.map((e) => e.toString())
              .toList(growable: false) ??
          const [];
      if (steps.isNotEmpty) {
        diagnosticRows.add(
          DiagnosticVm(
            title: 'Suggested steps',
            titleKey: 'diagnostics.rowSuggestedSteps',
            summary: steps.join(' | '),
            technicalValue: (diagnostics['technical']?.toString() ?? '')
                .substring(
                    0,
                    (diagnostics['technical']?.toString().length ?? 0)
                        .clamp(0, 200)),
            status: 'info',
          ),
        );
      }
    }

    return PrinterDetailsVm(
      printer: printer,
      summaryRows: [
        DiagnosticVm(
          title: 'Connection',
          summary: 'Current device state',
          technicalValue: printer.onlineState,
          status: printer.onlineState,
        ),
        DiagnosticVm(
          title: 'Readiness',
          summary: 'Can we submit now?',
          technicalValue: printer.readinessState,
          status: printer.readinessState,
        ),
        DiagnosticVm(
          title: 'Confidence',
          summary: 'Identity confidence',
          technicalValue: catalogConfidenceText(printer.confidenceScore),
          status: printer.confidenceLabel,
        ),
      ],
      capabilities: capabilityRows,
      trays: [
        DiagnosticVm(
          title: 'Input trays',
          summary: printer.paperSummary.isNotEmpty
              ? printer.paperSummary
              : 'No tray telemetry reported.',
          technicalValue: printer.hasTrayData ? 'Reported' : 'Not reported',
          status: printer.hasTrayData ? 'likely' : 'unavailable',
        ),
      ],
      consumables: [
        DiagnosticVm(
          title: 'Consumables',
          summary: printer.tonerSummary.isNotEmpty
              ? printer.tonerSummary
              : 'No consumables telemetry reported.',
          technicalValue:
              printer.hasConsumables ? printer.tonerSummary : 'NOT_REPORTED',
          status: printer.hasConsumables ? 'likely' : 'unavailable',
        ),
      ],
      diagnostics: diagnosticRows,
      history: _jobs
          .where((job) => job.printerName == printer.displayName)
          .take(5)
          .toList(growable: false),
      networkRows: networkRowsFor(printer),
    );
  }

  /// 51.106: the network rows for one printer, built from the host's own fields and keyed so the screen words them.
  ///
  /// One builder, so every surface that draws these rows draws the same ones in the same words. A field the host
  /// recorded nothing for says so rather than being left out: a missing line reads as a printer with no network at all.
  static List<DiagnosticVm> networkRowsFor(PrinterSummaryVm printer) => <DiagnosticVm>[
        DiagnosticVm(
          title: 'IP',
          titleKey: 'network.ip',
          summary: 'The address this app reaches the printer on',
          summaryKey: 'network.ipSummary',
          technicalValue: printer.ipAddress.isEmpty ? 'Not reported' : printer.ipAddress,
          technicalValueKey: printer.ipAddress.isEmpty ? 'network.notReported' : '',
          status: printer.ipAddress.isEmpty ? 'unavailable' : 'confirmed',
        ),
        DiagnosticVm(
          title: 'Connection Kind',
          titleKey: 'network.connectionKind',
          summary: 'How the printer was found and reached',
          summaryKey: 'network.connectionKindSummary',
          technicalValue: printer.connectionKind.isEmpty ? 'Not reported' : printer.connectionKind,
          technicalValueKey: printer.connectionKind.isEmpty ? 'network.notReported' : '',
          status: printer.connectionKind.isEmpty ? 'unavailable' : 'info',
        ),
        DiagnosticVm(
          title: 'Protocol',
          titleKey: 'network.protocol',
          summary: 'The protocol the last send used',
          summaryKey: 'network.protocolSummary',
          technicalValue: printer.primaryProtocol.isEmpty ? 'Not reported' : printer.primaryProtocol,
          technicalValueKey: printer.primaryProtocol.isEmpty ? 'network.notReported' : '',
          status: printer.primaryProtocol.isEmpty ? 'unavailable' : 'info',
        ),
        DiagnosticVm(
          title: 'Last seen',
          titleKey: 'network.lastSeen',
          summary: 'When this app last heard from the printer',
          summaryKey: 'network.lastSeenSummary',
          technicalValue: printer.lastSeenText.isEmpty ? 'Not reported' : printer.lastSeenText,
          technicalValueKey: printer.lastSeenText.isEmpty ? 'network.notReported' : '',
          status: printer.lastSeenText.isEmpty ? 'unavailable' : 'confirmed',
        ),
      ];

  /// The host's "let the printer decide" sentinel, which is not a capability.
  static bool _isUnknownSentinel(String value) =>
      value.trim().toUpperCase() == 'UNKNOWN';

  /// A capability list with the sentinel removed. An empty result means the
  /// printer listed nothing it can actually do, which the row must say instead
  /// of reporting UNKNOWN as a supported value.
  static List<String> _reportedCapabilityValues(List<String> raw) => raw
      .where((v) => v.trim().isNotEmpty && !_isUnknownSentinel(v))
      .toList(growable: false);

  List<DiagnosticVm> _buildCapabilitiesFromMap(Map<String, dynamic> map) {
    final list = <DiagnosticVm>[];

    final colorRaw = _parseStringList(map['supportedColorModes']);
    final colorModes = _reportedCapabilityValues(colorRaw);
    if (colorModes.isNotEmpty) {
      list.add(
        DiagnosticVm(
          title: 'Color modes',
          summary: 'Supported color options',
          technicalValue: colorModes.join(', '),
          status: 'confirmed',
        ),
      );
    } else if (colorRaw.isNotEmpty) {
      list.add(
        const DiagnosticVm(
          title: 'Color modes',
          summary: 'No color options reported by this printer.',
          technicalValue: 'NOT_REPORTED',
          status: 'unavailable',
        ),
      );
    }

    final duplexRaw = _parseStringList(map['supportedDuplexModes']);
    final duplexModes = _reportedCapabilityValues(duplexRaw);
    if (duplexModes.isNotEmpty) {
      list.add(
        DiagnosticVm(
          title: 'Duplex',
          summary: 'Supported two-sided modes',
          technicalValue: duplexModes.join(', '),
          status: 'confirmed',
        ),
      );
    } else if (duplexRaw.isNotEmpty) {
      list.add(
        const DiagnosticVm(
          title: 'Duplex',
          summary: 'No two-sided modes reported by this printer.',
          technicalValue: 'NOT_REPORTED',
          status: 'unavailable',
        ),
      );
    }

    final paperRaw = _parseStringList(map['supportedPaperSizes']);
    final paperSizes = _reportedCapabilityValues(paperRaw);
    if (paperSizes.isNotEmpty) {
      list.add(
        DiagnosticVm(
          title: 'Paper sizes',
          summary: 'Supported media sizes',
          technicalValue: paperSizes.join(', '),
          status: 'confirmed',
        ),
      );
    } else if (paperRaw.isNotEmpty) {
      list.add(
        const DiagnosticVm(
          title: 'Paper sizes',
          summary: 'No media sizes reported by this printer.',
          technicalValue: 'NOT_REPORTED',
          status: 'unavailable',
        ),
      );
    }

    // Nothing reported means nothing to show: an unconfirmed property is
    // dropped from the summary rather than described in the negative.
    return list;
  }

  List<String> _parseStringList(dynamic raw) {
    if (raw is List) {
      return raw
          .map((e) => e.toString())
          .where((e) => e.trim().isNotEmpty)
          .toList(growable: false);
    }
    if (raw is String) {
      return raw
          .split(',')
          .map((e) => e.trim())
          .where((e) => e.isNotEmpty)
          .toList(growable: false);
    }
    return const [];
  }

  void updateThemeMode(ThemeMode mode) {
    _settings = _settings.copyWith(themeMode: mode);
    _scheduleNotify();
    // Row 50.79: the choice itself is what persists, so "follow the system" survives a restart. The
    // boolean goes with it because a host that predates the third value reads only that.
    saveAppSettings({
      'themeMode': mode.name,
      'darkMode': mode == ThemeMode.dark,
    }).catchError((Object _) {});
  }

  void updateSimpleMode(bool value) {
    _settings = _settings.copyWith(simpleMode: value);
    _scheduleNotify();
  }

  Future<Map<String, dynamic>> getUiPrefs() async {
    if (kIsWeb) {
      return <String, dynamic>{
        'hasSeenOnboarding': false,
        'simpleMode': _settings.simpleMode,
      };
    }
    try {
      final raw =
          await _channel.invokeMethod<Map<dynamic, dynamic>>('getUiPrefs');
      return (raw?.cast<String, dynamic>() ??
          <String, dynamic>{
            'hasSeenOnboarding': false,
            'simpleMode': _settings.simpleMode,
          });
    } catch (_) {
      return <String, dynamic>{
        'hasSeenOnboarding': false,
        'simpleMode': _settings.simpleMode,
      };
    }
  }

  Future<void> setUiPrefs(
      {bool? hasSeenOnboarding, bool? simpleMode, String? languageCode}) async {
    if (kIsWeb) return;
    await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'setUiPrefs',
      <String, dynamic>{
        if (hasSeenOnboarding != null) 'hasSeenOnboarding': hasSeenOnboarding,
        if (simpleMode != null) 'simpleMode': simpleMode,
        // The current host app ignores this key (it only persists two
        // booleans) but accepts the payload; once the host adds languageCode
        // to its uiPrefsSnapshot the value survives restarts.
        if (languageCode != null) 'languageCode': languageCode,
      },
    );
  }

  /// Switches the UI language ('ar' | 'en' | 'system') and persists it through
  /// the existing setUiPrefs channel. 'system', a blank value and anything
  /// unrecognised all mean "follow the device locale".
  void updateLanguageCode(String code) {
    final normalized = (code == 'en' || code == 'ar') ? code : 'system';
    _settings = _settings.copyWith(languageCode: normalized);
    _scheduleNotify();
    setUiPrefs(languageCode: normalized).catchError((Object _) {});
  }

  void updateAiProvider(String provider) {
    _settings = _settings.copyWith(aiProvider: provider);
    _scheduleNotify();
    saveAppSettings({'aiProviderId': provider}).catchError((Object _) {});
  }

  /// Probes a user-supplied host (manual add screen). The native side adds
  /// `probeHostAddress` incrementally, so every failure mode degrades to a
  /// structured result — the UI never crashes on a missing method.
  Future<HostProbeResult> probeHostAddress(String host, int? port) async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'probeHostAddress',
        <String, dynamic>{
          'host': host,
          if (port != null && port > 0) 'port': port,
        },
      );
      if (raw == null) {
        return const HostProbeResult(
          available: true,
          // Nothing came back at all, so nothing is known: not a host that said no.
          reachable: null,
          message: 'لم تُرجع النواة أي نتيجة لفحص الاتصال.',
        );
      }
      // 51.78: three answers, not two. The host sends `reachable: null` with a reason when nothing
      // answered or the phone could not send, and that must not be flattened into "not reachable".
      // `ok` only says the probe ran: a host that answered nothing still ran.
      final reachable = raw['reachable'] is bool ? raw['reachable'] as bool : null;
      final reachableReason = raw['reachableReason']?.toString() ?? '';
      final classification =
          (raw['classification'] ?? raw['endpointClassification'] ?? '')
              .toString();
      final protocol = (raw['protocol'] ??
              raw['primaryProtocol'] ??
              raw['detectedProtocol'] ??
              '')
          .toString();
      final confidenceRaw = raw['confidence'] ?? raw['confidenceScore'];
      // Classification confidence arrives on a 0-100 scale, always: the native prober
      // clamps it (protocol_detector.rs, confidence_score.clamp(0, 100)) and the Kotlin
      // side reads it with optInt. Multiplying anything <= 1 by 100 turned a real
      // confidence of 1 into a confident-looking "100%".
      String confidence = '';
      final confidenceValue = confidenceRaw is num
          ? confidenceRaw
          : num.tryParse(confidenceRaw?.toString().trim() ?? '');
      if (confidenceValue != null) {
        confidence = '${confidenceValue.round().clamp(0, 100)}%';
      } else if (confidenceRaw != null) {
        confidence = confidenceRaw.toString();
      }
      // Row 51.43: probedPorts, openPorts (with the time each took), evidence and probeErrors travel
      // from the host already (ProbeHostAddressSupport.buildResponse). They are kept here rather than
      // dropped, so the card can say what was probed, what answered, how long it took and what the
      // host read - and can say so when part of the probe could not run.
      return HostProbeResult(
        available: true,
        reachable: reachable,
        reachableReason: reachableReason,
        portFailures: ProbePortFailure.list(raw['portFailures']),
        classification: classification,
        protocol: protocol,
        confidence: confidence,
        message: raw['message']?.toString() ?? '',
        probedPorts: raw['probedPorts'] is List
            ? [
                for (final p in raw['probedPorts'] as List)
                  if (p is num)
                    p.toInt()
                  else if (int.tryParse('$p') != null)
                    int.parse('$p'),
              ]
            : const <int>[],
        openPorts: ProbePortVm.list(raw['openPorts']),
        evidence: raw['evidence'] is List ? [for (final e in raw['evidence'] as List) '$e'] : const <String>[],
        probeErrors:
            raw['probeErrors'] is List ? [for (final e in raw['probeErrors'] as List) '$e'] : const <String>[],
      );
    } on MissingPluginException {
      // Host app predates the probe method — report honestly.
      return const HostProbeResult(
        available: false,
        // The method is not in this build: nothing was asked, so nothing is known.
        reachable: null,
        reasonKey: 'probeUnavailableInBuild',
      );
    } on PlatformException {
      return const HostProbeResult(
        available: true,
        // The call failed before an answer came back: unknown, not a host that said no.
        reachable: null,
        reasonKey: 'probeFailed',
      );
    } catch (_) {
      return const HostProbeResult(
        available: true,
        reachable: null,
        reasonKey: 'probeFailed',
      );
    }
  }

  Future<AiHealthVm> aiHealthCheck() async {
    final raw =
        await _channel.invokeMethod<Map<dynamic, dynamic>>('aiHealthCheck');
    return AiHealthVm.fromMap(raw ?? const {});
  }

  Future<AiExplanationVm> aiExplainPrinter(String printerId) async {
    final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'aiExplainPrinter',
      {'printerId': printerId},
    );
    return AiExplanationVm.fromMap(raw ?? const {});
  }

  Future<AiChatReplyVm> aiChat(
    String? printerId,
    String message,
    List<Map<String, dynamic>> history,
  ) async {
    final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'aiChat',
      {
        'printerId': printerId,
        'message': message,
        'history': history,
      },
    );
    return AiChatReplyVm.fromMap(raw ?? const {});
  }

  /// Row 52.23: the article reader's fetch. The host owns the rules (https only, host checks on
  /// every hop, redirect limit, 2 MB cap, text/html); this returns its answer verbatim.
  Future<Map<dynamic, dynamic>> fetchArticleHtml(String url) async {
    final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'fetchArticleHtml',
      {'url': url},
    );
    return raw ?? const {};
  }

  // ---- Suggestions, cloud consent, saved suggestions ----
  //
  // Host methods are answered by the Kotlin brain bridge. Every call is
  // short-bounded and fails closed: no host support, a timeout or an error
  // gives "nothing to show" (suggestions) or "not consented" (consent).

  Future<Map<dynamic, dynamic>?> _brainCall(String method,
      [Map<String, dynamic>? args, int seconds = 3]) async {
    final outcome = await _invokeOp(method, args).timeout(
      Duration(seconds: seconds),
      onTimeout: () => const _OpOutcome(available: false, error: 'TIMEOUT'),
    );
    return outcome.available && outcome.error.isEmpty ? outcome.payload : null;
  }

  /// `suggestSettings` for the current printer. Short budget: the setup screen
  /// never waits on it.
  Future<SuggestionVm> suggestPrintSettings(String printerId) async {
    // 50.42: the one chokepoint for the setting. With suggestions switched off
    // the host is not asked at all, and the answer says why instead of looking
    // like a host that simply had nothing. Every caller goes through here, so
    // no screen can bypass the switch later.
    // `== false`, not `!= true`: the switch is tri-state since 714a7b8a and null means the host
    // never reported it. Two questions, two reads, and they must not share a rule. The switch
    // RENDERS `!= true` - silence is never claimed as ON, which is display honesty. This line
    // is BEHAVIOUR: suggestions are the app's own feature, the documented default is on, and a
    // host that never mentions the setting is an old host rather than a host that turned it off.
    // Deleting a feature because a setting went unreported is the same harm as claiming ON, in
    // the other direction, and the user cannot see why.
    if (_settings.suggestionsEnabled == false) return const SuggestionVm.disabled();
    final args = <String, dynamic>{'printerId': printerId, ..._documentHints()};
    final raw = await _brainCall('suggestSettings', args, 4);
    return raw == null ? const SuggestionVm.none() : SuggestionVm.fromMap(raw);
  }

  /// `interpretPrintRequest`: the user's own words (Arabic, Egyptian or
  /// English) turned into print options on the device. Short budget; a failure
  /// is the same as "not understood".
  Future<SuggestionVm> interpretPrintRequest(String printerId, String text,
      {Map<String, String> current = const <String, String>{}}) async {
    final clean = text.trim();
    if (clean.isEmpty) return const SuggestionVm.none();
    // The host refuses longer text, so cut here instead.
    final capped = clean.length > kRequestMaxLength
        ? clean.substring(0, kRequestMaxLength)
        : clean;
    final raw = await _brainCall(
      'interpretRequest',
      {
        'printerId': printerId,
        'text': capped,
        if (current.isNotEmpty) 'current': current,
        ..._documentHints(),
      },
      4,
    );
    return raw == null ? const SuggestionVm.none() : SuggestionVm.fromMap(raw);
  }

  /// `explainJobFailure` for a failed job (same answer shape as explainFault).
  Future<FaultExplanationVm> explainJobFailure(String jobId) async {
    final raw = await _brainCall('explainJobFailure', {'jobId': jobId}, 4);
    return raw == null
        ? const FaultExplanationVm.none()
        : FaultExplanationVm.fromMap(raw);
  }

  /// What to offer after the user says a fix did not work.
  ///
  /// The host decides everything here: whether an untried maker-table fix remains, whether to search the
  /// web (only when none does, and only while the printer is online), and what the answer is. A web
  /// answer comes back with `source: 'web'` and is drawn unconfirmed. Null means the host had nothing to
  /// say, and the panel then shows no next fix rather than inventing one.
  Future<FaultNextFixVm> faultNextFix({
    String? jobId,
    String printerId = '',
    List<String> tried = const <String>[],
  }) async {
    final args = <String, dynamic>{'tried': tried};
    final job = jobId;
    if (job != null && job.isNotEmpty) {
      args['jobId'] = job;
    } else {
      args['printerId'] = printerId;
    }
    final raw = await _brainCall('faultNextFix', args, 4);
    return raw == null ? const FaultNextFixVm.none() : FaultNextFixVm.fromMap(raw);
  }

  /// Optional hints about the document, only what the app really knows.
  Map<String, dynamic> _documentHints() {
    final args = <String, dynamic>{};
    final name = preview.fileName.trim().toLowerCase();
    final dot = name.lastIndexOf('.');
    final mime = preview.mimeType.trim().toLowerCase();
    final format = dot >= 0 && dot < name.length - 1
        ? name.substring(dot + 1)
        : (mime.contains('/') ? mime.split('/').last : '');
    if (format.isNotEmpty) args['fileFormat'] = format;
    if (preview.totalPages > 0) args['pageCount'] = preview.totalPages;
    if (mime.startsWith('image/')) {
      args['kind'] = 'image';
    } else if (mime.isNotEmpty || format.isNotEmpty) {
      args['kind'] = 'document';
    }
    return args;
  }

  /// `explainFault` for a printer's current fault.
  Future<FaultExplanationVm> explainFault(String printerId) async {
    final raw = await _brainCall('explainFault', {'printerId': printerId}, 4);
    return raw == null
        ? const FaultExplanationVm.none()
        : FaultExplanationVm.fromMap(raw);
  }

  /// `explainOptions` for one printer: what each print option means on it and
  /// what the app does with every value. Local only, no model, no network; a
  /// failure is the same as "nothing to show".
  Future<PrintOptionsGuideVm> explainPrintOptions(String printerId) async {
    final raw = await _brainCall('explainOptions', {'printerId': printerId}, 4);
    return raw == null
        ? const PrintOptionsGuideVm.none()
        : PrintOptionsGuideVm.fromMap(raw);
  }

  /// `explainStatus` for one printer: its own state in plain words, from the
  /// states the app already parsed. Local only, no model, no network; a failure
  /// is the same as "nothing to show".
  Future<PrinterStatusVm> explainPrinterStatus(String printerId) async {
    final raw = await _brainCall('explainStatus', {'printerId': printerId}, 4);
    return raw == null
        ? const PrinterStatusVm.none()
        : PrinterStatusVm.fromMap(raw);
  }

  /// `explainDiagnostics`: what a run means, from the statuses the app already
  /// assigned to each check. Only codes leave the device; a check's name and its
  /// failure text are never sent, so nothing a printer said becomes an
  /// instruction. Local only: no model, no network.
  Future<DiagnosticsReadingVm> explainDiagnostics(List<DiagnosticTestVm> tests) async {
    if (tests.isEmpty) return const DiagnosticsReadingVm.none();
    final raw = await _brainCall('explainDiagnostics', {
      'tests': [
        for (final t in tests)
          {
            'status': _diagnosticStatusCode(t.status),
            'fault': _diagnosticFaultCode(t.fault),
            'source': t.isStored ? 'stored' : 'live',
          },
      ],
    }, 4);
    return raw == null
        ? const DiagnosticsReadingVm.none()
        : DiagnosticsReadingVm.fromMap(raw);
  }

  static String _diagnosticStatusCode(DiagnosticTestStatus s) => switch (s) {
        DiagnosticTestStatus.healthy => 'healthy',
        DiagnosticTestStatus.warning => 'warning',
        DiagnosticTestStatus.critical => 'critical',
        DiagnosticTestStatus.unknown => 'unknown',
      };

  static String _diagnosticFaultCode(DiagnosticFault f) => switch (f) {
        DiagnosticFault.none => 'none',
        DiagnosticFault.printerOffline => 'printer_offline',
        DiagnosticFault.networkUnreachable => 'network_unreachable',
        DiagnosticFault.portClosed => 'port_closed',
        DiagnosticFault.protocolUnsupported => 'protocol_unsupported',
        DiagnosticFault.authFailure => 'auth_failure',
        DiagnosticFault.printerError => 'printer_error',
        DiagnosticFault.statusNotReported => 'status_not_reported',
        DiagnosticFault.notDetermined => 'not_determined',
      };

  /// `getCloudConsentStatus` — fails closed when the host cannot answer.
  Future<BrainConsentVm> getCloudConsent() async {
    final raw = await _brainCall('getCloudConsentStatus', null, 10);
    return raw == null
        ? const BrainConsentVm.unavailable()
        : BrainConsentVm.fromMap(raw);
  }

  /// `grantCloudConsent {providerId, version}` (accepted) or
  /// `revokeCloudConsent` (declined or key removed). [version] is the consent
  /// version the user was shown, [providerId] the provider chosen in Settings.
  Future<BrainConsentVm> setCloudConsent(
      {required bool accepted, required int version, String providerId = ''}) async {
    // Fails closed: a grant always names the provider the user chose.
    if (accepted && providerId.trim().isEmpty) {
      return const BrainConsentVm(available: true, ok: false, error: 'NO_PROVIDER');
    }
    final raw = accepted
        ? await _brainCall(
            'grantCloudConsent', {'providerId': providerId, 'version': version}, 10)
        : await _brainCall('revokeCloudConsent', null, 10);
    return raw == null
        ? const BrainConsentVm.unavailable()
        : BrainConsentVm.fromMap(raw);
  }

  // ---- What the device learned (memory data methods) ----
  //
  // The host answers these with a JSON string. Anything that is not a JSON
  // object, an error or a timeout gives null, which the screen shows as
  // "not available".

  /// Method for the learning switch. Proposed name; change here only.
  static const String memorySetLearningMethod = 'memorySetLearning';

  Future<Map<dynamic, dynamic>?> _memoryCall(String method,
      [Map<String, dynamic>? args]) async {
    try {
      final raw = await _channel
          .invokeMethod<Object?>(method, args)
          .timeout(const Duration(seconds: 6));
      final decoded = raw is String ? jsonDecode(raw) : raw;
      return decoded is Map ? decoded : null;
    } catch (_) {
      return null;
    }
  }

  Future<MemoryStatsVm> memoryStats() async {
    final raw = await _memoryCall('memoryStats', <String, dynamic>{});
    return raw == null ? const MemoryStatsVm.none() : MemoryStatsVm.fromMap(raw);
  }

  Future<MemoryListVm> memoryList(String kind, {int limit = 100, int offset = 0}) async {
    if (!kMemoryKinds.contains(kind)) return const MemoryListVm.none();
    final raw = kind == 'phrases'
        ? await _memoryCall('memoryPhrases', {'limit': limit, 'offset': offset})
        : await _memoryCall(
            'memoryList', {'kind': kind, 'limit': limit, 'offset': offset});
    return raw == null ? const MemoryListVm.none() : MemoryListVm.fromMap(kind, raw);
  }

  Future<bool> memoryDelete(String kind, String id) async {
    // The audit log has no ids and is read-only.
    if (!kMemoryKinds.contains(kind) || kind == 'audit' || id.isEmpty) return false;
    final raw = kind == 'phrases'
        ? await _memoryCall('memoryPhraseDelete', {'id': id})
        : await _memoryCall('memoryDelete', {'kind': kind, 'id': id});
    // {ok, deleted}: deleted is false or 0 when nothing matched.
    final deleted = raw?['deleted'];
    return memoryOk(raw?['ok']) && deleted != false && deleted != 0 && deleted != 'false';
  }

  /// Deletes everything learned. The host refuses without confirm = true, so
  /// the screen asks first and only then calls this.
  Future<bool> memoryReset() async {
    final raw = await _memoryCall('memoryReset', {'confirm': true});
    return memoryOk(raw?['ok']);
  }

  /// Deletes only the learned phrases (memoryReset deletes everything).
  Future<bool> memoryPhrasesReset() async {
    final raw = await _memoryCall('memoryPhrasesReset', {'confirm': true});
    return memoryOk(raw?['ok']);
  }

  /// The user dismissed a typed-request proposal for this printer: tell the
  /// host so it does not repeat it. Best effort, never throws.
  Future<void> dismissRequestProposal(String printerId) async {
    if (printerId.isEmpty) return;
    await _memoryCall('memoryDismissRequest', {'scope': printerId});
  }

  Future<bool> setLearningEnabled(bool enabled) async {
    final raw = await _memoryCall(memorySetLearningMethod, {'enabled': enabled});
    return memoryOk(raw?['ok']);
  }

  /// `listSavedSuggestions` — what the device remembered (Settings).
  Future<SavedItemsVm> listSavedSuggestions() async {
    final raw = await _brainCall('listSavedSuggestions', null, 10);
    return raw == null
        ? const SavedItemsVm.unavailable()
        : SavedItemsVm.fromMap(raw);
  }

  Future<BridgeOpResult> deleteSavedSuggestion(String id) async {
    final raw = await _brainCall('deleteSavedSuggestion', {'id': id}, 10);
    return raw == null
        ? const BridgeOpResult(available: false, ok: false, error: 'UNAVAILABLE')
        : BridgeOpResult.fromMap(raw);
  }

  Future<BridgeOpResult> resetSavedSuggestions() async {
    final raw = await _brainCall('resetSavedSuggestions', null, 10);
    return raw == null
        ? const BridgeOpResult(available: false, ok: false, error: 'UNAVAILABLE')
        : BridgeOpResult.fromMap(raw);
  }

  Future<void> saveAppSettings(Map<String, dynamic> patch) async {
    if (kIsWeb) return;
    // The patch is deliberately NOT applied to the bridge's own copy before the
    // host answers. It used to be, so a refused save left the bridge claiming a
    // value the host never stored: the switch on screen rolled back, but the
    // bridge's copy did not, and opening Settings again showed the refused
    // value. The copy now moves only on a confirmed answer; an answer that
    // never comes keeps the old value and says so.
    final before = _settings;
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
          'saveAppSettings', patch);
      if (raw != null) {
        // previous: an omitted languageCode/webService key must not reset the
        // last known values (M1/M6). It is the copy from before this save, so
        // nothing the host did not answer with is taken as stored.
        _settings = AppSettingsVm.fromMap(raw, previous: before);
        final webFromSettings = _settings.webService;
        if (webFromSettings != null) {
          _webService = webFromSettings;
        }
      } else {
        _settings = before;
        bootstrapMessage = 'Could not save settings: the host answered nothing';
      }
    } catch (e) {
      _settings = before;
      bootstrapMessage = 'Could not save settings: $e';
    }
    _scheduleNotify();
  }

  /// Row 20.2: saves the network scan settings and reports what the host
  /// actually stored. A host build that does not know these keys answers with a
  /// snapshot that lacks them, and that is [SettingsSaveOutcome.notStored] - a
  /// value the user can trust, never a success they cannot.
  Future<SettingsSaveOutcome> saveScanSettings({
    String? defaultSubnet,
    int? scanStart,
    int? scanEnd,
    int? scanTimeoutMs,
  }) async {
    final patch = <String, dynamic>{
      if (defaultSubnet != null) 'defaultSubnet': defaultSubnet,
      if (scanStart != null) 'scanStart': scanStart,
      if (scanEnd != null) 'scanEnd': scanEnd,
      if (scanTimeoutMs != null) 'timeoutMs': scanTimeoutMs,
    };
    if (patch.isEmpty) return SettingsSaveOutcome.notStored;
    final messageBefore = bootstrapMessage;
    await saveAppSettings(patch);
    if (bootstrapMessage != messageBefore) return SettingsSaveOutcome.failed;
    final stored = _settings;
    final ok = (defaultSubnet == null || stored.defaultSubnet == defaultSubnet) &&
        (scanStart == null || stored.scanStart == scanStart) &&
        (scanEnd == null || stored.scanEnd == scanEnd) &&
        (scanTimeoutMs == null || stored.scanTimeoutMs == scanTimeoutMs);
    return ok ? SettingsSaveOutcome.saved : SettingsSaveOutcome.notStored;
  }

  /// Row 20.2: the same contract for job retention. 0 means keep forever and is
  /// a real choice, so it is sent as 0 and checked as 0 rather than treated as
  /// "no answer".
  Future<SettingsSaveOutcome> saveJobRetention(int days) async {
    final messageBefore = bootstrapMessage;
    await saveAppSettings(<String, dynamic>{'jobRetentionDays': days});
    if (bootstrapMessage != messageBefore) return SettingsSaveOutcome.failed;
    return _settings.jobRetentionDays == days
        ? SettingsSaveOutcome.saved
        : SettingsSaveOutcome.notStored;
  }

  /// The three host settings the Compose screen had and this one did not. Unlike the other toggles this
  /// does NOT apply the value locally first: the screen shows what the host answered. A host that does
  /// not know a key ignores it and answers without it, and [AppSettingsVm.fromMap] then keeps the old
  /// value, so the result is [SettingsSaveOutcome.notStored] and the control goes back to what is stored.
  Future<SettingsSaveOutcome> saveRuntimeSettings({
    bool? advancedWebFingerprint,
    int? localWebServicePort,
    bool? localWebServicePairingRequired,
  }) async {
    final patch = <String, dynamic>{
      if (advancedWebFingerprint != null) 'advancedWebFingerprint': advancedWebFingerprint,
      if (localWebServicePort != null) 'localWebServicePort': localWebServicePort,
      if (localWebServicePairingRequired != null)
        'localWebServicePairingRequired': localWebServicePairingRequired,
    };
    if (patch.isEmpty) return SettingsSaveOutcome.notStored;
    final messageBefore = bootstrapMessage;
    await saveAppSettings(patch);
    if (bootstrapMessage != messageBefore) return SettingsSaveOutcome.failed;
    final stored = _settings;
    final ok = (advancedWebFingerprint == null ||
            stored.advancedWebFingerprint == advancedWebFingerprint) &&
        (localWebServicePort == null || stored.localWebServicePort == localWebServicePort) &&
        (localWebServicePairingRequired == null ||
            stored.localWebServicePairingRequired == localWebServicePairingRequired);
    return ok ? SettingsSaveOutcome.saved : SettingsSaveOutcome.notStored;
  }

  void initializePrintDraft(PrintSetupVm setup) {
    if (_printDraft.isNotEmpty) return;
    // 50.63: the seeding map lives in print_preflight.dart, so the defaults a fresh draft starts from and the
    // defaults the shortcut compares against are one definition. Only what the printer actually reported is
    // seeded; an absent or blank value stays absent, so the submit omits it and the printer falls back to its
    // own default. The host's own "let the printer decide" id is kept as reported, never rewritten.
    _printDraft.addAll(hostDefaultDraft(setup));
  }

  void updatePrintDraftValue(String key, dynamic value) {
    _printDraft[key] = value;
    _scheduleNotify();
  }

  void selectPrintSource(String source) {
    _selectedPrintSource = source;
    _scheduleNotify();
  }

  @override
  void dispose() {
    _disposed = true;
    WidgetsBinding.instance.removeObserver(this);
    _ticker?.cancel();
    _eventsSub?.cancel();
    _eventsSub = null;
    _holdTicker?.cancel();
    _holdTicker = null;
    undoHoldFailure.removeListener(_onHoldFailure);
    droppedUndoHolds.dispose();
    super.dispose();
  }
}

/// Structured outcome of a manual host probe (manual add screen).
/// [available] is false when the installed host app predates the
/// `probeHostAddress` bridge method — the UI shows the honest message and
/// keeps working without a probe.
/// Row 51.43: one port the probe reported, as the host sent it. The host reports the ports it probed
/// and, for each one that answered, how long it took and any service hint.
class ProbePortVm {
  const ProbePortVm({
    required this.port,
    required this.open,
    this.responseTimeMs,
    this.serviceHint = '',
  });

  final int port;
  final bool open;

  /// Null when the host did not time this port. Absent is not zero.
  final int? responseTimeMs;
  final String serviceHint;

  static List<ProbePortVm> list(Object? v) => v is List
      ? [
          for (final e in v)
            if (e is Map && (e['port'] is num || num.tryParse('${e['port'] ?? ''}') != null))
              ProbePortVm(
                port: (e['port'] is num ? e['port'] as num : num.parse('${e['port']}')).toInt(),
                open: e['open'] == true,
                responseTimeMs: e['responseTimeMs'] is num
                    ? (e['responseTimeMs'] as num).toInt()
                    : int.tryParse('${e['responseTimeMs'] ?? ''}'),
                serviceHint: '${e['serviceHint'] ?? ''}',
              ),
        ]
      : const <ProbePortVm>[];
}

/// 51.49: one port that produced no answer. The engine sends the state word; the sentence is
/// worded by the screen, in the language on screen.
class ProbePortFailure {
  const ProbePortFailure({required this.port, required this.state});

  final int port;
  final String state;

  static List<ProbePortFailure> list(Object? raw) {
    if (raw is! List) return const <ProbePortFailure>[];
    final out = <ProbePortFailure>[];
    for (final entry in raw) {
      if (entry is! Map) continue;
      final port = entry['port'];
      final state = entry['state']?.toString() ?? '';
      if (port is! num || state.isEmpty) continue;
      out.add(ProbePortFailure(port: port.toInt(), state: state));
    }
    return out;
  }
}

class HostProbeResult {
  const HostProbeResult({
    required this.available,
    /// 51.78: true a port answered, false the host answered and refused, null nothing answered or
    /// the phone could not send - [reachableReason] says which.
    required this.reachable,
    this.classification = '',
    this.protocol = '',
    this.confidence = '',
    this.message = '',
    this.reasonKey = '',
    this.reachableReason = '',
    this.portFailures = const <ProbePortFailure>[],
    this.probedPorts = const <int>[],
    this.openPorts = const <ProbePortVm>[],
    this.evidence = const <String>[],
    this.probeErrors = const <String>[],
  });

  final bool available;
  final bool? reachable;
  /// Why [reachable] is null, in the host's words. Empty when the state is known.
  final String reachableReason;

  /// 51.49: the ports that produced no answer, with the engine's state word for each. Empty on the
  /// usual case, which is why the card draws this list only when it has something to say.
  final List<ProbePortFailure> portFailures;
  final String classification;
  final String protocol;
  final String confidence;
  final String message;

  /// Row 50.85: the bridge never hands a screen a sentence in one language. When the probe could not
  /// run at all, this is the key the screen words in the language on screen; [message] stays for what
  /// the host itself said, in the host's own words.
  final String reasonKey;

  /// Row 51.43: the reasoning the host already sends with the verdict. The card used to drop all of
  /// it and show the verdict alone.
  final List<int> probedPorts;
  final List<ProbePortVm> openPorts;

  /// What the host read, in its own words, from the host-level probe and each answered port.
  final List<String> evidence;

  /// Parts of the probe that could not run. Empty means the whole probe ran.
  final List<String> probeErrors;

  bool get hasClassification => classification.trim().isNotEmpty;

  /// True when there is any reasoning to show. The verdict alone is not reasoning.
  bool get hasReasoning =>
      probedPorts.isNotEmpty || openPorts.isNotEmpty || evidence.isNotEmpty || probeErrors.isNotEmpty;
}

/// One held job the bridge is watching until the engine reports a final state.
class _HeldJobWatch {
  _HeldJobWatch(this.holdId, this.traceId);

  final String holdId;
  final String traceId;

  /// Polls done so far.
  int rounds = 0;

  /// The store was cleared and the hold forgotten.
  bool finished = false;

  /// The bounded poll gave up. The store is deliberately left alone.
  bool exhausted = false;
}

/// Internal outcome of one V2 bridge invocation before it is shaped into a
/// typed result VM. [available] is false only when the installed host app
/// predates the method (MissingPluginException) or the platform channel is
/// missing (web build) — the honest "this build cannot do that" signal.
class _OpOutcome {
  const _OpOutcome({
    required this.available,
    this.error = '',
    this.message = '',
    this.payload,
  });

  final bool available;
  final String error;
  final String message;
  final Map<dynamic, dynamic>? payload;
}

/// Result of `retryJob`. [interruptedSubmissionKey] is set only for INTERRUPTED_SEND_DECISION_REQUIRED.
class RetryOutcome {
  const RetryOutcome({required this.ok, this.interruptedSubmissionKey, this.deferred = false, this.code = ''});
  final bool ok;
  final String? interruptedSubmissionKey;

  /// C6: true when the retry was handled and NOTHING was sent, because the job is still waiting on its hold.
  /// [ok] stays true: nothing failed. The screen says it is still waiting rather than showing a failure.
  final bool deferred;
  final String code;

  static RetryOutcome fromMap(Map<dynamic, dynamic>? map) {
    if (map != null && map['error'] == kInterruptedSendDecisionRequired) {
      final key = '${map['submissionKey'] ?? ''}';
      // A decision-required answer without a key cannot be resolved: treat it as a plain failure.
      return RetryOutcome(ok: false, interruptedSubmissionKey: key.isEmpty ? null : key);
    }
    final ok = map?['ok'];
    final deferred = map?['deferred'] == true;
    final code = '${map?['code'] ?? ''}';
    // Only an explicit false fails; an absent key keeps the historical success semantics.
    return RetryOutcome(ok: ok is bool ? ok : true, deferred: deferred, code: code);
  }
}

/// What a settings write actually achieved. Row 20.2: a host that silently
/// ignores a key must read as [notStored], never as a saved value.
enum SettingsSaveOutcome { saved, notStored, failed }

/// A confidence the host never recorded is unknown, and a percentage reads as a measurement somebody made. A row
/// nobody scored says so in words instead of claiming "0%".
String catalogConfidenceText(double score) =>
    score > 0 ? '${(score * 100).round()}%' : 'Not scored';

/// The match type is the fact the row carries; the percentage is worth showing only when a score exists.
String catalogVisualMatchText(String matchType, double confidence) =>
    confidence > 0 ? '$matchType (${(confidence * 100).round()}%)' : matchType;

/// Result of `submitCopyPages`. [paperSizeUsed] is the page box the document was composed at; every
/// setting the screen offers travels with the job through the host's per-job overrides.
class CopyPagesResult {
  const CopyPagesResult({
    required this.available,
    required this.ok,
    this.error = '',
    this.traceId = '',
    this.pageCount = 0,
    this.paperSizeUsed = '',
  });

  final bool available;
  final bool ok;
  final String error;
  final String traceId;
  final int pageCount;
  final String paperSizeUsed;

  static CopyPagesResult unavailable(String error) =>
      CopyPagesResult(available: false, ok: false, error: error);

  static CopyPagesResult fromMap(Map<dynamic, dynamic>? map) {
    if (map == null) {
      return const CopyPagesResult(available: true, ok: false, error: 'COPY_NO_ANSWER');
    }
    return CopyPagesResult(
      available: true,
      ok: map['ok'] == true,
      error: '${map['error'] ?? ''}',
      traceId: '${map['traceId'] ?? ''}',
      pageCount: (map['pageCount'] as num?)?.toInt() ?? 0,
      paperSizeUsed: '${map['paperSizeUsed'] ?? ''}',
    );
  }
}

/// Row 52.20: what the host's page estimator answered. [estimated] is true when
/// the number is the engine's approximation rather than a laid-out count, and
/// the screen must say so. [hasNumber] is false for a refusal, which is shown as
/// nothing rather than as zero pages.
class ArticlePageEstimate {
  const ArticlePageEstimate({required this.ok, required this.pages, required this.estimated, this.reason = ''});

  factory ArticlePageEstimate.fromHost(Map<dynamic, dynamic> map) => ArticlePageEstimate(
        ok: map['ok'] == true,
        pages: (map['pages'] as num?)?.toInt() ?? 0,
        estimated: map['estimated'] != false,
        reason: map['reason']?.toString() ?? '',
      );

  final bool ok;
  final int pages;
  final bool estimated;
  final String reason;

  bool get hasNumber => ok && pages > 0;
}
