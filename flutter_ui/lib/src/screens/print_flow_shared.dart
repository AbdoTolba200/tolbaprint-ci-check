import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';

/// Print-flow cluster-local bilingual strings (S4 screens: print source,
/// preview, print setup, confirm, live job, job history).
///
/// The ARB files are owned by the design agent, so keys no screen needed
/// before live here as a small const map keyed by language code ('ar'
/// primary, 'en' coherent). Never put user data in these — UI copy only.
const Map<String, Map<String, String>> _pfs = {
  // Stepper.
  'stepOf': {
    'ar': 'الخطوة {n} من {total}',
    'en': 'Step {n} of {total}',
  },
  'stepSource': {'ar': 'المصدر', 'en': 'Source'},
  'stepPreview': {'ar': 'المعاينة', 'en': 'Preview'},
  'stepSetup': {'ar': 'الإعدادات', 'en': 'Setup'},
  'stepConfirm': {'ar': 'التأكيد', 'en': 'Confirm'},
  'stepLive': {'ar': 'التنفيذ', 'en': 'Print'},
  // Print source.
  'sourceDocCardTitle': {
    'ar': 'المستند المحدد',
    'en': 'Selected document',
  },
  'sourceBrowseTitle': {
    'ar': 'تصفح الملفات واختر مستندًا للطباعة',
    'en': 'Browse files and pick a document to print',
  },
  'sourcePickCta': {'ar': 'اختيار ملف', 'en': 'Pick a file'},
  'sourceRecentEmpty': {
    'ar': 'لا يوجد مستند محدد بعد — ابدأ باختيار ملف.',
    'en': 'No document selected yet — start by picking a file.',
  },
  // Preview.
  'previewSelectionUnsupportedNote': {
    'ar': 'هذا المستند لا يدعم تحديد صفحات — ستُطبع كل الصفحات كما هي.',
    'en': "This document doesn't support page selection — all pages will print as-is.",
  },
  'previewZoomHint': {
    'ar': 'قرّب بإصبعين أو بنقرة مزدوجة لرؤية التفاصيل',
    'en': 'Pinch or double-tap to see details',
  },
  // Row 51.99: the host's own summary of the file. The card carries only what the
  // rest of the preview does not hold (the size, and the blank pages the host's scan
  // found), so the title names the source of those facts and not a new calculation.
  'previewSummaryTitle': {
    'ar': 'ملخص الملف من الجهاز',
    'en': "The device's summary of the file",
  },
  'previewSummaryBlankOne': {
    'ar': 'صفحة واحدة فاضية في الملف',
    'en': '1 blank page in the file',
  },
  'previewSummaryBlankTwo': {
    'ar': 'صفحتين فاضيتين في الملف',
    'en': '2 blank pages in the file',
  },
  'previewSummaryBlankFew': {
    'ar': '{n} صفحات فاضية في الملف',
    'en': '{n} blank pages in the file',
  },
  'previewSummaryBlankMany': {
    'ar': '{n} صفحة فاضية في الملف',
    'en': '{n} blank pages in the file',
  },
  // The bar's action is disabled only when the host refuses the job. The why sits
  // in the banner directly above the button, never in the button alone.
  'previewBlockedReason': {
    'ar': 'لا يمكن إرسال هذا الملف للطباعة الآن — السبب بالأعلى، والملف لم يتغيّر.',
    'en': 'This file cannot be sent to print right now. The reason is above; the file is unchanged.',
  },
  // Spec 9.1: the preview's rotate control. The degrees shown are the degrees the job
  // carries, so the label says the same number the print will.
  'previewRotationLabel': {
    'ar': 'الدوران: {deg}°',
    'en': 'Rotation: {deg}°',
  },
  'previewThumbUnavailable': {
    'ar': 'لا تتوفر صورة مصغرة',
    'en': 'No thumbnail available',
  },
  // Print setup.
  'setupOptionUnsupported': {
    'ar': 'غير مدعوم من هذه الطابعة',
    'en': 'Not supported by this printer',
  },
  'setupOptionUnknown': {
    'ar': 'دعم غير مؤكد',
    'en': 'Support unknown',
  },
  'setupOptionUnavailable': {
    'ar': 'غير متاح لهذه الطابعة',
    'en': 'Unavailable for this printer',
  },
  'setupOptionRequestHint': {
    'ar': 'أنت تختار، والافتراضي من الطابعة إن لم تختر',
    'en': 'Your choice, printer default otherwise',
  },
  'setupValueNotReported': {
    'ar': 'لم تُبلّغ الطابعة',
    'en': 'Not reported by this printer',
  },
  // The host's own option id for "let the printer decide" carries its label;
  // this wording covers the case where that entry is not in the list.
  'setupPrinterDefault': {
    'ar': 'حسب الطابعة',
    'en': 'Printer default',
  },
  // The paper-source sentinel is the automatic tray choice, not "printer
  // default": same idea, different words, so it gets its own pair.
  'setupPaperSourceAuto': {
    'ar': 'تلقائي',
    'en': 'Automatic',
  },
  // A picker that would not open is a failure, and it used to be silent: the person tapped the
  // button that chooses what to print and nothing happened at all.
  'sourcePickFailed': {
    'ar': 'تعذّر فتح مستعرض الملفات.',
    'en': 'The file picker could not be opened.',
  },
  // The setup page's own heading: the screen is where the job is ready to send, not a form
  // called "Print settings". The step it belongs to is the pill beside it.
  'setupReadyTitle': {'ar': 'جاهز للطباعة', 'en': 'Ready to print'},
  'setupMoreTooltip': {'ar': 'المزيد', 'en': 'More'},
  'setupSectionBasics': {
    'ar': 'الإعدادات الأساسية',
    'en': 'Basic settings',
  },
  // The row that opens the settings the mode used to hide. Same controls, one entry point, present
  // for everyone.
  'setupMoreSettings': {'ar': 'بقية الإعدادات', 'en': 'More settings'},
  'setupSectionAdvanced': {
    'ar': 'خيارات المتقدمين',
    'en': 'Advanced options',
  },
  'setupRefreshTooltip': {
    'ar': 'تحديث الإعدادات من النواة',
    'en': 'Refresh settings from the core',
  },
  'setupQualityLegacy': {'ar': 'الجودة', 'en': 'Quality'},
  'setupProtocolLegacy': {'ar': 'البروتوكول', 'en': 'Protocol'},
  'setupMediaTypeLegacy': {'ar': 'نوع الوسائط', 'en': 'Media type'},
  'setupScalingLegacy': {'ar': 'التحجيم', 'en': 'Scaling'},
  'setupFinishing': {'ar': 'التشطيب', 'en': 'Finishing'},
  'setupFinishingNone': {'ar': 'بدون', 'en': 'None'},
  // One entry of the pages-per-sheet picker. The count carries its own noun, because under a field
  // labelled "pages per sheet" a bare digit read as a count of something else. Arabic takes three
  // plural forms here: "صفحتان" for two, "صفحات" for three to ten, and the singular "صفحة" above ten.
  'pagesPerSheetOne': {'ar': 'صفحة واحدة في الورقة', 'en': '{n} page per sheet'},
  'pagesPerSheetTwo': {'ar': 'صفحتان في الورقة', 'en': '{n} pages per sheet'},
  'pagesPerSheetFew': {'ar': '{n} صفحات في الورقة', 'en': '{n} pages per sheet'},
  'pagesPerSheetMany': {'ar': '{n} صفحة في الورقة', 'en': '{n} pages per sheet'},
  // Confirm.
  'confirmEstimatedSheets': {
    'ar': 'الأوراق التقديرية',
    'en': 'Estimated sheets',
  },
  'confirmEstimateNote': {
    'ar':
        'تقدير = عدد النسخ × الصفحات المحددة، بورقتين في الورقة عند الطباعة على الوجهين. قد يختلف حسب الطابعة.',
    'en':
        'Estimate = copies × selected pages, two pages a sheet when two-sided. Actual output may differ (printer behavior).',
  },
  'confirmSheetsUnknown': {
    'ar': 'غير معروف — لا يمكن حساب الصفحات الحقيقية',
    'en': 'Unknown — real page count not available',
  },
  // What the Print button says while the submit is in flight. "Sending..." was
  // a claim the screen could not keep: the engine probes the printer first, and
  // a refused job never sends anything. This is true either way.
  'confirmTalkingToPrinter': {
    'ar': 'جارٍ التواصل مع الطابعة…',
    'en': 'Talking to the printer…',
  },
  'confirmSelectPrinterCta': {
    'ar': 'اختيار طابعة',
    'en': 'Choose a printer',
  },
  'confirmSheetsSuffix': {'ar': 'ورقة', 'en': 'sheets'},
  // Spec 38.21: the office text-route ask on the confirm step. The engine's own
  // note is printed above these verbatim; the statement and the body are the
  // approved wording, so the screen says exactly what the job will do.
  'officeTextStatement': {
    'ar': 'سيُطبع هذا الملف كنص فقط.',
    'en': 'This file will print as text only.',
  },
  'officeTextBody': {
    'ar': 'لا تُطبع التنسيقات والجداول والصور والألوان. وإذا لم يُستخرج أي نص من الملف، يُرفض الأمر ولا يُطبع شيء.',
    'en': 'Formatting, tables, images and colour are not printed. If no text can be extracted from the file, the job is refused and nothing prints.',
  },
  'officeTextPrint': {'ar': 'طباعة النص', 'en': 'Print the text'},
  'officeTextChooseAnother': {'ar': 'اختيار ملف آخر', 'en': 'Choose another file'},
  'officeTextHint': {
    'ar': 'أجب على السؤال أعلاه للمتابعة.',
    'en': 'Answer above to continue.',
  },
  // The job over several documents (spec 8.48-8.52). The confirm step is where the job becomes
  // real: the documents it will send, in the order they will go out, and what each one overrides.
  'jobDocumentsTitle': {
    'ar': 'مستندات المهمة',
    'en': 'Documents in this job',
  },
  'jobAddDocument': {
    'ar': 'إضافة مستند',
    'en': 'Add document',
  },
  'jobOrderNote': {
    'ar': 'تُطبع المستندات واحدًا بعد الآخر، بالترتيب أعلاه.',
    'en': 'Documents print one after another, in the order above.',
  },
  'jobDocumentCopies': {'ar': 'النسخ', 'en': 'Copies'},
  // 8.51: what each document adds to the job's total, and the job's own total. A document the core
  // never counted says so instead of adding zero.
  'jobPagesSuffix': {'ar': 'صفحة', 'en': 'pages'},
  'jobPagesUnknown': {'ar': 'عدد الصفحات غير معروف', 'en': 'pages unknown'},
  'jobTotalPages': {'ar': 'إجمالي الصفحات', 'en': 'Total pages'},
  // 8.52: a document's own page range. Offered only when the host stores one.
  'jobPageRange': {'ar': 'الصفحات', 'en': 'Pages'},
  'jobPageRangeAll': {'ar': 'كل الصفحات', 'en': 'All pages'},
  'jobPageRangeTitle': {'ar': 'نطاق صفحات هذا المستند', 'en': "This document's page range"},
  'jobPageRangeApply': {'ar': 'تطبيق', 'en': 'Apply'},
  'jobPageRangeCancel': {'ar': 'إلغاء', 'en': 'Cancel'},
  'jobMoveUp': {'ar': 'تحريك لأعلى', 'en': 'Move up'},
  'jobMoveDown': {'ar': 'تحريك لأسفل', 'en': 'Move down'},
  'jobRemoveDocument': {'ar': 'إزالة المستند', 'en': 'Remove document'},
  // The undo window is a single-document window: a job's documents go out one after another, so
  // the screen says why the choice is not offered instead of hiding it without a word.
  'jobNoHoldNote': {
    'ar': 'نافذة التراجع للمستند الواحد؛ المهمة متعددة المستندات تُرسل مباشرة.',
    'en': 'The undo window is for a single document; a multi-document job is sent straight away.',
  },
  // The sheet count beside a job is the job's own total, not one document's: the note says so
  // instead of repeating the single-document arithmetic.
  'jobEstimateNote': {
    'ar': 'الإجمالي من المهمة نفسها: مستنداتها بالترتيب، ولكل مستند عدد نسخه.',
    'en': 'The total comes from the job itself: its documents in order, each with its own copy count.',
  },
  'jobStoppedAt': {
    'ar': 'توقفت المهمة عند "{name}": طُبعت {printed} من {total} مستندًا، والباقي لم يُرسل.',
    'en': 'The job stopped at "{name}". {printed} of {total} documents printed, the rest were not sent.',
  },
  'jobStoppedUnknown': {
    'ar': 'توقفت المهمة قبل أن تُطبع كل مستنداتها، ولم يُرسل ما بعدها.',
    'en': 'The job stopped before all of its documents printed, and the documents after it were not sent.',
  },
  // Live job.
  'liveStatusSourceLabel': {
    'ar': 'مصدر الحالة',
    'en': 'Status source',
  },
  // Where a job's status came from is real information, so it is said as a sentence rather than as the host's token.
  'liveSourcePrinter': {
    'ar': 'مُبلَّغ من الطابعة',
    'en': 'reported by the printer',
  },
  'liveSourceClient': {
    'ar': 'من التطبيق',
    'en': 'from the app',
  },
  'liveSourceTransport': {
    'ar': 'من مسار الإرسال',
    'en': 'from the transport',
  },
  'liveSourceEstimated': {
    'ar': 'تقديري',
    'en': 'estimated',
  },
  'liveSourceUser': {
    'ar': 'من المستخدم',
    'en': 'from the user',
  },
  'liveTimelineTitle': {
    'ar': 'مسار المهمة',
    'en': 'Job timeline',
  },
  'liveBackToJobs': {
    'ar': 'العودة إلى الوظائف',
    'en': 'Back to jobs',
  },
  'liveCancelConfirmTitle': {
    'ar': 'إلغاء هذه المهمة؟',
    'en': 'Cancel this job?',
  },
  'liveCancelConfirmBody': {
    'ar': 'سيُرسل طلب إلغاء حقيقي إلى النواة ولا يمكن التراجع عنه.',
    'en': 'A real cancel request will be sent to the core and cannot be undone.',
  },
  // Job history.
  'historyFilterAll': {'ar': 'الكل', 'en': 'All'},
  'historyFilterActive': {'ar': 'النشطة', 'en': 'Active'},
  'historyFilterCompleted': {'ar': 'المكتملة', 'en': 'Completed'},
  'historyFilterFailed': {'ar': 'الفاشلة', 'en': 'Failed'},
  'historyFilterCancelled': {'ar': 'الملغاة', 'en': 'Cancelled'},
  'historySortRecent': {'ar': 'الأحدث', 'en': 'Newest'},
  'historySortStatus': {'ar': 'حسب الحالة', 'en': 'By status'},
  'historySearchHint': {
    'ar': 'ابحث باسم المستند أو الطابعة أو النوع أو التاريخ',
    'en': 'Search by document, printer, type or date',
  },
  // The folded filter control above the history: its label, and how many
  // filters are narrowing the list right now.
  'historyFiltersToggle': {
    'ar': 'البحث والفلاتر',
    'en': 'Search and filters',
  },
  'historyFiltersActive': {
    'ar': '{n} فلاتر مطبقة',
    'en': '{n} filters on',
  },
  'historyEmptyForFilter': {
    'ar': 'لا توجد مهام ضمن هذا التصنيف بعد.',
    'en': 'No jobs in this category yet.',
  },
  'historyEmptyForSearch': {
    'ar': 'لا نتائج مطابقة لبحثك — جرّب كلمات أخرى.',
    'en': 'No results match your search — try other words.',
  },
  'thermalNotRawLabel': {
    'ar': 'الملف ليس ليبل ZPL أو إيصال EPL، فلا يُرسل إلى طابعة حرارية كنص. افتح ملفًا حرارياً أو اطبع مستندًا عاديًا على طابعة ورقية.',
    'en': 'This file is not a ZPL label or an EPL receipt, so it is not sent to a thermal printer as text. Open a raw thermal file, or print a normal document on a paper printer.',
  },
  'thermalFileTooLarge': {
    'ar': 'الملف أكبر من الحد الذي تُرسله الطابعة الحرارية (ميغابايت واحد).',
    'en': 'This file is larger than the thermal printer takes (one megabyte).',
  },
  'thermalSendFailed': {
    'ar': 'لم تُؤكد الطابعة الحرارية استلام المهمة. تحقق من اتصالها ثم أعد المحاولة.',
    'en': 'The thermal printer did not accept the job. Check its connection and try again.',
  },
  'historyOpenTooltip': {'ar': 'فتح المراقبة الحية', 'en': 'Open live monitor'},
  'historyDeleteTooltip': {'ar': 'حذف من السجل', 'en': 'Delete from history'},
  'historyClearTooltip': {'ar': 'مسح كل السجل', 'en': 'Clear all history'},
};

