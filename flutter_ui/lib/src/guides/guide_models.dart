/// Offline troubleshooting guides. A guide is plain data: an id, the fault
/// keys it answers, the printer category it is written for, and ordered
/// steps. Each step names one bundled drawing ([GuideArt], painted in code,
/// no asset files), one text key in guide_strings.dart or
/// guide_strings_more.dart, and optionally a warning text key.
///
/// Drawings are category-level pictures, not pictures of a real model. They
/// make no claim about where a part sits on any particular printer.
library;

/// The drawings a step can show. Each one is a short animation made in code
/// (see guide_art.dart). It plays once and holds its last frame.
enum GuideArt {
  powerOff,
  openCover,
  pullSheet,
  inspect,
  closeCover,
  loadPaper,
  swapInk,
  swapToner,
  loadRoll,
  wifi,
  ready,
}

/// Printer categories the engine reports in the printer summary key
/// `printerCategory` (lowercase). Anything else means [generic].
enum GuideCategory { generic, inkjet, laser, thermal, label }

/// Reads the engine's `printerCategory` value. Unknown, empty or new values
/// are [GuideCategory.generic]; a receipt printer arrives as `thermal`.
GuideCategory guideCategoryFrom(String? value) {
  switch ((value ?? '').trim().toLowerCase()) {
    case 'inkjet':
      return GuideCategory.inkjet;
    case 'laser':
      return GuideCategory.laser;
    case 'thermal':
    case 'receipt':
      return GuideCategory.thermal;
    case 'label':
      return GuideCategory.label;
  }
  return GuideCategory.generic;
}

class GuideStep {
  const GuideStep(this.textKey, this.art, {this.warnKey});

  /// Key of the step sentence.
  final String textKey;
  final GuideArt art;

  /// Optional key of a warning shown in its own strip above the drawing.
  final String? warnKey;
}

class Guide {
  const Guide({
    required this.id,
    required this.faultKeys,
    required this.steps,
    this.category = GuideCategory.generic,
    this.family = 'ov',
    String? titleKey,
    this.modelKey = '',
  }) : _titleKey = titleKey;

  /// `troubleshoot.<category>.<fault lowercased>` (or `.overview`).
  final String id;

  /// Engine fault keys this guide answers. Empty for the overview.
  final List<String> faultKeys;
  final List<GuideStep> steps;
  final GuideCategory category;

  /// Which "still not working" lines the end card shows.
  final String family;

  /// Set only on a guide that reuses an older text key as its title.
  final String? _titleKey;

  /// Lowercase model name this guide is written for. Empty means it applies
  /// to a whole category. A model guide wins over a category guide.
  final String modelKey;

  /// Key of the screen title (an action, not a diagnosis).
  String get titleKey => _titleKey ?? 'guide.$id.title';

  /// Lines on the "still not working" card.
  List<String> get fallbackKeys =>
      <String>['guide.fb.$family.l1', 'guide.fb.$family.l2', 'guide.fb.l3'];
}

// ---- step lists (shared between guides) ----

const List<GuideStep> _s_inkjet_paper_jammed = <GuideStep>[
  GuideStep('guide.c.off', GuideArt.powerOff, warnKey: 'guide.w.jam'),
  GuideStep('guide.jam.example.s2', GuideArt.openCover),
  GuideStep('guide.jam.s3', GuideArt.pullSheet),
  GuideStep('guide.jam.s4', GuideArt.inspect),
  GuideStep('guide.jam.s5', GuideArt.closeCover),
];

const List<GuideStep> _s_inkjet_paper_empty = <GuideStep>[
  GuideStep('guide.pe.tray.s1', GuideArt.openCover),
  GuideStep('guide.pe.tray.s2', GuideArt.loadPaper),
  GuideStep('guide.pe.tray.s3', GuideArt.loadPaper),
  GuideStep('guide.pe.tray.s4', GuideArt.ready),
];

const List<GuideStep> _s_inkjet_toner_low = <GuideStep>[
  GuideStep('guide.su.inkjet.s1', GuideArt.openCover),
  GuideStep('guide.su.inkjet.s2', GuideArt.swapInk),
  GuideStep('guide.su.inkjet.s3', GuideArt.swapInk),
  GuideStep('guide.su.inkjet.s4', GuideArt.closeCover),
  GuideStep('guide.c.retry', GuideArt.ready),
];

const List<GuideStep> _s_inkjet_printer_offline = <GuideStep>[
  GuideStep('guide.of.s1', GuideArt.ready),
  GuideStep('guide.of.s2', GuideArt.wifi),
  GuideStep('guide.of.s3', GuideArt.powerOff),
  GuideStep('guide.of.s4', GuideArt.wifi),
  GuideStep('guide.of.s5', GuideArt.ready),
];

