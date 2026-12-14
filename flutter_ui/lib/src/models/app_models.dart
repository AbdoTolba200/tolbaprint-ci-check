import 'discovery_coverage.dart';
import 'dart:convert';
import 'dart:typed_data';

import 'package:flutter/material.dart';

/// Spec §3: one recorded discovery event (bridge getDiscoveryHistory, backed by
/// the host discovery-history store). Every field is a real recorded value;
/// [wasNew] is true when the event became a known printer. The UI shows an
/// honest empty state when the host has recorded nothing yet.
class DiscoveryRecordVm {
  const DiscoveryRecordVm({
    required this.id,
    required this.name,
    required this.ip,
    required this.method,
    required this.discoveredAtMs,
    required this.wasNew,
  });

  final int id;
  final String name;
  final String ip;
  final String method;
  final int discoveredAtMs;
  final bool wasNew;

  factory DiscoveryRecordVm.fromMap(Map<dynamic, dynamic> map) =>
      DiscoveryRecordVm(
        id: (map['id'] as num?)?.toInt() ?? 0,
        name: map['name']?.toString() ?? '',
        ip: map['ip']?.toString() ?? '',
        method: map['method']?.toString() ?? '',
        discoveredAtMs: (map['discoveredAt'] as num?)?.toInt() ?? 0,
        wasNew: map['wasNew'] == true,
      );
}

class PrinterSummaryVm {
  const PrinterSummaryVm({
    required this.id,
    required this.displayName,
    required this.vendor,
    required this.model,
    required this.family,
    required this.imageUrl,
    required this.imageAssetKey,
    this.imageCheckedAtMs = 0,
    required this.onlineState,
    required this.readinessState,
    required this.confidenceLabel,
    required this.confidenceScore,
    this.confidenceBand = '',
    required this.connectionKind,
    required this.primaryProtocol,
    required this.ipAddress,
    required this.lastSeenText,
    required this.hasConsumables,
    required this.hasTrayData,
    required this.hasLiveStatus,
    required this.catalogMatchType,
    required this.catalogMatchConfidence,
    required this.catalogDisplayLabel,
    required this.visualRepresentative,
    this.statusHint = '',
    this.tonerSummary = '',
    this.paperSummary = '',
    this.liveMessage = '',
    this.recommendedAction = '',
    this.isDefault = false,
    this.isFavorite = false,
    this.authRequired = false,
    this.hasSavedCredentials = false,
    this.authUser = '',
    this.inkLevelsJson = '',
    this.trayStatusJson = '',
    this.printerCategory = '',
    this.tonerStatus = '',
    this.paperStatus = '',
    this.serialHint = '',
    this.macHint = '',
    this.hostName = '',
    this.lastStatusDetails = '',
    this.capabilitiesJson = '',
    this.documentFormats = const [],
    this.hotspots = const [],
    this.notes = '',
  });

  final String id;
  final String displayName;
  final String vendor;
  final String model;
  final String family;
  final String imageUrl;
  final String imageAssetKey;

  /// When the host checked the catalogue entry this picture came from, in epoch milliseconds.
  /// Zero means no date was recorded, and a catalogue picture with no date does not render.
  final int imageCheckedAtMs;
  final String onlineState;
  final String readinessState;
  final String confidenceLabel;
  final double confidenceScore;

  /// The core band this row was decided with (CONFIRMED_PRINTER / PRINTER_CANDIDATE /
  /// UNKNOWN_DEVICE), used for chip colour only. Empty when the row has no band.
  final String confidenceBand;
  final String connectionKind;
  final String primaryProtocol;
  final String ipAddress;
  final String lastSeenText;
  final bool hasConsumables;
  final bool hasTrayData;
  final bool hasLiveStatus;
  final String catalogMatchType;
  final double catalogMatchConfidence;
  final String catalogDisplayLabel;
  final bool visualRepresentative;
  final String statusHint;
  final String tonerSummary;
  final String paperSummary;
  final String liveMessage;
  final String recommendedAction;
  final bool isDefault;
  final bool isFavorite;
  // Phase 2c: printer login state (the password itself never crosses the bridge).
  final bool authRequired;
  final bool hasSavedCredentials;
  final String authUser;
  // Screen 06/08 — truthful supplies payloads (values -1 = NOT REPORTED).
  final String inkLevelsJson;
  final String trayStatusJson;

  /// Engine key `printerCategory`: inkjet, laser, thermal, label or empty
  /// (generic). An inference by the engine, so unknown means generic.
  final String printerCategory;
  final String tonerStatus;
  final String paperStatus;
  final String serialHint;
  final String macHint;
  final String hostName;
  final String lastStatusDetails;
  /// Raw capabilities payload as persisted after the last probe (may be blank).
  final String capabilitiesJson;
  /// Formats the printer REPORTED via IPP document-format-supported (spec 8).
  /// Empty when the printer never reported them; never inferred.
  final List<String> documentFormats;
  // Printer Visual Intelligence (spec §3) — catalog-provided component hotspots.
  final List<ComponentHotspotVm> hotspots;

  /// The user's own note on where the printer is (spec 50.29). Empty if none.
  final String notes;

  factory PrinterSummaryVm.fromMap(Map<dynamic, dynamic> map) => PrinterSummaryVm(
        id: map['id']?.toString() ?? '',
        displayName: map['displayName']?.toString() ?? 'Printer',
        vendor: map['vendor']?.toString() ?? '',
        model: map['model']?.toString() ?? '',
        family: map['family']?.toString() ?? '',
        imageUrl: map['imageUrl']?.toString() ?? '',
        imageAssetKey: map['imageAssetKey']?.toString() ?? '',
        imageCheckedAtMs: (map['catalogResolvedAt'] as num?)?.toInt() ?? 0,
        onlineState: map['onlineState']?.toString() ?? 'unknown',
        readinessState: map['readinessState']?.toString() ?? 'unknown',
        confidenceLabel: map['confidenceLabel']?.toString() ?? '',
        confidenceBand: map['confidenceBand']?.toString() ?? '',
        confidenceScore: (map['confidenceScore'] as num?)?.toDouble() ?? 0,
        connectionKind: map['connectionKind']?.toString() ?? 'network',
        primaryProtocol: map['primaryProtocol']?.toString() ?? 'auto',
        ipAddress: map['ipAddress']?.toString() ?? '',
        lastSeenText: map['lastSeenText']?.toString() ?? '',
        hasConsumables: map['hasConsumables'] == true,
        hasTrayData: map['hasTrayData'] == true,
        hasLiveStatus: map['hasLiveStatus'] == true,
        catalogMatchType: map['catalogMatchType']?.toString() ?? 'unresolved',
        // A host that sent no confidence did not send 55%. Unknown stays unknown; the screen shows a word, not a number.
        catalogMatchConfidence: (map['catalogMatchConfidence'] as num?)?.toDouble() ?? 0,
        catalogDisplayLabel: map['catalogDisplayLabel']?.toString() ?? '',
        visualRepresentative: map['visualRepresentative'] == true,
        statusHint: map['statusHint']?.toString() ?? '',
        tonerSummary: map['tonerSummary']?.toString() ?? '',
        paperSummary: map['paperSummary']?.toString() ?? '',
        liveMessage: map['liveMessage']?.toString() ?? '',
        recommendedAction: map['recommendedAction']?.toString() ?? '',
        isDefault: map['isDefault'] == true,
        isFavorite: map['isFavorite'] == true,
        authRequired: map['authRequired'] == true,
        hasSavedCredentials: map['hasSavedCredentials'] == true,
        authUser: map['authUser']?.toString() ?? '',
        inkLevelsJson: map['inkLevelsJson']?.toString() ?? '',
        trayStatusJson: map['trayStatusJson']?.toString() ?? '',
        printerCategory: map['printerCategory']?.toString() ?? '',
        tonerStatus: map['tonerStatus']?.toString() ?? '',
        paperStatus: map['paperStatus']?.toString() ?? '',
        serialHint: map['serialHint']?.toString() ?? '',
        macHint: map['macHint']?.toString() ?? '',
        hostName: map['hostName']?.toString() ?? '',
        lastStatusDetails: map['lastStatusDetails']?.toString() ?? '',
        capabilitiesJson: map['capabilitiesJson']?.toString() ?? '',
        documentFormats:
            _parseDocumentFormats(map['capabilitiesJson']?.toString() ?? ''),
        hotspots: ComponentHotspotVm.listFrom(map['hotspots']),
        notes: map['notes']?.toString() ?? '',
      );

  static List<String> _parseDocumentFormats(String capabilitiesJson) {
    if (capabilitiesJson.isEmpty) return const [];
    try {
      final decoded = jsonDecode(capabilitiesJson);
      if (decoded is! Map) return const [];
      final raw = decoded['ippDocumentFormats'];
      if (raw is! List) return const [];
      return raw
          .map((e) => e.toString().trim())
          .where((e) => e.isNotEmpty)
          .toList(growable: false);
    } catch (_) {
      return const [];
    }
  }
}

/// Printer Visual Intelligence (spec §3) — one interactive marker on the model
/// image. [dataKey] links it to live data: "ink:K|C|M|Y", "ink:ALL",
/// "tray:<index>" or "comp:<id>" (informational only). Positions come from the
/// per-model catalog entry; an empty list means "no verified positions" and the
/// UI must fall back to the plain component list — never guessed dots.
class ComponentHotspotVm {
  const ComponentHotspotVm({
    required this.id,
    required this.component,
    required this.label,
    required this.dataKey,
    required this.x,
    required this.y,
  });

  final String id;
  final String component;
  final String label;
  final String dataKey;
  final double x;
  final double y;

  /// True only when the catalog put this component inside the image box.
  /// Anything else (-1 sentinel, a coordinate past 1.0, NaN) is no position at
  /// all: the panel must not draw a marker there.
  bool get hasVerifiedPosition =>
      x >= 0 && x <= 1 && y >= 0 && y <= 1;

  static List<ComponentHotspotVm> listFrom(Object? raw) {
    if (raw is! List) return const [];
    return raw
        .whereType<Map>()
        .map((item) => ComponentHotspotVm(
              id: item['id']?.toString() ?? '',
              component: item['component']?.toString() ?? '',
              label: item['label']?.toString() ?? '',
              dataKey: item['dataKey']?.toString() ?? '',
              x: (item['x'] as num?)?.toDouble() ?? -1,
              y: (item['y'] as num?)?.toDouble() ?? -1,
            ))
        .where((h) => h.hasVerifiedPosition)
        .toList(growable: false);
  }
}

// ---------------------------------------------------------------------------
// Printer Visual Intelligence (PVI_DESIGN.md §2) — fused visual profile.
// The profile contributes identity/position/color/part-number facts; levels
// and statuses come ONLY from the live telemetry block. Sentinel handling:
// live.level values outside 0..100 (-1/-2/-3 NOT-REPORTED / sensor states)
// parse as null — never rendered as 0% or 100%.
// ---------------------------------------------------------------------------

/// Top-level `getPrinterVisualProfile` response (PVI_DESIGN.md §2 /
/// BRIDGE_CONTRACT_V2.md §3). Keys parse exactly the fused payload:
/// `ok, printerId, generatedAt, image{...}, modelProfile{...}, components[...], live{...}`.
class VisualProfileVm {
  const VisualProfileVm({
    required this.ok,
    required this.printerId,
    this.generatedAt,
    this.image,
    this.modelProfile,
    this.components = const [],
    this.error,
  });

  final bool ok;
  final String printerId;
  final int? generatedAt; // epoch ms of fusion
  final PviImageVm? image;
  final PviModelProfileVm? modelProfile;
  final List<PviComponentVm> components;
  final String? error;

  bool get isUnavailable => !ok;

