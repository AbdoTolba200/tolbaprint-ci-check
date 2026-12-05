/// The model catalog's answer for one printer, as the screen may use it.
///
/// Rule: a catalog value is never shown as read from the printer. A field survives parsing only if the host
/// labelled it origin "catalog" and fromDevice false. A payload that claims the device itself said something
/// (fromDevice not exactly false) is dropped to the generic state with no values. The generic state carries no
/// values at all: the printer then works from what it reports live.
enum CatalogBadge { generic, modelProfile, verified }

/// A model name the bundled index matched, with nothing behind it: no capability, no count, no image.
class CatalogIdentityVm {
  const CatalogIdentityVm(this.make, this.model);
  final String make;
  final String model;
}

class CatalogFieldVm {
  const CatalogFieldVm(this.key, this.value);
  final String key;
  final String value;
}

class CatalogProfileVm {
  const CatalogProfileVm({
    required this.badge,
    this.source = '',
    this.licenceNote = '',
    this.fields = const [],
    this.trayMapAllowed = false,
    this.identity,
  });

  final CatalogBadge badge;
  final String source;
  final String licenceNote;
  final List<CatalogFieldVm> fields;

  /// Non-null only when the bundled index named the model and no profile was available for it. The badge is
  /// [CatalogBadge.generic] in that case: the index named the model, it did not vouch for the machine.
  final CatalogIdentityVm? identity;

  /// True only when the host's post-probe check compared the profile with the printer and found no disagreement.
  final bool trayMapAllowed;

  /// A name from the index, kept only when the host labelled it catalog data that did not come from the device.
  static CatalogIdentityVm? _identity(Object? raw) {
    if (raw is! Map) return null;
    final model = '${raw['model'] ?? ''}'.trim();
    if (model.isEmpty) return null;
    if (raw['origin'] != 'catalog' || raw['fromDevice'] != false) return null;
    return CatalogIdentityVm('${raw['make'] ?? ''}'.trim(), model);
  }

  static const knownKeys = {
    'technology', 'colour', 'duplex', 'paperSizes', 'trays', 'mediaTypes', 'resolutions', 'speed', 'drivers',
  };

  static const generic = CatalogProfileVm(badge: CatalogBadge.generic);

  factory CatalogProfileVm.fromMap(Map<dynamic, dynamic> m) {
    if (m['fromDevice'] != false) return generic;
    if ('${m['state']}' == 'identity_only') {
      final identity = _identity(m['identity']);
      if (identity == null) return generic;
      return CatalogProfileVm(
        badge: CatalogBadge.generic,
        identity: identity,
        source: '${m['source'] ?? ''}',
      );
    }
    final badge = switch ('${m['state']}') {
      'model_profile' => CatalogBadge.modelProfile,
      'verified' => CatalogBadge.verified,
      _ => CatalogBadge.generic,
    };
    if (badge == CatalogBadge.generic) return generic;
    final raw = m['fields'];
    final fields = <CatalogFieldVm>[];
    if (raw is List) {
      for (final f in raw) {
        if (f is! Map) continue;
        final key = '${f['key'] ?? ''}';
        final value = '${f['value'] ?? ''}'.trim();
        if (!knownKeys.contains(key) || value.isEmpty) continue;
        if (f['origin'] != 'catalog' || f['fromDevice'] != false) continue;
        fields.add(CatalogFieldVm(key, value));
      }
    }
    return CatalogProfileVm(
      badge: badge,
      source: '${m['source'] ?? ''}',
      licenceNote: '${m['licenceNote'] ?? ''}',
      fields: fields,
      trayMapAllowed: m['trayMapAllowed'] == true,
    );
  }
}
