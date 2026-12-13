import 'printer_location_widgets.dart';
import 'capability_summary_card.dart';
import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/printer_name_collision.dart';
import '../models/printer_print_gate.dart';
import '../models/printer_image_policy.dart';
import '../theme/app_theme.dart';
import 'confirm_sheet.dart';
import 'status_badge.dart';
import 'status_chip.dart';
import 'bidi_text.dart';

/// Cluster-local bilingual strings for copy that has no ARB key yet. The ARB
/// files belong to the design agent and are never edited by this cluster —
/// when a key lands there, migrate the usage and delete the entry here.
/// Arabic stays the primary UX language; English stays coherent.
class PrintersClusterStrings {
  PrintersClusterStrings._();

  static bool _isAr(BuildContext context) =>
      Localizations.localeOf(context).languageCode == 'ar';

  static String of(BuildContext context, String key) {
    final ar = _isAr(context);
    return switch (key) {
      // The saved printers screen borrowed the discovery screen's word here and called the saved
      // library "discovered devices". The screen says what it holds, and how many of them are on
      // screen right now.
      'savedCount' => ar ? 'الطابعات المحفوظة ({shown} من {total})' : 'Saved printers ({shown} of {total})',
      'favoriteAdded' => ar ? 'أُضيفت إلى المفضلة' : 'Added to favorites',
      'filtersToggle' => ar ? 'البحث والفلاتر' : 'Search and filters',
      'filtersActive' => ar ? '{n} فلاتر مطبقة' : '{n} filters on',
      'favoriteRemoved' => ar ? 'أُزيلت من المفضلة' : 'Removed from favorites',
      'defaultPrinterSet' => ar ? 'تم تعيين الطابعة الافتراضية' : 'Default printer set',
      'printerDeleted' => ar ? 'تم حذف الطابعة' : 'Printer deleted',
      'opFailed' => ar ? 'تعذر تنفيذ العملية' : 'The operation failed',
      'notesLabel' => ar ? 'ملاحظات (اختياري)' : 'Notes (optional)',
      // Row 50.27: the two things a printer's own profile adds beyond the form - where it stands and
      // what the spot looks like.
      'roomOrRoleLabel' => ar ? 'الدور أو الغرفة (اختياري)' : 'Role or room (optional)',
      'roomOrRoleHelper' => ar
          ? 'مثال: الاستقبال، الطابق الثاني، طابعة الضيوف'
          : 'For example: reception, second floor, the guest printer',
      'placePhotoTitle' => ar ? 'صورة للمكان' : 'Photo of the place',
      'placePhotoHelper' => ar
          ? 'صورة للمكان تساعدك على تمييز هذه الطابعة لاحقًا.'
          : 'A photo of the spot helps you recognize this printer later.',
      'placePhotoAdd' => ar ? 'التقاط صورة' : 'Take a photo',
      'placePhotoRetake' => ar ? 'استبدال الصورة' : 'Replace photo',
      'placePhotoRemove' => ar ? 'إزالة الصورة' : 'Remove photo',
      'placePhotoDenied' => ar
          ? 'لم يُسمح باستخدام الكاميرا، فلم تُحفظ صورة.'
          : 'Camera permission was refused, so no photo was saved.',
      'placePhotoFailed' => ar
          ? 'تعذر التقاط الصورة، فلم تُحفظ صورة.'
          : 'The photo could not be taken, so none was saved.',
      'placePhotoMissing' => ar
          ? 'ملف الصورة لم يعد موجودًا، فلن تُحفظ.'
          : 'The photo file is gone, so it will not be saved.',
      'nameRequired' => ar ? 'يرجى إدخال اسم للطابعة' : 'Please enter a printer name',
      'addAnywayHint' => ar
          ? 'لم يستجب الجهاز للفحص. يمكنك المتابعة بالحفظ — سيتم إثراء بيانات الطابعة لاحقًا.'
          : 'The device did not answer the probe. You can still save it — its data is enriched later.',
      'stageTrackerTitle' => ar ? 'مراحل الفحص' : 'Scan stages',
      'stopScan' => ar ? 'إيقاف الفحص' : 'Stop scan',
      'scanComplete' => ar ? 'اكتملت دورة الاكتشاف.' : 'Discovery cycle finished.',
      'scanStopRequested' => ar ? 'تم إرسال طلب إيقاف الفحص.' : 'Stop request sent.',
      'filterManufacturer' => ar ? 'الشركة المصنعة' : 'Manufacturer',
      // The connection facet's values are host enum keys. They are shown as
      // words, never as the key: "usb" and "network" are not a user's language.
      'connNetwork' => ar ? 'شبكة' : 'Network',
      'connWifi' => ar ? 'شبكة لاسلكية' : 'Wi-Fi',
      'connUsb' => 'USB',
      'connBluetooth' => ar ? 'بلوتوث' : 'Bluetooth',
      'connUnknown' => ar ? 'غير معروف' : 'Unknown',
      'filterConnection' => ar ? 'نوع الاتصال' : 'Connection',
      'savedEmptyFavoritesBody' => ar
          ? 'اضغط نجمة أي طابعة (أو قائمتها) لإضافتها إلى المفضلة.'
          : 'Tap the star on any printer (or its menu) to add it to favorites.',
      'savedEmptyDefaultBody' => ar
          ? 'عيّن طابعة كافتراضية من قائمتها لتظهر هنا.'
          : 'Pin a printer as default from its menu and it shows up here.',
      'detailsOpening' => ar ? 'فتح التفاصيل…' : 'Opening details…',
      // The overflow menu holds details, favorite, set default, rescan, test
      // page and delete, so it is announced by what it is, not by one item.
      'printerMenuTooltip' => ar ? 'إجراءات الطابعة' : 'Printer actions',
      // Row 50.63: the explicit shortcut to the confirm step on the printer's own reported defaults. It says what
      // it does - use the defaults - rather than "print now", because nothing is sent until the person confirms.
      'useDefaults' => ar ? 'استخدم الإعدادات الافتراضية' : 'Use the printer defaults',
      _ => key,
    };
  }
}

