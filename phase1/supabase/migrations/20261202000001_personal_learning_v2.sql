-- TolbaPrint cloud schema (DESIGN ONLY).
-- NOTHING IN THIS FILE WAS EVER EXECUTED. No Supabase project exists. No keys are in it.
-- Status: Proposed. See docs/ai/adr/0003-cloud-surface.md and 0004-login-method.md.
--
-- Deliberate removal: an earlier draft of this file created per-user tables
-- (user_profile_sync, user_term, pref_prior_sync, phrase_sync) with user_id and RLS on auth.uid().
-- They are removed on purpose. The app has no accounts and the phone learns locally (ADR 0004).
-- Learned memory is never uploaded. Those tables must not come back without a new owner decision.
--
-- What remains: a contribution queue for the shared model (no user_id, no policy, written only by
-- an Edge Function), and read-only app linkage tables (model manifest, app config).
-- Only creates new objects. Drops nothing, rewrites nothing.

begin;

-- ---------------------------------------------------------------------------
-- Shared-model contributions. NO user_id, NO device identifier.
-- RLS is on and there is deliberately NO policy, and all grants are revoked,
-- so the anon and authenticated roles can neither read nor write this table.
-- Only the service role inside the submit-contribution Edge Function (Phase 6) writes it.
-- Length and shape checks here are the second line of defence if the function is bypassed.
-- ---------------------------------------------------------------------------
create table public.contribution_queue (
  id              uuid primary key default gen_random_uuid(),
  receipt_id      uuid not null unique,   -- random per contribution, made on the device; only used to withdraw it
  content_hash    text not null unique check (content_hash ~ '^[0-9a-f]{64}$'),  -- sha256 hex, blocks repeats
  consent_version int  not null check (consent_version > 0),
  dialect         text check (dialect is null or char_length(dialect) <= 24),
  intent          text check (intent is null or char_length(intent) <= 32),
  cleaned_text    text not null check (char_length(cleaned_text) between 1 and 280),
  label_json      jsonb not null check (octet_length(label_json::text) <= 512),
  status          text not null default 'PENDING_REVIEW'
                  check (status in ('PENDING_REVIEW','APPROVED','REJECTED','USED')),
  created_at      timestamptz not null default now()
);
create index contribution_queue_status_created_idx on public.contribution_queue (status, created_at);
alter table public.contribution_queue enable row level security;
revoke all on public.contribution_queue from anon, authenticated;

-- ---------------------------------------------------------------------------
-- Model release manifest. Read-only for the app (anon key).
-- Describes a model. It does not install one. Weights are NOT stored here or in git;
-- where they live is an open owner decision (docs/ai/adr/0001-engine-location.md).
-- model_id and file_sha256 match the provenance record docs/ai/model/MODEL_RECORD.
-- ---------------------------------------------------------------------------
create table public.model_release (
  id                  uuid primary key default gen_random_uuid(),
  channel             text not null default 'stable',
  model_id            text not null check (char_length(model_id) <= 96),
  version             int  not null check (version > 0),
  status              text not null default 'DRAFT'
                      check (status in ('DRAFT','PUBLISHED','WITHDRAWN')),
  is_current          boolean not null default false,
  base_model          text not null,
  quantization        text not null,                       -- e.g. Q4_K_M
  prompt_contract     text not null,                       -- e.g. v2
  file_sha256         text not null check (file_sha256 ~ '^[0-9a-f]{64}$'),
  size_bytes          bigint not null check (size_bytes > 0),
  min_app_version     int  not null default 0,
  download_url        text,                                -- NULL until the hosting decision is made
  eval_summary        jsonb,                               -- numbers from the held-out eval, no user data
  created_at          timestamptz not null default now(),
  published_at        timestamptz,
  unique (channel, version)
);
-- At most one current model per channel. Rollback flips is_current in an admin session.
create unique index model_release_one_current_idx
  on public.model_release (channel) where is_current;
-- A current row must be published.
alter table public.model_release
  add constraint model_release_current_published
  check (not is_current or status = 'PUBLISHED');

-- ---------------------------------------------------------------------------
-- General app config. Read-only for the app. Public by definition: never put a secret here.
-- ---------------------------------------------------------------------------
create table public.app_config (
  key             text primary key check (key ~ '^[a-z][a-z0-9_.]{0,63}$'),
  value_json      jsonb not null check (octet_length(value_json::text) <= 2048),
  min_app_version int  not null default 0,
  updated_at      timestamptz not null default now()
);

alter table public.model_release enable row level security;
alter table public.app_config    enable row level security;

create policy published_read on public.model_release
  for select to anon, authenticated
  using (status = 'PUBLISHED');
create policy config_read on public.app_config
  for select to anon, authenticated
  using (true);

-- The app gets SELECT only. Writes happen through migrations or an admin session.
revoke all on public.model_release, public.app_config from anon, authenticated;
grant select on public.model_release, public.app_config to anon, authenticated;

commit;

-- Open points, not decided here:
-- * Daily cap on contribution rows is enforced in the Edge Function; its value is not chosen.
-- * Per-IP throttling is not designed in (it would keep a network identifier). Owner decision.
-- * Whether linkage includes anything identifying (install id, telemetry) is an open owner question.
--   None is assumed. No column for it exists here.
-- * A withdraw-contribution function would delete by receipt_id; its code is not written.
-- * Not run and not linted against a live Postgres. Needs a local test run before any use.
