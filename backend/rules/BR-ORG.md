# BR-ORG: Organisation

### BR-ORG-001: Organisation hierarchy
| Field | Value |
|---|---|
| Statement | The organisation is company, then region, then branch: a branch belongs to exactly one region for its whole life, and its region follows from it. The prototype's agency is the branch itself, and a branch may record which of Guatemala's 22 departments it is in. |
| Source | Prototype `suiteBranchMeta` L3310-3311 (overrides `branchMeta` L2608), seeds L3555; the agency is its single branch in every winning path (`A-<code>` L10085, derived from the branches L11436, L11457; deleting a branch removes its agency L10088). Revised with the user's approval of increment 2 (2026-11-20, "go with recommendation"): the agency level and the departments as their own level are not ported |
| Status | Draft |
| Enforced by | UC-DIM-001 (A1, the branches of a region), UC-DIM-002 (E5), UC-DIM-003 (E3); database: `branch` carries its region's code under a composite foreign key, and neither changes; UC-REP-002 (a line's region is its branch's; TC-REP-002-04), designed 2026-11-28 (slice 11a-1), backend built 2026-11-30 (slice 11a-1 stage 2); web 2026-11-30 (TC-REP-002-01: the screen shows what the API answers); UC-DIM-005 (the branches' lookup, `branches` of the company's structure), designed 2026-12-21 (BR-AUTH-017) |
| Related / Conflicts | ADR-0004: one company per tenant, so the company level is the tenant's single legal entity. BR-DIM-003 (a branch's code begins with its region's). ADR-0015. BR-ORG-003 (a branch may point to an FEL establishment, slice 23a) |
| Last reviewed | 2026-12-07 (slice 23a: Related, BR-ORG-003); 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-30 (slice 11a-1 stage 2 built: Enforced by); 2026-11-28 (slice 11a-1 designed: Enforced by); 2026-11-20 |

### BR-ORG-002: The company profile
| Field | Value |
|---|---|
| Statement | A company has one profile: legal name, trade name, NIT (normalised as BR-SUP-007), fiscal address and DTE email, and since the UX audit its IVA affiliation and ISR regime (BR-ORG-006). It is changed only with `company.update`, every change is audited, and it never renames the tenant. |
| Source | Prototype V136 FEL screen (`VISTAS.fel` L3110, `ENT.fel` L2964: "NIT emisor", "Correo para DTE") and "Configuración y respaldos" (`VISTAS.configEnt` L3773: "Nombre de empresa"); card c-132 c and plan §5b Q6, the user's answers of 2026-12-06 and 2026-12-07; slice 23a list approved by the user 2026-12-07 (the profile readable by any signed-in user, changed with `company.update`, ADMIN only). Fields Draft until checked against INFILE's specification (23e) |
| Status | Draft |
| Enforced by | UC-ORG-001 (the read), UC-ORG-002 (E1 the permission, E3 the NIT, E5 the version; the audit event `company.update`); database: `company_profile` (one row per tenant, the NIT's shape, `company_profile_guard`) |
| Related / Conflicts | BR-SUP-007 (the NIT's normal form), BR-APR-005, ADR-0004 (one company per tenant; `tenant.name` stays `auth`'s, `UseCase-AUTH.md`), ADR-0010. The company-creation step of the onboarding plan (c-58 b) fills this row |
| Last reviewed | 2026-12-07 |

### BR-ORG-003: FEL establishments
| Field | Value |
|---|---|
| Statement | A company's FEL establishments are a list; each has a code unique in the company that never changes, a name, an address and an optional department. An establishment is never deleted, only deactivated, and not while an active branch points to it. A branch points to at most one establishment, active when set or when the branch is reactivated; several branches may share one, and a branch may have none. A branch's pointer may change, and the change is audited. With a real certifier configured, a DTE carries its branch's establishment, recorded on the sale at its issue, and a sale at a branch with none active is refused (BR-INT-013, slice 23e). |
| Source | Prototype V136 FEL screen (`VISTAS.fel` L3110, `ENT.fel` L2964: a single "Establecimiento"); card c-132 c (2026-12-07: a list of establishments, each branch pointing to one); slice 23a list approved by the user 2026-12-07 (decision 6: a branch with no establishment allowed). The code range 1 to 999 and the fields are Draft until checked against INFILE's specification (23e) |
| Status | Draft |
| Enforced by | UC-SAL-003 (E31, slice 23e), UC-ORG-001 (the list, each establishment's branches), UC-ORG-003 (E3 the code taken), UC-ORG-004 (E3 in use by an active branch; the code never in the body), UC-DIM-002 (E9 an inactive establishment), UC-DIM-003 (E9 an inactive establishment, also on a branch's reactivation; the pointer in the audit event); database: `fel_establishment_guard` (the code never changes; no deactivation while an active branch points to it), `branch_establishment_guard` (an active branch only on an active establishment), the composite foreign key `branch_establishment_fk` |
| Related / Conflicts | BR-ORG-001 (the branch), BR-ORG-002 (the company), BR-APR-005, ADR-0018 (the certifier port, changed in 23e) |
| Last reviewed | 2026-12-07 |

### BR-ORG-004: The company's data export
| Field | Value |
|---|---|
| Statement | A company may export its own data as a ZIP of CSV files, with `company.export` (ADMIN in the seeds). One export per company is prepared at a time. The file holds the rows of the exporting company only, each table as the database stores it, read in one consistent snapshot; it never holds credentials (password hashes, tokens, session data, invitation links), mail, idempotency keys or job rows, and no table is exported by accident: each module declares the tables it owns and the schema's tables with a tenant must all be declared exported or never exported with a reason. Asking for an export and downloading one are CRITICAL audit events. |
| Source | V231 "Configuración y respaldos" (a browser-side backup); slice 23d list (G-53), decided under the standing decision of 2026-12-11; ADR-0026 (Accepted, the user, 2026-12-12) |
| Status | Draft |
| Enforced by | UC-ORG-005 (E2 one at a time, the file's content), UC-ORG-006, UC-ORG-007 (E4 not ready), UC-ORG-008; database: `company_export_running_uk` (one `PENDING` per company), `company_export_guard`, row-level security on `company_export` and `job`; tests: TC-ORG-005-01 (no other company's rows, no excluded table), TC-ORG-005-04 (every tenant table claimed), TC-ORG-005-05 (no secret-like column, whole export of two companies) |
| Related / Conflicts | BR-ORG-005, BR-APR-005, ADR-0004 (tenant isolation), ADR-0019 amendment 3 (the server writes the file), ADR-0026. Which profile may hold `company.export` is the company's own decision (UC-AUTH-016). An employee's bank account number is left out of the file (BR-SUP-023 masks it for readers who may not change or verify it, and a custom profile may hold `company.export` without the employee codes); decided under the standing decision of 2026-12-11, to confirm. The CSV carries values as stored and is not made safe for a spreadsheet's formulas: it is a backup, not a report |
| Last reviewed | 2026-12-11 |

### BR-ORG-005: The export's seven days
| Field | Value |
|---|---|
| Statement | A ready export's file is kept seven days from the moment it was ready. After that the export is `EXPIRED`, its file is released (and deleted by the file store's nightly purge) and a download answers `410`; the row stays as the record that the export was made. |
| Source | Slice 23d list (G-53), decided under the standing decision of 2026-12-11 (the recommended seven days); ADR-0026 (Accepted, the user, 2026-12-12) |
| Status | Draft |
| Enforced by | UC-ORG-005 (the file is kept seven days, its postcondition), UC-ORG-007 (E3); the recovery pass (every five minutes and at start-up) expires the due rows; database: `company_export_guard` (an expired row lets go of its file); test: TC-ORG-007-02 |
| Related / Conflicts | BR-ORG-004, ADR-0019 (the purge of released files) |
| Last reviewed | 2026-12-11 |

