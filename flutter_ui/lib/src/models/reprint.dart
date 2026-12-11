/// One-tap reprint of a history job (spec 50.67, 50.69). Pure Dart.
///
/// The host decides: `getReprintDecision(jobId)` says whether the job may be
/// reprinted and whether the user must confirm a possible duplicate;
/// `reprintJob(jobId, confirmed)` re-checks the printer live and sends only if
/// it is confirmed available. The app never copies old settings itself.
library;

class ReprintDecision {
  const ReprintDecision({
    required this.allowed,
    required this.needsConfirmation,
    required this.reasonAr,
  });

  final bool allowed;
  final bool needsConfirmation;
  final String reasonAr;

  /// Null when the reply is not an ok map with both booleans. An unreadable
  /// answer is never read as "allowed".
  static ReprintDecision? fromMap(Map<String, dynamic>? m) {
    if (m == null || m['ok'] != true) return null;
    final allowed = m['allowed'];
    final needs = m['needsConfirmation'];
    if (allowed is! bool || needs is! bool) return null;
    return ReprintDecision(
      allowed: allowed,
      needsConfirmation: needs,
      reasonAr: (m['reasonAr'] ?? '').toString(),
    );
  }
}

enum ReprintCode {
  jobNotFound,
  notAllowed,
  needsConfirmation,
  printerNotFound,
  printerNotConfirmedAvailable,
  failed,
  unknown,
}

class ReprintOutcome {
  const ReprintOutcome({
    required this.sent,
    this.code,
    this.message = '',
    this.printerState,
  });

  /// True only for an ok:true reply from the host.
  final bool sent;
  final ReprintCode? code;
  final String message;
  final String? printerState;

  /// No answer from the host is a failure that says nothing was confirmed sent.
  static const ReprintOutcome noAnswer =
      ReprintOutcome(sent: false, code: ReprintCode.unknown);

  static ReprintOutcome fromMap(Map<String, dynamic>? m) {
    if (m == null) return noAnswer;
    if (m['ok'] == true) return const ReprintOutcome(sent: true);
    final code = switch (m['code']) {
      'JOB_NOT_FOUND' => ReprintCode.jobNotFound,
      'REPRINT_NOT_ALLOWED' => ReprintCode.notAllowed,
      'REPRINT_NEEDS_CONFIRMATION' => ReprintCode.needsConfirmation,
      'PRINTER_NOT_FOUND' => ReprintCode.printerNotFound,
      'PRINTER_NOT_CONFIRMED_AVAILABLE' =>
        ReprintCode.printerNotConfirmedAvailable,
      'REPRINT_FAILED' => ReprintCode.failed,
      _ => ReprintCode.unknown,
    };
    return ReprintOutcome(
      sent: false,
      code: code,
      message: (m['message'] ?? '').toString(),
      printerState: m['printerState']?.toString(),
    );
  }
}

const Map<String, Map<String, String>> _rs = {
  'button': {'ar': 'أعد الطباعة', 'en': 'Print again'},
  'confirmTitle': {'ar': 'قد تُطبع نسخة مكررة', 'en': 'This may print a duplicate'},
  'confirmAction': {'ar': 'اطبع مرة أخرى', 'en': 'Print again'},
  'sent': {
    'ar': 'أُرسلت إعادة الطباعة إلى الطابعة. لم تُؤكَّد الطباعة بعد.',
    'en': 'The reprint was sent to the printer. Printing is not confirmed yet.',
  },
  'jobNotFound': {
    'ar': 'لم نجد هذه المهمة. لم يُرسل شيء.',
    'en': 'That job was not found. Nothing was sent.',
  },
  'printerNotFound': {
    'ar': 'طابعة هذه المهمة لم تعد محفوظة. لم يُرسل شيء.',
    'en': 'The printer of this job is no longer saved. Nothing was sent.',
  },
  'notConfirmed': {
    'ar': 'الطابعة غير مؤكدة الجاهزية الآن. لم يُرسل شيء.',
    'en': 'The printer is not confirmed available right now. Nothing was sent.',
  },
  // 11.8 / 50.67: the two branches of the pre-check. The host decides whether this job may be reprinted, and it
  // used to send its answer as an Arabic sentence that went on screen as-is. The decision is still the host's; the
  // words are this table's, in the language the screen is speaking.
  'notAllowed': {
    'ar': 'لا يمكن إعادة طباعة هذه المهمة. لم يُرسل شيء.',
    'en': 'This job cannot be reprinted. Nothing was sent.',
  },
  'confirmBody': {
    'ar': 'قد تكون هذه المهمة قد طُبعت من قبل. إعادة طباعتها قد تخرج نسخة ثانية.',
    'en': 'This job may already have printed. Reprinting it could produce a second copy.',
  },
  // 11.8: the app refused this reprint itself, so it is said as a refusal. It used to be said with the failure
  // line below, and a person told "the reprint failed" goes looking for a printer fault that does not exist.
  'refused': {
    'ar': 'رفض التطبيق إعادة الطباعة. لم يُرسل شيء.',
    'en': 'The app refused the reprint. Nothing was sent.',
  },
  'failed': {
    'ar': 'تعذّرت إعادة الطباعة. لم تُؤكَّد أي طباعة.',
    'en': 'The reprint failed. No printing is confirmed.',
  },
  'unknown': {
    'ar': 'لم يصل رد من الطابعة أو الجهاز. لم تُؤكَّد أي طباعة.',
    'en': 'No answer came back. No printing is confirmed.',
  },
  'noDecision': {
    'ar': 'تعذّر التحقق من إمكانية إعادة الطباعة. لم يُرسل شيء.',
    'en': 'Could not check whether this can be reprinted. Nothing was sent.',
  },
};

String reprintText(String locale, String key) {
  final t = _rs[key];
  if (t == null) return key;
  return t[locale] ?? t['ar'] ?? key;
}

/// What the user reads after a reprint attempt.
///
/// 11.8: a refusal the app made itself is worded by this table as a refusal, in the screen's language. It used to
/// show the host's own sentence when one came with the refusal - a sentence in the host's language, on whatever
/// screen was open - and the failure line when none did. Both are gone: the row is that a refused reprint was told
/// to the person as a failure, and a host sentence is the same defect 51.57 removed from the scan notice.
String reprintOutcomeText(String locale, ReprintOutcome o) {
  if (o.sent) return reprintText(locale, 'sent');
  switch (o.code) {
    case ReprintCode.jobNotFound:
      return reprintText(locale, 'jobNotFound');
    case ReprintCode.notAllowed:
    case ReprintCode.needsConfirmation:
      // The app's own refusal, in its own words. `o.message` is the host's sentence and is deliberately not shown.
      return reprintText(locale, 'refused');
    case ReprintCode.printerNotFound:
      return reprintText(locale, 'printerNotFound');
    case ReprintCode.printerNotConfirmedAvailable:
      return reprintText(locale, 'notConfirmed');
    case ReprintCode.failed:
      return reprintText(locale, 'failed');
    case ReprintCode.unknown:
    case null:
      return reprintText(locale, 'unknown');
  }
}
