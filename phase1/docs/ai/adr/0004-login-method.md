# ADR 0004: Accounts and login

Status: **Accepted: no accounts.** Owner decisions of 2 Dec 2026: no account for now (decision 2), then the architecture clarification at 10:39pm: the phone learns locally, and the cloud exists to train the shared model generally and to link the app generally, with no accounts for using the app. No-accounts is therefore the design, not a postponement.

## Context

An account would only be needed so a cloud row can belong to one user. The owner's architecture has no per-user cloud data. The cloud holds contributions to the shared model and general app information (model manifest, app config), nothing tied to a person. See ADR 0003.

Verified on 2 Dec 2026 and kept for the record (https://supabase.com/docs/guides/auth/rate-limits): the built-in Supabase email provider allows 2 emails per hour for the whole project, so any later email login would also need custom SMTP.

## Decision

- No sign-up, no login screens, no Supabase Auth users, no user_id anywhere in cloud tables.
- The app reaches the cloud with the public anon key only. The service role key never ships in the app and never goes in git.
- Learned memory stays only in `tolbaprint_brain.db` on the phone.

Consequences:

- **No cloud copy of the learned memory exists, and none is planned.** The brain database is excluded from both `backup_rules.xml` and `data_extraction_rules.xml`, on purpose, so memory does not survive a phone change or reinstall.
- **A local export and import file is the only continuity path.** That makes it more important, not less. It is specified below.
- **A contribution cannot be tied to a person or a device.** That removes per-user policy as a way to control abuse. Abuse control moves to the Edge Function and to shape validation. This is a risk with a mitigation, written in ADR 0003.
- A contribution also cannot be withdrawn by "user", because the cloud does not know the user. ADR 0003 proposes a random per-contribution receipt as the only link.

## Local export and import (priority raised)

Purpose: let the user move his learned words and preferences to a new phone, or back them up, with no account.

What the export file must contain (all from the v2 schema in `docs/ai/LOCAL_SCHEMA_V2.md`):

- `user_learning_profile` (the learning switch state and schema version).
- `user_term`: every non-deleted row, all columns.
- Learned phrases (the rows `PhraseLearning` keeps) with their field diffs, quality, accept and reject counts. **No embeddings.** They are derived and are recomputed on import.
- `glossary` and `pref_prior` rows.
- Header: `export_version`, the database schema version it came from, app version, created-at time.

What it must not contain: `past_print`, `cache`, `audit`, `learning_event`, embeddings, printer credentials, anything from `AppDatabase`. `past_print` and `learning_event` are dropped because they are per-device history, not learned meaning.

Round-trip rule: **the file must import into the same v2 schema it was exported from, and export, wipe, import, export again must give the same content** (ignoring the created-at header). That is the acceptance test for this feature.

Import rules:

- The file is untrusted input. Every term and phrase goes back through `PiiCleaner`, `PhraseCleaner` and the closed `canonical_key` check before it is stored. A row that fails is skipped and counted, never stored.
- Merge by id with the same last-writer-wins by `updated_at` rule proposed in ADR 0003, so importing an older file never overwrites newer local rows.
- Show a preview (counts) and require confirmation. Import never turns learning on if the user switch is off.
- Use the Android system file picker, so no new storage permission is needed.

Conflicts with existing code, recorded so they are decided on purpose:

- `LearningStore.exportJson` deliberately **never** includes learned typed phrases, even when the user approves an export ("learned behaviour, not data he chose to export"). This new feature must be a separate, explicitly user-started backup action. It must not change what the existing export does.
- The export holds the user's own words, so the file is sensitive. Whether to encrypt it with a passphrase or write it plain with a warning is **open**. Not decided here.
- `pref_prior.scope` is a printer id. Printer ids on a new phone may differ. Whether to drop printer-scoped rows or remap them after rediscovery is **open**; it needs a look at how ids are produced.
- Where the file may be saved (Drive, local storage) is the user's choice through the picker. It is not uploaded by the app.

## Option A (alternative, recorded only): email one-time code or magic link with custom SMTP

Gives an account that follows the user across devices, and would allow per-user sync. Needs an external SMTP provider (cost and free limits not researched) and sign-in, sign-out and delete-account screens. **Not chosen**, because the owner's architecture has no per-user cloud data. It would only come back through a new owner decision to add a per-user cloud feature. Nothing in this branch plans for it.

## Not recommended: Supabase anonymous sign-in

It gives an `auth.uid()` with no email, but that identity lives only on that device. It is also an identifier tied to a device, which the architecture avoids. Not used.
