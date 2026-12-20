### UC-PRL-081: Set a cut's advance: the rate, the rules, the account, the bank and the confirmations

**Goal:** The preparer decides what each file is advanced in this cut, from which account and bank, and confirms what the system cannot know.

**Description:** T-PRL-RUN RUN-2 (2026-12-19; V338:Q13, V3-C1, V3-C2; V338 L35001-35036, L35933-35960). At the run's version, while the run is an `ANTICIPO` `BORRADOR`, by its **preparer** (a holder of `payroll.prepare`; another holder is `AUTH_FORBIDDEN`: the draft is the preparer's, as in a recomputation, BR-PRL-021). The body replaces the cut as a whole: the general rate, the rules (the files that depart from it), the asset account and the bank (each optional while the cut is unfinished) and the three confirmations. The system checks each rule on its own (BR-PRL-054), each account chosen (BR-PRL-055), computes the advance with the new cut (so a ceiling breach is refused here, not only at the submission), replaces the rules and the run's lines, clears the load's seal and writes the audit event, all under the period's and the run's locks.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`), the run's preparer |
| Trigger | "Guardar anticipo" on the advance's draft |

**Preconditions:** Permission `payroll.prepare`; the run is an `ANTICIPO` in `BORRADOR` prepared by the caller.

**Postconditions (Success):** The rules replaced, the lines and totals recomputed, the cut's columns stored, the load's confirmation cleared; an `audit_event` `payroll_run.advance_rules`.

**Rules:** BR-PRL-054, BR-PRL-055, BR-PRL-021, BR-PRL-076

**Prototype:** V338 `PayrollGT` L35001-35036, L35933-35960.

**Implementation Status:** Built (T-PRL-RUN RUN-2, 2026-12-19, backend and web): `PayrollAdvanceService.setRules`, `PayrollAdvanceController`; TC-PRL-081-01..07. **V338 HR-2 stage 2a (2026-12-20):** saving the cut is gated as a recomputation (E6: `PersonnelControl.requireConfirmed`) and stores the new roster's fingerprint (`payroll_run.roster_fingerprint`); HR-1's movements bar is retired (`computed_at` is still written with the cut, for RUN-3); TC-PRL-081-10, 081-11 rewritten.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/runs/{id}/advance-rules` with `If-Match` and `{generalRateBp, rules[{employeeId, mode, rateBp?, amount?, note?}], advanceAccountId?, bankAccountId?, excessConfirmed, zeroConfirmed, monthConfirmed}` |
| 2 | System | Locks the period, then the run; checks it is an `ANTICIPO` `BORRADOR` and the caller its preparer; checks the version |
| 3 | System | Checks the rate, each rule against its mode, no file twice and each file in the cut (E2); the account and the bank chosen (E3) |
| 4 | System | Computes the advance with the new cut: a file over its earned ceiling refuses (E5) |
| 5 | System | Replaces the rules and the lines, stores the cut and clears the load's confirmation; writes the audit event |
| 6 | System | `200` with the run (its `advance` block), `ETag` its version |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Invalid body or rule** (at Steps 1, 3) `VALIDATION_FAILED`, `PRL_ADVANCE_RULE_INVALID` (BR-PRL-054)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A rate outside 0 to 10 000, an unknown mode, an amount below 1 or a note outside 3 to 160 characters: `400` with the field errors. A rule that does not fit its mode (`OMITIR` with no note, `PORCENTAJE` with no rate or with an amount, `MONTO` with no amount, `GENERAL` with a rate), a file twice, or a file that is not in the cut (another frequency, hired after the 15th, ended): `422` `PRL_ADVANCE_RULE_INVALID`, `params.employee`; nothing written |

**E3: An account or a bank that does not fit** (at Step 3) `PRL_ADVANCE_ACCOUNT_INVALID` (BR-PRL-055)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The account is not an active posting asset account under 11204 with no role but the two allowed, or the bank is not an active GTQ account of the company or its ledger account is the cut's account: `422`, `params.field` (`advanceAccountId` or `bankAccountId`); nothing written |

**E4: Not a draft advance, not its preparer, stale** (at Step 2) `PRL_RUN_STATUS_INVALID`, `AUTH_FORBIDDEN`, `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `403`, `404`, `412`, `428` |

**E5: An amount over what is earned** (at Step 4) `PRL_ADVANCE_OVER_CEILING` (BR-PRL-054)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.employees` (the codes); nothing written |

**E6: The personnel control is not confirmed, or the roster moved** (at Step 3) `PRL_PERSONNEL_NOT_CONFIRMED` (BR-PRL-076)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Saving the cut computes the lines anew, so it needs the control of the `Q1` period and the `MENSUAL_ANTICIPO` frequency confirmed on the roster as it stands (UC-PRL-111). `409`, `params.reason` and `params.kinds`; nothing written. HR confirms the control again and saves the cut; the run then stores the new roster's fingerprint |

#### API Endpoint

