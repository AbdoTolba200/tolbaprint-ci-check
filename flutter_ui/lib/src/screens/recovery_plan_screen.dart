import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/recovery_plan.dart';
import '../models/replacement_links.dart';
import '../theme/app_theme.dart';
import '../widgets/confirm_sheet.dart';
import '../widgets/recovery_pages_view.dart';
import '../widgets/recovery_printer_picker.dart';
import '../widgets/replacement_job_links.dart';

/// Spec 34 / 34.25: the recovery plan for one job, and the two answers to it.
///
/// The surface shows what the planner actually decided and nothing else: which units the printer
/// confirmed, which may already be on paper, which are safe to send, where it would continue, what
/// would differ there, and why. It never offers "resend the job" - the only send it can start is the
/// safe remainder, and only when the plan says there is one and names a printer.
///
/// Returns true when the user's answer was recorded, null when the sheet was dismissed.
Future<bool?> showRecoveryPlanSheet(
  BuildContext context, {
  required TolbaBridge bridge,
  required String submissionKey,
}) {
  return showModalBottomSheet<bool>(
    context: context,
    isScrollControlled: true,
    backgroundColor: Colors.transparent,
    builder: (_) => _RecoveryPlanSheet(bridge: bridge, submissionKey: submissionKey),
  );
}

class _RecoveryPlanSheet extends StatefulWidget {
  const _RecoveryPlanSheet({required this.bridge, required this.submissionKey});

  final TolbaBridge bridge;
  final String submissionKey;

  @override
  State<_RecoveryPlanSheet> createState() => _RecoveryPlanSheetState();
}

class _RecoveryPlanSheetState extends State<_RecoveryPlanSheet> {
  late Future<RecoveryPlanOutcome?> _future =
      widget.bridge.getRecoveryPlan(widget.submissionKey);
  bool _busy = false;
  String? _notice;

  /// Refusals that happen before anything is sent. Only these may tell the user nothing went out.
  static const _refusedBeforeSending = {
    'PLAN_CHANGED',
    'NO_PLAN',
    'JOURNAL_WRITE_FAILED',
    'MISSING_ORIGINAL_KEY',
    'MISSING_ANSWER',
  };