  factory VisualProfileVm.fromMap(Map<dynamic, dynamic> map) => VisualProfileVm(
        ok: map['ok'] == true,
        printerId: map['printerId']?.toString() ?? '',
        generatedAt: (map['generatedAt'] as num?)?.toInt(),
        image: map['image'] is Map ? PviImageVm.fromMap(map['image']) : null,
        modelProfile: map['modelProfile'] is Map ? PviModelProfileVm.fromMap(map['modelProfile']) : null,
        components: ((map['components'] as List?) ?? const [])
            .whereType<Map>()
            .map(PviComponentVm.fromMap)
            .toList(growable: false),
        error: map['error']?.toString(),
      );

  /// Structured result when the native bridge cannot answer (older host app,
  /// probe failure). The UI degrades to the supplies_panel telemetry path —
  /// never blank, never a crash.
  factory VisualProfileVm.unavailable(String printerId, String error) =>
      VisualProfileVm(ok: false, printerId: printerId, error: error);

  List<PviComponentVm> get positionedComponents =>
      components.where((c) => c.isPositioned).toList(growable: false);

  List<PviComponentVm> get listOnlyComponents =>
      components.where((c) => !c.isPositioned).toList(growable: false);
}

class PviImageVm {
  const PviImageVm({
    required this.localPath,
    required this.remoteUrl,
    required this.source,
    required this.matchConfidence,
    required this.isVerifiedModel,
    required this.isRepresentative,
    required this.label,
    this.showImage,
    this.placeholder,
    this.placeholderKind,
    this.placeholderLabelAr,
    this.placeholderLabelEn,
    this.sourceTitle,
    this.tiedBy,
    this.checkedAt,
    this.licenceName,
    this.recordOld,
  });

  final String? localPath;
  final String? remoteUrl;
  final String source; // official|trusted|user|representative|device|none
  final double? matchConfidence;
  final bool isVerifiedModel;
  final bool isRepresentative;
  final String label;

  /// 46.1: the host's own answer to "may an image be drawn at all", and it also decides which image that is.
  /// Null when the host predates the flag; then the old local rule stands, so an older host keeps its images.
  final bool? showImage;

  /// What to draw instead when the host said no: a silhouette the UI draws itself, never a picture of a printer.
  final String? placeholder;
  final String? placeholderKind;
  final String? placeholderLabelAr;
  final String? placeholderLabelEn;

  /// Where the photograph came from, in the host's own words. The four provenance fields are what the frame shows
  /// under the picture, so the screen and the record cannot say different things about the same photograph.
  final String? sourceTitle;

  /// The part code that tied the answer to this device, which is the evidence that it is this model and not a
  /// sibling. Shown, not implied.
  final String? tiedBy;

  /// The date the answer was checked, ISO, as the host recorded it.
  final String? checkedAt;

  /// The licence the picture came with. Never invented: null when the source names none.
  final String? licenceName;

  /// The host's verdict that this record has passed the staleness window (180 days). A stated fact about the record,
  /// not a warning and not an instruction to retry.
  final bool? recordOld;

  factory PviImageVm.fromMap(Map<dynamic, dynamic> map) => PviImageVm(
        localPath: map['localPath']?.toString(),
        remoteUrl: map['remoteUrl']?.toString(),
        source: map['source']?.toString() ?? 'none',
        matchConfidence: (map['matchConfidence'] as num?)?.toDouble(),
        isVerifiedModel: map['isVerifiedModel'] == true,
        isRepresentative: map['isRepresentative'] == true,
        label: map['label']?.toString() ?? '',
        showImage: map['showImage'] is bool ? map['showImage'] as bool : null,
        placeholder: map['placeholder']?.toString(),
        placeholderKind: map['placeholderKind']?.toString(),
        placeholderLabelAr: map['placeholderLabelAr']?.toString(),
        placeholderLabelEn: map['placeholderLabelEn']?.toString(),
        sourceTitle: map['sourceTitle']?.toString(),
        tiedBy: map['tiedBy']?.toString(),
        checkedAt: map['checkedAt']?.toString(),
        licenceName: map['licenceName']?.toString(),
        recordOld: map['recordOld'] == null ? null : map['recordOld'] == true,
      );

  /// The host's placeholder label for the language the app is in, or null when it sent none.
  String? placeholderLabelFor(String languageCode) {
    final ar = placeholderLabelAr?.trim() ?? '';
    final en = placeholderLabelEn?.trim() ?? '';
    if (languageCode == 'ar') return ar.isNotEmpty ? ar : (en.isNotEmpty ? en : null);
    return en.isNotEmpty ? en : (ar.isNotEmpty ? ar : null);
  }

  /// A file on disk or a URL is not permission to draw it: when the host said the image may not be shown, nothing
  /// is renderable, whatever path came with it.
  bool get hasRenderableImage =>
      showImage != false &&
      !isRepresentative &&
      ((localPath?.isNotEmpty ?? false) || (remoteUrl?.isNotEmpty ?? false));
}

class PviModelProfileVm {
  const PviModelProfileVm({
    required this.id,
    required this.matched,
    required this.matchMethod,
    required this.layoutQuality,
    required this.dataQuality,
  });

  final String id;
  final bool matched;
  final String matchMethod; // exact|catalog|alias|none (alias = closest profile)
  final String layoutQuality; // approximate|none
  final String dataQuality; // documented|regional|generic

  factory PviModelProfileVm.fromMap(Map<dynamic, dynamic> map) => PviModelProfileVm(
        id: map['id']?.toString() ?? '',
        matched: map['matched'] == true,
        matchMethod: map['matchMethod']?.toString() ?? '',
        layoutQuality: map['layoutQuality']?.toString() ?? 'none',
        dataQuality: map['dataQuality']?.toString() ?? 'generic',
      );
}

class PviComponentLiveVm {
  const PviComponentLiveVm({
    required this.status,
    required this.level,
    required this.capacitySheets,
    required this.source,
    required this.lastUpdated,
    this.rawJson = '',
    this.mediaName = '',
  });

  /// Paper the printer says is loaded in this tray (SNMP prtInputMediaName). Empty = not reported.
  final String mediaName;
  final String status; // OK|LOW|EMPTY|UNKNOWN|NOT_REPORTED|UNSUPPORTED
  /// Percent only when the printer reported it; sentinel/out-of-range → null.
  final int? level;
  final int? capacitySheets;
  final String source; // SNMP|IPP|PJL
  final int? lastUpdated; // epoch ms
  /// Raw live payload (advanced mode) — exactly what the bridge sent.
  final String rawJson;

  factory PviComponentLiveVm.fromMap(Map<dynamic, dynamic> map) => PviComponentLiveVm(
        status: map['status']?.toString() ?? 'NOT_REPORTED',
        level: _levelFrom(map['level']),
        capacitySheets: (map['capacitySheets'] as num?)?.toInt(),
        source: map['source']?.toString() ?? '',
        lastUpdated: (map['lastUpdated'] as num?)?.toInt(),
        rawJson: jsonEncode(map),
        mediaName: map['mediaName']?.toString().trim() ?? '',
      );

  /// -1/-2/-3 sentinels and out-of-range values → null (Unknown), with the
  /// companion [status] passed through untouched.
  static int? _levelFrom(Object? raw) {
    final value = raw is num ? raw.toInt() : int.tryParse('$raw');
    if (value == null || value < 0 || value > 100) return null;
    return value;
  }
}

class PviComponentVm {
  const PviComponentVm({
    required this.id,
    required this.type,
    required this.name,
    required this.colorChannel,
    required this.colorHex,
    required this.partNumber,
    required this.hotspotX,
    required this.hotspotY,
    required this.dataQuality,
    required this.notes,
    required this.profileCapacitySheets,
    required this.profileCapacityPages,
    required this.live,
  });

  final String id;
  final String type; // toner|ink|inkTank|tray|... (PVI_DESIGN.md §2 enum)
  final String name;
  final String colorChannel; // black|cyan|...|none
  final String colorHex;
  final String partNumber;
  /// Normalized 0..1 position; null → component LIST only (no fake dot).
  final double? hotspotX;
  final double? hotspotY;
  final String dataQuality; // documented|regional|generic
  final String? notes;
  /// Static spec-sheet facts from the model profile (clearly labeled in UI).
  final int? profileCapacitySheets;
  final int? profileCapacityPages;
  final PviComponentLiveVm? live; // ABSENT when nothing was probed

  factory PviComponentVm.fromMap(Map<dynamic, dynamic> map) {
    final hotspot = map['hotspot'];
    final double? hx = hotspot is Map ? (hotspot['x'] as num?)?.toDouble() : null;
    final double? hy = hotspot is Map ? (hotspot['y'] as num?)?.toDouble() : null;
    bool inRange(double? v) => v != null && v >= 0 && v <= 1;
    return PviComponentVm(
      id: map['id']?.toString() ?? '',
      type: map['type']?.toString() ?? '',
      name: map['name']?.toString() ?? '',
      colorChannel: map['colorChannel']?.toString() ?? 'none',
      colorHex: map['colorHex']?.toString() ?? '',
      partNumber: map['partNumber']?.toString() ?? '',
      // Malformed/out-of-range positions degrade to list-only, never a fake dot.
      hotspotX: inRange(hx) ? hx : null,
      hotspotY: inRange(hy) ? hy : null,
      dataQuality: map['dataQuality']?.toString() ?? 'generic',
      notes: map['notes']?.toString(),
      profileCapacitySheets: (map['capacitySheets'] as num?)?.toInt(),
      profileCapacityPages: (map['capacityPages'] as num?)?.toInt(),
      live: map['live'] is Map ? PviComponentLiveVm.fromMap(map['live']) : null,
    );
  }

  bool get isPositioned => hotspotX != null && hotspotY != null;

  /// Live capacity wins over the profile spec-sheet capacity.
  int? get effectiveCapacitySheets =>
      live?.capacitySheets ?? profileCapacitySheets;

  bool get isConsumableChannel =>
      type == 'toner' || type == 'ink' || type == 'inkTank' || type == 'ribbon';

  /// Generic wear/waste part (drum, fuser, waste container) reported as
  /// `supply`. It has no ink channel, so it is listed with the consumables but
  /// never drawn as a level bar for a colour.
  bool get isSupply => type == 'supply';

  bool get isTray =>
      type == 'tray' || type == 'multipurposeTray' || type == 'manualFeed';
}

/// Parses `#RRGGBB` / `#AARRGGBB` / `RRGGBB` profile color facts; anything
/// malformed → null (UI falls back to the neutral swatch).
Color? pviColorFromHex(String? hex) {
  if (hex == null) return null;
  final body = hex.trim().startsWith('#') ? hex.trim().substring(1) : hex.trim();
  if (body.length != 6 && body.length != 8) return null;
  final value = int.tryParse(body, radix: 16);
  if (value == null) return null;
  return body.length == 6 ? Color(0xFF000000 | value) : Color(value);
}

class DiscoveryProgressVm {
  const DiscoveryProgressVm({
    required this.phase,
    required this.scannedCount,
    required this.candidateCount,
    required this.confirmedCount,
    required this.currentTarget,
    required this.message,
    this.timeline = const [],
    this.stages,
    this.messageKey,
    this.messageDetail,
    this.coverage,
  });

  /// What the last sweep covered (host `coverage`). Null when no sweep has run
  /// this session: that is not the same as a sweep that found nothing.
  final DiscoveryCoverageVm? coverage;
  final String phase;
  final int scannedCount;
  final int candidateCount;
  final int confirmedCount;
  final String currentTarget;
  final String message;
  /// Stable code for the line the screen shows (idle_no_printers, idle_has_printers, connected, scan_done,
  /// scan_failed; the app itself also sets disconnected). Null when the host sent none: the screen then
  /// shows no localized line. The screen never invents a line for an unknown key.
  final String? messageKey;
  /// The failure's own text (scan_failed, disconnected). Shown as given, never as the main line.
  final String? messageDetail;
  final List<String> timeline;
  /// Per-stage pipeline state (W4 backend). Null when the host payload does
  /// not carry `stages` — the UI then renders no stage tracker at all.
  final List<DiscoveryStageVm>? stages;

