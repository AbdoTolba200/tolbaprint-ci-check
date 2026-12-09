import 'dart:convert';

import 'package:flutter/material.dart';

import '../models/app_models.dart';
import '../theme/app_theme.dart';
import 'printer_visual_panel.dart';
import 'premium_widgets.dart';
import 'supplies_strings.dart';

/// Screens 07/08 — truthful supplies & trays rendering.
///
/// Honesty rules (Part 1.2 / 8.3 + PVI_DESIGN.md §6):
///  - ink level -1 (RFC 3805 NOT-REPORTED path) renders as "غير معروف", never 0%.
///  - No percentage is invented from sheet counts or raw SNMP values.
///  - Trays without data render "لا توجد بيانات مُبلغة", never "empty".
///  - When a fused visual profile is available its components drive the
///    per-channel cards (real colorHex, PhotoBlack/LightCyan/… all supported);
///    otherwise the legacy K/C/M/Y telemetry path keeps working unchanged.
///  - Source + last-known semantics come from the caller's snapshot; this widget
///    never fabricates metadata it was not given.

class InkLevelVm {
  const InkLevelVm({required this.key, required this.label, required this.color, this.percent});
  final String key;
  final String label;
  final Color color;
  final int? percent; // null = NOT REPORTED
}

/// Output bin as received (SNMP prtOutputTable via the merged status).
/// [state] is one of FULL, NEAR_FULL, READY, UNKNOWN, NOT_REPORTED; anything
/// else is shown as NOT_REPORTED. [freePercent] is null when not reported.
class OutputBinVm {
  const OutputBinVm({required this.name, required this.state, this.freePercent});
  final String name;
  final String state;
  final int? freePercent;
}

class TrayVm {
  const TrayVm({required this.index, required this.fields});
  final int index;
  final Map<String, String> fields;
}

/// [languageCode] picks the channel names; 'ar' stays the default so existing
/// callers and tests are unchanged.
List<InkLevelVm> parseInkLevels(String inkLevelsJson, {String languageCode = 'ar'}) {
  Map<String, dynamic>? parsed;
  try {
    final decoded = jsonDecode(inkLevelsJson.isEmpty ? '{}' : inkLevelsJson);
    if (decoded is Map<String, dynamic>) parsed = decoded;
  } catch (_) {
    return const [];
  }
  if (parsed == null || parsed.isEmpty) return const [];
  const meta = {
    'K': Color(0xFF17243A),
    'C': Color(0xFF00AECB),
    'M': Color(0xFFD539B5),
    'Y': Color(0xFFF2C300),
  };
  final levels = <InkLevelVm>[];
  for (final entry in meta.entries) {
    final raw = parsed[entry.key];
    final value = raw is num ? raw.toInt() : int.tryParse('$raw');
    levels.add(InkLevelVm(
      key: entry.key,
      label: suppliesText(languageCode, entry.key),
      color: entry.value,
      // Anything outside 0..100 (e.g. -1 NOT-REPORTED, -2/-3 sensor states) is Unknown.
      percent: (value != null && value >= 0 && value <= 100) ? value : null,
    ));
  }
  return levels;
}

List<TrayVm> parseTrays(String trayStatusJson) {
  try {
    final decoded = jsonDecode(trayStatusJson.isEmpty ? '[]' : trayStatusJson);
    if (decoded is! List) return const [];
    final trays = <TrayVm>[];
    for (var i = 0; i < decoded.length; i++) {
      final item = decoded[i];
      if (item is Map) {
        if ('${item['kind']}' == 'output') continue; // output bins: parseOutputBins
        trays.add(TrayVm(
          index: i + 1,
          fields: item.map((k, v) => MapEntry('$k', '$v')),
        ));
      }
    }
    return trays;
  } catch (_) {
    return const [];
  }
}

