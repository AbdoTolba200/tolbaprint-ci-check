import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/job_group_status.dart';
import '../theme/app_theme.dart';
import '../widgets/section_card.dart';
import 'bidi_text.dart';

/// Row 36.4: the parts of a job that was split across printers, during and
/// after completion.
///
/// The spec asks for the pages and copies that are confirmed, unconfirmed and
/// remaining, and for the name of the printer executing each part. Every number
/// here comes from the checkpoint journal: a part whose plan was never recorded
/// says so instead of showing zeros, and a failed part is named as failed rather
/// than folded into "finished".
class JobGroupPartsCard extends StatelessWidget {
  const JobGroupPartsCard({
    super.key,
    required this.status,
    required this.printerName,
    this.localeName = 'ar',
  });

  final JobGroupStatusVm status;

  /// Resolves a printer id to the name the user knows. Returning an empty
  /// string means the printer is no longer in the list, and the row says that
  /// instead of printing a raw id as if it were a name.
  final String Function(String printerId) printerName;

  final String localeName;

  String _t(String key) => _strings[key]?[localeName] ?? _strings[key]?['ar'] ?? '';

  @override
  Widget build(BuildContext context) {
    final parts = status.parts;
    final failed = status.failedParts.length;
    return SectionCard(
      key: const ValueKey('live-group-parts'),
      title: _t('groupPartsTitle'),
      subtitle: _t('groupPartsSub'),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          for (var i = 0; i < parts.length; i++) ...[
            if (i > 0) const SizedBox(height: 10),
            _PartRow(
              part: parts[i],
              name: printerName(parts[i].printerId),
              localeName: localeName,
              strings: _strings,
            ),
          ],
          const SizedBox(height: 10),
          BidiText(
            failed > 0
                ? '${_t('groupPartsFailedPrefix')} $failed ${_t('groupPartsFailedSuffix')}'
                : status.finished
                    ? _t('groupPartsAllClosed')
                    : _t('groupPartsStillOpen'),
            key: const ValueKey('live-group-parts-summary'),
            style: TextStyle(
              fontSize: TolbaType.secondary,
              fontWeight: FontWeight.w700,
              color: failed > 0 ? TolbaColors.error : Theme.of(context).colorScheme.outline,
            ),
          ),
        ],
      ),
    );
  }
}

class _PartRow extends StatelessWidget {
  const _PartRow({
    required this.part,
    required this.name,
    required this.localeName,
    required this.strings,
  });

  final JobGroupPartVm part;
  final String name;
  final String localeName;
  final Map<String, Map<String, String>> strings;

  String _t(String key) => strings[key]?[localeName] ?? strings[key]?['ar'] ?? '';

  String _stage() {
    switch (part.stage) {
      case 'PREPARED':
        return _t('groupStagePrepared');
      case 'SENDING':
        return _t('groupStageSending');
      case 'ACCEPTED':
        return _t('groupStageAccepted');
      case 'PRINTING':
        return _t('groupStagePrinting');
      case 'COMPLETED':
        return _t('groupStageCompleted');
      case 'FAILED':
        return _t('groupStageFailed');
      case 'UNKNOWN':
        return _t('groupStageUnknown');
      default:
        return _t('groupStageUnrecorded');
    }
  }

  @override
  Widget build(BuildContext context) {
    final muted = Theme.of(context).colorScheme.outline;
    // A part with no recorded plan has no counts. Saying "0 remaining" would
    // claim its share is already on paper.
    final counts = part.planKnown
        ? '${_t('groupConfirmed')} ${part.confirmedUnits ?? 0} · '
            '${_t('groupUnconfirmed')} ${part.uncertainUnits ?? 0} · '
            '${_t('groupRemaining')} ${part.remainingUnits ?? 0}'
        : _t('groupCountsNotReported');
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(TolbaSpacing.md),
      decoration: BoxDecoration(
        color: context.tolbaEx.surfaceAlt,
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        border: Border.all(color: context.tolbaEx.hairline),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: BidiText(
                  name.isNotEmpty ? name : _t('groupPrinterUnnamed'),
                  style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 14),
                ),
              ),
              Text(
                _stage(),
                style: TextStyle(
                  fontSize: TolbaType.caption,
                  fontWeight: FontWeight.w800,
                  color: part.failed
                      ? TolbaColors.error
                      : part.uncertain
                          ? TolbaColors.warning
                          : muted,
                ),
              ),
            ],
          ),
          const SizedBox(height: 4),
          BidiText(
            counts,
            style: TextStyle(fontSize: TolbaType.secondary, color: muted),
          ),
        ],
      ),
    );
  }
}