  static String? _nonEmpty(Object? v) {
    final t = v?.toString().trim() ?? '';
    return t.isEmpty ? null : t;
  }

  factory DiscoveryProgressVm.fromMap(Map<dynamic, dynamic> map) => DiscoveryProgressVm(
        phase: map['phase']?.toString() ?? 'idle',
        scannedCount: (map['scannedCount'] as num?)?.toInt() ?? 0,
        candidateCount: (map['candidateCount'] as num?)?.toInt() ?? 0,
        confirmedCount: (map['confirmedCount'] as num?)?.toInt() ?? 0,
        currentTarget: map['currentTarget']?.toString() ?? '',
        message: map['message']?.toString() ?? '',
        messageKey: _nonEmpty(map['messageKey']),
        messageDetail: _nonEmpty(map['messageDetail']),
        coverage: DiscoveryCoverageVm.fromMap(map['coverage']),
        timeline: ((map['timeline'] as List?) ?? const []).map((e) => e.toString()).toList(),
        stages: DiscoveryStageVm.listFrom(map['stages']),
      );
}

/// One discovery pipeline stage per BRIDGE_CONTRACT_V2.md §1 (M3):
/// `stages: [ {id, label, state, detail, deviceCount} ]`.
/// Stages reflect the REAL scanNow pipeline (subnet scan, mDNS, wifi-direct,
/// bluetooth, usb, adaptive hardening, identity enrichment).
/// [state] ∈ pending | running | completed | failed | skipped.
/// A synchronous scan never fabricates "running" ticks — trust the payload.
class DiscoveryStageVm {
  const DiscoveryStageVm({
    required this.id,
    required this.label,
    required this.state,
    this.detail = '',
    this.deviceCount = 0,
  });

  final String id;
  final String label;
  final String state;
  final String detail;
  final int deviceCount;

  bool get isRunning => state == 'running';
  bool get isCompleted => state == 'completed' || state == 'failed' || state == 'skipped';

  static List<DiscoveryStageVm>? listFrom(Object? raw) {
    if (raw is! List) return null;
    final stages = <DiscoveryStageVm>[];
    for (final item in raw) {
      if (item is Map) {
        // Tolerant parse: the V2 contract sends id/state; pre-V2 hosts sent
        // key/status — both map onto the same fields, never fabricated.
        final id = item['id']?.toString() ?? item['key']?.toString() ?? '';
        final state = item['state']?.toString() ?? item['status']?.toString() ?? 'pending';
        if (id.isNotEmpty) {
          stages.add(DiscoveryStageVm(
            id: id,
            label: item['label']?.toString() ?? id,
            state: state,
            detail: item['detail']?.toString() ?? '',
            deviceCount: (item['deviceCount'] as num?)?.toInt() ?? 0,
          ));
        }
      }
    }
    return stages;
  }
}

/// Reads a job's progress as 0..1, or null when it is not reported. The engine
/// sends `progressReported: false` when it has no real figure; a missing or
/// non-numeric value is treated the same way, so 0 is never invented.
double? jobProgressFromMap(Map<dynamic, dynamic> map, {String key = 'progress', double scale = 1}) {
  final reported = map['progressReported'];
  if (reported == false || reported == 'false') return null;
  final v = map[key];
  if (v is! num || v.isNaN) return null;
  return (v.toDouble() / scale).clamp(0.0, 1.0);
}

class JobVm {
  const JobVm({
    required this.id,
    required this.traceId,
    required this.documentName,
    required this.printerName,
    required this.status,
    required this.protocol,
    required this.createdAtText,
    required this.fileType,
    required this.pagesPrinted,
    required this.totalPages,
    required this.progress,
    required this.explanation,
    required this.failureReason,
    this.explanationKey = '',
    this.explanationParams = const <String, String>{},
    this.messageKey = '',
    this.messageParams = const <String, String>{},
    this.submissionKey = '',
    this.printerId = '',
    this.createdAtMs = 0,
    this.canRetry = false,
    this.canCancel = false,
    this.truthfulEstimate = false,
    this.statusSource = '',
    this.origin = '',
    this.documentCheck = '',
    this.thumbnail,
    this.thumbnailUnreadable = false,
    this.thumbnailNotLoaded = false,
  });

  final String id;
  final String traceId;
  final String documentName;
  final String printerName;
  final String status;
  final String protocol;
  final String createdAtText;
  final String fileType;
  final int pagesPrinted;
  final int totalPages;
  /// 0..1, or null when the core does not report progress. Null means
  /// "unknown": never shown as 0% or 100%.
  final double? progress;
  final String explanation;
  final String failureReason;

  /// 50.13.a: the key of a line the app words itself, beside [explanation] which stays the host's sentence.
  /// Empty means no key, and the card shows the host's sentence exactly as it did before this field existed.
  final String explanationKey;

  /// The values [explanationKey]'s sentence speaks. Empty when there is no key.
  final Map<String, String> explanationParams;

  /// The key of the line the app words itself for the host's job message. Empty means the row carries no key,
  /// which is every row written before the column existed: those read exactly as they did.
  final String messageKey;

  /// The values [messageKey]'s sentence speaks. Empty when there is no key.
  final Map<String, String> messageParams;

  /// 50.45: the key this job was journaled under, as the host recorded it. The failure block hands it to
  /// getRecoveryPlan, so the plan it opens is this job's own. Empty means the row recorded none: no recovery
  /// surface is offered, because there is no journal entry to open and a plan built from a guess is worse
  /// than no button.
  final String submissionKey;

  /// The id of the printer this job was submitted to. Empty when the host recorded none. It is the only
  /// way to tie a job to a printer: [printerName] is a display label and two printers can share it.
  final String printerId;

  /// Epoch milliseconds the job was created, 0 when the host did not send it.
  final int createdAtMs;
  final bool canRetry;
  final bool canCancel;
  final bool truthfulEstimate;
  final String statusSource;

  /// Where this job came from, as the host recorded it: 'print_service' when another app's print dialog spooled
  /// it through the Android print service, 'app' when this app started it, empty when the row recorded none.
  ///
  /// Empty is not 'app'. It is what every row written before the host recorded an origin holds, and the row draws
  /// its origin line only for a value it recognises, so a blank claims nothing.
  final String origin;

  /// The document check this job's file went through, as a code from the host
  /// (DocumentSendPolicy.kt), or empty when no check ran or it found nothing to say.
  ///
  /// Empty is not "the document was confirmed": it is the absence of a statement, which is why the row draws
  /// nothing for it. Only the codes that print anyway can appear here; the two that refuse stop the send at
  /// the document adapter, where the system print dialog shows the refusal instead of a row.
  final String documentCheck;

  /// 50.65: the first-page image the host saved for this job, when it saved
  /// one. Null means none was saved. Nothing is generated here and no
  /// placeholder is substituted: the history row says so.
  final Uint8List? thumbnail;

  /// The host sent a thumbnail value that could not be read as image bytes.
  /// Kept apart from "none saved" so the row can say the preview failed.
  final bool thumbnailUnreadable;

  /// The host has an image for this job but did not send its bytes (the row
  /// is past the window the host reads). Not "none saved", not "failed".
  final bool thumbnailNotLoaded;

  /// The params of a keyed line - the explanation's and the job message's alike - from the JSON string the host
  /// sends. An unreadable value is no params rather than a thrown job row: the line then falls back to the
  /// host's own sentence.
  static Map<String, String> _keyParamsFromMap(Object? raw) {
    if (raw == null) return const <String, String>{};
    if (raw is Map) {
      return <String, String>{
        for (final entry in raw.entries) '${entry.key}': '${entry.value}',
      };
    }
    final text = raw.toString().trim();
    if (text.isEmpty) return const <String, String>{};
    try {
      final decoded = jsonDecode(text);
      if (decoded is Map) {
        return <String, String>{
          for (final entry in decoded.entries) '${entry.key}': '${entry.value}',
        };
      }
    } catch (_) {
      // Not JSON: no params, and the card falls back rather than inventing one.
    }
    return const <String, String>{};
  }

  static (Uint8List?, bool) _thumbnailFromMap(Map<dynamic, dynamic> map) {
    final raw = map['thumbnail'];
    // The host sets 'thumbnailError' when it tried to keep or read this job's
    // image and could not. That is "failed", never "none saved".
    final hostError = map['thumbnailError']?.toString().trim() ?? '';
    if (raw == null) return (null, hostError.isNotEmpty);
    if (raw is Uint8List) return raw.isEmpty ? (null, true) : (raw, false);
    if (raw is String) {
      if (raw.trim().isEmpty) return (null, false);
      try {
        final bytes = base64Decode(raw.trim());
        return bytes.isEmpty ? (null, true) : (bytes, false);
      } catch (_) {
        return (null, true);
      }
    }
    return (null, true);
  }

  factory JobVm.fromMap(Map<dynamic, dynamic> map) => JobVm(
        id: map['id']?.toString() ?? '',
        traceId: map['traceId']?.toString() ?? '',
        documentName: map['documentName']?.toString() ?? 'Document',
        printerName: map['printerName']?.toString() ?? 'Printer',
        status: map['status']?.toString() ?? 'queued',
        protocol: _carriedProtocolLabel(map),
        createdAtText: map['createdAtText']?.toString() ?? '',
        fileType: map['fileType']?.toString() ?? '',
        pagesPrinted: (map['pagesPrinted'] as num?)?.toInt() ?? 0,
        totalPages: (map['totalPages'] as num?)?.toInt() ?? 1,
        progress: jobProgressFromMap(map),
        explanation: map['explanation']?.toString() ?? '',
        explanationKey: map['explanationKey']?.toString() ?? '',
        explanationParams: _keyParamsFromMap(map['explanationParams']),
        messageKey: map['messageKey']?.toString() ?? '',
        messageParams: _keyParamsFromMap(map['messageParams']),
        failureReason: map['failureReason']?.toString() ?? '',
        // 50.45: the key the host journaled this job under. Without this the field stayed empty for every job and
        // the failure block never offered the recovery button, because it is gated on the key being present.
        submissionKey: map['submissionKey']?.toString() ?? '',
        printerId: map['printerId']?.toString() ?? '',
        createdAtMs: (map['createdAtMs'] as num?)?.toInt() ?? 0,
        canRetry: map['canRetry'] == true,
        canCancel: map['canCancel'] == true,
        truthfulEstimate: map['truthfulEstimate'] == true,
        statusSource: map['statusSource']?.toString() ?? '',
        origin: map['origin']?.toString() ?? '',
        documentCheck: map['documentCheck']?.toString() ?? '',
        thumbnail: _thumbnailFromMap(map).$1,
        thumbnailUnreadable: _thumbnailFromMap(map).$2,
        thumbnailNotLoaded: map['thumbnailNotLoaded'] == true,
      );

  /// 34.1: what carried this job, for a row that has room for one label.
  ///
  /// The local web API sends the network protocol that carried the job, empty when it went over USB or Bluetooth,
  /// with the transport beside it. A blank value counts as absent on both sides: a blank transport is not a
  /// channel and a blank protocol is not a protocol, so a row with neither renders 'auto' exactly as it did
  /// before the transport field existed. Each key is read once, so the two conditions cannot disagree.
  static String _carriedProtocolLabel(Map<dynamic, dynamic> map) {
    final String protocol = map['protocol']?.toString().trim() ?? '';
    if (protocol.isNotEmpty) return protocol;
    final String transport = map['transport']?.toString().trim() ?? '';
    if (transport.isNotEmpty) return transport;
    return 'auto';
  }
}

class AlertVm {
  const AlertVm({
    required this.id,
    required this.title,
    required this.summary,
    required this.severity,
    required this.technicalDetails,
    required this.actions,
    this.targetSection = '',
  });