/// Lookup a cluster-local string for [localeName] ('ar' fallback).
/// Where a job's status came from, as a sentence. The host's token is the key: an unknown token is shown exactly as
/// the host sent it, because for a source this build does not know, the host's own word is the only true thing left.
String statusSourceWord(String localeName, String token) {
  const keys = <String, String>{
    'PRINTER': 'liveSourcePrinter',
    'CLIENT': 'liveSourceClient',
    'TRANSPORT': 'liveSourceTransport',
    'ESTIMATED': 'liveSourceEstimated',
    'USER': 'liveSourceUser',
  };
  final key = keys[token.trim().toUpperCase()];
  if (key == null) return token;
  return pfs(localeName, key);
}

String pfs(String localeName, String key) {
  final table = _pfs[key];
  if (table == null) return key;
  return table[localeName] ?? table['en'] ?? table['ar'] ?? key;
}

/// Lookup + simple `{placeholder}` substitution from [values].
String pfsFmt(
  String localeName,
  String key, {
  Map<String, String> values = const {},
}) {
  var text = pfs(localeName, key);
  values.forEach((name, value) {
    text = text.replaceAll('{$name}', value);
  });
  return text;
}

/// One entry of the pages-per-sheet picker, said as a count of pages and not as a bare digit.
///
/// The picker used to offer "2", "4", "16" with no noun at all, under a field labelled pages per
/// sheet: a number that could have been copies, or pages, or anything else the screen counts. The
/// count now carries its unit and the Arabic plural the number takes. [formatNumeral] is the app's
/// numeral style, so the digits here are the same digits as the rest of the screen.
String pagesPerSheetLabel(
  String localeName,
  int pages, {
  String Function(String)? formatNumeral,
}) {
  final n = formatNumeral == null ? '$pages' : formatNumeral('$pages');
  final key = pages == 1
      ? 'pagesPerSheetOne'
      : pages == 2
          ? 'pagesPerSheetTwo'
          : (pages >= 3 && pages <= 10 ? 'pagesPerSheetFew' : 'pagesPerSheetMany');
  return pfsFmt(localeName, key, values: {'n': n});
}

