import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../dialect/dialect_rebuild.dart';
import '../models/fault_next_fix_vm.dart';
import 'fault_web_animation.dart';

/// The copy this block adds. Kept here, like the database source label, so this change adds no key to
/// the shared string table and touches no parity test or dialect map. The Arabic needs a native review
/// pass like the rest of the marked copy.
const Map<String, Map<String, String>> _copy = <String, Map<String, String>>{
  'ar': <String, String>{
    'notFixed': 'المشكلة لسه موجودة',
    'tried': 'جرّبت قبل كده',
    'searching': 'بندوّر على حل على الإنترنت…',
    'unconfirmed': 'حل من الإنترنت: مش متأكدين منه',
    'unconfirmedWhy': 'متجاب من صفحة الشركة المصنّعة، ومحتاج تتأكد إنه ينطبق على طابعتك.',
    'dismiss': 'إخفاء',
    'offline': 'مفيش إنترنت على الموبايل، فمش قادرين ندوّر على حل.',
    'nofix': 'ملقيناش حل للمشكلة دي على الإنترنت.',
    'handoff': 'تواصل مع دعم الشركة المصنّعة.',
    'nextLocal': 'حل تاني من جدول الأعطال',
    'exhausted': 'جرّبت كل الحلول المتاحة للمشكلة دي ومفيش حاجة نفعت.',
  },
  'en': <String, String>{
    'notFixed': 'That did not work',
    'tried': 'Already tried',
    'searching': 'Looking for a fix online…',
    'unconfirmed': 'Found online - unconfirmed',
    'unconfirmedWhy':
        'Read from the maker page. Check it applies to your printer before acting on it.',
    'dismiss': 'Hide',
    'offline': 'This printer is not online, so there is no web search to run.',
    'nofix': 'No fix for this fault was found online.',
    'handoff': 'Contact the maker support.',
    'nextLocal': 'Another fix from the error-code table',
    'exhausted': 'Every fix for this fault has been tried and none worked.',
  },
};

String _t(String lang, String key) => _copy[lang]?[key] ?? _copy['en']![key]!;

/// What the fault panel offers after the first fix: "that did not work", the fixes already tried, and -
/// once the maker's table has nothing left - the web answer, always marked unconfirmed.
///
/// The rules this holds:
///  * The first fix is not this widget's to replace. It stays drawn above, untouched, for as long as the
///    panel is open; this block only adds below it.
///  * What has been tried is what decides the next offer, so `tried` travels to the host on every press
///    and is never reconstructed from what is on screen.
///  * The web is asked only when the host says no untried maker-table fix remains, and the host is the
///    one that asks it. This block never fetches anything itself.
///  * A web fix is never drawn without the unconfirmed marker, and the user can dismiss it.
class FaultEscalationBlock extends StatefulWidget {
  const FaultEscalationBlock({
    super.key,
    required this.bridge,
    required this.firstFixKey,
    this.jobId,
    this.printerId = '',
  });

  final TolbaBridge bridge;

  /// The key of the fix already on screen (the database record's reference). Recorded as tried the
  /// first time the user says it did not work.
  final String firstFixKey;

  final String? jobId;
  final String printerId;

  @override
  State<FaultEscalationBlock> createState() => _FaultEscalationBlockState();
}

class _FaultEscalationBlockState extends State<FaultEscalationBlock> with DialectRebuild<FaultEscalationBlock> {
  final List<String> _tried = <String>[];
  FaultNextFixVm _next = const FaultNextFixVm.none();
  bool _searching = false;
  bool _dismissed = false;

  Future<void> _notFixed() async {
    final current = _next.fixKey.isNotEmpty ? _next.fixKey : widget.firstFixKey;
    if (!_tried.contains(current)) _tried.add(current);
    setState(() {
      _searching = true;
      _dismissed = false;
    });
    FaultNextFixVm r;
    try {
      r = await widget.bridge.faultNextFix(
        jobId: widget.jobId,
        printerId: widget.printerId,
        tried: List<String>.unmodifiable(_tried),
      );
    } catch (_) {
      r = const FaultNextFixVm.none();
    }
    if (!mounted) return;
    setState(() {
      _searching = false;
      _next = r;
    });
  }