/// Returns a copy of [p] with the favorite/default flags overridden for
/// optimistic UI. Everything else passes through untouched; when both
/// overrides are null (or equal to the truth) the same values come back.
PrinterSummaryVm applyPrinterFlags(
  PrinterSummaryVm p, {
  bool? isFavorite,
  bool? isDefault,
}) {
  if (isFavorite == null && isDefault == null) return p;
  return PrinterSummaryVm(
    id: p.id,
    displayName: p.displayName,
    vendor: p.vendor,
    model: p.model,
    family: p.family,
    imageUrl: p.imageUrl,
    imageAssetKey: p.imageAssetKey,
    onlineState: p.onlineState,
    readinessState: p.readinessState,
    confidenceLabel: p.confidenceLabel,
    confidenceBand: p.confidenceBand,
    confidenceScore: p.confidenceScore,
    connectionKind: p.connectionKind,
    primaryProtocol: p.primaryProtocol,
    ipAddress: p.ipAddress,
    lastSeenText: p.lastSeenText,
    hasConsumables: p.hasConsumables,
    hasTrayData: p.hasTrayData,
    hasLiveStatus: p.hasLiveStatus,
    catalogMatchType: p.catalogMatchType,
    catalogMatchConfidence: p.catalogMatchConfidence,
    catalogDisplayLabel: p.catalogDisplayLabel,
    visualRepresentative: p.visualRepresentative,
    statusHint: p.statusHint,
    tonerSummary: p.tonerSummary,
    paperSummary: p.paperSummary,
    liveMessage: p.liveMessage,
    recommendedAction: p.recommendedAction,
    isFavorite: isFavorite ?? p.isFavorite,
    isDefault: isDefault ?? p.isDefault,
    authRequired: p.authRequired,
    hasSavedCredentials: p.hasSavedCredentials,
    authUser: p.authUser,
    inkLevelsJson: p.inkLevelsJson,
    trayStatusJson: p.trayStatusJson,
    printerCategory: p.printerCategory,
    tonerStatus: p.tonerStatus,
    paperStatus: p.paperStatus,
    serialHint: p.serialHint,
    macHint: p.macHint,
    hostName: p.hostName,
    lastStatusDetails: p.lastStatusDetails,
    capabilitiesJson: p.capabilitiesJson,
    documentFormats: p.documentFormats,
    hotspots: p.hotspots,
    notes: p.notes,
  );
}

/// Real bridge-backed overflow-menu actions shared by the discovery-results
/// and saved-printers screens. Every action calls the V2 bridge methods
/// (BRIDGE_CONTRACT_V2.md §2) and surfaces the honest outcome via snackbars /
/// the confirm sheet. The bridge re-ticks its lists after each successful
/// mutation, so the UI refreshes from bridge state — the optimistic favorite
/// override only bridges the round-trip gap.
class PrinterCardActions {
  const PrinterCardActions({
    required this.bridge,
    this.onOpenDetails,
    this.onBusy,
    this.onFavoriteOverride,
  });

  final TolbaBridge bridge;

  /// Details entry: the screen selects the printer and navigates through its
  /// own section mechanism.
  final void Function(PrinterSummaryVm printer)? onOpenDetails;

  /// Per-card loading signal (rescan / test page) — screens show a busy state
  /// on exactly that card.
  final void Function(String printerId, bool busy)? onBusy;

  /// Optimistic favorite flip: called with the temporary value before the
  /// bridge round-trip and reconciled with the final truth afterwards.
  final void Function(String printerId, bool isFavorite)? onFavoriteOverride;

