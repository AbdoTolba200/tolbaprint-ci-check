import 'dart:async';
import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:http/http.dart' as http;

import '../models/app_models.dart';

class TolbaBridge extends ChangeNotifier with WidgetsBindingObserver {
  static const _channel =
      MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  // Contract: FlutterUiBridgeContract.EVENT_CHANNEL — Kotlin pushes
  // {"type": "jobs_update", "data": {"jobs": [...]}} and
  // {"type": "monitoring_snapshot", "data": {"printersChecked", "jobsUpdated", "summary"}}.
  static const _eventsChannel = EventChannel('com.mtolba.printerhubpro/events');
  static const _eventJobsUpdate = 'jobs_update';
  static const _eventMonitoringSnapshot = 'monitoring_snapshot';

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
  String _appVersion = '';
  String bootstrapMessage = 'جاري تهيئة الاتصال بالنواة الحقيقية';
  DiscoveryProgressVm _progress = const DiscoveryProgressVm(
    phase: 'bootstrap',
    scannedCount: 0,
    candidateCount: 0,
    confirmedCount: 0,
    currentTarget: '',
    message: 'جاري تجهيز الواجهة',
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
    userMessage: 'لا يوجد مصدر طباعة محدد.',
    technicalMessage: 'Call pickPrintSource to select a file.',
  );
  AppSettingsVm _settings = const AppSettingsVm(
    themeMode: ThemeMode.dark,
    simpleMode: true,
    languageCode: 'ar',
    discoveryProfile: 'balanced',
    preferredProtocol: 'auto',
    aiProvider: 'gemini',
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
    bootstrapMessage = 'جاري تحميل الحالة الفعلية للطابعات والمهام';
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
        final result =
            await _channel.invokeMethod<Map<dynamic, dynamic>>('getBootstrap');
        if (result != null) {
          _hydrateBootstrap(result);
          hydrated = true;
        }
      } catch (e) {
        bootstrapError = e;
      }
    }

    if (hydrated) {
      bootstrapMessage = 'تم تحميل بيانات حقيقية من النواة.';
    } else {
      bootstrapMessage =
          'تعذر الاتصال بالنواة: ${bootstrapError?.toString() ?? 'سبب غير معروف'}';
      _progress = DiscoveryProgressVm(
        phase: 'disconnected',
        scannedCount: _printers.length,
        candidateCount: _printers.length,
        confirmedCount: _printers
            .where((p) => p.onlineState.toUpperCase() == 'ONLINE')
            .length,
        currentTarget: '',
        message: bootstrapMessage,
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
        case _eventMonitoringSnapshot:
          if (data is Map) {
            lastMonitorSummary = data['summary']?.toString() ?? '';
          }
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
      message: 'الواجهة متصلة بحالة TolbaPrint الحقيقية.',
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
    final catalogModel = (map['catalogModelName'] ?? '').toString();
    final model = catalogModel.isNotEmpty
        ? catalogModel
        : (map['model']?.toString() ?? '');
    final recommendation =
        (map['recommendedAction'] ?? map['smartRecommendation'] ?? '')
            .toString();
    final catalogSource = (map['catalogSource'] ?? '').toString().toLowerCase();
    final catalogMatchType = _catalogMatchTypeFromSource(catalogSource);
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
      onlineState: onlineTruth,
      readinessState: ((map['statusSummary'] ?? map['readinessState'] ?? '')
              .toString()
              .isNotEmpty)
          ? (map['statusSummary'] ?? map['readinessState']).toString()
          : (map['status']?.toString() ?? 'UNKNOWN'),
      confidenceLabel: onlineTruth.toUpperCase() == 'ONLINE'
          ? 'confirmed'
          : (((map['capabilityTruth'] ?? '').toString().isNotEmpty)
              ? 'likely'
              : 'inferred'),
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
    );
  }

  String _catalogMatchTypeFromSource(String source) {
    if (source.contains('exact')) return 'exact_model';
    if (source.contains('family')) return 'family_match';
    if (source.contains('vendor')) return 'vendor_class_match';
    return 'generic_fallback';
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
    final progressPercent =
        ((map['progressPercent'] as num?)?.toDouble() ?? 0).clamp(0, 100);
    final pagesPrinted =
        ((totalPages * (progressPercent / 100.0)).round()).clamp(0, totalPages);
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
      progress: progressPercent / 100.0,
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
      bootstrapMessage = 'تعذر تحديث الحالة الحية.';
    }
    _scheduleNotify();
  }

  Future<void> startDiscovery() async {
    _progress = DiscoveryProgressVm(
      phase: 'scanning',
      scannedCount: _progress.scannedCount,
      candidateCount: _progress.candidateCount,
      confirmedCount: _progress.confirmedCount,
      currentTarget: _progress.currentTarget,
      message: 'جاري تشغيل دورة اكتشاف حقيقية...',
      timeline: const ['Scan requested from core'],
    );
    _scheduleNotify();

    if (!kIsWeb) {
      try {
        await _channel.invokeMethod('startDiscovery');
      } catch (e) {
        bootstrapMessage = 'فشل بدء الاكتشاف.';
      }
    }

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

  Future<bool> pickPrintSource() async {
    if (kIsWeb) {
      bootstrapMessage =
          'Document picker is available only in Android host mode.';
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
      bootstrapMessage = 'تعذر اختيار الملف.';
      _scheduleNotify();
      return false;
    }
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
        bootstrapMessage = 'تعذر تحميل حالة المعاينة.';
      }
    }
    _scheduleNotify();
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

  Future<Uint8List?> previewPageImage(int page, {int maxWidth = 1024}) async {
    if (kIsWeb) return null;
    try {
      final bytes = await _channel.invokeMethod<Uint8List>(
        'getPreviewPageImage',
        {'page': page, 'maxWidth': maxWidth},
      );
      return bytes;
    } catch (_) {
      return null;
    }
  }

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

  /// One page from the printer's own scanner. Keys: available, ok, outputPath,
  /// contentType, bytes, pages, reason, dpiUsed, adjustedFrom, suggestedDpi.
  /// dpiUsed is the dpi the scanner was actually asked for and is 0 when
  /// nothing was planned. adjustedFrom is the dpi the user asked for and is
  /// non-null only when a different one was used: show it. suggestedDpi is
  /// advice carried by a refusal. Read the map with [ScanOnePageResult].
  Future<Map<String, dynamic>> scanOnePage(
    String printerId, {
    int resolutionDpi = 300,
    String colorMode = 'RGB24',
    String paperSize = 'A4',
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
          'colorMode': colorMode,
          'paperSize': paperSize,
          'useAdf': useAdf,
          'duplex': duplex,
        },
      );
      return result?.cast<String, dynamic>() ??
          const {'available': false, 'ok': false, 'reason': 'NO_RESPONSE'};
    } catch (e) {
      debugPrint('scanOnePage failed: ${e.runtimeType}');
      return const {'available': true, 'ok': false, 'reason': 'BRIDGE_ERROR'};
    }
  }

  /// Spec 50: suggests blank pages in the CURRENT print source. Keys: ok,
  /// reason (stable code: OK | NO_SOURCE | UNSUPPORTED_SOURCE | SOURCE_UNREADABLE |
  /// SCAN_FAILED | ANDROID_HOST_REQUIRED | NO_RESPONSE; map it, never show it raw),
  /// scanned (int), blankPages (List<int>, 1-based), complete (false when the
  /// 200-page cap cut the scan short), sourceId (String; equals the preview
  /// state's sourceId for the file that was scanned: DISCARD the result when the
  /// current sourceId differs). A suggestion only: never remove a page without
  /// the user's tap, and say faint pages can be mistaken for blank.
  /// One call for the preview: {sourceId, hasSource, totalPages|null,
  /// selectedPagesCount|null, sizeBytes|null (null = unknown, never 0),
  /// estimate:{available, reason|...cost fields}, blankPages:{same as detectBlankPages}}.
  /// Pass the user's own prices; no price means estimate.available == false.
  /// Discard the whole result when sourceId differs from the current preview's.
  Future<Map<String, dynamic>> getPreviewSummary([Map<String, dynamic> args = const {}]) async {
    if (kIsWeb) return const {'hasSource': false, 'sourceId': '', 'reason': 'ANDROID_HOST_REQUIRED'};
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('getPreviewSummary', args);
      if (raw == null) return const {'hasSource': false, 'sourceId': '', 'reason': 'NO_RESPONSE'};
      return Map<String, dynamic>.from(raw);
    } catch (e) {
      debugPrint('getPreviewSummary failed: ${e.runtimeType}');
      return const {'hasSource': false, 'sourceId': '', 'reason': 'BRIDGE_ERROR'};
    }
  }

  /// Phase 62a undo window. submitPrintPlan accepts holdSeconds (0..30, default 0 = no
  /// hold). When > 0 the reply has held=true and holdId and NOTHING is sent yet.
  /// getUndoHoldState(holdId): {state: HELD | DISPATCHING | DISPATCHED | CANCELLED |
  /// FAILED | UNKNOWN_HOLD, remainingMs (null if unknown), undoPossible, label,
  /// printerName, failureCode}. Show the Undo button only while undoPossible is true;
  /// afterwards say plainly the job was sent to the printer.
  Future<Map<String, dynamic>> getUndoHoldState(String holdId) =>
      _undoCall('getUndoHoldState', holdId);

  /// outcome: CANCELLED (never sent) | ALREADY_DISPATCHED | FAILED_AFTER_DISPATCH | UNKNOWN_HOLD.
  Future<Map<String, dynamic>> undoPrintHold(String holdId) => _undoCall('undoPrintHold', holdId);

  Future<Map<String, dynamic>> _undoCall(String method, String holdId) async {
    if (kIsWeb) return const {'state': 'UNKNOWN_HOLD', 'outcome': 'UNKNOWN_HOLD'};
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(method, {'holdId': holdId});
      return raw == null ? const {'state': 'UNKNOWN_HOLD', 'outcome': 'UNKNOWN_HOLD'} : Map<String, dynamic>.from(raw);
    } catch (e) {
      debugPrint('$method failed: ${e.runtimeType}');
      return const {'state': 'UNKNOWN_HOLD', 'outcome': 'UNKNOWN_HOLD', 'reason': 'BRIDGE_ERROR'};
    }
  }

  /// Holds that were still waiting when the app process died: they were NOT printed
  /// (dropped, never sent later). Call once at startup and tell the user. Returns each
  /// record once. Empty list when none (or on bridge failure).
  Future<List<Map<String, dynamic>>> takeDroppedUndoHolds() async {
    if (kIsWeb) return const [];
    try {
      final raw = await _channel.invokeMethod<List<dynamic>>('takeDroppedUndoHolds');
      return (raw ?? const []).map((e) => Map<String, dynamic>.from(e as Map)).toList(growable: false);
    } catch (_) {
      return const [];
    }
  }

  Future<Map<String, dynamic>> detectBlankPages() async {
    if (kIsWeb) return const {'ok': false, 'reason': 'ANDROID_HOST_REQUIRED', 'blankPages': <int>[]};
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('detectBlankPages');
      return raw?.cast<String, dynamic>() ??
          const {'ok': false, 'reason': 'NO_RESPONSE', 'blankPages': <int>[]};
    } catch (e) {
      return const {'ok': false, 'reason': 'SCAN_FAILED', 'blankPages': <int>[]};
    }
  }

  /// Spec 52b: the http(s) link the user shared to the app (or opened a document
  /// URL with it), once. Empty string when none. This is the ONLY source of the
  /// link. The event channel sends {type: 'shared_link'} as a doorbell with no
  /// URL: on it (and once at bootstrap) call this method and show one sheet for
  /// a non-empty answer. Then call fetchUrlForPrint(url).
  Future<String> takePendingSharedLink() async {
    if (kIsWeb) return '';
    try {
      return (await _channel.invokeMethod<String>('takePendingSharedLink')) ?? '';
    } catch (_) {
      return '';
    }
  }

  /// Spec 52: downloads one http(s) PDF/JPEG/PNG into the app cache. Keys: ok,
  /// reason (DOWNLOADED | URL_* | HTTP_* | FILE_TOO_LARGE | UNSUPPORTED_FILE_TYPE
  /// | REDIRECT_DOWNGRADES_TO_HTTP ...), outputPath, bytes, finalUrl, insecure
  /// (true = plain http; warn the user). Then pass outputPath to useScannedFile.
  Future<bool> cancelUrlFetch(String token) async {
    if (kIsWeb) return false;
    try {
      final r = await _channel.invokeMethod<Map<dynamic, dynamic>>('cancelUrlFetch', {'token': token});
      return r?['found'] == true;
    } catch (_) {
      return false;
    }
  }

  /// Phase 52f: pass a unique [token] to get `url_fetch_progress` events on the jobs
  /// event stream ({type, token, bytes, total|null}) and to cancel with
  /// cancelUrlFetch(token); a cancelled download completes with reason CANCELLED.
  /// Without a token nothing changes. Other reasons now also include TIMEOUT and NETWORK_ERROR.
  Future<Map<String, dynamic>> fetchUrlForPrint(String url, {String? token}) async {
    if (url.trim().isEmpty || kIsWeb) {
      return const {'ok': false, 'reason': 'URL_INVALID'};
    }
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'fetchUrlForPrint',
        {'url': url.trim(), if (token != null) 'token': token},
      );
      return raw?.cast<String, dynamic>() ?? const {'ok': false, 'reason': 'NO_RESPONSE'};
    } catch (e) {
      debugPrint('fetchUrlForPrint failed: ${e.runtimeType}');
      return const {'ok': false, 'reason': 'BRIDGE_ERROR'};
    }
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

  /// Phase 61a: true only when the platform document scanner (Google Play services)
  /// is usable. When false, HIDE the entry point (do not offer a worse fallback).
  Future<bool> isDocumentScannerAvailable() async {
    if (kIsWeb) return false;
    try {
      return await _channel.invokeMethod<bool>('isDocumentScannerAvailable') ?? false;
    } catch (_) {
      return false;
    }
  }

  /// Phase 61a: photograph a page (edge detection and perspective correction by the
  /// platform scanner), up to 10 pages as one PDF, and make it the current print
  /// source. Keys: ok, reason (OK | SCANNER_UNAVAILABLE | SCAN_CANCELLED |
  /// SCAN_IN_PROGRESS | SCAN_FAILED), pageCount, outputPath, preview (same map as
  /// the preview state). Quality is the phone camera's, not a scanner's: say so.
  Future<Map<String, dynamic>> scanDocumentWithCamera() async {
    if (kIsWeb) return const {'ok': false, 'reason': 'SCANNER_UNAVAILABLE'};
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('scanDocumentWithCamera');
      if (raw == null) return const {'ok': false, 'reason': 'SCAN_FAILED'};
      return Map<String, dynamic>.from(raw);
    } catch (e) {
      debugPrint('scanDocumentWithCamera failed: ${e.runtimeType}');
      return const {'ok': false, 'reason': 'SCAN_FAILED'};
    }
  }

  Future<Map<String, dynamic>?> captureCameraScan() async {
    if (kIsWeb) return null;
    try {
      final raw = await _channel
          .invokeMethod<Map<dynamic, dynamic>>('captureCameraScan');
      return raw?.cast<String, dynamic>();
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
      return _emptySetup('SETUP_STATE_UNAVAILABLE');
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
      catalogMatchType: 'generic_fallback',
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
  Future<Map<String, dynamic>> estimatePrintCost({
    required int pages,
    required int copies,
    int colorPages = 0,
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
    required String paperSize,
    required String paperSource,
    required String quality,
    required String colorMode,
    required String duplexMode,
    required String scalingMode,
    required String mediaType,
    required String pageRange,
    // Phase 62a: 0 = send now (default). 1..30 = hold in the app; reply has held=true + holdId.
    int holdSeconds = 0,
  }) async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'submitPrintPlan',
      {
        'printerId': printerId,
        'copies': copies,
        'protocol': protocol,
        'orientation': orientation,
        'paperSize': paperSize,
        'paperSource': paperSource,
        'quality': quality,
        'colorMode': colorMode,
        'duplexMode': duplexMode,
        'scalingMode': scalingMode,
        'mediaType': mediaType,
        'pageRange': pageRange,
        'holdSeconds': holdSeconds,
      },
    );
    await _tick();
    return (result?.cast<String, dynamic>() ??
        {'submitted': false, 'error': 'No response'});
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

  Future<bool> retryJob(String jobId) async {
    if (kIsWeb) return false;
    try {
      final result = await _channel
          .invokeMethod<Map<dynamic, dynamic>>('retryJob', {'jobId': jobId});
      await _tick();
      final ok = result?['ok'];
      return ok is bool ? ok : true;
    } catch (_) {
      return false;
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
          available: true, error: 'BRIDGE_ERROR', message: '');
    }
  }

  /// `saveManualPrinter` — adds a user-typed printer through the real
  /// repository path so identity/profile enrichment runs on it.
  Future<PrinterMutationResult> saveManualPrinter({
    required String name,
    required String host,
    int? port,
    String? protocol,
    String? notes,
  }) async {
    final outcome = await _invokeOp('saveManualPrinter', <String, dynamic>{
      'name': name,
      'host': host,
      if (port != null && port > 0) 'port': port,
      if (protocol != null && protocol.isNotEmpty) 'protocol': protocol,
      if (notes != null && notes.isNotEmpty) 'notes': notes,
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
      return (ok: false, cancelled: false, error: 'BRIDGE_ERROR');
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
  /// port, state (NO_ENDPOINT | NO_CERT_SEEN | NOT_PINNED | PINNED_MATCH |
  /// PINNED_NOT_SEEN | PINNED_CHANGED), pinnedFingerprint, presentedFingerprint. Null on failure.
  Future<Map<String, dynamic>?> getTlsPinStatus(String printerId) =>
      _tlsPinCall('getTlsPinStatus', printerId);

  /// Pins the certificate whose SHA-256 [fingerprint] the user was shown in the
  /// dialog (presentedFingerprint from getTlsPinStatus). Refused with ok=false and
  /// error INVALID_FINGERPRINT | NOT_PRESENTED_NOW | CERT_CHANGED_SINCE_SHOWN |
  /// FINGERPRINT_REQUIRED | STORE_UNAVAILABLE when it does not match what the
  /// printer presents now. Never call without the user's explicit confirmation.
  Future<Map<String, dynamic>?> trustPrinterTlsCertificate(String printerId, String fingerprint) =>
      _tlsPinCall('trustPrinterTlsCertificate', printerId, {'fingerprint': fingerprint});

  Future<Map<String, dynamic>?> clearPrinterTlsPin(String printerId) =>
      _tlsPinCall('clearPrinterTlsPin', printerId);

  Future<Map<String, dynamic>?> _tlsPinCall(String method, String printerId,
      [Map<String, dynamic> extra = const {}]) async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        method,
        {'printerId': printerId, ...extra},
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

  /// `savePrinterPreset` — saves (or overwrites by name) a preset; returns the updated list.
  Future<List<Map<String, dynamic>>?> savePrinterPreset(
      String printerId, Map<String, dynamic> preset) async {
    try {
      return _presetList(await _channel.invokeMethod<Map<dynamic, dynamic>>(
          'savePrinterPreset', {'printerId': printerId, 'preset': preset}));
    } catch (_) {
      return null;
    }
  }

  /// `deletePrinterPreset` — removes a preset by name; returns the updated list.
  Future<List<Map<String, dynamic>>?> deletePrinterPreset(
      String printerId, String presetName) async {
    try {
      return _presetList(await _channel.invokeMethod<Map<dynamic, dynamic>>(
          'deletePrinterPreset',
          {'printerId': printerId, 'presetName': presetName}));
    } catch (_) {
      return null;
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
      'backup'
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
    return FileTransferResult.fromMap(outcome.payload);
  }

  /// `importData` — [kind] ∈ printersJson | backup. The native side opens the
  /// SAF document picker and reports the real import counts.
  Future<FileTransferResult> importData(String kind) async {
    const knownKinds = {'printersJson', 'backup'};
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
      return VisualProfileVm.unavailable(printerId, 'BRIDGE_ERROR');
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
    final diagnosticRows = <DiagnosticVm>[
      DiagnosticVm(
        title: 'Protocol',
        summary: 'Primary protocol selected by runtime',
        technicalValue: printer.primaryProtocol,
        status: 'confirmed',
      ),
      DiagnosticVm(
        title: 'Visual match',
        summary: 'Catalog matching strategy',
        technicalValue:
            '${printer.catalogMatchType} (${(printer.catalogMatchConfidence * 100).round()}%)',
        status: printer.visualRepresentative ? 'inferred' : 'confirmed',
      ),
    ];

    if (diagnostics != null) {
      final userMessage = diagnostics['userMessage']?.toString() ?? '';
      if (userMessage.isNotEmpty) {
        diagnosticRows.add(
          DiagnosticVm(
            title: 'User diagnostics',
            summary: userMessage,
            technicalValue: diagnostics['likelyCause']?.toString() ?? 'Unknown',
            status: 'info',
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
          technicalValue: '${(printer.confidenceScore * 100).round()}%',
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
      networkRows: [
        DiagnosticVm(
          title: 'IP',
          summary: 'Printer network target',
          technicalValue: printer.ipAddress,
          status: 'confirmed',
        ),
        DiagnosticVm(
          title: 'Connection Kind',
          summary: 'Discovery/runtime classification',
          technicalValue: printer.connectionKind,
          status: 'info',
        ),
      ],
    );
  }

  List<DiagnosticVm> _buildCapabilitiesFromMap(Map<String, dynamic> map) {
    final list = <DiagnosticVm>[];

    final colorModes = _parseStringList(map['supportedColorModes']);
    if (colorModes.isNotEmpty) {
      list.add(
        DiagnosticVm(
          title: 'Color modes',
          summary: 'Supported color options',
          technicalValue: colorModes.join(', '),
          status: 'confirmed',
        ),
      );
    }

    final duplexModes = _parseStringList(map['supportedDuplexModes']);
    if (duplexModes.isNotEmpty) {
      list.add(
        DiagnosticVm(
          title: 'Duplex',
          summary: 'Supported two-sided modes',
          technicalValue: duplexModes.join(', '),
          status: 'confirmed',
        ),
      );
    }

    final paperSizes = _parseStringList(map['supportedPaperSizes']);
    if (paperSizes.isNotEmpty) {
      list.add(
        DiagnosticVm(
          title: 'Paper sizes',
          summary: 'Supported media sizes',
          technicalValue: paperSizes.join(', '),
          status: 'confirmed',
        ),
      );
    }

    if (list.isEmpty) {
      list.add(
        const DiagnosticVm(
          title: 'Capabilities',
          summary: 'No capability payload returned by runtime yet.',
          technicalValue: 'NOT_REPORTED',
          status: 'unknown',
        ),
      );
    }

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
    // Persist the theme as the backend darkMode boolean (system falls back to light
    // on next launch — the backend stores a boolean, not a tri-state).
    saveAppSettings({'darkMode': mode == ThemeMode.dark})
        .catchError((Object _) {});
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

  /// Switches the UI language ('ar' | 'en') and persists it through the
  /// existing setUiPrefs channel. Anything else falls back to Arabic.
  void updateLanguageCode(String code) {
    final normalized = code == 'en' ? 'en' : 'ar';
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
          reachable: false,
          message: 'لم تُرجع النواة أي نتيجة لفحص الاتصال.',
        );
      }
      final reachable = raw['reachable'] == true ||
          raw['ok'] == true ||
          raw['success'] == true;
      final classification =
          (raw['classification'] ?? raw['endpointClassification'] ?? '')
              .toString();
      final protocol = (raw['protocol'] ??
              raw['primaryProtocol'] ??
              raw['detectedProtocol'] ??
              '')
          .toString();
      final confidenceRaw = raw['confidence'] ?? raw['confidenceScore'];
      String confidence = '';
      if (confidenceRaw is num) {
        final percent =
            confidenceRaw <= 1 ? confidenceRaw * 100 : confidenceRaw;
        confidence = '${percent.round()}%';
      } else if (confidenceRaw != null) {
        confidence = confidenceRaw.toString();
      }
      return HostProbeResult(
        available: true,
        reachable: reachable,
        classification: classification,
        protocol: protocol,
        confidence: confidence,
        message: raw['message']?.toString() ?? '',
      );
    } on MissingPluginException {
      // Host app predates the probe method — report honestly.
      return const HostProbeResult(
        available: false,
        reachable: false,
        message: 'فحص الاتصال اليدوي غير متاح في نسخة التطبيق المثبتة حالياً.',
      );
    } on PlatformException catch (e) {
      return HostProbeResult(
        available: true,
        reachable: false,
        message: 'تعذر فحص الاتصال: ${e.message ?? e.code}',
      );
    } catch (e) {
      return HostProbeResult(
        available: true,
        reachable: false,
        message: 'تعذر فحص الاتصال',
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

  Future<void> saveAppSettings(Map<String, dynamic> patch) async {
    if (kIsWeb) return;
    _settings = _settings.copyWith(
      aiProvider: (patch['aiProviderId'] as String?) ?? _settings.aiProvider,
      ippJobPollingEnabled: (patch['ippJobPollingEnabled'] as bool?) ??
          _settings.ippJobPollingEnabled,
      eventNotificationsEnabled:
          (patch['eventNotificationsEnabled'] as bool?) ??
              _settings.eventNotificationsEnabled,
      ippAllowSelfSignedTls: (patch['ippAllowSelfSignedTls'] as bool?) ??
          _settings.ippAllowSelfSignedTls,
      snmpEnabled: (patch['snmpEnabled'] as bool?) ?? _settings.snmpEnabled,
      snmpCommunity:
          (patch['snmpCommunity'] as String?) ?? _settings.snmpCommunity,
      lanDiscoveryEnabled: (patch['lanDiscoveryEnabled'] as bool?) ??
          _settings.lanDiscoveryEnabled,
      mdnsEnabled: (patch['mdnsEnabled'] as bool?) ?? _settings.mdnsEnabled,
      vendorFallbackEnabled: (patch['vendorFallbackEnabled'] as bool?) ??
          _settings.vendorFallbackEnabled,
      askBeforePrinting:
          (patch['askBeforePrinting'] as bool?) ?? _settings.askBeforePrinting,
      useLastSettings:
          (patch['useLastSettings'] as bool?) ?? _settings.useLastSettings,
      saveRecentFiles:
          (patch['saveRecentFiles'] as bool?) ?? _settings.saveRecentFiles,
      privacyLogEnabled:
          (patch['privacyLogEnabled'] as bool?) ?? _settings.privacyLogEnabled,
      securityLockEnabled: (patch['securityLockEnabled'] as bool?) ??
          _settings.securityLockEnabled,
      foregroundFriendlyTasks: (patch['foregroundFriendlyTasks'] as bool?) ??
          _settings.foregroundFriendlyTasks,
      quickTextTemplate: (patch['quickTextTemplate'] as String?) ??
          _settings.quickTextTemplate,
      costCurrency:
          (patch['costCurrency'] as String?) ?? _settings.costCurrency,
      paperCostPerSheet: (patch['paperCostPerSheet'] as num?)?.toDouble() ??
          _settings.paperCostPerSheet,
      pageCost: (patch['pageCost'] as num?)?.toDouble() ?? _settings.pageCost,
      colorSurchargePerPage:
          (patch['colorSurchargePerPage'] as num?)?.toDouble() ??
              _settings.colorSurchargePerPage,
      tonerCostPerPercent: (patch['tonerCostPerPercent'] as num?)?.toDouble() ??
          _settings.tonerCostPerPercent,
      themeMode: (patch['darkMode'] as bool?) == null
          ? null
          : ((patch['darkMode'] as bool) ? ThemeMode.dark : ThemeMode.light),
    );
    _scheduleNotify();
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(
          'saveAppSettings', patch);
      if (raw != null) {
        // previous: an omitted languageCode/webService key must not reset the
        // last known values (M1/M6).
        _settings = AppSettingsVm.fromMap(raw, previous: _settings);
        final webFromSettings = _settings.webService;
        if (webFromSettings != null) {
          _webService = webFromSettings;
        }
        _scheduleNotify();
      }
    } catch (e) {
      bootstrapMessage = 'تعذر حفظ الإعدادات.';
      _scheduleNotify();
    }
  }

  void initializePrintDraft(PrintSetupVm setup) {
    if (_printDraft.isNotEmpty) return;
    _printDraft
      ..['protocol'] = setup.defaults['protocol']?.toString() ?? 'AUTO'
      ..['copies'] =
          ((setup.defaults['copies'] as num?)?.toInt() ?? 1).clamp(1, 999)
      ..['orientation'] =
          setup.defaults['orientation']?.toString() ?? 'PORTRAIT'
      ..['paperSize'] = setup.defaults['paperSize']?.toString() ?? 'A4'
      ..['paperSource'] = setup.defaults['paperSource']?.toString() ?? 'AUTO'
      ..['quality'] = setup.defaults['quality']?.toString() ?? 'NORMAL'
      ..['colorMode'] = setup.defaults['colorMode']?.toString() ?? 'AUTO'
      ..['duplexMode'] = setup.defaults['duplexMode']?.toString() ?? 'SIMPLEX'
      ..['scalingMode'] = setup.defaults['scalingMode']?.toString() ?? 'Fit'
      ..['mediaType'] = setup.defaults['mediaType']?.toString() ?? 'Auto'
      ..['pageRange'] = setup.pageRange;
  }

  void updatePrintDraftValue(String key, dynamic value) {
    _printDraft[key] = value;
    _scheduleNotify();
  }

  Future<void> submitPrintJob(
      String filePath, int copies, String pageRange) async {
    final printerId = _selectedPrinterId;
    if (printerId == null || printerId.isEmpty || kIsWeb) return;

    try {
      await _channel.invokeMethod<Map<dynamic, dynamic>>('submitPrint', {
        'printerId': printerId,
        'filePath': filePath,
        'copies': copies,
        'pageRange': pageRange,
      });
      await _tick();
    } catch (_) {
      // The UI can read updated jobs stream on the next tick.
    }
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
    super.dispose();
  }
}

/// Typed view of one `scanOnePage` result (patches 16a6, 16a7).
/// [dpiUsed] is the dpi the scanner was asked for and is 0 when nothing was
/// planned. [adjustedFrom] is the dpi the user asked for, non-null only when a
/// different one was used. [suggestedDpi] is advice carried by a refusal.
/// Read the keys here rather than by string, so a missing key is zero or null
/// instead of a crash.
class ScanOnePageResult {
  const ScanOnePageResult({
    required this.available,
    required this.ok,
    this.outputPath = '',
    this.contentType = '',
    this.bytes = 0,
    this.pages = 0,
    this.reason = '',
    this.dpiUsed = 0,
    this.adjustedFrom,
    this.suggestedDpi,
  });

  factory ScanOnePageResult.fromMap(Map<String, dynamic> raw) {
    return ScanOnePageResult(
      available: raw['available'] == true,
      ok: raw['ok'] == true,
      outputPath: (raw['outputPath'] as String?) ?? '',
      contentType: (raw['contentType'] as String?) ?? '',
      bytes: (raw['bytes'] as num?)?.toInt() ?? 0,
      pages: (raw['pages'] as num?)?.toInt() ?? 0,
      reason: (raw['reason'] as String?) ?? '',
      dpiUsed: (raw['dpiUsed'] as num?)?.toInt() ?? 0,
      adjustedFrom: (raw['adjustedFrom'] as num?)?.toInt(),
      suggestedDpi: (raw['suggestedDpi'] as num?)?.toInt(),
    );
  }

  final bool available;
  final bool ok;
  final String outputPath;
  final String contentType;
  final int bytes;
  final int pages;
  final String reason;
  final int dpiUsed;
  final int? adjustedFrom;
  final int? suggestedDpi;

  /// True when the scan used a dpi other than the one the user asked for.
  bool get dpiAdjusted => adjustedFrom != null && dpiUsed > 0;
}

/// Structured outcome of a manual host probe (manual add screen).
/// [available] is false when the installed host app predates the
/// `probeHostAddress` bridge method — the UI shows the honest message and
/// keeps working without a probe.
class HostProbeResult {
  const HostProbeResult({
    required this.available,
    required this.reachable,
    this.classification = '',
    this.protocol = '',
    this.confidence = '',
    this.message = '',
  });

  final bool available;
  final bool reachable;
  final String classification;
  final String protocol;
  final String confidence;
  final String message;

  bool get hasClassification => classification.trim().isNotEmpty;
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
