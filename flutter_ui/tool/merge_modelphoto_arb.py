#!/usr/bin/env python3
"""Row 52.11: merge modelPhoto* keys into lib/l10n/app_{ar,en}.arb.
Idempotent. Run from flutter_ui/ AFTER all other patches are applied, then
run `flutter gen-l10n` (template is app_ar.arb; generated app_localizations*.dart
are checked in, so regenerate and commit them). Done as a script, not an arb
edit in the patch, so it cannot conflict with other builders' arb changes."""
import json
for loc in ('ar', 'en'):
    p = f'lib/l10n/app_{loc}.arb'
    d = json.load(open(p, encoding='utf-8'))
    d.update(json.load(open(f'tool/modelphoto_{loc}.json', encoding='utf-8')))
    json.dump(d, open(p, 'w', encoding='utf-8'), ensure_ascii=False, indent=2)
    open(p, 'a').write('\n')