  // Stable values for popup menu entries (never localized — they are keys).
  static const menuDetails = 'details';
  static const menuFavorite = 'favorite';
  static const menuDefault = 'default';
  static const menuRescan = 'rescan';
  static const menuTestPage = 'testPage';
  static const menuDelete = 'delete';

  List<PopupMenuEntry<String>> menuItems(
    BuildContext context,
    PrinterSummaryVm printer,
  ) {
    final l10n = AppLocalizations.of(context);
    // Menu labels sit in Expanded rows so long Arabic copy wraps inside the
    // popup's constrained width instead of overflowing it.
    PopupMenuItem<String> entry(String value, IconData icon, String label,
        {Color? iconColor}) {
      return PopupMenuItem(
        value: value,
        child: Row(
          children: [
            Icon(icon, size: 20, color: iconColor),
            const SizedBox(width: 10),
            Expanded(child: Text(label)),
          ],
        ),
      );
    }

    return [
      entry(menuDetails, Icons.info_outline_rounded, l10n.printerMenuDetails),
      entry(
        menuFavorite,
        printer.isFavorite ? Icons.star_border_rounded : Icons.star_rounded,
        printer.isFavorite ? l10n.printerMenuUnfavorite : l10n.printerMenuFavorite,
        iconColor: printer.isFavorite ? null : TolbaColors.warning,
      ),
      // The core only SETS the default flag (no unset method), so the entry is
      // offered only when it can actually do something.
      if (!printer.isDefault)
        entry(menuDefault, Icons.push_pin_outlined, l10n.printerMenuSetDefault),
      entry(menuRescan, Icons.refresh_rounded, l10n.printerMenuRescan),
      entry(menuTestPage, Icons.print_outlined, l10n.printerMenuPrintTestPage),
      const PopupMenuDivider(),
      entry(
        menuDelete,
        Icons.delete_outline_rounded,
        l10n.printerMenuDelete,
        iconColor: TolbaColors.error,
      ),
    ];
  }

  Future<void> handleSelection(
    BuildContext context, {
    required String value,
    required PrinterSummaryVm printer,
  }) async {
    switch (value) {
      case menuDetails:
        onOpenDetails?.call(printer);
        break;
      case menuFavorite:
        await toggleFavorite(context, printer);
        break;
      case menuDefault:
        await setDefault(context, printer);
        break;
      case menuRescan:
        await rescan(context, printer);
        break;
      case menuTestPage:
        await printTestPage(context, printer);
        break;
      case menuDelete:
        await delete(context, printer);
        break;
    }
  }

  void _snack(BuildContext context, String message) {
    ScaffoldMessenger.of(context)
      ..hideCurrentSnackBar()
      ..showSnackBar(SnackBar(content: Text(message)));
  }

  /// Honest failure snackbars. `available:false` means the installed host
  /// predates the method; otherwise the stable backend error code is shown.
  void _reportFailure(BuildContext context, {required bool available, String error = '', String message = ''}) {
    if (available) {
      final detail = [error, message].where((e) => e.trim().isNotEmpty).join(' — ');
      _snack(
        context,
        detail.isEmpty
            ? PrintersClusterStrings.of(context, 'opFailed')
            : '${PrintersClusterStrings.of(context, 'opFailed')}: $detail',
      );
    } else {
      _snack(context, AppLocalizations.of(context).bridgeFeatureUnavailable);
    }
  }

  /// Optimistic flip first, then reconcile with the backend truth (a failed
  /// call reverts the star; a successful one adopts the returned value).
  Future<void> toggleFavorite(BuildContext context, PrinterSummaryVm printer) async {
    onFavoriteOverride?.call(printer.id, !printer.isFavorite);
    final result = await bridge.toggleFavorite(printer.id);
    final reconciled = result.ok ? result.isFavorite : printer.isFavorite;
    onFavoriteOverride?.call(printer.id, reconciled);
    if (!context.mounted) return;
    if (!result.ok) {
      _reportFailure(context, available: result.available, error: result.error, message: result.message);
      return;
    }
    _snack(
      context,
      result.isFavorite
          ? PrintersClusterStrings.of(context, 'favoriteAdded')
          : PrintersClusterStrings.of(context, 'favoriteRemoved'),
    );
  }

  /// Confirm-free by design (reversible by pinning another printer).
  Future<void> setDefault(BuildContext context, PrinterSummaryVm printer) async {
    final result = await bridge.setDefaultPrinter(printer.id);
    if (!context.mounted) return;
    if (!result.ok) {
      _reportFailure(context, available: result.available, error: result.error, message: result.message);
      return;
    }
    _snack(context, PrintersClusterStrings.of(context, 'defaultPrinterSet'));
  }

  Future<void> rescan(BuildContext context, PrinterSummaryVm printer) async {
    onBusy?.call(printer.id, true);
    final result = await bridge.rescanPrinter(printer.id);
    onBusy?.call(printer.id, false);
    if (!context.mounted) return;
    if (!result.ok) {
      _reportFailure(context, available: result.available, error: result.error, message: result.message);
      return;
    }
    _snack(context, AppLocalizations.of(context).printerRescanSuccess);
  }

