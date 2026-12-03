/// Rows 12.2-12.5: one diagnostic test, as the bridge reports it.
///
/// The screen shows only tests the host sent. A test that was not sent is not drawn as passed,
/// and Unknown is never turned into Critical here or on the Kotlin side.
enum DiagnosticTestStatus { healthy, warning, critical, unknown }

DiagnosticTestStatus diagnosticTestStatusFrom(Object? code) {
  switch ('$code'.toLowerCase()) {
    case 'healthy':
    case 'ok':
      return DiagnosticTestStatus.healthy;
    case 'warning':
      return DiagnosticTestStatus.warning;
    case 'critical':
    case 'error':
      return DiagnosticTestStatus.critical;
    default:
      // Anything unrecognised is Unknown, never Critical (row 12.4).
      return DiagnosticTestStatus.unknown;
  }
}

/// Row 12.5: causes that must not be mixed.
enum DiagnosticFault {
  none,
  printerOffline,
  networkUnreachable,
  portClosed,
  protocolUnsupported,
  authFailure,
  printerError,
  statusNotReported,
  notDetermined,
}

DiagnosticFault diagnosticFaultFrom(Object? code) {
  switch ('$code') {
    case 'none':
      return DiagnosticFault.none;
    case 'printer_offline':
      return DiagnosticFault.printerOffline;
    case 'network_unreachable':
      return DiagnosticFault.networkUnreachable;
    case 'port_closed':
      return DiagnosticFault.portClosed;
    case 'protocol_unsupported':
      return DiagnosticFault.protocolUnsupported;
    case 'auth_failure':
      return DiagnosticFault.authFailure;
    case 'printer_error':
      return DiagnosticFault.printerError;
    case 'status_not_reported':
      return DiagnosticFault.statusNotReported;
    default:
      return DiagnosticFault.notDetermined;
  }
}

class DiagnosticTestVm {
  const DiagnosticTestVm({
    required this.id,
    required this.name,
    required this.status,
    required this.durationMs,
    required this.result,
    required this.failureReason,
    required this.fault,
    required this.timestampMs,
    required this.source,
  });

  final String id;
  final String name;
  final DiagnosticTestStatus status;
  final int durationMs;
  final String result;
  final String failureReason;
  final DiagnosticFault fault;

  /// 0 when the host did not record a time. The screen then says so instead of showing "now".
  final int timestampMs;

  /// `live` (probed just now) or `stored` (read from the last discovery).
  final String source;

  bool get isStored => source == 'stored';

  factory DiagnosticTestVm.fromMap(Map<dynamic, dynamic> m) => DiagnosticTestVm(
        id: '${m['id'] ?? ''}',
        name: '${m['name'] ?? ''}',
        status: diagnosticTestStatusFrom(m['status']),
        durationMs: (m['durationMs'] as num?)?.toInt() ?? 0,
        result: '${m['result'] ?? ''}',
        failureReason: '${m['failureReason'] ?? ''}',
        fault: diagnosticFaultFrom(m['fault']),
        timestampMs: (m['timestampMs'] as num?)?.toInt() ?? 0,
        source: '${m['source'] ?? 'live'}',
      );

  static List<DiagnosticTestVm> listFrom(Object? raw) => raw is List
      ? raw
          .whereType<Map>()
          .map(DiagnosticTestVm.fromMap)
          .where((t) => t.id.isNotEmpty)
          .toList(growable: false)
      : const [];
}

/// Overall roll-up. Unknown tests never raise it above Warning-free healthy: they stay Unknown.
DiagnosticTestStatus rollUpDiagnosticTests(List<DiagnosticTestVm> tests) {
  if (tests.isEmpty) return DiagnosticTestStatus.unknown;
  if (tests.any((t) => t.status == DiagnosticTestStatus.critical)) {
    return DiagnosticTestStatus.critical;
  }
  if (tests.any((t) => t.status == DiagnosticTestStatus.warning)) {
    return DiagnosticTestStatus.warning;
  }
  if (tests.every((t) => t.status == DiagnosticTestStatus.unknown)) {
    return DiagnosticTestStatus.unknown;
  }
  return DiagnosticTestStatus.healthy;
}

const Map<DiagnosticTestStatus, Map<String, String>> diagnosticStatusLabels = {
  DiagnosticTestStatus.healthy: {'ar': 'سليم', 'en': 'Healthy'},
  DiagnosticTestStatus.warning: {'ar': 'تحذير', 'en': 'Warning'},
  DiagnosticTestStatus.critical: {'ar': 'حرج', 'en': 'Critical'},
  DiagnosticTestStatus.unknown: {'ar': 'غير معروف', 'en': 'Unknown'},
};

const Map<DiagnosticFault, Map<String, String>> diagnosticFaultLabels = {
  DiagnosticFault.none: {'ar': '', 'en': ''},
  DiagnosticFault.printerOffline: {'ar': 'الطابعة غير متصلة', 'en': 'Printer offline'},
  DiagnosticFault.networkUnreachable: {'ar': 'الشبكة غير قابلة للوصول', 'en': 'Network unreachable'},
  DiagnosticFault.portClosed: {'ar': 'المنفذ مغلق', 'en': 'Port closed'},
  DiagnosticFault.protocolUnsupported: {'ar': 'البروتوكول غير مدعوم', 'en': 'Protocol unsupported'},
  DiagnosticFault.authFailure: {'ar': 'فشل التوثيق', 'en': 'Authentication failure'},
  DiagnosticFault.printerError: {'ar': 'خطأ في الطابعة', 'en': 'Printer error'},
  DiagnosticFault.statusNotReported: {'ar': 'الحالة غير مُبلَّغ عنها', 'en': 'Status not reported'},
  DiagnosticFault.notDetermined: {'ar': 'السبب غير محدد', 'en': 'Cause not determined'},
};

String diagnosticStatusLabel(DiagnosticTestStatus s, String lang) =>
    diagnosticStatusLabels[s]![lang == 'en' ? 'en' : 'ar']!;

String diagnosticFaultLabel(DiagnosticFault f, String lang) =>
    diagnosticFaultLabels[f]![lang == 'en' ? 'en' : 'ar']!;
