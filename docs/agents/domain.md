# Domain Docs

How the engineering skills should consume this repo's domain documentation when exploring the codebase.

## Before exploring, read these

- **`CONTEXT.md`** at the project root (`utp/`).
- **`docs/adr/`** — read ADRs that touch the area you're about to work in.
- **`specification-1.2.0.md`** is the current approved spec, and §4 holds ADR-001 to ADR-019. **`.scratch/release-1-domain-rules/PRD.md`** amends it and wins where they disagree. `specification.md` (1.1.0) is superseded; use it only for task definitions that 1.2.0 §11 marks "as in 1.1.0".

New ADRs go in `docs/adr/`, continuing the spec's numbering (the first is 0020).

If any of these files don't exist, **proceed silently**. Don't flag their absence; don't suggest creating them upfront. The `/domain-modeling` skill (reached via `/grill-with-docs` and `/improve-codebase-architecture`) creates them lazily when terms or decisions actually get resolved.

## File structure

Single-context:

```
utp/
├── CONTEXT.md
├── specification-1.2.0.md   ← existing ADRs in §4
└── docs/adr/                ← new ADRs
```

## Use the glossary's vocabulary

When your output names a domain concept (in an issue title, a refactor proposal, a hypothesis, a test name), use the term as defined in `CONTEXT.md`. Don't drift to synonyms the glossary explicitly avoids.

If the concept you need isn't in the glossary yet, that's a signal — either you're inventing language the project doesn't use (reconsider) or there's a real gap (note it for `/domain-modeling`).

## Flag ADR conflicts

If your output contradicts an existing ADR, surface it explicitly rather than silently overriding:

> _Contradicts ADR-0007 (event-sourced orders) — but worth reopening because…_
