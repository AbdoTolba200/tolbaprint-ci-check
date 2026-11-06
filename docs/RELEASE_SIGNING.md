# Release Signing — Owner Action Required (BLOCKED — EXTERNAL INPUT)

The repository intentionally contains **no** signing key material and no committed secrets.

## Current state
- `app/build.gradle` historically signed release builds with the debug keystore (self-admitted TEST-ONLY).
- Wave 6 replaces this with an env-driven configuration (see `app/build.gradle` release block):
  - `TOLBAPRINT_KEYSTORE_PATH` — filesystem path to the release keystore
  - `TOLBAPRINT_KEYSTORE_PASSWORD`, `TOLBAPRINT_KEY_ALIAS`, `TOLBAPRINT_KEY_PASSWORD`
  - When any of these is missing, `bundleRelease`/`assembleRelease` falls back to the debug signing **with a loud build warning** so local builds still work while CI/production require the real key.
- CI release job is pre-written but commented out in `.github/workflows/ci.yml` (secrets: `TOLBAPRINT_KEYSTORE_B64`, `TOLBAPRINT_KEYSTORE_PASSWORD`, `TOLBAPRINT_KEY_ALIAS`, `TOLBAPRINT_KEY_PASSWORD`).

## What the owner must provide (one-time)
1. A release keystore (JKS/PKCS12). If one must be created:
   `keytool -genkeypair -v -keystore tolbaprint-release.keystore -alias tolbaprint -keyalg RSA -keysize 4096 -validity 10000`
   Store it OFF-repository (password manager / secure drive).
2. Provide the four secret values to CI (GitHub → Settings → Secrets) and/or export them locally when building releases:
   - `TOLBAPRINT_KEYSTORE_B64` (base64 of the .keystore file) — CI only
   - `TOLBAPRINT_KEYSTORE_PATH` — local builds only
   - the two passwords and the alias
3. **Keep the keystore + passwords backed up** — losing them forfeits app-signature continuity for store updates.

## Upgrade-signature note
`versionCode 6` devices received debug-signed builds; a real release key means existing installs must be **uninstalled** before installing the signed release (signature mismatch). Communicate this in release notes (one-time migration).