/// The five steps of the print journey, in order.
enum PrintFlowStep { source, preview, setup, confirm, live }

/// Subtle horizontal step indicator for the print flow.
///
/// Completed steps show a check, the current step is filled and bold,
/// upcoming steps stay muted. Labels come from the cluster-local map so the
/// indicator follows the app language without touching the ARBs.
class PrintFlowStepper extends StatelessWidget {
  const PrintFlowStepper({super.key, required this.current});

  final PrintFlowStep current;

  static const List<PrintFlowStep> _order = PrintFlowStep.values;

  @override
  Widget build(BuildContext context) {
    final locale = AppLocalizations.of(context).localeName;
    final scheme = Theme.of(context).colorScheme;
    final currentIndex = _order.indexOf(current);

    // One spoken summary ("Step 3 of 5: Setup") instead of five unlabeled
    // icons; the visual row is hidden from the semantics tree.
    final spoken = '${pfsFmt(locale, 'stepOf', values: {
          'n': '${currentIndex + 1}',
          'total': '${_order.length}',
        })}: ${pfs(locale, _stepKey(current))}';
    return Semantics(
      container: true,
      label: spoken,
      child: ExcludeSemantics(
        child: Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
      decoration: BoxDecoration(
        color: scheme.surfaceContainerHighest.withValues(alpha: 0.4),
        borderRadius: BorderRadius.circular(TolbaRadius.xl),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            pfsFmt(locale, 'stepOf', values: {
              'n': '${currentIndex + 1}',
              'total': '${_order.length}',
            }),
            style: Theme.of(context).textTheme.labelSmall,
          ),
          const SizedBox(height: 8),
          // At large text sizes five labelled nodes cannot fit one line (45.2, 200% text):
          // show the current step by name instead of letting the row overflow.
          // The same holds on a narrow screen: five labels need more than 400 px (2.5 px short at 400).
          if (MediaQuery.textScalerOf(context).scale(14) / 14 > TolbaTextScale.flowStackThreshold || MediaQuery.sizeOf(context).width < 440)
            Text(
              pfs(locale, _stepKey(current)),
              style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w800),
            )
          else
          Row(
            children: [
              for (var i = 0; i < _order.length; i++) ...[
                if (i > 0)
                  Expanded(
                    child: Container(
                      height: 2,
                      margin: const EdgeInsets.symmetric(horizontal: 3),
                      color: i <= currentIndex
                          ? TolbaColors.primary.withValues(alpha: 0.7)
                          : scheme.outline.withValues(alpha: 0.25),
                    ),
                  ),
                _StepNode(
                  index: i,
                  state: i < currentIndex
                      ? _StepState.done
                      : (i == currentIndex ? _StepState.current : _StepState.upcoming),
                  label: pfs(locale, _stepKey(_order[i])),
                ),
              ],
            ],
          ),
        ],
      ),
        ),
      ),
    );
  }

  String _stepKey(PrintFlowStep step) => switch (step) {
        PrintFlowStep.source => 'stepSource',
        PrintFlowStep.preview => 'stepPreview',
        PrintFlowStep.setup => 'stepSetup',
        PrintFlowStep.confirm => 'stepConfirm',
        PrintFlowStep.live => 'stepLive',
      };
}