  final String id;
  final String title;
  final String summary;
  final String severity;
  final String technicalDetails;
  final List<String> actions;
  /// AppSection name this alert can navigate to (e.g. 'printerDetails').
  /// Empty means the alert carries no navigation target — the UI must not
  /// invent one.
  final String targetSection;
}

/// Parses [lastSeenText] as epoch-milliseconds (the native mapper sends the
/// raw `lastSeen` Long). Returns null when missing/not numeric — callers must
/// treat null as "unknown" and sort it last, never as 0.
int? parseLastSeenMillis(String lastSeenText) {
  final text = lastSeenText.trim();
  if (text.isEmpty) return null;
  return int.tryParse(text);
}

/// Newest first. Printers with unknown/missing lastSeen sort last, preserving
/// their relative order (stable comparison).
int comparePrintersByLastSeenDesc(PrinterSummaryVm a, PrinterSummaryVm b) {
  final aMs = parseLastSeenMillis(a.lastSeenText);
  final bMs = parseLastSeenMillis(b.lastSeenText);
  if (aMs == null && bMs == null) return 0;
  if (aMs == null) return 1;
  if (bMs == null) return -1;
  return bMs.compareTo(aMs);
}

class DiagnosticVm {
  const DiagnosticVm({
    required this.title,
    required this.summary,
    required this.technicalValue,
    required this.status,
    this.titleKey = '',
    this.summaryKey = '',
    this.technicalValueKey = '',
    this.summaryAr = '',
  });

  final String title;
  final String summary;
  final String technicalValue;
  final String status;

  /// The summary in Arabic, when the host wrote the line in both languages itself.
  ///
  /// The identity-check sentence is composed in Kotlin, in both languages, because it is the engine's
  /// own explanation and a second rendering in Dart is how two copies of one sentence drift apart. The
  /// row picks this when the reader's language is Arabic; empty means there is no Arabic to pick.
  final String summaryAr;

  /// Keys for the three lines above, or '' where the line is not this build's sentence. The row words the key in the
  /// language on screen (host_message_words.dart) and falls back to the text as sent.
  final String titleKey;
  final String summaryKey;
  final String technicalValueKey;
}

class PrinterDetailsVm {
  const PrinterDetailsVm({
    required this.printer,
    required this.summaryRows,
    required this.capabilities,
    required this.trays,
    required this.consumables,
    required this.diagnostics,
    required this.history,
    required this.networkRows,
  });

  final PrinterSummaryVm printer;
  final List<DiagnosticVm> summaryRows;
  final List<DiagnosticVm> capabilities;
  final List<DiagnosticVm> trays;
  final List<DiagnosticVm> consumables;
  final List<DiagnosticVm> diagnostics;
  final List<JobVm> history;
  final List<DiagnosticVm> networkRows;
}

class OptionItemVm {
  const OptionItemVm({
    required this.id,
    required this.label,
  });

  final String id;
  final String label;

  factory OptionItemVm.fromMap(Map<dynamic, dynamic> map) => OptionItemVm(
        id: map['id']?.toString() ?? '',
        label: map['label']?.toString() ?? '',
      );
}

/// Row 8.14: what the reader read off the document itself, exactly as the host reports it in the
/// preview payload's `documentFacts`.
///
/// Every field here is nullable because null is the reader saying "I could not tell". It is never
/// false, never 0 and never an empty list standing in for an answer.
class DocumentFactsVm {
  const DocumentFactsVm({
    required this.readable,
    this.kind,
    this.totalPages,
    this.pageSizes,
    this.pageSizesIncludeUnknown,
    this.colourNeed,
    this.duplexRelevant,
    this.blankPages,
    this.notes = const <String>[],
  });

  /// False when no read happened or it failed. Every other field is then null.
  final bool readable;
  final String? kind;
  final int? totalPages;

  /// Standard size names the pages matched, without the unknown marker; null when none were read.
  final List<String>? pageSizes;

  /// True when at least one page matched no standard size; null when no sizes were read.
  final bool? pageSizesIncludeUnknown;

  /// True when a sampled page carries colour, false when the sampled pages carry none, null when
  /// colour was not sampled. The reader errs toward true, so a false here is a real measurement.
  final bool? colourNeed;

  /// True when the document has more than one page, false when it has exactly one, null when the
  /// page count is unknown.
  final bool? duplexRelevant;

  /// How many pages carry no ink, when the reader looked at every page and every render succeeded.
  /// Null otherwise: a count from a partial scan would understate the document. 0 is a real answer.
  final int? blankPages;

  /// The reader's own notes about what it could not do; empty when it had nothing to say.
  final List<String> notes;

  factory DocumentFactsVm.fromMap(Map<dynamic, dynamic> map) => DocumentFactsVm(
        readable: map['readable'] == true,
        kind: map['kind']?.toString(),
        totalPages: (map['totalPages'] as num?)?.toInt(),
        pageSizes: map['pageSizes'] is List
            ? (map['pageSizes'] as List).map((e) => e.toString()).toList(growable: false)
            : null,
        pageSizesIncludeUnknown:
            map['pageSizesIncludeUnknown'] is bool ? map['pageSizesIncludeUnknown'] as bool : null,
        colourNeed: map['colourNeed'] is bool ? map['colourNeed'] as bool : null,
        duplexRelevant: map['duplexRelevant'] is bool ? map['duplexRelevant'] as bool : null,
        blankPages: (map['blankPages'] as num?)?.toInt(),
        notes: map['notes'] is List
            ? (map['notes'] as List).map((e) => e.toString()).toList(growable: false)
            : const <String>[],
      );
}

class PreviewStateVm {
  const PreviewStateVm({
    required this.hasSource,
    required this.previewKind,
    required this.fileName,
    required this.mimeType,
    required this.sizeBytes,
    required this.pageSelectionSupported,
    required this.totalPages,
    required this.selectedPages,
    required this.pageRange,
    required this.canSubmit,
    required this.previewAvailable,
    required this.userMessage,
    this.userMessageKey = '',
    this.formatNote = '',
    required this.technicalMessage,
    this.error,
    this.rotationDegrees = 0,
    this.rotationSupported = false,
    this.known = false,
    this.documentFacts,
    this.sourceId = '',
  });

  /// False until the core has actually answered about the document. A screen must not read
  /// [hasSource] as a fact before this is true: an unreachable host would otherwise render
  /// "no document selected" for a question the app never asked.
  final bool known;

  final bool hasSource;
  final String previewKind;
  final String fileName;
  final String mimeType;
  final int sizeBytes;
  final bool pageSelectionSupported;
  final int totalPages;
  final List<int> selectedPages;
  final String pageRange;
  final bool canSubmit;
  final bool previewAvailable;
  final String userMessage;

  /// The key for the sentence this preview should show, or '' when the message is the host's own words.
  /// The screen words the key (host_message_words.dart); an unknown key falls back to [userMessage].
  final String userMessageKey;

  /// The host's own limitation sentence for this file's format, worded on screen by documentNoteText and left
  /// unrendered when this build has no words for it. It used to be sent and never parsed.
  final String formatNote;
  final String technicalMessage;
  final String? error;

  /// Spec 9.1: the rotation the preview shows, clockwise in degrees (0/90/180/270).
  /// It is the job's rotation too, not a display-only turn: the core keeps it on the
  /// print-source session and sends it with the plan.
  final int rotationDegrees;

  /// True when this source can carry a rotation all the way to the paper (a PDF). An
  /// image or another format is refused at send time, so no control is offered for it.
  final bool rotationSupported;

  /// Row 8.14: what the reader read off the document. Null means the host has not answered about
  /// this source, which is not the same as "the document has no facts".
  final DocumentFactsVm? documentFacts;

  /// Rows 44.1/44.2: how the host refers to this source, already sent with the preview and until now
  /// dropped here. The thermal file route hands it back rather than a path or a URI: the host resolves
  /// it to the session and the session to its bytes, so a screen never learns what a content:// is.
  final String sourceId;

  factory PreviewStateVm.fromMap(Map<dynamic, dynamic> map) => PreviewStateVm(
        known: true,
        sourceId: map['sourceId']?.toString() ?? '',
        hasSource: map['hasSource'] == true,
        previewKind: map['previewKind']?.toString() ?? 'none',
        fileName: map['fileName']?.toString() ?? '',
        mimeType: map['mimeType']?.toString() ?? '',
        sizeBytes: (map['sizeBytes'] as num?)?.toInt() ?? -1,
        pageSelectionSupported: map['pageSelectionSupported'] == true,
        totalPages: (map['totalPages'] as num?)?.toInt() ?? 0,
        selectedPages: ((map['selectedPages'] as List?) ?? const [])
            .map((e) => (e as num).toInt())
            .toList(growable: false),
        pageRange: map['pageRange']?.toString() ?? 'All',
        canSubmit: map['canSubmit'] == true,
        previewAvailable: map['previewAvailable'] == true,
        userMessage: map['userMessage']?.toString() ?? '',
        userMessageKey: map['userMessageKey']?.toString() ?? '',
        formatNote: map['formatNote']?.toString() ?? '',
        technicalMessage: map['technicalMessage']?.toString() ?? '',
        error: map['error']?.toString(),
        rotationDegrees: (map['rotationDegrees'] as num?)?.toInt() ?? 0,
        rotationSupported: map['rotationSupported'] == true,
        documentFacts: map['documentFacts'] is Map
            ? DocumentFactsVm.fromMap(map['documentFacts'] as Map)
            : null,
      );
}

class PrintSetupVm {
  const PrintSetupVm({
    required this.fileName,
    required this.mimeType,
    required this.pageCount,
    required this.pageRange,
    required this.selectedPages,
    required this.supportsPageSelection,
    required this.protocolOptions,
    required this.paperSizes,
    required this.colorModes,
    required this.duplexModes,
    required this.qualities,
    required this.inputTrays,
    required this.orientations,
    required this.mediaTypes,
    /// 34.11: the finishings this printer reported, as the sheet offers them. Empty means it
    /// reported none, and the setup step then shows no finishing control at all.
    this.finishings = const <OptionItemVm>[],
    /// 34.26.b: the output orders this printer reported (PWG 5100.1 page-delivery-supported), in the
    /// app's own order. Empty means its connection cannot express output order - IPP can, RAW, LPD and
    /// PJL cannot - and the setup step says that in words rather than offering a choice that does nothing.
    this.pageDeliveryOptions = const <OptionItemVm>[],
    this.scalingModes = const <String>[],
    this.pagesPerSheetModes = const <int>[],
    this.pagesPerSheetAvailability = '',
    this.copiesMin,
    this.copiesMax,
    /// 6.27: what the printer said about collation - true when it listed the collated keyword,
    /// false when it listed the attribute without it, null when it never reported the attribute at
    /// all. Null and false both mean the copies will not come out collated on this printer, and the
    /// setup screen says so; they are kept apart here because they are different facts about the
    /// device, the same way every other unreported capability is kept apart from a reported no.
    this.collationSupported,
    required this.support,
    required this.defaults,
    required this.warnings,
    required this.canSubmit,
    required this.catalogMatchType,
    required this.catalogDisplayLabel,
    required this.catalogImageAssetKey,
    required this.catalogImageUrl,
    required this.capabilityTruth,
    required this.capabilitySource,
  });