const List<GuideStep> _s_inkjet_tray_mismatch = <GuideStep>[
  GuideStep('guide.tr.s1', GuideArt.inspect),
  GuideStep('guide.tr.s2', GuideArt.loadPaper),
  GuideStep('guide.tr.s3', GuideArt.ready),
];

const List<GuideStep> _s_laser_paper_jammed = <GuideStep>[
  GuideStep('guide.c.off', GuideArt.powerOff, warnKey: 'guide.w.jam'),
  GuideStep('guide.jam.laser.s2', GuideArt.openCover, warnKey: 'guide.w.hot'),
  GuideStep('guide.jam.laser.s3', GuideArt.pullSheet),
  GuideStep('guide.jam.s4', GuideArt.inspect),
  GuideStep('guide.jam.s5', GuideArt.closeCover),
];

const List<GuideStep> _s_laser_toner_low = <GuideStep>[
  GuideStep('guide.su.laser.s1', GuideArt.powerOff, warnKey: 'guide.w.hot'),
  GuideStep('guide.su.laser.s2', GuideArt.swapToner),
  GuideStep('guide.su.laser.s3', GuideArt.swapToner),
  GuideStep('guide.su.laser.s4', GuideArt.closeCover),
  GuideStep('guide.c.retry', GuideArt.ready),
];

const List<GuideStep> _s_thermal_paper_jammed = <GuideStep>[
  GuideStep('guide.c.off', GuideArt.powerOff, warnKey: 'guide.w.jam'),
  GuideStep('guide.jam.roll.s2', GuideArt.openCover),
  GuideStep('guide.jam.roll.s3', GuideArt.pullSheet),
  GuideStep('guide.jam.roll.s4', GuideArt.loadRoll),
  GuideStep('guide.c.click', GuideArt.closeCover),
];

const List<GuideStep> _s_thermal_paper_empty = <GuideStep>[
  GuideStep('guide.pe.roll.s1', GuideArt.openCover),
  GuideStep('guide.pe.roll.s2', GuideArt.loadRoll),
  GuideStep('guide.pe.roll.s3', GuideArt.closeCover),
  GuideStep('guide.c.retry', GuideArt.ready),
];

const List<GuideStep> _s_thermal_toner_low = <GuideStep>[
  GuideStep('guide.su.roll.s1', GuideArt.inspect),
  GuideStep('guide.su.roll.s2', GuideArt.loadRoll),
  GuideStep('guide.su.roll.s3', GuideArt.inspect, warnKey: 'guide.w.off'),
  GuideStep('guide.c.click', GuideArt.closeCover),
];

const List<GuideStep> _s_thermal_printer_offline = <GuideStep>[
  GuideStep('guide.of.s1', GuideArt.ready),
  GuideStep('guide.of.s2.cable', GuideArt.wifi),
  GuideStep('guide.of.s3', GuideArt.powerOff),
  GuideStep('guide.of.s4', GuideArt.wifi),
  GuideStep('guide.of.s5', GuideArt.ready),
];

const List<GuideStep> _s_label_paper_jammed = <GuideStep>[
  GuideStep('guide.c.off', GuideArt.powerOff, warnKey: 'guide.w.jam'),
  GuideStep('guide.jam.label.s2', GuideArt.openCover),
  GuideStep('guide.jam.label.s3', GuideArt.pullSheet),
  GuideStep('guide.jam.label.s4', GuideArt.loadRoll),
  GuideStep('guide.c.click', GuideArt.closeCover),
];

const List<GuideStep> _s_label_paper_empty = <GuideStep>[
  GuideStep('guide.pe.label.s1', GuideArt.openCover),
  GuideStep('guide.pe.label.s2', GuideArt.loadRoll),
  GuideStep('guide.pe.label.s3', GuideArt.closeCover),
  GuideStep('guide.c.retry', GuideArt.ready),
];

const List<GuideStep> _s_label_toner_low = <GuideStep>[
  GuideStep('guide.su.label.s1', GuideArt.openCover),
  GuideStep('guide.su.label.s2', GuideArt.swapToner),
  GuideStep('guide.su.label.s3', GuideArt.loadRoll),
  GuideStep('guide.c.click', GuideArt.closeCover),
];

const List<GuideStep> _s_generic_paper_jammed = <GuideStep>[
  GuideStep('guide.jam.s1', GuideArt.powerOff, warnKey: 'guide.w.jam'),
  GuideStep('guide.jam.s2', GuideArt.openCover),
  GuideStep('guide.jam.s3', GuideArt.pullSheet),
  GuideStep('guide.jam.s4', GuideArt.inspect),
  GuideStep('guide.jam.s5', GuideArt.closeCover),
];

