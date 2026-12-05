import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';

enum AppSection {
  dashboard,
  discovery,
  discoveryResults,
  printerDetails,
  printSource,
  printSetup,
  presets,
  preview,
  printConfirm,
  shareConfirm,
  liveJob,
  jobDetails,
  jobHistory,
  alerts,
  diagnostics,
  scanCenter,
  savedPrinters,
  manualAdd,
  settings,
  webService,
  aiAssistant,
  help,
  about,
}

/// 50.51: the section a launch shortcut asked for, by its enum name.
///
/// Null for anything the shell does not have. A shortcut whose section is unknown opens nothing; it must never fall
/// back to a default, because the wrong screen under the right label is the defect this row exists to prevent.
AppSection? appSectionFromName(String? name) {
  final String? key = name?.trim();
  if (key == null || key.isEmpty) return null;
  for (final AppSection section in AppSection.values) {
    if (section.name == key) return section;
  }
  return null;
}

class AppDestination {
  const AppDestination({
    required this.section,
    required this.label,
    required this.icon,
    this.group = 'main',
  });

  final AppSection section;
  // Arabic fallback kept for non-widget consumers; the shell resolves labels
  // through [destinationLabel] so they follow the selected language.
  final String label;
  final IconData icon;
  final String group;

  // aiAssistant is NOT in defaultSet: the question screen is reachable only
  // from Settings, and only while a cloud key is saved (KeyGatedAssistant).
  static const defaultSet = [
    // PART 4: the five primary tabs — Home / Printers / Jobs / Files / Settings.
    AppDestination(section: AppSection.dashboard, label: 'الرئيسية', icon: Icons.home_rounded),
    AppDestination(section: AppSection.discoveryResults, label: 'الطابعات', icon: Icons.print_outlined),
    // The الوظائف tab opens the jobs list; the live monitor (liveJob) stays
    // reachable from every job card in the dashboard and the jobs list.
    AppDestination(section: AppSection.jobHistory, label: 'الوظائف', icon: Icons.assignment_outlined),
    AppDestination(section: AppSection.printSource, label: 'الملفات', icon: Icons.folder_open_rounded),
    AppDestination(section: AppSection.settings, label: 'الإعدادات', icon: Icons.settings_rounded),

    // Expert / advanced navigation
    AppDestination(section: AppSection.discovery, label: 'اكتشاف متقدم', icon: Icons.radar_rounded, group: 'secondary'),
    AppDestination(section: AppSection.printerDetails, label: 'تفاصيل الطابعة', icon: Icons.memory_outlined, group: 'secondary'),
    AppDestination(section: AppSection.printSetup, label: 'إعدادات الطباعة', icon: Icons.tune_rounded, group: 'secondary'),
    AppDestination(section: AppSection.presets, label: 'الإعدادات الجاهزة', icon: Icons.bookmarks_outlined, group: 'secondary'),
    AppDestination(section: AppSection.preview, label: 'المعاينة', icon: Icons.preview_outlined, group: 'secondary'),
    AppDestination(section: AppSection.printConfirm, label: 'تأكيد الطباعة', icon: Icons.verified_outlined, group: 'secondary'),
    AppDestination(section: AppSection.alerts, label: 'التنبيهات', icon: Icons.notification_important_outlined, group: 'secondary'),
    AppDestination(section: AppSection.diagnostics, label: 'التشخيص', icon: Icons.health_and_safety_outlined, group: 'secondary'),
    AppDestination(section: AppSection.scanCenter, label: 'مركز المسح', icon: Icons.document_scanner_outlined, group: 'secondary'),
    AppDestination(section: AppSection.savedPrinters, label: 'الطابعات المحفوظة', icon: Icons.bookmark_border_rounded, group: 'secondary'),
    AppDestination(section: AppSection.manualAdd, label: 'إضافة يدويًا', icon: Icons.add_link_rounded, group: 'secondary'),
    AppDestination(section: AppSection.webService, label: 'خدمة الويب', icon: Icons.language_rounded, group: 'secondary'),
    AppDestination(section: AppSection.help, label: 'المساعدة', icon: Icons.help_outline_rounded, group: 'secondary'),
    AppDestination(section: AppSection.about, label: 'عن التطبيق', icon: Icons.info_outline_rounded, group: 'secondary'),
  ];
}

/// Localized label for a destination (follows the app language).
String destinationLabel(AppLocalizations l10n, AppDestination destination) {
  switch (destination.section) {
    case AppSection.dashboard:
      return l10n.navHome;
    case AppSection.discoveryResults:
      return l10n.navPrinters;
    case AppSection.jobHistory:
      return l10n.navJobs;
    case AppSection.printSource:
      return l10n.navFiles;
    case AppSection.settings:
      return l10n.navSettings;
    case AppSection.discovery:
      return l10n.navDiscovery;
    case AppSection.printerDetails:
      return l10n.navPrinterDetails;
    case AppSection.printSetup:
      return l10n.navPrintSetup;
    case AppSection.presets:
      return l10n.navPresets;
    case AppSection.preview:
      return l10n.navPreview;
    case AppSection.printConfirm:
      return l10n.navPrintConfirm;
    case AppSection.liveJob:
      return l10n.navJobs;
    case AppSection.jobDetails:
      return l10n.navJobs;
    case AppSection.alerts:
      return l10n.navAlerts;
    case AppSection.diagnostics:
      return l10n.navDiagnostics;
    case AppSection.scanCenter:
      return 'مركز المسح';
    case AppSection.savedPrinters:
      return l10n.navSavedPrinters;
    case AppSection.manualAdd:
      return l10n.navManualAdd;
    case AppSection.webService:
      return l10n.navWebService;
    case AppSection.aiAssistant:
      return l10n.navAiAssistant;
    case AppSection.help:
      return l10n.navHelp;
    case AppSection.about:
      return l10n.navAbout;
    case AppSection.shareConfirm:
      return l10n.navPrintConfirm;
  }
}