  Future<void> printTestPage(BuildContext context, PrinterSummaryVm printer) async {
    onBusy?.call(printer.id, true);
    final result = await bridge.printTestPage(printer.id);
    onBusy?.call(printer.id, false);
    if (!context.mounted) return;
    if (!result.ok) {
      _reportFailure(context, available: result.available, error: result.error, message: result.message);
      return;
    }
    _snack(
      context,
      [
        AppLocalizations.of(context).printerTestPageSent,
        if (result.message.trim().isNotEmpty) result.message,
      ].where((e) => e.trim().isNotEmpty).join(' — '),
    );
  }

  Future<void> delete(BuildContext context, PrinterSummaryVm printer) async {
    final l10n = AppLocalizations.of(context);
    final confirmed = await showConfirmSheet(
      context,
      title: l10n.printerDeleteConfirmTitle,
      message: l10n.printerDeleteConfirmBody,
      confirmLabel: l10n.genericDelete,
      cancelLabel: l10n.genericCancel,
    );
    if (!confirmed || !context.mounted) return;
    final result = await bridge.deletePrinter(printer.id);
    if (!context.mounted) return;
    if (!result.ok) {
      _reportFailure(context, available: result.available, error: result.error, message: result.message);
      return;
    }
    _snack(context, PrintersClusterStrings.of(context, 'printerDeleted'));
  }
}

/// A connection facet value as the user reads it. Unknown kinds are titled
/// rather than shown as the raw key.
String connectionFacetLabel(BuildContext context, String kind) {
  final k = kind.trim().toLowerCase();
  final key = switch (k) {
    'network' || 'lan' || 'ethernet' => 'connNetwork',
    'wifi' || 'wireless' => 'connWifi',
    'usb' => 'connUsb',
    'bluetooth' => 'connBluetooth',
    _ => 'connUnknown',
  };
  return PrintersClusterStrings.of(context, key);
}

/// The fact under a printer's name: its address when the host reported one,
/// or the connection when that is all it knows. Empty when the host reported
/// neither, and then the line is not drawn at all.
String _whereLine(PrinterSummaryVm printer) => printerWhereLabel(printer);

class PrinterCard extends StatelessWidget {
  const PrinterCard({
    super.key,
    required this.printer,
    this.onTap,
    this.compact = false,
    this.simple = false,
    this.action,
    this.actionLabel,
    this.actions,
    this.busy = false,
    this.onPrint,
    this.onUseDefaults,
    this.nameCollision,
  });

  final PrinterSummaryVm printer;
  final VoidCallback? onTap;
  final bool compact;
  final bool simple;

  /// Optional trailing CTA rendered under the card body (kept from the
  /// original API — now actually surfaced by the screens that use it).
  final VoidCallback? action;
  final String? actionLabel;

  /// When provided, the card renders the shared real-bridge overflow menu
  /// ([PrinterCardActions]). Null → no menu (details screen keeps a plain card).
  final PrinterCardActions? actions;

  /// Per-card busy state (rescan / test page in flight for this printer).
  final bool busy;

  /// Row 50.60: the card's primary action is Print. The body still opens the printer - both behaviours, because a
  /// card that makes you open a details screen and then find a menu item before you can print is the complaint the
  /// row was written about. Null means this surface does not offer printing at all, and then nothing is drawn.
  final VoidCallback? onPrint;

  /// Row 50.63: the explicit "print with this printer's own defaults" shortcut. Null when this surface does not
  /// offer it - no document, a device that is not confirmed as a printer, or a printer that is not ready - and
  /// then nothing is drawn. It opens the confirm step; it never prints.
  final VoidCallback? onUseDefaults;

  /// 50.26: the line to draw when another printer carries this one's name, or null. Worded by
  /// [printerNameCollisionText], which also owns the rule that a missing address is said rather than left blank.
  final String? nameCollision;

  /// What the card knows about printing right now. The control is present in every state; when it is not usable the
  /// card says why in words rather than hiding it or letting it claim readiness the printer never reported.
  ({bool ready, String? reason}) _printState(AppLocalizations l10n) {
    switch (printerPrintGate(printer)) {
      case PrinterPrintGate.allowed:
        return (ready: true, reason: null);
      case PrinterPrintGate.offline:
        return (ready: false, reason: l10n.pcPrintOffline);
      case PrinterPrintGate.notReady:
        return (ready: false, reason: l10n.pcPrintNotReady);
    }
  }