  final String fileName;
  final String mimeType;
  final int pageCount;
  final String pageRange;
  final List<int> selectedPages;
  final bool supportsPageSelection;
  final List<OptionItemVm> protocolOptions;
  final List<OptionItemVm> paperSizes;
  final List<OptionItemVm> colorModes;
  final List<OptionItemVm> duplexModes;
  final List<OptionItemVm> qualities;
  final List<OptionItemVm> inputTrays;
  final List<OptionItemVm> orientations;
  final List<OptionItemVm> mediaTypes;
  /// 34.11: the finishings this printer reported ("staple", "punch", ...). Empty is a printer that
  /// reported none, never "no finishing allowed".
  final List<OptionItemVm> finishings;
  /// 34.26.b: what the printer reported for output order. Empty is a fact about the device, not a refusal
  /// the app invented, and it is shown as such.
  final List<OptionItemVm> pageDeliveryOptions;
  /// 6.20: the scaling modes this printer reported, in the engine's own vocabulary ("fit",
  /// "actual"). Empty means it reported none - the setup step then offers no picker at all.
  final List<String> scalingModes;
  /// 6.19: the pages-per-sheet values this printer advertised, exactly as it advertised them.
  /// Empty means it said nothing, and then the setup step shows no control at all rather than a
  /// dropdown holding one "not supported" entry.
  final List<int> pagesPerSheetModes;
  /// 6.19: the host's word for why the list is what it is ("AVAILABLE", "UNSUPPORTED", ...).
  /// Recorded so the screen can tell "said nothing" apart from "said it cannot".
  final String pagesPerSheetAvailability;
  /// 6.34: the copies range the printer itself reported, when it reported one. Null means it said
  /// nothing about that end of the range, and null refuses nothing - the app's own 1..999 stands.
  final int? copiesMin;
  final int? copiesMax;
  final Map<String, String> support;

  /// 6.27: the printer's collation answer, or null when it never listed the attribute. Never a
  /// default: absence is shown as not reported and is never replaced with a yes.
  final bool? collationSupported;
  final Map<String, dynamic> defaults;
  final List<String> warnings;
  final bool canSubmit;
  final String catalogMatchType;
  final String catalogDisplayLabel;
  final String catalogImageAssetKey;
  final String catalogImageUrl;
  final String capabilityTruth;
  final String capabilitySource;

  factory PrintSetupVm.fromMap(Map<dynamic, dynamic> map) {
    List<OptionItemVm> optionList(dynamic raw) {
      return ((raw as List?) ?? const [])
          .map((e) => OptionItemVm.fromMap(e as Map))
          .toList(growable: false);
    }

    final supportRaw = (map['support'] as Map?)?.cast<dynamic, dynamic>() ?? const {};
    final defaultsRaw = (map['defaults'] as Map?)?.cast<dynamic, dynamic>() ?? const {};
    final catalogRaw = (map['catalog'] as Map?)?.cast<dynamic, dynamic>() ?? const {};
    return PrintSetupVm(
      fileName: map['fileName']?.toString() ?? '',
      mimeType: map['mimeType']?.toString() ?? '',
      pageCount: (map['pageCount'] as num?)?.toInt() ?? 0,
      pageRange: map['pageRange']?.toString() ?? 'All',
      selectedPages: ((map['selectedPages'] as List?) ?? const [])
          .map((e) => (e as num).toInt())
          .toList(growable: false),
      supportsPageSelection: map['supportsPageSelection'] == true,
      protocolOptions: optionList(map['protocolOptions']),
      paperSizes: optionList(map['paperSizes']),
      colorModes: optionList(map['colorModes']),
      duplexModes: optionList(map['duplexModes']),
      pageDeliveryOptions: optionList(map['pageDeliveryOptions']),
      qualities: optionList(map['qualities']),
      inputTrays: optionList(map['inputTrays']),
      orientations: optionList(map['orientations']),
      mediaTypes: optionList(map['mediaTypes']),
      finishings: optionList(map['finishings']),
      scalingModes: ((map['scalingModes'] as List?) ?? const [])
          .map((e) => e.toString())
          .where((e) => e.isNotEmpty)
          .toList(growable: false),
      // A value that is not a positive whole number is not an n-up the printer can have meant,
      // so it is dropped rather than guessed at.
      pagesPerSheetModes: ((map['pagesPerSheetModes'] as List?) ?? const [])
          .map((e) => e is num ? e.toInt() : int.tryParse(e.toString()))
          .whereType<int>()
          .where((e) => e > 0)
          .toList(growable: false),
      pagesPerSheetAvailability: map['pagesPerSheetAvailability']?.toString() ?? '',
      // 6.34: a bound that is not a positive whole number is not a copies bound the printer can
      // have meant, so it is dropped rather than guessed at.
      copiesMin: _copiesBound(map['copiesMin']),
      copiesMax: _copiesBound(map['copiesMax']),
      support: supportRaw.map((key, value) => MapEntry(key.toString(), value.toString())),
      collationSupported: map['collationSupported'] == null ? null : map['collationSupported'] == true,
      defaults: defaultsRaw.map((key, value) => MapEntry(key.toString(), value)),
      warnings: ((map['warnings'] as List?) ?? const [])
          .map((e) => e.toString())
          .toList(growable: false),
      canSubmit: map['canSubmit'] == true,
      // A payload with no match type is not the generic fallback: nothing said this row matched anything.
      catalogMatchType: catalogRaw['matchType']?.toString() ?? 'unresolved',
      catalogDisplayLabel: catalogRaw['displayLabel']?.toString() ?? 'Printer',
      catalogImageAssetKey: catalogRaw['imageAssetKey']?.toString() ?? 'generic',
      catalogImageUrl: catalogRaw['imageUrl']?.toString() ?? '',
      capabilityTruth: map['capabilityTruth']?.toString() ?? 'UNKNOWN',
      capabilitySource: map['capabilitySource']?.toString() ?? '',
    );
  }
}

/// Local web service state. Native payloads (BRIDGE_CONTRACT_V2.md §1 M6)
/// carry `{enabled, running, url, port}`; the pairing/client fields come from
/// the web backend state endpoint. [port] is null when the host predates the
/// field — never guessed from the URL.
class WebServiceVm {
  const WebServiceVm({
    required this.running,
    required this.url,
    required this.pairingRequired,
    required this.connectedClients,
    required this.lastInboundFile,
    this.enabled = true,
    this.port,
  });

  final bool running;
  final String url;
  final bool pairingRequired;
  final int connectedClients;
  final String lastInboundFile;
  /// User-facing toggle (backend `localWebServiceEnabled` setting).
  final bool enabled;
  /// Listening port as reported by the backend; null = not reported.
  final int? port;

  factory WebServiceVm.fromMap(Map<dynamic, dynamic> map) => WebServiceVm(
        enabled: map['enabled'] != false,
        running: map['running'] == true,
        url: map['url']?.toString() ?? '',
        port: (map['port'] as num?)?.toInt(),
        pairingRequired: map['pairingRequired'] == true,
        connectedClients: (map['connectedClients'] as num?)?.toInt() ?? 0,
        lastInboundFile: map['lastInboundFile']?.toString() ?? '',
      );
}

/// A host switch that may not have been sent at all. Absent (or a value of the wrong type) is
/// null, meaning "not reported" - never an assumed on or off. [previous] keeps the last value the
/// host did report, so a later snapshot that omits the key cannot flip a switch the user saw.
bool? _hostSwitch(Map<dynamic, dynamic> map, String key, bool? previous) {
  final raw = map[key];
  return raw is bool ? raw : previous;
}

class AppSettingsVm {
  const AppSettingsVm({
    required this.themeMode,
    required this.simpleMode,
    required this.languageCode,
    required this.discoveryProfile,
    required this.preferredProtocol,
    required this.aiProvider,
    this.aiEnabled = false,
    this.webService,
    this.ippJobPollingEnabled,
    this.eventNotificationsEnabled,
    this.ippAllowSelfSignedTls = false,
    this.snmpEnabled = false,
    this.snmpCommunity = 'public',
    this.lanDiscoveryEnabled,
    this.mdnsEnabled,
    this.wifiDirectEnabled,
    this.bluetoothDiscoveryEnabled,
    this.nfcDiscoveryEnabled,
    this.usbDiscoveryEnabled,
    this.vendorFallbackEnabled,
    this.previewBeforePrint = true,
    this.suggestionsEnabled,
    this.useLastSettings = true,
    this.saveRecentFiles,
    this.privacyLogEnabled,
    this.securityLockEnabled = false,
    this.foregroundFriendlyTasks,
    this.quickTextTemplate = 'اختبار طباعة TolbaPrint',
    this.costCurrency = '',
    this.paperCostPerSheet = 0,
    this.pageCost = 0,
    this.colorSurchargePerPage = 0,
    this.tonerCostPerPercent = 0,
    this.costEstimationEnabled,
    this.paperCostByType = const {},
    this.jobRetentionDays,
    this.defaultSubnet,
    this.scanStart,
    this.scanEnd,
    this.scanTimeoutMs,
    this.advancedWebFingerprint,
    this.localWebServicePort,
    this.localWebServicePairingRequired,
  });

  final ThemeMode themeMode;
  final bool simpleMode;
  final String languageCode;
  final String discoveryProfile;
  final String preferredProtocol;
  final String aiProvider;

  /// The user's AI on/off switch. Off by default: nothing leaves the device
  /// until they turn it on, add a key and accept the consent screen.
  final bool aiEnabled;
  /// Hydrated from `settings.webService` (BRIDGE_CONTRACT_V2.md §1 M6) in both
  /// native and bootstrap payloads. Null when the host predates the key.
  final WebServiceVm? webService;
  /// Same rule as the discovery switches below: null when the host did not report the key at
  /// all, which is neither on nor off.
  final bool? ippJobPollingEnabled;
  final bool? eventNotificationsEnabled;
  final bool ippAllowSelfSignedTls;
  final bool snmpEnabled;
  final String snmpCommunity;
  /// The ten switches below are tri-state: true, false, or null for "the host did not report this
  /// setting at all" - an older build, or a snapshot that omits it. Null is never turned into an on
  /// or an off the user did not choose; the settings screen says it was not reported.
  final bool? lanDiscoveryEnabled;
  final bool? mdnsEnabled;
  /// Optional discovery channels (rescue fix: were invisible to the UI and
  /// disabled in the core by default — the app silently never scanned them).
  final bool? wifiDirectEnabled;
  final bool? bluetoothDiscoveryEnabled;
  final bool? nfcDiscoveryEnabled;
  final bool? usbDiscoveryEnabled;
  final bool? vendorFallbackEnabled;

  /// Spec 1103 and 524: the full path is document, preview, page selection, settings, send. When
  /// this is off the preview stop is skipped and the path goes from the document straight to the
  /// settings. The share card's own Print is not affected: 50.3 and 50.7 make that card the ask for
  /// the share path, in two steps.
  final bool previewBeforePrint;

  /// Row 42: whether the app may show its own suggestions. Off means the queue
  /// panel says nothing about moving a job, and the choice is the host's.
  final bool? suggestionsEnabled;
  final bool useLastSettings;
  final bool? saveRecentFiles;
  final bool? privacyLogEnabled;
  final bool securityLockEnabled;
  final bool? foregroundFriendlyTasks;
  final String quickTextTemplate;
  final String costCurrency;
  final double paperCostPerSheet;
  final double pageCost;
  final double colorSurchargePerPage;
  final double tonerCostPerPercent;

  /// Row 18.1: the user's switch for the cost estimate. Null means they never
  /// chose, which keeps the pre-switch rule: an estimate only when a price is
  /// configured. False is an explicit off and wins over any price.
  final bool? costEstimationEnabled;

  /// Row 18.1: price per sheet by paper type, keyed as the printer names it.
  final Map<String, double> paperCostByType;

  /// Whether the estimate is on, the same rule the host applies: an explicit
  /// choice wins, and no choice follows whether any price is configured.
  bool get costEstimationOn =>
      costEstimationEnabled ??
      (paperCostPerSheet > 0 ||
          pageCost > 0 ||
          colorSurchargePerPage > 0 ||
          tonerCostPerPercent > 0 ||
          paperCostByType.isNotEmpty);

  /// Row 20.2: 7/30/90/365, and 0 means keep forever. Null means the host did
  /// not report it, which is NOT the same as 0 - one is "no answer", the other
  /// is a choice that stops pruning.
  final int? jobRetentionDays;

