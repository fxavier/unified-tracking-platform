---
status: accepted
---

# Platform administrators see no customer locations without a grant

UTP's own staff cannot see an organization's positions, history or alerts by default. An organization administrator can grant support access, which is read-only, lasts 24 hours, can be ended early and is audited in the organization's own log. We chose this because tenant isolation and access auditing are the reasons UTP exists rather than using Traccar directly, and because staff in Mozambique reading data hosted in the EU may count as an international transfer (specification 1.2.0 §8.4).

## Considered Options

- **Permanent staff access, audited:** faster support, but it undermines the isolation promised to customers and makes any transfer constant rather than occasional.
- **No staff access at all:** the strongest promise, but support could not see what the customer sees when a position looks wrong.

## Consequences

- Support is slower when no organization administrator is available to grant access.
- An active grant is the only exception to ADR-006's rule that the selected organization must appear in the token's organization claim. Row-level security (ADR-012) is not bypassed: the tenant is set to the granting organization.
- Without a grant, staff still see each tracker's identifier and last report time, which answers many support calls.
- A platform administrator can run an export or erasure for a suspended organization without seeing its content.