enum _StepState { done, current, upcoming }

class _StepNode extends StatelessWidget {
  const _StepNode({
    required this.index,
    required this.state,
    required this.label,
  });

  final int index;
  final _StepState state;
  final String label;

  @override
  Widget build(BuildContext context) {
    final isCurrent = state == _StepState.current;
    final isDone = state == _StepState.done;
    final color = isCurrent || isDone
        ? TolbaColors.primary
        : Theme.of(context).colorScheme.outline.withValues(alpha: 0.6);

    return AnimatedContainer(
      duration: TolbaMotion.of(context, TolbaMotion.medium),
      curve: TolbaMotion.decelerate,
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          AnimatedContainer(
            duration: TolbaMotion.of(context, TolbaMotion.medium),
            curve: TolbaMotion.spring,
            width: isCurrent ? 26 : 22,
            height: isCurrent ? 26 : 22,
            decoration: BoxDecoration(
              shape: BoxShape.circle,
              color: isCurrent
                  ? TolbaColors.primary
                  : (isDone
                      ? TolbaColors.primary.withValues(alpha: 0.15)
                      : Colors.transparent),
              border: Border.all(color: color, width: isCurrent ? 0 : 1.5),
            ),
            child: Icon(
              isDone
                  ? Icons.check_rounded
                  : (isCurrent ? Icons.edit_rounded : Icons.radio_button_unchecked_rounded),
              size: isDone ? 14 : (isCurrent ? 13 : 8),
              color: isCurrent
                  ? Colors.white
                  : (isDone ? TolbaColors.primary : color),
            ),
          ),
          const SizedBox(height: 4),
          Text(
            label,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(
              fontSize: 10.5,
              fontWeight: isCurrent ? FontWeight.w800 : FontWeight.w600,
              color: isCurrent
                  ? TolbaColors.primary
                  : Theme.of(context).colorScheme.onSurfaceVariant,
            ),
          ),
        ],
      ),
    );
  }
}


/// What a tap on a printer means, in one place, so every list that shows
/// printers behaves the same way.
///
/// The printer becomes the chosen one, and the app goes where that printer is
/// useful right now: into the print flow when a document is already loaded,
/// to the printer's own screen when nothing is waiting to print. Two lists
/// each holding their own copy of this branch is how one of them ends up
/// right and the other wrong.
void openPrinterFromList(
  TolbaBridge bridge,
  String printerId,
  void Function(AppSection) setSection,
) {
  bridge.selectPrinter(printerId);
  setSection(bridge.preview.hasSource
      ? AppSection.printSetup
      : AppSection.printerDetails);
}
