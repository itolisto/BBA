# BR-ORG: Organisation

### BR-ORG-001: Organisation hierarchy
| Field | Value |
|---|---|
| Statement | The organisation is company, then region, then branch: a branch belongs to exactly one region for its whole life, and its region follows from it. The prototype's agency is the branch itself, and a branch may record which of Guatemala's 22 departments it is in. |
| Source | Prototype `suiteBranchMeta` L3310-3311 (overrides `branchMeta` L2608), seeds L3555; the agency is its single branch in every winning path (`A-<code>` L10085, derived from the branches L11436, L11457; deleting a branch removes its agency L10088). Revised with the user's approval of increment 2 (2026-11-20, "go with recommendation"): the agency level and the departments as their own level are not ported |
| Status | Draft |
| Enforced by | UC-DIM-001 (A1, the branches of a region), UC-DIM-002 (E5), UC-DIM-003 (E3); database: `branch` carries its region's code under a composite foreign key, and neither changes; UC-REP-002 (a line's region is its branch's; TC-REP-002-04), designed 2026-11-28 (slice 11a-1), backend built 2026-11-30 (slice 11a-1 stage 2); web 2026-11-30 (TC-REP-002-01: the screen shows what the API answers) |
| Related / Conflicts | ADR-0004: one company per tenant, so the company level is the tenant's single legal entity. BR-DIM-003 (a branch's code begins with its region's). ADR-0015 |
| Last reviewed | 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-30 (slice 11a-1 stage 2 built: Enforced by); 2026-11-28 (slice 11a-1 designed: Enforced by); 2026-11-20 |
