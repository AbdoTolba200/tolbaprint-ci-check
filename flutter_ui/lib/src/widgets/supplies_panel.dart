import 'dart:convert';

import 'package:flutter/material.dart';

import '../models/app_models.dart';
import '../theme/app_theme.dart';
import 'printer_visual_panel.dart';
import 'premium_widgets.dart';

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

class TrayVm {
  const TrayVm({required this.index, required this.fields});
  final int index;
  final Map<String, String> fields;
}

List<InkLevelVm> parseInkLevels(String inkLevelsJson) {
  Map<String, dynamic>? parsed;
  try {
    final decoded = jsonDecode(inkLevelsJson.isEmpty ? '{}' : inkLevelsJson);
    if (decoded is Map<String, dynamic>) parsed = decoded;
  } catch (_) {
    return const [];
  }
  if (parsed == null || parsed.isEmpty) return const [];
  const meta = {
    'K': ('أسود', Color(0xFF17243A)),
    'C': ('سماوي', Color(0xFF00AECB)),
    'M': ('أرجواني', Color(0xFFD539B5)),
    'Y': ('أصفر', Color(0xFFF2C300)),
  };
  final levels = <InkLevelVm>[];
  for (final entry in meta.entries) {
    final raw = parsed[entry.key];
    final value = raw is num ? raw.toInt() : int.tryParse('$raw');
    levels.add(InkLevelVm(
      key: entry.key,
      label: entry.value.$1,
      color: entry.value.$2,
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
    final inks = parseInkLevels(printer.inkLevelsJson);
    final trays = parseTrays(printer.trayStatusJson);
    final channels = _pviChannels;
    final pviTrays = _pviTrays;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text('الحبر والتونر', style: Theme.of(context).textTheme.titleMedium),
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
          const _UnknownBox(text: 'لم تُبلّغ الطابعة عن مستويات الحبر (Unknown — لا نسب مختلقة).'),
        const SizedBox(height: 18),
        Text('الأدراج والورق', style: Theme.of(context).textTheme.titleMedium),
        const SizedBox(height: 10),
        if (pviTrays.isNotEmpty)
          Column(children: [for (final tray in pviTrays) ...[
            PviTrayCard(tray: tray),
            const SizedBox(height: 8),
          ]])
        else if (trays.isNotEmpty)
          ...trays.map((tray) => _TrayCard(tray: tray))
        else
          const _UnknownBox(text: 'لا توجد بيانات أدراج مُبلغة من الطابعة (Unknown).'),
        const SizedBox(height: 18),
        Text('حالات مرتجلة', style: Theme.of(context).textTheme.titleMedium),
        const SizedBox(height: 10),
        _KeyValueRow(label: 'حالة التونر', value: printer.tonerStatus),
        _KeyValueRow(label: 'حالة الورق', value: printer.paperStatus),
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
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: Row(
        children: [
          SizedBox(
            width: 64,
            child: Text(ink.label, style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w800)),
          ),
          Expanded(
            child: percent == null
                ? Text(
                    'غير معروف (لم تُبلّغ الطابعة)',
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
              textAlign: TextAlign.left,
              style: TextStyle(
                fontSize: 12,
                fontWeight: FontWeight.w800,
                color: percent == null ? Theme.of(context).colorScheme.outline : null,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _TrayCard extends StatelessWidget {
  const _TrayCard({required this.tray});
  final TrayVm tray;

  @override
  Widget build(BuildContext context) {
    return GlassCard(
      padding: const EdgeInsets.all(12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text('الدرج ${tray.index}', style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 13)),
          const SizedBox(height: 6),
          ...tray.fields.entries.map(
            (e) => Padding(
              padding: const EdgeInsets.only(bottom: 2),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text('${e.key}: ',
                      style: TextStyle(
                          fontSize: 12, color: Theme.of(context).colorScheme.outline)),
                  Expanded(child: Text(e.value, style: const TextStyle(fontSize: 12))),
                ],
              ),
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
              value.isEmpty ? 'غير معروف' : value,
              style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
            ),
          ),
        ],
      ),
    );
  }
}