### BR-ORG-006: The company's own IVA affiliation and ISR regime
| Field | Value |
|---|---|
| Statement | The company profile records the company's IVA affiliation (`vatRegime`: `GENERAL_12`, `PEQUENO` or `EXENTO`, the names of a supplier's regime, BR-SUP-008) and its ISR regime (`isrRegime`: `UTILIDADES`, `OPCIONAL_SIMPLIFICADO` or `EXENTO`). Both are empty until a holder of `company.update` sets them; once set a value can be changed to another of its list, never cleared, and every change is audited with its before and after. Nothing in the system computes from them yet (the ISR withheld and the IVA credit read the supplier's regime, BR-PAY-025, BR-TAX-006; the income statement computes no ISR, BR-FIN-007's statement); they are the company's declared status, shown on "Empresa", and the single place the later readers (the FEL issuer's data, an ISR estimate, BR-TAX-005 and BR-TAX-008) will take it from. |
| Source | The user, 2026-12-21, UX audit decision UX-28 (against the recommendation, which was to check first and keep it in the backlog): "add them to Empresa". The two lists (the company-applicable names of the supplier's regimes plus `EXENTO` for a company that is, such as an association), the "empty until set, never cleared" limit and the permission `company.update` are provisional (Claude's recommendation, user pre-authorised 2026-12-21); the values the launch tenants hold are for the accountant to confirm. |
| Status | Draft |
| Enforced by | UC-ORG-001 (the read), UC-ORG-002 (E7, the audit event) |
| Related / Conflicts | BR-ORG-002 (the profile; its fields are widened by this rule), BR-SUP-008 (the supplier's regimes, whose names these reuse), BR-TAX-005, BR-TAX-006, BR-TAX-008 (the regimes' rates, Draft, no enforcer: this rule gives them the company's regime to read), BR-TAX-011 (whether the launch tenant is a special contributor is still the accountant's question). No conflict found (registry searched 2026-12-21). |
| Last reviewed | 2026-12-21 |