`PUT /api/v1/payroll/runs/{id}/advance-rules`: synchronous. **`If-Match` required.** Permission `payroll.prepare`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_ADVANCE_RULE_INVALID` (422), `PRL_ADVANCE_ACCOUNT_INVALID` (422), `PRL_ADVANCE_OVER_CEILING` (422), `PRL_PERSONNEL_NOT_CONFIRMED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-081-01 | The four modes | A draft advance of four files | General 30 %; a file at 20 %, a file at an amount, a file omitted with a note; then a body with no rules | `200` | Lines of 120 068, 80 046 (half up), 150 000 and none; the net their sum; the second body puts every file back on the rate; two audit events | api |
| TC-PRL-081-02 | A rule that does not fit | A draft advance | Each bad rule of E2 | `422` or `400` | `PRL_ADVANCE_RULE_INVALID` or `VALIDATION_FAILED`; no rule stored | api |
| TC-PRL-081-03 | The ceiling and the excess | A file with a salary of 400 228 | An amount of 400 229, then 400 228 | `422`, `200` | `PRL_ADVANCE_OVER_CEILING` naming the file; the second needs `excessConfirmed` at the submission (`PRL_ADVANCE_EXCESS_UNCONFIRMED`) | api |
| TC-PRL-081-04 | Who and when | A draft, an approved advance, an ordinary run | Another holder of `payroll.prepare`; a reader; a stale version; the approved advance; the ordinary run | `403`, `403`, `412`, `409`, `409` | `AUTH_FORBIDDEN`, `VERSION_CONFLICT`, `PRL_RUN_STATUS_INVALID` | api |
| TC-PRL-081-05 | The month, the accounts and the bank | A draft advance | An account outside 11204, a bank that does not exist, then a cut with no account, no month; then its own account and bank; pay from another bank | `422`, `200`, `201` | `PRL_ADVANCE_ACCOUNT_INVALID` with `params.field`; `PRL_ADVANCE_MONTH_UNCONFIRMED` at the submission; the EG debits the chosen account; `PRL_LOT_BANK_MISMATCH` for another bank | api |
| TC-PRL-081-06 | A cut that pays nothing | A draft advance of one file | Omit it, submit, then confirm the zero | `422`, `200` | `PRL_ADVANCE_ZERO_UNCONFIRMED`; then the approval ends `PAGADA` with no line, no payment | api |
| TC-PRL-081-07 | The database refuses the same | A draft advance | Insert a rule that does not fit its mode, a bad stamp, a delete or a cut change after the submission as the owner role | each refused | The guards and checks of the migration, not the service | api |
| TC-PRL-081-09 | A draft over its ceiling from the start | A file with 20 days of approved unpaid absence (a ceiling of a third of the salary) | Prepare the advance; confirm the load; set an amount under the ceiling; confirm | `201`, `422`, `200`, `200` | The draft exists with the default advance; `PRL_ADVANCE_OVER_CEILING` at the seal; a rule mends it; a recomputation clears the seal | api |
| TC-PRL-081-10 | A Baja registered after the draft (V338:Q10, HR-1; the gate of V338 HR-2 stage 2a) | A draft advance on a confirmed control, its load sealed; a Baja of the 10th registered for the second file | Submit; save the cut; confirm the control again; submit; set a rule for the second file; save the cut again; seal and submit | `409` `PRL_PERSONNEL_NOT_CONFIRMED` `DECLARATION_STALE` (kind `BAJA`) twice; `409` `ROSTER_CHANGED`; `422` `PRL_ADVANCE_RULE_INVALID`; `200`; `200` | Saving the cut is gated as a recomputation; the cut is computed anew on the new roster (the run's `roster_fingerprint` moves) and holds the first file only; the seal is cleared by the new cut; the sealed advance is sent | api |
| TC-PRL-081-11 | Saving the cut is ordered with a movement write | A draft advance; a movement write holding the period `FOR SHARE` | Save the cut meanwhile | `200` only after the holder commits | Saving the cut stores the roster's fingerprint, so it holds the period `FOR NO KEY UPDATE` before the roster is read, as a recomputation does (TC-PRL-020-04) | api |
| TC-PRL-081-12 | A movement registered after the cut, on screen | A draft advance with its load sealed; a Baja of the 15th registered | Send; read the refusal; confirm the control again; "Recalcular" on the draft; seal; send | The refusal says the personnel is not confirmed or changed; the seal is off after the recomputation; the advance reads "En revisión" | The confirmation again and the draft's recompute are the steps that clear the gate for an advance (the cut's save is the other) | e2e |
| TC-PRL-081-13 | A leaver of the first half, suspended from the 10th, is out of the advance (HR-2c) | An advance draft of two files; one with a suspension of the 10th to the 30th and a Baja of the 13th | Save a rule for it; save the cut; approve and pay; prepare the month | `422` `PRL_ADVANCE_RULE_INVALID`; `200`; the cut lists the other file only; the settlement pays the leaver SALARIO 120 068 (the 1st to the 9th), no `AUSENCIA`, no advance netted | A Baja before the cut-off takes the file out of the advance (TC-PRL-081-10); the settlement keeps it as a leaver (BR-PRL-075) | api |
| TC-PRL-081-14 | An advance paid to a person who then leaves suspended is netted by the settlement (HR-2c) | A paid advance of 200 114; afterwards a suspension of the 16th to the 30th and a Baja of the 20th (the second half) | Prepare the month | `201` | SALARIO 200 114 (the 1st to the 15th), `ANTICIPO_APLICADO` 200 114, net 2 834 (not below 0) | api |
| TC-PRL-081-15 | A person suspended at the advance's cut-off is advanced on the days before the suspension only (HR-2d, V338:Q7-SUSP) | An advance draft of two files; one not leaving with a suspension of the 10th to the 30th, in force on the 15th | Save the cut at the default half; save it with a rule of 100 000; approve, pay; prepare the month | `422` `PRL_ADVANCE_OVER_CEILING`; `200`; the settlement `201` | `earnedTo15` and `ceiling` 120 068 (the 1st to the 9th, 400 228 x 9 / 30), the other file 200 114; the settlement pays 120 068, nets 100 000, no `AUSENCIA`; no termination date | api |
| TC-PRL-081-08 | On screen | Human resources opens an advance's draft | Sets a rule of each mode, the account and bank, the confirmations | The grid shows the amounts, the ceilings and the excess | | e2e |

---