const List<GuideStep> _s_generic_paper_empty = <GuideStep>[
  GuideStep('guide.pe.g.s1', GuideArt.openCover),
  GuideStep('guide.pe.g.s2', GuideArt.loadPaper),
  GuideStep('guide.su.g.s3', GuideArt.ready),
];

const List<GuideStep> _s_generic_toner_low = <GuideStep>[
  GuideStep('guide.su.g.s1', GuideArt.openCover),
  GuideStep('guide.su.g.s2', GuideArt.swapInk),
  GuideStep('guide.su.g.s3', GuideArt.ready),
];

const List<GuideStep> _s_generic_tray_mismatch = <GuideStep>[
  GuideStep('guide.tr.s1', GuideArt.inspect),
  GuideStep('guide.tr.g.s2', GuideArt.loadPaper),
  GuideStep('guide.tr.s3', GuideArt.ready),
];

const List<GuideStep> _s_generic_overview = <GuideStep>[
  GuideStep('guide.ov.s1', GuideArt.ready),
  GuideStep('guide.ov.s2', GuideArt.openCover),
  GuideStep('guide.ov.s3', GuideArt.wifi),
  GuideStep('guide.ov.s4', GuideArt.powerOff),
];

/// Guides shipped in this build. More are added by appending here and adding
/// their strings; nothing else changes.
const List<Guide> kGuides = <Guide>[
  Guide(id: 'troubleshoot.inkjet.paper_jammed', faultKeys: <String>['PAPER_JAMMED'], steps: _s_inkjet_paper_jammed, category: GuideCategory.inkjet, family: 'jam'),
  Guide(id: 'troubleshoot.inkjet.paper_empty', faultKeys: <String>['PAPER_EMPTY'], steps: _s_inkjet_paper_empty, category: GuideCategory.inkjet, family: 'paper'),
  Guide(id: 'troubleshoot.inkjet.toner_low', faultKeys: <String>['TONER_LOW'], steps: _s_inkjet_toner_low, category: GuideCategory.inkjet, family: 'supply'),
  Guide(id: 'troubleshoot.inkjet.toner_empty', faultKeys: <String>['TONER_EMPTY'], steps: _s_inkjet_toner_low, category: GuideCategory.inkjet, family: 'supply'),
  Guide(id: 'troubleshoot.inkjet.printer_offline', faultKeys: <String>['PRINTER_OFFLINE'], steps: _s_inkjet_printer_offline, category: GuideCategory.inkjet, family: 'offline'),
  Guide(id: 'troubleshoot.inkjet.tray_mismatch', faultKeys: <String>['TRAY_MISMATCH'], steps: _s_inkjet_tray_mismatch, category: GuideCategory.inkjet, family: 'tray'),
  Guide(id: 'troubleshoot.laser.paper_jammed', faultKeys: <String>['PAPER_JAMMED'], steps: _s_laser_paper_jammed, category: GuideCategory.laser, family: 'jam'),
  Guide(id: 'troubleshoot.laser.paper_empty', faultKeys: <String>['PAPER_EMPTY'], steps: _s_inkjet_paper_empty, category: GuideCategory.laser, family: 'paper'),
  Guide(id: 'troubleshoot.laser.toner_low', faultKeys: <String>['TONER_LOW'], steps: _s_laser_toner_low, category: GuideCategory.laser, family: 'supply'),
  Guide(id: 'troubleshoot.laser.toner_empty', faultKeys: <String>['TONER_EMPTY'], steps: _s_laser_toner_low, category: GuideCategory.laser, family: 'supply'),
  Guide(id: 'troubleshoot.laser.printer_offline', faultKeys: <String>['PRINTER_OFFLINE'], steps: _s_inkjet_printer_offline, category: GuideCategory.laser, family: 'offline'),
  Guide(id: 'troubleshoot.laser.tray_mismatch', faultKeys: <String>['TRAY_MISMATCH'], steps: _s_inkjet_tray_mismatch, category: GuideCategory.laser, family: 'tray'),
  Guide(id: 'troubleshoot.thermal.paper_jammed', faultKeys: <String>['PAPER_JAMMED'], steps: _s_thermal_paper_jammed, category: GuideCategory.thermal, family: 'jam'),
  Guide(id: 'troubleshoot.thermal.paper_empty', faultKeys: <String>['PAPER_EMPTY'], steps: _s_thermal_paper_empty, category: GuideCategory.thermal, family: 'paper'),
  Guide(id: 'troubleshoot.thermal.toner_low', faultKeys: <String>['TONER_LOW'], steps: _s_thermal_toner_low, category: GuideCategory.thermal, family: 'supply'),
  Guide(id: 'troubleshoot.thermal.toner_empty', faultKeys: <String>['TONER_EMPTY'], steps: _s_thermal_toner_low, category: GuideCategory.thermal, family: 'supply'),
  Guide(id: 'troubleshoot.thermal.printer_offline', faultKeys: <String>['PRINTER_OFFLINE'], steps: _s_thermal_printer_offline, category: GuideCategory.thermal, family: 'offline'),
  Guide(id: 'troubleshoot.label.paper_jammed', faultKeys: <String>['PAPER_JAMMED'], steps: _s_label_paper_jammed, category: GuideCategory.label, family: 'jam'),
  Guide(id: 'troubleshoot.label.paper_empty', faultKeys: <String>['PAPER_EMPTY'], steps: _s_label_paper_empty, category: GuideCategory.label, family: 'paper'),
  Guide(id: 'troubleshoot.label.toner_low', faultKeys: <String>['TONER_LOW'], steps: _s_label_toner_low, category: GuideCategory.label, family: 'supply'),
  Guide(id: 'troubleshoot.label.toner_empty', faultKeys: <String>['TONER_EMPTY'], steps: _s_label_toner_low, category: GuideCategory.label, family: 'supply'),
  Guide(id: 'troubleshoot.label.printer_offline', faultKeys: <String>['PRINTER_OFFLINE'], steps: _s_thermal_printer_offline, category: GuideCategory.label, family: 'offline'),
  Guide(id: 'troubleshoot.generic.paper_jammed', faultKeys: <String>['PAPER_JAMMED'], steps: _s_generic_paper_jammed, category: GuideCategory.generic, family: 'jam', titleKey: 'guide.jam.title'),
  Guide(id: 'troubleshoot.generic.paper_empty', faultKeys: <String>['PAPER_EMPTY'], steps: _s_generic_paper_empty, category: GuideCategory.generic, family: 'paper'),
  Guide(id: 'troubleshoot.generic.toner_low', faultKeys: <String>['TONER_LOW'], steps: _s_generic_toner_low, category: GuideCategory.generic, family: 'supply'),
  Guide(id: 'troubleshoot.generic.toner_empty', faultKeys: <String>['TONER_EMPTY'], steps: _s_generic_toner_low, category: GuideCategory.generic, family: 'supply'),
  Guide(id: 'troubleshoot.generic.printer_offline', faultKeys: <String>['PRINTER_OFFLINE'], steps: _s_inkjet_printer_offline, category: GuideCategory.generic, family: 'offline'),
  Guide(id: 'troubleshoot.generic.tray_mismatch', faultKeys: <String>['TRAY_MISMATCH'], steps: _s_generic_tray_mismatch, category: GuideCategory.generic, family: 'tray'),
  Guide(id: 'troubleshoot.generic.overview', faultKeys: <String>[], steps: _s_generic_overview, category: GuideCategory.generic, family: 'ov'),
  Guide(id: 'troubleshoot.model.example_x1.paper_jammed', faultKeys: <String>['PAPER_JAMMED'], steps: _s_inkjet_paper_jammed, category: GuideCategory.inkjet, family: 'jam', modelKey: 'example printer x1'),
];