/// Loads the split-job answer for one submission key and renders nothing at all
/// when the host says the job was not split, cannot answer, or records a single
/// part. A card that appears for a job that was never split would be inventing
/// a second printer.
class JobGroupPartsLoader extends StatefulWidget {
  const JobGroupPartsLoader({
    super.key,
    required this.bridge,
    required this.submissionKey,
    required this.printerName,
    this.localeName = 'ar',
  });

  final TolbaBridge bridge;
  final String submissionKey;
  final String Function(String printerId) printerName;
  final String localeName;

  @override
  State<JobGroupPartsLoader> createState() => _JobGroupPartsLoaderState();
}

class _JobGroupPartsLoaderState extends State<JobGroupPartsLoader> {
  JobGroupStatusVm? _status;
  String _loadedFor = '';

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void didUpdateWidget(covariant JobGroupPartsLoader oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.submissionKey != widget.submissionKey) _load();
  }

  Future<void> _load() async {
    final key = widget.submissionKey;
    if (key.isEmpty || key == _loadedFor) return;
    _loadedFor = key;
    JobGroupStatusVm? status;
    try {
      status = await widget.bridge.getJobGroupStatus(key);
    } catch (_) {
      status = null;
    }
    if (!mounted || _loadedFor != key) return;
    setState(() => _status = status);
  }

  @override
  Widget build(BuildContext context) {
    final status = _status;
    if (status == null || !status.isSplit) return const SizedBox.shrink();
    return JobGroupPartsCard(
      status: status,
      printerName: widget.printerName,
      localeName: widget.localeName,
    );
  }
}

/// Bilingual copy for this card, kept beside it so no ARB entry is needed for a
/// surface that exists only while a job is split. 'ar' is the primary UX
/// language; 'en' stays coherent. UI copy only, never user data.
const Map<String, Map<String, String>> _strings = {
  'groupPartsTitle': {
    'ar': 'مقسّمة على أكثر من طابعة',
    'en': 'Split across printers',
  },
  'groupPartsSub': {
    'ar': 'لكل جزء طابعته وعدّاده المسجّل',
    'en': 'Each part has its own printer and its own recorded counts',
  },
  'groupConfirmed': {'ar': 'مؤكدة', 'en': 'confirmed'},
  'groupUnconfirmed': {'ar': 'غير مؤكدة', 'en': 'unconfirmed'},
  'groupRemaining': {'ar': 'متبقية', 'en': 'remaining'},
  'groupCountsNotReported': {
    'ar': 'لم تُسجَّل خطة هذا الجزء — لا أعداد',
    'en': 'This part has no recorded plan — no counts',
  },
  'groupPrinterUnnamed': {
    'ar': 'طابعة لم تعد في القائمة',
    'en': 'A printer that is no longer listed',
  },
  'groupStagePrepared': {'ar': 'مُهيأة', 'en': 'Prepared'},
  'groupStageSending': {'ar': 'قيد الإرسال', 'en': 'Sending'},
  'groupStageAccepted': {'ar': 'مقبولة', 'en': 'Accepted'},
  'groupStagePrinting': {'ar': 'تطبع', 'en': 'Printing'},
  'groupStageCompleted': {'ar': 'مكتملة', 'en': 'Completed'},
  'groupStageFailed': {'ar': 'فشلت', 'en': 'Failed'},
  'groupStageUnknown': {'ar': 'غير محسومة', 'en': 'Uncertain'},
  'groupStageUnrecorded': {'ar': 'بلا مرحلة مسجّلة', 'en': 'No recorded stage'},
  'groupPartsAllClosed': {
    'ar': 'كل الأجزاء مغلقة',
    'en': 'Every part is closed',
  },
  'groupPartsStillOpen': {
    'ar': 'ما زال جزء مفتوحًا',
    'en': 'A part is still open',
  },
  'groupPartsFailedPrefix': {'ar': 'أجزاء فشلت:', 'en': 'Parts failed:'},
  'groupPartsFailedSuffix': {'ar': '— حصتها لم تُطبع', 'en': '— their share did not print'},
};