  /// Row 20.2 network scan settings, as the host reported them. Null means the
  /// host did not report the value; it is never replaced with a default here.
  final String? defaultSubnet;
  final int? scanStart;
  final int? scanEnd;
  final int? scanTimeoutMs;

  /// Host settings the Compose screen offered and this one did not. Null means the host did not report
  /// the key (an older build), which is not the same as off: the control then says so and stays locked.
  final bool? advancedWebFingerprint;
  final int? localWebServicePort;
  final bool? localWebServicePairingRequired;


/// [previous] carries the last in-memory settings so an absent
  /// `languageCode`/`webService` key NEVER resets them: a stored language keeps winning, whatever
  /// the phone says later. With no previous value the code stays empty, and app.dart's
  /// resolveAppLocale takes the phone's language, falling back to Arabic last.
  factory AppSettingsVm.fromMap(Map<dynamic, dynamic> map, {AppSettingsVm? previous}) {
    final languageRaw = map['languageCode']?.toString() ?? '';
    final webRaw = map['webService'];
    return AppSettingsVm(
      themeMode: themeModeFromStoredSettings(map),
      // The host's own switch, read like its neighbours. Hardcoded true here meant every launch
      // started simple whatever the person had chosen, and the Advanced card - scaling, fit to page,
      // actual size, protocol, media type - was never built at all, so a capability the printer
      // reported could not be reached on a fresh install. True stays as the default for a host that
      // has never stored a value, and a stored value always wins.
      simpleMode: _hostSwitch(map, 'simpleMode', previous?.simpleMode) ?? true,
      // Nothing stored stays nothing stored: an empty code lets app.dart take the phone's own
      // language and fall back to Arabic only when the app does not speak it. Filling in 'ar' here
      // made the last resort into a default, and an English phone drew Arabic until the host
      // answered.
      languageCode: languageRaw.isNotEmpty
          ? languageRaw
          : (previous?.languageCode ?? ''),
      discoveryProfile: 'balanced',
      preferredProtocol: 'auto',
      aiProvider: map['aiProviderId']?.toString() ?? '',
      aiEnabled: map['aiEnabled'] == true,
      webService: webRaw is Map
          ? WebServiceVm.fromMap(webRaw)
          : previous?.webService,
      eventNotificationsEnabled: _hostSwitch(map, 'eventNotificationsEnabled', previous?.eventNotificationsEnabled),
      ippJobPollingEnabled: _hostSwitch(map, 'ippJobPollingEnabled', previous?.ippJobPollingEnabled),
      ippAllowSelfSignedTls: map['ippAllowSelfSignedTls'] == true,
      snmpEnabled: map['snmpEnabled'] == true,
      snmpCommunity: map['snmpCommunity']?.toString().isNotEmpty == true
          ? map['snmpCommunity'].toString()
          : 'public',
      lanDiscoveryEnabled: _hostSwitch(map, 'lanDiscoveryEnabled', previous?.lanDiscoveryEnabled),
      mdnsEnabled: _hostSwitch(map, 'mdnsEnabled', previous?.mdnsEnabled),
      wifiDirectEnabled: _hostSwitch(map, 'wifiDirectEnabled', previous?.wifiDirectEnabled),
      bluetoothDiscoveryEnabled: _hostSwitch(map, 'bluetoothDiscoveryEnabled', previous?.bluetoothDiscoveryEnabled),
      nfcDiscoveryEnabled: _hostSwitch(map, 'nfcDiscoveryEnabled', previous?.nfcDiscoveryEnabled),
      usbDiscoveryEnabled: _hostSwitch(map, 'usbDiscoveryEnabled', previous?.usbDiscoveryEnabled),
      vendorFallbackEnabled: _hostSwitch(map, 'vendorFallbackEnabled', previous?.vendorFallbackEnabled),
      previewBeforePrint: map['previewBeforePrint'] != false,
      suggestionsEnabled: _hostSwitch(map, 'suggestionsEnabled', previous?.suggestionsEnabled),
      useLastSettings: map['useLastSettings'] != false,
      saveRecentFiles: _hostSwitch(map, 'saveRecentFiles', previous?.saveRecentFiles),
      privacyLogEnabled: _hostSwitch(map, 'privacyLogEnabled', previous?.privacyLogEnabled),
      securityLockEnabled: map['securityLockEnabled'] == true,
      foregroundFriendlyTasks: _hostSwitch(map, 'foregroundFriendlyTasks', previous?.foregroundFriendlyTasks),
      quickTextTemplate: map['quickTextTemplate']?.toString() ?? 'اختبار طباعة TolbaPrint',
      costCurrency: map['costCurrency']?.toString() ?? '',
      paperCostPerSheet: (map['paperCostPerSheet'] as num?)?.toDouble() ?? 0,
      pageCost: (map['pageCost'] as num?)?.toDouble() ?? 0,
      colorSurchargePerPage: (map['colorSurchargePerPage'] as num?)?.toDouble() ?? 0,
      tonerCostPerPercent: (map['tonerCostPerPercent'] as num?)?.toDouble() ?? 0,
      costEstimationEnabled: map['costEstimationEnabled'] is bool
          ? map['costEstimationEnabled'] as bool
          : null,
      paperCostByType: parsePaperCostByType(map['paperCostByType']),
      jobRetentionDays: map['jobRetentionDays'] is num
          ? (map['jobRetentionDays'] as num).toInt()
          : previous?.jobRetentionDays,
      defaultSubnet: map['defaultSubnet'] is String && (map['defaultSubnet'] as String).trim().isNotEmpty
          ? (map['defaultSubnet'] as String).trim()
          : previous?.defaultSubnet,
      scanStart: map['scanStart'] is num ? (map['scanStart'] as num).toInt() : previous?.scanStart,
      scanEnd: map['scanEnd'] is num ? (map['scanEnd'] as num).toInt() : previous?.scanEnd,
      scanTimeoutMs:
          map['timeoutMs'] is num ? (map['timeoutMs'] as num).toInt() : previous?.scanTimeoutMs,
      advancedWebFingerprint: map['advancedWebFingerprint'] is bool
          ? map['advancedWebFingerprint'] as bool
          : previous?.advancedWebFingerprint,
      localWebServicePort: map['localWebServicePort'] is num
          ? (map['localWebServicePort'] as num).toInt()
          : previous?.localWebServicePort,
      localWebServicePairingRequired: map['localWebServicePairingRequired'] is bool
          ? map['localWebServicePairingRequired'] as bool
          : previous?.localWebServicePairingRequired,
    );
  }

  AppSettingsVm copyWith({
    ThemeMode? themeMode,
    bool? simpleMode,
    String? languageCode,
    String? discoveryProfile,
    String? preferredProtocol,
    String? aiProvider,
    bool? aiEnabled,
    WebServiceVm? webService,
    bool? ippJobPollingEnabled,
    bool? eventNotificationsEnabled,
    bool? ippAllowSelfSignedTls,
    bool? snmpEnabled,
    String? snmpCommunity,
    bool? lanDiscoveryEnabled,
    bool? mdnsEnabled,
    bool? wifiDirectEnabled,
    bool? bluetoothDiscoveryEnabled,
    bool? nfcDiscoveryEnabled,
    bool? usbDiscoveryEnabled,
    bool? vendorFallbackEnabled,
    bool? previewBeforePrint,
    bool? suggestionsEnabled,
    bool? useLastSettings,
    bool? saveRecentFiles,
    bool? privacyLogEnabled,
    bool? securityLockEnabled,
    bool? foregroundFriendlyTasks,
    String? quickTextTemplate,
    String? costCurrency,
    double? paperCostPerSheet,
    double? pageCost,
    double? colorSurchargePerPage,
    double? tonerCostPerPercent,
    bool? costEstimationEnabled,
    Map<String, double>? paperCostByType,
    int? jobRetentionDays,
    String? defaultSubnet,
    int? scanStart,
    int? scanEnd,
    int? scanTimeoutMs,
    bool? advancedWebFingerprint,
    int? localWebServicePort,
    bool? localWebServicePairingRequired,
  }) {
    return AppSettingsVm(
      themeMode: themeMode ?? this.themeMode,
      simpleMode: simpleMode ?? this.simpleMode,
      languageCode: languageCode ?? this.languageCode,
      discoveryProfile: discoveryProfile ?? this.discoveryProfile,
      preferredProtocol: preferredProtocol ?? this.preferredProtocol,
      aiProvider: aiProvider ?? this.aiProvider,
      aiEnabled: aiEnabled ?? this.aiEnabled,
      webService: webService ?? this.webService,
      ippJobPollingEnabled: ippJobPollingEnabled ?? this.ippJobPollingEnabled,
      eventNotificationsEnabled: eventNotificationsEnabled ?? this.eventNotificationsEnabled,
      ippAllowSelfSignedTls: ippAllowSelfSignedTls ?? this.ippAllowSelfSignedTls,
      snmpEnabled: snmpEnabled ?? this.snmpEnabled,
      snmpCommunity: snmpCommunity ?? this.snmpCommunity,
      lanDiscoveryEnabled: lanDiscoveryEnabled ?? this.lanDiscoveryEnabled,
      mdnsEnabled: mdnsEnabled ?? this.mdnsEnabled,
      wifiDirectEnabled: wifiDirectEnabled ?? this.wifiDirectEnabled,
      bluetoothDiscoveryEnabled: bluetoothDiscoveryEnabled ?? this.bluetoothDiscoveryEnabled,
      nfcDiscoveryEnabled: nfcDiscoveryEnabled ?? this.nfcDiscoveryEnabled,
      usbDiscoveryEnabled: usbDiscoveryEnabled ?? this.usbDiscoveryEnabled,
      vendorFallbackEnabled: vendorFallbackEnabled ?? this.vendorFallbackEnabled,
      previewBeforePrint: previewBeforePrint ?? this.previewBeforePrint,
      suggestionsEnabled: suggestionsEnabled ?? this.suggestionsEnabled,
      useLastSettings: useLastSettings ?? this.useLastSettings,
      saveRecentFiles: saveRecentFiles ?? this.saveRecentFiles,
      privacyLogEnabled: privacyLogEnabled ?? this.privacyLogEnabled,
      securityLockEnabled: securityLockEnabled ?? this.securityLockEnabled,
      foregroundFriendlyTasks: foregroundFriendlyTasks ?? this.foregroundFriendlyTasks,
      quickTextTemplate: quickTextTemplate ?? this.quickTextTemplate,
      costCurrency: costCurrency ?? this.costCurrency,
      paperCostPerSheet: paperCostPerSheet ?? this.paperCostPerSheet,
      pageCost: pageCost ?? this.pageCost,
      colorSurchargePerPage: colorSurchargePerPage ?? this.colorSurchargePerPage,
      tonerCostPerPercent: tonerCostPerPercent ?? this.tonerCostPerPercent,
      costEstimationEnabled: costEstimationEnabled ?? this.costEstimationEnabled,
      paperCostByType: paperCostByType ?? this.paperCostByType,
      jobRetentionDays: jobRetentionDays ?? this.jobRetentionDays,
      defaultSubnet: defaultSubnet ?? this.defaultSubnet,
      scanStart: scanStart ?? this.scanStart,
      scanEnd: scanEnd ?? this.scanEnd,
      scanTimeoutMs: scanTimeoutMs ?? this.scanTimeoutMs,
      advancedWebFingerprint: advancedWebFingerprint ?? this.advancedWebFingerprint,
      localWebServicePort: localWebServicePort ?? this.localWebServicePort,
      localWebServicePairingRequired:
          localWebServicePairingRequired ?? this.localWebServicePairingRequired,
    );
  }
}

/// One onboarding page. Strings live in the arb files (single source for
/// ar/en) keyed by [id]; [icon] feeds the fallback/secondary uses.
class OnboardingPageVm {
  const OnboardingPageVm({
    required this.id,
    required this.icon,
  });