/// Output bins are entries of trayStatusJson with kind == "output"
/// (name, state, freePercent). Never infers FULL: only a received FULL is FULL.
List<OutputBinVm> parseOutputBins(String trayStatusJson) {
  const known = {'FULL', 'NEAR_FULL', 'READY', 'UNKNOWN', 'NOT_REPORTED'};
  try {
    final decoded = jsonDecode(trayStatusJson.isEmpty ? '[]' : trayStatusJson);
    if (decoded is! List) return const [];
    final bins = <OutputBinVm>[];
    for (final item in decoded) {
      if (item is! Map || '${item['kind']}' != 'output') continue;
      final rawState = '${item['state'] ?? ''}'.trim().toUpperCase();
      final fp = item['freePercent'];
      final pct = fp is num ? fp.toInt() : int.tryParse('$fp');
      bins.add(OutputBinVm(
        name: '${item['name'] ?? ''}'.trim(),
        state: known.contains(rawState) ? rawState : 'NOT_REPORTED',
        freePercent: (pct != null && pct >= 0 && pct <= 100) ? pct : null,
      ));
    }
    return bins;
  } catch (_) {
    return const [];
  }
}

class SuppliesPanel extends StatelessWidget {
  const SuppliesPanel({super.key, required this.printer, this.profile});

  final PrinterSummaryVm printer;

  /// Fused visual profile (optional). When `ok`, consumable/tray components
  /// from the model profile drive the cards; when null or failed, the panel
  /// falls back to the legacy telemetry path with identical honesty.
  final VisualProfileVm? profile;

  List<PviComponentVm> get _pviChannels {
    final p = profile;
    if (p == null || !p.ok) return const [];
    return p.components.where((c) => c.isConsumableChannel).toList(growable: false);
  }

  List<PviComponentVm> get _pviTrays {
    final p = profile;
    if (p == null || !p.ok) return const [];
    return p.components.where((c) => c.isTray).toList(growable: false);
  }

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    String t(String k) => suppliesText(lang, k);
    final inks = parseInkLevels(printer.inkLevelsJson, languageCode: lang);
    final trays = parseTrays(printer.trayStatusJson);
    final bins = parseOutputBins(printer.trayStatusJson);
    final channels = _pviChannels;
    final pviTrays = _pviTrays;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Semantics(header: true, child: Text(t('inkTitle'), style: Theme.of(context).textTheme.titleMedium)),
        const SizedBox(height: 10),
        if (channels.isNotEmpty)
          Wrap(
            spacing: 10,
            runSpacing: 10,
            children: [for (final c in channels) PviChannelCard(component: c)],
          )
        else if (inks.isNotEmpty)
          ...inks.map((ink) => _InkBar(ink: ink))
        else
          _UnknownBox(text: t('inkNone')),
        const SizedBox(height: 18),
        Semantics(header: true, child: Text(t('trayTitle'), style: Theme.of(context).textTheme.titleMedium)),
        const SizedBox(height: 10),
        if (pviTrays.isNotEmpty)
          Column(children: [for (final tray in pviTrays) ...[
            PviTrayCard(tray: tray),
            const SizedBox(height: 8),
          ]])
        else if (trays.isNotEmpty)
          ...trays.map((tray) => _TrayCard(tray: tray))
        else
          _UnknownBox(text: t('trayNone')),
        if (bins.isNotEmpty) ...[
          const SizedBox(height: 18),
          Semantics(header: true, child: Text(t('outputTitle'), style: Theme.of(context).textTheme.titleMedium)),
          const SizedBox(height: 10),
          for (final bin in bins) ...[
            OutputBinCard(bin: bin),
            const SizedBox(height: 8),
          ],
        ],
        const SizedBox(height: 18),
        Semantics(header: true, child: Text(t('statusTitle'), style: Theme.of(context).textTheme.titleMedium)),
        const SizedBox(height: 10),
        _KeyValueRow(label: t('tonerStatus'), value: printer.tonerStatus),
        _KeyValueRow(label: t('paperStatus'), value: printer.paperStatus),
      ],
    );
  }
}

class _InkBar extends StatelessWidget {
  const _InkBar({required this.ink});
  final InkLevelVm ink;