String _norm(String s) =>
    s.toLowerCase().trim().replaceAll(RegExp(r'\s+'), ' ');

/// The guide to show for an engine fault key. Never blank for a real key:
/// 1. a guide written for this exact model (when [model] matches),
/// 2. the guide for this category and fault,
/// 3. the generic guide for the fault,
/// 4. the generic overview.
/// Only the fault key decides. Free text from the engine is never parsed.
/// An empty key gets no guide.
Guide? guideForFault(
  String faultKey, {
  GuideCategory category = GuideCategory.generic,
  String model = '',
}) {
  if (faultKey.isEmpty) return null;
  final m = _norm(model);
  if (m.isNotEmpty) {
    for (final g in kGuides) {
      if (g.modelKey.isNotEmpty &&
          g.modelKey == m &&
          g.faultKeys.contains(faultKey)) {
        return g;
      }
    }
  }
  Guide? generic;
  Guide? overview;
  for (final g in kGuides) {
    if (g.modelKey.isNotEmpty) continue;
    if (g.faultKeys.isEmpty && g.category == GuideCategory.generic) {
      overview = g;
    }
    if (!g.faultKeys.contains(faultKey)) continue;
    if (g.category == category) return g;
    if (g.category == GuideCategory.generic) generic = g;
  }
  return generic ?? overview;
}