  final String id; // discover | understand | supplies | settings | jobs
  final IconData icon;
}

/// Exactly five pages per the spec — titles/bodies resolved from
/// AppLocalizations by [OnboardingPageVm.id].
const onboardingPages = [
  OnboardingPageVm(id: 'discover', icon: Icons.radar),
  OnboardingPageVm(id: 'understand', icon: Icons.memory_outlined),
  OnboardingPageVm(id: 'supplies', icon: Icons.water_drop_outlined),
  OnboardingPageVm(id: 'settings', icon: Icons.tune_rounded),
  OnboardingPageVm(id: 'jobs', icon: Icons.local_printshop_outlined),
];

class AiHealthVm {
  const AiHealthVm({
    required this.enabled,
    required this.optedIn,
    required this.providerId,
    required this.hasApiKey,
    required this.healthy,
    required this.available,
    required this.reason,
  });

  final bool enabled;
  final bool optedIn;
  final String providerId;
  final bool hasApiKey;
  final bool healthy;
  final bool available;
  final String reason;

  factory AiHealthVm.fromMap(Map<dynamic, dynamic> map) => AiHealthVm(
        enabled: map['enabled'] == true,
        optedIn: map['optedIn'] == true,
        providerId: map['providerId']?.toString() ?? '',
        hasApiKey: map['hasApiKey'] == true,
        healthy: map['healthy'] == true,
        available: map['available'] == true,
        reason: map['reason']?.toString() ?? '',
      );
}

class AiFactVm {
  const AiFactVm({
    required this.key,
    required this.value,
    required this.classification,
    required this.source,
  });

  final String key;
  final String value;
  final String classification;
  final String source;

  factory AiFactVm.fromMap(Map<dynamic, dynamic> map) => AiFactVm(
        key: map['key']?.toString() ?? '',
        value: map['value']?.toString() ?? '',
        classification: map['classification']?.toString() ?? 'UNKNOWN',
        source: map['source']?.toString() ?? '',
      );
}

class AiExplanationVm {
  const AiExplanationVm({
    required this.summary,
    required this.confirmedFacts,
    required this.inferredPossibilities,
    required this.unknowns,
    required this.recommendations,
    required this.caution,
    required this.providerId,
    required this.latencyMs,
  });

  final String summary;
  final List<AiFactVm> confirmedFacts;
  final List<AiFactVm> inferredPossibilities;
  final List<String> unknowns;
  final List<String> recommendations;
  final String caution;
  final String providerId;
  final int latencyMs;

  factory AiExplanationVm.fromMap(Map<dynamic, dynamic> map) => AiExplanationVm(
        summary: map['summary']?.toString() ?? '',
        confirmedFacts: _factListFrom(map['confirmedFacts']),
        inferredPossibilities: _factListFrom(map['inferredPossibilities']),
        unknowns: _stringListFrom(map['unknowns']),
        recommendations: _stringListFrom(map['recommendations']),
        caution: map['caution']?.toString() ?? '',
        providerId: map['providerId']?.toString() ?? '',
        latencyMs: _aiLatencyMs(map['latencyMs']),
      );

  /// Defensive fact-list parse: a non-List payload (malformed provider output
  /// — a Map, a bare string, null) and null entries collapse to an empty list
  /// instead of a thrown cast.
  static List<AiFactVm> _factListFrom(Object? raw) {
    if (raw is! List) return const [];
    return raw.whereType<Map>().map(AiFactVm.fromMap).toList(growable: false);
  }

  /// Defensive string-list parse: skips null entries, stringifies the rest,
  /// never throws on wrong container types.
  static List<String> _stringListFrom(Object? raw) {
    if (raw is! List) return const [];
    return raw
        .where((e) => e != null)
        .map((e) => e.toString())
        .toList(growable: false);
  }
}

class AiChatReplyVm {
  const AiChatReplyVm({
    required this.answer,
    required this.providerId,
    required this.traceId,
    required this.latencyMs,
  });

  final String answer;
  final String providerId;
  final String traceId;
  final int latencyMs;

  factory AiChatReplyVm.fromMap(Map<dynamic, dynamic> map) => AiChatReplyVm(
        answer: map['answer']?.toString() ?? '',
        providerId: map['providerId']?.toString() ?? '',
        traceId: map['traceId']?.toString() ?? '',
        latencyMs: _aiLatencyMs(map['latencyMs']),
      );
}

/// Tolerant latency parse (same idiom as PviComponentLiveVm._levelFrom):
/// accepts num or a numeric string, defaults to 0 for null/wrong types —
/// a malformed AI payload must never throw in the parser.
int _aiLatencyMs(Object? raw) =>
    raw is num ? raw.toInt() : (int.tryParse('$raw') ?? 0);

// ---------------------------------------------------------------------------
// Structured results for the V2 bridge methods (BRIDGE_CONTRACT_V2.md §2).
// Every result is honest about three failure layers:
//  * [available] == false → the installed host predates the method
//    (MissingPluginException); the UI shows the "update the app" path.
//  * [available] && !ok → the backend answered ok:false with a stable
//    English [error] code (e.g. "PRINTER_NOT_FOUND").
//  * PlatformException maps onto available:true / ok:false with the
//    platform code in [error] and the human text in [message].
// ---------------------------------------------------------------------------

/// Minimal result for methods whose payload is only `{ok}`:
/// deletePrinter, setDefaultPrinter, deleteJob, saveAiApiKey,
/// clearAiApiKey, stopDiscovery.
class BridgeOpResult {
  const BridgeOpResult({
    required this.available,
    required this.ok,
    this.error = '',
    this.message = '',
  });

  final bool available;
  final bool ok;
  final String error;
  final String message;

  factory BridgeOpResult.fromMap(Map<dynamic, dynamic>? map) => BridgeOpResult(
        available: true,
        ok: map?['ok'] == true,
        error: map?['error']?.toString() ?? '',
        message: map?['message']?.toString() ?? '',
      );
}

/// `{ok, printer}` — saveManualPrinter, rescanPrinter.
class PrinterMutationResult {
  const PrinterMutationResult({
    required this.available,
    required this.ok,
    this.error = '',
    this.message = '',
    this.printer,
  });

  final bool available;
  final bool ok;
  final String error;
  final String message;
  final PrinterSummaryVm? printer;

  factory PrinterMutationResult.fromMap(Map<dynamic, dynamic>? map) =>
      PrinterMutationResult(
        available: true,
        ok: map?['ok'] == true,
        error: map?['error']?.toString() ?? '',
        message: map?['message']?.toString() ?? '',
        printer: map?['printer'] is Map
            ? PrinterSummaryVm.fromMap(map!['printer'])
            : null,
      );
}

/// `{ok, isFavorite}` — toggleFavorite.
class ToggleFavoriteResult {
  const ToggleFavoriteResult({
    required this.available,
    required this.ok,
    this.error = '',
    this.message = '',
    this.isFavorite = false,
  });

  final bool available;
  final bool ok;
  final String error;
  final String message;
  final bool isFavorite;

  factory ToggleFavoriteResult.fromMap(Map<dynamic, dynamic>? map) =>
      ToggleFavoriteResult(
        available: true,
        ok: map?['ok'] == true,
        error: map?['error']?.toString() ?? '',
        message: map?['message']?.toString() ?? '',
        isFavorite: map?['isFavorite'] == true,
      );
}

/// `{ok, jobId?, message}` — printTestPage.
class TestPageResult {
  const TestPageResult({
    required this.available,
    required this.ok,
    this.error = '',
    this.message = '',
    this.jobId,
  });

  final bool available;
  final bool ok;
  final String error;
  final String message;
  final String? jobId;

  factory TestPageResult.fromMap(Map<dynamic, dynamic>? map) => TestPageResult(
        available: true,
        ok: map?['ok'] == true,
        error: map?['error']?.toString() ?? '',
        message: map?['message']?.toString() ?? '',
        jobId: map?['jobId']?.toString(),
      );
}

// ---------------------------------------------------------------------------
// Branded Test Page (TolbaPrint Intelligent Printer Test & Diagnostic Report).
// Additive V2-style VMs for generateTestPagePreview / printBrandedTestPage.
// `bytes` is the PdfRenderer-rasterized page-1 PNG from the native side.
// `imageSource` ∈ official|trusted|user|representative|device|none — displayed as-is.
// ---------------------------------------------------------------------------

/// `generateTestPagePreview` → `{ok, bytes, pageCount, filePath, printerName,
/// isColor, imageSource, variant}`.
class TestPagePreviewVm {
  const TestPagePreviewVm({
    required this.available,
    required this.ok,
    this.error = '',
    this.message = '',
    this.bytes,
    this.pageCount = 0,
    this.filePath = '',
    this.printerName = '',
    this.isColor = false,
    this.imageSource = 'none',
    this.variant = 'full',
  });

  final bool available;
  final bool ok;
  final String error;
  final String message;
  final Uint8List? bytes;
  final int pageCount;
  final String filePath;
  final String printerName;

  /// Native render decision: false ⇒ the screen shows the grayscale-filtered
  /// preview so preview == print for mono printers / unconfirmed color.
  final bool isColor;
  final String imageSource;
  final String variant;

  factory TestPagePreviewVm.fromMap(Map<dynamic, dynamic>? map) =>
      TestPagePreviewVm(
        available: true,
        ok: map?['ok'] == true,
        error: map?['error']?.toString() ?? '',
        message: map?['message']?.toString() ?? '',
        bytes: map?['bytes'] is Uint8List
            ? map!['bytes'] as Uint8List
            : (map?['bytes'] is List
                ? Uint8List.fromList(
                    (map!['bytes'] as List).whereType<int>().toList())
                : null),
        pageCount: (map?['pageCount'] as num?)?.toInt() ?? 0,
        filePath: map?['filePath']?.toString() ?? '',
        printerName: map?['printerName']?.toString() ?? '',
        isColor: map?['isColor'] == true,
        imageSource: map?['imageSource']?.toString() ?? 'none',
        variant: map?['variant']?.toString() ?? 'full',
      );
}

/// `printBrandedTestPage` → `{ok, jobId, requestId, filePath, message}`.
class BrandedTestPageResult {
  const BrandedTestPageResult({
    required this.available,
    required this.ok,
    this.error = '',
    this.message = '',
    this.jobId = '',
    this.requestId = '',
    this.filePath = '',
  });

  final bool available;
  final bool ok;
  final String error;
  final String message;
  final String jobId;
  final String requestId;
  final String filePath;

  factory BrandedTestPageResult.fromMap(Map<dynamic, dynamic>? map) =>
      BrandedTestPageResult(
        available: true,
        ok: map?['ok'] == true,
        error: map?['error']?.toString() ?? '',
        message: map?['message']?.toString() ?? '',
        jobId: map?['jobId']?.toString() ?? '',
        requestId: map?['requestId']?.toString() ?? '',
        filePath: map?['filePath']?.toString() ?? '',
      );
}

/// `{ok, deleted}` — clearJobs.
class ClearJobsResult {
  const ClearJobsResult({
    required this.available,
    required this.ok,
    this.error = '',
    this.message = '',
    this.deleted = 0,
  });

  final bool available;
  final bool ok;
  final String error;
  final String message;
  final int deleted;

  factory ClearJobsResult.fromMap(Map<dynamic, dynamic>? map) =>
      ClearJobsResult(
        available: true,
        ok: map?['ok'] == true,
        error: map?['error']?.toString() ?? '',
        message: map?['message']?.toString() ?? '',
        deleted: (map?['deleted'] as num?)?.toInt() ?? 0,
      );
}

/// exportData → `{ok, path}`; importData → `{ok, importedPrinters,
/// importedJobs?}`. Both share this shape; only the relevant fields are set.
class FileTransferResult {
  const FileTransferResult({
    required this.available,
    required this.ok,
    this.error = '',
    this.message = '',
    this.path = '',
    this.importedPrinters = 0,
    this.importedJobs,
    this.cancelled = false,
  });