  StatusBadgeVariant get _onlineVariant {
    final state = printer.onlineState.toUpperCase();
    if (state == 'ONLINE' || state == 'READY') return StatusBadgeVariant.online;
    if (state.contains('OFFLINE') ||
        state.contains('UNREACHABLE') ||
        state.contains('ERROR') ||
        state.contains('FAILED')) {
      return StatusBadgeVariant.offline;
    }
    if (state.contains('BUSY') || state.contains('PRINTING')) {
      return StatusBadgeVariant.warning;
    }
    return StatusBadgeVariant.unknown;
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final menuActions = actions;
    final hasMenu = menuActions != null;
    final printState = _printState(l10n);
    final printReady = printState.ready;
    final printReason = printState.reason;

    final card = Card(
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(28),
        child: Container(
          decoration: BoxDecoration(
            border: Border.all(
              color: Theme.of(context).colorScheme.outlineVariant.withValues(alpha: 0.3),
              width: 1,
            ),
            borderRadius: BorderRadius.circular(28),
          ),
          child: Padding(
            padding: EdgeInsets.all(compact ? 16 : 24),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    // His frame keeps the printer's picture beside the text (4:3),
                    // so at compact width the frame shrinks rather than moving: the
                    // text column needs the room for the name and the status label,
                    // and a status cut to "حالة غير معرو…" is worse than a smaller
                    // picture.
                    PrinterVisual(
                      printer: printer,
                      size: MediaQuery.sizeOf(context).width < 400 ? 56 : 72,
                    ),
                    SizedBox(width: MediaQuery.sizeOf(context).width < 400 ? 14 : 18),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Row(
                            // Top-aligned, so the favourite star sits on the
                            // name's first line rather than floating beside the
                            // gap between two.
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Expanded(
                                child: BidiText(
                                  printer.displayName,
                                  // A printer's name is its identity: it gets a
                                  // second line rather than being cut to "HP Smart
                                  // Ta…" in the one place the user looks first. The
                                  // second line is only taken when the name needs it.
                                  maxLines: 2,
                                  overflow: TextOverflow.ellipsis,
                                  style: Theme.of(context).textTheme.titleLarge?.copyWith(
                                        fontWeight: FontWeight.w900,
                                        letterSpacing: -0.5,
                                      ),
                                ),
                              ),
                              // Honest state flags: favorite star (filled/hollow)
                              // and the default pin. Empty when not flagged.
                              // The star is the only place "favorite" shows, so
                              // screen readers get it as text when set; the
                              // hollow star is decoration.
                              Semantics(
                                // Its own node, so a reader (and an accessibility
                                // test) hears the flag on its own instead of merged
                                // into the card's tap target.
                                container: printer.isFavorite,
                                label: printer.isFavorite ? l10n.filterFavorites : null,
                                excludeSemantics: true,
                                child: Icon(
                                  printer.isFavorite
                                      ? Icons.star_rounded
                                      : Icons.star_border_rounded,
                                  size: 20,
                                  color: printer.isFavorite
                                      ? TolbaColors.warning
                                      : Theme.of(context).colorScheme.outline,
                                ),
                              ),
                              // The default flag lives in the badge row below, not
                              // next to the name: on a narrow card the fixed-width
                              // chip left the name three characters and still pushed
                              // the row past its width.
                            ],
                          ),
                          if (_whereLine(printer).isNotEmpty) ...[
                            const SizedBox(height: 4),
                            // The title already names the model, so this line
                            // carries what the title cannot: where the printer
                            // is. It used to repeat brand and model joined by a
                            // bullet the font has no glyph for, which rendered
                            // as a solid square and told the user nothing.
                            BidiText(
                              _whereLine(printer),
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                                    color: Theme.of(context).colorScheme.onSurfaceVariant,
                                  ),
                            ),
                          ],
                          if (nameCollision != null && nameCollision!.isNotEmpty) ...[
                            const SizedBox(height: 6),
                            Row(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                const Icon(Icons.warning_amber_rounded, size: 18, color: TolbaColors.warning),
                                const SizedBox(width: 6),
                                Expanded(
                                  child: BidiText(
                                    nameCollision!,
                                    key: const ValueKey('printer-name-collision'),
                                    // Row 75: the warning is carried by the icon and the words, not by the ink. Brand
                                    // warning reads 2.2 to 3.4:1 as text on the app's light background, so the
                                    // sentence takes the theme's secondary text colour and keeps its emphasis by weight.
                                    style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                                          color: Theme.of(context).colorScheme.onSurfaceVariant,
                                          fontWeight: FontWeight.w700,
                                        ),
                                  ),
                                ),
                              ],
                            ),
                          ],
                          PrinterNoteLine(note: printer.notes, localeName: l10n.localeName),
                          const SizedBox(height: 12),
                          Wrap(
                            spacing: 8,
                            runSpacing: 8,
                            children: [
                              if (printer.isDefault)
                                _DefaultChip(label: l10n.filterDefault),
                              StatusBadge(
                                label: _statusLabel(l10n),
                                variant: _onlineVariant,
                              ),
                              if (!simple) ...[
                                // 51.21/51.63: the wording is the app's, resolved from the band the host names. The
                                // host used to send only an Arabic label, so an English card showed an Arabic word. The
                                // band name is in the payload already, so the card translates it; an older host that
                                // sends no band keeps its label rather than losing the chip entirely.
                                if (printer.confidenceLabel.trim().isNotEmpty ||
                                    printer.confidenceBand.trim().isNotEmpty)
                                  StatusChip(
                                    label: _bandWord(l10n),
                                    kind: printer.confidenceBand,
                                  ),
                                // The protocol the card names is the one the job will use. "auto" is
                                // the absence of a choice, not a protocol, and a chip that can only
                                // ever read "auto" is decoration that costs a row of attention.
                                if (printer.primaryProtocol.trim().toLowerCase() != 'auto')
                                  StatusChip(label: printer.primaryProtocol, kind: 'inferred'),
                              ],
                            ],
                          ),
                        ],
                      ),
                    ),
                    if (hasMenu) ...[
                      const SizedBox(width: 4),
                      _CardMenu(actions: menuActions, printer: printer, busy: busy),
                    ],
                  ],
                ),
                // Row 50.60: Print is the thing this card offers first. It is a real target of its own, so the body
                // underneath still opens the printer and a tap on the body never lands on Print by accident. When the
                // card cannot know the printer is ready, the control stays and its caption says why nothing is sent.
                if (onPrint != null) ...[
                  const SizedBox(height: 12),
                  SizedBox(
                    height: 48,
                    width: double.infinity,
                    child: FilledButton.tonalIcon(
                      key: ValueKey('card-print-${printer.id}'),
                      onPressed: printReady ? onPrint : null,
                      icon: const Icon(Icons.print_rounded, size: 20),
                      label: Text(l10n.pcPrint),
                    ),
                  ),
                  if (!printReady) ...[
                    const SizedBox(height: 6),
                    Text(
                      printReason!,
                      key: ValueKey('card-print-reason-${printer.id}'),
                      style: Theme.of(context).textTheme.labelSmall?.copyWith(
                            color: Theme.of(context).colorScheme.onSurfaceVariant,
                          ),
                    ),
                  ],
                ],
                // Row 50.63: the second, explicit way forward. Print above starts the ordinary flow at the file;
                // this one opens the confirm step on the settings the printer itself reported, without the setup
                // screen, and only when the caller has already decided this card may offer it.
                if (onUseDefaults != null) ...[
                  const SizedBox(height: 8),
                  SizedBox(
                    height: 48,
                    width: double.infinity,
                    child: OutlinedButton.icon(
                      key: ValueKey('card-use-defaults-${printer.id}'),
                      onPressed: printReady ? onUseDefaults : null,
                      icon: const Icon(Icons.bolt_rounded, size: 20),
                      label: Text(PrintersClusterStrings.of(context, 'useDefaults')),
                    ),
                  ),
                ],
                // Backend-derived recommended action (M2) — empty means the
                // core found nothing actionable and NOTHING is rendered.
                if (printer.recommendedAction.trim().isNotEmpty) ...[
                  const SizedBox(height: 14),
                  Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Icon(
                        Icons.bolt_rounded,
                        size: 18,
                        color: TolbaColors.warning,
                      ),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Text(
                          printer.recommendedAction,
                          maxLines: 2,
                          overflow: TextOverflow.ellipsis,
                          style: Theme.of(context).textTheme.bodyMedium?.copyWith(height: 1.4),
                        ),
                      ),
                    ],
                  ),
                ],
                if (printer.liveMessage.isNotEmpty || printer.statusHint.isNotEmpty) ...[
                  const SizedBox(height: 14),
                  Container(
                    padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
                    decoration: BoxDecoration(
                      color: Theme.of(context).colorScheme.surfaceContainerHighest.withValues(alpha: 0.5),
                      borderRadius: BorderRadius.circular(16),
                    ),
                    child: Row(
                      children: [
                        Icon(Icons.info_outline_rounded, size: 18, color: Theme.of(context).colorScheme.primary),
                        const SizedBox(width: 10),
                        Expanded(
                          child: BidiText(
                            printer.liveMessage.isNotEmpty ? printer.liveMessage : printer.statusHint,
                            maxLines: 2,
                            overflow: TextOverflow.ellipsis,
                            style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                                  height: 1.4,
                                ),
                          ),
                        ),
                      ],
                    ),
                  ),
                ],
                // Spec 50.17 / 50.58: the plain capability sentence, read from the
                // engine. Only when the card has a bridge to ask.
                if (menuActions != null) ...[
                  const SizedBox(height: 12),
                  CapabilitySummaryCard(
                    key: ValueKey('card-capsum-${printer.id}'),
                    bridge: menuActions.bridge,
                    printerId: printer.id,
                    localeName: Localizations.localeOf(context).languageCode,
                    line: true,
                  ),
                ],
                if (!simple && printer.catalogDisplayLabel.isNotEmpty) ...[
                  const SizedBox(height: 12),
                  Text(
                    printer.visualRepresentative
                        ? l10n.pcVisualIdentityRepresentative(isolateValue(printer.catalogDisplayLabel))
                        : l10n.pcVisualIdentityPrecise(isolateValue(printer.catalogDisplayLabel)),
                    style: Theme.of(context).textTheme.bodySmall?.copyWith(
                          color: Theme.of(context).colorScheme.onSurfaceVariant,
                        ),
                  ),
                ],
                if (action != null && actionLabel != null) ...[
                  const SizedBox(height: 20),
                  SizedBox(
                    width: double.infinity,
                    child: FilledButton(
                      onPressed: action,
                      style: FilledButton.styleFrom(
                        backgroundColor: action == null ? null : Theme.of(context).colorScheme.primary.withValues(alpha: 0.1),
                        foregroundColor: action == null ? null : Theme.of(context).colorScheme.primary,
                      ),
                      child: Text(actionLabel!),
                    ),
                  ),
                ],
              ],
            ),
          ),
        ),
      ),
    );

    // Press feedback: ripple comes from the InkWell above; the scale wrapper
    // is skipped when animations are disabled.
    if (onTap == null || MediaQuery.disableAnimationsOf(context)) return card;
    return _PressScale(child: card);
  }

  String _friendlyReadiness(AppLocalizations l10n, String raw) =>
      printerReadinessLabel(l10n, raw);

  /// 51.63: the band chip's word, in the screen's language.
  ///
  /// The host names the band (CONFIRMED_PRINTER, PRINTER_CANDIDATE, UNKNOWN_DEVICE) and used to send only an
  /// Arabic sentence for it, so an English card read an Arabic word. The band name was already in the payload, so
  /// the card resolves it here. A band this build does not know, or an older host that sends no band at all, keeps
  /// the host's label: a card with no chip would hide the state instead of translating it.
  String _bandWord(AppLocalizations l10n) {
    switch (printer.confidenceBand.trim().toLowerCase()) {
      case 'confirmed_printer':
        return l10n.bandConfirmedPrinter;
      case 'printer_candidate':
        return l10n.bandPrinterCandidate;
      case 'unknown_device':
        return l10n.bandUnknownDevice;
      default:
        return printer.confidenceLabel;
    }
  }

  /// The status pill's word and its colour come from ONE field: the online
  /// state the app was actually told. Readiness only refines what a printer
  /// known to be online can do right now. Before this, the word came from
  /// readiness and the colour from the online state, so a printer reported
  /// offline was drawn red under the word "unknown" — the card claimed a state
  /// the app never observed.
  String _statusLabel(AppLocalizations l10n) {
    final state = printer.onlineState.toUpperCase();
    if (state == 'ONLINE' || state == 'READY') {
      return _friendlyReadiness(l10n, printer.readinessState);
    }
    if (state.contains('OFFLINE') || state.contains('UNREACHABLE')) {
      return l10n.pcStatusUnavailable;
    }
    if (state.contains('ERROR') || state.contains('FAILED')) {
      return l10n.pcStatusNeedsAttention;
    }
    if (state.contains('BUSY') || state.contains('PRINTING')) {
      return l10n.pcStatusBusy;
    }
    return l10n.liveStatusUnknown;
  }

}