  @override
  Widget build(BuildContext context) {
    final percent = ink.percent;
    final lang = Localizations.localeOf(context).languageCode;
    final inkLabelScale = MediaQuery.textScalerOf(context).scale(1).clamp(1.0, TolbaTextScale.widgetCap);
    return Semantics(
      container: true,
      label: ink.label,
      value: percent == null ? suppliesText(lang, 'unknown') : '$percent%',
      child: ExcludeSemantics(
        child: Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: Row(
        children: [
          // Room for the ink name, then an ellipsis: a fixed 64px broke long
          // names one character per line and ignored the user's text size.
          ConstrainedBox(
            constraints: BoxConstraints(
              minWidth: 64 * inkLabelScale,
              maxWidth: 96 * inkLabelScale,
            ),
            child: Text(
              ink.label,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w800),
            ),
          ),
          Expanded(
            child: percent == null
                ? Text(
                    suppliesText(Localizations.localeOf(context).languageCode, 'unknownNotReported'),
                    style: TextStyle(color: Theme.of(context).colorScheme.outline, fontSize: 12),
                  )
                : ClipRRect(
                    borderRadius: BorderRadius.circular(TolbaRadius.sm),
                    child: LinearProgressIndicator(
                      value: percent / 100.0,
                      minHeight: 10,
                      backgroundColor: Theme.of(context).colorScheme.surfaceContainerHighest,
                      valueColor: AlwaysStoppedAnimation<Color>(ink.color),
                    ),
                  ),
          ),
          SizedBox(
            width: 44,
            child: Text(
              percent == null ? '—' : '$percent%',
              textAlign: TextAlign.end, // was physical left: wrong side in RTL
              style: TextStyle(
                fontSize: 12,
                fontWeight: FontWeight.w800,
                color: percent == null ? Theme.of(context).colorScheme.outline : null,
              ),
            ),
          ),
        ],
      ),
        ),
      ),
    );
  }
}

/// The fields a tray actually carries, in the order the card reads them.
/// Nothing is dumped raw: a key the app does not model is not printed at all.
const List<String> _trayRowKeys = [
  'state',
  'levelPercent',
  'mediaName',
  'media', // the host's own paper field, when it sends one
  'mediaType',
  'sourceProtocol',
];

String _trayFieldLabel(String lang, String key) => switch (key) {
      'state' => suppliesText(lang, 'paperStatus'),
      'levelPercent' => suppliesText(lang, 'levelLabel'),
      // no value means the row is not a reported level, so it must not wear
      // the word that claims it was reported.
      'levelPercentUnreported' => suppliesText(lang, 'levelLabelPlain'),
      'mediaName' || 'media' => suppliesText(lang, 'mediaName'),
      'mediaType' => suppliesText(lang, 'mediaType'),
      'sourceProtocol' => suppliesText(lang, 'protocolLabel'),
      _ => key,
    };

String _trayFieldValue(String lang, String key, String raw) {
  final value = raw.trim();
  switch (key) {
    case 'state':
      return switch (value.toUpperCase()) {
        'FULL' => suppliesText(lang, 'outFULL'),
        'NEAR_FULL' => suppliesText(lang, 'outNEAR_FULL'),
        'READY' || 'OK' => suppliesText(lang, 'outREADY'),
        'UNKNOWN' => suppliesText(lang, 'outUNKNOWN'),
        'NOT_REPORTED' || '' => suppliesText(lang, 'outNOT_REPORTED'),
        _ => suppliesText(lang, 'unknown'),
      };
    case 'levelPercent':
      final level = int.tryParse(value);
      // -1 and out-of-range sensor codes are not a level, and 0 is not invented.
      return (level != null && level >= 0 && level <= 100)
          ? '$level%'
          : suppliesText(lang, 'levelNotReported');
    case 'sourceProtocol':
      return value.isEmpty ? suppliesText(lang, 'unknown') : value.toUpperCase();
    default:
      return value.isEmpty ? suppliesText(lang, 'unknown') : value;
  }
}

