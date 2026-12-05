# Free tier limits: Supabase

Current status: **not in use.** No Supabase project exists. If one is created for the contribution path and app manifest (ADR 0003), there are no accounts, so the Auth limits below (50,000 MAU, sign-in rate limits, 2 emails per hour) do not apply. The limits that matter are Edge Function invocations, database size, storage and egress.

Verified on **2 December 2026** against Supabase's own pages. Re-check before relying on any number: the owner's rule is that a service is not assumed to stay free. Items marked INFERRED or UNRECONCILED are not confirmed by Supabase.

Sources:
- https://supabase.com/pricing
- https://supabase.com/docs/guides/platform/free-project-pausing
- https://supabase.com/docs/guides/platform/database-size
- https://supabase.com/docs/guides/platform/billing-faq
- https://supabase.com/docs/guides/auth/rate-limits
- https://supabase.com/docs/guides/functions/limits
- https://supabase.com/changelog/27497-paused-free-plan-projects-are-restorable-for-90-days (older, superseded; see Pausing)

## Free plan limits

| Item | Free plan | Source |
| --- | --- | --- |
| Price | $0 per month | pricing |
| Active projects | 2 | pricing |
| Auth monthly active users | 50,000 | pricing |
| Database size | 500 MB (billing quota, see UNRECONCILED below) | pricing |
| Egress | 5 GB, plus 5 GB cached egress | pricing |
| File storage | 1 GB | pricing |
| Edge Function invocations | 500,000 per month | pricing |
| Edge Function runtime | 256 MB memory, 2 s CPU time, 150 s wall clock, 150 s request idle timeout, 20 MB function size (CLI bundle) | functions/limits |
| Realtime | 200 concurrent connections, 2 million messages per month, 256 KB max message | pricing |
| API requests | Unlimited on all plans | pricing |
| Automatic backups | **Not included** (Pro: 7 days) | pricing |
| Pausing | After 1 week of inactivity | pricing |

Auth email: the built-in provider allows **2 emails per hour** for the whole project. Custom SMTP or a Send Email hook lifts it. Sign-up and sign-in endpoints are limited per IP address (30 requests per 5 minutes by default). Source: auth/rate-limits.

## Pausing

- Free projects with low activity over 7 days are paused. A few database requests per day normally keep a project active. Source: free-project-pausing.
- Supabase emails a warning about a week before, and a confirmation after the pause.
- A paused project can be restored from the dashboard for **1 year** after the pause. After that it is restored from downloaded backups into a new project.
- Older changelog entry (June 2024) says 90 days. The docs page above is newer, so 1 year is used here. If the two ever disagree again, check the dashboard.
- Paid plans are never paused for inactivity.
- INFERRED, not stated by Supabase: while paused, the database, Auth and REST API do not respond until the project is resumed. The pages above do not list what stops. Design consequence: sync fails and retries; local learning and printing are unaffected (ADR 0003).

## Quotas and disk

- Exceeding the Free quota produces a notice first. If it continues, Fair Use Policy restrictions apply, and Supabase says restrictions can apply without notice if abuse is suspected. Source: billing-faq.
- The Free plan disk is a fixed **2 GB** and does not autoscale. At 95% disk use the database goes **read-only**; it returns to normal when usage falls below 95%. If the disk fills completely, **Postgres stops and stays down until the project is upgraded to Pro**. The write-ahead log uses disk beyond table data, so heavy writes (bulk import, large updates, index builds) can fill a small disk. Source: database-size.
- **UNRECONCILED:** the pricing page lists 500 MB database size; the database-size page describes a 2 GB fixed disk and says the 500 MB quota "does not trigger" read-only mode. The working reading is that 500 MB is a billing quota and 2 GB is the physical disk, but Supabase does not state that in one place. Plan against 500 MB as the practical cap.

## What this means for the design (no accounts, ADR 0003 and 0004)

- Backups: none on Free. The cloud only holds contributions and a manifest, both of which can be rebuilt or are not the only copy of anything the user owns. The device is the only copy of learned memory, and the export file (ADR 0004) is its continuity path.
- Capacity: contributions are short cleaned text (at most 280 characters) with a closed label, so a row is small. A daily cap in the Edge Function keeps the 500 MB billing quota safe. The cap value is not chosen and row size was not measured.
- Edge Function quota: 500,000 invocations per month on Free. The anon key is public, so anyone can spend this quota. The daily cap and shape checks limit the damage (ADR 0003). Supabase's own rate limiting for Edge Functions was not verified.
- Model hosting: Free Storage is 1 GB and egress 5 GB per month. A 0.67 GB model file would allow about 7 downloads a month (5 / 0.67, arithmetic not measurement). Do not plan on Supabase Storage for the model file.
- Pausing: if the project pauses after a week of low activity, the manifest and contribution endpoints stop answering (INFERRED, as above). The app keeps working. A paused project also stops the cloud from receiving contributions, which only delays them.
- Two projects at most.
- First paid step if needed: Pro from $25 per month, per pricing.

## Not researched

Free model-training options for LoRA, and data-protection law for Egyptian users' data stored abroad.
