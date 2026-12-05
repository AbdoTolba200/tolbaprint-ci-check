# ADR 0003: Cloud surface (shared-model contributions and app linkage)

Status: Proposed. Rewritten on 2 Dec 2026 after the owner clarified the architecture. This replaces the earlier per-user sync design, which is withdrawn.

## What the owner said (2 Dec 2026, 10:39pm, paraphrased)

The phone learns locally. The cloud is for training the shared model generally and for linking the app generally. There are no accounts for using the app.

## Principles

- Local learning never leaves the phone. Nothing in `tolbaprint_brain.db` is uploaded as a copy of the user's memory.
- No per-user rows, no `user_id`, no Auth users. The app uses the public anon key only.
- Two cloud functions only: (a) a contribution path for improving the shared model, and (b) app linkage: a model release manifest and general app config.
- If Supabase is paused, unreachable or removed, the app prints and learns exactly as before. The cloud is optional at every step.
- Nothing is executed in Phase 1. No Supabase project exists.

## (a) Contribution path for the shared model

- Off by default. Its own consent record and version (`ContributionConsent`), separate from the cloud-LLM consent and from learning on or off. Learning locally never implies contributing.
- What can be sent: only items that already passed `PiiCleaner` and the closed-vocabulary or term rules on the device, in a fixed shape: dialect enum, intent enum, cleaned text (at most 280 characters), a label object with closed keys and values, consent version, a random receipt id, a content hash. Nothing else. No document text, names, printer names, addresses or device facts.
- The user sees what will be sent before it is sent (proposed: a preview list in the memory screen). Items are queued locally in a `contribution_outbox` and sent with retry when online.
- Where it lands: `contribution_queue`, written only by an Edge Function using the service role key held in the function's environment. The anon role has no table access at all.
- Every row starts as PENDING_REVIEW. Nothing trains on it until a human has reviewed it, the dataset pipeline has filtered and deduplicated it, and an evaluation has been run (spec section 8). No automatic or per-message training.

## (b) App linkage: what "linking the app" means in code

As designed, it is only this, and nothing that identifies a device or a person:

| Surface | Method | Access | Purpose |
| --- | --- | --- | --- |
| `model_release` | GET `/rest/v1/model_release?channel=eq.stable&is_current=eq.true` | anon, read-only, published rows only | Which model file is current: version, SHA-256, size, quantization, prompt contract version, minimum app version, download location |
| `app_config` | GET `/rest/v1/app_config` | anon, read-only | Non-secret switches such as contributions on or off, minimum supported app version, how often to check |
| `submit-contribution` | POST `/functions/v1/submit-contribution` | anon key, Edge Function | Receives one contribution (section a) |
| `withdraw-contribution` (proposed) | POST `/functions/v1/withdraw-contribution` | anon key, Edge Function | Deletes a contribution by its receipt id |

The app sends the anon key and no identifier of its own. It compares `min_app_version` locally, so it does not need to send its version. Anything in `app_config` is public by definition, so it never holds a secret.

The manifest only describes a model. It does not install one. Today the model ships inside the APK. Fetching a new file would need a new `ModelLocation` implementation (the existing docs name a downloader as a future class), which is a later code change, not Phase 1.

**Open question for the owner:** does "linking" also mean anything that identifies a device or a person, such as an install id, a device model, update statistics, crash reports or analytics? None is assumed or designed in. If he wants any, it has to be named and decided on purpose, and it would change the privacy statement the consent screen makes.

## Risk: abuse control without accounts

Because a contribution cannot be tied to a person or a device, per-user policy cannot limit abuse. The anon key is public by design (it sits in the APK), so anyone can call the endpoints. The risks are spam, a poisoned dataset, and burning the free quota.

Mitigations, all at the Edge Function and in the data shape:

1. **Shape validation.** Reject any body with unknown keys, wrong types, values outside the closed sets, or text over the length cap. The database also enforces length and format checks, so a bypassed function still cannot store a long or odd row.
2. **Dedupe.** A unique content hash stops the same item arriving repeatedly.
3. **Daily cap.** The function refuses new rows once the day's total passes a limit. This protects the free-tier database size and the Edge Function invocation quota (500,000 per month on Free). The limit itself is not chosen here.
4. **Review before use.** PENDING_REVIEW, human review, then the dataset pipeline. A poisoned row that gets in is caught by review and by the held-out evaluation, not by identity.
5. **Per-IP throttling is not designed in.** It would mean keeping something derived from a network address, which is an identifier. Supabase's own rate limiting for Edge Functions was not verified. If throttling is wanted, that is an open decision for the owner.

What this cannot do: a determined attacker can fill the daily cap and block honest contributions for the day, and the function cannot tell a legitimate contributor from a bot. The mitigation limits the damage, it does not remove the risk.

## Withdrawing a contribution

The cloud does not know the user, so "delete my cloud data" has nothing to match on. Proposed: the device generates a random receipt id per contribution, keeps it locally, and sends it with the contribution. Withdrawal sends the receipt and deletes that row. The receipt is not an identifier of the person or device, because each contribution has its own. Limits to state on the consent screen: a contribution already reviewed and used in a dataset version cannot be pulled back out of a trained model, and a contribution without a receipt cannot be withdrawn at all.

## Security

- Only the anon key in the app. It lives in `local.properties` and CI secrets, never in git. The service role key exists only in the Edge Function environment.
- Row Level Security is on for every table. `model_release` and `app_config` have a read-only anon policy. `contribution_queue` has RLS on and no policy.
- The Edge Function is the only writer. Policies and shape checks are in `supabase/migrations/20261202000001_personal_learning_v2.sql`. Nothing there was ever run.

## Free tier and model hosting

Limits are in `docs/ai/FREE_TIER.md`. Account-related limits (MAU, sign-in rate limits, email) no longer apply, since there are no accounts. Two things matter more now: the Edge Function invocation quota, and storage and egress. Free Storage is 1 GB and egress is 5 GB per month, so a 0.67 GB model file would allow about 7 downloads a month by arithmetic (5 / 0.67), not measured. Do not plan on hosting the model on Supabase Storage. Where the model file lives is the open decision recorded in ADR 0001.

## Open points

- Whether linkage includes anything identifying (above).
- Daily cap value, and whether any throttling is wanted (above).
- Where approved, cleaned contributions are stored as dataset versions. The spec says GitHub is for dataset versioning but not for personal data. The data is cleaned and reviewed, but it is still derived from users. Whether it goes in a private repo is the owner's call.
- Whether the contribution consent shows each item or a count.
- Edge Function code is Phase 6 work and is not written here.