  Future<void> _answer(RecoveryPlanVm plan, {required bool approved}) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _notice = null;
    });
    final outcome = await widget.bridge.answerRecoveryPlan(
      originalKey: widget.submissionKey,
      approved: approved,
      expectedTargetPrinterId: plan.targetPrinterId,
    );
    if (!mounted) return;
    if (outcome.ok) {
      Navigator.of(context).pop(true);
      return;
    }
    setState(() {
      _busy = false;
      _notice = _noticeFor(outcome);
      if (outcome.code == 'PLAN_CHANGED' || outcome.code == 'NO_PLAN') {
        _future = widget.bridge.getRecoveryPlan(widget.submissionKey);
      }
    });
  }

  /// True only when the plan continues somewhere other than the printer the job started on. An unknown
  /// original is not "different": the button must not claim another printer on a plan that does not name one.
  bool _routedToAnotherPrinter(RecoveryPlanVm plan) {
    final target = (plan.targetPrinterId ?? '').trim();
    final original = plan.originalPrinterId.trim();
    return target.isNotEmpty && original.isNotEmpty && target != original;
  }

  /// Row 50.45's one button, true in both cases: the clause's words where they are true, and the plain
  /// sentence where there is no other printer to name. The choice itself is the list above it, which is
  /// inside the sheet - the failure block's own button is the door to this sheet, not a second picker.
  String _primaryLabel(RecoveryPlanVm plan, bool arabic) {
    if (_routedToAnotherPrinter(plan)) {
      return arabic ? 'اطبع الباقي على طابعة أخرى' : 'Print the rest on another printer';
    }
    return arabic ? 'اطبع الباقي' : 'Print the rest';
  }

  /// Row 50.45: he chose where to continue. The plan is asked again with that printer named, so what he then
  /// approves is a plan the planner built for that printer, not the previous plan relabelled.
  void _pick(String printerId) {
    if (_busy) return;
    setState(() {
      _future = widget.bridge.getRecoveryPlan(
        widget.submissionKey,
        preferredTargetPrinterId: printerId,
      );
    });
  }

  /// Row 50.45: the guarded second send, and the only control that offers the unconfirmed pages.
  ///
  /// It is a text button under the primary and the stop button, never the default, and it exists only when the plan
  /// holds at least one unconfirmed unit. It asks a second, explicit question whose words name duplication in the
  /// language the user is reading, and it sends nothing until that question is answered: the host refuses the request
  /// without the flag this method sets only after the answer.
  Future<void> _resendUncertain(RecoveryPlanVm plan) async {
    final arabic = Localizations.localeOf(context).languageCode == 'ar';
    final units = UnitCountText.arSubject(plan.unknown.length);
    final unitsEn = UnitCountText.en(plan.unknown.length);
    final confirmed = plan.confirmed.length;
    final confirmedEn = UnitCountText.en(confirmed);
    final confirmedAr = UnitCountText.arSubject(confirmed);
    final ok = await showConfirmSheet(
      context,
      title: arabic ? 'إعادة إرسال الصفحات غير المؤكدة؟' : 'Resend the pages the printer never confirmed?',
      message: arabic
          ? 'الطابعة لم تؤكد طباعة هذه الصفحات، وقد تكون خرجت بالفعل: $units. '
              'إعادة إرسالها قد تطبع نسخة ثانية من الصفحة نفسها. '
              'الصفحات المؤكدة ($confirmedAr) لا تُرسل مرة أخرى في أي حال.'
          : 'The printer never confirmed these pages printed, so they may already be on paper: $unitsEn. '
              'Sending them again can print a second copy of the same page. '
              'The confirmed pages ($confirmedEn) are never sent again.',
      confirmLabel: arabic ? 'أعد إرسالها الآن' : 'Resend them now',
      cancelLabel: arabic ? 'إلغاء — لا تُرسل شيئًا' : 'Cancel - send nothing',
      icon: Icons.warning_amber_rounded,
    );
    if (!ok || !mounted) return;
    setState(() {
      _busy = true;
      _notice = null;
    });
    final outcome = await widget.bridge.resendUncertainUnits(
      originalKey: widget.submissionKey,
      expectedTargetPrinterId: plan.targetPrinterId,
    );
    if (!mounted) return;
    if (outcome.ok) {
      Navigator.of(context).pop(true);
      return;
    }
    setState(() {
      _busy = false;
      _notice = _noticeFor(outcome);
      if (outcome.code == 'PLAN_CHANGED' || outcome.code == 'NO_PLAN' || outcome.code == 'NOTHING_TO_SEND') {
        _future = widget.bridge.getRecoveryPlan(widget.submissionKey);
      }
    });
  }

  String _noticeFor(RecoveryAnswerOutcome outcome) {
    final arabic = Localizations.localeOf(context).languageCode == 'ar';
    switch (outcome.code) {
      case 'PLAN_CHANGED':
        return arabic
            ? 'تغيّرت الخطة منذ عرضها، وقد تكون الطابعة المستهدفة مختلفة الآن. لم يُرسل شيء؛ اقرأ الخطة الجديدة قبل أن تقرر.'
            : 'The plan changed since it was shown and may now point at a different printer. Nothing was sent; read the new plan before deciding.';
      case 'NO_PLAN':
        return arabic
            ? 'لا توجد خطة استكمال لهذه المهمة الآن. لم يُرسل شيء.'
            : 'There is no recovery plan for this job now. Nothing was sent.';
      case 'JOURNAL_WRITE_FAILED':
        return arabic
            ? 'لم يُسجَّل قرارك على المهمة. لم يُرسل شيء.'
            : 'Your answer could not be recorded on the job. Nothing was sent.';
      default:
        final detail = outcome.message.trim();
        final code = outcome.code.trim();
        if (_refusedBeforeSending.contains(code)) {
          return arabic ? 'لم يُرسل شيء ($code).' : 'Nothing was sent ($code).';
        }
        return arabic
            ? 'تعذّر تنفيذ القرار${code.isEmpty ? '' : ' ($code)'}${detail.isEmpty ? '' : ': $detail'}'
            : 'The decision could not be carried out${code.isEmpty ? '' : ' ($code)'}${detail.isEmpty ? '' : ': $detail'}';
    }
  }

  @override
  Widget build(BuildContext context) {
    final arabic = Localizations.localeOf(context).languageCode == 'ar';
    final dark = Theme.of(context).brightness == Brightness.dark;
    final textPrimary = dark ? TolbaColors.darkTextPrimary : TolbaColors.textPrimary;
    final textSecondary = dark ? TolbaColors.darkTextSecondary : TolbaColors.textSecondary;

    return Container(
      decoration: BoxDecoration(
        color: dark ? TolbaColors.darkSurface : TolbaColors.lightSurface,
        borderRadius: const BorderRadius.vertical(top: Radius.circular(TolbaRadius.xl)),
      ),
      padding: EdgeInsets.fromLTRB(
        TolbaSpacing.xxl,
        TolbaSpacing.lg,
        TolbaSpacing.xxl,
        TolbaSpacing.xxl + MediaQuery.of(context).padding.bottom,
      ),
      child: ConstrainedBox(
        constraints: BoxConstraints(maxHeight: MediaQuery.of(context).size.height * 0.85),
        child: FutureBuilder<RecoveryPlanOutcome?>(
          future: _future,
          builder: (context, snap) {
            final outcome = snap.data;
            final plan = outcome?.plan;
            return Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Center(
                  child: Container(
                    width: 42,
                    height: 4,
                    decoration: BoxDecoration(
                      color: textSecondary.withValues(alpha: 0.4),
                      borderRadius: BorderRadius.circular(2),
                    ),
                  ),
                ),
                const SizedBox(height: TolbaSpacing.lg),
                Text(
                  arabic ? 'خطة الاستكمال' : 'Recovery plan',
                  style: TextStyle(fontSize: 18, fontWeight: FontWeight.w800, color: textPrimary),
                ),
                const SizedBox(height: TolbaSpacing.md),
                Flexible(
                  child: SingleChildScrollView(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        if (snap.connectionState == ConnectionState.waiting)
                          const Padding(
                            padding: EdgeInsets.symmetric(vertical: TolbaSpacing.xxl),
                            child: Center(child: CircularProgressIndicator()),
                          )
                        else if (outcome == null)
                          _line(
                            arabic
                                ? 'تعذّر قراءة خطة الاستكمال من المحرك. لا شيء معروض، ولم يُرسل شيء.'
                                : 'The engine could not be asked for a recovery plan. Nothing is shown and nothing was sent.',
                            textSecondary,
                          )
                        else if (!outcome.ok || plan == null)
                          _emptyPlan(outcome, arabic, textPrimary, textSecondary)
                        else
                          _planBody(plan, outcome.evidenceGaps, arabic, textPrimary, textSecondary),
                        if (_notice != null) ...[
                          const SizedBox(height: TolbaSpacing.md),
                          Container(
                            decoration: BoxDecoration(
                              color: TolbaColors.warning.withValues(alpha: 0.12),
                              borderRadius: BorderRadius.circular(TolbaRadius.md),
                              border: Border.all(color: TolbaColors.warning.withValues(alpha: 0.5)),
                            ),
                            padding: const EdgeInsets.all(TolbaSpacing.md),
                            child: Text(
                              _notice!,
                              style: TextStyle(fontSize: 12, height: 1.5, color: textPrimary),
                            ),
                          ),
                        ],
                      ],
                    ),
                  ),
                ),
                const SizedBox(height: TolbaSpacing.lg),
                if (plan != null) ...[
                  if (plan.canContinue)
                    FilledButton.icon(
                      key: const Key('recovery-approve'),
                      onPressed: _busy ? null : () => _answer(plan, approved: true),
                      icon: const Icon(Icons.play_arrow_rounded),
                      label: Text(_primaryLabel(plan, arabic)),
                    ),
                  const SizedBox(height: TolbaSpacing.sm),
                  OutlinedButton(
                    key: const Key('recovery-decline'),
                    onPressed: _busy ? null : () => _answer(plan, approved: false),
                    child: Text(
                      arabic ? 'إيقاف — لا تُرسل شيئًا' : 'Stop - send nothing',
                      style: TextStyle(color: Theme.of(context).colorScheme.error),
                    ),
                  ),
                  // 50.45: the guarded second send. Present only when there is an unconfirmed unit to offer, never
                  // the primary action, and it asks its own explicit question before anything leaves the app.
                  if (plan.unknown.isNotEmpty) ...[
                    const SizedBox(height: TolbaSpacing.xs),
                    TextButton(
                      key: const Key('recovery-resend-uncertain'),
                      onPressed: _busy ? null : () => _resendUncertain(plan),
                      child: Text(
                        arabic
                            ? 'إعادة إرسال الصفحات غير المؤكدة (${UnitCountText.arSubject(plan.unknown.length)})'
                            : 'Resend the pages the printer never confirmed (${UnitCountText.en(plan.unknown.length)})',
                        style: TextStyle(color: Theme.of(context).colorScheme.error),
                      ),
                    ),
                  ],
                  const SizedBox(height: TolbaSpacing.sm),
                ],
                TextButton(
                  key: const Key('recovery-close'),
                  onPressed: _busy ? null : () => Navigator.of(context).pop(null),
                  child: Text(arabic ? 'إغلاق' : 'Close'),
                ),
              ],
            );
          },
        ),
      ),
    );
  }

  Widget _emptyPlan(
    RecoveryPlanOutcome outcome,
    bool arabic,
    Color textPrimary,
    Color textSecondary,
  ) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _line(
          arabic
              ? 'لا توجد خطة استكمال لهذه المهمة. السبب كما أعاده المحرك:'
              : 'There is no recovery plan for this job. The reason the engine gave:',
          textPrimary,
        ),
        const SizedBox(height: TolbaSpacing.sm),
        _line(outcome.error.isEmpty ? (arabic ? 'غير معروف' : 'not reported') : outcome.error, textSecondary),
        if (outcome.evidenceGaps.isNotEmpty) ...[
          const SizedBox(height: TolbaSpacing.md),
          _line(arabic ? 'ما لم يستطع السجل قراءته:' : 'What the record could not read:', textPrimary),
          for (final gap in outcome.evidenceGaps)
            Padding(
              padding: const EdgeInsets.only(top: TolbaSpacing.xs),
              child: _line('• $gap', textSecondary),
            ),
        ],
      ],
    );
  }

  /// What an evidence source name means to the user. A name the screen does not know is shown as the host sent it.
  String _sourceLabel(String source, bool arabic) {
    switch (source) {
      case 'journal':
        return arabic ? 'سجل المهمة' : "the job's record";
      case 'printer':
        return arabic ? 'تقرير الطابعة' : "the printer's own report";
      default:
        return source;
    }
  }

  Widget _planBody(
    RecoveryPlanVm plan,
    List<String> evidenceGaps,
    bool arabic,
    Color textPrimary,
    Color textSecondary,
  ) {
    final originalJobId = originalJobIdFor(widget.bridge.jobs, widget.submissionKey);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
          decoration: BoxDecoration(
            color: (plan.duplicateRisk ? TolbaColors.warning : TolbaColors.primary).withValues(alpha: 0.12),
            borderRadius: BorderRadius.circular(TolbaRadius.md),
          ),
          padding: const EdgeInsets.all(TolbaSpacing.md),
          child: Text(
            plan.leadText(arabic: arabic),
            key: const Key('recovery-lead'),
            style: TextStyle(fontSize: 13, height: 1.5, fontWeight: FontWeight.w700, color: textPrimary),
          ),
        ),
        const SizedBox(height: TolbaSpacing.md),
        RecoveryPagesView(plan: plan, arabic: arabic),
        RecoveryPrinterPicker(
          bridge: widget.bridge,
          submissionKey: widget.submissionKey,
          printers: {
            for (final printer in widget.bridge.printers) printer.id: printer.displayName,
          },
          currentTargetPrinterId: plan.targetPrinterId,
          arabic: arabic,
          enabled: !_busy,
          onPicked: _pick,
        ),
        // Send half: the replacement jobs for this job. The sheet holds the submission key; the link calls take the
        // job row id, so it is looked up, and a key that matches no row shows nothing instead of a guessed link.
        if (originalJobId != null)
          ReplacementJobLinks(
            bridge: widget.bridge,
            originalJobId: originalJobId,
            originalPrinterId: plan.originalPrinterId,
            candidates: replacementCandidates(
              jobs: widget.bridge.jobs,
              printerNamesById: {
                for (final printer in widget.bridge.printers) printer.id: printer.displayName,
              },
              originalJobId: originalJobId,
            ),
            arabic: arabic,
          ),
        if (plan.hasTarget) ...[
          const SizedBox(height: TolbaSpacing.md),
          _line(
            arabic
                ? 'الاستكمال على: ${plan.targetPrinterName ?? plan.targetPrinterId ?? ''}'
                : 'Continues on: ${plan.targetPrinterName ?? plan.targetPrinterId ?? ''}',
            textPrimary,
          ),
        ],
        if (plan.mismatches.isNotEmpty) ...[
          const SizedBox(height: TolbaSpacing.md),
          _line(arabic ? 'إعدادات لا تطابق الطابعة البديلة:' : 'Settings the replacement printer does not match:', textPrimary),
          for (final mismatch in plan.mismatches)
            Padding(
              padding: const EdgeInsets.only(top: TolbaSpacing.xs),
              child: _line(
                '• ${mismatch.setting}: ${mismatch.original} → ${mismatch.replacement}'
                '${mismatch.material ? (arabic ? ' (يختلف الناتج)' : ' (the result differs)') : ''}',
                mismatch.material ? TolbaColors.error : textSecondary,
              ),
            ),
        ],
        if (plan.reasons.isNotEmpty) ...[
          const SizedBox(height: TolbaSpacing.md),
          _line(arabic ? 'لماذا هذه الخطة:' : 'Why this plan:', textPrimary),
          for (final reason in plan.reasons)
            Padding(
              padding: const EdgeInsets.only(top: TolbaSpacing.xs),
              child: _line('• ${_reasonText(arabic, reason)}', textSecondary),
            ),
        ],
        if (plan.evidenceStale) ...[
          const SizedBox(height: TolbaSpacing.md),
          _line(
            arabic
                ? 'آخر دليل تقدم قديم، وقد لا يعكس حالة المهمة الآن.'
                : 'The last progress evidence is old and may not reflect the job now.',
            TolbaColors.warning,
          ),
        ],
        if (plan.pageLevelEvidenceMissing) ...[
          const SizedBox(height: TolbaSpacing.xs),
          _line(
            arabic
                ? 'الطابعة لم تبلّغ عن تقدم على مستوى الصفحة؛ التصنيف مبني على حالة المهمة فقط.'
                : 'The printer reported no page-level progress; the classification rests on the job state alone.',
            textSecondary,
          ),
        ],
        // 34.14: where the evidence came from and what could not be read. Shown only when the host sent them; nothing
        // is said about sources the host did not name.
        if (plan.evidenceSources.isNotEmpty) ...[
          const SizedBox(height: TolbaSpacing.md),
          Text(
            '${arabic ? 'مصادر الدليل: ' : 'Evidence read from: '}'
            '${plan.evidenceSources.map((s) => _sourceLabel(s, arabic)).join(arabic ? '، ' : ', ')}',
            key: const Key('recovery-evidence-sources'),
            style: TextStyle(fontSize: 12.5, height: 1.5, color: textSecondary),
          ),
        ],
        if (evidenceGaps.isNotEmpty) ...[
          const SizedBox(height: TolbaSpacing.md),
          _line(arabic ? 'ما لم يستطع السجل قراءته:' : 'What the record could not read:', textPrimary),
          for (final gap in evidenceGaps)
            Padding(
              padding: const EdgeInsets.only(top: TolbaSpacing.xs),
              child: Text(
                '• $gap',
                key: const Key('recovery-evidence-gap'),
                style: TextStyle(fontSize: 12.5, height: 1.5, color: textSecondary),
              ),
            ),
        ],
      ],
    );
  }

  /// The host writes its reasons in Arabic only (RecoveryReasonVm.textAr is the model's only text
  /// field), so an English screen used to print an Arabic sentence under an English heading. The
  /// engine's reason codes are stable, so the screen carries the sentence for the ones it knows and
  /// names the code for any other, instead of showing a language the reader may not have.
  String _reasonText(bool arabic, RecoveryReasonVm reason) {
    if (arabic && reason.textAr.trim().isNotEmpty) return reason.textAr;
    switch (reason.code) {
      case 'ORIGINAL_UNCONFIRMED':
        return arabic ? 'نتيجة المهمة الأصلية لم تتأكد.' : "The original job's outcome was never confirmed.";
      case 'ORIGINAL_UNAVAILABLE':
        return arabic ? 'الطابعة الأصلية غير متاحة.' : 'The original printer is not available.';
      case 'NO_ALTERNATIVE':
        return arabic ? 'لا توجد طابعة بديلة مؤهلة.' : 'No replacement printer was eligible.';
      case 'ALTERNATIVE_CHOSEN':
        return arabic ? 'تم اختيار طابعة بديلة.' : 'A replacement printer was chosen.';
      case 'JOB_STATE':
        return arabic ? 'الطابعة لم تبلّغ عن تقدم' : 'The printer reported no progress.';
      case 'PAPER':
      case 'NO_PAPER':
      case 'PAPER_OUT':
        return arabic
            ? 'الطابعة البديلة لا تحتوي الورق الذي تحتاجه المهمة.'
            : 'The replacement printer does not have the paper this job needs.';
      default:
        return arabic ? 'سبب من المحرك: ${reason.code}' : 'Engine reason: ${reason.code}';
    }
  }

  Widget _line(String text, Color color) => Text(
        text,
        style: TextStyle(fontSize: 12.5, height: 1.5, color: color),
      );
}
