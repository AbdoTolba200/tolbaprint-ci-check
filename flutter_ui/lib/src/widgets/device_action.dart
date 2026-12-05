import 'package:flutter/material.dart';

/// Spec 51.23: one action per state - print for a confirmed printer, verify for a
/// candidate, ignore for an unknown device - and no decorative buttons.
///
/// This is the Dart twin of `DeviceAction` / `primaryAction` in
/// `core/DiscoveryFingerprint.kt`, written as a pure function so a row cannot grow a
/// second button beside the first: the row asks this for the one action its state
/// allows, and the widget below renders exactly that one control.
///
/// The band strings are the engine's, not display text. An empty band is not a default
/// and not a guess: it means the row carries no band, which is the unknown state, so it
/// takes the unknown state's action.
enum DevicePrimaryAction { print, verify, ignore }

/// The band strings the engine puts on a printer row (`PrinterSummaryVm.confidenceBand`).
const String kBandConfirmedPrinter = 'CONFIRMED_PRINTER';
const String kBandPrinterCandidate = 'PRINTER_CANDIDATE';
const String kBandNotAPrinter = 'NOT_A_PRINTER';

/// 51.23: the single action a device in this state offers.
///
/// A device the user already marked as not a printer keeps the ignore action, so the
/// row never offers print for something the user corrected by hand.
DevicePrimaryAction devicePrimaryActionFor({
  required String confidenceBand,
  bool markedNotAPrinter = false,
}) {
  if (markedNotAPrinter) return DevicePrimaryAction.ignore;
  switch (confidenceBand.trim().toUpperCase()) {
    case kBandConfirmedPrinter:
      return DevicePrimaryAction.print;
    case kBandPrinterCandidate:
      return DevicePrimaryAction.verify;
    default:
      return DevicePrimaryAction.ignore;
  }
}

/// 51.23: the label of the one control. Arabic is the app's first language; English
/// follows the same one-word rule. These live here rather than in the generated
/// localisation files so this patch adds no generated file; moving them is a
/// mechanical follow-up, not a behaviour change.
String devicePrimaryActionLabel(DevicePrimaryAction action, String localeName) {
  final bool arabic = !localeName.toLowerCase().startsWith('en');
  switch (action) {
    case DevicePrimaryAction.print:
      return arabic ? 'طباعة' : 'Print';
    case DevicePrimaryAction.verify:
      return arabic ? 'تحقق' : 'Verify';
    case DevicePrimaryAction.ignore:
      return arabic ? 'تجاهل' : 'Ignore';
  }
}

/// 51.23: what the row says when the action did not take effect. A failed call is
/// reported, never swallowed - a control that silently does nothing is the defect the
/// row exists to prevent.
String deviceActionFailureMessage(DevicePrimaryAction action, String localeName) {
  final bool arabic = !localeName.toLowerCase().startsWith('en');
  switch (action) {
    case DevicePrimaryAction.print:
      return arabic ? 'تعذر بدء الطباعة' : 'Could not start printing';
    case DevicePrimaryAction.verify:
      return arabic ? 'تعذر التحقق من الجهاز' : 'Could not verify this device';
    case DevicePrimaryAction.ignore:
      return arabic ? 'تعذر تجاهل الجهاز' : 'Could not ignore this device';
  }
}

/// 51.23: the one control on a device row.
///
/// [onPressed] is the mechanism for this action and is required: there is no path here
/// that renders a button with nothing behind it. [busy] disables it while its call is
/// in flight so a double tap cannot send two.
class DevicePrimaryActionButton extends StatelessWidget {
  const DevicePrimaryActionButton({
    super.key,
    required this.printerId,
    required this.action,
    required this.localeName,
    required this.onPressed,
    this.busy = false,
  });

  final String printerId;
  final DevicePrimaryAction action;
  final String localeName;
  final Future<void> Function() onPressed;
  final bool busy;

  @override
  Widget build(BuildContext context) {
    final String label = devicePrimaryActionLabel(action, localeName);
    return SizedBox(
      width: double.infinity,
      child: FilledButton(
        key: ValueKey('device-action-$printerId-${action.name}'),
        onPressed: busy ? null : () => onPressed(),
        style: FilledButton.styleFrom(
          backgroundColor: Theme.of(context).colorScheme.primary.withValues(alpha: 0.1),
          foregroundColor: Theme.of(context).colorScheme.primary,
        ),
        child: Text(busy ? '...' : label),
      ),
    );
  }
}
