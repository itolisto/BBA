### UC-ASO-083: A member's statement at a date: savings, loans, payments, next instalments and arrears

**Goal:** Show a member's whole position with the association as at a date, as data the browser prints ("Imprimir / PDF") and lays out at phone width.

**Description:** `GET /api/v1/association/members/{id}/statement?date=`. The permission is `association_member.read`. `date` is `YYYY-MM-DD` from 2000-01-01 to today (the association's business day); absent is today; a later date is refused. **The server renders no PDF** (ADR-0024; the list's `format=pdf` is read as the browser's print), so the only query parameter is `date` and any other, `format` included, is refused. The answer is `{association, asOf, member, savings, loans, totals}`:
- `member`: `id`, `number`, `employerCode`, `name`, `position`, `area`, `status`, `affiliatedOn`, `leftOn`: never the bank account, the phone, the e-mail or the address (BR-ASO-030, BR-ASO-004, BR-ASO-034).
- `savings`: `balances` (`ordinary`, `extraordinary`, `employer`, `own`, `total`, at the date), `byKind` (one row per kind that has a record: `PLANILLA`, `DEPOSITO`, `RETIRO`, with `records` and the sums), and `items` (each `REGISTRADO` record dated on or before the date, oldest first, with `number`, `kind`, `date`, `reference`, the signed amounts and the member's `balance` after it): UC-ASO-022's ledger cut at the date.
- `loans`: each loan `VIGENTE` or `PAGADO` now whose live disbursement is dated on or before the date, oldest disbursement first: its terms (`loanNumber`, `contractNumber`, `product`, `method`, `amount`, `rateBps`, `termMonths`, `plannedOn`, `maturityOn`), its `disbursement` (`number`, `date`, `amount`, `method`), its `status` at the date (`PAGADO` only when the loan is `PAGADO` and nothing is left at the date), its `standing` at the date (`balance`, `interestDue`, `arrears`, `paymentsApplied`, `instalmentsTaken`: the figures the last live payment on or before the date stored, or the amount and zeros when there is none), `owed` (what is unpaid per instalment at the date), `payments` (the live ones on or before the date, oldest first: `number`, `kind`, `paidOn`, `reference`, `instalment`, `amount`, `interest`, `capital`, `balanceAfter`), `planSource` and `nextInstalments` (the plan's rows after those taken, in the plan in force at the date: the original, or the revision of the last extra payment dated on or before it).
- `totals`: `loanBalance`, `interestDue`, `arrears`, `savingsOwn`, `savingsTotal`, in cents.

**Excluded** (BR-ASO-030): simulations (never stored), quotes and every loan not yet disbursed, voided savings, voided payments and voided disbursements. "Voided" is voided now, whatever the date of the void. Nothing is recomputed: every loan figure is what the records stored (BR-ASO-023's split ran when the payment was recorded). Text is in codes; the web translates. Nothing is written.

| Field | Value |
|---|---|
| Primary Actor | Any association user with `association_member.read` |
| Trigger | The member's "Estado de cuenta" screen, and the print and phone views of it |

**Preconditions:** Permission `association_member.read`; the company is an association.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-030, BR-ASO-034

**Prototype:** V338's association layer, "Estado de cuenta" (`ASOC338` L41456-41486 (the consolidated statement) and L41509-41522 (its view and file; checked by the prototype-scout 2026-12-20; the list cites L41500-41520, which is the quote print) `docs/decisions/lists/v338/T-ASOC.md`, "S6"; the line range is the list's and was not verified, the prototype being private). **Deliberate:** the server answers data and the browser prints it (ADR-0024); the phone-width view is the same data (BR-ASO-034); the member block is narrow (no bank, phone, e-mail or address).

**Counts:** none (one member's records, read whole: a member holds a few hundred savings records and a handful of loans).

**Implementation Status:** Backend built (T-ASOC S6 stage 2, 2026-12-20): controller, service, api tests `TC-ASO-083-*`. Web pending.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/association/members/{id}/statement?date=` |
| 2 | System | System runs the checks of "Every authenticated request" and reads `date` |
| 3 | System | Reads the member, the member's savings ledger, the loans disbursed on or before the date and each one's live payments on or before it |
| 4 | System | Answers `200` with the statement |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: A bad date or parameter** (at Step 2) [api] `QUERY_PARAM_INVALID` (BR-ASO-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param`: `date` malformed, repeated, before 2000-01-01 or after today; or any other parameter (`format=pdf` included: the server renders no PDF, BR-ASO-034) |

**E4: Member not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-ASO-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such member, another company's, or an id that is no UUID) |

#### Alternative Flows

**A1: A date before the member's first record** (at Step 3) (BR-ASO-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with zero balances, no items and no loans |

**A2: A date between two payments** (at Step 3) (BR-ASO-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The loan shows the payments up to the date, the standing the last of them stored and the instalments after the ones taken then; a later payment, a later extra payment's revision and a later void are not seen (a payment voided now is out whatever its date) |

#### API Endpoint

`GET /api/v1/association/members/{id}/statement?date=`: synchronous. No body, no `If-Match`, no `Idempotency-Key`. Not a list (no pagination, no sort, no filter): `date` is the only parameter. Answers `200`.

**Sample Response** `200` (invented data)

```json
{ "association": "Asociación demo", "asOf": "2026-12-20",
  "member": { "id": "0193d0a0-5a00-7a10-8c01-000000000101", "number": "ASO-2026-000001", "employerCode": "E-1", "name": "Asociado demo 1", "position": null, "area": null, "status": "ACTIVO", "affiliatedOn": "2020-02-15", "leftOn": null },
  "savings": { "balances": { "ordinary": 120000, "extraordinary": 0, "employer": 36000, "own": 120000, "total": 156000 },
    "byKind": [ { "kind": "PLANILLA", "records": 4, "ordinary": 120000, "extraordinary": 0, "employer": 36000 } ],
    "items": [ { "number": "AH-2026-000001", "kind": "PLANILLA", "date": "2026-11-30", "reference": "PL-1", "ordinary": 30000, "extraordinary": 0, "employer": 9000,
                 "balance": { "ordinary": 30000, "extraordinary": 0, "employer": 9000, "own": 30000, "total": 39000 } } ] },
  "loans": [ { "id": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000001", "contractNumber": "CT-2026-000001", "product": "EXTRAFINANCIAMIENTO", "method": "CAPITAL_UNIFORME",
              "amount": 1200000, "rateBps": 1200, "termMonths": 12, "plannedOn": "2026-11-10", "maturityOn": null, "status": "VIGENTE",
              "disbursement": { "number": "DS-2026-000001", "date": "2026-11-10", "amount": 1200000, "method": "CHEQUE" },
              "standing": { "balance": 1100000, "interestDue": 0, "arrears": 0, "paymentsApplied": 1, "instalmentsTaken": 1 }, "owed": [],
              "payments": [ { "number": "CB-2026-000001", "kind": "CUOTA", "paidOn": "2026-12-10", "reference": "REC-1", "instalment": 1, "amount": 112000, "interest": 12000, "capital": 100000, "balanceAfter": 1100000 } ],
              "planSource": "ORIGINAL", "nextInstalments": [ { "number": 2, "dueOn": "2027-01-10", "opening": 1100000, "interest": 11000, "capital": 100000, "payment": 111000, "closing": 1000000 } ] } ],
  "totals": { "loanBalance": 1100000, "interestDue": 0, "arrears": 0, "savingsOwn": 120000, "savingsTotal": 156000 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `ASO_NOT_ENABLED` (409), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-083-01 | Today's statement | A member with payroll savings and a deposit, a disbursed loan with two live payments | `GET` with no `date` | `200` | `asOf` is today; the savings `items` equal UC-ASO-022's live records with the same balances; `byKind` sums them; the loan's `standing` equals UC-ASO-043's; `payments` and `nextInstalments` as the loan's own readers answer; the totals add up | api |
| TC-ASO-083-02 | As at a past date | The same member, a `date` between the two payments | `GET ?date=` | `200` | The later savings and the later payment are not there; `standing` is what the first payment stored; `nextInstalments` start after the instalments taken then; a date before the disbursement shows no loan | api |
| TC-ASO-083-03 | Excluded records | A voided saving, a voided payment, a quote and an `AUTORIZADO` loan of the member | `GET` | `200` | None of them appears and the running balances skip the voided saving | api |
| TC-ASO-083-04 | A plan revised by an extra payment | A loan with an `ABONO_CAPITAL` | `GET ?date=` before and after it | `200` | Before: `planSource` `ORIGINAL`; after: `REVISED` with the shortened rows; voiding the extra payment brings the original back | api |
| TC-ASO-083-05 | Arrears and a settled loan | A loan with an instalment taken and unpaid; a loan paid off | `GET` | `200` | `arrears` and `owed` per instalment; the paid-off loan `PAGADO` with a zero balance and, at a date before its last payment, `VIGENTE` | api |
| TC-ASO-083-06 | The member block holds no bank data | A member with bank details, phone, e-mail and address | `GET` | `200` | The answer has none of those fields and no account number anywhere | api |
| TC-ASO-083-07 | Bad parameters | None | `?date=2026-13-40`; a date after today; `?date=1999-12-31`; `?date=a&date=b`; `?format=pdf`; `?foo=1` | `400` | `QUERY_PARAM_INVALID` with `params.param` | api |
| TC-ASO-083-08 | Permission, gate and tenant | A user without `association_member.read`; a company without settings; another company's member; an id that is no UUID | `GET` as each | `403`; `409`; `404`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_member.read`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-083-20 | The statement on screen, in print and at phone width | A member with savings and a loan | Open "Estado de cuenta", change the date, print | Screen | The figures of the API; "Imprimir / PDF" is the browser's print; the 430 px layout shows the same data (`aso.statement.spec.ts`; web pending) | e2e |
| TC-ASO-083-21 | The phone view on screen | A member with savings and a loan | Open "Consulta móvil del asociado" at 430 px | Screen | The same data as the statement in one column, with no member sign-in (`aso.statement.spec.ts`; web pending) | e2e |

---