class OutputBinCard extends StatelessWidget {
  const OutputBinCard({required this.bin});
  final OutputBinVm bin;

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    final cs = Theme.of(context).colorScheme;
    final name = bin.name.isEmpty ? suppliesText(lang, 'outputDefault') : bin.name;
    final stateText = suppliesText(lang, 'out${bin.state}');
    final pct = bin.freePercent;
    final warn = bin.state == 'FULL' || bin.state == 'NEAR_FULL';
    final stateColor = bin.state == 'FULL'
        ? cs.error
        : warn
            ? cs.tertiary
            : cs.outline;
    final spoken = pct == null
        ? '$name, $stateText'
        : '$name, $stateText, ${suppliesText(lang, 'freeSpace')} $pct%';
    return Semantics(
      container: true,
      label: spoken,
      child: ExcludeSemantics(
        child: GlassCard(
          padding: const EdgeInsets.all(12),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Icon(warn ? Icons.warning_amber_rounded : Icons.move_to_inbox_outlined,
                      size: 18, color: stateColor),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(name, style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 13)),
                  ),
                  Text(stateText,
                      style: TextStyle(fontSize: 12, fontWeight: FontWeight.w800, color: stateColor)),
                ],
              ),
              if (pct != null) ...[
                const SizedBox(height: 8),
                ClipRRect(
                  borderRadius: BorderRadius.circular(TolbaRadius.sm),
                  child: LinearProgressIndicator(
                    value: pct / 100.0,
                    minHeight: 8,
                    backgroundColor: cs.surfaceContainerHighest,
                  ),
                ),
                const SizedBox(height: 4),
                Text('${suppliesText(lang, 'freeSpace')}: $pct%',
                    style: TextStyle(fontSize: 11, color: cs.outline)),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

class _TrayCard extends StatelessWidget {
  const _TrayCard({required this.tray});
  final TrayVm tray;

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    // The card title is the name the printer gave this tray, and nothing else.
    // It used to fall back to the read protocol (source), which is a fact about
    // how we read the tray, not what the tray is called. When the device named
    // no tray, the title is a plain "tray" label and the card says so in its
    // own line instead of passing our label off as the device's name.
    final reportedName = (tray.fields['name'] ?? '').trim();
    final name = reportedName.isNotEmpty
        ? reportedName
        : '${suppliesText(lang, 'tray')} ${tray.index}';
    final nameReported = reportedName.isNotEmpty;
    final rows = _trayRowKeys.where(tray.fields.containsKey).toList(growable: false);
    bool levelReported(String raw) {
      final level = int.tryParse(raw.trim());
      return level != null && level >= 0 && level <= 100;
    }

    String labelFor(String key) => key == 'levelPercent' &&
            !levelReported(tray.fields[key] ?? '')
        ? _trayFieldLabel(lang, 'levelPercentUnreported')
        : _trayFieldLabel(lang, key);
    return GlassCard(
      padding: const EdgeInsets.all(12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(name, style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 13)),
          if (!nameReported)
            Padding(
              padding: const EdgeInsets.only(top: 2),
              // Our label is not the device's name, and the card says which one
              // the user is looking at.
              child: Text(
                suppliesText(lang, 'trayNameNotReported'),
                style: TextStyle(
                    fontSize: 11, color: Theme.of(context).colorScheme.outline),
              ),
            ),
          if (rows.isNotEmpty) const SizedBox(height: 6),
          for (final key in rows)
            Padding(
              padding: const EdgeInsets.only(bottom: 2),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text('${labelFor(key)}: ',
                      style: TextStyle(
                          fontSize: 12, color: Theme.of(context).colorScheme.outline)),
                  Expanded(
                    child: Text(_trayFieldValue(lang, key, tray.fields[key] ?? ''),
                        style: const TextStyle(fontSize: 12)),
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }
}

class _UnknownBox extends StatelessWidget {
  const _UnknownBox({required this.text});
  final String text;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: Theme.of(context).colorScheme.surfaceContainerHighest.withValues(alpha: 0.5),
        borderRadius: BorderRadius.circular(TolbaRadius.md),
      ),
      child: Text(
        text,
        style: TextStyle(color: Theme.of(context).colorScheme.outline, fontSize: 12),
      ),
    );
  }
}

class _KeyValueRow extends StatelessWidget {
  const _KeyValueRow({required this.label, required this.value});
  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 4),
      child: Row(
        children: [
          Text('$label: ', style: TextStyle(fontSize: 12, color: Theme.of(context).colorScheme.outline)),
          Expanded(
            child: Text(
              value.isEmpty ? suppliesText(Localizations.localeOf(context).languageCode, 'unknown') : value,
              style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
            ),
          ),
        ],
      ),
    );
  }
}
