# TolbaPrint Final Release

This package represents the consolidated Android-only final source branch for TolbaPrint.

## Included in this final source
- Room database for printers and job history
- DataStore for persistent app settings
- Discovery flow with RAW/IPP/LPD/Web probes and vendor hints
- Printer detail screens, health summary, presets, fallback logic and recent history
- Share/Open With integration from Android apps
- Android Print Framework adapter and dispatcher for single-file print path
- Quick Print home-screen widget scaffold
- Foreground print task service scaffold for long-running visible operations
- Import/export and backup/restore for printers and jobs
- App branding and icon for TolbaPrint
- Credit line: Abdul-Rahman Tolba Mohamed

## Honest notes
- SNMP and mDNS are still best-effort lightweight implementations in this source tree, not vendor-certified enterprise integrations.
- Android widget/service/framework code is added in a compile-oriented way, but still benefits from device-side validation on a real Android SDK/device matrix.
- For Play Store release, a final pass on permissions, notification behavior, app signing and QA on real devices is still recommended.
