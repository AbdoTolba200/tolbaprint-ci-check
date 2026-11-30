import '../models/app_models.dart';

/// Phase 2 (part 2): plain-Dart helpers for the confirm step.
///
/// 1. [PrintReadiness.blockers] answers "why is Print disabled?" so the user
///    never faces a grey button with no explanation.
/// 2. [PrintReadiness.optionLabel] turns raw ids (MONO, DUPLEX_LONG) into the
///    printer's own option labels for the summary.
/// 3. [PrintReadiness.looksLikeAuthFailure] spots "printer wants a password"
///    errors (Phase 1 reasons) so the UI can offer a direct fix.
enum ReadinessBlocker { noPrinter, capabilityNotReady, pageCountUnknown }

class PrintReadiness {
  const PrintReadiness._();

  static List<ReadinessBlocker> blockers({
    required bool hasPrinter,
    required PrintSetupVm setup,
  }) {
    final out = <ReadinessBlocker>[];
    if (!hasPrinter) out.add(ReadinessBlocker.noPrinter);
    if (!setup.canSubmit) out.add(ReadinessBlocker.capabilityNotReady);
    return out;
  }

  static String blockerText(ReadinessBlocker blocker, String locale) {
    final ar = locale == 'ar';
    switch (blocker) {
      case ReadinessBlocker.noPrinter:
        return ar ? 'اختر طابعة أولًا.' : 'Pick a printer first.';
      case ReadinessBlocker.capabilityNotReady:
        return ar
            ? 'التطبيق لم يتأكد بعد أن الطابعة جاهزة لهذا المستند. جرّب تحديث الإعدادات أو افحص الطابعة.'
            : 'The app has not confirmed this printer can take this document yet. Refresh the settings or check the printer.';
      case ReadinessBlocker.pageCountUnknown:
        return ar ? 'عدد الصفحات غير معروف.' : 'Page count is unknown.';
    }
  }

  /// Label of [id] inside [options], or [id] itself when not listed.
  static String optionLabel(List<OptionItemVm> options, String id) {
    for (final option in options) {
      if (option.id == id && option.label.isNotEmpty) return option.label;
    }
    return id;
  }

  static bool looksLikeAuthFailure(String message) {
    final m = message.toLowerCase();
    return m.contains('http 401') ||
        m.contains('http 403') ||
        m.contains('status 401') ||
        m.contains('status 403') ||
        m.contains('requires a username') ||
        m.contains('rejected the saved credentials') ||
        m.contains('not-authenticated') ||
        m.contains('not-authorized') ||
        m.contains('كلمة المرور') ||
        m.contains('اسم مستخدم');
  }
}