/// Small filled pin chip for the default printer — distinct from StatusBadge
/// so "default" never reads like a connection state.
class _DefaultChip extends StatelessWidget {
  const _DefaultChip({required this.label});

  final String label;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
      decoration: BoxDecoration(
        color: TolbaColors.primary.withValues(alpha: 0.12),
        borderRadius: BorderRadius.circular(100),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          const Icon(Icons.push_pin_rounded, size: 12, color: TolbaColors.primary),
          const SizedBox(width: 4),
          Flexible(
            child: Text(
              label,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(
                fontSize: 10.5,
                fontWeight: FontWeight.w800,
                color: TolbaColors.accentTextOf(context),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// Overflow menu for one printer card. While [busy], the trigger shows a
/// spinner instead of the dots so the user sees exactly which card is working.
class _CardMenu extends StatelessWidget {
  const _CardMenu({required this.actions, required this.printer, required this.busy});

  final PrinterCardActions actions;
  final PrinterSummaryVm printer;
  final bool busy;

  @override
  Widget build(BuildContext context) {
    if (busy) {
      return const Padding(
        padding: EdgeInsets.all(12),
        child: SizedBox(
          width: 18,
          height: 18,
          child: CircularProgressIndicator(strokeWidth: 2.2),
        ),
      );
    }
    return PopupMenuButton<String>(
      icon: const Icon(Icons.more_vert_rounded),
      tooltip: PrintersClusterStrings.of(context, 'printerMenuTooltip'),
      onSelected: (value) => actions.handleSelection(
        context,
        value: value,
        printer: printer,
      ),
      itemBuilder: (context) => actions.menuItems(context, printer),
    );
  }
}

/// Subtle press feedback: scales to 0.985 while pressed. Finite,
/// event-driven — settles fine in tests.
class _PressScale extends StatefulWidget {
  const _PressScale({required this.child});

  final Widget child;

  @override
  State<_PressScale> createState() => _PressScaleState();
}

class _PressScaleState extends State<_PressScale> {
  bool _pressed = false;

  @override
  Widget build(BuildContext context) {
    return Listener(
      behavior: HitTestBehavior.translucent,
      onPointerDown: (_) => setState(() => _pressed = true),
      onPointerUp: (_) => setState(() => _pressed = false),
      onPointerCancel: (_) => setState(() => _pressed = false),
      child: AnimatedScale(
        scale: _pressed ? 0.985 : 1,
        duration: TolbaMotion.of(context, TolbaMotion.instant),
        curve: Curves.easeOut,
        child: widget.child,
      ),
    );
  }
}


/// The list card's label for a printer state. An empty or unmapped state is
/// not a fault: nothing has been confirmed yet, so it reads as unknown instead
/// of claiming the printer needs attention. The details header words the same
/// state through [printerOnlineLabelFor]; printer_state_agreement_test.dart
/// pins the two to the same string.
String printerReadinessLabel(AppLocalizations l10n, String raw) {
  final value = raw.toLowerCase();
  if (value.contains('ready') || value.contains('online') || value.contains('جاه')) {
    return l10n.pcStatusReady;
  }
  if (value.contains('busy') || value.contains('printing')) return l10n.pcStatusBusy;
  // Spec 50.59: error and unavailable are different states.
  if (value.contains('error') || value.contains('fault')) {
    return l10n.pcStatusNeedsAttention;
  }
  if (value.contains('offline')) return l10n.pcStatusUnavailable;
  return l10n.liveStatusUnknown;
}
/// Width over height of the printer picture on every surface that shows it: the printer card and
/// the printer screen's panel. The placeholder uses the same box.
const double kPrinterImageAspect = 4 / 3;

/// Printer image with the shared catalog icon fallback (used by the printer
/// card and the dashboard hero card — single source, never duplicated).
/// Network images ride Flutter's default image cache and fade in on the first
/// frame; any load error degrades to the catalog icon, never a broken tile.
class PrinterVisual extends StatelessWidget {
  const PrinterVisual({super.key, required this.printer, this.size = 72});

  final PrinterSummaryVm printer;
  final double size;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;

    final icon = switch (printer.imageAssetKey) {
      'label-thermal' => Icons.receipt_long_rounded,
      'photo-pixma' => Icons.photo_camera_front_rounded,
      'mfp-enterprise' => Icons.print_rounded,
      _ => Icons.local_printshop_rounded,
    };

    final fallbackIcon = Icon(icon, size: size * 0.47, color: scheme.onSurfaceVariant);
    final disableAnimations = MediaQuery.disableAnimationsOf(context);
    // The same picture rules as the printer screen's panel: a brand wordmark, a plain-http URL or a source the app
    // cannot back is not a picture of this printer, so the card shows its icon rather than a lie in miniature.
    final photoUrl = showablePrinterPhotoUrl(
      url: printer.imageUrl,
      source: 'official',
      hostVouches: true,
      checkedAtMs: printer.imageCheckedAtMs,
    );

    // One frame for the image and its placeholder: [size] wide, [kPrinterImageAspect] ratio, one
    // neutral background. The whole picture shows (contain), never cropped.
    return SizedBox(
      width: size,
      child: AspectRatio(
        aspectRatio: kPrinterImageAspect,
        child: DecoratedBox(
          key: const Key('printer-image-frame'),
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(20),
            color: scheme.surfaceContainerHighest,
          ),
          child: ClipRRect(
            borderRadius: BorderRadius.circular(20),
            child: photoUrl != null
                ? Image.network(
                    photoUrl,
                    fit: BoxFit.contain,
                    // Decode at display size — full-res catalog rasters would
                    // otherwise be decoded on every card build (memory + jank).
                    cacheWidth: (size * MediaQuery.devicePixelRatioOf(context))
                        .round()
                        .clamp(96, 256),
                    // Hero fade-in on the first delivered frame (skipped when
                    // animations are off).
                    frameBuilder: disableAnimations
                        ? null
                        : (context, child, frame, wasSyncLoaded) {
                            if (wasSyncLoaded) return child;
                            return AnimatedOpacity(
                              opacity: frame == null ? 0 : 1,
                              duration: TolbaMotion.of(context, TolbaMotion.medium),
                              curve: TolbaMotion.decelerate,
                              child: child,
                            );
                          },
                    errorBuilder: (_, __, ___) => Center(child: fallbackIcon),
                  )
                : Center(child: fallbackIcon),
          ),
        ),
      ),
    );
  }
}