  final bool available;
  final bool ok;
  final String error;
  final String message;
  final String path;
  final int importedPrinters;
  final int? importedJobs;

  /// True when the host reports that the user backed out of the file picker.
  /// That is a decision, not a failure: the screen shows nothing at all.
  /// Defaults to false so an older host that cannot send it still reads.
  final bool cancelled;

  factory FileTransferResult.fromMap(Map<dynamic, dynamic>? map) =>
      FileTransferResult(
        available: true,
        ok: map?['ok'] == true,
        error: map?['error']?.toString() ?? '',
        message: map?['message']?.toString() ?? '',
        path: map?['path']?.toString() ?? '',
        importedPrinters: (map?['importedPrinters'] as num?)?.toInt() ?? 0,
        importedJobs: (map?['importedJobs'] as num?)?.toInt(),
        cancelled: map?['cancelled'] == true,
      );
}

/// `{ok, hasKey, maskedPreview?, providerId}` — getAiKeyStatus.
class AiKeyStatusResult {
  const AiKeyStatusResult({
    required this.available,
    required this.ok,
    this.error = '',
    this.message = '',
    this.hasKey = false,
    this.maskedPreview = '',
    this.providerId = '',
    this.keyState = '',
  });

  final bool available;
  final bool ok;
  final String error;
  final String message;
  final bool hasKey;
  final String maskedPreview;
  final String providerId;

  /// PRESENT, ABSENT or UNREADABLE as reported by the host; empty on an older
  /// host that does not send it.
  final String keyState;

  /// The store exists but cannot be opened (restore, Keystore reset). The key
  /// is not usable and the user can only fix it by clearing and typing it again.
  bool get unreadable => keyState.toUpperCase() == 'UNREADABLE';

  factory AiKeyStatusResult.fromMap(Map<dynamic, dynamic>? map) =>
      AiKeyStatusResult(
        available: true,
        ok: map?['ok'] == true,
        error: map?['error']?.toString() ?? '',
        message: map?['message']?.toString() ?? '',
        hasKey: map?['hasKey'] == true,
        maskedPreview: map?['maskedPreview']?.toString() ?? '',
        providerId: map?['providerId']?.toString() ?? '',
        keyState: map?['keyState']?.toString() ?? '',
      );
}

/// `{ok, webService}` — setWebServiceEnabled, getWebServiceState.
class WebServiceOpResult {
  const WebServiceOpResult({
    required this.available,
    required this.ok,
    this.error = '',
    this.message = '',
    this.webService,
  });

  final bool available;
  final bool ok;
  final String error;
  final String message;
  final WebServiceVm? webService;

  factory WebServiceOpResult.fromMap(Map<dynamic, dynamic>? map) =>
      WebServiceOpResult(
        available: true,
        ok: map?['ok'] == true,
        error: map?['error']?.toString() ?? '',
        message: map?['message']?.toString() ?? '',
        webService: map?['webService'] is Map
            ? WebServiceVm.fromMap(map!['webService'])
            : null,
      );
}

/// Row 43.1: the account id and accounting user id a printer usually wants, as the host stores them.
///
/// Neither value is a secret, and neither is the secure-print PIN: spec 43 keeps the PIN per job in
/// memory only. [hasDefaults] is false when the host has nothing saved for this printer, and both
/// strings are then null rather than empty, so "nothing saved" cannot be mistaken for "saved blank".
class PrinterAccountingVm {
  const PrinterAccountingVm({
    required this.printerId,
    required this.hasDefaults,
    this.accountId,
    this.accountingUserId,
  });

  final String printerId;
  final bool hasDefaults;
  final String? accountId;
  final String? accountingUserId;

  factory PrinterAccountingVm.fromMap(Map<dynamic, dynamic> map) => PrinterAccountingVm(
        printerId: map['printerId']?.toString() ?? '',
        hasDefaults: map['hasDefaults'] == true,
        accountId: map['accountId']?.toString(),
        accountingUserId: map['accountingUserId']?.toString(),
      );
}

/// Row 51.87: the hold as one state with a cause, or null when this is not a held job at all.
///
/// The host used to send two booleans - `waitsForRelease` and `secureRefused` - which could disagree, so a
/// caller that checked only the first read a refusal as a wait. There is one field now, and null means the
/// job prints once the send is accepted; that is an absence, not a fourth state.
///
/// Three different facts are kept apart here, and the difference decides whether a secure job may go out:
/// no hold (null - the host described no hold, so an ordinary send is what was asked for), a state this
/// build knows ([waiting], [needsDecision], [refused]), and a value the host sent that this build cannot
/// name ([unrecognized]). The last one is NOT a refusal - the app will not put a refusal in the printer's
/// mouth that the printer did not say (the rule 51.72 set for PIN_UNSTATED) - but it is not "no hold"
/// either: a job the host may have meant to hold must not be sent as an ordinary print.
enum HoldState { waiting, needsDecision, refused, unrecognized }

HoldState? holdStateFrom(Object? value) {
  if (value == null) return null;
  final word = value.toString().trim();
  // No key, or an empty one, is the host describing no hold at all.
  if (word.isEmpty) return null;
  switch (word) {
    case 'waiting':
      return HoldState.waiting;
    case 'needsDecision':
      return HoldState.needsDecision;
    case 'refused':
      return HoldState.refused;
    default:
      return HoldState.unrecognized;
  }
}

/// Row 43.1: what the printer itself declared about held release and job accounting, and what the
/// job would do. [declaredByPrinter] is always true on a host answer: the description is built from
/// the printer's own Get-Printer-Attributes reply, never from what the screen asked for. [missing]
/// lists the fields the job still needs (PIN, ACCOUNT_ID, ACCOUNTING_USER_ID) and is empty when
/// nothing is missing.
class ReleaseDescriptionVm {
  const ReleaseDescriptionVm({
    required this.hold,
    required this.missing,
    required this.message,
    required this.declaredByPrinter,
    this.holdUntil = '',
  });

  /// 51.87: waiting, needs a decision, or refused - with [message] naming the cause. Null when this is not a
  /// held job. Only [HoldState.refused] stops a secure send; the other two are sentences, not gates.
  final HoldState? hold;
  final List<String> missing;
  final String message;
  final bool declaredByPrinter;

  /// Row 43.2: the job-hold-until keyword to send. Empty when the printer never listed
  /// "indefinite", which is the only keyword that means "wait until released".
  final String holdUntil;

  factory ReleaseDescriptionVm.fromMap(Map<dynamic, dynamic> map) => ReleaseDescriptionVm(
        hold: holdStateFrom(map['hold']),
        missing: (map['missing'] as List?)?.map((e) => e.toString()).toList() ?? const <String>[],
        message: map['message']?.toString() ?? '',
        declaredByPrinter: map['declaredByPrinter'] == true,
        holdUntil: map['holdUntil']?.toString() ?? '',
      );
}

/// Row 43.2: one job the printer itself is holding, as its own Get-Jobs answer described it.
class HeldJobRowVm {
  const HeldJobRowVm({
    required this.ippJobId,
    required this.name,
    required this.user,
    required this.holdUntil,
    required this.reasons,
    required this.sizeKOctets,
  });

  final int ippJobId;
  final String name;
  final String user;
  final String holdUntil;
  final List<String> reasons;
  final int sizeKOctets;

  factory HeldJobRowVm.fromMap(Map<dynamic, dynamic> map) => HeldJobRowVm(
        ippJobId: map['ippJobId'] is num ? (map['ippJobId'] as num).toInt() : -1,
        name: map['name']?.toString() ?? '',
        user: map['user']?.toString() ?? '',
        holdUntil: map['holdUntil']?.toString() ?? '',
        reasons: (map['reasons'] as List?)?.map((e) => e.toString()).toList() ?? const <String>[],
        sizeKOctets: map['sizeKOctets'] is num ? (map['sizeKOctets'] as num).toInt() : -1,
      );
}

/// Row 43.2: the four things the held-jobs card may show. An empty [rows] is only ever the
/// printer's own "holding nothing" answer: a failed question and a printer that never said it
/// holds jobs are separate states, so neither can be mistaken for an empty queue.
class HeldJobsVm {
  const HeldJobsVm({
    required this.state,
    required this.declaresRelease,
    required this.passwordSupported,
    required this.reason,
    required this.rows,
  });

  final String state;
  final bool declaresRelease;

  /// The printer said it takes a job password, so a PIN field in the release dialog can be honoured.
  final bool passwordSupported;

  /// The printer's own words when the question failed. Empty in every other state.
  final String reason;
  final List<HeldJobRowVm> rows;

  bool get couldNotAsk => state == 'COULD_NOT_ASK';
  bool get notDeclared => state == 'NOT_DECLARED';
  bool get none => state == 'NONE';

  factory HeldJobsVm.fromMap(Map<dynamic, dynamic> map) => HeldJobsVm(
        state: map['state']?.toString() ?? 'COULD_NOT_ASK',
        declaresRelease: map['declaresRelease'] == true,
        passwordSupported: map['passwordSupported'] == true,
        reason: map['reason']?.toString() ?? '',
        rows: (map['jobs'] as List?)
                ?.whereType<Map>()
                .map((e) => HeldJobRowVm.fromMap(e))
                .toList() ??
            const <HeldJobRowVm>[],
      );
}

/// Row 18.1: the per-type price map as the host sends it. A key with a blank
/// name, a negative price or a non-number is dropped rather than shown as a
/// price the user never set.
Map<String, double> parsePaperCostByType(Object? raw) {
  if (raw is! Map) return const {};
  final out = <String, double>{};
  raw.forEach((k, v) {
    final key = k?.toString().trim() ?? '';
    final price = v is num ? v.toDouble() : double.tryParse(v?.toString() ?? '');
    if (key.isEmpty || price == null || !price.isFinite || price < 0) return;
    out[key] = price;
  });
  return out;
}

/// 6.34: the copies value this setup accepts, given what the printer reported.
///
/// A printer that reported 1-5 must not let the field hold 9 and then refuse the job after the user
/// has chosen everything else. A printer that reported nothing keeps the app's own 1..999: silence
/// is not a refusal. A reported range that is inverted (min above max) collapses to its minimum
/// rather than producing an empty interval, because a range the printer contradicted itself on is
/// not evidence for either bound.
int clampCopies(int value, int? min, int? max) {
  final lo = (min != null && min >= 1) ? min : 1;
  final hiRaw = (max != null && max >= 1) ? max : 999;
  final hi = hiRaw < lo ? lo : hiRaw;
  return value < lo ? lo : (value > hi ? hi : value);
}

/// 6.34: a copies bound as the payload carried it, or null when it carried none. A bound that is
/// not a positive whole number is not a copies bound the printer can have meant.
int? _copiesBound(dynamic raw) {
  final v = raw is num ? raw.toInt() : int.tryParse('${raw ?? ''}');
  if (v == null || v < 1) return null;
  return v;
}

/// Row 50.79: the theme the host stored, read as the choice it is.
///
/// `themeMode` carries the choice itself - 'light', 'dark' or 'system'. A host that predates the third
/// value sends only `darkMode`, and that boolean is then the only evidence of the choice, so it is read
/// rather than guessed. A value this build does not know reads as light, the same fallback the host
/// applies when it stores one.
ThemeMode themeModeFromStoredSettings(Map<dynamic, dynamic> map) {
  final raw = map['themeMode']?.toString().trim().toLowerCase() ?? '';
  if (raw == 'system') return ThemeMode.system;
  if (raw == 'dark') return ThemeMode.dark;
  if (raw == 'light') return ThemeMode.light;
  if (raw.isNotEmpty) return ThemeMode.light;
  return map['darkMode'] == true ? ThemeMode.dark : ThemeMode.light;
}
