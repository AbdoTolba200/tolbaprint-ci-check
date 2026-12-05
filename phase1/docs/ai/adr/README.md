# Architecture Decision Records: personal learning

Phase 1 (design only). Nothing here changes code. Status values: Proposed, Accepted, Open.

"Accepted" means the owner approved it in the WhatsApp conversation on 2 Dec 2026. Everything else is a proposal.

Architecture in one line (owner, 2 Dec 2026): the phone learns locally; the cloud is for training the shared model and for linking the app, with no accounts for using the app.

| ADR | Decision | Status |
| --- | --- | --- |
| 0001 | Evolve `brain/memory` in place, do not build a second engine. Also records what must be true before the fine-tuned model replaces the shipped one | Proposed (path approved by owner, details open to review) |
| 0002 | Vocabulary policy: user-confirmed new words allowed, with review and limits | Accepted in principle (owner decision 1), limits Proposed |
| 0003 | Cloud surface: contribution path for the shared model, model manifest and app config. No per-user data, anon key only | Proposed. The earlier per-user sync design is withdrawn |
| 0004 | No accounts. Local export/import is the only continuity path | **Accepted** (owner decisions 2 and the 10:39pm architecture clarification) |

Constraints that apply to every ADR (owner's own list): no new project, no replacing the architecture without proven need, no deleting existing functions, keep existing databases, safe migrations only, no fake data or results, a successful build is not proof a feature works, no project secrets on GitHub.

Sources for facts about the current code: files read at ref `consolidated-2026-12-02` on 2 Dec 2026. Commits after 96c0373 may not be reflected.