  /// One answer. A web answer sits in its own card with a tertiary edge and the marker first; a table
  /// answer is drawn bare, as before. The marker is built here, in the same branch as the steps and
  /// outside [FaultWebReveal], so no frame of the arrival can show web steps without it.
  Widget _fixCard(String lang, ColorScheme scheme, FaultNextFixVm next) {
    final content = Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (next.isUnconfirmed) ...[
          Text(
            _t(lang, 'unconfirmed'),
            key: const Key('fault-web-unconfirmed'),
            style: TextStyle(fontSize: 12, fontWeight: FontWeight.w800, color: scheme.error),
          ),
          const SizedBox(height: 2),
          Text(
            _t(lang, 'unconfirmedWhy'),
            key: const Key('fault-web-unconfirmed-why'),
            style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant),
          ),
        ] else ...[
          Text(_t(lang, 'nextLocal'),
              key: const Key('fault-next-local'),
              style: const TextStyle(fontWeight: FontWeight.w700)),
        ],
        if (next.meaning(lang).isNotEmpty) ...[
          const SizedBox(height: 4),
          _reveal(next, 0, Text(next.meaning(lang), key: const Key('fault-web-meaning'))),
        ],
        for (final step in next.steps(lang).asMap().entries) ...[
          const SizedBox(height: 4),
          _reveal(
            next,
            step.key + 1,
            Row(
              key: Key('fault-web-step-${step.key}'),
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('${step.key + 1}. '),
                Expanded(child: Text(step.value)),
              ],
            ),
          ),
        ],
        if (next.isUnconfirmed)
          Align(
            alignment: AlignmentDirectional.centerStart,
            child: TextButton(
              key: const Key('fault-web-dismiss'),
              onPressed: () => setState(() => _dismissed = true),
              child: Text(_t(lang, 'dismiss')),
            ),
          ),
      ],
    );
    if (!next.isUnconfirmed) return content;
    return Container(
      key: const Key('fault-web-card'),
      padding: const EdgeInsetsDirectional.fromSTEB(10, 8, 8, 4),
      decoration: BoxDecoration(
        color: scheme.tertiary.withValues(alpha: 0.07),
        border: BorderDirectional(start: BorderSide(color: scheme.tertiary, width: 3)),
      ),
      child: content,
    );
  }

  /// Only a web answer animates in. A table answer is drawn at once, as before.
  Widget _reveal(FaultNextFixVm next, int index, Widget child) =>
      next.isUnconfirmed ? FaultWebReveal(index: index, child: child) : child;

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    final scheme = Theme.of(context).colorScheme;
    final next = _next;
    // The host sends the words for what was tried. Keys stay in _tried, which is what the bridge gets.
    final triedLabels = next.triedLabels(lang);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (triedLabels.isNotEmpty) ...[
          const SizedBox(height: 10),
          Text(_t(lang, 'tried'),
              key: const Key('fault-tried-title'),
              style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: scheme.onSurfaceVariant)),
          for (final label in triedLabels.asMap().entries) ...[
            const SizedBox(height: 2),
            Row(
              key: Key('fault-tried-${label.key}'),
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text('• '),
                Expanded(child: Text(label.value, style: TextStyle(color: scheme.onSurfaceVariant))),
              ],
            ),
          ],
        ],
        const SizedBox(height: 8),
        Align(
          alignment: AlignmentDirectional.centerStart,
          child: TextButton(
            key: const Key('fault-not-fixed'),
            onPressed: _searching ? null : _notFixed,
            child: Text(_t(lang, 'notFixed')),
          ),
        ),
        if (_searching) ...[
          const SizedBox(height: 4),
          Row(
            key: const Key('fault-web-searching'),
            children: [
              const FaultWebSearchAnimation(),
              const SizedBox(width: 8),
              Expanded(child: Text(_t(lang, 'searching'))),
            ],
          ),
        ],
        if (!_searching && next.isOffline) ...[
          const SizedBox(height: 4),
          Text(_t(lang, 'offline'), key: const Key('fault-web-offline')),
        ],
        if (!_searching && next.isExhausted) ...[
          const SizedBox(height: 4),
          Text(_t(lang, 'exhausted'), key: const Key('fault-exhausted')),
          const SizedBox(height: 2),
          Text(_t(lang, 'handoff'), key: const Key('fault-web-handoff')),
        ],
        if (!_searching && next.isNoFix) ...[
          const SizedBox(height: 4),
          Text(_t(lang, 'nofix'), key: const Key('fault-web-nofix')),
          const SizedBox(height: 2),
          Text(_t(lang, 'handoff'), key: const Key('fault-web-handoff')),
        ],
        if (!_searching && next.isFound && !_dismissed) ...[
          const SizedBox(height: 8),
          _fixCard(lang, scheme, next),
        ],
      ],
    );
  }
}
