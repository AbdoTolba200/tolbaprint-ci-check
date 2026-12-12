# Release Signing — Owner Action Required (BLOCKED — EXTERNAL INPUT)

The repository intentionally contains **no** signing key material and no committed secrets.

## Current state
- `app/build.gradle` reads four environment variables and, when all four are present and the keystore is on
  disk, defines `signingConfigs.release` from them and signs the release build with it:
  - `TOLBAPRINT_KEYSTORE_PATH` — filesystem path to the release keystore
  - `TOLBAPRINT_KEYSTORE_PASSWORD`, `TOLBAPRINT_KEY_ALIAS`, `TOLBAPRINT_KEY_PASSWORD`
- There is **no fallback**. If any of the four is absent or the keystore is not at that path, the release
  build fails at `:app/verifyReleaseSigning` with a message naming every missing input. It is never signed
  with the debug key.
- Debug builds and the emulator path are unaffected and need no variables at all.
- The CI job that compiles debug also runs the release guard: "23.1.j: a release build with no signing
  inputs fails, and says what is missing" runs `assembleRelease` with no variables, asserts that it fails,
  asserts that the failure names all four, and then builds debug in the same tree to prove the other half.
- History worth knowing: before this, `signingConfigs.release` was referenced but never defined, so a
  release build with all four variables set was handed a null config and produced an **unsigned** artefact,
  while a release build without them fell back to debug signing. Neither path was what this document said.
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
