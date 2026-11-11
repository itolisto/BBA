# BR-ORG: Organisation

### BR-ORG-001: Organisation hierarchy
| Field | Value |
|---|---|
| Statement | The organisation is company, then region, then agency, then branch, and a branch determines its region and agency. |
| Source | Prototype `suiteBranchMeta` L3310-3311 (overrides `branchMeta` L2608), seeds L3555 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | ADR-0004: one company per tenant, so the company level is the tenant's single legal entity |
| Last reviewed | 2026-11-09 |
