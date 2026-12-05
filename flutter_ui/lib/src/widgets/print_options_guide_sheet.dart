import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/brain_models.dart';
import '../screens/brain_strings.dart';

/// Row 13.3 "Explain Printing Options": a plain sheet that says what each print
/// option means on this printer, and what the app does with every value.
///
/// The answers come from the host (`explainOptions`), which reads the printer's
/// own reported capabilities. No model and no network are involved, and nothing
/// here can change a setting or submit a print.
Future<void> showPrintOptionsGuide(
  BuildContext context, {
  required TolbaBridge bridge,
  required String printerId,
}) {
  if (printerId.trim().isEmpty) return Future<void>.value();
  return showModalBottomSheet<void>(
    context: context,
    isScrollControlled: true,
    showDragHandle: true,
    builder: (_) =>
        _PrintOptionsGuideSheet(bridge: bridge, printerId: printerId),
  );
}

class _PrintOptionsGuideSheet extends StatefulWidget {
  const _PrintOptionsGuideSheet({required this.bridge, required this.printerId});

  final TolbaBridge bridge;
  final String printerId;

  @override
  State<_PrintOptionsGuideSheet> createState() =>
      _PrintOptionsGuideSheetState();
}

class _PrintOptionsGuideSheetState extends State<_PrintOptionsGuideSheet> {
  late final Future<PrintOptionsGuideVm> _future =
      widget.bridge.explainPrintOptions(widget.printerId);

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    return SafeArea(
      child: ConstrainedBox(
        constraints: BoxConstraints(
          maxHeight: MediaQuery.of(context).size.height * 0.85,
        ),
        child: FutureBuilder<PrintOptionsGuideVm>(
          future: _future,
          builder: (context, snapshot) {
            if (snapshot.connectionState == ConnectionState.waiting) {
              return Padding(
                padding: const EdgeInsets.all(28),
                child: Text(bs(lang, 'options.loading')),
              );
            }
            final guide = snapshot.data;
            if (guide == null || !guide.hasContent) {
              return Padding(
                padding: const EdgeInsets.all(28),
                child: Text(bs(lang, 'options.unavailable')),
              );
            }
            return _body(context, lang, guide);
          },
        ),
      ),
    );
  }

  Widget _body(BuildContext context, String lang, PrintOptionsGuideVm guide) {
    final theme = Theme.of(context);
    return ListView(
      shrinkWrap: true,
      padding: const EdgeInsets.fromLTRB(24, 8, 24, 24),
      children: [
        Text(
          bs(lang, 'options.title'),
          style: theme.textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w800),
        ),
        const SizedBox(height: 6),
        Text(bs(lang, 'options.intro'), style: theme.textTheme.bodyMedium),
        const SizedBox(height: 20),
        for (final family in guide.families) ..._family(theme, lang, family),
        if (guide.finishing.isNotEmpty) ..._finishing(theme, lang),
        const SizedBox(height: 12),
        Align(
          alignment: AlignmentDirectional.centerEnd,
          child: TextButton(
            onPressed: () => Navigator.of(context).maybePop(),
            child: Text(bs(lang, 'options.close')),
          ),
        ),
      ],
    );
  }

  List<Widget> _family(ThemeData theme, String lang, OptionFamilyVm family) {
    final title = bs(lang, 'options.family.${family.key}');
    return [
      Padding(
        padding: const EdgeInsets.only(bottom: 6),
        child: Text(
          title.isEmpty ? family.key : title,
          style: theme.textTheme.titleMedium?.copyWith(fontWeight: FontWeight.w800),
        ),
      ),
      for (final value in family.entries) _value(theme, lang, family.key, value),
      const SizedBox(height: 18),
    ];
  }

  Widget _value(
      ThemeData theme, String lang, String familyKey, OptionValueVm value) {
    final label = bs(lang, 'opt.$familyKey.${value.value}');
    final why = bs(lang, 'opt.$familyKey.${value.value}.why');
    final state = _stateLine(lang, familyKey, value);
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            label.isEmpty ? value.value : label,
            style: const TextStyle(fontWeight: FontWeight.w700),
          ),
          if (why.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(top: 2),
              child: Text(why, style: theme.textTheme.bodyMedium),
            ),
          if (state != null)
            Padding(
              padding: const EdgeInsets.only(top: 2),
              child: Text(
                state,
                style: theme.textTheme.bodySmall?.copyWith(
                  color: theme.colorScheme.onSurfaceVariant,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ),
        ],
      ),
    );
  }

  /// One line for the values the app does not send as picked. A value that is
  /// sent as it is says nothing: the meaning line above already covers it.
  String? _stateLine(String lang, String familyKey, OptionValueVm value) {
    switch (value.state) {
      case 'changed':
        final sent = bs(lang, 'opt.$familyKey.${value.sentAs}');
        final line = bs(lang, 'options.state.changed');
        return line.isEmpty ? null : '$line ${sent.isEmpty ? value.sentAs : sent}';
      case 'notListed':
        return bs(lang, 'options.state.notListed');
      case 'notReported':
        return bs(lang, 'options.state.notReported');
      case 'notChecked':
        return bs(lang, 'options.state.notChecked');
      default:
        return null;
    }
  }

  List<Widget> _finishing(ThemeData theme, String lang) {
    final title = bs(lang, 'options.finishingTitle');
    final body = bs(lang, 'options.finishing');
    if (body.isEmpty) return const <Widget>[];
    return [
      Text(
        title,
        style: theme.textTheme.titleMedium?.copyWith(fontWeight: FontWeight.w800),
      ),
      const SizedBox(height: 4),
      Text(body, style: theme.textTheme.bodyMedium),
      const SizedBox(height: 18),
    ];
  }
}
