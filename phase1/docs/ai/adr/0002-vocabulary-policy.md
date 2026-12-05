# ADR 0002: Vocabulary policy for learned words

Status: Accepted in principle. The owner answered "موافق" on 2 Dec 2026 to decision 1: user-confirmed new words beyond the closed vocabulary are allowed, with review and limits. The limits below are Proposed.

## Context

`PhraseCleaner` currently keeps only tokens in a fixed list (`VOCAB`) and discards everything else. A word the user invents or uses locally can never be learned. Its own comment says the Arabic entries need native review and that the realistic leak path is a vocabulary word that is also a common name.

From the list as read in Phase 0, Arabic "دوبلكس" and "خفف" are not in it. The rules reader may handle them; that was not checked. The first Phase 2 task is to test the owner's three examples against the rules reader and record what is understood today.

## Proposed decision

Keep the closed vocabulary as the default path. Add a second path for user-confirmed terms:

1. A term is only ever stored after the user confirms what it means (a clarification answer, a correction, or an explicit "yes, that is what I meant"). A single unconfirmed use is at most a CANDIDATE and is never applied.
2. Each stored term maps to one canonical key from a closed set of setting keys and values (for example `duplexMode=DUPLEX_LONG`). A term cannot map to free text.
3. The term text passes the existing `PiiCleaner` first, and is refused on any hit. Limits proposed: at most 3 tokens, at most 32 characters, no digits, no whole-word match against the name gazetteer.
4. Terms are per user profile, never shared between profiles or devices of other users. No term crosses to another user's profile (spec section 1).
5. A term is applied only when confidence passes a threshold, and never overrides an explicit instruction in the current request.
6. Confidence comes from signal class: explicit correction (strong), repeated confirmed use (stronger), single unconfirmed use (weak, candidate only), rejected suggestion (negative, needs context). A rejected term loses weight and can be deleted.
7. Every term is listed on the memory screen and can be deleted individually or reset as a whole.

## Reasons

This delivers the spec's central idea (learn the user's own words) while keeping what the existing design protects: nothing free-form reaches storage unreviewed, and learning never writes from a model's answer.

## Open points

- Exact thresholds (confirmations needed, decay) are not chosen. They must come from the evaluation protocol in `docs/ai/memory-eval-protocol.md`, tuned on training folds only.
- Native review of the closed list is still outstanding and is not replaced by this ADR.
- PII cleaning is a fixed-rule filter. The existing code states that a surname with no cue word can pass. User-confirmed terms narrow that risk (short, mapped, user-visible) but do not remove it.
