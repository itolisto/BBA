# BR-BIL: Batch billing

### BR-BIL-001: Billable hours
| Field | Value |
|---|---|
| Statement | A pre-invoice bills each `PUESTO` line of a contract, for one billing period, the lesser of its verified hours in the period and its contracted hours for the period (the line's monthly hours, half of them for a quincena). The verified hours are payroll's (BR-PRL-023): every `TURNO` and `RELEVO` row of a `VALIDADO` period at that post counts as coverage, and an absence with no relief is not billed. The amount is BR-BIL-008's. |
| Source | Prototype `btClientStats` L4655 (exported L4724; V231 L12660: one target and one rate per client). Revised with the design of slices 20 and 21 (2026-12-11, the 20-21 list taken under the user's standing decision of 2026-12-11; c-126 b: per post; c-123 a: one attendance record) |
| Status | Draft |
| Enforced by | UC-BIL-004 (step 5, TC-BIL-004-02), UC-BIL-006 (the lines shown), UC-BIL-008 (the same computation), UC-BIL-012 (the coverage, TC-BIL-012-01); designed with slice 21a (2026-12-11); built in the backend with slice 21a (2026-12-11: `BillingMath`, TC-BIL-004-02, TC-BIL-012-01) |
| Related / Conflicts | BR-BIL-008, BR-PRL-022, BR-PRL-023 (the hours are payroll's verified hours, `payroll.api.VerifiedHours`) |
| Last reviewed | 2026-12-11 (slice 21 designed: Statement); 2026-11-09 |

### BR-BIL-002: IVA on a batch invoice
| Field | Value |
|---|---|
| Statement | A batch invoice adds IVA of 12 % on top of the base, and zero for an exempt client. |
| Source | Prototype `recalc49` L8549, preview L8559 |
| Status | Superseded by BR-SAL-005 (conflict #4, decided by the user 2026-12-02: a-03 a, contract rates include IVA, and a-04 a, IVA per line) |
| Enforced by | none (superseded): BR-SAL-005 is enforced in its place by UC-BIL-004, UC-BIL-007, UC-BIL-008 and UC-BIL-010 (slice 21, designed 2026-12-11) |
| Related / Conflicts | BR-SAL-005 (conflict #4, decided 2026-12-02: contract rates include IVA, so a batch invoice backs IVA out of its total as a sale does). BR-TAX-001 |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-BIL-003: Invoice date of a batch
| Field | Value |
|---|---|
| Statement | A pre-invoice's invoice date is the end of the billing period it bills: the 15th for a first quincena, the month's last day for a second quincena or a month. It may be corrected within the period's month (BR-BIL-009); its sale is issued on it, and a date in a closed month posts as BR-JRN-018 says. |
| Source | Prototype `invoiceDate49` L8545. Revised with the design of slice 21 (2026-12-11): per contract and period (c-129 b) |
| Status | Draft |
| Enforced by | UC-BIL-004 (step 5, TC-BIL-004-02), UC-BIL-007 (E2: within the month), UC-BIL-010 (the sale's date); designed with slice 21 (2026-12-11); built in the backend with slice 21a (2026-12-11: the invoice date of UC-BIL-004 and UC-BIL-007, TC-BIL-004-02, TC-BIL-007-01, TC-BIL-007-02; UC-BIL-010 waits for 21b) |
| Related / Conflicts | BR-BIL-008, BR-BIL-009 |
| Last reviewed | 2026-12-11 (slice 21 designed: Statement); 2026-11-09 |

### BR-BIL-004: Batch statuses and emission guards
| Field | Value |
|---|---|
| Statement | A pre-invoice goes `BORRADOR` → `REVISADA` → `EMITIDA`. A `BORRADOR` or `REVISADA` one may be `DESCARTADA` with a reason, and an `EMITIDA` one becomes `ANULADA` when its sale is voided or rejected (BR-BIL-011). A change after review returns it to `BORRADOR`; its reviewer is BR-BIL-009's. Statuses are per contract and period, not per customer: one live pre-invoice (`BORRADOR`, `REVISADA` or `EMITIDA`) per contract and period. A `DESCARTADA` or `ANULADA` one gives its extra services back (`PENDIENTE`). Emission's guards are BR-BIL-010's. |
| Source | Prototype L8550, L8558, L8560 (`available49` L8555); V231 `buildDraft49` L16685, `emit49` L16695, `bba49EmitSelected` L16697-16705 (one draft per client). Revised with the design of slice 21 (2026-12-11, c-128 b, c-129 b) |
| Status | Draft |
| Enforced by | UC-BIL-004 (E5), UC-BIL-005 and UC-BIL-013 (the statuses listed), UC-BIL-007 (E3, A1), UC-BIL-008 (E3), UC-BIL-009 (E3), UC-BIL-010 (E6), UC-BIL-011 (E3), UC-SAL-004 (A5); the database (`billing_bill_live_uq`, the pre-invoice's guard); designed with slice 21 (2026-12-11); built in the backend with slice 21a (2026-12-11: every transition but the emission and the void, which wait for 21b; the guard `billing_bill_guard`, TC-BIL-007-03, TC-BIL-008-02, TC-BIL-009-02, TC-BIL-011-02) |
| Related / Conflicts | BR-SAL-004, BR-APR-002 (the review step is now checked, BR-BIL-009), BR-BIL-010, BR-BIL-011 |
| Last reviewed | 2026-12-11 (slice 21 designed: Statement); 2026-11-09 |

### BR-BIL-005: A service contract's lines
| Field | Value |
|---|---|
| Statement | An `INSTITUCIONAL` customer's contract (BR-CLI-016) holds `PUESTO` lines (an active `SERVICIO` item, a schedule, the shift's hours and the monthly contracted hours, in thousandths) and `RENTA` lines (an active `SERVICIO` item and a quantity per billing period); each line has its dated rates (BR-BIL-006). The contract has a billing frequency (`QUINCENAL`, `MENSUAL`, or none when it is not batch-billed), a branch (its sales' branch) and a project, required once it has a `PUESTO` line. The lines belong to `partners` and are replaced as a set; a line or contract that something names (a post assignment, an attendance row, a pre-invoice or a sale) is ended (`valid_to`), never deleted, and its kind and item never change. |
| Source | The 20-21 list (2026-12-11, taken under the user's standing decision of 2026-12-11): c-126 b (posts and rentals per contract), c-125 b (a project per contract), N-5 d, decisions 13 and 14 |
| Status | Draft |
| Enforced by | UC-CLI-023 (E4, E5, A1; TC-CLI-023-01..06), UC-CLI-015 (E6, A2, as revised with 20b), UC-CLI-025 (the list), UC-BIL-001 (E3), UC-BIL-004 (E4); the database (`customer_contract_line`'s checks and guard); designed with slice 20b (2026-12-11); since slice 21a (backlog B-008) the item's kind is refused a change while a line names it, UC-INV-005 E7 (`CONTRACT_LINE`, `product_contract_line_tg`, TC-INV-005-30); built in the backend with slice 21a (2026-12-11: UC-BIL-001 E3 and UC-BIL-004 E4, TC-BIL-001-03, TC-BIL-004-05) |
| Related / Conflicts | BR-CLI-016, BR-BIL-006, BR-PRL-022 (a guard's post) |
| Last reviewed | 2026-12-11 |

### BR-BIL-006: Contract rates
| Field | Value |
|---|---|
| Statement | A contract line's rate is dated and includes IVA (a-03 a): per hour for a `PUESTO`, per unit for a `RENTA`. It is never changed in place: a new rate starts on its `valid_from`, which must fall after the end of the line's last billed period (an `EMITIDA` pre-invoice or a sale naming the line), and the rate in force on a date is the latest one starting on or before it. Setting one needs `sale_price.update` (c-64 a) besides `customer.update`. |
| Source | The 20-21 list (2026-12-11), decision 16; a-03 a (contract rates include IVA, conflict #4) |
| Status | Draft |
| Enforced by | UC-CLI-024 (E1, E4; TC-CLI-024-01..04), UC-CLI-025 (the rate in force); the database (`customer_contract_rate`, append-only); designed with slice 20b (2026-12-11) |
| Related / Conflicts | BR-SAL-005 (IVA split per line), BR-BIL-010 (`BIL_RATE_CHANGED`) |
| Last reviewed | 2026-12-11 |

### BR-BIL-007: Extra services
| Field | Value |
|---|---|
| Statement | An extra service is the customer's own request of hours at a contract's post on a day, recorded with its reference (1 to 60 characters). It is billed on its own line of the period's pre-invoice, only for hours covered beyond the contracted hours: the lesser of the requested extras and the verified hours less the contracted hours, never below 0. It is cancelled, with a reason, only while unbilled (`PENDIENTE`). |
| Source | c-127 b (2026-12-07); the 20-21 list |
| Status | Draft |
| Enforced by | UC-BIL-001 (E3, E4), UC-BIL-002, UC-BIL-003 (E3), UC-BIL-004 (step 5, TC-BIL-004-03), UC-BIL-008, UC-BIL-011 (the extras given back); designed with slice 21a (2026-12-11); built in the backend with slice 21a (2026-12-11: TC-BIL-001-02..05, TC-BIL-003-01, TC-BIL-004-03, TC-BIL-008-01, TC-BIL-011-01; the guard `billing_extra_service_guard`) |
| Related / Conflicts | BR-BIL-001, BR-BIL-008 |
| Last reviewed | 2026-12-11 |

### BR-BIL-008: The pre-invoice
| Field | Value |
|---|---|
| Statement | One pre-invoice per contract and billing period of the contract's frequency, generated only when every day of the period is `VALIDADO` in payroll (`payroll.api.VerifiedHours`). It holds one line per `PUESTO` (BR-BIL-001), one per `RENTA` (its quantity) and one per post with extra services (BR-BIL-007). A line's amount is round half up(billable hours × rate) with the rate in force at the period's end; its IVA is split by BR-SAL-005, not by V231's formula. The invoice date is BR-BIL-003's. |
| Source | c-129 b, 5-N c (2026-12-07/08); V231 `buildDraft49` L16685; `recalc49` not ported |
| Status | Draft |
| Enforced by | UC-BIL-004 (E3, E4, step 5), UC-BIL-006, UC-BIL-008 (step 3); designed with slice 21a (2026-12-11); built in the backend with slice 21a (2026-12-11: TC-BIL-004-02..07, TC-BIL-008-01; the deferred `billing_bill_check`) |
| Related / Conflicts | BR-BIL-001, BR-BIL-003, BR-BIL-007, BR-SAL-005, BR-PRL-023 |
| Last reviewed | 2026-12-11 |

### BR-BIL-009: Corrections and review
| Field | Value |
|---|---|
| Statement | A pre-invoice's amount changes only through a line's billable hours, between 0 and the line's bound: a post's the lesser of its verified and contracted hours, since hours above the contract bill only on the extras line, so nothing bills twice (decided 2026-12-11 under the user's standing decision); an extras line its own bound (BR-BIL-007); each change with a reason; its invoice date (within the period's month) and description may change too. A change or a rebuild after review returns it to `BORRADOR`. Its reviewer holds `billing.review` and is neither its generator nor anyone who changed or rebuilt it (BR-APR-002's principle). |
| Source | c-128 b (2026-12-07); the 20-21 list |
| Status | Draft |
| Enforced by | UC-BIL-007 (E2, E4, A1), UC-BIL-008 (step 4), UC-BIL-009 (E4), UC-REP-004 (the line `BILLING_TO_REVIEW` counts only what the person may review, TC-REP-004-16); the database (`billing_bill.changed_by`, the pre-invoice's guard); designed with slice 21a (2026-12-11); built in the backend with slice 21a (2026-12-11: TC-BIL-007-01..03, TC-BIL-009-02..04; the guards `billing_bill_guard` and `billing_bill_line_guard`) |
| Related / Conflicts | BR-APR-002, BR-BIL-004, BR-BIL-001, BR-BIL-007 |
| Last reviewed | 2026-12-11 (a post's bound the lesser of verified and contracted, decided 2026-12-11 under the user's standing decision: Statement; TC-BIL-007-02, TC-BIL-007-05; the database's `billing_bill_line_hours_ck`); 2026-12-11 |

### BR-BIL-010: Emission
| Field | Value |
|---|---|
| Statement | Each `REVISADA` pre-invoice is checked again at emission: the rate in force at the period's end unchanged on every line (`BIL_RATE_CHANGED`), the period's hours still validated, the customer `ACTIVO`, `INSTITUCIONAL` and with credit, the total within the available credit (BR-SAL-004). It is then issued as a credit sale `VTA` through UC-SAL-003's own path, naming the contract and each line its contract line, and certified as any sale (ADR-0018). Each pre-invoice is emitted in its own transaction with its own result; a request takes at most 100. |
| Source | 5-N c, §5d of the 20-21 list; V231 `emit49` L16695, `bba49EmitSelected` L16697-16705 (the rate checked again) |
| Status | Draft |
| Enforced by | UC-BIL-010 (E3..E8; TC-BIL-010-01..06); built with slice 21b (2026-12-12); the database (`billing_bill_sale_agrees`, migration `sal_sale_contract`) |
| Related / Conflicts | BR-SAL-004, BR-BIL-004, BR-BIL-012, ADR-0018 |
| Last reviewed | 2026-12-11 |

### BR-BIL-011: The void of an emitted pre-invoice's sale
| Field | Value |
|---|---|
| Statement | Voiding the sale of an `EMITIDA` pre-invoice (UC-SAL-004), or its rejection by the certifier, sets the pre-invoice `ANULADA` in the same transaction and gives its extra services back; a new pre-invoice may then be generated for that contract and period. |
| Source | The 20-21 list (§5d) |
| Status | Draft |
| Enforced by | UC-SAL-004 (A5, as revised with 21b; TC-BIL-010-05), UC-BIL-004 (A2: the period free again); built with slice 21b (2026-12-12): `EmittedBills.voided` in `SaleFelRecorder.reverse` and the database's `sale_billing_bill_tg` |
| Related / Conflicts | BR-BIL-004, BR-SAL-010 |
| Last reviewed | 2026-12-11 |

### BR-BIL-012: A sale naming a contract
| Field | Value |
|---|---|
| Statement | A sale may name one of its customer's own contracts in force on the sale's date, the customer being `INSTITUCIONAL` (optional on "Nueva factura", always on a pre-invoice's emission). A line that names one of that contract's lines sells the line's item at its rate in force on the sale's date with no co-signature (BR-SAL-023 as revised). The lines carry the contract's project, which comes before the customer's default project, and the item's business line. |
| Source | T-AR decision 5 (a sale names no contract until slice 21), lifted by the 20-21 list's decision 17 (2026-12-11); V231 `selectorContrato` L28550, `contratoVenta` L28556-28559 |
| Status | Draft |
| Enforced by | UC-SAL-003 (E28, A16, as revised with 21b; TC-SAL-046-02, TC-SAL-046-03), UC-SAL-046 (a contract's sales), UC-BIL-010 (step 6); the database (`sale_contract_agrees`, migration `sal_sale_contract`; no existing sale function is restated: a contract line's line is listed at the contract's rate, so `sale_cosignatures_agree` finds no off-list price); built with slice 21b (2026-12-12) |
| Related / Conflicts | BR-SAL-023, BR-CLI-016, BR-BIL-005 |
| Last reviewed | 2026-12-11 |

### BR-BIL-013: The batch
| Field | Value |
|---|---|
| Statement | A batch is numbered `FM-YYYY-NNNNNN` (BR-NUM-002; the year of the generation's business date in Guatemala) and holds the pre-invoices of one generation for one billing period. Generating again for the same period skips each contract that already has a live pre-invoice of it; a generation that bills nothing takes no number. |
| Source | The earlier prototype's lot `FM-YYYYMM-half` (L8550, the V52 inventory); the 20-21 list |
| Status | Draft |
| Enforced by | UC-BIL-004 (A1, A3, TC-BIL-004-04), UC-BIL-005; designed with slice 21a (2026-12-11); built in the backend with slice 21a (2026-12-11: TC-BIL-004-04, TC-BIL-005-01) |
| Related / Conflicts | BR-NUM-002 (the series `FM`, conflict 1 of the 20-21 list), BR-BIL-004 |
| Last reviewed | 2026-12-11 (21a built: the year of the number, the generation's business date, written into the Statement as BR-NUM-002 already says); 2026-12-11 |
