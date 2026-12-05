# Local schema v2 (design only)

Applies to `tolbaprint_brain.db`, Room version 1 to 2, by a real `Migration`. The six existing tables (`mem_example`, `glossary`, `pref_prior`, `cache`, `past_print`, `audit`) are unchanged. Nothing is dropped. No Kotlin is written in Phase 1. Column types are Room/SQLite types.

```sql
CREATE TABLE user_learning_profile (
  id TEXT PRIMARY KEY NOT NULL,
  learning_enabled INTEGER NOT NULL,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  schema_v INTEGER NOT NULL
);

CREATE TABLE user_term (
  id TEXT PRIMARY KEY NOT NULL,
  term TEXT NOT NULL,
  canonical_key TEXT NOT NULL,
  dialect_hint TEXT,
  context TEXT,
  confidence REAL NOT NULL,
  confirm_count INTEGER NOT NULL,
  reject_count INTEGER NOT NULL,
  status TEXT NOT NULL,
  source TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  deleted_at INTEGER
);
CREATE UNIQUE INDEX index_user_term_term ON user_term(term) WHERE deleted_at IS NULL;

CREATE TABLE learning_event (
  id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  ts INTEGER NOT NULL,
  signal TEXT NOT NULL,
  term_id TEXT,
  field TEXT,
  outcome TEXT NOT NULL
);

CREATE TABLE contribution_outbox (   -- only used if the user turns contribution on (ADR 0003)
  id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  receipt_id TEXT NOT NULL,            -- random per contribution, used only to withdraw it
  content_hash TEXT NOT NULL,
  payload_json TEXT NOT NULL,          -- the exact, already cleaned item the user previewed
  status TEXT NOT NULL,                -- QUEUED / SENT / WITHDRAWN
  attempts INTEGER NOT NULL,
  next_try_at INTEGER NOT NULL,
  created_at INTEGER NOT NULL
);

CREATE TABLE cloud_state (             -- manifest check info only, nothing about the user
  key TEXT PRIMARY KEY NOT NULL,
  value TEXT NOT NULL
);
```

There are no accounts and no per-user cloud sync (ADR 0004, ADR 0003). `user_term`, `learning_event` and the other learning tables stay local, because local learning still needs them. `device_id` and `sync_version` on `user_term` are no longer needed and are proposed for removal from the table. The export/import file (ADR 0004) reads and writes these tables, so it must round-trip into this schema. `contribution_outbox` and `cloud_state` are created only when the contribution and manifest features are built, in their own Migration; they are listed here so the design is in one place.

Rules carried from the existing design:

- `status` in CANDIDATE, CONFIRMED, REJECTED. `source` in USER_CORRECTION, CLARIFIED, REPEATED_USE. `signal` in STRONG, STRONGER, WEAK, NEGATIVE. `dialect_hint` and `context` are closed enums, never free text.
- `canonical_key` is a closed key=value pair such as `duplexMode=DUPLEX_LONG`, using only characters `A-Za-z0-9_.-`, the same alphabet the model grammar already enforces.
- `learning_event` and the audit table hold codes only. There is no column that can hold a user's text.
- Raw typed text is never stored. A term is stored only after the user confirms it (ADR 0002).
- Room needs the partial unique index declared through a migration SQL statement, not an annotation. To be checked when the Migration is written.
- Encryption of this file is undecided (ADR 0001).
